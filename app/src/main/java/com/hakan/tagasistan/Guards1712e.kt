package com.hakan.tagasistan

import kotlin.math.roundToInt

/**
 * 17.12 kayıtlarından (15:41–15:45; v0.9.57) çıkan kararlar: kabul olmayınca sürücüye söylenir, Martı'nın "Çağrı Kabul
 * Oranı" okunur, zarar işler (sürücü açtıysa ve oran eşiğin üstündeyse) otomatik reddedilir. Hepsi saftır (Android'e
 * dokunmaz) ve birim testlidir; işi yapan taraf [MartiAccessibilityService]'tedir. Yapay zekâ (Gemini) bu kararların
 * hiçbirine karışmaz.
 */

/**
 * 17.12 kaydı (15:45:07): kârlı teklif "yolcu 4,2 km uzakta (sınır 4)" diye otomatik kabul edilmedi; ses yalnız "Kârlı
 * iş. Kilometre başı net 33 lira. Yolcu 4 kilometre uzakta." dedi, kabul edilmeyeceği söylenmedi; teklif 9,7 sn sonra
 * sessizce kapandı. Otomatik kabul AÇIKKEN kural gereği kabul yoksa sebep teklif sesine eklenir.
 */
object OfferSpeech {
    const val ACCEPT = " Kabul ediyorum."
    const val REJECT = " Reddediyorum."

    /**
     * Teklif sesi. [auto]: otomatik kabul kuruldu; [rejecting]: otomatik ret kuruldu; [why]: otomatik kabulün
     * yapılmama sebebi ([AutoAccept.reject] / "vardiya kapalı" / "kapalı"). Otomatik kabul kapalıyken ek söylenmez.
     */
    fun build(
        v: Verdict, queued: Boolean, multiStop: Boolean, auto: Boolean, autoAcceptOn: Boolean, why: String?,
        rejecting: Boolean = false,
    ): String {
        if (multiStop) return (if (queued) "Sıradaki. " else "") +
            "Çoklu duraklı iş. ${v.offer.fareTl.roundToInt()} lira, mesafe belirsiz. Kararı sen ver."
        if (auto) return v.speech(queued) + ACCEPT
        if (rejecting) return v.speech(queued) + REJECT
        if (!autoAcceptOn || why == null || why == "kapalı") return v.speech(queued)
        return when {
            why == AutoReject.BAD_WHY -> v.speech(queued) + " Otomatik kabul yok, karar senin."
            // Sınır aşımı: mesafe ondalığıyla ve sınırla birlikte ("4 kilometre" diye yuvarlanıp sınır içinde sanılmasın)
            why.startsWith("yolcu ") && why.contains("uzakta") ->
                v.speechHead(queued) + " " + spoken(why).replaceFirstChar { it.uppercase() } + ". Otomatik kabul yok."
            else -> v.speech(queued) + " Otomatik kabul yok: ${spoken(why)}."
        }
    }

    /**
     * 17.12 incelemesi: gizli mod (varsayılan AÇIK; 17.12 15:45:07 "[SES] Gizli mod (Kârlı iş sesi)") teklif sesini
     * yalnız tona indiriyordu; "Otomatik kabul yok …" ve "Reddediyorum." eki hiç duyulmuyordu, ton da kabul edilen işle
     * aynıydı. İş yokken (araçta yolcu yok) gelen teklifte bu ekler varsa cümle gizli modda da SÖYLENİR ("kabul
     * edilemedi" bildirimindeki kuralın aynısı). Sıradaki teklifte (yolcu araçta) ve ek yokken ton kalır.
     */
    fun aloud(queued: Boolean, multiStop: Boolean, auto: Boolean, autoAcceptOn: Boolean, why: String?, rejecting: Boolean = false): Boolean =
        when {
            queued || multiStop || auto -> false
            rejecting -> true
            else -> autoAcceptOn && why != null && why != "kapalı"
        }

    private val parenRe = Regex("""\s*\(([^)]*)\)""")
    private val liraRe = Regex("""₺\s*(\d+)""")
    private val kmRe = Regex("""\bkm\b""")

    /** Kayıt / kart metnini okunur hâle getirir: "yolcu 4,2 km uzakta (sınır 4)" → "yolcu 4,2 kilometre uzakta, sınır 4". */
    fun spoken(why: String): String = why
        .replace(parenRe) { ", " + it.groupValues[1] }
        .replace(liraRe) { it.groupValues[1] + " lira" }
        .replace(" TL/km", " lira")
        .replace(kmRe, "kilometre")
        .trim()
}

/**
 * 17.12 kaydı (15:43:02): ses "Kabul ediyorum." dedi, teklif 0,15 sn'de düştü; geri sayım 2,6 sn boşa saydı, süre
 * dolunca yalnız kayda "Teklif değişti ya da kapandı" yazıldı, sürücüye hiçbir şey söylenmedi. Bekleyen otomatik kabul
 * varken teklif kalkarsa kısa bir doğrulamadan ([VERIFY_MS]) sonra kabul iptal edilir ve sürücüye söylenir.
 */
object OfferLost {
    /** Teklif bir anlığına kaybolup dönebilir, iş başlamış olabilir: karar bu kadar sonra verilir. */
    const val VERIFY_MS = 1200L
    /** Kabul'e bu kadar süre içinde basıldıysa iş başlıyor olabilir (basış → iş başlangıcı 12 sn'yi buldu). */
    const val TAP_FRESH_MS = 20_000L

    const val WITHDRAWN = "Talep geri çekildi, kabul edilemedi."
    const val CLOSED = "Teklif kapandı, kabul edilemedi."

    data class In(
        /** Doğrulama anındaki teklif hâlâ o teklif (yenisi gelmedi). */
        val sameOffer: Boolean,
        /** Bu teklif için daha önce söylendi (teklif başına tek bildirim). */
        val alreadySaid: Boolean,
        /** Otomatik kabul bu teklif için kuruluydu ve sürücü vazgeçirmedi (ya da karttan KABUL'e basıldı, düğme yoktu). */
        val planned: Boolean,
        /** Teklif yeniden ekranda. */
        val offerBack: Boolean,
        /** İş başladı (iş yokken gelen teklifte phase != NONE). */
        val jobStarted: Boolean,
        /** Sıradaki teklif "sıraya alındı". */
        val queuedTaken: Boolean,
        /** Martı'da yolculuk ekranı görünüyor (iş yokken gelen teklif için: sürücü Martı'da kendi kabul etmiş olabilir). */
        val tripScreen: Boolean,
        /** Bu teklif için Kabul'e basıldı ve basış taze ([TAP_FRESH_MS]). */
        val acceptTapped: Boolean,
        /** Sürücü bu teklifi geçti (REDDET). */
        val skipped: Boolean,
        /** Bu teklifi asistan reddetti (otomatik ret). */
        val rejected: Boolean = false,
        /** Sürücü teklif ekrandayken Martı'ya kendi dokundu (Martı'da kendi kabul etmiş / kapatmış olabilir). */
        val driverTouchedMarti: Boolean = false,
        /** Kabul'e basıldıktan sonra Martı "Bu talep artık geçerli değil" dedi ([TapLost]): basış işi almadı. */
        val bannerAfterTap: Boolean = false,
    )

    /** "Kabul edilemedi" DENMEME sebebi (kayda yazılır); söylenecekse null. */
    fun silent(i: In): String? = when {
        i.alreadySaid -> "zaten söylendi"
        !i.sameOffer -> "yeni teklif geldi"
        !i.planned -> "otomatik kabul kurulu değildi / sürücü vazgeçti"
        i.rejected -> "asistan reddetti"
        i.skipped -> "sürücü geçti"
        // 17.12 kaydı (15:48:59.5 → 15:49:00.9): Kabul'e basıldı, ardından "Bu talep artık geçerli değil" geldi; sürücüye son
        // "Kabul ediyorum" denmişti, düzeltilmedi. Şerit basıştan sonra görüldüyse basış susturmaz (iş başladıysa yine susar).
        i.acceptTapped && !i.bannerAfterTap -> "Kabul'e basıldı"
        i.driverTouchedMarti -> "sürücü Martı'ya dokundu"
        i.jobStarted || i.tripScreen -> "iş başladı"
        i.queuedTaken -> "sıraya alındı"
        i.offerBack -> "teklif yeniden ekranda"
        else -> null
    }

    const val BACK_SPEECH = "Teklif yeniden geldi."

    /**
     * 17.12 incelemesi: "kabul edilemedi" denip bekleyen kabul iptal edildikten sonra AYNI teklif 5 sn içinde
     * ekrana dönerse kabul yeniden kurulmuyordu (eski kodda geri sayım sürer, süre dolunca basılırdı). Yeniden kurma
     * kararı: yalnız iptal edilen o teklif için, teklif başına bir kez, kurallar hâlâ "kabul" diyorsa ([stillAuto]:
     * teklif geldiği andaki kararın aynısı yeniden hesaplanır; eşikler değişmez) ve sürücü karar vermediyse.
     */
    data class Back(
        /** Bekleyen kabul bu teklif (offerSeq + anahtar) için [silent] sonrası iptal edilmişti. */
        val cancelledForThis: Boolean,
        /** Bu teklif için daha önce yeniden kuruldu. */
        val alreadyRearmed: Boolean,
        /** Şu an bekleyen bir kabul / ret var. */
        val pending: Boolean,
        /** Otomatik kabul kuralları şu an da "kabul" diyor (ayar açık, vardiya çalışıyor, [AutoAccept.reject] == null). */
        val stillAuto: Boolean,
        /** Teklifin geldiği andaki durum (iş yok / sıradaki) değişmedi. */
        val sameState: Boolean,
        val skipped: Boolean,
        val acceptTapped: Boolean,
        /** Sürücü vazgeçirdi (baloncuk) ya da teklif ekrandayken Martı'ya kendi dokundu. */
        val driverActed: Boolean,
    )

    fun rearm(b: Back): Boolean = b.cancelledForThis && !b.alreadyRearmed && !b.pending && b.stillAuto && b.sameState &&
        !b.skipped && !b.acceptTapped && !b.driverActed

    /** [bannerSeen]: Martı'nın "Bu talep artık geçerli değil" şeridi görüldü (talep Martı tarafında düştü). */
    fun text(bannerSeen: Boolean): String = if (bannerSeen) WITHDRAWN else CLOSED
}

/**
 * 13–17.12 kayıtları: Martı'nın "Çağrı Kabul Oranı" yalnız Meşgul ana ekranında ve Profilim ekranında yazar.
 *
 * TUZAK (113 ana ekran okumasının hepsi): ana ekrandaki düğüm "51%, Çağrı Kabul Oranı\n\n%49\nOrta" biçimindedir;
 * baştaki "51%" göstergenin doluluğudur (100 − oran), gerçek oran sonraki "%49" satırıdır. Yüklenirken
 * "100%, Çağrı Kabul Oranı\n\n-" gelir (bilinmiyor). Aynı kalıpla "Eşleşme İptal Oranı" düğümü de vardır.
 * Emin olunamayan her biçimde null döner: yanlış sayı üretmek otomatik reddi yanlış açar.
 */
object AcceptRate {
    const val LABEL = "Çağrı Kabul Oranı"
    private const val CANCEL_LABEL = "Eşleşme İptal Oranı"

    private val headRe = Regex("""^(?:(\d{1,3})\s*%\s*,\s*)?Çağrı Kabul Oranı$""")
    private val valueRe = Regex("""^%\s*(\d{1,3})$""")

    /** Ekran yazılarından kabul oranı (0..100); okunamıyorsa / emin değilse null. */
    fun parse(texts: List<String>): Int? {
        val found = (texts.mapNotNull { home(it) } + listOfNotNull(profile(texts))).distinct()
        return found.singleOrNull()
    }

    /** Ana ekran düğümü: "[NN%, ]Çağrı Kabul Oranı" satırı, ardından "%XX" (ve etiket). Önek varsa NN + XX = 100 olmalı. */
    private fun home(s: String): Int? {
        if (!s.contains('\n')) return null
        val lines = s.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size !in 2..3) return null
        val head = headRe.find(lines[0]) ?: return null
        val value = valueRe.find(lines[1])?.groupValues?.get(1)?.toIntOrNull() ?: return null   // "-" = yüklenmedi
        if (value !in 0..100) return null
        val prefix = head.groupValues[1].toIntOrNull()
        if (head.groupValues[1].isNotEmpty() && (prefix == null || prefix + value != 100)) return null
        // Üçüncü satır yalnız etikettir ("Orta", "İyi", "Çok İyi"): içinde yüzde / rakam varsa biçim tanınmıyor
        if (lines.size == 3 && lines[2].any { it.isDigit() || it == '%' }) return null
        return value
    }

    /** Profilim: "Performansım | %kabul | %iptal | Çağrı Kabul Oranı | Eşleşme İptal Oranı | …" (ayrı düğümler, sıra sabit). */
    private fun profile(texts: List<String>): Int? {
        val t = texts.map { it.trim() }
        val p = t.indexOf("Performansım")
        if (p < 0 || p + 4 >= t.size) return null
        if (t[p + 3] != LABEL || t[p + 4] != CANCEL_LABEL) return null
        val accept = valueRe.find(t[p + 1])?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val cancel = valueRe.find(t[p + 2])?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (accept !in 0..100 || cancel !in 0..100) return null
        return accept
    }

    /** Aynı değer bu süre içinde yeniden yazılmaz (ana ekran açıkken 0,4 sn'de bir okunur). */
    const val SAME_MS = 30_000L

    /** Geçerli bir okumada yapılacaklar. [write]: oran + okuma anı yazılır VE "okumadan beri" sayaçları sıfırlanır. */
    data class Read(val write: Boolean, val log: String?)

    /**
     * 17.12 incelemesi: okuma kararı serviste gömülü ve testsizdi. Sayaçlar yalnız yazılan okumada sıfırlanır:
     * aynı değer [SAME_MS] içinde yeniden gelirse hiçbir şey yapılmaz (sayaçlar her ekran olayında sıfırlanırsa tahmini
     * oran hiç düşmez, eşik kapısı etkisiz kalır). Kayda yalnız değer değişince yazılır. Geçersiz değerde hiçbir şey.
     */
    fun onRead(old: Int, oldAt: Long, rate: Int, now: Long): Read = when {
        rate !in 0..100 -> Read(false, null)
        rate == old && now - oldAt in 0..SAME_MS -> Read(false, null)
        else -> Read(true, if (rate != old) logLine(rate, old) else null)
    }

    /** Kayıt satırı (değer değişince bir kez): "kabul %52 · önceki %49". */
    fun logLine(rate: Int, previous: Int): String =
        "kabul %$rate · önceki " + if (previous in 0..100) "%$previous" else "bilinmiyor"
}

/**
 * Otomatik reddet (sürücünün isteği, varsayılan KAPALI): zarar işte Martı'nın reddet (X) düğmesine basılır; ama Martı'daki
 * Çağrı Kabul Oranı eşiğin altındaysa, okunamadıysa ya da eskiyse basılmaz.
 *
 * 13–17.12 kayıtlarında X'e basılmış tek teklif yok: basınca Martı'nın ne yaptığı bilinmiyor. Martı'nın kılavuzuna göre
 * reddedilen de cevapsız kalan da oranı düşürür; ardışık kabul edilmeyen teklifler Meşgul cezası getirdi (16.12 04:56:50).
 * Bu yüzden bütün kapılar güvenli taraftadır ve tek yerdedir ([reason]).
 */
object AutoReject {
    /** [AutoAccept.reject]'in zarar iş sebebi: yalnız bu sebeple reddedilir. */
    const val BAD_WHY = "zarar iş"
    /** Okuma en çok bu kadar eski olabilir (tekliflerin %90'ında son okuma ≤ 166 dk idi). */
    const val MAX_AGE_MS = 3 * 3_600_000L
    /** Okumadan beri asistanın gördüğü her kabul edilmeyen teklif için düşülen puan (temkinli varsayım: "her 100 çağrı"). */
    const val POINTS_PER_MISS = 1
    /** Bir okumayla en çok bu kadar otomatik ret (tek okumayla oran hızla erimesin). */
    const val MAX_PER_READ = 3
    /** Ardışık kabul edilmeyen teklif bu sayıya ulaştıysa reddedilmez (Martı üst üste kaçırmada Meşgul'e çekiyor). */
    const val STREAK_STOP = 2
    /** Basıştan sonra ekranın izlendiği anlar (ms): ilk "teklif kalktı" görülünce biter, sonuncusu karardır. */
    val WATCH_MS = listOf(1000L, 2000L, 3200L)

    const val FAIL_SPEECH = "Reddedemedim, karar senin."
    const val DONE_SPEECH = "Reddedildi."
    const val OFF_SPEECH = "Reddetme ekranı beklediğim gibi değil, otomatik reddi kapattım. Karar senin."
    const val OFF_CARD = "Reddetme ekranı beklenmedik · otomatik ret kapatıldı · karar senin"
    const val OFF_WHY = "bu oturumda kapandı (reddetme ekranı beklenmedik)"

    data class In(
        /** Ayar açık (güvenli modda kapalı). */
        val enabled: Boolean,
        /** [Features.MARTI_AUTOMATION]. */
        val automation: Boolean,
        val shiftRunning: Boolean,
        val sleeping: Boolean,
        val cleaning: Boolean,
        /** İş yok (phase NONE). */
        val phaseNone: Boolean,
        /** Teklif sıradaki (yolculuk sürerken geldi). */
        val queued: Boolean,
        val multiStop: Boolean,
        val level: Verdict.Level,
        /** [AutoAccept.reject] sonucu (otomatik kabul ayarı kapalı olsa da kurallardan hesaplanır). */
        val acceptWhy: String?,
        /** Martı'dan okunan kabul oranı (−1 = bilinmiyor) ve okunduğu an. */
        val rate: Int,
        val rateAt: Long,
        val now: Long,
        /** Okumadan beri kabul edilmeyen teklif / otomatik ret sayısı. */
        val missedSinceRead: Int,
        val rejectsSinceRead: Int,
        /** Ardışık kabul edilmeyen teklif ([MissStreak.missed]). */
        val missStreak: Int,
        /** Eşik (%): tahmini oran bunun altındaysa reddedilmez. */
        val minRate: Int,
        /** Bu servis oturumunda otomatik ret kendini kapattı. */
        val selfDisabled: Boolean,
        /** Bu oturumda Martı'nın boş ekranı görüldü: basış sonrası ekran onunla karşılaştırılabilir ([RejectCheck]). */
        val canVerify: Boolean = true,
    )

    /** Tahmini oran: okunan − okumadan beri kaçan teklif × [POINTS_PER_MISS]. Yalnız aşağı yönlü düzeltme. */
    fun estimate(rate: Int, missedSinceRead: Int): Int = rate - missedSinceRead.coerceAtLeast(0) * POINTS_PER_MISS

    /** Oranla ilgili reddetmeme sebebi (ayar sayfasındaki durum satırı da bunu kullanır); oran yeterliyse null. */
    fun rateReason(rate: Int, rateAt: Long, now: Long, missedSinceRead: Int, rejectsSinceRead: Int, minRate: Int): String? {
        val est = estimate(rate, missedSinceRead)
        return when {
            rate !in 0..100 || rateAt <= 0L -> "oran okunmadı"
            now < rateAt || now - rateAt > MAX_AGE_MS -> "oran 3 saatten eski"
            est < minRate -> if (est == rate) "oran %$rate, eşik %$minRate"
                else "oran %$rate, okumadan beri $missedSinceRead teklif kaçtı (tahmini %${est.coerceAtLeast(0)}), eşik %$minRate"
            rejectsSinceRead >= MAX_PER_READ -> "bu okumayla $MAX_PER_READ otomatik ret yapıldı"
            else -> null
        }
    }

    /** Reddetmeme sebebi (kısa, sürücüye gösterilebilir); reddedilecekse null. */
    fun reason(i: In): String? = when {
        !i.automation || !i.enabled -> "kapalı"
        i.selfDisabled -> OFF_WHY
        !i.shiftRunning -> "vardiya kapalı"
        i.sleeping || i.cleaning -> "uyku / temizlik"
        !i.phaseNone || i.queued -> "sıradaki teklif"
        i.multiStop -> "çoklu durak"
        i.level != Verdict.Level.BAD || i.acceptWhy != BAD_WHY -> "zarar iş değil"
        i.missStreak >= STREAK_STOP -> "üst üste ${i.missStreak} teklif kabul edilmedi"
        // Sonucu doğrulanamayacak basış yapılmaz (X'e basınca Martı'nın ne yaptığı hiç gözlenmedi)
        !i.canVerify -> "Martı'nın ana ekranı bu oturumda henüz görülmedi"
        else -> rateReason(i.rate, i.rateAt, i.now, i.missedSinceRead, i.rejectsSinceRead, i.minRate)
    }

    /** Geri sayım bitti, basmadan hemen önce bakılan durum ([tapStop]). */
    data class Tap(
        /** [Features.MARTI_AUTOMATION] ve ayar hâlâ açık. */
        val enabled: Boolean,
        val selfDisabled: Boolean,
        val shiftRunning: Boolean,
        val sleeping: Boolean,
        val cleaning: Boolean,
        val phaseNone: Boolean,
        /** Bu teklif için Kabul'e basıldı (asistan / iş kartı) ve basış taze. */
        val acceptTapped: Boolean,
        /** Sürücü iş kartından REDDET / geç dedi. */
        val skipped: Boolean,
        /** Sürücü ret kurulduktan sonra Martı'nın kendi ekranına dokundu. */
        val martiTouched: Boolean,
    )

    const val TOUCH_WHY = "sürücü Martı'ya dokundu"

    /**
     * Basmama sebebi; basılacaksa null. 17.12 incelemesi: sürücü ret geri sayımı sırasında Martı'nın KENDİ
     * "Kabul et" düğmesine basarsa (17.12 14:05:00.590 basış → 14:05:02.118 yolculuk ekranı: 1,5 sn boyunca phase hâlâ
     * NONE, teklif kartı ağaçta olabilir) hiçbir kapı durdurmuyordu; az önce kabul edilen teklifte X'e basılabilirdi.
     * Ret geri alınamaz: Martı'ya her dokunuş reddi durdurur (otomatik KABULDEKİ v0.9.33 kuralı değişmez).
     */
    fun tapStop(t: Tap): String? = when {
        !t.enabled -> "ayar kapandı"
        t.selfDisabled -> OFF_WHY
        !t.shiftRunning -> "vardiya kapalı"
        t.sleeping || t.cleaning -> "uyku / temizlik"
        !t.phaseNone -> "iş başladı"
        t.acceptTapped -> "Kabul'e basıldı"
        t.skipped -> "sürücü geçti"
        t.martiTouched -> TOUCH_WHY
        else -> null
    }

    /**
     * Oran dışındaki, o anki (teklife bağlı olmayan) reddetmeme sebebi: ayar sayfasındaki durum satırı oran yeterliyken
     * "reddeder" demeden önce buna bakar. Metinler [reason] ile aynıdır.
     */
    fun liveWhy(selfDisabled: Boolean, shiftRunning: Boolean, missStreak: Int, canVerify: Boolean): String? = when {
        selfDisabled -> OFF_WHY
        !shiftRunning -> "vardiya kapalı"
        missStreak >= STREAK_STOP -> "üst üste $missStreak teklif kabul edilmedi"
        !canVerify -> "Martı'nın ana ekranı bu oturumda henüz görülmedi"
        else -> null
    }

    /**
     * Reddetmeme sebebi sürücüye gösterilsin mi: yalnız özellik açıkken ve teklif gerçekten reddedilebilecek türdense
     * (iş yokken gelen, tek duraklı zarar iş). Kârlı işin kartında "otomatik ret yok" yazmaz.
     */
    fun worthTelling(i: In): Boolean = i.automation && i.enabled && i.phaseNone && !i.queued && !i.multiStop &&
        i.level == Verdict.Level.BAD && i.acceptWhy == BAD_WHY

    /** Ret beklemesi: otomatik kabulle aynı ([AcceptTiming.delayMs]; en az 1 sn: vazgeçme penceresi hep kalır). */
    fun delayMs(settingMs: Long, timerPct: Int?): Long =
        AcceptTiming.delayMs(settingMs, timerPct).coerceAtLeast(AcceptTiming.MIN_DELAY_MS)

    /**
     * Ayar sayfasındaki canlı durum satırı. [readClock]: okumanın saati ("15:22").
     * "Martı'daki oranın: %52 (15:22'de okundu) · eşik %75 · şu an reddetmez"
     *
     * 17.12 incelemesi: satır yalnız oran kapılarına bakıp kapalıyken de "şu an zarar işi reddeder" diyordu
     * ("Otomatik reddet kapalı. … reddeder"). [enabled]: ayar açık (güvenli modda kapalı); [otherWhy]: oran dışındaki o
     * anki engel ([liveWhy], "güvenli mod açık"). Kapalıyken koşullu yazılır ("açarsan …" / "açsan da …").
     */
    fun statusLine(
        rate: Int, rateAt: Long, readClock: String, now: Long, missedSinceRead: Int, rejectsSinceRead: Int, minRate: Int,
        enabled: Boolean = true, otherWhy: String? = null,
    ): String {
        val head = if (enabled) "" else "Otomatik reddet kapalı. "
        if (rate !in 0..100 || rateAt <= 0L) return head + "Oran henüz okunmadı: Martı'da Meşgul ekranına bir kez bak"
        val why = rateReason(rate, rateAt, now, missedSinceRead, rejectsSinceRead, minRate)
        val est = estimate(rate, missedSinceRead)
        val no = if (enabled) "şu an reddetmez" else "açsan da şu an reddetmez"
        return head + "Martı'daki oranın: %$rate ($readClock'de okundu)" +
            (if (est != rate) " · tahmini %${est.coerceAtLeast(0)} (okumadan beri $missedSinceRead teklif kaçtı)" else "") +
            " · eşik %$minRate · " + when {
                why == null && otherWhy != null -> "oran yeterli, ama $no ($otherWhy)"
                why == null -> if (enabled) "şu an zarar işi reddeder" else "açarsan şu an zarar işi reddeder"
                why.startsWith("oran 3 saatten") -> "okuma eski, $no: Martı'da Meşgul ekranına bir kez bak"
                why.startsWith("bu okumayla") -> "$no ($why)"
                else -> no
            }
    }

    /** bilgi.txt satırı. */
    fun infoLine(on: Boolean, minRate: Int, rate: Int, rateAt: Long, now: Long, missedSinceRead: Int, rejectsSinceRead: Int): String =
        "Otomatik reddet: ${if (on) "açık" else "kapalı"} · eşik %$minRate · Martı kabul oranı " +
            (if (rate in 0..100 && rateAt > 0L) "%$rate (okuma ${((now - rateAt).coerceAtLeast(0L) / 60_000)} dk önce)" else "okunmadı") +
            " · okumadan beri kaçan $missedSinceRead · otomatik ret $rejectsSinceRead"
}

/**
 * Martı teklif kartındaki reddet (X) düğmesi YAPIYLA bulunur (115 ağaç dökümü, 13–17.12): yazısı / açıklaması / kimliği
 * yoktur; kartın sağ üst köşesine yapışık, kare (tam ekranda 101×101 px), hemen sonraki kardeşi ücrettir ("₺230").
 * Kartın üstü içeriğe göre değişir (768…971), sabit koordinat güvenilmez. Pencere geçiş animasyonunda sınırlar
 * tutarsızdır (16.12 03:55:58: kart [108,893,1004,1789], X [889,892,990,993]): o zaman basılmaz.
 * Aday tam BİR değilse ya da şartlardan biri tutmuyorsa basılmaz.
 */
object RejectButton {
    /** Erişilebilirlik düğümünün saf kopyası. [ref]: gerçek düğüm (servis doldurur; seçici bakmaz). */
    class Node(
        val text: String?, val desc: String?, val clickable: Boolean,
        val l: Int, val t: Int, val r: Int, val b: Int,
        val children: List<Node> = emptyList(), val enabled: Boolean = true, val ref: Any? = null,
    ) {
        val label: String get() = (text?.trim().takeUnless { it.isNullOrEmpty() } ?: desc?.trim()).orEmpty()
        val blank: Boolean get() = text.isNullOrBlank() && desc.isNullOrBlank()
        val w: Int get() = r - l
        val h: Int get() = b - t
        fun bounds(): String = "[$l,$t,$r,$b]"
    }

    /** [node] doluysa basılacak düğüm; değilse [why] basılmama sebebi. */
    class Result(val node: Node?, val card: Node?, val why: String?)

    const val MAX_SIDE = 160
    const val EDGE_TOL = 6
    const val MIN_RATIO = 0.75
    const val MAX_RATIO = 1.33

    /**
     * 17.12 incelemesi: "kopya ile basış arasında ağaç değişti mi" denetimi aynı düğümün önbellekteki alanlarını
     * yeniden okuyordu (refresh yok): hiçbir zaman tetiklenmezdi. Servis düğümü YENİLER (refresh) ve yenilenen hâlini
     * buraya verir: seçilen adayla her alanı aynı olmalı, yoksa basılmaz.
     */
    fun unchanged(picked: Node, fresh: Node): Boolean =
        fresh.clickable && fresh.enabled && fresh.blank && fresh.children.isEmpty() && picked.children.isEmpty() &&
            fresh.l == picked.l && fresh.t == picked.t && fresh.r == picked.r && fresh.b == picked.b

    private fun no(why: String, card: Node? = null) = Result(null, card, why)

    private fun isFare(n: Node) = n.label.startsWith("₺")

    fun find(root: Node, screenW: Int, screenH: Int): Result {
        // Kök tam ekran olmalı: geçiş animasyonunda sınırlar ölçekli / kaymış gelir
        if (screenW <= 0 || screenH <= 0 || root.l != 0 || root.t != 0 || root.r != screenW || root.b != screenH)
            return no("Martı penceresi tam ekran değil ${root.bounds()} (ekran ${screenW}×$screenH)")
        val all = ArrayList<Pair<Node, Node?>>()   // düğüm → ebeveyn
        fun walk(n: Node, parent: Node?, depth: Int) {
            if (depth > 60 || all.size > 3000) return
            all += n to parent
            n.children.forEach { walk(it, n, depth + 1) }
        }
        walk(root, null, 0)
        val accepts = all.filter { (n, _) -> OfferParser.isAcceptLabel(n.text.orEmpty()) || OfferParser.isAcceptLabel(n.desc.orEmpty()) }
        if (accepts.size != 1) return no("Kabul et düğmesi ${accepts.size} adet")
        val accept = accepts[0].first
        val cards = all.filter { (n, p) -> p != null && isFare(n) }.map { it.second!! }.distinct()
        if (cards.size != 1) return no("ücret kartı ${cards.size} adet")
        val card = cards[0]
        if (card === root || card.l < root.l || card.t < root.t || card.r > root.r || card.b > root.b || card.w <= 0 || card.h <= 0)
            return no("kart sınırları tutarsız ${card.bounds()}", card)
        if (accept.t < card.b - EDGE_TOL) return no("Kabul et düğmesi kartın altında değil ${accept.bounds()}", card)
        // Kartın doğrudan çocukları arasında yazısız, çocuksuz, tıklanabilir TEK düğüm
        val loose = card.children.filter { it.clickable && it.blank && it.children.isEmpty() }
        if (loose.size != 1) return no("yazısız tıklanabilir aday ${loose.size} adet", card)
        val x = loose[0]
        val ratio = if (x.h > 0) x.w.toDouble() / x.h else 0.0
        val next = card.children.getOrNull(card.children.indexOf(x) + 1)
        return when {
            !x.enabled -> no("aday pasif ${x.bounds()}", card)
            x.w !in 1..MAX_SIDE || x.h !in 1..MAX_SIDE -> no("aday küçük değil ${x.bounds()}", card)
            ratio < MIN_RATIO || ratio > MAX_RATIO -> no("aday kare değil ${x.bounds()}", card)
            kotlin.math.abs(x.r - card.r) > EDGE_TOL || kotlin.math.abs(x.t - card.t) > EDGE_TOL ->
                no("aday kartın sağ üst köşesinde değil ${x.bounds()} · kart ${card.bounds()}", card)
            next == null || !isFare(next) -> no("adaydan sonraki kardeş ücret değil", card)
            else -> Result(x, card, null)
        }
    }
}

/**
 * X'e basınca Martı'nın ne yaptığı hiç gözlenmedi (kayıtlarda örnek yok): basıştan sonra ekran izlenir. Teklif kalkıp
 * bilinen ana ekran / harita geldiyse "reddedildi"; teklif duruyorsa ya da daha önce görülmemiş bir yazı (onay, sebep
 * listesi, uyarı) çıktıysa hiçbir şeye basılmaz ve otomatik ret o oturum için kapatılır.
 */
object RejectCheck {
    enum class Outcome { GONE, STILL, UNKNOWN, UNREADABLE }

    class Result(val outcome: Outcome, val fresh: List<String> = emptyList())

    /**
     * [after]: şimdiki Martı yazıları. [offerTexts]: basış anındaki teklif ekranı. [idleSeen]: bu oturumda iş yokken
     * Martı'nın boş ekranlarında görülmüş yazılar. Teklif kalktı sayılması için ekran boş ekran olmalı VE üstünde daha
     * önce görülmemiş hiçbir yazı bulunmamalı (dönen "Yolcu aranıyor" başlığı ve "talep artık geçerli değil" şeridi hariç).
     */
    fun check(after: List<String>, offerTexts: List<String>, idleSeen: Set<String>): Result {
        if (after.isEmpty()) return Result(Outcome.UNREADABLE)
        if (OfferParser.isOfferScreen(after)) return Result(Outcome.STILL)
        val fresh = after.map { it.trim() }.filter { s ->
            s.isNotEmpty() && s !in idleSeen && s !in offerTexts &&
                !MartiScreen.isSearching(listOf(s)) && !MartiScreen.isRequestGone(listOf(s))
        }.distinct()
        if (!MartiScreen.isIdle(after) || fresh.isNotEmpty()) return Result(Outcome.UNKNOWN, fresh)
        return Result(Outcome.GONE)
    }

    /** [idleSeen] kümesi sınırsız büyümesin. */
    const val MAX_SEEN = 400
}
