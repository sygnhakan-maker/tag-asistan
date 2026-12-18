package com.hakan.tagasistan

import android.content.Context
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.round

/**
 * v0.9.85 Enpara hesap defteri. Sürücü bakiyeyi bir kez elle yazar ([setBase]); sonra her hesap hareketi (banka
 * bildiriminden yakalanan ya da elle eklenen) burada bir satırdır ve güncel bakiye = taban + tabandan sonraki
 * hareketlerdir. Vardiya kapalıyken de yazılır.
 *
 * Defter BAKİYE içindir: her hareket bakiyeyi etkiler. Günün neti buradan hesaplanmaz; net yalnız iş giderlerinden
 * etkilenir ([Expenses.isBusiness]). Aynı banka olayı iki ayrı yerde elle tutulmaz: defter satırı, o olayın gider
 * ([exp]) ya da gelen para ([inc]) satırına bağlıdır; defterde düzeltilince / silinince bağlı satır da düzelir.
 *
 * Dosya: hesap.jsonl (her hareket bir satır). Silinen satır dosyada "silindi" işaretiyle kalır: aynı bildirim yeniden
 * yayınlanırsa bir daha yazılmaz ve silme geri alınabilir.
 */
object Ledger {
    const val FILE = "hesap.jsonl"
    const val BANK = "banka"
    const val MANUAL = "elle"

    /**
     * [id]: kalıcı kimlik. [incoming]: gelen (true) / giden. [source]: [BANK] ya da [MANUAL]. [edited]: sürücü düzeltti.
     * [bal]: bildirimde yazan işlem sonrası bakiye. [job]: ödemesi eşleşen işin kabul zamanı. [exp] / [inc]: aynı olayın
     * gider / gelen para satırının zamanı (yoksa 0). [key]: bildirimin tekilleştirme anahtarı.
     */
    data class Entry(
        val id: Long, val t: Long, val incoming: Boolean, val amount: Double, val note: String,
        val source: String = MANUAL, val edited: Boolean = false, val bal: Double? = null, val job: Long? = null,
        val exp: Long = 0L, val inc: Long = 0L, val key: String = "", val deleted: Boolean = false,
    ) {
        val signed: Double get() = if (incoming) amount else -amount
        val auto: Boolean get() = source == BANK
    }

    fun toJson(e: Entry): JSONObject = JSONObject().put("id", e.id).put("t", e.t).put("dir", if (e.incoming) "gelen" else "giden")
        .put("amount", e.amount).put("note", e.note).put("source", e.source).apply {
            if (e.edited) put("edited", true)
            if (e.bal != null) put("bal", e.bal)
            if (e.job != null) put("job", e.job)
            if (e.exp != 0L) put("exp", e.exp)
            if (e.inc != 0L) put("inc", e.inc)
            if (e.key.isNotEmpty()) put("key", e.key)
            if (e.deleted) put("silindi", true)
        }

    fun fromJson(o: JSONObject): Entry = Entry(
        o.optLong("id"), o.optLong("t"), o.optString("dir") == "gelen", o.optDouble("amount", 0.0), o.optString("note"),
        o.optString("source", MANUAL), o.optBoolean("edited"), if (o.has("bal")) o.optDouble("bal") else null,
        if (o.has("job")) o.optLong("job") else null, o.optLong("exp"), o.optLong("inc"), o.optString("key"),
        o.optBoolean("silindi"),
    )

    private fun cents(v: Double) = round(v * 100.0) / 100.0

    // ------------------------------------------------------------------ saf hesap

    /** Bakiye: taban + tabandan SONRAKİ (t > [baseAt]) silinmemiş hareketler; [upTo] dahil. */
    fun balance(base: Double, baseAt: Long, entries: List<Entry>, upTo: Long = Long.MAX_VALUE): Double =
        cents(base + entries.filter { !it.deleted && it.t > baseAt && it.t <= upTo }.sumOf { it.signed })

    /**
     * Mutabakat: bakiye yazan son bildirim ([noticeBal], [noticeAt]) ile defterin o andaki bakiyesi ([ledgerBal]).
     * [diff] = bildirim − defter. Taban girilmemişse [ledgerBal] ve [diff] null (bildirimdeki bakiye taban yapılabilir).
     */
    data class Recon(val noticeBal: Double, val noticeAt: Long, val ledgerBal: Double?, val diff: Double?) {
        /** Kuruş altı farklar tutmuş sayılır. */
        val mismatch: Boolean get() = diff != null && abs(diff) >= 0.01
    }

    /**
     * Bakiye yazan son banka hareketine göre mutabakat. Taban o bildirimden SONRA yazıldıysa (sürücü daha güncel bir
     * bakiye girdi) karşılaştırılacak bir şey yoktur: null.
     */
    fun recon(base: Double?, baseAt: Long, entries: List<Entry>): Recon? {
        val last = entries.filter { !it.deleted && it.bal != null }.maxByOrNull { it.t } ?: return null
        val nb = last.bal ?: return null
        if (base == null) return Recon(nb, last.t, null, null)
        if (last.t <= baseAt) return null
        val lb = balance(base, baseAt, entries, last.t)
        return Recon(nb, last.t, lb, cents(nb - lb))
    }

    /**
     * Defterin özeti. [balance]: güncel bakiye (taban girilmediyse null). [lastNoticeAt]: son banka hareketi (yoksa 0).
     * [todayIn] / [todayOut]: bugün gelen / giden toplamı. [recon]: mutabakat (yoksa null).
     */
    data class Summary(val balance: Double?, val baseAt: Long, val lastNoticeAt: Long, val todayIn: Double,
                       val todayOut: Double, val todayCount: Int, val recon: Recon?) {
        /** Gösterilecek uyarı farkı (tutuyorsa null). */
        val diff: Double? get() = recon?.takeIf { it.mismatch }?.diff
    }

    fun summary(base: Double?, baseAt: Long, entries: List<Entry>, dayFrom: Long, dayTo: Long = Long.MAX_VALUE): Summary {
        val live = entries.filter { !it.deleted }
        val today = live.filter { it.t in dayFrom until dayTo }
        return Summary(
            base?.let { balance(it, baseAt, live) }, baseAt, live.filter { it.auto }.maxOfOrNull { it.t } ?: 0L,
            cents(today.filter { it.incoming }.sumOf { it.amount }), cents(today.filter { !it.incoming }.sumOf { it.amount }),
            today.size, recon(base, baseAt, live),
        )
    }

    /** "Düzelt": taban bildirimdeki bakiyeye çekilir; o bildirimden sonraki hareketler saymaya devam eder. */
    fun fixed(r: Recon): Pair<Double, Long> = r.noticeBal to r.noticeAt

    /** Banka hareketinin defterdeki açıklaması. */
    fun describe(tx: BankParser.Tx, category: String?, matched: Boolean): String {
        val who = tx.party?.trim().orEmpty()
        fun with(head: String) = if (who.isBlank()) head else "$head · $who"
        return when (tx.type) {
            BankParser.Type.IN -> with(if (matched) "Yolcu ödemesi" else "Gelen para")
            BankParser.Type.OUT_CARD -> with(category?.takeIf { it != "Diğer" } ?: "Kart harcaması")
            BankParser.Type.OUT_TRANSFER -> with("Giden transfer")
            BankParser.Type.REFUND -> with("Kart iadesi")
            BankParser.Type.OWN_DEPOSIT -> "Para yatırma"
            BankParser.Type.UNKNOWN -> "Hesap hareketi"
        }.take(80)
    }

    /** Banka hareketi gelen mi (bakiyeyi artırır mı). Tanınmayan tür deftere yazılmaz: null. */
    fun incomingOf(type: BankParser.Type): Boolean? = when (type) {
        BankParser.Type.IN, BankParser.Type.REFUND, BankParser.Type.OWN_DEPOSIT -> true
        BankParser.Type.OUT_CARD, BankParser.Type.OUT_TRANSFER -> false
        BankParser.Type.UNKNOWN -> null
    }

    // ------------------------------------------------------------------ dosya ve ayar

    fun all(ctx: Context): List<Entry> { ensure(ctx); return Store.readAll(ctx, FILE).map { fromJson(it) } }

    /** Silinmemiş hareketler, en yenisi başta. */
    fun list(ctx: Context): List<Entry> = all(ctx).filter { !it.deleted }.sortedByDescending { it.t }

    fun base(ctx: Context): Double? = Prefs(ctx).let { if (it.balanceAt > 0L) it.balanceBase else null }

    fun summary(ctx: Context, now: Long = System.currentTimeMillis()): Summary {
        val p = Prefs(ctx)
        return summary(if (p.balanceAt > 0L) p.balanceBase else null, p.balanceAt, all(ctx), Reports.dayStart(now))
    }

    /** Sürücü bakiyeyi elle yazdı: taban bu olur, bundan sonraki hareketler üstüne işler. */
    fun setBase(ctx: Context, amount: Double, at: Long = System.currentTimeMillis()) {
        val p = Prefs(ctx)
        p.balanceBase = cents(amount); p.balanceAt = at
        Store.touch(FILE)
        Recorder.log(ctx, "HESAP", "Bakiye tabanı yazıldı")   // tutar kayda yazılmaz (kişisel)
    }

    /** Mutabakat uyarısındaki "Düzelt": taban bildirimdeki bakiyeye çekilir. Yapıldıysa true. */
    fun reconcile(ctx: Context): Boolean {
        val p = Prefs(ctx)
        val r = recon(if (p.balanceAt > 0L) p.balanceBase else null, p.balanceAt, all(ctx)) ?: return false
        if (r.diff != null && !r.mismatch) return false
        val (b, at) = fixed(r)
        p.balanceBase = b; p.balanceAt = at
        Store.touch(FILE)
        Recorder.log(ctx, "HESAP", "Bakiye bildirimdeki bakiyeye çekildi")
        return true
    }

    private var lastId = 0L
    @Synchronized private fun newId(now: Long): Long { lastId = maxOf(now, lastId + 1); return lastId }

    /**
     * Elle hareket. [business]: giden hareket iş gideri de olsun mu (neti düşürür; gider satırı yazılır ve bağlanır).
     * Varsayılan hayır: defter bakiye içindir.
     */
    fun addManual(ctx: Context, incoming: Boolean, amount: Double, note: String, business: Boolean = false,
                  now: Long = System.currentTimeMillis()): Entry? {
        if (amount <= 0.0) return null
        val n = note.trim().ifBlank { if (incoming) "Gelen" else "Giden" }.take(80)
        val exp = if (!incoming && business) Expenses.add(ctx, cents(amount), Expenses.categorize(n).let { if (it == "Yakıt" || it == "Martı") "Diğer" else it }, n, MANUAL) else 0L
        val e = Entry(newId(now), now, incoming, cents(amount), n, MANUAL, exp = exp)
        ensure(ctx)
        Store.append(ctx, FILE, toJson(e))
        Recorder.log(ctx, "HESAP", "Elle hareket eklendi (${if (incoming) "gelen" else "giden"})")
        return e
    }

    /** Banka bildiriminden yakalanan hareket ([BankInbox]). */
    fun addBank(ctx: Context, r: Expenses.BankResult, key: String): Entry? {
        val incoming = incomingOf(r.tx.type) ?: return null
        val amount = r.tx.amount?.takeIf { it > 0.0 } ?: return null
        val cat = if (r.tx.type == BankParser.Type.OUT_CARD) Expenses.categorize(r.tx.party ?: "") else null
        val e = Entry(newId(r.at), r.at, incoming, cents(amount), describe(r.tx, cat, r.job != null), BANK,
            bal = r.tx.balance, job = r.job, exp = r.exp, inc = r.inc, key = key)
        ensure(ctx)
        Store.append(ctx, FILE, toJson(e))
        return e
    }

    /** Bu anahtarlı bildirim deftere daha önce yazıldı mı (silinmiş olsa da). */
    fun hasKey(ctx: Context, key: String): Boolean =
        key.isNotEmpty() && Store.readAll(ctx, FILE).any { it.optString("key") == key }

    /**
     * Hareketi düzeltir (yön, tutar, açıklama); "düzeltildi" işaretlenir. Bağlı gider / gelen para satırı da düzelir:
     * tutar değiştiyse yeni tutar yazılır; yön değiştiyse bağlı satır kalkar (giden sanılan para gider değildir).
     */
    fun edit(ctx: Context, id: Long, incoming: Boolean, amount: Double, note: String): Boolean {
        if (amount <= 0.0) return false
        var old: Entry? = null
        var neu: Entry? = null
        val ok = Store.update(ctx, FILE) { all ->
            val o = all.firstOrNull { it.optLong("id") == id && !it.optBoolean("silindi") } ?: return@update false
            val e = fromJson(o); old = e
            val flipped = e.incoming != incoming
            val n = e.copy(incoming = incoming, amount = cents(amount), note = note.trim().ifBlank { e.note }.take(80),
                edited = true, exp = if (flipped) 0L else e.exp, inc = if (flipped) 0L else e.inc, job = if (flipped) null else e.job)
            neu = n
            listOf("dir", "amount", "note", "edited", "exp", "inc", "job").forEach { o.remove(it) }
            val j = toJson(n); j.keys().forEach { k -> o.put(k, j.get(k)) }
            true
        }
        val o = old; val n = neu
        if (!ok || o == null || n == null) return false
        if (o.incoming != n.incoming) dropLinked(ctx, o)
        else if (o.amount != n.amount) {
            if (o.exp != 0L) Expenses.setAmountAt(ctx, o.exp, n.amount)
            if (o.inc != 0L) Expenses.setIncomeAmount(ctx, o.inc, n.amount)
        }
        Recorder.log(ctx, "HESAP", "Hareket düzeltildi (${if (o.auto) "otomatik" else "elle"})")
        return true
    }

    /** Hareketi siler (bakiyeden çıkar); bağlı gider / gelen para satırı da silinir. */
    fun remove(ctx: Context, id: Long): Boolean {
        var old: Entry? = null
        val ok = Store.update(ctx, FILE) { all ->
            val o = all.firstOrNull { it.optLong("id") == id && !it.optBoolean("silindi") } ?: return@update false
            old = fromJson(o); o.put("silindi", true); true
        }
        val o = old
        if (!ok || o == null) return false
        dropLinked(ctx, o)
        Recorder.log(ctx, "HESAP", "Hareket silindi (${if (o.auto) "otomatik" else "elle"})")
        return true
    }

    private fun dropLinked(ctx: Context, e: Entry) {
        if (e.exp != 0L) Expenses.removeAt(ctx, e.exp)
        if (e.inc != 0L) Expenses.removeIncome(ctx, e.inc)
    }

    // ------------------------------------------------------------------ eski kayıtların alınması

    @Volatile private var migrated = false
    fun resetMigration() { migrated = false; BankInbox.clear() }

    private const val IMPORT_MS = 30L * 86_400_000L

    /**
     * Defter ilk kez açılırken son 30 günün bankadan yakalanmış gelen para ve harcama satırları deftere alınır (bağlı
     * olarak): eski gelen paralar da düzeltilebilsin / silinebilsin. Taban sonradan yazılacağı için bakiyeyi etkilemezler.
     */
    private fun ensure(ctx: Context) {
        if (migrated) return
        synchronized(this) {
            if (migrated) return
            migrated = true
            try {
                val p = Prefs(ctx)
                if (p.ledgerImported) return
                p.ledgerImported = true   // bir kez: sonradan yakalanan başka banka harcamaları deftere alınmaz
                if (Store.readAll(ctx, FILE).isNotEmpty() || p.balanceAt > 0L) return
                val from = System.currentTimeMillis() - IMPORT_MS
                val pays = Store.readAll(ctx, Expenses.PAYMENTS).associate { it.optLong("t") to it.optLong("job") }
                val out = ArrayList<Entry>()
                Store.readAll(ctx, Expenses.INCOME).filter {
                    it.optLong("t") >= from && it.optDouble("amount", 0.0) > 0.0 && it.optString("pkg").let { p -> p.isBlank() || Recorder.isEnpara(p) }
                }.forEach { o ->
                    val t = o.optLong("t"); val who = o.optString("from")
                    val job = pays[t]
                    out += Entry(t, t, true, o.optDouble("amount"), (if (job != null) "Yolcu ödemesi" else "Gelen para") +
                        (if (who.isNotBlank()) " · $who" else ""), BANK, job = job, inc = t)
                }
                Store.readAll(ctx, Expenses.FILE).filter { it.optLong("t") >= from && it.optString("source") == BANK && it.optDouble("amount", 0.0) > 0.0 }.forEach { o ->
                    val t = o.optLong("t"); val cat = o.optString("category"); val note = o.optString("note")
                    out += Entry(t, t, false, o.optDouble("amount"),
                        ((if (cat == "Transfer") "Giden transfer" else if (cat == "Diğer") "Kart harcaması" else cat) + " · $note").take(80), BANK, exp = t)
                }
                if (out.isNotEmpty()) Store.writeAll(ctx, FILE, out.sortedBy { it.t }.map { toJson(it) })
            } catch (e: Exception) {
                try { Recorder.log(ctx, "HESAP", "Eski kayıtlar deftere alınamadı: ${e.message}") } catch (_: Exception) {}
            }
        }
    }
}

/**
 * Banka bildiriminin tek kapısı. Bildirim iki yoldan gelir: erişilebilirlik olayı ([MartiAccessibilityService]) ve
 * bildirim erişimi ([CleanNotifListener]).
 *
 * 18.12 kaydı: banka bildirimi yalnız erişilebilirlik olayından okunuyordu; servisin 200 ms'lik bildirim aralığı art
 * arda gelen bildirimlerden birini yutabiliyor (yakalanmayan hareket bakiyeyi kaydırır). Dinleyici de aynı işleyiciye
 * verir; aynı bildirim iki yoldan gelince tek kez işlenir ([Gate]).
 */
object BankInbox {
    private val trLocale = java.util.Locale("tr", "TR")

    /** Bildirimin gövdesi: uzun metin ile kısa metinden uzun olanı; yalnız harf ve rakam (boşluk / noktalama farkı sayılmaz). */
    fun body(text: String, big: String): String =
        (if (big.length >= text.length) big else text).lowercase(trLocale).filter { it.isLetterOrDigit() }

    private fun hash(s: String): String {
        var h = -0x340d631b7bdddcdbL   // FNV-1a 64
        for (ch in s) { h = h xor ch.code.toLong(); h *= 0x100000001b3L }
        return java.lang.Long.toHexString(h)
    }

    /**
     * Tekilleştirme anahtarı: paket + gövde özeti + bildirimin kendi zamanı ([whenMs], iki yolda da aynı Notification
     * nesnesinden gelir). Metnin kendisi saklanmaz (özet).
     */
    fun key(pkg: String, text: String, big: String, whenMs: Long): String = hash(pkg + "|" + body(text, big)) + "@" + whenMs

    /**
     * Aynı bildirim mi? (1) Anahtarı aynı olan (aynı gövde, aynı bildirim zamanı) hiçbir zaman ikinci kez geçmez;
     * (2) gövdesi aynı olan [WINDOW_MS] içinde ikinci kez geçmez (bildirim zamanı yoksa ya da yeniden yayında değiştiyse).
     * Android'e bağlı değildir.
     */
    class Gate(private val keep: Int = 200) {
        private val seen = LinkedHashMap<String, Long>()
        @Synchronized fun fresh(key: String, now: Long): Boolean {
            val bodyKey = key.substringBefore('@')
            val hasWhen = (key.substringAfter('@', "0").toLongOrNull() ?: 0L) > 0L
            if (hasWhen && seen.containsKey(key)) return false
            val lastBody = seen["b:$bodyKey"]
            if (lastBody != null && abs(now - lastBody) < WINDOW_MS) return false
            seen[key] = now; seen["b:$bodyKey"] = now
            while (seen.size > keep) seen.remove(seen.keys.first())
            return true
        }
        @Synchronized fun clear() = seen.clear()
    }

    const val WINDOW_MS = 120_000L
    private val gate = Gate()
    fun clear() { gate.clear(); Expenses.forgetLastBank() }

    /** Bildirimin alanlarından ayrıştırılacak ham metin (iki yolda aynı kurulur). */
    fun raw(title: String, text: String, big: String, sub: String): String =
        listOf(title, text, big, sub).filter { it.isNotBlank() }.distinct().joinToString(" · ")

    /**
     * Banka bildirimini işler: gider / gelen para kaydı ([Expenses.bank]) ve Enpara ise hesap defteri ([Ledger]).
     * Söylenecek sözü döner (yoksa ya da bildirim daha önce işlendiyse null). [via]: kayıt için yol adı.
     */
    @Synchronized
    fun handle(ctx: Context, pkg: String, title: String, text: String, big: String, sub: String, whenMs: Long,
               via: String = "", now: Long = System.currentTimeMillis()): String? {
        val raw = raw(title, text, big, sub)
        if (raw.isBlank() || !Recorder.isBankNotice(pkg, raw)) return null
        val k = key(pkg, text, big, whenMs)
        if (!gate.fresh(k, now)) return null
        val enpara = Recorder.isEnpara(pkg)
        // Süreç yeniden başladıysa bellekteki kapı boştur: çekmecede duran bildirimin yeniden yayını defterden tanınır
        if (enpara && whenMs > 0L && Ledger.hasKey(ctx, k)) return null
        val r = Expenses.bank(ctx, pkg, raw) ?: return null
        if (enpara) {
            val e = Ledger.addBank(ctx, r, k)
            if (e != null) Recorder.log(ctx, "HESAP", "Hareket deftere yazıldı (${if (e.incoming) "gelen" else "giden"})$via")
        }
        return r.speech
    }
}
