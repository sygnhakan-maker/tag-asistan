package com.hakan.tagasistan

import kotlin.math.roundToInt

/**
 * Otomatik kabulün kuralları: hepsi sürücünün Ayarlar > Kabul sayfasında yazdığı değerlerden gelir.
 * Kural yalnız "kabul et" der; şüphede (mesafe okunamadı, çoklu durak) kabul etmez, karar sürücüye kalır.
 *
 * 15.12 kaydı: "yolcu en fazla 4 km" ayarı yalnız sesli uyarıda kullanılıyordu; yolcusu 5,6 ve 6,3 km uzaktaki
 * işler otomatik kabul edildi. Artık her sınır kabulde de uygulanır.
 */
object AutoAccept {

    data class Rules(
        /** Kârlı işleri otomatik kabul et. */
        val good: Boolean = true,
        /** Makul işleri otomatik kabul et. */
        val ok: Boolean = false,
        /** Yolcu en fazla bu kadar km uzakta (0 = sınır yok). */
        val maxPickupKm: Double = 3.0,
        /** Yolculuk (yolcuyla gidilecek yol) en az / en fazla km (0 = sınır yok). */
        val minTripKm: Double = 0.0,
        val maxTripKm: Double = 0.0,
        /** Toplam yol (yolcuya + yolcuyla) en fazla km (0 = sınır yok). */
        val maxTotalKm: Double = 0.0,
        /** Ücret en az (TL, 0 = sınır yok). */
        val minFare: Double = 0.0,
        /** Yakıt düşülünce cebe kalan en az (TL, 0 = sınır yok). */
        val minNetTl: Double = 0.0,
        /** Net TL/km en az (0 = yalnız kârlı / makul eşiği). */
        val minNetPerKm: Double = 0.0,
        /** Yolculuk sürerken gelen sıradaki işler. */
        val queued: Boolean = false,
    )

    /**
     * Kabul edilmemesinin sebebi (sürücüye ve kayda yazılır); kabul edilecekse null.
     * [subJob]: onaylı (ya da sıraya alınmış) abone işi açık.
     */
    fun reject(v: Verdict, r: Rules, queued: Boolean, multiStop: Boolean, subJob: Boolean = false): String? {
        val o = v.offer
        return when {
            // 18.12 kaydı: abone işi onaylıyken (sıraya alınmış olsa da) Martı'nın sıradaki işi otomatik kabul ediliyordu;
            // abone ekilir ya da Martı işi iptal edilir. Abone işi açıkken hiçbir teklif otomatik kabul edilmez (karar sürücüde).
            subJob -> "abone işi bekliyor"
            multiStop -> "çoklu durak (mesafe belirsiz)"
            queued && !r.queued -> "sıradaki iş (ayar kapalı)"
            v.level == Verdict.Level.BAD -> "zarar iş"
            v.level == Verdict.Level.OK && !r.ok -> "makul iş (yalnız kârlılar otomatik)"
            v.level == Verdict.Level.GOOD && !r.good -> "kârlı işler otomatik değil"
            r.maxPickupKm > 0 && o.pickupKm == null -> "yolcunun uzaklığı okunamadı"
            r.maxPickupKm > 0 && o.pickupKm!! > r.maxPickupKm -> "yolcu ${km(o.pickupKm)} km uzakta (sınır ${km(r.maxPickupKm)})"
            r.minTripKm > 0 && (o.tripKm ?: 0.0) < r.minTripKm -> "yolculuk ${km(o.tripKm ?: 0.0)} km (en az ${km(r.minTripKm)})"
            r.maxTripKm > 0 && (o.tripKm ?: Double.MAX_VALUE) > r.maxTripKm ->
                "yolculuk ${o.tripKm?.let { km(it) } ?: "?"} km (en fazla ${km(r.maxTripKm)})"
            r.maxTotalKm > 0 && v.realKm > r.maxTotalKm -> "toplam ${km(v.realKm)} km (en fazla ${km(r.maxTotalKm)})"
            r.minFare > 0 && o.fareTl < r.minFare -> "ücret ₺${o.fareTl.roundToInt()} (en az ₺${r.minFare.roundToInt()})"
            r.minNetTl > 0 && v.netTl < r.minNetTl -> "net ₺${v.netTl.roundToInt()} (en az ₺${r.minNetTl.roundToInt()})"
            r.minNetPerKm > 0 && v.netPerKm < r.minNetPerKm ->
                "net ${v.netPerKm.roundToInt()} TL/km (en az ${r.minNetPerKm.roundToInt()})"
            else -> null
        }
    }

    /** Kart açıldıktan (ya da kabul kurulduktan) sonra bu süre içinde başlayan baloncuk dokunuşu iptal sayılmaz. */
    const val TAP_GRACE_MS = 700L

    /**
     * Baloncuğa dokunuş bekleyen otomatik kabulü iptal etsin mi?
     * 16.12 00:44:11 kaydı: teklif gelmeden başlamış bir dokunuş (tek dokunuş 280 ms gecikmeyle işlenir) kabul
     * kurulduktan sonra işlendi ve kabulü iptal etti. Dokunuş, kabul kurulmadan ya da kart göründükten sonraki
     * ilk [TAP_GRACE_MS] içinde başlamışsa sürücünün bilinçli kararı sayılmaz.
     * [cardOpenedAt]: iş kartının açıldığı an (açılmadıysa 0 ya da daha eski bir an; o zaman kabulün kurulduğu an esas).
     */
    fun tapCancels(tapDownAt: Long, acceptSetAt: Long, cardOpenedAt: Long, graceMs: Long = TAP_GRACE_MS): Boolean {
        if (tapDownAt <= 0L || tapDownAt < acceptSetAt) return false
        val visibleAt = maxOf(acceptSetAt, cardOpenedAt)
        return tapDownAt - visibleAt >= graceMs
    }

    /** Ayarlar sayfasındaki özet: "Kârlı · yolcu ≤3 km · yolculuk 2–15 km · ücret ≥₺200". */
    fun describe(r: Rules): String {
        val kinds = listOfNotNull("kârlı".takeIf { r.good }, "makul".takeIf { r.ok }).joinToString(" + ").ifBlank { "hiçbir iş" }
        val parts = mutableListOf(kinds.replaceFirstChar { it.uppercase() })
        if (r.maxPickupKm > 0) parts += "yolcu ≤${km(r.maxPickupKm)} km"
        if (r.minTripKm > 0 || r.maxTripKm > 0) parts += "yolculuk " + when {
            r.minTripKm > 0 && r.maxTripKm > 0 -> "${km(r.minTripKm)}–${km(r.maxTripKm)} km"
            r.minTripKm > 0 -> "≥${km(r.minTripKm)} km"
            else -> "≤${km(r.maxTripKm)} km"
        }
        if (r.maxTotalKm > 0) parts += "toplam ≤${km(r.maxTotalKm)} km"
        if (r.minFare > 0) parts += "ücret ≥₺${r.minFare.roundToInt()}"
        if (r.minNetTl > 0) parts += "net ≥₺${r.minNetTl.roundToInt()}"
        if (r.minNetPerKm > 0) parts += "net ≥${r.minNetPerKm.roundToInt()} TL/km"
        parts += if (r.queued) "sıradakiler dahil" else "sıradakiler hariç"
        return parts.joinToString(" · ")
    }

    private fun km(v: Double) = Verdict.fmtKm(v)
}
