package com.hakan.tagasistan

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.location.Location
import android.media.AudioManager
import android.media.FaceDetector
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.Display
import android.view.KeyEvent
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
    private var offerMultiStop = false
    /** Otomatik kabul açıkken bu teklifin kabul edilmeme sebebi (kurallardan); iş kartında yazar. */
    private var offerNoAuto: String? = null
    /**
     * İş yokken perde açılabilir mi. Teklif gelince kapanır (teklif yan karttan yönetilir, perde iş kabul edilince
     * açılır); baloncuğa basınca ya da iş başlayınca yeniden açılır.
     */
    private var coverIdleOk = true
    private var offerQueued = false
    private var skippedKey: String? = null
    private var unreadableOfferAt = 0L

    // --- otomatik kabul
    private var pendingAccept: Runnable? = null
    private var pendingAcceptKey: String? = null
    /** Kabul düğmesine en son ne zaman, hangi teklif için basıldı. */
    private var acceptTapAt = 0L
    private var acceptTapKey: String? = null
    /** Geç'e, kabul düğmesine basıldıktan sonra basıldı (iş alınırsa iptal sebebi sorulur). */
    private var lateSkipAt = 0L
    private var lateSkipKey: String? = null
    private var acceptAt = 0L
    /** Otomatik kabulün kurulduğu an (16.12 kaydı: daha önce başlamış baloncuk dokunuşu iptal saymasın diye). */
    private var acceptSetAt = 0L
    private var lastUserTouchAt = 0L
    /** Sürücü Martı'nın kendi ekranına en son ne zaman elle dokundu (perde düğmeleri sayılmaz). */
    private var martiTouchAt = 0L
    /** Sürücü Martı'nın sohbet ekranında en son ne zaman elle bir şeye bastı (yolcuya kendisi yazıyor). */
    private var userChatAt = 0L
    /** Kabul sonrası akışın başladığı an: bundan sonra sürücü kendi yazdıysa kabul mesajı gönderilmez. */
    private var jobFlowAt = 0L
    private var ourClickAt = 0L

    // --- yolculuk
    private val phase get() = Tracker.phase
    private var queuedSet = false
    /**
     * Bu iş sıradaki iş olarak başladı: Martı panelindeki alış mesafesi/süresi teklif anında (önceki yolculuk sürerken)
     * yazıldı ve güncellenmiyor. 15.12 21:10 kaydı: Martı "2,4 km" (21:06'daki teklif), Haritalar 0,6 → 0,4 km; rota
     * doğruydu ama iki kez "uyuşmadı" denip navigasyon kapatıldı. Eski rota iki seferde de kapatılıp doğrulanmıştı.
     */
    private var legFromQueue = false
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
    private var codeWanted = false
    private var statusNote = ""
    private var pickedUpAt = 0L
    private var codeAttempt = 0
    // v0.6.5: yolcuyla mesajlaşma, aramalar, WhatsApp
    private var callGuard: CallGuard? = null
    private val chatLog = ArrayList<String>()
    private val seenMsgs = HashSet<String>()
    /** Bu işin sohbet hafızası: asistanın gönderdikleri, bildirimden işlenenler, hazır cevaplar, sürücünün kutuya yazdıkları. */
    private val chatState = ChatGuard.State()
    private val sentTexts get() = chatState.sent
    /** Bildirimden okunup işlenen yolcu mesajları (sohbet açılınca ikinci kez işlenmesin). */
    private val notifMsgs get() = chatState.notified
    /** Sürücünün sohbetteki son dokunuşundan sonra sohbet ekranının kapandığı ilk an (0 = kapanmadı). */
    private var chatLeftAt = 0L
    /** Sürücü sohbette kendi yazışıyor (bir önceki saniyedeki durum; çıkışı kayda yazmak için). */
    private var driverChatOn = false
    /** Sohbet ekranı en son ne zaman okundu. */
    private var chatSeenAt = 0L
    /** Asistanın mesaj kutusuna en son yazdığı yazı (kutuda görülünce sürücünün yazısı sayılmaz). */
    private var typedByAssistant = ""
    private var lastPassengerMsgAt = 0L
    /**
     * 16.12 kaydı (04:00:57, 04:31:13): rozet artışı yalnız adaydır (yazısız öğe de rozeti artırıyor). Sohbet okunup yeni
     * yolcu satırı bulunursa yolcu yazmış sayılır; aday bekledikçe otomatik arama yapılmaz (bkz. [BadgeCandidate]).
     */
    private var badgeCandidateAt = 0L
    /** Sohbette en son yeni bir (asistanın olmayan) satır görüldüğü an. */
    private var chatRowSeenAt = 0L
    /** Bu rozet adayı için yeniden okuma kuruldu (bir kez). */
    private var badgeRereadFor = 0L
    // 15.12 kaydı: servis iş ortasında yeniden başlayınca akış durumu kayboluyordu (bkz. [Tracker.FlowSave])
    /** Bu iş servis yeniden başlayınca geri yüklendi (Haritalar'da süren navigasyon bu işin sayılabilir). */
    private var restoredJob = false
    /** Canlı kayda en son yazılan akış durumu (değişince yeniden yazılır). */
    private var flowSig = ""
    // 15.12 22:02 / 22:05 kaydı: Martı panelindeki okunmamış mesaj rozeti ("TAG\n1") yolcu mesajı sayılır
    /** Martı panelinde en son görülen okunmamış mesaj sayısı. */
    private var chatBadge = 0
    // 15.12 22:16 kaydı: sıradaki yolcunun mesajı geldiği an (cevap "soruldu" anı okunduğu an değil geldiği andır)
    private val queuedMsgTimes = HashMap<String, Long>()
    /** Kod düğmesi (Adresteyim'den sonra) bu işte ilk ne zaman görüldü; Martı'nın varış satırı rozete bir kez sayıldı mı. */
    private var codeBtnSeenAt = 0L
    private var badgeLineCounted = false
    /** Bu işin kabul mesajı (içinde varış süresi yazar) ne zaman gönderildi. */
    private var kabulSentAt = 0L
    private var chatHintAt = 0L
    private var lastChatReadAt = 0L
    private var lastOcrAt = 0L
    private var arrivedAt = 0L
    private var callAttempts = 0
    /** Bu işte sürücü aramayı kendi kapattı ya da yolcuyla kendi görüştü: otomatik arama bir daha yapılmaz. */
    private var noAutoCall = false
    // Perde düğmesi geri bildirimi: basılan düğmenin başlattığı akış
    private var tapLabel = ""
    private var tapFlow: String? = null
    private var tapAt = 0L
    private var pauseSince = 0L
    private var passengerCallActive = false
    private val passengerPhones = HashSet<String>()
    private var chatTypeAttempt = 0
    private var chatOpenTry = 0
    private var codeSubmittedAt = 0L
    /** Martı'nın kod ekranında dört hane en son ne zaman görüldü (kodu sürücü elle de yazmış olabilir). */
    private var codeFullAt = 0L
    /** Kod girilince Martı'nın Haritalar'da kendi açtığı varış rotası bu ana kadar olduğu gibi kullanılır. */
    private var adoptMapsUntil = 0L
    private var lastDismissAt = 0L

    // --- Meşgul / Müsait ve fotoğraf istekleri
    /** true = Müsait, false = Meşgul, null = bilinmiyor (Martı bunu ekranda yazmıyor, olaylardan çıkarılır). */
    private var autoTargetTried = false
    private var available: Boolean? = null
        set(v) {
            val was = field
            field = v; Tracker.martiAvailable = v   // "Müsait değil"ken gidilen yol boş km sayılmaz
            // 16.12 kaydı (04:56): ardışık kabul edilmeyen teklif sayacı Meşgul'de ve Müsait'e geçişte sıfırlanır
            if (v == false || (v == true && was != true)) missStreak = MissStreak.RESET
            // Meşgul cezası notu Müsait olunca kalkar
            if (v == true && statusNote == MartiPenalty.NOTE) sayStatus("")
        }
    /** 16.12 kaydı: son kabulden / Müsait'e geçişten beri kabul edilmeyen teklifler (bkz. [MissStreak]). */
    private var missStreak = MissStreak.RESET
    /** Ekrana gelen her yeni teklifin sıra numarası (aynı teklif yeniden sunulursa yeni numara alır). */
    private var offerSeq = 0L
    private var statusSetAt = 0L   // durumu en son biz değiştirdik (ekran okuması bunu hemen ezmesin)
    private var selfieStartedAt = 0L
    private var selfieNoticeLogAt = 0L
    /** Sürücü Meşgul'e kendi geçti (perde düğmesi): selfie için kendiliğinden Müsait'e basılmaz. */
    private var busyByDriverAt = 0L
    /** 16.12 kaydı: "Martı'da durum Meşgul" uyarısı en son ne zaman verildi. */
    private var busyWarnAt = 0L
    private var selfieFailedAt = 0L
    private var selfieShootReady = false
    // 16.12 kaydı: kamera fotoğrafsız kapandı, ana ekran başarı sayıldı. Kanıt bayrakları (bkz. [SelfieProof]).
    /** Deklanşöre basıldı ya da Martı'nın Kullan / onay ekranı görüldü. */
    private var photoTaken = false
    /** Martı'nın Kullan / onay ekranı görüldü (fotoğraf gerçekten var). */
    private var photoSeen = false
    /** Bu akışta kamera fotoğrafsız kapanınca kaç kez yeniden açıldı. */
    private var photoReopens = 0
    private var camLostPending = false
    private var camSwitchAt = 0L
    /** Son başarısız selfie akışları (döngü freni, bkz. [SelfieLoop]). */
    private var selfieFails: List<Long> = emptyList()
    /** Döngü freni ne zaman çekildi (0: yok). Martı'da Müsait okununca kalkar. */
    private var selfieBrakeAt = 0L
    /** Sürücü fotoğraf akışı sürerken perdeyi kaldırdı: kaldırma yalnız akış süresince geçerli. */
    private var peekForPhoto = false
    /** Akış sonrası Müsait yoklaması sürüyor (null: yok; true: araç fotoğrafı). Bkz. [SelfieAccept.verify]. */
    private var photoVerifyCar: Boolean? = null
    private var photoVerifyGen = 0
    /** Fotoğraf akışının sonu: Martı kabul etti, "tamam" denebilir. */
    private var photoDoneOk = false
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
    private var lastMapsNavAt = 0L
    /** Haritalar'ın son navigasyon bildirimi ("Navigasyon başlatılıyor…", sokak adı). */
    private var mapsNavNotifAt = 0L
    /** Haritalar'ın "Navigasyon başlatılıyor…" bildirimi en son ne zaman geldi (yeni navigasyon başladı). */
    private var mapsNavStartNotifAt = 0L
    /** Haritalar ekranında navigasyonun sürdüğü en son ne zaman görüldü. */
    private var mapsNavSeenAt = 0L
    private var navStartedAt = 0L
    /** "Rota sende": sürücü navigasyonu kendi yönetiyor, otomatik adımlar bekliyor (bkz. [RouteOwner]). */
    private val routeOwner = RouteOwner()
    private var arriveIgnoredAt = 0L
    /** Martı'yı asistan en son ne zaman öne aldı / sürücü kendi öne aldı (baloncuk, uygulama geçişi). */
    private var martiLaunchAt = 0L
    private var martiByUserAt = 0L
    private var martiWasTop = false
    private var backToMapsPending = false
    private var dialPendingUntil = 0L
    private var callSeenAt = 0L
    /** Arama ekranında "Arama sonlandırıldı" en son ne zaman görüldü. */
    private var callEndedSeenAt = 0L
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
        runner.unblock = { f, s, why -> unblockStep(f, s, why) }
        Tracker.restore(this)
        // v0.9.43 hızlı temizlik: uykuda (temizlik modu) konuşulmaz — tek nokta Speaker'ın içi
        speaker = Speaker(this, { prefs.speechRate }, { prefs.discreet }, muted = { prefs.sleeping })
        bubble = Bubble(this, { downAt -> onBubbleTap(downAt) }, { openApp() }, { openApp() },
            onAccept = { Recorder.log(this, "PERDE", "İş kartı: KABUL ET"); userAccept() },
            onReject = { Recorder.log(this, "PERDE", "İş kartı: REDDET"); userSkip() },
            onMoved = { l, y -> prefs.cardLeft = l; prefs.cardY = y },
            onTripleTap = { onTripleTap("baloncuk") },
            tripleEnabled = { prefs.quickClean }).apply { setDock(prefs.cardLeft, prefs.cardY) }
        cover = Cover(this, onPeek = { peek() }, onSwipe = { goMaps() },
            onOpenApp = { Recorder.log(this, "PERDE", "Düğme: Co-Pilot"); openApp() })
        cover?.onTripleTap = { onTripleTap("perde saati") }
        cover?.onPress = { label, action -> coverPress(label, action) }
        voice = VoiceCode(this) { s -> cover?.setCodeStatus(s) }
        callGuard = CallGuard(this, prefs, { passengerPhones.toSet() }, { phase == Tracker.Phase.PICKUP },
            onAnswered = { applyCallRoute("gelen arama") },
            onEvent = { line -> h.post { statusNote = line; scheduleCover(); h.postDelayed({ if (statusNote == line) sayStatus("") }, 20_000) } })
        callGuard?.start()
        applyPrefs()
        CarPanel.onCancel = { reason -> h.post { onCancelChoice(reason) } }
        // Android Auto: bağlantı değişince ya da panel açılınca perde özeti panele beklemeden gider
        CarPanel.onOpen = { h.post { refreshCover() } }
        Car.onChange = { h.post { refreshCover() } }
        Car.watch(this)
        Recorder.log(this, "ASISTAN", "Servis başladı · ${BuildConfigInfo.version(this)}")
        resumeCleanAfterRestart()
        restoreFlow()
        if (phase != Tracker.Phase.NONE) h.postDelayed(jobTick, 1000)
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
        onQueueFlowEnd(name, ok, why)
        // 16.12 kaydı: fotoğraf akışında Geri'ye basıldıysa kaldırma akış bitince kalkar (yeni akış başladıysa sürer)
        if (name == FLOW_SELFIE || name == FLOW_CAR) h.post {
            if (SelfieCover.endPeek(peekForPhoto, photoRunning())) {
                peekForPhoto = false
                peekUntil = 0L
                Recorder.log(this, "PERDE", "Fotoğraf akışı bitti: Geri ile kaldırma sona erdi")
                scheduleCover()
            }
        }
        h.postDelayed({ pump() }, 700)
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
            // v0.9.26: görüşme sürerken (kim aradıysa) sohbet açılmaz, mesaj yazılmaz; telefon ekranı önde olmasa da
            f.priority <= 2 && inCall() && !passengerCallActive -> true
            // v0.9.13: perdenin durumu sayılmaz; sürücü Martı'ya elle dokunduysa 2 sn beklenir (eskiden 12 sn)
            f.priority <= 2 && now - martiTouchAt < USER_TOUCH_MS -> true
            else -> false
        }
        if (!want) { pauseSince = 0L; return false }
        if (pauseSince == 0L) pauseSince = now
        return now - pauseSince < 3 * 60_000
    }

    /**
     * 15.12 kaydı: servis iş ortasında yeniden başladı (22:21); iş PICKUP'a geri yüklendi ama navAt / nearDone / contacted
     * ve asistanın gönderdiği mesajlar kayboldu: yaklaşma akışı hiç çalışmadı, asistanın kendi mesajları "Sen yazışırken
     * görüldü" sayıldı. Akış durumu canlı kayıttan geri yüklenir.
     */
    private fun restoreFlow() {
        if (phase == Tracker.Phase.NONE) return
        restoredJob = true
        val f = Tracker.flow ?: run {
            Recorder.log(this, "YOLCULUK", "Geri yüklenen işin akış durumu yok: Haritalar'da navigasyon görülünce yaklaşma takibi başlar")
            return
        }
        job.navAt = f.navAt; job.nearDone = f.nearDone; job.nearMsgSent = f.nearMsgSent; job.contacted = f.contacted
        // 16.12 kaydı: bekleyen Adresteyim de geri yüklenir; mesafe sayacı yeniden başlar
        job.arriveWait = f.arriveWait && f.nearDone; job.arriveReadAt = System.currentTimeMillis()
        jobFlowAt = f.jobFlowAt; kabulSentAt = f.kabulSentAt; lastPassengerMsgAt = f.lastPassengerMsgAt
        sentTexts += f.sent; notifMsgs += f.notified
        flowSig = flowSignature()
        Recorder.log(this, "YOLCULUK", "Akış durumu geri yüklendi · navigasyon: ${if (f.navAt > 0L) "doğrulanmıştı" else "yok"}" +
            " · yaklaşma: ${if (f.nearDone) "yapıldı" else "bekliyor"} · kabul haberi: ${if (f.contacted) "verildi" else "verilmedi"}" +
            " · ${f.sent.size} mesaj")
        if (job.arriveWait) Recorder.log(this, "YOLCULUK", "Geri yüklendi: Adresteyim bekliyor (${AutoCall.ARRIVE_M.toInt()} m kalınca basılacak)")
    }

    private fun flowSignature() = "${job.navAt}|${job.nearDone}|${job.nearMsgSent}|${job.contacted}|$jobFlowAt|$kabulSentAt|" +
        "$lastPassengerMsgAt|${sentTexts.size}|${notifMsgs.size}|${job.arriveWait}"

    /** İş sürerken saniyede bir: akış durumu değiştiyse canlı kayda yazılır. */
    private fun saveFlowIfChanged() {
        if (phase == Tracker.Phase.NONE) return
        val sig = flowSignature()
        if (sig == flowSig) return
        flowSig = sig
        Tracker.saveFlow(this, Tracker.FlowSave(job.navAt, job.nearDone, job.nearMsgSent, job.contacted, jobFlowAt, kabulSentAt,
            lastPassengerMsgAt, sentTexts.toList(), notifMsgs.toList(), job.arriveWait))
    }

    /** Baloncuk ve perde sadece vardiya açıkken görünür. */
    /** Vardiya başlatıldı: Martı'yı öne al, iş yoksa Müsait'e geç. */
    fun onShiftStarted() {
        h.postDelayed({
            busyByDriverAt = 0L
            // 16.12 kaydı: döngü freni önceki vardiyadan taşınıyordu: yeni vardiya frensiz başlar
            clearSelfieBrake("vardiya başladı")
            // 15.12 22:21 kaydı: iş sürerken vardiya başlatılınca Martı öne alındı (Haritalar'ın önüne geçti).
            // İş varken Martı'ya dokunulmaz, durum da değiştirilmez; yalnız kayda yazılır.
            if (phase != Tracker.Phase.NONE) {
                Recorder.log(this, "VARDİYA", "Başlatıldı: aktif iş var, Martı öne alınmadı, durum değiştirilmedi")
                return@postDelayed
            }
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
        }
        // v0.9.43 hızlı temizlik: tam temizlik sürerken ekran olayları işlenmez (temizlik Martı'yı ve Haritalar'ı kendi
        // adımları için öne alır; bu ekranlar yeni akış başlatmasın, perdeyi geri getirmesin). Bildirimler yukarıda işlendi.
        if (cleaning) return
        // Hafif temizlikten sonra sürücü Martı'ya / Haritalar'a kendi döndü: perde ve baloncuk normal davranışa döner
        if (lightHidden && (isMarti || isMaps) && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            System.currentTimeMillis() - lightHiddenAt > 2500 && topPackage() == pkg) {
            endLight(if (isMarti) "Martı'ya dönüldü" else "Haritalar'a dönüldü")
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val now = System.currentTimeMillis()
                if (isMarti && now - ourClickAt > 1500) onUserTouchMarti(now)
                // Haritalar'da "Navigasyonu kapat": asistanın kendi basışı da buraya düşer (rota akışı, az önceki basış)
                if (isMaps && phase != Tracker.Phase.NONE && !cancelPicking() && now - cancelScreenAt > 60_000 &&
                    (event.text.joinToString(" ") + " " + (event.contentDescription ?: "")).contains("Navigasyonu kapat", true)) {
                    val byDriver = now - ourClickAt > 1500 && !runner.isRunning(FLOW_ROUTE)
                    onRouteOwner(routeOwner.navClosed(now, byDriver,
                        canEnter = canHandOver(now) && (phase != Tracker.Phase.PICKUP || job.navAt > 0L),
                        arrivedLike = phase == Tracker.Phase.DROPOFF), now)
                }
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
        // 16.12 kaydı: iş ve asistan akışı yokken Haritalar sürücünün kişisel kullanımıdır (ev adresi, arama geçmişi
        // kayda girdi): ekran satırı, ağaç dökümü ve görüntü kaydedilmez; ekran seyrek okunur (yavaş okumalar 1,2 sn sürdü).
        // Navigasyon / eski rota işaretleri (lastMapsNavAt, mapsDirty) okunmaya devam eder.
        val mapsPersonal = isMaps && MapsPrivacy.personal(phase == Tracker.Phase.NONE, runner.busy)
        if (!stateChanged && now - lastScanAt < (if (mapsPersonal) MapsPrivacy.IDLE_SCAN_MS else 400L)) return
        lastScanAt = now

        val root = rootOf(pkg) ?: return
        val texts = textsOf(root)
        if (texts.isEmpty()) return
        // Banka uygulamasının ekran yazıları (bakiye, IBAN...) kayda girmez.
        if (!isBank && !mapsPersonal) Recorder.texts(this, pkg, texts)

        when {
            isMaps -> {
                if (stateChanged && !mapsPersonal) { Recorder.tree(this, root, pkg, "harita"); shot(pkg, "harita") }
                val v = MapsScreen.parse(texts)
                // Haritalar'da rota ile ilgili bir şey açık: yeni rota istenmeden önce kapatılacak
                if (v.routeUi) mapsDirty = true
                if (phase != Tracker.Phase.NONE) onRouteOwner(routeOwner.onMaps(v, now, canHandOver(now)), now)
                if (v.kind == MapsScreen.Kind.NAV) {
                    lastMapsNavAt = now
                    mapsNavSeenAt = now
                    // Rota sürücüdeyken Haritalar başka bir hedefe gidiyor olabilir: süre ve mesafe bu işin sayılmaz
                    if (!routeOwner.manual) {
                        // 15.12 kaydı: geri yüklenen işte navAt yoktu, yaklaşma hiç algılanmadı. Haritalar'da navigasyon
                        // sürüyorsa bu işin alış navigasyonu sayılır (yalnız servis yeniden başladıysa).
                        if (phase == Tracker.Phase.PICKUP && restoredJob && job.navAt == 0L && !arrived && !arriveStarted && !job.nearDone) {
                            job.navAt = now
                            Recorder.log(this, "YOLCULUK", "Geri yüklenen işte Haritalar'da navigasyon sürüyor: yaklaşma takibi yeniden başladı")
                        }
                        Nav.onMapsNav(v, now)
                        if (phase == Tracker.Phase.PICKUP) checkNear(now)
                        checkAwaitNav(now)
                    }
                }
                // Haritalar "vardınız" ekranında: kalan mesafe okunamadan varılmış (14.12 21:06 kaydı: Martı öndeyken
                // mesafe okunamadı, yaklaşma mesajı da Adresteyim de gitmedi). Yalnız inandırıcıysa varış sayılır
                // (15.12 03:09 kaydı: 4,5 km uzakta, navigasyon kapatılmışken varış sayıldı), bkz. [RouteOwner.arrivedPlausible]
                if (v.kind == MapsScreen.Kind.ARRIVED && phase == Tracker.Phase.PICKUP && job.navAt > 0L && now - job.navAt > 20_000 &&
                    mapsNavSeenAt > job.navAt && (!job.nearDone || job.arriveWait) && !arrived && !arriveStarted) {
                    val no = routeOwner.arrivedPlausible(now)
                    // 16.12 kaydı: Adresteyim mesafeyi bekliyorken Haritalar varış ekranını gösterirse beklemeden basılır
                    if (no == null && job.arriveWait) arriveNow("Haritalar varış ekranını gösterdi")
                    else if (no == null) nearReached("Haritalar varış ekranını gösterdi (kalan mesafe okunamadan varıldı)")
                    else if (now - arriveIgnoredAt > 60_000) {
                        arriveIgnoredAt = now
                        Recorder.log(this, "YOLCULUK", "Haritalar'ın varış ekranı varış sayılmadı: $no")
                    }
                }
            }
            isDialer -> {
                if (stateChanged) { shot(pkg, "arama"); Recorder.tree(this, root, pkg, "arama") }
                callSeenAt = now
                if (MartiScreen.isCallEnded(texts)) callEndedSeenAt = now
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

    /**
     * Ekran okuma süre sınırı. Haritalar rota hesaplarken ekranındaki öğeleri geç veriyor; okuma bitene kadar asistanın
     * bütün işi (akış adımları, perde düğmeleri) bekliyordu (14.12 23:36: 10 sn, 15.12 00:16: 12 sn, 01:03: 34 sn).
     * Süre aşılırsa okuma yarıda kesilir, ekran "okunamadı" sayılır ve bir sonraki turda yeniden denenir.
     */
    private var scanDeadline = 0L
    private var scanCut = false
    private var scanSlowLogAt = 0L

    private fun collect(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 40 || out.size > 400 || scanCut) return
        if (System.currentTimeMillis() > scanDeadline) { scanCut = true; return }
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) out += t
        val d = node.contentDescription?.toString()?.trim()
        if (!d.isNullOrEmpty() && d != t) out += d
        for (i in 0 until node.childCount) collect(node.getChild(i), out, depth + 1)
    }

    private fun textsOf(root: AccessibilityNodeInfo?): List<String> {
        val out = ArrayList<String>()
        if (root == null) return out
        val t0 = System.currentTimeMillis()
        scanDeadline = t0 + SCAN_MS
        scanCut = false
        collect(root, out, 0)
        val took = System.currentTimeMillis() - t0
        if ((scanCut || took > 800) && t0 - scanSlowLogAt > 3000) {
            scanSlowLogAt = t0
            Recorder.log(this, "ASISTAN", "Ekran okuma yavaş: ${root.packageName} · $took ms · ${out.size} yazı" +
                if (scanCut) " · yarıda kesildi" else "")
        }
        return if (scanCut) emptyList() else out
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
        if (pkg in CallGuard.WHATSAPP_PACKAGES) { handleWhatsAppCall(n, pkg, title, listOf(title, text, big, sub)); return }
        // 16.12 kaydı (02:00:53, 02:20:34): Martı'nın "Uygulamayı açık tutmalısın!" hatırlatması bilinen, zararsız bir
        // bildirimdir: sürücüye okunmaz, hiçbir akışı tetiklemez; yalnız kayda yazılır.
        if (isMarti && MartiScreen.isKeepOpenNotice(title, text)) {
            Recorder.log(this, "ASISTAN", "Martı 'açık tut' hatırlatması: bilinen bildirim, sürücüye okunmadı")
            return
        }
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

        if (isMarti && phase != Tracker.Phase.NONE && (title + " " + text).contains("mesaj", true) &&
            !title.contains("Yolculuk Talebi", true)) {
            Recorder.log(this, "SOHBET", "Martı mesaj bildirimi")
            // Bildirimde yolcunun yazdığı varsa hemen işlenir (Martı arkadayken sohbet açılana kadar beklenmez)
            val body = text.trim()
            if (queuedChatOnly()) {
                onQueuedPassengerMessage(if (body.contains("mesajın var", true)) "" else body, "bildirim")
            } else if (title.contains("Mesajın Var", true) && body.isNotBlank() && !body.contains("mesajın var", true) && notifMsgs.add(body)) {
                onPassengerMessage(body, "bildirim")
            } else requestChatRead()
        }
        // Yolcu işi iptal etti (13.12 22:51 ve 14.12 03:22 kayıtları: bildirim geldi, 11-30 sn fark edilmedi, iptal
        // edilen işe navigasyon başlatıldı). Bildirim gelir gelmez sıradaki işler durur, Martı öne alınıp ekrandan doğrulanır.
        if (isMarti && phase == Tracker.Phase.PICKUP && (title + " " + text).contains("yolcu tarafından iptal", true)) {
            Recorder.log(this, "YOLCULUK", "Martı bildirimi: yolcu iptal etti · sıradaki işler durduruldu")
            requestGoneAt = System.currentTimeMillis()
            if (!queuedSet) {
                queue.clear()
                job.waitFrom = 0L
                if (runner.current in listOf(FLOW_ROUTE, FLOW_MSG, FLOW_CALL, FLOW_ARRIVE, FLOW_CHAT)) runner.stop("yolcu iptal etti")
            }
            if (!martiTop() && !inCall()) bringMarti()
        }

        // 15.12 23:01 kaydı: "durumun meşgule alındı" da tanınır (eskiden yalnız "meşgule çekildi")
        if (isMarti && (MartiScreen.isBusyNotice(title) || MartiScreen.isBusyNotice(text))) {
            onMartiBusy("bildirim", (title + " " + text).contains("selfie", true))
        }
        val isRequest = title.contains("Yolculuk Talebi", true) || text.contains("yolculuk talebi", true)
        if (isMarti && isRequest && KeepAwakeService.running) {
            wakeScreen()
            if (isLocked()) speaker?.say("Yeni talep var. Telefonun kilidini aç.", chime = true)
        }

        // v0.9.43 hızlı temizlik: uykuda (temizlik modu) talep bildirimi Martı'yı öne almaz
        val asleep = prefs.sleeping
        if (asleep && isMarti && isRequest) {
            cleanLog("Uykuda talep bildirimi açılmadı: Martı öne alınmadı (Martı Müsait kalmış olabilir)")
        }
        if (Sleep.openOffer(isMarti, Features.MARTI_AUTOMATION, prefs.openOfferNotification, isRequest, asleep)) {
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
                martiLaunchAt = System.currentTimeMillis()
                // Martı öne gelirken ekrandaki parmak (Instagram'da kaydırma) Martı'ya değmesin
                if (phase == Tracker.Phase.NONE && prefs.bubble && KeepAwakeService.running) bubble?.shield(2500)
                pi.send(this, 0, null, null, null, null, opts)
                Recorder.log(this, "ASISTAN",
                    if (title.contains("açık tutmalısın", true)) "Martı 'açık tut' uyarısı verdi, Martı öne getirildi"
                    else "Talep bildirimi açıldı, Martı öne getirildi")
            } catch (e: Exception) {
                Recorder.log(this, "ASISTAN", "Talep bildirimi açılamadı: ${e.message}")
            }
        }
    }

    /** Son reddedilen WhatsApp aramasının anı: aynı arama bildirimi tekrar tekrar gelir (10 sn kilit). */
    private var waRejectAt = 0L

    /**
     * 15.12 kaydı: vardiyada WhatsApp aramaları da dikkat dağıtıyor. Gelen sesli/görüntülü WhatsApp araması bildirimin
     * "Reddet" aksiyonuyla reddedilir; ad bildirim başlığındadır (rehberle eşleştirilmez, SMS gönderilmez).
     */
    private fun handleWhatsAppCall(n: Notification?, pkg: String, title: String, texts: List<String>) {
        if (n == null || !prefs.callGuard || !KeepAwakeService.running) return
        if (!CallGuard.isWhatsAppIncomingCall(pkg, n.category, texts)) return
        val now = System.currentTimeMillis()
        if (now - waRejectAt < 10_000) return
        val actions = n.actions ?: emptyArray()
        val i = CallGuard.whatsAppRejectAction(actions.map { it?.title?.toString() })
        if (i < 0) {
            Recorder.log(this, "ARAMA", "WhatsApp araması: reddet düğmesi bulunamadı (aksiyonlar: " +
                actions.joinToString(", ") { it?.title?.toString() ?: "-" } + ")")
            return
        }
        waRejectAt = now
        try {
            actions[i].actionIntent.send()
            val name = CallGuard.whatsAppCaller(title, texts.getOrElse(1) { "" })
            Recorder.log(this, "ARAMA", "WhatsApp araması reddedildi: ${CallGuard.initials(name)}")
            callGuard?.rememberWhatsApp(name)
        } catch (e: Exception) {
            Recorder.log(this, "ARAMA", "WhatsApp araması reddedilemedi: ${e.message}")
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
        if (lightHidden) endLight("yeni teklif")
        val wasVisible = offerVisible
        offerVisible = true
        martiNeedsUser = false
        // Aynı teklif 5 sn'den uzun kaybolup geri geldiyse yeni teklif say (yeniden sunulmuş).
        val reoffered = offerGoneAt > 0L && now - offerGoneAt > 5000
        offerGoneAt = 0L
        if (key == lastOfferKey && now - lastOfferAt < 90_000 && !reoffered) return
        // Önceki teklif ekrandan kalkmadan yenisi geldi: önceki kabul edilmediyse sayılır
        if (wasVisible) noteOfferMissed(now)
        offerSeq++
        lastOfferKey = key
        lastOfferAt = now
        skippedKey = null
        available = true
        peekUntil = 0L      // teklif gelince perde geri gelsin
        // Alıştaki iş düşmüşken gelen teklif "sıradaki" değildir (15.12 17:47: "Bu talep artık geçerli değil" ekranında
        // gelen yeni teklif sıradaki diye okundu): önce düşen iş kapanır.
        if (phase == Tracker.Phase.PICKUP && !queuedSet && (MartiScreen.isRequestGone(texts) || now - requestGoneAt < 30_000)) {
            cancelJob("talep düştü")
            queued = null; queuedSet = false; queuedAddr = ""
        }
        // v0.9.37 (15.12 19:13): iş iptal edilip boş ekran görülmüşken (4 sn'lik doğrulama bitmeden) gelen teklif
        // "sıradaki" sanıldı, perde açıldı, iş kapanınca perde yine kapandı. Boş ekran görüldüyse iş önce kapanır.
        if (phase != Tracker.Phase.NONE && !queuedSet && idleSeenAt != 0L) confirmIdle()
        if (phase == Tracker.Phase.NONE) {
            // Teklif yan kartta: perde iş kabul edilince açılır. İlk anlarda ekran dokunmaya kapalı (o an değen parmak sayılmasın)
            coverIdleOk = false
            if (prefs.bubble) bubble?.shield(1500)
        }

        val v = OfferParser.evaluate(offer, prefs)
        val queuedNow = phase != Tracker.Phase.NONE
        Tracker.onOffer(this)
        lastVerdict = v
        lastVerdictAt = now
        lastOfferLegs = MartiScreen.legs(texts)
        offerVerdict = v
        offerQueued = queuedNow
        // Çoklu durak: teklifte yalnız alış ve son varış yazar, aradaki durakların yolu görünmez. Hesap gerçeğin altında
        // kalır (14.12 22:25: 3,7 km / 55 TL/km denildi, 6,4 km yapıldı) → otomatik kabul edilmez, karar sürücünün.
        val multiStop = MartiScreen.isMultiStopOffer(texts)
        offerMultiStop = multiStop
        prefs.lastOffer = (if (queuedNow) "Sıradaki · " else "") + (if (multiStop) "Çoklu durak · " else "") + v.summary()
        Recorder.log(this, "TEKLİF", (if (queuedNow) "[sıradaki] " else "") +
            (if (multiStop) "[çoklu durak: mesafe eksik, en az] " else "") + v.summary() +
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
        // Kurallar Ayarlar > Kabul'den (yolcu uzaklığı, yolculuk km'si, ücret, net, kârlı / makul)
        val why: String? = when {
            !Features.MARTI_AUTOMATION || !prefs.autoAccept -> "kapalı"
            !KeepAwakeService.running -> "vardiya kapalı"
            else -> AutoAccept.reject(v, prefs.autoRules, queuedNow, multiStop)
        }
        offerNoAuto = why?.takeIf { prefs.autoAccept && it != "kapalı" }
        // Not: teklif gelmeden ÖNCEKİ dokunuşlar artık engel değil (v0.6.1'de selfie sonrası "Yolculuğa Hazırım"a
        // basmak 51 TL/km'lik işi kaçırttı). Sadece geri sayım sırasında Martı'ya dokunursan kabul iptal olur.
        val auto = why == null
        if (!auto && prefs.autoAccept) Recorder.log(this, "ASISTAN", "Otomatik kabul yapılmadı: $why")

        val speech = if (multiStop) (if (queuedNow) "Sıradaki. " else "") +
            "Çoklu duraklı iş. ${offer.fareTl.roundToInt()} lira, mesafe belirsiz. Kararı sen ver."
            else v.speech(queuedNow) + if (auto) " Kabul ediyorum." else ""
        // Kârlı / makul / zarar işin sesi ayrı (çoklu durakta karar sürücünün: makul sesi)
        val toneLevel = if (multiStop && v.level != Verdict.Level.BAD) Verdict.Level.OK else v.level
        if (prefs.speakOffers) speaker?.say(speech, chime = true, tone = Sounds.jobTone(toneLevel))
        else if (prefs.discreet) Sounds.newJob(this, toneLevel)
        // Araç ekranına kısa kart: zarar işler için uyarı çıkarılmaz (sessizce güncellenir)
        CarNotify.post(this, CarNotify.ID_JOB, (if (queuedNow) "Sıradaki teklif · " else "Teklif · ") +
            (if (multiStop) "ÇOKLU DURAK, mesafe belirsiz · " else "") + v.summary() +
            if (auto) " · kabul ediliyor" else "", important = v.level != Verdict.Level.BAD)
        if (auto) scheduleAccept(mode, key, AcceptTiming.timerPct(texts))
        // Teklif perdeye beklemeden düşsün; ne kadar sürdüğü kayda yazılır
        refreshCover()
        Recorder.log(this, "PERDE", if (cover?.isShown == true) "Teklif perdede · okunduktan ${System.currentTimeMillis() - now} ms sonra"
            else "Teklif geldi, perde kapalı · iş kartı " + (if (bubble?.isExpanded == true) "açık" else "açılmadı"))

        // Navigasyondayken gelen sıradaki teklif: karar verilince Haritalar'a dön
        if (queuedNow && now - lastMapsNavAt < 5 * 60_000) backToMapsPending = true
        if (backToMapsPending) {
            h.removeCallbacks(backToMapsTimeout)
            h.postDelayed(backToMapsTimeout, 30_000)
        }
    }

    private val backToMapsTimeout = Runnable { backToMaps() }

    /**
     * 16.12 kaydı (04:45×2, 04:47, 04:56×2 → 04:56:50 Meşgul cezası): teklif kabul edilmeden bitti (REDDET, süresi
     * doldu, yenisi geldi). İş yokken sayılır; [MissStreak.WARN_AT]. kabul edilmeyen teklifte bir kez sesli + araç kartı
     * uyarısı. Martı'da hiçbir şeye basılmaz, durum değiştirilmez.
     */
    private fun noteOfferMissed(now: Long) {
        if (offerSeq == 0L || offerQueued || phase != Tracker.Phase.NONE) return
        // Kabul düğmesine bu teklif için basıldıysa (iş başlıyor olabilir) sayılmaz; iş başlayınca sayaç sıfırlanır
        if (acceptTapKey == lastOfferKey && now - acceptTapAt < 15_000) return
        val (next, warn) = missStreak.onMissed(offerSeq)
        if (next == missStreak) return
        missStreak = next
        if (!warn) return
        // Sürücü teklifi Martı'da kendisi kabul etmiş ya da teklif bir anlığına kaybolmuş olabilir: 4 sn sonra hâlâ iş yok,
        // teklif ekranda değil ve sayaç sıfırlanmadıysa uyarılır
        h.postDelayed({
            if (missStreak !== next || phase != Tracker.Phase.NONE || offerVisible) return@postDelayed
            Recorder.log(this, "ASISTAN", "Uyarı: ${next.missed} teklif üst üste kabul edilmedi · Martı Meşgul'e çekebilir")
            if (prefs.sleeping || cleaning || !Tracker.shiftActive) return@postDelayed
            speaker?.say(MissStreak.SPEECH)
            CarNotify.post(this, CarNotify.ID_JOB, MissStreak.SPEECH, important = true)
        }, 4000)
    }

    private fun scheduleAccept(mode: Bubble.Mode, key: String, timerPct: Int? = null) {
        cancelAccept()
        bubble?.setMode(mode)
        val setting = (prefs.acceptDelaySec * 1000).toLong().coerceIn(1000L, 10_000L)
        // 16.12 kaydı: teklif %60'ta görüldü, sabit 3 sn bekleme yüzünden kabulden 0,1 sn önce kapandı. Bekleme teklifin
        // kalan süresine göre kısalır (bkz. [AcceptTiming]); yüzde okunamazsa ayar aynen. Eşikler / karar değişmez.
        val delay = AcceptTiming.delayMs(setting, timerPct)
        val scheduledAt = System.currentTimeMillis()
        val r = Runnable {
            pendingAccept = null
            pendingAcceptKey = null
            doAccept(key)
            scheduleCover()
        }
        pendingAccept = r
        pendingAcceptKey = key
        acceptSetAt = scheduledAt
        acceptAt = scheduledAt + delay
        h.postDelayed(r, delay)
        Recorder.log(this, "ASISTAN", "Otomatik kabul ${delay / 1000.0} sn sonra" + when {
            timerPct == null -> ""
            delay == setting -> " · teklif süresi %$timerPct (kalan ~${AcceptTiming.remainingMs(timerPct) / 100 / 10.0} sn)"
            else -> " · teklif süresi %$timerPct, kalan ~${AcceptTiming.remainingMs(timerPct) / 100 / 10.0} sn: bekleme " +
                "${setting / 1000.0} sn yerine ${delay / 1000.0} sn"
        })
        scheduleCover()
        // Perdedeki geri sayım çubuğu kısalsın: kabul bekledikçe yarım saniyede bir yenilenir
        val tick = object : Runnable {
            override fun run() { if (pendingAccept === r) { scheduleCover(); h.postDelayed(this, 500) } }
        }
        h.postDelayed(tick, 500)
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
        bubble?.unshield()   // kaydırarak kabulde dokunuş kalkana gelmesin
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
        acceptTapAt = System.currentTimeMillis()
        acceptTapKey = lastOfferKey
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
        bubble?.hide()   // kart kaydırmanın yolundaysa dokunuşu o almasın
        h.postDelayed({ scheduleCover() }, 1600)
        ourClickAt = System.currentTimeMillis()
        Recorder.log(this, "ASISTAN", "$what kaydırması yapılıyor $r")
        dispatchGesture(g, null, null)
    }

    /** Sürücü Martı'nın sohbet ekranında kendi yazışıyor (dokundu, kutuya yazdı ya da sohbeti kendi açtı). */
    private fun noteDriverChat(now: Long) {
        if (phase == Tracker.Phase.NONE) return
        if (now - userChatAt > 30_000) Recorder.log(this, "SOHBET", "Sohbette sen yazışıyorsun")
        userChatAt = now
        // Henüz başlamamış otomatik cevap düşer; yazılmakta olan da yarıda bırakılır (sürücünün yazdığının üstüne yazmasın)
        val stale = queue.pending().filter { it.kind == JobQueue.Kind.MSG && it.why == "cevap" }
        if (stale.isNotEmpty()) {
            queue.remove { it in stale }
            queueLog("Sohbette sen yazışıyorsun: bekleyen otomatik cevap düştü")
        }
        val run = queue.running
        if (run != null && run.kind == JobQueue.Kind.MSG && run.why == "cevap" && !run.done && runner.current == FLOW_MSG) {
            run.done = true   // yeniden sıraya konmasın
            runner.stop("sohbette sen yazışıyorsun")
        }
    }

    /**
     * Sürücü sohbette mi sayılır: bu işte sohbet ekranına dokunduğu andan, ekrandan çıkalı 20 sn olana kadar
     * (bkz. [ChatGuard.driverChatting]). O sırada görülen balonlar okunmaz, cevaplanmaz.
     */
    private fun driverChatting(now: Long): Boolean =
        phase != Tracker.Phase.NONE && userChatAt > jobFlowAt && ChatGuard.driverChatting(userChatAt, chatLeftAt, now)

    /** Saniyede bir: sürücünün son dokunuşundan sonra sohbet ekranı kapandı mı? */
    private fun trackDriverChat(now: Long) {
        if (userChatAt <= jobFlowAt) { driverChatOn = false; return }
        if (chatLeftAt < userChatAt && ChatGuard.driverChatting(userChatAt, 0L, now) && !(martiTop() && MartiScreen.isChat(mt())))
            chatLeftAt = now
        val on = driverChatting(now)
        if (driverChatOn && !on) Recorder.log(this, "SOHBET", "Sohbetten çıktın, asistan yeniden devrede")
        driverChatOn = on
    }

    private fun onUserTouchMarti(now: Long) {
        lastUserTouchAt = now
        martiTouchAt = now
        if (phase != Tracker.Phase.NONE && MartiScreen.isChat(mt())) noteDriverChat(now)
        // v0.9.33: Martı'ya dokunmak otomatik kabulü artık iptal etmez (13.12 21:01: başka uygulamada kaydırmakta olan
        // parmak, teklif ekrana gelince Martı'ya değdi ve kabul düştü). İptal yalnız iş kartındaki REDDET ile olur;
        // Martı'da teklifi kendin kapatırsan ekrandaki teklif değiştiği için zaten basılmaz.
        if (now < peekUntil) peekUntil = now + PEEK_MS
    }

    // ------------------------------------------------------------------ yolculuk takibi

    private fun isTripScreen(t: List<String>) = t.any {
        it.contains("Ödeme Yöntemi", true) || it.contains("Devam Eden Yolculuk", true) ||
            it.equals("Kodu Gir", true)
    } || MartiScreen.hasArrivedButton(t) || MartiScreen.hasStopButton(t)

    private fun selfieAutoOk(): Boolean =
        Features.MARTI_AUTOMATION && prefs.autoSelfie && KeepAwakeService.running &&
            System.currentTimeMillis() - selfieFailedAt > 120_000 &&
            !selfieBrakeOn()   // 16.12 kaydı: döngü freni çekildiyse otomatik yeniden başlatma yok

    /** Döngü freni çekili mi; [SelfieLoop.BRAKE_MS] dolduysa kaldırır. */
    private fun selfieBrakeOn(): Boolean {
        // 16.12 kaydı: fren süresizdi, 10 dk pencereden sonra da kalıyordu
        if (SelfieLoop.brakeExpired(selfieBrakeAt, System.currentTimeMillis())) clearSelfieBrake("${SelfieLoop.BRAKE_MS / 60_000} dk doldu")
        return selfieBrakeAt > 0L
    }

    /** Döngü frenini ve başarısız akış sayımını sıfırlar. */
    private fun clearSelfieBrake(why: String) {
        val was = selfieBrakeAt > 0L
        selfieBrakeAt = 0L; selfieFails = emptyList()
        if (!was) return
        Recorder.log(this, "SELFIE", "Döngü freni kalktı: $why")
        if (statusNote == SelfieLoop.NOTE) sayStatus("")
    }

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

    private var martiBusyWarnAt = 0L

    /**
     * Martı durumu kendisi Meşgul'e aldı (selfie doğrulaması vb.). 15.12 23:01 kaydı: "durumun meşgule alındı" tanınmadı,
     * asistan 9 dk Müsait sandı, sürücüye de söylenmedi. Durum Meşgul olur; selfie içinse sürücü uyarılır (selfie akışı
     * Martı'nın ana ekranı görülünce [checkTrip]'teki selfie kısmından başlar).
     */
    private fun onMartiBusy(from: String, selfie: Boolean) {
        val was = available
        available = false
        scheduleCover()
        val now = System.currentTimeMillis()
        if (!selfie) {
            // 16.12 kaydı (04:56:50): "talepleri kabul etmemen sebebiyle durumun meşgule çekildi" — selfie değil diye
            // asistan sessiz kaldı, sürücü 11 dk Meşgul kaldı. Ses + sesli uyarı + araç kartı + perde notu. Otomatik
            // Müsait'e alınmaz. Durum önce ekrandan Meşgul okunmuş olsa da (was == false) bu uyarı bir kez verilir.
            if (was != false) Recorder.log(this, "ASISTAN", "Durum: Meşgul (Martı kendisi aldı, $from)")
            if (MartiPenalty.warn(busyByDriverAt, Tracker.shiftActive, prefs.sleeping, cleaning, martiBusyWarnAt, now)) {
                martiBusyWarnAt = now
                busyWarnAt = now   // genel "Martı'da durum Meşgul" uyarısı aynı olay için yinelenmesin
                Recorder.log(this, "ASISTAN", "Uyarı: Martı Meşgul'e çekti (teklifler kabul edilmedi) · otomatik Müsait'e alınmadı")
                Tones.play(this)
                speaker?.say(MartiPenalty.SPEECH)
                CarNotify.post(this, CarNotify.ID_JOB, MartiPenalty.CARD, important = true)
                sayStatus(MartiPenalty.NOTE)
            }
            return
        }
        if (was == false) return
        Recorder.log(this, "ASISTAN", "Durum: Meşgul (Martı kendisi aldı, $from)" + if (selfie) " · selfie doğrulaması istiyor" else "")
        if (now - martiBusyWarnAt < 60_000) return
        martiBusyWarnAt = now
        val msg = "Martı selfie için seni Meşgul'e aldı. Selfie çekilmeden iş gelmez."
        speaker?.say(msg)
        CarNotify.post(this, CarNotify.ID_JOB, msg, important = true)
        sayStatus("Martı seni Meşgul'e aldı · selfie gerekli")
    }

    /**
     * Martı panelindeki okunmamış mesaj rozeti arttı: yolcu yazmıştır (sohbet açılmadan, bildirim gelmeden de).
     * Cevap bekleme / arama sayacı durur, sohbet okunur. 15.12 22:05 kaydı: rozet "TAG\n1" görünürken 20 sn dolunca arandı.
     */
    private fun onChatBadge(n: Int, now: Long) {
        val prev = chatBadge
        chatBadge = n
        if (n <= prev) return
        val arriveMark = listOf(arrivedAt, codeBtnSeenAt).filter { it > 0L }.minOrNull() ?: 0L
        val (rise, line) = AutoCall.badgePassengerRise(prev, n, arriveMark, now, badgeLineCounted)
        if (line) badgeLineCounted = true
        if (rise <= 0) {
            Recorder.log(this, "SOHBET", "Martı'da okunmamış mesaj rozeti arttı ($prev → $n): Adresteyim sonrası Martı'nın kendi satırı sayıldı")
            return
        }
        // 16.12 kaydı (04:00:57, 04:31:13): yazısız öğe (yalnız saat görünen satır) rozeti artırdı, "yolcu yazdı" sayılıp
        // yaklaşma sonrası bekleme ve arama atlandı. Artış artık adaydır: sohbet okunup yeni yolcu satırı bulunursa
        // [lastPassengerMsgAt] yazılır. Aday bekledikçe otomatik arama yapılmaz, cevap beklemesi süre dolsa da aramaz.
        badgeCandidateAt = now
        val waiting = job.waitFrom > 0L
        Recorder.log(this, "SOHBET", "Martı'da okunmamış mesaj rozeti arttı ($prev → $n): yolcu yazmış olabilir, sohbet okunacak" +
            if (waiting) " (okunana kadar aranmayacak)" else "")
        // Okuma 8 sn içinde yapıldıysa [requestChatRead] yeni okuma kurmaz; aday çözülmeden kalmasın
        if (now - lastChatReadAt < 8000) { chatHintAt = now; enqueue(JobQueue.Kind.CHAT_READ, "rozet") } else requestChatRead()
    }

    private fun checkTrip(root: AccessibilityNodeInfo, texts: List<String>, pkg: String) {
        val now = System.currentTimeMillis()
        if (offerVisible) { offerGoneAt = now; noteOfferMissed(now) }
        offerVisible = false
        martiNeedsUser = needsUser(texts)
        if (phase == Tracker.Phase.PICKUP) {
            if (codeBtnSeenAt == 0L && MartiScreen.hasCodeButton(texts)) codeBtnSeenAt = now
            MartiScreen.chatBadge(texts)?.let { onChatBadge(it, now) }
        }

        if (MartiScreen.isBusyNotice(texts)) onMartiBusy("ekran", MartiScreen.isSelfieRequest(texts))
        MartiScreen.photoWarning(texts)?.let { onPhotoWarning(it) }
        if (photoRunning()) return   // selfie / araç fotoğrafı akışı ekranı kendisi yürütüyor
        // Durum Martı'nın ana ekranından okunur: Müsait'ken alttaki TAG başlığının altında dönen bir yazı vardır
        // ("Yolcu aranıyor" → "Yol arkadaşı aranıyor" → "Çevrimiçisin" → "Sana uygun yolculuk aranıyor", 10 sn'de bir),
        // Meşgul'de başlık yalnız "TAG"tır. 13.12 22:48 kaydı: yalnız ilk iki yazı tanındığı için durum
        // 20-30 sn'de bir Müsait/Meşgul diye değişiyordu.
        // 15.12 23:01 kaydı: "Değerlendirilmemiş TAG Yolculuğun Var!" kartı açıkken de okunur (bkz. [MartiScreen.statusOf])
        val screenStatus = if (phase == Tracker.Phase.NONE && !runner.isRunning(FLOW_STATUS)) MartiScreen.statusOf(texts) else null
        if (screenStatus != null) {
            val card = !MartiScreen.isHome(texts)
            // 16.12 kaydı: Müsait okundu, selfie sürücü tarafından tamamlandı: döngü freni kalkar
            if (screenStatus && selfieBrakeAt > 0L) clearSelfieBrake("Martı'da Müsait okundu")
            if (screenStatus && available != true) {
                available = true
                Recorder.log(this, "ASISTAN", "Durum Martı ekranından okundu: Müsait" + if (card) " (değerlendirme kartı açık)" else "")
            } else if (!screenStatus && available == true && now - statusSetAt > 3000) {
                available = false
                Recorder.log(this, "ASISTAN", "Durum Martı ekranından okundu: Meşgul" + if (card) " (değerlendirme kartı açık)" else "")
                // 16.12 kaydı (02:43): Martı, kimse basmadan Meşgul'e düştü; teklif gelmedi, kimse fark etmedi. Kısa ses +
                // araç kartı. Otomatik Müsait'e alınmaz. Uykuda / temizlikte ve sürücü Meşgul'e kendi bastıysa uyarı yok.
                if (BusyWatch.warn(busyByDriverAt, Tracker.shiftActive, prefs.sleeping, cleaning, martiTouchAt, busyWarnAt, now)) {
                    busyWarnAt = now
                    Recorder.log(this, "ASISTAN", "Uyarı: Martı'da durum Meşgul (asistan basmadı) · otomatik Müsait'e alınmadı")
                    Tones.play(this)
                    CarNotify.post(this, CarNotify.ID_JOB, "Martı'da durum Meşgul", important = true)
                }
            }
        }
        if (MartiScreen.isCarPhotoRequest(texts) || (MartiScreen.isCamera(texts) && !MartiScreen.isFrontCamera(texts))) {
            onCarPhoto(root, pkg)
            return
        }
        if (isSelfieish(texts)) {
            // Yalnız bilgi yazısı varsa kamera düğmesi yoktur: ana ekranda Müsait'e basılarak açılır; ana ekran değilse
            // ya da Meşgul'e sürücü kendi geçtiyse beklenir (Müsait'e geçince Martı selfie ekranını açar)
            val notice = MartiScreen.isSelfieNoticeOnly(texts)
            val wait = notice && (!MartiScreen.isHome(texts) || busyByDriverAt > 0L)
            if (wait && now - selfieNoticeLogAt > 60_000) {
                selfieNoticeLogAt = now
                Recorder.log(this, "SELFIE", "Martı selfie isteyecek: Müsait'e geçince çekilecek")
            }
            // 15.12 20:30 kaydı: selfie çekilmiş, Martı "Yolculuğa Hazırım" bekliyordu; akış baştan başladı ve kamera düğmesi
            // aradı. Bu ekranda yalnız onaya basılır.
            if (!wait && selfieAutoOk() && !photoRunning() && MartiScreen.isSelfieAwaitingConfirm(texts)) {
                // Onay yalnız yüz kontrolünden geçerse kendiliğinden verilir (bkz. [PhotoCheck])
                if (now - selfieConfirmAt > 15_000) {
                    selfieConfirmAt = now
                    checkPhoto(car = false) { faces ->
                        if (PhotoCheck.verdict(false, faces) == PhotoCheck.Verdict.SEND && MartiScreen.isSelfieAwaitingConfirm(mt())) {
                            if (clickPhotoContinue()) Recorder.log(this, "SELFIE", "Selfie onay bekliyordu: yüz bulundu, onaylandı")
                        } else {
                            martiNeedsUser = true
                            speaker?.say("Selfie'de yüz göremedim. Fotoğrafı kontrol edip kendin onayla.", always = true)
                            refreshCover()
                        }
                    }
                }
                return
            }
            // Martı selfie'yi geçersiz sayıp yeniden isterse ("Fotoğraf Çek" ekranı yeniden gelir) 25 sn beklenmez
            val again = !photoRunning() && MartiScreen.isSelfieIntroShoot(texts) && now - selfieStartedAt > 8_000
            if (!wait && selfieAutoOk() && (now - selfieStartedAt > 25_000 || again) &&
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

        // Kod girilince çıkan bonus bilgisi: Tamam'a basılmadan yolculuk paneli (Bitir) görünmez
        if (phase != Tracker.Phase.NONE && MartiScreen.isBonusNotice(texts) && now - lastDismissAt > 1500) dismissBonus(root)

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
            else if (Chat.hasNewMessageBanner(texts)) {
                if (queuedChatOnly()) onQueuedPassengerMessage(bannerBody(texts), "uyarı") else requestChatRead()
            }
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
            tripPassenger != null && passenger != tripPassenger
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
                // İptali sürücü az önce onayladıysa (Martı'nın iptal ekranı görüldü) boş ekran kalıcıdır: kısa bekle
                val wait = if (phase == Tracker.Phase.PICKUP && now - cancelScreenAt < 20_000) 1000L else 4000L
                h.postDelayed({ confirmIdle() }, wait)
            }
            return
        }

        // 4) Yeni kabul
        if (trip && phase == Tracker.Phase.NONE && now - lastFinishAt > 8000) {
            val v = lastVerdict?.takeIf { now - lastVerdictAt < 5 * 60_000 }
            startJob(v, "Kabul edildi")
            Recorder.tree(this, root, pkg, "yolculuk_basladi")
            speaker?.say("İş kabul edildi.")
            CarNotify.cancel(this, CarNotify.ID_JOB)   // teklif kartı kalkar; "kabul edildi" diye ikinci kart gönderilmez
            startAfterAccept(null)
            if (now - lateSkipAt < 10_000 && lateSkipKey == lastOfferKey) lateSkip()
        }

        if (trip) {
            // Sıradaki iş başlarken eski yolcunun paneli bir süre ekranda kalır: o yolcu bu işin yolcusu sayılmaz
            if (passenger != null && !stalePassenger(passenger)) tripPassenger = passenger
            MartiScreen.passengerName(texts)?.let { passengerName = it }
            MartiScreen.paymentMethod(texts)?.let { if (it != payMethod) { payMethod = it; Tracker.jobPut("payMethod", it) } }
            tripFareOf(texts)?.let { if (it != tripFare) Tracker.jobPut("sheetFare", it); tripFare = it }
            readLegs(texts)
            if (phase == Tracker.Phase.PICKUP && MartiScreen.hasCodeButton(texts) && !arrived) {
                arrived = true
                Recorder.log(this, "YOLCULUK", "Adresteyim gönderilmiş (Kodu Gir göründü)")
            }
        }

        // 5) Kod girildi → yolcu araçta (panelde Bitir çıktı; çok duraklı işte Bitir yerine "1. Adresteyim")
        if (phase == Tracker.Phase.PICKUP) {
            val sheetFinish = MartiScreen.isTripSheet(texts) && MartiScreen.hasOnboardButton(texts)
            val planner = texts.any { it.contains("adrese bırak", true) } && texts.none { it.contains("adresten al", true) }
            if (sheetFinish || planner) onPickedUp(root, pkg)
        }
        if (phase == Tracker.Phase.DROPOFF && MartiScreen.isTripSheet(texts)) trackStops(texts)

        if (MartiScreen.isCodeScreen(texts)) {
            if (phase == Tracker.Phase.PICKUP && texts.any { CODE_RE.matches(it.trim()) }) codeFullAt = now
            Recorder.tree(this, root, pkg, "kod_ekrani")
        }
    }

    private fun readLegs(t: List<String>) {
        val legs = MartiScreen.legs(t)
        if (legs.isEmpty() || phase == Tracker.Phase.NONE) return
        // Panelde Bitir (ya da "N. Adresteyim") varsa yolcu araçtadır (aşama henüz güncellenmemiş olsa bile).
        val dropOnly = phase == Tracker.Phase.DROPOFF || (MartiScreen.isTripSheet(t) && MartiScreen.hasOnboardButton(t))
        if (dropOnly) {
            // Çok durakta gidilecek bacak sıradaki duraktır; duraklar geçilince son bacak. Geçilen durakların bacağı
            // panelden silinmez ve mesafeler güncellenmez (14.12 22:39 kaydı): ilk duraktan sonra Martı'nın km'sine güvenilmez.
            val leg = MartiScreen.dropLeg(legs, MartiScreen.stopButtonNo(t)) ?: return
            if (job.stopsDone > 0) { legMin = null; legKm = null }
            else { legMin = leg.min; legKm = MartiScreen.preferPrecise(legKm, leg.km) }
            Nav.setAddresses(null, leg.address)
        } else {
            legMin = legs[0].min; legKm = MartiScreen.preferPrecise(legKm, legs[0].km)
            Nav.setAddresses(legs[0].address, legs.lastOrNull()?.takeIf { legs.size > 1 }?.address)
        }
    }

    /**
     * Çok duraklı iş: panelde Bitir yerine "N. Adresteyim" durur. Durak onayını sürücü verir (perdedeki "N. durak"
     * düğmesi ya da Martı'dan); onaylanınca sıradaki bacağın yol tarifi alınır.
     * (14.12 22:39 kaydı: 1. durak onaylandıktan sonra rota alınmadı, son 5 dk navigasyonsuz gidildi.)
     */
    private fun trackStops(t: List<String>) {
        val n = MartiScreen.stopButtonNo(t)
        val cur = job.stop
        if (n != null && n != cur) {
            job.stop = n
            if (cur in 1 until n) onStopPassed(cur)
            else {
                Recorder.log(this, "YOLCULUK", "Çok duraklı iş: sıradaki $n. durak")
                speaker?.say("Çok duraklı iş. Önce $n. durağa gidiyoruz.")
            }
            scheduleCover()
        } else if (n == null && cur > 0 && MartiScreen.hasFinishButton(t)) {
            job.stop = 0
            onStopPassed(cur)
            scheduleCover()
        }
    }

    private fun onStopPassed(n: Int) {
        job.stopsDone++
        legMin = null; legKm = null
        job.routeRetry = 0
        routeOwner.newLeg()
        val last = job.stop == 0
        Recorder.log(this, "YOLCULUK", "$n. durak onaylandı · sıradaki: " + if (last) "son varış" else "${job.stop}. durak")
        speaker?.say("$n. durak tamam. " + if (last) "Son varışa gidiyoruz." else "Sıradaki ${job.stop}. durak.")
        if (!Features.MARTI_AUTOMATION || !prefs.autoRoute) return
        // Panel yeni bacağa geçsin diye kısa bir an beklenir
        h.postDelayed({ if (phase == Tracker.Phase.DROPOFF) enqueue(JobQueue.Kind.ROUTE, "durak sonrası", front = true) }, 800)
    }

    private fun startJob(v: Verdict?, why: String) {
        if (lightHidden) endLight("yeni iş")
        missStreak = MissStreak.RESET   // 16.12 kaydı: kabulde ardışık kabul edilmeyen teklif sayacı sıfırlanır
        Tracker.onJobAccepted(this, v)
        coverIdleOk = true
        bubble?.collapse()
        bubble?.unshield()
        // Çoklu duraklı işin teklif km'si eksik: km oranı öğrenilirken bu iş sayılmaz
        if (v != null && v === offerVerdict && offerMultiStop) Tracker.jobPut("multiStop", true)
        lastVerdict = null
        cancelAt = 0L
        requestGoneAt = 0L
        tripPassenger = null
        passengerName = null
        payMethod = null
        tripFare = v?.offer?.passengerTl
        legMin = null; legKm = null
        arrived = false; arriveStarted = false; codeWanted = false
        statusNote = ""
        Nav.reset()
        noAutoCall = false
        codeFullAt = 0L; adoptMapsUntil = 0L
        job = JobState(); queue.clear(); rerouteSeenAt = 0L
        // 16.12 kaydı ("Uzak Eşleşme Bonusu"lu iş, 03:21): Martı panelinde alış mesafesi / adresi okunamadı. Teklifin
        // alış mesafesi ve adresi iş durumuna yazılır; panel okununca onunki geçerlidir (Nav.setAddresses boşu yazmaz).
        job.offerPickupKm = v?.offer?.pickupKm
        if (v != null && v === offerVerdict) job.offerPickupAddr = lastOfferLegs.firstOrNull()?.address.orEmpty()
        if (job.offerPickupAddr.isNotBlank()) Nav.setAddresses(job.offerPickupAddr, null)
        restoredJob = false; flowSig = ""; chatBadge = 0; codeBtnSeenAt = 0L; badgeLineCounted = false
        routeOwner.newLeg(); arriveIgnoredAt = 0L
        cancelConfirmedAt = 0L; pumpBlockedAt = 0L; pumpBlockLogged = false
        unpeekNav()
        h.removeCallbacks(jobTick); h.postDelayed(jobTick, 1000)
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
        passengerCallActive = false
        job.waitFrom = 0L
        routeOwner.newLeg()
        job.assistantRouteAt = 0L   // 16.12 kaydı: alış rotası bitti; varış rotasını asistan açarsa yeniden işaretlenir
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
        try { Supervisor.onJobFinished(this) } catch (_: Throwable) {}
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
        startAfterAccept(prevPassenger, fromQueue = true)
        if (queuedMsgPending) {
            queuedMsgPending = false; queuedMsgLast = ""
            h.postDelayed({ if (phase != Tracker.Phase.NONE) requestChatRead() }, 1500)
        }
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
        if (lightHidden) endLight("iş iptal oldu")
        lastFinishAt = System.currentTimeMillis()
        Tracker.onJobEnded(this, true)
        try { Supervisor.onJobFinished(this) } catch (_: Throwable) {}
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
        // 16.12 kaydı: asistanın bu iş için açtığı rota iptalde Haritalar'da açık kalıyordu. Sahiplik bilgisi iş
        // sıfırlanmadan önce alınır (rota sürücüdeyse ya da navigasyon sonradan kapatıldıysa sürücünün rotası sayılır).
        val routeAt = job.assistantRouteAt
        val driverOwns = routeOwner.manual || routeOwner.closedAfter(routeAt)
        resetTrip()
        // 16.12 kaydı: perdedeki yazışma listesi iptalde kalıyor, sonraki işte eski yolcunun satırı bir an görünüyordu
        chatLog.clear()
        val next = startQueued(prevPassenger)
        showIdle()
        if (routeAt > 0L) h.postDelayed({ cancelCleanup(driverOwns, next) }, CancelCleanup.DELAY_MS)
    }

    /**
     * 16.12 kaydı: iş iptal olunca asistanın bu iş için açtığı Haritalar rotası kapatılır (tek sefer), sonra Martı öne
     * alınır. Sürücünün kendi rotasına, görüşmeye, sıradaki işe ve hızlı temizliğe / uykuya dokunulmaz ([CancelCleanup]).
     */
    private fun cancelCleanup(driverOwns: Boolean, nextJob: Boolean) {
        val why = CancelCleanup.skip(
            assistantRoute = true, driverOwns = driverOwns, inCall = inCall() || passengerCallActive,
            nextJob = nextJob || queuedSet || phase != Tracker.Phase.NONE,
            sleeping = prefs.sleeping, cleaning = cleaning, offer = offerOnScreen(),
        ) ?: if (runner.busy) "'${runner.current}' sürüyor" else null
        if (why != null) { routeLog("İptal sonrası Haritalar temizlenmedi: $why"); return }
        routeLog("İptal sonrası: asistanın açtığı rota Haritalar'da kapatılıyor")
        // Yeni iş / görüşme / uyku araya girerse kalan adımlar atlanır
        // 16.12 kaydı: teklif / otomatik kabul adımların arasında gelirse de Haritalar teklifin üstüne açılmaz
        fun gone() = phase != Tracker.Phase.NONE || queuedSet || inCall() || prefs.sleeping || cleaning || offerOnScreen()
        runner.start(Flow(FLOW_CLEAN_MAPS, 1, skippable(listOf(
            Step("Haritalar'ı aç",
                act = { if (topPackage() != MAPS) launch(MAPS, "Haritalar") },
                done = { held("c.mapsTop", topPackage() == MAPS && mapsTexts().isNotEmpty(), 500) },
                doneMs = 6000, tries = 2, optional = true),
            Step("Eski rotayı kapat",
                act = { if (!mapsClean()) closeMapsLayer() },
                done = { held("c.clean", mapsClean(), 700) },
                doneMs = 900, tries = 6, optional = true,
                onSkip = { routeLog("İptal sonrası rota kapatılamadı") }),
            Step("Eski rota kapandı", quick = true, act = {
                if (mapsClean()) { mapsDirty = false; routeLog("Haritalar temiz (ekrandan doğrulandı)") }
            }),
            Step("Martı öne",
                act = { if (!martiTop()) bringMarti() },
                done = { martiTop() }, doneMs = 3000, tries = 2, optional = true),
        )) { gone() }, onDone = { scheduleCover() }))
    }

    /** Teklif ekranda ya da otomatik kabul sayıyor (geçilen / 1 dk'dan bayat teklif sayılmaz; [cleanPlanNow] ile aynı ölçü). */
    private fun offerOnScreen(): Boolean = pendingAccept != null || bubble?.isExpanded == true ||
        (offerVisible && skippedKey != lastOfferKey && System.currentTimeMillis() - lastOfferAt < 60_000)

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
        statusNote = ""
        cover?.closeCode()
        Nav.reset()
        callAttempts = 0; passengerCallActive = false; noAutoCall = false
        codeFullAt = 0L; adoptMapsUntil = 0L
        job = JobState(); queue.clear(); prevPassengerKey = null
        restoredJob = false; flowSig = ""; chatBadge = 0; codeBtnSeenAt = 0L; badgeLineCounted = false
        routeOwner.newLeg()
        unpeekNav()
        h.removeCallbacks(jobTick); rerouteSeenAt = 0L
        scheduleCover()
    }

    // ------------------------------------------------------------------ akışlar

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
    private fun dismissBonus(root: AccessibilityNodeInfo) {
        lastDismissAt = System.currentTimeMillis()
        val ok = clickByText(root, "Tamam", exact = true)
        tidyLog("Bonus bilgi penceresi " + if (ok) "kapatıldı (Tamam)" else "kapatılamadı")
    }

    private var unknownKey = ""
    private val unknownTried = HashSet<String>()

    private fun leaveSubScreens(force: Boolean = false) {
        val root = martiRoot() ?: return
        val t = textsOf(root)
        when {
            MartiScreen.isTripSheet(t) || MartiScreen.isCodeScreen(t) -> {}
            MartiScreen.isRerouteDialog(t) -> dismissReroute(root, t)
            MartiScreen.isPrefsDialog(t) -> clickByText(root, "Tamam", exact = true)
            MartiScreen.isBonusNotice(t) && phase != Tracker.Phase.NONE -> dismissBonus(root)
            MartiScreen.isFinishConfirm(t) -> clickByText(root, "Hayır", exact = true)
            MartiScreen.isFinished(t) -> closeFinished(root)
            MartiScreen.isChat(t) || MartiScreen.isPlanner(t) -> {
                if (martiTop()) { ourClickAt = System.currentTimeMillis(); performGlobalAction(GLOBAL_ACTION_BACK) }
            }
            // Sol menü: yalnız iş sürerken kapatılır (iş yokken sürücü kendi açmıştır)
            MartiScreen.isMenu(t) -> if (phase != Tracker.Phase.NONE && martiTop()) closeMenu(root)
            // Dokunulmayacak ekranlar: iptal (sürücü seçiyor), teklif, selfie/kamera, açılış, boş ana ekran
            phase == Tracker.Phase.NONE || !martiTop() || MartiScreen.isCancelReasons(t) || MartiScreen.isCancelConfirm(t) ||
                OfferParser.isOfferScreen(t) || isSelfieish(t) || MartiScreen.isCarPhotoRequest(t) ||
                MartiScreen.isSplash(t) || MartiScreen.isIdle(t) || MartiScreen.isFinished(t) -> {}
            else -> {
                // Aynı pencere kapanmadıysa bir önceki düğme işlememiştir: sıradaki denenir
                // (15.12 00:25 kaydı: "Kapat"a beş kez basıldı, pencere kapanmadı; "Tamam" hiç denenmedi)
                val key = t.firstOrNull().orEmpty()
                if (key != unknownKey) { unknownKey = key; unknownTried.clear() }
                val all = listOf("Vazgeç", "Kapat", "Tamam", "Anladım")
                if (unknownTried.size >= all.size) unknownTried.clear()
                val label = all.filter { it !in unknownTried }.firstOrNull { clickByText(root, it, exact = true) }
                if (label != null) unknownTried += label else unknownTried.clear()
                if (label != null) tidyLog("Tanınmayan Martı penceresi kapatıldı ($label): ${t.take(3).joinToString(" / ").replace("\n", " ").take(100)}")
                else if (force) {
                    tidyLog("Tanınmayan Martı ekranında Geri'ye basıldı: ${t.take(3).joinToString(" / ").replace("\n", " ").take(100)}")
                    ourClickAt = System.currentTimeMillis(); performGlobalAction(GLOBAL_ACTION_BACK)
                }
            }
        }
    }

    /**
     * Akış adımı tutmadı ([FlowRunner.unblock]). 15.12 21:21 ("Yol tarifi açılmadı": araya Martı'nın "Yolculuk
     * Tercihleri" sayfası girmişti) ve 21:26 ("Yolcuyu ara butonu bulunamadı": "rota değişti" penceresi önünü
     * kapatıyordu) kayıtları. Martı öndeyse ve önü kapatan bir pencere varsa kapatılır (tanınanlar bilinen yoluyla,
     * tanınmayanlar Kapat/Tamam/Anladım/Vazgeç/Geri ile; tanınmayan ekran Supervisor'a da bildirilir). Bir şey
     * kapatıldıysa ya da adım baştan denenmeye değerse ([Step.retryFrom]) adım bir kez daha denenir.
     */
    private fun unblockStep(f: Flow, s: Step, why: String): Boolean {
        if (!martiTop()) return s.retryFrom != null
        val root = martiRoot() ?: return s.retryFrom != null
        val t = textsOf(root)
        if (OfferParser.isOfferScreen(t)) return false   // teklif ekranına dokunulmaz
        var cleared = false
        when {
            MartiScreen.isKnownBlocker(t) -> {
                leaveSubScreens(force = true)
                cleared = true
                tidyLog("'${s.name}' tutmadı ($why): önü kapatan Martı penceresi kapatıldı: ${t.take(2).joinToString(" / ").replace("\n", " ").take(80)}")
            }
            MartiScreen.isUnknownBlocker(t) -> {
                val label = MartiScreen.CLOSE_LABELS.firstOrNull { clickByText(root, it, exact = true) }
                if (label != null) { ourClickAt = System.currentTimeMillis(); cleared = true }
                else { ourClickAt = System.currentTimeMillis(); cleared = performGlobalAction(GLOBAL_ACTION_BACK) }
                tidyLog("'${s.name}' tutmadı ($why): tanınmayan Martı ekranı " +
                    (if (label != null) "'$label' ile" else "Geri ile") + " kapatılmaya çalışıldı: " +
                    t.take(3).joinToString(" / ").replace("\n", " ").take(100))
                val pkg = topPackage() ?: prefs.martiPackage
                try {
                    Supervisor.onUnknownScreen(this, pkg, t, "${f.name}: ${s.name}") { lbl ->
                        martiRoot()?.let { r -> clickByText(r, lbl, exact = true).also { ok -> if (ok) ourClickAt = System.currentTimeMillis() } } == true
                    }
                } catch (_: Throwable) {}
            }
        }
        return cleared || s.retryFrom != null
    }

    private var menuCloseTry = 0
    private var menuCloseAt = 0L

    /**
     * Martı'nın sol menüsünü kapatır. Geri tuşu işlemediği için menünün dışındaki karartılmış şeride dokunulur;
     * sonraki denemede menü sola kaydırılır. Dokunuş için perde kısa süre çekilir (tapAt), baloncuğa denk getirilmez.
     */
    private fun closeMenu(root: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        if (now - menuCloseAt < 1200) return          // önceki dokunuş daha sonuçlanmadı
        if (!martiSettled(root)) return               // pencere kayarken yerler yanlış okunur
        if (now - menuCloseAt > 60_000) menuCloseTry = 0
        val win = Rect(); root.getBoundsInScreen(win)
        val head = findNodeWhere(root) { it.contains("Profilini Görüntüle", true) }
        val panel = Rect(); head?.parent?.getBoundsInScreen(panel)
        // Menü panelinin sağ kenarı; okunamazsa pencerenin %80'i (14.12 kaydı: 783 / 978)
        val edge = if (head != null && panel.right > win.left + win.width() / 2 && panel.right < win.right - 40) panel.right
            else win.left + (win.width() * 0.8f).toInt()
        menuCloseAt = now
        val a = menuCloseTry++
        if (a % 2 == 0) {
            val x = (edge + win.right) / 2
            val bub = bubble?.rect()
            val y = listOf(0.55f, 0.8f, 0.3f).map { win.top + (win.height() * it).toInt() }
                .firstOrNull { bub == null || !bub.contains(x, it) } ?: (win.top + win.height() / 2)
            tidyLog("Martı menüsü kapatılıyor: dışına dokunuluyor")
            tapAt(Rect(x - 1, y - 1, x + 1, y + 1), "menünün dışı")
        } else {
            val y = win.top + win.height() * 0.6f
            val path = Path().apply { moveTo(edge - 60f, y); lineTo(win.left + 20f, y) }
            tidyLog("Martı menüsü kapatılıyor: sola kaydırılıyor")
            hideCoverFor(1500)
            ourClickAt = now
            h.postDelayed({ dispatchGesture(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 250)).build(), null, null) }, 200)
        }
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
                // Klavye açıksa ilk Geri yalnız onu kapatır: 2,5 sn beklemeden ikinci Geri (kayıtlarda her mesajda "Adım tekrar")
                val kb = keyboardUp()
                performGlobalAction(GLOBAL_ACTION_BACK)
                if (kb) h.postDelayed({
                    if (martiTop() && MartiScreen.isChat(mt()) && !keyboardUp()) {
                        ourClickAt = System.currentTimeMillis()
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                }, 600)
            }
        },
        done = { !martiTop() || !MartiScreen.isChat(mt()) }, doneMs = 2500, tries = 3, optional = true)
    }

    private fun keyboardUp(): Boolean = try {
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    } catch (_: Exception) { false }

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
                        // 16.12 kaydı (02:02:36): Samsung'da GERİ görüşme ekranından sonra çeviricinin arama ayrıntısına,
                        // sonra tuş takımına düşüyordu (3 GERİ, her biri 2 sn). Çeviricinin kendi sayfasında GERİ yerine
                        // Martı doğrudan öne alınır; bekleme 2000 → 800 ms.
                        if (AutoCall.dialerHome(top)) {
                            tidyLog("Telefon uygulaması arkada bırakıldı, Martı öne alınıyor ($why)")
                            phoneTries++
                            bringMarti()
                        } else {
                            if (phoneTries++ == 0) tidyLog("Telefon ekranı kapatıldı ($why)")
                            ourClickAt = System.currentTimeMillis()
                            performGlobalAction(GLOBAL_ACTION_BACK)
                        }
                    }
                },
                done = { inCall() || !isCallScreen(topPackage()) }, doneMs = 800, tries = 3, optional = true),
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
                    // 16.12 kaydı: iptal sebebi seçilirken Haritalar öne alınıyordu (sürücü perdede sebep seçiyor)
                    if (cancelPicking()) { /* iptal sebebi seçiliyor: ekrana dokunma */ }
                    else if (inCall()) { /* görüşme sürüyor: ekrana dokunma */ }
                    // v0.9.11: perde açıkken dinlenme hâli Martı + perde. Haritalar öne alınmaz (14.12 kaydı: rota
                    // açılınca perdeye dönülüyor, mesaj/aramadan sonra Haritalar öne geliyor, perde gidip geliyordu).
                    // Android Auto'da harita zaten araç ekranında; telefonda haritaya perdeden "Harita" ile geçilir.
                    else if (restOnCover()) {
                        val userOnMaps = top == MAPS && System.currentTimeMillis() - userMapsAt < 3 * 60_000
                        // Alışa giderken Haritalar önde kalır: yaklaşma mesafesi yalnız oradan okunabiliyor
                        // (kayıtların hepsinde: Haritalar arkadayken ekranı okunamıyor, bildiriminde mesafe yok)
                        if (restOnMaps()) { if (top != MAPS) { tidyLog("Haritalar öne alındı ($why)"); launch(MAPS, "Haritalar") } }
                        else if (phase != Tracker.Phase.NONE && !martiTop() && !userOnMaps) bringMarti()
                    }
                    else if (maps && navActive()) {
                        if (top != MAPS) { tidyLog("Haritalar öne alındı ($why)"); launch(MAPS, "Haritalar") }
                    } else if (phase != Tracker.Phase.NONE && !martiTop() && top != MAPS) bringMarti()
                }, optional = true),
        )
    }

    /**
     * Bekçi: akış yokken Martı'da bir alt ekran (sohbet, kod ekranı, planlayıcı) 10 sn'den uzun açık kalırsa kapatır.
     * Sen Martı'yı elle kullanıyorsan (son 60 sn'de dokunduysan) dokunmaz. Perdenin açık ya da kapalı olması sayılmaz.
     */
    private var strayAt = 0L
    private fun tidyWatch(now: Long) {
        val quiet = !runner.busy && phase != Tracker.Phase.NONE && martiTop() && !inCall() && !martiNeedsUser &&
            now - martiTouchAt > 60_000 && now - userChatAt > 60_000 && now - lastChatReadAt > 10_000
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

    // ================================================================== v0.9.14: iş sırası, rota, yolcuyla iletişim
    // Sıfırdan yazıldı. Düzen (sürücünün tarif ettiği sıra):
    //   kabul → Martı'nın Yol Tarifi'nden rota (eskisi kapatılır, yenisi doğrulanır) → navigasyon başlar →
    //   yolcuya mesaj → cevap yoksa arama → yine cevap yoksa SÜRÜCÜYE SORULUR (iş kendiliğinden iptal edilmez) →
    //   Haritalar'ın kalan mesafesine göre yaklaşınca mesaj → cevap yoksa arama → kod → varış rotası.
    // Bütün işler tek sırada ([JobQueue]) durur; biri öbürünü silmez.

    /** Bu işe ait durum; iş başlarken ve kapanırken sıfırlanır. */
    private class JobState {
        /** Alış navigasyonu doğrulandı: Haritalar'ın kalan mesafesi bu andan sonra bu işe aittir. */
        var navAt = 0L
        /** Yolcuya yazıldı, cevap bekleniyor (0 = beklenmiyor) ve hangi mesaj için. */
        var waitFrom = 0L
        var waitWhy = ""
        /** Yaklaşma adımları sıraya kondu / yaklaşma mesajı gitti. */
        var nearDone = false
        var nearMsgSent = false
        /** Yaklaşıldı, otomatik Adresteyim kalan mesafenin [AutoCall.ARRIVE_M] altına inmesini bekliyor; son geçerli okuma. */
        var arriveWait = false
        var arriveReadAt = 0L
        /**
         * Haritalar önizlemede kaldı (ya da rota açılamadı): Başla'ya sürücü basar. Navigasyon başlayınca iş kaldığı
         * yerden sürer, alışta yolcuya o zaman haber verilir. Başlamazsa yolcuya mesaj gitmez.
         */
        var awaitNav: AwaitNav? = null
        /** Kabul mesajı / araması sıraya kondu (navigasyon başlayınca, işte bir kez). */
        var contacted = false
        /** Rota Martı'yla uyuşmadı: perdede uyarı. */
        var routeWarn = ""
        var routeRetry = 0
        var callStartAt = 0L
        /** Çok duraklı iş: sıradaki durağın numarası (0 = durak yok / hepsi geçildi) ve geçilen durak sayısı. */
        var stop = 0
        var stopsDone = 0
        /** 16.12 kaydı: kabul edilen teklifin alış mesafesi ve alış adresi (Martı paneli okunamazsa yedek). */
        var offerPickupKm: Double? = null
        var offerPickupAddr = ""
        /**
         * 16.12 kaydı: asistan bu bacak için Haritalar'da rota açtı (Yol Tarifi'ne asistan bastı ya da Martı'nın açtığı
         * varış rotasını benimsedi). İş iptal olunca yalnız o zaman Haritalar temizlenir (sürücünün kendi rotası kapatılmaz).
         */
        var assistantRouteAt = 0L
    }
    private class AwaitNav(
        val drop: Boolean, val previewKm: Double?, val martiKm: Double?, val hedef: String, val since: Long,
        /** Önizleme görülmedi: eski bir navigasyonla karışmasın diye Haritalar'ın "başlatılıyor" bildirimi de aranır. */
        val needNotif: Boolean,
    )
    private var job = JobState()
    // Görüşme takibi: arama bitince, öncesinde hazırlanan cevaplar gönderilmez (14.12 20:27 kaydı)
    private var callOn = false
    private var callBeganAt = 0L
    private var lastCallEndAt = 0L
    /** Son görüşme konuşma sayılacak kadar sürdü mü ([TALK_MS]). Kısa çalıp kapanan arama cevapları düşürmez. */
    private var lastCallTalked = false
    private var mapsPullAt = 0L
    /** Önizlemeyi sürücü görsün diye perde kaldırıldı: navigasyon başlayınca, beklenmeyince ya da iş kapanınca geri gelir. */
    private var peekedForNav = false

    private fun unpeekNav() {
        if (!peekedForNav) return
        peekedForNav = false
        peekUntil = 0L
        scheduleCover()
    }

    /** Navigasyon beklenmeye başlanırken Haritalar'da süren bir navigasyon var mıydı (varsa yenisi bildirimle ayırt edilir). */
    private fun navRecently() = System.currentTimeMillis() - mapsNavSeenAt < 120_000
    private val queue = JobQueue()
    private var pumpBlockedAt = 0L
    private var pumpBlockLogged = false
    /** Martı'da iptal onayına ne zaman basıldı. */
    private var cancelConfirmedAt = 0L
    /** Haritalar'da açık bir rota olabilir (navigasyon, önizleme, varış ekranı): yeni rota istenmeden önce kapatılır. */
    private var mapsDirty = true
    /** Son doğrulanan rotanın hedefi ve hangi işin hangi bacağına ait olduğu. */
    private var lastHedef = ""
    private var lastHedefKey = ""
    /** Sıradaki iş başladı: panel bu yolcuyu göstermeyi bırakana kadar Yol Tarifi'ne basılmaz. */
    private var prevPassengerKey: String? = null
    private val heldSince = HashMap<String, Long>()
    private val jobTick = object : Runnable {
        override fun run() {
            if (phase == Tracker.Phase.NONE) return
            onJobTick()
            h.postDelayed(this, 1000)
        }
    }

    private fun sayStatus(s: String) { statusNote = s; scheduleCover() }
    private fun routeLog(s: String) = Recorder.log(this, "ROTA", s)
    private fun queueLog(s: String) = Recorder.log(this, "SIRA", s)

    /** [cond] en az [ms] süredir kesintisiz doğru mu? (Ekran oturmadan karar verilmesin, düğmeye basılmasın.) */
    private fun held(key: String, cond: Boolean, ms: Long): Boolean {
        val now = System.currentTimeMillis()
        if (!cond) { heldSince.remove(key); return false }
        return now - heldSince.getOrPut(key) { now } >= ms
    }

    private fun flowOf(k: JobQueue.Kind) = when (k) {
        JobQueue.Kind.ROUTE -> FLOW_ROUTE
        JobQueue.Kind.MSG -> FLOW_MSG
        JobQueue.Kind.CALL -> FLOW_CALL
        JobQueue.Kind.ARRIVE -> FLOW_ARRIVE
        JobQueue.Kind.CHAT_READ -> FLOW_CHAT
    }

    /** Sıraya iş ekler. Aynısı sıradaysa eklenmez. */
    private fun enqueue(
        kind: JobQueue.Kind, why: String, text: String = "", chip: String? = null,
        front: Boolean = false, byDriver: Boolean = false,
    ): Boolean {
        if (phase == Tracker.Phase.NONE) return false
        val t = JobQueue.Task(kind, text, chip, why, byDriver, System.currentTimeMillis())
        // Sürücünün perdeden istediği iş bekletilmez: süren sıra işi yarıda kesilir (silinmez, başa geri konur),
        // sürücünün işi onun da önüne geçer.
        val run = queue.running
        if (byDriver && front && run != null && !run.same(t) && runner.current == flowOf(run.kind)) runner.stop("yerine sürücünün istediği iş: $t")
        val ok = queue.add(t, front)
        queueLog(if (ok) "Eklendi: $t · bekleyen ${queue.size}" + (queue.running?.let { " · çalışan: $it" } ?: "")
            else "Zaten sırada: $t")
        h.post { pump() }
        return ok
    }

    /** Sıradaki iş hâlâ gerekli mi? (Yolcu yazdıysa aranmaz, kod girildiyse aranmaz / yazılmaz…) */
    private fun wanted(t: JobQueue.Task): Boolean {
        if (phase == Tracker.Phase.NONE) return false
        val now = System.currentTimeMillis()
        return when (t.kind) {
            // Rota sürücüdeyken ("Rota sende") yalnız sürücünün kendi istediği rota / Adresteyim / arama yapılır
            JobQueue.Kind.ROUTE -> t.byDriver || !routeOwner.manual
            // Sürücü sohbette kendi yazışırken sohbet açılıp kapatılmaz (mesajlar zaten önünde)
            JobQueue.Kind.CHAT_READ -> !driverChatting(now)
            JobQueue.Kind.ARRIVE -> phase == Tracker.Phase.PICKUP && !arrived && (t.byDriver || !routeOwner.manual)
            JobQueue.Kind.MSG -> when (t.why) {
                // Sürücü yolcuya kendi yazdıysa otomatik mesaj gitmez
                "kabul" -> phase == Tracker.Phase.PICKUP && !arrived && !job.nearDone && userChatAt <= jobFlowAt && !routeOwner.manual
                "yaklaşma" -> phase == Tracker.Phase.PICKUP && codeSubmittedAt < t.createdAt && now - userChatAt > 3 * 60_000 &&
                    !routeOwner.manual
                "adres" -> phase == Tracker.Phase.PICKUP && codeSubmittedAt < t.createdAt && now - userChatAt > 3 * 60_000
                // Sürücü sohbette kendi yazışıyorsa hazırlanan otomatik cevap gönderilmez
                "cevap" -> !driverChatting(now)
                else -> true
            }
            // Kayıtlar: 13.12 15:58, 20:54, 22:08, 22:25 ve 14.12 02:22'de yolcu yazdığı halde arandı;
            // 14.12 01:52'de kod girildikten sonra arandı.
            JobQueue.Kind.CALL -> t.byDriver || (phase == Tracker.Phase.PICKUP && !noAutoCall && !routeOwner.manual &&
                codeSubmittedAt < t.createdAt && BadgeCandidate.callBlockAt(lastPassengerMsgAt, badgeCandidateAt) < t.createdAt)
        }
    }

    /** Boştaysak sıradaki işi başlatır. */
    private fun pump() {
        if (phase == Tracker.Phase.NONE) { queue.clear(); return }
        if (cleaning) return
        // İptal onaylandı: Martı işi kapatana kadar (birkaç sn) yeni iş başlatılmaz
        // (15.12 01:02 ve 01:04 kayıtları: iptal biter bitmez yarım kalan rota yeniden başladı, Haritalar öne geldi)
        if (System.currentTimeMillis() - cancelConfirmedAt < 20_000) return
        val first = queue.pending().firstOrNull()
        val block = when {
            runner.busy -> "'${runner.current}' akışı sürüyor"
            queue.running != null -> "${queue.running} bitmedi"
            // Görüşme sürerken yalnız sürücünün kendi istediği iş başlar
            inCall() && first?.byDriver != true -> "telefon görüşmede görünüyor"
            else -> null
        }
        if (block != null) {
            // Sıradaki iş neden başlamadı (14.12 23:23 kaydı: rota 7 sn bekledi, sebebi kayıtta yoktu)
            if (first != null) {
                val now = System.currentTimeMillis()
                if (pumpBlockedAt == 0L) pumpBlockedAt = now
                else if (now - pumpBlockedAt > 3000 && !pumpBlockLogged) { pumpBlockLogged = true; queueLog("Bekliyor: $first · $block") }
            }
            return
        }
        pumpBlockedAt = 0L; pumpBlockLogged = false
        val t = queue.take({ wanted(it) }) { queueLog("Düştü (artık gerekmiyor): $it") } ?: return
        queueLog("Başlıyor: $t · bekleyen ${queue.size}")
        val f = when (t.kind) {
            JobQueue.Kind.ROUTE -> routeFlow(t)
            JobQueue.Kind.MSG -> messageFlow(t)
            JobQueue.Kind.CALL -> callFlow(t)
            JobQueue.Kind.ARRIVE -> arriveFlow(t)
            JobQueue.Kind.CHAT_READ -> chatReadFlow()
        }
        if (!runner.start(f)) queue.finished(interrupted = true)
        scheduleCover()
    }

    /** Sıradan başlatılan akış bitti ya da araya başka iş girdi. */
    private fun onQueueFlowEnd(name: String, ok: Boolean, why: String) {
        val t = queue.running ?: return
        if (name != flowOf(t.kind)) return
        // Araya acil iş girdi (kod, bitir, iptal…): yarım kalan iş silinmez. Gönderilemeyen mesaj da yeniden denenir.
        val interrupted = !ok && !t.done && phase != Tracker.Phase.NONE && (why.startsWith("yerine") || t.kind == JobQueue.Kind.MSG)
        val back = queue.finished(interrupted)
        queueLog((if (ok) "Bitti: $t" else "Olmadı: $t · $why") + if (back) " · sıranın başına geri kondu" else "")
        // Mesaj üç denemede de gönderilemedi: yolcu habersiz kalmasın, cevap beklemeden aranır
        // (14.12 19:27 kaydı: sohbet açılamadı, ne mesaj gitti ne arama yapıldı).
        if (!ok && !back && !t.done && t.kind == JobQueue.Kind.MSG && (t.why == "kabul" || t.why == "yaklaşma" || t.why == "adres") &&
            phase == Tracker.Phase.PICKUP && !noAutoCall) {
            Recorder.log(this, "YOLCULUK", "${t.why} mesajı gönderilemedi, yolcu aranacak")
            enqueue(JobQueue.Kind.CALL, "${t.why} mesajı gönderilemedi")
        }
    }

    /** İş sürerken saniyede bir: cevap bekleme süresi, yaklaşma, sıradaki iş. */
    private fun onJobTick() {
        val now = System.currentTimeMillis()
        trackDriverChat(now)
        // Martı'yı sürücü kendi öne aldı mı (asistan az önce öne almadıysa): Haritalar hemen geri çekilmez
        val mTop = martiTop()
        if (mTop && !martiWasTop && now - martiLaunchAt > 4000) martiByUserAt = now
        martiWasTop = mTop
        // Adresteyim gönderildi (elle ya da perdeden): bekleyen otomatik adım kalmadı, "Rota sende" biter
        if (phase == Tracker.Phase.PICKUP && arrived && routeOwner.reached()) {
            Recorder.log(this, "YOLCULUK", "Rota sende bitti: adrese varıldı")
            scheduleCover()
        }
        if (phase == Tracker.Phase.PICKUP) {
            if (job.waitFrom > 0L) {
                if (lastPassengerMsgAt > job.waitFrom || codeSubmittedAt > job.waitFrom) job.waitFrom = 0L
                // 16.12 kaydı: rozet adayı sohbet okunana kadar bekletir (yolcu yazmış olabilir: aranmaz, bekleme de düşmez)
                else if (badgeCandidateAt > 0L) Unit
                else if (now - job.waitFrom >= replyWaitMs()) {
                    val why = job.waitWhy
                    job.waitFrom = 0L
                    Recorder.log(this, "YOLCULUK", "Yolcu $why mesajına ${replyWaitMs() / 1000} sn içinde yazmadı" +
                        if (noAutoCall) " · otomatik arama bu işte kapalı" else ", aranacak")
                    if (!noAutoCall) enqueue(JobQueue.Kind.CALL, "$why mesajına cevap yok")
                }
            }
            checkNear(now)
            checkCodePickup(now)
            keepMapsFront(now)
        }
        checkAwaitNav(now)
        trackCall(now)
        pump()
        saveFlowIfChanged()
    }

    /**
     * Görüşme başladı / bitti. Konuşma sayılacak kadar süren ([TALK_MS]) görüşmeden önce hazırlanmış cevaplar ve okuma
     * işleri düşer; o sırada yazılmakta olan cevap da yarıda bırakılır. Kısa çalıp kapanan aramada hiçbir şey düşmez.
     */
    private fun trackCall(now: Long) {
        val calling = inCall()
        if (calling && !callOn) { callOn = true; callBeganAt = now }
        else if (!calling && callOn) {
            callOn = false
            lastCallEndAt = now
            lastCallTalked = now - callBeganAt >= TALK_MS
            if (lastCallTalked) {
                val stale = queue.pending().filter {
                    (it.kind == JobQueue.Kind.MSG && it.why == "cevap") || (it.kind == JobQueue.Kind.CHAT_READ && it.createdAt < callBeganAt)
                }
                if (stale.isNotEmpty()) {
                    queue.remove { it in stale }
                    queueLog("Görüşme bitti (${(now - callBeganAt) / 1000} sn): öncesinde hazırlananlar düştü: " + stale.joinToString(", "))
                }
                val run = queue.running
                if (run != null && run.kind == JobQueue.Kind.MSG && run.why == "cevap" && !run.done && runner.current == FLOW_MSG) {
                    run.done = true   // yeniden sıraya konmasın
                    runner.stop("görüşme bitti: cevap bayat")
                }
            }
            scheduleCover()
        }
    }

    /**
     * Rota sürücüye geçebilir mi ("Rota sende")? Yalnız iş sürerken, bu bacakta bekleyen otomatik adım varken ve asistan
     * rotayla kendi uğraşmıyorken: asistanın kendi kapattığı / açtığı rota sürücünün işi sayılmaz.
     */
    private fun canHandOver(now: Long): Boolean {
        if (!Features.MARTI_AUTOMATION || runner.isRunning(FLOW_ROUTE) || queue.has(JobQueue.Kind.ROUTE)) return false
        return when (phase) {
            // Adresteyim'den sonra (ve kod girilirken Martı varış rotasını kendi açarken) bekleyen adım yoktur
            Tracker.Phase.PICKUP -> !arrived && !arriveStarted && !job.nearDone && now - maxOf(codeFullAt, codeSubmittedAt) > 120_000
            Tracker.Phase.DROPOFF -> now - pickedUpAt > 20_000
            Tracker.Phase.NONE -> false
        }
    }

    /** Rota sürücüye geçti / asistana geri döndü: kayda bir kez yazılır, sürücüye bir kez söylenir. */
    private fun onRouteOwner(c: RouteOwner.Change, now: Long) {
        when (c) {
            RouteOwner.Change.NONE -> return
            RouteOwner.Change.ENTER -> {
                Recorder.log(this, "YOLCULUK", "Rota sende: navigasyonu sen yönetiyorsun, otomatik adımlar beklemede · ${routeOwner.why}")
                val say = if (phase == Tracker.Phase.PICKUP) "Rota sende. Varınca Adresteyim'e sen bas." else "Rota sende."
                speaker?.say(say)
                CarNotify.post(this, CarNotify.ID_JOB, say, important = true)
                // Bekleyen otomatik adımlar düşer; sürücünün perdeden istedikleri ve yolcuya cevaplar kalır
                val auto = queue.pending().filter {
                    !it.byDriver && (it.kind == JobQueue.Kind.ARRIVE || it.kind == JobQueue.Kind.CALL || it.kind == JobQueue.Kind.ROUTE ||
                        (it.kind == JobQueue.Kind.MSG && (it.why == "kabul" || it.why == "yaklaşma")))
                }
                if (auto.isNotEmpty()) {
                    queue.remove { it in auto }
                    queueLog("Rota sende: bekleyen otomatik işler düştü: " + auto.joinToString(", "))
                }
                job.waitFrom = 0L
                // Önizlemede Başla beklenmez. Sürücü Haritalar'ı kullanıyor: perde kendiliğinden geri getirilmez
                job.awaitNav = null; heldSince.remove("p.await"); peekedForNav = false
                sayStatus("")
            }
            RouteOwner.Change.LEAVE -> {
                Recorder.log(this, "YOLCULUK", "Rota yeniden asistanda: ${routeOwner.why}")
                speaker?.say("Rota yeniden asistanda.")
                mapsDirty = true
                // Navigasyon bu bacakta hiç doğrulanmadıysa şimdi doğrulanır (alışta yolcuya haber o zaman gider)
                val drop = phase == Tracker.Phase.DROPOFF
                val confirmed = if (drop) navStartedAt > pickedUpAt else job.navAt > 0L
                if (!confirmed && job.awaitNav == null) job.awaitNav = AwaitNav(drop, null, legKm, "", now, needNotif = false)
                scheduleCover()
            }
        }
    }

    /**
     * Alışa giderken Haritalar önde durmalı (kalan mesafe yalnız oradan okunuyor). Sürücü Martı'ya kendi geçip işini
     * bitirdiyse (sohbete yazdı, perdeyi geri getirdi) ve Martı önde kaldıysa Haritalar yeniden öne alınır.
     */
    private fun keepMapsFront(now: Long) {
        // 16.12 kaydı: Adresteyim mesafeyi bekliyorken de Haritalar önde durmalı (mesafe yalnız oradan okunuyor)
        if (!Features.MARTI_AUTOMATION || !restOnMaps() || !restOnCover() || (job.nearDone && !job.arriveWait)) return
        // İptal ediliyor (sebep listesi ya da Martı'nın iptal ekranı): Haritalar öne çekilmez (15.12 18:01 kaydı:
        // perdeden İşi iptal et'e basıldı, yarım saniye sonra Haritalar Martı'nın önüne alındı, iptal elle bitirildi)
        if (cancelPicking() || now - cancelScreenAt < 60_000) return
        // Rota sürücüdeyse hangi ekranın önde duracağına o karar verir
        if (routeOwner.manual) return
        if (runner.busy || queue.running != null || queue.size > 0 || inCall() || martiNeedsUser) return
        if (now < peekUntil || now - martiTouchAt < 20_000 || now - userChatAt < 20_000 || now - mapsPullAt < 30_000) return
        // Martı'yı sürücü kendi öne aldıysa (baloncuk, uygulama geçişi) 20 sn elinden alınmaz. 15.12 03:06:25: baloncuğa
        // basıp Martı'yı öne aldı, 1 sn sonra Haritalar geri çekildi (baloncuk Martı'ya "dokunuş" sayılmıyordu).
        if (now - martiByUserAt < 20_000 || driverChatting(now)) return
        if (!martiTop() || !MartiScreen.isTripSheet(mt())) return
        mapsPullAt = now
        tidyLog("Haritalar öne alındı (Martı öndeyken kalan mesafe okunamıyor)")
        launch(MAPS, "Haritalar")
    }

    /** Önizlemede bırakılan rotada sürücü Başla'ya bastı mı? Bastıysa navigasyon bu işin sayılır. */
    private fun checkAwaitNav(now: Long) {
        val a = job.awaitNav ?: return
        if (routeOwner.manual) return
        // Yolcu alındı / iş kapandı / adrese varıldı: artık beklenmez
        if (phase == Tracker.Phase.NONE || a.drop != (phase == Tracker.Phase.DROPOFF) || (!a.drop && (arrived || arriveStarted))) {
            job.awaitNav = null; heldSince.remove("p.await"); unpeekNav(); return
        }
        if (runner.isRunning(FLOW_ROUTE)) return
        // Önizleme için perde çekildiyse sonsuza kadar çekili kalmaz: Adresteyim ve Kod düğmeleri perdede
        if (peekedForNav && now - a.since > 90_000) {
            routeLog("Başla'ya 90 sn'de basılmadı: perde geri geliyor (navigasyon başlarsa yine devam edilir)")
            unpeekNav()
        }
        val notif = mapsNavStartNotifAt > a.since
        val v = if (topPackage() == MAPS) mapsView() else null
        val seen = v != null && v.kind == MapsScreen.Kind.NAV && v.km != null && (!a.needNotif || notif)
        // Araç ekranından başlatıldıysa telefonda Haritalar önde olmayabilir: bildirim yeter
        val byNotif = notif && now - mapsNavStartNotifAt > 6000 && v?.kind != MapsScreen.Kind.PREVIEW
        if (!held("p.await", seen, 1500) && !byNotif) return
        heldSince.remove("p.await")
        val nav = v?.takeIf { it.kind == MapsScreen.Kind.NAV }
        // Görülen navigasyon bu rotanın mı: önizlemedeki (yoksa Martı'nın yazdığı) mesafeyle karşılaştırılır
        val ref = a.previewKm ?: a.martiKm?.takeIf { a.drop || !legFromQueue }
        if (ref != null && nav?.km != null) {
            val r = RouteCheck.check(ref, nav.km, "", "", false)
            if (!r.ok) {
                if (a.previewKm != null) return   // önizlemenin altında kalan eski navigasyon: beklemeye devam
                job.awaitNav = null
                unpeekNav()
                job.routeWarn = r.why
                routeLog("UYUŞMADI (sürücünün başlattığı navigasyon): ${r.why}")
                sayStatus("Rota uyuşmuyor: ${r.why}")
                speaker?.say("Dikkat. Rota Martı'yla uyuşmuyor. ${r.why}. Kontrol et.")
                return
            }
        }
        routeLog("Başla'ya sürücü bastı, navigasyon sürüyor")
        navConfirmed(a.drop, nav, a.hedef)
        if (!restOnMaps() && restOnCover() && topPackage() == MAPS) { routeLog("Martı'ya dönülüyor"); bringMarti() }
        scheduleCover()
    }

    /** Navigasyonun sürdüğü görüldü: bu işin rotasıdır. Alışta yolcuya şimdi haber verilir (mesaj ya da arama). */
    private fun navConfirmed(drop: Boolean, v: MapsScreen.View?, hedef: String) {
        val now = System.currentTimeMillis()
        if (v != null) Nav.onMapsNav(v, now)
        if (hedef.isNotBlank()) { lastHedef = hedef; lastHedefKey = hedefKey(drop) }
        routeOwner.assistantRoute(now, hedef, if (drop) Nav.dropAddr else Nav.pickupAddr)
        mapsDirty = true
        navStartedAt = now - 2500
        lastMapsNavAt = now
        job.routeRetry = 0
        job.awaitNav = null
        unpeekNav()
        if (!drop) job.navAt = now
        routeLog("Navigasyon başladı (doğrulandı)" + (v?.etaMin?.let { " · $it dk" } ?: "") + (v?.km?.let { " · ${fmtKm(it)} km" } ?: ""))
        sayStatus("")
        if (drop) speaker?.say(when {
            job.stop > 0 -> "${job.stop}. durağa gidiyoruz." + (v?.etaMin?.let { " $it dakika." } ?: "")
            job.stopsDone > 0 -> "Son varışa gidiyoruz." + (v?.etaMin?.let { " $it dakika." } ?: "")
            else -> "Yolculuk başladı." + ((v?.etaMin ?: legMin)?.let { " Varış $it dakika." } ?: "")
        })
        else {
            (legMin ?: v?.etaMin)?.let { speaker?.say("${passengerName?.let { n -> "$n, " } ?: ""}yolcu $it dakika uzakta.") }
            contactAfterNav(v)
        }
    }

    /** Rotanın ait olduğu bacak: iş / alış-varış / geçilen durak sayısı. Bacak değişince önceki hedef "eski adres" sayılır. */
    private fun hedefKey(drop: Boolean) = "${activeJobId()}/$drop/${job.stopsDone}"

    /** Kabuldeki haber (ayara göre mesaj ya da arama): yalnız navigasyon başlayınca, işte bir kez. */
    private fun contactAfterNav(v: MapsScreen.View? = null) {
        if (job.contacted || phase != Tracker.Phase.PICKUP || arrived || job.nearDone) return
        job.contacted = true
        // 15.12 20:10 kaydı: yolcu 300 m ötedeyken kabul mesajı + yaklaşma mesajı + Adresteyim 13 sn içinde art arda gitti.
        // Yolcu zaten yakındaysa kabul mesajı atlanır, tek yaklaşma akışı çalışır.
        val now = System.currentTimeMillis()
        val eta = legMin?.takeIf { !legFromQueue && now - jobFlowAt < 3 * 60_000 } ?: v?.etaMin
        if (Features.MARTI_AUTOMATION && !routeOwner.manual && AutoCall.nearAtStart(v?.km, eta, prefs.arriveMeters)) {
            nearReached("Başlangıçta yolcu zaten yakın (" + (v?.km?.let { "${(it * 1000).roundToInt()} m" } ?: "?") +
                (eta?.let { " · $it dk" } ?: "") + ", eşik ${prefs.arriveMeters.roundToInt()} m): kabul mesajı yerine yaklaşma akışı",
                v?.km?.let { it * 1000 })
            return
        }
        when (prefs.acceptMode) {
            Prefs.ACCEPT_MSG -> enqueue(JobQueue.Kind.MSG, "kabul", chip = "Yoldayım, geliyorum.")
            Prefs.ACCEPT_CALL -> enqueue(JobQueue.Kind.CALL, "kabul")
        }
    }

    private fun replyWaitMs() = (prefs.arriveReplyWaitSec * 1000).toLong().coerceIn(15_000L, 300_000L)

    /**
     * Yaklaşma yalnız Haritalar'ın "Kalan mesafe"sinden anlaşılır; telefonun GPS'i ve adresten bulunan nokta kullanılmaz.
     * (Kayıtlar: 13.12 20:04'te GPS "88 m" dedi, yolcu 470 m ötedeydi; 13.12 19:04'te "140 m" dedi, Haritalar 1,2 km
     * gösteriyordu; 14.12 15:47'de adresten bulunan nokta 3,4 km uzaktaydı.)
     * Mesafe bu işin doğrulanmış navigasyonundan ve son 20 sn içinde okunmuş olmalı.
     */
    private fun checkNear(now: Long) {
        if (job.nearDone) { checkArrive(now); return }
        if (arrived || arriveStarted || job.navAt == 0L || !Features.MARTI_AUTOMATION) return
        // Rota sürücüdeyken Haritalar'ın mesafesi başka bir hedefe ait olabilir
        if (routeOwner.manual) return
        val km = Nav.freshKm(job.navAt + 3000, now, 20_000) ?: return
        if (km * 1000 > prefs.arriveMeters) return
        nearReached("Haritalar'a göre yolcuya ${(km * 1000).roundToInt()} m kaldı (eşik ${prefs.arriveMeters.roundToInt()} m)", km * 1000)
    }

    /**
     * 16.12 kaydı (01:44:03 ve 02:01:31): Adresteyim yaklaşma mesajıyla birlikte 350 m / 500 m uzaktan basıldı. Yaklaşmadan
     * sonra Adresteyim, Haritalar'ın taze kalan mesafesi [AutoCall.ARRIVE_M] altına inince sıraya girer; mesafe uzun süre
     * okunamazsa beklemeden girer (bkz. [AutoCall.arriveDue]). Sürücü perdeden her zaman kendi basabilir.
     */
    private fun checkArrive(now: Long) {
        if (!job.arriveWait) return
        if (arrived || arriveStarted || phase != Tracker.Phase.PICKUP) { job.arriveWait = false; return }
        if (!Features.MARTI_AUTOMATION || routeOwner.manual) return
        val m = (if (job.navAt > 0L) Nav.freshKm(job.navAt + 3000, now, 20_000) else null)?.takeIf { it > 0.0 }?.let { it * 1000 }
        // Görüşme ekranı öndeyken Haritalar okunamaz: sürücü telefondayken "okunamıyor" sayacı işlemez
        if (m != null || inCall()) job.arriveReadAt = now
        val why = AutoCall.arriveDue(m, job.arriveReadAt, now) ?: return
        arriveNow(why)
    }

    /** Bekleyen otomatik Adresteyim sıraya girer (işte bir kez). */
    private fun arriveNow(why: String) {
        if (!job.arriveWait) return
        job.arriveWait = false
        if (arrived || arriveStarted || !prefs.autoArrive || routeOwner.manual) return
        Recorder.log(this, "YOLCULUK", "Adresteyim sıraya giriyor: $why")
        enqueue(JobQueue.Kind.ARRIVE, "yaklaşma")
    }

    /** Yolcuya yaklaşıldı (işte bir kez): mesaj → Adresteyim → cevap gelmezse arama. */
    /** [meters]: Haritalar'dan okunan gerçek kalan mesafe (okunamadıysa null), yaklaşma mesajına yazılır. */
    private fun nearReached(why: String, meters: Double? = null) {
        if (job.nearDone || arrived || arriveStarted || !Features.MARTI_AUTOMATION || routeOwner.manual) return
        job.nearDone = true
        Recorder.log(this, "YOLCULUK", why)
        // Yaklaşma ayrı bir aşamadır: kabulde kapatılan arama buradaki aramayı engellemez. Ama sürücü bu alışta yolcuyla
        // az önce telefonda konuştuysa konu konuşulmuştur, yeniden aranmaz (bkz. [AutoCall.keepOffAtNear]).
        val now = System.currentTimeMillis()
        val talkedAt = if (callOn && now - callBeganAt >= TALK_MS) now else if (lastCallTalked) lastCallEndAt else 0L
        if (AutoCall.keepOffAtNear(talkedAt, jobFlowAt, now)) {
            noAutoCall = true
            Recorder.log(this, "ARAMA", "Yolcuyla az önce telefonda konuştun: yaklaşınca otomatik arama yapılmayacak")
        } else noAutoCall = false
        job.waitFrom = 0L
        queue.remove { it.kind == JobQueue.Kind.CALL && !it.byDriver || (it.kind == JobQueue.Kind.MSG && it.why == "kabul") }
        // Sıra: mesaj → Adresteyim → cevap gelmezse arama (bkz. [messageFlow], [onJobTick]). Kod kartını sürücü açar.
        nearContact(auto = true, meters = meters)
        if (!prefs.autoArrive) return
        // 16.12 kaydı: Adresteyim yaklaşma mesajıyla birlikte sıraya girmez. Mesafe biliniyor ve hâlâ uzaksa bekler
        // (bkz. [checkArrive]); mesafe okunamadan yaklaşıldıysa (varış ekranı, yalnız süre) eskisi gibi hemen girer.
        if (meters != null && meters > AutoCall.ARRIVE_M) {
            job.arriveWait = true; job.arriveReadAt = now
            Recorder.log(this, "YOLCULUK", "Adresteyim bekliyor: yolcuya ${AutoCall.ARRIVE_M.toInt()} m kalınca basılacak (şimdi ${meters.roundToInt()} m)")
        } else enqueue(JobQueue.Kind.ARRIVE, "yaklaşma")
    }

    /** Yaklaşınca (ya da sürücü Adresteyim'e basınca) yolcuya mesaj; cevap gelmezse aranır. */
    private fun nearContact(auto: Boolean, meters: Double? = null) {
        if (job.nearMsgSent || prefs.acceptMode == Prefs.ACCEPT_NONE) return
        // 16.12 kaydı: 150 m kala "yaklaşık 350 metre kaldı" yazıldı (eşik yazılıyordu); gerçek mesafe yazılır (bkz. [AutoCall.nearText])
        enqueue(JobQueue.Kind.MSG, if (auto) "yaklaşma" else "adres",
            text = if (auto) AutoCall.nearText(meters) else "Adrese geldim, sizi bekliyorum.", chip = "Adrese geldim.")
    }

    /** İş kabul edildi (ya da sıradaki iş başladı): önce rota, sonra ayara göre mesaj ya da arama. */
    private fun startAfterAccept(prevPassenger: String?, fromQueue: Boolean = false) {
        jobFlowAt = System.currentTimeMillis()
        legFromQueue = fromQueue
        prevPassengerKey = prevPassenger
        if (!Features.MARTI_AUTOMATION) return
        // v0.9.26: yolcuya haber (mesaj / arama) navigasyon başlayınca verilir, bkz. [navConfirmed]. Başla'ya sürücü basar;
        // navigasyon başlamazsa mesaj gitmez.
        if (prefs.autoRoute) enqueue(JobQueue.Kind.ROUTE, "kabul")
        else job.awaitNav = AwaitNav(false, null, null, "", jobFlowAt, needNotif = navRecently())
    }

    /**
     * Kod girildi ve Martı varış rotasını Haritalar'da kendisi açtı: Martı'nın Bitir'li paneli hiç görünmeden yolcu alınmış
     * sayılır. (14.12 19:34 kaydı: sürücü kodu elle girdi, Haritalar hemen öne geldi, asistan alış aşamasında kaldı ve
     * önizlemedeki Başla'ya basmadı.)
     */
    private fun checkCodePickup(now: Long) {
        val codeAt = maxOf(codeFullAt, codeSubmittedAt)
        if (codeAt <= jobFlowAt || now - codeAt > 120_000 || runner.isRunning(FLOW_CODE)) { heldSince.remove("p.code"); return }
        val v = if (topPackage() == MAPS) mapsView() else null
        val fresh = v != null && (v.kind == MapsScreen.Kind.PREVIEW ||
            (v.kind == MapsScreen.Kind.NAV && (mapsNavStartNotifAt > codeAt || (v.km ?: 0.0) > 0.6)))
        if (!held("p.code", fresh, 1200)) return
        heldSince.remove("p.code")
        Recorder.log(this, "YOLCULUK", "Kod girildi, Martı varış rotasını Haritalar'da açtı (Bitir paneli görülmeden)")
        adoptMapsUntil = now + 20_000
        onPickedUp(martiRoot(), prefs.martiPackage)
    }

    /** Yolcu alındı: alışa ait bekleyen işler düşer, varış rotası sıranın başına girer. */
    private fun startDropRoute() {
        queue.remove { it.kind != JobQueue.Kind.CHAT_READ && !(it.kind == JobQueue.Kind.MSG && it.why == "cevap") }
        prevPassengerKey = null
        enqueue(JobQueue.Kind.ROUTE, "varış", front = true)
    }

    private fun markNoAutoCall(why: String) {
        if (noAutoCall) return
        noAutoCall = true
        Recorder.log(this, "ARAMA", (if (job.nearDone) "Bu işte otomatik arama kapandı" else "Yaklaşana kadar otomatik arama kapandı") + ": $why")
    }

    // ------------------------------------------------------------------ Martı penceresi: yolcu konumu değiştirdi

    /** Martı'nın "Yeniden Rota Al · Tekrar navigasyon al!" penceresi: Tamam ile kapatılır, yol tarifi yeniden alınır. */
    private fun dismissReroute(root: AccessibilityNodeInfo, t: List<String>) {
        val now = System.currentTimeMillis()
        if (now - lastDismissAt < 1200) return
        lastDismissAt = now
        val ok = clickByText(root, "Tamam", exact = true) || clickByText(root, "Kapat", exact = true)
        Recorder.log(this, "YOLCULUK", "Martı: rota değişti penceresi " + if (ok) "kapatıldı" else "kapatılamadı")
        wantReroute()
    }

    private var rerouteSeenAt = 0L

    /** Yolcu konumu değiştirdi (14.12 02:59 kaydı: rota yeniden alınmadı, yolcu "yanlış yola mı girdin" yazdı). */
    private fun wantReroute() {
        val now = System.currentTimeMillis()
        if (phase == Tracker.Phase.NONE || now - rerouteSeenAt < 60_000) return
        rerouteSeenAt = now
        if (routeOwner.manual) {
            Recorder.log(this, "YOLCULUK", "Yolcu konumu değiştirdi · rota sende, yol tarifi kendiliğinden yeniden alınmadı")
            speaker?.say("Yolcu konumu değiştirdi. Rota sende.")
            return
        }
        Recorder.log(this, "YOLCULUK", "Yolcu konumu değiştirdi, yol tarifi yeniden alınacak")
        speaker?.say("Yolcu konumu değiştirdi. Rota yenileniyor.")
        if (!Features.MARTI_AUTOMATION || !prefs.autoRoute) return
        if (phase == Tracker.Phase.PICKUP) { job.navAt = 0L; job.nearDone = arrived; job.arriveWait = false }
        lastHedefKey = ""
        enqueue(JobQueue.Kind.ROUTE, "konum değişti", front = true)
    }

    // ------------------------------------------------------------------ rota: yalnız Martı'nın Yol Tarifi düğmesinden

    private fun mapsTexts(): List<String> = textsOf(rootOf(MAPS))
    private fun mapsView() = MapsScreen.parse(mapsTexts())

    /** Haritalar üstte ve rota ile ilgili hiçbir şey açık değil. */
    private fun mapsClean(): Boolean {
        if (topPackage() != MAPS) return false
        val t = mapsTexts()
        return t.isNotEmpty() && !MapsScreen.parse(t).routeUi
    }

    /** Haritalar'da açık olan bir katmanı kapatır: önce navigasyon, sonra önizleme / varış ekranı. */
    private fun closeMapsLayer() {
        val root = rootOf(MAPS) ?: return
        val t = textsOf(root)
        val v = MapsScreen.parse(t)
        val label = when {
            t.any { it.equals("Navigasyonu kapat", true) } -> "Navigasyonu kapat"
            v.routeUi && t.any { it.equals("Kapat", true) } -> "Kapat"
            else -> null
        }
        ourClickAt = System.currentTimeMillis()
        routeOwner.assistantActs(ourClickAt)
        if (label != null) {
            val ok = clickByText(root, label, exact = true)
            routeLog("Haritalar: '$label' ${if (ok) "basıldı" else "basılamadı"}")
        } else if (v.routeUi && topPackage() == MAPS) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            routeLog("Haritalar: Geri'ye basıldı")
        }
    }

    private fun martiRouteButton(): AccessibilityNodeInfo? = martiRoot()?.let { findNode(it, "Yol Tarifi", exact = true) }

    private fun clickTarget(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        var d = 0
        while (cur != null && !cur.isClickable && d < 6) { cur = cur.parent; d++ }
        return cur
    }

    private fun routeButtonEnabled(): Boolean = martiRouteButton()?.let { clickTarget(it)?.isEnabled } == true

    /**
     * Panel bu işin yolcusunu gösteriyor mu? Sıradaki işte eski yolcunun paneli bir süre ekranda kalır; o sırada
     * Yol Tarifi'ne basılırsa Martı eski işin konumunu gönderir.
     */
    private fun sheetOk(): Boolean {
        val t = mt()
        if (!MartiScreen.isTripSheet(t)) return false
        val p = MartiScreen.passengerKey(t)
        if (prevPassengerKey != null && phase == Tracker.Phase.PICKUP && System.currentTimeMillis() - jobFlowAt < 30_000 &&
            (p == null || stalePassenger(p))) return false
        val want = tripPassenger ?: return true
        return p == null || p == want
    }

    /** [p] bir önceki işin yolcusu mu (sıradaki iş başladıktan sonraki ilk 30 sn içinde). */
    private fun stalePassenger(p: String) = p == prevPassengerKey && System.currentTimeMillis() - jobFlowAt < 30_000

    /** Haritalar üstte ve Başla düğmesi basılabilir durumda. */
    private fun startButtonReady(): Boolean {
        if (topPackage() != MAPS) return false
        val root = rootOf(MAPS) ?: return false
        val n = findNode(root, "Başla", exact = true) ?: findNode(root, "Başlat", exact = true) ?: return false
        val c = clickTarget(n) ?: return false
        return c.isEnabled && c.isVisibleToUser
    }

    /** Dinlenme hâli: vardiya sürerken akış bitince altta Martı kalır (alışa giderken Haritalar, bkz. [tidySteps]). */
    private fun restOnCover() = KeepAwakeService.running

    /** Alışa gidiliyor ve navigasyon doğrulandı: Haritalar önde kalır ki kalan mesafe okunabilsin. */
    private fun restOnMaps(): Boolean {
        val atPickup = phase == Tracker.Phase.PICKUP && (arrived || arriveStarted)
        // Rota sürücüdeyken de alışa giderken dinlenme hâli Haritalar'dır: cevap yazıldıktan sonra sürücü haritasına döner
        return (job.awaitNav?.needNotif == false && !atPickup) ||
            (phase == Tracker.Phase.PICKUP && !arrived && !arriveStarted && (job.navAt > 0L || routeOwner.manual))
    }

    /**
     * Yol tarifi. Her adım ekranda gördüğüyle ilerler:
     *  1) Haritalar'da açık rota varsa kapatılır, kapandığı görülür.
     *     (13.12 20:54, 14.12 03:22, 14.12 15:47: eski işin rotası yeni işinki sanıldı.)
     *  2) Martı'da bu işin yolcusunun paneli görülür, Yol Tarifi'ne basılır. Rota başka hiçbir yoldan alınmaz.
     *  3) Haritalar'ın açtığı rota okunur: önizleme ya da doğrudan navigasyon (Android Auto).
     *  4) Mesafe Martı'nın yazdığıyla, hedef önceki rotanın hedefiyle karşılaştırılır. Tutmazsa Başla'ya basılmaz;
     *     rota kapatılıp bir kez yeniden alınır, yine tutmazsa sürücüye söylenir.
     *  5) Önizlemeyse Başla'ya basılır, navigasyonun sürdüğü görülür.
     */
    private fun routeFlow(task: JobQueue.Task): Flow {
        var stop = false
        var again = false
        var leave = false
        var pressedAt = 0L
        var martiKm: Double? = null
        var drop = phase == Tracker.Phase.DROPOFF
        var view = MapsScreen.View(MapsScreen.Kind.NONE)
        var peeked = false
        var needClose = false
        /** 16.12 kaydı: [martiKm] panelden değil, kabul edilen tekliften geldi. */
        var kmFromOffer = false
        fun martiKmLabel() = if (kmFromOffer) "Martı (teklif)" else "Martı"
        /** Kod girilince Martı'nın Haritalar'da kendi açtığı varış rotası: kapatılıp yeniden istenmez, doğrulanıp başlatılır. */
        var adopt = false
        fun st(
            name: String, ready: () -> Boolean = { true }, act: () -> Unit = {}, done: () -> Boolean = { true },
            readyMs: Long = 10_000, doneMs: Long = 4_000, tries: Int = 2, quick: Boolean = false, onMiss: () -> Unit = {},
            retryFrom: String? = null,
        ) = Step(name, ready = { stop || ready() }, act = { if (!stop) act() }, done = { stop || done() },
            readyMs = readyMs, doneMs = doneMs, tries = tries, optional = true, quick = quick, retryFrom = retryFrom,
            onSkip = { why -> if (!stop) { routeLog("$name olmadı ($why)"); onMiss() } })
        fun giveUp(status: String, say: String) {
            stop = true
            sayStatus(status)
            speaker?.say(say)
        }
        /** Rota Martı'yla uyuşmadı: ilkinde kapatılıp yeniden alınır, ikincisinde sürücüye bırakılır. */
        fun mismatch(why: String, navRunning: Boolean) {
            stop = true
            if (job.routeRetry < 1) {
                job.routeRetry++
                again = true
                routeLog("UYUŞMADI: $why · rota kapatılıp yeniden alınacak")
                sayStatus("Rota uyuşmadı, yeniden alınıyor")
            } else {
                job.routeWarn = why
                routeLog("UYUŞMADI (2. kez): $why · sürücüye bırakıldı")
                // Yanlış hedefe giden navigasyon açık bırakılmaz
                if (navRunning) closeMapsLayer()
                sayStatus("Rota uyuşmuyor: $why")
                speaker?.say("Dikkat. Rota Martı'yla uyuşmuyor. $why. Navigasyonu başlatmadım, kontrol et.")
                peek()   // sürücü Haritalar'ı görsün
            }
        }
        val steps = listOf(
            st("Rota hazırlığı", quick = true, act = {
                heldSince.clear()
                job.routeWarn = ""
                routeOwner.assistantActs(System.currentTimeMillis())
                adopt = System.currentTimeMillis() < adoptMapsUntil && topPackage() == MAPS &&
                    mapsView().kind.let { it == MapsScreen.Kind.PREVIEW || it == MapsScreen.Kind.NAV }
                adoptMapsUntil = 0L
                needClose = mapsDirty && !adopt
                Car.refresh(this)
                if (adopt) {
                    drop = true
                    pressedAt = System.currentTimeMillis()
                    job.assistantRouteAt = pressedAt   // 16.12 kaydı: Martı'nın bu iş için açtığı rota benimsendi
                    routeLog("Varış rotasını Martı Haritalar'da kendi açtı (${task.why}): kapatılmadan kullanılıyor · Android Auto: ${Car.label()}")
                } else routeLog("Martı'dan yol tarifi alınıyor (${task.why}) · Haritalar'da eski rota: " +
                    (if (needClose) "olabilir, önce kapatılacak" else "yok") + " · Android Auto: ${Car.label()}")
                sayStatus("Yol tarifi alınıyor")
            }),
            st("Haritalar'ı aç",
                act = { if (needClose && topPackage() != MAPS) launch(MAPS, "Haritalar") },
                done = { !needClose || held("r.mapsTop", topPackage() == MAPS && mapsTexts().isNotEmpty(), 500) },
                doneMs = 6000, tries = 2),
            st("Eski rotayı kapat",
                act = { if (needClose && !mapsClean()) closeMapsLayer() },
                done = { !needClose || held("r.clean", mapsClean(), 700) },
                // 16.12 kaydı: her deneme 1,8 sn bekliyordu ("Adım tekrar: Eski rotayı kapat" ×2 = 3,6 sn boşa); 900 ms yeter
                doneMs = 900, tries = 6,
                onMiss = { routeLog("Eski rota kapatılamadı: yeni rota mesafe ve hedefle ayrıca doğrulanacak") }),
            st("Eski rota kapandı", quick = true, act = {
                if (needClose && mapsClean()) { mapsDirty = false; routeLog("Haritalar temiz (ekrandan doğrulandı)") }
            }),
            st("Yolculuk paneli",
                act = { if (!adopt) { if (!martiTop()) bringMarti() else leaveSubScreens() } },
                done = { adopt || held("r.sheet", martiTop() && sheetOk(), 700) },
                doneMs = 4000, tries = 5,
                onMiss = { giveUp("Yol tarifi alınamadı: Martı paneli yok", "Martı panelini bulamadım, yol tarifini alamadım.") }),
            st("Yol Tarifi'ne bas",
                ready = { adopt || (martiTop() && sheetOk() && routeButtonEnabled()) },
                act = {
                    if (adopt) return@st
                    val t = mt()
                    drop = phase == Tracker.Phase.DROPOFF || MartiScreen.hasOnboardButton(t)
                    MartiScreen.passengerKey(t)?.let { tripPassenger = it }
                    MartiScreen.passengerName(t)?.let { passengerName = it }
                    readLegs(t)
                    // 16.12 kaydı: panelde alış mesafesi yoksa kabul edilen teklifinki yedek ("Martı (teklif): X km")
                    martiKm = RouteCheck.martiKm(legKm, job.offerPickupKm, drop)
                    kmFromOffer = legKm == null && martiKm != null
                    if (!drop && Nav.pickupAddr.isBlank() && job.offerPickupAddr.isNotBlank()) Nav.setAddresses(job.offerPickupAddr, null)
                    val ok = martiRouteButton()?.let { clickNode(it) } == true
                    val again2 = pressedAt > 0
                    pressedAt = System.currentTimeMillis()
                    routeOwner.assistantActs(pressedAt)
                    // 16.12 kaydı: bu bacağın rotasını asistan açtı (iptalde yalnız bu durumda Haritalar temizlenir)
                    if (ok) job.assistantRouteAt = pressedAt
                    mapsDirty = true
                    routeLog("Martı'da Yol Tarifi'ne ${if (again2) "yeniden " else ""}${if (ok) "basıldı" else "basılamadı"} " +
                        "(${if (!drop) "alış" else if (job.stop > 0) "${job.stop}. durak" else "varış"}) · ${martiKmLabel()}: ${martiKm?.let { fmtKm(it) } ?: "?"} km · " +
                        MartiScreen.shortAddress(if (drop) Nav.dropAddr else Nav.pickupAddr))
                },
                done = { adopt || topPackage() == MAPS || mapsNavStartNotifAt > pressedAt },
                readyMs = 15_000, doneMs = 5000, tries = 2,
                onMiss = {
                    if (pressedAt == 0L) giveUp("Yol tarifi alınamadı: düğme pasif", "Yol Tarifi düğmesine basamadım. Martı'dan sen aç.")
                }),
            st("Haritalar rotayı açsın",
                ready = {
                    val top = topPackage()
                    // Android Auto'da rota araç ekranında açılır, telefonda Haritalar öne gelmeyebilir: bir kez öne alınır
                    if (!peeked && top != MAPS && System.currentTimeMillis() - pressedAt > 6000) {
                        peeked = true
                        routeLog("Haritalar 6 sn'de öne gelmedi, öne alınıp bakılıyor")
                        launch(MAPS, "Haritalar")
                    }
                    val v = mapsView()
                    top == MAPS && when (v.kind) {
                        MapsScreen.Kind.PREVIEW -> startButtonReady() && (v.km != null || held("r.prevNoKm", true, 8000))
                        MapsScreen.Kind.NAV -> held("r.nav", v.km != null, 1500)
                        else -> { heldSince.remove("r.nav"); heldSince.remove("r.prevNoKm"); false }
                    }
                },
                act = {
                    view = mapsView()
                    routeLog("Haritalar rotayı gösterdi · basıştan ${(System.currentTimeMillis() - pressedAt) / 1000} sn sonra · " +
                        (if (view.kind == MapsScreen.Kind.PREVIEW) "önizleme" else "navigasyon doğrudan başladı") +
                        " · hedef: ${view.hedef.ifBlank { "?" }} · ${view.km?.let { fmtKm(it) } ?: "?"} km")
                },
                readyMs = 45_000,
                // 15.12 21:21 kaydı: Haritalar rotayı açmadı; bir kez Martı paneline dönülüp Yol Tarifi'ne yeniden basılır
                retryFrom = "Yolculuk paneli",
                onMiss = {
                    val t = mapsTexts()
                    routeLog("Yol tarifi açılmadı · üstteki uygulama: ${topPackage() ?: "?"} · Haritalar: " +
                        (if (t.isEmpty()) "ekranda yok" else t.take(4).joinToString(" / ").take(80)))
                    rootOf(MAPS)?.let { Recorder.tree(this, it, MAPS, "rota_acilmadi") }
                    giveUp("Yol tarifi açılmadı: Martı'dan sen aç", "Yol tarifi açılmadı. Martı'dan sen aç.")
                }),
            st("Rotayı doğrula", quick = true, act = {
                val now = System.currentTimeMillis()
                val key = hedefKey(drop)
                val fresh = now - (if (drop) pickedUpAt else jobFlowAt) < 120_000
                // Sıradaki işin alış mesafesi teklif anındandır: mesafeyle karşılaştırılmaz, yalnız hedef (önceki adres değil mi) bakılır
                val stale = !drop && legFromQueue
                if (stale && martiKm != null) routeLog("Sıradaki iş: Martı'nın ${fmtKm(martiKm!!)} km'si teklif anından, mesafe karşılaştırılmıyor")
                val r = RouteCheck.check(if (stale) null else martiKm, view.km, view.hedef, if (key != lastHedefKey) lastHedef else "", fresh,
                    if (drop) Nav.dropAddr else Nav.pickupAddr)
                if (r.ok) {
                    // 16.12 kaydı: Martı'nın mesafesi hiç yoksa karşılaştırma yapılmadı: "doğrulandı" yazılmaz (akış aynı)
                    if (!r.compared && martiKm == null)
                        routeLog("Rota karşılaştırılamadı (Martı'nın mesafesi yok) · Haritalar ${view.km?.let { fmtKm(it) } ?: "?"} km")
                    else
                        routeLog("Rota doğrulandı · Haritalar ${view.km?.let { fmtKm(it) } ?: "? (navigasyon başlayınca bakılacak)"} km · ${martiKmLabel()} ${martiKm?.let { fmtKm(it) } ?: "?"} km")
                    routeOwner.assistantRoute(now, view.hedef, if (drop) Nav.dropAddr else Nav.pickupAddr)
                } else mismatch(r.why, view.kind == MapsScreen.Kind.NAV)
            }),
            // v0.9.26: Başla'ya asistan basmaz. Önizleme açıldıysa sürücüye bırakılır (telefonda ya da araç ekranında basar);
            // navigasyon başladığında [checkAwaitNav] işi kaldığı yerden sürdürür.
            st("Başla'yı sürücü basar",
                ready = { val k = mapsView().kind; k == MapsScreen.Kind.NAV || k == MapsScreen.Kind.PREVIEW },
                act = {
                    if (mapsView().kind == MapsScreen.Kind.PREVIEW) {
                        leave = true
                        job.awaitNav = AwaitNav(drop, view.km, martiKm, view.hedef, pressedAt, needNotif = false)
                        routeLog("Önizleme açık: Başla'ya sürücü basacak" + if (drop) "" else " · yolcuya haber navigasyon başlayınca")
                        sayStatus("Rota hazır: Başla'ya bas")
                        speaker?.say("Rota hazır. Başla'ya bas.")
                        // Araç bağlı değilse önizleme telefonda: perde çekilir ki Başla görünsün
                        if (Car.connected != true && cover?.isShown == true) { peekedForNav = true; peek() }
                    }
                },
                // Rota doğrudan navigasyon olarak açıldıysa sürdüğü önceki adımda 1,5 sn görüldü: yeniden beklenmez
                done = {
                    val navNow = mapsView().kind == MapsScreen.Kind.NAV
                    leave || (view.kind == MapsScreen.Kind.NAV && navNow) || held("r.navOn", navNow, 1500)
                },
                readyMs = 10_000, doneMs = 5000, tries = 1,
                onMiss = { giveUp("Navigasyon başlamadı: Başla'ya sen bas", "Navigasyon başlamadı. Haritalar'da Başla'ya sen bas.") }),
            st("Navigasyon başladı", quick = true, act = {
                if (!leave) {
                    val now = System.currentTimeMillis()
                    val v = mapsView()
                    // Önizlemede mesafe okunamadıysa navigasyonun kalan mesafesiyle doğrulanır
                    if (view.km == null && v.km != null && (drop || !legFromQueue)) {
                        val r = RouteCheck.check(martiKm, v.km, "", "", now - (if (drop) pickedUpAt else jobFlowAt) < 120_000)
                        if (!r.ok) { mismatch(r.why, true); return@st }
                    }
                    navConfirmed(drop, v, view.hedef)
                }
            }),
            // Alışa giderken Haritalar önde kalır (yaklaşma mesafesi oradan okunur); varışta ve adresteyken Martı'ya dönülür
            st("Dinlenme", quick = true, act = {
                if (!restOnMaps() && restOnCover() && topPackage() == MAPS) { routeLog("Martı'ya dönülüyor"); bringMarti() }
            }),
        )
        return Flow(FLOW_ROUTE, 3, steps, onDone = {
            if (again) h.post { mapsDirty = true; enqueue(JobQueue.Kind.ROUTE, "yeniden", front = true) }
            // Rota açılamadı / uyuşmadı: sürücü navigasyonu kendi başlatırsa yolcuya yine haber verilir
            else if (!drop && job.navAt == 0L && job.awaitNav == null && phase == Tracker.Phase.PICKUP)
                job.awaitNav = AwaitNav(false, null, martiKm, "", System.currentTimeMillis(), needNotif = navRecently())
            scheduleCover()
        })
    }

    // ------------------------------------------------------------------ sıradaki işlerin akışları

    /** [skip] doğruysa adımların hepsi atlanır (iş, başlamadan hemen önce gereksiz kaldı). */
    private fun skippable(steps: List<Step>, skip: () -> Boolean): List<Step> = steps.map { s ->
        Step(s.name, ready = { skip() || s.ready() }, act = { if (!skip()) s.act() }, done = { skip() || s.done() },
            readyMs = s.readyMs, doneMs = s.doneMs, tries = s.tries, optional = s.optional,
            settleMs = s.settleMs, onSkip = { why -> if (!skip()) s.onSkip(why) }, retryFrom = s.retryFrom)
    }

    private fun messageFlow(t: JobQueue.Task): Flow {
        val text: () -> String = { if (t.why == "kabul") acceptMessage() else t.text }
        return Flow(FLOW_MSG, 2, messageSteps(text, t.chip, onSent = {
            val now = System.currentTimeMillis()
            t.done = true
            when (t.why) {
                "kabul" -> {
                    kabulSentAt = now
                    // Yolcu bu işte zaten yazdıysa (kabul mesajından önce) "cevap yok" sayılıp aranmaz
                    // (15.12 17:43: yolcu "Kaç dk gözüküyor" yazmıştı, yine de "yazmadı, aranacak" denip arandı)
                    if (lastPassengerMsgAt > 0L) {
                        Recorder.log(this, "YOLCULUK", "Yolcu bu işte zaten yazdı: kabul mesajından sonra arama yapılmayacak")
                    } else {
                        job.waitFrom = now; job.waitWhy = "kabul"
                        Recorder.log(this, "YOLCULUK", "Kabul mesajına ${replyWaitMs() / 1000} sn cevap beklenecek, gelmezse aranacak")
                    }
                }
                "yaklaşma", "adres" -> {
                    job.nearMsgSent = true
                    // 16.12 kaydı: yolcu zaten yazmışken / otomatik arama kapalıyken de "cevap gelmezse aranacak" kuruluyordu
                    val no = AutoCall.nearWaitSkip(lastPassengerMsgAt, t.createdAt, noAutoCall)
                    if (no != null) {
                        job.waitFrom = 0L
                        Recorder.log(this, "YOLCULUK", "Yaklaşma mesajı gitti, cevap beklenmeyecek ($no): arama yapılmayacak")
                    } else {
                        job.waitFrom = now; job.waitWhy = "yaklaşma"
                        Recorder.log(this, "YOLCULUK", "Yaklaşma mesajına ${replyWaitMs() / 1000} sn cevap beklenecek, gelmezse aranacak")
                    }
                }
            }
        }) + tidySteps("mesaj"), onFail = { st -> Recorder.log(this, "SOHBET", "Mesaj akışı durdu: $st") })
    }

    private fun callFlow(t: JobQueue.Task): Flow {
        var skip = false
        val wait = Step("Önceki yolcu iniyor", ready = {
            // Önceki iş az önce bittiyse yolcu hâlâ araçta olabilir: araç hareket edene kadar (en geç 90 sn) aranmaz
            val since = System.currentTimeMillis() - lastEndedAt
            val loc = Tracker.lastLocation
            val moving = loc != null && loc.hasSpeed() && loc.speed > 2.5f && System.currentTimeMillis() - loc.time < 10_000
            t.byDriver || since > 90_000 || moving
        }, readyMs = 95_000, optional = true)
        val first = Step("Arama hazırlığı", act = {
            // Aramadan hemen önce bir kez daha: yolcu bu arada yazdıysa ya da kod girildiyse aranmaz
            skip = !wanted(t)
            if (skip) Recorder.log(this, "ARAMA", "Arama atlandı (${t.why}): artık gerekmiyor")
            else {
                callAttempts++
                t.done = true
                passengerCallActive = true
                job.callStartAt = System.currentTimeMillis()
                Recorder.log(this, "ARAMA", "Yolcu aranıyor · $callAttempts. deneme (${t.why})")
                scheduleCover()
            }
        })
        // 15.12 22:02 / 22:06 kaydı: akış Martı'yı açınca yolcunun mesajı okundu, 1 sn sonra yine "Yolcuyu ara"ya basıldı.
        // Basmadan hemen önce yeniden bakılır: akış başladıktan sonra yolcu yazdıysa arama yapılmaz.
        val beforePress: () -> Boolean = {
            // 16.12 kaydı: okunmamış rozet adayı da sayılır (yolcu yazmış olabilir: emin değilken aranmaz)
            if (!skip && AutoCall.skipAfterPassengerMsg(t.byDriver, BadgeCandidate.callBlockAt(lastPassengerMsgAt, badgeCandidateAt), t.createdAt)) {
                skip = true
                callAttempts = (callAttempts - 1).coerceAtLeast(0)
                passengerCallActive = false
                Recorder.log(this, "ARAMA", "Arama atlandı: yolcu yazdı (${t.why})")
                sayStatus("")
                scheduleCover()
            }
            skip
        }
        return Flow(FLOW_CALL, 3, listOf(wait, first) + skippable(callSteps(t.why, beforePress)) { skip }, onFail = { st ->
            passengerCallActive = false
            speaker?.say("Arama düğmesini bulamadım.")
            Recorder.log(this, "ASISTAN", "Arama akışı durdu: $st")
            sayStatus("")
        }, onDone = {
            passengerCallActive = false
            // v0.9.26: arama bitince sürücüye soru sorulmaz ("tekrar arayayım mı, iptal mi"). Konuşulduysa iş bellidir;
            // ulaşılamadıysa perdede Ara ve İptal düğmeleri durur. İş hiçbir durumda kendiliğinden iptal edilmez.
            scheduleCover()
        })
    }

    /** Adresteyim'e basar, perdede kod kartını açar. [JobQueue.Task.byDriver]: perdeden basıldı. */
    private fun arriveFlow(t: JobQueue.Task): Flow {
        val auto = !t.byDriver
        arriveStarted = true
        job.arriveWait = false
        val steps = ArrayList<Step>()
        steps += sheetSteps()
        steps += Step("Adresteyim",
            ready = {
                val s = mt()
                MartiScreen.hasCodeButton(s) || MartiScreen.isCodeScreen(s) || arrivedButtonEnabled()
            },
            act = {
                val s = mt()
                if (!MartiScreen.hasCodeButton(s) && !MartiScreen.isCodeScreen(s)) pressArrivedButton()
                else Recorder.log(this, "ASISTAN", "Adresteyim'e sen basmışsın, atlandı")
            },
            done = { val s = mt(); MartiScreen.hasCodeButton(s) || MartiScreen.isCodeScreen(s) },
            readyMs = if (auto) 120_000 else 15_000, doneMs = 4000, tries = 3)
        steps += Step("Adresteyim tamam", act = {
            arrived = true
            job.awaitNav = null; unpeekNav()
            t.done = true
            arrivedAt = System.currentTimeMillis()
            Recorder.log(this, "ASISTAN", "Adresteyim gönderildi")
            speaker?.say("Adresteyim gönderildi.")
            if (!auto) nearContact(auto = false)
        })
        // Martı'nın kod ekranı burada açık bırakılmaz: açık kalınca "Yolcuyu ara" bulunamıyordu (14.12 00:11 kaydı)
        // v0.9.26: kod kartı kendiliğinden açılmaz, sesle dinleme de başlamaz; sürücü perdede "Kod"a basınca açılır.
        // (14.12 20:26 kaydı: kart açıkken yolcu yazdı, sohbet okuma ile kod ekranı üst üste bindi.)
        steps += tidySteps("adresteyim")
        return Flow(FLOW_ARRIVE, 3, steps, onFail = { s ->
            arriveStarted = false
            Recorder.log(this, "ASISTAN", "Adresteyim akışı durdu: $s")
            speaker?.say("Adresteyim düğmesine basamadım.")
            sayStatus("")
        })
    }

    private fun chatReadFlow(): Flow {
        val readStart = System.currentTimeMillis()
        lastChatReadAt = readStart
        var openedAt = 0L
        return Flow(FLOW_CHAT, 2, sheetSteps(optional = true, chatOk = true) + listOf(
            Step("Sohbet aç", act = { chatOpenTry = 0; openChat() }, done = { MartiScreen.isChat(mt()) }, doneMs = 2500, tries = 3, optional = true),
            // Mesajlar sohbet ekranı görününce okunur (gerekirse ekran görüntüsünden); okumaya süre tanı
            Step("Mesajı oku", act = { openedAt = System.currentTimeMillis() },
                done = { System.currentTimeMillis() - openedAt > 4500 }, doneMs = 6000, tries = 1, optional = true),
            Step("Rozet adayı", act = { resolveBadgeCandidate(readStart) }, optional = true, quick = true),
            closeChatStep("mesaj okundu"),
        ) + tidySteps("mesaj okundu"))
    }

    /** 16.12 kaydı: sohbet okundu, rozet adayı yeni bir yolcu satırıyla doğrulandı mı? (bkz. [BadgeCandidate.resolve]) */
    private fun resolveBadgeCandidate(readStart: Long) {
        val cand = badgeCandidateAt
        val rowAt = maxOf(lastPassengerMsgAt, chatRowSeenAt)
        val res = BadgeCandidate.resolve(cand, readStart, chatSeenAt, rowAt)
        when (res) {
            BadgeCandidate.Result.NONE -> Unit
            BadgeCandidate.Result.FOUND -> {
                // 16.12 kaydı (inceleme): bildirimle gelmiş yazının tekrarı (NOTIFIED satır) da adayı doğrular ama
                // lastPassengerMsgAt yazılmıyordu; aday silinince bekleme dolup yazan yolcu aranıyordu. Rozet anı yazılır,
                // pompa bekleyen cevap beklemesini bununla düşürür.
                lastPassengerMsgAt = BadgeCandidate.passengerMsgAtAfter(res, lastPassengerMsgAt, cand)
                badgeCandidateAt = 0L
            }
            BadgeCandidate.Result.LATER, BadgeCandidate.Result.UNREAD -> {
                if (res == BadgeCandidate.Result.UNREAD)
                    Recorder.log(this, "SOHBET", "Rozet adayı: sohbet açılamadı, doğrulanamadı (doğrulanana kadar aranmayacak)")
                // Aday çözülmeden kalmasın: bu aday için bir kez daha okunur (yine olmazsa aday kalır, arama yapılmaz)
                if (badgeRereadFor != cand) {
                    badgeRereadFor = cand
                    h.postDelayed({ if (badgeCandidateAt == cand) enqueue(JobQueue.Kind.CHAT_READ, "rozet") }, 3000)
                }
            }
            BadgeCandidate.Result.NOT_FOUND -> {
                badgeCandidateAt = 0L
                Recorder.log(this, "SOHBET", "Rozet arttı ama yeni yolcu satırı bulunamadı" +
                    if (job.waitFrom > 0L) " · cevap beklemesi sürüyor" else "")
            }
        }
    }

    /** Son kısa sürede sıraya konan cevaplar (tekrar gönderilmesin diye, bkz. [Reply.isRepeat]). */
    private val recentReplies = mutableListOf<Pair<String, Long>>()

    /** Yolcuya mesaj (yapay zekâ cevabı, "neredesiniz" cevabı): sıraya girer, kaybolmaz. */
    private fun sendChat(text: String, chip: String?, askedAt: Long) {
        // Yolcunun mesajından sonra görüşme olduysa cevap bayattır: konu telefonda konuşuldu (14.12 20:27 kaydı)
        // Görüşme sürüyorsa sıraya girer (görüşmede gönderilmez); görüşme konuşmaya dönerse [trackCall] düşürür
        if (lastCallEndAt > askedAt && lastCallTalked) {
            Recorder.log(this, "SOHBET", "Cevap gönderilmedi (arada görüşme oldu): $text")
            return
        }
        if (driverChatting(System.currentTimeMillis())) {
            Recorder.log(this, "SOHBET", "Cevap gönderilmedi (sohbette sen yazışıyorsun): $text")
            return
        }
        // 16.12 kaydı: aynı araç bilgisi 6 sn arayla iki kez gönderildi. Aynı / neredeyse aynı cevap kısa sürede tekrar gitmez.
        val now = System.currentTimeMillis()
        recentReplies.removeAll { now - it.second > Reply.REPEAT_MS }
        if (Reply.isRepeat(text, recentReplies, now)) {
            Recorder.log(this, "SOHBET", "Cevap gönderilmedi (az önce aynısı gönderildi / sırada): $text")
            return
        }
        if (enqueue(JobQueue.Kind.MSG, "cevap", text = text, chip = chip)) recentReplies += text to now
    }

    /**
     * Yolcu araçta ve sıradaki iş alınmış: Martı'da sohbet ikonu yerine Yolculuk Planlayıcı çıkar, gelen mesaj sıradaki
     * yolcudandır (15.12 19:09–19:10: sohbet açılamadı, iki kez planlayıcı açıldı, Martı 15 sn didiklendi, perde gidip
     * geldi; mesajlar B. B.'nindi). Sohbet açılmaz, cevap yazılmaz: mesaj perdede ve araç ekranında gösterilir, sohbet
     * sıradaki işe geçilince okunur.
     */
    private fun queuedChatOnly() = queuedSet && phase == Tracker.Phase.DROPOFF

    private var queuedMsgPending = false
    private var queuedMsgLast = ""

    private fun bannerBody(texts: List<String>): String =
        texts.firstOrNull { it.contains("Mesajın Var", true) }?.substringAfter("\n", "")?.trim().orEmpty()

    private fun onQueuedPassengerMessage(body: String, from: String) {
        queuedMsgPending = true
        chatHintAt = System.currentTimeMillis()
        if (body.isBlank() || body == queuedMsgLast) return
        queuedMsgLast = body
        val now = System.currentTimeMillis()
        queuedMsgTimes.entries.removeAll { now - it.value > 15 * 60_000L }
        queuedMsgTimes.putIfAbsent(ChatGuard.norm(body), now)
        Recorder.log(this, "SOHBET", "Sıradaki yolcu yazdı ($from): $body · sohbet o işe geçilince okunacak")
        addChat("Sıradaki yolcu", body)
        sayStatus("Sıradaki yolcu: $body")
        CarNotify.post(this, CarNotify.ID_CHAT, "Sıradaki yolcu: $body", important = true)
    }

    /** Martı "mesajın var" dedi: sohbet açılıp okunur. */
    private fun requestChatRead() {
        val now = System.currentTimeMillis()
        chatHintAt = now
        if (now - lastChatReadAt < 8000) return
        enqueue(JobQueue.Kind.CHAT_READ, "mesaj bildirimi")
    }

    /** Perdede "Ulaşılamadı · tekrar dene": aramayı kapat, 10 sn sonra yeniden ara. */
    private fun onUnreachable() {
        lastUserTouchAt = System.currentTimeMillis()
        Recorder.log(this, "ARAMA", "Ulaşılamadı ($callAttempts. deneme)")
        if (inCall()) endCall()
        sayStatus("10 sn sonra yeniden aranacak")
        val attempt = callAttempts
        h.postDelayed({ sayStatus(""); retryCall(attempt, 20) }, 10_000)
    }

    /**
     * Yeniden arama. Önceki aramanın akışı (telefon ekranını kapatma, toparlama) bitmeden sıraya konursa "zaten
     * sırada" diye düşüyordu (14.12 23:25 kaydı: yeniden aranmadı). Bitmesi beklenir; bu arada sürücü kendi
     * aradıysa ([callAttempts] değişti) ayrıca aranmaz.
     */
    private fun retryCall(attempt: Int, left: Int) {
        if (phase != Tracker.Phase.PICKUP || callAttempts != attempt) return
        if (inCall() || queue.running?.kind == JobQueue.Kind.CALL) {
            if (left > 0) h.postDelayed({ retryCall(attempt, left - 1) }, 1000)
            return
        }
        enqueue(JobQueue.Kind.CALL, "tekrar dene", byDriver = true)
    }

    /** Perdeden "Ara" / "Tekrar ara". */
    private fun startCallNow() {
        // 15.12 21:13 kaydı: görüşme bitmiş, arama akışı toparlanıyordu; sürücünün "Ara"sı "Zaten sırada" diye yutuldu.
        // Çalışan arama işinin araması zaten yapıldıysa (done) bu basış yeni bir aramadır: akış bitince sıraya girer.
        // 16.12 kaydı (02:03:12): arama çalarken ikinci basış da "yeni arama" sayıldı, görüşme bitince yolcu üçüncü kez
        // arandı. Arama çalıyor / sürüyor / az önce başladıysa ikinci basış yok sayılır (bkz. [AutoCall.callTap]).
        val now = System.currentTimeMillis()
        val run = queue.running?.takeIf { it.kind == JobQueue.Kind.CALL }
        when (AutoCall.callTap(inCall(), if (callOn || callBeganAt > lastCallEndAt) callBeganAt else 0L, maxOf(job.callStartAt, callPressAt), run?.done == true, now)) {
            AutoCall.Tap.IGNORE -> {
                queueLog("Zaten aranıyor: ikinci Ara basışı yok sayıldı")
                tapNote("Zaten aranıyor", Cover.FB_OK, 4000)
            }
            AutoCall.Tap.AFTER_FLOW -> {
                queueLog("Önceki arama akışı bitiyor: yeni arama akış bitince başlayacak")
                sayStatus("Arama birazdan yeniden başlayacak")
                callAfterFlow(run!!, 60)
            }
            AutoCall.Tap.ENQUEUE -> {
                // 16.12 kaydı: basıştan çevirme ekranına 5 sn geçti, perdede yalnız 2,5 sn "algılandı" yazdı; sürücü yeniden bastı
                if (phase != Tracker.Phase.NONE) tapNote("Aranıyor…", Cover.FB_WORK, AutoCall.CALL_TAP_MS)
                enqueue(JobQueue.Kind.CALL, "perde", front = true, byDriver = true)
            }
        }
    }

    /** "Yolcuyu ara"ya en son basılan an (bkz. [startCallNow]). */
    private var callPressAt = 0L

    /** Perdenin mevcut geri bildirim satırına kısa not; [coverPress]'in kendi "algılandı" yazısından sonra yazılır. */
    private fun tapNote(text: String, kind: Int, holdMs: Long) { h.post { cover?.feedback(text, kind, holdMs) } }

    /** Çalışan arama akışı ([run]) bitince sürücünün istediği aramayı sıraya koyar (en çok [left] × 0,5 sn bekler). */
    private fun callAfterFlow(run: JobQueue.Task, left: Int) {
        if (phase == Tracker.Phase.NONE) return
        // 16.12 kaydı: beklerken görüşme sürüyorsa (30 sn'yi aşan canlı görüşme, yolcunun geri araması) akış kesilmez,
        // yeniden arama da kurulmaz: sürücü zaten telefonda.
        if (inCall()) {
            sayStatus("")
            queueLog("Görüşme sürüyor: bekleyen yeniden arama bırakıldı")
            return
        }
        if (queue.running === run) {
            // 30 sn'de bitmediyse toparlama yarıda bırakılır (arama zaten yapıldı, iş yeniden sıraya konmaz)
            if (left == 0) runner.stop("sürücü yeniden aramak istiyor")
            if (left >= 0) h.postDelayed({ callAfterFlow(run, left - 1) }, 500)
            else { sayStatus(""); queueLog("Arama akışı kapanmadı: sürücünün istediği arama yapılamadı") }
            return
        }
        sayStatus("")
        enqueue(JobQueue.Kind.CALL, "perde", front = true, byDriver = true)
    }

    /** Yolcuyu arama adımları: ana panel → sohbet → Yolcuyu ara → hoparlör → arama bitince Martı. */
    private fun callSteps(why: String, beforePress: () -> Boolean = { false }): List<Step> {
        var pressedAt = 0L
        // Adresteyim'den sonra Martı'nın kod ekranı arkada açık kalıyor; orada "Yolcuyu ara" yok
        // (14.12 00:11 ve 00:30 kayıtları: arama hiç yapılamadı). Önce kod ekranı kapatılır.
        val leaveCode = Step("Kod ekranını kapat",
            act = { if (martiTop() && MartiScreen.isCodeScreen(mt())) performGlobalAction(GLOBAL_ACTION_BACK) },
            done = { !MartiScreen.isCodeScreen(mt()) }, doneMs = 2500, tries = 3, optional = true)
        return sheetSteps(chatOk = true) + leaveCode + sheetSteps(chatOk = true) + listOf(
            Step("Yolcuyu ara",
                act = {
                    if (!beforePress()) {
                        pressedAt = System.currentTimeMillis()
                        callPressAt = pressedAt
                        if (!inCall()) { sayStatus("Yolcu aranıyor"); pressCall() }
                    }
                },
                done = { callSeenAt > pressedAt || inCall() },
                // 15.12 21:26 kaydı: "rota değişti" penceresi / öne gelen Haritalar yüzünden düğme bulunamadı: pencere
                // kapatılıp Martı'nın ana panelinden bir kez daha denenir
                doneMs = 9000, tries = 2, retryFrom = "Ana panel"),
            Step("Arama başladı", ready = { inCall() || callEndedSeenAt > pressedAt }, readyMs = 20_000, optional = true),
            Step("Hoparlör",
                ready = { rootWhere("incallui") != null || !inCall() },
                act = { if (inCall()) applyCallRoute("giden arama") },
                done = { !inCall() || callRouteOk() },
                readyMs = 6000, doneMs = 2500, tries = 3, optional = true),
            // 15.12 21:13 kaydı: "Arama sonlandırıldı" görülünce görüşme hemen bitmiş sayılır (ekran güncellendikçe
            // callSeenAt ilerliyor, bitiş 6 sn gecikiyordu)
            Step("Arama bitti", ready = { callEndedSeenAt > pressedAt || (!inCall() && System.currentTimeMillis() - callSeenAt > 3000) },
                readyMs = 10 * 60_000L, optional = true,
                act = { Recorder.log(this, "ARAMA", "Arama bitti ($why)"); sayStatus("") }),
        ) + tidySteps("arama bitti")
    }

    /** Perdede kod kartını açar (sessiz). Perde gizliyse geri getirir. */
    private fun askCode() {
        if (phase != Tracker.Phase.PICKUP) return
        if (lightHidden) endLight("kod isteniyor")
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
        job.waitFrom = 0L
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
                    val started = MartiScreen.isTripSheet(t) && MartiScreen.hasOnboardButton(t)
                    Recorder.log(this, "KOD", if (started) "Kod kabul edildi, yolculuk başladı" else "Kod ekranı kapandı, yolculuğun başlaması bekleniyor")
                    codeWanted = false
                    cover?.closeCode()
                    // Martı ekranının yeniden görünmesini beklemeden varış aşamasına geç (13.12: rota 84 sn gecikti)
                    // (son ekran değişikliği tarama aralığına takılınca Martı ekranı bir daha okunmuyordu)
                    for (ms in longArrayOf(1200, 3000, 6000, 10_000)) h.postDelayed({
                        val r = martiRoot()
                        val t2 = textsOf(r)
                        if (r != null && phase == Tracker.Phase.PICKUP && MartiScreen.isBonusNotice(t2)) dismissBonus(r)
                        if (phase == Tracker.Phase.PICKUP && MartiScreen.isTripSheet(t2) && MartiScreen.hasOnboardButton(t2)) {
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
        chatLog.clear(); seenMsgs.clear(); chatState.clear()
        chatLeftAt = 0L; driverChatOn = false; chatSeenAt = 0L; typedByAssistant = ""
        lastPassengerMsgAt = 0L; chatHintAt = 0L; kabulSentAt = 0L; badgeCandidateAt = 0L; chatRowSeenAt = 0L
        aiBuf.clear(); h.removeCallbacks(aiFlush); recentReplies.clear()
        arrivedAt = 0L; callAttempts = 0; passengerCallActive = false
        passengerPhones.clear()
    }

    private fun addChat(who: String, text: String) {
        chatLog += "$who: ${text.replace("\n", " ").take(120)}"
        while (chatLog.size > 8) chatLog.removeAt(0)
        scheduleCover()
    }

    /** Kabulde yolcuya giden ilk mesaj (plaka/araç bilgisi yok; yolcu sorarsa yapay zekâ cevabında yazılır). */
    private fun acceptMessage(): String {
        // Martı panelindeki süre kabul anında yazılır ve güncellenmez (15.12 02:07: 150 m kala hâlâ "9 dk"): yalnız kabulün
        // hemen ardından kullanılır; sonrasında Haritalar'dan az önce okunan süre, o da yoksa dakika yazılmaz.
        val now = System.currentTimeMillis()
        val eta = legMin?.takeIf { now - jobFlowAt < 3 * 60_000 }
            ?: Nav.mapsEtaMin?.takeIf { Nav.mapsAt >= navStartedAt + 2500 && now - Nav.mapsAt <= Reply.ETA_MAX_AGE_MS }
        return if (eta != null) "Merhaba, yoldayım. Yaklaşık $eta dk içinde oradayım." else "Merhaba, yoldayım, birazdan oradayım."
    }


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

    /** Martı penceresi yerine oturdu mu (öne gelirken kayar; o sırada düğme yerleri yanlış okunur). */
    private fun martiSettled(root: AccessibilityNodeInfo): Boolean {
        val b = Rect(); root.getBoundsInScreen(b)
        return MartiScreen.windowSettled(b.left, b.right, resources.displayMetrics.widthPixels)
    }

    private fun openChat(waited: Int = 0) {
        val r = martiRoot() ?: return
        val t = textsOf(r)
        if (MartiScreen.isChat(t)) return
        if (MartiScreen.isPlanner(t)) { clickLabelledIcon(r, "Yolcuyla mesajlaş"); return }
        // Pencere hâlâ kayıyorsa basılmaz, kısa aralıklarla en çok 3 kez beklenir (toplam ~1 sn)
        if (waited < 3 && !martiSettled(r)) { h.postDelayed({ openChat(waited + 1) }, 350); return }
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
        typedByAssistant = text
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

    /** Mesaj kutusunda şu an yazan yazı (boşsa ya da yalnız ipucu yazısıysa ""). */
    private fun chatBoxText(root: AccessibilityNodeInfo): String {
        val e = findNodeBy(root) { it.isEditable } ?: return ""
        if (e.isShowingHintText) return ""
        return e.text?.toString()?.trim().orEmpty()
    }

    /**
     * Sohbet ekranı görüldü: yeni balonları işle. Martı'nın sohbetinde balonu kimin yazdığı okunamaz (hepsi aynı biçimde);
     * sürücünün kendi yazdıkları, eski mesajlar ve sürücü sohbetteyken görülenler yolcu mesajı sayılmaz
     * (15.12 02:07–02:13 kaydı, bkz. [ChatGuard]).
     */
    private fun onChatScreen(root: AccessibilityNodeInfo, t: List<String>) {
        val now = System.currentTimeMillis()
        // Sohbeti asistan açmadıysa (akış yok) ve sürücü Martı'ya az önce dokunduysa sohbeti o açmıştır
        if (now - chatSeenAt > 3000 && !runner.busy && now - martiTouchAt < 6000 && now - ourClickAt > 1500) noteDriverChat(now)
        chatSeenAt = now
        // Mesaj kutusundaki yazı: asistan yazmadıysa sürücü yazıyordur (klavyeyle yazarken dokunuş olayı gelmez)
        val box = chatBoxText(root)
        val ours = typedByAssistant.isNotBlank() && ChatGuard.norm(typedByAssistant).startsWith(ChatGuard.norm(box))
        if (box.isNotBlank() && !ours && !runner.isRunning(FLOW_MSG)) {
            chatState.noteInput(box, now)
            noteDriverChat(now)
        }
        chatState.addChips(Chat.chips(t, except = box))
        val chatting = driverChatting(now)
        val minute = ChatGuard.minuteOfDay(now)
        var fresh = false
        for (m in Chat.messages(t)) {
            if (!seenMsgs.add(m.key)) continue
            val kind = ChatGuard.judge(m, chatState, now, minute, chatting, martiTouchAt, chatHintAt)
            // 16.12 kaydı: rozet adayı için — sohbette asistanın olmayan yeni bir satır görüldü (bildirimden gelen dahil)
            if (kind != ChatGuard.Kind.ASSISTANT) chatRowSeenAt = now
            if (kind == ChatGuard.Kind.ASSISTANT || kind == ChatGuard.Kind.NOTIFIED) continue
            fresh = true
            when (kind) {
                ChatGuard.Kind.PASSENGER -> onPassengerMessage(m.text, "martı")
                ChatGuard.Kind.ANNOUNCE -> onPassengerMessage(m.text, "martı", reply = false)
                else -> {
                    // Okunmaz, cevaplanmaz. Cevap beklemesi yine biter (eskiden de her balon bekleyen aramayı düşürüyordu):
                    // asistan bu yüzden eskisinden fazla aramaz.
                    lastPassengerMsgAt = now
                    job.waitFrom = 0L
                    Recorder.log(this, "SOHBET", when (kind) {
                        ChatGuard.Kind.DRIVER_CHAT -> "Sen yazışırken görüldü, asistan karışmadı: ${m.text}"
                        ChatGuard.Kind.OWN -> "Kendi mesajın: ${m.text}"
                        else -> "Eski mesaj (${m.time}), cevaplanmadı: ${m.text}"
                    })
                }
            }
        }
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

    /** [reply] = false: mesaj cevap için geç görüldü, yalnız okunur. */
    private fun onPassengerMessage(text: String, via: String, reply: Boolean = true) {
        if (lightHidden) endLight("yolcu mesajı")
        lastPassengerMsgAt = System.currentTimeMillis()
        // 15.12 22:16 kaydı: cevabın "soruldu" anı mesajın geldiği andır (sıradaki yolcunun mesajı sohbet açılınca okunur);
        // arada görüşme olduysa hazırlanan cevap gönderilmez (bkz. [sendChat])
        val askedAt0 = queuedMsgTimes.remove(ChatGuard.norm(text))?.coerceAtMost(lastPassengerMsgAt) ?: lastPassengerMsgAt
        // 16.12 kaydı: arama sonrası toparlamada okunan mesajlar arama sırasında yazılmıştı ama soruldu anı okunma anı
        // alındı; arada konuşulmuşken bayat cevap gitti. Soruldu anı aramanın başına çekilir (konuşulmadıysa düşmez).
        val askedAt = Reply.askedAtAfterCall(askedAt0, lastPassengerMsgAt, callBeganAt, lastCallEndAt)
        job.waitFrom = 0L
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
        if (!reply) { Recorder.log(this, "SOHBET", "Mesaj geç görüldü: okundu, kendiliğinden cevaplanmadı"); return }
        // Sürücü sohbette kendi yazışıyor (mesaj bildirimden geldi): okunur ama asistan araya cevap yazmaz
        if (driverChatting(System.currentTimeMillis())) {
            Recorder.log(this, "SOHBET", "Sohbette sen yazışıyorsun: kendiliğinden cevaplanmadı")
            return
        }
        if (phase == Tracker.Phase.PICKUP && Chat.asksCancel(text)) {
            Recorder.log(this, "SOHBET", "Yolcu iptal istiyor: iptali yolcunun yapması istenecek")
            sendChat(Chat.CANCEL_REPLY, null, askedAt)
            return
        }
        if (phase == Tracker.Phase.PICKUP && Chat.asksWhere(text)) {
            // Kabul mesajı (içinde süre var) gönderilmek üzereyse ya da az önce gittiyse ikinci bir süre yazılmaz
            // (15.12 17:43: 6 sn arayla "14 dk" ve "20 dk" yazıldı)
            if (kabulGivesEta(askedAt)) {
                Recorder.log(this, "SOHBET", "Süre sorusu: kabul mesajı süreyi zaten söylüyor, ayrıca cevaplanmadı")
                return
            }
            replyWhere(askedAt); return
        }
        if (Chat.isAck(text)) return
        if (Gemini.ready(prefs)) bufferAi(text, askedAt)
    }

    // 16.12 01:40:32 kaydı: yolcu tek soruyu iki satıra böldü, yapay zekâ iki kez cevap verdi. Aynı okumada ya da
    // kısa süre içinde gelen satırlar tamponda toplanır ve tek istekle sorulur (bkz. [Reply.merge]).
    private val aiBuf = mutableListOf<Reply.Line>()
    private var aiBufFirstAt = 0L
    private val aiFlush = Runnable { flushAi() }

    private fun bufferAi(text: String, askedAt: Long) {
        val now = System.currentTimeMillis()
        if (aiBuf.isEmpty()) aiBufFirstAt = now
        aiBuf += Reply.Line(text, askedAt)
        h.removeCallbacks(aiFlush)
        h.postDelayed(aiFlush, (Reply.mergeFlushAt(aiBufFirstAt, now) - now).coerceAtLeast(0L))
    }

    private fun flushAi() {
        val lines = aiBuf.toList()
        aiBuf.clear()
        val m = Reply.merge(lines) ?: return
        if (phase == Tracker.Phase.NONE) return
        if (lines.size > 1) Recorder.log(this, "YZ", "${lines.size} yolcu satırı tek soru olarak soruluyor: ${m.text.replace("\n", " / ")}")
        aiReply(m.text, m.askedAt)
    }

    /**
     * Kabul mesajı (içinde varış süresi yazar) sırada / gönderiliyor ya da az önce ([askedAt]'ten sonra veya son 45 sn
     * içinde) gitti mi? Öyleyse aynı akışta ikinci bir süre yazılmaz (15.12 17:43 ve 22:17 kayıtları).
     */
    private fun kabulGivesEta(askedAt: Long): Boolean {
        val kabulPending = queue.pending().any { it.kind == JobQueue.Kind.MSG && it.why == "kabul" } ||
            queue.running?.let { it.kind == JobQueue.Kind.MSG && it.why == "kabul" && !it.done } == true
        return Reply.etaAlreadySent(kabulPending, kabulSentAt, askedAt, System.currentTimeMillis())
    }

    private fun onPassengerPhone(phone: String) {
        passengerPhones += phone
    }

    /**
     * Yolcuya yazılabilecek gerçekler, canlı durumdan: aşama, Haritalar'dan az önce okunan süre / mesafe, adresler.
     * Martı panelindeki kabul anı süresi ([legMin]) burada hiç kullanılmaz; rota sürücüdeyken süre bilinmiyor sayılır.
     */
    private fun replyFacts(now: Long): Reply.Facts {
        val leg = when {
            phase == Tracker.Phase.DROPOFF -> Reply.Leg.ON_BOARD
            arrived -> Reply.Leg.AT_PICKUP
            else -> Reply.Leg.TO_PICKUP
        }
        // Bu bacağın navigasyonu ne zaman doğrulandı (0 = doğrulanmadı: Haritalar'daki süre bu işin sayılmaz)
        val legNavAt = when {
            phase == Tracker.Phase.DROPOFF -> if (navStartedAt > pickedUpAt) navStartedAt else 0L
            job.navAt > 0L -> job.navAt - 1000
            else -> 0L
        }
        return Reply.facts(leg, Nav.mapsEtaMin, Nav.mapsKm, Nav.mapsAt, legNavAt, now, routeOwner.manual, Nav.pickupAddr, Nav.dropAddr)
    }

    /** "Neredesiniz?" → GPS'ten semt + Haritalar'dan az önce okunan süre (yoksa dakika yazılmaz); varıldıysa varıldığı. */
    private fun replyWhere(askedAt: Long = System.currentTimeMillis()) {
        val f = replyFacts(System.currentTimeMillis())
        if (f.leg == Reply.Leg.AT_PICKUP) {
            Reply.whereText(f, null)?.let { sendChat(it, "Adrese geldim.", askedAt) }
            return
        }
        fun send(place: String?) {
            val msg = Reply.whereText(f, place) ?: return
            sendChat(msg, "Birazdan orada olacağım", askedAt)
        }
        val loc = Tracker.lastLocation
        if (loc == null) { send(null); return }
        Nav.placeName(this, loc.latitude, loc.longitude) { name -> h.post { send(name) } }
    }

    private fun aiReply(text: String, askedAt: Long = System.currentTimeMillis()) {
        val facts = replyFacts(System.currentTimeMillis())
        Gemini.ask(this, prefs, Gemini.passengerSystem(prefs.carInfo), Reply.prompt(facts, text), json = true) { out ->
            h.post {
                if (out == null) return@post
                if (lastCallEndAt > askedAt && lastCallTalked) {
                    Recorder.log(this, "YZ", "Cevap kullanılmadı: arada görüşme oldu")
                    return@post
                }
                try {
                    val o = org.json.JSONObject(out.substring(out.indexOf('{').coerceAtLeast(0), (out.lastIndexOf('}') + 1).coerceAtLeast(1)))
                    val reply = o.optString("reply").trim()
                    val place = o.optString("place").trim()
                    val summary = o.optString("summary").trim()
                    Recorder.log(this, "YZ", "Cevap: '$reply' · yer: '$place'")
                    if (summary.isNotBlank() && prefs.speakChat) speaker?.say(summary)
                    // Cevap beklenirken aşama değiştiyse (varıldı, yolcu alındı) cevap eski duruma göre yazılmıştır
                    val nowFacts = replyFacts(System.currentTimeMillis())
                    if (reply.isNotBlank() && nowFacts.leg != facts.leg) {
                        Recorder.log(this, "SOHBET", "Yapay zekâ cevabı reddedildi (cevap gelene kadar durum değişti): $reply")
                    } else {
                        // Model cevabı gönderilmeden denetlenir; geçmezse yerine gerçeklerden kurulan cümle gider (ya da hiçbir şey)
                        val d = Reply.decide(reply, facts, prefs.carInfo)
                        if (d.rejected != null) Recorder.log(this, "SOHBET", "Yapay zekâ cevabı reddedildi (${d.rejected}): $reply" +
                            (d.text?.let { " · yerine: $it" } ?: " · yerine mesaj gönderilmedi"))
                        // 15.12 22:17 kaydı: kabul mesajı "8 dk" dedikten 6 sn sonra yapay zekâ "7 dakika" yazdı.
                        // Kabul mesajı süreyi zaten verdiyse süre yazan cevap gönderilmez.
                        val out2 = d.text
                        if (out2 != null && phase == Tracker.Phase.PICKUP && Reply.mentionsDuration(out2) && kabulGivesEta(askedAt))
                            Recorder.log(this, "SOHBET", "Yapay zekâ cevabı gönderilmedi (kabul mesajı süreyi zaten söyledi): $out2")
                        else out2?.let { sendChat(it, null, askedAt) }
                    }
                    if (place.isNotBlank() && phase == Tracker.Phase.PICKUP) {
                        // Yer adı yolcunun mesajında geçmiyorsa uydurmadır (13.12 20:23: "25 dk" mesajından yer çıkarıldı)
                        if (placeMentioned(place, text)) Recorder.log(this, "HARITA", "Yolcu bir yer tarif etti (rota açılmadı): $place")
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
                    // Adresteyim'den sonra düğmenin yazısı geri sayımla "İptal Et\n00:47" olur (14.12 23:32: üç kez bulunamadı)
                    if (r != null && !MartiScreen.isCancelReasons(t) && !MartiScreen.isCancelConfirm(t)) {
                        val n = findNodeWhere(r) { MartiScreen.isCancelButton(it) }
                        val ok = n != null && clickNode(n)
                        if (!ok) Recorder.log(this, "YOLCULUK", "İptal Et düğmesi " + if (n == null) "bulunamadı" else "basılamadı")
                    }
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
                        // İptal edilen işin bekleyen işleri (yarım kalan rota, mesaj, arama) düşer
                        if (confirmed) { cancelConfirmedAt = System.currentTimeMillis(); queue.clear() }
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
    private fun clickPhotoContinue(byDriver: Boolean = false): Boolean {
        val r = martiRoot() ?: return false
        val t = textsOf(r)
        if (!MartiScreen.isPhotoContinue(t)) return false
        // 15.12 02:56 kaydı: araç fotoğrafı ekranında asistan kendiliğinden basmaz, yalnız sürücü perdeden onaylar
        if (!byDriver && MartiScreen.isCarPhotoRequest(t)) {
            Recorder.log(this, "FOTOĞRAF", "Araç fotoğrafı onayına kendiliğinden basılmadı: sürücü onaylamalı")
            return false
        }
        for (label in listOf("Yolculuğa Hazırım", "Devam Et", "Yükle", "Devam")) {
            if (clickByText(r, label, exact = true)) {
                Recorder.log(this, "FOTOĞRAF", "$label düğmesine basıldı")
                return true
            }
        }
        return false
    }

    private fun startSelfie() = startPhoto(car = false)

    // ------------------------------------------------------------------ fotoğraf içeriği kontrolü

    private var photoFaces: Int? = null
    @Volatile private var photoChecked = false
    private var photoAsked = false
    private var carAlertAt = 0L
    private val photoExec by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }

    /** Araç fotoğrafı isteği: gizli modda da sesli, araç ekranına önemli kart; 12 sn sonra bir kez daha söylenir. */
    private fun carPhotoAlert() {
        val now = System.currentTimeMillis()
        if (now - carAlertAt < 20_000) return
        carAlertAt = now
        val msg = "Dikkat, Martı ARAÇ fotoğrafı istiyor, selfie değil. Arka kamerayla plakayı çek."
        speaker?.say(msg, always = true)
        CarNotify.post(this, CarNotify.ID_JOB, msg, important = true)
        sayStatus("ARAÇ fotoğrafı (plaka) · selfie değil")
        h.postDelayed({
            val t = mt()
            if (runner.isRunning(FLOW_CAR) || MartiScreen.isCarPhotoRequest(t)) speaker?.say(msg, always = true)
        }, 12_000)
    }

    /** Martı'nın fotoğraf uyarısı (yanlış araç / plaka görünmüyor / selfie geçersiz): zorla sesli, perdede, kayıtta. */
    private var photoWarnText = ""
    private var photoWarnAt = 0L
    private fun onPhotoWarning(text: String) {
        val now = System.currentTimeMillis()
        if (text == photoWarnText && now - photoWarnAt < 60_000) return
        photoWarnText = text; photoWarnAt = now
        Recorder.log(this, "FOTOĞRAF", "Martı uyarısı: $text")
        val car = text.contains("plaka", true) || text.contains("aracı", true) || text.contains("Araçlarım", true)
        val say = if (car) "Dikkat, Martı uyarıyor: doğru aracı seç ve plakanın göründüğünden emin ol. Araç fotoğrafı selfie değildir."
            else "Dikkat, Martı uyarıyor: $text"
        speaker?.say(say, always = true)
        CarNotify.post(this, CarNotify.ID_JOB, "Martı uyarısı: $text", important = true)
        statusNote = "Martı uyarısı: ${text.take(80)}"
        if (photoRunning()) cover?.setPhotoWarning(text.take(90))
        scheduleCover()
        h.postDelayed({ if (statusNote.startsWith("Martı uyarısı")) sayStatus("") }, 30_000)
    }

    /**
     * Martı'nın önizlemesindeki fotoğrafta yüz arar (cihaz üstünde, android.media.FaceDetector). Önizleme Martı'da
     * büyük bir ImageView olarak görünür; ekran görüntüsü o alana kırpılır. Sonuç: yüz sayısı, yapılamadıysa null.
     */
    private fun checkPhoto(car: Boolean, onResult: (Int?) -> Unit) {
        val kind = if (car) "araç fotoğrafı" else "selfie"
        fun finish(n: Int?, why: String) {
            h.post {
                val v = PhotoCheck.verdict(car, n)
                Recorder.log(this, "FOTO-KONTROL", "$kind · ${n?.let { "$it yüz" } ?: "kontrol yapılamadı"} ($why) → $v")
                onResult(n)
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) { finish(null, "Android 11 altı"); return }
        val rect = Rect()
        martiRoot()?.let { r ->
            var best = 0
            fun walk(n: AccessibilityNodeInfo?, d: Int) {
                if (n == null || d > 40) return
                if (n.className?.toString()?.contains("Image", true) == true) {
                    val b = Rect(); n.getBoundsInScreen(b)
                    val a = b.width() * b.height()
                    if (a > best) { best = a; rect.set(b) }
                }
                for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
            }
            walk(r, 0)
        }
        // Perde açıksa ekran görüntüsünde perde çıkar: kısa süre çekilir
        val delay = if (cover?.isShown == true) { hideCoverFor(2500); 500L } else 0L
        h.postDelayed({ shootForFaces(rect, ::finish) }, delay)
    }

    private fun shootForFaces(rect: Rect, finish: (Int?, String) -> Unit, retried: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) { finish(null, "Android 11 altı"); return }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, photoExec, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    try {
                        val hw = result.hardwareBuffer
                        val full = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        hw.close()
                        if (full == null) { finish(null, "görüntü yok"); return }
                        val r = Rect(rect)
                        val useCrop = r.width() * r.height() > full.width * full.height / 8 &&
                            r.intersect(0, 0, full.width, full.height)
                        val src = if (useCrop) Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height()) else full
                        val (w, hh) = PhotoCheck.detectorSize(src.width, src.height)
                        if (w < 2) { finish(null, "alan çok küçük"); return }
                        val small = Bitmap.createScaledBitmap(src, w, hh, true).copy(Bitmap.Config.RGB_565, false)
                        val faces = arrayOfNulls<FaceDetector.Face>(3)
                        val found = FaceDetector(w, hh, faces.size).findFaces(small, faces)
                        val n = PhotoCheck.countFaces(faces.take(found).mapNotNull { it?.confidence() })
                        finish(n, if (useCrop) "önizleme alanı ${r.width()}x${r.height()}" else "tüm ekran")
                    } catch (e: Exception) { finish(null, "hata: ${e.message}") }
                }
                override fun onFailure(errorCode: Int) {
                    // 16.12 kaydı (04:12:14): hata 3 (iki görüntü arası çok kısa; kayıt görüntüsüyle çakıştı), tekrar yoktu.
                    // 1,2 sn sonra bir kez daha denenir; yine olmazsa sürücüye sorulur.
                    if (ShotRetry.retry(errorCode, retried)) {
                        h.post {
                            Recorder.log(this@MartiAccessibilityService, "FOTO-KONTROL", "Ekran görüntüsü alınamadı ($errorCode), ${ShotRetry.DELAY_MS} ms sonra yeniden denenecek")
                            if (cover?.isShown == true) hideCoverFor(2500)
                            h.postDelayed({ shootForFaces(rect, finish, retried = true) }, ShotRetry.DELAY_MS)
                        }
                        return
                    }
                    finish(null, "ekran görüntüsü alınamadı ($errorCode)")
                }
            })
        } catch (e: Exception) { finish(null, "hata: ${e.message}") }
    }

    /** Perdede açık onay: araç fotoğrafı her zaman, selfie yüz bulunamadıysa. Yanlışsa yalnız "Yeniden çek". */
    private fun askPhotoConfirm(car: Boolean) {
        if (photoAsked) return
        photoAsked = true
        val v = PhotoCheck.verdict(car, photoFaces)
        val tag = if (car) "ARAÇ FOTO" else "SELFIE"
        cover?.closeSelfie()
        // 16.12 kaydı: Geri ile kaldırılmış perde onay paneline engel olmasın
        if (peekForPhoto) { peekForPhoto = false; peekUntil = 0L }
        val retake = Cover.Btn("Yeniden çek", null, Cover.GREEN) { photoRetake(car) }
        val mine = Cover.Btn("Kendim hallederim", null, Cover.GRAY) { photoGiveUp(car, "sen istedin") }
        if (v == PhotoCheck.Verdict.WRONG) {
            Recorder.log(this, tag, "Araç fotoğrafında yüz var: gönderilmedi, yeniden çekilecek")
            speaker?.say("Bu bir selfie, araç fotoğrafı lazım. Yeniden çek, arka kamerayla plakayı göster.", always = true)
            CarNotify.post(this, CarNotify.ID_JOB, "Bu bir selfie! Araç fotoğrafı (plaka) lazım. Yeniden çek.", important = true)
            cover?.openSelfie("Bu bir selfie!", "Martı ARAÇ fotoğrafı istiyor (plaka dahil). Gönderilmedi.", listOf(retake, mine), car = true)
            cover?.setPhotoWarning("Bu bir selfie! Araç fotoğrafı (plaka) lazım")
        } else if (car) {
            speaker?.say("Fotoğrafta plaka görünüyor mu? Görünüyorsa perdede gönder'e bas.", always = true)
            cover?.openSelfie("Araç fotoğrafı doğru mu?", "Plaka okunuyor ve aracın tamamı görünüyorsa gönder", listOf(
                Cover.Btn("Plakalı araç fotoğrafı, gönder", null, Cover.GREEN) { photoSendByDriver(car) }, retake))
        } else {
            speaker?.say("Selfie'de yüz göremedim. Doğruysa gönder'e bas.", always = true)
            cover?.openSelfie("Selfie doğru mu?", "Yüzün net görünüyorsa gönder", listOf(
                Cover.Btn("Selfie doğru, gönder", null, Cover.GREEN) { photoSendByDriver(car) }, retake))
        }
        refreshCover()
    }

    private fun photoSendByDriver(car: Boolean) {
        val ok = clickPhotoContinue(byDriver = true)
        Recorder.log(this, if (car) "ARAÇ FOTO" else "SELFIE", "Sürücü perdede onayladı: " + if (ok) "gönderildi" else "düğme bulunamadı")
        cover?.closeSelfie()
        if (!ok) { martiNeedsUser = true; peek() }
        refreshCover()
    }

    /** Yeniden çek: Martı'daki yeniden çekme düğmesi; yoksa Martı gösterilir, sürücü çeker. */
    private fun photoRetake(car: Boolean) {
        val tag = if (car) "ARAÇ FOTO" else "SELFIE"
        val r = martiRoot()
        val label = r?.let { root -> listOf("Yeniden çek", "Tekrar çek", "Yeniden Çek", "Fotoğrafı değiştir", "Fotoğraf Çek")
            .firstOrNull { clickByText(root, it, exact = true) } }
        Recorder.log(this, tag, "Yeniden çek: " + (label?.let { "'$it' basıldı" } ?: "düğme yok, Martı gösteriliyor"))
        runner.stop("$tag: yeniden çekilecek")
        cover?.closeSelfie()
        if (car) carFailedAt = System.currentTimeMillis() else selfieFailedAt = System.currentTimeMillis()
        martiNeedsUser = true
        peek()
        if (car) speaker?.say("Arka kamerayla aracın önünden, plaka görünecek şekilde çek.", always = true)
        refreshCover()
    }

    /** Ön/arka kamera geçişinde denenen yollar (kayıt için). */
    private val camSwitchTried = ArrayList<String>()
    private var camTreeSaved = 0L

    /** Kamera ağacı: her fotoğraf akışında en az bir kez (16.12 kaydı: 2. ve 3. denemede ağaç yoktu), sonra dakikada bir. */
    private fun saveCamTree() {
        val top = topPackage()
        val root = rootOf(top) ?: return
        val now = System.currentTimeMillis()
        if (!MartiScreen.isCamera(textsOf(root))) return
        if (camTreeSaved == 0L || now - camTreeSaved > 60_000) { camTreeSaved = now; Recorder.tree(this, root, top ?: "kamera", "kamera") }
    }

    private fun switchCamera(wantFront: Boolean, tag: String) {
        val top = topPackage()
        val root = rootOf(top) ?: return
        saveCamTree()
        val t = textsOf(root)
        val facing = MartiScreen.cameraFacing(t)
        if (facing == wantFront) return
        if (facing == null) {
            // Yön okunamıyorsa çevrilmez (doğru yöndeyken yanlışa çevirmemek için); ağaç kayıtta
            if ("yön okunamadı" !in camSwitchTried) camSwitchTried += "yön okunamadı"
            return
        }
        val node = findNodeBy(root) { n ->
            val txt = (n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")
            MartiScreen.isCameraSwitch(txt, n.viewIdResourceName, wantFront)
        }
        val step = camSwitchTried.size
        camSwitchAt = System.currentTimeMillis()
        // 16.12 kaydı (12:20:50): Samsung geçiş düğmesi erişilebilirlik tıklamasıyla çevirmedi, koordinat dokunuşu çevirdi.
        // Önce doğrudan dokunuş, sonra tıklama, en son kaydırma.
        when {
            node != null && step == 0 -> {
                val b = Rect(); node.getBoundsInScreen(b); tapAt(b, "kamera geçiş düğmesi")
                camSwitchTried += "dokunuş(${node.contentDescription ?: node.text ?: node.viewIdResourceName})"
            }
            node != null && step == 1 -> {
                val ok = clickNode(node)
                camSwitchTried += "düğme(${node.contentDescription ?: node.text ?: node.viewIdResourceName})" + if (ok) "" else " basılamadı"
            }
            else -> {
                // Samsung kamerasında önizlemede dikey kaydırma kamerayı çevirir
                val dm = resources.displayMetrics
                val x = dm.widthPixels / 2f
                val y = dm.heightPixels / 2f
                val path = Path().apply { moveTo(x, y - 300f); lineTo(x, y + 300f) }
                hideCoverFor(1200)
                dispatchGesture(GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 250)).build(), null, null)
                camSwitchTried += "kaydırma"
            }
        }
        Recorder.log(this, tag, "Kamera çevriliyor (${if (wantFront) "ön" else "arka"}): ${camSwitchTried.last()}")
    }
    private var selfieConfirmAt = 0L

    /**
     * Selfie ekranında kamerayı açan düğme: önce bilinen yazılar ("Fotoğraf Çek", "Selfie çek", "Kamerayı aç"…),
     * sonra kimliği kamera/fotoğraf olan tıklanabilir öğe. (15.12 20:30 kaydı: ikinci istekte düğme bulunamadı.)
     */
    private fun selfieCameraButton(r: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        MartiScreen.CAMERA_LABELS.firstNotNullOfOrNull { l -> findNode(r, l, exact = true)?.takeIf { MartiScreen.isCameraButtonLabel(l) } }
            ?: findNodeWhere(r) { MartiScreen.isCameraButtonLabel(it) }
            ?: findNodeBy(r) { n -> n.isClickable && n.isEnabled && MartiScreen.isCameraButtonId(n.viewIdResourceName) }

    /**
     * Selfie ya da araç fotoğrafı, perdeden çıkmadan:
     * Fotoğraf Çek → kamera (selfie: ön, araç: arka) → perdenin ortası şeffaflaşır →
     * selfie'de "Üç, iki, bir" ile kendiliğinden, araçta sen "Çek"e basınca → çekim →
     * Kullan → Devam Et / Yolculuğa Hazırım → (selfie'den sonra araç fotoğrafı istenirse o başlar) → Müsait.
     */
    private fun startPhoto(car: Boolean, reopen: Boolean = false) {
        val flowName = if (car) FLOW_CAR else FLOW_SELFIE
        val tag = if (car) "ARAÇ FOTO" else "SELFIE"
        // 16.12 kaydı: önceki selfie'nin Müsait yoklaması sürerken selfie yeniden istendi: Martı onu kabul etmedi
        if (!reopen && photoVerifyCar != null) {
            val prevCar = photoVerifyCar == true
            photoVerifyCar = null; photoVerifyGen++
            if (!car && !prevCar) {
                photoRejected("SELFIE")
                if (selfieBrakeAt > 0L) return   // döngü freni çekildi: yeni akış başlamaz
            }
        }
        // 16.12 kaydı: Geri akıştan hemen önce basıldı, 12 saatlik kaldırma yeni akışta selfie katmanını gizledi
        if (SelfieCover.clearPeekOnStart(System.currentTimeMillis() < peekUntil, reopen)) {
            peekUntil = 0L; peekForPhoto = false
            Recorder.log(this, "PERDE", "Fotoğraf akışı başladı: Geri ile kaldırma sona erdi")
        }
        if (car) carStartedAt = System.currentTimeMillis() else selfieStartedAt = System.currentTimeMillis()
        selfieShootReady = false
        martiNeedsUser = false
        photoFaces = null; photoChecked = false; photoAsked = false
        // 16.12 kaydı: kanıt bayrakları her akışta sıfırlanır; kamera ağacı her akışta en az bir kez kaydedilir
        photoTaken = false; photoSeen = false; photoDoneOk = false; camLostPending = false; camSwitchAt = 0L
        camTreeSaved = 0L
        if (!reopen) photoReopens = 0
        camSwitchTried.clear()
        // 15.12 02:55 kaydı: araç fotoğrafı uyarısı gizli modda sessiz kaldı, sürücü selfie sandı. Araç fotoğrafı
        // isteği her zaman sesli söylenir, araç ekranına da gider ve tekrarlanır.
        if (car) carPhotoAlert() else if (!reopen) speaker?.say("Martı selfie istiyor. Ben hallediyorum, telefona bak.")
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
        val selfieButtons = {
            listOf(
                Cover.Btn("Şimdi çek", null, Cover.GREEN) { selfieShootReady = true },
                Cover.Btn("Kendim çekerim", null, Cover.GRAY) { photoGiveUp(false, SelfieProof.WHY_DRIVER) },
            )
        }
        /** Martı'nın onay ekranı görüldüyse kanıt bayrağı kalkar. */
        fun proof(t: List<String>): List<String> {
            if (SelfieProof.isEvidence(t)) { photoSeen = true; photoTaken = true }
            return t
        }
        /**
         * 16.12 kaydı: kamera fotoğrafsız kapandı, akış bunu başarı saydı. Kapanma kaydedilir; selfie'de bir kez
         * "Fotoğraf Çek"e yeniden basılır (akış baştan), yoksa bırakılır. Fotoğrafsız bitişte "tamam" denmez.
         */
        fun lost(step: String): Boolean {
            val m = proof(mt())
            if (!SelfieProof.cameraLost(MartiScreen.isCamera(camTexts()), martiTop(), photoTaken, m)) return false
            if (camLostPending) return true
            camLostPending = true
            val now = System.currentTimeMillis()
            Recorder.log(this, tag, SelfieProof.lostNote(step, if (camSwitchAt > 0L) now - camSwitchAt else null, topPackage()))
            val canShoot = MartiScreen.isSelfieIntroShoot(m) || (martiRoot()?.let { selfieCameraButton(it) } != null && isRequest(m))
            h.post {
                if (!runner.isRunning(flowName)) return@post
                when (SelfieProof.onLost(car, photoReopens, canShoot)) {
                    SelfieProof.Lost.REOPEN -> {
                        photoReopens++
                        Recorder.log(this, tag, "Kamera yeniden açılıyor (Fotoğraf Çek)")
                        startPhoto(car, reopen = true)
                    }
                    SelfieProof.Lost.GIVE_UP -> photoGiveUp(car, "kamera fotoğrafsız kapandı ($step)")
                }
            }
            return true
        }
        val steps = listOf(
            Step("Kamerayı aç",
                ready = { val t = camTexts(); isRequest(t) || MartiScreen.isCamera(t) },
                act = {
                    // 16.12 kaydı: selfie katmanı ancak "Hazırlan"da açılıyordu; akış başlar başlamaz açılır
                    if (!car) { cover?.openSelfie("Selfie", "Kamera açılıyor…", selfieButtons()); refreshCover() }
                    val r = martiRoot()
                    val t = textsOf(r)
                    if (r != null && !MartiScreen.isCamera(t)) {
                        val ok = clickByText(r, "Fotoğraf Çek", exact = true) ||
                            (!car && selfieCameraButton(r)?.let { clickNode(it) } == true) ||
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
                done = { MartiScreen.isCamera(camTexts()).also { if (it) saveCamTree() } },
                readyMs = 6000, doneMs = 5000, tries = 3),
            // Sürücü: otomatik selfie'de kamera arka kamerayla açılıyordu, elle ön kameraya geçiyordu. Kamera ağacı kayda
            // alınır; geçiş düğmesine önce doğrudan dokunulur, olmazsa tıklama, o da olmazsa önizlemede dikey kaydırma.
            Step(if (car) "Arka kamera" else "Ön kamera",
                act = { switchCamera(wantFront, tag) },
                // 16.12 kaydı: kamera kapanınca yön "okunamadı" (null) sayılıp geçiliyordu; kamera yoksa geçilmez
                done = {
                    val t = camTexts()
                    if (lost(if (car) "Arka kamera" else "Ön kamera")) false
                    else SelfieProof.facingDone(MartiScreen.isCamera(t), MartiScreen.cameraFacing(t), wantFront)
                },
                doneMs = 2500, tries = 3, optional = true,
                onSkip = { Recorder.log(this, tag, "Kamera ${if (wantFront) "ön" else "arka"} yöne çevrilemedi (${camSwitchTried.joinToString(", ")})") }),
            Step("Kamera yönü", quick = true, act = {
                val f = MartiScreen.cameraFacing(camTexts())
                Recorder.log(this, tag, "Kamera yönü: " + when (f) { true -> "ön"; false -> "arka"; null -> "okunamadı" } +
                    (if (camSwitchTried.isNotEmpty()) " · denenen: ${camSwitchTried.joinToString(", ")}" else ""))
            }),
            Step("Hazırlan",
                act = {
                    if (car) {
                        cover?.openSelfie("ARAÇ fotoğrafı · selfie değil", "Arka kamera · plaka net, aracın tamamı kadrajda olsun", listOf(
                            Cover.Btn("Çek", null, Cover.GREEN) { countdown() },
                            Cover.Btn("Kendim çekerim", null, Cover.GRAY) { photoGiveUp(true, SelfieProof.WHY_DRIVER) },
                        ))
                    } else {
                        cover?.openSelfie("Selfie", "Telefona bak, yüzün ortada olsun", selfieButtons())
                        h.postDelayed({ if (runner.isRunning(flowName)) countdown() }, 1500)
                    }
                    refreshCover()
                },
                // Araçta kameranın kendi deklanşörüne basarsan da olur: onay ekranı gelince geçer
                done = {
                    val m = proof(mt())
                    if (car && (MartiScreen.isPhotoConfirm(m) || MartiScreen.isPhotoContinue(m))) true
                    else if (lost("Hazırlan")) false
                    else selfieShootReady
                },
                doneMs = if (car) 240_000 else 15_000, tries = 1),
            Step("Çek",
                act = {
                    if (MartiScreen.isCamera(camTexts())) {
                        val n = cameraShutter()
                        if (n != null && clickNode(n)) { photoTaken = true; Recorder.log(this, tag, "Deklanşöre basıldı") }
                        else Recorder.log(this, tag, "Deklanşör bulunamadı")
                    }
                },
                // 16.12 kaydı: '|| !isCamera' deklanşörsüz geçiyordu. Kamera yoksa yalnız fotoğraf çekildiyse geçilir.
                done = {
                    val t = proof(camTexts())
                    when {
                        MartiScreen.isPhotoConfirm(t) || MartiScreen.isPhotoContinue(t) || photoSeen -> true
                        lost("Çek") -> false
                        else -> photoTaken && !MartiScreen.isCamera(t)
                    }
                },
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
                    val t = proof(textsOf(r))
                    // 16.12 kaydı: ana ekran yalnız fotoğraf çekildiyse sayılır
                    SelfieProof.advanced(t, photoTaken) ||
                        (MartiScreen.isPhotoConfirm(t) && r?.let { findNode(it, "Kullan", exact = true) }?.isEnabled == true)
                },
                act = {
                    martiRoot()?.let { r ->
                        if (MartiScreen.isPhotoConfirm(textsOf(r)) && clickByText(r, "Kullan", exact = true))
                            Recorder.log(this, tag, "Kullan'a basıldı")
                    }
                },
                // Boş ya da ara ekran "bitti" sayılmaz (13.12 19:44 kaydı: akış hiçbir düğmeye basmadan geçti)
                done = { SelfieProof.advanced(proof(mt()), photoTaken) },
                readyMs = 30_000, doneMs = 5000, tries = 4),
            // 15.12 02:56 kaydı: araç fotoğrafı yerine selfie çekildi, asistan "Yolculuğa Hazırım"a kendisi bastı.
            // Önizlemede yüz aranır ([PhotoCheck]); araç fotoğrafı asla kendiliğinden gönderilmez.
            Step("Fotoğraf kontrolü",
                ready = { SelfieProof.advanced(proof(mt()), photoTaken) },
                act = {
                    if (MartiScreen.isPhotoContinue(mt())) checkPhoto(car) { f -> photoFaces = f; photoChecked = true }
                    // 16.12 kaydı: ana ekranda kontrol yalnız fotoğraf çekildiyse tamam sayılır
                    else photoChecked = photoTaken
                },
                done = { photoChecked },
                readyMs = 10_000, doneMs = 8000, tries = 1, optional = true,
                onSkip = { photoChecked = true; Recorder.log(this, "FOTO-KONTROL", "Kontrol zamanında bitmedi: sürücü onaylayacak") }),
            // Selfie'den sonra "Devam Et" gelir: yalnız yüz bulunduysa kendiliğinden basılır
            Step("Devam Et",
                ready = { SelfieProof.advanced(proof(mt()), photoTaken) },
                act = { if (PhotoCheck.verdict(car, photoFaces) == PhotoCheck.Verdict.SEND) clickPhotoContinue() },
                // Düğme yükleme sürerken pasif olabilir: kısa aralıklarla yeniden denenir
                done = { val t = mt(); PhotoCheck.verdict(car, photoFaces) != PhotoCheck.Verdict.SEND || (t.isNotEmpty() && !MartiScreen.isPhotoContinue(t)) },
                readyMs = 10_000, doneMs = 1500, tries = 8, optional = true),
            // Araç fotoğrafı her zaman, selfie yüz bulunamadıysa: sürücü perdede açıkça onaylar ya da yeniden çeker
            Step("Sürücü onayı",
                ready = { true },
                act = { if (MartiScreen.isPhotoContinue(mt())) askPhotoConfirm(car) },
                done = { val t = mt(); !MartiScreen.isPhotoContinue(t) && (t.isNotEmpty() || !photoAsked) },
                doneMs = 300_000, tries = 1, optional = true,
                onSkip = { photoGiveUp(car, "onay gelmedi") }),
            // 16.12 kaydı: "Selfie tamam" yalnız fotoğraf çekildiyse ve Martı onu kabul ettiyse: Yolculuğa Hazırım'dan sonra
            // ana ekran ~3 sn kesintisiz kalmalı (selfie penceresi geri açılmamalı). Müsait yalnız ekrandan okununca yazılır.
            Step("Müsait",
                ready = { val t = mt(); photoTaken && (MartiScreen.isHome(t) || MartiScreen.isCarPhotoRequest(t)) },
                settleMs = if (car) 0L else SelfieAccept.SETTLE_MS,
                readyMs = 8000, optional = true,
                act = {
                    val t = mt()
                    if (!car && MartiScreen.isCarPhotoRequest(t)) {
                        Recorder.log(this, tag, "Selfie tamam, sırada araç fotoğrafı")
                    } else {
                        if (MartiScreen.statusOf(t) != true) martiRoot()?.let { r ->
                            if (clickByText(r, "Müsait", exact = true)) {
                                statusSetAt = System.currentTimeMillis()
                                Recorder.log(this, tag, "Fotoğraf sonrası Müsait'e basıldı")
                            }
                        }
                        photoDoneOk = true
                    }
                },
                onSkip = {
                    val t = mt()
                    if (!car && SelfieAccept.rejected(t)) photoRejected(tag)
                    else Recorder.log(this, tag, "Fotoğraf sonrası ana ekran oturmadı: tamam denmedi")
                }),
            // 16.12 kaydı: "Müsait okundu" adımı akışı 8 sn açık tutuyordu (teklif tam perdede, teklif takibi bekliyordu).
            // Akış burada biter; Müsait'in ekrandan okunması ve "tamam" sesi akış dışı yoklamadadır (bkz. [verifyAfterPhoto]).
            Step("Bildir", quick = true, act = { if (photoDoneOk) verifyAfterPhoto(car) }),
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

    /**
     * Fotoğraf akışı bittikten sonra Müsait yalnız ekrandan okununca yazılır; selfie penceresi geri açılırsa Martı kabul
     * etmemiştir. Akış açık kalmadığı için gelen teklif normal yoldan (yan kart, otomatik kabul) işlenir.
     */
    private fun verifyAfterPhoto(car: Boolean) {
        photoVerifyCar = car
        val g = ++photoVerifyGen
        fun tick(n: Int) {
            if (g != photoVerifyGen) return
            val tag = if (car) "ARAÇ FOTO" else "SELFIE"
            val t = mt()
            when (SelfieAccept.verify(car, t, n)) {
                SelfieAccept.Verify.WAIT -> h.postDelayed({ tick(n + 1) }, SelfieAccept.VERIFY_EVERY_MS)
                SelfieAccept.Verify.REJECTED -> { photoVerifyCar = null; photoRejected(tag) }
                SelfieAccept.Verify.AVAILABLE -> {
                    photoVerifyCar = null
                    Recorder.log(this, tag, if (car) "Araç fotoğrafı tamam" else "Selfie tamam")
                    available = true; statusSetAt = System.currentTimeMillis()
                    speaker?.say(SelfieAccept.speech(car, true))
                }
                SelfieAccept.Verify.UNREAD -> {
                    photoVerifyCar = null
                    Recorder.log(this, tag, "Müsait ekranda okunamadı")
                    Recorder.log(this, tag, (if (car) "Araç fotoğrafı tamam" else "Selfie tamam") + " · Müsait ekranda okunmadı")
                    speaker?.say(SelfieAccept.speech(car, null))
                }
            }
        }
        h.postDelayed({ tick(1) }, SelfieAccept.VERIFY_EVERY_MS)
    }

    /** 16.12 kaydı: Martı selfie'yi kabul etmedi (pencere geri açıldı): kayıt + başarısız deneme. */
    private fun photoRejected(tag: String) {
        Recorder.log(this, tag, "Martı selfie'yi kabul etmedi: selfie penceresi geri açıldı")
        if (noteSelfieFail()) selfieBrake(alreadySaid = false)
    }

    /** Başarısız selfie akışını sayar; döngü freni çekilmeliyse true. */
    private fun noteSelfieFail(): Boolean {
        val now = System.currentTimeMillis()
        selfieFails = SelfieLoop.add(selfieFails, now)
        return SelfieLoop.brake(selfieFails, now)
    }

    /**
     * 16.12 kaydı: Martı selfie'yi üç kez açtı, akış her seferinde yeniden başladı. 10 dk'da 2 başarısız akıştan sonra
     * otomatik selfie durur; sürücüye söylenir (gizli/sessiz modda da araç kartı ve perde notu).
     */
    private fun selfieBrake(alreadySaid: Boolean) {
        val now = System.currentTimeMillis()
        selfieBrakeAt = now
        selfieFailedAt = now
        martiNeedsUser = true
        Recorder.log(this, "SELFIE", "Döngü freni: ${SelfieLoop.WINDOW_MS / 60_000} dk içinde ${selfieFails.size} başarısız selfie, otomatik selfie durdu")
        if (!alreadySaid) speaker?.say(SelfieLoop.SPEECH)
        CarNotify.post(this, CarNotify.ID_JOB, SelfieLoop.CARD, important = true)
        sayStatus(SelfieLoop.NOTE)
        refreshCover()
    }

    private fun photoGiveUp(car: Boolean, why: String) {
        val seen = photoSeen
        runner.stop("${if (car) "araç fotoğrafı" else "selfie"}: $why")
        cover?.closeSelfie()
        if (car) carFailedAt = System.currentTimeMillis() else selfieFailedAt = System.currentTimeMillis()
        Recorder.log(this, if (car) "ARAÇ FOTO" else "SELFIE", "Otomatik çekim bırakıldı: $why")
        speaker?.say(if (car) "Araç fotoğrafını kendin çek. Martı'yı gösteriyorum." else "Selfie'yi kendin çek. Martı'yı gösteriyorum.")
        martiNeedsUser = true
        // 16.12 kaydı: fotoğrafsız biten selfie akışı döngü freninde sayılır
        if (SelfieProof.countsAsFail(car, seen, why) && noteSelfieFail()) selfieBrake(alreadySaid = true)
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
            carPhotoAlert()
        }
        refreshCover()
    }

    /** Perdeden Meşgul / Müsait. */
    private fun startSetAvailable(target: Boolean, retry: Boolean = false) {
        // v0.9.43 hızlı temizlik: temizlik sürerken / uykuda (gecikmeyle kurulmuş) durum değişikliği yapılmaz
        if (cleaning || prefs.sleeping) {
            cleanLog("Durum değişikliği yapılmadı (${if (target) "Müsait" else "Meşgul"}): temizlik / uyku sürüyor")
            return
        }
        if (photoRunning()) {
            Recorder.log(this, "ASISTAN", "Durum değişikliği bekletildi: ${runner.current} sürüyor (bitince Müsait olunur)")
            return
        }
        if (!target) availableRetryUntil = 0L
        busyByDriverAt = if (target) 0L else System.currentTimeMillis()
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
            // v0.9.43 (gizli Martı): soğuk açılışta Martı tanınmayan bir ekranda kaldıysa (giriş, izin penceresi,
            // zorunlu güncelleme) akış "Ana ekran"da düşer. Eskiden yalnız kayda yazılıyordu; artık sürücüye söylenir
            // ve perde kaldırılır (martiNeedsUser).
            val stuck = martiStuckOnUnknown()
            if (stuck) {
                martiNeedsUser = true
                Recorder.log(this, "ASISTAN", "Martı tanınmayan bir ekranda: perde kaldırıldı, sürücüye bildirildi")
                speaker?.say("Martı senden bir şey istiyor. Martı'yı gösteriyorum.")
                sayStatus("Martı senden bir şey istiyor")
                peek()
            }
            if (target && !retry) {
                // Martı geç açıldı: ana ekran (Meşgul/Müsait) görünür görünmez bir kez daha dene
                availableRetryUntil = System.currentTimeMillis() + 60_000
                Recorder.log(this, "ASISTAN", "Müsait: ana ekran gelince yeniden denenecek")
            } else if (stuck) {
                availableRetryUntil = 0L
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


    /**
     * Perdeden "N. durak": Martı'da "N. Adresteyim"e basılır, "N. Durağa ulaştığını onaylıyor musun?" penceresinde Evet.
     * Yalnız sürücü perdeden basınca çalışır; asistan durağı kendiliğinden onaylamaz.
     */
    private fun startStopArrive() {
        if (runner.isRunning(FLOW_STOP)) return
        val n = job.stop
        if (n <= 0) return
        fun passed() = phase != Tracker.Phase.DROPOFF || mt().let { MartiScreen.isTripSheet(it) && MartiScreen.stopButtonNo(it) != n }
        runner.start(Flow(FLOW_STOP, 4, sheetSteps() + listOf(
            Step("$n. Adresteyim",
                act = {
                    val r = martiRoot() ?: return@Step
                    val node = findNodeWhere(r) { MartiScreen.stopNo(it) == n }
                    if (node != null && !clickNode(node)) swipeNode(node, "$n. Adresteyim")
                },
                done = { MartiScreen.isStopConfirm(mt()) || passed() },
                doneMs = 3000, tries = 2),
            Step("Evet",
                ready = { MartiScreen.isStopConfirm(mt()) || passed() },
                act = { martiRoot()?.let { if (MartiScreen.isStopConfirm(textsOf(it))) clickByText(it, "Evet", exact = true) } },
                done = { !MartiScreen.isStopConfirm(mt()) }, doneMs = 3000, tries = 2),
        ), onFail = { s ->
            speaker?.say("Durak düğmesini bulamadım. Martı'dan sen onayla.")
            Recorder.log(this, "ASISTAN", "Durak akışı durdu: $s")
            peek()
        }), force = true)
    }

    private var martiMissingSaidAt = 0L

    /** Martı önde ama tanınan hiçbir ekranında değil (giriş, izin penceresi, güncelleme zorunluluğu...). */
    private fun martiStuckOnUnknown(): Boolean {
        if (!martiTop() || phase != Tracker.Phase.NONE) return false
        val t = mt()
        return t.isNotEmpty() && !MartiScreen.isHome(t) && !MartiScreen.isSplash(t) && !isSelfieish(t) &&
            !MartiScreen.isCarPhotoRequest(t) && !MartiScreen.isUnratedCard(t) && OfferParser.parse(t) == null
    }

    private fun bringMarti() {
        martiLaunchAt = System.currentTimeMillis()
        launch(prefs.martiPackage, "Martı")
    }

    /** Navigasyon sürerken gelen teklif bitince Haritalar'a geri döner. */
    private fun backToMaps() {
        h.removeCallbacks(backToMapsTimeout)
        if (!backToMapsPending) return
        backToMapsPending = false
        if (runner.busy || (restOnCover() && !restOnMaps())) return
        if (System.currentTimeMillis() - lastMapsNavAt > 10 * 60_000) return
        if (topPackage() == MAPS) return
        launch(MAPS, "Haritalar")
    }

    private fun launch(p: String, name: String) {
        // v0.9.43 hızlı temizlik: uykuda (temizlik modu) asistan hiçbir uygulamayı öne almaz; temizliğin kendi
        // adımları (Meşgul için Martı, navigasyon için Haritalar) hariç
        if (!Sleep.allowed(Sleep.Act.LAUNCH, prefs.sleeping, cleanLaunch)) {
            cleanLog("Uykuda $name öne alınmadı")
            return
        }
        if (lightHidden) endLight("asistan $name uygulamasını öne aldı")
        val i = packageManager.getLaunchIntentForPackage(p) ?: run {
            Recorder.log(this, "ASISTAN", "$name açılamadı: $p yüklü değil ya da bulunamadı")
            // v0.9.43 (gizli Martı): eskiden yalnız kayda yazılıyordu. Martı bulunamıyorsa sürücüye sesli ve yazılı
            // söylenir (dakikada en çok bir kez). Güvenli Klasör ayrı profildir, oradaki uygulama açılamaz.
            val now = System.currentTimeMillis()
            if (p == prefs.martiPackage && !cleaning && now - martiMissingSaidAt > 60_000) {
                martiMissingSaidAt = now
                speaker?.say(MARTI_MISSING)
                sayStatus(MARTI_MISSING)
            }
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
        // Panelin kendi sınırlarına göre: pencere kayarak gelirken ekranın yarısı yanıltır (bkz. MartiScreen.inRightHalf)
        val sr = Rect(); sheet.getBoundsInScreen(sr)
        val out = ArrayList<AccessibilityNodeInfo>()
        for (i in 0 until sheet.childCount) {
            val c = sheet.getChild(i) ?: continue
            val r = Rect(); c.getBoundsInScreen(r)
            if (c.isClickable && c.text.isNullOrBlank() && c.contentDescription.isNullOrBlank() &&
                MartiScreen.inRightHalf(r.left, sr.left, sr.right)) out += c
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
        // Yolcu bu numaradan geri ararsa reddedilmez, cevaplanır
        if (phase == Tracker.Phase.PICKUP && !Chat.isMartiLine(number, prefs.martiLine)) passengerPhones += number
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

    /** Yakında bir perde yenilemesi kurulu mu (o zamanın bitişi). Kuruluysa yeni istek onu ertelemez. */
    private var coverDueAt = 0L

    // v0.9.13: eskiden her ekran olayı 250 ms'lik beklemeyi baştan başlatıyordu. Teklif ekranındaki sayaç ~220 ms'de bir
    // olay ürettiği için bekleme hiç dolmuyor, teklif perdeye geç düşüyordu. Artık kurulu yenileme ertelenmez:
    // perde, olaylar sürerken de en geç COVER_MS'de bir yenilenir.
    private fun scheduleCover() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now < coverDueAt) return
        coverDueAt = now + COVER_MS
        h.removeCallbacks(coverRefresh)
        h.postDelayed(coverRefresh, COVER_MS)
    }

    /** Perdeyi kaldırır; baloncuğa basınca geri gelir. */
    private fun peek() {
        peekUntil = System.currentTimeMillis() + PEEK_MS
        // 16.12 kaydı: selfie sırasında Geri'ye basıldı, 12 saatlik kaldırma yüzünden selfie paneli hiç görünmedi.
        // Akış sürerken kaldırma yalnız akış süresince geçerli (bkz. [onFlowEnd]).
        if (photoRunning()) peekForPhoto = true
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

    /** Telefon çalıyor (gelen arama henüz açılmadı). */
    private fun ringing(): Boolean = try {
        (getSystemService(AUDIO_SERVICE) as AudioManager).mode == AudioManager.MODE_RINGTONE
    } catch (_: Exception) { false }

    private fun refreshCover() {
        coverDueAt = 0L
        val c = cover ?: return
        val now = System.currentTimeMillis()
        if (Features.MARTI_AUTOMATION && KeepAwakeService.running) tidyWatch(now)
        val top = topPackage()
        val shift = KeepAwakeService.running
        val selfieOn = photoRunning()
        // v0.9.12: perde tek kurala bağlı. Asistanın kullandığı her ekranın üstünde durur: Martı, Haritalar, telefon /
        // arama ekranı, WhatsApp (asistan yazarken), selfie kamerası. Böylece uygulamalar altta değişirken perde kıpırdamaz.
        // Kalktığı durumlar: sen kaldırdıysan (perdeye dokunup alttakini göster / Harita düğmesi; baloncukla geri gelir),
        // telefon çalıyorsa (aramayı açabilmen için) ve Martı senin görmen gereken bir ekran gösteriyorsa.
        if (userMapsAt > 0 && prefs.matchesPackage(top) && now - userMapsAt > 3000) userMapsAt = 0L
        val topOk = prefs.matchesPackage(top) ||
            (top == MAPS && userMapsAt == 0L) ||
            (isCallScreen(top) && !ringing()) ||
            (selfieOn && top != null && top.contains("camera", true))
        // 16.12 kaydı: kamera açıkken tam (opak) perde 3-4 sn kameranın üstünde kaldı. Kamera üstteyken yalnız selfie katmanı.
        val camBlock = SelfieCover.blocksFullCover(selfieOn, top != null && top.contains("camera", true), c.selfieOpen)
        // v0.9.33: iş yokken gelen teklifte perde açılmaz, teklif yan kartta (KABUL ET / REDDET); perde iş kabul edilince
        // açılır. İş yokken perdeyi baloncuk getirir. Kart kapalıysa (baloncuk ayarı) eskisi gibi perde açılır.
        val offerOnCard = prefs.bubble && phase == Tracker.Phase.NONE && offerVisible && skippedKey != lastOfferKey
        val idleBlocked = prefs.bubble && phase == Tracker.Phase.NONE && !selfieOn && (offerOnCard || !coverIdleOk)
        // v0.9.43 hızlı temizlik: temizlik sürerken, uykuda ve hafif temizlikten sonra perde / baloncuk gizli kalır
        val hiddenByClean = cleaning || lightHidden || prefs.sleeping
        val want = Features.MARTI_AUTOMATION && prefs.cover && shift && !hiddenByClean &&
            now >= peekUntil && now >= coverSuppressUntil && !martiNeedsUser && topOk && !idleBlocked && !camBlock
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
                if (shift) CarPanel.fromCover(coverState(now, top), carToday(now),
                    cover?.week?.let { "${Earnings.money(it.net)} net · ${it.jobsDone} iş" } ?: "") else CarPanel.Info()
            )
        }

        // Baloncuk: perde kapalıyken görünür (basınca perde geri gelir)
        if (prefs.bubble && shift && !c.isShown && !hiddenByClean) {
            bubble?.show()
            val card = if (offerVisible && skippedKey != lastOfferKey) offerCard(now) else null
            if (card != null) bubble?.showOffer(card) else bubble?.collapse()
            if (phase == Tracker.Phase.NONE && !offerVisible) showIdle()
        } else { bubble?.collapse(); bubble?.hide() }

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

    /** Kalan mesafe: Haritalar'ın gösterdiği (bu bacağın navigasyonundan, son 1 dk), yoksa Martı'nın yazdığı. */
    private fun distanceText(): String? {
        val now = System.currentTimeMillis()
        val since = if (phase == Tracker.Phase.DROPOFF) maxOf(pickedUpAt, navStartedAt) else job.navAt
        val km = (if (since > 0L) Nav.freshKm(since, now, 60_000) else null) ?: return legKm?.let { "${fmtKm(it)} km" }
        return if (km < 1.0) "${(km * 100).roundToInt() * 10} m" else "${fmtKm(km)} km"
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

    /** Yan karttaki teklif: ücret, km, net, yolcu uzaklığı, otomatik kabul geri sayımı ya da neden yapılmadığı. */
    private fun offerCard(now: Long): Bubble.Card? {
        val v = offerVerdict ?: return null
        val color = when (v.level) {
            Verdict.Level.GOOD -> Ui.SUCCESS
            Verdict.Level.OK -> Ui.WARNING
            Verdict.Level.BAD -> Ui.DANGER
        }
        // 16.12 kaydı: bekleme teklifin kalan süresine göre kısalabilir; geri sayım gerçek beklemeye göre
        val total = (acceptAt - acceptSetAt).coerceAtLeast(1L).toDouble()
        val left = (acceptAt - now).toDouble().coerceAtLeast(0.0)
        val pick = v.offer.pickupKm
        val far = pick != null && prefs.maxPickupKm > 0f && pick > prefs.maxPickupKm
        val note = when {
            pendingAccept != null -> "Otomatik kabul: ${Math.ceil(left / 1000).toInt()} sn · REDDET ile vazgeç"
            offerMultiStop -> "Çoklu durak: mesafe belirsiz, kararı sen ver"
            offerNoAuto != null -> "Otomatik kabul yok: $offerNoAuto"
            !prefs.autoAccept -> "Otomatik kabul kapalı"
            else -> ""
        }
        return Bubble.Card(
            caption = if (offerQueued) "Sıradaki teklif" else "Yeni teklif",
            fare = "₺${v.offer.fareTl.roundToInt()}",
            level = v.label().uppercase(Locale("tr", "TR")),
            color = color,
            line = "${Verdict.fmtKm(v.offer.totalKm)} km · ${v.tlPerKm.roundToInt()} TL/km · net ₺${v.netTl.roundToInt()}",
            pickup = pick?.let { "Yolcu ${Verdict.fmtKm(it)} km uzakta" + (v.offer.tripKm?.let { t -> " · yolculuk ${Verdict.fmtKm(t)} km" } ?: "") } ?: "",
            pickupWarn = far,
            note = note,
            noteWarn = pendingAccept == null && note.isNotBlank(),
            countdown = if (pendingAccept != null) (left / total).toFloat().coerceIn(0f, 1f) else null,
        )
    }

    private fun coverState(now: Long, top: String?): Cover.State {
        val today = todayLine(now)
        val queuedLine = if (queuedSet) "Sıradaki: " + listOfNotNull(
            queued?.offer?.fareTl?.let { "₺${it.roundToInt()}" }, queuedAddr.ifBlank { null }
        ).joinToString(" · ") else ""
        val rejectedLines = callGuard?.rejected?.toList() ?: emptyList()
        val extra = (listOf(queuedLine).filter { it.isNotBlank() } + rejectedLines).joinToString("\n")
        val chat = if (phase != Tracker.Phase.NONE) chatLog.takeLast(4) else emptyList()   // perde ekran boyuna göre 2–4 satır gösterir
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
            // Günün neti Martı payını zaten bütün olarak düşüyor: teklifin katkısı yalnız ücret − yakıt (paket payı iki kez düşülmesin)
            val offerNet = v.offer.fareTl - v.fuelTl
            val offerMin = v.offer.totalMin
            val pick = lastOfferLegs.getOrNull(0)
            val drop = lastOfferLegs.getOrNull(1)
            return Cover.State(
                caption = if (offerQueued) "Sıradaki teklif" else "Yeni teklif",
                big = "₺${v.offer.fareTl.roundToInt()}",
                bigColor = color,
                lines = listOfNotNull(
                    if (offerMultiStop) "ÇOKLU DURAK · en az ${Verdict.fmtKm(v.offer.totalKm)} km · gerçek mesafe belirsiz"
                    else "${Verdict.fmtKm(v.offer.totalKm)} km · ${v.tlPerKm.roundToInt()} TL/km",
                    pick?.let { "Alış: ${it.short}" + (v.offer.pickupKm?.let { k -> " · ${Verdict.fmtKm(k)} km" } ?: "") },
                    drop?.let { (if (offerMultiStop) "Son varış: " else "Varış: ") + it.short },
                ),
                headNote = when {
                    note.isNotBlank() -> note
                    offerMultiStop -> "Çoklu durak: kararı sen ver"
                    offerNoAuto != null -> "Otomatik kabul yok: $offerNoAuto"
                    else -> ""
                },
                verdict = v.label(), offerNet = offerNet, offerMin = offerMin,
                glance = Cover.OfferGlance(
                    level = v.level, netTl = v.netTl, fareTl = v.offer.fareTl, km = v.realKm,
                    netPerKm = v.netPerKm, minNetPerKm = prefs.minNetPerKm.toDouble(), goodNetPerKm = prefs.goodNetPerKm.toDouble(),
                    pickupKm = v.offer.pickupKm, tripKm = v.offer.tripKm, pickupFar = v.pickupTooFar,
                    countdown = if (pendingAccept != null) {
                        // 16.12 kaydı: bekleme teklifin kalan süresine göre kısalabilir; çubuk gerçek beklemeye göre
                        val total = (acceptAt - acceptSetAt).coerceAtLeast(1L) / 1000.0
                        (left / total).toFloat().coerceIn(0f, 1f)
                    } else null,
                    kmAdjusted = v.kmAdjusted, multiStop = offerMultiStop,
                ),
                cardButtons = listOf(
                    Cover.Btn("Kabul et", Ico.Kind.CHECK, Cover.GREEN) { userAccept() },
                    Cover.Btn("Reddet", Ico.Kind.CLOSE, Cover.GRAY) { userSkip() },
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
            running == FLOW_STOP -> "Durak onaylanıyor…"
            running == FLOW_CODE -> "Kod giriliyor…"
            running == FLOW_MSG -> "Yolcuya yazılıyor…"
            running == FLOW_ROUTE -> "Yol tarifi alınıyor…"
            running == FLOW_CALL -> "Yolcu aranıyor…"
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
                headNote = (if (routeOwner.manual) "" else listOfNotNull(etaText(), distanceText()).joinToString(" · ")).ifBlank { "Yolda" },
                big = who.ifBlank { "Yolcu" },
                lines = listOfNotNull(
                    // v0.9.11: yolcuya giderken de işin tutarı görünsün
                    (tripFare ?: offerVerdict?.offer?.passengerTl)?.let { "Tutar: ₺${it.roundToInt()}" },
                    pickupShort.ifBlank { null }?.let { "Alış: $it" },
                    dropShort.ifBlank { null }?.let { "Varış: $it" },
                ),
                cardButtons = listOf(Cover.Btn("İşi iptal et", Ico.Kind.CLOSE, Cover.GRAY) { openCancelPicker() }),
                cancelable = true,
                chat = chat,
                note = flowNote.ifBlank {
                    when {
                        job.routeWarn.isNotBlank() -> "Rota uyuşmuyor: ${job.routeWarn}"
                        arrived -> "Adresteyim gönderildi · kod için Kod'a bas"
                        routeOwner.manual -> "Rota sende · varınca Adresteyim'e sen bas"
                        job.awaitNav?.needNotif == false -> "Rota hazır · Başla'ya basınca yolcuya haber verilecek"
                        job.waitFrom > 0L -> "Yolcuya yazıldı, cevap bekleniyor"
                        job.arriveWait -> "${AutoCall.ARRIVE_M.toInt()} m kala Adresteyim'e basılacak · istersen sen bas"
                        job.navAt > 0L -> "${prefs.arriveMeters.roundToInt()} m kala (Haritalar'a göre) yolcuya haber verilecek"
                        else -> ""
                    }
                },
                shortcuts = listOf(
                    Cover.Btn("Ara", Ico.Kind.PHONE) { startCallNow() },
                    Cover.Btn("Yol tarifi", Ico.Kind.NAV) { askRoute() },
                    Cover.Btn(if (arrived) "Kod" else "Adresteyim", Ico.Kind.KEYPAD, Cover.GREEN) { onCodeButton() },
                    mapsBtn,
                ),
                today = today, extra = extra,
            )
            Tracker.Phase.DROPOFF -> Cover.State(
                caption = if (job.stop > 0) "Yolcu araçta · ${job.stop}. durağa" else "Yolcu araçta",
                headNote = listOfNotNull(etaText()?.let { "Varış $it" }, distanceText()).joinToString(" · ").ifBlank { "Yolda" },
                big = who.ifBlank { "Yolculuk" },
                lines = listOfNotNull(dropShort.ifBlank { null }?.let { (if (job.stop > 0) "${job.stop}. durak: " else "Varış: ") + it },
                    tripFare?.let { "Tutar: ₺${it.roundToInt()}" }),
                pay = activeJobId()?.let { payLine(it, tripFare).first } ?: "",
                payColor = activeJobId()?.let { payLine(it, tripFare).second } ?: Cover.FG,
                cardButtons = activeJobId()?.let { cashButtons(it, tripFare) } ?: emptyList(),
                note = flowNote.ifBlank { if (routeOwner.manual) "Rota sende" else "" },
                chat = chat,
                shortcuts = listOf(
                    Cover.Btn("Yol tarifi", Ico.Kind.NAV) { askRoute() },
                    // Çok durakta Bitir yoktur: sıradaki durağa varışı sürücü buradan onaylar
                    if (job.stop > 0) Cover.Btn("${job.stop}. durak", Ico.Kind.CHECK, Cover.GREEN) { startStopArrive() }
                    else Cover.Btn("Bitir", Ico.Kind.CHECK, Cover.GREEN) { startFinish() },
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
            enqueue(JobQueue.Kind.ARRIVE, "perde", front = true, byDriver = true)
        } else askCode()
    }

    /** Perdeden "Yol tarifi": Martı'dan rota yeniden alınır; süren mesaj / arama silinmez, sırasını bekler. */
    private fun askRoute() {
        lastUserTouchAt = System.currentTimeMillis()
        job.routeRetry = 0
        // Rotayı yeniden asistandan istedin: "Rota sende" biter, otomatik adımlar yeniden devrede
        if (routeOwner.driverAsked()) Recorder.log(this, "YOLCULUK", "Rota yeniden asistanda: yol tarifini asistandan istedin")
        if (!enqueue(JobQueue.Kind.ROUTE, "perde", front = true, byDriver = true)) cover?.feedback("Yol tarifi zaten alınıyor", Cover.FB_OK, 3000)
    }

    /** Araç ekranının günlük satırı: "₺1.234 net · 5 iş · 68,4 km · 3 sa 40 dk". */
    private fun carToday(now: Long): String {
        val line = todayLine(now)
        val d = cover?.totals ?: return line
        return listOf("${Earnings.money(d.net)} net", "${d.jobsDone} iş",
            Earnings.km(d.fuelKm.takeIf { it > 0 } ?: d.gpsKm), Earnings.hm(d.onlineMin)).joinToString(" · ")
    }

    private fun todayLine(now: Long): String {
        if (now - todayAt > 30_000 || todayCache.isEmpty()) {
            todayAt = now
            todayCache = try {
                val d = Reports.today(this)
                cover?.totals = d
                cover?.week = Reports.week(this)
                // Günlük hedef: elle verilmediyse ilk seferde geçmişten otomatik çıkarılır
                if (prefs.effectiveDailyTarget <= 0f && !autoTargetTried) { autoTargetTried = true; Reports.updateAutoTarget(this) }
                val target = prefs.effectiveDailyTarget
                cover?.target = target.toDouble()
                cover?.weekDays = try {
                    val ws = Reports.weekStart(); val now2 = System.currentTimeMillis()
                    Reports.daily(this, ws, 7).mapIndexed { i, t -> if (ws + i * 86_400_000L > now2) null else t.net }
                } catch (_: Exception) { emptyList() }
                bubble?.setProgress(if (target > 0f) (d.net / target).toFloat() else null)
                "Bugün ${Earnings.money(d.net)} net · ${d.jobsDone} iş"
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
        // Kabul düğmesine az önce basıldıysa iş alınmış olabilir: "Geçildi" denmez (15.12 01:02 ve 01:03 kayıtları:
        // Geç'e kabulden 1,1 ve 0,2 sn sonra basıldı, "Geçildi" dendi ama iş alınmıştı)
        val sinceTap = System.currentTimeMillis() - acceptTapAt
        if (sinceTap < 6000 && acceptTapKey == lastOfferKey) {
            Recorder.log(this, "ASISTAN", "REDDET: geç kaldı, kabul düğmesine $sinceTap ms önce basılmıştı")
            // İş yokken: kabul gerçekleşirse iptal sebebi sorulur. İş sürerken gelen sıradaki teklifte yalnız söylenir.
            if (phase == Tracker.Phase.NONE) { lateSkipAt = System.currentTimeMillis(); lateSkipKey = lastOfferKey }
            else speaker?.say("Geç kaldı, kabul düğmesine basılmıştı.")
            if (backToMapsPending) backToMaps()
            refreshCover()
            return
        }
        Recorder.log(this, "ASISTAN", "REDDET")
        speaker?.say("Reddedildi.")
        noteOfferMissed(System.currentTimeMillis())
        if (backToMapsPending) backToMaps()
        refreshCover()
    }

    /** Geç'e basıldı ama iş çoktan alınmıştı: iş kendiliğinden iptal edilmez, perdede iptal sebebi sorulur. */
    private fun lateSkip() {
        lateSkipAt = 0L
        if (phase != Tracker.Phase.PICKUP) return
        Recorder.log(this, "YOLCULUK", "Geç'e kabulden sonra basıldı, iş alındı: iptal sebebi soruluyor")
        speaker?.say("Geç kaldı, iş alındı. İptal edeceksen sebebini seç.")
        openCancelPicker()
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

    private var findDeadline = 0L

    private fun findNodeBy(
        node: AccessibilityNodeInfo?, depth: Int = 0, maxDepth: Int = 40, match: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (depth == 0) findDeadline = System.currentTimeMillis() + SCAN_MS
        if (node == null || depth > maxDepth || System.currentTimeMillis() > findDeadline) return null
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

    /**
     * Planlayıcıdaki gibi yazısı ayrı duran ikon (yazı tıklanamaz, üstündeki ikon tıklanır; 15.12 19:09: "Yolcuyla
     * mesajlaş" yazısına basılamadığı için sohbet hiç açılmadı). Yazının hemen üstündeki tıklanabilir kardeşe basılır.
     */
    private fun clickLabelledIcon(root: AccessibilityNodeInfo, label: String): Boolean {
        val n = findNode(root, label, exact = true) ?: return false
        if (clickNode(n)) return true
        val lr = Rect(); n.getBoundsInScreen(lr)
        val p = n.parent ?: return false
        var best: AccessibilityNodeInfo? = null
        var bestBottom = Int.MIN_VALUE
        for (i in 0 until p.childCount) {
            val c = p.getChild(i) ?: continue
            if (!c.isClickable) continue
            val r = Rect(); c.getBoundsInScreen(r)
            val cx = r.centerX()
            if (cx >= lr.left - 40 && cx <= lr.right + 40 && r.bottom <= lr.top + 20 && lr.top - r.bottom < 200 && r.bottom > bestBottom) {
                best = c; bestBottom = r.bottom
            }
        }
        return best?.let { clickNode(it) } ?: false
    }

    private fun clickByText(root: AccessibilityNodeInfo, text: String, exact: Boolean = false): Boolean {
        val n = findNode(root, text, exact) ?: return false
        return clickNode(n)
    }

    private fun onBubbleTap(tapDownAt: Long = System.currentTimeMillis()) {
        if (pendingAccept != null) {
            // 16.12 kaydı: teklif/kart gelmeden başlamış ya da kart açılır açılmaz değen parmak kabulü iptal etti
            // (00:44:11). Böyle dokunuş yok sayılır; sürücünün kart göründükten sonraki bilinçli dokunuşu iptal eder.
            if (!AutoAccept.tapCancels(tapDownAt, acceptSetAt, bubble?.cardOpenedAt ?: 0L)) {
                Recorder.log(this, "ASISTAN", "Baloncuk dokunuşu yok sayıldı: teklif/kart görünmeden ya da hemen ardından başladı " +
                    "(kabul kurulmasından ${tapDownAt - acceptSetAt} ms sonra), otomatik kabul sürüyor")
                return
            }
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
        coverIdleOk = true
        // v0.9.13: baloncuk yalnız perdeyi indirir, alttaki uygulamayı değiştirmez (14.12 05:50 kaydı: Martı öne
        // çekilince Haritalar'daki önizleme arkaya düştü, Başla'ya basılamadı). Perdenin duramadığı bir uygulama
        // üstteyse (Instagram gibi) perde inebilsin diye Martı öne alınır.
        val top = topPackage()
        if (!(prefs.matchesPackage(top) || top == MAPS || isCallScreen(top))) {
            bringMarti()
            // Martı'yı sürücü istedi: Haritalar 20 sn geri çekilmez (bkz. [keepMapsFront])
            martiByUserAt = System.currentTimeMillis()
        }
        h.postDelayed({ refreshCover() }, 400)
    }

    // ------------------------------------------------------------------ v0.9.43: hızlı temizlik (üç dokunuş)
    //
    // Karar saf [CleanPlan]'dadır; burası adımları sırayla çalıştırır. Her adım kayda "TEMİZLİK" etiketiyle yazılır.
    //  - Teklif / otomatik kabul sürerken: hiçbir şey yapılmaz (kabul de iptal edilmez).
    //  - İş, görüşme ya da fotoğraf akışı sürerken HAFİF: perde/baloncuk/kart gizlenir, sesler kesilir, silinebilir
    //    bildirimler silinir, ana ekrana dönülür. Martı, Haritalar ve vardiya AÇIK kalır; uyku bayrağı yazılmaz.
    //    KARAR (hafif modda perde nasıl geri gelir): Co-Pilot uygulaması açılınca, sürücü Martı'ya / Haritalar'a kendi
    //    dönünce, asistan işin gereği bir uygulamayı öne alınca ya da yeni olayda (yolcu mesajı, iptal, kod, yeni
    //    teklif / iş) perde ve baloncuk normal davranışına döner; o olayın sesi ve akışı da normal çalışır.
    //  - İş yokken TAM: 1,5 sn vazgeçme şeridi → uyku bayrağı → adımlar → EN SON vardiya "Mola". Toplam 10 sn sınırı.

    /** Tam temizlik sürüyor (ekran olayları işlenmez, perde gizli). */
    private var cleaning = false
    private var cleanGen = 0
    private var cleanT0 = 0L
    private var cleanStrip: CleanStrip? = null
    /** Temizliğin kendi adımı bir uygulamayı öne alıyor (uyku engeline takılmaz). */
    private var cleanLaunch = false
    private val cleanNotes = ArrayList<String>()
    /** Hafif temizlikten sonra: perde ve baloncuk, sürücü dönene ya da yeni olay gelene kadar gizli. */
    private var lightHidden = false
    private var lightHiddenAt = 0L

    private fun cleanLog(s: String) = Recorder.log(this, "TEMİZLİK", s)

    private fun vibrate(ms: Long) {
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
            v.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    private fun cleanPlanNow(): CleanPlan.Plan {
        val now = System.currentTimeMillis()
        // Teklif ekranda sayılır: kart açık ya da teklif son 1 dk'da görüldü ve geçilmedi (bayat işaret temizliği kilitlemesin)
        // Kabul'e az önce basıldıysa iş henüz tanınmamış olabilir: teklif sayılır, Martı'ya dokunulmaz
        val offerNow = bubble?.isExpanded == true ||
            (offerVisible && skippedKey != lastOfferKey && now - lastOfferAt < 60_000) ||
            (acceptTapAt > 0L && now - acceptTapAt < 20_000)
        return CleanPlan.plan(
            phase = phase, available = available, pendingAccept = pendingAccept != null, offerVisible = offerNow,
            inCall = inCall(), mapsNavRecent = lastMapsNavAt > 0L && now - lastMapsNavAt < 10 * 60_000,
            carConnected = Car.connected == true, hasNotifAccess = CleanNotifListener.ready(this),
            photoRunning = photoRunning(),
        )
    }

    /** Baloncuğa ya da perdedeki saate üç kez dokunuldu. */
    private fun onTripleTap(from: String) {
        if (!prefs.quickClean) return
        if (cleaning || cleanStrip?.shown == true) return
        val plan = cleanPlanNow()
        cleanLog("Üç dokunuş ($from) · mod: ${modeLabel(plan.mode)} · ${plan.why}" +
            if (plan.skipped.isNotEmpty() && plan.mode != CleanPlan.Mode.NONE) " · atlanacak: ${plan.skipped.joinToString("; ")}" else "")
        when (plan.mode) {
            // Teklif / otomatik kabul: hiçbir şey yapılmaz, kabul iptal edilmez
            CleanPlan.Mode.NONE -> return
            CleanPlan.Mode.LIGHT -> runLightClean(plan)
            CleanPlan.Mode.FULL -> armFullClean()
        }
    }

    private fun modeLabel(m: CleanPlan.Mode) = when (m) {
        CleanPlan.Mode.NONE -> "yok"; CleanPlan.Mode.LIGHT -> "hafif"; CleanPlan.Mode.FULL -> "tam"
    }

    /** Co-Pilot uygulaması açıldı ([MainActivity.onResume]): hafif temizlikten sonra perde / baloncuk geri gelir. */
    fun onAppOpened() { h.post { if (lightHidden) endLight("Co-Pilot açıldı") } }

    private fun endLight(why: String) {
        if (!lightHidden) return
        lightHidden = false
        cleanLog("Hafif temizlik sona erdi ($why): perde ve baloncuk normal davranışa döndü")
        scheduleCover()
    }

    private fun hideOverlaysForClean() {
        cover?.hide()
        bubble?.unshield()
        bubble?.collapse()
        bubble?.hide()
        h.removeCallbacks(coverRefresh)
        cleanLog("Perde, baloncuk ve iş kartı gizlendi")
    }

    private fun cancelNotifsForClean() {
        val n = CleanNotifListener.cancelAll()
        if (n == null) { cleanLog("Bildirimler silinemedi: bildirim dinleyicisi bağlı değil"); cleanNotes += "bildirimler silinemedi" }
        else cleanLog("Silinebilir bildirimler silindi ($n adet; süren / kalıcı bildirimler silinemez)")
    }

    private fun runLightClean(plan: CleanPlan.Plan) {
        lightHidden = true
        lightHiddenAt = System.currentTimeMillis()
        for (s in plan.steps) when (s) {
            CleanPlan.Step.HIDE_OVERLAYS -> hideOverlaysForClean()
            CleanPlan.Step.STOP_FLOWS_AND_SOUND -> {
                // Hafif modda akışlar SÜRER (iş yarıda kalmasın); yalnız süren ve gecikmeyle kurulmuş sesler kesilir
                // Bir akış konuşmanın bitmesini bekliyor olabilir (selfie geri sayımı): o zaman konuşma kesilmez
                if (runner.busy || photoRunning()) cleanLog("Konuşma kesilmedi: akış sürüyor (konuşma bitişini bekleyebilir)")
                else { speaker?.stop(3000L); cleanLog("Sesler kesildi (akışlar sürüyor)") }
                Tones.stopAll()
            }
            CleanPlan.Step.CANCEL_ALL_NOTIFS -> cancelNotifsForClean()
            CleanPlan.Step.HOME -> { performGlobalAction(GLOBAL_ACTION_HOME); cleanLog("Ana ekrana dönüldü") }
            CleanPlan.Step.VIBRATE_SHORT -> vibrate(60)
            else -> {}
        }
        if (!CleanNotifListener.ready(this)) cleanLog("Bildirim silme atlandı: bildirim erişimi yok (Ayarlar > Kurulum)")
        cleanLog("Hafif temizlik bitti (${plan.why}): Martı, Haritalar ve vardiya açık bırakıldı. Perde ve baloncuk; " +
            "Co-Pilot açılınca, Martı'ya / Haritalar'a dönünce ya da yeni olayda (mesaj, iptal, kod, teklif) geri gelir")
    }

    /** Tam temizlikten önce 1,5 sn vazgeçme şeridi (zorunlu: yanlış tetik vardiyayı kapatır, Martı'yı Meşgul yapar). */
    private fun armFullClean() {
        val g = ++cleanGen
        val strip = cleanStrip ?: CleanStrip(this).also { cleanStrip = it }
        vibrate(40)
        strip.show("Temizleniyor · vazgeçmek için dokun") {
            if (g != cleanGen || cleaning) return@show
            cleanGen++
            strip.hide()
            vibrate(40)
            cleanLog("Vazgeçildi: şeride dokunuldu, hiçbir şey değişmedi")
        }
        if (!strip.shown) {
            // Vazgeçme şansı verilemedi: tam temizlik yapılmaz
            cleanGen++
            vibrate(300)
            cleanLog("Tam temizlik yapılmadı: vazgeçme şeridi gösterilemedi")
            return
        }
        cleanLog("Vazgeçme şeridi gösterildi (${CleanPlan.COUNTDOWN_MS / 1000.0} sn)")
        h.postDelayed({
            if (g != cleanGen) return@postDelayed
            strip.hide()
            // Bu 1,5 sn'de durum değişmiş olabilir (teklif geldi, iş başladı): karar yeniden verilir
            val plan = cleanPlanNow()
            when (plan.mode) {
                CleanPlan.Mode.NONE -> cleanLog("Temizlik yapılmadı: şerit sırasında ${plan.why}")
                CleanPlan.Mode.LIGHT -> { cleanLog("Şerit sırasında durum değişti (${plan.why}): hafif temizlik"); runLightClean(plan) }
                CleanPlan.Mode.FULL -> runFullClean(plan)
            }
        }, CleanPlan.COUNTDOWN_MS)
    }

    private fun runFullClean(plan: CleanPlan.Plan) {
        val g = ++cleanGen
        cleanT0 = System.currentTimeMillis()
        cleaning = true
        cleanNotes.clear()
        // UYKU bayrağı en başta ve kalıcı yazılır: temizlik sırasında süreç ölse de asistan Martı'yı geri getirmez
        prefs.sleeping = true
        prefs.cleanRunningAt = cleanT0
        val steps = plan.steps.filter { it != CleanPlan.Step.COUNTDOWN }
        cleanLog("Tam temizlik başladı · uyku bayrağı yazıldı · adımlar: ${steps.joinToString(" → ") { it.label }}")
        plan.skipped.forEach { cleanLog("Adım atlandı: $it") }
        h.postDelayed({ if (g == cleanGen && cleaning) endClean(timeout = true) }, CleanPlan.TOTAL_MS)
        runCleanStep(steps, 0, g)
    }

    private fun runCleanStep(steps: List<CleanPlan.Step>, i: Int, g: Int) {
        if (g != cleanGen || !cleaning) return
        val s = steps.getOrNull(i) ?: run { endClean(timeout = false); return }
        val next = { runCleanStep(steps, i + 1, g) }
        try {
            when (s) {
                CleanPlan.Step.STOP_FLOWS_AND_SOUND -> { stopAllForClean(); next() }
                CleanPlan.Step.HIDE_OVERLAYS -> { hideOverlaysForClean(); next() }
                CleanPlan.Step.SET_BUSY -> cleanSetBusy(g, next)
                CleanPlan.Step.MEDIA_PAUSE -> { mediaPause(); next() }
                CleanPlan.Step.CLOSE_MAPS_NAV -> cleanCloseMaps(g, next)
                CleanPlan.Step.CANCEL_OWN_NOTIFS -> {
                    CarNotify.cancelAll(this); UpdateWatch.cancel(this)
                    cleanLog("Asistanın araç kartları ve sürüm bildirimi silindi")
                    next()
                }
                CleanPlan.Step.CANCEL_ALL_NOTIFS -> { cancelNotifsForClean(); next() }
                CleanPlan.Step.RECENTS_CLOSE_ALL -> cleanCloseAll(g, next)
                CleanPlan.Step.HOME -> {
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    cleanLog("Ana ekrana dönüldü")
                    h.postDelayed({ next() }, 300)
                }
                CleanPlan.Step.STOP_SHIFT -> { stopShiftForClean(); next() }
                else -> next()
            }
        } catch (e: Exception) {
            cleanLog("Adım hatası (${s.label}): ${e.message} · sonraki adıma geçildi")
            cleanNotes += "${s.label}: hata"
            next()
        }
    }

    /** Adımı [everyMs]'de bir yoklar; [body] true dönünce sonraki adıma geçilir. Temizlik bittiyse / kesildiyse durur. */
    private fun cleanPoll(g: Int, everyMs: Long, next: () -> Unit, body: () -> Boolean) {
        if (g != cleanGen || !cleaning) return
        val done = try { body() } catch (e: Exception) { cleanLog("Adım hatası: ${e.message}"); true }
        if (done) next() else h.postDelayed({ cleanPoll(g, everyMs, next, body) }, everyMs)
    }

    /** Akışları durdurur (FlowRunner.stop onFail çağırmaz: konuşma / perdeyi kaldırma olmaz) ve sesleri keser. */
    private fun stopAllForClean() {
        queue.clear()
        backToMapsPending = false
        h.removeCallbacks(backToMapsTimeout)
        h.removeCallbacks(idleReset)
        availableRetryUntil = 0L
        peekUntil = 0L
        // 16.12 kaydı: Mola/temizlik döngü frenini ve akış sonrası Müsait yoklamasını da sıfırlar
        clearSelfieBrake("temizlik")
        photoVerifyCar = null; photoVerifyGen++
        tapLabel = ""; tapFlow = null
        runner.current?.let { cur -> runner.stop("temizlik"); cleanLog("Süren akış durduruldu: $cur") }
        voice?.cancel()
        // Uyku bayrağı yazıldı: bundan sonraki (gecikmeyle kurulmuş) konuşmalar da Speaker içinde susar
        speaker?.stop()
        Tones.stopAll()
        cleanLog("Akışlar durduruldu, sesler kesildi")
    }

    /**
     * Martı'da Meşgul: ayrı, sessiz, basışı DOĞRULAYAN ve en çok 5 sn süren adım (perdedeki Meşgul akışı kullanılmaz:
     * o akış açılışı 30 sn bekler, konuşur, perdeyi kaldırır ve basışı doğrulamaz). Olmazsa uzun titreşim + kayıt,
     * temizlik devam eder.
     */
    private fun cleanSetBusy(g: Int, next: () -> Unit) {
        val t0 = System.currentTimeMillis()
        var clicks = 0
        var lastClickAt = 0L
        var busySince = 0L
        var found = false
        if (!martiTop()) { cleanLaunch = true; try { bringMarti() } finally { cleanLaunch = false } }
        cleanPoll(g, 200, next) {
            val now = System.currentTimeMillis()
            val t = if (martiTop()) mt() else emptyList()
            val home = MartiScreen.isHome(t)
            val st = MartiScreen.statusOf(t)
            if (home && st == false) {
                if (busySince == 0L) busySince = now
                // Basıştan sonra 400 ms, basış yokken 600 ms kesintisiz Meşgul görünmeli (ekran geç dolabilir)
                if (now - busySince >= (if (clicks > 0) 400 else 600)) {
                    available = false
                    statusSetAt = now
                    busyByDriverAt = now
                    cleanLog(if (clicks > 0) "Martı Meşgul: basış doğrulandı (${now - t0} ms)" else "Martı zaten Meşgul görünüyor (${now - t0} ms)")
                    return@cleanPoll true
                }
            } else busySince = 0L
            if (home && st == true && clicks < 3 && now - lastClickAt > 1200) {
                val ok = martiRoot()?.let { r -> clickByText(r, "Meşgul", exact = true) } == true
                found = found || ok
                clicks++
                lastClickAt = now
                cleanLog("Martı: 'Meşgul' ${if (ok) "düğmesine basıldı" else "düğmesi bulunamadı / basılamadı"} (deneme $clicks)")
            }
            if (now - t0 > CleanPlan.BUSY_MS) {
                vibrate(700)
                val where = when {
                    !martiTop() -> "Martı öne gelmedi"
                    MartiScreen.isSplash(t) -> "Martı açılış ekranında kaldı"
                    !home -> "Martı ana ekranında değil"
                    !found -> "'Meşgul' düğmesi bulunamadı"
                    else -> "basıldı ama Meşgul durumu doğrulanamadı"
                }
                cleanLog("Meşgul YAPILAMADI (${CleanPlan.BUSY_MS / 1000} sn): $where · Martı Müsait kalmış olabilir; uykuda teklif " +
                    "bildirimi açılmaz · uzun titreşim verildi, temizlik sürüyor")
                cleanNotes += "Meşgul yapılamadı"
                return@cleanPoll true
            }
            false
        }
    }

    /** Medyayı duraklatır (DOWN + UP). PAUSE açma-kapama tuşu değildir: çalan yoksa bir şey başlatmaz. */
    private fun mediaPause() {
        try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            val playing = am.isMusicActive
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
            cleanLog("Medya duraklat tuşu gönderildi (${if (playing) "müzik çalıyordu" else "çalan müzik yoktu"})")
        } catch (e: Exception) {
            cleanLog("Medya duraklatılamadı: ${e.message}")
        }
    }

    /**
     * Haritalar'da süren navigasyonu kapatır ([closeMapsLayer]: kendi basışı ourClickAt'i günceller; routeOwner.navClosed
     * çağrılmaz — o yalnız iş sürerken ve sürücünün basışında anlamlıdır). En çok 2,5 sn.
     */
    private fun cleanCloseMaps(g: Int, next: () -> Unit) {
        val t0 = System.currentTimeMillis()
        var clicks = 0
        var lastClickAt = 0L
        var cleanSince = 0L
        if (topPackage() != MAPS) { cleanLaunch = true; try { launch(MAPS, "Haritalar") } finally { cleanLaunch = false } }
        cleanPoll(g, 250, next) {
            val now = System.currentTimeMillis()
            if (mapsClean()) {
                if (cleanSince == 0L) cleanSince = now
                if (now - cleanSince >= 400) {
                    cleanLog(if (clicks > 0) "Haritalar: navigasyon kapatıldı (${now - t0} ms)" else "Haritalar: açık navigasyon / rota yoktu")
                    return@cleanPoll true
                }
            } else {
                cleanSince = 0L
                if (topPackage() == MAPS && clicks < 3 && now - lastClickAt > 800) {
                    closeMapsLayer()
                    clicks++
                    lastClickAt = now
                    cleanLog("Haritalar: açık katman kapatılıyor ('Navigasyonu kapat' / 'Kapat' / Geri; deneme $clicks)")
                }
            }
            if (now - t0 > CleanPlan.MAPS_MS) {
                cleanLog("Haritalar navigasyonu kapatılamadı (${CleanPlan.MAPS_MS / 1000.0} sn): " +
                    if (topPackage() != MAPS) "Haritalar öne gelmedi" else "'Navigasyonu kapat' / 'Kapat' bulunamadı ya da ekran kapanmadı")
                cleanNotes += "navigasyon kapatılamadı"
                return@cleanPoll true
            }
            false
        }
    }

    /** Son uygulamalar ekranını gösteren pencere: başlatıcı ya da sistem arayüzü (başka uygulamadaki benzer düğmeye basılmaz). */
    private fun isRecentsPackage(p: CharSequence?): Boolean {
        val s = p?.toString()?.lowercase(Locale.US) ?: return false
        if (s == packageName || s == MAPS || prefs.matchesPackage(s)) return false
        return listOf("launcher", "systemui", "recents", "quickstep", "home").any { s.contains(it) }
    }

    /** "Tümünü kapat" düğmesi: önce metinle, sonra kimlikle ([CloseAll]). Düğüm ve nasıl bulunduğu. */
    private fun findCloseAll(): Pair<AccessibilityNodeInfo, String>? {
        val roots = try { windows.mapNotNull { it.root }.filter { isRecentsPackage(it.packageName) } } catch (_: Exception) { emptyList() }
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val keys = ArrayList<Pair<String?, String?>>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 30 || nodes.size > 600) return
            val id = n.viewIdResourceName
            val t = n.text?.toString()
            val c = n.contentDescription?.toString()
            if (!t.isNullOrBlank() || id != null) { nodes += n; keys += (t to id) }
            if (!c.isNullOrBlank() && c != t) { nodes += n; keys += (c to null) }
            for (k in 0 until n.childCount) walk(n.getChild(k), d + 1)
        }
        roots.forEach { walk(it, 0) }
        val i = CloseAll.pick(keys)
        if (i < 0) return null
        val how = if (CloseAll.matchesText(keys[i].first)) "metinle: '${keys[i].first}'" else "kimlikle: ${keys[i].second}"
        return nodes[i] to how
    }

    /** Son uygulamalar → "Tümünü kapat". 1,5 sn'de bulunamazsa geçilir (ardından HOME gelir). */
    private fun cleanCloseAll(g: Int, next: () -> Unit) {
        val t0 = System.currentTimeMillis()
        ourClickAt = t0
        if (!performGlobalAction(GLOBAL_ACTION_RECENTS)) {
            cleanLog("Son uygulamalar açılamadı, geçildi")
            cleanNotes += "son uygulamalar açılamadı"
            next()
            return
        }
        cleanLog("Son uygulamalar açıldı")
        var clickedAt = 0L
        h.postDelayed({
            cleanPoll(g, 150, next) {
                val now = System.currentTimeMillis()
                if (clickedAt > 0L) return@cleanPoll now - clickedAt >= 500   // kapanma animasyonu
                val hit = findCloseAll()
                if (hit != null) {
                    val ok = clickNode(hit.first)
                    cleanLog("Son uygulamalar: 'Tümünü kapat' bulundu (${hit.second}), ${if (ok) "basıldı" else "basılamadı"}")
                    if (ok) { clickedAt = now; return@cleanPoll false }
                }
                if (now - t0 > CleanPlan.CLOSE_ALL_MS + 300) {
                    val pkgs = try { windows.mapNotNull { it.root?.packageName?.toString() }.distinct().joinToString(", ") } catch (_: Exception) { "?" }
                    cleanLog("Son uygulamalar: ${CloseAll.TEXTS.joinToString(" / ") { "'$it'" }} düğmesi bulunamadı " +
                        "(${CleanPlan.CLOSE_ALL_MS / 1000.0} sn; liste boş olabilir) · pencereler: $pkgs · geçildi")
                    cleanNotes += "'Tümünü kapat' bulunamadı"
                    return@cleanPoll true
                }
                false
            }
        }, 300)
    }

    /** Vardiya "Mola" ile durur (gün açık kalır). Temizliğin EN SON adımı. */
    private fun stopShiftForClean() {
        if (!KeepAwakeService.running) { cleanLog("Vardiya zaten kapalı"); return }
        try {
            startService(Intent(this, KeepAwakeService::class.java).setAction(KeepAwakeService.ACTION_STOP))
            cleanLog("Vardiya 'Mola' ile durduruldu (kalıcı bildirim kalktı)")
        } catch (e: Exception) {
            // Arka planda servis başlatılamadıysa: vardiya kaydı yine kapatılır, servis durdurulur
            cleanLog("Vardiya 'Mola' isteği gönderilemedi (${e.message}): doğrudan kapatılıyor")
            try { KeepAwakeService.lastSummary = Tracker.endShift(this) } catch (_: Exception) {}
            try { stopService(Intent(this, KeepAwakeService::class.java)) } catch (_: Exception) {}
        }
    }

    private fun endClean(timeout: Boolean) {
        if (!cleaning) return
        cleanGen++
        if (timeout) {
            // Toplam üst sınır: kalan adımlar bırakılır, ana ekrana dönülür; vardiya yine kapatılır (uyku + açık vardiya kalmasın)
            cleanLog("Üst sınır (${CleanPlan.TOTAL_MS / 1000} sn) aşıldı: kalan adımlar bırakıldı, ana ekrana dönülüyor")
            cleanNotes += "süre aşıldı"
            try { CarNotify.cancelAll(this); UpdateWatch.cancel(this) } catch (_: Exception) {}
            performGlobalAction(GLOBAL_ACTION_HOME)
            stopShiftForClean()
        }
        cleaning = false
        cleanLaunch = false
        prefs.cleanRunningAt = 0L
        vibrate(60)
        val sec = (System.currentTimeMillis() - cleanT0) / 100 / 10.0
        cleanLog("Temizlik bitti: $sec sn" + (if (cleanNotes.isEmpty()) " · bütün adımlar tamam" else " · olmayanlar: ${cleanNotes.joinToString("; ")}") +
            " · asistan uykuda (vardiya başlatılınca döner)")
        h.post { refreshCover() }
    }

    /** Servis yeniden başladı: temizlik yarıda kaldıysa (süreç "Tümünü kapat"ta ölmüş olabilir) son adımlar tamamlanır. */
    private fun resumeCleanAfterRestart() {
        val at = prefs.cleanRunningAt
        if (at > 0L && System.currentTimeMillis() - at > 5 * 60_000) {
            // Çok eski işaret (servis uzun süre kapalı kalmış): ekrana dokunulmaz, yalnız silinir
            prefs.cleanRunningAt = 0L
            cleanLog("Eski temizlik işareti silindi (ekrana dokunulmadı)")
        } else if (at > 0L) {
            prefs.cleanRunningAt = 0L
            cleanLog("Yarım kalan temizlik bulundu (servis yeniden başladı, ${(System.currentTimeMillis() - at) / 1000} sn önce başlamıştı): " +
                "ana ekrana dönülüyor, vardiya kapatılıyor")
            try { CarNotify.cancelAll(this); UpdateWatch.cancel(this) } catch (_: Exception) {}
            try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Exception) {}
            stopShiftForClean()
        }
        if (prefs.sleeping) cleanLog("Servis başladı: asistan uykuda (temizlik modu) · vardiya başlatılınca döner")
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // Kendi ekranımızın olayları dinlenmez: perde uygulamanın üstünde kalmasın diye ayrıca yenilenir
        h.postDelayed({ refreshCover() }, 400)
        h.postDelayed({ refreshCover() }, 1500)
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
        Car.unwatch(this)
        Car.onChange = null
        CarPanel.onOpen = null
        callGuard?.stop()
        bubble?.hide()
        cover?.hide()
        cleanStrip?.hide()
        voice?.cancel()
        speaker?.shutdown()
        RingWatch.release(this)
        super.onDestroy()
    }

    companion object {
        const val MAPS = "com.google.android.apps.maps"
        /** Martı'nın kod kutusundaki dört hane. */
        private val CODE_RE = Regex("""\d{4}""")
        /** Perdeyi kaldırdıysan sen geri çağırana (baloncuk) ya da yeni teklif gelene kadar gelmez. */
        const val PEEK_MS = 12 * 60 * 60_000L
        /** Perde yenilemeleri arasındaki en uzun bekleme: gözle fark edilmez, telefonu da yormaz. */
        const val COVER_MS = 100L
        /** Sürücü Martı'ya elle dokununca akışların beklediği süre. */
        const val USER_TOUCH_MS = 2000L
        /** Bir ekranın okunmasına ayrılan en uzun süre. */
        const val SCAN_MS = 1200L
        /** Bu kadar süren görüşme "konuşuldu" sayılır (daha kısası: çaldı, açılmadı / meşgule düştü). */
        const val TALK_MS = 20_000L
        const val FLOW_ROUTE = "rota"
        const val FLOW_ARRIVE = "adresteyim"
        const val FLOW_CODE = "kod"
        const val FLOW_FINISH = "bitir"
        const val FLOW_STOP = "durak"
        const val FLOW_CALL = "arama"
        const val FLOW_MSG = "mesaj"
        const val FLOW_CHAT = "sohbet oku"
        const val FLOW_CANCEL = "iptal"
        const val FLOW_SELFIE = "selfie"
        const val FLOW_CAR = "araç fotoğrafı"
        const val FLOW_STATUS = "durum"
        const val FLOW_CLEAN_MAPS = "haritalar temizliği"
        /** Martı açılamadı (gizli Martı: Güvenli Klasör ayrı profildir; devre dışı uygulama da açılmaz). */
        const val MARTI_MISSING = "Martı bulunamadı: Güvenli Klasör'de ya da devre dışı olabilir"
        @Volatile var instance: MartiAccessibilityService? = null
    }
}
