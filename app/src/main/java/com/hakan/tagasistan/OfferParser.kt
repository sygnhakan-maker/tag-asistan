package com.hakan.tagasistan

import kotlin.math.roundToInt

/** Ekrandan okunan bir iş teklifi. */
data class Offer(
    val fareTl: Double,
    val pickupKm: Double?,
    val tripKm: Double?,
    val phone: String?,
) {
    val totalKm: Double get() = (pickupKm ?: 0.0) + (tripKm ?: 0.0)
}

data class Verdict(
    val offer: Offer,
    val tlPerKm: Double,
    val fuelTl: Double,
    val netTl: Double,
    val level: Level,
    val pickupTooFar: Boolean,
) {
    enum class Level { GOOD, OK, BAD }

    /** Sesli okunacak cümle. */
    fun speech(): String {
        val sb = StringBuilder()
        sb.append("${offer.fareTl.roundToInt()} lira, ")
        sb.append("toplam ${fmtKm(offer.totalKm)} kilometre, ")
        sb.append("kilometresi ${tlPerKm.roundToInt()} lira. ")
        sb.append(
            when (level) {
                Level.GOOD -> "Çok iyi."
                Level.OK -> "Uygun."
                Level.BAD -> "Değmez."
            }
        )
        if (pickupTooFar && offer.pickupKm != null) {
            sb.append(" Dikkat, yolcu ${fmtKm(offer.pickupKm)} kilometre uzakta.")
        }
        return sb.toString()
    }

    fun summary(): String =
        "${offer.fareTl.roundToInt()} TL · ${fmtKm(offer.totalKm)} km · " +
            "${tlPerKm.roundToInt()} TL/km · net ~${netTl.roundToInt()} TL · " +
            when (level) {
                Level.GOOD -> "ÇOK İYİ"
                Level.OK -> "UYGUN"
                Level.BAD -> "DEĞMEZ"
            }

    companion object {
        fun fmtKm(km: Double): String {
            val r = (km * 10).roundToInt() / 10.0
            return if (r == r.toLong().toDouble()) r.toLong().toString()
            else r.toString().replace('.', ',')
        }
    }
}

object OfferParser {

    // "312 TL", "312,50 TL", "1.250 TL", "₺312", "312 ₺"
    private val tlAfter = Regex("""(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d{1,2}))?\s*(?:TL|₺)""", RegexOption.IGNORE_CASE)
    private val tlBefore = Regex("""₺\s*(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d{1,2}))?""")

    // "4,2 km", "4.2 km", "12 km"
    private val km = Regex("""(\d+(?:[.,]\d+)?)\s*km\b""", RegexOption.IGNORE_CASE)

    // "850 m" (metre) -> km
    private val meters = Regex("""(?<![\d.,])(\d{2,4})\s*m\b""")

    // Türkiye cep numarası: 05xx xxx xx xx, +90 5xx ...
    private val phone = Regex("""(?:\+?90[\s-]?)?0?(5\d{2})[\s-]?(\d{3})[\s-]?(\d{2})[\s-]?(\d{2})""")

    private fun toNumber(intPart: String, frac: String?): Double {
        val whole = intPart.replace(".", "").toDouble()
        return if (frac.isNullOrEmpty()) whole else whole + ("0.$frac").toDouble()
    }

    /** Ekrandaki yazılardan teklif çıkarır. Ücret ve en az bir mesafe yoksa null. */
    fun parse(texts: List<String>): Offer? {
        val joined = texts.joinToString(" | ")

        val fares = mutableListOf<Double>()
        tlAfter.findAll(joined).forEach { fares += toNumber(it.groupValues[1], it.groupValues[2]) }
        tlBefore.findAll(joined).forEach { fares += toNumber(it.groupValues[1], it.groupValues[2]) }
        // Mantıksız tutarları ele (ör. bakiye, haftalık kazanç)
        val fare = fares.filter { it in 50.0..5000.0 }.maxOrNull() ?: return null

        val dists = mutableListOf<Double>()
        km.findAll(joined).forEach { dists += it.groupValues[1].replace(',', '.').toDouble() }
        if (dists.isEmpty()) {
            meters.findAll(joined).forEach { dists += it.groupValues[1].toDouble() / 1000.0 }
        } else {
            meters.findAll(joined).forEach { dists.add(0, it.groupValues[1].toDouble() / 1000.0) }
        }
        val clean = dists.filter { it in 0.05..300.0 }
        if (clean.isEmpty()) return null

        // Varsayım: ilk mesafe yolcuya uzaklık, ikincisi yolculuk mesafesi.
        // Tek mesafe varsa onu yolculuk sayarız.
        val pickup: Double?
        val trip: Double?
        if (clean.size >= 2) {
            pickup = clean[0]; trip = clean[1]
        } else {
            pickup = null; trip = clean[0]
        }

        val ph = phone.find(joined)?.let { m ->
            "0" + m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + m.groupValues[4]
        }
        return Offer(fare, pickup, trip, ph)
    }

    fun findPhone(texts: List<String>): String? {
        val m = phone.find(texts.joinToString(" | ")) ?: return null
        return "0" + m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + m.groupValues[4]
    }

    fun evaluate(offer: Offer, p: Prefs): Verdict {
        val total = offer.totalKm.coerceAtLeast(0.1)
        val perKm = offer.fareTl / total
        val fuel = total * p.fuelTlPerKm
        val level = when {
            perKm >= p.goodTlPerKm -> Verdict.Level.GOOD
            perKm >= p.minTlPerKm -> Verdict.Level.OK
            else -> Verdict.Level.BAD
        }
        val far = (offer.pickupKm ?: 0.0) > p.maxPickupKm
        return Verdict(offer, perKm, fuel, offer.fareTl - fuel, level, far)
    }
}
