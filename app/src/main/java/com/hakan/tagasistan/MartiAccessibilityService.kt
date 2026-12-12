package com.hakan.tagasistan

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.roundToInt

/**
 * TAG Asistan'ın beyni.
 *  - Martı teklif ekranını okur, kârlı / makul / zarar diye söyler.
 *  - Yolculuğu baştan sona izler: kabul, yolcu alındı, bitti (gerçek tutarla), iptal, sıradaki iş.
 *  - Güvenli otomatik kabul: geri sayım, kullanıcı dokunursa karışmaz, teklif değiştiyse basmaz.
 *  - Perde modu: Martı'nın üstünü sade bir ekranla örter, işleri alttan yapar.
 *  - Martı "Yolculuk Talebi" bildiriminde ekranı uyandırır ve teklifi öne getirir.
 *  - Kayıt tutucuya her şeyi yazar.
 */
class MartiAccessibilityService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private var bubble: Bubble? = null
    private var cover: Cover? = null
    private val h = Handler(Looper.getMainLooper())

    private var lastScanAt = 0L

    // --- teklif
    private var lastOfferKey: String? = null
    private var lastOfferAt = 0L
    private var lastVerdict: Verdict? = null
    private var lastVerdictAt = 0L
    private var offerVisible = false
    private var offerVerdict: Verdict? = null
    private var offerQueued = false
    private var skippedKey: String? = null
    private var unreadableOfferAt = 0L

    // --- otomatik kabul
    private var pendingAccept: Runnable? = null
    private var pendingAcceptKey: String? = null
    private var acceptAt = 0L
    private var lastUserTouchAt = 0L
    private var ourClickAt = 0L

    // --- yolculuk
    private val phase get() = Tracker.phase
    private var queuedSet = false
    private var queued: Verdict? = null
    private var cancelAt = 0L
    private var codeSeenAt = 0L
    private var lastFinishAt = 0L
    private var tripPassenger: String? = null
    private var tripFare: Double? = null
    private var pickupInfo = ""
    private var dropInfo = ""

    // --- perde
    private var peekUntil = 0L
    private var martiNeedsUser = false
    private var todayCache: String = ""
    private var todayAt = 0L
    private val coverRefresh = Runnable { refreshCover() }

    // --- haritalar / arama
    private var mapsStartUntil = 0L
    private var lastMapsNavAt = 0L
    private var backToMapsPending = false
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
        cover = Cover(this) { peek() }
        applyPrefs()
        Recorder.log(this, "ASISTAN", "Servis başladı · ${BuildConfigInfo.version(this)}")
    }

    /** Baloncuk ve perde sadece vardiya açıkken görünür. */
    fun applyPrefs() {
        h.post {
            if (prefs.bubble && KeepAwakeService.running) { bubble?.show(); showIdle() } else bubble?.hide()
            refreshCover()
        }
    }

    // ------------------------------------------------------------------ olaylar

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            scheduleCover(); return
        }
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        rememberPackage(pkg)
        val isMarti = prefs.matchesPackage(pkg)
        val isMaps = pkg == MAPS
        val isDialer = isDialer(pkg)
        val isBank = Recorder.isBank(pkg)
        val watched = isMarti || isMaps || isDialer || isBank

        if (Updater.waitingForBlocker() && pkg.contains("settings", true)) {
            checkAutoBlocker(pkg)
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                handleNotification(event, pkg, isMarti, watched); return
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val now = System.currentTimeMillis()
                if (isMarti && now - ourClickAt > 1500) onUserTouchMarti(now)
                if (isMarti && event.text.joinToString(" ").contains("Yolcuyu ara", true)) {
                    speakerUntil = now + 60_000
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
        scheduleCover()

        val stateChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val now = System.currentTimeMillis()
        if (!stateChanged && now - lastScanAt < 400) return
        lastScanAt = now

        val root = rootOf(pkg) ?: return
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        if (texts.isEmpty()) return
        Recorder.texts(this, pkg, texts)

        when {
            isMaps -> {
                if (stateChanged) { Recorder.tree(this, root, pkg, "harita"); shot(pkg, "harita") }
                if (texts.any { it.contains("Kalan mesafe", true) || it.contains("hedefinize varacaksınız", true) }) {
                    lastMapsNavAt = now
                }
                if (now < mapsStartUntil && topPackage() == MAPS) tryStartNav(root)
            }
            isDialer -> {
                if (stateChanged) shot(pkg, "arama")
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
                if (stateChanged) { Recorder.tree(this, root, pkg, "marti"); shot(pkg, "marti") }
                val offer = OfferParser.parse(texts)
                if (offer != null) onOffer(offer, root, pkg) else checkTrip(root, texts, pkg)
                scheduleCover()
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

    private fun textsOf(root: AccessibilityNodeInfo?): List<String> {
        val out = ArrayList<String>()
        collect(root, out, 0)
        return out
    }

    /** Ekran görüntüsü: perde açıkken alınmaz (perdenin resmini çekerdi). */
    private fun shot(pkg: String, reason: String) {
        if (cover?.isShown == true) return
        Recorder.shot(this, pkg, reason)
    }

    // ------------------------------------------------------------------ pencereler

    /** En üstteki uygulama penceresinin paketi (perde, baloncuk, sistem çubukları hariç). */
    private fun topPackage(): String? {
        try {
            val app = windows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .maxByOrNull { it.layer }
            val p = app?.root?.packageName?.toString()
            if (p != null) return p
        } catch (_: Exception) {}
        return rootInActiveWindow?.packageName?.toString()
    }

    /** Verilen paketin en üstteki penceresinin kökü. Perdeye dokunulurken de Martı'yı bulur. */
    private fun rootOf(pkg: String?): AccessibilityNodeInfo? {
        if (pkg.isNullOrBlank()) return null
        try {
            val r = windows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { it.layer }
                .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName?.toString() == pkg } }
            if (r != null) return r
        } catch (_: Exception) {}
        return rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg }
    }

    private fun martiRoot(): AccessibilityNodeInfo? = rootOf(prefs.martiPackage)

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

        val isRequest = title.contains("Yolculuk Talebi", true) || text.contains("yolculuk talebi", true)
        if (isMarti && isRequest && KeepAwakeService.running) {
            wakeScreen()
            if (isLocked()) speaker?.say("Yeni talep var. Telefonun kilidini aç.")
        }

        if (isMarti && Features.MARTI_AUTOMATION && prefs.openOfferNotification && isRequest) {
            if (topPackage() == MAPS) backToMapsPending = true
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

    /** Ekran kapalıysa kısa süreliğine açar. */
    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (pm.isInteractive) return
            pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "TagAsistan:talep"
            ).acquire(15_000)
            Recorder.log(this, "ASISTAN", "Talep geldi, ekran uyandırıldı")
        } catch (e: Exception) {
            Recorder.log(this, "ASISTAN", "Ekran uyandırılamadı: ${e.message}")
        }
    }

    private fun isLocked(): Boolean = try {
        (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
    } catch (_: Exception) { false }

    // ------------------------------------------------------------------ teklif

    private fun keyOf(o: Offer) = "${o.fareTl}|${o.pickupKm}|${o.tripKm}"

    private fun onOffer(offer: Offer, root: AccessibilityNodeInfo, pkg: String) {
        val key = keyOf(offer)
        val now = System.currentTimeMillis()
        offerVisible = true
        martiNeedsUser = false
        if (key == lastOfferKey && now - lastOfferAt < 90_000) return
        lastOfferKey = key
        lastOfferAt = now
        skippedKey = null

        val v = OfferParser.evaluate(offer, prefs)
        val queuedNow = phase != Tracker.Phase.NONE
        Tracker.onOffer(this)
        lastVerdict = v
        lastVerdictAt = now
        offerVerdict = v
        offerQueued = queuedNow
        prefs.lastOffer = (if (queuedNow) "Sıradaki · " else "") + v.summary()
        Recorder.log(this, "TEKLİF", (if (queuedNow) "[sıradaki] " else "") + v.summary() +
            " · yolcudan ${offer.passengerTl.roundToInt()} + bonus ${offer.bonusTl.roundToInt()}")
        Recorder.tree(this, root, pkg, "teklif")
        shot(pkg, "teklif")

        val mode = when (v.level) {
            Verdict.Level.GOOD -> Bubble.Mode.GOOD
            Verdict.Level.OK -> Bubble.Mode.OK
            Verdict.Level.BAD -> Bubble.Mode.BAD
        }
        bubble?.setMode(mode)
        h.removeCallbacks(idleReset)
        h.postDelayed(idleReset, 25_000)

        // Otomatik kabul kuralları
        cancelAccept()
        var why: String? = null
        if (!Features.MARTI_AUTOMATION || !prefs.autoAccept) why = "kapalı"
        else if (!KeepAwakeService.running) why = "vardiya kapalı"
        else if (v.level == Verdict.Level.BAD) why = "zarar iş"
        else if (queuedNow && !prefs.autoAcceptQueued) why = "sıradaki iş (ayar kapalı)"
        else if (now - lastUserTouchAt < 5000) why = "ekrana sen dokunuyordun"
        val auto = why == null
        if (!auto && prefs.autoAccept) Recorder.log(this, "ASISTAN", "Otomatik kabul yapılmadı: $why")

        if (prefs.speakOffers) speaker?.say(v.speech(queuedNow) + if (auto) " Kabul ediyorum." else "")
        if (auto) scheduleAccept(mode, key)

        // Navigasyondayken gelen sıradaki teklif: karar verilince Haritalar'a dön
        if (queuedNow && now - lastMapsNavAt < 5 * 60_000) backToMapsPending = true
        if (backToMapsPending) {
            h.removeCallbacks(backToMapsTimeout)
            h.postDelayed(backToMapsTimeout, 30_000)
        }
    }

    private val backToMapsTimeout = Runnable { backToMaps() }

    private fun scheduleAccept(mode: Bubble.Mode, key: String) {
        cancelAccept()
        bubble?.setMode(mode)
        val delay = (prefs.acceptDelaySec * 1000).toLong().coerceIn(1000L, 10_000L)
        val scheduledAt = System.currentTimeMillis()
        val r = Runnable {
            pendingAccept = null
            pendingAcceptKey = null
            if (lastUserTouchAt > scheduledAt) {
                Recorder.log(this, "ASISTAN", "Otomatik kabul iptal: sen dokundun")
            } else {
                doAccept(key)
            }
            scheduleCover()
        }
        pendingAccept = r
        pendingAcceptKey = key
        acceptAt = scheduledAt + delay
        h.postDelayed(r, delay)
        Recorder.log(this, "ASISTAN", "Otomatik kabul ${delay / 1000.0} sn sonra")
        scheduleCover()
    }

    private fun cancelAccept() {
        pendingAccept?.let { h.removeCallbacks(it) }
        pendingAccept = null
        pendingAcceptKey = null
    }

    private fun findAcceptNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? =
        root?.let { findNodeWhere(it) { s -> OfferParser.isAcceptLabel(s) } }

    /** [expectedKey] verilirse ekrandaki teklif hâlâ o mu diye bakar; değiştiyse basmaz. */
    private fun doAccept(expectedKey: String?) {
        val root = martiRoot()
        if (expectedKey != null) {
            val now = OfferParser.parse(textsOf(root))
            if (now == null || keyOf(now) != expectedKey) {
                Recorder.log(this, "ASISTAN", "Teklif değişti ya da kapandı, kabul edilmedi")
                return
            }
        }
        val node = findAcceptNode(root)
        if (node == null) {
            Recorder.log(this, "ASISTAN", "Kabul et butonu bulunamadı (teklif kapanmış olabilir)")
            return
        }
        if (clickNode(node)) {
            Recorder.log(this, "ASISTAN", "Kabul et'e basıldı")
            // Hâlâ teklif ekranındaysak buton kaydırmalıdır: kaydırarak dene
            h.postDelayed({
                val again = findAcceptNode(martiRoot())
                if (again != null) swipeNode(again, "Kabul")
            }, 1200)
        } else {
            swipeNode(node, "Kabul")
        }
    }

    private fun swipeNode(node: AccessibilityNodeInfo, what: String) {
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
        cover?.passThrough(1500)
        ourClickAt = System.currentTimeMillis()
        Recorder.log(this, "ASISTAN", "$what kaydırması yapılıyor $r")
        dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Recorder.log(this@MartiAccessibilityService, "ASISTAN", "$what kaydırması tamamlandı")
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                Recorder.log(this@MartiAccessibilityService, "ASISTAN", "$what kaydırması iptal oldu")
            }
        }, null)
    }

    private fun onUserTouchMarti(now: Long) {
        lastUserTouchAt = now
        if (pendingAccept != null) {
            cancelAccept()
            Recorder.log(this, "ASISTAN", "Martı'ya dokundun, otomatik kabul iptal")
        }
        if (now < peekUntil) {
            peekUntil = now + PEEK_MS
            h.removeCallbacks(coverRefresh)
            h.postDelayed(coverRefresh, PEEK_MS + 100)
        }
    }

    // ------------------------------------------------------------------ yolculuk

    private fun isTripScreen(t: List<String>) = t.any {
        it.contains("Ödeme Yöntemi", true) || it.contains("Devam Eden Yolculuk", true) ||
            it.equals("Kodu Gir", true) || it.equals("Adresteyim", true)
    }

    private fun isIdleScreen(t: List<String>) =
        t.any {
            it.contains("Yolcu aranıyor", true) || it.contains("Yol arkadaşı aranıyor", true) ||
                it.contains("Değerlendirilmemiş", true)
        } || (t.any { it.equals("Müsait", true) } && t.any { it.equals("Meşgul", true) })

    /** Selfie / kamera gibi Martı'nın senin görmen gereken ekranları. */
    private fun needsUser(t: List<String>) = t.any {
        it.contains("Selfie çek", true) || it.contains("Kendin olduğunu doğrula", true) ||
            it.contains("Fotoğraf çek", true) || it.contains("Yolculuğa Hazırım", true) ||
            it.contains("Yeniden çek", true) || it.equals("Kullan", true)
    }

    /** "İ. Ç.(4.63 ★)\n₺600" → "İÇ" (sohbet ekranındaki "İ. Ç. (4.63 ★)" ile aynı çıkar). */
    private fun passengerKey(t: List<String>): String? =
        t.firstOrNull { it.contains("★") && it.contains("(") }
            ?.substringBefore("(")?.replace(".", "")?.replace(" ", "")?.takeIf { it.isNotBlank() }

    private val tl = Regex("""₺\s*([\d.]+)(?:,(\d{1,2}))?""")

    private fun moneyIn(s: String): Double? =
        tl.find(s)?.let { m ->
            val whole = m.groupValues[1].replace(".", "").toDoubleOrNull() ?: return null
            val frac = m.groupValues[2]
            if (frac.isEmpty()) whole else whole + ("0.$frac").toDouble()
        }

    private fun tripFareOf(t: List<String>): Double? {
        val i = t.indexOfFirst { it.contains("★") && it.contains("(") }
        if (i < 0) return null
        return moneyIn(t[i]) ?: t.getOrNull(i + 1)?.let { moneyIn(it) }
    }

    /** "Yolculuk sona erdi … Yolculuk Tutarı | ₺600" */
    private fun finalFareOf(t: List<String>): Double? {
        val i = t.indexOfFirst { it.contains("Yolculuk Tutarı", true) }
        if (i >= 0) {
            moneyIn(t[i])?.let { return it }
            t.drop(i + 1).take(3).firstNotNullOfOrNull { moneyIn(it) }?.let { return it }
        }
        return t.firstNotNullOfOrNull { s -> if (s.trim().startsWith("₺")) moneyIn(s) else null }
    }

    private fun readLegs(t: List<String>) {
        val legs = t.withIndex().filter { it.value.contains("uzaklıkta", true) }
        legs.getOrNull(0)?.let { pickupInfo = it.value + " · " + (t.getOrNull(it.index + 1) ?: "") }
        legs.getOrNull(1)?.let { dropInfo = it.value + " · " + (t.getOrNull(it.index + 1) ?: "") }
    }

    private fun checkTrip(root: AccessibilityNodeInfo, texts: List<String>, pkg: String) {
        val now = System.currentTimeMillis()
        offerVisible = false
        martiNeedsUser = needsUser(texts)

        // Teklif ekranı ama okunamadı: perdeyi kaldır ki sen görebil
        if (OfferParser.isOfferScreen(texts)) {
            martiNeedsUser = true
            if (now - unreadableOfferAt > 20_000) {
                unreadableOfferAt = now
                Recorder.log(this, "ASISTAN", "Teklif ekranı okunamadı, Martı gösteriliyor")
                speaker?.say("Teklif var, okuyamadım. Ekrana bak.")
            }
            return
        }

        // Kabulden sonra çıkan "Yolculuk Tercihleri" penceresi: perde açıkken kendimiz kapatalım
        if (cover?.isShown == true && texts.any { it.contains("Bu tercihlere uyum", true) }) {
            val prefsTxt = texts.filter { it.contains("\n") && !it.contains("Tercih Yok", true) }
            if (prefsTxt.isNotEmpty()) {
                Recorder.log(this, "YOLCULUK", "Yolcu tercihi: " + prefsTxt.joinToString(" · ") { it.replace("\n", ": ") })
                speaker?.say("Yolcu tercihi var: " + prefsTxt.joinToString(", ") { it.replace("\n", " ") })
            }
            if (clickByText(root, "Tamam", exact = true)) Recorder.log(this, "ASISTAN", "Yolculuk Tercihleri kapatıldı")
        }

        // Sıradaki iş düştü
        if (queuedSet && texts.any { it.contains("talep artık geçerli değil", true) }) {
            queuedSet = false
            queued = null
            Recorder.log(this, "YOLCULUK", "Sıradaki talep artık geçerli değil")
            speaker?.say("Sıradaki iş düştü.")
        }
        // Sıradaki iş alındı (ilk kez ya da düşenin yerine yenisi)
        val freshVerdict = lastVerdict?.takeIf { now - lastVerdictAt < 3 * 60_000 }
        if (phase != Tracker.Phase.NONE && texts.any { it.contains("sıraya alındı", true) } &&
            (!queuedSet || freshVerdict != null)
        ) {
            queuedSet = true
            queued = freshVerdict ?: queued
            lastVerdict = null
            cancelAccept()
            Recorder.log(this, "YOLCULUK", "Sıradaki iş alındı · ${queued?.summary() ?: "teklif bilgisi yok"}")
            speaker?.say("Sıradaki iş alındı.")
            if (backToMapsPending) h.postDelayed({ backToMaps() }, 2500)
        }
        if (texts.any { it.contains("neden iptal", true) }) cancelAt = now
        if (texts.any { it.contains("Yolculuk Doğrulaması", true) }) codeSeenAt = now

        // 1) Bitti
        if (texts.any { it.contains("Yolculuk sona erdi", true) }) {
            if (now - lastFinishAt > 45_000) {
                lastFinishAt = now
                finishJob(finalFareOf(texts) ?: tripFare, "Bitti")
                Recorder.tree(this, root, pkg, "yolculuk_bitti")
            }
            return
        }

        val trip = isTripScreen(texts)
        val passenger = if (trip) passengerKey(texts) else null

        // 2) Yolcu değişti: önceki iş bitti ya da iptal edildi, sıradaki başladı
        if (trip && phase != Tracker.Phase.NONE && passenger != null &&
            tripPassenger != null && passenger != tripPassenger
        ) {
            val cancelled = now - cancelAt < 120_000
            if (cancelled) cancelJob() else finishJob(tripFare, "Bitti (yolcu değişti)")
            if (phase == Tracker.Phase.NONE) startJob(queued, "Sıradaki iş başladı")
            queued = null; queuedSet = false
        }

        // 3) Boşta: iş varsa kapanmış demektir
        if (!trip && phase != Tracker.Phase.NONE && isIdleScreen(texts)) {
            if (now - cancelAt < 120_000) cancelJob()
            else finishJob(tripFare, "Bitti (bitiş ekranı görülmedi)")
            queued = null; queuedSet = false
            return
        }

        // 4) Yeni kabul
        if (trip && phase == Tracker.Phase.NONE && now - lastFinishAt > 8000) {
            val v = lastVerdict?.takeIf { now - lastVerdictAt < 5 * 60_000 }
            startJob(v, "Kabul edildi")
            Recorder.tree(this, root, pkg, "yolculuk_basladi")
            shot(pkg, "yolculuk_basladi")
            speaker?.say("İş kabul edildi.")
            afterAccept()
        }

        if (trip) {
            if (passenger != null) tripPassenger = passenger
            tripFareOf(texts)?.let { tripFare = it }
            readLegs(texts)
        }

        // 5) Kod girildi → yolcu araçta
        if (trip && phase == Tracker.Phase.PICKUP) {
            val afterCode = now - codeSeenAt < 15 * 60_000 &&
                texts.none { it.startsWith("İptal Et", true) || it.equals("Kodu Gir", true) || it.equals("Adresteyim", true) }
            val planner = texts.any { it.contains("adrese bırak", true) } && texts.none { it.contains("adresten al", true) }
            if (afterCode || planner) {
                Tracker.onPickedUp(this)
                Recorder.log(this, "YOLCULUK", "Yolcu alındı, varış aşaması")
                Recorder.tree(this, root, pkg, "varis_asamasi")
                bubble?.setMode(Bubble.Mode.BUSY)
                if (Features.MARTI_AUTOMATION && prefs.autoRoute) h.postDelayed({ pressRoute() }, 1000)
            }
        }

        if (texts.any { it.contains("Yolculuk Doğrulaması", true) }) {
            Recorder.tree(this, root, pkg, "kod_ekrani")
        }
    }

    private fun startJob(v: Verdict?, why: String) {
        Tracker.onJobAccepted(this, v)
        lastVerdict = null
        cancelAt = 0L
        codeSeenAt = 0L
        tripPassenger = null
        tripFare = v?.offer?.passengerTl
        pickupInfo = ""; dropInfo = ""
        cancelAccept()
        h.removeCallbacks(idleReset)
        bubble?.setMode(Bubble.Mode.BUSY)
        Recorder.log(this, "YOLCULUK", "$why · ${v?.summary() ?: "teklif bilgisi yok"}")
        scheduleCover()
    }

    private fun finishJob(fare: Double?, why: String) {
        if (phase == Tracker.Phase.NONE) {
            // Kabulü kaçırmışız (ekran kapalıydı vs.): yine de işi say
            Tracker.onJobAccepted(this, null)
        }
        val amortized = Tracker.onJobEnded(this, false, fare)
        Recorder.log(this, "YOLCULUK", "$why · tutar ${fare?.roundToInt() ?: "?"} TL")
        speaker?.say(if (fare != null) "İş bitti. ${fare.roundToInt()} lira." else "İş bitti.")
        if (amortized) {
            Recorder.log(this, "PAKET", prefs.pkgSummary())
            h.postDelayed({ speaker?.say("Tebrikler, Martı paketi çıkarıldı. Bundan sonrası cebine.") }, 2500)
        }
        resetTrip()
        if (queuedSet) {
            val v = queued
            queued = null; queuedSet = false
            startJob(v, "Sıradaki iş başladı")
            h.postDelayed({ speaker?.say("Sıradaki işe geçiliyor.") }, 1800)
            afterAccept()
        }
        showIdle()
    }

    private fun cancelJob() {
        Tracker.onJobEnded(this, true)
        Recorder.log(this, "YOLCULUK", "İptal edildi")
        resetTrip()
        showIdle()
    }

    private fun resetTrip() {
        tripPassenger = null
        tripFare = null
        cancelAt = 0L
        codeSeenAt = 0L
        pickupInfo = ""; dropInfo = ""
        scheduleCover()
    }

    private fun afterAccept() {
        if (!Features.MARTI_AUTOMATION) return
        if (prefs.autoRoute) {
            callAfterNav = prefs.autoCall
            h.postDelayed({ pressRoute() }, 1200)
        } else if (prefs.autoCall) {
            h.postDelayed({ pressCall() }, 1200)
        }
    }

    // ------------------------------------------------------------------ Martı'daki işlemler

    private fun pressRoute() {
        val root = martiRoot() ?: return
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
        lastMapsNavAt = System.currentTimeMillis()
        Recorder.log(this, "ASISTAN", "Haritalar'da Başla'ya basıldı")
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
        launch(p, "Martı")
    }

    /** Navigasyon sürerken gelen teklif bitince Haritalar'a geri döner. */
    private fun backToMaps() {
        h.removeCallbacks(backToMapsTimeout)
        if (!backToMapsPending) return
        backToMapsPending = false
        if (System.currentTimeMillis() - lastMapsNavAt > 10 * 60_000) return
        if (topPackage() == MAPS) return
        launch(MAPS, "Haritalar")
    }

    private fun launch(p: String, name: String) {
        val i = packageManager.getLaunchIntentForPackage(p) ?: return
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try {
            startActivity(i)
            Recorder.log(this, "ASISTAN", "$name öne getirildi")
        } catch (e: Exception) {
            Recorder.log(this, "ASISTAN", "$name öne getirilemedi: ${e.message}")
        }
    }

    private fun clickCallNode(root: AccessibilityNodeInfo): Boolean {
        if (!clickByText(root, "Yolcuyu ara", exact = true)) return false
        dialPendingUntil = System.currentTimeMillis() + 15_000
        speakerUntil = System.currentTimeMillis() + 60_000
        speaker?.say("Aranıyor.")
        Recorder.log(this, "ASISTAN", "Yolcuyu ara'ya basıldı")
        return true
    }

    /** Alt paneldeki adsız ikonlar (sağ taraf): iletişim ve planlayıcı. */
    private fun sheetIcons(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val sheet = findNodeBy(root) { n ->
            val d = n.contentDescription?.toString()?.trim() ?: ""
            d == "TAG" || d.startsWith("TAG\n")
        } ?: return emptyList()
        val half = resources.displayMetrics.widthPixels / 2
        val out = ArrayList<AccessibilityNodeInfo>()
        for (i in 0 until sheet.childCount) {
            val c = sheet.getChild(i) ?: continue
            val r = Rect(); c.getBoundsInScreen(r)
            if (c.isClickable && c.text.isNullOrBlank() && c.contentDescription.isNullOrBlank() && r.left > half) out += c
        }
        return out.sortedBy { val r = Rect(); it.getBoundsInScreen(r); r.left }
    }

    private fun pressCall() {
        val root = martiRoot() ?: return
        if (clickCallNode(root)) return
        tryIconForCall(sheetIcons(root), 0)
    }

    private fun tryIconForCall(icons: List<AccessibilityNodeInfo>, i: Int) {
        if (i >= icons.size) {
            Recorder.log(this, "ASISTAN", "Yolcuyu ara butonu bulunamadı")
            speaker?.say("Arama düğmesini bulamadım.")
            peek()
            return
        }
        clickNode(icons[i])
        h.postDelayed({
            val r = martiRoot()
            if (r == null || !clickCallNode(r)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                h.postDelayed({
                    val again = martiRoot()?.let { sheetIcons(it) } ?: emptyList()
                    tryIconForCall(again, i + 1)
                }, 700)
            }
        }, 900)
    }

    private fun pressArrived() {
        val root = martiRoot() ?: return
        if (clickByText(root, "Adresteyim", exact = true)) {
            Recorder.log(this, "ASISTAN", "Adresteyim'e basıldı")
            speaker?.say("Adrestesin bilgisi gönderildi.")
        } else {
            Recorder.log(this, "ASISTAN", "Adresteyim butonu bulunamadı")
            speaker?.say("Adresteyim düğmesi yok.")
        }
    }

    private fun askCode() {
        cover?.showKeypad("KODU GİR") { code ->
            if (code.length == 4) enterCode(code)
            scheduleCover()
        }
    }

    private fun enterCode(code: String) {
        val r = martiRoot() ?: return codeFail("Martı bulunamadı")
        val edit = findNodeBy(r) { it.isEditable }
        if (edit != null) { setCodeAndStart(edit, code); return }
        if (!clickByText(r, "Kodu Gir", exact = true)) return codeFail("Kodu Gir butonu yok")
        h.postDelayed({
            val e = martiRoot()?.let { root -> findNodeBy(root) { it.isEditable } }
            if (e == null) codeFail("Kod kutusu açılmadı") else setCodeAndStart(e, code)
        }, 1100)
    }

    private fun setCodeAndStart(edit: AccessibilityNodeInfo, code: String) {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, code)
        }
        ourClickAt = System.currentTimeMillis()
        val ok = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        Recorder.log(this, "ASISTAN", "Kod yazıldı: ${if (ok) "tamam" else "olmadı"}")
        if (!ok) return codeFail("Kod yazılamadı")
        h.postDelayed({
            val r = martiRoot()
            val start = r?.let { findNode(it, "Yolculuğu Başlat", exact = true) }
            if (start != null && clickNode(start)) {
                codeSeenAt = System.currentTimeMillis()
                Recorder.log(this, "ASISTAN", "Yolculuğu Başlat'a basıldı")
                speaker?.say("Kod girildi, yolculuk başladı.")
            } else {
                codeFail("Yolculuğu Başlat'a basılamadı")
            }
        }, 800)
    }

    private fun codeFail(why: String) {
        Recorder.log(this, "ASISTAN", "Kod girilemedi: $why")
        speaker?.say("Kodu kendin gir.")
        peek()
    }

    private fun pressFinish() {
        val root = martiRoot() ?: return
        val node = findNodeWhere(root) { s ->
            s.contains("bitir", true) && s.length <= 30 && !s.contains("emin", true)
        }
        if (node == null) {
            Recorder.log(this, "ASISTAN", "Bitir butonu bulunamadı")
            speaker?.say("Bitir düğmesini bulamadım.")
            peek()
            return
        }
        if (!clickNode(node)) swipeNode(node, "Bitir")
        Recorder.log(this, "ASISTAN", "Bitir'e basıldı")
        h.postDelayed({
            martiRoot()?.let {
                if (clickByText(it, "Evet", exact = true)) Recorder.log(this, "ASISTAN", "Bitirme onaylandı")
            }
        }, 1100)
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

    // ------------------------------------------------------------------ perde

    private fun scheduleCover() {
        h.removeCallbacks(coverRefresh)
        h.postDelayed(coverRefresh, 250)
    }

    /** Perdeyi 30 sn kaldırır; Martı'ya dokundukça süre uzar. */
    private fun peek() {
        peekUntil = System.currentTimeMillis() + PEEK_MS
        Recorder.log(this, "PERDE", "Alttaki uygulama gösteriliyor")
        refreshCover()
        h.removeCallbacks(coverRefresh)
        h.postDelayed(coverRefresh, PEEK_MS + 100)
    }

    private fun refreshCover() {
        val c = cover ?: return
        val now = System.currentTimeMillis()
        val want = Features.MARTI_AUTOMATION && prefs.cover && KeepAwakeService.running &&
            now >= peekUntil && !martiNeedsUser && prefs.matchesPackage(topPackage())
        if (!want) { c.hide(); return }
        c.show()
        c.render(coverState(now))
        // Geri sayım varken her saniye yenile
        if (pendingAccept != null) {
            h.removeCallbacks(coverRefresh)
            h.postDelayed(coverRefresh, 1000)
        }
    }

    private fun coverState(now: Long): Cover.State {
        val v = offerVerdict
        if (offerVisible && v != null && skippedKey != lastOfferKey) {
            val color = when (v.level) {
                Verdict.Level.GOOD -> Cover.GREEN
                Verdict.Level.OK -> Cover.YELLOW
                Verdict.Level.BAD -> Cover.RED
            }
            val left = ((acceptAt - now) / 1000.0).let { if (it < 0) 0.0 else it }
            val note = if (pendingAccept != null) "Otomatik kabul: ${Math.ceil(left).toInt()} sn · durdurmak için GEÇ" else ""
            return Cover.State(
                title = if (offerQueued) "SIRADAKİ İŞ" else "YENİ İŞ",
                big = "₺${v.offer.fareTl.roundToInt()}",
                bigColor = color,
                line = "${Verdict.fmtKm(v.offer.totalKm)} km · ${v.tlPerKm.roundToInt()} TL/km · net ~₺${v.netTl.roundToInt()}\n" +
                    v.label() + (v.offer.pickupKm?.let { " · alış ${Verdict.fmtKm(it)} km" } ?: ""),
                buttons = listOf(
                    Cover.Btn("KABUL", Cover.GREEN) { userAccept() },
                    Cover.Btn("GEÇ", Cover.GRAY) { userSkip() },
                ),
                note = note,
            )
        }
        val fare = tripFare?.let { "₺${it.roundToInt()}" } ?: "—"
        return when (phase) {
            Tracker.Phase.PICKUP -> Cover.State(
                title = "ALIŞ NOKTASINA",
                big = fare,
                bigColor = Cover.FG,
                line = pickupInfo,
                buttons = listOf(
                    Cover.Btn("Yol tarifi", Cover.BLUE) { pressRoute() },
                    Cover.Btn("Ara", Cover.BLUE) { pressCall() },
                    Cover.Btn("Adresteyim", Cover.GRAY) { pressArrived() },
                    Cover.Btn("Kod gir", Cover.GREEN) { askCode() },
                ),
                note = if (queuedSet) "Sıradaki iş var" else "",
            )
            Tracker.Phase.DROPOFF -> Cover.State(
                title = "VARIŞ NOKTASINA",
                big = fare,
                bigColor = Cover.FG,
                line = dropInfo,
                buttons = listOf(
                    Cover.Btn("Yol tarifi", Cover.BLUE) { pressRoute() },
                    Cover.Btn("Bitir", Cover.GREEN) { pressFinish() },
                ),
                note = if (queuedSet) "Sıradaki iş var" else "",
            )
            Tracker.Phase.NONE -> Cover.State(
                title = "BUGÜN",
                big = todayLine(now).substringBefore("\n"),
                bigColor = Cover.FG,
                line = todayLine(now).substringAfter("\n", ""),
                buttons = emptyList(),
            )
        }
    }

    private fun todayLine(now: Long): String {
        if (now - todayAt > 30_000 || todayCache.isEmpty()) {
            todayAt = now
            todayCache = try {
                val d = Reports.today(this)
                "₺${d.net.roundToInt()}\n${d.jobsDone} iş · ${String.format(java.util.Locale("tr", "TR"), "%.1f", d.gpsKm)} km"
            } catch (_: Exception) { "—\n" }
        }
        return todayCache
    }

    private fun userAccept() {
        lastUserTouchAt = System.currentTimeMillis()
        cancelAccept()
        Recorder.log(this, "ASISTAN", "Perdeden KABUL")
        doAccept(null)
        scheduleCover()
    }

    private fun userSkip() {
        lastUserTouchAt = System.currentTimeMillis()
        cancelAccept()
        skippedKey = lastOfferKey
        Recorder.log(this, "ASISTAN", "Perdeden GEÇ")
        speaker?.say("Geçildi.")
        if (backToMapsPending) backToMaps()
        refreshCover()
    }

    // ------------------------------------------------------------------ güncelleme (Otomatik Engelleyici)

    private fun checkAutoBlocker(pkg: String) {
        val root = rootOf(pkg) ?: return
        val label = findNodeWhere(root) { it.equals("Otomatik Engelleyici", true) || it.equals("Auto Blocker", true) }
            ?: return
        var p: AccessibilityNodeInfo? = label
        repeat(5) {
            p = p?.parent ?: return
            val sw = findNodeBy(p, maxDepth = 5) { it.isCheckable }
            if (sw != null) {
                if (!sw.isChecked) Updater.blockerOff(this)
                return
            }
        }
    }

    // ------------------------------------------------------------------ yardımcılar

    private fun findNodeBy(
        node: AccessibilityNodeInfo?, depth: Int = 0, maxDepth: Int = 40, match: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (node == null || depth > maxDepth) return null
        if (match(node)) return node
        for (i in 0 until node.childCount) {
            findNodeBy(node.getChild(i), depth + 1, maxDepth, match)?.let { return it }
        }
        return null
    }

    /** Ağacı kendimiz geziyoruz: Martı'nın butonları (Compose) yazıyı sadece açıklamada tutuyor,
     *  findAccessibilityNodeInfosByText bunları her zaman bulmuyor. */
    private fun findNodeWhere(node: AccessibilityNodeInfo?, match: (String) -> Boolean): AccessibilityNodeInfo? =
        findNodeBy(node) { n ->
            val t = n.text?.toString()?.trim()
            val d = n.contentDescription?.toString()?.trim()
            (t != null && match(t)) || (d != null && match(d))
        }

    private fun findNode(root: AccessibilityNodeInfo, text: String, exact: Boolean = false): AccessibilityNodeInfo? =
        findNodeWhere(root) { it.equals(text, true) }
            ?: if (exact) null else findNodeWhere(root) { it.contains(text, true) }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        var d = 0
        while (cur != null && !cur.isClickable && d < 6) { cur = cur.parent; d++ }
        ourClickAt = System.currentTimeMillis()
        return cur?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun clickByText(root: AccessibilityNodeInfo, text: String, exact: Boolean = false): Boolean {
        val n = findNode(root, text, exact) ?: return false
        return clickNode(n)
    }

    private fun onBubbleTap() {
        if (pendingAccept != null) {
            cancelAccept()
            lastUserTouchAt = System.currentTimeMillis()
            speaker?.say("Kabul iptal.")
            Recorder.log(this, "ASISTAN", "Otomatik kabul baloncuktan iptal edildi")
            showIdle()
            scheduleCover()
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
        cover?.hide()
        speaker?.shutdown()
        super.onDestroy()
    }

    companion object {
        const val MAPS = "com.google.android.apps.maps"
        const val PEEK_MS = 30_000L
        @Volatile var instance: MartiAccessibilityService? = null
    }
}
