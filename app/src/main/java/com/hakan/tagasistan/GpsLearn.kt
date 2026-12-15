package com.hakan.tagasistan

import kotlin.math.abs
import kotlin.math.floor

/**
 * GPS'ten öğrenilenler. Saf hesap: Android'e dokunmaz, testle sınanır.
 *
 *  - Km düzeltmesi: Martı'nın teklifte yazdığı km ile GPS'in ölçtüğü km'nin oranı (yolcuya ve yolculuk ayrı).
 *    Teklif değerlendirilirken km bu oranla çarpılır; böylece "Uygun" kararı gerçekte gidilen yola göre verilir.
 *  - Gerçek tüketim: yakıt alımlarındaki litre ile vardiyalarda ölçülen km'den L/100 km (yalnız bilgi).
 *  - Bölge: konum yaklaşık 1 km'lik kareye yuvarlanır; hangi bölgede teklif ve iş çıktığı sayılır.
 */
object GpsLearn {
    /** Bu kadar iş birikmeden düzeltme uygulanmaz (oran 1). */
    const val MIN_SAMPLES = 20
    /** Son bu kadar iş dikkate alınır: yol ve trafik alışkanlığı değişirse oran da değişsin. */
    const val WINDOW = 80
    /** Oran bu aralığın dışına çıkmaz: tek tük hatalı ölçüm kararı uçurmasın. */
    const val MIN_FACTOR = 0.85
    const val MAX_FACTOR = 1.35

    /** Biten bir işte teklifte yazan ve GPS'in ölçtüğü km. */
    data class Sample(val offerPickup: Double, val offerTrip: Double, val gpsPickup: Double, val gpsTrip: Double)

    data class Factors(val pickup: Double, val trip: Double, val n: Int) {
        val active: Boolean get() = n >= MIN_SAMPLES
        /** Teklif km'sinin gerçeğe çevrilmişi. Yolcuya gidiş bilinmiyorsa (tek bacak) yolculuk oranı kullanılır. */
        fun adjust(pickupKm: Double?, tripKm: Double?): Double {
            if (!active) return (pickupKm ?: 0.0) + (tripKm ?: 0.0)
            return (pickupKm ?: 0.0) * pickup + (tripKm ?: 0.0) * trip
        }
        /** Ortalama sapma, yüzde: +12 → gerçek yol teklifin %12 fazlası. */
        val tripPercent: Int get() = Math.round((trip - 1.0) * 100).toInt()
        val pickupPercent: Int get() = Math.round((pickup - 1.0) * 100).toInt()

        companion object { val NONE = Factors(1.0, 1.0, 0) }
    }

    fun median(xs: List<Double>): Double {
        if (xs.isEmpty()) return 1.0
        val s = xs.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2.0
    }

    /**
     * Oranları çıkarır. Ölçülemeyen ya da şüpheli işler atılır: kısa bacak (yuvarlama hatası büyür),
     * GPS'in hiç ölçmediği iş, ve teklifin yarısından az ya da iki katından fazla çıkan iş
     * (çoklu durak, tünel, kapanmış GPS).
     */
    fun factors(samples: List<Sample>): Factors {
        val recent = samples.takeLast(WINDOW)
        fun ratios(pairs: List<Pair<Double, Double>>, minOffer: Double) = pairs
            .filter { (offer, gps) -> offer >= minOffer && gps > 0.3 }
            .map { (offer, gps) -> gps / offer }
            .filter { it in 0.5..2.0 }
        val tripR = ratios(recent.map { it.offerTrip to it.gpsTrip }, 1.0)
        val pickR = ratios(recent.map { it.offerPickup to it.gpsPickup }, 0.5)
        val n = tripR.size
        if (n < MIN_SAMPLES) return Factors(1.0, 1.0, n)
        val trip = median(tripR).coerceIn(MIN_FACTOR, MAX_FACTOR)
        // Yolcuya gidiş için yeterli örnek yoksa yolculuk oranı kullanılır
        val pick = if (pickR.size >= MIN_SAMPLES / 2) median(pickR).coerceIn(MIN_FACTOR, MAX_FACTOR) else trip
        return Factors(pick, trip, n)
    }

    // ------------------------------------------------------------ gerçek tüketim

    /** Bir yakıt alımı: zamanı ve litresi. */
    data class Fill(val t: Long, val liters: Double)

    /**
     * İlk alımdan son alıma kadar alınan yakıt (ilk alım hariç: o, önceki yolun yakıtı) ÷ aradaki km × 100.
     * Vardiya dışı sürüş GPS'e girmediği için sonuç üst sınırdır; yalnız bilgi olarak gösterilir.
     * En az 3 alım ve 300 km yoksa null.
     */
    fun consumption(fills: List<Fill>, kmBetween: (Long, Long) -> Double): Double? {
        val f = fills.sortedBy { it.t }
        if (f.size < 3) return null
        val km = kmBetween(f.first().t, f.last().t)
        if (km < 300) return null
        val liters = f.drop(1).sumOf { it.liters }
        val v = liters / km * 100.0
        return v.takeIf { it in 3.0..20.0 }
    }

    // ------------------------------------------------------------ bölge

    /** Bir derece enlem ~111 km: 0,01° ≈ 1,1 km. Konum bu kareye yuvarlanır (adres değil, mahalle düzeyi). */
    const val CELL = 0.01

    fun cellOf(lat: Double, lon: Double): String {
        fun q(v: Double) = floor(v / CELL).toLong()
        return "${q(lat)}:${q(lon)}"
    }

    /** Karenin orta noktası. */
    fun centerOf(cell: String): Pair<Double, Double>? {
        val p = cell.split(":")
        if (p.size != 2) return null
        val a = p[0].toLongOrNull() ?: return null
        val b = p[1].toLongOrNull() ?: return null
        return (a + 0.5) * CELL to (b + 0.5) * CELL
    }

    /** İki kare arası kaba uzaklık (km). */
    fun cellKm(a: String, b: String): Double? {
        val (la, oa) = centerOf(a) ?: return null
        val (lb, ob) = centerOf(b) ?: return null
        val dLat = (la - lb) * 111.0
        val dLon = (oa - ob) * 111.0 * Math.cos(Math.toRadians((la + lb) / 2))
        return Math.sqrt(dLat * dLat + dLon * dLon)
    }

    /** Bir bölgenin sayaçları. */
    data class Zone(val cell: String, val offers: Int, val jobs: Int, val net: Double, val name: String = "")

    /**
     * En iyi bölgeler: en az [minOffers] teklif görülmüş kareler, iş başına ortalama nete ve teklif sıklığına göre.
     * Puan = teklif sayısı × (ortalama net ya da 1). Yeterli veri yoksa boş liste.
     */
    fun bestZones(zones: List<Zone>, minOffers: Int = 5, top: Int = 3): List<Zone> = zones
        .filter { it.offers >= minOffers }
        .sortedByDescending { it.offers * (if (it.jobs > 0) (it.net / it.jobs).coerceAtLeast(1.0) else 1.0) }
        .take(top)

    // ------------------------------------------------------------ GPS boşluğu

    /**
     * GPS uzun süre kesildikten sonra gelen ilk konum: iki nokta arası düz çizgi gerçek yoldan kısadır.
     * 60 sn'den uzun boşlukta düz mesafe yol eğriliği payıyla (×1,25) büyütülür; hız sınırı yine geçerlidir.
     */
    fun gapDistance(straightM: Double, dtSec: Double): Double =
        if (dtSec > 60.0 && straightM > 200.0) straightM * 1.25 else straightM

    /** Neredeyse eşit mi (test ve karşılaştırma için). */
    fun near(a: Double, b: Double, eps: Double = 1e-6) = abs(a - b) < eps
}
