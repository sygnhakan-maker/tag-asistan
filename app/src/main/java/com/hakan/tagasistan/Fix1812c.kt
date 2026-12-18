package com.hakan.tagasistan

/**
 * 18.12 kayıtları (v0.9.84): kabulden navigasyona 17-26 sn geçti (7-11 sn'si Haritalar'ın kendisi, kalanı asistanın
 * beklemeleri); Martı arkadayken 42 sn hiç ekran okunamadı ve teklif kaçtı. Android'e bağlı değil; kurallar birim
 * testleriyle sınanır ([Fix1812cTest]).
 */

/**
 * Rota akışının bütün beklemeleri tek yerde. Eski değerler yanlarında yazılı; kısaltılan her süre "ekran oturdu mu"
 * beklemesidir, karar (mesafe / hedef doğrulaması, [RouteCheck]) değişmedi.
 */
object RouteTiming {
    /** Adım motorunun yoklama aralığı, yalnız rota akışı sürerken (öbür akışlar [FlowRunner.STEP_MS] = 400 ms). */
    const val STEP_MS = 180L
    /**
     * İlgili ekran olayı gelince adım hemen yoklanır; art arda olaylarda son yoklamanın bitişinden en az bu kadar ara
     * verilir (inceleme: 60 ms'ydi ve yoklamanın başından sayılıyordu; Haritalar çizerken yoklamalar art arda biniyordu).
     */
    const val POKE_MIN_MS = 150L
    /** "Yolculuk paneli" kesintisiz görünmeli (eski: 700 ms). Doğru yolcu denetimi ([sheetOk]) aynı. */
    const val SHEET_SETTLE_MS = 300L
    /** Navigasyon ekranı kesintisiz görünmeli (eski: 1500 ms). */
    const val NAV_SETTLE_MS = 600L
    /** Eski rota kapatılmadan basıldıysa yeni rota bu kadar aynı kalmalı (eski ekran yeni rota sanılmasın). */
    const val OVERWRITE_SETTLE_MS = 900L
    /** Haritalar öne gelmezse öne alınıp bakılır (eski: 6 sn). */
    const val PEEK_AFTER_MS = 3_000L
    /** Haritalar ana ekranda kalırsa Yol Tarifi'ne BİR kez yeniden basılır (eski: 12 sn). */
    const val REPRESS_AFTER_MS = 6_500L
    /** Yeniden basıştan sonra da ana ekrandaysa sürücüye bırakılır: bu bir vazgeçme kararı, kısaltılmadı. */
    const val GIVE_UP_AFTER_MS = 12_000L
    /** Yeniden basış / vazgeçme koşulu kesintisiz sürmeli. */
    const val HOME_HOLD_MS = 1_500L
    /** Eski rota kapatılacaksa: Haritalar önde ve yazısı okundu (eski: 500 ms) / yalnız önde (eski: 800 ms). */
    const val MAPS_TOP_MS = 300L
    const val MAPS_TOP_ONLY_MS = 500L
    /** Eski rota kapandı, Haritalar temiz (eski: 700 ms). */
    const val CLEAN_SETTLE_MS = 400L
    /** Ekran okuma kısıtı: paket başına ([ScanGate]). */
    const val SCAN_MS = 400L
}

/**
 * 18.12 kaydı (inceleme): sürücü perdedeki mesaj panelinden kendi yazdıysa otomatik mesajlar araya girmez. Sohbet
 * ekranına dokunuşla aynı kurallar: kabul mesajı bu işte hiç gitmez, yaklaşma / adres mesajı [QUIET_MS] boyunca gitmez,
 * yolcunun sorusuna hazırlanan cevap (soru sürücünün mesajından önceyse) gitmez. Sürücünün kendi mesajı etkilenmez.
 */
object DriverWrote {
    const val QUIET_MS = 3 * 60_000L

    /** [wroteAt]: panelden son gönderim (yoksa 0); [jobFlowAt]: bu işin akışının başladığı an. */
    fun allows(why: String, wroteAt: Long, jobFlowAt: Long, now: Long): Boolean = when {
        wroteAt <= 0L || wroteAt <= jobFlowAt -> true
        why == "kabul" -> false
        why == "yaklaşma" || why == "adres" -> now - wroteAt > QUIET_MS
        else -> true
    }

    /** Yolcu [askedAt] anında sordu, sürücü sonra kendi yazdı: hazırlanan otomatik cevap bayat. */
    fun replyStale(askedAt: Long, wroteAt: Long): Boolean = wroteAt > 0L && wroteAt > askedAt
}

/** Rota uyuşmazlığı yeniden deneme hakkından sayılır mı: kapatma turu atlanan ilk alıştaki sayılmaz (eski ekran olabilir). */
object RouteRetryCount {
    fun counts(skippedClose: Boolean, redo: Boolean): Boolean = redo || !skippedClose
}

/** Asistanın Geri tuşu: perde penceresi odaktayken ([coverFocused]) basılmaz (tuş perdeye gider, paneli kapatır). */
object BackKey {
    fun held(coverFocused: Boolean): Boolean = coverFocused
}

/** Rota akışı sürerken hangi ekran olayı adımı hemen yoklatır ([RouteTiming.POKE_MIN_MS]). */
object RoutePoke {
    fun wants(marti: Boolean, maps: Boolean, windowState: Boolean, content: Boolean): Boolean = when {
        marti -> windowState || content
        maps -> windowState
        else -> false
    }
}

/**
 * 18.12 kaydı: ekran okuma kısıtı bütün paketlerde ortaktı; Haritalar'ın sık olayları Martı'nın olayını düşürüyordu
 * (teklif / panel 400 ms geç okunuyordu). Kısıt paket başına tutulur.
 */
class ScanGate {
    private val last = HashMap<String, Long>()

    /** [pkg] şimdi okunsun mu. [force]: pencere değişti, kısıt uygulanmaz. Okunacaksa an kaydedilir. */
    fun allow(pkg: String, now: Long, minMs: Long, force: Boolean = false): Boolean {
        val prev = last[pkg]
        if (!force && prev != null && now - prev in 0 until minMs) return false
        last[pkg] = now
        return true
    }
}

/**
 * 18.12 kaydı: her işte Haritalar'a gidilip "eski rotayı kapat" turu atılıyordu (3-4 sn), çoğu kez kapatacak bir şey
 * yokken. Tur yalnız gerçekten açık bir navigasyon varken (ya da bilinemiyorken) atılır.
 *
 * Açık navigasyonun üstüne yeni rota yazdırılmaz (Haritalar eski navigasyonu sürdürebilir, eski ekran yeni rota
 * sanılabilir): o durumda eski davranış korunur, yalnız beklemeler kısadır.
 */
object OldRoute {
    /**
     * [dirty]: Haritalar'da rota ile ilgili bir şey açık kalmış olabilir. [navNotif]: Haritalar'ın süren navigasyon
     * bildirimi var mı (bildirim erişimi yoksa null = bilinmiyor). [navPip]: Haritalar küçük pencerede.
     * [navSeenAgoMs]: navigasyon ekranı en son ne kadar önce görüldü.
     */
    fun needClose(dirty: Boolean, adopt: Boolean, navNotif: Boolean?, navPip: Boolean, navSeenAgoMs: Long): Boolean = when {
        adopt || !dirty -> false
        navNotif == true || navPip -> true
        // Bildirim erişimi yok: navigasyonun sürüp sürmediği bilinemez, eskisi gibi kapatılır
        navNotif == null -> true
        // Bildirim yok ama navigasyon az önce ekrandaydı (bildirim henüz kalkmamış / gelmemiş olabilir)
        else -> navSeenAgoMs in 0 until NAV_FRESH_MS
    }

    const val NAV_FRESH_MS = 8_000L

    fun why(dirty: Boolean, adopt: Boolean, navNotif: Boolean?, navPip: Boolean, navSeenAgoMs: Long): String = when {
        adopt -> "benimsendi"
        !dirty -> "yok"
        navNotif == true -> "navigasyon sürüyor (bildirim), önce kapatılacak"
        navPip -> "navigasyon küçük pencerede, önce kapatılacak"
        navNotif == null -> "olabilir (bildirim erişimi yok), önce kapatılacak"
        navSeenAgoMs in 0 until NAV_FRESH_MS -> "navigasyon az önce ekrandaydı, önce kapatılacak"
        else -> "navigasyon sürmüyor, Haritalar turu atlanıyor"
    }
}

/**
 * 18.12 kaydı: varışta rota "sohbet oku"nun arkasında 11 sn bekledi. Sıranın başına giren rota, süren sohbet okumasını
 * yarıda keser (okuma silinmez, rotadan sonra yeniden yapılır). Mesaj gönderme, arama, Adresteyim kesilmez.
 */
object RouteFirst {
    fun preempt(newKind: JobQueue.Kind, front: Boolean, running: JobQueue.Kind?): Boolean =
        newKind == JobQueue.Kind.ROUTE && front && running == JobQueue.Kind.CHAT_READ
}

/**
 * 18.12 kaydı: Martı arkadayken talep bildirimi göndermiyor ("talep alabilmek için uygulama ekranda açık olmalı"),
 * asistan teklifi yalnız Martı penceresi görünürken okuyabiliyor. Sürücü Müsait ve boştayken Martı arkada kalırsa
 * asistan onu öne alır. Yalnız görünürlük: kabul / ret kararına ve eşiklere dokunmaz.
 */
object BackOffer {
    const val DEFAULT_SEC = 5
    const val MIN_SEC = 3
    const val MAX_SEC = 60
    /** Öne alındıktan sonra sürücü yeniden başka uygulamaya geçtiyse en az bu kadar beklenir. */
    const val BACKOFF_MS = 30_000L
    /** Perde kapalıyken: önce kısa uyarı, bu kadar sonra öne alma. */
    const val WARN_LEAD_MS = 1_200L
    /** Yoklama aralığı. */
    const val TICK_MS = 1_000L
    /** Talep bildirimi açıldıktan sonra Martı hâlâ üstte değilse yedek öne alma. */
    const val NOTIF_VERIFY_MS = 700L
    /** Öne alıştan sonra bu süre içinde Martı'dan çıkılırsa "sürücü istemiyor" sayılır. */
    const val BOUNCE_WINDOW_MS = 120_000L
    const val SPEECH = "Martı arkada kaldı, öne alıyorum."

    enum class Act { NONE, BRING_QUIET, WARN_THEN_BRING }

    data class In(
        val enabled: Boolean,
        val delayMs: Long,
        val shift: Boolean,
        /** Martı'da durum: true = Müsait, false = Meşgul (mola), null = bilinmiyor. */
        val available: Boolean?,
        /** İş yok, asistan akışı yok. */
        val idle: Boolean,
        /** Martı en üstteki uygulama (perdenin altında olması da sayılır). */
        val martiTop: Boolean,
        /** Martı ne kadar süredir üstte değil. */
        val awayMs: Long,
        val coverShown: Boolean,
        /** Uyku / acil (temizlik modu) ya da temizlik sürüyor. */
        val sleeping: Boolean,
        val inCall: Boolean,
        val ringing: Boolean,
        val typing: Boolean,
        val mapsNav: Boolean,
        /** Perdede mesaj / QR paneli ya da kod / onay ekranı açık. */
        val sheetOpen: Boolean,
        /** Asistanın kendi ekranı üstte (ayarlar, hesap defteri…). */
        val ownScreen: Boolean,
        val locked: Boolean,
        /** Martı sürücüden bir şey bekliyor (selfie, giriş) ya da teklif zaten ekranda. */
        val martiBusy: Boolean,
        /** Son öne almadan bu yana geçen süre (hiç alınmadıysa negatif). */
        val sinceBringMs: Long,
        /** Asistan Martı'yı öne almıştı, sürücü [BOUNCE_WINDOW_MS] içinde yeniden başka uygulamaya geçti. */
        val bounced: Boolean,
        /** Üstte sistem ekranı var: Ayarlar, uygulama kurulumu, izin penceresi, dosya / resim seçici ([isSystemScreen]). */
        val systemScreen: Boolean = false,
        /** Güncelleme kurulumu için sürücünün Otomatik Engelleyici'yi kapatması bekleniyor ([Updater.waitingForBlocker]). */
        val updating: Boolean = false,
        /** Sürücü perdeden Haritalar'a kendi geçti ve hâlâ orada ([USER_MAPS_MS] içinde). */
        val userMaps: Boolean = false,
    )

    /** Sürücü perdeden Haritalar'a kendi geçtiyse bu kadar süre Martı öne alınmaz (perdenin kendi penceresiyle aynı). */
    const val USER_MAPS_MS = 3 * 60_000L

    /**
     * 18.12 kaydı (inceleme): Sağlık ekranının açtırdığı Ayarlar, güncelleme kurulum ekranı ve izin pencereleri 5 sn sonra
     * Martı'nın arkasında kalıyordu; sürücünün başlattığı iş yarıda kesiliyordu. Bu ekranlar üstteyken Martı öne alınmaz.
     */
    fun isSystemScreen(pkg: String?): Boolean {
        val p = pkg?.lowercase() ?: return false
        return SYSTEM_PARTS.any { p.contains(it) }
    }
    private val SYSTEM_PARTS = listOf("settings", "packageinstaller", "permissioncontroller", "documentsui", "photopicker",
        "providers.media", "com.samsung.android.lool", "securitycenter", "devicecare")

    fun delayMs(sec: Int): Long = sec.coerceIn(MIN_SEC, MAX_SEC) * 1000L

    /** Neden öne alınmıyor (kayıt için); null = engel yok. Süre ve geri çekilme ayrıca [decide]'de. */
    fun block(i: In): String? = when {
        !i.enabled -> "ayar kapalı"
        !i.shift -> "vardiya kapalı"
        i.sleeping -> "acil / uyku / temizlik"
        i.available != true -> if (i.available == false) "durum Meşgul (mola)" else "durum bilinmiyor"
        !i.idle -> "iş / akış sürüyor"
        i.martiTop -> "Martı önde"
        i.inCall || i.ringing -> "telefon görüşmesi"
        i.typing -> "sürücü yazı yazıyor"
        i.mapsNav -> "Haritalar navigasyonu sürüyor"
        i.sheetOpen -> "perdede panel açık"
        i.ownScreen -> "asistanın ekranı açık"
        i.systemScreen -> "sistem ekranı açık (ayarlar / kurulum / izin)"
        i.updating -> "güncelleme kurulumu bekleniyor"
        i.userMaps -> "sürücü Haritalar'a kendi geçti"
        i.locked -> "ekran kilitli"
        i.martiBusy -> "Martı sürücüyü bekliyor / teklif ekranda"
        else -> null
    }

    /** Gereken bekleme: olağan süre; asistan öne aldıktan sonra sürücü yeniden çıktıysa en az [BACKOFF_MS]. */
    fun waitMs(i: In): Long = if (i.bounced) maxOf(i.delayMs, BACKOFF_MS) else i.delayMs

    fun decide(i: In): Act = when {
        block(i) != null -> Act.NONE
        i.awayMs < waitMs(i) -> Act.NONE
        // Öne alındıktan sonra en az BACKOFF_MS geçmeden yeniden alınmaz (döngü olmasın)
        i.sinceBringMs in 0 until BACKOFF_MS -> Act.NONE
        i.coverShown -> Act.BRING_QUIET
        else -> Act.WARN_THEN_BRING
    }
}

/**
 * 18.12 kaydı: pencere kökü yalnız uygulama türü pencerelerde aranıyordu; Martı teklifi kaplama (overlay) penceresinde
 * çizerse hiç okunamazdı. Önce uygulama pencereleri (üstten alta), sonra aynı paketin öbür türleri. Klavye sayılmaz.
 */
object WindowPick {
    data class Win(val type: Int, val layer: Int, val pkg: String?, val index: Int)

    const val TYPE_APPLICATION = 1   // AccessibilityWindowInfo.TYPE_APPLICATION
    const val TYPE_INPUT_METHOD = 2  // AccessibilityWindowInfo.TYPE_INPUT_METHOD

    /** [pkg] paketinin pencereleri, bakılacak sırayla ([Win.index] çağıranın listesindeki yer). */
    fun order(wins: List<Win>, pkg: String): List<Win> {
        val mine = wins.filter { it.pkg == pkg && it.type != TYPE_INPUT_METHOD }
        return mine.filter { it.type == TYPE_APPLICATION }.sortedByDescending { it.layer } +
            mine.filter { it.type != TYPE_APPLICATION }.sortedByDescending { it.layer }
    }

    /** Yalnız uygulama türü olmayanlar (teklif uygulama penceresinde bulunamadıysa bakılır). */
    fun overlays(wins: List<Win>, pkg: String): List<Win> = order(wins, pkg).filter { it.type != TYPE_APPLICATION }
}

/** Martı'nın talep bildirimi: erişilebilirlik olayı ve bildirim dinleyicisi aynı bildirimi getirirse biri işlenir. */
object RequestNotif {
    const val DEDUPE_MS = 3_000L

    fun isRequest(title: String, text: String): Boolean =
        title.contains("Yolculuk Talebi", true) || text.contains("yolculuk talebi", true)

    class Dedupe {
        private var lastAt = 0L
        @Synchronized fun first(now: Long): Boolean {
            if (lastAt > 0L && now - lastAt in 0 until DEDUPE_MS) return false
            lastAt = now
            return true
        }
    }
}
