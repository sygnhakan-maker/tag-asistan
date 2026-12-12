package com.hakan.tagasistan

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Martı TAG Sürücü ekranını okur.
 * - Keşif modunda ekrandaki yazıları kaydeder.
 * - Teklif ekranında (₺ tutar + "uzaklıkta" + "Kabul et") kâr/zarar hesaplayıp sesli söyler.
 * - Yolculuk başlayınca "yolcuyu ara" hatırlatır; ayar açıksa Martı'nın
 *   "Yolcuyu ara" butonuna basar ve açılan arama ekranındaki numarayı arar.
 * Teklifleri ASLA kabul etmez.
 */
class MartiAccessibilityService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private val handler = Handler(Looper.getMainLooper())

    private var lastScanAt = 0L
    private var lastOfferKey: String? = null
    private var lastOfferAt = 0L
    private var lastTripKey: String? = null
    private var dialPendingUntil = 0L
    private val recentPackages = ArrayDeque<String>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        speaker = Speaker(this)
        LogStore.note(this, "Servis başladı")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        rememberPackage(pkg)

        // Martı'nın "Yolcuyu ara" butonu telefon uygulamasını numarayla açar
        if (System.currentTimeMillis() < dialPendingUntil && isDialer(pkg)) {
            rootInActiveWindow?.let { root ->
                val texts = ArrayList<String>()
                collect(root, texts, 0)
                OfferParser.findDialNumber(texts)?.let { placeCall(it) }
            }
            return
        }

        if (!prefs.matchesPackage(pkg)) return

        val now = System.currentTimeMillis()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastScanAt < 400) return
        lastScanAt = now

        val root = rootInActiveWindow ?: return
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        if (texts.isEmpty()) return

        if (prefs.discoveryMode) LogStore.append(this, pkg, "ekran", texts)

        OfferParser.parse(texts)?.let { onOffer(it); return }
        checkTripStarted(root, texts)
    }

    private fun collect(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 40 || out.size > 400) return
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) out += t
        val d = node.contentDescription?.toString()?.trim()
        if (!d.isNullOrEmpty() && d != t) out += d
        for (i in 0 until node.childCount) collect(node.getChild(i), out, depth + 1)
    }

    private fun onOffer(offer: Offer) {
        val key = "${offer.fareTl}|${offer.pickupKm}|${offer.tripKm}"
        val now = System.currentTimeMillis()
        if (key == lastOfferKey && now - lastOfferAt < 90_000) return
        lastOfferKey = key
        lastOfferAt = now

        val v = OfferParser.evaluate(offer, prefs)
        prefs.lastOffer = v.summary()
        LogStore.note(this, "TEKLİF: ${v.summary()}")
        if (prefs.speakOffers) speaker?.say(v.speech())
    }

    /** "Devam Eden Yolculuk" ekranı yeni bir yolculuk için ilk kez göründü mü? */
    private fun checkTripStarted(root: AccessibilityNodeInfo, texts: List<String>) {
        val idx = texts.indexOfFirst { it.contains("adresten al", ignoreCase = true) }
        if (idx < 0) return
        val hasCall = texts.any { it.equals("Yolcuyu ara", ignoreCase = true) }
        if (!hasCall) return
        val tripKey = texts[idx] + "|" + texts.getOrNull(idx + 1)
        if (tripKey == lastTripKey) return
        lastTripKey = tripKey
        LogStore.note(this, "Yolculuk başladı: $tripKey")

        if (!prefs.autoCall) {
            speaker?.say("İş kabul edildi. Yola çıkmadan yolcuyu ara.")
            return
        }
        speaker?.say("Yolcu aranıyor.")
        handler.postDelayed({ pressCallButton() }, 1200)
    }

    private fun pressCallButton() {
        val root = rootInActiveWindow ?: return
        val nodes = root.findAccessibilityNodeInfosByText("Yolcuyu ara")
        for (n in nodes) {
            var cur: AccessibilityNodeInfo? = n
            var depth = 0
            while (cur != null && !cur.isClickable && depth < 5) {
                cur = cur.parent; depth++
            }
            if (cur != null && cur.isClickable) {
                dialPendingUntil = System.currentTimeMillis() + 15_000
                cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                LogStore.note(this, "Yolcuyu ara butonuna basıldı")
                return
            }
        }
        LogStore.note(this, "Yolcuyu ara butonu bulunamadı")
        speaker?.say("Arama butonunu bulamadım, yolcuyu sen ara.")
    }

    private fun placeCall(number: String) {
        dialPendingUntil = 0L
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            LogStore.note(this, "Arama izni yok")
            speaker?.say("Arama izni yok, aramayı sen başlat.")
            return
        }
        LogStore.note(this, "Aranıyor: $number")
        try {
            startActivity(
                Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            LogStore.note(this, "Arama başlatılamadı: ${e.message}")
        }
    }

    private fun isDialer(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p.contains("dialer") || p.contains("contacts") || p.contains("telecom") || p.contains("incall")
    }

    private fun rememberPackage(pkg: String) {
        if (recentPackages.firstOrNull() == pkg) return
        recentPackages.remove(pkg)
        recentPackages.addFirst(pkg)
        while (recentPackages.size > 8) recentPackages.removeLast()
        prefs.lastPackages = recentPackages.joinToString("\n")
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }
}
