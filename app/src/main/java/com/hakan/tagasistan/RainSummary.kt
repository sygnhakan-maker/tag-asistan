package com.hakan.tagasistan

/**
 * Yağış tahmininden kısa cümle çıkarır. Android'e bağlı değildir.
 * [times]: epoch ms (15 dk ya da 1 saatlik dilimler, artan), [mm]: dilimdeki yağış (mm), [prob]: olasılık % (yoksa null)
 */
object RainSummary {
    private const val WET = 0.1   // mm: bu değerin üstü "yağıyor"

    data class Result(val rainingNow: Boolean, val line: String, val next: String = "")

    fun summarize(now: Long, times: List<Long>, mm: List<Double>, prob: List<Int?>, fmt: (Long) -> String): Result {
        if (times.isEmpty()) return Result(false, "")
        val idxNow = times.indexOfLast { it <= now }.coerceAtLeast(0)
        val wetNow = (mm.getOrNull(idxNow) ?: 0.0) > WET
        if (wetNow) {
            val stop = (idxNow + 1 until times.size).firstOrNull { (mm.getOrNull(it) ?: 0.0) <= WET }
            if (stop == null) return Result(true, "Yağmur uzun sürecek")
            val again = (stop + 1 until times.size).firstOrNull { wet(mm, prob, it) }
            return Result(true, "Yağmur ${at(fmt(times[stop]))} diner",
                again?.let { "Sonra ${at(fmt(times[it]))} yeniden" + probTxt(prob, it) } ?: "")
        }
        val start = (idxNow + 1 until times.size).firstOrNull { wet(mm, prob, it) }
            ?: return Result(false, "Yağış beklenmiyor")
        val end = (start + 1 until times.size).firstOrNull { (mm.getOrNull(it) ?: 0.0) <= WET && (prob.getOrNull(it) ?: 0) < 50 }
        return Result(false, "Yağmur ${at(fmt(times[start]))} başlar" + probTxt(prob, start),
            end?.let { "${at(fmt(times[it]))} biter" } ?: "")
    }

    /** "22:40" → "22:40'ta", "23:15" → "23:15'te", "21:00" → "21:00'de" */
    fun at(hhmm: String): String {
        val h = hhmm.substringBefore(":").toIntOrNull() ?: return hhmm
        val m = hhmm.substringAfter(":").toIntOrNull() ?: 0
        val n = if (m != 0) m else h
        val key = if (n == 0) 0 else if (n % 10 != 0) n % 10 else n % 100
        val suf = when (key) {
            1, 2, 7, 8, 20, 50, 80 -> "de"   // bir, iki, yedi, sekiz, yirmi, elli, seksen
            3, 4, 5, 70 -> "te"              // üç, dört, beş, yetmiş
            40, 60 -> "ta"                   // kırk, altmış
            else -> "da"                     // sıfır, altı, dokuz, on, otuz, doksan
        }
        return "$hhmm'$suf"
    }

    private fun wet(mm: List<Double>, prob: List<Int?>, i: Int): Boolean {
        val p = prob.getOrNull(i)
        val m = mm.getOrNull(i) ?: 0.0
        return m > WET && (p == null || p >= 40)
    }

    private fun probTxt(prob: List<Int?>, i: Int) = prob.getOrNull(i)?.let { " (%$it)" } ?: ""
}
