package com.hakan.tagasistan

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.app.Notification
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.telecom.TelecomManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * TAG Asistan'ın beyni.
 *  - Martı teklif ekranını okur, kârlı / makul / zarar diye söyler, baloncuğu boyar.
 *  - Martı "Yolculuk Talebi" bildirimini açıp teklifi öne getirir (ayar).
 *  - İsteğe bağlı: kârlı/makul işi kabul eder, Yol Tarifi'ne ve Haritalar'da Başla'ya basar,
 *    Martı'yı öne getirir, yolcuyu arar.
 *  - Kayıt tutucuya her şeyi yazar.
 */
class MartiAccessibilityService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private var bubble: Bubble? = null
    private val h = Handler(Looper.getMainLooper())

    private var lastScanAt = 0L
    private var lastOfferKey: String? = null
    private var lastOfferAt = 0L
    private var lastVerdict: Verdict? = null
    private var lastVerdictAt = 0L

    private var tripKey: String? = null
    private var cancelSeen = false
    private val phase get() = Tracker.phase

    private var pendingAccept: Runnable? = null
    private var mapsStartUntil = 0L
    private var dialPendingUntil = 0L
    private var callAfterNav = false
    private var speakerUntil = 0L
    private var speakerDoneAt = 0L
    private var lastMartiAt = 0L
    private val recentPackages = ArrayDeque<String>()
    private val idleReset = Runnable { showIdle() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = Prefs(this)
        Tracker.restore(this)
        speaker = Speaker(this) { prefs.speechRate }
        bubble = Bubble(this) { onBubbleTap() }
        applyPrefs()
        Recorder.log(this, "ASISTAN", "Servis başladı · ${BuildConfigInfo.version(this)}")
    }

    /** Baloncuk sadece vardiya açıkken görünür. */
    fun applyPrefs() {
        h.post {
            if (prefs.bubble && KeepAwakeService.running) { bubble?.show(); showIdle() } else bubble?.hide()
        }
    }

    // ------------------------------------------------------------------ olaylar

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        rememberPackage(pkg)
        val isMarti = prefs.matchesPackage(pkg)
        val isMaps = pkg == MAPS
        val isDialer = isDialer(pkg)
        val isBank = Recorder.isBank(pkg)
        val watched = isMarti || isMaps || isDialer || isBank

        when (event.eventType) {
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                handleNotification(event, pkg, isMarti, watched); return
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (isMarti && event.text.joinToString(" ").contains("Yolcuyu ara", true)) {
                    speakerUntil = System.currentTimeMillis() + 60_000
                }
                if (watched) {
                    val src = event.source
                    Recorder.log(this, "DOKUNUŞ $pkg",
                        "text=${event.text.joinToString()} desc=${event.contentDescription} " +
                            "id=${src?.viewIdResourceName}")
                }
                return
            }
        }
        if (!watched) return

        val stateChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val now = System.currentTimeMillis()
        if (!stateChanged && now - lastScanAt < 400) return
        lastScanAt = now

        val root = rootInActiveWindow ?: return
        // Asistan'ın kendi ekranı öndeyken olay başka uygulamadan gelse de okuma
        // (yoksa Haritalar'da "Başla" ararken "Yeniden Başlat"a basabilir).
        if (root.packageName?.toString() == packageName) return
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        if (texts.isEmpty()) return
        Recorder.texts(this, pkg, texts)

        when {
            isMaps -> {
                if (stateChanged) { Recorder.tree(this, root, pkg, "harita"); Recorder.shot(this, pkg, "harita") }
                if (now < mapsStartUntil) tryStartNav(root)
            }
            isDialer -> {
                if (stateChanged) Recorder.shot(this, pkg, "arama")
                // Martı'dan hemen sonra açılan arama ekranı = yolcu araması
                if (stateChanged && now - lastMartiAt < 10_000) speakerUntil = maxOf(speakerUntil, now + 60_000)
                if (now < speakerUntil && prefs.callOnSpeaker && now - speakerDoneAt > 5000) {
                    speakerDoneAt = now
                    h.postDelayed({ forceSpeaker("1") }, 1500)
                    h.postDelayed({ forceSpeaker("2") }, 4000)
                }
                if (now < dialPendingUntil) OfferParser.findDialNumber(texts)?.let { placeCall(it) }
            }
            isBank -> {
                if (stateChanged) Recorder.tree(this, root, pkg, "banka")
            }
            isMarti -> {
                lastMartiAt = now
                if (prefs.martiPackage != pkg) prefs.martiPackage = pkg
                if (stateChanged) { Recorder.tree(this, root, pkg, "marti"); Recorder.shot(this, pkg, "marti") }
                val offer = OfferParser.parse(texts)
                if (offer != null) onOffer(offer, root, pkg) else checkTrip(root, texts, pkg)
            }
        }
    }

    private fun collect(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 40 || out.size > 400) return
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) out += t
        val d = node.contentDescription?.toString()?.trim()
        if (!d.isNullOrEmpty() && d != t) out += d
        for (i in 0 until node.childCount) collect(node.getChild(i), out, depth + 1)
    }

    // ------------------------------------------------------------------ bildirim

    private fun handleNotification(event: AccessibilityEvent, pkg: String, isMarti: Boolean, watched: Boolean) {
        val n = event.parcelableData as? Notification
        val ex = n?.extras
        val title = ex?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex?.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: event.text.joinToString(" ")
        val big = ex?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        val sub = ex?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: ""
        if (watched) Recorder.log(this, "BİLDİRİM $pkg", "başlık=$title | metin=$text | uzun=$big | alt=$sub")
        if (Recorder.isBank(pkg)) {
            Expenses.fromBankNotification(this, pkg, listOf(title, text, big, sub).filter { it.isNotBlank() }.distinct().joinToString(" · "))
            return
        }

        if (isMarti && Features.MARTI_AUTOMATION && prefs.openOfferNotification &&
            (title.contains("Yolculuk Talebi", true) || text.contains("yolculuk talebi", true))
        ) {
            val pi = n?.contentIntent
            if (pi == null) {
                Recorder.log(this, "ASISTAN", "Talep bildiriminde açma bağlantısı yok")
                return
            }
            try {
                val opts: Bundle? = if (Build.VERSION.SDK_INT >= 34) {
                    ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    ).toBundle()
                } else null
                pi.send(this, 0, null, null, null, null, opts)
                Recorder.log(this, "ASISTAN", "Talep bildirimi açıldı, Martı öne getirildi")
            } catch (e: Exception) {
                Recorder.log(this, "ASISTAN", "Talep bildirimi açılamadı: ${e.message}")
            }
        }
    }

    // ------------------------------------------------------------------ teklif

    private fun onOffer(offer: Offer, root: AccessibilityNodeInfo, pkg: String) {
        val key = "${offer.fareTl}|${offer.pickupKm}|${offer.tripKm}"
        val now = System.currentTimeMillis()
        if (key == lastOfferKey && now - lastOfferAt < 90_000) return
        lastOfferKey = key
        lastOfferAt = now

        val v = OfferParser.evaluate(offer, prefs)
        val queued = phase != Tracker.Phase.NONE
        Tracker.onOffer(this)
        lastVerdict = v
        lastVerdictAt = now
        prefs.lastOffer = (if (queued) "Sıradaki · " else "") + v.summary()
        Recorder.log(this, "TEKLİF", (if (queued) "[sıradaki] " else "") + v.summary() +
            " · yolcudan ${offer.passengerTl.roundToInt()} + bonus ${offer.bonusTl.roundToInt()}")
        Recorder.tree(this, root, pkg, "teklif")
        Recorder.shot(this, pkg, "teklif")

        val mode = when (v.level) {
            Verdict.Level.GOOD -> Bubble.Mode.GOOD
            Verdict.Level.OK -> Bubble.Mode.OK
            Verdict.Level.BAD -> Bubble.Mode.BAD
        }
        bubble?.setMode(mode, "${v.tlPerKm.roundToInt()}\nTL/km")
        h.removeCallbacks(idleReset)
        h.postDelayed(idleReset, 25_000)

        if (prefs.speakOffers) speaker?.say(v.speech(queued))

        if (Features.MARTI_AUTOMATION && prefs.autoAccept && KeepAwakeService.running && v.level != Verdict.Level.BAD) {
            scheduleAccept(mode)
        }
    }

    private fun scheduleAccept(mode: Bubble.Mode) {
        cancelAccept()
        bubble?.setMode(mode, "KABUL\ndokun:iptal")
        val r = Runnable {
            pendingAccept = null
            doAccept()
        }
        pendingAccept = r
        h.postDelayed(r, 1500)
        Recorder.log(this, "ASISTAN", "Otomatik kabul 1,5 sn sonra")
    }

    private fun cancelAccept() {
        pendingAccept?.let { h.removeCallbacks(it) }
        pendingAccept = null
    }

    private fun findAcceptNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? =
        root?.let { findNodeWhere(it) { s -> OfferParser.isAcceptLabel(s) } }

    private fun doAccept() {
        val node = findAcceptNode(rootInActiveWindow)
        if (node == null) {
            Recorder.log(this, "ASISTAN", "Kabul et butonu bulunamadı (teklif kapanmış olabilir)")
            return
        }
        if (clickNode(node)) {
            Recorder.log(this, "ASISTAN", "Kabul et'e basıldı")
            // Hâlâ teklif ekranındaysak buton kaydırmalıdır: kaydırarak dene
            h.postDelayed({
                val again = findAcceptNode(rootInActiveWindow)
                if (again != null) swipeAccept(again)
                else Recorder.shot(this, prefs.martiPackage, "kabul_sonrasi")
            }, 1200)
        } else {
            swipeAccept(node)
        }
    }

    private fun swipeAccept(node: AccessibilityNodeInfo) {
        val r = Rect()
        node.getBoundsInScreen(r)
        val y = r.centerY().toFloat()
        val path = Path().apply {
            moveTo(r.left + r.width() * 0.08f, y)
            lineTo(r.right - r.width() * 0.04f, y)
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 450))
            .build()
        Recorder.log(this, "ASISTAN", "Kabul kaydırması yapılıyor $r")
        dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Recorder.log(this@MartiAccessibilityService, "ASISTAN", "Kabul kaydırması tamamlandı")
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                Recorder.log(this@MartiAccessibilityService, "ASISTAN", "Kabul kaydırması iptal oldu")
            }
        }, null)
        h.postDelayed({ Recorder.shot(this, prefs.martiPackage, "kabul_sonrasi") }, 1300)
    }

    // ------------------------------------------------------------------ yolculuk

    private fun checkTrip(root: AccessibilityNodeInfo, texts: List<String>, pkg: String) {
        if (phase != Tracker.Phase.NONE && texts.any { it.contains("iptal", true) &&
                (it.contains("neden", true) || it.contains("edildi", true)) }) {
            cancelSeen = true
        }
        val idle = texts.any { it.contains("Yol arkadaşı aranıyor", true) }
        if (idle && phase != Tracker.Phase.NONE) {
            Recorder.log(this, "YOLCULUK", if (cancelSeen) "İptal edildi" else "Bitti / boşta")
            Tracker.onJobEnded(this, cancelSeen)
            cancelSeen = false
            tripKey = null
            showIdle()
            return
        }

        val pickupScreen = texts.any {
            it.contains("adresten al", true) || it.contains("Yolcudan Alınacak Tutar", true) ||
                it.equals("Adresteyim", true)
        }
        if (pickupScreen && phase == Tracker.Phase.NONE) {
            val now = System.currentTimeMillis()
            val v = lastVerdict?.takeIf { now - lastVerdictAt < 5 * 60_000 }
            tripKey = lastOfferKey ?: texts.firstOrNull { it.startsWith("₺") }
            Tracker.onJobAccepted(this, v)
            cancelSeen = false
            cancelAccept()
            h.removeCallbacks(idleReset)
            var amortized = false
            if (v != null) {
                amortized = prefs.addJob(v.offer.passengerTl, v.offer.bonusTl, v.offer.totalKm)
                lastVerdict = null
            }
            if (amortized) {
                Recorder.log(this, "PAKET", prefs.pkgSummary())
                h.postDelayed({ speaker?.say("Tebrikler, Martı paketi çıkarıldı. Bundan sonrası cebine.") }, 2500)
            }
            Recorder.log(this, "YOLCULUK", "Kabul edildi · ${v?.summary() ?: "teklif bilgisi yok"}")
            Recorder.tree(this, root, pkg, "yolculuk_basladi")
            Recorder.shot(this, pkg, "yolculuk_basladi")
            bubble?.setMode(Bubble.Mode.BUSY, "YOLCUYA")
            speaker?.say("İş kabul edildi.")
            afterAccept()
            return
        }

        // Kod girildikten sonra: yolcuyu bırakma aşaması
        val dropScreen = texts.any { it.contains("bırak", true) } &&
            texts.none { it.contains("adresten al", true) } &&
            texts.any { it.equals("Yol Tarifi", true) }
        if (dropScreen && phase == Tracker.Phase.PICKUP) {
            Tracker.onPickedUp(this)
            Recorder.log(this, "YOLCULUK", "Yolcu alındı, varış aşaması")
            Recorder.tree(this, root, pkg, "varis_asamasi")
            Recorder.shot(this, pkg, "varis_asamasi")
            bubble?.setMode(Bubble.Mode.BUSY, "VARIŞA")
            if (Features.MARTI_AUTOMATION && prefs.autoRoute) h.postDelayed({ pressRoute() }, 1000)
        }

        // Kod ekranı: şimdilik sadece kayıt
        if (texts.any { it.contains("kod", true) } && phase == Tracker.Phase.PICKUP) {
            Recorder.tree(this, root, pkg, "kod_ekrani")
            Recorder.shot(this, pkg, "kod_ekrani")
        }
    }

    private fun afterAccept() {
        if (!Features.MARTI_AUTOMATION) {
            h.postDelayed({ speaker?.say("Yolcuyu ara.") }, 1500); return
        }
        if (prefs.autoRoute) {
            callAfterNav = prefs.autoCall
            h.postDelayed({ pressRoute() }, 1200)
        } else if (prefs.autoCall) {
            h.postDelayed({ pressCall() }, 1200)
        } else {
            h.postDelayed({ speaker?.say("Yolcuyu ara.") }, 1500)
        }
    }

    private fun pressRoute() {
        val root = rootInActiveWindow ?: return
        if (clickByText(root, "Yol Tarifi")) {
            mapsStartUntil = System.currentTimeMillis() + 20_000
            Recorder.log(this, "ASISTAN", "Yol Tarifi'ne basıldı")
        } else {
            Recorder.log(this, "ASISTAN", "Yol Tarifi butonu bulunamadı")
        }
    }

    private fun tryStartNav(root: AccessibilityNodeInfo) {
        if (!Features.MARTI_AUTOMATION || !prefs.autoStartNav) return
        val ok = clickByText(root, "Başla", exact = true) || clickByText(root, "Başlat", exact = true) ||
            clickByText(root, "Start", exact = true)
        if (!ok) return
        mapsStartUntil = 0L
        Recorder.log(this, "ASISTAN", "Haritalar'da Başla'ya basıldı")
        h.postDelayed({ Recorder.shot(this, MAPS, "navigasyon") }, 1500)
        if (prefs.bringMartiBack) {
            h.postDelayed({ bringMarti() }, 3000)
        }
        if (callAfterNav) {
            callAfterNav = false
            h.postDelayed({ bringMarti(); h.postDelayed({ pressCall() }, 1500) }, 4500)
        }
    }

    private fun bringMarti() {
        val p = prefs.martiPackage.ifBlank { return }
        val i = packageManager.getLaunchIntentForPackage(p) ?: return
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try {
            startActivity(i)
            Recorder.log(this, "ASISTAN", "Martı öne getirildi")
        } catch (e: Exception) {
            Recorder.log(this, "ASISTAN", "Martı öne getirilemedi: ${e.message}")
        }
    }

    private fun pressCall() {
        val root = rootInActiveWindow ?: return
        if (clickByText(root, "Yolcuyu ara") || clickByText(root, "Yolcuyu Ara")) {
            dialPendingUntil = System.currentTimeMillis() + 15_000
            speakerUntil = System.currentTimeMillis() + 60_000
            speaker?.say("Yolcu aranıyor.")
            Recorder.log(this, "ASISTAN", "Yolcuyu ara'ya basıldı")
        } else {
            Recorder.log(this, "ASISTAN", "Yolcuyu ara butonu bulunamadı")
            speaker?.say("Yolcuyu ara.")
        }
    }

    private fun placeCall(number: String) {
        dialPendingUntil = 0L
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            Recorder.log(this, "ASISTAN", "Arama izni yok")
            return
        }
        Recorder.log(this, "ASISTAN", "Aranıyor: $number")
        try {
            startActivity(
                Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
                    .putExtra(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, prefs.callOnSpeaker)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            speakerUntil = System.currentTimeMillis() + 60_000
        } catch (e: Exception) {
            Recorder.log(this, "ASISTAN", "Arama başlatılamadı: ${e.message}")
        }
    }

    /** Aktif aramanın sesini telefon hoparlörüne alır (Android Auto / Bluetooth yerine). */
    @Suppress("DEPRECATION")
    private fun forceSpeaker(tag: String) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val spk = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                val ok = spk != null && am.setCommunicationDevice(spk)
                Recorder.log(this, "ARAMA", "Hoparlöre alma $tag: ${if (ok) "tamam" else "olmadı"} (önceki: ${am.communicationDevice?.type})")
                if (!ok) am.isSpeakerphoneOn = true
            } else {
                am.isSpeakerphoneOn = true
                Recorder.log(this, "ARAMA", "Hoparlöre alma $tag (eski yöntem)")
            }
        } catch (e: Exception) {
            Recorder.log(this, "ARAMA", "Hoparlöre alınamadı: ${e.message}")
        }
    }

    // ------------------------------------------------------------------ yardımcılar

    /** Ağacı kendimiz geziyoruz: Martı'nın butonları (Compose) yazıyı sadece açıklamada tutuyor,
     *  findAccessibilityNodeInfosByText bunları her zaman bulmuyor. */
    private fun findNodeWhere(
        node: AccessibilityNodeInfo?, depth: Int = 0, match: (String) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 40) return null
        val t = node.text?.toString()?.trim()
        val d = node.contentDescription?.toString()?.trim()
        if ((t != null && match(t)) || (d != null && match(d))) return node
        for (i in 0 until node.childCount) {
            findNodeWhere(node.getChild(i), depth + 1, match)?.let { return it }
        }
        return null
    }

    private fun findNode(root: AccessibilityNodeInfo, text: String, exact: Boolean = false): AccessibilityNodeInfo? =
        findNodeWhere(root) { it.equals(text, true) }
            ?: if (exact) null else findNodeWhere(root) { it.contains(text, true) }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        var d = 0
        while (cur != null && !cur.isClickable && d < 6) { cur = cur.parent; d++ }
        return cur?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun clickByText(root: AccessibilityNodeInfo, text: String, exact: Boolean = false): Boolean {
        val n = findNode(root, text, exact) ?: return false
        return clickNode(n)
    }

    private fun onBubbleTap() {
        if (pendingAccept != null) {
            cancelAccept()
            speaker?.say("Kabul iptal.")
            Recorder.log(this, "ASISTAN", "Otomatik kabul baloncuktan iptal edildi")
            showIdle()
            return
        }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun showIdle() {
        if (phase != Tracker.Phase.NONE) return
        bubble?.setMode(Bubble.Mode.IDLE)
    }

    private fun isDialer(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p.contains("dialer") || p.contains("incall") || p.contains("telecom") ||
            (p.contains("contacts") && p.contains("samsung"))
    }

    private fun rememberPackage(pkg: String) {
        if (recentPackages.firstOrNull() == pkg) return
        recentPackages.remove(pkg)
        recentPackages.addFirst(pkg)
        while (recentPackages.size > 10) recentPackages.removeLast()
        prefs.lastPackages = recentPackages.joinToString("\n")
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        bubble?.hide()
        speaker?.shutdown()
        super.onDestroy()
    }

    companion object {
        const val MAPS = "com.google.android.apps.maps"
        @Volatile var instance: MartiAccessibilityService? = null
    }
}
