package com.hakan.tagasistan

import android.content.Context
import org.json.JSONObject

/**
 * Vardiya sırasındaki harcamalar (yemek, kahve, otopark, köprü...).
 * Kaynaklar: banka (Enpara vb.) harcama bildirimleri ve elle ekleme.
 * Gelen paralar işlerle eşleştirilir (havale ile ödeme takibi).
 * Not: "Yakıt" kategorisi raporda ayrıca gösterilir ama nete tekrar eklenmez,
 * çünkü yakıt zaten km × litre fiyatı olarak düşülüyor.
 */
object Expenses {
    val CATEGORIES = listOf("Yemek", "Kahve", "Market", "Otopark", "Köprü/Otoyol", "Yakıt", "Martı", "Diğer")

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

    private var lastRaw = ""
    private var lastAt = 0L

    /**
     * Banka bildirimini inceler ([BankParser]).
     *  - Kart harcaması → vardiya açıksa gider olarak kaydedilir.
     *  - Gelen para → kaydedilir ve son işlerden aynı tutarlısıyla eşleştirilir (havale ile ödendi).
     *  - Giden transfer → sadece günlüğe yazılır (kişisel, gider sayılmaz).
     * Sesli söylenecek kısa bir cümle döner (yoksa null).
     */
    fun fromBankNotification(ctx: Context, pkg: String, raw: String): String? {
        val now = System.currentTimeMillis()
        if (raw == lastRaw && now - lastAt < 120_000) return null
        lastRaw = raw; lastAt = now
        val tx = BankParser.parse(raw)
        val amount = tx.amount
        when (tx.type) {
            BankParser.Type.IN -> {
                if (amount == null) { Recorder.log(ctx, "BANKA", "Gelen para, tutar okunamadı: $raw"); return null }
                Store.append(ctx, INCOME, JSONObject().put("t", now).put("amount", amount).put("from", tx.party ?: "")
                    .put("raw", raw).put("pkg", pkg))
                val job = matchJob(ctx, amount, now)
                val who = tx.party?.let { " · $it" } ?: ""
                return if (job != null) {
                    Store.append(ctx, PAYMENTS, JSONObject().put("t", now).put("amount", amount)
                        .put("job", job).put("from", tx.party ?: ""))
                    Recorder.log(ctx, "PARA GELDİ", "₺$amount$who · ${timeOf(job)} işinin ödemesi (havale)")
                    "${amount.toInt()} lira geldi. İşin ödemesi."
                } else {
                    Recorder.log(ctx, "PARA GELDİ", "₺$amount$who · bir işle eşleşmedi")
                    "${amount.toInt()} lira geldi."
                }
            }
            BankParser.Type.OUT_CARD -> {
                if (amount == null) { Recorder.log(ctx, "BANKA", "Harcama, tutar okunamadı: $raw"); return null }
                val note = tx.party ?: raw.take(120)
                // Yakıt ve Martı paketi vardiyadan önce/sonra da alınır: vardiya kapalı olsa da kaydedilir
                if (!Tracker.shiftActive && categorize(note) !in setOf("Yakıt", "Martı")) {
                    Recorder.log(ctx, "BANKA", "Vardiya kapalı, harcama kaydedilmedi: ₺$amount · $note")
                    return null
                }
                add(ctx, amount, categorize(note), note.take(120), "banka")
                return null
            }
            BankParser.Type.OUT_TRANSFER -> {
                Recorder.log(ctx, "BANKA", "Giden transfer: ₺${amount ?: "?"}" + (tx.party?.let { " · $it" } ?: "") + " (gider sayılmadı)")
                return null
            }
            BankParser.Type.OWN_DEPOSIT -> {
                Recorder.log(ctx, "BANKA", "ATM'den para yatırma: ₺${amount ?: "?"} (yolcu ödemesi sayılmadı)")
                return null
            }
            BankParser.Type.UNKNOWN -> {
                if (raw.isBlank()) return null   // Enpara'nın boş özet bildirimi
                Recorder.log(ctx, "BANKA", "Tanınmayan bildirim: $raw")
                return null
            }
        }
    }

    /**
     * Gelen parayı bir işle eşleştirir: son 6 saatteki (ya da sürmekte olan) işlerden tutarı ±1 TL tutan,
     * henüz ödemesi eşleşmemiş, en yakın zamanlısı. İşin kabul zamanını döner.
     */
    private fun matchJob(ctx: Context, amount: Double, now: Long): Long? {
        // Ödemesi zaten eşleşmiş ya da nakit alındı işaretlenmiş işler aday değil
        val paid = Store.readAll(ctx, PAYMENTS).map { it.optLong("job") }.toSet() + Payments.cashJobs(ctx)
        // Sürmekte olan iş: yolcu yukarı yuvarlayıp atabilir (230 yerine 250 gibi), biraz daha esnek eşleştir
        Tracker.activeJob()?.let { (acc, fare) ->
            if (fare != null && acc !in paid && amount >= fare - 5 && amount <= fare * 1.25 + 5) return acc
        }
        val candidates = ArrayList<Pair<Long, Double>>()
        Store.readAll(ctx, Store.JOBS).forEach { j ->
            val acc = j.optLong("accepted")
            if (j.optString("status") == "tamam" && now - acc < 6 * 3_600_000L) {
                candidates += acc to j.optDouble("passenger", j.optDouble("sheetFare", 0.0))
            }
        }
        return candidates.filter { (acc, fare) -> acc !in paid && kotlin.math.abs(fare - amount) <= 1.0 }
            .maxByOrNull { it.first }?.first
    }

    private fun timeOf(t: Long) = java.text.SimpleDateFormat("HH:mm", java.util.Locale("tr", "TR")).format(java.util.Date(t))

    /** Dönemdeki işlerden havaleyle ödenenlerin toplamı. */
    fun transferTotal(ctx: Context, jobAccepted: Set<Long>): Double =
        Store.readAll(ctx, PAYMENTS).filter { it.optLong("job") in jobAccepted }.sumOf { it.optDouble("amount", 0.0) }

    fun add(ctx: Context, amount: Double, category: String, note: String, source: String) {
        val o = JSONObject().put("t", System.currentTimeMillis()).put("amount", amount)
            .put("category", category).put("note", note).put("source", source)
        Store.append(ctx, FILE, o)
        Recorder.log(ctx, "HARCAMA", "₺$amount · $category · $note")
    }

    fun list(ctx: Context, from: Long, to: Long = Long.MAX_VALUE) =
        Store.readAll(ctx, FILE).filter { it.optLong("t") in from until to }

    private fun same(o: JSONObject, t: Long, amount: Double) =
        o.optLong("t") == t && o.optDouble("amount", 0.0) == amount

    /** Kayıtlı bir harcamanın kategorisini değiştirir (banka yanlış sınıfladıysa sürücü düzeltir). */
    fun setCategory(ctx: Context, t: Long, amount: Double, category: String): Boolean {
        val all = Store.readAll(ctx, FILE)
        val o = all.firstOrNull { same(it, t, amount) } ?: return false
        val old = o.optString("category")
        o.put("category", category).put("edited", true)
        Store.writeAll(ctx, FILE, all)
        Recorder.log(ctx, "HARCAMA", "Kategori düzeltildi: ₺$amount · $old → $category")
        return true
    }

    /**
     * Yakıt harcamasına litre yazar: harcamaya işlenir, litre fiyatı güncellenir, yakıt alımı olarak kaydedilir.
     * Aynı harcamaya ikinci kez yazılırsa önceki alım kaydı düzeltilir, yenisi eklenmez.
     */
    fun setLiters(ctx: Context, t: Long, amount: Double, liters: Double): Boolean {
        if (liters <= 0.0 || amount <= 0.0) return false
        val all = Store.readAll(ctx, FILE)
        val o = all.firstOrNull { same(it, t, amount) } ?: return false
        val had = o.optDouble("liters", 0.0) > 0.0
        o.put("liters", liters)
        Store.writeAll(ctx, FILE, all)
        val prefs = Prefs(ctx)
        val fuel = Store.readAll(ctx, Store.FUEL)
        val rec = fuel.firstOrNull { it.optLong("exp", 0L) == t }
        if (had && rec != null) {
            rec.put("liters", liters).put("amount", amount).put("price", amount / liters)
            Store.writeAll(ctx, Store.FUEL, fuel)
            prefs.fuelPrice = (amount / liters).toFloat()
        } else {
            prefs.refuel(liters.toFloat(), amount.toFloat())
            // Son eklenen alım kaydını bu harcamaya bağla
            val f2 = Store.readAll(ctx, Store.FUEL)
            f2.lastOrNull()?.put("exp", t)
            Store.writeAll(ctx, Store.FUEL, f2)
        }
        Recorder.log(ctx, "YAKIT", "$liters L · ₺$amount (harcamadan)")
        return true
    }

    val PKG_TYPES = listOf("3 saatlik", "günlük", "haftalık")

    /**
     * Martı harcamasını paket alımı olarak işler: paket o tutar ve türle başlar.
     * Aynı harcamaya ikinci kez tür seçilirse yeni paket açılmaz, yalnız tür düzeltilir.
     */
    fun setPackage(ctx: Context, t: Long, amount: Double, type: String): Boolean {
        val all = Store.readAll(ctx, FILE)
        val o = all.firstOrNull { same(it, t, amount) } ?: return false
        val had = o.optString("pkg").isNotBlank()
        o.put("pkg", type)
        Store.writeAll(ctx, FILE, all)
        val prefs = Prefs(ctx)
        if (had) {
            val pk = Store.readAll(ctx, Store.PKGS)
            pk.filter { it.optLong("exp", 0L) == t }.forEach { it.put("type", type) }
            Store.writeAll(ctx, Store.PKGS, pk)
            if (prefs.pkgStart == t) prefs.pkgType = type
        } else {
            prefs.startPackage(amount.toFloat(), type, at = t, exp = t)
        }
        Recorder.log(ctx, "PAKET", "$type ₺$amount (harcamadan)")
        return true
    }

    fun remove(ctx: Context, t: Long, amount: Double): Boolean {
        val all = Store.readAll(ctx, FILE)
        val i = all.indexOfFirst { same(it, t, amount) }
        if (i < 0) return false
        Store.writeAll(ctx, FILE, all.filterIndexed { k, _ -> k != i })
        Recorder.log(ctx, "HARCAMA", "Silindi: ₺$amount · ${all[i].optString("category")}")
        return true
    }

    const val FILE = "harcamalar.jsonl"
    const val INCOME = "gelenler.jsonl"
    const val PAYMENTS = "odemeler.jsonl"
}
