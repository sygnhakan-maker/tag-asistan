package com.hakan.tagasistan

/**
 * Söylenen 4 haneli kodu rakama çevirir. Android'e bağlı değildir.
 *  "1705", "17 05", "bir yedi sıfır beş", "on yedi sıfır beş", "bin yedi yüz beş" → "1705"
 */
object CodeWords {
    private val units = mapOf(
        "bir" to 1, "iki" to 2, "üç" to 3, "uc" to 3, "dört" to 4, "dort" to 4, "beş" to 5, "bes" to 5,
        "altı" to 6, "alti" to 6, "yedi" to 7, "sekiz" to 8, "dokuz" to 9,
    )
    private val tens = mapOf(
        "on" to 10, "yirmi" to 20, "otuz" to 30, "kırk" to 40, "kirk" to 40, "elli" to 50,
        "altmış" to 60, "altmis" to 60, "yetmiş" to 70, "yetmis" to 70, "seksen" to 80, "doksan" to 90,
    )
    private val zeros = setOf("sıfır", "sifir", "0")

    private enum class Last { NONE, UNIT, TENS, HUNDRED, THOUSAND }

    /** Tüm rakamları sırayla döner (4'ten fazla/az olabilir). */
    fun digits(spoken: String): String {
        val tr = java.util.Locale("tr", "TR")
        val tokens = spoken.lowercase(tr)
            .replace(Regex("""[^\p{L}\d]+"""), " ")
            .trim().split(" ").filter { it.isNotBlank() }
        val out = StringBuilder()
        var v = 0
        var last = Last.NONE
        fun flush() {
            if (last != Last.NONE) out.append(v)
            v = 0; last = Last.NONE
        }
        for (tok in tokens) {
            when {
                tok.all { it.isDigit() } -> { flush(); out.append(tok) }
                tok in zeros -> { flush(); out.append('0') }
                units.containsKey(tok) -> {
                    val u = units.getValue(tok)
                    if (last == Last.UNIT) flush()
                    v += u; last = Last.UNIT
                }
                tens.containsKey(tok) -> {
                    if (last == Last.UNIT || last == Last.TENS) flush()
                    v += tens.getValue(tok); last = Last.TENS
                }
                tok == "yüz" || tok == "yuz" -> {
                    v = when (last) {
                        Last.NONE -> 100
                        Last.UNIT -> v - v % 10 + (v % 10) * 100
                        Last.THOUSAND -> v + 100
                        else -> { flush(); 100 }
                    }
                    last = Last.HUNDRED
                }
                tok == "bin" -> {
                    v = if (last == Last.NONE) 1000 else v * 1000
                    last = Last.THOUSAND
                }
                else -> { /* "kod", "şifre" gibi kelimeler: atla */ }
            }
        }
        flush()
        return out.toString()
    }

    /** Tanıma sonuçlarından ilk 4 haneli kodu bulur. */
    fun code(alternatives: List<String>): String? =
        alternatives.asSequence().map { digits(it) }.firstOrNull { it.length == 4 }
}
