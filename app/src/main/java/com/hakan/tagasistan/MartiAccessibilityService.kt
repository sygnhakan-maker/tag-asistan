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
 * - Keşif modunda ekrandaki tüm yazıları kaydeder.
 * - Ücret + mesafe bulursa kâr/zarar hesaplayıp sesli söyler.
 * - İstenirse ekranda görünen yolcu numarasını arar.
 * Hiçbir butona basmaz, hiçbir işi kabul etmez.
 */
class MartiAccessibilityService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private val handler = Handler(Looper.getMainLooper())

    private var lastScanAt = 0L
    private var lastOfferKey: String? = null
    private var lastOfferAt = 0L
    private val calledAt = HashMap<String, Long>()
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
        if (!prefs.matchesPackage(pkg)) return

        // Bildirimlerdeki yazılar
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val texts = event.text.mapNotNull { it?.toString()?.trim() }.filter { it.isNotEmpty() }
            handleTexts(pkg, "bildirim", texts)
            return
        }

        // Ekran değişiklikleri çok sık gelir: en fazla yarım saniyede bir tara
        val now = System.currentTimeMillis()
        if (now - lastScanAt < 500) return
        lastScanAt = now

        val root = rootInActiveWindow ?: return
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        handleTexts(pkg, "ekran", texts)
    }

    private fun collect(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 40 || out.size > 400) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (it != node.text?.toString()?.trim()) out += it
        }
        for (i in 0 until node.childCount) {
            collect(node.getChild(i), out, depth + 1)
        }
    }

    private fun handleTexts(pkg: String, kind: String, texts: List<String>) {
        if (texts.isEmpty()) return
        if (prefs.discoveryMode) LogStore.append(this, pkg, kind, texts)

        val offer = OfferParser.parse(texts)
        if (offer != null) onOffer(offer)

        if (prefs.autoCall) {
            OfferParser.findPhone(texts)?.let { maybeCall(it) }
        }
    }

    private fun onOffer(offer: Offer) {
        val key = "${offer.fareTl}|${offer.pickupKm}|${offer.tripKm}"
        val now = System.currentTimeMillis()
        // Aynı teklifi 60 saniye içinde tekrar okuma
        if (key == lastOfferKey && now - lastOfferAt < 60_000) return
        lastOfferKey = key
        lastOfferAt = now

        val v = OfferParser.evaluate(offer, prefs)
        prefs.lastOffer = v.summary()
        LogStore.note(this, "TEKLİF: ${v.summary()}")
        if (prefs.speakOffers) speaker?.say(v.speech())
    }

    private fun maybeCall(number: String) {
        val now = System.currentTimeMillis()
        val last = calledAt[number]
        if (last != null && now - last < 15 * 60_000) return
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            LogStore.note(this, "Arama izni yok, $number aranamadı")
            return
        }
        calledAt[number] = now
        LogStore.note(this, "Yolcu aranıyor: $number")
        speaker?.say("Yolcu aranıyor.")
        handler.postDelayed({
            val i = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(i)
            } catch (e: Exception) {
                LogStore.note(this, "Arama başlatılamadı: ${e.message}")
            }
        }, 1500)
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
