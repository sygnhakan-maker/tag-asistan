package com.hakan.tagasistan

import android.content.Context
import org.json.JSONObject

/**
 * Vardiya sırasındaki harcamalar (yemek, kahve, otopark, köprü...).
 * Kaynaklar: banka (Enpara vb.) harcama bildirimleri ve elle ekleme.
 * Gelen paralar işlerle eşleştirilir (havale ile ödeme takibi).
 *
 * Ödenen her şey burada birer harcama satırıdır: sürücünün elle girdikleri (yakıt alımı, Martı paketi,
 * diğer) + Enpara kartından yakalananlar; vardiya ya da asistan kapalıyken girilenler de yazılır.
 * Kazanç tablosunda ([Earnings]) yakıt alımı gider değildir (yakıt km üzerinden, yakıldıkça düşer),
 * haftalık paket yedi güne bölünür, öbür satırlardan İŞ gideri olanlar ödendiği dönemin gideridir; kişisel
 * harcamalar (karttan yakalanan market vb.) ödenenlerde görünür ama neti düşürmez ([isBusiness]).
 */
object Expenses {
    // v0.9.87 durak modu: "Durak" = haftalık durak ücreti (elle girilir, iş gideri sayılır)
    val CATEGORIES = listOf("Yemek", "Kahve", "Market", "Otopark", "Köprü/Otoyol", "Yakıt", "Martı", "Durak", "Transfer", "Diğer")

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

    /** Son işlenen bildirimi unutur (sıfırlama, yedekten dönüş, testler). */
    fun forgetLastBank() { lastRaw = ""; lastAt = 0L }

    /**
     * Banka bildirimini inceler ([BankParser]).
     *  - Kart harcaması → harcama olarak kaydedilir (vardiya kapalı olsa da). Yakıt ve Martı iş gideridir; öbürleri
     *    kişisel sayılır, neti düşürmez ([isBusiness]). Kart iadesi ödeme sayılmaz.
     *    Martı'ya yapılan ödeme bilinen bir paket fiyatını tutuyorsa paket o türle kendiliğinden başlar.
     *  - Gelen para → kaydedilir ve son işlerden aynı tutarlısıyla eşleştirilir (havale ile ödendi).
     *  - Giden transfer → harcama olarak kaydedilir ("Transfer"; kişisel sayılır, iş içinse Giderler'den işaretlenir).
     * Sesli söylenecek kısa bir cümle döner (yoksa null).
     */
    fun fromBankNotification(ctx: Context, pkg: String, raw: String): String? = bank(ctx, pkg, raw)?.speech

    /**
     * Banka bildiriminin sonucu: [speech] söylenecek söz; [exp] yazılan harcama satırının, [inc] gelen para satırının
     * zamanı (yoksa 0); [job] ödemesi eşleşen iş. Hesap defteri ([Ledger]) aynı olaya bunlarla bağlanır.
     */
    class BankResult(val tx: BankParser.Tx, val at: Long, val speech: String? = null, val exp: Long = 0L,
                     val inc: Long = 0L, val job: Long? = null)

    /** [fromBankNotification]'ın ayrıntılı hali; aynı bildirim 2 dk içinde yinelenirse null. */
    fun bank(ctx: Context, pkg: String, raw: String): BankResult? {
        val now = System.currentTimeMillis()
        if (raw == lastRaw && now - lastAt < 120_000) return null
        lastRaw = raw; lastAt = now
        val tx = BankParser.parse(raw)
        val amount = tx.amount
        fun none() = BankResult(tx, now)
        when (tx.type) {
            BankParser.Type.IN -> {
                if (amount == null) { Recorder.log(ctx, "BANKA", "Gelen para, tutar okunamadı: $raw"); return none() }
                Store.append(ctx, INCOME, JSONObject().put("t", now).put("amount", amount).put("from", tx.party ?: "")
                    .put("raw", raw).put("pkg", pkg))
                val job = matchJob(ctx, amount, now)
                // 16.12 kaydı: gönderenin tam adı kayda açık yazılıyordu; kayıtta yalnız baş harfleri (veride tam ad kalır)
                val who = tx.party?.let { " · ${Recorder.maskName(it)}" } ?: ""
                return if (job != null) {
                    Store.append(ctx, PAYMENTS, JSONObject().put("t", now).put("amount", amount)
                        .put("job", job).put("from", tx.party ?: ""))
                    // 18.12 kaydı (v0.9.79 taraması): ₺255 havale ₺254 işe eşleşince 1 TL bahşiş yalnız toplamda vardı;
                    // iş kaydında görünmediği için iş listesi 1384, brüt 1385 çıkıyordu. Bahşiş işin kaydına yazılır, söylenir.
                    val tip = markPaid(ctx, job, amount)
                    Recorder.log(ctx, "PARA GELDİ", "₺$amount$who · ${timeOf(job)} işinin ödemesi (havale)" +
                        (if (tip > 0) " · bahşiş ₺$tip" else ""))
                    BankResult(tx, now, incomeSpeech(amount, true, tip), inc = now, job = job)
                } else {
                    Recorder.log(ctx, "PARA GELDİ", "₺$amount$who · bir işle eşleşmedi")
                    BankResult(tx, now, incomeSpeech(amount, false, 0.0), inc = now)
                }
            }
            BankParser.Type.OUT_CARD -> {
                if (amount == null) { Recorder.log(ctx, "BANKA", "Harcama, tutar okunamadı: $raw"); return none() }
                val note = tx.party ?: raw.take(120)
                // v0.9.33: Enpara'dan gelen her harcama iş harcamasıdır, vardiya kapalıyken de kaydedilir
                // (15.12 14:25: vardiyadan önceki ₺270 market harcaması kaydedilmemiş, elle girilmişti)
                // 18.12 kaydı: yazılır ama yalnız yakıt ve Martı iş gideridir; karttan gelen öbür harcama kişisel sayılır,
                // neti düşürmez (sürücü Giderler'de "İş gideri yap" derse düşer) ([isBusiness])
                val cat = categorize(note)
                val et = add(ctx, amount, cat, note.take(120), "banka")
                if (cat == "Martı") autoPackage(ctx, amount)
                return BankResult(tx, now, exp = et)
            }
            BankParser.Type.OUT_TRANSFER -> {
                if (amount == null) { Recorder.log(ctx, "BANKA", "Giden transfer, tutar okunamadı: $raw"); return none() }
                return BankResult(tx, now, exp = add(ctx, amount, "Transfer", (tx.party ?: raw.take(120)).take(120), "banka"))
            }
            BankParser.Type.REFUND -> {
                // 18.12 kaydı: kart iadesi yolcu ödemesi değildir; gelen paraya yazılmaz, işle eşleşmez
                Recorder.log(ctx, "BANKA", "Kart iadesi: ₺${amount ?: "?"} (yolcu ödemesi sayılmadı)")
                return none()
            }
            BankParser.Type.OWN_DEPOSIT -> {
                Recorder.log(ctx, "BANKA", "ATM'den para yatırma: ₺${amount ?: "?"} (yolcu ödemesi sayılmadı)")
                return none()
            }
            BankParser.Type.UNKNOWN -> {
                if (raw.isBlank()) return null   // Enpara'nın boş özet bildirimi
                Recorder.log(ctx, "BANKA", "Tanınmayan bildirim: $raw")
                return none()
            }
        }
    }

    /**
     * Gelen parayı bir işle eşleştirir: son 6 saatteki (ya da sürmekte olan) işlerden tutarı ±1 TL tutan,
     * son 20 dk'da biten ödenmemiş işlerden esnek aralığa uyanı ([LateTransfer]); yoksa
     * tutarı ±1 TL tutan, henüz ödemesi eşleşmemiş, en yakın zamanlısı. İşin kabul zamanını döner.
     */
    private fun matchJob(ctx: Context, amount: Double, now: Long): Long? {
        // Ödemesi zaten eşleşmiş ya da nakit alındı işaretlenmiş işler aday değil
        val paid = Store.readAll(ctx, PAYMENTS).map { it.optLong("job") }.toSet() + Payments.cashJobs(ctx)
        // Sürmekte olan iş: yolcu yukarı yuvarlayıp atabilir (230 yerine 250 gibi), biraz daha esnek eşleştir
        Tracker.activeJob()?.let { (acc, fare) ->
            if (fare != null && acc !in paid && LateTransfer.flexFits(fare, amount)) return acc
        }
        val candidates = ArrayList<Pair<Long, Double>>()
        val recent = ArrayList<LateTransfer.Done>()
        Store.readAll(ctx, Store.JOBS).forEach { j ->
            val acc = j.optLong("accepted")
            if (j.optString("status") == "tamam" && now - acc < 6 * 3_600_000L) {
                candidates += acc to j.optDouble("passenger", j.optDouble("sheetFare", 0.0))
                recent += LateTransfer.Done(acc, j.optDouble("passenger", j.optDouble("sheetFare", 0.0)), j.optLong("ended"))
            }
        }
        // 17.12 kaydı (19:39:12 "Nakit 348" bitti, 19:40:13 ₺400 "bir işle eşleşmedi"): Bitir'e basılınca esnek
        // aralık kayboluyordu. Son 20 dk'da biten ödenmemiş işe de aynı esnek aralık; eşleşme PAYMENTS'a havale yazılır.
        // Az önce biten iş, saatler önceki tutarı tutan işaretlenmemiş bir işten önce gelir.
        LateTransfer.match(amount, now, recent, paid)?.let { return it }
        return candidates.filter { (acc, fare) -> acc !in paid && kotlin.math.abs(fare - amount) <= 1.0 }
            .maxByOrNull { it.first }?.first
    }

    /** Gelen paranın sözü: "255 lira geldi. İşin ödemesi. 1 lira bahşiş." Tutar yuvarlanır, kuruşluysa kuruşuyla söylenir. */
    fun incomeSpeech(amount: Double, matched: Boolean, tip: Double): String =
        "${Earnings.spoken(amount)} geldi." + (if (matched) " İşin ödemesi." else "") +
            (if (matched && tip >= 0.5) " ${Earnings.spoken(tip)} bahşiş." else "")

    /**
     * Havalesi eşleşen işin kaydına gelen tutarı ve bahşişi yazar (iş bitmiş ve kayıtlıysa); bahşişi döner.
     * İş sürüyorsa kaydı henüz yoktur: bahşiş, iş kaydedilirken [Tracker] tarafından [tipFor] ile yazılır.
     */
    private fun markPaid(ctx: Context, job: Long, amount: Double): Double {
        var tip = 0.0
        var found = false
        Store.update(ctx, Store.JOBS) { all ->
            val j = all.lastOrNull { it.optLong("accepted") == job } ?: return@update false
            found = true
            tip = Earnings.tipOf(j.optDouble("passenger", 0.0), amount)
            j.put("bankPaid", amount).put("tip", tip)
            true
        }
        if (!found) Tracker.activeJob()?.let { (acc, fare) -> if (acc == job && fare != null) tip = Earnings.tipOf(fare, amount) }
        return tip
    }

    /**
     * v0.9.87 durak modu: yolcu IBAN'a parayı sürücü "IBAN'a attı"ya basmadan önce attıysa gelen para o an hiçbir işle
     * eşleşmemişti (durak işinin kaydı yoktu, [Tracker] durak işini bilmez). İş kaydedilince [from]–[now] arasında gelen,
     * henüz bir işe bağlanmamış ve tutarı uyan ([LateTransfer.flexFits]) para bu işe bağlanır, bahşiş yazılır.
     * Bağlanan (tutar, bahşiş) ya da null.
     */
    fun matchLateTransfer(ctx: Context, job: Long, owed: Double, from: Long, now: Long): Pair<Double, Double>? {
        if (owed <= 0) return null
        val pays = Store.readAll(ctx, PAYMENTS)
        if (pays.any { it.optLong("job") == job }) return null
        val used = pays.map { it.optLong("t") }.toSet()
        val incomes = Store.readAll(ctx, INCOME)
        val pick = Durak.pickTransfer(incomes.map { it.optLong("t") to it.optDouble("amount", 0.0) }, used, owed, from, now)
            ?: return null
        val inc = incomes.firstOrNull { it.optLong("t") == pick.first }
        Store.append(ctx, PAYMENTS, JSONObject().put("t", pick.first).put("amount", pick.second)
            .put("job", job).put("from", inc?.optString("from", "") ?: ""))
        val tip = markPaid(ctx, job, pick.second)
        Recorder.log(ctx, "PARA GELDİ", "₺${pick.second} · ${timeOf(pick.first)}'de gelen para ${timeOf(job)} durak işine bağlandı (havale)" +
            (if (tip > 0) " · bahşiş ₺$tip" else ""))
        return pick.second to tip
    }

    /** İş kaydedilirken: bu işe daha önce eşleşmiş havale varsa (tutar, bahşiş); yoksa null. */
    fun tipFor(ctx: Context, job: Long, owed: Double): Pair<Double, Double>? {
        val got = Store.readAll(ctx, PAYMENTS).filter { it.optLong("job") == job }.sumOf { it.optDouble("amount", 0.0) }
        return if (got > 0) got to Earnings.tipOf(owed, got) else null
    }

    private val BUSINESS_CATS = setOf(Earnings.FUEL_CAT, Earnings.PKG_CAT)

    /**
     * İş gideri mi (neti düşürür mü)? Yakıt ve Martı her zaman iş gideri. Sürücü işaretlediyse o ("biz");
     * işaretlemediyse: elle girilen harcama iş gideri (sürücü bu uygulamaya iş için yazdı), karttan yakalanan öbür
     * harcamalar ve giden transferler kişisel.
     */
    fun isBusiness(o: JSONObject): Boolean =
        isBusiness(o.optString("category"), o.optString("source"), if (o.has("biz")) o.optBoolean("biz") else null)

    /** [mark]: sürücünün işareti (yoksa null). */
    fun isBusiness(category: String, source: String, mark: Boolean?): Boolean = when {
        category in BUSINESS_CATS -> true
        mark != null -> mark
        else -> source != "banka"
    }

    /** Harcamayı iş gideri / kişisel olarak işaretler (iş gideri neti düşürür, kişisel düşürmez). */
    fun setBusiness(ctx: Context, t: Long, amount: Double, business: Boolean): Boolean {
        val ok = Store.update(ctx, FILE) { all ->
            val o = all.firstOrNull { same(it, t, amount) } ?: return@update false
            o.put("biz", business); true
        }
        if (ok) Recorder.log(ctx, "HARCAMA", "₺$amount · " + if (business) "iş gideri yapıldı (neti düşürür)" else "kişisel yapıldı (nete girmez)")
        return ok
    }

    private fun timeOf(t: Long) = java.text.SimpleDateFormat("HH:mm", java.util.Locale("tr", "TR")).format(java.util.Date(t))

    /** Dönemdeki işlerden havaleyle ödenenlerin toplamı. */
    fun transferTotal(ctx: Context, jobAccepted: Set<Long>): Double =
        Store.readAll(ctx, PAYMENTS).filter { it.optLong("job") in jobAccepted }.sumOf { it.optDouble("amount", 0.0) }

    /** Harcama satırı yazar; satırın zamanını (kimliği) döner. */
    fun add(ctx: Context, amount: Double, category: String, note: String, source: String): Long {
        val t = System.currentTimeMillis()
        val o = JSONObject().put("t", t).put("amount", amount)
            .put("category", category).put("note", note).put("source", source)
        Store.append(ctx, FILE, o)
        // 16.12 kaydı: giden transferde not alıcının tam adıdır; kayda yalnız baş harfleri yazılır
        Recorder.log(ctx, "HARCAMA", "₺$amount · $category · " + if (category == "Transfer" && source == "banka") Recorder.maskName(note) else note)
        return t
    }

    // ---- Hesap defterinden ([Ledger]) gelen düzeltmeler: defterdeki hareket düzeltilince / silinince aynı olayın
    // gider ya da gelen para satırı da düzelir (tek olay, iki görünüm).

    /** Harcamanın tutarını düzeltir (zamanıyla bulunur). */
    fun setAmountAt(ctx: Context, t: Long, amount: Double): Boolean {
        val ok = Store.update(ctx, FILE) { all ->
            val o = all.firstOrNull { it.optLong("t") == t } ?: return@update false
            o.put("amount", amount).put("edited", true); true
        }
        if (ok) Recorder.log(ctx, "HARCAMA", "Tutar düzeltildi (hesap defteri): ₺$amount")
        return ok
    }

    /** Harcamayı zamanıyla siler. */
    fun removeAt(ctx: Context, t: Long): Boolean {
        val all = Store.readAll(ctx, FILE)
        if (all.none { it.optLong("t") == t }) return false
        Store.writeAll(ctx, FILE, all.filter { it.optLong("t") != t })
        Recorder.log(ctx, "HARCAMA", "Silindi (hesap defteri)")
        return true
    }

    /**
     * 18.12 kaydı: gelen para kaydı düzeltilemiyor, silinemiyordu (yanlış okunan tutar toplamda kalıyordu).
     * Gelen paranın tutarını düzeltir; bir işle eşleşmişse ödeme kaydı ve işin bahşişi de yeni tutara göre düzelir.
     */
    fun setIncomeAmount(ctx: Context, t: Long, amount: Double): Boolean {
        val ok = Store.update(ctx, INCOME) { all ->
            val o = all.firstOrNull { it.optLong("t") == t } ?: return@update false
            o.put("amount", amount).put("edited", true); true
        }
        if (!ok) return false
        var job = 0L
        Store.update(ctx, PAYMENTS) { all ->
            val p = all.firstOrNull { it.optLong("t") == t } ?: return@update false
            job = p.optLong("job"); p.put("amount", amount); true
        }
        if (job != 0L) markPaid(ctx, job, amount)
        Recorder.log(ctx, "PARA GELDİ", "Tutar düzeltildi: ₺$amount" + if (job != 0L) " · ${timeOf(job)} işinin ödemesi" else "")
        return true
    }

    /** Gelen para kaydını siler; bir işle eşleşmişse eşleşme de kalkar (iş yeniden ödenmemiş görünür). */
    fun removeIncome(ctx: Context, t: Long): Boolean {
        val all = Store.readAll(ctx, INCOME)
        if (all.none { it.optLong("t") == t }) return false
        Store.writeAll(ctx, INCOME, all.filter { it.optLong("t") != t })
        val pays = Store.readAll(ctx, PAYMENTS)
        val job = pays.firstOrNull { it.optLong("t") == t }?.optLong("job") ?: 0L
        if (job != 0L) {
            Store.writeAll(ctx, PAYMENTS, pays.filter { it.optLong("t") != t })
            Store.update(ctx, Store.JOBS) { jobs ->
                val j = jobs.lastOrNull { it.optLong("accepted") == job } ?: return@update false
                j.remove("bankPaid"); j.remove("tip"); true
            }
        }
        Recorder.log(ctx, "PARA GELDİ", "Kayıt silindi" + if (job != 0L) " · ${timeOf(job)} işiyle eşleşme kaldırıldı" else "")
        return true
    }

    /**
     * Elle girilen yakıt alımı: harcama satırı olarak yazılır (depoya alınan). Litre verildiyse litre fiyatı güncellenir ve
     * alım yakıt geçmişine bu harcamaya bağlı olarak eklenir (iki kez sayılmaz).
     */
    fun addFuel(ctx: Context, amount: Double, liters: Double?) {
        if (amount <= 0.0) return
        val t = System.currentTimeMillis()
        val o = JSONObject().put("t", t).put("amount", amount).put("category", "Yakıt")
            .put("note", "elle").put("source", "elle")
        if (liters != null && liters > 0.0) o.put("liters", liters)
        Store.append(ctx, FILE, o)
        if (liters != null && liters > 0.0) {
            // Olağan olmayan litre fiyatı ayar olmaz (Prefs.refuel); sürücüye MainActivity söyler
            if (!Prefs(ctx).refuel(liters.toFloat(), amount.toFloat())) priceRejected(ctx, amount, liters)
            val f = Store.readAll(ctx, Store.FUEL)
            f.lastOrNull()?.put("exp", t)
            Store.writeAll(ctx, Store.FUEL, f)
        }
        Recorder.log(ctx, "YAKIT", (if (liters != null && liters > 0.0) "$liters L · " else "") + "₺$amount (elle, depoya alınan)")
    }

    private fun priceRejected(ctx: Context, amount: Double, liters: Double) =
        Recorder.log(ctx, "YAKIT", "Litre fiyatı ₺${String.format(java.util.Locale("tr", "TR"), "%.2f", amount / liters)} olağan değil " +
            "(${Earnings.PRICE_MIN.toInt()}–${Earnings.PRICE_MAX.toInt()} ₺/L dışı): fiyat güncellenmedi, alım kaydedildi")

    /** Elle girilen Martı paketi / üyelik alımı: gider olarak yazılır ve paket o tutarla başlar. */
    fun addPackage(ctx: Context, amount: Double, type: String) {
        if (amount <= 0.0) return
        val t = System.currentTimeMillis()
        Store.append(ctx, FILE, JSONObject().put("t", t).put("amount", amount).put("category", "Martı")
            .put("note", "$type paket (elle)").put("source", "elle").put("pkg", type))
        Prefs(ctx).startPackage(amount.toFloat(), type, at = t, exp = t)
        Recorder.log(ctx, "PAKET", "Yeni $type ₺$amount (elle, gider yazıldı)")
    }

    fun list(ctx: Context, from: Long, to: Long = Long.MAX_VALUE): List<JSONObject> {
        ensure(ctx)
        return Store.readAll(ctx, FILE).filter { it.optLong("t") in from until to }
    }

    private const val DUP_MS = 12 * 3_600_000L
    private val DUP_CATS = setOf("Yakıt", "Martı")

    /**
     * Aynı alım hem karttan yakalanıp hem elle girildiyse (yakıt ya da Martı paketi, tutar ±1 TL,
     * 12 saat içinde) karttan gelen satır ikinci kez sayılmaz. Sayılmayan satırların zamanlarını döner.
     */
    fun duplicates(all: List<JSONObject>): Set<Long> {
        val out = HashSet<Long>()
        val manual = all.filter { it.optString("source") != "banka" && it.optString("category") in DUP_CATS }
        val used = HashSet<Long>()
        all.filter { it.optString("source") == "banka" && it.optString("category") in DUP_CATS }.forEach { b ->
            val m = manual.firstOrNull {
                it.optLong("t") !in used && it.optString("category") == b.optString("category") &&
                    kotlin.math.abs(it.optDouble("amount", 0.0) - b.optDouble("amount", 0.0)) <= 1.0 &&
                    kotlin.math.abs(it.optLong("t") - b.optLong("t")) <= DUP_MS
            }
            if (m != null) { used += m.optLong("t"); out += b.optLong("t") }
        }
        return out
    }

    /** Dönemde sayılan harcama satırları (çift kayıtlar ayıklanmış). */
    fun counted(ctx: Context, from: Long, to: Long = Long.MAX_VALUE): List<JSONObject> {
        ensure(ctx)
        val all = Store.readAll(ctx, FILE)
        val dup = duplicates(all)
        return all.filter { it.optLong("t") in from until to && it.optLong("t") !in dup }
    }

    @Volatile private var migrated = false

    /** Yedekten dönünce ya da veriler silinince geçiş yeniden denenir. */
    fun resetMigration() { migrated = false }

    private fun ensure(ctx: Context) {
        if (migrated) return
        migrated = true
        try { migrate(ctx) } catch (e: Exception) { Recorder.log(ctx, "HARCAMA", "Eski kayıt geçişi hatası: ${e.message}") }
    }

    /**
     * v0.9.20 ve öncesinde elle girilen yakıt alımları ve paketler harcama satırı değildi (yalnız yakıt
     * geçmişinde / paket kaydında duruyordu). Bağlı harcaması olmayan her alım için bir harcama satırı
     * açılır; aynı alımın karttan gelmiş satırı varsa ona bağlanır. Bir kez çalışır, tekrarında değişiklik yapmaz.
     */
    @Synchronized
    private fun migrate(ctx: Context) {
        val exp = Store.readAll(ctx, FILE).toMutableList()
        var expChanged = false
        fun fix(store: String, cat: String) {
            val recs = Store.readAll(ctx, store)
            var changed = false
            recs.forEach { r ->
                if (r.optLong("exp", 0L) != 0L) return@forEach
                val t = r.optLong("t"); val a = r.optDouble("amount", 0.0)
                if (t <= 0L || a <= 0.0) return@forEach
                val linked = recs.map { it.optLong("exp", 0L) }.filter { it != 0L }.toSet()
                val m = exp.firstOrNull {
                    it.optString("category") == cat && it.optLong("t") !in linked &&
                        kotlin.math.abs(it.optDouble("amount", 0.0) - a) <= 1.0 &&
                        kotlin.math.abs(it.optLong("t") - t) <= DUP_MS
                }
                if (m != null) {
                    r.put("exp", m.optLong("t"))
                    if (cat == "Yakıt" && m.optDouble("liters", 0.0) <= 0.0 && r.optDouble("liters", 0.0) > 0.0) m.put("liters", r.optDouble("liters"))
                    if (cat == "Martı" && m.optString("pkg").isBlank()) m.put("pkg", r.optString("type", "haftalık"))
                } else {
                    val o = JSONObject().put("t", t).put("amount", Math.round(a * 100.0) / 100.0)
                        .put("category", cat).put("source", "elle")
                    if (cat == "Yakıt") {
                        o.put("note", "elle")
                        if (r.optDouble("liters", 0.0) > 0.0) o.put("liters", r.optDouble("liters"))
                    } else {
                        val type = r.optString("type", "haftalık")
                        o.put("note", "$type paket (elle)").put("pkg", type)
                    }
                    exp += o
                    r.put("exp", t)
                    Recorder.log(ctx, "HARCAMA", "Eski kayıt gidere alındı: ₺${o.optDouble("amount")} · $cat")
                }
                expChanged = true; changed = true
            }
            if (changed) Store.writeAll(ctx, store, recs)
        }
        fix(Store.FUEL, "Yakıt")
        fix(Store.PKGS, "Martı")
        if (expChanged) Store.writeAll(ctx, FILE, exp.sortedBy { it.optLong("t") })
    }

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
            // Düzeltilen litre olağan bir fiyat veriyorsa ayar olur; vermiyorsa eski fiyat kalır
            val ok = Earnings.priceOk(amount / liters)
            if (ok) rec.remove("priceKept") else rec.put("priceKept", prefs.fuelPrice.toDouble())
            Store.writeAll(ctx, Store.FUEL, fuel)
            if (ok) prefs.fuelPrice = (amount / liters).toFloat() else priceRejected(ctx, amount, liters)
        } else {
            if (!prefs.refuel(liters.toFloat(), amount.toFloat())) priceRejected(ctx, amount, liters)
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
     * Karttan yakalanan Martı ödemesi: tutar bilinen bir paket fiyatını tutuyorsa paket kendiliğinden başlar
     * (15.12 17:37: ₺999,99 günlük paket harcama olarak yazıldı ama tür seçilmediği için paket başlamadı).
     */
    private fun autoPackage(ctx: Context, amount: Double) {
        val last = HashMap<String, Double>()
        Store.readAll(ctx, Store.PKGS).forEach { o ->
            val t = o.optString("type"); val a = o.optDouble("amount", 0.0)
            if (t.isNotBlank() && a > 0) last[t] = a
        }
        val type = Earnings.guessPkgType(amount, last) ?: run {
            Recorder.log(ctx, "PAKET", "Martı ödemesi ₺$amount: paket türü anlaşılamadı, Giderler'den seç")
            return
        }
        val e = Store.readAll(ctx, FILE).lastOrNull { it.optString("category") == "Martı" && kotlin.math.abs(it.optDouble("amount") - amount) < 0.005 }
            ?: return
        setPackage(ctx, e.optLong("t"), amount, type)
    }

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
