package com.hakan.tagasistan

import kotlin.math.roundToInt

/**
 * 16.12 akşam kaydı (18:38–19:29, v0.9.46) kararları. Hepsi saftır (Android'e dokunmaz) ve birim testlidir; işi yapan
 * taraf [MartiAccessibilityService], [KeepAwakeService] ve [ShiftResumeReceiver]'dır.
 */

/**
 * 16.12 kaydı: 18:38:33 vardiya başladı, 18:40:50 güncellemeyle (v0.9.46) süreç yeniden başladı. [Tracker.shiftActive]
 * canlı kayıttan açık geldi ama vardiya servisi ([KeepAwakeService.running]) başlamadı: 19:00:14 "Otomatik kabul
 * yapılmadı: vardiya kapalı", iş kartı açılmadı, arama süzgeci 24 dk kapalı kaldı. Böyle yarım vardiya, servis sürücü
 * başlatması sayılmadan (Martı açılmaz, Müsait'e geçilmez) sürdürülür. Uykuda (temizlik modu) sürdürülmez.
 */
object ShiftResume {
    /** Vardiya kaydı açık, servis kapalı, uyku yok: servis sürdürülmeli. */
    fun needed(shiftActive: Boolean, running: Boolean, sleeping: Boolean): Boolean = shiftActive && !running && !sleeping

    /**
     * Teklif anında iş kartı açılsın mı: servis açıksa her zamanki gibi; servis kapalı ama vardiya kaydı açıksa (iki değer
     * çelişiyor, sürdürme henüz yetişmedi) yine açılır. Otomatik kabul kuralı değişmez (yalnız kart).
     */
    fun cardShift(shiftActive: Boolean, running: Boolean, sleeping: Boolean): Boolean = running || needed(shiftActive, running, sleeping)

    const val LOG = "Güncelleme sonrası sürdürüldü"
}

/**
 * 16.12 kaydı (19:20:40 "Varışa Az Kaldı!", iş 19:29'da hâlâ açıktı): varış aşamasında Bitir hatırlatması yoktu.
 * Üç işaretten biri görülünce işte BİR KEZ ses + araç kartı: Martı'nın "Varışa Az Kaldı" yazısından [NEAR_DELAY_MS]
 * sonra, Haritalar'ın varış saatinden [ETA_GRACE_MS] sonra ya da yolcu alındıktan sonra araç bağlantısı koptuysa.
 * Bitir'e asistan ASLA kendiliğinden basmaz; yalnız hatırlatır.
 */
object FinishRemind {
    const val NEAR_DELAY_MS = 60_000L
    const val WHY_CAR = "araç bağlantısı koptu"
    const val ETA_GRACE_MS = 3 * 60_000L
    /**
     * 16.12 kaydı (sağlamlaştırma): kısa Android Auto kesintisi yolculuk ortasında hatırlatmayı harcıyordu. Kopma ancak
     * bu kadar sürerse (arada yeniden bağlanmadıysa) varış işareti sayılır.
     */
    const val CAR_LOST_MIN_MS = 20_000L

    /**
     * Araç kopması izleyicisi: [lostAt] (0 = kopuk değil), [wasConnected] son bilinen durum, [connected] şimdiki
     * ([Car.connected], null = bilinmiyor). Yeni lostAt döner: bağlıyken kopunca o an, yeniden bağlanınca 0 (sıfırlanır).
     */
    fun trackCarLost(lostAt: Long, wasConnected: Boolean?, connected: Boolean?, now: Long): Long = when {
        connected == true -> 0L
        connected == false && wasConnected == true && lostAt == 0L -> now
        else -> lostAt
    }

    /** Kopma [CAR_LOST_MIN_MS] boyunca sürdü mü (yalnız o zaman hatırlatma işareti; [due]'nun carLostAt'ı). */
    fun carLostSignal(lostAt: Long, now: Long): Long = if (lostAt > 0L && now - lostAt >= CAR_LOST_MIN_MS) lostAt else 0L

    /** Martı'nın varışa yaklaşınca gösterdiği yazı. */
    fun isNearDropoff(t: List<String>) = t.any { it.contains("Varışa Az Kaldı", true) }

    /**
     * Hatırlatma şimdi mi (sebep) yoksa değil mi (null)? [dropoff]: yolcu araçta; [pendingStop]: çok duraklı işte onaylanmamış
     * durak var (Bitir henüz yok); [done]: bu işte hatırlatıldı; [nearSeenAt]: "Varışa Az Kaldı" ilk görüldüğü an;
     * [etaArriveAt]: Haritalar'ın son okunan varış anı (yolcu alındıktan sonra okunmuşsa); [carLostAt]: yolcu alındıktan
     * sonra araç bağlantısının koptuğu an (0 = kopmadı).
     */
    fun due(dropoff: Boolean, pendingStop: Boolean, done: Boolean, nearSeenAt: Long, etaArriveAt: Long, carLostAt: Long, now: Long): String? {
        if (!dropoff || pendingStop || done) return null
        return when {
            nearSeenAt > 0L && now - nearSeenAt >= NEAR_DELAY_MS -> "Martı 'Varışa Az Kaldı' dedi"
            etaArriveAt > 0L && now - etaArriveAt >= ETA_GRACE_MS -> "Haritalar'ın varış saatinden 3 dk geçti"
            carLostAt > 0L -> WHY_CAR
            else -> null
        }
    }

    /** Haritalar'ın son okunan kalan süresinden varış anı (okuma yolcu alındıktan önceyse 0). */
    fun etaArriveAt(etaMin: Int?, readAt: Long, pickedUpAt: Long): Long =
        if (etaMin == null || readAt <= 0L || readAt <= pickedUpAt) 0L else readAt + etaMin * 60_000L

    /**
     * 16.12 kaydı (çok duraklı iş): Haritalar okuması bu andan sonraysa geçerli. Son durak onaylandıysa ([stopPassedAt])
     * ara bacağın varış süresi son varış sanılmasın diye o an, değilse yolcunun alındığı an.
     */
    fun legFrom(pickedUpAt: Long, stopPassedAt: Long): Long = maxOf(pickedUpAt, stopPassedAt)

    /**
     * Hatırlatma yazısı; nakit işte (mevcut ödeme bilgisinden) tutar eklenir.
     * 17.12 kaydı (13:54:45 ₺600 "13:05 işinin ödemesi (havale)", 14:01:00 "Nakit 575 lira al."): bu işe havale
     * eşleşmişse ([bankAmount], PAYMENTS'ta job == işin kabul anı) nakit tutarı söylenmez. Tutar ücretle tam (±1 TL)
     * tutmuyorsa eşleşme kesin değildir: iki ihtimal de söylenir. Yalnız söz değişir; ödeme kaydı ve eşleştirme aynı.
     */
    /**
     * 17.12 kaydı (22:24:41): yolcu ücreti yukarı yuvarlayıp havale etti (487 → 500). Tutar ücretten az değil, en çok
     * [ROUND_UP_MAX] TL fazla ve 10'un katı ise yuvarlama sayılır (söz kesin değildir, bkz. [text]). Ödeme kaydı / eşleştirme değişmez.
     */
    const val ROUND_UP_MAX = 50.0
    fun roundedUp(fare: Double, bank: Double): Boolean =
        fare > 0 && bank >= fare && bank - fare <= ROUND_UP_MAX && bank.roundToInt() % 10 == 0 && kotlin.math.abs(bank - bank.roundToInt()) < 0.01

    fun text(payMethod: String?, fare: Double?, bankAmount: Double? = null): String {
        val cash = payMethod?.contains("Nakit", true) == true
        if (bankAmount != null && bankAmount > 0) {
            val b = bankAmount.roundToInt()
            // 17.12 kaydı (22:24:41, ₺500 havale / 487 TL iş): Payments havaleyi bu işe yuvarlanmış eşleşmeyle bağlamıştı
            // ([LateTransfer.flexFits]); ±1 TL eşiği yüzünden "bu işin olabilir, nakit 487 al" denildi (çift tahsilat riski).
            // 17.12 kaydı (inceleme): eşleştirme sezgisel olduğundan (başka yolcunun geç havalesi de bağlanabilir) yuvarlanmış
            // tutarda söz kesin değildir: nakit tutarı söylenmez (çift tahsilat yok), "Nakit alma" da denmez (kayıp yok); yolcuya sorulur.
            val exact = fare != null && fare > 0 && kotlin.math.abs(fare - bankAmount) <= 1.0
            return when {
                // 17.12 kaydı (21:39:10): tutar ücretle tam tutarken de "bu işin gibi" diye çekingen söyleniyordu
                exact -> "Varıştaysan Bitir'e bas. Bu işin havalesi geldi, $b lira. Nakit alma."
                cash && fare != null && roundedUp(fare, bankAmount) -> "Varıştaysan Bitir'e bas. Havaleyle $b lira geldi, büyük ihtimalle bu işin, ücret yuvarlanmış. Yolcuya sor, havale yaptıysa nakit alma."
                !cash || fare == null || fare <= 0 -> "Varıştaysan Bitir'e bas. Havaleyle $b lira geldi, bu işin gibi. Yolcu havale yaptıysa nakit alma."
                else -> "Varıştaysan Bitir'e bas. Havaleyle $b lira geldi, bu işin olabilir. Yolcu havale yapmadıysa nakit ${fare.roundToInt()} lira al."
            }
        }
        return "Varıştaysan Bitir'e bas" + if (cash && fare != null && fare > 0) ". Nakit ${fare.roundToInt()} lira al." else "."
    }
}

/**
 * 16.12 kaydı (sağlamlaştırma): Martı giriş ekranı sesli uyarısı vardiya kapalıyken de çalıyordu (sürücü Martı'ya kendisi
 * girerken ya da vardiya dışında). Ses yalnız vardiya açıkken; kayıt ve perde davranışı değişmez.
 */
object LoginAlert {
    fun speak(shiftActive: Boolean, running: Boolean): Boolean = shiftActive || running
}
