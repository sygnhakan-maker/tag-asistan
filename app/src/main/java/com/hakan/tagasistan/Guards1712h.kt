package com.hakan.tagasistan

/**
 * 17.12 kaydı (15:48–16:13; v0.9.57) incelemesinden çıkan kararlar. Hepsi saftır (Android'e dokunmaz) ve birim
 * testlidir; işi yapan taraf [MartiAccessibilityService]'tedir. Yapay zekâ (Gemini) bu kararların hiçbirine karışmaz;
 * hiçbiri kabul eşiğini, ödeme / iptal davranışını ya da Martı'daki durumu değiştirmez.
 */

/**
 * 17.12 kaydı (15:48:59.530 "Kabul et'e basıldı" → 15:49:00.884 "Bu talep artık geçerli değil"): otomatik kabul basıldı,
 * talep Martı tarafında düştü. Sürücüye en son "Kabul ediyorum" denmişti, hiçbir şey söylenmedi ([OfferLost.silent]
 * Kabul'e basılınca susuyordu). Basıştan kısa süre sonra, iş yokken bu teklif için şerit görülürse "kabul edilemedi"
 * doğrulaması kurulur; iş başladıysa / yolculuk ekranı göründüyse yine söylenmez.
 */
object TapLost {
    /** Şerit Kabul basışından en çok bu kadar sonra görülürse basışın sonucu sayılır. */
    const val BANNER_MS = 8_000L
    /** Basıştan sonra iş başlıyor olabilir: doğrulama [OfferLost.VERIFY_MS]'den uzun bekler. */
    const val VERIFY_MS = 3_000L

    /**
     * [tappedThis]: Kabul'e basılan teklif son teklif; [sinceTapMs]: basıştan beri geçen süre; [bannerSeen]: ekranda
     * "Bu talep artık geçerli değil" şeridi; [idle]: iş yok (phase NONE); [queued]: teklif iş sürerken gelmişti.
     */
    fun check(tappedThis: Boolean, sinceTapMs: Long, bannerSeen: Boolean, idle: Boolean, queued: Boolean): Boolean =
        tappedThis && sinceTapMs in 0..BANNER_MS && bannerSeen && idle && !queued
}

/**
 * 17.12 kaydı (15:49:04 → 15:59:01): Martı sürücüyü kendiliğinden Meşgul'e aldı; uyarı tek bir ton ve araç kartıydı,
 * sürücü ~10 dk Meşgul kaldı, teklif gelmedi. İlk uyarıdan ([BusyWatch.warn]) sonra durum Meşgul sürdükçe [REMIND_MS]
 * arayla en çok [MAX_REMINDS] kez SESLİ hatırlatma + araç kartı + perde notu. Otomatik Müsait'e KESİNLİKLE basılmaz.
 */
object BusyRemind {
    const val REMIND_MS = 3 * 60_000L
    const val MAX_REMINDS = 3
    const val SPEECH = "Martı seni Meşgul'e aldı, teklif gelmez."
    const val CARD = "Martı'da durum Meşgul · teklif gelmez"
    const val NOTE = "Martı'da durum Meşgul: teklif gelmez (Müsait'e sen geç)"

    /** Hatırlatma zamanı geldi mi ([warnAt]: ilk uyarı; [lastAt]: son hatırlatma, yoksa 0). */
    fun due(warnAt: Long, reminds: Int, lastAt: Long, now: Long): Boolean =
        warnAt > 0L && reminds < MAX_REMINDS && now - maxOf(warnAt, lastAt) >= REMIND_MS

    /**
     * Sonraki tick'e kalan süre. 17.12 kaydı: [MAX_REMINDS]'e ulaşınca tick kurulmuyordu, perde notu Müsait olunsa da
     * kalıyordu; tick [stop] gelene kadar sürer (sesli hatırlatma yine en çok [MAX_REMINDS] kez, bkz. [due]).
     */
    fun nextDelay(warnAt: Long, reminds: Int, lastAt: Long, now: Long): Long =
        if (reminds >= MAX_REMINDS) REMIND_MS
        else (maxOf(warnAt, lastAt) + REMIND_MS - now).coerceIn(1000L, REMIND_MS)

    /** Hatırlatmalar biter mi? Sebebi döner (sürecekse null). [available]: ekrandan okunan son durum. */
    fun stop(
        available: Boolean?, idle: Boolean, busyByDriverAt: Long, shiftActive: Boolean, sleeping: Boolean,
        cleaning: Boolean, selfieAbort: Boolean,
    ): String? = when {
        available != false -> "Müsait görüldü"
        !idle -> "iş başladı"
        busyByDriverAt != 0L -> "sürücü Meşgul'e kendi geçti"
        !shiftActive || sleeping || cleaning -> "vardiya kapalı / uyku / temizlik"
        selfieAbort -> "yarım selfie uyarısı sürüyor"
        else -> null
    }
}

/**
 * 17.12 kaydı (16:10:53–16:12:44): asistanın kendi başlattığı yolcu araması 1:39 sürdü, telefon ekranı öndeydi; görüşme
 * bitince Haritalar'ın varış ekranı "navigasyon en son 110 sn önce görüldü" diye varış sayılmadı. Navigasyon görüşme
 * yüzünden görülemediyse yaşı görüşmenin bittiği andan ölçülür.
 */
object ArriveAfterCall {
    /**
     * [RouteOwner.arrivedPlausible] için navigasyonun "son görüldüğü" an. Görüşme navigasyon görüldükten en çok
     * [maxGapMs] sonra başladıysa ve navigasyondan sonra bittiyse görüşmenin bittiği an sayılır; yoksa [navAt].
     * [callEndAt]: görüşme sürüyorsa şimdiki an.
     */
    fun navRef(navAt: Long, callBeganAt: Long, callEndAt: Long, maxGapMs: Long): Long =
        if (navAt > 0L && callBeganAt > 0L && callEndAt >= callBeganAt && callEndAt > navAt && callBeganAt - navAt <= maxGapMs)
            callEndAt else navAt
}

/**
 * 17.12 kaydı (16:10:30–16:12:56): yaklaşma mesajından 20 sn sonra yolcu arandı, Adresteyim hâlâ mesafeyi bekliyordu;
 * 1:39'luk görüşme Haritalar'ı kapattı, otomatik Adresteyim basılamadı. Sıra "mesaj → Adresteyim → cevap yoksa ara":
 * Adresteyim beklerken yaklaşma mesajının cevap beklemesi Adresteyim gönderilince başlar.
 */
object NearWait {
    /** Yaklaşma mesajı gitti: cevap beklemesi Adresteyim'e ertelensin mi? */
    fun afterArrive(why: String, arriveWait: Boolean, arrived: Boolean): Boolean =
        why == "yaklaşma" && arriveWait && !arrived

    /**
     * Konuşma sayılan son görüşmenin bittiği an. 17.12 kaydı (16:01:21 konuşması, 16:10:30 yaklaşma): sonraki kısa bir
     * ses modu oynaması "son görüşme konuşma değildi" yapınca [AutoCall.keepOffAtNear] konuşmayı göremiyordu (tahmin).
     */
    fun talkEnd(prev: Long, beganAt: Long, endAt: Long, talkMs: Long): Long =
        if (beganAt > 0L && endAt - beganAt >= talkMs) endAt else prev
}
