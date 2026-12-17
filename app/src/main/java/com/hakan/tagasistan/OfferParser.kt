package com.hakan.tagasistan

import kotlin.math.roundToInt

/** Ekrandan okunan bir iş teklifi. */
data class Offer(
    val fareTl: Double,
    val pickupKm: Double?,
    val tripKm: Double?,
    val pickupMin: Int? = null,
    val tripMin: Int? = null,
    val bonusTl: Double = 0.0,
) {
    /** Yolcudan alınacak tutar (bonus Martı yakıt bakiyesine yüklenir). */
    val passengerTl: Double get() = fareTl - bonusTl
    val totalKm: Double get() = (pickupKm ?: 0.0) + (tripKm ?: 0.0)
    val totalMin: Int? get() =
        if (pickupMin == null && tripMin == null) null else (pickupMin ?: 0) + (tripMin ?: 0)
}

data class Verdict(
    val offer: Offer,
    val tlPerKm: Double,
    val netPerKm: Double,
    val fuelTl: Double,
    val packageTl: Double,
    val netTl: Double,
    val tlPerHour: Double?,
    val level: Level,
    val pickupTooFar: Boolean,
    /** Hesapta kullanılan km: GPS'ten öğrenilen oranla düzeltilmiş teklif km'si (oran yoksa teklifin kendisi). */
    val realKm: Double = offer.totalKm,
) {
    enum class Level { GOOD, OK, BAD }

    fun label(): String = when (level) {
        Level.GOOD -> "Kârlı iş"
        Level.OK -> "Makul iş"
        Level.BAD -> "Zarar iş"
    }

    /** Kısa sesli uyarı: önce karar, sonra km başı kazanç. */
    fun speech(queued: Boolean = false): String {
        val sb = StringBuilder(speechHead(queued))
        if (pickupTooFar && offer.pickupKm != null) {
            // 17.12 kaydı (15:45:07): 4,2 km (sınır 4) "Yolcu 4 kilometre uzakta" diye okundu, sınırın içinde sanıldı.
            // Sınır aşımında mesafe ondalığıyla söylenir.
            sb.append(" Yolcu ${spokenDistanceExact(offer.pickupKm)} uzakta.")
        }
        return sb.toString()
    }

    /** Sesli uyarının başı: "[Sıradaki. ]Kârlı iş. Kilometre başı net 33 lira." (yolcu uzaklığı eklenmeden). */
    fun speechHead(queued: Boolean = false): String {
        val sb = StringBuilder()
        if (queued) sb.append("Sıradaki. ")
        sb.append(label()).append(". ")
        // 16.12 kaydı (03:21): sınıf nete göre verildiği hâlde brüt söyleniyordu ("Zarar iş. Kilometre başı 25 lira",
        // net 20). Artık net söylenir; eşikler değişmedi.
        sb.append("Kilometre başı net ${netPerKm.roundToInt()} lira.")
        return sb.toString()
    }

    /** Km, GPS'ten öğrenilen oranla anlamlı ölçüde (100 m'den fazla) değişti mi? */
    val kmAdjusted: Boolean get() = kotlin.math.abs(realKm - offer.totalKm) >= 0.1

    fun summary(): String {
        val hour = tlPerHour?.let { " · ~${roundTo10(it)} TL/saat" } ?: ""
        val real = if (kmAdjusted) " (gerçek ~${fmtKm(realKm)})" else ""
        return "${offer.fareTl.roundToInt()} TL · ${fmtKm(offer.totalKm)} km$real · " +
            "${tlPerKm.roundToInt()} TL/km (net ${netPerKm.roundToInt()})$hour · net ~${netTl.roundToInt()} TL · " +
            label().uppercase(java.util.Locale("tr", "TR"))
    }

    companion object {
        fun fmtKm(km: Double): String {
            val r = (km * 10).roundToInt() / 10.0
            return if (r == r.toLong().toDouble()) r.toLong().toString()
            else r.toString().replace('.', ',')
        }

        /** Konuşmak için: 1 km altı metre (yüzlüğe yuvarlı), üstü tam km. */
        fun spokenDistance(km: Double): String =
            if (km < 1.0) "${((km * 1000) / 100).roundToInt() * 100} metre"
            else "${km.roundToInt()} kilometre"

        /** Sınırla karşılaştırılan mesafe: ondalığıyla ("4,2 kilometre"); 1 km altı yine metre. */
        fun spokenDistanceExact(km: Double): String =
            if (km < 1.0) spokenDistance(km) else "${fmtKm(km)} kilometre"

        fun roundTo10(v: Double): Int = ((v / 10).roundToInt()) * 10
    }
}

/**
 * Martı TAG Sürücü teklif ekranı (v2.48) şöyle görünür:
 *   "Sana Özel" | "₺506" | "(₺50 Uzak eşleşme bonusu dahil)" | "Eko" | "4.86" |
 *   "12 dk (10.7 km) uzaklıkta" | "ÇEKMEKÖY, Saray Caddesi" |
 *   "26 dk (14 km) uzaklıkta" | "ÜMRANİYE, ..." | "-8%, Kabul et"
 * (v2.48.3'te buton yazısının başında geri sayım yüzdesi var.)
 * İlk "uzaklıkta" satırı yolcuya, ikincisi varış noktasına olan mesafedir.
 */
object OfferParser {

    // Tek başına duran tutar: "₺506", "₺1.250", "₺312,50", "506 ₺", "506 TL"
    private val fareOnly = Regex("""^\s*(?:₺\s*([\d.]+)(?:,(\d{1,2}))?|([\d.]+)(?:,(\d{1,2}))?\s*(?:₺|TL))\s*$""")

    // "12 dk (10.7 km) uzaklıkta", "3 dk (850 m) uzaklıkta"
    // Uzun yolda "1 sa 5 dk (62 km)" ya da "1 sa (60 km)" de gelebilir.
    private val leg = Regex("""((?:\d+\s*sa(?:at)?\s*)?(?:\d+\s*dk)?)\s*\(\s*(\d+(?:[.,]\d+)?)\s*(km|m)\s*\)""", RegexOption.IGNORE_CASE)
    private val hoursRe = Regex("""(\d+)\s*sa""", RegexOption.IGNORE_CASE)
    private val minsRe = Regex("""(\d+)\s*dk""", RegexOption.IGNORE_CASE)

    /** "1 sa 5 dk" → 65, "12 dk" → 12, süre yoksa null. */
    fun minutesOf(s: String): Int? {
        val hrs = hoursRe.find(s)?.groupValues?.get(1)?.toIntOrNull()
        val min = minsRe.find(s)?.groupValues?.get(1)?.toIntOrNull()
        if (hrs == null && min == null) return null
        return (hrs ?: 0) * 60 + (min ?: 0)
    }

    // "(₺50 Uzak eşleşme bonusu dahil)"
    private val bonus = Regex("""₺\s*([\d.]+)\s*[^|]*bonus""", RegexOption.IGNORE_CASE)

    private val dotDecimal = Regex("""^(\d+)\.(\d{1,2})$""")

    /** "1.250" → 1250, "312" + "50" → 312,5, "312.50" → 312,5. Okunamazsa null. */
    private fun toNumber(intPart: String, frac: String?): Double? {
        if (frac.isNullOrEmpty()) dotDecimal.find(intPart)?.let { m ->
            return "${m.groupValues[1]}.${m.groupValues[2]}".toDoubleOrNull()
        }
        val whole = intPart.replace(".", "").toDoubleOrNull() ?: return null
        return if (frac.isNullOrEmpty()) whole else whole + (("0.$frac").toDoubleOrNull() ?: 0.0)
    }

    // Martı v2.48.3 butonu süre çubuğuyla birlikte okunuyor: "-8%, Kabul et", "27%, Kabul et".
    // "Kabul ettiğin çağrıları..." gibi uyarılar eşleşmesin diye sonda olmalı.
    private val acceptLabel = Regex("""(?:^|[,\s])Kabul et\s*$""", RegexOption.IGNORE_CASE)

    fun isAcceptLabel(t: String): Boolean = acceptLabel.containsMatchIn(t.trim())

    /** Bu ekran bir iş teklifi mi? */
    fun isOfferScreen(texts: List<String>): Boolean {
        val hasAccept = texts.any { isAcceptLabel(it) }
        val legs = texts.count { it.contains("uzaklıkta", ignoreCase = true) }
        return hasAccept && legs >= 1
    }

    /** Ekrandaki yazılardan teklif çıkarır. Teklif ekranı değilse null. */
    fun parse(texts: List<String>): Offer? {
        if (!isOfferScreen(texts)) return null

        val fare = texts.firstNotNullOfOrNull { t ->
            fareOnly.find(t)?.let { m ->
                if (m.groupValues[1].isNotEmpty()) toNumber(m.groupValues[1], m.groupValues[2])
                else toNumber(m.groupValues[3], m.groupValues[4])
            }?.takeIf { it in 20.0..10000.0 }
        } ?: return null

        val legs = texts.flatMap { t -> leg.findAll(t).toList() }.mapNotNull { m ->
            val mins = minutesOf(m.groupValues[1]) ?: return@mapNotNull null
            val v = m.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
            val km = if (m.groupValues[3].equals("m", ignoreCase = true)) v / 1000.0 else v
            mins to km
        }
        if (legs.isEmpty()) return null

        val bonusTl = texts.firstNotNullOfOrNull { t ->
            bonus.find(t)?.groupValues?.get(1)?.replace(".", "")?.toDoubleOrNull()
        }?.takeIf { it < fare } ?: 0.0

        return if (legs.size >= 2) {
            Offer(fare, legs[0].second, legs[1].second, legs[0].first, legs[1].first, bonusTl)
        } else {
            Offer(fare, null, legs[0].second, null, legs[0].first, bonusTl)
        }
    }

    /** Arama ekranındaki numara: "+90 850 307 8247" → "+908503078247" */
    fun findDialNumber(texts: List<String>): String? {
        // Ekranda birden çok numara olabilir (son aramalar, rehber). Martı'nın 0850 hattını öne al.
        val found = ArrayList<String>()
        for (t in texts) {
            val digits = t.replace(" ", "").replace("-", "").replace("(", "").replace(")", "")
            val m = Regex("""(\+90|0)(\d{10})""").find(digits) ?: continue
            found += m.groupValues[2]
        }
        val pick = found.firstOrNull { it == Chat.last10(Chat.MARTI_LINE) }
            ?: found.firstOrNull { it.startsWith("850") } ?: found.firstOrNull() ?: return null
        return "+90$pick"
    }

    /** Teklifin km başı neti: ücret/km − yakıt/km. Martı paket payı burada düşülmez (v0.9.76). */
    fun netPerKm(perKm: Double, fuelPerKm: Double): Double = perKm - fuelPerKm

    fun evaluate(offer: Offer, p: Prefs): Verdict {
        // Teklifteki km, geçmiş işlerde GPS'in ölçtüğüne göre düzeltilir (yeterli iş yoksa aynen kalır)
        val total = p.kmFactors.adjust(offer.pickupKm, offer.tripKm).coerceAtLeast(0.1)
        val perKm = offer.fareTl / total
        val fuel = total * p.fuelTlPerKm
        // v0.9.76 (sürücü isteği, 17.12): iş değerlendirilirken Martı paket payı sayılmaz, yalnız yakıt düşülür.
        // Paket günün kazancında bir kez, bütün olarak düşülür ([Earnings]); eşikler (makul / kârlı) değişmedi.
        val pkg = 0.0
        val netPerKm = netPerKm(perKm, p.fuelTlPerKm.toDouble())
        val perHour = offer.totalMin?.takeIf { it > 0 }?.let { offer.fareTl / it * 60.0 }
        val level = when {
            netPerKm >= p.goodNetPerKm -> Verdict.Level.GOOD
            netPerKm >= p.minNetPerKm -> Verdict.Level.OK
            else -> Verdict.Level.BAD
        }
        val far = (offer.pickupKm ?: 0.0) > p.maxPickupKm
        return Verdict(offer, perKm, netPerKm, fuel, pkg, offer.fareTl - fuel - pkg, perHour, level, far, total)
    }
}
