package com.hakan.tagasistan

/**
 * Banka bildirimlerini anlar. Android'e bağlı değildir.
 * Örnekler (Enpara, 12.12.2026):
 *  - "Vadesiz TL hesabınıza bağlı 9732 ile biten Encard'ınızla 12/12/2026 tarihinde GUZLE PETROL URUNLERI SA
 *     ISTANBUL TR firmasında 115,00 TL tutarında harcama yapıldı."           → kart harcaması
 *  - "12/12/2026 tarihinde vadesiz TL hesabınızdan <Ad Soyad> adlı alıcıya 3,000.00 TL tutarında
 *     para transferi (FAST) yapıldı. İşlem sonrası hesap bakiyesi: 6,184.50 TL" → giden transfer
 *  - Gelen para: "... hesabınıza ... adlı göndericiden/kişiden ... TL ... gelmiştir / yapıldı" gibi.
 */
object BankParser {
    enum class Type { IN, OUT_CARD, OUT_TRANSFER, OWN_DEPOSIT, REFUND, UNKNOWN }

    // 18.12 kaydı (v0.9.79 taraması): kart iadesi "gelen para" sayılıp tutarı tutan işe havale diye eşleşebiliyordu.
    // İade ayrı türdür: yolcu ödemesi sayılmaz, işle eşleşmez.
    private val refundRe = Regex("""(?<!\p{L})iade""")
    private val cardWords = listOf("harcama", "firmasında", "kart", "encard", "üye işyeri", "işyerinden", "alışveriş")

    /** Kart iadesi mi: "iade" sözü + kart / harcama / işyeri bağlamı (gönderenin adında "iade" geçmesi yetmez). */
    fun isRefund(low: String): Boolean = refundRe.containsMatchIn(low) && cardWords.any { low.contains(it) }

    /** [balance]: bildirimde yazıyorsa işlem sonrası hesap bakiyesi ([balance]); hesap defteri mutabakatı için. */
    data class Tx(val type: Type, val amount: Double?, val party: String?, val balance: Double? = null)

    private val tr = java.util.Locale("tr", "TR")

    /** "3,000.00" "115,00" "1.234,56" "250" "1.250" → sayı */
    fun number(s: String): Double? {
        val t = s.trim()
        val lastDot = t.lastIndexOf('.')
        val lastComma = t.lastIndexOf(',')
        val normalized = when {
            lastDot >= 0 && lastComma >= 0 -> {
                if (lastDot > lastComma) t.replace(",", "")                 // 3,000.00
                else t.replace(".", "").replace(',', '.')                    // 1.234,56
            }
            lastComma >= 0 -> {
                val decimals = t.length - lastComma - 1
                if (decimals == 3 && t.count { it == ',' } >= 1 && t.length > 4) t.replace(",", "")   // 3,000
                else t.replace(',', '.')                                        // 115,00
            }
            lastDot >= 0 -> {
                val decimals = t.length - lastDot - 1
                if (decimals == 3) t.replace(".", "") else t                    // 1.250 / 12.5
            }
            else -> t
        }
        return normalized.toDoubleOrNull()
    }

    private val amountBeforeTutar = Regex("""([\d.,]+)\s*(?:TL|₺)\s*tutar""", RegexOption.IGNORE_CASE)
    private val amountAny = Regex("""(?:₺\s*([\d.,]*\d)|([\d.,]*\d)\s*(?:TL|₺))""", RegexOption.IGNORE_CASE)

    fun amount(raw: String): Double? {
        amountBeforeTutar.find(raw)?.let { return number(it.groupValues[1]) }
        // bakiye tutarını almamak için "bakiye" geçen kısmı kes
        val cut = raw.split(Regex("""(?i)bakiye""")).first()
        val m = amountAny.find(cut) ?: return null
        return number(m.groupValues[1].ifEmpty { m.groupValues[2] })
    }

    // 18.12 kaydı: "İşlem sonrası hesap bakiyesi: 6,184.50 TL" bilerek atılıyordu; hesap defteri ([Ledger]) bununla
    // kendi bakiyesini sınar. Kayda ve perdeye yine yazılmaz ([Recorder.mask], [CoverNotices.cutBalance]).
    private val balanceRe = Regex("""bakiye(?:si|niz)?\s*:?\s*(?:₺\s*)?(-?[\d.,]*\d)""", RegexOption.IGNORE_CASE)

    /** Bildirimdeki işlem sonrası bakiye (yoksa null). */
    fun balance(raw: String): Double? = balanceRe.find(raw)?.let { m ->
        val v = m.groupValues[1]
        if (v.startsWith("-")) number(v.drop(1))?.let { -it } else number(v)
    }

    fun parse(raw: String): Tx = classify(raw).let { it.copy(balance = balance(raw)) }

    private fun classify(raw: String): Tx {
        val low = raw.lowercase(tr)
        val amount = amount(raw)

        if (isRefund(low)) return Tx(Type.REFUND, amount, merchant(raw))
        // Kart harcaması (Encard ile ... firmasında ... harcama yapıldı)
        if (low.contains("harcama") || (low.contains("firmasında") && low.contains("kart"))) {
            return Tx(Type.OUT_CARD, amount, merchant(raw))
        }
        // ATM'den kendi hesabına para yatırma: yolcu ödemesi değildir
        if (low.contains("para yatırma") || (low.contains("atm") && low.contains("yatır"))) {
            return Tx(Type.OWN_DEPOSIT, amount, null)
        }
        val outgoing = low.contains("hesabınızdan") || low.contains("adlı alıcıya") || low.contains("gönderildi") ||
            low.contains("ödemeniz") || low.contains("çekildi") || low.contains("çekim")
        val transferWord = low.contains("transfer") || low.contains("havale") || low.contains("eft") ||
            low.contains("fast") || low.contains("para")
        if (outgoing && !low.contains("hesabınıza")) {
            return Tx(Type.OUT_TRANSFER, amount, between(raw, "hesabınızdan", "adlı alıcıya")?.let { cleanName(it) })
        }
        val incoming = low.contains("gelmiştir") || low.contains("gelen") || low.contains("para geldi") ||
            low.contains("göndericiden") || low.contains("adlı kişiden") || low.contains("tarafından") ||
            low.contains("yatırıldı") || low.contains("hesabınıza geçti") ||
            (Regex("""hesabınıza(?!\s+bağlı)""").containsMatchIn(low) && transferWord)
        if (incoming) return Tx(Type.IN, amount, sender(raw))
        return Tx(Type.UNKNOWN, amount, null)
    }

    private fun merchant(raw: String): String? {
        val m = Regex("""tarihinde\s+(.+?)\s+firmasında""", RegexOption.IGNORE_CASE).find(raw)
        return m?.groupValues?.get(1)?.trim()
    }

    private fun sender(raw: String): String? {
        val m = Regex("""([\p{L} .]+?)\s+(?:adlı göndericiden|adlı kişiden|tarafından|adlı gönderici)""", RegexOption.IGNORE_CASE).find(raw)
        return m?.groupValues?.get(1)?.let { cleanName(it) }
    }

    private fun between(raw: String, a: String, b: String): String? {
        val i = raw.indexOf(a, ignoreCase = true)
        val j = raw.indexOf(b, ignoreCase = true)
        return if (i >= 0 && j > i) raw.substring(i + a.length, j) else null
    }

    private fun cleanName(s: String) = s.split(" ").filter { it.isNotBlank() }
        .dropWhile { w -> w.lowercase(tr) in setOf("vadesiz", "tl", "hesabınıza", "hesabınızdan", "tarihinde") || w.contains("/") }
        .joinToString(" ").trim().takeIf { it.isNotBlank() }
}
