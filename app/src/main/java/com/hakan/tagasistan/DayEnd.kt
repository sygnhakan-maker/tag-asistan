package com.hakan.tagasistan

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * v0.9.85 "Gün sonu özeti"nin saf modeli (taslak çerçeve 9a): [Finance.End] → ekranda yazılacak sözler ve çubuklar.
 * Rakamlar [Finance.Day]'den gelir (ana ekran, perde ve baloncukla aynı net); burada yalnız biçimlenir.
 * Android'e dokunmaz; ekran [DayEndScreen].
 */
object DayEnd {
    private val tr = Locale("tr", "TR")

    data class Model(
        /** "17 Aralık Perşembe · 09:10 – 18:12" */
        val sub: String,
        val netLabel: String, val net: String, val netBad: Boolean,
        /** "Hedef ₺2.500 aşıldı · +₺140" / "Hedef ₺2.500 · ₺360 kaldı" / "Günlük hedef yok" */
        val targetLine: String, val targetMet: Boolean,
        /** Halka: yüzde yazısı ("%106"; hedef yoksa "—") ve 0–1 doluluk. */
        val pct: String, val progress: Float,
        /** Etiket → değer (sağa hizalı). */
        val rows: List<Pair<String, String>>,
        /** Saat saat iş neti çubukları (0–1) ve en iyi saatin sırası (yoksa -1). */
        val bars: List<Float>, val peak: Int,
        val axisFrom: String, val axisMid: String, val axisTo: String,
        /** "Yakıt ₺800 · Martı ₺120 düşüldü" */
        val foot: String,
        val open: Boolean, val shiftOn: Boolean,
    )

    fun money(v: Double): String = Earnings.money(v)
    /** Kuruşlu tutar (bakiye): "₺20.262,50". */
    fun money2(v: Double): String = (if (v < -0.004) "−₺" else "₺") + String.format(tr, "%,.2f", abs(v))
    /** "9 sa 02 dk" */
    fun duration(min: Long): String = "${min / 60} sa ${String.format(tr, "%02d", min % 60)} dk"

    /**
     * Günün işlerini saat dilimlerine toplar: ilk dilim [from]'un saati, son dilim [to]'nun saati (en çok 24 dilim; gün
     * daha uzunsa son 24 saat). Dönen: (ilk dilimin saati 0–23, dilim başına toplam iş neti).
     */
    fun hourly(jobs: List<Pair<Long, Double>>, from: Long, to: Long, zone: TimeZone = TimeZone.getDefault()): Pair<Int, List<Double>> {
        val hourMs = 3_600_000L
        fun floor(t: Long) = Calendar.getInstance(zone).apply {
            timeInMillis = t; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val last = floor(maxOf(to, from, jobs.maxOfOrNull { it.first } ?: from))
        var first = floor(from)
        if (last - first >= 24 * hourMs) first = last - 23 * hourMs
        val n = ((last - first) / hourMs).toInt() + 1
        val out = DoubleArray(n)
        for ((at, net) in jobs) {
            val i = ((floor(at) - first) / hourMs).toInt()
            if (at >= first && i in 0 until n) out[i] += net
        }
        val h0 = Calendar.getInstance(zone).apply { timeInMillis = first }.get(Calendar.HOUR_OF_DAY)
        return h0 to out.toList()
    }

    fun of(e: Finance.End, zone: TimeZone = TimeZone.getDefault()): Model {
        val d = e.day; val t = e.totals
        fun fmt(p: String) = SimpleDateFormat(p, tr).apply { timeZone = zone }
        val sub = fmt("d MMMM EEEE").format(Date(e.from)) + " · " + fmt("HH:mm").format(Date(e.from)) + " – " +
            fmt("HH:mm").format(Date(e.to)) + if (e.shiftOn) " (sürüyor)" else ""
        val met = d.target > 0 && d.net >= d.target
        val targetLine = when {
            d.target <= 0 -> "Günlük hedef yok"
            met && d.net - d.target >= 0.5 -> "Hedef ${money(d.target)} aşıldı · +${money(d.net - d.target)}"
            met -> "Hedef ${money(d.target)} tuttu"
            else -> "Hedef ${money(d.target)} · ${money(d.remaining)} kaldı"
        }
        val rows = listOf(
            "İş" to d.jobs.toString(),
            "Brüt" to money(d.gross),
            "Saatlik ortalama net" to if (t.onlineMin > 0) "${money(d.netPerHour)} /sa" else "—",
            "Çevrim içi" to if (t.onlineMin > 0) duration(t.onlineMin) else "—",
            "Enpara bakiyesi" to (d.balance?.let { money2(it) } ?: "girilmedi"),
        )
        val (h0, nets) = hourly(e.jobs, e.from, e.to, zone)
        val top = nets.maxOrNull()?.takeIf { it > 0.5 }
        val peak = if (top == null) -1 else nets.indexOf(top)
        val bars = nets.map { v -> if (top == null || v <= 0.0) 0f else (v / top).toFloat().coerceIn(0.04f, 1f) }
        fun hh(i: Int) = String.format(tr, "%02d", (h0 + i) % 24)
        val axisMid = if (peak < 0) "saatlik iş neti" else "saatlik iş neti · en iyi ${hh(peak)}–${hh(peak + 1)}, ${money(nets[peak])}"
        val cuts = listOfNotNull(
            "Yakıt ${money(t.fuelBurned)}",
            "Martı ${money(t.martiShare)}",
            t.other.takeIf { it >= 0.5 }?.let { "diğer ${money(it)}" },
        )
        val foot = if (t.cost < 0.5) "Düşülen gider yok" else cuts.joinToString(" · ") + " düşüldü"
        return Model(
            sub, if (e.open) "Bugün net" else "Son gün net", money(d.net), d.net.roundToInt() < 0,
            targetLine, met, d.pct?.let { "%$it" } ?: "—", d.progress ?: 0f,
            rows, bars, peak, hh(0), axisMid, hh(nets.size - 1), foot, e.open, e.shiftOn,
        )
    }
}
