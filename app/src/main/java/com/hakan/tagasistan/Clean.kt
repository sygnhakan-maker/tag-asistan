package com.hakan.tagasistan

/**
 * Hızlı temizlik (v0.9.43): baloncuğa ya da perdedeki saate ÜÇ kez dokununca asistan ekranı toparlar.
 * Buradaki her şey saftır (Android'e dokunmaz) ve birim testlidir; işi yapan taraf [MartiAccessibilityService]'tedir.
 *
 *  - [TapCounter]: 1 / 2 / 3 dokunuşu ayırır. Özellik kapalıyken eski (iki dokunuşlu) zamanlama birebir korunur.
 *  - [CleanPlan]: o anki duruma göre hangi adımların, hangi sırayla çalışacağı.
 *  - [Sleep]: temizlikten sonraki "uyku" (temizlik modu) boyunca neyin engellendiği.
 *  - [CloseAll]: son uygulamalar ekranındaki "Tümünü kapat" düğmesini tanır.
 */
class TapCounter(
    /** Üçlü dokunuş açık mı (her dokunuşta sorulur; ayar değişince hemen uyar). */
    private val triple: () -> Boolean,
    /** Gecikmeli iş: (ms, iş). */
    private val schedule: (Long, () -> Unit) -> Unit,
    /** Tek dokunuş; parametre İLK dokunuşun parmağın değdiği anı (ACTION_DOWN). */
    private val onTap: (Long) -> Unit,
    private val onDoubleTap: () -> Unit,
    /** Üç dokunuş; parametre ilk dokunuşun başladığı an. Tek ve çift dokunuş geri çağrıları ÇALIŞMAZ. */
    private val onTripleTap: (Long) -> Unit,
    private val onLongPress: () -> Unit = {},
) {
    // Eski yol (özellik kapalı): Bubble.attachDrag'deki değişkenlerin aynısı
    private var tapPending = false
    private var tapDownAt = 0L

    // Yeni yol (özellik açık)
    private var count = 0
    private var firstDownAt = 0L
    private var gen = 0

    /** Parmak kalktı. [moved]: sürükleme (sayılmaz). [upAt] − [downAt] > [LONG_MS]: basılı tutma (sayılmaz). */
    fun up(downAt: Long, upAt: Long, moved: Boolean) {
        if (moved) return
        if (!triple()) {
            // Özellik kapalı: v0.9.42'deki davranışın satır satır aynısı (çift dokunuş ikinci kalkışta ANINDA çalışır)
            if (upAt - downAt > LONG_MS) onLongPress()
            else if (tapPending) {
                tapPending = false
                onDoubleTap()
            } else {
                tapPending = true
                tapDownAt = downAt
                schedule(WINDOW_MS) { if (tapPending) { tapPending = false; onTap(tapDownAt) } }
            }
            return
        }
        if (upAt - downAt > LONG_MS) { onLongPress(); return }
        count++
        if (count == 1) firstDownAt = downAt
        val g = ++gen
        if (count >= 3) {
            count = 0
            onTripleTap(firstDownAt)
            return
        }
        // İlk dokunuştan sonra bekleme eskisiyle aynı (tek dokunuş gecikmesi değişmez); ikinciden sonra üçüncü için
        // biraz daha uzun beklenir (araç sarsılırken üçüncü dokunuş kaçmasın). Bedeli: çift dokunuş o kadar gecikir.
        schedule(if (count == 1) WINDOW_MS else THIRD_MS) {
            if (g != gen) return@schedule
            val n = count
            count = 0
            if (n == 1) onTap(firstDownAt) else if (n == 2) onDoubleTap()
        }
    }

    companion object {
        /** İlk dokunuştan sonra ikinciyi bekleme süresi (eski DOUBLE_TAP_MS). */
        const val WINDOW_MS = 280L
        /** İkinci dokunuştan sonra üçüncüyü bekleme süresi. */
        const val THIRD_MS = 350L
        /** Bundan uzun basış dokunuş değil, basılı tutmadır. */
        const val LONG_MS = 700L
    }
}

/** Temizlik kararı: hangi mod, hangi adımlar, hangi sırayla. */
object CleanPlan {
    enum class Mode { NONE, LIGHT, FULL }

    enum class Step(val label: String) {
        /** 1,5 sn "Temizleniyor · vazgeçmek için dokun" şeridi (yalnız tam mod, zorunlu). */
        COUNTDOWN("vazgeçme şeridi"),
        /** Akışlar durur (onFail'leri konuşmaz, perdeyi kaldırmaz), sesler kesilir. */
        STOP_FLOWS_AND_SOUND("akışlar ve sesler"),
        HIDE_OVERLAYS("perde, baloncuk, kart"),
        /**
         * Martı'da Meşgul: ayrı, sessiz, basışı doğrulayan, en çok 5 sn'lik adım. 16.12 kaydı (20:58:14, 21:02:35): tam
         * temizlikte durum ne olursa olsun çalışır ve durumu EKRANDAN okur ("zaten Meşgul" de ekrandan); Martı yalnız bu
         * adım Meşgul'ü ekranda gördüyse durmaya zorlanır.
         */
        SET_BUSY("Martı'da Meşgul"),
        MEDIA_PAUSE("medya duraklat"),
        CLOSE_MAPS_NAV("Haritalar navigasyonu"),
        CANCEL_OWN_NOTIFS("kendi bildirimleri"),
        CANCEL_ALL_NOTIFS("silinebilir bildirimler"),
        /** v0.9.45: bildirim erişimi yokken bildirim paneli açılıp "Tümünü temizle"ye basılır ([ShadeClear]). */
        CLEAR_SHADE("bildirim paneli: Tümünü temizle"),
        /** 16.12 kaydı: iş yokken Martı, Haritalar, YouTube Music Ayarlar'dan "Durmaya zorla" ([ForceStop]). Yalnız tam mod. */
        FORCE_STOP("durmaya zorla"),
        RECENTS_CLOSE_ALL("son uygulamalar: Tümünü kapat"),
        /** 16.12 kaydı: HOME'dan önce bildirim paneli ve son uygulamalar yeniden okunur, kalan varsa bir kez tekrar ([CleanVerdict]). */
        FINAL_CHECK("son kontrol"),
        HOME("ana ekran"),
        /** Vardiya "Mola" ile durur. EN SON: FGS, "Tümünü kapat" sırasında Co-Pilot sürecini korur. */
        STOP_SHIFT("vardiya: Mola"),
        VIBRATE_SHORT("kısa titreşim"),
    }

    /**
     * 16.12 kaydı: vazgeçme şeridi gerekir mi. Tam modda her zaman; hafif modda acil düğmesinden geldiyse (tek dokunuş,
     * Geri'nin yanında: yanlışlıkla basılabilir). Bilerek yapılan üç dokunuşta hafif mod eskisi gibi hemen çalışır.
     */
    fun needsStrip(mode: Mode, fromButton: Boolean): Boolean = when (mode) {
        Mode.NONE -> false
        Mode.LIGHT -> fromButton
        Mode.FULL -> true
    }

    data class Plan(val mode: Mode, val steps: List<Step>, val why: String, val skipped: List<String> = emptyList())

    /**
     * Tam temizliğin toplam üst sınırı; aşılırsa HOME yapılıp bitirilir.
     * 16.12 kaydı: Durmaya zorla, doğrulanan Tümünü kapat ve son kontrol eklendi; olağan süre ~10 sn, bu yalnız emniyet
     * sınırıdır (eski 10 sn sınırı Meşgul + Haritalar uzayınca Tümünü kapat'ı keserdi). Durmaya zorla kendi bütçesine
     * uyar ([ForceStop.BUDGET_MS]), son kontrol süre azsa atlanır ([FINAL_SKIP_AFTER_MS]).
     */
    const val TOTAL_MS = 18_000L
    const val COUNTDOWN_MS = 1_500L
    const val BUSY_MS = 5_000L
    const val CLOSE_ALL_MS = 1_500L
    const val MAPS_MS = 2_500L
    /** "Tümünü kapat"a bastıktan sonra ekrana yeniden bakmadan önce beklenen süre ve en çok ek deneme. */
    const val CLOSE_ALL_VERIFY_MS = 800L
    const val CLOSE_ALL_RETRIES = 2
    /** Bildirim panelinde "Tümünü temizle"den sonra yeniden okuma. */
    const val SHADE_VERIFY_MS = 600L
    /** Tam temizliğin başından bu kadar geçtiyse son kontrol atlanır (üst sınıra takılmasın). */
    const val FINAL_SKIP_AFTER_MS = 14_000L

    /**
     * [available]: true = Müsait, false = Meşgul, null = bilinmiyor. 16.12 kaydı: tam temizlikte artık plana etki etmez
     * (null iken Meşgul adımı atlanıyor, Martı belirsiz kalıyordu; false perdenin doğrulanmamış basışından gelebiliyordu).
     * [inCall]: görüşme sürüyor. [photoRunning]: selfie / araç fotoğrafı akışı sürüyor.
     * [mapsNavRecent]: son 10 dk'da Haritalar'da navigasyon görüldü. [carConnected]: Android Auto kesin bağlı.
     */
    fun plan(
        phase: Tracker.Phase, available: Boolean?, pendingAccept: Boolean, offerVisible: Boolean, inCall: Boolean,
        mapsNavRecent: Boolean, carConnected: Boolean, hasNotifAccess: Boolean, photoRunning: Boolean = false,
    ): Plan {
        // Teklif ekranda ya da otomatik kabul sayıyor: hiçbir şey yapılmaz (kabul de iptal edilmez)
        if (pendingAccept || offerVisible) return Plan(Mode.NONE, emptyList(), "teklif / otomatik kabul sürüyor")
        val skipped = ArrayList<String>()
        if (!hasNotifAccess) skipped += "erişimle bildirim silme (bildirim erişimi yok · bildirim panelinden temizlenecek)"
        if (phase != Tracker.Phase.NONE || inCall || photoRunning) {
            // HAFİF mod: Martı, Haritalar ve vardiya açık kalır
            val why = when {
                phase != Tracker.Phase.NONE -> "iş sürüyor"
                inCall -> "görüşme sürüyor"
                else -> "fotoğraf akışı sürüyor"
            }
            val steps = ArrayList<Step>()
            steps += Step.HIDE_OVERLAYS
            steps += Step.STOP_FLOWS_AND_SOUND   // hafif modda yalnız sesler kesilir, akışlar sürer
            steps += if (hasNotifAccess) Step.CANCEL_ALL_NOTIFS else Step.CLEAR_SHADE
            steps += Step.HOME
            steps += Step.VIBRATE_SHORT
            return Plan(Mode.LIGHT, steps, why, skipped)
        }
        val steps = ArrayList<Step>()
        steps += Step.COUNTDOWN
        steps += Step.STOP_FLOWS_AND_SOUND
        steps += Step.HIDE_OVERLAYS
        // 16.12 kaydı: Meşgul adımı durum ne olursa olsun çalışır, Martı'nın durumunu ekrandan okur / doğrular
        steps += Step.SET_BUSY
        if (!carConnected) steps += Step.MEDIA_PAUSE else skipped += "medya duraklatma (araç bağlı)"
        when {
            mapsNavRecent && !carConnected -> steps += Step.CLOSE_MAPS_NAV
            mapsNavRecent -> skipped += "Haritalar navigasyonu (araç bağlı)"
            else -> skipped += "Haritalar navigasyonu (son 10 dk'da görülmedi)"
        }
        steps += Step.CANCEL_OWN_NOTIFS
        // 16.12 kaydı: "arka planda kalıyor, bildirimler temizlenmiyor". Durmaya zorla önce (kalıcı bildirimleri de gider,
        // Ayarlar sonra Tümünü kapat ile kapanır); bildirim paneli erişim olsa da temizlenir (erişim varsa önce cancelAll);
        // son uygulamalar doğrulanır; HOME'dan önce son kontrol.
        steps += Step.FORCE_STOP
        // 16.12 kaydı: durmaya zorla hedefleri adımın başında yeniden seçilir ([ForceStop.select])
        if (carConnected) skipped += "durmaya zorla: Haritalar ve YouTube Music (araç bağlı)"
        if (hasNotifAccess) steps += Step.CANCEL_ALL_NOTIFS
        steps += Step.CLEAR_SHADE
        steps += Step.RECENTS_CLOSE_ALL
        steps += Step.FINAL_CHECK
        steps += Step.HOME
        steps += Step.STOP_SHIFT
        return Plan(Mode.FULL, steps, "iş yok", skipped)
    }
}

/** Uyku (temizlik modu): temizlikle başlar, vardiya başlatılınca biter. Uykuda asistan ekrana ve sese dokunmaz. */
object Sleep {
    enum class Act { LAUNCH, SPEAK, SOUND, CAR_CARD, OPEN_OFFER }

    /** [cleanStep]: temizliğin kendi adımı (Meşgul için Martı'yı, navigasyon için Haritalar'ı öne alma). */
    fun allowed(act: Act, sleeping: Boolean, cleanStep: Boolean = false): Boolean =
        !sleeping || (cleanStep && act == Act.LAUNCH)

    /** Martı'nın talep bildirimiyle Martı öne alınsın mı (uykuda alınmaz). */
    fun openOffer(isMarti: Boolean, automation: Boolean, prefOpen: Boolean, isRequest: Boolean, sleeping: Boolean): Boolean =
        isMarti && automation && prefOpen && isRequest && allowed(Act.OPEN_OFFER, sleeping)
}

/** Son uygulamalar ekranındaki "Tümünü kapat" düğmesi. Önce metin, sonra kimlik; benzer "Kapat" metnine basılmaz. */
object CloseAll {
    /** Aranan metinler (One UI Türkçe / İngilizce; Pixel "Tümünü temizle" / "Clear all"). */
    val TEXTS = listOf("Tümünü kapat", "Close all", "Tümünü temizle", "Clear all")
    private val IDS = listOf("clear_all", "close_all")

    private fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale("tr", "TR"))

    fun matchesText(s: String?): Boolean {
        if (s.isNullOrBlank()) return false
        val n = norm(s)
        return TEXTS.any { norm(it) == n }
    }

    /** Kimlik "paket:id/ad" biçimindedir; yalnız ad kısmına bakılır. */
    fun matchesId(id: String?): Boolean {
        val name = id?.substringAfterLast('/')?.lowercase(java.util.Locale.US) ?: return false
        return IDS.any { name.contains(it) }
    }

    /** Adaylar: (metin ya da açıklama, kimlik). Basılacak adayın sırası; yoksa -1 (HOME'a geçilir). */
    fun pick(nodes: List<Pair<String?, String?>>): Int {
        val byText = nodes.indexOfFirst { matchesText(it.first) }
        if (byText >= 0) return byText
        return nodes.indexOfFirst { matchesId(it.second) }
    }
}

/**
 * 16.12 20:27 kaydı: temizlik üç kez "görüşme sürüyor" deyip hafif moda düştü, oysa görüşme yoktu.
 * Ses modu MODE_IN_COMMUNICATION'da takılı kalabiliyor (Android Auto / sesli asistan). Temizlik için gerçek görüşme:
 * MODE_IN_CALL ya da zil, asistanın izlediği arama, arama ekranı üstte, ya da İLETİŞİM modunda gerçekten
 * çalan bir görüşme sesi (USAGE_VOICE_COMMUNICATION).
 */
object CallSense {
    const val MODE_RINGTONE = 1
    const val MODE_IN_CALL = 2
    const val MODE_IN_COMMUNICATION = 3
    const val USAGE_VOICE_COMMUNICATION = 2

    fun realCall(mode: Int, usages: List<Int>, callOn: Boolean, callScreenTop: Boolean): Boolean = when {
        mode == MODE_IN_CALL || mode == MODE_RINGTONE -> true
        callOn || callScreenTop -> true
        mode == MODE_IN_COMMUNICATION -> USAGE_VOICE_COMMUNICATION in usages
        else -> false
    }

    fun describe(mode: Int): String = when (mode) {
        0 -> "normal"; MODE_RINGTONE -> "zil"; MODE_IN_CALL -> "arama"; MODE_IN_COMMUNICATION -> "iletişim"; else -> "mod $mode"
    }
}
