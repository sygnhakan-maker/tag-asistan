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
import android.location.Location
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
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Co-Pilot'un beyni.
 *  - Martı teklif ekranını okur, kârlı / makul / zarar diye söyler; güvenli otomatik kabul.
 *  - Yolculuğu baştan sona izler: kabul, Adresteyim, kod, yolcu alındı, bitti, iptal, sıradaki iş.
 *  - Martı'daki işleri adım adım akışlarla yapar ([FlowRunner]): her adım kontrol edilir,
 *    tutmazsa bir kez daha denenir, yine olmazsa sesli uyarı verilir.
 *  - Perde (kilit ekranı görünümü) vardiya boyunca Martı'nın ve arama ekranının üstünde durur.
 */
class MartiAccessibilityService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private var bubble: Bubble? = null
    private var cover: Cover? = null
    private var voice: VoiceCode? = null
    private val h = Handler(Looper.getMainLooper())
    private lateinit var runner: FlowRunner

    private var lastScanAt = 0L

    // --- teklif
    private var lastOfferKey: String? = null
    private var lastOfferAt = 0L
    private var lastVerdict: Verdict? = null
    private var lastVerdictAt = 0L
    private var lastOfferLegs: List<MartiScreen.Leg> = emptyList()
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
    private var queuedAddr = ""
    private var cancelAt = 0L
    private var requestGoneAt = 0L
    private var lastFinishAt = 0L
    /** "Yolculuk sona erdi" ekranı için iş zaten kapatıldı mı? Başka bir Martı ekranı görülünce sıfırlanır. */
    private var finishHandled = false
    /** Teklif ekrandan ne zaman kayboldu (0 = hâlâ ekranda ya da hiç görülmedi). */
    private var offerGoneAt = 0L
    /** İş sürerken boş ekran ilk ne zaman görüldü (0 = görülmedi). Tek anlık görüntüyle iş kapatılmaz. */
    private var idleSeenAt = 0L
    private var tripPassenger: String? = null
    private var passengerName: String? = null
    private var payMethod: String? = null
    private var tripFare: Double? = null
    // Biten son iş: bittikten sonra birkaç dakika perdede ödeme durumu ve "Nakit ödedi" gösterilir
    private var lastEndedJob = 0L
    private var lastEndedFare: Double? = null
    private var lastEndedAt = 0L
    private var legMin: Int? = null
    private var legKm: Double? = null
    private var arrived = false
    private var arriveStarted = false
    private var pickupChecked = false
    private var pickupTrusted = true
    private var codeWanted = false
    private var statusNote = ""
    private var pickedUpAt = 0L
    private var codeAttempt = 0
    /** Yaka değişen rotada köprüden sonraki bacak (köprü geçilince açılır). */
    private data class BridgeLeg(val target: Nav.Point?, val addr: String, val destAsia: Boolean, val bridge: String)
    private var bridgeLeg: BridgeLeg? = null
    /** Açılan rotanın Martı'nın mesafesiyle karşılaştırılması (adresten bulunan konum yanlış olabilir). */
    private data class NavCheck(val drop: Boolean, val km: Double, val addr: String)
    private var navCheck: NavCheck? = null
    private var tollWatchUntil = 0L
    /**
     * Martı'dan yol tarifi alma (v0.9.0). Yol tarifi hep Martı'nın düğmesinden gelir (tam adres);
     * Haritalar'daki önizleme okunur, karar verilir, Başla'ya basılır, navigasyonun başladığı görülür.
     */
    private class RouteRun(var dropLeg: Boolean, val afterBridge: Boolean) {
        var aborted = false
        var oldNav = false         // basıştan önce Haritalar'da eski bir rota açıktı
        var pressedAt = 0L         // Martı'da Yol Tarifi'ne basıldı
        var peeked = false         // rota beklenirken Haritalar bir kez öne alınıp bakıldı
        var hedef = ""             // Haritalar'ın yazdığı tam varış adresi
        var martiKm: Double? = null
        var martiAddr = ""
        var plan = PLAN_NONE
        var direct = false         // navigasyon doğrudan başlatıldı (Başla gerekmez)
        var startAt = 0L           // Başla'ya basıldı / doğrudan başlatıldı
        var started = false        // navigasyonun başladığı ekranda görüldü
        var leaveToDriver = false  // Başla'ya basılmayacak, sürücü seçecek
        var fallback = false       // Haritalar beklenen sürede rota açmadı: adrese doğrudan navigasyon açılacak
        var car = false            // Android Auto bağlı: önizleme araç ekranında, navigasyon doğrudan başlatılır
        var gap = false            // basıştan sonra Haritalar'da navigasyon dışı bir ekran görüldü (ana ekran, önizleme, varış)
        var baseKm: Double? = null // basıştan sonra ekranda süren (eski olabilecek) navigasyonun ilk okunan mesafesi/süresi
        var baseEta: Int? = null
        var baseAt = 0L
    }
    private var routeRun: RouteRun? = null
    /** Bu iş için alış navigasyonu başlatıldı (Haritalar'ın kalan mesafesi artık bu işe ait). */
    private var pickupNavAt = 0L
    /** Bir koşul ne zamandan beri kesintisiz doğru (ekranın oturduğunu anlamak için). */
    private val heldSince = HashMap<String, Long>()
    // v0.6.5: yolcuyla mesajlaşma, aramalar, WhatsApp
    private var callGuard: CallGuard? = null
    private val chatLog = ArrayList<String>()
    private val seenMsgs = HashSet<String>()
    private val sentTexts = HashSet<String>()
    private var lastPassengerMsgAt = 0L
    private var chatHintAt = 0L
    private var chatReadPending = false
    private var lastChatReadAt = 0L
    private var lastOcrAt = 0L
    private var arrivedAt = 0L
    private var callAttempts = 0
    /** Bu işte sürücü aramayı kendi kapattı ya da yolcuyla kendi görüştü: otomatik arama bir daha yapılmaz. */
    private var noAutoCall = false
    /** "Yolcu yakında" uyarısı bu iş için söylendi mi. */
    private var nearSaid = false
    // Perde düğmesi geri bildirimi: basılan düğmenin başlattığı akış
    private var tapLabel = ""
    private var tapFlow: String? = null
    private var tapAt = 0L
    private var pauseSince = 0L
    private var passengerCallActive = false
    private val passengerPhones = HashSet<String>()
    private val waSent = HashSet<String>()
    private var waLocationPhone: String? = null
    private var pickupOverride = false
    private var mapsDirectionsUntil = 0L
    private var chatTypeAttempt = 0
    private var chatOpenTry = 0
    private var pendingMsgs = ArrayDeque<Pair<String, String?>>()
    private var codeSubmittedAt = 0L
    private val arriveReplyCheck = Runnable { onArriveReplyTimeout() }
    private val acceptReplyCheck = Runnable { onAcceptReplyTimeout() }
    /** Kabul mesajının gönderildiği an ("önce yaz, cevap gelmezse ara"). */
    private var acceptMsgAt = 0L
    private var acceptReplyTries = 0
    private var lastRouteLeg: Tracker.Phase? = null
    private var lastRouteAt = 0L
    private var lastDismissAt = 0L

    // --- Meşgul / Müsait ve fotoğraf istekleri
    /** true = Müsait, false = Meşgul, null = bilinmiyor (Martı bunu ekranda yazmıyor, olaylardan çıkarılır). */
    private var available: Boolean? = null
    private var statusSetAt = 0L   // durumu en son biz değiştirdik (ekran okuması bunu hemen ezmesin)
    private var selfieStartedAt = 0L
    private var selfieFailedAt = 0L
    private var selfieShootReady = false
    private var carPhotoSaidAt = 0L
    private var carStartedAt = 0L
    private var carFailedAt = 0L
    private var shiftWasRunning = false

    // --- perde
    private var peekUntil = 0L
    private var coverSuppressUntil = 0L
    private var martiNeedsUser = false
    private var availableRetryUntil = 0L   // Müsait olamadıysa ana ekran gelince bir kez daha dene
    private var todayCache: String = ""
    private var todayAt = 0L
    private val coverRefresh = Runnable { refreshCover() }

    // --- haritalar / arama
    private var mapsStartUntil = 0L
    /** Navigasyon doğrudan başlatıldı (google.navigation): Haritalar'da kalan eski rotanın Başla'sına basılmaz. */
    private var mapsStartDirect = false
    private var staleStartLogged = false
    /** Eski rota kapatılınca başlatılacak navigasyon. */
    private class PendingNav(val target: Nav.Point?, val addr: String, val avoidTolls: Boolean) {
        var lastClickAt = 0L; var navTries = 0; var previewTries = 0
    }
    private var pendingNav: PendingNav? = null
    /** Haritalar son görüldüğünde navigasyon ya da rota önizlemesi açıktı (bilinmiyorsa açık sayılır). */
    private var mapsNavOpen = true
    /** Bu ana kadar yeni navigasyon başlamış görünürse asistana (Martı + perde) geri dönülür. */
    private var returnAfterNavUntil = 0L
    private var lastMapsNavAt = 0L
    /** Haritalar'ın son navigasyon bildirimi ("Navigasyon başlatılıyor…", sokak adı). */
    private var mapsNavNotifAt = 0L
    /** Haritalar'ın "Navigasyon başlatılıyor…" bildirimi en son ne zaman geldi (yeni navigasyon başladı). */
    private var mapsNavStartNotifAt = 0L
    /** Haritalar ekranında navigasyonun sürdüğü en son ne zaman görüldü. */
    private var mapsNavSeenAt = 0L
    private var navStartedAt = 0L
    private var backToMapsPending = false
    private var dialPendingUntil = 0L
    private var callSeenAt = 0L
    private var lastMartiAt = 0L
    private val recentPackages = ArrayDeque<String>()
    private val idleReset = Runnable { showIdle() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = Prefs(this)
        runner = FlowRunner({ ms, r -> h.postDelayed({ r() }, ms) }) { Recorder.log(this, "AKIŞ", it) }
        runner.paused = { f -> flowPaused(f) }
        runner.onEnd = { name, ok, why -> onFlowEnd(name, ok, why) }
        Tracker.restore(this)
        speaker = Speaker(this, { prefs.speechRate }, { prefs.discreet })
        bubble = Bubble(this, { onBubbleTap() }, { openApp() })
        cover = Cover(this, onPeek = { peek() }, onSwipe = { goMaps() })
        cover?.onPress = { label, action -> coverPress(label, action) }
        voice = VoiceCode(this) { s -> cover?.setCodeStatus(s) }
        callGuard = CallGuard(this, prefs, { passengerPhones.toSet() },
            onAnswered = { applyCallRoute("gelen arama") },
            onEvent = { line -> h.post { statusNote = line; scheduleCover(); h.postDelayed({ if (statusNote == line) sayStatus("") }, 20_000) } })
        callGuard?.start()
        applyPrefs()
        CarPanel.onCancel = { reason -> h.post { onCancelChoice(reason) } }
        Recorder.log(this, "ASISTAN", "Servis başladı · ${BuildConfigInfo.version(this)}")
    }

    // ------------------------------------------------------------------ v0.9.1: düğme geri bildirimi, akış bekletme

    /** Perdede bir iş düğmesine basıldı: iş çalışır, sonucu perdede yazılır. */
    private fun coverPress(label: String, action: () -> Unit) {
        val starts = runner.starts
        val refused = runner.refused
        tapLabel = ""; tapFlow = null
        Recorder.log(this, "PERDE", "Düğme: $label")
        try { action() } catch (e: Exception) {
            Recorder.log(this, "PERDE", "Düğme hatası ($label): ${e.message}")
            cover?.feedback("$label · olmadı: hata", Cover.FB_FAIL, 6000)
            return
        }
        when {
            runner.starts != starts && runner.busy -> { tapLabel = label; tapFlow = runner.current; tapAt = System.currentTimeMillis() }
            runner.refused != refused ->
                cover?.feedback("$label · şu an olmadı: '${runner.current ?: "başka iş"}' sürüyor", Cover.FB_FAIL, 6000)
            else -> cover?.feedback("$label · algılandı", Cover.FB_OK, 2500)
        }
    }

    private fun onFlowEnd(name: String, ok: Boolean, why: String) {
        // Akış sürerken bekleyen yolcu mesajı / cevap hemen sırayla işlensin (14.12 kaydı: yapay zekâ cevabı
        // sohbet okunurken hazırlandı, ancak 6 dk sonra sürücü baloncuğa basınca gönderildi)
        // Mesaj gönderilemeden akış kesildi (daha öncelikli iş araya girdi ya da ekran takıldı): mesaj kaybolmasın,
        // bir kez daha denensin (14.12 03:23 kaydı: yapay zekâ cevabı, perdeden Yol tarifi'ne basılınca hiç gitmedi)
        if (name == FLOW_MSG) {
            val m = msgInFlight
            msgInFlight = null
            if (m != null && !ok && phase != Tracker.Phase.NONE && pendingMsgs.none { it.first == m.first }) {
                val tries = (msgTries[m.first] ?: 0) + 1
                msgTries[m.first] = tries
                if (tries <= 2) {
                    pendingMsgs.addFirst(m)
                    Recorder.log(this, "SOHBET", "Mesaj gönderilemedi, yeniden sıraya alındı ($tries. kez)")
                }
            }
        }
        h.postDelayed({ drainPending() }, 700)
        if (tapLabel.isBlank() || name != tapFlow) return
        val label = tapLabel
        tapLabel = ""; tapFlow = null
        if (System.currentTimeMillis() - tapAt > 3 * 60_000) return
        if (ok) cover?.feedback("$label · tamam", Cover.FB_OK, 4000)
        else cover?.feedback("$label · olmadı: $why", Cover.FB_FAIL, 8000)
    }

    /**
     * Akış bekletilsin mi:
     *  - asistanın başlatmadığı bir görüşme ekranda (yolcu aradı, sen elle aradın): ekran elinden alınmasın
     *  - perdeyi kaldırıp Martı'da elle iş yapıyorsun (adres düzeltme): önemsiz akışlar araya girmesin
     * Kabul / kod / bitir gibi acil akışlar bekletilmez; bekleme en çok 3 dakikadır.
     */
    private fun flowPaused(f: Flow): Boolean {
        val now = System.currentTimeMillis()
        val want = when {
            f.priority >= 4 || f.name == FLOW_CALL -> false
            inCall() && !passengerCallActive && isCallScreen(topPackage()) -> true
            f.priority <= 2 && now < peekUntil && now - lastUserTouchAt < 12_000 -> true
            else -> false
        }
        if (!want) { pauseSince = 0L; return false }
        if (pauseSince == 0L) pauseSince = now
        return now - pauseSince < 3 * 60_000
    }

    /** Baloncuk ve perde sadece vardiya açıkken görünür. */
    /** Vardiya başlatıldı: Martı'yı öne al, iş yoksa Müsait'e geç. */
    fun onShiftStarted() {
        h.postDelayed({
            Recorder.log(this, "VARDİYA", "Başlatıldı: Martı açılıyor, Müsait'e geçiliyor")
            if (!martiTop()) bringMarti()
            h.postDelayed({
                val t = mt()
                when {
                    phase != Tracker.Phase.NONE -> Recorder.log(this, "VARDİYA", "Aktif iş var, durum değiştirilmedi")
                    isSelfieish(t) || MartiScreen.isCarPhotoRequest(t) || photoRunning() ->
                        Recorder.log(this, "VARDİYA", "Selfie isteniyor, Müsait selfie'den sonra")
                    runner.busy -> h.postDelayed({ if (phase == Tracker.Phase.NONE && !runner.busy) startSetAvailable(true) }, 4000)
                    else -> startSetAvailable(true)
                }
            }, 2500)
        }, 600)
    }

    fun applyPrefs() {
        h.post {
            cover?.loadBackground()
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
                // Görüşme ekranında aramayı sen kapattın: bu işte bir daha otomatik aranmaz
                if (isDialer && passengerCallActive && now - ourClickAt > 1500) {
                    val t = (event.text.joinToString(" ") + " " + (event.contentDescription ?: ""))
                    if (t.contains("Bitir", true) || t.contains("sonlandır", true)) markNoAutoCall("aramayı sen kapattın")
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
        if (isDialer) {
            callSeenAt = System.currentTimeMillis()
            // Yolcuyla kendin görüştün (sen aradın ya da o aradı): asistan ayrıca aramasın
            if (phase == Tracker.Phase.PICKUP && !passengerCallActive && !noAutoCall && inCall()) markNoAutoCall("görüşmeyi sen yaptın")
        }

        val stateChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val now = System.currentTimeMillis()
        if (!stateChanged && now - lastScanAt < 400) return
        lastScanAt = now

        val root = rootOf(pkg) ?: return
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        if (texts.isEmpty()) return
        // Banka uygulamasının ekran yazıları (bakiye, IBAN...) kayda girmez.
        if (!isBank) Recorder.texts(this, pkg, texts)

        when {
            isMaps -> {
                if (stateChanged) { Recorder.tree(this, root, pkg, "harita"); shot(pkg, "harita") }
                if (texts.any { it.contains("Kalan mesafe", true) || it.contains("hedefinize varacaksınız", true) }) {
                    lastMapsNavAt = now
                    Nav.readMaps(texts)
                }
                val navOn = texts.any { it.equals("Navigasyonu kapat", true) }
                val previewOn = texts.any { it.equals("Başla", true) } && texts.any { it.equals("Kapat", true) }
                if (navOn || previewOn) mapsNavOpen = true
                if (navOn && texts.none { it.equals("Başla", true) || it.equals("Başlat", true) }) mapsNavSeenAt = now
                else if (texts.any { it.equals("Yol tarifi", true) || it.equals("Keşfet", true) }) mapsNavOpen = false
                if (pendingNav != null) cleanMaps(root, texts)   // eski rota kapatılırken başka hiçbir şeye basılmaz
                else {
                    checkRouteSanity(texts, now)
                    if (now < mapsDirectionsUntil && topPackage() == MAPS && clickByText(root, "Yol tarifi", exact = true)) {
                        mapsDirectionsUntil = 0L
                        Recorder.log(this, "HARITA", "Yolcunun konumu için Yol tarifi'ne basıldı")
                    }
                    if (now < mapsStartUntil && topPackage() == MAPS) tryStartNav(root)
                    // Yeni navigasyon başladı (rota okundu): perde açıksa asistana geri dön
                    if (now < returnAfterNavUntil && navOn && Nav.mapsAt > navStartedAt + 2500) {
                        returnAfterNavUntil = 0L
                        if (prefs.cover && KeepAwakeService.running) h.postDelayed({
                            if (pendingNav == null && topPackage() == MAPS) {
                                Recorder.log(this, "HARITA", "Navigasyon başladı, asistana dönülüyor")
                                bringMarti()
                            }
                        }, 1200)
                    }
                    checkArriveByMaps()
                }
            }
            isDialer -> {
                if (stateChanged) { shot(pkg, "arama"); Recorder.tree(this, root, pkg, "arama") }
                callSeenAt = now
                if (now < dialPendingUntil) OfferParser.findDialNumber(texts)?.let { placeCall(it) }
            }
            isBank -> { /* banka ekranı kaydedilmez; ödemeler bildirimden okunur */ }
            isMarti -> {
                lastMartiAt = now
                if (MartiScreen.isCancelReasons(texts) || MartiScreen.isCancelConfirm(texts)) cancelScreenAt = now
                if (prefs.martiPackage != pkg) prefs.martiPackage = pkg
                if (stateChanged) { Recorder.tree(this, root, pkg, "marti"); shot(pkg, "marti") }
                val offer = OfferParser.parse(texts)
                if (offer != null) onOffer(offer, root, pkg, texts) else checkTrip(root, texts, pkg)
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

    /** Martı'nın şu anki yazıları (Martı ekranda değilse boş). */
    private fun mt(): List<String> = textsOf(martiRoot())

    /** Ekran görüntüsü: perde açıkken alınmaz (perdenin resmini çekerdi). */
    private fun shot(pkg: String, reason: String) {
        if (cover?.isShown == true) return
        Recorder.shot(this, pkg, reason)
    }

    // ------------------------------------------------------------------ pencereler

    /** En üstteki uygulama penceresinin paketi (perde, baloncuk, sistem çubukları hariç). */
    private fun topPackage(): String? {
        try {
            // Haritalar navigasyonu küçük pencerede (PiP) sürerken en üstteki uygulama o sayılmasın
            val app = windows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !(Build.VERSION.SDK_INT >= 26 && it.isInPictureInPictureMode) }
                .maxByOrNull { it.layer }
            val p = app?.root?.packageName?.toString()
            if (p != null) return p
        } catch (_: Exception) {}
        return rootInActiveWindow?.packageName?.toString()
    }

    /** Verilen paketin en üstteki penceresinin kökü. Perdenin altındaki Martı'yı da bulur. */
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

    /** Paket adında [part] geçen pencerenin kökü (ör. "incallui"). */
    private fun rootWhere(part: String): AccessibilityNodeInfo? = try {
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName?.toString()?.contains(part, true) == true } }
    } catch (_: Exception) { null }

    private fun martiRoot(): AccessibilityNodeInfo? = rootOf(prefs.martiPackage)

    private fun martiTop(): Boolean = prefs.matchesPackage(topPackage())

    // ------------------------------------------------------------------ bildirim

    private fun handleNotification(event: AccessibilityEvent, pkg: String, isMarti: Boolean, watched: Boolean) {
        val n = event.parcelableData as? Notification
        val ex = n?.extras
        val title = ex?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex?.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: event.text.joinToString(" ")
        val big = ex?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        val sub = ex?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: ""
        if (watched) Recorder.log(this, "BİLDİRİM $pkg", "başlık=$title | metin=$text | uzun=$big | alt=$sub")
        // "Navigasyonu devam ettir" yarıda kalmış rotanın hatırlatmasıdır, navigasyon sürmüyor demektir
        if (pkg == MAPS && title.isNotBlank() && !title.contains("devam ettir", true)) mapsNavNotifAt = System.currentTimeMillis()
        if (pkg == MAPS && title.contains("Navigasyon başlatılıyor", true)) mapsNavStartNotifAt = System.currentTimeMillis()
        if (Recorder.isBank(pkg)) {
            val raw = listOf(title, text, big, sub).filter { it.isNotBlank() }.distinct().joinToString(" · ")
            Expenses.fromBankNotification(this, pkg, raw)?.let { msg ->
                CarNotify.post(this, CarNotify.ID_PAY, msg, important = true)
                if (prefs.discreet) {
                    // Gizli mod: tutar söylenmez; para geldiyse yalnız kasa sesi
                    if (msg.contains("geldi")) Sounds.cashRegister(this)
                    speaker?.say(msg)
                } else if (msg.contains("geldi")) {
                    // Para geldi: önce yazar kasa sesi, ardından tutar
                    Sounds.cashRegister(this)
                    h.postDelayed({ speaker?.say(msg) }, 1400)
                } else speaker?.say(msg)
            }
            scheduleCover()
            return
        }

        if (pkg.startsWith("com.whatsapp")) { onWhatsAppNotification(title, text); return }
        if (isMarti && phase != Tracker.Phase.NONE && (title + " " + text).contains("mesaj", true) &&
            !title.contains("Yolculuk Talebi", true)) {
            Recorder.log(this, "SOHBET", "Martı mesaj bildirimi")
            requestChatRead()
        }

        if (isMarti && (title.contains("meşgule çekildi", true) || text.contains("meşgule çekildi", true))) {
            available = false
            scheduleCover()
        }
        val isRequest = title.contains("Yolculuk Talebi", true) || text.contains("yolculuk talebi", true)
        if (isMarti && isRequest && KeepAwakeService.running) {
            wakeScreen()
            if (isLocked()) speaker?.say("Yeni talep var. Telefonun kilidini aç.", chime = true)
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
                Recorder.log(this, "ASISTAN",
                    if (title.contains("açık tutmalısın", true)) "Martı 'açık tut' uyarısı verdi, Martı öne getirildi"
                    else "Talep bildirimi açıldı, Martı öne getirildi")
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

    private fun onOffer(offer: Offer, root: AccessibilityNodeInfo, pkg: String, texts: List<String>) {
        val key = keyOf(offer)
        val now = System.currentTimeMillis()
        offerVisible = true
        martiNeedsUser = false
        // Aynı teklif 5 sn'den uzun kaybolup geri geldiyse yeni teklif say (yeniden sunulmuş).
        val reoffered = offerGoneAt > 0L && now - offerGoneAt > 5000
        offerGoneAt = 0L
        if (key == lastOfferKey && now - lastOfferAt < 90_000 && !reoffered) return
        lastOfferKey = key
        lastOfferAt = now
        skippedKey = null
        available = true
        peekUntil = 0L      // teklif gelince perde geri gelsin

        val v = OfferParser.evaluate(offer, prefs)
        val queuedNow = phase != Tracker.Phase.NONE
        Tracker.onOffer(this)
        lastVerdict = v
        lastVerdictAt = now
        lastOfferLegs = MartiScreen.legs(texts)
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
        // Not: teklif gelmeden ÖNCEKİ dokunuşlar artık engel değil (v0.6.1'de selfie sonrası "Yolculuğa Hazırım"a
        // basmak 51 TL/km'lik işi kaçırttı). Sadece geri sayım sırasında Martı'ya dokunursan kabul iptal olur.
        val auto = why == null
        if (!auto && prefs.autoAccept) Recorder.log(this, "ASISTAN", "Otomatik kabul yapılmadı: $why")

        if (prefs.speakOffers) speaker?.say(v.speech(queuedNow) + if (auto) " Kabul ediyorum." else "", chime = true, tone = Tones.Kind.JOB)
        else if (prefs.discreet) Sounds.newJob(this)
        // Araç ekranına kısa kart: zarar işler için uyarı çıkarılmaz (sessizce güncellenir)
        CarNotify.post(this, CarNotify.ID_JOB, (if (queuedNow) "Sıradaki teklif · " else "Teklif · ") + v.summary() +
            if (auto) " · kabul ediliyor" else "", important = v.level != Verdict.Level.BAD)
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
        coverSuppressUntil = System.currentTimeMillis() + 1500
        cover?.hide()
        h.postDelayed({ scheduleCover() }, 1600)
        ourClickAt = System.currentTimeMillis()
        Recorder.log(this, "ASISTAN", "$what kaydırması yapılıyor $r")
        dispatchGesture(g, null, null)
    }

    private fun onUserTouchMarti(now: Long) {
        lastUserTouchAt = now
        if (pendingAccept != null) {
            cancelAccept()
            Recorder.log(this, "ASISTAN", "Martı'ya dokundun, otomatik kabul iptal")
        }
        if (now < peekUntil) peekUntil = now + PEEK_MS
    }

    // ------------------------------------------------------------------ yolculuk takibi

    private fun isTripScreen(t: List<String>) = t.any {
        it.contains("Ödeme Yöntemi", true) || it.contains("Devam Eden Yolculuk", true) ||
            it.equals("Kodu Gir", true)
    } || MartiScreen.hasArrivedButton(t)

    private fun selfieAutoOk(): Boolean =
        Features.MARTI_AUTOMATION && prefs.autoSelfie && KeepAwakeService.running &&
            System.currentTimeMillis() - selfieFailedAt > 120_000

    private fun isSelfieish(t: List<String>) = MartiScreen.isSelfieRequest(t) || MartiScreen.isCamera(t) ||
        MartiScreen.isPhotoConfirm(t) || MartiScreen.isSelfieReady(t) || t.any { it.contains("Yeniden çek", true) }

    /**
     * Martı'nın senin görmen gereken ekranları: araç fotoğrafı (arka kamera, arabanın önüne geçmen gerek),
     * selfie (otomatik selfie kapalıysa ya da az önce olmadıysa).
     */
    private fun needsUser(t: List<String>): Boolean {
        if (photoRunning()) return false
        if (MartiScreen.isCarPhotoRequest(t)) return !(carAutoOk() && System.currentTimeMillis() - carStartedAt > 25_000)
        if (!isSelfieish(t)) return false
        if (MartiScreen.isCamera(t) && !MartiScreen.isFrontCamera(t)) return !carAutoOk()
        return !selfieAutoOk()
    }

    private val tl = Regex("""₺\s*([\d.]+)(?:,(\d{1,2}))?""")

    private fun moneyIn(s: String): Double? =
        tl.find(s)?.let { m ->
            val whole = m.groupValues[1].replace(".", "").toDoubleOrNull() ?: return null
            val frac = m.groupValues[2]
            if (frac.isEmpty()) whole else whole + ("0.$frac").toDouble()
        }

    private fun tripFareOf(t: List<String>): Double? {
        // Yolcunun ödediği: "Yolcudan Alınacak Tutar | ₺230" (bonus akaryakıt bakiyesi olarak ayrıca yüklenir).
        // 14.12 kaydı: puan satırının altındaki "₺50 Uzak eşleşme bonusu" ücret sanılmış, nakit ₺50 yazılmıştı.
        for (label in listOf("Yolcudan Alınacak", "Toplam Yolculuk Tutarı")) {
            val j = t.indexOfFirst { it.contains(label, true) }
            if (j >= 0) (moneyIn(t[j]) ?: t.getOrNull(j + 1)?.let { moneyIn(it) })?.let { return it }
        }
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

    private fun checkTrip(root: AccessibilityNodeInfo, texts: List<String>, pkg: String) {
        val now = System.currentTimeMillis()
        if (offerVisible) offerGoneAt = now
        offerVisible = false
        martiNeedsUser = needsUser(texts)

        if (texts.any { it.contains("meşgule çekildi", true) }) available = false
        if (photoRunning()) return   // selfie / araç fotoğrafı akışı ekranı kendisi yürütüyor
        // Durum Martı'nın ana ekranından okunur: Müsait'ken alttaki TAG başlığının altında dönen bir yazı vardır
        // ("Yolcu aranıyor" → "Yol arkadaşı aranıyor" → "Çevrimiçisin" → "Sana uygun yolculuk aranıyor", 10 sn'de bir),
        // Meşgul'de başlık yalnız "TAG"tır. 13.12 22:48 kaydı: yalnız ilk iki yazı tanındığı için durum
        // 20-30 sn'de bir Müsait/Meşgul diye değişiyordu.
        if (MartiScreen.isHome(texts) && phase == Tracker.Phase.NONE && !runner.isRunning(FLOW_STATUS)) {
            val searching = MartiScreen.isSearching(texts)
            if (searching && available != true) {
                available = true
                Recorder.log(this, "ASISTAN", "Durum Martı ekranından okundu: Müsait")
            } else if (!searching && available == true && now - statusSetAt > 3000) {
                available = false
                Recorder.log(this, "ASISTAN", "Durum Martı ekranından okundu: Meşgul")
            }
        }
        if (MartiScreen.isCarPhotoRequest(texts) || (MartiScreen.isCamera(texts) && !MartiScreen.isFrontCamera(texts))) {
            onCarPhoto(root, pkg)
            return
        }
        if (isSelfieish(texts)) {
            if (selfieAutoOk() && now - selfieStartedAt > 25_000 &&
                (MartiScreen.isSelfieRequest(texts) || (MartiScreen.isCamera(texts) && MartiScreen.isFrontCamera(texts)))
            ) {
                Recorder.tree(this, root, pkg, "selfie")
                startSelfie()
            }
            return
        }

        // Vardiya başında Müsait olamadık (Martı geç açıldı): ana ekran gelince yeniden dene
        if (availableRetryUntil > 0 && MartiScreen.isHome(texts) && !runner.busy && phase == Tracker.Phase.NONE) {
            if (now < availableRetryUntil) {
                availableRetryUntil = 0L
                h.postDelayed({ if (phase == Tracker.Phase.NONE && !runner.busy) startSetAvailable(true, retry = true) }, 1500)
            } else availableRetryUntil = 0L
        }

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

        // Kabulden sonra çıkan "Yolculuk Tercihleri" penceresi: kendimiz kapatalım
        if (MartiScreen.isPrefsDialog(texts) && now - lastDismissAt > 1500) {
            val prefsTxt = texts.filter { it.contains("\n") && !it.contains("Tercih Yok", true) }
            if (prefsTxt.isNotEmpty()) {
                Recorder.log(this, "YOLCULUK", "Yolcu tercihi: " + prefsTxt.joinToString(" · ") { it.replace("\n", ": ") })
            }
            if (clickByText(root, "Tamam", exact = true)) {
                lastDismissAt = now
                Recorder.log(this, "ASISTAN", "Yolculuk Tercihleri kapatıldı")
            }
        }

        // Yolcu konumu değiştirdi: Martı'nın penceresi kapatılır, yol tarifi yeniden alınır (pencere açık kalınca
        // hiçbir akış ana panele dönemiyordu). Sohbetteki "Tekrar Rota Al!" şeridi de aynı anlama gelir.
        if (phase != Tracker.Phase.NONE) {
            if (MartiScreen.isRerouteDialog(texts)) dismissReroute(root, texts)
            else if (MartiScreen.isRerouteBanner(texts)) wantReroute()
        }

        // Sıradaki iş düştü
        if (queuedSet && MartiScreen.isRequestGone(texts)) {
            queuedSet = false
            queued = null
            queuedAddr = ""
            Recorder.log(this, "YOLCULUK", "Sıradaki talep artık geçerli değil")
            speaker?.say("Sıradaki iş düştü.")
        } else if (MartiScreen.isRequestGone(texts)) {
            requestGoneAt = now
        }
        // Sıradaki iş alındı (ilk kez ya da düşenin yerine yenisi)
        val freshVerdict = lastVerdict?.takeIf { now - lastVerdictAt < 3 * 60_000 }
        if (phase != Tracker.Phase.NONE && texts.any { it.contains("sıraya alındı", true) } &&
            (!queuedSet || freshVerdict != null)
        ) {
            queuedSet = true
            queued = freshVerdict ?: queued
            queuedAddr = lastOfferLegs.firstOrNull()?.short ?: ""
            lastVerdict = null
            cancelAccept()
            Recorder.log(this, "YOLCULUK", "Sıradaki iş alındı · ${queued?.summary() ?: "teklif bilgisi yok"}")
            // Martı sıradaki işi kabul edince zilini susturmuyor: bak, hâlâ çalıyorsa sustur
            RingWatch.afterQueuedAccept(this)
            speaker?.say("Sıradaki iş alındı. Bu iş bitince ona geçeceğim.")
            if (backToMapsPending) h.postDelayed({ backToMaps() }, 2500)
        }
        if (texts.any { it.contains("neden iptal", true) }) cancelAt = now

        // Yolcu sohbeti: mesajları oku / "mesajın var" uyarısında sohbeti aç
        if (phase != Tracker.Phase.NONE) {
            if (MartiScreen.isChat(texts)) onChatScreen(root, texts)
            else if (Chat.hasNewMessageBanner(texts)) requestChatRead()
            if (chatReadPending && !runner.busy) startChatRead()
            if (pendingMsgs.isNotEmpty() && !runner.busy) pendingMsgs.removeFirstOrNull()?.let { (t, chip) -> sendChat(t, chip) }
        }

        // 1) Bitti
        if (MartiScreen.isFinished(texts)) {
            idleSeenAt = 0L
            // İş yokken aynı bitiş ekranı açık kaldıysa tekrar tekrar iş yazma.
            if (now - lastFinishAt > 45_000 && !(phase == Tracker.Phase.NONE && finishHandled)) {
                lastFinishAt = now
                finishHandled = true
                Recorder.tree(this, root, pkg, "yolculuk_bitti")
                finishJob(finalFareOf(texts) ?: tripFare, "Bitti")
            }
            return
        }

        finishHandled = false
        val trip = isTripScreen(texts)
        val passenger = if (trip) MartiScreen.passengerKey(texts) else null
        if (trip || phase == Tracker.Phase.NONE || !MartiScreen.isIdle(texts)) idleSeenAt = 0L

        // 2) Yolcu değişti: önceki iş bitti ya da iptal edildi, sıradaki başladı
        if (trip && phase != Tracker.Phase.NONE && passenger != null &&
            tripPassenger != null && passenger != tripPassenger && !runner.isRunning(FLOW_NEXT)
        ) {
            val cancelled = now - cancelAt < 120_000 || phase == Tracker.Phase.PICKUP
            if (cancelled) cancelJob("yolcu değişti") else finishJob(tripFare, "Bitti (yolcu değişti)")
            return
        }

        // 3) Boşta: iş varsa kapanmış demektir. Yolcu hiç alınmadıysa bu bir iptaldir.
        if (!trip && phase != Tracker.Phase.NONE && MartiScreen.isIdle(texts)) {
            // Boş ekran bir an görünüp kaybolabilir: 4 sn sonra hâlâ iş ekranı gelmediyse kapat.
            if (idleSeenAt == 0L) {
                idleSeenAt = now
                h.postDelayed({ confirmIdle() }, 4000)
            }
            return
        }

        // 4) Yeni kabul
        if (trip && phase == Tracker.Phase.NONE && now - lastFinishAt > 8000) {
            val v = lastVerdict?.takeIf { now - lastVerdictAt < 5 * 60_000 }
            startJob(v, "Kabul edildi")
            Recorder.tree(this, root, pkg, "yolculuk_basladi")
            speaker?.say("İş kabul edildi.")
            CarNotify.post(this, CarNotify.ID_JOB, "İş kabul edildi" + (v?.let { " · " + it.summary() } ?: ""), important = true)
            startAfterAccept(null)
        }

        if (trip) {
            if (passenger != null && !runner.isRunning(FLOW_NEXT)) tripPassenger = passenger
            MartiScreen.passengerName(texts)?.let { passengerName = it }
            MartiScreen.paymentMethod(texts)?.let { if (it != payMethod) { payMethod = it; Tracker.jobPut("payMethod", it) } }
            tripFareOf(texts)?.let { if (it != tripFare) Tracker.jobPut("sheetFare", it); tripFare = it }
            readLegs(texts)
            if (phase == Tracker.Phase.PICKUP && MartiScreen.hasCodeButton(texts) && !arrived) {
                arrived = true
                Recorder.log(this, "YOLCULUK", "Adresteyim gönderilmiş (Kodu Gir göründü)")
            }
        }

        // 5) Kod girildi → yolcu araçta (panelde Bitir çıktı)
        if (phase == Tracker.Phase.PICKUP) {
            val sheetFinish = MartiScreen.isTripSheet(texts) && MartiScreen.hasFinishButton(texts)
            val planner = texts.any { it.contains("adrese bırak", true) } && texts.none { it.contains("adresten al", true) }
            if (sheetFinish || planner) onPickedUp(root, pkg)
        }

        if (MartiScreen.isCodeScreen(texts)) Recorder.tree(this, root, pkg, "kod_ekrani")
    }

    private fun readLegs(t: List<String>) {
        val legs = MartiScreen.legs(t)
        if (legs.isEmpty() || phase == Tracker.Phase.NONE) return
        val loc = Tracker.lastLocation
        // Panelde Bitir varsa yolcu araçtadır: görünen tek bacak varıştır (aşama henüz güncellenmemiş olsa bile).
        // Yoksa varış adresi alış adresi sanılıp alış konumu bozuluyordu.
        val dropOnly = phase == Tracker.Phase.DROPOFF || (MartiScreen.isTripSheet(t) && MartiScreen.hasFinishButton(t))
        legMin = legs[0].min; legKm = legs[0].km
        if (dropOnly) {
            Nav.setAddresses(this, null, legs[0].address, loc, null, legs[0].km)
        } else {
            val k0 = legs[0].km
            val k1 = legs.getOrNull(1)?.km
            Nav.setAddresses(this, legs[0].address, legs.getOrNull(1)?.address, loc, k0,
                if (k0 != null && k1 != null) k0 + k1 else null)
        }
    }

    private fun startJob(v: Verdict?, why: String) {
        Tracker.onJobAccepted(this, v)
        lastVerdict = null
        cancelAt = 0L
        requestGoneAt = 0L
        tripPassenger = null
        passengerName = null
        payMethod = null
        tripFare = v?.offer?.passengerTl
        legMin = null; legKm = null
        arrived = false; arriveStarted = false; codeWanted = false
        pickupChecked = false; pickupTrusted = true
        statusNote = ""
        Nav.reset()
        lastRouteLeg = null; lastRouteAt = 0L
        bridgeLeg = null
        navCheck = null; tollWatchUntil = 0L
        routeRun = null; pickupNavAt = 0L; noAutoCall = false; nearSaid = false
        clearConversation()
        cancelAccept()
        h.removeCallbacks(idleReset)
        bubble?.setMode(Bubble.Mode.BUSY)
        Recorder.log(this, "YOLCULUK", "$why · ${v?.summary() ?: "teklif bilgisi yok"}")
        scheduleCover()
    }

    private fun onPickedUp(root: AccessibilityNodeInfo?, pkg: String) {
        if (phase != Tracker.Phase.PICKUP) return
        Tracker.onPickedUp(this)
        pickedUpAt = System.currentTimeMillis()
        h.removeCallbacks(arriveReplyCheck)
        h.removeCallbacks(acceptReplyCheck)
        passengerCallActive = false
        codeWanted = false
        voice?.cancel()
        cover?.closeCode()
        statusNote = ""
        legMin = null; legKm = null
        Recorder.log(this, "YOLCULUK", "Yolcu alındı, varış aşaması")
        Recorder.tree(this, root, pkg, "varis_asamasi")
        bubble?.setMode(Bubble.Mode.BUSY)
        if (Features.MARTI_AUTOMATION && prefs.autoRoute) startDropRoute()
        scheduleCover()
    }

    private fun finishJob(fare: Double?, why: String) {
        if (phase == Tracker.Phase.NONE) {
            // Kabulü kaçırmışız (ekran kapalıydı vs.): yine de işi say
            Tracker.onJobAccepted(this, null)
        }
        Tracker.activeJob()?.let { (acc, f) ->
            lastEndedJob = acc; lastEndedFare = fare ?: f; lastEndedAt = System.currentTimeMillis()
        }
        val amortized = Tracker.onJobEnded(this, false, fare)
        Recorder.log(this, "YOLCULUK", "$why · tutar ${fare?.roundToInt() ?: "?"} TL")
        speaker?.say(if (fare != null) "İş bitti. ${fare.roundToInt()} lira." else "İş bitti.")
        if (amortized) {
            Recorder.log(this, "PAKET", prefs.pkgSummary())
            h.postDelayed({ speaker?.say("Tebrikler, Martı paketi çıkarıldı. Bundan sonrası cebine.") }, 2500)
        }
        val prevPassenger = tripPassenger
        resetTrip()
        if (!startQueued(prevPassenger)) closeFinishedScreenLater()
        showIdle()
    }

    /** Sıradaki iş varsa başlatır. */
    private fun startQueued(prevPassenger: String?): Boolean {
        if (!queuedSet) return false
        val v = queued
        queued = null; queuedSet = false; queuedAddr = ""
        startJob(v, "Sıradaki iş başladı")
        h.postDelayed({ speaker?.say("Sıradaki işe geçiliyor.") }, 1800)
        startAfterAccept(prevPassenger)
        return true
    }

    /** Boş ekran 4 sn boyunca iş ekranına dönmediyse işi kapatır (iptal ya da bitiş). */
    private fun confirmIdle() {
        if (idleSeenAt == 0L || phase == Tracker.Phase.NONE) { idleSeenAt = 0L; return }
        idleSeenAt = 0L
        val now = System.currentTimeMillis()
        if (phase == Tracker.Phase.PICKUP || now - cancelAt < 120_000 || now - requestGoneAt < 120_000) {
            cancelJob(if (now - requestGoneAt < 120_000) "talep düştü" else "boş ekrana dönüldü")
        } else finishJob(tripFare, "Bitti (bitiş ekranı görülmedi)")
        queued = null; queuedSet = false; queuedAddr = ""
        scheduleCover()
    }

    private fun cancelJob(why: String) {
        lastFinishAt = System.currentTimeMillis()
        Tracker.onJobEnded(this, true)
        // Sürücü iptal etti mi (son 90 sn'de Martı'nın iptal sebebi / onay ekranı görüldü)? Değilse yolcu iptal etmiştir:
        // iptal sesi çalar, araç ekranına kart düşer.
        val byDriver = System.currentTimeMillis() - cancelScreenAt < 90_000
        Recorder.log(this, "YOLCULUK", "İptal edildi · $why · " + if (byDriver) "sen iptal ettin" else "yolcu iptal etti")
        if (byDriver) speaker?.say("İş iptal edildi.")
        else {
            Sounds.cancelled(this)
            speaker?.say("Yolcu işi iptal etti.")
            CarNotify.post(this, CarNotify.ID_JOB, "Yolcu işi iptal etti", important = true)
        }
        cancelScreenAt = 0L
        val prevPassenger = tripPassenger
        resetTrip()
        startQueued(prevPassenger)
        showIdle()
    }

    private fun resetTrip() {
        runner.stop("iş kapandı")
        voice?.cancel()
        tripPassenger = null
        passengerName = null
        payMethod = null
        tripFare = null
        cancelAt = 0L
        legMin = null; legKm = null
        arrived = false; arriveStarted = false; codeWanted = false
        pickupChecked = false; pickupTrusted = true
        statusNote = ""
        cover?.closeCode()
        Nav.reset()
        h.removeCallbacks(arriveReplyCheck)
        h.removeCallbacks(acceptReplyCheck)
        callAttempts = 0; passengerCallActive = false; pickupOverride = false
        navCheck = null; tollWatchUntil = 0L
        routeRun = null; pickupNavAt = 0L; noAutoCall = false; nearSaid = false
        pendingMsgs.clear(); msgInFlight = null; msgTries.clear()
        h.removeCallbacks(rerouteRun); rerouteSeenAt = 0L; lastNearLogAt = 0L
        scheduleCover()
    }

    // ------------------------------------------------------------------ konum: yolcuya yaklaşınca

    /** Vardiya hizmetinden her GPS konumunda çağrılır. */
    private var stoppedNearAt = 0L

    fun onLocation(loc: Location) {
        h.post {
            checkBridgePassed(loc)
            if (phase != Tracker.Phase.PICKUP || arrived || arriveStarted) return@post
            if (!Features.MARTI_AUTOMATION || !prefs.autoArrive) return@post
            if (pickupOverride && Nav.pickup?.source != "yolcu") return@post   // WhatsApp konumu: Haritalar'ın kalan mesafesine bakılır
            val src = Nav.pickup?.source
            val d = Nav.metersTo(Nav.pickup, loc) ?: return@post
            val now = System.currentTimeMillis()
            // Adresten bulunan nokta Martı'nın yazdığı mesafeyle bağdaşmıyorsa (aynı adlı başka sokak) güvenilmez
            if (src == "adres" && !pickupChecked) {
                pickupChecked = true
                val km = legKm
                if (km != null && (d / 1000.0 > km * 1.2 + 0.5)) {
                    Recorder.log(this, "HARITA", "Adresten bulunan konum güvenilmez (${(d / 1000).roundToInt()} km, Martı $km km), otomatik Adresteyim kapalı")
                    pickupTrusted = false
                }
            }
            if (src == "martı" || src == "yolcu") pickupTrusted = true
            if (now - lastNearLogAt > 30_000) {
                lastNearLogAt = now
                Recorder.log(this, "YOLCULUK", "Yolcuya ${d.roundToInt()} m ($src" + (if (pickupTrusted) "" else ", güvenilmez") +
                    ") · eşik ${prefs.arriveMeters.roundToInt()} m")
            }
            if (!pickupTrusted) return@post
            // v0.9.12: kural yine tek ve basit: ayarlanan mesafeye girince Adresteyim. v0.9.8-0.9.11'de adresten bulunan
            // nokta için "Haritalar'ın kalan mesafesi" ya da "araç 8 sn dursun" şartı eklenmişti; perde açıkken ve
            // Android Auto'da Haritalar okunamadığı için Adresteyim hiç kendiliğinden basılmıyordu (14.12 kayıtları).
            // Haritalar o an ekrandaysa ve çok daha uzun yol gösteriyorsa (karşı şerit, U dönüşü) onun dediği olur.
            val mk = Nav.mapsKm
            val mapsFresh = mk != null && now - Nav.mapsAt < 20_000 && pickupNavAt > 0 && Nav.mapsAt > pickupNavAt + 3000
            if (d <= prefs.arriveMeters && !(mapsFresh && mk!! * 1000 > prefs.arriveMeters * 2)) {
                Recorder.log(this, "YOLCULUK", "Yolcuya ${d.roundToInt()} m kaldı ($src), Adresteyim'e basılıyor")
                startArrive(auto = true)
            }
            scheduleCover()
        }
    }

    private var lastNearLogAt = 0L

    // ------------------------------------------------------------------ akışlar

    private fun sayStatus(s: String) { statusNote = s; scheduleCover() }

    /** Martı'yı öne getirip ana yolculuk paneline döner (sohbet, planlayıcı, pencereleri kapatır). */
    private fun sheetSteps(optional: Boolean = false, chatOk: Boolean = false): List<Step> {
        var attempt = 0
        // chatOk: sohbet zaten açıksa orada kalınır ("Yolcuyu Ara" sohbetin içinde; 13.12 22:08 kaydında
        // mesajdan sonra sohbet kapatılıp arama için yeniden açıldı, 5 sn boşa gitti)
        fun inChat() = chatOk && martiTop() && MartiScreen.isChat(mt())
        return listOf(
            Step("Martı öne",
                act = { if (!martiTop()) bringMarti() },
                done = { martiTop() }, doneMs = 3000, tries = 2, optional = optional),
            // İlk iki denemede açık sohbet/planlayıcı Geri ile kapatılır; kapanmazsa Martı yeniden öne alınır
            // (13.12 kaydı: sohbet açıkken Geri işlemedi, Adresteyim iki kez basılamadı).
            // 13.12 21:01 kaydı: bu adım 36 kez tekrarlandı. Martı öndeyken de 3. denemeden sonra hep "öne al"
            // yapılıyor, açık sohbet Geri ile hiç kapatılmıyordu; 1,5 sn de telefonun ekranı çizmesine yetmiyordu.
            Step("Ana panel",
                act = {
                    val a = attempt++
                    if (inChat()) { /* sohbet açık: olduğu yerde kal */ }
                    else if (!martiTop() || (a >= 3 && a % 2 == 1)) bringMarti() else leaveSubScreens(force = a >= 2)
                },
                done = { val t = mt(); MartiScreen.isTripSheet(t) || MartiScreen.isCodeScreen(t) || inChat() },
                doneMs = 2500, tries = 7, optional = optional),
        )
    }

    /**
     * Sohbet/planlayıcı/pencere açıksa kapatır (bir seferde bir adım). Tanınmayan bir Martı penceresi de kapatılır:
     * önce penceredeki Vazgeç / Kapat / Tamam / Anladım düğmesi, [force] ise ve düğme yoksa Geri.
     * (14.12 02:59 kaydı: "Yeniden Rota Al" penceresi tanınmadığı için 1 dakika açık kaldı, bütün akışlar
     * "Ana panel"de takıldı, yolcuya cevap gönderilemedi.)
     */
    private fun leaveSubScreens(force: Boolean = false) {
        val root = martiRoot() ?: return
        val t = textsOf(root)
        when {
            MartiScreen.isTripSheet(t) || MartiScreen.isCodeScreen(t) -> {}
            MartiScreen.isRerouteDialog(t) -> dismissReroute(root, t)
            MartiScreen.isPrefsDialog(t) -> clickByText(root, "Tamam", exact = true)
            MartiScreen.isFinishConfirm(t) -> clickByText(root, "Hayır", exact = true)
            MartiScreen.isFinished(t) -> closeFinished(root)
            MartiScreen.isChat(t) || MartiScreen.isPlanner(t) -> {
                if (martiTop()) { ourClickAt = System.currentTimeMillis(); performGlobalAction(GLOBAL_ACTION_BACK) }
            }
            // Dokunulmayacak ekranlar: iptal (sürücü seçiyor), teklif, selfie/kamera, açılış, boş ana ekran
            phase == Tracker.Phase.NONE || !martiTop() || MartiScreen.isCancelReasons(t) || MartiScreen.isCancelConfirm(t) ||
                OfferParser.isOfferScreen(t) || isSelfieish(t) || MartiScreen.isCarPhotoRequest(t) ||
                MartiScreen.isSplash(t) || MartiScreen.isIdle(t) || MartiScreen.isFinished(t) -> {}
            else -> {
                val label = listOf("Vazgeç", "Kapat", "Tamam", "Anladım").firstOrNull { clickByText(root, it, exact = true) }
                if (label != null) tidyLog("Tanınmayan Martı penceresi kapatıldı ($label): ${t.take(3).joinToString(" / ").replace("\n", " ").take(100)}")
                else if (force) {
                    tidyLog("Tanınmayan Martı ekranında Geri'ye basıldı: ${t.take(3).joinToString(" / ").replace("\n", " ").take(100)}")
                    ourClickAt = System.currentTimeMillis(); performGlobalAction(GLOBAL_ACTION_BACK)
                }
            }
        }
    }

    // ------------------------------------------------------------------ yolcu konumunu değiştirdi (v0.9.12)

    private var rerouteSeenAt = 0L
    private var rerouteTries = 0
    private val rerouteRun = Runnable { startReroute() }

    /** Martı'nın "Yeniden Rota Al · Tekrar navigasyon al!" penceresi: Tamam ile kapatılır, yol tarifi yeniden alınır. */
    private fun dismissReroute(root: AccessibilityNodeInfo, t: List<String>) {
        val now = System.currentTimeMillis()
        if (now - lastDismissAt < 1200) return
        lastDismissAt = now
        val ok = clickByText(root, "Tamam", exact = true) || clickByText(root, "Kapat", exact = true)
        Recorder.log(this, "YOLCULUK", "Martı: rota değişti penceresi " + if (ok) "kapatıldı" else "kapatılamadı")
        wantReroute()
    }

    /** Yolcu konumu değiştirdi: uygun olunca (başka akış bitince) Martı'dan yol tarifi yeniden alınır. */
    private fun wantReroute() {
        val now = System.currentTimeMillis()
        if (phase == Tracker.Phase.NONE || now - rerouteSeenAt < 60_000) return
        rerouteSeenAt = now
        rerouteTries = 0
        Recorder.log(this, "YOLCULUK", "Yolcu konumu değiştirdi, yol tarifi yeniden alınacak")
        speaker?.say("Yolcu konumu değiştirdi. Rota yenileniyor.")
        // Eski adresten bulunan nokta artık geçersiz: panel yeniden okununca yeni adres konuma çevrilir
        pickupChecked = false; pickupTrusted = true
        if (!Features.MARTI_AUTOMATION || !prefs.autoRoute) return
        h.removeCallbacks(rerouteRun)
        h.postDelayed(rerouteRun, 2000)
    }

    private fun startReroute() {
        if (phase == Tracker.Phase.NONE || arrived && phase == Tracker.Phase.PICKUP) return
        if (runner.busy || inCall()) {
            // Mesaj/arama sürüyorsa bitmesini bekle (en çok ~1 dk), sonra rota
            if (runner.isRunning(FLOW_ROUTE) || runner.isRunning(FLOW_NEXT) && routeRun?.started != true) return
            if (rerouteTries++ < 20) h.postDelayed(rerouteRun, 3000)
            return
        }
        routeTo(phase)
    }

    // ------------------------------------------------------------------ toparlama ("açtığını kapat")
    // Kural: her iş tek bir dinlenme hâline döner: Martı'nın ana yolculuk paneli + perde, Haritalar arkada.
    // Asistanın açtığı sohbet, kod ekranı, pencere ve telefon ekranı iş bitince kapatılır; Haritalar kapatılmaz.
    // (14.12 kaydı: Adresteyim'den sonra açık bırakılan kod ekranı "Yolcuyu ara"yı bulunamaz yaptı.)

    private fun tidyLog(s: String) = Recorder.log(this, "TOPARLA", s)

    /** Mesaj gönderildi / okundu: sohbeti kapatıp ana panele döner. */
    private fun closeChatStep(why: String): Step {
        var logged = false   // ilk Geri klavyeyi kapatabilir; kayda bir kez yazılır
        return Step("Sohbeti kapat",
        act = {
            if (martiTop() && MartiScreen.isChat(mt())) {
                if (!logged) { logged = true; tidyLog("Sohbet kapatıldı ($why)") }
                ourClickAt = System.currentTimeMillis()
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
        },
        done = { !martiTop() || !MartiScreen.isChat(mt()) }, doneMs = 2500, tries = 3, optional = true)
    }

    /** Navigasyon sürüyor mu (yolculuk varken son 10 dk içinde Haritalar'da rota görüldü). */
    private fun navActive() = phase != Tracker.Phase.NONE && System.currentTimeMillis() - lastMapsNavAt < 10 * 60_000

    /**
     * İş bitti: Martı'daki alt ekranları (sohbet, kod ekranı, planlayıcı, pencere) ve telefon uygulamasını kapatır,
     * sonra navigasyon varsa Haritalar'ı, yoksa Martı'yı öne alır. [maps] = false: Haritalar'a dönülmez
     * (ardından perdede kod kartı açılacaksa).
     */
    private fun tidySteps(why: String, maps: Boolean = true): List<Step> {
        var phoneTries = 0
        return listOf(
            Step("Toparla: telefon",
                act = {
                    val top = topPackage()
                    if (isCallScreen(top) && !inCall()) {
                        if (phoneTries++ == 0) tidyLog("Telefon ekranı kapatıldı ($why)")
                        ourClickAt = System.currentTimeMillis()
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                },
                done = { inCall() || !isCallScreen(topPackage()) }, doneMs = 2000, tries = 3, optional = true),
            Step("Toparla: Martı",
                act = {
                    val t = mt()
                    if (martiTop() && !MartiScreen.isTripSheet(t)) {
                        val what = when {
                            MartiScreen.isCodeScreen(t) -> "kod ekranı"
                            MartiScreen.isChat(t) -> "sohbet"
                            MartiScreen.isPlanner(t) -> "planlayıcı"
                            MartiScreen.isPrefsDialog(t) || MartiScreen.isFinishConfirm(t) -> "pencere"
                            else -> null
                        }
                        if (what != null) {
                            tidyLog("Martı'da $what kapatıldı ($why)")
                            if (MartiScreen.isCodeScreen(t)) {
                                ourClickAt = System.currentTimeMillis(); performGlobalAction(GLOBAL_ACTION_BACK)
                            } else leaveSubScreens()
                        }
                    }
                },
                done = {
                    val t = mt()
                    !martiTop() || MartiScreen.isTripSheet(t) ||
                        !(MartiScreen.isCodeScreen(t) || MartiScreen.isChat(t) || MartiScreen.isPlanner(t) ||
                            MartiScreen.isPrefsDialog(t) || MartiScreen.isFinishConfirm(t))
                },
                doneMs = 2500, tries = 3, optional = true),
            Step("Toparla: öne",
                act = {
                    val top = topPackage()
                    if (inCall()) { /* görüşme sürüyor: ekrana dokunma */ }
                    // v0.9.11: perde açıkken dinlenme hâli Martı + perde. Haritalar öne alınmaz (14.12 kaydı: rota
                    // açılınca perdeye dönülüyor, mesaj/aramadan sonra Haritalar öne geliyor, perde gidip geliyordu).
                    // Android Auto'da harita zaten araç ekranında; telefonda haritaya perdeden "Harita" ile geçilir.
                    else if (restOnCover()) {
                        val userOnMaps = top == MAPS && System.currentTimeMillis() - userMapsAt < 3 * 60_000
                        if (phase != Tracker.Phase.NONE && !martiTop() && !userOnMaps) bringMarti()
                    }
                    else if (maps && navActive()) {
                        if (top != MAPS) { tidyLog("Haritalar öne alındı ($why)"); launch(MAPS, "Haritalar") }
                    } else if (phase != Tracker.Phase.NONE && !martiTop() && top != MAPS) bringMarti()
                }, optional = true),
        )
    }

    /**
     * Bekçi: akış yokken Martı'da bir alt ekran (sohbet, kod ekranı, planlayıcı) 10 sn'den uzun açık kalırsa kapatır.
     * Sen Martı'yı elle kullanıyorsan (son 60 sn'de dokunduysan, perdeyi kaldırdıysan) dokunmaz.
     */
    private var strayAt = 0L
    private fun tidyWatch(now: Long) {
        val quiet = !runner.busy && phase != Tracker.Phase.NONE && martiTop() && !inCall() && !martiNeedsUser &&
            now >= peekUntil && now - lastUserTouchAt > 60_000 && now - lastChatReadAt > 10_000
        val t = if (quiet) mt() else emptyList()
        val what = when {
            !quiet || MartiScreen.isTripSheet(t) -> null
            MartiScreen.isCodeScreen(t) -> "kod ekranı"
            MartiScreen.isChat(t) -> "sohbet"
            MartiScreen.isPlanner(t) -> "planlayıcı"
            else -> null
        }
        if (what == null) { strayAt = 0L; return }
        if (strayAt == 0L) { strayAt = now; h.postDelayed(coverRefresh, 10_500); return }
        if (now - strayAt < 10_000) return
        strayAt = 0L
        tidyLog("Açık kalan $what kapatıldı (bekçi)")
        ourClickAt = now
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    /** "Yolculuk sona erdi" ekranını sol üstteki geri düğmesiyle kapatır. */
    private fun closeFinished(root: AccessibilityNodeInfo): Boolean {
        val back = findNodeBy(root) { n ->
            val r = Rect(); n.getBoundsInScreen(r)
            n.isClickable && n.className?.toString()?.endsWith("Button") == true &&
                n.contentDescription.isNullOrBlank() && n.text.isNullOrBlank() && r.top < 400 && r.left < 250
        }
        if (back != null && clickNode(back)) { Recorder.log(this, "ASISTAN", "Bitiş ekranı kapatıldı"); return true }
        if (martiTop()) { performGlobalAction(GLOBAL_ACTION_BACK); return true }
        return false
    }

    private fun closeFinishedScreenLater() {
        h.postDelayed({
            if (phase != Tracker.Phase.NONE || runner.busy) return@postDelayed
            val root = martiRoot() ?: return@postDelayed
            if (MartiScreen.isFinished(textsOf(root))) closeFinished(root)
        }, 5000)
    }

    /** Kabulden sonra (ya da sıradaki iş başlayınca): yol tarifi → süreyi oku → yolcuyu ara. */
    private fun startAfterAccept(prevPassenger: String?) {
        if (!Features.MARTI_AUTOMATION) return
        if (!prefs.autoRoute && prefs.acceptMode == 3) return
        val steps = ArrayList<Step>()
        steps += Step("Yolculuk paneli",
            ready = {
                val root = martiRoot()
                val t = textsOf(root)
                if (!MartiScreen.isTripSheet(t) && System.currentTimeMillis() - lastDismissAt > 1500) {
                    lastDismissAt = System.currentTimeMillis()
                    if (!martiTop()) bringMarti() else leaveSubScreens()
                }
                val p = MartiScreen.passengerKey(t)
                MartiScreen.isTripSheet(t) && (prevPassenger == null || (p != null && p != prevPassenger))
            },
            act = {
                val t = mt()
                MartiScreen.passengerKey(t)?.let { tripPassenger = it }
                MartiScreen.passengerName(t)?.let { passengerName = it }
                readLegs(t)
                sayStatus("Yol tarifi açılıyor")
            },
            readyMs = 30_000)
        if (prefs.autoRoute) {
            steps += routeSteps(dropLegHint = false)
            steps += Step("Süreyi söyle", act = {
                // Süre Martı'nın yazdığıdır: Haritalar'ın süresi yanlış rotada yolcuya da yanlış gidiyordu (13.12 20:23)
                val eta = legMin ?: Nav.freshEta(navStartedAt + 2500)
                val name = passengerName?.let { "$it, " } ?: ""
                if (eta != null) speaker?.say("${name}yolcu $eta dakika uzakta.")
                sayStatus(if (eta != null) "Yolcu $eta dk uzakta" else "")
            })
        }
        // v0.9.11: önce rota (Yol Tarifi düğmesi etkinleşir etkinleşmez), sonra mesaj. Eski rota artık kapatılmadığı
        // için rota 5-10 sn'de açılıyor; mesaj hemen ardından gider.
        val mode = prefs.acceptMode
        if (mode == 1 || mode == 2 || mode == 4) steps += messageSteps({ acceptMessage() }, "Yoldayım, geliyorum.")
        // Önce yaz, cevap gelmezse ara (yaklaşınca seçeneğindeki düzenin aynısı)
        if (mode == 4) steps += Step("Cevap bekle", act = {
            acceptMsgAt = System.currentTimeMillis()
            acceptReplyTries = 0
            h.removeCallbacks(acceptReplyCheck)
            h.postDelayed(acceptReplyCheck, replyWaitMs())
            Recorder.log(this, "YOLCULUK", "Kabul mesajına ${replyWaitMs() / 1000} sn cevap beklenecek, gelmezse aranacak")
        })
        if (mode == 0 || mode == 1) {
            // Önceki iş az önce bittiyse yolcu hâlâ araçta olabilir: yeni yolcu, araç hareket edene kadar
            // (en geç bitişten 90 sn sonra) aranmaz.
            steps += Step("Önceki yolcu iniyor", ready = {
                val since = System.currentTimeMillis() - lastEndedAt
                val loc = Tracker.lastLocation
                val moving = loc != null && loc.hasSpeed() && loc.speed > 2.5f && System.currentTimeMillis() - loc.time < 10_000
                since > 90_000 || moving
            }, readyMs = 95_000, optional = true)
            steps += passengerCallSteps("kabul")
        }
        steps += tidySteps("kabul sonrası")
        runner.start(Flow(FLOW_NEXT, 2, steps, onFail = { s ->
            passengerCallActive = false
            Recorder.log(this, "ASISTAN", "Kabul sonrası akış durdu: $s")
            speaker?.say("Martı ekranını bulamadım.")
            sayStatus("")
        }, onDone = { passengerCallActive = false; sayStatus(""); scheduleCover() }))
    }

    /** Yolcu araması (Ulaşılamadı · tekrar dene düğmesi bu aramada da çıkar). */
    private fun passengerCallSteps(why: String): List<Step> {
        var skip = false
        val first = Step("Arama hazırlığı", act = {
            skip = noAutoCall
            if (skip) Recorder.log(this, "ARAMA", "Otomatik arama atlandı ($why): bu işte yolcuyla sen ilgilendin")
            else { callAttempts = 1; passengerCallActive = true; scheduleCover() }
        })
        return listOf(first) + callSteps(why).map { s ->
            Step(s.name, ready = { skip || s.ready() }, act = { if (!skip) s.act() }, done = { skip || s.done() },
                readyMs = s.readyMs, doneMs = s.doneMs, tries = s.tries, optional = s.optional,
                settleMs = s.settleMs, onSkip = s.onSkip)
        }
    }

    private fun markNoAutoCall(why: String) {
        if (noAutoCall) return
        noAutoCall = true
        Recorder.log(this, "ARAMA", "Bu işte otomatik arama kapandı: $why")
    }

    /** Yolcu alındı: varış adresine navigasyon. */
    private fun startDropRoute() {
        runner.start(Flow(FLOW_DROP, 3, listOf(
            Step("Varış paneli", ready = { val t = mt(); MartiScreen.isTripSheet(t) && MartiScreen.hasFinishButton(t) },
                act = { readLegs(mt()) }, readyMs = 10_000, optional = true),
        ) + routeSteps(dropLegHint = true) + listOf(
            Step("Söyle", act = {
                // Köprü bacağındayken Haritalar'ın süresi köprüye kadardır: Martı'nın süresi söylenir
                val eta = if (bridgeLeg != null) legMin else (Nav.freshEta(navStartedAt + 2500) ?: legMin)
                speaker?.say("Yolculuk başladı." + (eta?.let { " Varış $it dakika." } ?: ""))
            }),
        ) + sheetSteps(optional = true), onDone = { scheduleCover() }), force = true)
    }

    // ------------------------------------------------------------------ Martı'dan yol tarifi (v0.9.0)

    /** [cond] en az [ms] süredir kesintisiz doğru mu? (Ekran oturmadan karar verilmesin, düğmeye basılmasın.) */
    private fun held(key: String, cond: Boolean, ms: Long): Boolean {
        val now = System.currentTimeMillis()
        if (!cond) { heldSince.remove(key); return false }
        return now - heldSince.getOrPut(key) { now } >= ms
    }

    private fun routeLog(s: String) = Recorder.log(this, "ROTA", s)

    private fun mapsTexts(): List<String> = textsOf(rootOf(MAPS))
    private fun mapsNavOn(t: List<String>) = t.any { it.equals("Navigasyonu kapat", true) }
    private fun mapsPreviewOn(t: List<String>) = t.any { it.equals("Başla", true) || it.equals("Başlat", true) }
    /** Rotası hesaplanmış önizleme: Başla düğmesi ve seçili rota görünüyor. */
    private fun mapsPreviewReady(t: List<String>) =
        mapsPreviewOn(t) && (t.any { it.startsWith("Seçili rota", true) } || held("r.previewAny", true, 4000))
    /** Haritalar'da navigasyon, rota önizlemesi ya da varış ekranı açık. */
    private fun mapsRouteUi(t: List<String>) = mapsNavOn(t) || mapsPreviewOn(t) || t.any {
        it.startsWith("Hedef,", true) || it.contains("En iyi rota bulunuyor", true) ||
            it.startsWith("Varış noktası", true) || it.equals("Yeniden Başlat", true)
    }
    private fun mapsClean(): Boolean {
        if (topPackage() != MAPS) return false
        val t = mapsTexts()
        return t.isNotEmpty() && !mapsRouteUi(t)
    }
    /** Önizlemedeki tam varış adresi ("Hedef, Ak Sk. No:7, Cumhuriyet, 34699 Üsküdar/İstanbul"). */
    private fun mapsHedef(t: List<String>): String? =
        t.firstOrNull { it.startsWith("Hedef,", true) }?.substringAfter(",")?.trim()?.takeIf { it.isNotBlank() }
    private fun mapsToll(t: List<String>) = t.any {
        (it.startsWith("Seçili rota", true) && it.contains("ücretli geçiş var", true)) ||
            it.contains("Bu rotada ücretli geçişler var", true)
    }
    private val previewKmRe = Regex("""^\(([\d.,]+)\s*(km|m)\)$""")
    private fun mapsPreviewKm(t: List<String>): Double? = t.firstNotNullOfOrNull { s ->
        previewKmRe.find(s.trim())?.let { m ->
            val v = BankParser.number(m.groupValues[1])
            if (v != null && m.groupValues[2] == "m") v / 1000.0 else v
        }
    }

    /** Haritalar'da açık olan bir katmanı kapatır: önce navigasyon, sonra önizleme/varış ekranı. */
    private fun closeMapsLayer() {
        val root = rootOf(MAPS) ?: return
        val t = textsOf(root)
        val label = when {
            mapsNavOn(t) -> "Navigasyonu kapat"
            mapsRouteUi(t) && t.any { it.equals("Kapat", true) } -> "Kapat"
            else -> null
        }
        if (label != null) {
            val ok = clickByText(root, label, exact = true)
            routeLog("Haritalar: '$label' ${if (ok) "basıldı" else "basılamadı"}")
        } else if (mapsRouteUi(t) && topPackage() == MAPS) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            routeLog("Haritalar: Geri'ye basıldı")
        }
    }

    /** Martı panelindeki Yol Tarifi düğmesi. */
    private fun martiRouteButton(): AccessibilityNodeInfo? = martiRoot()?.let { findNode(it, "Yol Tarifi", exact = true) }

    private fun clickTarget(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        var d = 0
        while (cur != null && !cur.isClickable && d < 6) { cur = cur.parent; d++ }
        return cur
    }

    /** Panel bu işin yolcusunu gösteriyor mu? (Sıradaki işte eski yolcunun paneli bir süre ekranda kalır.) */
    private fun sheetForRoute(): Boolean {
        val t = mt()
        if (!MartiScreen.isTripSheet(t)) return false
        val want = tripPassenger ?: return true
        val p = MartiScreen.passengerKey(t) ?: return true
        return p == want
    }

    /** Varış başka yakada mı? Yaka, Haritalar'ın yazdığı adresten (posta kodu / ilçe) anlaşılır. */
    private fun crossesStrait(rr: RouteRun): Boolean {
        val cur = Tracker.lastLocation ?: return false
        val destAsia = RoutePlan.sideOf(rr.hedef) ?: RoutePlan.sideOf(rr.martiAddr) ?: return false
        val curAsia = RoutePlan.isAsia(cur.latitude, cur.longitude)
        if (curAsia == destAsia) return false
        // Köprü kilidi: en kısa köprü geçişi bile 5 km'den uzundur (13.12 20:23: 3,2 km'lik işe köprü rotası açıldı)
        val mk = rr.martiKm
        if (mk != null && mk < 5.0) {
            routeLog("Yaka değişiyor gibi görünüyor ama Martı ${fmtKm(mk)} km diyor: köprü rotası açılmadı")
            return false
        }
        return true
    }

    /** Önizleme okundu: olduğu gibi mi gidilecek, ücretsiz rotaya mı çevrilecek, önce köprüye mi? */
    private fun decideRoute(rr: RouteRun) {
        val t = mapsTexts()
        rr.hedef = mapsHedef(t).orEmpty()
        if (mapsNavOn(t) && !mapsPreviewOn(t)) {
            rr.direct = true; rr.startAt = rr.pressedAt; rr.plan = PLAN_GO
            routeLog("Haritalar navigasyonu doğrudan başlattı (önizleme yok)")
            // Önizleme olmadığı için ücretli geçiş önceden görülemedi: rota ücretliyse sesli uyarılır
            if (prefs.ownRoute) tollWatchUntil = System.currentTimeMillis() + 90_000
            return
        }
        val toll = mapsToll(t)
        val km = mapsPreviewKm(t)
        rr.plan = when {
            !prefs.ownRoute -> PLAN_GO
            rr.dropLeg && !rr.afterBridge && crossesStrait(rr) -> PLAN_BRIDGE
            toll -> PLAN_AVOID
            else -> PLAN_GO
        }
        routeLog("Önizleme · hedef: ${rr.hedef.ifBlank { "?" }} · ${km?.let { fmtKm(it) } ?: "?"} km" +
            " (Martı ${rr.martiKm?.let { fmtKm(it) } ?: "?"} km) · ücretli geçiş ${if (toll) "VAR" else "yok"} → " +
            when (rr.plan) { PLAN_BRIDGE -> "önce köprü"; PLAN_AVOID -> "ücretsiz rotaya çevrilecek"; else -> "olduğu gibi başlat" })
        val mk = rr.martiKm
        if (rr.plan != PLAN_BRIDGE && mk != null && km != null && km > mk * 1.6 + 3.0) {
            routeLog("Haritalar ${fmtKm(km)} km gösteriyor, Martı ${fmtKm(mk)} km (yalnız kayıt)")
        }
    }

    /** Önizlemedeki "Ücretli geçişleri kullanma" kutusunu işaretler (hedef aynı kalır, rota ücretsize döner). */
    private fun pressAvoidTolls() {
        val chip = findNodeBy(rootOf(MAPS)) { n ->
            n.isCheckable && (n.contentDescription?.toString()?.equals("Ücretli geçişleri kullanma", true) == true ||
                n.text?.toString()?.equals("Ücretli geçişleri kullanma", true) == true)
        }
        when {
            chip == null -> routeLog("'Ücretli geçişleri kullanma' kutusu bulunamadı")
            chip.isChecked -> routeLog("'Ücretli geçişleri kullanma' zaten işaretli ama rota hâlâ ücretli")
            else -> routeLog("'Ücretli geçişleri kullanma' ${if (clickNode(chip)) "işaretlendi" else "işaretlenemedi"}")
        }
    }

    /** Kutuyla olmadı: Haritalar'ın yazdığı tam adrese "ücretli yollardan kaçın" ile doğrudan navigasyon. */
    private fun avoidFallback(rr: RouteRun) {
        if (rr.hedef.isBlank()) {
            rr.leaveToDriver = true
            routeLog("Ücretsiz rotaya çevrilemedi, Başla'ya basılmayacak")
            speaker?.say("Dikkat, bu rotada ücretli geçiş var. Rotayı kendin seç.")
            return
        }
        routeLog("Kutuyla olmadı: tam adrese ücretsiz rota açılıyor")
        rr.direct = true
        mapsStartDirect = true; staleStartLogged = false
        rr.startAt = System.currentTimeMillis()
        tollWatchUntil = rr.startAt + 90_000
        startNav(null, rr.hedef, avoidTolls = true)
    }

    /** Yaka değişiyor: önce 15 Temmuz ya da FSM'nin karşı çıkışına; köprü geçilince [checkBridgePassed] devam eder. */
    private fun startBridgeLeg(rr: RouteRun) {
        val cur = Tracker.lastLocation ?: return
        val curAsia = RoutePlan.isAsia(cur.latitude, cur.longitude)
        val destAsia = !curAsia
        val ref = RoutePlan.FSM
        val (tLat, tLng) = Nav.drop?.let { it.lat to it.lng }
            ?: (if (destAsia) ref.asLat to ref.asLng else ref.euLat to ref.euLng)
        val b = RoutePlan.pickBridge(prefs.bridgeChoice, cur.latitude, cur.longitude, tLat, tLng, curAsia)
        val (eLat, eLng) = RoutePlan.exitOf(b, curAsia)
        bridgeLeg = BridgeLeg(null, rr.hedef, destAsia, b.name)
        routeLog("Yaka değişiyor: önce ${b.name}, köprüden sonra Martı'dan yeniden yol tarifi alınacak")
        speaker?.say("Önce ${b.name.removeSuffix(" Köprüsü")} köprüsüne rota açıldı.")
        rr.direct = true
        mapsStartDirect = true; staleStartLogged = false
        rr.startAt = System.currentTimeMillis()
        startNav(Nav.Point(eLat, eLng, "köprü"), b.name)
    }

    private fun pressStart(rr: RouteRun) {
        if (rr.direct || rr.leaveToDriver) return
        if (!prefs.autoStartNav) { rr.leaveToDriver = true; routeLog("Başla'ya basma kapalı: önizleme sürücüye bırakıldı"); return }
        val root = rootOf(MAPS) ?: return
        val n = findNode(root, "Başla", exact = true) ?: findNode(root, "Başlat", exact = true)
        val ok = n != null && clickNode(n)
        rr.startAt = System.currentTimeMillis()
        lastMapsNavAt = rr.startAt
        routeLog(if (ok) "Haritalar'da Başla'ya basıldı" else "Başla düğmesine basılamadı")
    }

    /** Navigasyon gerçekten sürüyor mu? (Önizleme kapanmış, "Navigasyonu kapat" bir süredir ekranda.) */
    private fun navRunning(rr: RouteRun): Boolean {
        if (pendingNav != null) return false
        val t = mapsTexts()
        if (held("r.navOn", mapsNavOn(t) && !mapsPreviewOn(t), 1500)) return true
        // Doğrudan başlatılan navigasyon: başladığı az önce ekranda görüldüyse (13.12 22:32 kaydı: asistan Martı'ya
        // döndüğü için adım göremedi, "navigasyon başlamadı" dedi) ya da Haritalar'ın bildirimi geldiyse başlamıştır
        return rr.direct && rr.startAt > 0 && (mapsNavSeenAt > rr.startAt + 1000 || mapsNavNotifAt > rr.startAt + 500)
    }

    /**
     * Yol Tarifi'ne basıldıktan sonra Haritalar YENİ rotayı gösteriyor mu? Eski rota kapatılmadığı için ekrandaki
     * navigasyonun yeni olduğu şuradan anlaşılır: "Navigasyon başlatılıyor" bildirimi, rota önizlemesi, basıştan sonra
     * araya giren başka bir Haritalar ekranı, ya da mesafenin/sürenin sıçraması.
     */
    private fun freshRoute(rr: RouteRun): Boolean {
        if (rr.pressedAt == 0L) return false
        if (mapsNavStartNotifAt > rr.pressedAt) return true
        if (topPackage() != MAPS) return false
        val t = mapsTexts()
        if (t.isEmpty()) return false
        if (mapsPreviewOn(t)) { rr.gap = true; return true }
        if (!mapsNavOn(t)) { rr.gap = true; return false }
        // Navigasyon ekranda. Basıştan sonra arada başka bir Haritalar ekranı (ana ekran, önizleme, varış ekranı)
        // görüldüyse bu yeni rotadır.
        if (rr.gap) return true
        // Navigasyon basıştan beri kesintisiz ekranda: eski rota olabilir. v0.9.11 "mesafe farklıysa yenidir" diyordu;
        // araç ilerledikçe eski rotanın mesafesi de değiştiği için 1 sn'de "yeni rota" denip Martı'ya dönülüyor,
        // Haritalar yeni rotayı hiç başlatamıyordu (14.12 03:22 kaydı: iptal edilen işin rotası yeni işinki sanıldı).
        // Yeni rota ancak mesafe/süre sıçrarsa kabul edilir (artarsa ya da sürüşle açıklanamayacak kadar düşerse).
        val km = Nav.mapsKm
        val eta = Nav.mapsEtaMin
        if (km == null || eta == null || Nav.mapsAt <= rr.pressedAt) return false
        val now = System.currentTimeMillis()
        val bk = rr.baseKm
        val be = rr.baseEta
        if (bk == null || be == null) { rr.baseKm = km; rr.baseEta = eta; rr.baseAt = now; return false }
        val sec = (now - rr.baseAt) / 1000.0
        return km > bk + 0.25 || eta >= be + 2 || km < bk - 0.4 - sec * 0.035 || eta <= be - 3
    }

    /** Dinlenme hâli perde mi (perde açık ve vardiya sürüyor): iş bitince Haritalar değil Martı + perde öne gelir. */
    private fun restOnCover() = prefs.cover && KeepAwakeService.running

    private fun routeButtonEnabled(): Boolean = martiRouteButton()?.let { clickTarget(it)?.isEnabled } == true

    /**
     * Yol Tarifi'ne basıldıktan sonra Haritalar yeni rotayı gösterdi mi: önizleme (Başla) ya da süren navigasyon.
     * Biten rotanın "Varış noktası" ekranı sayılmaz (13.12 22:24 kaydı: o ekran yeni rota sanıldı).
     */
    private fun routeShown(): Boolean {
        if (topPackage() != MAPS) return false
        val t = mapsTexts()
        return mapsPreviewOn(t) || mapsNavOn(t)
    }

    private fun pressMartiRoute(rr: RouteRun, again: Boolean) {
        val t = mt()
        rr.dropLeg = phase == Tracker.Phase.DROPOFF || MartiScreen.hasFinishButton(t)
        readLegs(t)
        rr.martiKm = legKm
        rr.martiAddr = if (rr.dropLeg) Nav.dropAddr else Nav.pickupAddr
        val ok = martiRouteButton()?.let { clickNode(it) } == true
        rr.pressedAt = System.currentTimeMillis()
        lastRouteLeg = if (rr.dropLeg) Tracker.Phase.DROPOFF else Tracker.Phase.PICKUP
        lastRouteAt = rr.pressedAt
        heldSince.remove("r.previewAny")
        // Haritalar navigasyonu geç başlatabiliyor (asistan ekrandan ayrıldıktan sonra): sıradaki rotadan önce
        // Haritalar'a mutlaka bakılsın diye açık sayılır
        if (ok) mapsNavOpen = true
        routeLog("Martı'da Yol Tarifi'ne ${if (again) "yeniden " else ""}${if (ok) "basıldı" else "basılamadı"} " +
            "(${if (rr.dropLeg) "varış" else "alış"})")
    }

    /** Basıştan sonra rota ekranı gelmedi: ekranda ne olduğunu kayda yaz (sonraki incelemede neden görülsün). */
    private fun routeMiss(rr: RouteRun, which: String) {
        val t = mapsTexts()
        routeLog("Yol tarifi açılmadı ($which) · üstteki uygulama: ${topPackage() ?: "?"} · Haritalar: " +
            when {
                t.isEmpty() -> "ekranda yok"
                mapsRouteUi(t) -> "rota ekranı var ama üstte değil"
                else -> "rota yok (${t.take(4).joinToString(" / ").take(80)})"
            } + " · navigasyon bildirimi: " +
            (if (rr.pressedAt > 0 && mapsNavNotifAt > rr.pressedAt) "geldi" else "gelmedi"))
        rootOf(MAPS)?.let { Recorder.tree(this, it, MAPS, "rota_acilmadi") }
    }

    /**
     * Martı'nın düğmesinden sonra Haritalar beklenen sürede rota açmadı.
     * Sürücü rotasız kalmasın: Martı'nın ekranda yazdığı adrese doğrudan navigasyon açılır. Adres kısaltılmış
     * olabildiği için sürücüye "adresi kontrol et" denir.
     */
    private fun directFallback(rr: RouteRun) {
        val addr = if (rr.dropLeg) Nav.dropAddr else Nav.pickupAddr
        val target = Nav.verified(rr.dropLeg, Tracker.lastLocation, rr.martiKm ?: legKm)
        fun giveUp(why: String) {
            rr.aborted = true
            routeLog("Yedek rota açılamadı: $why")
            speaker?.say("Yol tarifi açılmadı. Martı'dan sen aç.")
            sayStatus("Yol tarifi alınamadı: Martı'dan sen aç")
        }
        if (target == null && addr.isBlank()) return giveUp("adres bilinmiyor")
        routeLog((if (rr.car) "Android Auto: " else "Martı'nın yol tarifi açılmadı: ") +
            (if (target != null) "adresin konumuna" else "adres yazısına") +
            " doğrudan navigasyon açılıyor · ${MartiScreen.shortAddress(addr)}")
        // Android Auto'da her işte böyle başlar: konum Martı'nın mesafesiyle doğrulandıysa sesli uyarıya gerek yok
        if (!rr.car) speaker?.say("Yol tarifi Martı'dan açılmadı, adrese göre açıyorum. Adresi kontrol et.")
        else if (target == null) speaker?.say("Rota adres yazısına göre açıldı. Adresi kontrol et.")
        sayStatus(if (rr.car && target != null) "Rota adrese göre başlatıldı" else "Rota adrese göre açıldı, adresi kontrol et")
        rr.direct = true; rr.plan = PLAN_GO
        mapsStartDirect = true; staleStartLogged = false
        rr.startAt = System.currentTimeMillis()
        // Alış hep aynı yakadadır: köprü planı denenmez. Varışta kendi rota planı (ücretsiz / önce köprü) uygulanır.
        val ok = if (rr.dropLeg) navigate(target, addr) else {
            if (prefs.ownRoute) tollWatchUntil = rr.startAt + 90_000
            startNav(target, addr, avoidTolls = prefs.ownRoute)
        }
        // Asistana dönüşü akışın kendisi yapar (navigasyonu ekranda görünce); ikinci bir dönüş araya girmesin
        returnAfterNavUntil = 0L
        if (!ok) giveUp("Haritalar başlatılamadı")
    }

    /**
     * Yol tarifi adımları (hepsi ekranda gördüğüyle ilerler, sabit süreyle değil):
     *  1) Haritalar'da açık rota varsa kapat, kapandığını gör
     *  2) Martı'da doğru yolcunun panelini gör, Yol Tarifi'ne bas; Haritalar'da rota görünene kadar 40 sn bekle,
     *     görünmezse Martı'nın yazdığı adrese doğrudan navigasyon aç (sürücü rotasız kalmaz)
     *  3) Haritalar'da önizlemeyi bekle, tam adresi ve ücretli geçişi oku, karar ver
     *  4) Başla'ya bas, navigasyonun başladığını gör, asistana dön
     * Bir adım tutmazsa kalan adımlar atlanır (yanlış ekranda düğmeye basılmaz).
     */
    private fun routeSteps(dropLegHint: Boolean, afterBridge: Boolean = false): List<Step> {
        val rr = RouteRun(dropLegHint, afterBridge)
        fun st(
            name: String, ready: () -> Boolean = { true }, act: () -> Unit = {}, done: () -> Boolean = { true },
            readyMs: Long = 10_000, doneMs: Long = 4_000, tries: Int = 2, fatal: Boolean = true, onMiss: () -> Unit = {},
        ) = Step(name,
            ready = { rr.aborted || ready() }, act = { if (!rr.aborted) act() }, done = { rr.aborted || done() },
            readyMs = readyMs, doneMs = doneMs, tries = tries, optional = true,
            onSkip = { why ->
                if (!rr.aborted) {
                    routeLog("$name olmadı ($why)")
                    onMiss()
                    if (fatal) { rr.aborted = true; sayStatus("Yol tarifi alınamadı: $name") }
                }
            })
        return listOf(
            st("Rota hazırlığı", act = {
                routeRun = rr
                heldSince.clear()
                mapsStartUntil = 0L; pendingNav = null; tollWatchUntil = 0L; navCheck = null
                if (!afterBridge) bridgeLeg = null
                // v0.9.11: eski rota kapatılmaz. Martı'nın düğmesi Haritalar'a doğrudan navigasyon gönderir, eski
                // rotanın yerine geçer (14.12 kayıtları: kapatma her işte 5-7 sn sürüyor, Haritalar gidip geliyordu).
                // Yeni rota, Haritalar'daki süre/mesafe değişince ya da "Navigasyon başlatılıyor" bildiriminden anlaşılır.
                rr.oldNav = mapsNavOpen
                Car.refresh(this)
                routeLog("Martı'dan yol tarifi alınıyor" + if (rr.oldNav) " · Haritalar'daki eski rotanın yerine geçecek" else "")
                sayStatus("Yol tarifi alınıyor")
            }),
            st("Yolculuk paneli",
                act = { if (!martiTop()) bringMarti() else leaveSubScreens() },
                done = { held("r.sheet", martiTop() && sheetForRoute(), 300) },
                doneMs = 3500, tries = 5, onMiss = { speaker?.say("Martı panelini bulamadım, yol tarifini alamadım.") }),
            // Düğme etkinleşir etkinleşmez basılır (kabulden hemen sonra bir an pasif olabiliyor)
            st("Yol Tarifi'ne bas",
                ready = { martiTop() && sheetForRoute() && routeButtonEnabled() },
                act = { Nav.markRouteRequested(); pressMartiRoute(rr, again = rr.pressedAt > 0) },
                done = { topPackage() == MAPS || freshRoute(rr) },
                readyMs = 15_000, doneMs = 4000, tries = 2, fatal = false,
                onMiss = { if (rr.pressedAt == 0L) rr.fallback = true }),
            st("Haritalar rotayı açsın",
                ready = {
                    if (!rr.fallback && !rr.aborted && statusNote != "Haritalar rotayı hazırlıyor") sayStatus("Haritalar rotayı hazırlıyor")
                    // Android Auto'da rota araç ekranında açılır, telefonda Haritalar öne gelmeyebilir:
                    // 8 sn'de gelmediyse bir kez öne alıp bakılır (14.12 01:36 kaydı: 52 sn boşuna beklendi)
                    val waited = System.currentTimeMillis() - rr.pressedAt
                    if (!rr.fallback && rr.pressedAt > 0 && waited > 8_000 && !rr.peeked && topPackage() != MAPS) {
                        rr.peeked = true
                        routeLog("Haritalar 8 sn'de öne gelmedi, öne alınıp bakılıyor")
                        launch(MAPS, "Haritalar")
                    }
                    rr.fallback || freshRoute(rr)
                },
                act = {
                    if (!rr.fallback) routeLog("Haritalar yeni rotayı gösterdi · basıştan " +
                        "${(System.currentTimeMillis() - rr.pressedAt) / 1000} sn sonra · Android Auto: ${Car.label()}")
                },
                readyMs = 45_000, fatal = false,
                onMiss = {
                    val t = mapsTexts()
                    if (topPackage() == MAPS && mapsNavOn(t) && !mapsPreviewOn(t)) {
                        // Navigasyon 45 sn boyunca hiç değişmeden sürdü: Martı aynı hedefi göndermiştir
                        rr.direct = true; rr.startAt = rr.pressedAt; rr.plan = PLAN_GO
                        routeLog("Haritalar'daki navigasyon değişmedi (aynı hedef): olduğu gibi sürüyor")
                    } else { rr.fallback = true; routeMiss(rr, "45 sn beklendi") }
                }),
            st("Rota açıldı mı", act = {
                if (rr.fallback) {
                    rr.aborted = true
                    val car = Car.connected == true
                    routeLog("Martı'nın yol tarifi Haritalar'da görünmedi" + if (car) " (Android Auto: araç ekranına bak)" else "")
                    speaker?.say(if (car) "Araç ekranında rotayı kontrol et." else "Yol tarifi açılmadı. Martı'dan sen aç.")
                    sayStatus(if (car) "Araç ekranında rotayı kontrol et" else "Yol tarifi alınamadı: Martı'dan sen aç")
                }
            }),
            st("Rota önizlemesi",
                ready = {
                    val t = mapsTexts()
                    rr.direct ||
                        (mapsNavStartNotifAt > rr.pressedAt && rr.pressedAt > 0 && topPackage() != MAPS) ||
                        held("r.preview", topPackage() == MAPS && (mapsPreviewReady(t) || (mapsNavOn(t) && !mapsPreviewOn(t))), 500)
                },
                act = {
                    if (!rr.direct) {
                        if (topPackage() != MAPS && mapsNavStartNotifAt > rr.pressedAt) {
                            // Android Auto: navigasyon araç ekranında başladı, telefonda Haritalar arkada
                            rr.direct = true; rr.startAt = rr.pressedAt; rr.plan = PLAN_GO
                            routeLog("Navigasyon araç ekranında başladı (Haritalar bildirimi)")
                        } else decideRoute(rr)
                    }
                }, readyMs = 20_000,
                onMiss = { speaker?.say("Haritalar rotayı göstermedi. Kontrol et.") }),
            st("Başla",
                ready = {
                    // Martı'nın bağlantısı önizlemeyi açıp navigasyonu birkaç saniye içinde kendi başlatabiliyor
                    // (14.12 03:23 kaydı: önizleme 5 sn sonra kendiliğinden navigasyona döndü, "Başla olmadı" dendi).
                    // Önizleme 4 sn yerinde durursa Başla'ya basılır; navigasyon kendiliğinden başladıysa basılmaz.
                    val t = mapsTexts()
                    rr.direct || rr.leaveToDriver || !prefs.autoStartNav ||
                        held("r.auto", topPackage() == MAPS && mapsNavOn(t) && !mapsPreviewOn(t), 800) ||
                        held("r.start", topPackage() == MAPS && mapsPreviewReady(t), 4000)
                },
                act = {
                    val t = mapsTexts()
                    if (!rr.direct && !rr.leaveToDriver && mapsNavOn(t) && !mapsPreviewOn(t)) {
                        rr.direct = true; rr.startAt = rr.pressedAt
                        routeLog("Navigasyon kendiliğinden başladı (Başla'ya gerek kalmadı)")
                    } else pressStart(rr)
                },
                done = { rr.leaveToDriver || navRunning(rr) },
                readyMs = 15_000, doneMs = 9000, tries = 3,
                onMiss = {
                    speaker?.say(if (rr.direct) "Navigasyon başlamadı. Haritalar'ı kontrol et."
                        else "Navigasyon başlamadı. Haritalar'da Başla'ya sen bas.")
                }),
            st("Navigasyon başladı", act = {
                if (!rr.leaveToDriver) {
                    rr.started = true
                    navStartedAt = rr.startAt - 2500
                    lastMapsNavAt = System.currentTimeMillis()
                    if (!rr.dropLeg && rr.plan != PLAN_BRIDGE) pickupNavAt = rr.startAt
                    routeLog("Navigasyon başladı (" + (if (rr.fallback) "adrese doğrudan, " else "") + "doğrulandı)" +
                        (Nav.mapsEtaMin?.takeIf { Nav.mapsAt > rr.startAt }?.let { " · $it dk" } ?: "") +
                        (Nav.mapsKm?.takeIf { Nav.mapsAt > rr.startAt }?.let { " · ${fmtKm(it)} km" } ?: ""))
                }
            }),
            st("Asistana dön",
                ready = { held("r.back", true, 300) },
                act = {
                    if (rr.started && restOnCover() && topPackage() == MAPS) {
                        routeLog("Asistana dönülüyor")
                        bringMarti()
                    }
                },
                done = { !rr.started || !restOnCover() || martiTop() },
                doneMs = 4000, tries = 2, fatal = false),
            // Yedek yolla açıldıysa "adresi kontrol et" yazısı perdede kalır
            st("Rota tamam", act = { if (!rr.fallback) sayStatus(""); scheduleCover() }),
        )
    }

    /** MapsLinkActivity: yol tarifi akışı sürerken Martı'nın bağlantısı olduğu gibi Haritalar'a iletilir (önizleme açılsın). */
    fun wantsRawLink(): Boolean {
        val rr = routeRun ?: return false
        return !rr.aborted && rr.pressedAt > 0 && System.currentTimeMillis() - rr.pressedAt < 10_000
    }

    /** Perdedeki "Yol tarifi" düğmesi: Martı'dan yol tarifi alır (hangi bacak olduğunu Martı'nın paneli belirler). */
    private fun routeTo(requested: Tracker.Phase) {
        val now = System.currentTimeMillis()
        if (runner.isRunning(FLOW_ROUTE) || (requested == lastRouteLeg && now - lastRouteAt < 5_000L)) {
            routeLog("Yol tarifi zaten alınıyor, tekrar başlatılmadı")
            return
        }
        val ok = runner.start(Flow(FLOW_ROUTE, 3, routeSteps(requested == Tracker.Phase.DROPOFF), onDone = { scheduleCover() }))
        if (!ok) sayStatus("Başka bir işlem sürüyor, biraz sonra dene")
    }

    /**
     * Rota planı: ücretli yollardan kaçın (Avrasya/YSS yok). Yaka değişiyorsa önce 15 Temmuz ya da FSM'nin
     * karşı çıkışına git; köprü geçilince [onLocation] varışa ikinci navigasyonu açar.
     */
    private fun navigate(target: Nav.Point?, addr: String): Boolean {
        if (!prefs.ownRoute) return startNav(target, addr)
        bridgeLeg = null
        val cur = Tracker.lastLocation
        val destAsia = target?.let { RoutePlan.isAsia(it.lat, it.lng) } ?: RoutePlan.isAsiaByAddress(addr)
        tollWatchUntil = System.currentTimeMillis() + 90_000
        if (cur == null || destAsia == null) return startNav(target, addr, avoidTolls = true)
        val curAsia = RoutePlan.isAsia(cur.latitude, cur.longitude)
        if (curAsia == destAsia) return startNav(target, addr, avoidTolls = true)
        tollWatchUntil = 0L   // köprü bacağı: köprü ücreti olağan
        navCheck = null
        val ref = RoutePlan.FSM
        val (tLat, tLng) = target?.let { it.lat to it.lng }
            ?: (if (destAsia) ref.asLat to ref.asLng else ref.euLat to ref.euLng)
        val b = RoutePlan.pickBridge(prefs.bridgeChoice, cur.latitude, cur.longitude, tLat, tLng, curAsia)
        val (eLat, eLng) = RoutePlan.exitOf(b, curAsia)
        bridgeLeg = BridgeLeg(target, addr, destAsia, b.name)
        Recorder.log(this, "HARITA", "Yaka değişiyor: önce ${b.name}, köprüden sonra ücretli yollardan kaçınarak varışa")
        speaker?.say("Önce ${b.name.removeSuffix(" Köprüsü")} köprüsüne rota açıldı.")
        return startNav(Nav.Point(eLat, eLng, "köprü"), b.name)
    }

    /**
     * Haritalar rotayı gösterince iki denetim:
     *  1) Mesafe Martı'nın yazdığından çok fazlaysa adresten bulunan konum yanlıştır (aynı adlı başka sokak):
     *     navigasyon adres yazısıyla yeniden açılır.
     *  2) "Ücretli yollardan kaçın" istendiği halde rota ücretli geçiş içeriyorsa sesli uyarır.
     */
    private fun checkRouteSanity(texts: List<String>, now: Long) {
        if (now < navStartedAt + 2500) return
        val c = navCheck
        val mk = Nav.mapsKm
        if (c != null && now > navStartedAt + 45_000) navCheck = null
        // Haritalar yeni rotayı çizene kadar eski rotanın mesafesi ekranda kalır: onu sayma
        // (13.12 16:57 kaydı: biten işin 13 km'si okunup rota gereksiz yere yeniden açıldı)
        else if (c != null && mk != null && mk == Nav.staleKm && now < navStartedAt + 10_000) { }
        else if (c != null && mk != null && Nav.mapsAt > navStartedAt + 2500) {
            navCheck = null
            if (mk > c.km * 1.6 + 3.0) {
                // Rota yeniden AÇILMAZ: adres yazısıyla arama başka bir yere götürebiliyor
                // (13.12 16:57: "Sahrayı Cedit, İnönü Cd. 12B" yerine Ataşehir Yeni Sahra'daki İnönü Cd. 12B açıldı).
                Recorder.log(this, "HARITA", "Haritalar ${fmtKm(mk)} km gösteriyor, Martı ${fmtKm(c.km)} km (yalnız kayıt)")
            }
        }
        if (prefs.ownRoute && now < tollWatchUntil && texts.any {
                it.contains("Kalan ücretli geçiş", true) || (it.startsWith("Seçili rota", true) && it.contains("ücretli geçiş var", true))
            }) {
            tollWatchUntil = 0L
            // Ücretli rotada Başla'ya asistan basmaz: sürücü rotayı kendi seçsin (13.12 16:13 kaydı)
            mapsStartUntil = 0L
            Recorder.log(this, "HARITA", "Haritalar ücretli geçişli rota seçti (kaçınma uygulanmadı), Başla'ya basılmayacak")
            speaker?.say("Dikkat, bu rotada ücretli geçiş var. Rotayı kendin seç.")
        }
    }

    /** Konum köprünün karşı yakasına geçti mi? Geçtiyse varış navigasyonunu aç. */
    private fun checkBridgePassed(loc: Location) {
        val bl = bridgeLeg ?: return
        if (RoutePlan.isAsia(loc.latitude, loc.longitude) != bl.destAsia) return
        bridgeLeg = null
        if (bl.target == null && Features.MARTI_AUTOMATION && phase != Tracker.Phase.NONE) {
            // Köprüden sonra da yol tarifi Martı'dan alınır (tam adres), ücretli geçiş varsa ücretsize çevrilir
            routeLog("${bl.bridge} geçildi, Martı'dan yeniden yol tarifi alınıyor")
            speaker?.say("Köprü geçildi, rota güncelleniyor.")
            if (runner.start(Flow(FLOW_ROUTE, 3, routeSteps(phase == Tracker.Phase.DROPOFF, afterBridge = true),
                    onDone = { scheduleCover() }))) return
            routeLog("Başka akış sürüyor: tam adrese doğrudan rota açılıyor")
        }
        Recorder.log(this, "HARITA", "${bl.bridge} geçildi, varışa rota açılıyor (ücretli yollardan kaçınarak)")
        speaker?.say("Köprü geçildi, rota güncellendi.")
        mapsStartUntil = System.currentTimeMillis() + 20_000
        mapsStartDirect = true; staleStartLogged = false
        navStartedAt = System.currentTimeMillis()
        tollWatchUntil = navStartedAt + 90_000
        startNav(bl.target, bl.addr, avoidTolls = true)
    }

    /** MapsLinkActivity: Martı'nın bağlantısındaki konuma kendi rota planımızla git. */
    fun navigateToLink(lat: Double, lng: Double): Boolean {
        if (!prefs.ownRoute || wantsRawLink()) return false
        mapsStartDirect = true
        return navigate(Nav.Point(lat, lng, "martı"), "")
    }

    /** MapsLinkActivity, Martı'nın konum bağlantısını yakalayınca çağırır. */
    fun onMapsLink(lat: Double, lng: Double) {
        val leg = if (phase == Tracker.Phase.DROPOFF) Tracker.Phase.DROPOFF else Tracker.Phase.PICKUP
        Nav.onMartiLink(lat, lng, leg)
        if (!prefs.linkSeen) prefs.linkSeen = true
        navStartedAt = System.currentTimeMillis()
        Recorder.log(this, "HARITA", "Martı konumu alındı (${if (leg == Tracker.Phase.DROPOFF) "varış" else "alış"})")
    }

    /** Yolcuyu arama adımları: ana panel → sohbet → Yolcuyu ara → hoparlör → arama bitince Martı. */
    private fun callSteps(why: String): List<Step> {
        var pressedAt = 0L
        // Adresteyim'den sonra Martı'nın kod ekranı arkada açık kalıyor; orada "Yolcuyu ara" yok
        // (14.12 00:11 ve 00:30 kayıtları: arama hiç yapılamadı). Önce kod ekranı kapatılır.
        val leaveCode = Step("Kod ekranını kapat",
            act = { if (martiTop() && MartiScreen.isCodeScreen(mt())) performGlobalAction(GLOBAL_ACTION_BACK) },
            done = { !MartiScreen.isCodeScreen(mt()) }, doneMs = 2500, tries = 3, optional = true)
        return sheetSteps(chatOk = true) + leaveCode + sheetSteps(chatOk = true) + listOf(
            Step("Yolcuyu ara",
                act = {
                    pressedAt = System.currentTimeMillis()
                    if (!inCall()) { sayStatus("Yolcu aranıyor"); pressCall() }
                },
                done = { callSeenAt > pressedAt || inCall() },
                doneMs = 9000, tries = 2),
            Step("Arama başladı", ready = { inCall() }, readyMs = 20_000, optional = true),
            Step("Hoparlör",
                ready = { rootWhere("incallui") != null || !inCall() },
                act = { if (inCall()) applyCallRoute("giden arama") },
                done = { !inCall() || callRouteOk() },
                readyMs = 6000, doneMs = 2500, tries = 3, optional = true),
            Step("Arama bitti", ready = { !inCall() && System.currentTimeMillis() - callSeenAt > 3000 },
                readyMs = 10 * 60_000L, optional = true,
                act = { Recorder.log(this, "ARAMA", "Arama bitti ($why)"); sayStatus("") }),
        ) + tidySteps("arama bitti")
    }

    /** Yolcuya yaklaşınca ya da perdeden: Adresteyim → (ara) → kodu iste. */
    private fun startArrive(auto: Boolean) {
        arriveStarted = true
        // Kendiliğinden (ayarlanan mesafeye girince) basıldıysa araç henüz yoldadır; perdeden basıldıysa adrestesin
        val arriveText = if (auto) "Yaklaştım, birazdan oradayım." else "Adrese geldim, sizi bekliyorum."
        val steps = ArrayList<Step>()
        steps += sheetSteps()
        steps += Step("Adresteyim",
            ready = {
                val t = mt()
                MartiScreen.hasCodeButton(t) || MartiScreen.isCodeScreen(t) || arrivedButtonEnabled()
            },
            act = {
                val t = mt()
                if (!MartiScreen.hasCodeButton(t) && !MartiScreen.isCodeScreen(t)) pressArrivedButton()
            },
            done = { val t = mt(); MartiScreen.hasCodeButton(t) || MartiScreen.isCodeScreen(t) },
            readyMs = if (auto) 120_000 else 15_000, doneMs = 4000, tries = 3)
        steps += Step("Adresteyim tamam", act = {
            arrived = true
            arrivedAt = System.currentTimeMillis()
            Recorder.log(this, "ASISTAN", "Adresteyim gönderildi")
            if (!(auto && prefs.arriveMode in 0..1)) speaker?.say("Adresteyim gönderildi.")
        })
        when (prefs.arriveMode) {
            0 -> if (auto) steps += passengerCallSteps("adresteyim")
            1 -> {
                steps += messageSteps({ arriveText }, "Adrese geldim.")
                if (auto) steps += passengerCallSteps("adresteyim")
            }
            2 -> {
                steps += messageSteps({ arriveText }, "Adrese geldim.")
                steps += Step("Cevap bekle", act = {
                    h.removeCallbacks(arriveReplyCheck)
        h.removeCallbacks(acceptReplyCheck)
                    h.postDelayed(arriveReplyCheck, replyWaitMs())
                })
            }
        }
        // Martı'nın kod ekranı burada AÇILMAZ: açık kalınca "Yolcuyu ara" bulunamıyordu (14.12 kaydı).
        // Kod girilince [submitCode] "Kodu Gir"e kendisi basar. Adresteyim'den sonra Martı kod ekranını
        // kendiliğinden açtıysa toparlama kapatır.
        steps += tidySteps("adresteyim", maps = false)
        steps += Step("Kodu iste", act = { askCode() })
        runner.start(Flow(FLOW_ARRIVE, 3, steps, onFail = { s ->
            arriveStarted = false
            Recorder.log(this, "ASISTAN", "Adresteyim akışı durdu: $s")
            speaker?.say("Adresteyim düğmesine basamadım.")
            sayStatus("")
        }), force = !auto)
    }

    /** Perdede kod kartını açar (sessiz). Perde gizliyse geri getirir. */
    private fun askCode() {
        if (phase != Tracker.Phase.PICKUP) return
        codeWanted = true
        peekUntil = 0L
        coverSuppressUntil = 0L
        martiNeedsUser = false
        sayStatus("")
        if (!martiTop() && !inCall()) bringMarti()
        refreshCover()
        h.postDelayed({ refreshCover() }, 700)
        Recorder.log(this, "KOD", if (cover?.codeOpen == true) "Kod kartı açıldı" else "Kod kartı istendi (perde gelince açılacak)")
        listenForCode()
    }

    /** Sesle kod: sesli uyarı yapmadan dinler (ayar açıksa). */
    private fun listenForCode() {
        val v = voice
        if (v == null || !prefs.voiceCode || !v.available()) {
            cover?.setCodeStatus("Yolcunun kodunu girin")
            return
        }
        cover?.setCodeStatus("Kodu girin ya da söyleyin")
        v.listen({ code ->
            if (!codeWanted) return@listen
            cover?.showCode(code)
            submitCode(code)
        }, {
            cover?.setCodeStatus("Dinleme durdu, tuşlarla girin")
        })
    }

    /** Perdeden ya da sesle gelen kod. */
    private fun submitCode(code: String) {
        if (code.length != 4) return
        codeSubmittedAt = System.currentTimeMillis()
        h.removeCallbacks(arriveReplyCheck)
        h.removeCallbacks(acceptReplyCheck)
        voice?.cancel()
        cover?.setCodeStatus("Martı'ya giriliyor…")
        codeAttempt = 0
        Recorder.log(this, "KOD", "Kod deneniyor")
        val steps = sheetSteps() + listOf(
            Step("Adresteyim (gerekirse)",
                ready = { val t = mt(); MartiScreen.isCodeScreen(t) || MartiScreen.hasCodeButton(t) || arrivedButtonEnabled() },
                act = { val t = mt(); if (!MartiScreen.isCodeScreen(t) && !MartiScreen.hasCodeButton(t)) pressArrivedButton() },
                done = { val t = mt(); MartiScreen.isCodeScreen(t) || MartiScreen.hasCodeButton(t) },
                readyMs = 8000, doneMs = 4000, tries = 2),
            Step("Kodu Gir",
                act = {
                    arrived = true
                    val r = martiRoot()
                    if (r != null && !MartiScreen.isCodeScreen(textsOf(r))) clickByText(r, "Kodu Gir", exact = true)
                },
                done = { MartiScreen.isCodeScreen(mt()) }, doneMs = 3000, tries = 2),
            // 1. deneme: kutuya dokun + rakam rakam, 2.: panodan yapıştır, 3.: yine rakam rakam
            Step("Kodu yaz",
                ready = { MartiScreen.isCodeScreen(mt()) },
                act = { writeCode(code, codeAttempt++) },
                done = { startButton()?.isEnabled == true },
                readyMs = 4000, doneMs = 3500, tries = 3),
            Step("Yolculuğu Başlat",
                act = { startButton()?.let { clickNode(it) } },
                done = { val t = mt(); !MartiScreen.isCodeScreen(t) || MartiScreen.isWrongCode(t) },
                doneMs = 6000, tries = 1, optional = true),
            Step("Sonuç", act = {
                val t = mt()
                if (MartiScreen.isCodeScreen(t)) {
                    Recorder.log(this, "KOD", if (MartiScreen.isWrongCode(t)) "Martı kodu kabul etmedi (yanlış kod)" else "Yolculuğu Başlat sonuç vermedi")
                    speaker?.say("Kod kabul edilmedi.")
                    cover?.showCode("")
                    cover?.setCodeStatus("Kod kabul edilmedi, tekrar girin")
                    h.postDelayed({ listenForCode() }, 1500)
                } else {
                    val started = MartiScreen.isTripSheet(t) && MartiScreen.hasFinishButton(t)
                    Recorder.log(this, "KOD", if (started) "Kod kabul edildi, yolculuk başladı" else "Kod ekranı kapandı, yolculuğun başlaması bekleniyor")
                    codeWanted = false
                    cover?.closeCode()
                    // Martı ekranının yeniden görünmesini beklemeden varış aşamasına geç (13.12: rota 84 sn gecikti)
                    // (son ekran değişikliği tarama aralığına takılınca Martı ekranı bir daha okunmuyordu)
                    for (ms in longArrayOf(1200, 3000, 6000, 10_000)) h.postDelayed({
                        val r = martiRoot()
                        val t2 = textsOf(r)
                        if (phase == Tracker.Phase.PICKUP && MartiScreen.isTripSheet(t2) && MartiScreen.hasFinishButton(t2)) {
                            onPickedUp(r, prefs.martiPackage)
                        }
                    }, ms)
                    // Kod ekranı kapandı ama yolculuk başlamadıysa (kod aslında girilmemiş) kartı yeniden aç
                    h.postDelayed({
                        val t3 = mt()
                        if (phase == Tracker.Phase.PICKUP && !codeWanted && martiTop() &&
                            (MartiScreen.isCodeScreen(t3) || MartiScreen.hasCodeButton(t3))) {
                            Recorder.log(this, "KOD", "Yolculuk başlamadı, kod yeniden isteniyor")
                            speaker?.say("Kod girilmemiş görünüyor, tekrar girin.")
                            askCode()
                        }
                    }, 14_000)
                }
            }),
        )
        runner.start(Flow(FLOW_CODE, 4, steps, onFail = { s ->
            Recorder.log(this, "KOD", "Kod girilemedi: $s · kutudaki: '${codeBoxText() ?: "-"}'")
            copyToClipboard(code)
            speaker?.say("Kodu yazamadım. Martı'yı açıyorum.")
            cover?.setCodeStatus("Girilemedi · kod panoda: $code")
            codeWanted = false
            cover?.closeCode()
            peek()
        }), force = true)
    }

    private fun codeBox(): AccessibilityNodeInfo? {
        val r = martiRoot() ?: return null
        if (!MartiScreen.isCodeScreen(textsOf(r))) return null
        return findNodeBy(r) { it.isEditable }
    }

    private fun codeBoxText(): String? = codeBox()?.text?.toString()

    private fun setBoxText(text: String): Boolean {
        val e = codeBox() ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        ourClickAt = System.currentTimeMillis()
        return e.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun copyToClipboard(text: String) {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("kod", text))
        } catch (_: Exception) {}
    }

    /**
     * Kodu sadece "Yolculuk Doğrulaması" ekranındaki kutuya yazar (sohbet kutusuna asla).
     * Martı'nın kutusu tek seferde verilen metni almıyor: önce kutuya dokunulur (klavye/odak),
     * sonra rakamlar tek tek eklenir. İkinci denemede panodan yapıştırılır.
     */
    private fun writeCode(code: String, attempt: Int) {
        val edit = codeBox() ?: return
        ourClickAt = System.currentTimeMillis()
        edit.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (attempt % 2 == 1) {
            copyToClipboard(code)
            h.postDelayed({
                setBoxText("")
                ourClickAt = System.currentTimeMillis()
                val ok = codeBox()?.performAction(AccessibilityNodeInfo.ACTION_PASTE) == true
                Recorder.log(this, "KOD", "Panodan yapıştırıldı: ${if (ok) "tamam" else "olmadı"}")
            }, 350)
            return
        }
        Recorder.log(this, "KOD", "Kod rakam rakam yazılıyor (deneme ${attempt + 1})")
        h.postDelayed({ setBoxText("") }, 300)
        code.indices.forEach { i ->
            h.postDelayed({
                if (!setBoxText(code.substring(0, i + 1))) Recorder.log(this, "KOD", "${i + 1}. rakam yazılamadı")
                if (i == code.length - 1) {
                    h.postDelayed({
                        if (MartiScreen.isCodeScreen(mt())) Recorder.log(this, "KOD", "Kutuda: '${codeBoxText() ?: "-"}' · Başlat ${if (startButton()?.isEnabled == true) "aktif" else "pasif"}")
                    }, 400)
                }
            }, 550L + i * 260L)
        }
    }

    private fun startButton(): AccessibilityNodeInfo? {
        val r = martiRoot() ?: return null
        val n = findNode(r, "Yolculuğu Başlat", exact = true) ?: return null
        var cur: AccessibilityNodeInfo? = n
        var d = 0
        while (cur != null && !cur.isClickable && d < 4) { cur = cur.parent; d++ }
        return cur ?: n
    }

    private fun arrivedNode(): AccessibilityNodeInfo? =
        martiRoot()?.let { r -> findNodeWhere(r) { MartiScreen.isArrivedLabel(it) } }

    private fun arrivedButtonEnabled(): Boolean = arrivedNode()?.isEnabled == true

    private fun pressArrivedButton() {
        val n = arrivedNode() ?: return
        if (!n.isEnabled) { sayStatus("Adresteyim henüz açılmadı"); return }
        if (clickNode(n)) Recorder.log(this, "ASISTAN", "Adresteyim'e basıldı")
    }

    // ------------------------------------------------------------------ v0.6.5: yolcuyla mesajlaşma

    private fun clearConversation() {
        chatLog.clear(); seenMsgs.clear(); sentTexts.clear()
        lastPassengerMsgAt = 0L; chatHintAt = 0L; chatReadPending = false
        arrivedAt = 0L; acceptMsgAt = 0L; callAttempts = 0; passengerCallActive = false
        passengerPhones.clear(); waLocationPhone = null; pickupOverride = false
        pendingMsgs.clear()
        h.removeCallbacks(arriveReplyCheck)
        h.removeCallbacks(acceptReplyCheck)
    }

    private fun addChat(who: String, text: String) {
        chatLog += "$who: ${text.replace("\n", " ").take(120)}"
        while (chatLog.size > 8) chatLog.removeAt(0)
        scheduleCover()
    }

    /** Kabulde yolcuya giden ilk mesaj (plaka/araç bilgisi yok). */
    private fun acceptMessage(): String {
        val eta = legMin ?: Nav.freshEta(navStartedAt + 2500)
        return if (eta != null) "Merhaba, yoldayım. Yaklaşık $eta dk içinde oradayım." else "Merhaba, yoldayım, birazdan oradayım."
    }

    /** Martı sohbetini açar, [text]i yazıp gönderir; yazamazsa hazır cevap [chip]e basar. Sohbet açık kalır (cevaplar canlı okunur). */
    private fun messageSteps(text: () -> String, chip: String?, onSent: () -> Unit = {}): List<Step> {
        var msg = ""
        var sent = false
        return sheetSteps() + listOf(
            Step("Sohbet aç", act = { chatOpenTry = 0; openChat() },
                done = { MartiScreen.isChat(mt()) }, doneMs = 2500, tries = 3),
            Step("Mesajı yaz", act = { msg = text(); chatTypeAttempt = 0; typeChat(msg, chatTypeAttempt++) },
                done = { chatBoxHas(msg) }, doneMs = 2500, tries = 2, optional = true),
            Step("Gönder", act = {
                sent = if (chatBoxHas(msg)) pressChatSend() else false
                if (sent) { sentTexts += msg; addChat("Sen", msg); Recorder.log(this, "SOHBET", "Gönderildi: $msg") }
                else if (chip != null) {
                    val r = martiRoot()
                    if (r != null && clickByText(r, chip, exact = true)) {
                        sent = true; sentTexts += chip; addChat("Sen", chip)
                        Recorder.log(this, "SOHBET", "Yazılamadı, hazır cevap gönderildi: $chip")
                    } else Recorder.log(this, "SOHBET", "Mesaj gönderilemedi")
                }
                if (sent) onSent()
            }),
            // Cevap gelirse Martı bildirim gönderir; asistan sohbeti o zaman yeniden açıp okur
            Step("Gönderildi mi", ready = { !chatBoxHas(msg) || msg.isEmpty() }, readyMs = 2500, optional = true),
            closeChatStep("mesaj gönderildi"),
        )
    }

    private fun openChat() {
        val r = martiRoot() ?: return
        val t = textsOf(r)
        if (MartiScreen.isChat(t)) return
        if (MartiScreen.isPlanner(t)) { clickByText(r, "Yolcuyla mesajlaş", exact = true); return }
        val icons = sheetIcons(r)
        if (icons.isEmpty()) { leaveSubScreens(); return }
        icons.getOrNull(chatOpenTry++ % icons.size)?.let { clickNode(it) }
    }

    private fun chatEdit(): AccessibilityNodeInfo? {
        val r = martiRoot() ?: return null
        if (!MartiScreen.isChat(textsOf(r))) return null
        return findNodeBy(r) { it.isEditable }
    }

    private fun chatBoxHas(text: String): Boolean {
        if (text.isBlank()) return false
        val cur = chatEdit()?.text?.toString() ?: return false
        return cur.trim().startsWith(text.take(12).trim())
    }

    private fun typeChat(text: String, attempt: Int) {
        val e = chatEdit() ?: return
        ourClickAt = System.currentTimeMillis()
        e.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        e.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        h.postDelayed({
            val e2 = chatEdit() ?: return@postDelayed
            ourClickAt = System.currentTimeMillis()
            if (attempt % 2 == 0) {
                val ok = e2.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                })
                Recorder.log(this, "SOHBET", "Mesaj kutusuna yazıldı: ${if (ok) "tamam" else "olmadı"}")
            } else {
                copyToClipboard(text)
                val ok = e2.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                Recorder.log(this, "SOHBET", "Mesaj panodan yapıştırıldı: ${if (ok) "tamam" else "olmadı"}")
            }
        }, 350)
    }

    /** Yazı kutusunun içindeki gönder düğmesi. */
    private fun pressChatSend(): Boolean {
        val e = chatEdit() ?: return false
        for (i in 0 until e.childCount) {
            val c = e.getChild(i) ?: continue
            if (c.isClickable) return clickNode(c)
        }
        val er = Rect(); e.getBoundsInScreen(er)
        val r = martiRoot() ?: return false
        val btn = findNodeBy(r) { n ->
            val b = Rect(); n.getBoundsInScreen(b)
            n.isClickable && !n.isEditable && n.className?.toString()?.endsWith("Button") == true &&
                b.left >= er.centerX() && b.top >= er.top - 10 && b.bottom <= er.bottom + 10
        } ?: return false
        return clickNode(btn)
    }

    /** Akış dışından mesaj gönder (meşgulse sıraya al). */
    private fun sendChat(text: String, chip: String?) {
        if (phase == Tracker.Phase.NONE) return
        val f = Flow(FLOW_MSG, 1, messageSteps({ text }, chip, onSent = { msgInFlight = null }),
            onFail = { st -> Recorder.log(this, "SOHBET", "Mesaj akışı durdu: $st") })
        if (runner.busy || !runner.start(f)) {
            if (pendingMsgs.none { it.first == text }) pendingMsgs.addLast(text to chip)
        } else msgInFlight = text to chip
    }

    /** Gönderilmekte olan mesaj (akış yarıda kesilirse yeniden sıraya alınır) ve mesaj başına deneme sayısı. */
    private var msgInFlight: Pair<String, String?>? = null
    private val msgTries = HashMap<String, Int>()

    private fun drainPending() {
        if (phase == Tracker.Phase.NONE || runner.busy) return
        val m = pendingMsgs.removeFirstOrNull()
        if (m != null) sendChat(m.first, m.second)
        else if (chatReadPending) startChatRead()
    }

    private fun requestChatRead() {
        chatHintAt = System.currentTimeMillis()
        chatReadPending = true
        if (!runner.busy) startChatRead()
    }

    private fun startChatRead() {
        val now = System.currentTimeMillis()
        if (now - lastChatReadAt < 8000) return
        chatReadPending = false
        lastChatReadAt = now
        var openedAt = 0L
        runner.start(Flow(FLOW_CHAT, 1, sheetSteps(optional = true, chatOk = true) + listOf(
            Step("Sohbet aç", act = { chatOpenTry = 0; openChat() }, done = { MartiScreen.isChat(mt()) }, doneMs = 2500, tries = 3, optional = true),
            // Mesajlar sohbet ekranı görününce okunur (gerekirse ekran görüntüsünden); okumaya süre tanı
            Step("Mesajı oku", act = { openedAt = System.currentTimeMillis() },
                done = { System.currentTimeMillis() - openedAt > 4500 }, doneMs = 6000, tries = 1, optional = true),
            closeChatStep("mesaj okundu"),
        ) + tidySteps("mesaj okundu")))
    }

    /** Sohbet ekranı görüldü: yeni yolcu mesajlarını işle. */
    private fun onChatScreen(root: AccessibilityNodeInfo, t: List<String>) {
        var fresh = false
        for (m in Chat.messages(t)) {
            if (!seenMsgs.add(m.key)) continue
            if (sentTexts.any { it.trim().equals(m.text.trim(), true) }) continue
            fresh = true
            onPassengerMessage(m.text, "martı")
        }
        val now = System.currentTimeMillis()
        // Uyarı geldi ama mesaj yazı olarak okunamadı: ekran görüntüsünden dene
        if (!fresh && now - chatHintAt < 30_000 && now - lastOcrAt > 20_000) {
            lastOcrAt = now
            h.postDelayed({ ocrChat() }, 1200)
        }
    }

    private fun ocrChat() {
        Ocr.readScreen(this) { txt ->
            h.post {
                if (txt == null) return@post
                Recorder.log(this, "OCR", "Okunan: ${txt.replace("\n", " | ").take(300)}")
                val phone = Chat.phoneIn(txt) ?: return@post
                if (phone !in passengerPhones) {
                    Recorder.log(this, "OCR", "Numara ekrandan okundu")
                    onPassengerPhone(phone)
                }
            }
        }
    }

    private fun onPassengerMessage(text: String, via: String) {
        lastPassengerMsgAt = System.currentTimeMillis()
        h.removeCallbacks(arriveReplyCheck)
        h.removeCallbacks(acceptReplyCheck)
        addChat("Yolcu", text)
        Recorder.log(this, "SOHBET", "Yolcu ($via): $text")
        val phone = Chat.phoneIn(text)
        if (phone != null) {
            if (prefs.speakChat) speaker?.say("Yolcu numara gönderdi.")
            onPassengerPhone(phone); return
        }
        if (prefs.speakChat) speaker?.say("Yolcu yazdı: $text")
        CarNotify.post(this, CarNotify.ID_CHAT, "Yolcu: $text", important = true)
        if (!prefs.aiReplies) return
        if (phase == Tracker.Phase.PICKUP && Chat.asksWhere(text)) { replyWhere(); return }
        if (Chat.isAck(text)) return
        if (Gemini.ready(prefs)) aiReply(text)
    }

    private fun onPassengerPhone(phone: String) {
        passengerPhones += phone
        if (prefs.whatsappAuto && phase == Tracker.Phase.PICKUP) startWhatsApp(phone)
    }

    /** "Neredesiniz?" → GPS'ten semt + kalan süre. */
    private fun replyWhere() {
        val loc = Tracker.lastLocation
        val eta = Nav.freshEta(navStartedAt + 2500)?.let { e ->
            val passed = ((System.currentTimeMillis() - Nav.mapsAt) / 60_000).toInt(); (e - passed).coerceAtLeast(1)
        } ?: legMin
        fun send(place: String?) {
            val msg = buildString {
                append(if (place != null) "Şu an $place civarındayım" else "Yoldayım")
                append(if (eta != null) ", yaklaşık $eta dk içinde oradayım." else ", birazdan oradayım.")
            }
            sendChat(msg, "Birazdan orada olacağım")
        }
        if (loc == null) { send(null); return }
        Nav.placeName(this, loc.latitude, loc.longitude) { name -> h.post { send(name) } }
    }

    private fun aiReply(text: String) {
        val stage = when {
            phase == Tracker.Phase.DROPOFF -> "Yolcu araçta, varışa gidiliyor."
            arrived -> "Sürücü alış adresine vardı, yolcuyu bekliyor."
            else -> "Sürücü yolcuyu almaya gidiyor" + (legMin?.let { ", yaklaşık $it dk uzakta." } ?: ".")
        }
        val prompt = "Durum: $stage\nAlış adresi: ${MartiScreen.shortAddress(Nav.pickupAddr)}\nYolcunun mesajı: \"$text\""
        Gemini.ask(this, prefs, Gemini.PASSENGER_SYSTEM, prompt, json = true) { out ->
            h.post {
                if (out == null) return@post
                try {
                    val o = org.json.JSONObject(out.substring(out.indexOf('{').coerceAtLeast(0), (out.lastIndexOf('}') + 1).coerceAtLeast(1)))
                    val reply = o.optString("reply").trim()
                    val place = o.optString("place").trim()
                    val summary = o.optString("summary").trim()
                    Recorder.log(this, "YZ", "Cevap: '$reply' · yer: '$place'")
                    if (summary.isNotBlank() && prefs.speakChat) speaker?.say(summary)
                    if (reply.isNotBlank()) sendChat(reply.take(160), null)
                    if (place.isNotBlank() && phase == Tracker.Phase.PICKUP) {
                        // Yer adı yolcunun mesajında geçmiyorsa uydurmadır (13.12 20:23: "25 dk" mesajından yer çıkarıldı)
                        if (placeMentioned(place, text)) routeToPassengerPlace(place)
                        else Recorder.log(this, "YZ", "Yer '$place' yolcunun mesajında geçmiyor, rota değiştirilmedi")
                    }
                } catch (e: Exception) {
                    Recorder.log(this, "YZ", "Cevap çözülemedi: ${out.take(120)}")
                }
            }
        }
    }

    private fun placeMentioned(place: String, message: String): Boolean {
        val tr = Locale("tr", "TR")
        fun norm(x: String) = x.lowercase(tr).replace(Regex("[^a-zçğıöşü0-9 ]"), " ")
        val msg = norm(message)
        return norm(place).split(" ").filter { it.length >= 3 }.any { msg.contains(it) }
    }

    /** Yolcunun yazdığı yer adını alış noktası çevresinde bulup rotayı oraya çevirir. */
    private fun routeToPassengerPlace(place: String) {
        // v0.9.8: kendi rota planı kapatıldı; yolcunun tarif ettiği yere asistan rota açmaz, yalnız kayda yazar
        if (!prefs.ownRoute) { Recorder.log(this, "HARITA", "Yolcu bir yer tarif etti (rota açılmadı): $place"); return }
        Nav.findNear(this, place, Nav.pickup) { p ->
            h.post {
                if (p == null || phase != Tracker.Phase.PICKUP) {
                    Recorder.log(this, "HARITA", "Yolcunun tarif ettiği yer bulunamadı: $place"); return@post
                }
                Nav.overridePickup(p)
                navCheck = null
                pickupOverride = true; pickupTrusted = true
                Recorder.log(this, "HARITA", "Yolcunun tarif ettiği yere rota: $place")
                speaker?.say("Yolcunun tarif ettiği yere rota açılıyor.")
                lastRouteLeg = null
                // Alış noktası hep aynı yakadadır: köprü planı denenmez, sadece ücretli yollardan kaçınılır
                bridgeLeg = null
                mapsStartDirect = true; staleStartLogged = false
                tollWatchUntil = System.currentTimeMillis() + 90_000
                pickupNavAt = System.currentTimeMillis()
                startNav(p, place, avoidTolls = true)
            }
        }
    }

    // ------------------------------------------------------------------ v0.6.5: varışta arama (3 deneme)

    private fun replyWaitMs() = (prefs.arriveReplyWaitSec * 1000).toLong().coerceIn(15_000L, 300_000L)

    /** Kabulde gönderilen mesaja cevap gelmedi: yolcuyu ara (başka iş sürüyorsa bitmesini bekler). */
    private fun onAcceptReplyTimeout() {
        if (codeSubmittedAt > acceptMsgAt) return
        if (phase != Tracker.Phase.PICKUP || arrived || arriveStarted || acceptMsgAt == 0L) return
        if (lastPassengerMsgAt > acceptMsgAt) return
        if (noAutoCall) { Recorder.log(this, "ARAMA", "Yolcu kabul mesajına yazmadı ama otomatik arama bu işte kapalı"); return }
        val now = System.currentTimeMillis()
        // Önceki yolcu hâlâ araçta olabilir (iş az önce bitti, araç duruyor) ya da başka işlem / görüşme sürüyor: biraz sonra
        val loc = Tracker.lastLocation
        val moving = loc != null && loc.hasSpeed() && loc.speed > 2.5f && now - loc.time < 10_000
        val prevInCar = now - lastEndedAt < 90_000 && !moving
        if ((runner.busy || inCall() || prevInCar) && acceptReplyTries++ < 24) {
            h.postDelayed(acceptReplyCheck, 5000); return
        }
        Recorder.log(this, "YOLCULUK", "Yolcu kabul mesajına ${prefs.arriveReplyWaitSec.roundToInt()} sn içinde yazmadı, aranıyor")
        startPassengerCall(1, "kabul mesajına cevap yok")
    }

    private fun onArriveReplyTimeout() {
        if (phase != Tracker.Phase.PICKUP || !arrived) return
        // Kod girildiyse yolcu araçta (14.12 01:52 kaydı: kod girildikten 5 sn sonra yolcu arandı)
        if (codeSubmittedAt > arrivedAt) { Recorder.log(this, "ARAMA", "Kod girildi, yolcu aranmadı"); return }
        if (lastPassengerMsgAt > arrivedAt) return
        if (noAutoCall) { Recorder.log(this, "ARAMA", "Yolcu yazmadı ama otomatik arama bu işte kapalı"); return }
        Recorder.log(this, "YOLCULUK", "Yolcu ${prefs.arriveReplyWaitSec.roundToInt()} sn içinde yazmadı, aranıyor")
        startPassengerCall(1, "cevap yok")
    }

    private fun startPassengerCall(attempt: Int, why: String) {
        callAttempts = attempt
        passengerCallActive = true
        Recorder.log(this, "ARAMA", "Yolcu aranıyor · $attempt. deneme ($why)")
        runner.start(Flow(FLOW_CALL, 3, callSteps("yolcu $attempt"), onFail = { st ->
            passengerCallActive = false
            speaker?.say("Arama düğmesini bulamadım.")
            Recorder.log(this, "ASISTAN", "Arama akışı durdu: $st")
            sayStatus("")
        }, onDone = { passengerCallActive = false; scheduleCover() }), force = true)
        scheduleCover()
    }

    /** Perdede "Ulaşılamadı · tekrar dene": aramayı kapat, 10 sn sonra yeniden ara. */
    private fun onUnreachable() {
        lastUserTouchAt = System.currentTimeMillis()
        Recorder.log(this, "ARAMA", "Ulaşılamadı ($callAttempts. deneme)")
        if (inCall()) endCall()
        val next = callAttempts + 1
        sayStatus("10 sn sonra yeniden aranacak ($next. deneme)")
        if (callAttempts >= 3) speaker?.say("Yolcuya ulaşılamadı.")
        h.postDelayed({
            if (phase == Tracker.Phase.PICKUP && !inCall()) startPassengerCall(next, "tekrar dene")
        }, 10_000)
    }

    // ------------------------------------------------------------------ iptal (v0.9.11)
    // Perdede ve Android Auto panelinde "İşi iptal et": önce sebep sorulur (Martı'nın sebepleri + "İptal etmek
    // istemiyorum"), sebep seçilince Martı'da sırayla: İptal Et → sebep → "Yolcun seni bekliyor… İptal et" onayı.
    // (14.12 02:23 ve 13.12 17:08 kayıtlarındaki elle iptal adımları.)

    /** Perdede iptal sebebi seçiliyor (bu ana kadar). */
    private var cancelPickUntil = 0L

    private fun cancelPicking() = phase != Tracker.Phase.NONE && System.currentTimeMillis() < cancelPickUntil

    /** "İşi iptal et": perdede sebep listesi açılır (araç ekranında ayrı liste açılır). */
    private fun openCancelPicker() {
        if (phase == Tracker.Phase.NONE) return
        lastUserTouchAt = System.currentTimeMillis()
        cancelPickUntil = System.currentTimeMillis() + 60_000
        Recorder.log(this, "YOLCULUK", "İptal sebebi soruluyor")
        peekUntil = 0L
        if (!martiTop() && !inCall()) bringMarti()
        h.postDelayed(coverRefresh, 60_500)
        scheduleCover()
    }

    /** Sebep seçildi ([reason]) ya da vazgeçildi (null). */
    private fun onCancelChoice(reason: String?) {
        cancelPickUntil = 0L
        if (reason != null && phase == Tracker.Phase.NONE) { Recorder.log(this, "YOLCULUK", "İptal istendi ama aktif iş yok"); scheduleCover(); return }
        if (reason == null) {
            Recorder.log(this, "YOLCULUK", "İptalden vazgeçildi")
            // Martı'da iptal ekranı açık kaldıysa kapat
            val r = martiRoot()
            if (r != null) {
                val t = textsOf(r)
                if (MartiScreen.isCancelConfirm(t)) clickByText(r, "Vazgeç", exact = true)
                else if (MartiScreen.isCancelReasons(t)) clickByText(r, "İptal Etmek İstemiyorum", exact = true)
            }
            cover?.feedback("İptal etmekten vazgeçildi", Cover.FB_OK, 3000)
            scheduleCover()
            return
        }
        if (inCall()) endCall()
        startCancel(reason)
    }

    /** Sebep listesinde [reason]'a basar; görünmüyorsa listeyi kaydırır. Basıldıysa true. */
    private fun tapCancelReason(reason: String): Boolean {
        val root = martiRoot() ?: return false
        val key = reason.trimEnd('.')
        val n = findNodeWhere(root) { it.trimEnd('.').equals(key, true) }
        val dm = resources.displayMetrics
        if (n != null) {
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.height() >= 60 && r.top >= 0 && r.bottom <= dm.heightPixels) {
                if (clickNode(n)) { Recorder.log(this, "YOLCULUK", "İptal sebebi seçildi: $key"); return true }
                tapAt(r, "İptal sebebi: $key")
                return true
            }
        }
        // Görünmüyor: listeyi aşağı kaydır
        val list = findNodeBy(root) { it.isScrollable }
        if (list != null && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            Recorder.log(this, "YOLCULUK", "İptal sebepleri kaydırıldı ($key aranıyor)")
            return false
        }
        val head = findNodeWhere(root) { it.contains("neden iptal etmek istiyorsun", true) }
        val hr = Rect(); head?.getBoundsInScreen(hr)
        val x = dm.widthPixels / 2f
        val yFrom = (dm.heightPixels * 0.85f)
        val yTo = if (head != null) hr.bottom + 80f else dm.heightPixels * 0.6f
        val path = Path().apply { moveTo(x, yFrom); lineTo(x, yTo) }
        hideCoverFor(1500)
        ourClickAt = System.currentTimeMillis()
        h.postDelayed({ dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 400)).build(), null, null) }, 200)
        Recorder.log(this, "YOLCULUK", "İptal sebepleri elle kaydırılıyor ($key aranıyor)")
        return false
    }

    private fun hideCoverFor(ms: Long) {
        coverSuppressUntil = System.currentTimeMillis() + ms
        cover?.hide()
        h.postDelayed({ scheduleCover() }, ms + 100)
    }

    /** Ekranda bir noktaya dokunur (tıklanamayan Compose öğeleri için). Perde önce çekilir. */
    private fun tapAt(r: Rect, what: String) {
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 80)).build()
        hideCoverFor(1500)
        ourClickAt = System.currentTimeMillis()
        Recorder.log(this, "ASISTAN", "Dokunuluyor: $what $r")
        h.postDelayed({ dispatchGesture(g, null, null) }, 200)
    }

    /** Martı'da işi [reason] sebebiyle iptal eder: İptal Et → sebep → onay → iş kapandı mı. */
    private fun startCancel(reason: String) {
        lastUserTouchAt = System.currentTimeMillis()
        cancelScreenAt = System.currentTimeMillis()
        var picked = false
        var confirmed = false
        Recorder.log(this, "YOLCULUK", "İptal ediliyor · sebep: ${reason.trimEnd('.')}")
        // Martı'da iptal ekranı zaten açıksa (sen açtıysan) oradan devam edilir
        fun onCancelScreen() = martiTop() && mt().let { MartiScreen.isCancelReasons(it) || MartiScreen.isCancelConfirm(it) }
        val start = sheetSteps().map { st ->
            Step(st.name, act = { if (!onCancelScreen()) st.act() }, done = { onCancelScreen() || st.done() },
                doneMs = st.doneMs, tries = st.tries, optional = st.optional)
        }
        runner.start(Flow(FLOW_CANCEL, 4, start + listOf(
            Step("İptal Et",
                act = {
                    val r = martiRoot()
                    val t = textsOf(r)
                    if (r != null && !MartiScreen.isCancelReasons(t) && !MartiScreen.isCancelConfirm(t)) clickByText(r, "İptal Et", exact = true)
                },
                done = { val t = mt(); MartiScreen.isCancelReasons(t) || MartiScreen.isCancelConfirm(t) },
                doneMs = 3000, tries = 3),
            Step("Sebep",
                ready = { val t = mt(); MartiScreen.isCancelConfirm(t) || held("c.reasons", MartiScreen.isCancelReasons(t), 400) },
                act = { if (MartiScreen.isCancelReasons(mt()) && !MartiScreen.isCancelConfirm(mt())) picked = tapCancelReason(reason) },
                done = { val t = mt(); MartiScreen.isCancelConfirm(t) || (picked && !MartiScreen.isCancelReasons(t)) },
                doneMs = 2500, tries = 5),
            Step("Onayla",
                ready = { val t = mt(); MartiScreen.isCancelConfirm(t) || !MartiScreen.isCancelReasons(t) },
                act = {
                    val r = martiRoot()
                    if (r != null && MartiScreen.isCancelConfirm(textsOf(r))) {
                        confirmed = clickByText(r, "İptal et", exact = true)
                        Recorder.log(this, "YOLCULUK", "İptal onayı: " + if (confirmed) "İptal et'e basıldı" else "basılamadı")
                    }
                },
                done = { !MartiScreen.isCancelConfirm(mt()) },
                readyMs = 5000, doneMs = 3500, tries = 2),
            Step("İş kapandı",
                ready = { phase == Tracker.Phase.NONE || !MartiScreen.isTripSheet(mt()) && !MartiScreen.isCancelReasons(mt()) },
                act = { cover?.feedback("İş iptal edildi", Cover.FB_OK, 4000) },
                readyMs = 10_000, optional = true),
        ), onFail = { st ->
            Recorder.log(this, "YOLCULUK", "İptal akışı durdu: $st")
            speaker?.say("İptal edemedim, Martı'yı gösteriyorum.")
            peek()
        }), force = true)
        scheduleCover()
    }

    /** WhatsApp konumuna giderken Adresteyim'i Haritalar'ın kalan mesafesine göre bas. */
    private fun checkArriveByMaps() {
        if (phase != Tracker.Phase.PICKUP || arrived || arriveStarted) return
        if (!Features.MARTI_AUTOMATION || !prefs.autoArrive) return
        val src = Nav.pickup?.source
        if (src == "yolcu" || src == "martı") return   // konum biliniyor: GPS ile ölçülüyor
        // Haritalar'ın mesafesi bu işin alış rotasına ait olmalı (biten işin navigasyonu ekranda kalmış olabilir)
        if (!pickupOverride && (pickupNavAt == 0L || Nav.mapsAt <= pickupNavAt + 3000)) return
        if (bridgeLeg != null) return
        val km = Nav.mapsKm ?: return
        if (System.currentTimeMillis() - Nav.mapsAt > 20_000) return
        if (km * 1000 <= prefs.arriveMeters) {
            Recorder.log(this, "YOLCULUK", "Haritalar'a göre yolcuya ${(km * 1000).roundToInt()} m kaldı, Adresteyim'e basılıyor")
            startArrive(auto = true)
        }
    }

    // ------------------------------------------------------------------ v0.6.5: WhatsApp'tan konum

    private fun waPackage(): String? = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
        try { packageManager.getPackageInfo(it, 0); true } catch (_: Exception) { false }
    }

    private fun openWhatsApp(phone: String, text: String?): Boolean {
        val pkg = waPackage() ?: run { Recorder.log(this, "WHATSAPP", "WhatsApp yüklü değil"); return false }
        val url = "https://api.whatsapp.com/send?phone=$phone" + (text?.let { "&text=" + Uri.encode(it) } ?: "")
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: Exception) {
            Recorder.log(this, "WHATSAPP", "Açılamadı: ${e.message}"); false
        }
    }

    private fun waTop(): Boolean = topPackage()?.startsWith("com.whatsapp") == true

    private fun waSendNode(): AccessibilityNodeInfo? = rootWhere("com.whatsapp")?.let { r ->
        findNodeBy(r) { n ->
            val id = n.viewIdResourceName ?: ""
            val d = n.contentDescription?.toString() ?: ""
            id.endsWith(":id/send") || d.equals("Gönder", true) || d.equals("Send", true)
        }
    }

    private fun startWhatsApp(phone: String) {
        if (!waSent.add(phone)) return
        Recorder.log(this, "WHATSAPP", "Yolcu numara gönderdi, WhatsApp'tan konum isteniyor")
        val f = Flow(FLOW_WA, 3, listOf(
            Step("WhatsApp aç", act = { openWhatsApp(phone, prefs.whatsappText) },
                done = { waTop() && waSendNode() != null }, doneMs = 7000, tries = 2),
            Step("Gönder", act = { waSendNode()?.let { clickNode(it) } },
                done = { waSendNode() == null || rootWhere("com.whatsapp")?.let { r -> findNodeWhere(r) { it.contains(prefs.whatsappText.take(20), true) } } != null },
                doneMs = 3000, tries = 2),
            Step("Martı'ya dön", act = {
                Recorder.log(this, "WHATSAPP", "Konum isteği gönderildi")
                addChat("Sen (WhatsApp)", "Konum istendi")
                speaker?.say("Yolcuya WhatsApp'tan yazdım, konum bekliyorum.")
                bringMarti()
            }, done = { martiTop() }, doneMs = 3000, tries = 2, optional = true),
        ), onFail = { st ->
            Recorder.log(this, "WHATSAPP", "Gönderilemedi: $st")
            speaker?.say("WhatsApp mesajını gönderemedim.")
            waSent.remove(phone)
        })
        if (!runner.start(f)) h.postDelayed({ waSent.remove(phone); if (phase == Tracker.Phase.PICKUP) startWhatsApp(phone) }, 5000)
    }

    private fun onWhatsAppNotification(title: String, text: String) {
        if (phase == Tracker.Phase.NONE || passengerPhones.isEmpty()) return
        val phone = passengerPhones.firstOrNull { p -> Chat.last10(title) == Chat.last10(p) && Chat.last10(p).length == 10 } ?: return
        Recorder.log(this, "WHATSAPP", "Yolcudan: $text")
        val isLocation = text.contains("Konum", true) || text.contains("📍") || text.contains("location", true)
        if (isLocation) onWaLocation(phone)
        else if (text.isNotBlank() && !text.contains("yeni mesaj", true)) onPassengerMessage(text, "whatsapp")
    }

    private fun onWaLocation(phone: String) {
        if (phase != Tracker.Phase.PICKUP) return
        waLocationPhone = phone
        addChat("Yolcu (WhatsApp)", "Konum gönderdi")
        speaker?.say("Yolcu konum attı. Rota açılıyor.")
        fun locationBubble(): AccessibilityNodeInfo? = rootWhere("com.whatsapp")?.let { r ->
            var last: AccessibilityNodeInfo? = null
            var lastTop = -1
            fun walk(n: AccessibilityNodeInfo?, d: Int) {
                if (n == null || d > 40) return
                val s = (n.contentDescription?.toString() ?: "") + " " + (n.text?.toString() ?: "")
                if (s.contains("Konum", true) || s.contains("location", true)) {
                    val b = Rect(); n.getBoundsInScreen(b)
                    if (b.top > lastTop) { lastTop = b.top; last = n }
                }
                for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
            }
            walk(r, 0); last
        }
        val f = Flow(FLOW_WA, 4, listOf(
            Step("WhatsApp sohbeti", act = { openWhatsApp(phone, null) }, done = { waTop() && waSendNode() != null || locationBubble() != null }, doneMs = 7000, tries = 2),
            Step("Konuma dokun", act = {
                val n = locationBubble()
                if (n != null) {
                    mapsDirectionsUntil = System.currentTimeMillis() + 20_000
                    mapsStartUntil = System.currentTimeMillis() + 30_000
                    mapsStartDirect = false
                    clickNode(n)
                }
            }, done = { topPackage() == MAPS }, doneMs = 5000, tries = 2),
            Step("Konum tamam", act = {
                pickupOverride = true
                navCheck = null
                lastRouteLeg = Tracker.Phase.PICKUP; lastRouteAt = System.currentTimeMillis()
                Recorder.log(this, "WHATSAPP", "Yolcunun konumu Haritalar'da açıldı")
            }),
        ), onFail = { st ->
            Recorder.log(this, "WHATSAPP", "Konum açılamadı: $st")
            speaker?.say("Konumu açamadım, WhatsApp'ta duruyor.")
        })
        if (!runner.start(f, force = !runner.isRunning(FLOW_CODE))) h.postDelayed({ onWaLocation(phone) }, 5000)
    }

    // ------------------------------------------------------------------ selfie, araç fotoğrafı, Meşgul/Müsait

    private fun cameraShutter(): AccessibilityNodeInfo? {
        val r = listOfNotNull(rootOf(topPackage()), martiRoot()).firstOrNull { MartiScreen.isCamera(textsOf(it)) } ?: return null
        return findNodeBy(r) { it.viewIdResourceName?.endsWith("center_button_container") == true }
            ?: findNodeWhere(r) { it.equals("Fotoğraf çek", false) || it.equals("Deklanşör", true) }
    }

    private fun camTexts(): List<String> {
        val top = textsOf(rootOf(topPackage()))
        if (MartiScreen.isCamera(top)) return top
        val m = mt()
        return m.ifEmpty { top }
    }

    /** Selfie ya da araç fotoğrafı akışı sürüyor mu. */
    private fun photoRunning() = runner.isRunning(FLOW_SELFIE) || runner.isRunning(FLOW_CAR)

    private fun carAutoOk(): Boolean =
        Features.MARTI_AUTOMATION && prefs.autoCarPhoto && KeepAwakeService.running &&
            System.currentTimeMillis() - carFailedAt > 120_000

    /** Çekimden sonra Martı'nın "Devam Et" / "Yolculuğa Hazırım" / "Yükle" düğmesi. */
    private fun clickPhotoContinue(): Boolean {
        val r = martiRoot() ?: return false
        if (!MartiScreen.isPhotoContinue(textsOf(r))) return false
        for (label in listOf("Yolculuğa Hazırım", "Devam Et", "Yükle", "Devam")) {
            if (clickByText(r, label, exact = true)) {
                Recorder.log(this, "FOTOĞRAF", "$label düğmesine basıldı")
                return true
            }
        }
        return false
    }

    private fun startSelfie() = startPhoto(car = false)

    /**
     * Selfie ya da araç fotoğrafı, perdeden çıkmadan:
     * Fotoğraf Çek → kamera (selfie: ön, araç: arka) → perdenin ortası şeffaflaşır →
     * selfie'de "Üç, iki, bir" ile kendiliğinden, araçta sen "Çek"e basınca → çekim →
     * Kullan → Devam Et / Yolculuğa Hazırım → (selfie'den sonra araç fotoğrafı istenirse o başlar) → Müsait.
     */
    private fun startPhoto(car: Boolean) {
        val flowName = if (car) FLOW_CAR else FLOW_SELFIE
        val tag = if (car) "ARAÇ FOTO" else "SELFIE"
        if (car) carStartedAt = System.currentTimeMillis() else selfieStartedAt = System.currentTimeMillis()
        selfieShootReady = false
        martiNeedsUser = false
        speaker?.say(
            if (car) "Martı araç fotoğrafı istiyor. Güvenli bir yerde dur, arabanın önüne geç. Plaka görününce Çek'e bas."
            else "Martı selfie istiyor. Ben hallediyorum, telefona bak."
        )
        val isRequest: (List<String>) -> Boolean =
            if (car) { t -> MartiScreen.isCarPhotoRequest(t) } else { t -> MartiScreen.isSelfieRequest(t) }
        val wantFront = !car
        val countdown = {
            speaker?.say("Üç. İki. Bir.", { selfieShootReady = true }, always = true)
            var n = 3
            val tick = object : Runnable {
                override fun run() {
                    if (n <= 0 || !runner.isRunning(flowName)) return
                    cover?.setSelfieInfo("Çekiliyor: $n"); n--; h.postDelayed(this, 700)
                }
            }
            h.post(tick)
        }
        val steps = listOf(
            Step("Kamerayı aç",
                ready = { val t = camTexts(); isRequest(t) || MartiScreen.isCamera(t) },
                act = {
                    val r = martiRoot()
                    val t = textsOf(r)
                    if (r != null && !MartiScreen.isCamera(t)) {
                        val ok = clickByText(r, "Fotoğraf Çek", exact = true) ||
                            (!car && findNodeWhere(r) { s ->
                                s.length < 30 && !s.contains("gerekli", true) &&
                                    (s.contains("Selfie", true) || s.contains("Doğrula", true) || s.equals("Devam", true) || s.equals("Tamam", true))
                            }?.let { clickNode(it) } == true)
                        // Ana ekranda yalnızca "Selfie doğrulaması gerekli" uyarısı varsa düğme yoktur:
                        // Müsait'e basınca Martı selfie ekranını açar (13.12 19:43 kaydı).
                        val viaStatus = !ok && !car && MartiScreen.isHome(t) && clickByText(r, "Müsait", exact = true)
                        Recorder.log(this, tag, "Kamera açılıyor: " +
                            (if (ok) "basıldı" else if (viaStatus) "Müsait'e basıldı (selfie ekranı için)" else "düğme yok"))
                    }
                },
                done = { MartiScreen.isCamera(camTexts()) },
                readyMs = 6000, doneMs = 5000, tries = 3),
            Step(if (car) "Arka kamera" else "Ön kamera",
                act = {
                    val t = camTexts()
                    if (MartiScreen.isFrontCamera(t) != wantFront) rootOf(topPackage())?.let { r ->
                        val label = if (wantFront) "Ön kameraya geç" else "Arka kameraya geç"
                        findNodeWhere(r) { it.contains(label, true) }?.let { clickNode(it) }
                    }
                },
                done = { MartiScreen.isFrontCamera(camTexts()) == wantFront }, doneMs = 2500, tries = 2, optional = true),
            Step("Hazırlan",
                act = {
                    if (car) {
                        cover?.openSelfie("Araç fotoğrafı", "Plaka net, aracın tamamı kadrajda olsun", listOf(
                            Cover.Btn("Çek", null, Cover.GREEN) { countdown() },
                            Cover.Btn("Kendim çekerim", null, Cover.GRAY) { photoGiveUp(true, "sen istedin") },
                        ))
                    } else {
                        cover?.openSelfie("Selfie", "Telefona bak, yüzün ortada olsun", listOf(
                            Cover.Btn("Şimdi çek", null, Cover.GREEN) { selfieShootReady = true },
                            Cover.Btn("Kendim çekerim", null, Cover.GRAY) { photoGiveUp(false, "sen istedin") },
                        ))
                        h.postDelayed({ if (runner.isRunning(flowName)) countdown() }, 1500)
                    }
                    refreshCover()
                },
                // Araçta kameranın kendi deklanşörüne basarsan da olur: onay ekranı gelince geçer
                done = { selfieShootReady || (car && mt().let { MartiScreen.isPhotoConfirm(it) || MartiScreen.isPhotoContinue(it) }) },
                doneMs = if (car) 240_000 else 15_000, tries = 1),
            Step("Çek",
                act = {
                    if (MartiScreen.isCamera(camTexts())) {
                        val n = cameraShutter()
                        if (n != null && clickNode(n)) Recorder.log(this, tag, "Deklanşöre basıldı")
                        else Recorder.log(this, tag, "Deklanşör bulunamadı")
                    }
                },
                done = { val t = camTexts(); MartiScreen.isPhotoConfirm(t) || MartiScreen.isPhotoContinue(t) || !MartiScreen.isCamera(t) },
                doneMs = 6000, tries = 2),
            // Kamera çekimden sonra kendi onayını sorabilir ("Tamam" / "Yeniden dene"): Tamam'a basılır
            Step("Kamera onayı",
                ready = { martiTop() || textsOf(rootOf(topPackage())).any { it.equals("Tamam", true) || it.equals("OK", true) } },
                act = {
                    if (!martiTop()) rootOf(topPackage())?.let { r ->
                        Recorder.log(this, tag, "Kamera ekranı: " + textsOf(r).take(12).joinToString(" | "))
                        val n = findNode(r, "Tamam", exact = true) ?: findNode(r, "OK", exact = true)
                        if (n != null && clickNode(n)) Recorder.log(this, tag, "Kamerada Tamam'a basıldı")
                    }
                },
                done = { martiTop() }, readyMs = 6000, doneMs = 3000, tries = 2, optional = true),
            // "Kullan" önce gri gelir (resim yükleniyor), etkinleşince basılır.
            // Pasifken düğmenin kendisi tıklanamaz görünür: üst öğelere bakılmaz, düğmenin kendi durumu sayılır.
            Step("Kullan",
                ready = {
                    cover?.closeSelfie()
                    val r = martiRoot()
                    val t = textsOf(r)
                    MartiScreen.isPhotoContinue(t) || MartiScreen.isHome(t) ||
                        (MartiScreen.isPhotoConfirm(t) && r?.let { findNode(it, "Kullan", exact = true) }?.isEnabled == true)
                },
                act = {
                    martiRoot()?.let { r ->
                        if (MartiScreen.isPhotoConfirm(textsOf(r)) && clickByText(r, "Kullan", exact = true))
                            Recorder.log(this, tag, "Kullan'a basıldı")
                    }
                },
                // Boş ya da ara ekran "bitti" sayılmaz (13.12 19:44 kaydı: akış hiçbir düğmeye basmadan geçti)
                done = { val t = mt(); MartiScreen.isPhotoContinue(t) || MartiScreen.isHome(t) || MartiScreen.isCarPhotoRequest(t) },
                readyMs = 30_000, doneMs = 5000, tries = 4),
            // Selfie'den sonra "Devam Et", araç fotoğrafından sonra "Yolculuğa Hazırım" gelir
            Step("Devam Et",
                ready = { val t = mt(); MartiScreen.isPhotoContinue(t) || MartiScreen.isHome(t) || MartiScreen.isCarPhotoRequest(t) },
                act = { clickPhotoContinue() },
                // Düğme yükleme sürerken pasif olabilir: kısa aralıklarla yeniden denenir
                done = { val t = mt(); t.isNotEmpty() && !MartiScreen.isPhotoContinue(t) },
                readyMs = 10_000, doneMs = 1500, tries = 8, optional = true),
            Step("Müsait",
                ready = { val t = mt(); MartiScreen.isHome(t) || MartiScreen.isCarPhotoRequest(t) },
                readyMs = 8000, optional = true,
                act = {
                    val t = mt()
                    if (!car && MartiScreen.isCarPhotoRequest(t)) {
                        Recorder.log(this, tag, "Selfie tamam, sırada araç fotoğrafı")
                    } else {
                        martiRoot()?.let { r -> if (clickByText(r, "Müsait", exact = true)) { available = true; statusSetAt = System.currentTimeMillis() } }
                        Recorder.log(this, tag, if (car) "Araç fotoğrafı tamam" else "Selfie tamam")
                        speaker?.say((if (car) "Araç fotoğrafı tamam." else "Selfie tamam.") + if (available == true) " Müsaitsin." else "")
                    }
                }),
        )
        runner.start(Flow(flowName, 5, steps,
            onFail = { st -> photoGiveUp(car, st) },
            onDone = {
                cover?.closeSelfie()
                scheduleCover()
                // Selfie'nin hemen ardından araç fotoğrafı istendiyse onu başlat
                if (!car) h.postDelayed({
                    val r = martiRoot()
                    if (r != null && MartiScreen.isCarPhotoRequest(textsOf(r))) onCarPhoto(r, r.packageName?.toString() ?: "")
                }, 700)
            }), force = true)
    }

    private fun photoGiveUp(car: Boolean, why: String) {
        runner.stop("${if (car) "araç fotoğrafı" else "selfie"}: $why")
        cover?.closeSelfie()
        if (car) carFailedAt = System.currentTimeMillis() else selfieFailedAt = System.currentTimeMillis()
        Recorder.log(this, if (car) "ARAÇ FOTO" else "SELFIE", "Otomatik çekim bırakıldı: $why")
        speaker?.say(if (car) "Araç fotoğrafını kendin çek. Martı'yı gösteriyorum." else "Selfie'yi kendin çek. Martı'yı gösteriyorum.")
        martiNeedsUser = true
        refreshCover()
    }

    /** Araç fotoğrafı: otomatik açıksa perdeden çekilir; kapalıysa perde kalkar, sen çekersin. */
    private fun onCarPhoto(root: AccessibilityNodeInfo, pkg: String) {
        if (photoRunning()) return
        val now = System.currentTimeMillis()
        if (carAutoOk() && now - carStartedAt > 25_000) {
            prefs.lastCarPhotoAt = now
            Recorder.tree(this, root, pkg, "arac_fotografi")
            Recorder.log(this, "ARAÇ FOTO", "Martı araç fotoğrafı istiyor, otomatik başlıyor")
            startPhoto(car = true)
            return
        }
        martiNeedsUser = true
        if (now - carPhotoSaidAt > 5 * 60_000) {
            carPhotoSaidAt = now
            prefs.lastCarPhotoAt = now
            Recorder.tree(this, root, pkg, "arac_fotografi")
            Recorder.log(this, "FOTOĞRAF", "Martı araç fotoğrafı istiyor, perde kaldırıldı")
            speaker?.say("Martı aracın fotoğrafını istiyor. Güvenli bir yerde dur, arabanın önüne geçip çek.")
        }
        refreshCover()
    }

    /** Perdeden Meşgul / Müsait. */
    private fun startSetAvailable(target: Boolean, retry: Boolean = false) {
        if (photoRunning()) {
            Recorder.log(this, "ASISTAN", "Durum değişikliği bekletildi: ${runner.current} sürüyor (bitince Müsait olunur)")
            return
        }
        if (!target) availableRetryUntil = 0L
        val label = if (target) "Müsait" else "Meşgul"
        runner.start(Flow(FLOW_STATUS, 3, listOf(
            Step("Martı öne", act = { if (!martiTop()) bringMarti() }, done = { martiTop() }, doneMs = 3000, tries = 2),
            // Martı kapalıyken açılınca önce "BRONZ" açılış ekranı gelir (8-12 sn). Bitene kadar bekle, Geri'ye basma.
            Step("Açılış", ready = { martiTop() && !MartiScreen.isSplash(mt()) }, readyMs = 30_000),
            Step("Ana ekran",
                act = {
                    val t = mt()
                    if (!MartiScreen.isHome(t) && !MartiScreen.isSplash(t)) {
                        if (MartiScreen.isFinished(t) || MartiScreen.isChat(t) || MartiScreen.isPlanner(t) || MartiScreen.isPrefsDialog(t)) leaveSubScreens()
                        else if (martiTop() && phase == Tracker.Phase.NONE && !isSelfieish(t) && !MartiScreen.isCarPhotoRequest(t)) performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                },
                done = { MartiScreen.isHome(mt()) }, doneMs = 2500, tries = 4),
            Step(label,
                act = { martiRoot()?.let { r -> clickByText(r, label, exact = true) } },
                done = { true }),
            Step("Tamam", ready = { true }, act = {
                available = target
                statusSetAt = System.currentTimeMillis()
                availableRetryUntil = 0L
                Recorder.log(this, "ASISTAN", "Durum: $label")
                speaker?.say(if (target) "Müsaitsin." else "Meşgule geçildi.")
                scheduleCover()
            }),
        ), onFail = { st ->
            Recorder.log(this, "ASISTAN", "Durum değiştirilemedi: $st")
            if (target && !retry) {
                // Martı geç açıldı: ana ekran (Meşgul/Müsait) görünür görünmez bir kez daha dene
                availableRetryUntil = System.currentTimeMillis() + 60_000
                Recorder.log(this, "ASISTAN", "Müsait: ana ekran gelince yeniden denenecek")
            } else {
                availableRetryUntil = 0L
                speaker?.say("$label düğmesine basamadım. Martı'yı gösteriyorum, kendin bas.")
                peek()
            }
        }), force = true)
    }

    /** Perdeden Bitir. */
    private fun startFinish() {
        if (runner.isRunning(FLOW_FINISH)) return
        runner.start(Flow(FLOW_FINISH, 4, sheetSteps() + listOf(
            Step("Bitir",
                act = {
                    val r = martiRoot() ?: return@Step
                    val node = findNode(r, "Bitir", exact = true)
                    if (node != null && !clickNode(node)) swipeNode(node, "Bitir")
                },
                done = { val t = mt(); MartiScreen.isFinishConfirm(t) || MartiScreen.isFinished(t) || phase == Tracker.Phase.NONE },
                doneMs = 3000, tries = 2),
            Step("Evet",
                ready = { val t = mt(); MartiScreen.isFinishConfirm(t) || MartiScreen.isFinished(t) || phase == Tracker.Phase.NONE },
                act = { martiRoot()?.let { if (MartiScreen.isFinishConfirm(textsOf(it))) clickByText(it, "Evet", exact = true) } },
                done = { !MartiScreen.isFinishConfirm(mt()) }, doneMs = 3000, tries = 2),
        ), onFail = { s ->
            speaker?.say("Bitir düğmesini bulamadım.")
            Recorder.log(this, "ASISTAN", "Bitir akışı durdu: $s")
            peek()
        }), force = true)
    }

    private fun startCallNow() {
        if (runner.isRunning(FLOW_CALL)) return
        startPassengerCall(callAttempts + 1, "perde")
    }

    private fun startPlainCall() {
        runner.start(Flow(FLOW_CALL, 3, callSteps("perde"), onFail = { s ->
            speaker?.say("Arama düğmesini bulamadım.")
            Recorder.log(this, "ASISTAN", "Arama akışı durdu: $s")
            sayStatus("")
        }), force = true)
    }

    // ------------------------------------------------------------------ Martı'daki tek işlemler

    /**
     * Yeni navigasyon. Haritalar'da eski navigasyon ya da rota önizlemesi açıksa önce o kapatılır:
     * açık rotanın üstüne gelen yeni hedefi Haritalar durak olarak ekliyor ya da eski hedefe dönüyor.
     */
    private fun startNav(target: Nav.Point?, addr: String, avoidTolls: Boolean = false): Boolean {
        if (target == null && addr.isBlank()) return false
        val p = PendingNav(target, addr, avoidTolls)
        if (!Features.MARTI_AUTOMATION || !mapsNavOpen) return fireNav(p)
        pendingNav = p
        mapsStartUntil = 0L
        Recorder.log(this, "HARITA", "Önce Haritalar'daki eski rota kapatılıyor")
        if (topPackage() == MAPS) rootOf(MAPS)?.let { cleanMaps(it, textsOf(it)) } else launch(MAPS, "Haritalar")
        h.postDelayed({
            if (pendingNav === p) {
                Recorder.log(this, "HARITA", "Eski rota kapatılamadı, yeni rota yine de başlatılıyor")
                fireNav(p)
            }
        }, 5000)
        return true
    }

    private fun fireNav(p: PendingNav): Boolean {
        pendingNav = null
        val now = System.currentTimeMillis()
        navStartedAt = now
        mapsStartUntil = now + 20_000
        staleStartLogged = false
        returnAfterNavUntil = now + 25_000
        return Nav.startNavigation(this, p.target, p.addr, p.avoidTolls)
    }

    /** Haritalar ekranındayken: eski navigasyonu, sonra kalan rota önizlemesini kapat; temizse yenisini başlat. */
    private fun cleanMaps(root: AccessibilityNodeInfo, texts: List<String>) {
        val p = pendingNav ?: return
        val now = System.currentTimeMillis()
        if (now - p.lastClickAt < 700) return
        val navOn = texts.any { it.equals("Navigasyonu kapat", true) }
        val previewOn = texts.any { it.equals("Başla", true) } && texts.any { it.equals("Kapat", true) }
        val label = when {
            navOn && p.navTries < 3 -> { p.navTries++; "Navigasyonu kapat" }
            !navOn && previewOn && p.previewTries < 2 -> { p.previewTries++; "Kapat" }
            else -> null
        }
        if (label == null) {
            if (navOn) Recorder.log(this, "HARITA", "Eski navigasyon kapanmadı, yeni rota yine de başlatılıyor")
            mapsNavOpen = false
            fireNav(p)
            return
        }
        p.lastClickAt = now
        val ok = clickByText(root, label, exact = true)
        Recorder.log(this, "HARITA", (if (label == "Kapat") "Eski rota önizlemesi" else "Eski navigasyon") +
            (if (ok) " kapatıldı" else " kapatılamadı (düğmeye basılamadı)"))
        // Ekran değişmezse olay gelmeyebilir: biraz sonra yeniden bak
        h.postDelayed({
            if (pendingNav === p) rootOf(MAPS)?.let { cleanMaps(it, textsOf(it)) }
        }, 900)
    }

    private fun tryStartNav(root: AccessibilityNodeInfo) {
        if (!Features.MARTI_AUTOMATION || !prefs.autoStartNav) return
        // Doğrudan başlatılan navigasyon kendiliğinden başlar. O sırada Haritalar'da eski rota sürüyorsa
        // ya da yeni rota henüz gelmediyse görünen "Başla" eski hedefin önizlemesine aittir: basılırsa
        // navigasyon eski adrese yeniden başlar (13.12 19:11 kaydı: varış yerine alış adresine gidildi).
        if (mapsStartDirect && (System.currentTimeMillis() < navStartedAt + 3000 ||
                textsOf(root).any { it.equals("Navigasyonu kapat", true) })) {
            if (!staleStartLogged && findNode(root, "Başla", exact = true) != null) {
                staleStartLogged = true
                Recorder.log(this, "HARITA", "Eski rotanın Başla'sı atlandı")
            }
            return
        }
        val ok = clickByText(root, "Başla", exact = true) || clickByText(root, "Başlat", exact = true) ||
            clickByText(root, "Start", exact = true)
        if (!ok) return
        mapsStartUntil = 0L
        lastMapsNavAt = System.currentTimeMillis()
        Recorder.log(this, "ASISTAN", "Haritalar'da Başla'ya basıldı")
    }

    private fun bringMarti() {
        launch(prefs.martiPackage, "Martı")
    }

    /** Navigasyon sürerken gelen teklif bitince Haritalar'a geri döner. */
    private fun backToMaps() {
        h.removeCallbacks(backToMapsTimeout)
        if (!backToMapsPending) return
        backToMapsPending = false
        if (runner.busy || restOnCover()) return
        if (System.currentTimeMillis() - lastMapsNavAt > 10 * 60_000) return
        if (topPackage() == MAPS) return
        launch(MAPS, "Haritalar")
    }

    private fun launch(p: String, name: String) {
        val i = packageManager.getLaunchIntentForPackage(p) ?: run {
            Recorder.log(this, "ASISTAN", "$name açılamadı: $p yüklü değil ya da bulunamadı")
            return
        }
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
        val icons = sheetIcons(root)
        if (icons.isEmpty()) { Recorder.log(this, "ASISTAN", "Yolcuyu ara butonu bulunamadı"); return }
        clickNode(icons[0])
        h.postDelayed({
            val r = martiRoot() ?: return@postDelayed
            if (!clickCallNode(r)) {
                // İlk ikon sohbet değilmiş: geri dön, ikinciyi dene
                if (martiTop()) performGlobalAction(GLOBAL_ACTION_BACK)
                h.postDelayed({
                    val again = martiRoot()?.let { sheetIcons(it) } ?: emptyList()
                    again.getOrNull(1)?.let { clickNode(it) }
                    h.postDelayed({ martiRoot()?.let { clickCallNode(it) } }, 900)
                }, 700)
            }
        }, 900)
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
                    .putExtra(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, prefs.callRoute == 0)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Recorder.log(this, "ASISTAN", "Arama başlatılamadı: ${e.message}")
        }
    }

    private fun inCall(): Boolean = try {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
    } catch (_: Exception) { false }

    /** Samsung arama ekranındaki "Hoparlör" düğmesi ("Kapalı, Hoparlör, Düğme" / "Açık, Hoparlör, Düğme"). */
    private fun speakerNode(): AccessibilityNodeInfo? =
        rootWhere("incallui")?.let { r ->
            findNodeBy(r) { n ->
                val d = n.contentDescription?.toString() ?: ""
                val t = n.text?.toString() ?: ""
                d.contains("Hoparlör", true) || t.equals("Hoparlör", true)
            }
        }

    private fun speakerIsOn(): Boolean {
        val n = speakerNode() ?: return false
        var cur: AccessibilityNodeInfo? = n
        repeat(3) {
            val d = cur?.contentDescription?.toString() ?: ""
            if (d.contains("Hoparlör", true)) return d.trim().startsWith("Açık", true) || cur?.isChecked == true
            cur = cur?.parent
        }
        return n.isChecked
    }

    /** Arama ekranındaki Bluetooth düğmesi (Samsung: adı bağlı cihazın adıdır, ör. "Açık, 34PBR378, Düğme"). */
    private fun bluetoothNode(): AccessibilityNodeInfo? =
        rootWhere("incallui")?.let { r ->
            findNodeBy(r) { n ->
                val d = n.contentDescription?.toString() ?: ""
                d.contains("Bluetooth", true) || n.viewIdResourceName?.endsWith("/third_button") == true
            }
        }

    private fun bluetoothIsOn(): Boolean? {
        val d = bluetoothNode()?.contentDescription?.toString()?.trim() ?: return null
        return d.startsWith("Açık", true)
    }

    /** Arama sesi ayardaki yerde mi? */
    private fun callRouteOk(): Boolean = when (prefs.callRoute) {
        0 -> speakerIsOn()
        1 -> !speakerIsOn() && bluetoothIsOn() != false
        else -> true
    }

    /** Arama sesini ayardaki yere alır: hoparlör / Bluetooth / dokunma. */
    private fun applyCallRoute(why: String) {
        when (prefs.callRoute) {
            0 -> pressSpeaker()
            1 -> {
                val bt = bluetoothNode()
                if (bt == null) { Recorder.log(this, "ARAMA", "Bluetooth düğmesi yok (bağlı cihaz yok?), ses olduğu gibi bırakıldı ($why)"); return }
                if (bluetoothIsOn() == true && !speakerIsOn()) return
                if (bt.isEnabled && clickNode(bt)) Recorder.log(this, "ARAMA", "Ses Bluetooth'a alındı ($why)")
                else Recorder.log(this, "ARAMA", "Bluetooth düğmesine basılamadı ($why)")
            }
            else -> {}
        }
    }

    private fun pressSpeaker() {
        if (speakerIsOn()) return
        val n = speakerNode()
        if (n != null && clickNode(n)) {
            Recorder.log(this, "ARAMA", "Hoparlör düğmesine basıldı")
        } else {
            Recorder.log(this, "ARAMA", "Hoparlör düğmesi bulunamadı, ses ayarıyla deneniyor")
            try {
                @Suppress("DEPRECATION")
                (getSystemService(AUDIO_SERVICE) as AudioManager).isSpeakerphoneOn = true
            } catch (_: Exception) {}
        }
    }

    private fun endCall() {
        val r = rootWhere("incallui") ?: return
        val n = findNodeWhere(r) { it.equals("Bitir", true) || it.contains("Aramayı sonlandır", true) }
        if (n != null && clickNode(n)) Recorder.log(this, "ARAMA", "Arama perdeden kapatıldı")
    }

    // ------------------------------------------------------------------ perde

    private fun scheduleCover() {
        h.removeCallbacks(coverRefresh)
        h.postDelayed(coverRefresh, 250)
    }

    /** Perdeyi kaldırır; baloncuğa basınca geri gelir. */
    private fun peek() {
        peekUntil = System.currentTimeMillis() + PEEK_MS
        Recorder.log(this, "PERDE", "Alttaki uygulama gösteriliyor")
        refreshCover()
    }

    /** Perdeden kaydırınca: Haritalar. */
    /** Sürücü perdeden Haritalar'a geçti: bir süre asistan onu Martı'ya geri çekmez. */
    private var userMapsAt = 0L
    /** Martı'nın iptal sebebi / iptal onayı ekranı en son ne zaman görüldü (iptali sürücü mü yaptı). */
    private var cancelScreenAt = 0L
    private fun goMaps() {
        userMapsAt = System.currentTimeMillis()
        Recorder.log(this, "PERDE", "Kaydırıldı, Haritalar açılıyor")
        launch(MAPS, "Haritalar")
    }

    private fun isCallScreen(pkg: String?): Boolean = pkg != null && isDialer(pkg)

    private fun refreshCover() {
        val c = cover ?: return
        val now = System.currentTimeMillis()
        if (Features.MARTI_AUTOMATION && KeepAwakeService.running) tidyWatch(now)
        val top = topPackage()
        val shift = KeepAwakeService.running
        val selfieOn = photoRunning()
        // v0.9.12: perde, asistanın öne aldığı Haritalar'ın üstünde de kalır (yol tarifi alınırken gidip gelmesin).
        // Haritalar'ı sen açtıysan (perdedeki Harita düğmesi / kaydırma) perde, baloncuğa basana kadar gelmez.
        if (userMapsAt > 0 && prefs.matchesPackage(top) && now - userMapsAt > 3000) userMapsAt = 0L
        val topOk = prefs.matchesPackage(top) || (isCallScreen(top) && (inCall() || runner.busy)) ||
            (top == MAPS && userMapsAt == 0L) ||
            (selfieOn && top != null && top.contains("camera", true))
        val want = Features.MARTI_AUTOMATION && prefs.cover && shift &&
            now >= peekUntil && now >= coverSuppressUntil && !martiNeedsUser && topOk
        if (!selfieOn && c.selfieOpen) c.closeSelfie()
        if (want) {
            c.show()
            val callUp = isCallScreen(top) && inCall()
            if (codeWanted && phase == Tracker.Phase.PICKUP && !callUp) {
                if (!c.codeOpen) c.openCode(if (prefs.voiceCode) "Kodu girin ya da söyleyin" else "Yolcunun kodunu girin") { code ->
                    if (code.isEmpty()) {
                        codeWanted = false; voice?.cancel(); scheduleCover()
                    } else submitCode(code)
                }
            } else if (c.codeOpen) c.closeCode()
            c.render(coverState(now, top))
        } else c.hide()

        // Android Auto paneli: telefon araca bağlıyken perdenin özetini oraya da ver
        if (now - Car.checkedAt > 30_000) Car.refresh(this)
        if (Car.connected == true) {
            CarPanel.publish(
                if (shift) CarPanel.fromCover(coverState(now, top), todayLine(now)) else CarPanel.Info()
            )
        }

        // Baloncuk: perde kapalıyken görünür (basınca perde geri gelir)
        if (prefs.bubble && shift && !c.isShown) { bubble?.show(); if (phase == Tracker.Phase.NONE && !offerVisible) showIdle() }
        else bubble?.hide()

        // Geri sayım varken her saniye yenile; peek bitince geri gel
        h.removeCallbacks(coverRefresh)
        when {
            pendingAccept != null -> h.postDelayed(coverRefresh, 1000)
            now < peekUntil -> h.postDelayed(coverRefresh, peekUntil - now + 100)
            shift -> h.postDelayed(coverRefresh, 15_000)
        }
        if (shift) Weather.refreshIfOld(this) { h.post { scheduleCover() } }
        if (shift && !shiftWasRunning) {
            val last = prefs.lastCarPhotoAt
            if (last > 0 && now - last > 44 * 3_600_000L) {
                h.postDelayed({ speaker?.say("Hatırlatma: Martı bugün araç fotoğrafı isteyebilir. Park halindeyken çekmek kolay olur.") }, 4000)
            }
        }
        shiftWasRunning = shift
    }

    private fun fmtKm(km: Double) = String.format(Locale("tr", "TR"), "%.1f", km)

    private fun distanceText(): String? {
        val target = if (phase == Tracker.Phase.DROPOFF) Nav.drop else Nav.pickup
        val m = Nav.metersTo(target, Tracker.lastLocation) ?: return legKm?.let { "${fmtKm(it)} km" }
        return if (m < 1000) "${(m / 10).roundToInt() * 10} m" else "${fmtKm(m / 1000)} km"
    }

    private fun etaText(): String? {
        val since = maxOf(navStartedAt + 2500, if (phase == Tracker.Phase.DROPOFF) pickedUpAt else 0L)
        val eta = Nav.freshEta(since)
        if (eta != null) {
            val passed = ((System.currentTimeMillis() - Nav.mapsAt) / 60_000).toInt()
            return "${(eta - passed).coerceAtLeast(1)} dk"
        }
        return legMin?.let { "$it dk" }
    }

    private fun coverState(now: Long, top: String?): Cover.State {
        val today = todayLine(now)
        val queuedLine = if (queuedSet) "Sıradaki: " + listOfNotNull(
            queued?.offer?.fareTl?.let { "₺${it.roundToInt()}" }, queuedAddr.ifBlank { null }
        ).joinToString(" · ") else ""
        val rejectedLines = callGuard?.rejected?.toList() ?: emptyList()
        val extra = (listOf(queuedLine).filter { it.isNotBlank() } + rejectedLines).joinToString("\n")
        val chat = if (phase != Tracker.Phase.NONE) chatLog.takeLast(3) else emptyList()
        val mapsBtn = Cover.Btn("Harita", Ico.Kind.PIN) { goMaps() }

        // Arama ekranı
        if (isCallScreen(top) && inCall()) {
            val outgoing = passengerCallActive && phase == Tracker.Phase.PICKUP
            return Cover.State(
                caption = if (outgoing) "Yolcu aranıyor · $callAttempts. deneme" else "Görüşme",
                big = passengerName ?: "Arama",
                lines = listOf(if (speakerIsOn()) "Hoparlör açık" else "Hoparlör kapalı"),
                note = if (outgoing) "Sesli mesaj ya da anons duyarsan: Ulaşılamadı" else "",
                cardButtons = when {
                    !outgoing -> emptyList()
                    callAttempts < 3 -> listOf(Cover.Btn("Ulaşılamadı · tekrar dene", Ico.Kind.PHONE, Cover.YELLOW) { onUnreachable() })
                    else -> listOf(
                        Cover.Btn("Tekrar dene", Ico.Kind.PHONE, Cover.YELLOW) { onUnreachable() },
                        Cover.Btn("İşi iptal et", Ico.Kind.CLOSE, Cover.RED) { openCancelPicker() },
                    )
                },
                chat = chat,
                shortcuts = listOf(
                    Cover.Btn("Hoparlör", Ico.Kind.SPEAKER) { pressSpeaker() },
                    Cover.Btn("Kapat", Ico.Kind.CLOSE, Cover.RED) { if (outgoing) markNoAutoCall("aramayı perdeden kapattın"); endCall() },
                ),
                today = today, extra = extra,
            )
        }

        // Teklif
        val v = offerVerdict
        if (offerVisible && v != null && skippedKey != lastOfferKey) {
            val color = when (v.level) {
                Verdict.Level.GOOD -> Cover.GREEN
                Verdict.Level.OK -> Cover.YELLOW
                Verdict.Level.BAD -> Cover.RED
            }
            val left = ((acceptAt - now) / 1000.0).let { if (it < 0) 0.0 else it }
            val note = if (pendingAccept != null) "Otomatik kabul: ${Math.ceil(left).toInt()} sn" else ""
            val offerNet = v.netTl
            val offerMin = v.offer.totalMin
            val pick = lastOfferLegs.getOrNull(0)
            val drop = lastOfferLegs.getOrNull(1)
            return Cover.State(
                caption = if (offerQueued) "Sıradaki teklif" else "Yeni teklif",
                big = "₺${v.offer.fareTl.roundToInt()}",
                bigColor = color,
                lines = listOfNotNull(
                    "${Verdict.fmtKm(v.offer.totalKm)} km · ${v.tlPerKm.roundToInt()} TL/km",
                    pick?.let { "Alış: ${it.short}" + (v.offer.pickupKm?.let { k -> " · ${Verdict.fmtKm(k)} km" } ?: "") },
                    drop?.let { "Varış: ${it.short}" },
                ),
                headNote = note,
                verdict = v.label(), offerNet = offerNet, offerMin = offerMin,
                cardButtons = listOf(
                    Cover.Btn("Kabul et", Ico.Kind.CHECK, Cover.GREEN) { userAccept() },
                    Cover.Btn("Geç", Ico.Kind.CLOSE, Cover.GRAY) { userSkip() },
                ),
                today = today, extra = extra,
            )
        }

        // İptal sebebi soruluyor
        if (cancelPicking()) {
            return Cover.State(
                caption = "İşi iptal et",
                big = "Neden?",
                lines = listOf("Sebebi seç, Martı'da iptal edilir"),
                headNote = "${((cancelPickUntil - now) / 1000).coerceAtLeast(0)} sn",
                cardButtons = MartiScreen.CANCEL_REASONS.take(6).map { r ->
                    Cover.Btn(r.trimEnd('.'), null, Cover.GRAY) { onCancelChoice(r) }
                } + Cover.Btn("İptal etmek istemiyorum", Ico.Kind.CHECK, Cover.GREEN) { onCancelChoice(null) },
                cancelPicking = true,
                today = today,
            )
        }

        val who = listOfNotNull(passengerName, payMethod).joinToString(" · ")
        val running = runner.current
        val flowNote = when {
            statusNote.isNotBlank() -> statusNote
            running == FLOW_FINISH -> "Bitiriliyor…"
            running == FLOW_CODE -> "Kod giriliyor…"
            running == FLOW_MSG -> "Yolcuya yazılıyor…"
            running == FLOW_WA -> "WhatsApp…"
            running == FLOW_CANCEL -> "İptal ekranı açılıyor…"
            running == FLOW_STATUS -> "Durum değiştiriliyor…"
            running == FLOW_CAR -> "Araç fotoğrafı…"
            running == FLOW_SELFIE -> "Selfie…"
            else -> ""
        }
        val pickupShort = MartiScreen.shortAddress(Nav.pickupAddr)
        val dropShort = MartiScreen.shortAddress(Nav.dropAddr)
        return when (phase) {
            Tracker.Phase.PICKUP -> Cover.State(
                caption = "Yolcuya gidiyorsun",
                headNote = listOfNotNull(etaText(), distanceText()).joinToString(" · ").ifBlank { "Yolda" },
                big = who.ifBlank { "Yolcu" },
                lines = listOfNotNull(
                    // v0.9.11: yolcuya giderken de işin tutarı görünsün
                    (tripFare ?: offerVerdict?.offer?.passengerTl)?.let { "Tutar: ₺${it.roundToInt()}" },
                    pickupShort.ifBlank { null }?.let { "Alış: $it" },
                    dropShort.ifBlank { null }?.let { "Varış: $it" },
                ),
                cardButtons = if (callAttempts >= 3 && !inCall() && lastPassengerMsgAt < arrivedAt) listOf(
                    Cover.Btn("Tekrar ara", Ico.Kind.PHONE, Cover.YELLOW) { startPassengerCall(callAttempts + 1, "perde") },
                    Cover.Btn("İşi iptal et", Ico.Kind.CLOSE, Cover.RED) { openCancelPicker() },
                ) else listOf(Cover.Btn("İşi iptal et", Ico.Kind.CLOSE, Cover.GRAY) { openCancelPicker() }),
                cancelable = true,
                chat = chat,
                note = flowNote.ifBlank {
                    when {
                        arrived -> "Adresteyim gönderildi · kodu bekliyorum"
                        prefs.autoArrive && Nav.pickup != null -> "${prefs.arriveMeters.roundToInt()} m kala Adresteyim ve arama"
                        prefs.autoArrive -> "Alış konumu bekleniyor"
                        else -> ""
                    }
                },
                shortcuts = listOf(
                    Cover.Btn("Ara", Ico.Kind.PHONE) { startCallNow() },
                    Cover.Btn("Yol tarifi", Ico.Kind.NAV) { routeTo(Tracker.Phase.PICKUP) },
                    Cover.Btn(if (arrived) "Kod" else "Adresteyim", Ico.Kind.KEYPAD, Cover.GREEN) { onCodeButton() },
                    mapsBtn,
                ),
                today = today, extra = extra,
            )
            Tracker.Phase.DROPOFF -> Cover.State(
                caption = "Yolcu araçta",
                headNote = listOfNotNull(etaText()?.let { "Varış $it" }, distanceText()).joinToString(" · ").ifBlank { "Yolda" },
                big = who.ifBlank { "Yolculuk" },
                lines = listOfNotNull(dropShort.ifBlank { null }?.let { "Varış: $it" },
                    tripFare?.let { "Tutar: ₺${it.roundToInt()}" }),
                pay = activeJobId()?.let { payLine(it, tripFare).first } ?: "",
                payColor = activeJobId()?.let { payLine(it, tripFare).second } ?: Cover.FG,
                cardButtons = activeJobId()?.let { cashButtons(it, tripFare) } ?: emptyList(),
                note = flowNote,
                chat = chat,
                shortcuts = listOf(
                    Cover.Btn("Yol tarifi", Ico.Kind.NAV) { routeTo(Tracker.Phase.DROPOFF) },
                    Cover.Btn("Bitir", Ico.Kind.CHECK, Cover.GREEN) { startFinish() },
                    Cover.Btn("Ara", Ico.Kind.PHONE) { startCallNow() },
                    mapsBtn,
                ),
                today = today, extra = extra,
            )
            Tracker.Phase.NONE -> Cover.State(
                pay = recentEndedJob(now)?.let { "Son iş: " + payLine(it, lastEndedFare).first } ?: "",
                payColor = recentEndedJob(now)?.let { payLine(it, lastEndedFare).second } ?: Cover.FG,
                cardButtons = recentEndedJob(now)?.let { cashButtons(it, lastEndedFare) } ?: emptyList(),
                caption = "Durum",
                big = when (available) { true -> "Müsait"; false -> "Meşgul"; null -> "" },
                idle = true,
                lines = listOf(when (available) {
                    true -> "Teklif bekleniyor"
                    false -> "Teklif gelmez · düğmeye basınca Müsait"
                    null -> "Düğmeye basınca Müsait olursun"
                }),
                note = flowNote,
                shortcuts = listOf(
                    // Tek düğme: şu anki durumu gösterir, basınca diğerine geçer
                    when (available) {
                        // Simge şimdiki durumu gösterir: yeşil direksiyon = çalışıyorsun, sarı fincan = dinleniyorsun
                        true -> Cover.Btn("Meşgul ol", Ico.Kind.WHEEL, Cover.GREEN) { startSetAvailable(false) }
                        false -> Cover.Btn("Müsait ol", Ico.Kind.CUP, Cover.YELLOW) { startSetAvailable(true) }
                        null -> Cover.Btn("Müsait ol", Ico.Kind.CUP) { startSetAvailable(true) }
                    },
                    mapsBtn,
                ),
                today = today, extra = extra,
            )
        }
    }

    private fun activeJobId(): Long? = Tracker.activeJob()?.first?.takeIf { it > 0 }

    /** Son 5 dakikada biten iş: perdede ödemesi gösterilir. */
    private fun recentEndedJob(now: Long): Long? {
        if (lastEndedJob <= 0 || now - lastEndedAt > 5 * 60_000) return null
        return lastEndedJob
    }

    /** Ödeme satırı ve rengi: Enpara'dan geldi / nakit alındı / ödeme bekleniyor. */
    private fun payLine(job: Long, fare: Double?): Pair<String, Int> = when (Payments.status(this, job)) {
        Payments.Status.BANK -> "Ödendi · Enpara'dan ₺${Payments.bankAmount(this, job)?.roundToInt() ?: "?"} geldi" to Cover.GREEN
        Payments.Status.CASH -> "Ödendi · nakit alındı" to Cover.GREEN
        Payments.Status.NONE -> "Ödeme bekleniyor" + (fare?.let { " · ₺${it.roundToInt()}" } ?: "") to Cover.YELLOW
    }

    /** Ödeme gelmediyse "Nakit ödedi", nakit işaretliyse geri almak için "geri al". Havaleyle geldiyse düğme yok. */
    private fun cashButtons(job: Long, fare: Double?): List<Cover.Btn> = when (Payments.status(this, job)) {
        Payments.Status.BANK -> emptyList()
        Payments.Status.CASH -> listOf(Cover.Btn("Nakit alındı · geri al", null, Cover.GRAY) { markCash(job, fare, false) })
        Payments.Status.NONE -> listOf(Cover.Btn("Nakit ödendi", Ico.Kind.CASH, Cover.GREEN) { markCash(job, fare, true) })
    }

    private fun markCash(job: Long, fare: Double?, on: Boolean) {
        lastUserTouchAt = System.currentTimeMillis()
        Payments.setCash(this, job, on, fare)
        if (on && Tracker.activeJob()?.first == job) Tracker.jobPut("payMethod", "Nakit")
        if (on) Sounds.cashRegister(this)
        speaker?.say(if (on) "Nakit alındı." else "Nakit işareti kaldırıldı.")
        refreshCover()
    }

    private fun onCodeButton() {
        lastUserTouchAt = System.currentTimeMillis()
        if (!arrived && !runner.isRunning(FLOW_ARRIVE)) {
            // Adresteyim'e daha basılmadıysa önce o (arama yapmadan), sonra kod
            startArrive(auto = false)
        } else askCode()
    }

    private fun todayLine(now: Long): String {
        if (now - todayAt > 30_000 || todayCache.isEmpty()) {
            todayAt = now
            todayCache = try {
                val d = Reports.today(this)
                cover?.totals = d
                "Bugün ₺${d.net.roundToInt()} · ${d.jobsDone} iş"
            } catch (_: Exception) { "" }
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

    /** Ağacı kendimiz geziyoruz: Martı'nın butonları (Compose) yazıyı sadece açıklamada tutuyor. */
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
        // Pasif düğmeye basılmış sayılmaz (basılmış gibi yapıp devam etmek akışı şaşırtıyordu)
        if (cur != null && !cur.isEnabled) {
            val now = System.currentTimeMillis()
            if (now - passiveLogAt > 3000) {
                passiveLogAt = now
                Recorder.log(this, "ASISTAN", "Düğme pasif, basılmadı: ${n.text ?: n.contentDescription ?: "?"}")
            }
            return false
        }
        ourClickAt = System.currentTimeMillis()
        return cur?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }
    private var passiveLogAt = 0L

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
        // Perde kapalıysa geri getir: Martı öne, perde iner
        peekUntil = 0L
        userMapsAt = 0L
        martiNeedsUser = false
        Recorder.log(this, "PERDE", "Baloncuk: perde geri geliyor")
        if (!martiTop()) bringMarti()
        h.postDelayed({ refreshCover() }, 400)
    }

    private fun openApp() {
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
        callGuard?.stop()
        bubble?.hide()
        cover?.hide()
        voice?.cancel()
        speaker?.shutdown()
        RingWatch.release(this)
        super.onDestroy()
    }

    companion object {
        const val MAPS = "com.google.android.apps.maps"
        /** Perdeyi kaldırdıysan sen geri çağırana (baloncuk) ya da yeni teklif gelene kadar gelmez. */
        const val PEEK_MS = 12 * 60 * 60_000L
        const val FLOW_NEXT = "kabul sonrası"
        const val FLOW_DROP = "varışa rota"
        const val FLOW_ROUTE = "rota"
        /** Android Auto bağlıyken telefonda önizleme bu kadar beklenir, gelmezse navigasyon doğrudan başlatılır. */
        const val CAR_WAIT_MS = 5000L
        const val PLAN_NONE = 0
        const val PLAN_GO = 1
        const val PLAN_AVOID = 2
        const val PLAN_BRIDGE = 3
        const val FLOW_ARRIVE = "adresteyim"
        const val FLOW_CODE = "kod"
        const val FLOW_FINISH = "bitir"
        const val FLOW_CALL = "arama"
        const val FLOW_MSG = "mesaj"
        const val FLOW_CHAT = "sohbet oku"
        const val FLOW_CANCEL = "iptal"
        const val FLOW_WA = "whatsapp"
        const val FLOW_SELFIE = "selfie"
        const val FLOW_CAR = "araç fotoğrafı"
        const val FLOW_STATUS = "durum"
        @Volatile var instance: MartiAccessibilityService? = null
    }
}
