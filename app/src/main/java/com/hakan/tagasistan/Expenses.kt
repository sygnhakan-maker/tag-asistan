package com.hakan.tagasistan

import android.content.Context
import org.json.JSONObject

/**
 * Vardiya sırasındaki harcamalar (yemek, kahve, otopark, köprü...).
 * Kaynaklar: banka (Enpara vb.) harcama bildirimleri ve elle ekleme.
 * Not: "Yakıt" kategorisi raporda ayrıca gösterilir ama nete tekrar eklenmez,
 * çünkü yakıt zaten km × litre fiyatı olarak düşülüyor.
 */
object Expenses {
    val CATEGORIES = listOf("Yemek", "Kahve", "Market", "Otopark", "Köprü/Otoyol", "Yakıt", "Martı", "Diğer")

    private val amountRe = Regex("""(\d{1,3}(?:\.\d{3})*(?:,\d{1,2})?|\d+(?:,\d{1,2})?)\s*(?:TL|₺)""", RegexOption.IGNORE_CASE)
    private val amountRe2 = Regex("""₺\s*(\d{1,3}(?:\.\d{3})*(?:,\d{1,2})?|\d+(?:,\d{1,2})?)""")

    private val spendWords = listOf("harcama", "ödeme yap", "satın", "pos", "çekildi", "çekim", "kartınızdan", "encard")
    private val incomeWords = listOf("gelen", "yatırıldı", "hesabınıza", "gönderdi", "transfer geldi", "para geldi")

    private val rules: List<Pair<String, List<String>>> = listOf(
        "Martı" to listOf("MARTI"),
        "Yakıt" to listOf("PETROL", "OPET", "SHELL", "BP ", "TOTAL", "PETROL OFISI", "AYTEMIZ", "LUKOIL", "AKARYAKIT", "MOIL", "ALPET", "KADOIL"),
        "Otopark" to listOf("OTOPARK", "ISPARK", "İSPARK", "PARK ", "PARKING", "VALE"),
        "Köprü/Otoyol" to listOf("HGS", "OGS", "KOPRU", "KÖPRÜ", "OTOYOL", "AVRASYA", "TUNEL", "TÜNEL", "KGM"),
        "Kahve" to listOf("CAFE", "KAFE", "KAHVE", "COFFEE", "STARBUCKS", "ESPRESSO", "KAHVECI", "CAFFE"),
        "Market" to listOf("BIM", "BİM", "SOK", "ŞOK", "A101", "MIGROS", "CARREFOUR", "MARKET", "BAKKAL", "FILE "),
        "Yemek" to listOf("KOFTE", "KÖFTE", "PILIC", "PİLİÇ", "DONER", "DÖNER", "BURGER", "MC DONALD", "MCDONALD",
            "RESTORAN", "LOKANTA", "YEMEK", "KEBAP", "PIDE", "PİDE", "FIRIN", "BÖREK", "BOREK", "LAHMACUN",
            "DINLENME", "DİNLENME", "TESIS", "TESİS", "PIZZA", "TOST", "SIMIT", "SİMİT", "CORBA", "ÇORBA", "KFC", "POPEYES"),
    )

    fun categorize(text: String): String {
        val u = text.uppercase(java.util.Locale("tr", "TR"))
        return rules.firstOrNull { (_, words) -> words.any { u.contains(it) } }?.first ?: "Diğer"
    }

    private fun parseAmount(text: String): Double? {
        val m = amountRe.find(text) ?: amountRe2.find(text) ?: return null
        return m.groupValues[1].replace(".", "").replace(',', '.').toDoubleOrNull()
    }

    private var lastRaw = ""
    private var lastAt = 0L

    /** Banka bildirimini inceler. Harcama ise kaydeder; para girişi ise sadece günlüğe yazar. */
    fun fromBankNotification(ctx: Context, pkg: String, raw: String) {
        val now = System.currentTimeMillis()
        if (raw == lastRaw && now - lastAt < 120_000) return
        lastRaw = raw; lastAt = now
        val low = raw.lowercase(java.util.Locale("tr", "TR"))
        val amount = parseAmount(raw) ?: return
        val isIncome = incomeWords.any { low.contains(it) }
        val isSpend = spendWords.any { low.contains(it) } && !isIncome
        if (isIncome) {
            Recorder.log(ctx, "PARA GELDİ", "₺$amount · $raw")
            Store.append(ctx, INCOME, JSONObject().put("t", now).put("amount", amount).put("raw", raw).put("pkg", pkg))
            return
        }
        if (!isSpend) {
            Recorder.log(ctx, "BANKA", "Tanınmayan bildirim: $raw")
            return
        }
        if (!Tracker.shiftActive) {
            Recorder.log(ctx, "BANKA", "Vardiya kapalı, harcama kaydedilmedi: ₺$amount")
            return
        }
        add(ctx, amount, categorize(raw), raw.take(120), "banka")
    }

    fun add(ctx: Context, amount: Double, category: String, note: String, source: String) {
        val o = JSONObject().put("t", System.currentTimeMillis()).put("amount", amount)
            .put("category", category).put("note", note).put("source", source)
        Store.append(ctx, FILE, o)
        Recorder.log(ctx, "HARCAMA", "₺$amount · $category · $note")
    }

    fun list(ctx: Context, from: Long, to: Long = Long.MAX_VALUE) =
        Store.readAll(ctx, FILE).filter { it.optLong("t") in from until to }

    const val FILE = "harcamalar.jsonl"
    const val INCOME = "gelenler.jsonl"
}
