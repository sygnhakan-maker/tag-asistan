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
import android.hardware.camera2.CameraManager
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

    // 18.12 kaydı: okuma kısıtı paket başına (Haritalar'ın olayları Martı'nın okumasını düşürüyordu)
    private val scanGate = ScanGate()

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
    /** v0.9.76: iş yokken gelen bu teklif perdede mi gösteriliyor (perde açıkken geldi). Bkz. [OfferPlace]. */
    private var offerOnCover = false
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
    // --- 17.12 kaydı: kabul olmayınca söyle ([OfferLost]) ve otomatik reddet ([AutoReject]; varsayılan kapalı)
    /** "Kabul edilemedi" en son hangi teklif (offerSeq) için söylendi / doğrulaması kuruldu (teklif başına tek bildirim). */
    private var lostSaidSeq = 0L
    private var lostCheckSeq = 0L
    /** "Kabul edilemedi" denirken bekleyen kabulü iptal edilen teklif (aynı teklif dönerse kabul yeniden kurulur) ve yeniden kurulan teklif. */
    private var lostCancelSeq = 0L
    private var lostCancelKey: String? = null
    private var rearmedSeq = 0L
    /** Sürücü bekleyen otomatik kabulü hangi teklifte baloncuktan iptal etti (o teklif için "kabul edilemedi" denmez). */
    private var acceptDroppedSeq = 0L
    /** Martı'nın "Bu talep artık geçerli değil" şeridi hangi teklif kalkarken görüldü. */
    private var goneBannerSeq = 0L
    /** Sıradaki teklif hangi teklif numarasında "sıraya alındı". */
    private var queuedTakenSeq = 0L
    /** Bekleyen otomatik ret (kabul geri sayımının aynısı; KABUL ET / baloncuk / REDDET ile vazgeçilir). */
    private var pendingReject: Runnable? = null
    private var pendingRejectKey: String? = null
    private var rejectSetAt = 0L
    private var rejectAt = 0L
    /** Otomatik ret bu teklifte neden yapılmadı (yalnız özellik açıkken ve zarar işte; iş kartında yazar). */
    private var offerNoReject: String? = null
    /** Asistan Martı'nın reddet (X) düğmesine en son hangi teklif için bastı; basış sonrası ekran izleniyor mu. */
    private var rejectTapSeq = 0L
    private var rejectWatching = false
    /** Otomatik ret bu servis oturumunda kendini kapattı (reddetme ekranı beklenmedik). Ayar değişmez. */
    private var rejectSelfOff = false
    /** Bu oturumda iş yokken Martı'nın boş ekranlarında görülen yazılar ([RejectCheck]: ret sonrası "yeni yazı" ayrımı). */
    private val idleSeen = HashSet<String>()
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
    /** v0.9.85 perdedeki mesaj panelinin yazışması (okunan yolcu mesajları, asistanın ve sürücünün gönderdikleri). */
    private val panelChat = CoverChat.Log()
    private val seenMsgs = HashSet<String>()
    /** 17.12 kaydı: sohbetteki yazısız (yalnız saatli) satırlar ve yenisinin en son görüldüğü an (bkz. [BlankRow]). */
    private val seenBlankRows = HashSet<String>()
    private var blankRowNewAt = 0L
    /** Bu işte yolcuya yaklaşma eşiğinin geçildiği an (Martı o an sohbete yazısız kendi öğesini ekler, bkz. [BlankRow.nearExplains]). */
    private var nearTriggerAt = 0L
    /** 17.12 kaydı (akşam): Martı'nın sohbete yazdığı kendi satırları; yeni yazısız satır onun üstünde mi (bkz. [BlankRow.systemExplains]). */
    private val seenSystemRows = HashSet<String>()
    private var systemRowNewAt = 0L
    private var blankRowAboveSystem = false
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
    /** 17.12 kaydı (22:27:52): bu işte yolcunun iptal istediği an (0: istemedi), bkz. [StaleMsg]. */
    private var cancelAskedAt = 0L
    /** Bildirimden okunan yolcu mesajlarının anları (rozet artışını açıklamak için, [BadgeNotif]). */
    private val notifMsgReadAt = mutableListOf<Long>()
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
    private var available: Boolean? = null
        set(v) {
            val was = field
            field = v; Tracker.martiAvailable = v   // "Müsait değil"ken gidilen yol boş km sayılmaz
            // 17.12 kaydı (v0.9.71 incelemesi): bu oturumda (ekrandan / Martı olayından) yazılan durum artık geri yüklenmiş değil
            if (!restoringMemory) availableRestored = false
            // 16.12 kaydı (04:56): ardışık kabul edilmeyen teklif sayacı Meşgul'de ve Müsait'e geçişte sıfırlanır
            if (v == false || (v == true && was != true)) missStreak = MissStreak.RESET
            // Meşgul cezası notu Müsait olunca kalkar
            if (v == true && statusNote == MartiPenalty.NOTE) sayStatus("")
            // 17.12 kaydı (00:33:56): yarım selfie uyarısı Müsait görülünce biter
            if (v == true && selfieAbortAt > 0L) clearSelfieAbort("Müsait görüldü")
            // 17.12 inceleme kaydı: Müsait görüldüyse selfie tamamlandı; sonraki Meşgul (sürücünün / Martı'nın) "selfie yarım" sayılmaz
            if (v == true) { photoSeenAt = 0L; photoLeftAt = 0L }
            // 17.12 kaydı (21:46:37): durum yalnız bellekteydi, güncellemeyle sıfırlandı; değişince telefona yazılır
            if (v != was) rememberState(System.currentTimeMillis(), force = true)
        }
    /** 16.12 kaydı: son kabulden / Müsait'e geçişten beri kabul edilmeyen teklifler (bkz. [MissStreak]). */
    private var missStreak = MissStreak.RESET
    /** Ekrana gelen her yeni teklifin sıra numarası (aynı teklif yeniden sunulursa yeni numara alır). */
    private var offerSeq = 0L
    private var statusSetAt = 0L   // durumu en son biz değiştirdik (ekran okuması bunu hemen ezmesin)
    /** v0.9.45: selfie zamanı en son ne zaman söylendi / Martı ne zaman öne getirildi. */
    private var selfieSaidAt = 0L
    private var selfieBringAt = 0L
    /** Sürücü Meşgul'e kendi geçti (perde düğmesi): selfie için kendiliğinden Müsait'e basılmaz. */
    private var busyByDriverAt = 0L
    /** 16.12 kaydı: "Martı'da durum Meşgul" uyarısı en son ne zaman verildi. */
    private var busyWarnAt = 0L
    /** 17.12 kaydı: son selfie / araç fotoğrafı isteğinin görüldüğü an (kayıt ayarından bağımsız, bkz. [SelfieAbort]). */
    private var photoSeenAt = 0L
    /** 17.12 inceleme kaydı: selfie ekranından sonra ana ekranın ilk görüldüğü an ([SelfieAbort.leftAt]). */
    private var photoLeftAt = 0L
    /** 17.12 kaydı: selfie yarım kaldı (Martı Meşgul) — ne zaman görüldü, kaç kez / en son ne zaman uyarıldı. */
    private var selfieAbortAt = 0L
    private var selfieAbortWarns = 0
    private var selfieAbortWarnAt = 0L
    private var carPhotoSaidAt = 0L
    private var shiftWasRunning = false

    // --- perde
    private var peekUntil = 0L
    private var coverSuppressUntil = 0L
    private var martiNeedsUser = false
    /** 16.12 kaydı: Martı giriş / SMS kod ekranında (son Martı okumasına göre). Perde Martı'nın üstüne inmez. */
    private var martiLogin = false
    private var loginSaidAt = 0L
    /** 16.12 kaydı: yarım vardiyayı sürdürme isteği en son ne zaman gönderildi (tekrar tekrar gönderilmesin). */
    private var shiftResumeAt = 0L
    /** 16.12 kaydı: varış aşamasında Bitir hatırlatması (işte bir kez) ve işaretleri. */
    private var finishRemindDone = false
    /** 17.12 kaydı: araç kopmasıyla verilen hatırlatma ayrı tutulur (asıl hatırlatmayı harcamaz). */
    private var finishRemindCarDone = false
    private var dropNearSeenAt = 0L
    private var dropCarLostAt = 0L
    private var dropCarWas: Boolean? = null
    /** 16.12 kaydı (çok duraklı iş): son onaylanan durağın anı; Bitir hatırlatması yalnız bundan sonraki işaretlere bakar. */
    private var dropLegFrom = 0L
    private var availableRetryUntil = 0L   // Müsait olamadıysa ana ekran gelince bir kez daha dene
    private var todayCache: String = ""
    private var todayAt = 0L
    private val coverRefresh = Runnable { refreshCover() }

    // --- haritalar / arama
    private var lastMapsNavAt = 0L
        // 17.12 kaydı (21:46:37.403 "son 10 dk'da görülmedi", oysa 21:39:41'de görülmüştü): servis yeniden başlayınca
        // sıfırlanıyordu; telefona da yazılır ([ServiceMemory])
        set(v) { field = v; rememberState(v, force = false) }
    /** Haritalar'ın son navigasyon bildirimi ("Navigasyon başlatılıyor…", sokak adı). */
    private var mapsNavNotifAt = 0L
    /** Haritalar'ın "Navigasyon başlatılıyor…" bildirimi en son ne zaman geldi (yeni navigasyon başladı). */
    private var mapsNavStartNotifAt = 0L
    /** Haritalar ekranında navigasyonun sürdüğü en son ne zaman görüldü. */
    private var mapsNavSeenAt = 0L
    /** 17.12 kaydı: Haritalar'da önizlemenin kesintisiz önde olduğu an (0 = değil) ve sürücünün son "Navigasyonu kapat"ı. */
    private var mapsPreviewSince = 0L
    private var driverNavClosedAt = 0L
    private var navStartedAt = 0L
    /** "Rota sende": sürücü navigasyonu kendi yönetiyor, otomatik adımlar bekliyor (bkz. [RouteOwner]). */
    private val routeOwner = RouteOwner()
    private var arriveIgnoredAt = 0L
    /** Martı'yı asistan en son ne zaman öne aldı / sürücü kendi öne aldı (baloncuk, uygulama geçişi). */
    private var martiLaunchAt = 0L
    /** v0.9.45: Martı arkadan öne getirildi (zil, talep bildirimi, baloncuk): o an okunan teklif geç bulunmuştur. */
    private var surfacedAt = 0L
    /** v0.9.45: zil yüzünden Martı en son ne zaman öne getirildi; çalan ses türleri kaydı. */
    private var ringBringAt = 0L
    private var ringSkipLogAt = 0L
    private var audioLogAt = 0L
    private var ringRadar: RingRadar? = null
    private var martiByUserAt = 0L
    private var martiWasTop = false
    private var backToMapsPending = false
    private var dialPendingUntil = 0L
    private var callSeenAt = 0L
    /** Arama ekranında "Arama sonlandırıldı" en son ne zaman görüldü. */
    private var callEndedSeenAt = 0L
    private var lastMartiAt = 0L
        set(v) { field = v; rememberState(v, force = false) }   // 17.12 kaydı: bkz. [ServiceMemory]
    /** Servisin bağlandığı an ([CleanBusy.start]: yeni servis Martı'yı henüz görmemiş olabilir). */
    private var serviceStartedAt = 0L
    private var memorySavedAt = 0L
    private var restoringMemory = false
    /** Durum önceki oturumdan geri yüklendi ve bu oturumda henüz ekrandan / Martı olayıyla yazılmadı ([CleanBusy.start]). */
    private var availableRestored = false

    /**
     * 17.12 kaydı (21:46, v0.9.71 güncellemesi): Martı durumu, Martı'nın ve Haritalar navigasyonunun son görülme
     * anı telefona yazılır (durum değişince hemen, son görülme anları en çok 30 sn'de bir).
     */
    private fun rememberState(now: Long, force: Boolean) {
        if (restoringMemory || !::prefs.isInitialized) return
        if (!force && !ServiceMemory.shouldSave(memorySavedAt, now)) return
        memorySavedAt = now
        try {
            prefs.memAvailable = ServiceMemory.encode(available)
            prefs.memAvailableAt = now
            if (lastMartiAt > 0L) prefs.memMartiAt = lastMartiAt
            if (lastMapsNavAt > 0L) prefs.memMapsNavAt = lastMapsNavAt
        } catch (_: Exception) {}
    }

    /** Servis yeniden başladı: [ServiceMemory.VALID_MS] içinde yazılmış durum ve son görülme anları geri yüklenir. */
    private fun restoreMemory() {
        val now = System.currentTimeMillis()
        serviceStartedAt = now
        restoringMemory = true
        try {
            val av = ServiceMemory.restoreAvailable(prefs.memAvailable, prefs.memAvailableAt, now)
            val marti = ServiceMemory.restoreAt(prefs.memMartiAt, now)
            val nav = ServiceMemory.restoreAt(prefs.memMapsNavAt, now)
            if (av != null) { available = av; availableRestored = true }
            if (marti > 0L) lastMartiAt = marti
            if (nav > 0L) lastMapsNavAt = nav
            if (av != null || marti > 0L || nav > 0L) Recorder.log(this, "ASISTAN", "Önceki oturumdan geri yüklendi: Martı " +
                (when (av) { true -> "Müsait"; false -> "Meşgul"; null -> "durumu bilinmiyor" }) +
                (if (marti > 0L) ", ${(now - marti) / 1000} sn önce görülmüş" else "") +
                (if (nav > 0L) ", navigasyon ${(now - nav) / 1000} sn önce görülmüş" else ""))
        } catch (_: Exception) {
        } finally { restoringMemory = false }
    }
    private val recentPackages = ArrayDeque<String>()
    private val idleReset = Runnable { showIdle() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = Prefs(this)
        Finance.addListener(financeChanged)
        runner = FlowRunner({ ms, r -> h.postDelayed({ r() }, ms) }) { Recorder.log(this, "AKIŞ", it) }
        // 18.12 kaydı (kabul → navigasyon 17-26 sn): rota akışı 400 ms yerine [RouteTiming.STEP_MS]'de bir yoklanır
        runner.stepMs = { f -> if (f.name == FLOW_ROUTE) RouteTiming.STEP_MS else FlowRunner.STEP_MS }
        // 18.12 kaydı (inceleme): yoklama (ekran okuması) uzarsa kayda yazılır; en çok 10 sn'de bir
        runner.onSlowTick = { f, s, ms ->
            val t = System.currentTimeMillis()
            if (t - slowTickLogAt > 10_000) { slowTickLogAt = t; Recorder.log(this, "AKIŞ", "Yavaş yoklama: '$f' · $s · $ms ms") }
        }
        runner.paused = { f -> flowPaused(f) }
        runner.onEnd = { name, ok, why -> onFlowEnd(name, ok, why) }
        runner.unblock = { f, s, why -> unblockStep(f, s, why) }
        Tracker.restore(this)
        subRestore()
        // 17.12 kaydı (22:50:52): kamera kullanımdayken (görüntülü görüşme) ekran görüntüsü alınmasın
        try { (getSystemService(CAMERA_SERVICE) as CameraManager).registerAvailabilityCallback(cameraWatch, h) } catch (_: Exception) {}
        // 16.12 kaydı: güncellemeden sonra vardiya kaydı açık ama vardiya servisi kapalı kaldı (otomatik kabul "vardiya
        // kapalı" dedi, iş kartı açılmadı). Servis sürücü başlatması sayılmadan sürdürülür (Martı açılmaz, Müsait'e geçilmez).
        resumeHalfShift("asistan servisi yeniden bağlandı")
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
        // 16.12 sürücü isteği: perdedeki acil düğmesi baloncuğa üç dokunuşla aynı yolu çağırır (aynı şerit, aynı plan)
        cover?.onQuickClean = { cleanLog("Acil düğmesi (perde)"); onTripleTap("acil düğmesi (perde)") }
        cover?.quickCleanOn = { prefs.quickClean }
        cover?.onPress = { label, action -> coverPress(label, action) }
        voice = VoiceCode(this) { s -> cover?.setCodeStatus(s) }
        callGuard = CallGuard(this, prefs, { passengerPhones.toSet() }, { phase == Tracker.Phase.PICKUP },
            onAnswered = {
                applyCallRoute("gelen arama")
                // 18.12a kaydı: yolcuyla görüşme başladı; "ulaşılamadı" diye ertelenmiş iptal geçersiz
                if (phase == Tracker.Phase.PICKUP && cancelDeferred()) {
                    dropCancelDefer()
                    cover?.feedback("Arama cevaplandı · ertelenen iptal kaldırıldı", Cover.FB_OK, 4000)
                    scheduleCover()
                }
            },
            onEvent = { line -> h.post { statusNote = line; scheduleCover(); h.postDelayed({ if (statusNote == line) sayStatus("") }, 20_000) } },
            jobActive = { jobActiveForCalls() },
            onRejectedCall = { number, contact, job -> h.post { onCallRejected(number, contact, job) } })
        callGuard?.start()
        applyPrefs()
        CarPanel.onCancel = { reason -> h.post { onCancelChoice(reason) } }
        // Android Auto: bağlantı değişince ya da panel açılınca perde özeti panele beklemeden gider
        CarPanel.onOpen = { h.post { refreshCover() } }
        Car.onChange = { h.post { refreshCover() } }
        // 16.12 kaydı (19:58 → 20:01): Martı'nın mesaj bildirimi erişilebilirlik olayıyla gelmedi; bildirim erişimi
        // verildiyse aynı işleyiciye bildirim dinleyicisinden de gelir (tekrar [MsgNotif.Dedupe] / addNotified ile süzülür)
        CleanNotifListener.onMartiMessage = { title, text -> h.post { onMartiMsgNotif(title, text, " (bildirim erişimi)") } }
        // v0.9.67: perdedeki bildirim kartları değişince perde yenilenir
        CleanNotifListener.onBankMessage = { msg -> h.post { announceBank(msg); scheduleCover() } }
        // 18.12 kaydı: talep bildiriminin erişilebilirlik olayı kaçarsa bildirim erişimi yedektir (tek kez işlenir)
        CleanNotifListener.onMartiRequest = { title, text, pi -> h.post { onMartiRequest(title, text, pi, " (bildirim erişimi)") } }
        // v0.9.87 durak modu: WhatsApp bildiriminin erişilebilirlik olayı kaçarsa bildirim erişimi yedektir (tek kez işlenir)
        CleanNotifListener.onWhatsApp = { pkg, n -> h.post { durakFromListener(pkg, n) } }
        CoverNotices.onChange = { h.post { refreshCover() } }
        Car.watch(this)
        ringRadar = RingRadar(this,
            onRing = { u -> onRingSound(u) },
            onJump = { st, p, v -> onVolumeJump(st, p, v) },
            onChange = { u -> onAudioChange(u) }).also { it.start() }
        Recorder.log(this, "ASISTAN", "Servis başladı · ${BuildConfigInfo.version(this)}")
        restoreMemory()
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
            // 15.12 22:21 kaydı: iş sürerken vardiya başlatılınca Martı öne alındı (Haritalar'ın önüne geçti).
            // İş varken Martı'ya dokunulmaz, durum da değiştirilmez; yalnız kayda yazılır.
            if (phase != Tracker.Phase.NONE) {
                Recorder.log(this, "VARDİYA", "Başlatıldı: aktif iş var, Martı öne alınmadı, durum değiştirilmedi")
                return@postDelayed
            }
            Recorder.log(this, "VARDİYA", if (prefs.durakMode) "Başlatıldı (durak modu)" else "Başlatıldı: Martı açılıyor, Müsait'e geçiliyor")
            // v0.9.45: bildirim erişimi kapalıysa söylenir (talep bildirimi ve temizlik için gerekli)
            if (!CleanNotifListener.ready(this)) {
                Recorder.log(this, "VARDİYA", "Bildirim erişimi kapalı: Ayarlar > Kurulum > Bildirim erişimi")
                speaker?.say(ShadeClear.NO_ACCESS_SPEECH, always = true)
                sayStatus("Bildirim erişimi kapalı · Ayarlar > Kurulum")
            }
            // v0.9.87 durak modu: vardiya açılınca Martı açılmaz, Müsait'e geçilmez (km sayacı yine çalışır)
            if (prefs.durakMode) {
                Recorder.log(this, "VARDİYA", "Durak modu: Martı açılmadı, Müsait'e geçilmedi")
                // v0.9.88: sürücü günü başlattı: kâtibe yeri yazılıp "boşum" denir (durak işinin açtığı vardiyada değil)
                if (System.currentTimeMillis() - durakShiftByJobAt > 30_000) durakAnnounceFree(manual = false)
                return@postDelayed
            }
            if (!martiTop()) bringMarti()
            h.postDelayed({
                val t = mt()
                when {
                    phase != Tracker.Phase.NONE -> Recorder.log(this, "VARDİYA", "Aktif iş var, durum değiştirilmedi")
                    isSelfieish(t) || MartiScreen.isCarPhotoRequest(t) ->
                        Recorder.log(this, "VARDİYA", "Selfie / araç fotoğrafı isteniyor: durum değiştirilmedi, çekim sürücüde")
                    runner.busy -> h.postDelayed({ if (phase == Tracker.Phase.NONE && !runner.busy) startSetAvailable(true) }, 4000)
                    else -> startSetAvailable(true)
                }
            }, 2500)
        }, 600)
    }

    /**
     * 16.12 kaydı: [Tracker.shiftActive] açık, [KeepAwakeService.running] kapalı (güncelleme süreci öldürdü): vardiya
     * servisi [KeepAwakeService.ACTION_RESUME] ile ön plan servisi olarak yeniden başlatılır. Sürdürme sürücü başlatması
     * değildir: Martı açılmaz, Müsait'e geçilmez, selfie / durum akışı başlamaz. Uykuda yapılmaz.
     */
    private fun resumeHalfShift(why: String) {
        if (!ShiftResume.needed(Tracker.shiftActive, KeepAwakeService.running, prefs.sleeping)) return
        val now = System.currentTimeMillis()
        if (now - shiftResumeAt < 30_000) return
        shiftResumeAt = now
        try {
            val i = Intent(this, KeepAwakeService::class.java).setAction(KeepAwakeService.ACTION_RESUME)
                .putExtra(KeepAwakeService.EXTRA_WHY, why)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) {
            Recorder.log(this, "VARDİYA", "Yarım vardiya sürdürülemedi ($why): ${e.message}")
        }
    }

    private var pokePosted = false
    private var slowTickLogAt = 0L

    /** Rota akışı sürüyorsa adımı hemen yoklar (olay işlendikten sonra; art arda olaylar tek yoklamaya iner). */
    private fun pokeRoute() {
        if (pokePosted || !runner.isRunning(FLOW_ROUTE)) return
        pokePosted = true
        h.post { pokePosted = false; if (runner.isRunning(FLOW_ROUTE)) runner.poke(RouteTiming.POKE_MIN_MS) }
    }

    fun applyPrefs() {
        h.post {
            // v0.9.87 durak modu: Durak'a geçilince Martı'da süren / sıradaki otomatik adımlar ve hatırlatmalar durur
            if (::prefs.isInitialized && prefs.durakMode) stopMartiAutomation("durak modu")
            CoverTheme.load(this)
            cover?.loadBackground()
            bubble?.setTheme(prefs.bubbleTheme)
            bubble?.refreshAccent()
            refreshCover()
        }
    }

    // ------------------------------------------------------------------ olaylar

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            pokeRoute()
            scheduleCover(); return
        }
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        rememberPackage(pkg)
        val isMarti = prefs.matchesPackage(pkg)
        val isMaps = pkg == MAPS
        val isDialer = isDialer(pkg)
        // Ekran yazıları için geniş kural (banka olabilir: kayda alınmaz); bildirim kaydı için yalnız bilinen banka
        val isBank = Recorder.isBankLike(pkg)
        val watched = isMarti || isMaps || isDialer || Recorder.isBank(pkg)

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
        // 18.12 kaydı: rota akışı sürerken Martı / Haritalar ekranı değişince adım 400 ms'lik turu beklemeden yoklanır
        // 18.12 kaydı (inceleme): Haritalar harita çizerken sürekli içerik olayı yollar; her olayda yoklamak ekran ağacını
        // baştan okutuyordu. Haritalar'da yalnız pencere değişimi yoklatır (içerik değişimi 180 ms'lik tura kalır).
        if (RoutePoke.wants(isMarti, isMaps, event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) pokeRoute()
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val now = System.currentTimeMillis()
                if (isMarti && now - ourClickAt > 1500) onUserTouchMarti(now)
                // Haritalar'da "Navigasyonu kapat": asistanın kendi basışı da buraya düşer (rota akışı, az önceki basış)
                if (isMaps && phase != Tracker.Phase.NONE && !cancelPicking() && now - cancelScreenAt > 60_000 &&
                    (event.text.joinToString(" ") + " " + (event.contentDescription ?: "")).contains("Navigasyonu kapat", true)) {
                    val byDriver = now - ourClickAt > 1500 && !runner.isRunning(FLOW_ROUTE)
                    if (byDriver) driverNavClosedAt = now
                    onRouteOwner(routeOwner.navClosed(now, byDriver,
                        canEnter = canHandOver(now) && (phase != Tracker.Phase.PICKUP || job.navAt > 0L),
                        arrivedLike = phase == Tracker.Phase.DROPOFF), now)
                }
                // Görüşme ekranında aramayı sen kapattın: bu işte bir daha otomatik aranmaz
                if (isDialer && passengerCallActive && now - ourClickAt > 1500) {
                    val t = (event.text.joinToString(" ") + " " + (event.contentDescription ?: ""))
                    if (t.contains("Bitir", true) || t.contains("sonlandır", true)) markNoAutoCall("aramayı sen kapattın")
                }
                // 16.12 kaydı: Martı giriş / SMS kod ekranındaki dokunuşlar (tuş takımı) kayda yazılmaz
                // 17.12 kaydı (21:04:51): iş yokken kişisel arama dokunuşları (rehber adı) kayda girmez ([CallPrivacy.logTouch])
                if (watched && !(isMarti && martiLogin) &&
                    CallPrivacy.logTouch(isDialer, phase != Tracker.Phase.NONE, passengerCallActive)) {
                    val src = event.source
                    // 17.12 kaydı: satırda yer yoktu, Martı'nın yazısız reddet (X) düğmesine basıldığı kayıttan
                    // anlaşılamıyordu. Düğüm sınırları eklenir.
                    val box = try { src?.let { n -> Rect().also { r -> n.getBoundsInScreen(r) } } } catch (_: Exception) { null }
                    Recorder.log(this, "DOKUNUŞ $pkg",
                        "text=${event.text.joinToString()} desc=${event.contentDescription} " +
                            "id=${src?.viewIdResourceName}" +
                            (box?.let { " sınır=[${it.left},${it.top},${it.right},${it.bottom}]" } ?: ""))
                }
                return
            }
        }
        // v0.9.87 durak modu: WhatsApp öndeyken ekranın yapısı öğrenilir (yazısız); Martı ekranı hiç okunmaz
        if (pkg in CallGuard.WHATSAPP_PACKAGES && prefs.durakMode) durakLearnScreen(pkg, event)
        if (isMarti && prefs.durakMode) return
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
        // 18.12 kaydı: kısıt paket başına tutulur; ortakken Haritalar'ın olayı Martı'nın olayını (teklif, panel) düşürüyordu
        if (!scanGate.allow(pkg, now, if (mapsPersonal) MapsPrivacy.IDLE_SCAN_MS else RouteTiming.SCAN_MS, force = stateChanged)) return

        // 18.12 kaydı: pencere kökü yalnız uygulama türü pencerelerde aranıyordu. Martı'nın uygulama penceresi görünmüyorsa
        // teklif için öbür tür pencerelerine (kaplama) de bakılır ([overlayOffer]); öbür her şey eskisi gibi uygulama
        // penceresinden okunur (Martı'nın kaplaması "Martı ekranda" sayılmaz).
        val root = rootOf(pkg) ?: run { if (isMarti && !prefs.durakMode) overlayOffer(pkg, now); return }
        val texts = textsOf(root)
        if (texts.isEmpty()) return
        // 16.12 kaydı: Martı giriş / SMS kod ekranı: ekran satırı yerine "gizlendi", ağaç / görüntü / dokunuş yok
        if (isMarti) {
            val login = MartiScreen.isLogin(texts)
            if (login != martiLogin) {
                martiLogin = login; Recorder.martiLogin = login
                if (!login && statusNote == "Martı giriş istiyor") statusNote = ""
                scheduleCover()
            }
        }
        // Banka uygulamasının ekran yazıları (bakiye, IBAN...) kayda girmez.
        if (!isBank && !mapsPersonal) Recorder.texts(this, pkg, texts)

        when {
            isMaps -> {
                if (stateChanged && !mapsPersonal) { Recorder.tree(this, root, pkg, "harita"); shot(pkg, "harita") }
                val v = MapsScreen.parse(texts)
                // Haritalar'da rota ile ilgili bir şey açık: yeni rota istenmeden önce kapatılacak
                if (v.routeUi) mapsDirty = true
                if (phase != Tracker.Phase.NONE) onRouteOwner(routeOwner.onMaps(v, now, canHandOver(now)), now)
                // 17.12 kaydı (13:09:03): navigasyon önizlemeye döndü, fark edilmedi (bkz. [checkNavLost])
                mapsPreviewSince = if (NavLost.isPreview(v)) (if (mapsPreviewSince == 0L) now else mapsPreviewSince) else 0L
                if (v.kind == MapsScreen.Kind.NAV) {
                    lastMapsNavAt = now
                    mapsNavSeenAt = now
                    if (statusNote == NavLost.STATUS) sayStatus("")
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
                    // 17.12 kaydı (16:12:44): görüşme sürerken navigasyon görülemedi, varış ekranı "110 sn önce" diye reddedildi.
                    // Navigasyonun yaşı görüşme bittikten sonra ölçülür ([ArriveAfterCall]).
                    val no = routeOwner.arrivedPlausible(now, callBeganAt, if (callOn) now else lastCallEndAt)
                    // 16.12 kaydı: Adresteyim mesafeyi bekliyorken Haritalar varış ekranını gösterirse beklemeden basılır
                    if (no == null && job.arriveWait) arriveNow("Haritalar varış ekranını gösterdi")
                    else if (no == null) nearReached("Haritalar varış ekranını gösterdi (kalan mesafe okunamadan varıldı)")
                    else {
                        if (now - arriveIgnoredAt > 60_000) {
                            arriveIgnoredAt = now
                            Recorder.log(this, "YOLCULUK", "Haritalar'ın varış ekranı varış sayılmadı: $no")
                        }
                        // 17.12 kaydı (16:12:44): Adresteyim beklerken varış ekranı reddedildi, sürücüye "sen bas" denmedi.
                        // Körlemesine basılmaz; Adresteyim beklemesi başına bir kez söylenir.
                        if (job.arriveWait && !job.arriveBlindWarned) {
                            job.arriveBlindWarned = true
                            Recorder.log(this, "YOLCULUK", "Varış ekranı varış sayılmadı, Adresteyim'e basılmadı: sürücü uyarıldı")
                            sayStatus(ArriveBlind.STATUS)
                            speaker?.say(ArriveBlind.SPEECH, chime = true)
                            CarNotify.post(this, CarNotify.ID_JOB, ArriveBlind.CARD, important = true)
                        }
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
                if (stateChanged && !martiLogin) { Recorder.tree(this, root, pkg, "marti"); shot(pkg, "marti", texts) }
                // 17.12 kaydı: Çağrı Kabul Oranı hiç okunmuyordu (yalnız Meşgul ana ekranında ve Profilim'de yazar)
                if (!martiLogin) readAcceptRate(texts, now)
                val offer = OfferParser.parse(texts)
                if (offer != null) onOffer(offer, root, pkg, texts)
                // 18.12 kaydı: Martı teklifi uygulama penceresi dışında (kaplama) çizerse de okunur
                else if (!overlayOffer(pkg, now)) checkTrip(root, texts, pkg)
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

    /** Ekran görüntüsü: perde açıkken alınmaz (perdenin resmini çekerdi). [texts]: ekranın yazıları (biliniyorsa). */
    private fun shot(pkg: String, reason: String, texts: List<String>? = null) {
        if (cover?.isShown == true) return
        // 16.12 kaydı (20:58:55): selfie "Kullan" kırpma ekranının görüntüsü (sürücünün yüzü) kayda girdi. Selfie / araç
        // fotoğrafı / kamera / "Kullan" ekranlarında ve selfie istendikten sonra 90 sn Martı görüntüsü alınmaz ([SelfieShot]).
        if (!prefs.recorder || !prefs.screenshots) return
        // 17.12 kaydı (22:50:49): vardiya kapalı / uyku (temizlik modu) iken Martı görüntüsü alındı, görüntülü görüşme
        // penceresi kayda girdi. İş yokken vardiya dışında, uykuda ve temizlikte görüntü alınmaz ([ShotGate.offDuty]).
        if (ShotGate.offDuty(KeepAwakeService.running, prefs.sleeping, cleaning, phase == Tracker.Phase.NONE) != null) return
        val now0 = System.currentTimeMillis()
        val photoScreen = texts != null && (isSelfieish(texts) || MartiScreen.isCarPhotoRequest(texts))
        if (photoScreen) markPhoto(now0)
        val isMartiPkg = prefs.matchesPackage(pkg)
        // 16.12 incelemesi: selfie'den sonraki ilk teklifin görüntüsü 90 sn penceresine takılıyordu; teklif ekranı muaf
        val offerScreen = reason == "teklif" || (texts != null && !photoScreen && OfferParser.parse(texts) != null)
        SelfieShot.block(photoScreen, SelfieShot.isCameraPackage(pkg), isMartiPkg, Recorder.photoAt, now0, offerScreen)?.let { why ->
            if (now0 - selfieShotLogAt > 30_000) {
                selfieShotLogAt = now0
                Recorder.log(this, "GORUNTU", "görüntü alınmadı (selfie) · $pkg · $reason · $why")
            }
            return
        }
        // 16.12 kaydı (20:30:39): görüntülü görüşmenin küçük penceresi (yüzler) Martı görüntüsüne girdi. Görüşme sürerken
        // ya da ekranda küçük pencere / başka uygulama penceresi varken görüntü alınmaz ([ShotPrivacy]).
        val why = try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            val usages = try { am.activePlaybackConfigurations.map { it.audioAttributes.usage } } catch (_: Exception) { emptyList() }
            ShotPrivacy.block(am.mode, usages, pipOrOtherWindow(pkg), cameraInUse = camerasBusy.isNotEmpty())
        } catch (_: Exception) { "görüşme durumu okunamadı" }
        if (why != null) {
            val now = System.currentTimeMillis()
            if (now - shotSkipLogAt > 30_000) {
                shotSkipLogAt = now
                Recorder.log(this, "GORUNTU", "görüntü alınmadı (görüşme) · $pkg · $reason · $why")
            }
            return
        }
        Recorder.shot(this, pkg, reason)
    }

    private var shotSkipLogAt = 0L
    private var overlayOfferLogAt = 0L
    private var selfieShotLogAt = 0L

    /** Selfie / araç fotoğrafı isteği görüldü: [SelfieShot.WINDOW_MS] boyunca Martı görüntüsü alınmaz. */
    private fun markPhoto(now: Long = System.currentTimeMillis()) {
        Recorder.photoAt = now
    }

    /** Ekranda küçük pencere (PiP) ya da [pkg] / Haritalar / asistan dışında bir uygulama penceresi var mı. */
    private fun pipOrOtherWindow(pkg: String): Boolean = try {
        // 16.12 kaydı (inceleme): Haritalar'ın PiP penceresi Martı görüntüsünü engelliyordu ([ShotPrivacy.blockingWindow])
        // 17.12 kaydı (22:50:52): görüntülü görüşme penceresi TYPE_APPLICATION değildi, gözden kaçtı. Bütün pencereler
        // türüyle birlikte [ShotGate.blocks] kuralından geçer.
        windows.any { w ->
            ShotGate.blocks(type = w.type,
                isPip = Build.VERSION.SDK_INT >= 26 && w.isInPictureInPictureMode,
                winPkg = w.root?.packageName?.toString(), pkg = pkg, maps = MAPS, own = packageName)
        }
    } catch (_: Exception) { false }

    /** 17.12 kaydı: kullanımda olan kameralar (herhangi bir uygulama). Doluysa ekran görüntüsü alınmaz. */
    private val camerasBusy = java.util.Collections.synchronizedSet(HashSet<String>())
    private val cameraWatch = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) { camerasBusy.remove(cameraId) }
        override fun onCameraUnavailable(cameraId: String) { camerasBusy.add(cameraId) }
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

    /**
     * [pkg] paketinin pencere kökleri: uygulama pencereleri üstten alta, sonra öbür türler ([overlaysOnly]: yalnız onlar).
     * Klavye ve erişilebilirlik kaplamaları (asistanın kendi perdesi / baloncuğu) sorulmaz.
     */
    private fun rootsOf(pkg: String, overlaysOnly: Boolean): List<AccessibilityNodeInfo> = try {
        val ws = windows
        val roots = ws.map { w ->
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD || w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ||
                (overlaysOnly && w.type == AccessibilityWindowInfo.TYPE_APPLICATION)) null
            else try { w.root } catch (_: Exception) { null }
        }
        val wins = ws.mapIndexed { i, w -> WindowPick.Win(w.type, w.layer, roots[i]?.packageName?.toString(), i) }
        (if (overlaysOnly) WindowPick.overlays(wins, pkg) else WindowPick.order(wins, pkg)).mapNotNull { roots[it.index] }
    } catch (_: Exception) { emptyList() }

    /**
     * Martı'nın uygulama türü olmayan pencerelerinde teklif var mı; varsa olağan teklif işleyicisine verilir. Yalnız
     * algılama: karar ve eşikler [onOffer]'da, değişmedi.
     */
    private fun overlayOffer(pkg: String, now: Long): Boolean {
        val over = rootsOf(pkg, overlaysOnly = true).firstNotNullOfOrNull { r ->
            val t = textsOf(r); OfferParser.parse(t)?.let { Triple(it, r, t) }
        } ?: return false
        if (now - overlayOfferLogAt > 30_000) { overlayOfferLogAt = now; Recorder.log(this, "ASISTAN", "Teklif Martı'nın kaplama penceresinde okundu") }
        lastMartiAt = now
        onOffer(over.first, over.second, pkg, over.third)
        scheduleCover()
        return true
    }

    /** Haritalar küçük pencerede (PiP) mi: navigasyon sürüyor demektir. */
    private fun mapsPip(): Boolean = try {
        Build.VERSION.SDK_INT >= 26 && windows.any { it.isInPictureInPictureMode && it.root?.packageName?.toString() == MAPS }
    } catch (_: Exception) { false }

    /** Paket adında [part] geçen pencerenin kökü (ör. "incallui"). */
    private fun rootWhere(part: String): AccessibilityNodeInfo? = try {
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName?.toString()?.contains(part, true) == true } }
    } catch (_: Exception) { null }

    private fun martiRoot(): AccessibilityNodeInfo? = rootOf(prefs.martiPackage)

    /** Martı'nın bütün uygulama pencerelerinin kökleri (üstten alta). */
    private fun martiRoots(): List<AccessibilityNodeInfo> = try {
        val pkg = prefs.martiPackage
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .mapNotNull { w -> w.root?.takeIf { it.packageName?.toString() == pkg } }
    } catch (_: Exception) { emptyList() }

    /** 17.12 kaydı (22:29:43): Martı ana ekranı herhangi bir Martı penceresinde görünüyor mu ([StatusFlow.homeSeen]). */
    private fun martiHomeSeen(): Boolean {
        val top = mt()
        if (StatusFlow.homeSeen(listOf(top))) return true
        return StatusFlow.homeSeen(martiRoots().map { textsOf(it) })
    }

    /** Kayıt için: Martı pencerelerinin sınırları ve ilk 8 yazısı. */
    private fun martiWindowsLine(): String {
        val roots = martiRoots()
        if (roots.isEmpty()) return "pencere yok · üstte ${topPackage()}"
        return roots.joinToString(" ‖ ") { r ->
            val b = Rect(); r.getBoundsInScreen(b)
            "[${b.left},${b.top},${b.right},${b.bottom}] " + textsOf(r).take(8).joinToString(" | ")
        }
    }

    private fun martiTop(): Boolean = prefs.matchesPackage(topPackage())

    // ------------------------------------------------------------------ bildirim

    private fun handleNotification(event: AccessibilityEvent, pkg: String, isMarti: Boolean, watched: Boolean) {
        val n = event.parcelableData as? Notification
        val ex = n?.extras
        val title = ex?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex?.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: event.text.joinToString(" ")
        val big = ex?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        val sub = ex?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: ""
        if (watched) {
            // 16.12 kaydı (20:31:00): arama bildiriminin başlığında rehber adı açık yazıldı; adlar yalnız baş harfle
            val f = listOf(title, text, big, sub)
            val (lt, lx, lb, ls) = if (CallPrivacy.isCallNotif(pkg, f)) f.map { CallPrivacy.maskField(it) } else f
            // 16.12 kaydı (21:01:18): Haritalar bildiriminin başlığı cadde adıdır (konum): yalnız türü yazılır ([MapsNotifLog])
            if (pkg == MAPS) Recorder.log(this, "BİLDİRİM $pkg", MapsNotifLog.line(title))
            else Recorder.log(this, "BİLDİRİM $pkg", "başlık=$lt | metin=$lx | uzun=$lb | alt=$ls")
        }
        // v0.9.67: perde açıkken telefonun bildirim balonu altta kalıyordu; bildirim perdede kart olarak gösterilir.
        // İçerik kayda yazılmaz (yalnız paket adı).
        if (n != null && CoverNotices.accepts(pkg, title, text, n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0,
                n.flags and Notification.FLAG_GROUP_SUMMARY != 0, own = false, marti = isMarti, maps = pkg == MAPS,
                media = CoverNotices.isMedia(n.category, ex?.getString(Notification.EXTRA_TEMPLATE), ex?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true)) &&
            CoverNotices.post(pkg, title, big.ifBlank { text }, System.currentTimeMillis())) {
            Recorder.log(this, "PERDE", "Bildirim perdeye alındı: $pkg")
        }
        if (pkg in CallGuard.WHATSAPP_PACKAGES) {
            handleWhatsAppMessage(n, pkg, title, big.ifBlank { text }, listOf(title, text, big, sub))
            handleWhatsAppCall(n, pkg, title, listOf(title, text, big, sub)); return
        }
        // 16.12 kaydı (02:00:53, 02:20:34): Martı'nın "Uygulamayı açık tutmalısın!" hatırlatması bilinen, zararsız bir
        // bildirimdir: sürücüye okunmaz, hiçbir akışı tetiklemez; yalnız kayda yazılır.
        if (isMarti && MartiScreen.isKeepOpenNotice(title, text)) {
            Recorder.log(this, "ASISTAN", "Martı 'açık tut' hatırlatması: bilinen bildirim, sürücüye okunmadı")
            return
        }
        // "Navigasyonu devam ettir" yarıda kalmış rotanın hatırlatmasıdır, navigasyon sürmüyor demektir
        if (pkg == MAPS && title.isNotBlank() && !title.contains("devam ettir", true)) mapsNavNotifAt = System.currentTimeMillis()
        if (pkg == MAPS && title.contains("Navigasyon başlatılıyor", true)) mapsNavStartNotifAt = System.currentTimeMillis()
        // 18.12 kaydı: banka bildirimi tek kapıdan ([BankInbox]) işlenir; bildirim erişimi de aynı kapıya verir, aynı
        // bildirim iki kez yazılmaz. Paket adında "bank" geçen her uygulama değil: bilinen banka ya da ayrışan hareket.
        if (Recorder.isBankNotice(pkg, BankInbox.raw(title, text, big, sub))) {
            BankInbox.handle(this, pkg, title, text, big, sub, n?.`when` ?: 0L)?.let { announceBank(it) }
            scheduleCover()
            return
        }
        // v0.9.87 durak modu: Martı bildirimleri (mesaj, iptal, rota, Meşgul, talep) işlenmez
        if (isMarti && prefs.durakMode) return

        if (isMarti && MsgNotif.isMessage(title, text)) onMartiMsgNotif(title, text, "")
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
        // 17.12 kaydı (17:52:08): Martı'nın "Tekrar Rota Al! · Yolcunun lokasyonu değişti!" bildirimi işlenmedi, sürücü 2 dk
        // eski alış noktasına sürdü (pencere ancak Martı öne gelince görüldü). Bildirim de ekrandaki şerit gibi yeniden rota
        // ister; wantReroute'un 60 sn koruması ekrandan gelen ikinci tetiklemeyi süzer. Görüşme sürüyorsa rota sırada bekler.
        if (isMarti && phase != Tracker.Phase.NONE && MartiScreen.isRerouteBanner(listOf(title, text, big))) {
            Recorder.log(this, "YOLCULUK", "Martı bildirimi: yolcu konumu değişti")
            wantReroute()
        }

        if (isMarti && (MartiScreen.isBusyNotice(title) || MartiScreen.isBusyNotice(text))) {
            onMartiBusy("bildirim", (title + " " + text).contains("selfie", true))
        }
        if (isMarti && RequestNotif.isRequest(title, text)) onMartiRequest(title, text, n?.contentIntent, "")
    }

    private val requestSeen = RequestNotif.Dedupe()

    /**
     * Martı'nın talep bildirimi ([via]: "" = erişilebilirlik olayı, " (bildirim erişimi)" = [CleanNotifListener]).
     * 18.12 kaydı: erişilebilirlik olayı kaçarsa bildirim dinleyicisi yedektir; iki yoldan gelen aynı bildirim bir kez
     * işlenir. Yalnız Martı'yı görünür kılar: kabul kararı ve eşikler teklif ekranı okununca, eskisi gibi verilir.
     */
    private fun onMartiRequest(title: String, text: String, pi: android.app.PendingIntent?, via: String) {
        if (prefs.durakMode) return   // v0.9.87 durak modu: Martı talebi işlenmez (ekran uyandırılmaz, söylenmez)
        if (!requestSeen.first(System.currentTimeMillis())) return
        if (via.isNotEmpty()) Recorder.log(this, "ASISTAN", "Talep bildirimi$via")
        resumeHalfShift("talep bildirimi")
        if (KeepAwakeService.running) {
            wakeScreen()
            if (isLocked()) speaker?.say("Yeni talep var. Telefonun kilidini aç.", chime = true)
        }

        // v0.9.43 hızlı temizlik: uykuda (temizlik modu) talep bildirimi Martı'yı öne almaz
        val asleep = prefs.sleeping
        if (asleep) {
            cleanLog("Uykuda talep bildirimi açılmadı: Martı öne alınmadı (Martı Müsait kalmış olabilir)")
        }
        if (Sleep.openOffer(true, martiOn(), prefs.openOfferNotification, true, asleep)) {
            if (topPackage() == MAPS) backToMapsPending = true
            if (pi == null) {
                Recorder.log(this, "ASISTAN", "Talep bildiriminde açma bağlantısı yok")
                // 18.12 kaydı: bağlantı yoksa da Martı öne alınır (teklif yalnız Martı görünürken okunabilir)
                if (!martiTop() && !inCall()) { surfacedAt = System.currentTimeMillis(); bringMarti() }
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
                surfacedAt = martiLaunchAt
                Recorder.log(this, "ASISTAN",
                    if (title.contains("açık tutmalısın", true)) "Martı 'açık tut' uyarısı verdi, Martı öne getirildi"
                    else "Talep bildirimi açıldı, Martı öne getirildi")
            } catch (e: Exception) {
                Recorder.log(this, "ASISTAN", "Talep bildirimi açılamadı: ${e.message}")
            }
            // 18.12 kaydı: bildirim açıldığı halde Martı öne gelmeyebiliyor (arka plandan başlatma engeli); kısa süre
            // sonra hâlâ üstte değilse doğrudan öne alınır
            h.postDelayed({
                if (!martiTop() && !inCall() && !prefs.sleeping && !cleaning) {
                    Recorder.log(this, "ASISTAN", "Talep bildirimi açıldı ama Martı ${BackOffer.NOTIF_VERIFY_MS} ms'de öne gelmedi: doğrudan öne alınıyor")
                    bringMarti()
                }
            }, BackOffer.NOTIF_VERIFY_MS)
        }
    }

    /** Banka hareketinin sözü (para geldi …): araç ekranına yazılır, söylenir. Bildirim hangi yoldan gelirse gelsin. */
    private fun announceBank(msg: String) {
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

    /** Erişilebilirlik olayı ve bildirim dinleyicisi aynı bildirimi getirebilir: kısa sürede ikincisi işlenmez. */
    private val msgNotifSeen = MsgNotif.Dedupe()

    /**
     * Martı'nın yolcu mesajı bildirimi ([via]: "" = erişilebilirlik olayı, " (bildirim erişimi)" = [CleanNotifListener]).
     * 16.12 kaydı (19:58 → 20:01): bildirim güncellemeleri erişilebilirlik olayı olarak gelmeyebiliyor.
     */
    private fun onMartiMsgNotif(title: String, text: String, via: String) {
        if (prefs.durakMode) return   // v0.9.87 durak modu: Martı mesaj bildirimi işlenmez
        if (phase == Tracker.Phase.NONE) return
        if (!msgNotifSeen.first(title, text, System.currentTimeMillis())) return
        Recorder.log(this, "SOHBET", "Martı mesaj bildirimi$via")
        // Bildirimde yolcunun yazdığı varsa hemen işlenir (Martı arkadayken sohbet açılana kadar beklenmez)
        val body = text.trim()
        if (queuedChatOnly()) {
            onQueuedPassengerMessage(if (body.contains("mesajın var", true)) "" else body, "bildirim")
        } else if (title.contains("Mesajın Var", true) && body.isNotBlank() && !body.contains("mesajın var", true) &&
            // 16.12 kaydı: bildirim dakikasıyla kaydedilir; 6 dk sonra gelen aynı metin yeni mesajdır
            chatState.addNotified(body, ChatGuard.minuteOfDay(System.currentTimeMillis()))) {
            notifMsgReadAt += System.currentTimeMillis()   // 17.12 kaydı: rozet artışı bununla açıklanır ([BadgeNotif])
            onPassengerMessage(body, "bildirim")
        } else requestChatRead()
    }


    /**
     * 18.12 kaydı (014037, 01:38:53): bilinmeyen numara yolculukta haber verilmeden reddedildi, yalnız 20 sn'lik perde
     * notu çıktı. Artık sesle (Gizli modda bildirim sesiyle, yazı perdede ve araçta) ve araç kartıyla söylenir.
     * Perde dock'una düğme eklenmez; geri arama sürücünün elindedir (arama kaydından).
     */
    private fun onCallRejected(number: String, contact: Boolean, jobActive: Boolean) {
        val text = MissedCall.speech(contact, jobActive)
        // Teklif okunurken söylenirse teklif sesi yarıda kalır: teklif ekrandaysa söz 12 sn ertelenir (kart hemen gider).
        if (offerOnScreen()) h.postDelayed({ speaker?.say(text, chime = true) }, 12_000) else speaker?.say(text, chime = true)
        CarNotify.post(this, CarNotify.ID_CALL, "${MissedCall.masked(number)} · $text", important = true)
        scheduleCover()
    }

    /** 16.12 kaydı (20:30:59): aramaların reddedilmesi için iş var mı ([CallJob.active]). */
    private fun jobActiveForCalls(): Boolean = CallJob.active(
        phaseActive = phase != Tracker.Phase.NONE, offerOnScreen = offerOnScreen(), pendingAccept = pendingAccept != null || pendingReject != null,
        acceptTapAt = acceptTapAt, now = System.currentTimeMillis())

    // ------------------------------------------------------------------ v0.9.87: durak modu

    /**
     * v0.9.87 durak modu: Martı otomasyonunu durdurur: süren akış (arama, mesaj, rota, Martı'ya dokunma), sıradaki işler,
     * bekleyen otomatik kabul / ret ve "Martı hâlâ Meşgul" hatırlatması. İş kaydına dokunmaz (onu [endMartiJob] kapatır).
     */
    private fun stopMartiAutomation(why: String) {
        if (!::runner.isInitialized) return
        val had = runner.busy || queue.size > 0 || pendingAccept != null || pendingReject != null || busyRemindFrom > 0L
        if (runner.busy) runner.stop(why)
        queue.clear()
        cancelAccept()
        dropReject(why)
        endBusyRemind(why)
        if (had) Recorder.log(this, "DURAK", "Martı otomasyonu durduruldu: $why")
    }

    /**
     * v0.9.87 durak modu: Durak'a geçerken süren Martı işi kapatılır (durak modunda Martı ekranı okunmaz, bitişi
     * görülemez; iş açık kalırsa ücreti kazanca yazılmaz, km'si o işe yazılmaya devam eder). Kararı sürücü verir:
     * [cancelled] true ise iptal, değilse [fare] ile biter. Sıradaki Martı işi başlatılmaz.
     */
    fun endMartiJob(fare: Double?, cancelled: Boolean) {
        h.post {
            queued = null; queuedSet = false; queuedAddr = ""
            stopMartiAutomation("Martı işi mod değişince kapatıldı")
            if (phase == Tracker.Phase.NONE) return@post
            if (cancelled) cancelJob("durak moduna geçilirken sürücü kapattı")
            else finishJob(fare ?: tripFare, "Bitti (durak moduna geçilirken sürücü kapattı)")
            scheduleCover()
        }
    }

    /** Süren Martı işinde perdede okunan son ücret (yoksa işin kaydındaki). */
    fun martiJobFare(): Double? = tripFare ?: Tracker.activeJob()?.second

    /**
     * v0.9.87 durak modu: Martı otomasyonu yalnız Martı modunda çalışır. Durak modunda Martı'ya hiç dokunulmaz (kabul,
     * rota, öne alma, ekran okuma, perde, Müsait / Meşgul). Durak modu açılınca süren bir Martı işi varsa iş kaydı
     * sürücü bitirene kadar durur; yalnız otomasyon çalışmaz.
     */
    private fun martiOn() = Features.MARTI_AUTOMATION && !(::prefs.isInitialized && prefs.durakMode)

    /** v0.9.87 durak modu: WhatsApp aynı bildirimi yeniden yayınlar; kâtibin / yolcunun aynı mesajı bir kez işlenir. */
    private val durakDedup = SubReply.Dedup()
    private val durakTr = Locale("tr", "TR")
    /** Kâtibe en son "Tamamdır" yazılan an (WhatsApp'ın bizim cevabımızı bildirimde göstermesi kâtip mesajı sayılmaz). */
    private var durakAckAt = 0L

    /**
     * v0.9.87 durak modu: WhatsApp mesajı kayıtlı bir kâtipten ya da açık durak işinin yolcusundan mı? İşlendiyse true
     * (portföyün "Yeni yazanlar"ına ve abone cevabına gitmez). Grup konuşmaları işlenmez. Kayda mesaj metni, numara ve
     * ad yazılmaz (yalnız baş harfler).
     */
    private fun durakMessage(n: Notification, title: String, body: String, pkg: String): Boolean {
        if (n.extras?.getBoolean("android.isGroupConversation", false) == true) return false
        val now = System.currentTimeMillis()
        val m = Durak.matchDispatcher(DurakStore.dispatchers(prefs), title)
        if (m != null) {
            // v0.9.88: kâtibe "boşum" bu bildirimin yanıtla eylemiyle yazılabilsin (yalnız numara / rehber adıyla tanınan)
            if (m.sure) durakLastNotif[m.dispatcher.phone] = n
            // 18.12 kaydı: kâtibin hangi WhatsApp'tan (kişisel / İşletme) yazdığı saklanır; "boşum" o hesaptan gider
            if (m.sure && pkg in CallGuard.WHATSAPP_PACKAGES &&
                Durak.dispatcherPkg(prefs.durakDispatcherPkgs, m.dispatcher.phone) != pkg)
                prefs.durakDispatcherPkgs = Durak.putDispatcherPkg(prefs.durakDispatcherPkgs, m.dispatcher.phone, pkg)
            if (durakDedup.fresh(m.dispatcher.phone, body, now)) durakFromDispatcher(n, m, body, now)
            return true
        }
        val phone = Durak.passengerPhone(DurakStore.names(prefs), title) ?: return false
        val job = DurakStore.open(this).lastOrNull { it.phone == phone } ?: return false
        if (durakDedup.fresh(phone, body, now)) durakFromPassenger(job, body)
        return true
    }

    /** v0.9.87 durak modu: bildirim dinleyicisinden gelen WhatsApp bildirimi; yalnız durak akışına verilir. */
    private fun durakFromListener(pkg: String, n: Notification) {
        if (!prefs.durakMode || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        val sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: ""
        if (CallGuard.isWhatsAppIncomingCall(pkg, n.category, listOf(title, text, big, sub))) return
        durakMessage(n, title, big.ifBlank { text }, pkg)
    }

    /**
     * v0.9.87 durak modu: kâtibin mesajı. Ne olduğuna [Durak.dispatch] karar verir: yeni iş, açık işin eksik ücreti, aynı
     * işin tekrarı, geri alma ya da iş dışı not. Numara geçen her mesaj iş değildir ("05xx YANLIŞ ATTIM", "05xx KAÇ DK").
     * Yeni iş kaydedilir; ücret yazılmışsa kâtibe "Tamamdır" yazılır (ayar açıksa, kâtip numarası / rehber adıyla
     * tanındıysa ve mesajda tek iş varsa), sesli söylenir, araç kartı ve telefon bildirimi çıkar, vardiya kapalıysa açılır.
     * Uykuda (acil temizlik sonrası) iş yalnız kaydedilir: yazılmaz, söylenmez, vardiya açılmaz.
     * Kayda güzergâh, ad, numara, mesaj metni yazılmaz (sesin ve kartın kayıt satırı dahil).
     */
    private fun durakFromDispatcher(n: Notification, m: Durak.DispatcherMatch, body: String, now: Long) {
        val d = m.dispatcher
        val label = d.name.ifBlank { d.contact }
        val who = CallGuard.initials(label)
        val jobs = DurakStore.jobs(this)
        when (val a = Durak.dispatch(jobs, body, prefs.durakStand, now)) {
            is Durak.Action.Note -> durakDispatcherNote(body, now, who, cancel = false, target = null)
            is Durak.Action.Cancel -> durakDispatcherNote(body, now, who, cancel = true, target = a.job)
            is Durak.Action.Repeat ->
                Recorder.log(this, "DURAK", "Kâtip ($who): aynı iş yeniden geldi, ikinci kez kaydedilmedi")
            is Durak.Action.FillPrice -> durakFillPrice(n, m, a, now, who)
            is Durak.Action.NewJobs -> durakNewJobs(n, m, a, jobs, now, label, who)
        }
    }

    /** v0.9.87 durak modu: kâtibe "Tamamdır" yazılır mı? Yalnız numara / rehber adıyla tanınan kâtibe, ayar açıkken. */
    private fun durakAckAllowed(m: Durak.DispatcherMatch) = prefs.durakAutoAck && m.sure

    private fun durakAck(n: Notification, jobId: Long, now: Long): Durak.Job? {
        val ok = SubIo.send(this, n, prefs.durakAckText)
        if (ok) durakAckAt = now
        Recorder.log(this, "DURAK", if (ok) "Kâtibe onay yazıldı" else "Kâtibe onay yazılamadı: bildirimde yanıtla eylemi yok")
        return DurakStore.update(this, jobId) { it.copy(acked = ok, ackFailed = !ok) }
    }

    /** v0.9.87 durak modu: ücretsiz gelen açık işin ücreti sonradan geldi: yeni iş açılmaz, ücret o işe yazılır. */
    private fun durakFillPrice(n: Notification, m: Durak.DispatcherMatch, a: Durak.Action.FillPrice, now: Long, who: String) {
        var job = DurakStore.update(this, a.job.id) { if (it.price == null) it.copy(price = a.price) else it } ?: return
        val quiet = prefs.sleeping || cleaning
        Recorder.log(this, "DURAK", "Kâtip ($who): açık işin ücreti geldi · ₺${a.price}" + if (quiet) " · uykuda: yalnız kaydedildi" else "")
        if (quiet) return
        if (!job.acked && durakAckAllowed(m)) job = durakAck(n, job.id, now) ?: job
        val speech = "Durak işinin ücreti geldi: ${a.price} lira" + when {
            job.acked -> ". Kâtibe yazıldı"
            job.ackFailed -> ". Kâtibe yazılamadı"
            else -> ". Kâtibe yazılmadı"
        }
        speaker?.say(speech, chime = true)
        CarNotify.post(this, CarNotify.ID_DURAK, "Durak işi · ${a.price} TL", important = true)
        DurakNotify.post(this, job)
        scheduleCover()
    }

    /** v0.9.87 durak modu: yeni iş(ler). Mesajda birden çok iş varsa hepsi kaydedilir, kâtibe kendiliğinden yazılmaz. */
    private fun durakNewJobs(n: Notification, m: Durak.DispatcherMatch, a: Durak.Action.NewJobs, jobs: List<Durak.Job>,
                             now: Long, label: String, who: String) {
        val d = m.dispatcher
        val quiet = prefs.sleeping || cleaning
        val multi = a.total > 1
        val created = a.jobs.mapIndexed { i, p ->
            // Aynı anda gelen işlerin kimliği (= kabul anı) ayrı olsun
            val job = Durak.newJob(p, label.ifBlank { Portfolio.pretty(d.phone) }, now + i, Tracker.odometerKm, Tracker.shiftStart)
            DurakStore.add(this, job)
            val trips = Durak.history(jobs, p.phone).size
            Recorder.log(this, "DURAK", "Kâtipten iş ($who) · ${p.price?.let { "₺$it" } ?: "ücret yazılmamış"}" +
                (if (trips > 0) " · eski yolcu (${trips + 1}. kez)" else "") + (if (multi) " · mesajda ${a.total} iş" else "") +
                (if (!m.sure) " · kâtip yalnız adıyla tanındı" else "") + (if (quiet) " · uykuda: yalnız kaydedildi" else ""))
            Triple(job, p, trips)
        }
        if (quiet || created.isEmpty()) return
        var (job, p, trips) = created[0]
        if (!multi && p.price != null && durakAckAllowed(m)) job = durakAck(n, job.id, now) ?: job
        val shiftOpened = durakEnsureShift(created.map { it.first.id })
        val speech = buildString {
            if (multi) {
                append("Mesajda ${a.total} iş var, kâtibe yazılmadı. ")
                created.forEachIndexed { i, (j, pp, _) ->
                    if (i > 0) append(". ")
                    append("${i + 1}: ").append(j.routeLabel.replace(" → ", ", "))
                    pp.price?.let { append(", $it lira") }
                }
                append(". İşi alacaksan ekrandan al")
            } else {
                append("Durak işi: ").append(job.routeLabel.replace(" → ", ", "))
                p.price?.let { append(", $it lira") }
                if (trips > 0) append(", ${trips + 1}. kez")
                when {
                    p.price == null -> append(". Ücret yazılmamış, kâtibe yazılmadı. İşi alacaksan ekrandan al")
                    job.ackFailed -> append(". Kâtibe yazılamadı")
                    !m.sure && !job.acked -> append(". Kâtip numarasıyla tanınmadı, kâtibe yazılmadı. İşi alacaksan ekrandan al")
                }
            }
            if (shiftOpened) append(". Vardiya açıldı")
        }
        val prices = created.mapNotNull { it.second.price }
        // v0.9.87 durak modu: güzergâh kâtibin mesajından kesilir (ad, adres olabilir): kayda yalnız ücret yazılır
        val logLine = "Durak işi" + (if (multi) " ×${created.size}" else "") + " · " +
            (if (prices.isEmpty()) "ücret yazılmamış" else prices.joinToString(", ") { "₺$it" }) + " (güzergâh kayda yazılmaz)"
        speaker?.say(speech, chime = true, logText = logLine)
        CarNotify.post(this, CarNotify.ID_DURAK,
            if (multi) "Mesajda ${a.total} iş var: " + created.joinToString(" | ") { it.first.routeLabel }
            else "Durak işi: ${job.routeLabel}" + (p.price?.let { " · $it TL" } ?: " · ücret yazılmamış"),
            important = true, logText = logLine)
        DurakNotify.post(this, job)
        created.drop(1).forEach { DurakNotify.post(this, it.first) }
        scheduleCover()
    }

    /**
     * v0.9.87 durak modu: durak işi gelince vardiya kapalıysa açılır (km yalnız vardiya açıkken sayılır). Martı açılmaz
     * ([onShiftStarted] durak modunda Martı'ya dokunmaz). İşin başlangıç km'si vardiya açılınca yazılır. Açıldıysa true.
     */
    private fun durakEnsureShift(jobIds: List<Long>): Boolean {
        if (KeepAwakeService.running) return false
        try {
            val i = Intent(this, KeepAwakeService::class.java).setAction(KeepAwakeService.ACTION_START)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) {
            Recorder.log(this, "DURAK", "Vardiya açılamadı: ${e.message}")
            return false
        }
        durakShiftByJobAt = System.currentTimeMillis()
        Recorder.log(this, "DURAK", "Durak işi geldi, vardiya kapalıydı: vardiya açıldı (km sayılsın)")
        val fix = object : Runnable {
            var tries = 0
            override fun run() {
                val odo = Tracker.odometerKm
                if (odo == null) { if (++tries < 6) h.postDelayed(this, 1000); return }
                // v0.9.87 durak modu: sayacın vardiyası da yazılır (vardiya değişince km'ler birbirinden çıkarılmaz)
                val shift = Tracker.shiftStart
                jobIds.forEach { id ->
                    DurakStore.update(this@MartiAccessibilityService, id) {
                        if (it.odoStart < 0 && it.status == Durak.Status.OPEN) it.copy(odoStart = odo, odoStartShift = shift) else it
                    }
                }
            }
        }
        h.postDelayed(fix, 1000)
        return true
    }

    /**
     * v0.9.87 durak modu: kâtibin iş olmayan mesajı ("KAÇ DK", "NERDESİN", "05xx KAÇ DK"). Cevap yazılmaz; "Kâtipten son
     * mesajlar"a eklenir ve okunur. [cancel] ("yanlış attım / iptal"): [target] açık işe işaret konur (iş kendiliğinden
     * iptal edilmez). Mesaj metni kayda yazılmaz (gizli modda sesin kayıt satırı dahil).
     */
    private fun durakDispatcherNote(body: String, now: Long, who: String, cancel: Boolean, target: Durak.Job?) {
        val text = body.trim()
        if (text.isEmpty()) return
        // Bizim "Tamamdır"ımız WhatsApp bildiriminde görünürse kâtibin mesajı sayılmaz
        if (text.equals(prefs.durakAckText.trim(), true) && now - durakAckAt < 5 * 60_000) return
        // v0.9.88: bizim "boşum" yazımız da kâtibin mesajı sayılmaz
        if (durakFreeSentText.isNotBlank() && text.equals(durakFreeSentText.trim(), true) && now - durakFreeSentAt < 5 * 60_000) return
        prefs.durakNotes = Durak.encodeNotes(Durak.addNote(DurakStore.notes(prefs), text, now))
        val quiet = prefs.sleeping || cleaning
        val spoken = "Kâtip: ${text.lowercase(durakTr).take(120)}"
        if (cancel) {
            val j = target
            if (j != null) DurakStore.update(this, j.id) { it.copy(cancelHint = true) }
            Recorder.log(this, "DURAK", "Kâtip ($who) işi geri almış olabilir: " +
                if (j != null) "açık işe işaret kondu" else "eşleşen açık iş yok")
            if (quiet) return
            if (j != null) {
                speaker?.say("Kâtip işi geri aldı olabilir, kontrol et", chime = true)
                CarNotify.post(this, CarNotify.ID_DURAK, "Kâtip işi geri aldı olabilir, kontrol et", important = true)
            } else speaker?.say(spoken, chime = true, logText = "Kâtip mesajı okundu (metin kayda yazılmaz)")
            scheduleCover()
            return
        }
        Recorder.log(this, "DURAK", "Kâtipten iş dışı mesaj ($who): son mesajlara eklendi")
        if (quiet) return
        speaker?.say(spoken, chime = true, logText = "Kâtip mesajı okundu (metin kayda yazılmaz)")
        CarNotify.post(this, CarNotify.ID_DURAK, "Kâtipten mesaj", important = true)
    }

    /**
     * v0.9.87 durak modu: açık durak işinin yolcusu yazdı. Cevap yazılmaz (2. aşama); işe mesaj sayısı, kısa son mesaj ve
     * konum işareti yazılır, sesli okunur. Kayda metin yazılmaz (gizli modda sesin kayıt satırı dahil).
     */
    private fun durakFromPassenger(job: Durak.Job, body: String) {
        val text = body.trim()
        val loc = text.isNotEmpty() && (SubReply.isLocationPin(text) || SubReply.coords(text) != null || SubReply.mapsLink(text) != null)
        DurakStore.update(this, job.id) {
            it.copy(passengerMsgs = it.passengerMsgs + 1, passengerLoc = it.passengerLoc || loc,
                lastPassengerMsg = if (loc) "Konum attı" else text.take(80))
        }
        Recorder.log(this, "DURAK", if (loc) "Yolcu konum attı" else "Yolcu yazdı")
        if (prefs.sleeping || cleaning) return
        speaker?.say(if (loc) "Yolcu konum attı" else if (text.isEmpty()) "Yolcu yazdı" else "Yolcu yazdı: ${text.take(120)}", chime = true,
            logText = if (loc) "Yolcu konum attı" else "Yolcu yazdı (metin kayda yazılmaz)")
        CarNotify.post(this, CarNotify.ID_DURAK, if (loc) "Yolcu konum attı" else "Yolcu yazdı", important = true)
        scheduleCover()
    }

    // ------------------------------------------------------------ v0.9.88: kâtibe "boşum"

    /** v0.9.88: kâtibin son WhatsApp bildirimi (numarasına göre); "boşum" yanıtla eylemiyle buradan yazılır. */
    private val durakLastNotif = HashMap<String, Notification>()
    /** v0.9.88: boş bildirimi gönderimi sürüyor (aynı anda ikincisi yürütülmez). */
    private var durakFreeBusy = false
    private var durakFreeGen = 0
    /** v0.9.88: kendiliğinden (gün başı) son gönderimin anı ve vardiyası: aynı vardiyada bir kez, 10 dk kilit. */
    private var durakFreeAutoAt = 0L
    private var durakFreeAutoShift = -1L
    /** v0.9.88: kâtibe giden son boş yazısı ve anı (WhatsApp bildirimde gösterirse kâtip mesajı sayılmaz). */
    private var durakFreeSentText = ""
    private var durakFreeSentAt = 0L
    /** v0.9.88: vardiyayı durak işi açtı ([durakEnsureShift]); o vardiyanın başında "boşum" yazılmaz. */
    private var durakShiftByJobAt = 0L

    /** v0.9.88: konumun yaşı (ms); cihaz saatinden bağımsız. */
    private fun durakLocAge(l: Location): Long =
        (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000L

    private fun durakFreshLoc(): Location? = Tracker.lastLocation?.takeIf { durakLocAge(it) in 0..DURAK_LOC_FRESH_MS }

    /** v0.9.88: gönderim sürerken acil temizlik / uyku başladı ya da mod değişti: gönderim bırakılır. */
    // 18.12 kaydı: "Günü bitir"den sonra da gönderim sürüyordu (kâtibe "boşum" ya da "Konum alınamadı"); vardiya
    // kapandıysa da bırakılır ([Durak.freeAbort]). Vardiya kapanınca [onShiftEnded] kuşağı da artırır.
    private fun durakFreeAborted(gen: Int): Boolean =
        Durak.freeAbort(gen == durakFreeGen, cleaning, prefs.sleeping, prefs.durakMode, prefs.safeMode, Tracker.shiftActive)

    /** 18.12 kaydı: vardiya kapandı: süren boş bildirimi sessizce bırakılır. */
    fun onShiftEnded() {
        if (Looper.myLooper() != Looper.getMainLooper()) { h.post { onShiftEnded() }; return }
        if (durakFreeBusy) Recorder.log(this, "DURAK", "Kâtibe boş bildirimi bırakıldı: vardiya kapandı")
        durakFreeGen++
        durakFreeBusy = false
    }

    /**
     * v0.9.88: kâtibe GPS'ten bulunan yeri yazıp "boşum" der ([Durak.freeMessage], kalıp [Prefs.durakFreeText]).
     * [manual]: sürücü Durak ekranında "Boşum bildir"e bastı. false: gün başı ([onShiftStarted]); o zaman
     * [Prefs.durakStartFree] açık olmalı, açık durak işi olmamalı ve aynı vardiyada bir kez (10 dk kilit) yapılır.
     * Yalnız durak modunda, uykuda / temizlikte / güvenli modda değilken, kâtip kayıtlıyken. Önce kâtibin WhatsApp
     * bildiriminin yanıtla eylemi, olmazsa WhatsApp ekranında Gönder; o da olmazsa sesli uyarı + "Kâtibe yaz" bildirimi.
     * Kayda yer adı, numara, mesaj yazılmaz. Ana iş parçacığından çağrılır (değilse oraya taşınır).
     * 18.12 kaydı: başladıysa null, başlamadıysa nedeni döner ("Boşum bildir" yalnız başladıysa "yazılacak" der).
     */
    fun durakAnnounceFree(manual: Boolean): String? {
        if (Looper.myLooper() != Looper.getMainLooper()) { h.post { durakAnnounceFree(manual) }; return null }
        val now = System.currentTimeMillis()
        val dispatchers = DurakStore.dispatchers(prefs)
        val block = when {
            !prefs.durakMode -> "durak modu kapalı"
            prefs.safeMode -> "güvenli mod"
            prefs.sleeping || cleaning -> "uykuda"
            dispatchers.isEmpty() -> "kâtip kayıtlı değil"
            durakFreeBusy -> "gönderim zaten sürüyor"
            !Tracker.shiftActive -> "vardiya kapalı"
            !manual && !prefs.durakStartFree -> "ayar kapalı"
            !manual && DurakStore.open(this).isNotEmpty() -> "açık durak işi var"
            !manual && (Tracker.shiftStart == durakFreeAutoShift || now - durakFreeAutoAt < DURAK_FREE_LOCK_MS) -> "bu vardiyada yazıldı"
            else -> null
        }
        if (block != null) {
            Recorder.log(this, "DURAK", "Kâtibe boş bildirimi yapılmadı: $block" + if (manual) " (elle)" else " (gün başı)")
            if (manual && block != "uykuda") speaker?.say(when (block) {
                "kâtip kayıtlı değil" -> "Kâtip kayıtlı değil, önce kâtip ekle"
                "gönderim zaten sürüyor" -> "Kâtibe yazılıyor, bekle"
                "durak modu kapalı" -> "Durak modu kapalı"
                else -> "Kâtibe yazılmadı"
            })
            return block
        }
        if (!manual) { durakFreeAutoAt = now; durakFreeAutoShift = Tracker.shiftStart }
        durakFreeBusy = true
        val gen = ++durakFreeGen
        Recorder.log(this, "DURAK", "Kâtibe boş bildirimi başladı" + if (manual) " (elle)" else " (gün başı)")
        durakFreeWaitLoc(gen, manual, now)
        return null
    }

    /** v0.9.88: taze konum yoksa 3 sn'de bir bakılır, en çok 60 sn (vardiya yeni açıldı, GPS ısınıyor). */
    private fun durakFreeWaitLoc(gen: Int, manual: Boolean, t0: Long) {
        if (durakFreeAborted(gen)) { durakFreeStop(gen, "temizlik / uyku ya da mod değişti"); return }
        val loc = durakFreshLoc()
        if (loc == null) {
            if (System.currentTimeMillis() - t0 < DURAK_LOC_WAIT_MS) {
                h.postDelayed({ durakFreeWaitLoc(gen, manual, t0) }, 3000)
            } else durakFreeFail(gen, "Konum alınamadı, kâtibe yazılmadı", "Konum alınamadı", "konum yok")
            return
        }
        val lat = loc.latitude; val lon = loc.longitude
        subIo.execute {
            val place = try {
                if (!android.location.Geocoder.isPresent()) null else {
                    @Suppress("DEPRECATION")
                    val a = android.location.Geocoder(this, Locale("tr", "TR")).getFromLocation(lat, lon, 1)?.firstOrNull()
                    a?.let { Durak.placeLabel(it.subLocality, it.subAdminArea, it.locality, it.thoroughfare) }
                }
            } catch (_: Exception) { null }
            h.post {
                if (durakFreeAborted(gen)) { durakFreeStop(gen, "temizlik / uyku ya da mod değişti"); return@post }
                // Beklerken kâtipten iş geldiyse gün başı "boşum"u gitmez
                if (!manual && DurakStore.open(this).isNotEmpty()) { durakFreeStop(gen, "beklerken durak işi geldi"); return@post }
                if (place == null) durakFreeFail(gen, "Yer bulunamadı, kâtibe yazılmadı", "Yer adı bulunamadı", "yer adı yok")
                else durakFreeSend(gen, manual, place, Durak.freeMessage(prefs.durakFreeText, place), DurakStore.dispatchers(prefs), 0, 0)
            }
        }
    }

    private fun durakFreeStop(gen: Int, why: String) {
        if (gen == durakFreeGen) durakFreeBusy = false
        Recorder.log(this, "DURAK", "Kâtibe boş bildirimi bırakıldı: $why")
    }

    /** v0.9.88: konum / yer adı yok: yazılmaz; sesli uyarı + "Kâtibe yaz" bildirimi (yer olmadan "Boşum"). */
    private fun durakFreeFail(gen: Int, speech: String, why: String, logWhy: String) {
        if (gen == durakFreeGen) durakFreeBusy = false
        prefs.durakFreeAt = System.currentTimeMillis(); prefs.durakFreeOk = false
        Recorder.log(this, "DURAK", "Kâtibe boş bildirimi gitmedi: $logWhy")
        speaker?.say(speech)
        DurakStore.dispatchers(prefs).firstOrNull()?.let {
            DurakNotify.postFree(this, it.phone, Durak.freeMessage(prefs.durakFreeText, ""), why)
        }
    }

    /** v0.9.88: kâtibin "yanıtla" eylemli WhatsApp bildirimleri: önce bellekteki son bildirim, sonra çekmecedekiler. */
    private fun durakReplyCandidates(d: Durak.Dispatcher): List<Notification> {
        val out = ArrayList<Notification>()
        durakLastNotif[d.phone]?.let { out += it }
        CleanNotifListener.whatsAppActive()?.forEach { (title, n) ->
            if (n.extras?.getBoolean("android.isGroupConversation", false) == true) return@forEach
            val m = Durak.matchDispatcher(listOf(d), title)
            if (m != null && m.sure && out.none { it === n }) out += n
        }
        return out
    }

    /**
     * v0.9.88: kâtiplere sırayla yazılır ([i]: sıradaki kâtip, [okCount]: gidenler). (a) yanıtla eylemi, (b) WhatsApp
     * ekranında Gönder (ekran açık ve kilitsizken, aramada değilken), (c) olmazsa uyarı + bildirim.
     */
    private fun durakFreeSend(gen: Int, manual: Boolean, place: String, text: String, list: List<Durak.Dispatcher>, i: Int, okCount: Int) {
        if (durakFreeAborted(gen)) { durakFreeStop(gen, "temizlik / uyku ya da mod değişti"); return }
        if (i >= list.size) { durakFreeDone(gen, place, text, okCount, list.size); return }
        val d = list[i]
        // (a) bildirimin yanıtla eylemi (WhatsApp açılmaz)
        for (n in durakReplyCandidates(d)) {
            if (SubIo.send(this, n, text)) {
                durakFreeSentText = text; durakFreeSentAt = System.currentTimeMillis()
                Recorder.log(this, "DURAK", "Kâtibe boş bildirimi yanıtla eylemiyle gitti (${i + 1}/${list.size})")
                durakFreeSend(gen, manual, place, text, list, i + 1, okCount + 1)
                return
            }
        }
        // (b) WhatsApp ekranından
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        val screenOk = pm?.isInteractive == true && !isLocked() && !inCall()
        // 18.12 kaydı: kâtibin bildirimlerinin geldiği WhatsApp (İşletme olabilir); bilinmiyorsa kurulu olan
        val installed = CallGuard.WHATSAPP_PACKAGES.filter { p ->
            try { packageManager.getPackageInfo(p, 0); true } catch (_: Exception) { false }
        }
        val pkg = Durak.waPackage(Durak.dispatcherPkg(prefs.durakDispatcherPkgs, d.phone), installed)
        if (!screenOk || pkg == null) {
            Recorder.log(this, "DURAK", "Kâtibe boş bildirimi: yanıtla eylemi yok, WhatsApp ekranı denenmedi (" +
                (if (pkg == null) "WhatsApp yüklü değil" else "ekran kapalı / kilitli ya da aramada") + ")")
            durakFreeMiss(d, text)
            durakFreeSend(gen, manual, place, text, list, i + 1, okCount)
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Portfolio.waLink(d.phone, text))).setPackage(pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Recorder.log(this, "DURAK", "Kâtibe boş bildirimi: WhatsApp açılamadı: ${e.javaClass.simpleName}")
            durakFreeMiss(d, text)
            durakFreeSend(gen, manual, place, text, list, i + 1, okCount)
            return
        }
        Recorder.log(this, "DURAK", "Kâtibe boş bildirimi: WhatsApp ekranından yazılıyor (${i + 1}/${list.size})")
        // 18.12 kaydı: ilk bakış startActivity'nin hemen ardından değil (o an öndeki başka sohbet bulunuyordu)
        val t0 = System.currentTimeMillis()
        val onDone: (Boolean) -> Unit = { ok ->
            if (ok) {
                durakFreeSentText = text; durakFreeSentAt = System.currentTimeMillis()
                Recorder.log(this, "DURAK", "Kâtibe boş bildirimi WhatsApp ekranından gitti")
            } else {
                Recorder.log(this, "DURAK", "Kâtibe boş bildirimi: WhatsApp'ta Gönder'e basılamadı")
                durakFreeMiss(d, text)
            }
            // Sürücü WhatsApp'ta kalmasın: Co-Pilot öne gelir (elle istenip gitmediyse yazı hazır WhatsApp'ta kalır)
            if (ok || !manual) durakBringApp()
            durakFreeSend(gen, manual, place, text, list, i + 1, okCount + if (ok) 1 else 0)
        }
        h.postDelayed({ durakFreePressSend(gen, pkg, d, list, text, t0, clicked = false, done = onDone) }, DURAK_SEND_FIRST_MS)
    }

    /**
     * v0.9.88: WhatsApp sohbetinde Gönder aranır (300 ms'de bir, en çok 8 sn). Bastıktan sonra yazı alanı
     * ("<paket>:id/entry") boşaldıysa ya da Gönder kaybolduysa gitti sayılır. Temizlik / uyku başlarsa hemen bırakılır.
     * 18.12 kaydı: önceki kâtibin zaman aşımına uğramış sohbetinde (aynı hazır yazıyla) ya da yolcunun taslağında Gönder'e
     * basılabiliyordu. Artık yalnız sohbet başlığı ("<paket>:id/conversation_contact_name") bu kâtibe eşlenirse ve yazı
     * alanında tam bu yazı varsa ([Durak.freeChatOk]), yalnız o sohbetteki viewId "<paket>:id/send" düğümüne basılır.
     */
    private fun durakFreePressSend(gen: Int, pkg: String, d: Durak.Dispatcher, list: List<Durak.Dispatcher>, text: String,
                                   t0: Long, clicked: Boolean, done: (Boolean) -> Unit) {
        if (durakFreeAborted(gen)) { durakFreeStop(gen, "temizlik / uyku ya da mod değişti"); return }
        val root = rootOf(pkg)
        val sendId = "$pkg:id/send"
        val title = root?.let { r -> findNodeBy(r) { it.viewIdResourceName == "$pkg:id/conversation_contact_name" } }
            ?.let { (it.text ?: it.contentDescription)?.toString() }
        val entry = root?.let { r -> findNodeBy(r) { it.viewIdResourceName == "$pkg:id/entry" } }
        val send = root?.let { r -> findNodeBy(r) { it.viewIdResourceName == sendId } }
        if (clicked && root != null) {
            val sameChat = title != null && Durak.matchDispatcher(list, title)?.dispatcher?.phone == d.phone
            if (sameChat && (send == null || (entry != null && entry.text.isNullOrBlank()))) { done(true); return }
        }
        if (System.currentTimeMillis() - t0 > DURAK_SEND_WAIT_MS) { done(false); return }
        if (send != null && send.isVisibleToUser &&
            Durak.freeChatOk(list, d, title, entry?.text?.toString(), text) && clickNode(send)) {
            h.postDelayed({ durakFreePressSend(gen, pkg, d, list, text, t0, clicked = true, done = done) }, 600)
            return
        }
        h.postDelayed({ durakFreePressSend(gen, pkg, d, list, text, t0, clicked, done) }, 300)
    }

    /** v0.9.88: Co-Pilot öne getirilir (WhatsApp'tan dönüş). */
    private fun durakBringApp() {
        try {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } catch (e: Exception) {
            Recorder.log(this, "DURAK", "Co-Pilot öne getirilemedi: ${e.message}")
        }
    }

    /** v0.9.88: bu kâtibe yazılamadı: "Kâtibe yaz" bildirimi (hazır yazıyla). */
    private fun durakFreeMiss(d: Durak.Dispatcher, text: String) {
        DurakNotify.postFree(this, d.phone, text, "Bildirime dokunup Gönder'e bas")
    }

    private fun durakFreeDone(gen: Int, place: String, text: String, okCount: Int, total: Int) {
        if (gen == durakFreeGen) durakFreeBusy = false
        val ok = okCount > 0
        prefs.durakFreeAt = System.currentTimeMillis(); prefs.durakFreeOk = ok
        if (ok) {
            if (okCount == total) DurakNotify.cancelFree(this)
            speaker?.say("Kâtibe yazıldı: $place civarı boşum", logText = "Kâtibe boş bildirimi gitti (yer kayda yazılmaz)")
        } else speaker?.say("Kâtibe yazılamadı")
        Recorder.log(this, "DURAK", "Kâtibe boş bildirimi bitti: $okCount/$total kâtibe gitti")
    }

    private val durakLearnWin = HashMap<Int, Long>()
    private val durakLearnCount = HashMap<Long, Int>()
    private var durakOpenReadAt = 0L
    private var durakOpenId = 0L

    /**
     * v0.9.87 durak modu (2. aşama hazırlığı): açık durak işi varken WhatsApp öndeyse ekranın yapısı kayda yazılır:
     * sınıf adı, viewId, tıklanabilir mi (*), sınırlar. Yazı ve contentDescription YAZILMAZ. İş başına en çok 6 kez, aynı
     * pencere için 15 sn'de bir.
     */
    private fun durakLearnScreen(pkg: String, event: AccessibilityEvent) {
        if (prefs.sleeping) return
        val now = System.currentTimeMillis()
        val win = event.windowId
        if (now - (durakLearnWin[win] ?: 0L) < 15_000) return
        if (now - durakOpenReadAt > 5000) {
            durakOpenReadAt = now
            durakOpenId = try { DurakStore.open(this).lastOrNull()?.id ?: 0L } catch (_: Exception) { 0L }
        }
        val id = durakOpenId
        if (id == 0L) return
        val c = durakLearnCount[id] ?: 0
        if (c >= 6) return
        val root = rootOf(pkg) ?: return
        if (durakLearnWin.size > 40) durakLearnWin.clear()
        durakLearnWin[win] = now
        durakLearnCount[id] = c + 1
        val sb = StringBuilder()
        val end = now + 400
        var count = 0
        fun walk(nd: AccessibilityNodeInfo?, depth: Int) {
            if (nd == null || depth > 25 || count >= 120 || System.currentTimeMillis() > end) return
            count++
            val r = Rect()
            nd.getBoundsInScreen(r)
            val cls = nd.className?.toString()?.substringAfterLast('.') ?: "?"
            val vid = nd.viewIdResourceName?.substringAfter(":id/")
            sb.append(" | ").append(depth).append(':').append(cls)
            if (!vid.isNullOrBlank()) sb.append('#').append(vid)
            if (nd.isClickable) sb.append('*')
            sb.append('[').append(r.left).append(',').append(r.top).append(',').append(r.right).append(',').append(r.bottom).append(']')
            for (i in 0 until nd.childCount) walk(try { nd.getChild(i) } catch (_: Exception) { null }, depth + 1)
        }
        try { walk(root, 0) } catch (_: Exception) {}
        Recorder.log(this, "DURAK EKRAN", "WhatsApp yapısı (${c + 1}/6 · ${event.className?.toString()?.substringAfterLast('.') ?: "?"} · " +
            "$count öğe)$sb")
    }

    /**
     * v0.9.81 abone portföyü: WhatsApp mesaj bildirimi portföydeki birinden mi, rehberde olmayan bir numaradan mı?
     * Yeni numara "Yeni yazanlar"a alınır (sürücü oradan portföye ekler). Rehberdeki başka kişiler müşteri sayılmaz.
     * Kayda mesaj metni ve numara yazılmaz.
     */
    private fun handleWhatsAppMessage(n: Notification?, pkg: String, title: String, body: String, texts: List<String>) {
        if (n == null || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (CallGuard.isWhatsAppIncomingCall(pkg, n.category, texts)) return
        // v0.9.87 durak modu: kâtibin ve açık durak işinin yolcusunun mesajı portföye / abone cevabına gitmez
        if (prefs.durakMode && durakMessage(n, title, body, pkg)) return
        when (val seen = PortfolioStore.onWhatsAppMessage(prefs, title, body, System.currentTimeMillis())) {
            is Portfolio.Seen.FromCustomer -> {
                Recorder.log(this, "PORTFÖY", "WhatsApp: aboneden mesaj (${CallGuard.initials(seen.customer.name)})")
                subscriberMessage(n, seen.customer, body)
            }
            is Portfolio.Seen.NewNumber -> Recorder.log(this, "PORTFÖY", "WhatsApp: rehberde olmayan numara yazdı" +
                (if (seen.viaQr) " · QR mesajıyla" else "") + " · bekleyen ${seen.pending.size}")
            Portfolio.Seen.Other -> {}
        }
    }

    /**
     * 18.12 kaydı: konuşma yalnız bellekteydi; servis yeniden başlayınca abonenin "iptal"i tanınmıyor, Martı Meşgul'de
     * kalıyordu. Abone başına adım prefs'e yazılır; onaylı iş varsa konuşması CONFIRMED olarak geri yüklenir.
     */
    private val subTalks: HashMap<String, SubReply.Talk> by lazy {
        HashMap(SubReply.decodeTalks(prefs.subTalks)).also { m ->
            SubReply.decodeJob(prefs.subJob)?.let { j -> if (m[j.phone]?.step != SubReply.Step.CONFIRMED) m[j.phone] = SubReply.talkOf(j) }
        }
    }
    private fun saveSubTalks() { prefs.subTalks = SubReply.encodeTalks(subTalks, System.currentTimeMillis()) }
    private val subDedup = SubReply.Dedup()
    private val subIo = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Meşgul'e alma bu ana kadar denenir (onaylı işin süresi); bellekte değil, işin kendisinden hesaplanır. */
    private val subBusyUntil get() = SubReply.decodeJob(prefs.subJob)?.let { it.at + SubReply.JOB_MS } ?: 0L

    /**
     * 18.12 kaydı: onaylı abone işinin süresi dolunca sürücü uyarılır. İş kendiliğinden kapatılmaz, Martı Müsait'e
     * alınmaz (araçta abone olabilir; asistan Müsait'e kendisi geçmez). Kapatma: ana sayfadaki iş kartı ([subJobEnded]).
     */
    private val subExpireTick = Runnable {
        val now = System.currentTimeMillis()
        if (SubReply.expiredJob(prefs.subJob, now) != null) {
            Recorder.log(this, "PORTFÖY", "Abone işinin süresi doldu: sürücü uyarıldı, Martı durumuna dokunulmadı")
            speaker?.say(SubReply.EXPIRED_SPEECH, chime = true)
        } else SubReply.openJob(prefs.subJob, now)?.let { scheduleSubExpire(it) }
    }
    private fun scheduleSubExpire(j: SubReply.Job) {
        h.removeCallbacks(subExpireTick)
        h.postDelayed(subExpireTick, (j.at + SubReply.JOB_MS - System.currentTimeMillis()).coerceAtLeast(1000L))
    }

    /** Servis açılışında: kayıtlı abone işi varsa süre sayacı ve (henüz alınmadıysa) Meşgul'e alma yeniden kurulur. */
    private fun subRestore() {
        val now = System.currentTimeMillis()
        if (SubReply.expiredJob(prefs.subJob, now) != null) { h.postDelayed(subExpireTick, 5000); return }
        val j = SubReply.openJob(prefs.subJob, now) ?: return
        Recorder.log(this, "PORTFÖY", "Onaylı abone işi geri yüklendi (${CallGuard.initials(j.name)})")
        scheduleSubExpire(j)
        if (!prefs.subBusySet) { h.removeCallbacks(subBusyTick); h.postDelayed(subBusyTick, 5000) }
    }

    /** 18.12 kaydı: Martı işi bitince Meşgul'e alma 4 sn'lik yoklamaya bırakılmaz, hemen denenir. */
    private fun subBusyKick() {
        if (SubReply.openJob(prefs.subJob, System.currentTimeMillis()) == null || prefs.subBusySet) return
        h.removeCallbacks(subBusyTick); h.post(subBusyTick)
    }
    /**
     * v0.9.83: abone işi onaylandı → Martı Meşgul'e alınır ki araya Martı teklifi girmesin. Martı yolcusu varken
     * dokunulmaz; iş bitince (yeni teklif gelmeden) alınır. Abone işi kapatılır ya da iptal edilirse vazgeçilir.
     * İş bitince Müsait'e dönüş: [subJobEnded].
     */
    private val subBusyTick = object : Runnable {
        override fun run() {
            val open = SubReply.decodeJob(prefs.subJob) != null && System.currentTimeMillis() < subBusyUntil
            when (SubReply.busyAct(martiOn() && prefs.subBusyOnConfirm, Tracker.shiftActive, prefs.sleeping || cleaning,
                open, phase != Tracker.Phase.NONE, runner.busy)) {
                SubReply.BusyAct.NOW -> { Recorder.log(this@MartiAccessibilityService, "PORTFÖY", "Abone işi onaylı: Martı Meşgul'e alınıyor"); prefs.subBusySet = true; startSetAvailable(false) }
                SubReply.BusyAct.WAIT -> h.postDelayed(this, 4000)
                SubReply.BusyAct.SKIP -> {}
            }
        }
    }

    /**
     * v0.9.84: abone işi bitti (ana sayfadan "İşi kapat" ya da abone iptal etti). Martı'yı bu iş için asistan
     * Meşgul'e aldıysa yeniden Müsait'e alır; sürücü molaya kendi çıktıysa dokunmaz.
     */
    fun subJobEnded(why: String) {
        h.removeCallbacks(subBusyTick)
        h.removeCallbacks(subExpireTick)
        val go = SubReply.availableAfter(martiOn() && prefs.subBusyOnConfirm, prefs.subBusySet, Tracker.shiftActive,
            prefs.sleeping || cleaning, phase != Tracker.Phase.NONE)
        prefs.subBusySet = false
        Recorder.log(this, "PORTFÖY", "Abone işi bitti ($why): " + if (go) "Martı Müsait'e alınıyor" else "Martı durumuna dokunulmadı")
        if (go) startSetAvailable(true)
    }

    /**
     * v0.9.82: portföydeki abonenin WhatsApp mesajına otomatik cevap ([SubReply]): müsaitlik, süre, ücret, konum.
     * Cevap bildirimin kendi "Yanıtla" eylemiyle gider. Kayda mesaj metni, adres ve numara yazılmaz.
     */
    private fun subscriberMessage(n: Notification, c: Portfolio.Customer, body: String) {
        if (!prefs.subAutoReply || prefs.sleeping) return
        if (n.extras?.getBoolean("android.isGroupConversation", false) == true) return
        val now = System.currentTimeMillis()
        if (!subDedup.fresh(c.phone, body, now)) return
        val who = CallGuard.initials(c.name)
        val here = Tracker.lastLocation?.takeIf { now - Tracker.lastFixAt < 5 * 60_000 }?.let { SubReply.Place(it.latitude, it.longitude, "") }
        // 18.12 kaydı: başka abonenin onaylı işi ve sürücünün kendi Meşgul'ü (mola) de müsaitliğe katılır
        val job = SubReply.openJob(prefs.subJob, now)
        val avail = SubReply.availOf(Tracker.shiftActive, phase == Tracker.Phase.NONE, phase == Tracker.Phase.DROPOFF,
            if (phase == Tracker.Phase.DROPOFF) replyFacts(now).etaMin?.plus(3) else null,
            otherJob = job != null && job.phone != c.phone, driverBusy = busyByDriverAt != 0L && !prefs.subBusySet)
        // İş ana sayfadan kapatıldıysa konuşma da biter: abone yeniden araç isteyebilir
        if (subTalks[c.phone]?.step == SubReply.Step.CONFIRMED && job?.phone != c.phone) subTalks.remove(c.phone)
        val asked = subTalks[c.phone]?.step.let { it == SubReply.Step.ASK_PICKUP || it == SubReply.Step.ASK_DROP }
        // 18.12 kaydı: yolcu varken süre Martı işinin varışından hesaplanır; varış adresi haritada aranır
        val dropAddr = Nav.dropAddr.takeIf { avail is SubReply.Avail.Busy && it.isNotBlank() }
        val wantsOffer = asked && subTalks[c.phone]?.step == SubReply.Step.ASK_DROP
        subIo.execute {
            val place = try { SubIo.resolve(this, body, asked, here) } catch (_: Exception) { null }
            val martiDrop = if (wantsOffer && place != null && dropAddr != null) try { SubIo.find(this, dropAddr, here) } catch (_: Exception) { null } else null
            h.post {
                val out = SubReply.step(c, subTalks[c.phone], body, place, avail, prefs.subTariff, here, System.currentTimeMillis(), martiDrop)
                subTalks[c.phone] = out.talk
                saveSubTalks()
                var note = out.notify
                if (out.reply != null) {
                    if (SubIo.send(this, n, out.reply)) Recorder.log(this, "PORTFÖY", "Aboneye cevap gitti ($who) · adım ${out.talk.step}")
                    else {
                        Recorder.log(this, "PORTFÖY", "Aboneye cevap gönderilemedi ($who): bildirimde yanıtla eylemi yok")
                        note = "${c.name} yazdı, otomatik cevap gönderilemedi"
                    }
                }
                val t = out.talk
                if (out.confirmed && t.pickup != null && t.drop != null) {
                    val j = SubReply.Job(c.phone, c.name, t.pickup, t.drop, t.price, System.currentTimeMillis())
                    prefs.subJob = SubReply.encodeJob(j)
                    scheduleSubExpire(j)
                }
                if (out.cancelled) { prefs.subJob = ""; subJobEnded("abone iptal etti") }
                if (out.confirmed) { h.removeCallbacks(subBusyTick); h.post(subBusyTick) }
                note?.let {
                    Recorder.log(this, "PORTFÖY", "Sürücüye: " + it.replace(c.name, who).substringBefore(". Alış"))
                    CarNotify.post(this, CarNotify.ID_CHAT, it, important = true)
                    speaker?.say(it, chime = out.confirmed)
                    scheduleCover()
                }
            }
        }
    }

    /** Son reddedilen WhatsApp aramasının anı: aynı arama bildirimi tekrar tekrar gelir (10 sn kilit). */
    private var waRejectAt = 0L
    private var waRingLogAt = 0L

    /**
     * 15.12 kaydı: vardiyada WhatsApp aramaları da dikkat dağıtıyor. Gelen sesli/görüntülü WhatsApp araması bildirimin
     * "Reddet" aksiyonuyla reddedilir; ad bildirim başlığındadır (rehberle eşleştirilmez, SMS gönderilmez).
     */
    private fun handleWhatsAppCall(n: Notification?, pkg: String, title: String, texts: List<String>) {
        if (n == null || !prefs.callGuard || !KeepAwakeService.running) return
        if (!CallGuard.isWhatsAppIncomingCall(pkg, n.category, texts)) return
        val now = System.currentTimeMillis()
        if (now - waRejectAt < 10_000) return
        // 16.12 kaydı: iş yokken WhatsApp araması da reddedilmez (aynı arama bildirimi tekrar gelir: 10 sn kilit)
        if (!CallJob.rejectWhatsApp(jobActiveForCalls())) {
            if (now - waRingLogAt > 10_000) Recorder.log(this, "ARAMA", "WhatsApp araması: çalıyor (iş yok) · reddedilmedi")
            waRingLogAt = now
            return
        }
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
        val wasVisible = offerVisible
        offerVisible = true
        martiNeedsUser = false
        // Aynı teklif 5 sn'den uzun kaybolup geri geldiyse yeni teklif say (yeniden sunulmuş).
        val reoffered = offerGoneAt > 0L && now - offerGoneAt > 5000
        offerGoneAt = 0L
        if (key == lastOfferKey && now - lastOfferAt < 90_000 && !reoffered) {
            // 17.12 incelemesi: "kabul edilemedi" denip kabulü iptal edilen teklif geri geldiyse kabul yeniden kurulur
            if (lostCancelSeq == offerSeq) rearmLostAccept(key, now, texts)
            return
        }
        // Önceki teklif ekrandan kalkmadan yenisi geldi: önceki kabul edilmediyse sayılır
        if (wasVisible) noteOfferMissed(now)
        offerSeq++
        lastOfferKey = key
        lastOfferAt = now
        skippedKey = null
        available = true
        // 17.12 kaydı: teklif geldi = Müsait; Meşgul hatırlatması ve perde notu biter ([BusyRemind])
        endBusyRemind("teklif geldi (Müsait)")
        // v0.9.76: perde açıkken (ya da kısa süreliğine aralanmışken) gelen teklif perdede kalır
        val coverUp = OfferPlace.onCover(cover?.isShown == true, now < peekUntil)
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
            // v0.9.76 (sürücü isteği, 17.12 kayıtları 21:41 / 21:47 / 22:27): perde açıksa teklif perdede gösterilir, perde
            // kapanıp Martı ekranı açılmaz. Perde kapalıysa eskisi gibi yan kartta: perde iş kabul edilince açılır.
            // İlk anlarda ekran dokunmaya kapalı (o an değen parmak sayılmasın)
            offerOnCover = coverUp
            if (!offerOnCover) {
                coverIdleOk = false
                if (prefs.bubble) bubble?.shield(1500)
            }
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
        // v0.9.45: teklif anında çalan sesler ve ses düzeyleri (Martı'nın zilinin izi öğrenilsin)
        ringRadar?.let { r ->
            Recorder.log(this, "ZIL", "Teklif anında çalan sesler: ${RingSense.describe(r.current())} · ${r.levels()}" +
                if (FastAccept.surfaced(surfacedAt, now)) " · Martı ${(now - surfacedAt)} ms önce arkadan öne getirildi" else "")
        }

        val mode = when (v.level) {
            Verdict.Level.GOOD -> Bubble.Mode.GOOD
            Verdict.Level.OK -> Bubble.Mode.OK
            Verdict.Level.BAD -> Bubble.Mode.BAD
        }
        bubble?.setMode(mode)
        h.removeCallbacks(idleReset)
        h.postDelayed(idleReset, 25_000)

        // 16.12 kaydı: vardiya kaydı açık, servis kapalıysa sürdürülür (bu teklifte iş kartı yine açılır, bkz. refreshCover)
        resumeHalfShift("teklif geldi")
        // Otomatik kabul kuralları
        cancelAccept()
        cancelReject()
        // Kurallar Ayarlar > Kabul'den (yolcu uzaklığı, yolculuk km'si, ücret, net, kârlı / makul)
        val why: String? = autoWhy(v, queuedNow, multiStop)
        offerNoAuto = why?.takeIf { prefs.autoAccept && it != "kapalı" }
        // Not: teklif gelmeden ÖNCEKİ dokunuşlar artık engel değil (v0.6.1'de selfie sonrası "Yolculuğa Hazırım"a
        // basmak 51 TL/km'lik işi kaçırttı). Sadece geri sayım sırasında Martı'ya dokunursan kabul iptal olur.
        val auto = why == null
        if (!auto && prefs.autoAccept) Recorder.log(this, "ASISTAN", "Otomatik kabul yapılmadı: $why")
        // 17.12 kaydı: otomatik reddet (varsayılan kapalı). Yalnız iş yokken gelen, tek duraklı ZARAR işte ve Martı'daki
        // kabul oranı eşiğin üstündeyken; bütün kapılar [AutoReject.reason]'da. Otomatik kabul kararı değişmez.
        val rejectIn = rejectInput(v, queuedNow, multiStop, now)
        val noReject = if (auto) "otomatik kabul var" else AutoReject.reason(rejectIn)
        val rejecting = !auto && noReject == null
        offerNoReject = noReject?.takeIf { !auto && AutoReject.worthTelling(rejectIn) }
        offerNoReject?.let { Recorder.log(this, "ASISTAN", "Otomatik ret yok: $it") }

        // 17.12 kaydı (15:45:07): kural gereği kabul yoksa sebep sese ve araç kartına da eklenir ([OfferSpeech])
        val speech = OfferSpeech.build(v, queuedNow, multiStop, auto, prefs.autoAccept, why, rejecting)
        // Kârlı / makul / zarar işin sesi ayrı (çoklu durakta karar sürücünün: makul sesi)
        val toneLevel = if (multiStop && v.level != Verdict.Level.BAD) Verdict.Level.OK else v.level
        // 17.12 incelemesi: gizli modda (varsayılan açık) "Otomatik kabul yok …" / "Reddediyorum." eki yalnız ton
        // olarak çalıyordu, hiç duyulmuyordu. İş yokken gelen teklifte bu ek varsa cümle söylenir ([OfferSpeech.aloud]);
        // sıradaki teklifte (yolcu araçta) ve ek yokken eskisi gibi ton.
        val aloud = OfferSpeech.aloud(queuedNow, multiStop, auto, prefs.autoAccept, why, rejecting)
        if (prefs.speakOffers) speaker?.say(speech, always = aloud, chime = true, tone = Sounds.jobTone(toneLevel))
        else if (prefs.discreet) Sounds.newJob(this, toneLevel)
        // Araç ekranına kısa kart: zarar işler için uyarı çıkarılmaz (sessizce güncellenir)
        CarNotify.post(this, CarNotify.ID_JOB, (if (queuedNow) "Sıradaki teklif · " else "Teklif · ") +
            (if (multiStop) "ÇOKLU DURAK, mesafe belirsiz · " else "") + v.summary() + when {
                auto -> " · kabul ediliyor"
                rejecting -> " · reddediliyor"
                offerNoAuto != null -> " · otomatik kabul yok: $offerNoAuto"
                else -> ""
            }, important = v.level != Verdict.Level.BAD)
        if (auto) scheduleAccept(mode, key, AcceptTiming.timerPct(texts))
        else if (rejecting) scheduleReject(key, offerSeq, AcceptTiming.timerPct(texts))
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

    /** Otomatik kabulün yapılmama sebebi (kabul edilecekse null). Kurallar Ayarlar > Kabul'den; tek yer. */
    private fun autoWhy(v: Verdict, queuedNow: Boolean, multiStop: Boolean): String? = when {
        !martiOn() || !prefs.autoAccept -> "kapalı"
        !KeepAwakeService.running -> "vardiya kapalı"
        else -> AutoAccept.reject(v, prefs.autoRules, queuedNow, multiStop,
            // 18.12 kaydı: süresi dolmuş ama sürücünün kapatmadığı abone işi de otomatik kabulü durdurur
            subJob = SubReply.holdsAutoAccept(prefs.subJob))
    }

    /**
     * 17.12 incelemesi: [offerLostCheck] bekleyen kabulü iptal edip "kabul edilemedi" dedikten sonra aynı teklif
     * 5 sn içinde ekrana dönerse kabul yeniden kurulmuyordu (eski kodda geri sayım sürer, süre dolunca basılırdı).
     * Karar [OfferLost.rearm]: teklif başına bir kez, kurallar hâlâ "kabul" diyorsa ve sürücü karar vermediyse. Kabul
     * kararı / eşikler değişmez: teklif geldiği andaki hesabın aynısı ([autoWhy]); basış anında teklif yine doğrulanır.
     */
    private fun rearmLostAccept(key: String, now: Long, texts: List<String>) {
        val seq = offerSeq
        val cancelled = lostCancelSeq == seq && lostCancelKey == key
        lostCancelSeq = 0L; lostCancelKey = null   // karar teklif başına bir kez verilir
        val v = offerVerdict ?: return
        val queuedNow = phase != Tracker.Phase.NONE
        val go = OfferLost.rearm(OfferLost.Back(
            cancelledForThis = cancelled, alreadyRearmed = rearmedSeq == seq,
            pending = pendingAccept != null || pendingReject != null,
            stillAuto = autoWhy(v, queuedNow, offerMultiStop) == null,
            sameState = queuedNow == offerQueued,
            skipped = skippedKey == key,
            acceptTapped = acceptTapKey == key && now - acceptTapAt < OfferLost.TAP_FRESH_MS,
            driverActed = acceptDroppedSeq == seq || (lastOfferAt > 0L && martiTouchAt >= lastOfferAt),
        ))
        if (!go) { Recorder.log(this, "ASISTAN", "Teklif yeniden ekranda: otomatik kabul yeniden kurulmadı"); return }
        rearmedSeq = seq
        lostSaidSeq = 0L   // yeniden kurulan kabul de düşerse sürücüye yine söylenir
        Recorder.log(this, "ASISTAN", "Teklif yeniden ekranda ('kabul edilemedi' denmişti): otomatik kabul yeniden kuruluyor")
        val text = OfferLost.BACK_SPEECH + OfferSpeech.ACCEPT
        speaker?.say(text, always = !queuedNow, chime = true, tone = Sounds.jobTone(v.level))
        CarNotify.post(this, CarNotify.ID_JOB, "Teklif yeniden geldi · " + v.summary() + " · kabul ediliyor", important = true)
        if (statusNote == OfferLost.CLOSED || statusNote == OfferLost.WITHDRAWN) sayStatus("")
        val mode = when (v.level) {
            Verdict.Level.GOOD -> Bubble.Mode.GOOD
            Verdict.Level.OK -> Bubble.Mode.OK
            Verdict.Level.BAD -> Bubble.Mode.BAD
        }
        scheduleAccept(mode, key, AcceptTiming.timerPct(texts))
    }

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
        // 17.12 kaydı: Martı'ya göre kabul edilmeyen her teklif oranı düşürür; son okumadan beri kaçanlar sayılır ([AutoReject])
        prefs.missedSinceRate = prefs.missedSinceRate + 1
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
        val scheduledAt = System.currentTimeMillis()
        // v0.9.45: arkadan öne getirilen Martı'da bulunan teklif geç görülmüştür (16.12 03:55, 04:19): en kısa bekleme
        val timed = AcceptTiming.delayMs(setting, timerPct)
        val delay = FastAccept.delayMs(timed, surfacedAt, scheduledAt)
        if (delay < timed) Recorder.log(this, "ASISTAN", "Teklif Martı arkadan öne getirilince bulundu: bekleme ${timed / 1000.0} sn yerine ${delay / 1000.0} sn")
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
            delay == setting -> " · teklif süresi %${AcceptTiming.shownPct(timerPct)} (kalan ~${AcceptTiming.remainingMs(timerPct) / 100 / 10.0} sn)"
            else -> " · teklif süresi %${AcceptTiming.shownPct(timerPct)}, kalan ~${AcceptTiming.remainingMs(timerPct) / 100 / 10.0} sn: bekleme " +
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

    // ------------------------------------------------------------------ 17.12: kabul olmayınca söyle

    /**
     * 17.12 kaydı (15:43:02): bekleyen otomatik kabul varken teklif kalktı; geri sayım 2,6 sn boşa saydı, sürücüye
     * hiçbir şey söylenmedi. [OfferLost.VERIFY_MS] sonra bakılır: iş başlamadıysa, teklif dönmediyse, Kabul'e
     * basılmadıysa, sürücü geçmediyse bekleyen kabul iptal edilir ve sürücüye söylenir. Teklif başına tek doğrulama.
     */
    private fun offerLostLater(seq: Long, key: String, why: String, afterTap: Boolean = false) {
        if (seq == 0L || lostSaidSeq == seq || lostCheckSeq == seq) return
        lostCheckSeq = seq
        val wasQueued = offerQueued
        h.postDelayed({ offerLostCheck(seq, key, why, wasQueued, afterTap) }, if (afterTap) TapLost.VERIFY_MS else OfferLost.VERIFY_MS)
    }

    private fun offerLostCheck(seq: Long, key: String, why: String, wasQueued: Boolean, afterTap: Boolean = false) {
        if (lostCheckSeq == seq) lostCheckSeq = 0L
        val now = System.currentTimeMillis()
        val t = mt()   // olay kısıtına takılmış olabilir: ekran bir kez daha okunur
        val onScreen = OfferParser.parse(t)?.let { keyOf(it) == key } == true
        if (MartiScreen.isRequestGone(t)) goneBannerSeq = seq
        val silent = OfferLost.silent(OfferLost.In(
            sameOffer = seq == offerSeq,
            alreadySaid = lostSaidSeq == seq,
            // Doğrulama yalnız kabul kuruluyken / basılırken kurulur; sürücü baloncuktan iptal ettiyse söylenmez
            planned = acceptDroppedSeq != seq,
            offerBack = offerVisible || onScreen,
            jobStarted = !wasQueued && phase != Tracker.Phase.NONE,
            queuedTaken = queuedTakenSeq == seq || t.any { it.contains("sıraya alındı", true) },
            tripScreen = !wasQueued && isTripScreen(t),
            acceptTapped = acceptTapKey == key && now - acceptTapAt < OfferLost.TAP_FRESH_MS,
            skipped = skippedKey == key,
            rejected = rejectTapSeq == seq,
            // Sürücü bu teklif ekrandayken Martı'ya kendi dokunduysa (kendi kabul etmiş olabilir; iş birkaç sn sonra başlar)
            driverTouchedMarti = martiTouchAt >= lastOfferAt && lastOfferAt > 0L && seq == offerSeq,
            // 17.12 kaydı (15:49:00.884): basıştan sonra "Bu talep artık geçerli değil" görüldü ([TapLost])
            bannerAfterTap = afterTap && goneBannerSeq == seq,
        ))
        if (silent != null) {
            Recorder.log(this, "ASISTAN", "Teklif kalktı ($why): 'kabul edilemedi' denmedi · $silent")
            return
        }
        lostSaidSeq = seq
        // Aynı teklif geri gelirse kabul yeniden kurulabilsin ([rearmLostAccept])
        if (pendingAcceptKey == key) { cancelAccept(); lostCancelSeq = seq; lostCancelKey = key }
        val text = OfferLost.text(goneBannerSeq == seq)
        Recorder.log(this, "ASISTAN", "$text ($why) · bekleyen otomatik kabul iptal edildi")
        // Gizli mod varsayılan açık: iş yokken (araçta yolcu yok) sözle söylenir; sıradaki teklifte yalnız iptal sesi
        speaker?.say(text, always = !wasQueued, chime = true, tone = Tones.Kind.CANCEL)
        CarNotify.post(this, CarNotify.ID_JOB, text, important = true)   // "kabul ediliyor" kartının üstüne yazar
        noteFor(text, 20_000)
        if (phase == Tracker.Phase.NONE) showIdle()
        scheduleCover()
    }

    /** Perde notu: [ms] sonra (başka not yazılmadıysa) kendiliğinden kalkar. */
    private fun noteFor(text: String, ms: Long) {
        sayStatus(text)
        h.postDelayed({ if (statusNote == text) sayStatus("") }, ms)
    }

    // ------------------------------------------------------------------ 17.12: Çağrı Kabul Oranı ve otomatik reddet

    /**
     * 17.12 kaydı: Martı'nın Çağrı Kabul Oranı okunur ([AcceptRate]; baştaki "51%" ters göstergedir, gerçek oran "%49").
     * Geçerli okumada oran, okuma anı yazılır ve "okumadan beri" sayaçları sıfırlanır. Değer değişince kayda tek satır.
     */
    private fun readAcceptRate(texts: List<String>, now: Long) {
        val rate = AcceptRate.parse(texts) ?: return
        // 17.12 incelemesi: karar saf işlevde ve testli ([AcceptRate.onRead]); aynı değer 30 sn içinde yeniden yazılmaz
        val read = AcceptRate.onRead(prefs.martiAcceptRate, prefs.martiAcceptRateAt, rate, now)
        if (!read.write) return
        prefs.martiAcceptRate = rate
        prefs.martiAcceptRateAt = now
        prefs.missedSinceRate = 0
        prefs.rejectsSinceRate = 0
        read.log?.let { Recorder.log(this, "ORAN", it) }
    }

    private fun rejectInput(v: Verdict, queuedNow: Boolean, multiStop: Boolean, now: Long) = AutoReject.In(
        enabled = prefs.autoReject, automation = martiOn(),
        shiftRunning = KeepAwakeService.running, sleeping = prefs.sleeping, cleaning = cleaning,
        phaseNone = phase == Tracker.Phase.NONE, queued = queuedNow, multiStop = multiStop, level = v.level,
        // Otomatik kabul ayarı kapalı olsa da kurallardan hesaplanır: yalnız "zarar iş" sebebi reddedilir
        acceptWhy = AutoAccept.reject(v, prefs.autoRules, queuedNow, multiStop),
        rate = prefs.martiAcceptRate, rateAt = prefs.martiAcceptRateAt, now = now,
        missedSinceRead = prefs.missedSinceRate, rejectsSinceRead = prefs.rejectsSinceRate,
        missStreak = missStreak.missed, minRate = prefs.autoRejectMinRate, selfDisabled = rejectSelfOff,
        canVerify = idleSeen.isNotEmpty(),
    )

    /** Otomatik ret geri sayımı: kabul geri sayımıyla aynı bekleme; KABUL ET / baloncuk / REDDET ile vazgeçilir. */
    private fun scheduleReject(key: String, seq: Long, timerPct: Int?) {
        cancelReject()
        val setting = (prefs.acceptDelaySec * 1000).toLong().coerceIn(1000L, 10_000L)
        val delay = AutoReject.delayMs(setting, timerPct)
        val r = Runnable {
            pendingReject = null
            pendingRejectKey = null
            doReject(key, seq)
            scheduleCover()
        }
        pendingReject = r
        pendingRejectKey = key
        rejectSetAt = System.currentTimeMillis()
        rejectAt = rejectSetAt + delay
        h.postDelayed(r, delay)
        Recorder.log(this, "ASISTAN", "Otomatik ret ${delay / 1000.0} sn sonra · Martı kabul oranı %${prefs.martiAcceptRate}" +
            " (okumadan beri kaçan ${prefs.missedSinceRate}, otomatik ret ${prefs.rejectsSinceRate}) · eşik %${prefs.autoRejectMinRate}" +
            (timerPct?.let { " · teklif süresi %${AcceptTiming.shownPct(it)}" } ?: ""))
        scheduleCover()
        val tick = object : Runnable {
            override fun run() { if (pendingReject === r) { scheduleCover(); h.postDelayed(this, 500) } }
        }
        h.postDelayed(tick, 500)
    }

    private fun cancelReject() {
        pendingReject?.let { h.removeCallbacks(it) }
        pendingReject = null
        pendingRejectKey = null
    }

    /** Sürücü bekleyen otomatik retten vazgeçti (KABUL ET, baloncuk, REDDET). */
    private fun dropReject(why: String) {
        if (pendingReject == null) return
        cancelReject()
        Recorder.log(this, "ASISTAN", "Otomatik ret vazgeçildi: $why")
    }

    /** Ayar sayfasındaki durum satırı için: oran dışındaki o anki reddetmeme sebebi ([AutoReject.liveWhy]); yoksa null. */
    fun rejectBlocker(): String? =
        AutoReject.liveWhy(rejectSelfOff, KeepAwakeService.running, missStreak.missed, idleSeen.isNotEmpty())

    private fun screenSize(): Pair<Int, Int> = try {
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(dm)
        dm.widthPixels to dm.heightPixels
    } catch (_: Exception) { 0 to 0 }

    /** Martı ağacının saf kopyası ([RejectButton] için). Süre aşılırsa / ağaç çok büyükse null (o zaman basılmaz). */
    private fun snapshot(root: AccessibilityNodeInfo?): RejectButton.Node? {
        root ?: return null
        val end = System.currentTimeMillis() + SCAN_MS
        var count = 0
        var cut = false
        fun copy(n: AccessibilityNodeInfo, depth: Int): RejectButton.Node {
            if (depth > 45 || ++count > 1500 || System.currentTimeMillis() > end) cut = true
            val r = Rect(); n.getBoundsInScreen(r)
            val kids = ArrayList<RejectButton.Node>()
            if (!cut) for (i in 0 until n.childCount) { val c = n.getChild(i) ?: continue; kids += copy(c, depth + 1); if (cut) break }
            return RejectButton.Node(n.text?.toString(), n.contentDescription?.toString(), n.isClickable,
                r.left, r.top, r.right, r.bottom, kids, n.isEnabled, n)
        }
        val out = try { copy(root, 0) } catch (_: Exception) { return null }
        return if (cut) null else out
    }

    /** Otomatik ret yapılamadı: hiçbir şeye basılmadı, karar sürücünün. */
    private fun rejectFailed(why: String, root: AccessibilityNodeInfo?) {
        Recorder.log(this, "ASISTAN", "Otomatik ret: BASILMADI · $why")
        Recorder.tree(this, root, prefs.martiPackage, "ret_basilmadi")
        offerNoReject = "reddedemedim, karar senin"
        speaker?.say(AutoReject.FAIL_SPEECH, always = true)
        scheduleCover()
    }

    /**
     * Martı'nın reddet (X) düğmesine basar. Önce teklif yeniden doğrulanır ([doAccept] kalıbı), düğme YAPIYLA bulunur
     * ([RejectButton]); aday tek değilse ya da şartlardan biri tutmuyorsa basılmaz. Yalnız ACTION_CLICK: koordinatlı
     * dokunuş / kaydırma yok; Kabul et'e ya da başka hiçbir düğmeye basılmaz. Sonrası [watchReject].
     */
    private fun doReject(expectedKey: String, seq: Long) {
        val root = martiRoot()
        val texts = textsOf(root)
        val cur = OfferParser.parse(texts)
        if (cur == null || keyOf(cur) != expectedKey || seq != offerSeq) {
            Recorder.log(this, "ASISTAN", "Otomatik ret: teklif değişti ya da kapandı, basılmadı")
            return
        }
        // Bekleme sırasında durum değişmiş olabilir: kapılar basmadan hemen önce bir kez daha
        // 17.12 incelemesi: sürücünün ret kurulduktan sonraki Martı dokunuşu da durdurur ([AutoReject.tapStop])
        val setAt = rejectSetAt
        fun stopNow(): String? = AutoReject.tapStop(AutoReject.Tap(
            enabled = martiOn() && prefs.autoReject, selfDisabled = rejectSelfOff,
            shiftRunning = KeepAwakeService.running, sleeping = prefs.sleeping, cleaning = cleaning,
            phaseNone = phase == Tracker.Phase.NONE,
            acceptTapped = acceptTapKey == expectedKey && System.currentTimeMillis() - acceptTapAt < OfferLost.TAP_FRESH_MS,
            skipped = skippedKey == expectedKey,
            martiTouched = setAt > 0L && martiTouchAt >= setAt,
        ))
        val stop = stopNow()
        if (stop != null) { Recorder.log(this, "ASISTAN", "Otomatik ret: basılmadı · $stop"); return }
        val (sw, sh) = screenSize()
        val snap = snapshot(root)
        if (snap == null) { rejectFailed("Martı ekranı okunamadı", root); return }
        val found = RejectButton.find(snap, sw, sh)
        val x = found.node
        val node = x?.ref as? AccessibilityNodeInfo
        if (x == null || node == null) { rejectFailed(found.why ?: "düğüm bulunamadı", root); return }
        // Kopya ile basış arasında ağaç değişmiş olabilir (Martı kartı yeni teklifle yeniden çizebilir).
        // 17.12 incelemesi: eski denetim aynı düğümün ÖNBELLEKTEKİ alanlarını okuyordu, hiç tetiklenmezdi. Düğüm
        // önce yenilenir (refresh); yenilenemiyorsa ya da adaydan farklıysa basılmaz ([RejectButton.unchanged]).
        val alive = try { node.refresh() } catch (_: Exception) { false }
        if (!alive) { rejectFailed("X düğmesi basmadan önce ekrandan kalktı ${x.bounds()}", root); return }
        val r = Rect(); node.getBoundsInScreen(r)
        val fresh = RejectButton.Node(node.text?.toString(), node.contentDescription?.toString(), node.isClickable,
            r.left, r.top, r.right, r.bottom, List(node.childCount.coerceIn(0, 8)) { x }, node.isEnabled)
        if (!RejectButton.unchanged(x, fresh)) {
            rejectFailed("düğüm basmadan önce değişti ${x.bounds()} → ${fresh.bounds()}", root)
            return
        }
        // Ekran bir kez daha okunur: teklif hâlâ reddedilecek teklif mi, sürücü bu arada bir şey yaptı mı
        val again = OfferParser.parse(textsOf(martiRoot()))
        if (again == null || keyOf(again) != expectedKey || seq != offerSeq) {
            Recorder.log(this, "ASISTAN", "Otomatik ret: basmadan hemen önce teklif değişti ya da kapandı, basılmadı")
            return
        }
        stopNow()?.let { Recorder.log(this, "ASISTAN", "Otomatik ret: basılmadı · $it"); return }
        if (!clickNode(node)) { rejectFailed("X düğmesi basışı kabul etmedi ${x.bounds()}", root); return }
        rejectTapSeq = seq
        rejectWatching = true
        Recorder.log(this, "ASISTAN", "Otomatik ret: X'e basıldı ${x.bounds()} · kart ${found.card?.bounds()} · ekran izleniyor")
        prefs.rejectsSinceRate = prefs.rejectsSinceRate + 1
        // Otomatik ret de "kabul edilmeyen teklif"tir: ardışık sayaca ve okumadan beri kaçanlara yazılır
        noteOfferMissed(System.currentTimeMillis())
        watchReject(seq, expectedKey, texts, 0)
    }

    /**
     * X'e basınca Martı'nın ne yaptığı kayıtlarda HİÇ gözlenmedi: basıştan sonra ekran izlenir ([RejectCheck]). Teklif
     * kalkıp bilinen boş ekran geldiyse "Reddedildi". Teklif duruyorsa ya da tanınmayan bir pencere / onay / sebep ekranı
     * çıktıysa HİÇBİR ŞEYE basılmaz: ağaç dökümü alınır, sürücüye söylenir ve otomatik ret bu oturum için kapatılır.
     */
    private fun watchReject(seq: Long, key: String, offerTexts: List<String>, step: Int) {
        val at = AutoReject.WATCH_MS
        val wait = at[step] - (if (step == 0) 0L else at[step - 1])
        h.postDelayed({
            if (!rejectWatching || rejectTapSeq != seq) return@postDelayed
            val root = martiRoot()
            val t = textsOf(root)
            val cur = OfferParser.parse(t)
            // Yerine yeni teklif geldiyse (başka anahtar ya da yeni sıra numarası) reddedilen teklif kalkmıştır
            val newOffer = seq != offerSeq || (cur != null && keyOf(cur) != key)
            val res = if (phase != Tracker.Phase.NONE) RejectCheck.Result(RejectCheck.Outcome.UNKNOWN, listOf("iş başladı"))
                else if (newOffer) RejectCheck.Result(RejectCheck.Outcome.GONE)
                else RejectCheck.check(t, offerTexts, idleSeen)
            if (res.outcome == RejectCheck.Outcome.GONE) {
                rejectWatching = false
                Recorder.log(this, "ASISTAN", "Otomatik ret: X'e basıldı · teklif kalktı" + if (newOffer) " (yeni teklif geldi)" else "")
                // 17.12 incelemesi: gizli modda yalnız bildirim tonuydu; ret iş yokken yapılır (araçta yolcu yok), söylenir
                if (!newOffer) speaker?.say(AutoReject.DONE_SPEECH, always = true)
                scheduleCover()
                return@postDelayed
            }
            if (step + 1 < at.size) { watchReject(seq, key, offerTexts, step + 1); return@postDelayed }
            rejectWatching = false
            rejectSelfOff = true
            val what = when (res.outcome) {
                RejectCheck.Outcome.STILL -> "teklif hâlâ ekranda"
                RejectCheck.Outcome.UNREADABLE -> "Martı ekranı okunamadı"
                else -> "tanınmayan ekran" + if (res.fresh.isNotEmpty()) " · yeni yazılar: " + res.fresh.take(4).joinToString(" | ") { it.take(60) } else ""
            }
            Recorder.log(this, "ASISTAN", "Otomatik ret: X'e basıldı ama sonuç beklenmedik ($what) · HİÇBİR ŞEYE BASILMADI · " +
                "otomatik ret bu oturum için kapatıldı (ayar değişmedi)")
            Recorder.tree(this, root, prefs.martiPackage, "ret_beklenmedik")
            shot(prefs.martiPackage, "ret_beklenmedik")
            speaker?.say(AutoReject.OFF_SPEECH, always = true)
            CarNotify.post(this, CarNotify.ID_JOB, AutoReject.OFF_CARD, important = true)
            offerNoReject = AutoReject.OFF_WHY
            noteFor(AutoReject.OFF_CARD, 30_000)
        }, wait)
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
                // 17.12 kaydı (15:43:05.740): bu dal sessizdi; sürücüye söylenir (doğrulamadan sonra, teklif başına bir kez)
                offerLostLater(offerSeq, expectedKey, "kabul anında teklif ekranda değildi")
                return
            }
        }
        val node = findAcceptNode(root)
        if (node == null) {
            Recorder.log(this, "ASISTAN", "Kabul et butonu bulunamadı (teklif kapanmış olabilir)")
            lastOfferKey?.let { offerLostLater(offerSeq, it, "Kabul et butonu bulunamadı") }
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
        dropAutoReply("sohbette sen yazışıyorsun")
    }

    /** Henüz başlamamış otomatik cevap düşer; yazılmakta olan da yarıda bırakılır (sürücünün yazdığının üstüne yazmasın). */
    private fun dropAutoReply(why: String) {
        val stale = queue.pending().filter { it.kind == JobQueue.Kind.MSG && it.why == "cevap" }
        if (stale.isNotEmpty()) {
            queue.remove { it in stale }
            queueLog("${why.replaceFirstChar { it.uppercase() }}: bekleyen otomatik cevap düştü")
        }
        val run = queue.running
        if (run != null && run.kind == JobQueue.Kind.MSG && run.why == "cevap" && !run.done && runner.current == FLOW_MSG) {
            run.done = true   // yeniden sıraya konmasın
            runner.stop(why)
        }
    }

    /**
     * 18.12 kaydı (inceleme): perdedeki panelden yazılan mesaj "sürücü kendi yazdı" sayılmıyordu; hemen ardından asistanın
     * hazır cevabı ve yaklaşma mesajı da gidiyor, yolcu çelişen iki mesaj alıyordu. Panelden gönderim anı ([DriverWrote]).
     * Sohbet ekranına dokunuştan ([userChatAt]) ayrı tutulur: panelde yolcunun yeni mesajları okunmaya devam eder.
     */
    private var coverMsgAt = 0L
    private fun noteCoverWrite(now: Long) {
        coverMsgAt = now
        dropAutoReply("perdeden kendin yazdın")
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
        // 17.12 incelemesi: otomatik RET için kural ters, güvenli taraf: sürücü ret geri sayımı sırasında Martı'nın
        // kendi "Kabul et"ine basabilir (basış → yolculuk ekranı 1,5 sn; o arada phase NONE, teklif kartı ağaçta olabilir)
        // ve süre dolunca az önce kabul ettiği teklifte X'e basılırdı. Martı'ya dokunuş bekleyen reddi düşürür.
        if (pendingReject != null) {
            dropReject("Martı'ya dokundun")
            offerNoReject = "Martı'ya dokundun, karar senin"
            scheduleCover()
        }
        if (now < peekUntil) peekUntil = now + PEEK_MS
    }

    // ------------------------------------------------------------------ yolculuk takibi

    private fun isTripScreen(t: List<String>) = t.any {
        it.contains("Ödeme Yöntemi", true) || it.contains("Devam Eden Yolculuk", true) ||
            it.equals("Kodu Gir", true)
    } || MartiScreen.hasArrivedButton(t) || MartiScreen.hasStopButton(t)

    private fun isSelfieish(t: List<String>) = MartiScreen.isSelfieRequest(t) || MartiScreen.isCamera(t) ||
        MartiScreen.isPhotoConfirm(t) || MartiScreen.isSelfieReady(t) || t.any { it.contains("Yeniden çek", true) } ||
        // 17.12 kaydı: Martı'nın yeni canlılık selfie ekranı ("Kimliğini Doğrulayalım") selfie sayılmıyordu, perde indi
        LivenessSelfie.isScreen(t)

    /**
     * Martı'nın senin görmen gereken ekranları: selfie ve araç fotoğrafı (v0.9.45: otomatik çekim yok, hep sürücü).
     */
    private fun needsUser(t: List<String>): Boolean = MartiScreen.isCarPhotoRequest(t) || isSelfieish(t) ||
        MartiScreen.isLogin(t)   // 16.12 kaydı: giriş ekranı sürücünün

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
            // 17.12 inceleme kaydı: Martı Meşgul'ün nedenini (ceza) kendisi yazdı; bu Meşgul "selfie yarım" sayılmaz
            photoSeenAt = 0L; photoLeftAt = 0L
            if (selfieAbortAt > 0L) clearSelfieAbort("Martı cezadan Meşgul'e çekti")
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
        if (was != false) Recorder.log(this, "ASISTAN", "Durum: Meşgul (Martı kendisi aldı, $from) · selfie doğrulaması istiyor")
        // v0.9.45: selfie otomatik çekilmez. Martı arkadaysa öne gelir, perde kalkar, "Selfie zamanı" denir; çekim sürücüde.
        selfieCall(from)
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
        // 17.12 kaydı (22:28:12 → 22:28:24): bildirimden okunmuş mesaj rozeti artırdı, sohbet boşuna okundu
        // (Martı ↔ Haritalar geçişi). Artış son 10 sn'de bildirimden okunanlarla açıklanıyorsa sohbet okunmaz.
        notifMsgReadAt.removeAll { now - it > BadgeNotif.WINDOW_MS }
        if (BadgeNotif.explained(rise, notifMsgReadAt, now)) {
            repeat(rise) { notifMsgReadAt.removeAt(0) }
            badgeCandidateAt = 0L
            Recorder.log(this, "SOHBET", "Martı'da okunmamış mesaj rozeti arttı ($prev → $n): mesaj bildirimden okundu, sohbet okunmayacak")
            return
        }
        badgeCandidateAt = now
        val waiting = job.waitFrom > 0L
        Recorder.log(this, "SOHBET", "Martı'da okunmamış mesaj rozeti arttı ($prev → $n): yolcu yazmış olabilir, sohbet okunacak" +
            if (waiting) " (okunana kadar aranmayacak)" else "")
        // Okuma 8 sn içinde yapıldıysa [requestChatRead] yeni okuma kurmaz; aday çözülmeden kalmasın
        if (now - lastChatReadAt < 8000) { chatHintAt = now; enqueue(JobQueue.Kind.CHAT_READ, "rozet") } else requestChatRead()
    }

    private fun checkTrip(root: AccessibilityNodeInfo, texts: List<String>, pkg: String) {
        val now = System.currentTimeMillis()
        if (offerVisible) {
            offerGoneAt = now; noteOfferMissed(now)
            // 17.12 kaydı (15:43:02): bekleyen kabul varken teklif kalktı, geri sayım boşa saydı, sürücüye söylenmedi
            val key = lastOfferKey
            if (key != null && pendingAccept != null && pendingAcceptKey == key)
                offerLostLater(offerSeq, key, "teklif ekrandan kalktı")
            if (pendingReject != null) { cancelReject(); Recorder.log(this, "ASISTAN", "Otomatik ret iptal: teklif kendiliğinden kalktı") }
        }
        offerVisible = false
        // "Bu talep artık geçerli değil" şeridi teklif kalktıktan hemen sonra görülürse talep Martı tarafında düşmüştür
        if (offerGoneAt > 0L && now - offerGoneAt < 3000 && MartiScreen.isRequestGone(texts)) goneBannerSeq = offerSeq
        // 17.12 kaydı (15:48:59.530 → 15:49:00.884): Kabul'e basıldıktan sonra talep düştü, sürücüye son "Kabul ediyorum"
        // denmişti ve düzeltilmedi. Basıştan hemen sonra şerit görüldüyse "kabul edilemedi" doğrulaması kurulur ([TapLost]).
        val tapKey = acceptTapKey
        if (tapKey != null && TapLost.check(tapKey == lastOfferKey, now - acceptTapAt, MartiScreen.isRequestGone(texts),
                phase == Tracker.Phase.NONE, offerQueued)) {
            goneBannerSeq = offerSeq
            offerLostLater(offerSeq, tapKey, "Kabul'e basıldıktan sonra talep düştü", afterTap = true)
        }
        // Ret sonrası "yeni yazı" ayrımı için: iş yokken görülen olağan boş ekranların yazıları ([RejectCheck])
        if (phase == Tracker.Phase.NONE && !rejectWatching && idleSeen.size < RejectCheck.MAX_SEEN &&
            MartiScreen.isIdle(texts) && !MartiScreen.isUnknownBlocker(texts)) idleSeen.addAll(texts)
        martiNeedsUser = needsUser(texts)
        // 16.12 kaydı (19:05:27–52): giriş ekranında perde üç kez indi, durum akışı Geri'ye bastı. Hiçbir şeye basılmaz.
        if (MartiScreen.isLogin(texts)) { onMartiLogin("ekran"); return }
        // 16.12 kaydı: varış aşamasında Martı "Varışa Az Kaldı" dedi (Bitir hatırlatması için, bkz. [checkFinishRemind])
        // 16.12 kaydı (çok duraklı iş): ara durağa yaklaşırken görülen yazı son varış sayılmaz
        if (phase == Tracker.Phase.DROPOFF && job.stop == 0 && dropNearSeenAt == 0L && FinishRemind.isNearDropoff(texts)) {
            dropNearSeenAt = now
            Recorder.log(this, "YOLCULUK", "Martı 'Varışa Az Kaldı' dedi")
        }
        if (phase == Tracker.Phase.PICKUP) {
            if (codeBtnSeenAt == 0L && MartiScreen.hasCodeButton(texts)) codeBtnSeenAt = now
            MartiScreen.chatBadge(texts)?.let { onChatBadge(it, now) }
        }

        if (MartiScreen.isBusyNotice(texts)) onMartiBusy("ekran", MartiScreen.isSelfieRequest(texts))
        MartiScreen.photoWarning(texts)?.let { onPhotoWarning(it) }
        // Durum Martı'nın ana ekranından okunur: Müsait'ken alttaki TAG başlığının altında dönen bir yazı vardır
        // ("Yolcu aranıyor" → "Yol arkadaşı aranıyor" → "Çevrimiçisin" → "Sana uygun yolculuk aranıyor", 10 sn'de bir),
        // Meşgul'de başlık yalnız "TAG"tır. 13.12 22:48 kaydı: yalnız ilk iki yazı tanındığı için durum
        // 20-30 sn'de bir Müsait/Meşgul diye değişiyordu.
        // 15.12 23:01 kaydı: "Değerlendirilmemiş TAG Yolculuğun Var!" kartı açıkken de okunur (bkz. [MartiScreen.statusOf])
        val screenStatus = if (phase == Tracker.Phase.NONE && !runner.isRunning(FLOW_STATUS)) MartiScreen.statusOf(texts) else null
        if (screenStatus != null) {
            val card = !MartiScreen.isHome(texts)
            if (screenStatus && available != true) {
                available = true
                // 17.12 kaydı (17:41:33 → 17:44:46): sürücü Martı'nın içinden Müsait'e geçti; perdeden önceki Meşgul seçimi
                // (busyByDriverAt) kaldı, Martı iptalden sonra Meşgul'e alınca ne uyarı ne hatırlatma çıktı. Otomatik Müsait yok.
                busyByDriverAt = 0L
                Recorder.log(this, "ASISTAN", "Durum Martı ekranından okundu: Müsait" + if (card) " (değerlendirme kartı açık)" else "")
                // 17.12 kaydı (15:58 → 15:59): sürücü Martı'nın içinden Müsait'e geçti; 3. hatırlatmadan sonra tick
                // kurulmadığı için "Meşgul" notu perdede kalıyordu, sonraki kendi Meşgul'ünde de eski hatırlatma sürüyordu.
                endBusyRemind("Müsait görüldü")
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
                    // 17.12 kaydı (15:49:04 → 15:59:01): tek ton + kart yetmedi, sürücü ~10 dk Meşgul kaldı. Meşgul sürdükçe
                    // sesli hatırlatma ([BusyRemind]). Otomatik Müsait'e basılmaz.
                    busyRemindFrom = now; busyReminds = 0; busyRemindAt = 0L
                    h.removeCallbacks(busyRemindTick)
                    h.postDelayed(busyRemindTick, BusyRemind.REMIND_MS)
                }
            }
        }
        // 17.12 kaydı (00:33:56.598): selfie ekranı çekimsiz kapandı, ana ekran Meşgul; perde indi, uyarı yoktu.
        // Selfie yarım sayılır: sesle / kartla / perde notuyla söylenir ([SelfieAbort]). Hiçbir şeye basılmaz.
        // 17.12 inceleme kaydı: selfie'den sonra ana ekrana dönülüp Martı'nın kendi Meşgul düğmesine basıldıysa, Martı ceza
        // notu perdedeyse yarım sayılmaz (photoLeftAt / martiTouchAt / MartiPenalty.NOTE).
        val homeNow = MartiScreen.isHome(texts)
        photoLeftAt = SelfieAbort.leftAt(photoSeenAt, photoLeftAt, homeNow, now)
        if (selfieAbortAt == 0L && SelfieAbort.aborted(photoSeenAt, homeNow, screenStatus, busyByDriverAt,
                KeepAwakeService.running, prefs.sleeping, cleaning, phase == Tracker.Phase.NONE, now,
                martiTouchAt, photoLeftAt, statusNote == MartiPenalty.NOTE)) {
            selfieAbortAt = now
            selfieAbortWarns = 0
            selfieAbortWarnAt = 0L
            Recorder.log(this, "SELFIE", "Selfie yarım kaldı: Martı ana ekranı Meşgul (istek ${(now - photoSeenAt) / 1000} sn önce) · otomatik Müsait'e basılmaz")
            h.removeCallbacks(selfieAbortTick)
            h.postDelayed(selfieAbortTick, SelfieAbort.CONFIRM_MS)
        }
        // v0.9.45: selfie / araç fotoğrafı ekranında asistan hiçbir şeye basmaz (kamera, deklanşör, onay, Müsait).
        // Perde kalkar, Martı'da kalınır, sürücüye bir kez söylenir. Yalnız bilgi yazısı varsa (kamera düğmesi yok)
        // Martı selfie ekranını Müsait'e basınca açar: o da sürücünün.
        if (MartiScreen.isCarPhotoRequest(texts) || (MartiScreen.isCamera(texts) && !MartiScreen.isFrontCamera(texts))) {
            onPhotoTime(root, pkg, car = true)
            return
        }
        if (isSelfieish(texts)) {
            onPhotoTime(root, pkg, car = false)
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
            cancelReject()
            queuedTakenSeq = offerSeq   // 17.12 kaydı: bu teklif için "kabul edilemedi" denmez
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
                startWaitAfterArrive(now)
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
        // 16.12 kaydı: ara bacağın ETA'sı / "Varışa Az Kaldı" / araç kopması son bacakta hemen Bitir hatırlatması
        // tetikliyor, gerçek varışta da hatırlatma gelmiyordu. Durak onaylanınca işaretler sıfırlanır.
        dropLegFrom = System.currentTimeMillis()
        dropNearSeenAt = 0L; dropCarLostAt = 0L
        val last = job.stop == 0
        Recorder.log(this, "YOLCULUK", "$n. durak onaylandı · sıradaki: " + if (last) "son varış" else "${job.stop}. durak")
        speaker?.say("$n. durak tamam. " + if (last) "Son varışa gidiyoruz." else "Sıradaki ${job.stop}. durak.")
        if (!martiOn() || !prefs.autoRoute) return
        // Panel yeni bacağa geçsin diye kısa bir an beklenir
        h.postDelayed({ if (phase == Tracker.Phase.DROPOFF) enqueue(JobQueue.Kind.ROUTE, "durak sonrası", front = true) }, 800)
    }

    private fun startJob(v: Verdict?, why: String) {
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
        cancelReject()
        h.removeCallbacks(idleReset)
        bubble?.setMode(Bubble.Mode.BUSY)
        Recorder.log(this, "YOLCULUK", "$why · ${v?.summary() ?: "teklif bilgisi yok"}")
        scheduleCover()
    }

    private fun onPickedUp(root: AccessibilityNodeInfo?, pkg: String) {
        if (phase != Tracker.Phase.PICKUP) return
        Tracker.onPickedUp(this)
        dropCancelDefer()   // 18.12a kaydı: yolcu bindi; ertelenmiş iptal yapılmaz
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
        finishRemindDone = false; finishRemindCarDone = false; dropNearSeenAt = 0L; dropCarLostAt = 0L; dropCarWas = null; dropLegFrom = 0L
        Recorder.tree(this, root, pkg, "varis_asamasi")
        bubble?.setMode(Bubble.Mode.BUSY)
        if (martiOn() && prefs.autoRoute) startDropRoute()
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
        subBusyKick()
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
        lastFinishAt = System.currentTimeMillis()
        Tracker.onJobEnded(this, true)
        subBusyKick()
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
    private fun offerOnScreen(): Boolean = pendingAccept != null || pendingReject != null || bubble?.isExpanded == true ||
        (offerVisible && skippedKey != lastOfferKey && System.currentTimeMillis() - lastOfferAt < 60_000)

    private fun resetTrip() {
        dropCancelDefer()   // 18.12 kaydı: ertelenmiş iptal yalnız kendi işinde yapılır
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
                if (martiTop()) { ourClickAt = System.currentTimeMillis(); pressBack() }
            }
            // Sol menü: yalnız iş sürerken kapatılır (iş yokken sürücü kendi açmıştır)
            MartiScreen.isMenu(t) -> if (phase != Tracker.Phase.NONE && martiTop()) closeMenu(root)
            // Dokunulmayacak ekranlar: iptal (sürücü seçiyor), teklif, selfie/kamera, açılış, boş ana ekran
            phase == Tracker.Phase.NONE || !martiTop() || MartiScreen.isCancelReasons(t) || MartiScreen.isCancelConfirm(t) ||
                OfferParser.isOfferScreen(t) || isSelfieish(t) || MartiScreen.isCarPhotoRequest(t) ||
                MartiScreen.isSplash(t) || MartiScreen.isIdle(t) || MartiScreen.isFinished(t) || MartiScreen.isLogin(t) -> {}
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
                    ourClickAt = System.currentTimeMillis(); pressBack()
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
                else { ourClickAt = System.currentTimeMillis(); cleared = pressBack() }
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
        var deferred = false
        return Step("Sohbeti kapat",
        act = {
            // 17.12 kaydı (22:27:48 → 22:27:51): sohbet kapatılıp 3 sn sonra sohbet okumak için yeniden açıldı.
            // Sırada sohbeti yeniden açacak bir iş varsa sohbet açık kalır ([TidyDefer.chatBlocker]).
            if (!deferred && martiTop() && MartiScreen.isChat(mt())) {
                TidyDefer.chatBlocker(queue.pending()) { wanted(it) }?.let { b ->
                    deferred = true
                    tidyLog("Toparla ertelendi: sırada $b (sohbet açık kaldı, $why)")
                }
            }
            // Sürücü perdede yazıyor: Geri perdeye giderdi ([pressBack]); sohbet açık kalır, bekçi sonra kapatır
            if (!deferred && cover?.holdsFocus == true && martiTop() && MartiScreen.isChat(mt())) {
                deferred = true
                tidyLog("Toparla ertelendi: perdede yazı alanı açık (sohbet açık kaldı, $why)")
            }
            if (!deferred && martiTop() && MartiScreen.isChat(mt())) {
                if (!logged) { logged = true; tidyLog("Sohbet kapatıldı ($why)") }
                ourClickAt = System.currentTimeMillis()
                // Klavye açıksa ilk Geri yalnız onu kapatır: 2,5 sn beklemeden ikinci Geri (kayıtlarda her mesajda "Adım tekrar")
                val kb = keyboardUp()
                pressBack()
                if (kb) h.postDelayed({
                    if (martiTop() && MartiScreen.isChat(mt()) && !keyboardUp()) {
                        ourClickAt = System.currentTimeMillis()
                        pressBack()
                    }
                }, 600)
            }
        },
        done = { deferred || !martiTop() || !MartiScreen.isChat(mt()) }, doneMs = 2500, tries = 3, optional = true)
    }

    /** 17.12 kaydı (22:27:38–22:28:33): Toparla'nın Haritalar'a dönüşünü erteleyen bekleyen iş ([TidyDefer.frontBlocker]). */
    private fun tidyFrontBlocker(): JobQueue.Task? = TidyDefer.frontBlocker(queue.pending()) { wanted(it) }

    /**
     * Asistanın bastığı Geri tuşu. 18.12 kaydı (inceleme): sürücü perdedeki mesaj paneline yazarken perde penceresi odakta;
     * Geri tuşu alttaki uygulamaya değil perdeye gidiyor, klavyeyi ve paneli kapatıyor, yarım yazı ekrandan kalkıyordu
     * (alttaki ekran da kapanmıyordu). Perde odaktayken Geri basılmaz: adım tutmamış sayılır, sürücü yazmayı bitirince
     * (gönder ya da paneli kapat: odak bırakılır) toparlama yeniden dener.
     */
    private var backHeldLogAt = 0L
    private fun pressBack(): Boolean {
        if (BackKey.held(cover?.holdsFocus == true)) {
            val now = System.currentTimeMillis()
            if (now - backHeldLogAt > 10_000) { backHeldLogAt = now; tidyLog("Geri basılmadı: perdede yazı alanı açık (tuş perdeye giderdi)") }
            return false
        }
        return performGlobalAction(GLOBAL_ACTION_BACK)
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
        var chatKept = false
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
                            pressBack()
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
                        // 17.12 kaydı: sırada sohbeti yeniden açacak iş varken sohbet kapatılmaz
                        val keep = if (what == "sohbet") TidyDefer.chatBlocker(queue.pending()) { wanted(it) } else null
                        if (keep != null) {
                            if (!chatKept) tidyLog("Toparla ertelendi: sırada $keep (sohbet açık kaldı, $why)")
                            chatKept = true
                        } else if (what != null) {
                            tidyLog("Martı'da $what kapatıldı ($why)")
                            if (MartiScreen.isCodeScreen(t)) {
                                ourClickAt = System.currentTimeMillis(); pressBack()
                            } else leaveSubScreens()
                        }
                    }
                },
                done = {
                    val t = mt()
                    chatKept || !martiTop() || MartiScreen.isTripSheet(t) ||
                        !(MartiScreen.isCodeScreen(t) || MartiScreen.isChat(t) || MartiScreen.isPlanner(t) ||
                            MartiScreen.isPrefsDialog(t) || MartiScreen.isFinishConfirm(t))
                },
                doneMs = 2500, tries = 3, optional = true),
            Step("Toparla: öne",
                act = {
                    val top = topPackage()
                    // 16.12 kaydı: iptal sebebi seçilirken Haritalar öne alınıyordu (sürücü perdede sebep seçiyor)
                    // 17.12 kaydı (22:27:38–22:28:33, 55 sn'de 13 geçiş): sırada Martı'da yapılacak iş varken Haritalar'a
                    // dönülüp hemen geri gelinmez; dönüş sıradaki son işin Toparla'sında bir kez yapılır.
                    val blocker = tidyFrontBlocker()
                    if (cancelPicking()) { /* iptal sebebi seçiliyor: ekrana dokunma */ }
                    else if (inCall()) { /* görüşme sürüyor: ekrana dokunma */ }
                    else if (blocker != null) tidyLog("Toparla ertelendi: sırada $blocker ($why)")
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
        pressBack()
    }

    /** "Yolculuk sona erdi" ekranını sol üstteki geri düğmesiyle kapatır. */
    private fun closeFinished(root: AccessibilityNodeInfo): Boolean {
        val back = findNodeBy(root) { n ->
            val r = Rect(); n.getBoundsInScreen(r)
            n.isClickable && n.className?.toString()?.endsWith("Button") == true &&
                n.contentDescription.isNullOrBlank() && n.text.isNullOrBlank() && r.top < 400 && r.left < 250
        }
        if (back != null && clickNode(back)) { Recorder.log(this, "ASISTAN", "Bitiş ekranı kapatıldı"); return true }
        if (martiTop()) { pressBack(); return true }
        return false
    }

    private fun closeFinishedScreenLater() {
        h.postDelayed({
            if (phase != Tracker.Phase.NONE || runner.busy || !martiOn()) return@postDelayed   // v0.9.87 durak modu: Martı'ya dokunulmaz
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
        /** 17.12 kaydı: mesafe okunamıyor uyarısı (Adresteyim beklemesi başına bir kez) ve son "navigasyon durdu" uyarısı. */
        var arriveBlindWarned = false
        /** 17.12 kaydı (16:10:52): yaklaşma mesajının cevap beklemesi Adresteyim'den sonra başlar ([NearWait]); mesajın anı. */
        var waitAfterArrive = false
        var nearMsgAt = 0L
        var navLostWarnedAt = 0L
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
        /** 17.12 inceleme kaydı: uyuşmayan navigasyon açık bırakıldı, sürücü uyarıldı ([KeptNav]): uyarı tekrarlanmaz. */
        val warned: Boolean = false,
    )
    private var job = JobState()
    // Görüşme takibi: arama bitince, öncesinde hazırlanan cevaplar gönderilmez (14.12 20:27 kaydı)
    private var callOn = false
    private var callBeganAt = 0L
    private var lastCallEndAt = 0L
    /** Son görüşme konuşma sayılacak kadar sürdü mü ([TALK_MS]). Kısa çalıp kapanan arama cevapları düşürmez. */
    private var lastCallTalked = false
    /** 17.12 kaydı: konuşma sayılan son görüşmenin bittiği an ([NearWait.talkEnd]); sonraki kısa arama bunu silmez. */
    private var lastTalkEndAt = 0L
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

    // ---- v0.9.85 perdenin canlı durum satırı ([CoverLive]): bu işte biten adımlar, çalışan adımın başladığı an,
    // yutulan basışın kısa notu. 18.12 kaydı: sürücü "yolcuya yazılıyor / harita açılıyor" geri bildirimini perdede istedi.
    private val liveDone = HashSet<CoverLive.Step>()
    private var liveSince = 0L
    private var liveFlash = ""
    private var liveFlashUntil = 0L
    private var liveSig = ""

    /** Yutulan basış ("Zaten sırada") durum satırında kısa süre görünür. */
    private fun liveNote(text: String) {
        liveFlash = text
        liveFlashUntil = System.currentTimeMillis() + CoverLive.FLASH_MS
        Recorder.log(this, "PERDE", "Durum satırı notu: $text")
        scheduleCover()
        h.postDelayed({ scheduleCover() }, CoverLive.FLASH_MS + 100)
    }

    private fun liveLine(now: Long): CoverLive.Line? {
        if (!martiOn() || phase == Tracker.Phase.NONE) return null
        val run = queue.running
        val step = run?.let { CoverLive.stepOf(it.kind) }
        val done = HashSet(liveDone)
        if (arrived) done += CoverLive.Step.ARRIVE
        if (kabulSentAt > 0L && kabulSentAt >= jobFlowAt) done += CoverLive.Step.MSG
        if (job.navAt > 0L) done += CoverLive.Step.MAP
        if (callAttempts > 0 && !(step == CoverLive.Step.CALL && run?.done != true)) done += CoverLive.Step.CALL
        // Takılma, akışın tek bir adımı 8 sn ilerlemeyince sayılır (çok adımlı rota akışı uzun sürse de ilerliyorsa takılı değildir)
        val own = run != null && runner.current == flowOf(run.kind)
        val since = if (own) maxOf(liveSince, runner.stepSince) else liveSince
        return CoverLive.of(CoverLive.Input(
            budgetMs = if (own) runner.stepBudgetMs else 0L, retried = own && runner.stepRetried,
            running = step, runningSince = since, acted = run?.done == true, paused = pauseSince > 0L || inCall(),
            done = done, pending = queue.pending().mapNotNull { CoverLive.stepOf(it.kind) },
            closed = arrived || phase == Tracker.Phase.DROPOFF,
            flash = liveFlash, flashUntil = liveFlashUntil), now)
    }

    private fun liveRetryBtn() = Cover.Btn("Yeniden dene", Ico.Kind.RETRY, Cover.YELLOW) { retryLive() }

    /**
     * Durum satırındaki "Yeniden dene": takılan adım durdurulur ve aynı iş sürücünün isteği olarak yeniden sıraya girer
     * (perdedeki Yol tarifi / Ara / Adresteyim düğmeleriyle aynı yol). Mesajı sıra kendisi başa geri koyar (en çok 3 deneme,
     * sonra mevcut kural: yolcu aranır). Yeni mesaj metni üretilmez, otomatik kısıtlar ([wanted]) aynen geçerlidir.
     */
    private fun retryLive() {
        val now = System.currentTimeMillis()
        lastUserTouchAt = now
        val run = queue.running
        val step = run?.let { CoverLive.stepOf(it.kind) }
        if (run == null || step == null) { h.post { pump() }; return }
        queueLog("Yeniden dene (durum satırı): $run · adım '${runner.step ?: "?"}' ${(now - runner.stepSince) / 1000} sn ilerlemedi")
        if (runner.current == flowOf(run.kind)) runner.stop("takıldı: sürücü yeniden denedi") else queue.finished(interrupted = false)
        when (step) {
            CoverLive.Step.MAP -> askRoute()
            CoverLive.Step.CALL -> startCallNow()
            CoverLive.Step.ARRIVE -> enqueue(JobQueue.Kind.ARRIVE, "perde", front = true, byDriver = true)
            CoverLive.Step.MSG -> h.post { pump() }
        }
        scheduleCover()
    }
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

    /**
     * 16.12 kaydı (19:20:40 "Varışa Az Kaldı!", iş 19:29'da hâlâ açık): varış aşamasında Bitir hatırlatması yoktu.
     * [FinishRemind] işaretlerinden biri gelince işte BİR KEZ ses + araç kartı. Gizli modda Speaker susar: yalnız kart.
     * Bitir'e asistan ASLA kendiliğinden basmaz.
     */
    private fun checkFinishRemind(now: Long) {
        if (phase != Tracker.Phase.DROPOFF) return
        val car = Car.connected
        // 16.12 kaydı: ara bacakta (onaylanmamış durak varken) araç kopması son varış işareti sayılmaz
        // 16.12 kaydı (sağlamlaştırma): yeniden bağlanınca kopma unutulur; kısa AA kesintisi (<20 sn) hatırlatmayı harcamaz
        dropCarLostAt = if (job.stop == 0) FinishRemind.trackCarLost(dropCarLostAt, dropCarWas, car, now) else 0L
        if (car != null) dropCarWas = car
        val legFrom = FinishRemind.legFrom(pickedUpAt, dropLegFrom)
        val eta = FinishRemind.etaArriveAt(Nav.mapsEtaMin, Nav.mapsAt, legFrom)
        // 17.12 kaydı (19:25:24, yolculuğun 9,5. dk'sı): AA kopması varış sayıldı. Kopma anında varışa yakın
        // görünmüyorsa (ETA'nın %80'i geçmedi, kalan > 500 m) işaret sayılmaz; bu işaretle verilen hatırlatma da işi
        // harcamaz, "Varışa Az Kaldı" / ETA gelince yine hatırlatılır (araç işareti yalnız bir kez).
        val carLost = FinishRemind.carLostSignal(dropCarLostAt, now).takeIf {
            it > 0L && !finishRemindCarDone && CarLostArrival.plausible(it, legFrom, Nav.mapsEtaMin, Nav.mapsKm, Nav.mapsAt)
        } ?: 0L
        val why = FinishRemind.due(true, job.stop > 0, finishRemindDone, dropNearSeenAt, eta, carLost, now) ?: return
        if (carLost > 0L && why == FinishRemind.WHY_CAR) finishRemindCarDone = true else finishRemindDone = true
        if (prefs.sleeping || cleaning) return
        // 17.12 kaydı (14:01:00): havaleyle ödenmiş işte "Nakit 575 lira al" deniyordu; bu işe eşleşen havale söze katılır
        val bank = activeJobId()?.let { Payments.bankAmount(this, it) }
        val msg = FinishRemind.text(payMethod, tripFare, bank)
        Recorder.log(this, "YOLCULUK", "Bitir hatırlatması ($why): $msg · Bitir'e basılmadı")
        // 17.12 kaydı (21:39:10): gizli modda havale / nakit bilgisi sessiz kayda düşüyordu (çift tahsilat riski).
        // Para içeren hatırlatma gizli modda da söylenir, parasızı bildirim sesiyle duyurulur ([FinishSpeech])
        speaker?.say(msg, always = FinishSpeech.aloud(payMethod, tripFare, bank), chime = true)
        CarNotify.post(this, CarNotify.ID_JOB, msg, important = true)
    }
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
        front: Boolean = false, byDriver: Boolean = false, askedAt: Long = 0L,
        /** Sürücünün öne aldığı iş süren akışı yarıda keser; panelden yazılan mesaj kesmez ([sendFromCover]). */
        interrupt: Boolean = true,
    ): Boolean {
        if (phase == Tracker.Phase.NONE) return false
        // v0.9.87 durak modu: Martı işine yeni otomatik adım eklenmez
        if (!martiOn()) { queueLog("Durak modu: eklenmedi: $kind ($why)"); return false }
        val t = JobQueue.Task(kind, text, chip, why, byDriver, System.currentTimeMillis(), askedAt)
        // Sürücünün perdeden istediği iş bekletilmez: süren sıra işi yarıda kesilir (silinmez, başa geri konur),
        // sürücünün işi onun da önüne geçer.
        val run = queue.running
        if (byDriver && front && interrupt && run != null && !run.same(t) && runner.current == flowOf(run.kind)) runner.stop("yerine sürücünün istediği iş: $t")
        // 18.12 kaydı: varışta rota "sohbet oku"nun arkasında 11 sn bekledi. Rota önce: süren sohbet okuması yarıda
        // kesilir (silinmez, rotadan sonra yeniden yapılır) ([RouteFirst]).
        else if (run != null && RouteFirst.preempt(kind, front, run.kind) && runner.current == flowOf(run.kind)) {
            routeLog("Rota önce: süren sohbet okuması yarıda kesildi, rotadan sonra yapılacak")
            runner.stop("yerine rota: $t")
        }
        val ok = queue.add(t, front)
        queueLog(if (ok) "Eklendi: $t · bekleyen ${queue.size}" + (queue.running?.let { " · çalışan: $it" } ?: "")
            else "Zaten sırada: $t")
        // v0.9.85: sürücünün basışı yutulduysa perdenin durum satırında kısa not çıkar (eskiden yalnız kayda yazılıyordu)
        if (!ok && byDriver) liveNote("Zaten sırada · " + (CoverLive.stepOf(kind)?.label ?: "işlem"))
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
                "kabul" -> phase == Tracker.Phase.PICKUP && !arrived && !job.nearDone && userChatAt <= jobFlowAt && !routeOwner.manual &&
                    DriverWrote.allows(t.why, coverMsgAt, jobFlowAt, now)
                "yaklaşma" -> phase == Tracker.Phase.PICKUP && codeSubmittedAt < t.createdAt && now - userChatAt > 3 * 60_000 &&
                    !routeOwner.manual && DriverWrote.allows(t.why, coverMsgAt, jobFlowAt, now)
                "adres" -> phase == Tracker.Phase.PICKUP && codeSubmittedAt < t.createdAt && now - userChatAt > 3 * 60_000 &&
                    DriverWrote.allows(t.why, coverMsgAt, jobFlowAt, now)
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
        // v0.9.87 durak modu: durak modunda Martı işinin adımları (arama, mesaj, rota) başlatılmaz
        if (!martiOn()) { if (queue.size > 0) queue.clear(); return }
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
        val t = queue.take({ wanted(it) }) {
            queueLog("Düştü (artık gerekmiyor): $it")
            if (it.kind == JobQueue.Kind.MSG && it.why == CoverChat.WHY_DRIVER) panelChat.failed(it.text)
        } ?: return
        queueLog("Başlıyor: $t · bekleyen ${queue.size}")
        liveSince = System.currentTimeMillis()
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
        // v0.9.85: sürücünün panelden yazdığı mesaj gitmediyse (akış bitti, mesaj gönderilmedi) panelde "Gönderilemedi"
        if (t.kind == JobQueue.Kind.MSG && t.why == CoverChat.WHY_DRIVER && !t.done && !back && panelChat.failed(t.text)) {
            Recorder.log(this, "SOHBET", "Perdeden yazılan mesaj gönderilemedi: panelde 'Yeniden dene'")
            scheduleCover()
        }
        if (ok || t.done) CoverLive.stepOf(t.kind)?.let { liveDone += it }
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
        // v0.9.87 durak modu: Martı işinin saniyelik adımları (cevap bekleme → arama, yaklaşma, Haritalar) çalışmaz
        if (!martiOn()) return
        trackDriverChat(now)
        if (panelChat.expire(now)) scheduleCover()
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
        checkNavLost(now)
        trackCall(now)
        checkFinishRemind(now)
        pump()
        // Durum satırı değiştiyse (adım takıldı, not söndü) perde beklemeden yenilenir
        val ls = liveLine(now)?.toString() ?: ""
        if (ls != liveSig) { liveSig = ls; scheduleCover() }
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
            lastTalkEndAt = NearWait.talkEnd(lastTalkEndAt, callBeganAt, now, TALK_MS)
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
        if (!martiOn() || runner.isRunning(FLOW_ROUTE) || queue.has(JobQueue.Kind.ROUTE)) return false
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
        if (!martiOn() || !restOnMaps() || !restOnCover() || (job.nearDone && !job.arriveWait)) return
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

    /**
     * 17.12 kaydı (13:09:03–13:15): asistanın açtığı alış navigasyonu Haritalar öne alınınca aynı hedefin önizlemesine
     * döndü; sesli yönlendirme kesildi, sürücü sapağı kaçırıp 2,9 km dolaştı, kimse uyarmadı. Navigasyon sürücü kapatmadan
     * önizlemeye dönerse sürücü bir kez uyarılır (gizli modda tonla, araç kartıyla). Başla'ya asistan basmaz.
     */
    private fun checkNavLost(now: Long) {
        if (!martiOn()) return
        // Haritalar arkadaysa önizlemenin sürdüğü bilinmez: sayaç sıfırlanır
        if (topPackage() != MAPS) { mapsPreviewSince = 0L; return }
        val active = (phase == Tracker.Phase.PICKUP && !arrived && !arriveStarted) || phase == Tracker.Phase.DROPOFF
        // 17.12 inceleme kaydı: açık bırakılan (uyarılmış) navigasyon Başla beklemesi sayılmaz, önizlemeye dönerse uyarılır
        if (!NavLost.warn(active, routeOwner.manual, runner.busy || queue.running != null, job.awaitNav?.warned == false,
                job.assistantRouteAt, mapsNavSeenAt, mapsPreviewSince, driverNavClosedAt, job.navLostWarnedAt, now)) return
        job.navLostWarnedAt = now
        routeLog("Navigasyon önizlemeye döndü (${(now - mapsPreviewSince) / 1000} sn, sen kapatmadın): sürücü uyarıldı, Başla'ya asistan basmaz")
        sayStatus(NavLost.STATUS)
        speaker?.say(NavLost.SPEECH, chime = true)
        CarNotify.post(this, CarNotify.ID_JOB, NavLost.CARD, important = true)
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
        // 17.12 kaydı: varışta süre de karşılaştırılır ("uzun ama hızlı rota" uyuşmazlık sayılmaz)
        // 17.12 kaydı (23:23:59): alışta da süre karşılaştırılır (sıradaki işte Martı'nın süresi teklif anından: verilmez)
        val r = if (ref != null && nav?.km != null)
            RouteCheck.check(ref, nav.km, "", "", false, "", a.drop, legMin.takeIf { a.drop || !legFromQueue }, nav.etaMin) else null
        // 17.12 inceleme kaydı: açık bırakılan (uyarılmış) navigasyon yalnız gerçekten uyuşunca doğrulanır, uyarı tekrarlanmaz
        when (KeptNav.step(a.warned, a.previewKm != null, r)) {
            KeptNav.Step.WAIT -> return   // önizlemenin altında kalan eski navigasyon / uyarılmış rota: beklemeye devam
            KeptNav.Step.WARN -> {
                if (r == null) return
                job.awaitNav = null
                unpeekNav()
                job.routeWarn = r.why
                routeLog("UYUŞMADI (sürücünün başlattığı navigasyon): ${r.why}")
                sayStatus("Rota uyuşmuyor: ${r.why}")
                // 17.12 kaydı: gizli modda da duyulsun (ton) ve araç ekranına gitsin
                speaker?.say("Dikkat. Rota Martı'yla uyuşmuyor. ${r.why}. Kontrol et.", chime = true)
                CarNotify.post(this, CarNotify.ID_JOB, RouteMismatch.CARD, important = true)
                return
            }
            KeptNav.Step.CONFIRM -> Unit
        }
        if (a.warned) {
            job.routeWarn = ""
            routeLog("Açık bırakılan navigasyon artık uyuşuyor (${r?.why?.ifBlank { null } ?: "mesafe uyuştu"}): doğrulandı, yaklaşma ve Adresteyim asistanda")
            speaker?.say(KeptNav.CONFIRMED_SPEECH)
        } else routeLog("Başla'ya sürücü bastı, navigasyon sürüyor")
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
            // 18.12 kaydı: sıradaki işte Haritalar 9 dk derken teklif anındaki "5 dakika" söylendi; Haritalar süresi önce gelir
            PickupEta.pick(v?.etaMin, legMin, legFromQueue, now - jobFlowAt < 3 * 60_000)?.let { speaker?.say("${passengerName?.let { n -> "$n, " } ?: ""}yolcu $it dakika uzakta.") }
            contactAfterNav(v)
        }
    }

    /** Rotanın ait olduğu bacak: iş / alış-varış / geçilen durak sayısı. Bacak değişince önceki hedef "eski adres" sayılır. */
    private fun hedefKey(drop: Boolean) = "${activeJobId()}/$drop/${job.stopsDone}"

    /** Kabuldeki haber (ayara göre mesaj ya da arama): yalnız navigasyon başlayınca, işte bir kez. */
    private fun contactAfterNav(v: MapsScreen.View? = null, allowNear: Boolean = true) {
        if (job.contacted || phase != Tracker.Phase.PICKUP || arrived || job.nearDone) return
        job.contacted = true
        // 15.12 20:10 kaydı: yolcu 300 m ötedeyken kabul mesajı + yaklaşma mesajı + Adresteyim 13 sn içinde art arda gitti.
        // Yolcu zaten yakındaysa kabul mesajı atlanır, tek yaklaşma akışı çalışır.
        val now = System.currentTimeMillis()
        // 18.12 kaydı: Martı 7 dk, Haritalar 6 dk dedi; doğrulanmış Haritalar süresi önce gelir, Martı'nınki yalnız yedek
        val eta = PickupEta.pick(v?.etaMin, legMin, legFromQueue, now - jobFlowAt < 3 * 60_000)
        // 17.12 kaydı (inceleme): rota sürücüye bırakılınca kabul haberi rotasız gider; doğrulanmış navigasyon olmadan
        // yaklaşma kısayolu (otomatik Adresteyim) açılmaz.
        if (allowNear && martiOn() && !routeOwner.manual && AutoCall.nearAtStart(v?.km, eta, prefs.arriveMeters)) {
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
        if (arrived || arriveStarted || job.navAt == 0L || !martiOn()) return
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
        if (arrived || arriveStarted || phase != Tracker.Phase.PICKUP) {
            job.arriveWait = false
            if (statusNote == ArriveBlind.STATUS) sayStatus("")
            return
        }
        if (!martiOn() || routeOwner.manual) return
        val m = (if (job.navAt > 0L) Nav.freshKm(job.navAt + 3000, now, 20_000) else null)?.takeIf { it > 0.0 }?.let { it * 1000 }
        // Görüşme ekranı öndeyken Haritalar okunamaz: sürücü telefondayken "okunamıyor" sayacı işlemez
        if (m != null || inCall()) job.arriveReadAt = now
        // 17.12 kaydı (13:09:54): mesafe 60 sn okunamadı diye Adresteyim körlemesine basıldı (yolcuya 280 m+ vardı).
        // Artık basılmaz: bekleme açık kalır (≤ 100 m okunursa ya da Haritalar varış ekranını gösterirse basılır), sürücü
        // bir kez uyarılır (gizli modda tonla, araç kartıyla).
        if (AutoCall.arriveBlind(m, job.arriveReadAt, now)) {
            if (!job.arriveBlindWarned) {
                job.arriveBlindWarned = true
                val pv = if (topPackage() == MAPS) mapsView().takeIf { it.kind == MapsScreen.Kind.PREVIEW }?.km else null
                Recorder.log(this, "YOLCULUK", "Kalan mesafe ${AutoCall.ARRIVE_BLIND_MS / 1000} sn'dir okunamıyor: Adresteyim'e basılmadı, sürücü uyarıldı" +
                    (pv?.let { " · önizlemede ${(it * 1000).roundToInt()} m" } ?: ""))
                sayStatus(ArriveBlind.STATUS)
                speaker?.say(ArriveBlind.SPEECH, chime = true)
                CarNotify.post(this, CarNotify.ID_JOB, ArriveBlind.CARD, important = true)
            }
            return
        }
        if (m != null && job.arriveBlindWarned) {
            job.arriveBlindWarned = false
            if (statusNote == ArriveBlind.STATUS) sayStatus("")
        }
        val why = AutoCall.arriveDue(m, job.arriveReadAt, now) ?: return
        arriveNow(why)
    }

    /**
     * 17.12 kaydı (16:10:52): Adresteyim beklerken ertelenen yaklaşma mesajı cevap beklemesi ([NearWait]) Adresteyim
     * gönderilince başlar. Yolcu bu arada yazdıysa / arama kapandıysa kurulmaz.
     */
    private fun startWaitAfterArrive(now: Long) {
        if (!job.waitAfterArrive) return
        job.waitAfterArrive = false
        val no = AutoCall.nearWaitSkip(lastPassengerMsgAt, job.nearMsgAt, noAutoCall)
        if (no != null) {
            Recorder.log(this, "YOLCULUK", "Adresteyim gönderildi, yaklaşma mesajına cevap beklenmeyecek ($no)")
            return
        }
        job.waitFrom = now; job.waitWhy = "yaklaşma"
        Recorder.log(this, "YOLCULUK", "Adresteyim gönderildi: yaklaşma mesajına ${replyWaitMs() / 1000} sn cevap beklenecek, gelmezse aranacak")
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
        if (job.nearDone || arrived || arriveStarted || !martiOn() || routeOwner.manual) return
        job.nearDone = true
        Recorder.log(this, "YOLCULUK", why)
        // Yaklaşma ayrı bir aşamadır: kabulde kapatılan arama buradaki aramayı engellemez. Ama sürücü bu alışta yolcuyla
        // az önce telefonda konuştuysa konu konuşulmuştur, yeniden aranmaz (bkz. [AutoCall.keepOffAtNear]).
        val now = System.currentTimeMillis()
        // 17.12 kaydı (16:01:21 konuşması, 16:10:30 yaklaşma): son görüşme kısa çıkınca önceki konuşma görülmüyordu
        val talkedAt = if (callOn && now - callBeganAt >= TALK_MS) now else lastTalkEndAt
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
            job.arriveWait = true; job.arriveReadAt = now; job.arriveBlindWarned = false
            Recorder.log(this, "YOLCULUK", "Adresteyim bekliyor: yolcuya ${AutoCall.ARRIVE_M.toInt()} m kalınca basılacak (şimdi ${meters.roundToInt()} m)")
        } else enqueue(JobQueue.Kind.ARRIVE, "yaklaşma")
    }

    /** Yaklaşınca (ya da sürücü Adresteyim'e basınca) yolcuya mesaj; cevap gelmezse aranır. */
    private fun nearContact(auto: Boolean, meters: Double? = null) {
        if (auto && nearTriggerAt == 0L) nearTriggerAt = System.currentTimeMillis()
        if (job.nearMsgSent || prefs.acceptMode == Prefs.ACCEPT_NONE) return
        // 16.12 kaydı: 150 m kala "yaklaşık 350 metre kaldı" yazıldı (eşik yazılıyordu); gerçek mesafe yazılır (bkz. [AutoCall.nearText])
        enqueue(JobQueue.Kind.MSG, if (auto) "yaklaşma" else "adres",
            // 17.12 kaydı (16:10:32): kabul mesajından sonra yine "Merhaba" yazılıyordu
            text = if (auto) AutoCall.nearText(meters, greeted = kabulSentAt > 0L) else "Adrese geldim, sizi bekliyorum.", chip = "Adrese geldim.")
    }

    /** İş kabul edildi (ya da sıradaki iş başladı): önce rota, sonra ayara göre mesaj ya da arama. */
    private fun startAfterAccept(prevPassenger: String?, fromQueue: Boolean = false) {
        jobFlowAt = System.currentTimeMillis()
        liveDone.clear(); liveSince = 0L; liveFlash = ""
        legFromQueue = fromQueue
        prevPassengerKey = prevPassenger
        if (!martiOn()) return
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
    private var rerouteNoteAt = 0L

    /** Yolcu konumu değiştirdi (14.12 02:59 kaydı: rota yeniden alınmadı, yolcu "yanlış yola mı girdin" yazdı). */
    private fun wantReroute() {
        val now = System.currentTimeMillis()
        if (phase == Tracker.Phase.NONE) return
        if (now - rerouteSeenAt < 60_000) {
            // 18.12 kaydı: "Tekrar Rota Al" rota zaten sıradayken / alınırken geri bildirimsiz yutuluyordu
            if (now - rerouteNoteAt > 5000 && (runner.isRunning(FLOW_ROUTE) || queue.pending().any { it.kind == JobQueue.Kind.ROUTE })) {
                rerouteNoteAt = now
                liveNote("Zaten sırada · Yol tarifi")
            }
            return
        }
        rerouteSeenAt = now
        if (routeOwner.manual) {
            Recorder.log(this, "YOLCULUK", "Yolcu konumu değiştirdi · rota sende, yol tarifi kendiliğinden yeniden alınmadı")
            speaker?.say("Yolcu konumu değiştirdi. Rota sende.")
            return
        }
        Recorder.log(this, "YOLCULUK", "Yolcu konumu değiştirdi, yol tarifi yeniden alınacak")
        speaker?.say("Yolcu konumu değiştirdi. Rota yenileniyor.")
        if (!martiOn() || !prefs.autoRoute) return
        if (phase == Tracker.Phase.PICKUP) { job.navAt = 0L; job.nearDone = arrived; job.arriveWait = false }
        // 17.12 kaydı (23:26:36): sayaç önceki akıştan 1'de kalmıştı, yeni akışın ilk uyuşmazlığı "2. kez" sayıldı ve
        // rota yeniden denenmeden bırakıldı. Konum değişince yeni rota baştan sayılır.
        job.routeRetry = 0
        lastHedefKey = ""
        if (!enqueue(JobQueue.Kind.ROUTE, "konum değişti", front = true)) liveNote("Zaten sırada · Yol tarifi")
    }

    // ------------------------------------------------------------------ rota: yalnız Martı'nın Yol Tarifi düğmesinden

    // 18.12 kaydı: rota adımı aynı turda Haritalar'ı 3-4 kez okuyordu (her okuma ağacı baştan gezer, yavaşken 1 sn'yi
    // bulur). Adım motorunun aynı yoklamasında ([FlowRunner.tickNo]) bir kez okunur, paylaşılır; tur dışında her çağrı okur.
    private var mapsTickNo = -1L
    private var mapsTickTexts: List<String> = emptyList()
    private var mapsTickView: MapsScreen.View? = null

    private fun mapsTexts(): List<String> {
        if (!runner.ticking) return textsOf(rootOf(MAPS))
        if (mapsTickNo != runner.tickNo) {
            mapsTickTexts = textsOf(rootOf(MAPS)); mapsTickView = null; mapsTickNo = runner.tickNo
        }
        return mapsTickTexts
    }
    private fun mapsView(): MapsScreen.View {
        val t = mapsTexts()
        if (!runner.ticking) return MapsScreen.parse(t)
        return mapsTickView ?: MapsScreen.parse(t).also { mapsTickView = it }
    }
    /** Haritalar'da bir şeye basıldı: aynı turdaki sonraki okuma tazelensin. */
    private fun mapsTouched() { mapsTickNo = -1L }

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
            // 17.12 kaydı (14:05:31): çok duraklı navigasyonda "Navigasyonu kapat" bu pencereyi açar; navigasyon tümden kapatılır
            v.kind == MapsScreen.Kind.STOP_MENU && t.any { it.trim().equals(MapsScreen.EXIT_NAV, true) } -> MapsScreen.EXIT_NAV
            t.any { it.equals("Navigasyonu kapat", true) } -> "Navigasyonu kapat"
            v.routeUi && t.any { it.equals("Kapat", true) } -> "Kapat"
            else -> null
        }
        ourClickAt = System.currentTimeMillis()
        routeOwner.assistantActs(ourClickAt)
        mapsTouched()
        if (label != null) {
            val ok = clickByText(root, label, exact = true)
            routeLog("Haritalar: '$label' ${if (ok) "basıldı" else "basılamadı"}")
        } else if (v.routeUi && topPackage() == MAPS) {
            pressBack()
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
        /** 17.12 kaydı (23:24:17): rota sürücüye bırakıldı (uyuşmadı / açılmadı / başlamadı); [keptNav]: açık navigasyon bırakıldı. */
        var gaveUp = false
        var keptNav = false
        var pressedAt = 0L
        var martiKm: Double? = null
        var drop = phase == Tracker.Phase.DROPOFF
        var view = MapsScreen.View(MapsScreen.Kind.NONE)
        var peeked = false
        var needClose = false
        /** 18.12 kaydı: Haritalar'da eski rota izi vardı ama navigasyon sürmüyordu, kapatma turu atlandı. */
        var skippedClose = false
        var seenSig = ""
        /** [skippedClose] ise rota [RouteTiming.OVERWRITE_SETTLE_MS] aynı kalmalı (eski ekran yeni rota sanılmasın). */
        fun stable(v: MapsScreen.View): Boolean {
            if (!skippedClose) return true
            val sig = "${v.kind}|${v.km}|${v.hedef}"
            if (sig != seenSig) { seenSig = sig; heldSince.remove("r.same") }
            return held("r.same", true, RouteTiming.OVERWRITE_SETTLE_MS)
        }
        /** 16.12 kaydı: [martiKm] panelden değil, kabul edilen tekliften geldi. */
        var kmFromOffer = false
        fun martiKmLabel() = if (kmFromOffer) "Martı (teklif)" else "Martı"
        /** 16.12 kaydı: "Haritalar rotayı açsın" erken yeniden basışı yapıldı mı (akış başına bir kez). */
        var earlyRetried = false
        /** Kod girilince Martı'nın Haritalar'da kendi açtığı varış rotası: kapatılıp yeniden istenmez, doğrulanıp başlatılır. */
        var adopt = false
        fun st(
            name: String, ready: () -> Boolean = { true }, act: () -> Unit = {}, done: () -> Boolean = { true },
            readyMs: Long = 10_000, doneMs: Long = 4_000, tries: Int = 2, quick: Boolean = false, onMiss: () -> Unit = {},
            retryFrom: String? = null, failEarly: () -> Boolean = { false },
        ) = Step(name, ready = { stop || ready() }, act = { if (!stop) act() }, done = { stop || done() },
            readyMs = readyMs, doneMs = doneMs, tries = tries, optional = true, quick = quick, retryFrom = retryFrom,
            failEarly = { !stop && failEarly() },
            onSkip = { why -> if (!stop) { routeLog("$name olmadı ($why)"); onMiss() } })
        // 17.12 kaydı (13:23:48): "Yol tarifi açılmadı. Martı'dan sen aç." gizli modda sessiz kaldı, araç ekranına kart
        // gitmedi. Rota vazgeçmeleri de uyuşmazlık gibi tonla duyulur ve araç kartıyla gider.
        fun giveUp(status: String, say: String) {
            stop = true
            gaveUp = true
            sayStatus(status)
            speaker?.say(say, chime = true)
            CarNotify.post(this@MartiAccessibilityService, CarNotify.ID_JOB, status, important = true)
        }
        /** Rota Martı'yla uyuşmadı: ilkinde kapatılıp yeniden alınır, ikincisinde sürücüye bırakılır. */
        // 17.12 kaydı (12:32:57): yolcu araçtayken çalışan navigasyon yalnız hedef kesin yanlışsa kapatılır ([RouteMismatch]);
        // uyarı gizli modda da duyulur (ton) ve araç kartıyla gider, söz navigasyonun durumuna göre değişir.
        fun mismatch(r: RouteCheck.Result, navRunning: Boolean) {
            val why = r.why
            stop = true
            val act = RouteMismatch.act(drop, navRunning, r.wrongDest, job.routeRetry)
            if (act == RouteMismatch.Act.RETRY) {
                // 18.12 kaydı (inceleme): eski rotayı kapatma turu atlandıysa Haritalar'ın eski ekranı yeni rota sanılmış
                // olabilir; bu uyuşmazlık tek yeniden deneme hakkını harcamaz (yeniden alış her zaman önce kapatır, sayılır)
                if (RouteRetryCount.counts(skippedClose, task.why == "yeniden")) job.routeRetry++
                else routeLog("Kapatma turu atlanmıştı: bu uyuşmazlık yeniden deneme hakkından sayılmadı")
                again = true
                routeLog("UYUŞMADI: $why · rota kapatılıp yeniden alınacak")
                sayStatus("Rota uyuşmadı, yeniden alınıyor")
            } else {
                job.routeWarn = why
                gaveUp = true
                keptNav = act == RouteMismatch.Act.KEEP_WARN
                routeLog(if (act == RouteMismatch.Act.KEEP_WARN) "UYUŞMADI: $why · " + (if (drop) "yolcu araçta, " else "") + "navigasyon açık bırakıldı, sürücü uyarıldı"
                    else "UYUŞMADI (2. kez): $why · sürücüye bırakıldı")
                // Yanlış hedefe giden navigasyon açık bırakılmaz (varışta yalnız hedef kesin yanlışsa)
                if (act == RouteMismatch.Act.CLOSE_WARN) closeMapsLayer()
                sayStatus("Rota uyuşmuyor: $why")
                // 17.12 inceleme kaydı: alışta açık bırakılan navigasyon doğrulanana kadar yaklaşma / Adresteyim sürücüdedir
                val keptPickup = act == RouteMismatch.Act.KEEP_WARN && !drop
                if (keptPickup) routeLog("Rota uyuşana kadar yaklaşma mesajı ve Adresteyim sürücüde (uyuşursa asistan devralır)")
                speaker?.say(RouteMismatch.speech(act, why) + if (keptPickup) " " + KeptNav.SPEECH else "", chime = true)
                CarNotify.post(this@MartiAccessibilityService, CarNotify.ID_JOB, RouteMismatch.CARD, important = true)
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
                // 18.12 kaydı: her işte Haritalar'a gidilip kapatma turu atılıyordu (3-4 sn). Yalnız navigasyon gerçekten
                // sürüyorsa (ya da bilinemiyorsa) kapatılır ([OldRoute]); süren navigasyonun üstüne rota yazdırılmaz.
                val t0 = System.currentTimeMillis()
                val navNotif = CleanNotifListener.ongoing(MAPS)
                val navPip = mapsPip()
                // Uyuşmayan rota yeniden alınıyorsa ("yeniden") Haritalar eskisi gibi her zaman önce kapatılır
                val redo = task.why == "yeniden" && mapsDirty && !adopt
                needClose = redo || OldRoute.needClose(mapsDirty, adopt, navNotif, navPip, t0 - lastMapsNavAt)
                skippedClose = mapsDirty && !adopt && !needClose
                val oldWhy = if (redo) "uyuşmayan rota, önce kapatılacak" else OldRoute.why(mapsDirty, adopt, navNotif, navPip, t0 - lastMapsNavAt)
                Car.refresh(this)
                if (adopt) {
                    drop = true
                    pressedAt = System.currentTimeMillis()
                    job.assistantRouteAt = pressedAt   // 16.12 kaydı: Martı'nın bu iş için açtığı rota benimsendi
                    routeLog("Varış rotasını Martı Haritalar'da kendi açtı (${task.why}): kapatılmadan kullanılıyor · Android Auto: ${Car.label()}")
                } else routeLog("Martı'dan yol tarifi alınıyor (${task.why}) · Haritalar'da eski rota: " +
                    oldWhy + " · Android Auto: ${Car.label()}")
                sayStatus("Yol tarifi alınıyor")
            }),
            st("Haritalar'ı aç",
                act = { if (needClose && topPackage() != MAPS) launch(MAPS, "Haritalar") },
                // 16.12 kaydı (iş B): Haritalar öndeyken ekran okuma 1,2 sn'yi aşıp boş döndü, adım 13 sn boşa bekledi.
                // Haritalar 800 ms önde kalırsa yazısı okunamasa da açılmış sayılır.
                done = { !needClose || held("r.mapsTop", topPackage() == MAPS && mapsTexts().isNotEmpty(), RouteTiming.MAPS_TOP_MS) ||
                    held("r.mapsTopOnly", topPackage() == MAPS, RouteTiming.MAPS_TOP_ONLY_MS) },
                doneMs = 6000, tries = 2),
            st("Eski rotayı kapat",
                act = { if (needClose && !mapsClean()) closeMapsLayer() },
                done = { !needClose || held("r.clean", mapsClean(), RouteTiming.CLEAN_SETTLE_MS) },
                // 16.12 kaydı: her deneme 1,8 sn bekliyordu ("Adım tekrar: Eski rotayı kapat" ×2 = 3,6 sn boşa); 900 ms yeter
                doneMs = 900, tries = 6,
                onMiss = { routeLog("Eski rota kapatılamadı: yeni rota mesafe ve hedefle ayrıca doğrulanacak") }),
            st("Eski rota kapandı", quick = true, act = {
                if (needClose && mapsClean()) { mapsDirty = false; routeLog("Haritalar temiz (ekrandan doğrulandı)") }
            }),
            st("Yolculuk paneli",
                act = { if (!adopt) { if (!martiTop()) bringMarti() else leaveSubScreens() } },
                // 18.12 kaydı: panel 700 ms sabit bekleniyordu; doğru yolcu denetimi aynı, bekleme [RouteTiming.SHEET_SETTLE_MS]
                done = { adopt || held("r.sheet", martiTop() && sheetOk(), RouteTiming.SHEET_SETTLE_MS) },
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
                    if (!peeked && top != MAPS && System.currentTimeMillis() - pressedAt > RouteTiming.PEEK_AFTER_MS) {
                        peeked = true
                        routeLog("Haritalar ${RouteTiming.PEEK_AFTER_MS / 1000} sn'de öne gelmedi, öne alınıp bakılıyor")
                        launch(MAPS, "Haritalar")
                    }
                    val v = mapsView()
                    top == MAPS && when (v.kind) {
                        MapsScreen.Kind.PREVIEW -> startButtonReady() && (v.km != null || held("r.prevNoKm", true, 8000)) && stable(v)
                        MapsScreen.Kind.NAV -> held("r.nav", v.km != null, RouteTiming.NAV_SETTLE_MS) && stable(v)
                        else -> { heldSince.remove("r.nav"); heldSince.remove("r.prevNoKm"); heldSince.remove("r.same"); seenSig = ""; false }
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
                // 16.12 kaydı (iş B, 45 sn): Haritalar ana ekranda kaldıysa BİR kez yeniden basılır ([RouteRetry]; 18.12: 12 sn → 6,5 sn)
                failEarly = early@{
                    if (adopt || pressedAt == 0L) return@early false
                    val now = System.currentTimeMillis()
                    val top = topPackage() == MAPS
                    val want = RouteRetry.repress(top, if (top) mapsView().kind else MapsScreen.Kind.NONE, now - pressedAt,
                        mapsNavStartNotifAt > pressedAt, earlyRetried)
                    if (held("r.mapsHome", want, RouteTiming.HOME_HOLD_MS)) {
                        earlyRetried = true
                        heldSince.remove("r.mapsHome")
                        routeLog("Haritalar ana ekranda kaldı (basıştan ${(now - pressedAt) / 1000} sn): Yol Tarifi'ne bir kez yeniden basılacak")
                        true
                    // 17.12 kaydı (13:23:03–13:23:48): yeniden basıştan sonra da Haritalar ana ekranda kaldı, 45 sn boşa
                    // beklendi. İkinci basıştan sonra da ana ekranda kalırsa adım hemen başarısız sayılır, sürücü uyarılır.
                    } else if (held("r.mapsHome2", RouteRetry.giveUpAfterRetry(top, if (top) mapsView().kind else MapsScreen.Kind.NONE,
                            now - pressedAt, mapsNavStartNotifAt > pressedAt, earlyRetried), RouteTiming.HOME_HOLD_MS)) {
                        heldSince.remove("r.mapsHome2")
                        routeLog("Haritalar yeniden basıştan sonra da ana ekranda kaldı (basıştan ${(now - pressedAt) / 1000} sn): beklenmiyor")
                        true
                    } else false
                },
                onMiss = {
                    val t = mapsTexts()
                    routeLog("Yol tarifi açılmadı · üstteki uygulama: ${topPackage() ?: "?"} · Haritalar: " +
                        (if (t.isEmpty()) "ekranda yok" else t.take(4).joinToString(" / ").take(80)))
                    rootOf(MAPS)?.let { Recorder.tree(this, it, MAPS, "rota_acilmadi") }
                    // 17.12 kaydı (14:06:33): durak/çıkış seçim penceresi sürücünün ekranında açık kalmasın (yalnız pencere kapanır)
                    if (topPackage() == MAPS && MapsScreen.isStopMenu(t)) {
                        pressBack()
                        routeLog("Haritalar: durak seçim penceresi Geri ile kapatıldı")
                    }
                    giveUp("Yol tarifi açılmadı: Martı'dan sen aç", "Yol tarifi açılmadı. Martı'dan sen aç.")
                }),
            st("Rotayı doğrula", quick = true, act = {
                val now = System.currentTimeMillis()
                val key = hedefKey(drop)
                val fresh = now - (if (drop) pickedUpAt else jobFlowAt) < 120_000
                // Sıradaki işin alış mesafesi teklif anındandır: mesafeyle karşılaştırılmaz, yalnız hedef (önceki adres değil mi) bakılır
                val stale = !drop && legFromQueue
                if (stale && martiKm != null) routeLog("Sıradaki iş: Martı'nın ${fmtKm(martiKm!!)} km'si teklif anından, mesafe karşılaştırılmıyor")
                // 17.12 kaydı: varışta Martı'nın süresi ([legMin]) ile Haritalar'ınki de verilir ("uzun ama hızlı rota")
                val r = RouteCheck.check(if (stale) null else martiKm, view.km, view.hedef, if (key != lastHedefKey) lastHedef else "", fresh,
                    if (drop) Nav.dropAddr else Nav.pickupAddr, drop, legMin.takeIf { drop || !legFromQueue }, view.etaMin)
                // 17.12 kaydı (13:15:37): Adresteyim 13:09'da gitmişti, yeniden açılan alış rotası 2,9 km gösterdi; kimse
                // fark etmedi. Adresteyim'den sonra alış rotası hâlâ uzaksa sürücü uyarılır (asistan Martı'da bir şey değiştirmez).
                if (ArriveBlind.farAfterArrive(drop, arrived, view.km)) {
                    val far = "Adresteyim gitti ama yolcuya ${fmtKm(view.km!!)} km var"
                    routeLog(far)
                    speaker?.say("Dikkat. $far.", chime = true)
                    CarNotify.post(this@MartiAccessibilityService, CarNotify.ID_JOB, far, important = true)
                }
                if (r.ok) {
                    // 16.12 kaydı: Martı'nın mesafesi hiç yoksa karşılaştırma yapılmadı: "doğrulandı" yazılmaz (akış aynı)
                    if (!r.compared && martiKm == null)
                        routeLog("Rota karşılaştırılamadı (Martı'nın mesafesi yok) · Haritalar ${view.km?.let { fmtKm(it) } ?: "?"} km")
                    else
                        routeLog("Rota doğrulandı · Haritalar ${view.km?.let { fmtKm(it) } ?: "? (navigasyon başlayınca bakılacak)"} km · ${martiKmLabel()} ${martiKm?.let { fmtKm(it) } ?: "?"} km" +
                            if (r.why.isNotBlank()) " · ${r.why}" else "")
                    routeOwner.assistantRoute(now, view.hedef, if (drop) Nav.dropAddr else Nav.pickupAddr)
                } else mismatch(r, view.kind == MapsScreen.Kind.NAV)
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
                // Rota doğrudan navigasyon olarak açıldıysa sürdüğü önceki adımda görüldü: yeniden beklenmez
                done = {
                    val navNow = mapsView().kind == MapsScreen.Kind.NAV
                    leave || (view.kind == MapsScreen.Kind.NAV && navNow) || held("r.navOn", navNow, RouteTiming.NAV_SETTLE_MS)
                },
                readyMs = 10_000, doneMs = 5000, tries = 1,
                onMiss = { giveUp("Navigasyon başlamadı: Başla'ya sen bas", "Navigasyon başlamadı. Haritalar'da Başla'ya sen bas.") }),
            st("Navigasyon başladı", quick = true, act = {
                if (!leave) {
                    val now = System.currentTimeMillis()
                    val v = mapsView()
                    // Önizlemede mesafe okunamadıysa navigasyonun kalan mesafesiyle doğrulanır
                    if (view.km == null && v.km != null && (drop || !legFromQueue)) {
                        val r = RouteCheck.check(martiKm, v.km, "", "", now - (if (drop) pickedUpAt else jobFlowAt) < 120_000,
                            "", drop, legMin.takeIf { drop || !legFromQueue }, v.etaMin)
                        if (!r.ok) { mismatch(r, true); return@st }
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
            else if (!drop && job.navAt == 0L && job.awaitNav == null && phase == Tracker.Phase.PICKUP) {
                // 17.12 kaydı (23:24:17, 249 TL'lik iş): rota sürücüye bırakılınca kabul haberi hiç gitmedi, yolcu 12 dk
                // haber alamadı ve iş iptalle bitti. Kabul haberi rotaya bağlı kalmaz ([RouteGiveUp]); açık bırakılan
                // (uyarılmış) navigasyon "uyarı verildi" bayrağıyla beklenir: aynı uyarı tekrarlanmaz, uyuşursa doğrulanır
                // (17.12 inceleme kaydı: bayraksız hiç beklenmiyordu, yaklaşma / Adresteyim hiç çalışmıyordu).
                job.awaitNav = if (keptNav) AwaitNav(false, null, martiKm, "", System.currentTimeMillis(), needNotif = false, warned = true)
                    else AwaitNav(false, null, martiKm, "", System.currentTimeMillis(), needNotif = navRecently())
                if (RouteGiveUp.contactNow(gaveUp, again, job.contacted)) {
                    routeLog("Rota sürücüye bırakıldı: yolcuya kabul haberi rotasız veriliyor")
                    contactAfterNav(null, allowNear = false)
                }
            }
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
        // 17.12 kaydı (İŞ-2, 22:28:01): sıradaki otomatik mesaj gönderilmeden önce yeniden denetlenmiyordu ([StaleMsg])
        val stale: () -> String? = {
            // 17.12 kaydı (inceleme): "daha yeni cevap" yolcu mesajının anına göre; iptal talimatı hiç atlanmaz ([ReplyOrder])
            val newer = ReplyOrder.newerQueued(t, queue.pending())
            StaleMsg.skipWhy(t.why, t.byDriver, t.createdAt, newer, cancelAskedAt, t.text == Chat.CANCEL_REPLY)
        }
        return Flow(FLOW_MSG, 2, messageSteps(text, t.chip, stale = stale, onSkip = { t.done = true }, onSent = {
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
                    job.nearMsgAt = t.createdAt
                    if (no != null) {
                        job.waitFrom = 0L
                        Recorder.log(this, "YOLCULUK", "Yaklaşma mesajı gitti, cevap beklenmeyecek ($no): arama yapılmayacak")
                    } else if (NearWait.afterArrive(t.why, job.arriveWait, arrived)) {
                        // 17.12 kaydı (16:10:52): Adresteyim mesafeyi beklerken yolcu arandı, görüşme otomatik Adresteyim'i
                        // engelledi. Sıra "mesaj → Adresteyim → cevap yoksa ara": bekleme Adresteyim gönderilince başlar.
                        job.waitFrom = 0L
                        job.waitAfterArrive = true
                        Recorder.log(this, "YOLCULUK", "Yaklaşma mesajı gitti: cevap beklemesi Adresteyim'den sonra başlayacak")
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
            startWaitAfterArrive(arrivedAt)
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
                // 17.12 kaydı: rozet arttı, yazılı satır yok ama yazısız yeni bir satır var (sesli mesaj / konum olabilir):
                // sürücüye söylenir. Yolcu yazdı sayılmaz (cevap beklemesi / arama aynı sürer, 16.12 koruması).
                // 17.12 kaydı (inceleme): aday LATER ile ikinci okumaya kalınca yazısız satır ilk okumada görülmüş oluyor,
                // readStart'a göre eski sayılıp uyarı hiç verilmiyordu; yenilik rozet adayının anına göre ölçülür.
                val since = BlankRow.since(readStart, cand)
                if (BlankRow.alert(true, blankRowNewAt, since) && BlankRow.systemExplains(blankRowAboveSystem, systemRowNewAt, since)) {
                    Recorder.log(this, "SOHBET", "Rozet Martı'nın kendi satırıyla arttı (kodu gir); üstündeki yazısız satır eski: uyarı verilmedi")
                } else if (BlankRow.alert(true, blankRowNewAt, since) && BlankRow.nearExplains(cand, nearTriggerAt)) {
                    Recorder.log(this, "SOHBET", "Rozet yolcuya yaklaşma anında arttı (${kotlin.math.abs(cand - nearTriggerAt) / 1000} sn fark): " +
                        "yazısız satır Martı'nın kendi öğesi sayıldı, uyarı verilmedi")
                } else if (BlankRow.alert(true, blankRowNewAt, since)) {
                    Recorder.log(this, "SOHBET", "Rozet arttı, yazılı satır yok ama yazısız yeni bir satır var: sürücü uyarıldı")
                    addChat("Yolcu", BlankRow.LINE)
                    speaker?.say(BlankRow.SPEECH, chime = true)
                    CarNotify.post(this, CarNotify.ID_CHAT, BlankRow.CARD, important = true)
                } else Recorder.log(this, "SOHBET", "Rozet arttı ama yeni yolcu satırı bulunamadı" +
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
        // 18.12 kaydı (inceleme): yolcunun sorusundan sonra sürücü perdeden kendi yazdıysa hazırlanan cevap bayattır
        if (DriverWrote.replyStale(askedAt, coverMsgAt)) {
            Recorder.log(this, "SOHBET", "Cevap gönderilmedi (perdeden kendin yazdın): $text")
            return
        }
        // 16.12 kaydı: aynı araç bilgisi 6 sn arayla iki kez gönderildi. Aynı / neredeyse aynı cevap kısa sürede tekrar gitmez.
        val now = System.currentTimeMillis()
        recentReplies.removeAll { now - it.second > Reply.REPEAT_MS }
        if (Reply.isRepeat(text, recentReplies, now)) {
            Recorder.log(this, "SOHBET", "Cevap gönderilmedi (az önce aynısı gönderildi / sırada): $text")
            return
        }
        // 17.12 kaydı (22:27:47 → 22:28:01): yolcunun önceki mesajına hazırlanan cevap, yolcu yeniden yazdıktan sonra
        // gitti. Yolcunun son mesajına tek cevap gider: sırada bekleyen eski otomatik cevaplar silinir.
        // 17.12 kaydı (inceleme): silme yolcu mesajının anına göre; iptal talimatı silinmez, eski mesajın geç gelen cevabı
        // daha yeni mesajın cevabını silmez, sıraya da girmez ([ReplyOrder]).
        val plan = ReplyOrder.plan(queue.pending(), queue.running, text, askedAt, cancelAskedAt > 0L)
        if (plan.drop.isNotEmpty()) {
            queue.remove { it in plan.drop }
            queueLog("Bekleyen eski cevap düştü (yolcu yeniden yazdı): ${plan.drop.size}")
        }
        if (!plan.add) {
            Recorder.log(this, "SOHBET", "Cevap gönderilmedi (${plan.why}): $text")
            return
        }
        if (enqueue(JobQueue.Kind.MSG, "cevap", text = text, chip = chip, askedAt = askedAt)) recentReplies += text to now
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
                liveNote("Zaten aranıyor")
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
            act = { if (martiTop() && MartiScreen.isCodeScreen(mt())) pressBack() },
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
        chatLog.clear(); seenMsgs.clear(); chatState.clear(); seenBlankRows.clear(); blankRowNewAt = 0L; nearTriggerAt = 0L; seenSystemRows.clear(); systemRowNewAt = 0L; blankRowAboveSystem = false
        panelChat.clear()
        chatLeftAt = 0L; driverChatOn = false; chatSeenAt = 0L; typedByAssistant = ""
        lastPassengerMsgAt = 0L; chatHintAt = 0L; kabulSentAt = 0L; badgeCandidateAt = 0L; chatRowSeenAt = 0L
        cancelAskedAt = 0L; notifMsgReadAt.clear()
        aiBuf.clear(); h.removeCallbacks(aiFlush); recentReplies.clear()
        arrivedAt = 0L; callAttempts = 0; passengerCallActive = false
        passengerPhones.clear()
    }

    private fun addChat(who: String, text: String) {
        chatLog += "$who: ${text.replace("\n", " ").take(120)}"
        while (chatLog.size > 8) chatLog.removeAt(0)
        // v0.9.85 mesaj paneli: aynı kayıt, kim yazdıysa onunla (sıradaki yolcunun mesajı bu işin yazışması değildir)
        val now = System.currentTimeMillis()
        when (who) {
            "Yolcu" -> panelChat.passenger(text, now)
            "Sen" -> {
                val run = queue.running?.takeIf { it.kind == JobQueue.Kind.MSG }
                panelChat.sent(text, now, run?.why ?: "", run?.takeIf { it.why == CoverChat.WHY_DRIVER }?.text)
            }
        }
        scheduleCover()
    }

    /**
     * v0.9.85 perdedeki mesaj panelinden gönder: asistanın kendi mesaj sırasına girer (Martı sohbeti perdenin arkasında
     * açılır, yazılır, gönderilir). Süren akış yarıda kesilmez; bekleyen otomatik işlerin önüne geçer.
     */
    private fun sendFromCover(text: String, chip: String?) {
        val now = System.currentTimeMillis()
        lastUserTouchAt = now
        if (phase == Tracker.Phase.NONE) { tapNote("Mesaj gönderilemedi: süren iş yok", Cover.FB_FAIL, 4000); return }
        val m = panelChat.outgoing(text, now, chip)
        if (m == null) { liveNote("Zaten gönderiliyor"); return }
        Recorder.log(this, "SOHBET", "Perdeden mesaj sıraya alındı (${m.text.length} harf)")
        noteCoverWrite(now)
        enqueue(JobQueue.Kind.MSG, CoverChat.WHY_DRIVER, text = m.text, chip = chip, front = true, byDriver = true, interrupt = false)
        scheduleCover()
    }

    /** Panelde "Gönderilemedi · Yeniden dene": aynı mesaj yeniden sıraya girer. */
    private fun retryFromCover(m: CoverChat.Msg) {
        val now = System.currentTimeMillis()
        lastUserTouchAt = now
        val again = panelChat.retry(m.id, now) ?: return
        if (phase == Tracker.Phase.NONE) { panelChat.failed(again.text); scheduleCover(); return }
        Recorder.log(this, "SOHBET", "Perdeden mesaj yeniden deneniyor (${again.text.length} harf)")
        noteCoverWrite(now)
        enqueue(JobQueue.Kind.MSG, CoverChat.WHY_DRIVER, text = again.text, chip = again.chip, front = true, byDriver = true, interrupt = false)
        scheduleCover()
    }

    /** Perdeye verilen yazışma ([Cover.State.talk]). */
    private fun coverTalk(now: Long): CoverChat.Talk = CoverChat.Talk(
        name = passengerName ?: "",
        note = when (phase) {
            Tracker.Phase.PICKUP -> if (arrived) "adrestesin" else etaMin()?.let { "alışa $it dk" } ?: ""
            Tracker.Phase.DROPOFF -> "araçta"
            else -> ""
        },
        msgs = panelChat.all(), unread = panelChat.unread(), seenAt = panelChat.seenAt,
        send = { text, chip -> sendFromCover(text, chip) },
        retry = { m -> retryFromCover(m) },
        seen = { panelChat.seen(System.currentTimeMillis()); scheduleCover() },
        call = { startCallNow() },
    )

    /** Kısayol sırasındaki "Mesaj": okunmamış sayısı rozette; paneli açar. [tucked]: yalnız "Diğer"de. */
    private fun msgBtn(tucked: Boolean = false) = Cover.Btn("Mesaj", Ico.Kind.CHAT, badge = panelChat.unread(), quiet = true, tucked = tucked) {
        lastUserTouchAt = System.currentTimeMillis()
        cover?.openMessages()
    }

    /** Abone QR kodu (yolcu okutur, WhatsApp sürücünün numarasıyla açılır). */
    private fun qrBtn(tucked: Boolean = false) = Cover.Btn("QR", Ico.Kind.QR, quiet = true, tucked = tucked) {
        lastUserTouchAt = System.currentTimeMillis()
        cover?.openQr()
    }

    /**
     * v0.9.85 abone işini bitir: ana sayfadaki "İşi bitir" ile perdedeki düğme aynı işlevi çağırır. İş kapanır;
     * Martı'yı bu iş için asistan Meşgul'e aldıysa yeniden Müsait'e alır ([subJobEnded]).
     */
    fun finishSubJob(why: String) {
        prefs.subJob = ""
        subJobEnded(why)
        tapNote("Abone işi bitti", Cover.FB_OK, 4000)
        refreshCover()
    }

    /** Abone işinin alışına / varışına Haritalar navigasyonu (ana sayfadaki "rota aç" ile aynı bağlantı). */
    private fun subNav(p: SubReply.Place, what: String) {
        val now = System.currentTimeMillis()
        lastUserTouchAt = now; userMapsAt = now
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${p.lat},${p.lon}")).setPackage(MAPS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Recorder.log(this, "PORTFÖY", "Abone işi: $what rotası açılıyor")
        } catch (e: Exception) {
            Recorder.log(this, "PORTFÖY", "Abone işi: Haritalar açılamadı (${e.javaClass.simpleName})")
            tapNote("Haritalar açılamadı", Cover.FB_FAIL, 4000)
        }
    }

    /** Abone işi açıkken (Martı işi yokken) perde: yolculuk kartı dilinde iş kartı, ana düğme "İşi bitir". */
    private fun subJobState(now: Long, today: String, extra: String, flowNote: String, status: Cover.Btn, mapsBtn: Cover.Btn): Cover.State? {
        val j = CoverJob.open(prefs.subJob, now) ?: return null
        return Cover.State(
            caption = CoverJob.CAPTION,
            big = j.name,
            lines = CoverJob.lines(j),
            // 18.12 kaydı (inceleme): abone işi açıkken son Martı işinin ödeme satırı ve nakit düğmeleri perdede yoktu
            pay = recentEndedJob(now)?.let { "Son iş: " + payLine(it, lastEndedFare).first } ?: "",
            payColor = recentEndedJob(now)?.let { payLine(it, lastEndedFare).second } ?: Cover.FG,
            cardButtons = recentEndedJob(now)?.let { cashButtons(it, lastEndedFare) } ?: emptyList(),
            note = flowNote,
            shortcuts = listOf(
                // Bitirmeden önce 1,5 sn vazgeçme şeridi (yanlış dokunuş işi kapatmasın)
                Cover.Btn(CoverJob.FINISH, Ico.Kind.CHECK, Cover.GREEN, quiet = true) {
                    lastUserTouchAt = System.currentTimeMillis()
                    cover?.confirm("Abone işi bitiriliyor") { finishSubJob("sürücü perdeden bitirdi") }
                },
                Cover.Btn("Alışa rota", Ico.Kind.NAV) { subNav(j.pickup, "alış") },
                Cover.Btn("Varışa rota", Ico.Kind.PIN) { subNav(j.drop, "varış") },
                status.copy(tucked = true), qrBtn(tucked = true), mapsBtn.copy(tucked = true),
            ),
            today = today, extra = extra,
        )
    }

    /** Kabulde yolcuya giden ilk mesaj (plaka/araç bilgisi yok; yolcu sorarsa yapay zekâ cevabında yazılır). */
    private fun acceptMessage(): String {
        // Martı panelindeki süre kabul anında yazılır ve güncellenmez (15.12 02:07: 150 m kala hâlâ "9 dk"): yalnız kabulün
        // hemen ardından kullanılır; sonrasında Haritalar'dan az önce okunan süre, o da yoksa dakika yazılmaz.
        // 18.12 kaydı: sıradaki işte jobFlowAt sıra başlayınca sıfırlandığından teklif anındaki "5 dk" (Haritalar 9 dk)
        // yolcuya yazıldı. Bu alışın doğrulanmış navigasyonundan okunan Haritalar süresi önce gelir; Martı'nınki yalnız yedek
        // ve sıradaki işte hiç kullanılmaz.
        val now = System.currentTimeMillis()
        val maps = Nav.mapsEtaMin?.takeIf {
            job.navAt > 0L && Nav.mapsAt >= maxOf(navStartedAt + 2500, job.navAt) && now - Nav.mapsAt <= Reply.ETA_MAX_AGE_MS
        }
        return PickupEta.acceptText(PickupEta.pick(maps, legMin, legFromQueue, now - jobFlowAt < 3 * 60_000))
    }


    private fun messageSteps(
        text: () -> String, chip: String?, stale: () -> String? = { null }, onSkip: () -> Unit = {}, onSent: () -> Unit = {},
    ): List<Step> {
        var msg = ""
        var sent = false
        var skipped = false
        // Yazmadan önce ve Gönder'den hemen önce: mesaj artık bayatsa gönderilmez, kutuya yazılan silinir
        fun checkStale(): Boolean {
            if (skipped) return true
            val why = stale() ?: return false
            skipped = true
            onSkip()
            Recorder.log(this, "SOHBET", "Mesaj atlandı ($why): ${msg.ifEmpty { "(yazılmadan)" }}")
            if (msg.isNotEmpty() && chatBoxHas(msg)) chatEdit()?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            })
            return true
        }
        return sheetSteps() + listOf(
            Step("Sohbet aç", act = { chatOpenTry = 0; openChat() },
                done = { MartiScreen.isChat(mt()) }, doneMs = 2500, tries = 3),
            Step("Mesajı yaz", act = { if (!checkStale()) { msg = text(); chatTypeAttempt = 0; typeChat(msg, chatTypeAttempt++) } },
                done = { skipped || chatBoxHas(msg) }, doneMs = 2500, tries = 2, optional = true),
            Step("Gönder", act = {
                if (checkStale()) return@Step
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
            // 16.12 kaydı (19:58 → 20:01): rozet / uyarı tetikli okumada, yolcuya gidilirken 10 dk'lık mesaj da okunur
            val kind = ChatGuard.judge(m, chatState, now, minute, chatting, martiTouchAt, chatHintAt,
                ChatGuard.announceWindow(chatHintAt, now, phase == Tracker.Phase.PICKUP))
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
        // 17.12 kaydı (13:07, 13:18, 13:28): yolcunun yazısız öğeleri ("  13:07") hiç bildirilmedi; yenisi işaretlenir
        // 17.12 kaydı (akşam): Martı'nın kendi satırı ("Arkadaşından aldığın kodu girip…") da izlenir; onun üstündeki
        // yazısız satır ondan eskidir, rozet artışı Martı'nın satırıyla açıklanır (yanlış "yazısız bir şey gönderdi")
        for (k in BlankRow.systemKeys(t)) if (seenSystemRows.add(k)) systemRowNewAt = now
        val aboveSys = BlankRow.keysAboveSystem(t)
        for (k in BlankRow.keys(t)) if (seenBlankRows.add(k)) { blankRowNewAt = now; blankRowAboveSystem = k in aboveSys }
        // Uyarı geldi ama mesaj yazı olarak okunamadı: ekran görüntüsünden dene
        if (!fresh && now - chatHintAt < 30_000 && now - lastOcrAt > 20_000) {
            lastOcrAt = now
            h.postDelayed({ ocrChat() }, 1200)
        }
    }

    private fun ocrChat() {
        // 17.12 kaydı (13:18:12, 13:32:51): perde açıkken görüntü sohbeti değil perdeyi okudu
        if (!OcrGuard.allowed(cover?.isShown == true)) {
            Recorder.log(this, "OCR", "Perde açık: ekran görüntüsü sohbeti göstermez, okunmadı")
            return
        }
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
            if (cancelAskedAt == 0L) cancelAskedAt = System.currentTimeMillis()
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
                    // 17.12 kaydı (17:42:56): izin sorusunda model "Sürücü anlaşıldığını söyledi" özetini okuttu; sürücü bir şey
                    // söylemedi. İzin sorusunda / soruya onayda özet yerine kararın sürücüde olduğu söylenir ([Reply.decide]).
                    // 17.12 kaydı (inceleme): tutulan cevapta okunacak cümle karardan gelir (izin sorusu / rica ayrı).
                    val speech = Reply.decide(reply, facts, prefs.carInfo, text).speech ?: summary
                    if (speech.isNotBlank() && prefs.speakChat) speaker?.say(speech)
                    // Cevap beklenirken aşama değiştiyse (varıldı, yolcu alındı) cevap eski duruma göre yazılmıştır
                    val nowFacts = replyFacts(System.currentTimeMillis())
                    if (reply.isNotBlank() && nowFacts.leg != facts.leg) {
                        Recorder.log(this, "SOHBET", "Yapay zekâ cevabı reddedildi (cevap gelene kadar durum değişti): $reply")
                    } else {
                        // Model cevabı gönderilmeden denetlenir; geçmezse yerine gerçeklerden kurulan cümle gider (ya da hiçbir şey)
                        val d = Reply.decide(reply, facts, prefs.carInfo, text)
                        if (d.held) Recorder.log(this, "SOHBET", "Yapay zekâ cevabı gönderilmedi (${d.rejected ?: Reply.PERMISSION_WHY}): '$reply'")
                        else if (d.rejected != null) Recorder.log(this, "SOHBET", "Yapay zekâ cevabı reddedildi (${d.rejected}): $reply" +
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
        dropCancelDefer()   // 18.12 kaydı: yeni seçim (ya da vazgeç) ertelenmiş iptali geçersiz kılar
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

    // 18.12 kaydı: bekleme sayacı dolmadan iptal "Yolcun seni bekliyor" onayına basılıp sürücü iptali sayıldı ([CancelWait]).
    /** Ertelenmiş iptalin sebebi (yoksa null), ne zaman yapılacağı, hangi işe ait olduğu ve kaç kez ertelendiği. */
    private var cancelDeferReason: String? = null
    private var cancelDeferAt = 0L
    private var cancelDeferJob: Long? = null
    private var cancelDefers = 0
    /** 18.12a kaydı: ertelemenin kurulduğu an (bu andan sonra cevaplanan arama iptali durdurur). */
    private var cancelDeferSetAt = 0L
    /** Martı'nın iptal düğmesindeki bekleme sayacının dolacağı an (okunamadıysa 0). */
    private var cancelWaitDeadline = 0L
    private val cancelDeferRun = Runnable {
        val r = cancelDeferReason ?: return@Runnable
        cancelDeferReason = null
        // 18.12a kaydı: zamanı gelince yeniden denetlenir; yolcu bindiyse, görüşme sürüyorsa ya da bekleme sırasında
        // arama cevaplandıysa iptal yapılmaz ve görüşme kapatılmaz (eskiden koşulsuz endCall + iptal vardı)
        val skip = CancelWait.deferredSkip(
            pickup = phase == Tracker.Phase.PICKUP,
            sameJob = phase != Tracker.Phase.NONE && activeJobId() == cancelDeferJob,
            inCall = inCall(),
            answeredSince = (callGuard?.answeredIncomingAt ?: 0L) > cancelDeferSetAt)
        if (skip != null) {
            Recorder.log(this, "YOLCULUK", "Ertelenen iptal yapılmadı: $skip")
            if (phase != Tracker.Phase.NONE) {
                cover?.feedback("İptal yapılmadı: $skip", Cover.FB_OK, 5000)
                speaker?.say("İptal etmedim, $skip. Gerekirse yeniden iptal seç.", always = true)
            }
            scheduleCover()
            return@Runnable
        }
        Recorder.log(this, "YOLCULUK", "Bekleme süresi doldu, ertelenen iptal yapılıyor")
        startCancel(r, cancelDefers)
    }

    // 18.12a kaydı: ertelenmiş iptal yalnız alış sırasında geçerlidir (yolcu binince kart da kalkar)
    private fun cancelDeferred() = cancelDeferReason != null && phase == Tracker.Phase.PICKUP

    private fun dropCancelDefer() {
        if (cancelDeferReason == null) return
        cancelDeferReason = null
        h.removeCallbacks(cancelDeferRun)
        Recorder.log(this, "YOLCULUK", "Ertelenen iptal kaldırıldı")
    }

    private fun deferCancel(reason: String, sec: Int, ms: Long, defers: Int) {
        cancelDeferReason = reason
        cancelDeferSetAt = System.currentTimeMillis()
        cancelDeferAt = System.currentTimeMillis() + ms
        cancelDeferJob = activeJobId()
        cancelDefers = defers + 1
        h.removeCallbacks(cancelDeferRun)
        h.postDelayed(cancelDeferRun, ms)
        Recorder.log(this, "YOLCULUK", "İptal ertelendi: Martı'nın bekleme sayacı sürüyor ($sec sn) · sebep: ${reason.trimEnd('.')}")
        speaker?.say("Bekleme süresi $sec saniye sonra doluyor, dolunca iptal edeceğim.", always = true)
        cover?.feedback("İptal bekleme süresi dolunca yapılacak", Cover.FB_OK, 4000)
        h.postDelayed(coverRefresh, ms + 500)
        scheduleCover()
    }

    /** Martı'da işi [reason] sebebiyle iptal eder: İptal Et → sebep → onay → iş kapandı mı. */
    private fun startCancel(reason: String, defers: Int = 0) {
        lastUserTouchAt = System.currentTimeMillis()
        cancelScreenAt = System.currentTimeMillis()
        cancelWaitDeadline = 0L
        var picked = false
        var confirmed = false
        var held = false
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
                        // 18.12 kaydı: sayaç sürerken bekleme sebebiyle iptal sürücü iptali sayıldı; sayaç dolana kadar ertelenir
                        val sec = CancelWait.countdownSec(t)
                        if (sec != null) cancelWaitDeadline = System.currentTimeMillis() + sec * 1000L
                        val wait = CancelWait.deferMs(reason, sec, defers)
                        if (wait != null && sec != null) {
                            deferCancel(reason, sec, wait, defers)
                            runner.stop("iptal bekleme sayacı dolunca yapılacak")
                        } else {
                            val n = findNodeWhere(r) { MartiScreen.isCancelButton(it) }
                            val ok = n != null && clickNode(n)
                            if (!ok) Recorder.log(this, "YOLCULUK", "İptal Et düğmesi " + if (n == null) "bulunamadı" else "basılamadı")
                        }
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
                    val t = textsOf(r)
                    // 18.12 kaydı: "Yolcun seni bekliyor … iptal oranını olumsuz etkiler" onayına sayaç sürerken basıldı.
                    // Sayaç sürüyorsa asistan basmaz; karar sürücünün (Martı gösterilir).
                    if (r != null && CancelWait.holdConfirm(t, cancelWaitDeadline, System.currentTimeMillis())) {
                        held = true
                        Recorder.log(this, "YOLCULUK", "İptal onayına basılmadı: Martı'nın bekleme sayacı sürüyor, karar sürücüde")
                        speaker?.say("Martı, iptalin iptal oranını etkileyeceğini söylüyor. Bekleme süresi dolmadı, onaya basmadım. " +
                            "İstersen Martı'da kendin onayla ya da vazgeç.", always = true)
                        cover?.feedback("İptal onayı sende: bekleme süresi dolmadı", Cover.FB_FAIL, 6000)
                        peek()
                    } else if (r != null && MartiScreen.isCancelConfirm(t)) {
                        confirmed = clickByText(r, "İptal et", exact = true)
                        Recorder.log(this, "YOLCULUK", "İptal onayı: " + if (confirmed) "İptal et'e basıldı" else "basılamadı")
                        // İptal edilen işin bekleyen işleri (yarım kalan rota, mesaj, arama) düşer
                        if (confirmed) { cancelConfirmedAt = System.currentTimeMillis(); queue.clear() }
                    }
                },
                done = { held || !MartiScreen.isCancelConfirm(mt()) },
                readyMs = 5000, doneMs = 3500, tries = 2),
            Step("İş kapandı",
                ready = { held || phase == Tracker.Phase.NONE || !MartiScreen.isTripSheet(mt()) && !MartiScreen.isCancelReasons(mt()) },
                act = { if (!held) cover?.feedback("İş iptal edildi", Cover.FB_OK, 4000) },
                readyMs = 10_000, optional = true),
        ), onFail = { st ->
            Recorder.log(this, "YOLCULUK", "İptal akışı durdu: $st")
            speaker?.say("İptal edemedim, Martı'yı gösteriyorum.")
            peek()
        }), force = true)
        scheduleCover()
    }

    // ------------------------------------------------------------------ selfie, araç fotoğrafı, Meşgul/Müsait

    private var carAlertAt = 0L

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
            if (MartiScreen.isCarPhotoRequest(t)) speaker?.say(msg, always = true)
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
        scheduleCover()
        h.postDelayed({ if (statusNote.startsWith("Martı uyarısı")) sayStatus("") }, 30_000)
    }

    // ------------------------------------------------------------------ v0.9.45: Martı arkadayken zil

    /** Zil türünden (alarm / zil) bir ses başladı. */
    private fun onRingSound(usages: List<Int>) {
        Recorder.log(this, "ZIL", "Zil türü ses başladı: ${RingSense.describe(usages)} · Martı ${if (martiTop()) "önde" else "arkada"}" +
            " · ${ringRadar?.levels() ?: ""}")
        ringBring("zil türü ses (${RingSense.describe(usages.filter { it in RingSense.RING_USAGES })})")
    }

    /** Dinlenen kanalın ses düzeyi değişti. Asistanın kendi susturması / geri açması sayılmaz. */
    private fun onVolumeJump(stream: Int, prev: Int, now: Int) {
        if (!KeepAwakeService.running) return
        val t = System.currentTimeMillis()
        if (t - RingWatch.lastOwnChangeAt < RingSense.OWN_CHANGE_MS) return
        val max = ringRadar?.max(stream) ?: -1
        val jump = RingSense.volumeJump(stream, prev, now, max)
        Recorder.log(this, "ZIL", "Ses düzeyi: ${RingSense.streamName(stream)} $prev → $now (en çok $max)" +
            (if (jump) " · sıçrama" else "") + " · çalan: ${RingSense.describe(ringRadar?.current() ?: emptyList())}")
        if (jump) ringBring("${RingSense.streamName(stream)} ses düzeyi $prev → $now sıçradı")
    }

    /** Çalan ses türleri değişti: vardiyada kayda yazılır (en çok 3 sn'de bir). */
    private fun onAudioChange(usages: List<Int>) {
        if (!KeepAwakeService.running || prefs.sleeping) return
        val now = System.currentTimeMillis()
        if (now - audioLogAt < 3000) return
        audioLogAt = now
        Recorder.log(this, "ZIL", "Çalan sesler: ${RingSense.describe(usages)}")
    }

    /** Zil izi görüldü: koşullar uygunsa Martı öne getirilir (teklif perdeye / iş kartına düşer). */
    private fun ringBring(why: String) {
        // v0.9.87 durak modu: Martı zili Martı'yı öne getirmez
        if (prefs.durakMode) return
        val now = System.currentTimeMillis()
        val top = martiTop()
        val ok = RingSense.shouldBring(
            shift = KeepAwakeService.running, available = available, idle = phase == Tracker.Phase.NONE && !runner.busy,
            martiTop = top, inCall = inCall(), phoneRinging = ringing(), sleeping = prefs.sleeping, cleaning = cleaning,
            offerVisible = offerVisible, lastBringAt = ringBringAt, now = now)
        if (!ok) {
            if (!top && now - ringSkipLogAt > 5000) {
                ringSkipLogAt = now
                Recorder.log(this, "ZIL", "Martı öne getirilmedi ($why): " + listOfNotNull(
                    "vardiya kapalı".takeIf { !KeepAwakeService.running },
                    "durum ${if (available == false) "Meşgul" else "bilinmiyor"}".takeIf { available != true },
                    "iş / akış sürüyor".takeIf { phase != Tracker.Phase.NONE || runner.busy },
                    "görüşme".takeIf { inCall() }, "telefon çalıyor".takeIf { ringing() },
                    "uyku / temizlik".takeIf { prefs.sleeping || cleaning },
                    "az önce getirildi".takeIf { ringBringAt > 0L && now - ringBringAt <= RingSense.COOLDOWN_MS },
                ).joinToString(", "))
            }
            return
        }
        ringBringAt = now
        surfacedAt = now
        Recorder.log(this, "ZIL", "Martı arkadayken $why: Martı öne getirildi (teklif olabilir)")
        if (prefs.bubble) bubble?.shield(2500)
        bringMarti()
        // Yanlış alarm mı öğrenilsin: 4 sn içinde teklif görülmediyse kayda yazılır (Martı önde kalır, başka bir şey yapılmaz)
        h.postDelayed({
            if (ringBringAt == now && !offerVisible && lastOfferAt < now)
                Recorder.log(this, "ZIL", "Zilden sonra 4 sn içinde teklif görülmedi ($why) · çalan: ${RingSense.describe(ringRadar?.current() ?: emptyList())}")
        }, 4000)
    }

    // ------------------------------------------------------------------ v0.9.85: Martı arkada kalırsa öne al

    private var bgAwaySince = 0L
    private var bgBringAt = 0L
    private var bgBounced = false
    private var bgWatching = false
    private var bgWarnPending = false
    private var bgBlockLogged = ""

    private val bgTick = object : Runnable {
        override fun run() {
            if (!KeepAwakeService.running || !martiOn()) { bgWatching = false; bgAwaySince = 0L; return }
            try { bgCheck(System.currentTimeMillis()) } catch (_: Exception) {}
            h.postDelayed(this, BackOffer.TICK_MS)
        }
    }

    /** Vardiya sürerken saniyede bir yoklama başlatır (vardiya kapanınca kendiliğinden durur). */
    private fun bgWatchStart() {
        if (bgWatching || !martiOn()) return
        bgWatching = true
        h.postDelayed(bgTick, BackOffer.TICK_MS)
    }

    /** [deep]: Haritalar'ın süren navigasyonu da sorulur (bildirim listesi okunur; yalnız öne almadan hemen önce). */
    private fun bgInput(now: Long, top: String?, deep: Boolean = true): BackOffer.In {
        val c = cover
        return BackOffer.In(
            enabled = prefs.bgBring, delayMs = BackOffer.delayMs(prefs.bgBringSec),
            shift = KeepAwakeService.running, available = available,
            idle = phase == Tracker.Phase.NONE && !runner.busy,
            martiTop = prefs.matchesPackage(top),
            awayMs = if (bgAwaySince > 0L) now - bgAwaySince else 0L,
            coverShown = c?.isShown == true,
            sleeping = prefs.sleeping || cleaning,
            inCall = inCall(), ringing = ringing(), typing = keyboardUp(),
            mapsNav = (top == MAPS && now - lastMapsNavAt < 20_000) || (deep && (mapsPip() || CleanNotifListener.ongoing(MAPS) == true)),
            sheetOpen = c != null && c.isShown && (c.sheetMode != CoverSheet.Mode.NONE || c.codeOpen),
            ownScreen = top == packageName,
            locked = isLocked(),
            martiBusy = martiNeedsUser || martiLogin || offerVisible || pendingAccept != null || pendingReject != null,
            sinceBringMs = if (bgBringAt > 0L) now - bgBringAt else -1L,
            bounced = bgBounced,
            // 18.12 kaydı (inceleme): Ayarlar / kurulum / izin ekranı ve sürücünün perdeden açtığı Haritalar 5 sn sonra
            // Martı'nın arkasında kalıyordu ([BackOffer.isSystemScreen], [userMapsAt])
            systemScreen = BackOffer.isSystemScreen(top),
            updating = Updater.waitingForBlocker(),
            userMaps = top == MAPS && userMapsAt > 0L && now - userMapsAt < BackOffer.USER_MAPS_MS,
        )
    }

    /**
     * 18.12 kaydı: Martı arkadayken 42 sn hiç ekran okunamadı, teklif kaçtı (Martı arkadayken talep bildirimi de
     * göndermiyor). Müsait ve boştayken Martı [Prefs.bgBringSec] sn üstte değilse öne alınır: perde açıksa sessizce
     * perdenin altında, kapalıysa kısa uyarıdan sonra. Yalnız görünürlük; karar ve eşikler değişmez ([BackOffer]).
     */
    private fun bgCheck(now: Long) {
        val top = topPackage()
        val mTop = prefs.matchesPackage(top)
        if (mTop) {
            if (bgAwaySince > 0L && bgBlockLogged.isNotEmpty()) bgBlockLogged = ""
            bgAwaySince = 0L
            // Martı öne alındıktan sonra yeterince üstte kaldı: sürücü itiraz etmedi, geri çekilme biter
            if (bgBounced && bgBringAt > 0L && now - bgBringAt > BackOffer.BOUNCE_WINDOW_MS) bgBounced = false
            return
        }
        if (bgAwaySince == 0L) {
            bgAwaySince = now
            // Asistan öne almıştı, sürücü kısa sürede yeniden başka uygulamaya geçti: bir sonraki öne alma en az 30 sn bekler
            bgBounced = bgBringAt > 0L && now - bgBringAt < BackOffer.BOUNCE_WINDOW_MS
        }
        if (bgWarnPending) return
        var i = bgInput(now, top, deep = false)
        if (BackOffer.decide(i) != BackOffer.Act.NONE) i = bgInput(now, top)
        val act = BackOffer.decide(i)
        if (act == BackOffer.Act.NONE) {
            // Neden öne alınmadığı kayda bir kez yazılır (süre dolduysa ve sebep değiştiyse)
            val why = BackOffer.block(i)
            if (why != null && i.enabled && i.shift && i.awayMs >= i.delayMs && why != bgBlockLogged && i.available == true && i.idle) {
                bgBlockLogged = why
                Recorder.log(this, "ARKA PLAN", "Martı ${i.awayMs / 1000} sn'dir arkada, öne alınmadı: $why")
            }
            return
        }
        bgBlockLogged = ""
        bgBringAt = now
        if (act == BackOffer.Act.BRING_QUIET) {
            Recorder.log(this, "ARKA PLAN", "Martı ${i.awayMs / 1000} sn'dir arkada (üstte: ${top ?: "?"}) · perde açık: sessizce perdenin altına alındı")
            bringMarti()
            return
        }
        Recorder.log(this, "ARKA PLAN", "Martı ${i.awayMs / 1000} sn'dir arkada (üstte: ${top ?: "?"}) · perde kapalı: uyarı verildi, öne alınacak" +
            if (i.bounced) " · geri çekilme sonrası" else "")
        bgWarnPending = true
        speaker?.say(BackOffer.SPEECH, chime = true)
        // Martı öne gelirken ekrandaki parmak Martı'ya değmesin
        if (prefs.bubble) bubble?.shield(BackOffer.WARN_LEAD_MS + 1500)
        h.postDelayed({
            bgWarnPending = false
            val t2 = System.currentTimeMillis()
            val why = BackOffer.block(bgInput(t2, topPackage()))
            if (why == null) bringMarti()
            else Recorder.log(this, "ARKA PLAN", "Uyarıdan sonra öne alınmadı: $why")
        }, BackOffer.WARN_LEAD_MS)
    }

    /**
     * v0.9.45: otomatik selfie ve araç fotoğrafı kaldırıldı (16.12: sürücü istemedi; yanlış çekim ban riski, 12:20 kaydında
     * kamera yönü iki kez okunamadı). Martı fotoğraf isteyince asistan hiçbir şeye basmaz: Martı öne gelir, perde kalkar,
     * sürücüye sesle söylenir. Çekmek, onaylamak ve Müsait'e geçmek sürücünün.
     */
    private fun onPhotoTime(root: AccessibilityNodeInfo?, pkg: String, car: Boolean) {
        martiNeedsUser = true
        val now = System.currentTimeMillis()
        // 17.12 kaydı: yarım selfie denetimi için ([SelfieAbort]). İnceleme kaydı: araç fotoğrafı selfie değil, sayılmaz
        if (!car) photoSeenAt = now
        if (selfieAbortAt > 0L) clearSelfieAbort("selfie / fotoğraf ekranı yeniden açıldı")
        markPhoto(now)   // 16.12 kaydı (20:58:55): bundan sonraki 90 sn Martı görüntüsü alınmaz
        if (car) {
            if (now - carPhotoSaidAt > 5 * 60_000) {
                carPhotoSaidAt = now
                prefs.lastCarPhotoAt = now
                root?.let { Recorder.tree(this, it, pkg, "arac_fotografi") }
                Recorder.log(this, "FOTOĞRAF", "Martı araç fotoğrafı istiyor: perde kaldırıldı, çekim sürücüde")
                carPhotoAlert()
            }
        } else if (PhotoTime.shouldSay(selfieSaidAt, now)) {
            selfieSaidAt = now
            root?.let { Recorder.tree(this, it, pkg, "selfie") }
            Recorder.log(this, "SELFIE", "Martı selfie istiyor: perde kaldırıldı, çekim sürücüde (otomatik selfie yok)")
            speaker?.say(PhotoTime.SELFIE_SPEECH, always = true)
            CarNotify.post(this, CarNotify.ID_JOB, PhotoTime.SELFIE_CARD, important = true)
            sayStatus(PhotoTime.SELFIE_NOTE)
        }
        refreshCover()
    }

    /** Martı selfie için Meşgul'e aldı (bildirim / ekran): Martı arkadaysa öne getirilir, sürücüye söylenir. */
    private fun selfieCall(from: String) {
        markPhoto()   // 16.12 kaydı (20:58:55): uykuda da selfie istendiyse görüntü alınmaz
        photoSeenAt = System.currentTimeMillis()   // 17.12 kaydı: yarım selfie denetimi ([SelfieAbort])
        if (prefs.sleeping || cleaning || !KeepAwakeService.running) return
        val now = System.currentTimeMillis()
        if (!martiTop() && !inCall() && now - selfieBringAt > 20_000) {
            selfieBringAt = now
            Recorder.log(this, "SELFIE", "Selfie isteniyor ($from): Martı öne getirildi")
            bringMarti()
        }
        martiNeedsUser = true
        if (PhotoTime.shouldSay(selfieSaidAt, now)) {
            selfieSaidAt = now
            speaker?.say(PhotoTime.SELFIE_SPEECH, always = true)
            CarNotify.post(this, CarNotify.ID_JOB, PhotoTime.SELFIE_CARD, important = true)
            sayStatus(PhotoTime.SELFIE_NOTE)
        }
        refreshCover()
    }

    /**
     * 17.12 kaydı (00:33:56–00:38:38): selfie yarım kaldı, Martı Meşgul. [SelfieAbort.REPEAT_MS] arayla en çok
     * [SelfieAbort.MAX_WARNS] kez ses + araç kartı + perde notu. Müsait'e / selfie'ye basılmaz (sürücünün kararı).
     */
    private val selfieAbortTick = object : Runnable {
        override fun run() {
            h.removeCallbacks(this)
            if (selfieAbortAt == 0L) return
            when {
                available == true -> { clearSelfieAbort("Müsait görüldü"); return }
                phase != Tracker.Phase.NONE -> { clearSelfieAbort("iş başladı"); return }
                busyByDriverAt != 0L -> { clearSelfieAbort("sürücü Meşgul'e geçti"); return }
                !KeepAwakeService.running || prefs.sleeping || cleaning -> { clearSelfieAbort("vardiya kapalı / uyku / temizlik"); return }
            }
            val now = System.currentTimeMillis()
            if (SelfieAbort.due(selfieAbortAt, selfieAbortWarns, selfieAbortWarnAt, now)) {
                val text = SelfieAbort.speech(selfieAbortWarns)
                selfieAbortWarns++
                selfieAbortWarnAt = now
                busyWarnAt = now   // genel "Martı'da durum Meşgul" uyarısı aynı olay için yinelenmesin
                Recorder.log(this@MartiAccessibilityService, "SELFIE",
                    "Uyarı $selfieAbortWarns/${SelfieAbort.MAX_WARNS}: selfie tamamlanmadı, Martı Meşgul · otomatik Müsait'e basılmadı")
                speaker?.say(text, always = true)
                CarNotify.post(this@MartiAccessibilityService, CarNotify.ID_JOB, SelfieAbort.CARD, important = true)
                sayStatus(SelfieAbort.NOTE)
            }
            if (selfieAbortWarns < SelfieAbort.MAX_WARNS) {
                val next = if (selfieAbortWarns == 0) selfieAbortAt + SelfieAbort.CONFIRM_MS else selfieAbortWarnAt + SelfieAbort.REPEAT_MS
                h.postDelayed(this, (next - now).coerceAtLeast(1000L))
            }
        }
    }

    /**
     * 17.12 kaydı (15:49:04 → 15:59:01): Martı kendiliğinden Meşgul'e aldı, uyarı tek ton + kart oldu, sürücü ~10 dk
     * Meşgul kaldı. [BusyRemind.REMIND_MS] arayla en çok [BusyRemind.MAX_REMINDS] kez ses + araç kartı + perde notu.
     * Müsait'e basılmaz (karar sürücünün).
     */
    private var busyRemindFrom = 0L
    private var busyReminds = 0
    private var busyRemindAt = 0L
    private val busyRemindTick = object : Runnable {
        override fun run() {
            h.removeCallbacks(this)
            // v0.9.87 durak modu: Martı kullanılmıyor; "hâlâ Meşgul" hatırlatması susar
            val stop = if (prefs.durakMode) "durak modu" else BusyRemind.stop(available, phase == Tracker.Phase.NONE, busyByDriverAt,
                Tracker.shiftActive, prefs.sleeping, cleaning, selfieAbortAt > 0L)
            if (stop != null) {
                if (statusNote == BusyRemind.NOTE) sayStatus("")
                if (busyReminds > 0) Recorder.log(this@MartiAccessibilityService, "ASISTAN", "Meşgul hatırlatması bitti: $stop")
                busyRemindFrom = 0L; busyReminds = 0; busyRemindAt = 0L
                return
            }
            val now = System.currentTimeMillis()
            if (BusyRemind.due(busyRemindFrom, busyReminds, busyRemindAt, now)) {
                busyReminds++
                busyRemindAt = now
                Recorder.log(this@MartiAccessibilityService, "ASISTAN",
                    "Hatırlatma $busyReminds/${BusyRemind.MAX_REMINDS}: Martı'da durum hâlâ Meşgul (asistan basmadı) · otomatik Müsait'e alınmadı")
                speaker?.say(BusyRemind.SPEECH, always = true)
                CarNotify.post(this@MartiAccessibilityService, CarNotify.ID_JOB, BusyRemind.CARD, important = true)
                sayStatus(BusyRemind.NOTE)
            }
            // 17.12 kaydı: 3. hatırlatmadan sonra tick kurulmuyordu, not perdede kalıyordu. Artık stop gelene kadar
            // (sessizce) bakmaya devam eder; ses / kart en çok MAX_REMINDS kez.
            h.postDelayed(this, BusyRemind.nextDelay(busyRemindFrom, busyReminds, busyRemindAt, now))
        }
    }

    /** Meşgul hatırlatmasını bitirir (tick iptal, sayaç sıfır, perde notu silinir). */
    private fun endBusyRemind(why: String) {
        val active = busyRemindFrom > 0L
        h.removeCallbacks(busyRemindTick)
        busyRemindFrom = 0L; busyReminds = 0; busyRemindAt = 0L
        if (statusNote == BusyRemind.NOTE) sayStatus("")
        if (active) Recorder.log(this, "ASISTAN", "Meşgul hatırlatması bitti: $why")
    }

    private fun clearSelfieAbort(why: String) {
        h.removeCallbacks(selfieAbortTick)
        val warned = selfieAbortWarns
        selfieAbortAt = 0L
        selfieAbortWarns = 0
        selfieAbortWarnAt = 0L
        if (statusNote == SelfieAbort.NOTE) sayStatus("")
        Recorder.log(this, "SELFIE", "Yarım selfie uyarısı bitti: $why" + if (warned > 0) " ($warned uyarı verildi)" else "")
    }

    /** Perdeden Meşgul / Müsait. */
    private fun startSetAvailable(target: Boolean, retry: Boolean = false) {
        // v0.9.87 durak modu: Martı'da Müsait / Meşgul'e dokunulmaz
        if (prefs.durakMode) {
            Recorder.log(this, "DURAK", "Durak modu: Martı durumu değiştirilmedi (${if (target) "Müsait" else "Meşgul"})")
            return
        }
        // v0.9.43 hızlı temizlik: temizlik sürerken / uykuda (gecikmeyle kurulmuş) durum değişikliği yapılmaz
        if (cleaning || prefs.sleeping) {
            cleanLog("Durum değişikliği yapılmadı (${if (target) "Müsait" else "Meşgul"}): temizlik / uyku sürüyor")
            return
        }
        if (!target) availableRetryUntil = 0L
        busyByDriverAt = if (target) 0L else System.currentTimeMillis()
        // 17.12 kaydı (15:59:01): sürücü perdeden durum seçti; Meşgul hatırlatması biter ([BusyRemind])
        h.removeCallbacks(busyRemindTick)
        if (statusNote == BusyRemind.NOTE) sayStatus("")
        // 17.12 kaydı: sürücü perdeden durum seçti; yarım selfie uyarısı biter (Müsait'te selfie yeniden görülürse yeniden başlar)
        if (selfieAbortAt > 0L) clearSelfieAbort("sürücü perdeden ${if (target) "Müsait" else "Meşgul"} seçti")
        val label = if (target) "Müsait" else "Meşgul"
        val watch = StatusConfirm.Watch(target)
        var clickAt = Long.MAX_VALUE
        runner.start(Flow(FLOW_STATUS, 3, listOf(
            Step("Martı öne", act = { if (!martiTop()) bringMarti() }, done = { martiTop() }, doneMs = 3000, tries = 2),
            // Martı kapalıyken açılınca önce "BRONZ" açılış ekranı gelir (8-12 sn). Bitene kadar bekle, Geri'ye basma.
            Step("Açılış", ready = { martiTop() && !MartiScreen.isSplash(mt()) }, readyMs = 30_000),
            Step("Ana ekran",
                act = {
                    val t = mt()
                    // 16.12 kaydı (19:05:27–42): giriş ekranında Geri'ye üç kez basıldı. Giriş sürücünün: akış durur.
                    if (MartiScreen.isLogin(t)) {
                        onMartiLogin("durum akışı")
                        if (target && !retry) availableRetryUntil = System.currentTimeMillis() + 60_000
                        runner.stop("Martı giriş istiyor")
                        return@Step
                    }
                    // 17.12 kaydı (22:29:43–54): ana ekran görünürken (pencere kayarken) Geri'ye üç kez basıldı, Martı arkaya
                    // düştü. Martı pencerelerinden birinde ana ekran varsa ya da pencere yerine oturmadıysa Geri'ye basılmaz.
                    if (!MartiScreen.isHome(t) && !MartiScreen.isSplash(t) && !martiHomeSeen()) {
                        val settled = martiRoot()?.let { martiSettled(it) } ?: false
                        if (MartiScreen.isFinished(t) || MartiScreen.isChat(t) || MartiScreen.isPlanner(t) || MartiScreen.isPrefsDialog(t)) leaveSubScreens()
                        else if (settled && martiTop() && phase == Tracker.Phase.NONE && !isSelfieish(t) && !MartiScreen.isCarPhotoRequest(t)) pressBack()
                    }
                },
                // 17.12 kaydı (22:29:42 "Mola ver"): yalnız en üstteki Martı penceresine bakılıyordu; ana ekran görünürken adım
                // düştü. Bütün Martı pencereleri ve durumu okunabilen "Değerlendirilmemiş" kartı da sayılır ([StatusFlow.homeSeen]).
                done = { martiHomeSeen() }, doneMs = 2500, tries = 4),
            // 16.12 kaydı (20:58:43, 21:02:05): basıştan sonra ekrana bakılmadan "Müsaitsin" denildi (selfie çıktı) ve
            // doğrulanmamış Meşgul yazıldı. Adım ekranda hedef durum (Müsait'te selfie / fotoğraf ekranı da) görülene ya da
            // [StatusConfirm.VERIFY_MS] dolana kadar sürer; süre dolunca akış düşmez, "Tamam" doğrulanamadığını söyler.
            Step(label,
                act = {
                    clickAt = System.currentTimeMillis()
                    martiRoot()?.let { r -> clickByText(r, label, exact = true) }
                },
                done = {
                    val t = mt()
                    val seen = watch.feed(MartiScreen.statusOf(t), MartiScreen.isSearching(t), isSelfieish(t) || MartiScreen.isCarPhotoRequest(t))
                    seen || System.currentTimeMillis() - clickAt > StatusConfirm.VERIFY_MS
                },
                doneMs = StatusConfirm.VERIFY_MS + 1500, tries = 1),
            Step("Tamam", ready = { true }, act = {
                // Durum yalnız ekrandan okunan değerle yazılır ([StatusConfirm.outcome])
                val o = StatusConfirm.outcome(watch)
                available = o.available
                statusSetAt = System.currentTimeMillis()
                availableRetryUntil = 0L
                Recorder.log(this, "ASISTAN", o.line)
                o.speech?.let { speaker?.say(it) }
                scheduleCover()
            }),
        ), onFail = { st ->
            Recorder.log(this, "ASISTAN", "Durum değiştirilemedi: $st")
            // 17.12 kaydı (22:29:54): "Ana ekran" adımı ana ekran görünürken düştü, sebebi kayıttan kesinleşmedi.
            // Martı pencerelerinin sınırları ve ilk yazıları kayda yazılır.
            Recorder.log(this, "ASISTAN", "Durum akışı düştüğünde Martı: ${martiWindowsLine()}")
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
            } else if (StatusFlow.busyRetry(target, retry) && !stuck) {
                // 17.12 kaydı (22:29:54 → 22:33:15): Meşgul (mola) düştü, yeniden denenmedi; sürücü Müsait kaldı, teklif kaçtı.
                // Meşgul de bir kez (5 sn sonra) yeniden denenir; sürücü bu arada Müsait seçtiyse denenmez.
                val asked = busyByDriverAt
                Recorder.log(this, "ASISTAN", "Meşgul: ${StatusFlow.BUSY_RETRY_MS / 1000} sn sonra yeniden denenecek")
                h.postDelayed({
                    if (busyByDriverAt == asked && asked > 0L && phase == Tracker.Phase.NONE && !runner.busy) startSetAvailable(false, retry = true)
                    else Recorder.log(this, "ASISTAN", "Meşgul yeniden denenmedi (durum / iş değişti)")
                }, StatusFlow.BUSY_RETRY_MS)
            } else if (stuck) {
                availableRetryUntil = 0L
            } else {
                availableRetryUntil = 0L
                // 17.12 kaydı (22:29:54.531 "Gizli mod (sessiz): Meşgul düğmesine basamadım"): sürücünün kendi istediği durum
                // değişikliği başarısızsa gizli modda da sesli söylenir ve araç kartı gider.
                val msg = StatusFlow.failSpeech(label)
                speaker?.say(msg, always = true, chime = true)
                CarNotify.post(this, CarNotify.ID_JOB, msg, important = true)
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

    /**
     * 16.12 kaydı: Martı giriş / SMS kod ekranında. Asistan hiçbir şeye basmaz (Geri dahil), perde kalkar ve giriş
     * bitene kadar Martı'nın üstüne inmez ([martiLogin]); sürücüye 5 dk'da bir söylenir.
     */
    private fun onMartiLogin(from: String) {
        martiLogin = true
        Recorder.martiLogin = true
        martiNeedsUser = true
        val now = System.currentTimeMillis()
        if (now - loginSaidAt > 5 * 60_000) {
            loginSaidAt = now
            Recorder.log(this, "ASISTAN", "Martı giriş istiyor ($from): hiçbir şeye basılmadı, perde kaldırıldı")
            // 16.12 kaydı (sağlamlaştırma): sesli uyarı yalnız vardiya açıkken
            if (LoginAlert.speak(Tracker.shiftActive, KeepAwakeService.running)) speaker?.say("Martı giriş istiyor. Girişi sen yap.")
            sayStatus("Martı giriş istiyor")
        }
        refreshCover()
    }

    /** Martı önde ama tanınan hiçbir ekranında değil (giriş, izin penceresi, güncelleme zorunluluğu...). */
    private fun martiStuckOnUnknown(): Boolean {
        if (!martiTop() || phase != Tracker.Phase.NONE) return false
        val t = mt()
        if (MartiScreen.isLogin(t)) return true   // 16.12 kaydı: giriş ekranı sürücüyü bekler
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
        // v0.9.87 durak modu: Martı öne alınmaz (temizliğin kendi adımı hariç; durak modunda o adım da planda yok)
        if (p == prefs.martiPackage && prefs.durakMode && !cleanLaunch) {
            Recorder.log(this, "ASISTAN", "Durak modu: $name öne alınmadı")
            return
        }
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
                if (martiTop()) pressBack()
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
                    // 17.12 kaydı: araç bağlıyken arama hoparlörde başlatılıp ses arabadan alınıyordu
                    .putExtra(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, CallAudio.startOnSpeaker(prefs.callRoute, Car.connected))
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

    /** Arama ekranındaki Bluetooth düğmesi (Samsung: adı bağlı cihazın adıdır, ör. "Açık, 34ABC123, Düğme"). */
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
        // 17.12 kaydı: araç/BT bağlıyken ses arabada kalır, hoparlör beklenmez
        0 -> CallAudio.keepInCar(Car.connected, bluetoothIsOn()) || speakerIsOn()
        1 -> !speakerIsOn() && bluetoothIsOn() != false
        else -> true
    }

    /** Arama sesini ayardaki yere alır: hoparlör / Bluetooth / dokunma. */
    private fun applyCallRoute(why: String) {
        when (prefs.callRoute) {
            0 -> {
                // 17.12 kaydı (18:53:34, 19:13:56 "Açık, <araç BT> | Kapalı, Hoparlör" → Hoparlör'e basıldı): araç
                // ya da Bluetooth bağlıyken Hoparlör'e basılmaz, görüşme arabada kalır
                if (CallAudio.keepInCar(Car.connected, bluetoothIsOn())) {
                    Recorder.log(this, "ARAMA", "Araç/BT bağlı: ses arabada bırakıldı ($why)"); return
                }
                pressSpeaker()
            }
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
        if (martiOn() && KeepAwakeService.running) tidyWatch(now)
        // v0.9.87 durak modu: bitmiş / iptal edilmiş işin telefon bildirimi kalkar (10 sn'de bir, bildirim varken)
        // (Martı modunda da: Durak sekmesinden kapatılan işin bildirimi kalmasın)
        DurakNotify.sync(this)
        val top = topPackage()
        val shift = KeepAwakeService.running
        // v0.9.12: perde tek kurala bağlı. Asistanın kullandığı her ekranın üstünde durur: Martı, Haritalar, telefon /
        // arama ekranı, WhatsApp (asistan yazarken), selfie kamerası. Böylece uygulamalar altta değişirken perde kıpırdamaz.
        // Kalktığı durumlar: sen kaldırdıysan (perdeye dokunup alttakini göster / Harita düğmesi; baloncukla geri gelir),
        // telefon çalıyorsa (aramayı açabilmen için) ve Martı senin görmen gereken bir ekran gösteriyorsa.
        if (userMapsAt > 0 && prefs.matchesPackage(top) && now - userMapsAt > 3000) userMapsAt = 0L
        val topOk = prefs.matchesPackage(top) ||
            (top == MAPS && userMapsAt == 0L) ||
            (isCallScreen(top) && !ringing())
        // v0.9.33: iş yokken gelen teklifte perde açılmaz, teklif yan kartta (KABUL ET / REDDET); perde iş kabul edilince
        // açılır. İş yokken perdeyi baloncuk getirir. Kart kapalıysa (baloncuk ayarı) eskisi gibi perde açılır.
        // v0.9.76: perde açıkken gelen teklif perdede kalır ([offerOnCover]); yan kart yalnız perde kapalıyken.
        val offerOnCard = prefs.bubble && phase == Tracker.Phase.NONE && offerVisible && skippedKey != lastOfferKey && !offerOnCover
        val idleBlocked = prefs.bubble && phase == Tracker.Phase.NONE && (offerOnCard || !coverIdleOk)
        // v0.9.43 hızlı temizlik: temizlik sürerken, uykuda ve hafif temizlikten sonra perde / baloncuk gizli kalır
        val hiddenByClean = cleaning || prefs.sleeping
        val want = martiOn() && prefs.cover && shift && !hiddenByClean &&
            now >= peekUntil && now >= coverSuppressUntil && !martiNeedsUser && topOk && !idleBlocked &&
            // 17.12 kaydı: selfie isteğinden sonra Martı ana ekranı görülene kadar (en çok 60 sn) perde kameraya inmez
            !LivenessSelfie.holdsCover(photoSeenAt, photoLeftAt, prefs.matchesPackage(top), now) &&
            // 16.12 kaydı: giriş bitene kadar perde Martı'nın üstüne inmez (baloncuğa basılsa da)
            !(martiLogin && prefs.matchesPackage(top))
        if (c.selfieOpen) c.closeSelfie()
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
        // 16.12 kaydı: vardiya kaydı açık ama servis kapalıyken (güncelleme sonrası, sürdürme yetişmeden) gelen teklifte
        // iş kartı yine açılır. Yalnız kart; otomatik kabul kuralı değişmez.
        val halfOffer = !shift && offerVisible && skippedKey != lastOfferKey &&
            ShiftResume.cardShift(Tracker.shiftActive, KeepAwakeService.running, prefs.sleeping)
        if (prefs.bubble && (shift || halfOffer) && !c.isShown && !hiddenByClean) {
            bubble?.setTheme(prefs.bubbleTheme)
            bubble?.show()
            val card = if (offerVisible && skippedKey != lastOfferKey) offerCard(now) else null
            if (card != null) bubble?.showOffer(card) else bubble?.collapse()
            if (phase == Tracker.Phase.NONE && !offerVisible) showIdle()
        } else { bubble?.collapse(); bubble?.hide() }

        // Geri sayım varken her saniye yenile; peek bitince geri gel
        h.removeCallbacks(coverRefresh)
        when {
            pendingAccept != null || pendingReject != null -> h.postDelayed(coverRefresh, 1000)
            now < peekUntil -> h.postDelayed(coverRefresh, peekUntil - now + 100)
            shift -> h.postDelayed(coverRefresh, 15_000)
        }
        if (shift) Weather.refreshIfOld(this) { h.post { scheduleCover() } }
        if (shift) bgWatchStart()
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

    private fun etaText(): String? = etaMin()?.let { "$it dk" }

    private fun etaMin(): Int? {
        val since = maxOf(navStartedAt + 2500, if (phase == Tracker.Phase.DROPOFF) pickedUpAt else 0L)
        val eta = Nav.freshEta(since)
        if (eta != null) {
            val passed = ((System.currentTimeMillis() - Nav.mapsAt) / 60_000).toInt()
            return (eta - passed).coerceAtLeast(1)
        }
        return legMin
    }

    private fun clockAfterSec(at: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = at }
        return "%02d:%02d:%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), c.get(java.util.Calendar.SECOND))
    }

    private fun clockAfter(now: Long, min: Int): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = now + min * 60_000L }
        return "%02d:%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
    }

    /** v0.9.62 perdedeki yolculuk ayrıntıları (varış / alış saati, yolda geçen süre, işin neti, net ₺/km). */
    private fun rideStats(now: Long, dropoff: Boolean) = CoverPlan.rideStats(dropoff, now,
        if (routeOwner.manual && !dropoff) null else etaMin(), pickedUpAt,
        Tracker.jobNum("offerNet"), Tracker.jobNum("offerNetKm"), Tracker.jobNum("offerTripKm"))

    /** v0.9.67 iş kartının iki bacağı: teklifin km'leri ve GPS'in o bacakta ölçtüğü yol. */
    private fun rideLegs(dropoff: Boolean): CoverPlan.Legs? {
        val gps = Tracker.jobGpsKm()
        val pick = Tracker.jobNum("offerPickupKm"); val trip = Tracker.jobNum("offerTripKm")
        if (gps == null && pick == null && trip == null) return null
        // Karttaki yazı 0,1 km'de bir değişsin (her GPS ölçümünde perde yeniden çizilmesin)
        fun r(v: Double) = Math.round(v * 10) / 10.0
        return CoverPlan.Legs(dropoff, pick, r(gps?.first ?: 0.0), trip, r(gps?.second ?: 0.0))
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
        // 17.12 kaydı: otomatik ret de aynı çubukla sayar
        val rejecting = pendingAccept == null && pendingReject != null
        val total = (if (rejecting) rejectAt - rejectSetAt else acceptAt - acceptSetAt).coerceAtLeast(1L).toDouble()
        val left = ((if (rejecting) rejectAt else acceptAt) - now).toDouble().coerceAtLeast(0.0)
        val pick = v.offer.pickupKm
        val far = pick != null && prefs.maxPickupKm > 0f && pick > prefs.maxPickupKm
        val note = when {
            pendingAccept != null -> "Otomatik kabul: ${Math.ceil(left / 1000).toInt()} sn · REDDET ile vazgeç"
            rejecting -> "Otomatik ret: ${Math.ceil(left / 1000).toInt()} sn · KABUL ET ile vazgeç"
            offerMultiStop -> "Çoklu durak: mesafe belirsiz, kararı sen ver"
            offerNoReject != null -> "Otomatik ret yok: $offerNoReject"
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
            countdown = if (pendingAccept != null || rejecting) (left / total).toFloat().coerceIn(0f, 1f) else null,
        )
    }

    private fun coverState(now: Long, top: String?): Cover.State {
        val s = coverStateOf(now, top)
        // v0.9.85: iş sürerken her ekranda (arama, iptal…) yazışma perdeyle gider; teklifte ve iş yokken panel yok
        return if (phase != Tracker.Phase.NONE && s.talk == null && s.verdict.isBlank()) s.copy(talk = coverTalk(now)) else s
    }

    private fun coverStateOf(now: Long, top: String?): Cover.State {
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
                // 18.12a kaydı: görüşme sırasında da ertelenen iptal görünür ve vazgeçilebilir
                note = if (cancelDeferred()) "İptal bekliyor (${clockAfterSec(cancelDeferAt)}) · görüşme sürerse yapılmaz"
                    else if (outgoing) "Sesli mesaj ya da anons duyarsan: Ulaşılamadı" else "",
                cardButtons = when {
                    cancelDeferred() -> listOf(Cover.Btn("İptalden vazgeç", Ico.Kind.CHECK, Cover.GREEN) {
                        dropCancelDefer()
                        cover?.feedback("İptal etmekten vazgeçildi", Cover.FB_OK, 3000)
                        scheduleCover()
                    })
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
            val rejecting = pendingAccept == null && pendingReject != null   // 17.12 kaydı: otomatik ret geri sayımı
            val left = (((if (rejecting) rejectAt else acceptAt) - now) / 1000.0).let { if (it < 0) 0.0 else it }
            val note = if (pendingAccept != null) "Otomatik kabul: ${Math.ceil(left).toInt()} sn"
                else if (rejecting) "Otomatik ret: ${Math.ceil(left).toInt()} sn · Kabul et ile vazgeç" else ""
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
                    offerNoReject != null -> "Otomatik ret yok: $offerNoReject"
                    offerNoAuto != null -> "Otomatik kabul yok: $offerNoAuto"
                    else -> ""
                },
                verdict = v.label(), offerNet = offerNet, offerMin = offerMin,
                glance = Cover.OfferGlance(
                    level = v.level, netTl = v.netTl, fareTl = v.offer.fareTl, km = v.realKm,
                    netPerKm = v.netPerKm, minNetPerKm = prefs.minNetPerKm.toDouble(), goodNetPerKm = prefs.goodNetPerKm.toDouble(),
                    pickupKm = v.offer.pickupKm, tripKm = v.offer.tripKm, pickupFar = v.pickupTooFar,
                    countdown = if (pendingAccept != null || rejecting) {
                        // 16.12 kaydı: bekleme teklifin kalan süresine göre kısalabilir; çubuk gerçek beklemeye göre
                        val total = (if (rejecting) rejectAt - rejectSetAt else acceptAt - acceptSetAt).coerceAtLeast(1L) / 1000.0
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

        // 18.12 kaydı: iptal Martı'nın bekleme sayacı dolunca yapılacak; perdede vazgeçilebilir
        if (cancelDeferred()) {
            return Cover.State(
                caption = "İptal bekliyor",
                big = "Sayaç dolunca",
                lines = listOf("Martı'nın bekleme süresi dolunca (${clockAfterSec(cancelDeferAt)}) iptal edilecek · " +
                    (cancelDeferReason?.trimEnd('.') ?: "")),
                cardButtons = listOf(Cover.Btn("İptalden vazgeç", Ico.Kind.CHECK, Cover.GREEN) {
                    dropCancelDefer()
                    cover?.feedback("İptal etmekten vazgeçildi", Cover.FB_OK, 3000)
                    scheduleCover()
                }),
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
            else -> ""
        }
        val pickupShort = MartiScreen.shortAddress(Nav.pickupAddr)
        // Adres yerine Martı'nın düğme yazısı okunduysa ("Yol tarifi") kartta adres diye gösterilmez
        val dropShort = MartiScreen.shortAddress(Nav.dropAddr).takeUnless { it.trim().equals("Yol tarifi", ignoreCase = true) } ?: ""
        // Tek düğme: şu anki durumu gösterir, basınca diğerine geçer
        val statusBtn = when (available) {
            // Simge şimdiki durumu gösterir: yeşil direksiyon = çalışıyorsun, sarı fincan = dinleniyorsun
            // v0.9.52: "Meşgul ol" → "Mola ver" (aynı eylem: Martı'da Meşgul); perdede asıl düğme, amber
            true -> Cover.Btn("Mola ver", Ico.Kind.CUP, Cover.YELLOW) { startSetAvailable(false) }
            false -> Cover.Btn("Müsait ol", Ico.Kind.WHEEL, Cover.GREEN) { startSetAvailable(true) }
            null -> Cover.Btn("Müsait ol", Ico.Kind.WHEEL, Cover.GREEN) { startSetAvailable(true) }
        }
        return when (phase) {
            Tracker.Phase.PICKUP -> Cover.State(
                caption = "Yolcuya gidiyorsun",
                headNote = (if (routeOwner.manual) "" else listOfNotNull(distanceText(),
                    etaMin()?.let { "alış " + clockAfter(now, it) }).joinToString(" · ")).ifBlank { "Yolda" },
                eta = if (routeOwner.manual) null else etaMin(), etaUnit = "dk · yolcuya",
                progress = if (routeOwner.manual) null else CoverPlan.rideProgress(now - (Tracker.activeJob()?.first ?: now), etaMin()),
                big = who.ifBlank { "Yolcu" },
                lines = listOfNotNull(
                    // v0.9.11: yolcuya giderken de işin tutarı görünsün
                    (tripFare ?: offerVerdict?.offer?.passengerTl)?.let { "Tutar: ₺${it.roundToInt()}" },
                    pickupShort.ifBlank { null }?.let { "Alış: $it" },
                    dropShort.ifBlank { null }?.let { "Varış: $it" },
                ),
                cardButtons = listOf(Cover.Btn("İşi iptal et", Ico.Kind.CLOSE, Cover.GRAY) { openCancelPicker() }),
                cancelable = true,
                live = liveLine(now), liveRetry = liveRetryBtn(),
                stats = rideStats(now, false),
                legs = rideLegs(false),
                chat = chat,
                note = flowNote.ifBlank {
                    when {
                        // 17.12 inceleme kaydı: açık bırakılan alış navigasyonunda kimin ne yapacağı yazılır
                        job.awaitNav?.warned == true -> "Rota uyuşmuyor · yaklaşma ve Adresteyim sende"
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
                // v0.9.85 sıra: Tarif, Mesaj (+ perdenin Gizle ve Diğer'i). Ara mesaj panelinin başlığına taşındı, "Diğer"de de durur.
                shortcuts = listOf(
                    Cover.Btn("Yol tarifi", Ico.Kind.NAV, step = CoverLive.Step.MAP) { askRoute() },
                    msgBtn(),
                    Cover.Btn(if (arrived) "Kod" else "Adresteyim", Ico.Kind.KEYPAD, Cover.GREEN,
                        // Adresteyim bitince düğme "Kod" olur; adımı taşımaya devam eder ki "Bildirildi" onayı görünsün
                        step = CoverLive.Step.ARRIVE) { onCodeButton() },
                    Cover.Btn("Ara", Ico.Kind.PHONE, tucked = true, step = CoverLive.Step.CALL) { startCallNow() },
                    mapsBtn.copy(tucked = true), qrBtn(tucked = true),
                ),
                today = today, extra = extra,
            )
            Tracker.Phase.DROPOFF -> Cover.State(
                caption = if (job.stop > 0) "Yolcu araçta · ${job.stop}. durağa" else "Yolcu araçta",
                headNote = listOfNotNull(distanceText(), etaMin()?.let { "varış " + clockAfter(now, it) }).joinToString(" · ").ifBlank { "Yolda" },
                eta = etaMin(), etaUnit = "dk kaldı",
                progress = if (pickedUpAt > 0L) CoverPlan.rideProgress(now - pickedUpAt, etaMin()) else null,
                big = who.ifBlank { "Yolculuk" },
                stats = rideStats(now, true),
                legs = rideLegs(true),
                live = liveLine(now), liveRetry = liveRetryBtn(),
                lines = listOfNotNull(dropShort.ifBlank { null }?.let { (if (job.stop > 0) "${job.stop}. durak: " else "Varış: ") + it },
                    tripFare?.let { "Tutar: ₺${it.roundToInt()}" }),
                pay = activeJobId()?.let { payLine(it, tripFare).first } ?: "",
                payColor = activeJobId()?.let { payLine(it, tripFare).second } ?: Cover.FG,
                cardButtons = activeJobId()?.let { cashButtons(it, tripFare) } ?: emptyList(),
                note = flowNote.ifBlank { if (routeOwner.manual) "Rota sende" else "" },
                chat = chat,
                shortcuts = listOf(
                    Cover.Btn("Yol tarifi", Ico.Kind.NAV, step = CoverLive.Step.MAP) { askRoute() },
                    // Çok durakta Bitir yoktur: sıradaki durağa varışı sürücü buradan onaylar
                    if (job.stop > 0) Cover.Btn("${job.stop}. durak", Ico.Kind.CHECK, Cover.GREEN) { startStopArrive() }
                    else Cover.Btn("Bitir", Ico.Kind.CHECK, Cover.GREEN) { startFinish() },
                    // Yolcu araçtayken Mesaj yalnız okunmamış varsa sıraya çıkar (taslak 3: sessiz görünüm); yoksa "Diğer"de
                    msgBtn(tucked = panelChat.unread() == 0),
                    Cover.Btn("Ara", Ico.Kind.PHONE, tucked = true, step = CoverLive.Step.CALL) { startCallNow() },
                    mapsBtn.copy(tucked = true), qrBtn(tucked = true),
                ),
                today = today, extra = extra,
            )
            Tracker.Phase.NONE -> subJobState(now, today, extra, flowNote, statusBtn, mapsBtn) ?: Cover.State(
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
                // v0.9.85: beklerken kısayol sırasında QR (yolcu okutur, WhatsApp'tan yazar)
                shortcuts = listOf(statusBtn, qrBtn(), mapsBtn),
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
        if (!enqueue(JobQueue.Kind.ROUTE, "perde", front = true, byDriver = true)) {
            cover?.feedback("Yol tarifi zaten alınıyor", Cover.FB_OK, 3000)
            // 18.12 kaydı: basış rota sıradayken yutuluyordu; perdeye bakmayan sürücü de duysun (durum satırı notu enqueue'da)
            speaker?.say("Yol tarifi zaten alınıyor.")
        }
    }

    /** Araç ekranının günlük satırı: "₺1.234 net · 5 iş · 68,4 km · 3 sa 40 dk". */
    private fun carToday(now: Long): String {
        val line = todayLine(now)
        val d = cover?.totals ?: return line
        return listOf("${Earnings.money(d.net)} net", "${d.jobsDone} iş",
            Earnings.km(d.fuelKm.takeIf { it > 0 } ?: d.gpsKm), Earnings.hm(d.onlineMin)).joinToString(" · ")
    }

    /**
     * 18.12 kaydı (v0.9.79 taraması): bu satır 30 sn'lik önbellekten geliyordu ve her yenilemede beş dosyayı üç kez
     * okuyordu; iş bitince / para gelince / gider yazılınca perde ve baloncuk eski rakamda kalıyordu. Artık [Finance]
     * görüntüsünden beslenir: dosya okumaz, yazımda kendiliğinden yenilenir ([financeChanged]).
     */
    private fun todayLine(now: Long): String {
        val f = Finance.snapshot(this) ?: return todayCache
        if (f.at != todayAt) {
            todayAt = f.at
            val d = f.today
            cover?.totals = d
            cover?.day = f.day
            cover?.week = f.week
            cover?.target = f.target
            cover?.weekDays = f.weekDays
            // v0.9.85: net ve brüt her modda (Gizli dahil) baloncukta; kaynak günün özeti ([Finance.Day])
            bubble?.setDay(f.day.net, f.day.gross, f.day.progress)
            todayCache = "Bugün ${Earnings.money(d.net)} net · ${d.jobsDone} iş"
        }
        return todayCache
    }

    /** Kazanç görüntüsü yenilendi: perde ve baloncuk beklemeden yeni rakamı alır. */
    private val financeChanged: () -> Unit = { try { todayLine(System.currentTimeMillis()); scheduleCover() } catch (_: Throwable) {} }

    private fun userAccept() {
        lastUserTouchAt = System.currentTimeMillis()
        cancelAccept()
        dropReject("KABUL ET'e bastın")
        Recorder.log(this, "ASISTAN", "Perdeden KABUL")
        doAccept(null)
        scheduleCover()
    }

    private fun userSkip() {
        lastUserTouchAt = System.currentTimeMillis()
        cancelAccept()
        // 17.12 kaydı: REDDET eskisi gibi Martı'da hiçbir şeye basmaz; bekleyen otomatik ret de düşer (karar sürücünün)
        dropReject("REDDET'e bastın (Martı'da bir şeye basılmadı)")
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
        if (pendingReject != null) {
            // 17.12 kaydı: otomatik ret de baloncuk dokunuşuyla vazgeçirilir (kabuldeki aynı kural: [AutoAccept.tapCancels])
            if (!AutoAccept.tapCancels(tapDownAt, rejectSetAt, bubble?.cardOpenedAt ?: 0L)) {
                Recorder.log(this, "ASISTAN", "Baloncuk dokunuşu yok sayıldı: teklif/kart görünmeden ya da hemen ardından başladı, otomatik ret sürüyor")
                return
            }
            dropReject("baloncuğa dokundun")
            lastUserTouchAt = System.currentTimeMillis()
            offerNoReject = "vazgeçtin, karar senin"
            speaker?.say("Ret iptal.")
            scheduleCover()
            return
        }
        if (pendingAccept != null) {
            // 16.12 kaydı: teklif/kart gelmeden başlamış ya da kart açılır açılmaz değen parmak kabulü iptal etti
            // (00:44:11). Böyle dokunuş yok sayılır; sürücünün kart göründükten sonraki bilinçli dokunuşu iptal eder.
            if (!AutoAccept.tapCancels(tapDownAt, acceptSetAt, bubble?.cardOpenedAt ?: 0L)) {
                Recorder.log(this, "ASISTAN", "Baloncuk dokunuşu yok sayıldı: teklif/kart görünmeden ya da hemen ardından başladı " +
                    "(kabul kurulmasından ${tapDownAt - acceptSetAt} ms sonra), otomatik kabul sürüyor")
                return
            }
            cancelAccept()
            acceptDroppedSeq = offerSeq   // 17.12 kaydı: bu teklif kalkınca "kabul edilemedi" denmez (sürücü vazgeçti)
            lastUserTouchAt = System.currentTimeMillis()
            speaker?.say("Kabul iptal.")
            Recorder.log(this, "ASISTAN", "Otomatik kabul baloncuktan iptal edildi")
            showIdle()
            scheduleCover()
            return
        }
        // v0.9.87 durak modu: baloncuk Martı'yı değil uygulamayı açar (Durak sekmesi)
        if (prefs.durakMode) {
            Recorder.log(this, "DURAK", "Baloncuk: uygulama açılıyor")
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_DURAK)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            h.postDelayed({ refreshCover() }, 400)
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
            surfacedAt = martiByUserAt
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
    /** Yapıldı ama sonucu görülemeyen adımlar ([CleanVerdict.overall]: varsa sonuç "kısmen temiz"). */
    private val cleanUnverified = ArrayList<String>()

    private fun cleanLog(s: String) = Recorder.log(this, "TEMİZLİK", s)

    private fun vibrate(ms: Long) {
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
            v.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    /** Temizlik için gerçek görüşme ([CallSense]); takılı İLETİŞİM modu temizliği hafife düşürmez (16.12 20:27 kaydı). */
    private fun cleanInCall(): Boolean = try {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val usages = try { am.activePlaybackConfigurations.map { it.audioAttributes.usage } } catch (_: Exception) { emptyList() }
        val real = CallSense.realCall(am.mode, usages, callOn, isCallScreen(topPackage()))
        if (!real && inCall()) Recorder.log(this, "TEMİZLİK", "Ses modu '${CallSense.describe(am.mode)}' ama görüşme yok: tam temizlik serbest")
        real
    } catch (_: Exception) { inCall() }

    private fun cleanPlanNow(): CleanPlan.Plan {
        val now = System.currentTimeMillis()
        // Teklif ekranda sayılır: kart açık ya da teklif son 1 dk'da görüldü ve geçilmedi (bayat işaret temizliği kilitlemesin)
        // Kabul'e az önce basıldıysa iş henüz tanınmamış olabilir: teklif sayılır, Martı'ya dokunulmaz
        val offerNow = bubble?.isExpanded == true ||
            (offerVisible && skippedKey != lastOfferKey && now - lastOfferAt < 60_000) ||
            (acceptTapAt > 0L && now - acceptTapAt < 20_000)
        return CleanPlan.plan(
            phase = phase, pendingAccept = pendingAccept != null || pendingReject != null, offerVisible = offerNow,
            inCall = cleanInCall(), mapsNavRecent = lastMapsNavAt > 0L && now - lastMapsNavAt < 10 * 60_000,
            hasNotifAccess = CleanNotifListener.ready(this),
            durak = prefs.durakMode,   // v0.9.87 durak modu: Martı'da Meşgul adımı yok
        )
    }

    /** Baloncuğa ya da perdedeki saate üç kez dokunuldu. */
    private fun onTripleTap(from: String) {
        if (!prefs.quickClean) return
        if (cleaning || cleanStrip?.shown == true) return
        val plan = cleanPlanNow()
        cleanLog("${if (from.startsWith("acil")) "Acil" else "Üç dokunuş"} ($from) · tam temizlik · ${plan.why}" +
            if (plan.skipped.isNotEmpty()) " · atlanacak: ${plan.skipped.joinToString("; ")}" else "")
        // 17.12 sürücü isteği: hafif mod yok; iş / görüşme / teklif sürse de her şey kapanır (yanlış basışa karşı şerit kalır)
        armFullClean()
    }

    /** Co-Pilot uygulaması açıldı ([MainActivity.onResume]): hafif temizlikten sonra perde / baloncuk geri gelir. */
    /**
     * v0.9.53 Co-Pilot ana sayfasındaki "Perdeyi aç": baloncuğa dokunmakla aynı yol (Martı öne, perde iner). Otomatik kabul
     * sürüyorsa ona dokunulmaz (baloncuk dokunuşu gibi iptal etmez), yalnız perde yenilenir.
     */
    fun openCoverFromApp() {
        h.post {
            if (pendingAccept != null || pendingReject != null) { scheduleCover(); return@post }
            onBubbleTap()
        }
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
        CoverNotices.clear()   // perdedeki bildirim kartları da kalkar (erişim olmasa da)
        if (n == null) { cleanLog("Bildirimler silinemedi: bildirim dinleyicisi bağlı değil"); cleanNotes += "bildirimler silinemedi" }
        else cleanLog("Silinebilir bildirimler silindi ($n adet; süren / kalıcı bildirimler silinemez)")
    }

    /**
     * v0.9.45: bildirim paneli açılır, "Tümünü temizle"ye basılır ([ShadeClear]). [g]: tam temizliğin kuşağı. Bulunamazsa panel kapatılır, geçilir. Süren bildirimler silinemez.
     * 16.12 kaydı ("bildirimler temizlenmiyor"): tam temizlikte erişim olsa da çalışır (önce cancelAll). Basıştan
     * [CleanPlan.SHADE_VERIFY_MS] sonra panel yeniden okunur; "Tümünü temizle" hâlâ görünüyorsa (silinebilir bildirim kaldı)
     * bir kez daha basılır. performAction olmazsa düğmenin yerine dokunulur. Panel kapanmazsa Geri.
     */
    private fun clearShade(g: Int?, next: () -> Unit) {
        val t0 = System.currentTimeMillis()
        ourClickAt = t0
        if (!performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)) {
            cleanLog("Bildirim paneli açılamadı, geçildi")
            cleanNotes += "bildirim paneli açılamadı"
            next(); return
        }
        cleanLog("Bildirim paneli açıldı (${if (CleanNotifListener.ready(this)) "bildirim erişimi var: silinebilirler önce silindi" else "bildirim erişimi yok"})")
        var clickedAt = 0L
        var presses = 0
        var rechecked = false
        var finished = false
        fun finish() {
            if (finished) return
            finished = true
            next()
        }
        // 17.12 23:41 kaydı: panel kapatılır kapatılmaz (10 ms) son uygulamalar istendi, ekran açılmadı / okunamadı.
        // Panel kapanana kadar kısa beklenir.
        fun finishAfterClose() { h.postDelayed({ finish() }, RecentsRetry.AFTER_SHADE_MS) }
        fun poll() {
            if (finished) return
            if (g != null && (g != cleanGen || !cleaning)) return
            val now = System.currentTimeMillis()
            if (clickedAt > 0L) {
                if (now - clickedAt < CleanPlan.SHADE_VERIFY_MS) { h.postDelayed({ poll() }, 150); return }
                // Yeniden oku: düğme hâlâ varsa silinebilir bildirim kalmıştır. 16.12 kaydı (20:58:17, 21:02:40): panel
                // kapanırken düğme pasif / boyutsuz bulunup "kaldı, basılamadı" yanlış uyarısı yazılıyordu ([ShadeVerify]).
                val again = findShadeClear()
                when (ShadeVerify.decide(again != null, again != null && shadeButtonLive(again.first), rechecked, presses)) {
                    ShadeVerify.Next.RECHECK -> {
                        rechecked = true
                        h.postDelayed({ poll() }, ShadeVerify.RECHECK_MS)
                        return
                    }
                    ShadeVerify.Next.PRESS_AGAIN -> {
                        val a = again!!
                        val how = pressForClean(a.first)
                        presses++
                        cleanLog("Bildirim paneli: silinebilir bildirim kaldı ('${a.second}' hâlâ görünüyor), bir kez daha ${if (how != null) "basıldı ($how)" else "basılamadı"}")
                        if (how != null) { clickedAt = now; rechecked = false; h.postDelayed({ poll() }, 150); return }
                    }
                    ShadeVerify.Next.LEFT -> {
                        cleanLog("Bildirim paneli: iki basıştan sonra '${again!!.second}' hâlâ görünüyor (silinebilir bildirim kaldı)")
                        cleanNotes += "bildirim paneli tam temizlenmedi"
                    }
                    ShadeVerify.Next.CLEAN -> cleanLog("Bildirim paneli: silinebilir bildirim kalmadı (doğrulandı" +
                        (if (again != null) "; düğme pasif / görünmez" else "") + ")")
                }
                closeShadeForClean(); finishAfterClose()
                return
            }
            val hit = findShadeClear()
            if (hit != null) {
                val how = pressForClean(hit.first)
                cleanLog("Bildirim paneli: '${hit.second}' bulundu, ${if (how != null) "basıldı ($how; süren bildirimler kalır)" else "basılamadı"}")
                if (how != null) { presses++; clickedAt = now; h.postDelayed({ poll() }, 150); return }
            }
            if (now - t0 > ShadeClear.WAIT_MS + 300) {
                cleanLog("Bildirim paneli: ${ShadeClear.TEXTS.joinToString(" / ") { "'$it'" }} bulunamadı (silinebilir bildirim olmayabilir) · panel kapatıldı")
                closeShadeForClean()
                finishAfterClose(); return
            }
            h.postDelayed({ poll() }, 150)
        }
        h.postDelayed({ poll() }, 400)
    }

    /** Bildirim panelini kapatır: önce "paneli kapat" (Android 12+), olmazsa Geri. */
    private fun closeShadeForClean() {
        val ok = Build.VERSION.SDK_INT >= 31 && performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        if (!ok) pressBack()
    }

    /**
     * Temizlik adımlarının basışı: önce performAction (ACTION_CLICK), olmazsa düğmenin ekrandaki yerine dokunuş
     * (dispatchGesture). Pasif (devre dışı) düğmeye basılmaz. Nasıl basıldığını döner; basılamadıysa null.
     */
    private fun pressForClean(n: AccessibilityNodeInfo): String? {
        if (!nodeEnabled(n)) return null
        if (clickNode(n)) return "performAction"
        val r = Rect()
        try { n.getBoundsInScreen(r) } catch (_: Exception) { return null }
        if (r.isEmpty || r.width() <= 0 || r.height() <= 0) return null
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val gd = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        ourClickAt = System.currentTimeMillis()
        return if (try { dispatchGesture(gd, null, null) } catch (_: Exception) { false }) "dokunuş" else null
    }

    /** Bildirim panelindeki düğme basılabilir mi: etkin ve ekranda boyutu var (panel kapanırken ikisi de bozulur). */
    private fun shadeButtonLive(n: AccessibilityNodeInfo): Boolean {
        if (!nodeEnabled(n)) return false
        val r = Rect()
        try { n.getBoundsInScreen(r) } catch (_: Exception) { return false }
        return !r.isEmpty && r.width() > 0 && r.height() > 0
    }

    /** Düğüm ya da basılabilir atası etkin mi (pasif "Durmaya zorla" = uygulama zaten durmuş). */
    private fun nodeEnabled(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        var d = 0
        while (cur != null && !cur.isClickable && d < 6) { cur = cur.parent; d++ }
        return (cur ?: n).isEnabled && n.isEnabled
    }

    /** Verilen paketlerin pencerelerindeki düğümler (metin, açıklama, kimlik, sınıf) ve düğümün kendisi. */
    private fun cleanNodes(pkgOk: (CharSequence?) -> Boolean, max: Int = 800): List<Pair<AccessibilityNodeInfo, RecentsRead.Node>> {
        val roots = try { windows.mapNotNull { it.root }.filter { pkgOk(it.packageName) } } catch (_: Exception) { emptyList() }
        val out = ArrayList<Pair<AccessibilityNodeInfo, RecentsRead.Node>>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 30 || out.size > max) return
            val t = n.text?.toString()
            val c = n.contentDescription?.toString()
            val id = n.viewIdResourceName
            val cls = n.className?.toString()
            if (!t.isNullOrBlank() || !c.isNullOrBlank() || id != null || cls?.endsWith("TaskView") == true) out += n to RecentsRead.Node(t, c, id, cls)
            for (k in 0 until n.childCount) walk(n.getChild(k), d + 1)
        }
        roots.forEach { walk(it, 0) }
        return out
    }

    /** Bildirim panelindeki "Tümünü temizle" düğmesi (yalnız sistem arayüzü pencerelerinde aranır). */
    private fun findShadeClear(): Pair<AccessibilityNodeInfo, String>? {
        val roots = try { windows.mapNotNull { it.root }.filter { it.packageName?.toString() == "com.android.systemui" } } catch (_: Exception) { emptyList() }
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val keys = ArrayList<Pair<String?, String?>>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 30 || nodes.size > 800) return
            val id = n.viewIdResourceName
            val t = n.text?.toString()
            val c = n.contentDescription?.toString()
            if (!t.isNullOrBlank() || id != null) { nodes += n; keys += (t to id) }
            if (!c.isNullOrBlank() && c != t) { nodes += n; keys += (c to null) }
            for (k in 0 until n.childCount) walk(n.getChild(k), d + 1)
        }
        roots.forEach { walk(it, 0) }
        val i = ShadeClear.pick(keys)
        if (i < 0) return null
        return nodes[i] to (keys[i].first ?: keys[i].second ?: "?")
    }

    /** Bildirim erişimi kapalı: temizlikten sonra ekranda kısa yazı (uykuda konuşulmaz), kayda bir satır. */
    private var notifWarnAt = 0L
    private fun noNotifAccessWarn() {
        if (CleanNotifListener.ready(this)) return
        val now = System.currentTimeMillis()
        if (now - notifWarnAt < 10 * 60_000) return
        notifWarnAt = now
        cleanLog("Uyarı: bildirim erişimi kapalı · Co-Pilot > Ayarlar > Kurulum > Bildirim erişimi")
        try {
            android.widget.Toast.makeText(this, "Bildirim erişimi kapalı: Co-Pilot > Ayarlar > Kurulum'dan aç", android.widget.Toast.LENGTH_LONG).show()
        } catch (_: Exception) {}
    }

    /** Tam temizlikten önce 1,5 sn vazgeçme şeridi (zorunlu: yanlış tetik vardiyayı kapatır, Martı'yı Meşgul yapar). */
    private fun armFullClean(what: String = "Tam temizlik") {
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
            cleanLog("$what yapılmadı: vazgeçme şeridi gösterilemedi")
            return
        }
        cleanLog("Vazgeçme şeridi gösterildi (${CleanPlan.COUNTDOWN_MS / 1000.0} sn)")
        h.postDelayed({
            if (g != cleanGen) return@postDelayed
            strip.hide()
            // Bu 1,5 sn'de durum değişmiş olabilir (teklif geldi, iş başladı): adımlar yeniden kurulur, yine her şey kapanır
            runFullClean(cleanPlanNow())
        }, CleanPlan.COUNTDOWN_MS)
    }

    private fun runFullClean(plan: CleanPlan.Plan) {
        val g = ++cleanGen
        cleanT0 = System.currentTimeMillis()
        cleaning = true
        cleanNotes.clear()
        cleanUnverified.clear()
        cleanVerdict = null
        cleanBusySeen = false
        cleanRecentsOkAt = 0L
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
                    DurakNotify.cancelAll(this)   // v0.9.87 durak modu: kendi durak işi bildirimimiz de silinir
                    cleanLog("Asistanın araç kartları ve sürüm bildirimi silindi")
                    next()
                }
                CleanPlan.Step.CANCEL_ALL_NOTIFS -> { cancelNotifsForClean(); next() }
                CleanPlan.Step.CLEAR_SHADE -> clearShade(g, next)
                CleanPlan.Step.FORCE_STOP -> cleanForceStop(g, next)
                CleanPlan.Step.RECENTS_CLOSE_ALL -> cleanCloseAll(g, next)
                CleanPlan.Step.FINAL_CHECK -> cleanFinalCheck(g, next)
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
        // 17.12 sürücü isteği: teklif / otomatik kabul sürerken de temizlik yapılır; sayan kabul / ret iptal edilir
        if (pendingAccept != null || pendingReject != null) { cancelAccept(); cancelReject(); cleanLog("Bekleyen otomatik kabul / ret iptal edildi") }
        queue.clear()
        backToMapsPending = false
        h.removeCallbacks(backToMapsTimeout)
        h.removeCallbacks(idleReset)
        availableRetryUntil = 0L
        peekUntil = 0L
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
    /** Bu temizlikte Meşgul adımı Martı'yı ekranda Meşgul gördü mü (durmaya zorlamanın tek koşulu). */
    private var cleanBusySeen = false

    /** Bu temizlikte son uygulamaların "temiz" doğrulandığı an (son kontrol tekrar açmasın, [FinalRecents]). */
    private var cleanRecentsOkAt = 0L

    private fun cleanSetBusy(g: Int, next: () -> Unit) {
        val t0 = System.currentTimeMillis()
        var clicks = 0
        var lastClickAt = 0L
        var busySince = 0L
        var found = false
        // 16.12 incelemesi: Martı kapalıyken (durum bilinmiyor) adım Martı'yı soğuk açıp 5 sn'de düşüyordu; Martı önde
        // değilken yalnız Müsait ya da yakın zamanda görüldüyse öne alınır ([CleanBusy])
        when (CleanBusy.start(martiTop(), available, lastMartiAt, t0, serviceStartedAt, availableRestored)) {
            CleanBusy.Start.READ -> {}
            CleanBusy.Start.BRING -> { cleanLaunch = true; try { bringMarti() } finally { cleanLaunch = false } }
            CleanBusy.Start.SKIP_BUSY -> {
                cleanBusySeen = true   // durum bu oturumda Martı'nın kendi bildiriminden / ekrandan Meşgul (eski davranış: durmaya zorlanır)
                cleanLog("Meşgul adımı: Martı önde değil, durum zaten Meşgul · Martı açılmadı")
                next(); return
            }
            CleanBusy.Start.SKIP_CLOSED -> {
                cleanLog("Meşgul adımı: Martı önde değil, durum bilinmiyor, yakın zamanda görülmedi (kapalı görünüyor) · " +
                    "Martı açılmadı, durmaya zorlanmaz")
                next(); return
            }
        }
        cleanPoll(g, 200, next) {
            val now = System.currentTimeMillis()
            val t = if (martiTop()) mt() else emptyList()
            // 16.12 incelemesi: selfie / araç fotoğrafı ekranında Martı sürücüyü zaten Meşgul'de tutar; ana ekran beklenmez,
            // hiçbir şeye basılmaz (çekim sürücünün)
            if (t.isNotEmpty() && (isSelfieish(t) || MartiScreen.isCarPhotoRequest(t))) {
                cleanBusySeen = true
                available = false
                statusSetAt = now
                cleanLog("Martı selfie / fotoğraf ekranında: Martı sürücüyü Meşgul'de tutuyor, basılmadı (${now - t0} ms)")
                return@cleanPoll true
            }
            val home = MartiScreen.isHome(t)
            val st = MartiScreen.statusOf(t)
            if (home && st == false) {
                if (busySince == 0L) busySince = now
                // Basıştan sonra 400 ms, basış yokken 600 ms kesintisiz Meşgul görünmeli (ekran geç dolabilir)
                if (now - busySince >= (if (clicks > 0) 400 else 600)) {
                    cleanBusySeen = true   // 16.12 kaydı: Martı yalnız ekranda Meşgul görüldüyse durmaya zorlanır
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

    /**
     * Son uygulamalar → "Tümünü kapat", doğrulamalı. 16.12 12:25 kaydı: düğme 0,7 sn'de bulundu / basıldı, 0,46 sn sonra
     * HOME yapıldı, basışın işe yarayıp yaramadığına bakılmadı; sürücü "arka planda kalıyor" dedi. Artık: ekran oturana
     * kadar beklenir ([Settle]), basılır (performAction, olmazsa dokunuş), [CleanPlan.CLOSE_ALL_VERIFY_MS] sonra ekrana
     * yeniden bakılır; kart kaldıysa en çok [CleanPlan.CLOSE_ALL_RETRIES] kez daha basılır. Kalanlar adıyla yazılır.
     */
    private fun cleanCloseAll(g: Int, next: () -> Unit) {
        recentsRun(g, 1 + CleanPlan.CLOSE_ALL_RETRIES, "Son uygulamalar") { r ->
            if (r != null && !r.clean) cleanNotes += "son uygulamalarda ${RecentsRead.describe(r)}"
            if (r != null && r.clean) cleanRecentsOkAt = System.currentTimeMillis()
            next()
        }
    }

    /**
     * Son uygulamaları açar, ekranın oturmasını bekler, kart kaldıkça "Tümünü kapat"a en çok [maxPresses] kez basar.
     * [onDone]: son okunuş (açılamadıysa null). Tam temizlik kesilirse çağrılmaz.
     */
    private fun recentsRun(g: Int, maxPresses: Int, tag: String, maxOpens: Int = RecentsRetry.MAX_OPENS, onDone: (RecentsRead.Result?) -> Unit) {
        val t0 = System.currentTimeMillis()
        ourClickAt = t0
        if (!performGlobalAction(GLOBAL_ACTION_RECENTS)) {
            cleanLog("$tag: son uygulamalar açılamadı, geçildi")
            if (tag == "Son uygulamalar") cleanNotes += "son uygulamalar açılamadı"
            onDone(null)
            return
        }
        cleanLog("Son uygulamalar açıldı" + if (tag != "Son uygulamalar") " ($tag)" else "")
        var settle = Settle(t0)
        var settledAt = 0L
        var presses = 0
        var pressAt = 0L
        var opens = 1
        var reopenAt = 0L
        var res: RecentsRead.Result? = null
        h.postDelayed({
            cleanPoll(g, 150, { onDone(res) }) {
                val now = System.currentTimeMillis()
                if (reopenAt > 0L) {
                    // Yeniden açma: önce ana ekran (son uygulamalar tuşu aç-kapa çalışır), sonra yeniden son uygulamalar
                    if (now < reopenAt) return@cleanPoll false
                    reopenAt = 0L
                    ourClickAt = now
                    if (!performGlobalAction(GLOBAL_ACTION_RECENTS)) {
                        cleanLog("$tag: son uygulamalar yeniden açılamadı, geçildi")
                        if (tag == "Son uygulamalar") cleanNotes += "son uygulamalar açılamadı"
                        res = null
                        return@cleanPoll true
                    }
                    opens++
                    cleanLog("$tag: son uygulamalar yeniden açıldı ($opens. açılış)")
                    settle = Settle(now)
                    settledAt = 0L
                    return@cleanPoll false
                }
                val nodes = cleanNodes({ isRecentsPackage(it) })
                if (settledAt == 0L) {
                    // Oturma imzası: son uygulamalar penceresindeki düğümler (pencere yoksa boş: oturmuş sayılmaz)
                    val sig = if (nodes.isEmpty()) "" else "${nodes.size}|" + nodes.joinToString("|") {
                        (it.second.text ?: "") + "/" + (it.second.desc ?: "") + "/" + (it.second.id ?: "")
                    }.hashCode()
                    if (!settle.feed(sig, now)) return@cleanPoll false
                    settledAt = now
                    cleanLog("$tag: ${settle.reason}")
                }
                if (pressAt > 0L && now - pressAt < CleanPlan.CLOSE_ALL_VERIFY_MS) return@cleanPoll false
                val r = RecentsRead.read(nodes.map { it.second })
                res = r
                if (r.clean) {
                    when {
                        pressAt > 0L -> {
                            cleanLog("$tag: 'Tümünü kapat' doğrulandı: ${if (r.empty) "'son kullanılan uygulama yok'" else "kart kalmadı"} " +
                                "(${now - t0} ms, $presses basış)")
                            return@cleanPoll true
                        }
                        r.empty -> { cleanLog("$tag: liste boş (son kullanılan uygulama yok)"); return@cleanPoll true }
                        // Ne düğme ne kart: liste geç dolabilir, biraz daha beklenir
                        now - settledAt > CleanPlan.CLOSE_ALL_MS -> {
                            // 17.12 23:41 kaydı: ne düğme ne kart ne "boş" yazısı görüldü, yine de "temiz" sayıldı ve
                            // "tamamen temiz" yazıldı; uygulamalar açık kaldı. Bu OKUNAMADI demektir: ana ekrana dönülüp
                            // son uygulamalar bir kez daha açılır; yine olmazsa "okunamadı" diye bildirilir (temiz denmez).
                            val pkgs = try { windows.mapNotNull { it.root?.packageName?.toString() }.distinct().joinToString(", ") } catch (_: Exception) { "?" }
                            val seen = RecentsRetry.sample(nodes.map { it.second })
                            try { windows.mapNotNull { it.root }.firstOrNull { isRecentsPackage(it.packageName) && it.packageName?.toString() != "com.android.systemui" }
                                ?.let { Recorder.tree(this, it, it.packageName.toString(), "son_uygulamalar_okunamadi") } } catch (_: Exception) {}
                            val retry = RecentsRetry.reopen(opens, maxOpens, now - cleanT0)
                            cleanLog("$tag: ${CloseAll.TEXTS.joinToString(" / ") { "'$it'" }} düğmesi, kart ya da 'boş' yazısı görülmedi " +
                                "(${CleanPlan.CLOSE_ALL_MS / 1000.0} sn) · pencereler: $pkgs · ekranda: $seen · " +
                                if (retry) "ana ekrana dönülüp yeniden açılacak" else "okunamadı, geçildi")
                            if (retry) {
                                ourClickAt = now
                                performGlobalAction(GLOBAL_ACTION_HOME)
                                reopenAt = now + RecentsRetry.HOME_MS
                                return@cleanPoll false
                            }
                            if (tag == "Son uygulamalar") cleanNotes += "son uygulamalar okunamadı ('Tümünü kapat' bulunamadı)"
                            res = null
                            return@cleanPoll true
                        }
                        else -> return@cleanPoll false
                    }
                }
                if (presses >= maxPresses) {
                    cleanLog("$tag: ${RecentsRead.describe(r)} · $presses basıştan sonra")
                    return@cleanPoll true
                }
                val hit = findCloseAll()
                if (hit != null) {
                    val how = pressForClean(hit.first)
                    presses++
                    pressAt = now
                    cleanLog("$tag: 'Tümünü kapat' bulundu (${hit.second}), ${if (how != null) "basıldı ($how)" else "basılamadı"}" +
                        (if (presses > 1) " · ${presses}. deneme, önceki basıştan sonra ${RecentsRead.describe(r)}" else "") + " (${now - t0} ms)")
                    return@cleanPoll false
                }
                if (now - settledAt > CleanPlan.CLOSE_ALL_MS) {
                    cleanLog("$tag: ${RecentsRead.describe(r)} · 'Tümünü kapat' bulunamadı")
                    return@cleanPoll true
                }
                false
            }
        }, 200)
    }

    /**
     * 16.12 kaydı: iş yokken Martı, Haritalar ve YouTube Music Ayarlar > Uygulama bilgisi > "Durmaya zorla" ile durur
     * ([ForceStop]). Yalnız yüklü olanlar; düğme kapalıysa (zaten durmuş) atlanır. Uygulama başına en çok
     * [ForceStop.PER_APP_MS]; [ForceStop.BUDGET_MS] aşıldıysa kalanlar atlanır. Ayarlar ekranı sonra "Tümünü kapat" ile
     * kapanır. Tam temizlik sürerken ekran olayları işlenmez: perde, uyku ve kayıt Ayarlar'ı engellemez.
     * Martı'nın durumu (Müsait / Meşgul) değiştirilmez; yalnız süreci durur.
     */
    private fun cleanForceStop(g: Int, next: () -> Unit) {
        // 17.12 sürücü isteği ("acile bastığımda her şeyi kapatacak"): koşul yok. Martı Meşgul doğrulanmasa da, iş sürse
        // de, araç bağlı olsa da üçü de durur. Meşgul doğrulanmadıysa kayda yazılır (sunucuda Müsait kalmış olabilir).
        val targets = ForceStop.targets(prefs.martiPackage)
        if (!cleanBusySeen) cleanLog("Durmaya zorla: Martı'da Meşgul doğrulanmadı, yine de durduruluyor (Martı'yı açınca durumu kontrol et)")
        val results = ArrayList<String>()
        fun step(i: Int) {
            if (g != cleanGen || !cleaning) return
            val t = targets.getOrNull(i) ?: run {
                cleanLog(ForceStopLog.done(results))   // 16.12 kaydı: boşsa "hedef yok (hepsi atlandı)"
                next(); return
            }
            val (pkg, name) = t
            fun done(r: ForceStop.Result, ms: Long) {
                results += "$name ${r.label}"
                cleanLog("Durmaya zorla: $name — ${r.label}" + if (ms >= 0) " ($ms ms)" else "")
                if (r == ForceStop.Result.NO_BUTTON || r == ForceStop.Result.NO_CONFIRM || r == ForceStop.Result.NOT_OPENED) {
                    cleanNotes += "$name durdurulamadı"
                }
                // 18.12 kaydı: "Durmaya zorla: Martı — doğrulanamadı" iken sonuç "tamamen temiz" yazıldı
                if (CleanVerdict.unverified(r)) cleanUnverified += "$name durdu mu doğrulanamadı"
                step(i + 1)
            }
            if (System.currentTimeMillis() - cleanT0 > ForceStop.BUDGET_MS) { done(ForceStop.Result.NO_TIME, -1); return }
            val label = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) { done(ForceStop.Result.NOT_INSTALLED, -1); return }
            try {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                cleanLog("Durmaya zorla: $name — uygulama bilgisi açılamadı: ${e.message}")
                done(ForceStop.Result.NOT_OPENED, -1); return
            }
            val t0 = System.currentTimeMillis()
            var stage = 0          // 0: ana düğme, 1: onay, 2: doğrulama
            var pressAt = 0L
            var disabledSince = 0L
            var result: ForceStop.Result? = null
            cleanPoll(g, 150, { done(result ?: ForceStop.Result.NO_BUTTON, System.currentTimeMillis() - t0) }) {
                val now = System.currentTimeMillis()
                val nodes = cleanNodes({ it?.toString()?.contains("settings", true) == true }, max = 500)
                val keys = nodes.map { (it.second.text ?: it.second.desc) to it.second.id }
                val main = ForceStop.pickButton(keys)
                when (stage) {
                    0 -> {
                        // Önceki uygulamanın sayfası hâlâ görünüyor olabilir: sayfada bu uygulamanın adı görünmeli
                        val ready = now - t0 >= 300 && (nodes.any { it.second.text?.trim() == label } || now - t0 > 1200)
                        if (ready && main >= 0) {
                            if (!nodeEnabled(nodes[main].first)) {
                                if (disabledSince == 0L) disabledSince = now
                                if (now - disabledSince >= 450) { result = ForceStop.Result.ALREADY; return@cleanPoll true }
                            } else {
                                disabledSince = 0L
                                val how = pressForClean(nodes[main].first)
                                if (how != null) {
                                    stage = 1; pressAt = now
                                    cleanLog("Durmaya zorla: $name — '${keys[main].first}' basıldı ($how)")
                                }
                            }
                        }
                    }
                    1 -> if (now - pressAt >= 250) {
                        val c = ForceStop.pickConfirm(keys, main)
                        if (c >= 0 && nodeEnabled(nodes[c].first)) {
                            val how = pressForClean(nodes[c].first)
                            if (how != null) {
                                stage = 2; pressAt = now
                                cleanLog("Durmaya zorla: $name — onay '${keys[c].first ?: keys[c].second}' basıldı ($how)")
                            }
                        } else if (main >= 0 && !nodeEnabled(nodes[main].first) && now - pressAt > 900) {
                            // Onay penceresi çıkmadan düğme kapandı (bazı sürümler onay sormaz)
                            result = ForceStop.Result.STOPPED; return@cleanPoll true
                        }
                    }
                    else -> if (now - pressAt >= 300) {
                        if (main >= 0 && !nodeEnabled(nodes[main].first)) { result = ForceStop.Result.STOPPED; return@cleanPoll true }
                        if (now - pressAt > 1000) { result = ForceStop.Result.STOPPED_UNVERIFIED; return@cleanPoll true }
                    }
                }
                if (now - t0 > ForceStop.PER_APP_MS) {
                    result = when (stage) {
                        0 -> if (nodes.isEmpty()) ForceStop.Result.NOT_OPENED else ForceStop.Result.NO_BUTTON
                        1 -> ForceStop.Result.NO_CONFIRM
                        else -> ForceStop.Result.STOPPED_UNVERIFIED
                    }
                    return@cleanPoll true
                }
                false
            }
        }
        step(0)
    }

    /** Son kontrolün sonucu ("Temizlik bitti" satırına eklenir); son kontrol yapılmadıysa null. */
    private var cleanVerdict: String? = null

    /**
     * 16.12 kaydı: HOME'dan önce son kontrol. Bildirim paneli açılıp kalan bildirimlerin uygulama adları, son uygulamalarda
     * kalan kartlar kayda yazılır; kalan varsa o adım bir kez daha (hedefli) yapılır. Süre azsa atlanır.
     */
    private fun cleanFinalCheck(g: Int, next: () -> Unit) {
        val el = System.currentTimeMillis() - cleanT0
        if (el > CleanPlan.FINAL_SKIP_AFTER_MS) {
            cleanLog("Son kontrol atlandı: süre az (${el / 100 / 10.0} sn geçti)")
            cleanVerdict = "son kontrol yapılamadı (süre)"
            next(); return
        }
        shadeCheck(g) { names, clearable ->
            // 16.12 kaydı (20:58:18.9 → 20:58:20.1): son uygulamalar az önce doğrulandıysa yeniden açılmaz
            val recentAt = cleanRecentsOkAt
            if (FinalRecents.skip(recentAt, System.currentTimeMillis())) {
                val v = CleanVerdict.line(names, clearable, RecentsRead.Result(empty = true, closeAll = false, cards = 0, names = emptyList()))
                cleanVerdict = v
                cleanLog("Son kontrol: bildirim paneli: ${if (names.isEmpty()) "bildirim yok" else names.joinToString(", ")}" +
                    (if (clearable) " (silinebilir var)" else "") + " · son uygulamalar: ${System.currentTimeMillis() - recentAt} ms önce doğrulandı, " +
                    "yeniden açılmadı · $v")
                next()
                return@shadeCheck
            }
            recentsRun(g, 1, "Son kontrol", maxOpens = 1) { r ->
                val v = CleanVerdict.line(names, clearable, r)
                cleanVerdict = v
                val cards = r?.let { if (it.clean) "0 kart" else "${maxOf(it.cards, it.names.size)} kart" + if (it.names.isNotEmpty()) " (${it.names.joinToString(", ")})" else "" } ?: "okunamadı"
                cleanLog("Son kontrol: bildirim paneli: ${if (names.isEmpty()) "bildirim yok" else names.joinToString(", ")}" +
                    (if (clearable) " (silinebilir var)" else "") + " · son uygulamalar: $cards · $v")
                next()
            }
        }
    }

    /** Son kontrolün bildirim paneli kısmı: okur, silinebilir kaldıysa bir kez basar, yeniden okur, paneli kapatır. */
    private fun shadeCheck(g: Int, done: (List<String>, Boolean) -> Unit) {
        val t0 = System.currentTimeMillis()
        ourClickAt = t0
        if (!performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)) {
            cleanLog("Son kontrol: bildirim paneli açılamadı")
            done(emptyList(), false); return
        }
        val me = try { applicationInfo.loadLabel(packageManager).toString() } catch (_: Exception) { "" }
        fun names(): List<String> = ShadeRead.appNames(
            cleanNodes({ it?.toString() == "com.android.systemui" }).map { (it.second.text) to it.second.id },
            setOf(me, "TAG Asistan", "Co-Pilot").filter { it.isNotBlank() }.toSet())
        var pressAt = 0L
        fun finish(n: List<String>, clearable: Boolean) {
            closeShadeForClean()
            h.postDelayed({ if (g == cleanGen && cleaning) done(n, clearable) }, 250)
        }
        cleanPoll(g, 150, {}) {
            val now = System.currentTimeMillis()
            if (now - t0 < 500) return@cleanPoll false
            if (pressAt > 0L) {
                if (now - pressAt < CleanPlan.SHADE_VERIFY_MS) return@cleanPoll false
                val left = findShadeClear()
                if (left != null) cleanLog("Son kontrol: '${left.second}' hâlâ görünüyor (silinebilir bildirim kaldı)")
                finish(names(), left != null)
                return@cleanPoll true
            }
            val hit = findShadeClear()
            if (hit != null) {
                // Hedefli tekrar: silinebilir bildirim kalmış
                val before = names()
                val how = pressForClean(hit.first)
                cleanLog("Son kontrol: silinebilir bildirim kalmış (${if (before.isEmpty()) "adı okunamadı" else before.joinToString(", ")}) · " +
                    "'${hit.second}' ${if (how != null) "yeniden basıldı ($how)" else "basılamadı"}")
                if (how != null) { pressAt = now; return@cleanPoll false }
                finish(before, true)
                return@cleanPoll true
            }
            // Düğme yok: panel dolsun diye kısa bekleme, sonra oku
            if (now - t0 >= 800) { finish(names(), false); return@cleanPoll true }
            false
        }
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
            onShiftEnded()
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
        // 16.12 kaydı: son kontrolün sonucu ("tamamen temiz" / "kalan: …") da yazılır
        cleanLog("Temizlik bitti: $sec sn" + CleanVerdict.overall(cleanVerdict, cleanNotes, cleanUnverified) +
            " · asistan uykuda (vardiya başlatılınca döner)")
        noNotifAccessWarn()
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
        Finance.removeListener(financeChanged)
        try { (getSystemService(CAMERA_SERVICE) as CameraManager).unregisterAvailabilityCallback(cameraWatch) } catch (_: Exception) {}
        Car.unwatch(this)
        Car.onChange = null
        CarPanel.onOpen = null
        CleanNotifListener.onMartiMessage = null
        CleanNotifListener.onBankMessage = null
        CleanNotifListener.onMartiRequest = null
        CleanNotifListener.onWhatsApp = null
        CoverNotices.onChange = null
        callGuard?.stop()
        bubble?.hide()
        cover?.hide()
        cleanStrip?.hide()
        voice?.cancel()
        speaker?.shutdown()
        RingWatch.release(this)
        ringRadar?.stop()
        ringRadar = null
        super.onDestroy()
    }

    companion object {
        const val MAPS = "com.google.android.apps.maps"
        /** v0.9.88 kâtibe "boşum": konum bu kadar tazeyse kullanılır; yoksa en çok bu kadar beklenir. */
        private const val DURAK_LOC_FRESH_MS = 2 * 60_000L
        private const val DURAK_LOC_WAIT_MS = 60_000L
        /** v0.9.88: WhatsApp'ta Gönder'in arandığı en uzun süre; gün başı gönderiminin kilidi. */
        private const val DURAK_SEND_WAIT_MS = 8_000L
        /** 18.12 kaydı: wa.me açıldıktan sonra ilk bakışa kadar beklenen süre (sohbet öne gelsin). */
        private const val DURAK_SEND_FIRST_MS = 600L
        private const val DURAK_FREE_LOCK_MS = 10 * 60_000L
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
        const val FLOW_STATUS = "durum"
        const val FLOW_CLEAN_MAPS = "haritalar temizliği"
        /** Martı açılamadı (gizli Martı: Güvenli Klasör ayrı profildir; devre dışı uygulama da açılmaz). */
        const val MARTI_MISSING = "Martı bulunamadı: Güvenli Klasör'de ya da devre dışı olabilir"
        @Volatile var instance: MartiAccessibilityService? = null
    }

    /** 18.12 kaydı ([UpdateGuard]): teklif ekranda ya da kabul / ret bekliyor; bu sırada güncelleme bildirilmez, kurulmaz. */
    fun offerOpenForUpdate(): Boolean = offerVisible || pendingAccept != null || pendingReject != null
}
