package com.hakan.tagasistan

/**
 * 17.12 akşam kaydı (v0.9.62/64, 201418) kararları. Hepsi saftır ve birim testlidir ([Fix1712lTest]); işi yapan taraf
 * [MartiAccessibilityService] ve [Expenses]'tir.
 */

/**
 * 17.12 kaydı: 19:15:57 navigasyon "14 dk · 6,3 km", 19:25:03 Android Auto koptu, 19:25:24 "Varıştaysan Bitir'e bas.
 * Nakit 348 lira al." (yolculuğun 9,5. dk'sı; Martı "Varışa Az Kaldı"yı 19:36:16'da gösterdi, Bitir 19:39:10). Araç
 * kopması, koptuğu anda varışa yakın görünmüyorsa varış işareti sayılmaz.
 */
object CarLostArrival {
    /** Nav başından kopmaya kadar geçen süre, toplam tahmini sürenin en az bu oranı olmalı. */
    const val ETA_SHARE = 0.8
    /** Haritalar'ın son okuduğu kalan mesafe bunun altındaysa varışa yakın sayılır (km). */
    const val NEAR_KM = 0.5

    /**
     * Araç [lostAt]'ta koptu; bu kopma varış işareti olabilir mi? [legFrom]: bacağın başladığı an (yolcu alındı / son
     * durak onaylandı); [etaMin]/[km]/[readAt]: Haritalar'ın son okuması (bacaktan önceyse yok sayılır).
     * Haritalar'dan hiç okuma yoksa eski davranış sürer (tek işaret odur); hatırlatma yine de işi harcamaz.
     */
    fun plausible(lostAt: Long, legFrom: Long, etaMin: Int?, km: Double?, readAt: Long): Boolean {
        if (lostAt <= 0L) return false
        val fresh = readAt > 0L && readAt > legFrom
        if (!fresh || (etaMin == null && km == null)) return true
        if (km != null && km < NEAR_KM) return true
        if (etaMin == null) return false
        // Toplam tahmini süre = okumaya kadar geçen + okumadaki kalan süre
        val totalMs = (readAt - legFrom) + etaMin * 60_000L
        return lostAt - legFrom >= ETA_SHARE * totalMs
    }
}

/**
 * 17.12 kaydı: 19:39:12 iş "Nakit 348" bitti, 19:40:13 "₺400.0 · bir işle eşleşmedi". Yolcu yukarı yuvarlayıp havale
 * attı ama esnek aralık yalnız sürmekte olan işe uygulanıyordu; Bitir'e basılınca iş bitmiş sayıldı ve ±1 TL kuralına
 * düştü. Son [RECENT_MS] içinde biten, ödemesi eşleşmemiş işe de aynı esnek aralık uygulanır.
 */
object LateTransfer {
    const val RECENT_MS = 20 * 60_000L

    /** Sürmekte olan işteki esnek aralık (yolcu 230 yerine 250 atabilir). */
    fun flexFits(fare: Double, amount: Double): Boolean = fare > 0 && amount >= fare - 5 && amount <= fare * 1.25 + 5

    data class Done(val accepted: Long, val fare: Double, val ended: Long)

    /** Son [RECENT_MS]'de biten, ödenmemiş işlerden esnek aralığa uyan en son biteni (kabul anı) ya da null. */
    fun match(amount: Double, now: Long, jobs: List<Done>, paid: Set<Long>): Long? =
        jobs.filter { it.accepted !in paid && it.ended > 0L && now - it.ended in 0..RECENT_MS && flexFits(it.fare, amount) }
            .maxByOrNull { it.ended }?.accepted
}

/**
 * 17.12 kaydı (18:53:34, 19:13:56): araç Bluetooth'u açıkken asistan Hoparlör'e bastı, görüşme arabadan telefonun
 * hoparlörüne geçti. Araç ya da araç/kulaklık Bluetooth'u bağlıyken ses olduğu yerde bırakılır.
 */
object CallAudio {
    fun keepInCar(carConnected: Boolean?, btOn: Boolean?): Boolean = carConnected == true || btOn == true

    /** Arama başlatılırken hoparlör istensin mi (araç bağlıyken hayır). */
    fun startOnSpeaker(callRoute: Int, carConnected: Boolean?): Boolean = callRoute == 0 && carConnected != true
}
