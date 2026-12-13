package com.hakan.tagasistan

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hakan'ın rota kuralı (Android'e bağlı değil):
 *  - Avrasya Tüneli ve Yavuz Sultan Selim Köprüsü kullanılmaz, ücretli yollardan kaçınılır.
 *  - Yaka değişiyorsa önce 15 Temmuz ya da FSM köprüsünün karşı çıkışına gidilir,
 *    köprü geçilince varışa "ücretli yollardan kaçın" ile devam edilir.
 * Köprüler de Anadolu→Avrupa yönünde ücretli olduğu için ilk bacak kaçınmasız açılır.
 */
object RoutePlan {
    data class Bridge(
        val name: String,
        val euLat: Double, val euLng: Double,   // Avrupa yakası çıkışı
        val asLat: Double, val asLng: Double,   // Anadolu yakası çıkışı
    )

    val TEMMUZ = Bridge("15 Temmuz Şehitler Köprüsü", 41.0530, 29.0180, 41.0440, 29.0560)
    val FSM = Bridge("Fatih Sultan Mehmet Köprüsü", 41.0865, 29.0430, 41.0960, 29.0880)

    /** Boğaz'ın orta hattı (güneyden kuzeye): enlem → boylam. */
    // 13.12 20:23 kaydı: eski çizgi Salacak–Şemsipaşa arasında Üsküdar kıyısına yapışıktı, Harem sahil
    // yolundaki nokta "Avrupa" sayılıp Üsküdar içi işe köprü rotası açıldı. Çizgi suyun ortasına çekildi.
    private val strait = listOf(
        41.005 to 28.993, 41.020 to 28.995, 41.027 to 29.000, 41.035 to 29.008, 41.048 to 29.037,
        41.065 to 29.051, 41.080 to 29.057, 41.092 to 29.061, 41.110 to 29.066,
        41.130 to 29.078, 41.160 to 29.080, 41.185 to 29.100, 41.220 to 29.125,
    )

    /** Konum Anadolu yakasında mı? */
    fun isAsia(lat: Double, lng: Double): Boolean {
        if (lat <= strait.first().first) return lng > 29.0   // Marmara kıyısı: Kadıköy/Üsküdar ↔ Eminönü
        if (lat >= strait.last().first) return lng > strait.last().second
        for (i in 0 until strait.size - 1) {
            val (la1, lo1) = strait[i]; val (la2, lo2) = strait[i + 1]
            if (lat in la1..la2) {
                val f = (lat - la1) / (la2 - la1)
                return lng > lo1 + f * (lo2 - lo1)
            }
        }
        return lng > 29.05
    }

    fun km(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1); val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2) * sin(dLng / 2)
        return r * 2 * atan2(sqrt(a), sqrt(1 - a))
    }

    /**
     * Köprü seçimi: 0 = kısa olan, 1 = hep FSM, 2 = hep 15 Temmuz.
     * Kısa olan: (buradan köprü girişine) + (köprü çıkışından varışa) kuş uçuşu toplamı en az olan.
     */
    fun pickBridge(choice: Int, fromLat: Double, fromLng: Double, toLat: Double, toLng: Double, fromAsia: Boolean): Bridge {
        if (choice == 1) return FSM
        if (choice == 2) return TEMMUZ
        fun cost(b: Bridge): Double {
            val (inLat, inLng) = if (fromAsia) b.asLat to b.asLng else b.euLat to b.euLng
            val (outLat, outLng) = if (fromAsia) b.euLat to b.euLng else b.asLat to b.asLng
            return km(fromLat, fromLng, inLat, inLng) + km(outLat, outLng, toLat, toLng)
        }
        return if (cost(FSM) < cost(TEMMUZ)) FSM else TEMMUZ
    }

    /** Köprünün karşı yakadaki çıkışı (ilk bacağın hedefi). */
    fun exitOf(b: Bridge, fromAsia: Boolean): Pair<Double, Double> =
        if (fromAsia) b.euLat to b.euLng else b.asLat to b.asLng

    /** Adres metninden yaka tahmini (konum yoksa). null = anlaşılamadı. */
    private val asiaDistricts = listOf(
        "ÜSKÜDAR", "KADIKÖY", "ATAŞEHİR", "ÜMRANİYE", "ÇEKMEKÖY", "BEYKOZ", "MALTEPE", "KARTAL",
        "PENDİK", "TUZLA", "SANCAKTEPE", "SULTANBEYLİ", "ŞİLE", "ADALAR",
    )

    private fun norm(s: String) = s.uppercase(java.util.Locale("tr", "TR")).replace('İ', 'I')

    /**
     * Posta kodundan yaka: İstanbul'da 34000–34599 Avrupa, 34660–34999 Anadolu.
     * Haritalar'ın yazdığı tam adreste hep bulunur ("Ak Sk. No:7, Cumhuriyet, 34699 Üsküdar/İstanbul").
     */
    fun isAsiaByZip(addr: String?): Boolean? {
        if (addr.isNullOrBlank()) return null
        val zip = Regex("""(?<!\d)34(\d{3})(?!\d)""").find(addr)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return when (zip) {
            in 0..599 -> false
            in 660..999 -> true
            else -> null
        }
    }

    /** Yazıdan yaka: önce posta kodu, yoksa ilçe adı. null = anlaşılamadı. */
    fun sideOf(addr: String?): Boolean? = isAsiaByZip(addr) ?: isAsiaByAddress(addr)

    fun isAsiaByAddress(addr: String?): Boolean? {
        if (addr.isNullOrBlank()) return null
        // Martı noktasız yazabiliyor ("ATAŞEHIR"): İ/I/ı farkı yok sayılır, ilçe adı tam kelime olmalı
        val words = norm(addr).split(Regex("[^A-ZÇĞÖŞÜ]+")).filter { it.isNotEmpty() }.toSet()
        if (asiaDistricts.any { norm(it) in words }) return true
        return if ("ISTANBUL" in words) false else null
    }
}
