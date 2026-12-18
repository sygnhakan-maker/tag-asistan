package com.hakan.tagasistan

/**
 * 16.12 sabah kayıtlarından (04:22, 04:52, 05:18; v0.9.42) çıkan kararlar. Hepsi saftır (Android'e dokunmaz) ve birim
 * testlidir; işi yapan taraf [MartiAccessibilityService]'tedir.
 */

/**
 * 16.12 kaydı (04:56:50): Martı "talepleri kabul etmemen sebebiyle durumun meşgule çekildi" dedi; selfie olmadığı için
 * asistan sessiz kaldı, sürücü 11 dk Meşgul kaldı. Selfie dışı Meşgul cezasında sesli uyarı + araç kartı + perde notu.
 * Otomatik Müsait'e alma YOK (karar sürücünün).
 */
object MartiPenalty {
    const val SPEECH = "Martı seni Meşgul'e çekti, teklifler kabul edilmedi. Müsait olmak için perdeye bas."
    const val CARD = "Martı seni Meşgul'e çekti (teklifler kabul edilmedi) · Müsait için perdeye bas"
    const val NOTE = "Martı seni Meşgul'e çekti · Müsait için perdeye bas"

    /**
     * Uyarılsın mı? [BusyWatch] ile aynı sınırlar (vardiya açık, uyku / temizlik yok, sürücü Meşgul'e kendi basmadı,
     * [BusyWatch.REPEAT_MS]'de bir). Martı'nın kendi yazısı olduğu için "az önce Martı'ya dokundu" burada engel değildir.
     */
    fun warn(busyByDriverAt: Long, shiftActive: Boolean, sleeping: Boolean, cleaning: Boolean, lastWarnAt: Long, now: Long): Boolean =
        shiftActive && !sleeping && !cleaning && busyByDriverAt == 0L &&
            (lastWarnAt == 0L || now - lastWarnAt > BusyWatch.REPEAT_MS)
}

/**
 * 16.12 kaydı (04:45×2, 04:47, 04:56×2 → 04:56:50 ceza): ardışık kabul edilmeyen teklifler Martı'nın Meşgul cezasına
 * yol açtı. Son kabulden / Müsait'e geçişten beri kabul edilmeyen (geçilen, reddedilen, süresi dolan) teklifler sayılır;
 * [WARN_AT]. kabul edilmeyen tekliften sonra bir kez uyarılır. Kabulde ya da Meşgul'de sıfırlanır. Martı'da hiçbir şeye
 * basılmaz (perdenin REDDET'i de Martı'da bir şeye basmaz).
 */
data class MissStreak(val missed: Int = 0, val warned: Boolean = false, val lastSeq: Long = 0L) {
    /**
     * Teklif kabul edilmeden bitti. Aynı teklif iki kez sayılmaz ([seq]: teklifin sıra numarası; aynı ücret / km ile
     * yeniden sunulan teklif (04:45:31 ve 04:45:51) ayrı sayılır). Dönen ikinci değer: şimdi uyarılsın mı.
     */
    fun onMissed(seq: Long): Pair<MissStreak, Boolean> {
        if (seq > 0L && seq == lastSeq) return this to false
        val n = copy(missed = missed + 1, lastSeq = seq)
        return if (!warned && n.missed >= WARN_AT) n.copy(warned = true) to true else n to false
    }

    companion object {
        const val WARN_AT = 4
        const val SPEECH = "Bir teklif daha geçersen Martı seni Meşgul'e çekebilir."
        val RESET = MissStreak()
    }
}

/**
 * 16.12 kaydı (04:19:17): makul teklif ilk kez %60 geçmişken görüldü, sabit 3 sn bekleme yüzünden teklif kabulden
 * 0,1 sn önce kapandı. Bekleme teklifin kalan süresine göre kısalır; eşikler ve karar değişmez.
 *
 * Süre ölçümü (16.12 01:13–05:18 kayıtları, 24 teklif): %-8'den %96-98'e tipik 9,2-9,4 sn (≈88 ms / yüzde, -8→100
 * ≈ 9,5 sn). Geç görülen tekliflerde ekrandaki yüzde gerçeğin gerisinde kalıyor: 04:19 teklifi %60'ta görüldü, 3,1 sn
 * sonra kapandı (≈77 ms / yüzde), 04:23 teklifinde %15→%61 69 ms / yüzde. Kalan süre temkinli hesaplanır ([MS_PER_PCT]).
 */
object AcceptTiming {
    /** Yüzde başına süre (temkinli: ölçülen en kısa değer civarı; kalan süre olduğundan az sayılır). */
    const val MS_PER_PCT = 70L
    /** Kabul, teklif kapanmadan en az bu kadar önce basılır. */
    const val MARGIN_MS = 1200L
    /**
     * 16.12 kaydı (inceleme): eski 300 ms alt sınır ve "kalan < 1,5 sn ise hemen bas" kuralı iptal penceresini kaldırıyordu
     * (REDDET'e / baloncuğa basacak zaman kalmıyor, bekleme [AutoAccept.TAP_GRACE_MS]'den kısa). Bekleme eskisi gibi en az
     * 1 sn'dir; teklif o sürede kapanırsa kabul edilmez (güvenli taraf).
     */
    const val MIN_DELAY_MS = 1000L

    private val pctRe = Regex("""(-?\d{1,3})\s*%\s*,?\s*Kabul et\s*$""", RegexOption.IGNORE_CASE)

    /** Kabul düğmesindeki geri sayım yüzdesi ("-8%, Kabul et" → -8, "60%, Kabul et" → 60). Yoksa null. */
    fun timerPct(texts: List<String>): Int? = texts.firstNotNullOfOrNull { t ->
        pctRe.find(t.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -20..100 }
    }

    /**
     * Kayda yazılan yüzde: 0–100'e sıkıştırılır.
     * 18.12 kaydı (v0.9.79 taraması): Martı düğmede "-8%" gösterince kayıtta "teklif süresi %-8" çıkıyordu. Yalnız yazı
     * düzeltildi; bekleme hesabı ([remainingMs], [delayMs]) okunan ham değerle aynen sürer.
     */
    fun shownPct(pct: Int): Int = pct.coerceIn(0, 100)

    /** Teklifin kapanmasına kalan tahmini süre (ms). */
    fun remainingMs(pct: Int): Long = ((100 - pct).coerceAtLeast(0)) * MS_PER_PCT

    /**
     * Otomatik kabul beklemesi. [settingMs]: sürücünün ayarı (1-10 sn). Yüzde okunamazsa ayar aynen kullanılır.
     * min(ayar, kalan − [MARGIN_MS]), en az [MIN_DELAY_MS] (hiçbir zaman hemen basılmaz: iptal penceresi kalır).
     */
    fun delayMs(settingMs: Long, pct: Int?): Long {
        if (pct == null) return settingMs
        val left = remainingMs(pct)
        return minOf(settingMs, left - MARGIN_MS).coerceAtLeast(MIN_DELAY_MS)
    }
}

/**
 * 16.12 kayıtları (04:00:57 ve 04:31:13): sohbette yazısız bir öğe (yalnız saat görünen satır) rozeti artırdı, "yolcu
 * yazdı" sayıldı, yaklaşma mesajından sonra bekleme ve arama atlandı. Rozet artışı artık yalnız adaydır: sohbet okunup
 * yeni bir yolcu satırı bulunursa yolcu yazmış sayılır. Aday bekledikçe otomatik arama yapılmaz (güvenli taraf).
 */
object BadgeCandidate {
    enum class Result { NONE, FOUND, NOT_FOUND, UNREAD, LATER }

    /**
     * Sohbet okuması bitti: aday ne oldu?
     *  - [candidateAt] 0: aday yok (NONE).
     *  - Aday okuma başladıktan ([readStartAt]) sonra geldi: bir sonraki okumaya kalır (LATER).
     *  - Adaydan sonra yolcu satırı görüldü ([rowSeenAt]: yolcu mesajı / sohbette görülen yeni satır): FOUND.
     *  - Sohbet ekranı bu okumada hiç görülmedi ([chatSeenAt]): okunamadı, aday kalır (UNREAD, arama yapılmaz).
     *  - Aksi hâlde: NOT_FOUND (aday silinir, bekleme / arama normal sürer).
     */
    fun resolve(candidateAt: Long, readStartAt: Long, chatSeenAt: Long, rowSeenAt: Long): Result = when {
        candidateAt <= 0L -> Result.NONE
        rowSeenAt >= candidateAt -> Result.FOUND
        candidateAt > readStartAt -> Result.LATER
        chatSeenAt < readStartAt -> Result.UNREAD
        else -> Result.NOT_FOUND
    }

    /** Otomatik arama için "yolcu yazdı" anı: bekleyen aday da sayılır (aramadan hemen önceki rozet kontrolü dahil). */
    fun callBlockAt(passengerMsgAt: Long, candidateAt: Long): Long = maxOf(passengerMsgAt, candidateAt)

    /**
     * 16.12 kaydı (inceleme): aday FOUND ile doğrulandığında "yolcu yazdı" anı rozetin arttığı andır. Bildirimle önceden
     * gelmiş aynı yazı (NOTIFIED satır) [lastPassengerMsgAt]'i güncellemiyordu; aday silinince cevap beklemesi dolup yazan
     * yolcu aranıyordu. FOUND dışında değişmez.
     */
    fun passengerMsgAtAfter(result: Result, passengerMsgAt: Long, candidateAt: Long): Long =
        if (result == Result.FOUND) maxOf(passengerMsgAt, candidateAt) else passengerMsgAt
}

/** 16.12 kaydı (04:12:14): selfie yüz kontrolünde ekran görüntüsü hata 3 ile düştü (aralık çok kısa), tekrar yoktu. */
object ShotRetry {
    /** AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT */
    const val INTERVAL_SHORT = 3
    const val DELAY_MS = 1200L

    fun retry(errorCode: Int, retried: Boolean): Boolean = errorCode == INTERVAL_SHORT && !retried
}
