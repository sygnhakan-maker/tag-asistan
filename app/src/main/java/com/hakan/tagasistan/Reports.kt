package com.hakan.tagasistan

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Anlık, günlük, haftalık, aylık raporlar; dosyaya yazma; saat önerileri. Hesabın kendisi [Earnings]'tedir. */
object Reports {
    private val tr = Locale("tr", "TR")
    private fun money(v: Double) = Earnings.money(v)
    private val dayFmt = SimpleDateFormat("dd.MM.yyyy", tr)
    private val timeFmt = SimpleDateFormat("HH:mm", tr)
    private val DAYS = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")

    // ------------------------------------------------------------ aralıklar

    fun dayStart(t: Long = System.currentTimeMillis()): Long = Calendar.getInstance().apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun weekStart(): Long = Calendar.getInstance().apply {
        timeInMillis = dayStart()
        val dow = ((get(Calendar.DAY_OF_WEEK) + 5) % 7)   // 0 = Pazartesi
        add(Calendar.DAY_OF_YEAR, -dow)
    }.timeInMillis

    fun monthStart(): Long = Calendar.getInstance().apply {
        timeInMillis = dayStart(); set(Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis

    // ------------------------------------------------------------ hesap

    fun period(
        ctx: Context, title: String, kind: Earnings.Kind,
        from: Long, to: Long = Long.MAX_VALUE, expFrom: Long = from,
    ): Earnings.Totals = load(ctx).period(title, kind, from, to, expFrom)

    /** Kazanç hesabına giren dosyalar: birine yazılınca bellekteki kayıtlar yeniden okunur ([Store.version]). */
    val FINANCE_FILES = listOf(Store.JOBS, Store.SHIFTS, Expenses.FILE, Expenses.INCOME, Expenses.PAYMENTS, Store.DAYS)

    /** Dosyalardan okunmuş kayıtlar (süren vardiya ve açık gün hariç: onlar her [load]'da taze eklenir). */
    private class Files(
        val key: String, val version: Long,
        val shifts: List<Earnings.Shift>, val jobs: List<Earnings.Job>, val rawJobs: List<JSONObject>,
        val transfers: List<Earnings.Transfer>, val incoming: List<Earnings.Incoming>,
        val expenses: List<Earnings.Expense>, val days: List<Earnings.Span>,
    )

    @Volatile private var files: Files? = null

    /**
     * 18.12 kaydı (v0.9.79 taraması): her rapor beş dosyayı baştan okuyordu (ana ekran 3 sn'de bir, perde satırı üç kez).
     * Kayıtlar bellekte tutulur; [Store] bu dosyalardan birine yazınca sayaç değişir ve bir kez yeniden okunur.
     */
    private fun files(ctx: Context): Files {
        val key = Store.dataDir(ctx).path
        val v = Store.version(FINANCE_FILES)
        files?.let { if (it.key == key && it.version == v) return it }
        // Vardiya kapanırken saklanan yakıt hesabı; eski kayıtlarda yoktur (şimdiki ayar kullanılır)
        fun fuelOf(s: JSONObject): Earnings.Fuel? {
            val price = s.optDouble("fuelPrice", Double.NaN); val cons = s.optDouble("consumption", Double.NaN)
            return if (price.isNaN() || cons.isNaN() || price < 0 || cons < 0) null else Earnings.Fuel(price, cons)
        }
        val shifts = Store.readAll(ctx, Store.SHIFTS).map { s ->
            Earnings.Shift(
                s.optLong("start"), s.optLong("end"),
                s.optDouble("empty", 0.0), s.optDouble("pickup", 0.0), s.optDouble("trip", 0.0), fuelOf(s),
                s.optDouble("personal", 0.0),
            )
        }
        val rawJobs = Store.readAll(ctx, Store.JOBS)
        val jobs = rawJobs.map { j ->
            Earnings.Job(
                j.optLong("accepted"), j.optString("status") != "iptal",
                j.optDouble("passenger", 0.0), j.optDouble("bonus", 0.0),
                j.optDouble("gpsPickupKm", 0.0) + j.optDouble("gpsTripKm", 0.0), j.optDouble("offerKm", 0.0),
            )
        }
        val transfers = Store.readAll(ctx, Expenses.PAYMENTS).map {
            Earnings.Transfer(it.optLong("t"), it.optLong("job"), it.optDouble("amount", 0.0))
        }
        val incoming = Store.readAll(ctx, Expenses.INCOME).map { Earnings.Incoming(it.optLong("t"), it.optDouble("amount", 0.0)) }
        // Harcamalar: elle girilenler + karttan yakalananlar. Aynı alımın çift kaydı bir kez sayılır.
        val expenses = Expenses.counted(ctx, Long.MIN_VALUE).map {
            Earnings.Expense(
                it.optLong("t"), it.optDouble("amount", 0.0), it.optString("category", "Diğer").ifBlank { "Diğer" },
                it.optString("pkg"), it.optDouble("liters", 0.0), Expenses.isBusiness(it),
            )
        }
        val days = Store.readAll(ctx, Store.DAYS).mapNotNull { d ->
            val st = d.optLong("start"); val en = d.optLong("end")
            if (st > 0L && en >= st) Earnings.Span(st, en, d.optLong("expFrom", st)) else null
        }
        return Files(key, v, shifts, jobs, rawJobs, transfers, incoming, expenses, days).also { files = it }
    }

    /** İş kayıtları (ham), bellekten: ana ekranın "Son işler" listesi dosya okumasın. */
    fun rawJobs(ctx: Context): List<JSONObject> = files(ctx).rawJobs

    /** Kayıtlar (bellekten) + süren vardiya + çalışma günleri: bütün dönemler bundan hesaplanır ([Earnings.Book]). */
    fun load(ctx: Context): Earnings.Book {
        val now = System.currentTimeMillis()
        val f = files(ctx)
        val shifts = if (!Tracker.shiftActive) f.shifts else f.shifts + Earnings.Shift(
            Tracker.shiftStart, now, Tracker.emptyKm, Tracker.pickupKm, Tracker.tripKm, personalKm = Tracker.personalKm)
        // Çalışma günleri: kayıtlı günler + (kaydı yoksa) son kapatılan gün + açık gün
        val spans = f.days.toMutableList()
        val ls = WorkDay.lastStart(ctx); val le = WorkDay.lastEnd(ctx)
        if (ls > 0L && le >= ls && spans.none { it.start == ls }) spans += Earnings.Span(ls, le, WorkDay.lastExpFrom(ctx))
        val open = WorkDay.start(ctx)
        if (open > 0L) spans += Earnings.Span(open, Long.MAX_VALUE, WorkDay.expFrom(ctx))
        // 18.12 kaydı: gün kapalıyken karttan yakalanan kişisel harcama (market, giden transfer) "sıradaki gün"ü başlatıp
        // son günün sonucunu ekrandan siliyordu (₺0, 0 iş). Yalnız neti etkileyen gider (iş gideri; yakıt alımı değil) başlatır.
        val pending = if (pendingOpens(open, le, f.expenses)) le + 1 else 0L
        return Earnings.Book(now, shifts, f.jobs, f.transfers, f.incoming, f.expenses, Prefs(ctx).fuel, spans, pending)
    }

    /** Gün kapalıyken ([open] yok) son kapanıştan ([lastEnd]) sonra neti etkileyen gider var mı: "sıradaki gün" açılır. */
    fun pendingOpens(open: Long, lastEnd: Long, expenses: List<Earnings.Expense>): Boolean =
        open <= 0L && lastEnd > 0L && expenses.any { it.t > lastEnd && it.business && it.category != Earnings.FUEL_CAT }

    /**
     * [from] gününden başlayarak [days] günün hesabı (grafik için), tek okumayla. Sütunlar çalışma gününe göredir:
     * bir çalışma günü, başladığı takvim gününe yazılır ([Earnings.Book.daily]).
     */
    fun daily(ctx: Context, from: Long, days: Int): List<Earnings.Totals> = load(ctx).daily(from, days)

    /**
     * "Bugün" = çalışma günü: sürücü "Günü bitir" diyene kadar sürer, gece yarısında sıfırlanmaz.
     * Açık gün yoksa en son kapatılan gün gösterilir.
     */
    fun today(ctx: Context): Earnings.Totals = today(ctx, load(ctx))

    fun today(ctx: Context, l: Earnings.Book): Earnings.Totals {
        val title = "Günlük rapor (Z)"
        val s = WorkDay.start(ctx)
        val day = Earnings.Kind.WORKDAY
        if (s > 0L) return l.workDay(title, Earnings.Span(s, Long.MAX_VALUE, WorkDay.expFrom(ctx)))
        // Gün kapalıyken harcama girildiyse (paket, yakıt alımı) sıradaki günün hesabı gösterilir
        if (l.pendingFrom > 0L) return l.period(title, day, l.pendingFrom, skipWeekly = l.earlierSameDate(l.pendingFrom + 1))
        val ls = WorkDay.lastStart(ctx); val le = WorkDay.lastEnd(ctx)
        if (ls > 0L && le >= ls) return l.workDay(title, Earnings.Span(ls, le, WorkDay.lastExpFrom(ctx)))
        return l.period(title, day, dayStart())
    }

    /** Gün kapalı ve son gün kapatıldıktan sonra gider girilmiş: bu giderler sıradaki güne yazılır. */
    fun todayPending(ctx: Context): Boolean {
        if (WorkDay.isOpen(ctx)) return false
        val le = WorkDay.lastEnd(ctx)
        // Yakıt alımı gider değil (yaktıkça düşülür): yalnız yakıt alındıysa kapanan günün sonucu ekranda kalır
        return le > 0L && load(ctx).pendingFrom > 0L
    }

    /** Bu günün giderlerinin sayılmaya başladığı an ([today] ile aynı kural). */
    fun todayFrom(ctx: Context): Long = when {
        WorkDay.isOpen(ctx) -> WorkDay.expFrom(ctx)
        WorkDay.lastEnd(ctx) > 0L -> WorkDay.lastEnd(ctx) + 1
        else -> dayStart()
    }

    fun dayText(t: Earnings.Totals, end: Long): String = Earnings.daySummary(t, end)
    // 18.12 kaydı: hafta ve ay da çalışma gününe yaslanır (pazar başlayıp pazartesiye sarkan gün pazarın haftasındadır)
    fun week(ctx: Context) = week(load(ctx))
    fun week(l: Earnings.Book) = l.calendar("Haftalık rapor", weekStart())
    fun month(ctx: Context) = load(ctx).calendar("Aylık rapor", monthStart())

    /** Süren vardiya: günle aynı tanımla net (brüt − yakıt − Martı payı − iş giderleri) ([Earnings.Book.shift]). */
    fun live(ctx: Context): Earnings.Totals? = live(load(ctx))
    fun live(l: Earnings.Book): Earnings.Totals? {
        if (!Tracker.shiftActive) return null
        return l.shift("Bu vardiya", Tracker.shiftStart)
    }

    // ------------------------------------------------------------ metin

    fun text(t: Earnings.Totals): String = Earnings.text(t, System.currentTimeMillis())

    fun shiftText(ctx: Context, o: JSONObject): String {
        val t = load(ctx).shift("Vardiya", o.optLong("start"), o.optLong("end") + 1)
        return Earnings.shiftSummary(t, o.optLong("end"))
    }

    /** İş listesinin satırı: kayıt + bu işe eşleşen havale (yoksa null) → ele geçen, bahşiş, eksik. */
    class JobRow(val owed: Double, val got: Double?, val bonus: Double, val done: Boolean) {
        val received: Double get() = if (!done) 0.0 else Earnings.receivedOf(owed, got)
        val tip: Double get() = if (!done || got == null) 0.0 else Earnings.tipOf(owed, got)
        val shortfall: Double get() = if (!done || got == null || owed <= 0 || got >= owed) 0.0 else owed - got
        /** Brüte giren: alınan + bonus. Dönemin satırlarının toplamı [Earnings.Totals.gross] ile aynıdır. */
        val gross: Double get() = if (done) received + bonus else 0.0
    }

    /**
     * 18.12 kaydı (v0.9.79 taraması): iş listesinde yalnız borç (₺254) yazıyordu, havale fazlası (₺255 − ₺254) yalnız
     * rapor toplamındaydı: liste 1384, brüt 1385. Listeye "Alınan", "Bahşiş" ve TOPLAM satırı eklendi; toplam = brüt.
     */
    fun jobsCsv(ctx: Context, from: Long, to: Long = Long.MAX_VALUE): String =
        jobsCsv(Store.readAll(ctx, Store.JOBS), Store.readAll(ctx, Expenses.PAYMENTS), from, to)

    fun jobsCsv(jobs: List<JSONObject>, payments: List<JSONObject>, from: Long, to: Long = Long.MAX_VALUE): String = buildString {
        append('\uFEFF')
        append("Tarih;Saat;Durum;Seviye;Teklif ücreti;Yolcudan;Alınan;Bahşiş;Bonus;Teklif km;GPS km;TL/km;Ödeme\n")
        val paid = HashMap<Long, Double>()
        payments.forEach { paid[it.optLong("job")] = (paid[it.optLong("job")] ?: 0.0) + it.optDouble("amount", 0.0) }
        fun n(v: Double) = String.format(tr, "%.1f", v)
        var owed = 0.0; var got = 0.0; var tips = 0.0; var bonus = 0.0
        jobs.filter { it.optLong("accepted") in from until to }.forEach { j ->
            val t = Date(j.optLong("accepted"))
            val gps = j.optDouble("gpsPickupKm", 0.0) + j.optDouble("gpsTripKm", 0.0)
            val done = j.optString("status") != "iptal"
            val r = JobRow(j.optDouble("passenger", 0.0), paid[j.optLong("accepted")].takeIf { done }, j.optDouble("bonus", 0.0), done)
            if (done) { owed += r.owed; got += r.received; tips += r.tip; bonus += r.bonus }
            append("${dayFmt.format(t)};${timeFmt.format(t)};${j.optString("status")};${j.optString("level")};")
            append("${n(j.optDouble("fare", 0.0))};${n(r.owed)};${n(r.received)};${n(r.tip)};${n(r.bonus)};")
            append("${n(j.optDouble("offerKm", 0.0))};${n(gps)};${n(j.optDouble("tlPerKm", 0.0))};")
            append((if (r.got != null) "Havale" else j.optString("payMethod", "Nakit").ifBlank { "Nakit" }) + "\n")
        }
        append("TOPLAM;;;;;${n(owed)};${n(got)};${n(tips)};${n(bonus)};;;;Brüt ${n(got + bonus)}\n")
    }

    // ------------------------------------------------------------ dosya

    private val isoDay = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val isoMonth = SimpleDateFormat("yyyy-MM", Locale.US)

    /** Raporu Belgeler/Asistan/Raporlar klasörüne yazar (aynı adlıysa üstüne); paylaşmak için kopyaları döner. */
    fun export(ctx: Context, t: Earnings.Totals): List<File> {
        val (kind, tag) = when {
            t.title.startsWith("Gün") -> "gunluk" to isoDay.format(Date(t.from))
            t.title.startsWith("Haf") -> "haftalik" to isoDay.format(Date(t.from))
            t.title.startsWith("Ay") -> "aylik" to isoMonth.format(Date(t.from))
            else -> "vardiya" to SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date(t.from))
        }
        val txtName = "TagAsistan_${kind}_$tag.txt"
        val csvName = "TagAsistan_${kind}_${tag}_isler.csv"
        val txt = text(t) + "\nÖneriler:\n" + recommendations(ctx).joinToString("\n") { "• $it" } + "\n"
        val csv = jobsCsv(ctx, t.from, t.to)
        saveToDownloads(ctx, txtName, "text/plain", txt)
        saveToDownloads(ctx, csvName, "text/csv", csv)
        val a = File(ctx.cacheDir, txtName).apply { writeText(txt) }
        val b = File(ctx.cacheDir, csvName).apply { writeText(csv) }
        Recorder.log(ctx, "RAPOR", "Kaydedildi: $txtName")
        return listOf(a, b)
    }

    /**
     * Otomatik kayıt: bugünün raporunu yazar; biten hafta ve ay için
     * daha önce yazılmadıysa haftalık ve aylık raporu da yazar.
     */
    fun autoSave(ctx: Context, includeToday: Boolean) {
        try {
            val sp = ctx.getSharedPreferences("tag_asistan", Context.MODE_PRIVATE)
            if (includeToday) {
                // Günlük rapor çalışma gününe göre yazılır (gece yarısını geçse de tek gün)
                export(ctx, today(ctx))
            }
            val thisWeek = weekStart()
            val lastWeek = thisWeek - 7L * 24 * 3600 * 1000
            if (sp.getLong("autoWeekSaved", 0L) < lastWeek && Store.readAll(ctx, Store.SHIFTS).any { it.optLong("start") in lastWeek until thisWeek }) {
                export(ctx, load(ctx).calendar("Haftalık rapor", lastWeek, thisWeek))
                sp.edit().putLong("autoWeekSaved", lastWeek).apply()
            }
            val thisMonth = monthStart()
            val lastMonth = Calendar.getInstance().apply { timeInMillis = thisMonth; add(Calendar.MONTH, -1) }.timeInMillis
            if (sp.getLong("autoMonthSaved", 0L) < lastMonth && Store.readAll(ctx, Store.SHIFTS).any { it.optLong("start") in lastMonth until thisMonth }) {
                export(ctx, load(ctx).calendar("Aylık rapor", lastMonth, thisMonth))
                sp.edit().putLong("autoMonthSaved", lastMonth).apply()
            }
        } catch (e: Exception) {
            Recorder.log(ctx, "RAPOR", "Otomatik kayıt hatası: ${e.message}")
        }
    }

    /** Ayar dosyasında duran ama ayar olmayan kayıtlar: sıfırlamada yalnız bunlar silinir. */
    private val RECORD_KEYS = listOf(
        "dayKey", "dayJobs", "dayGross", "dayBonus", "dayKm",
        "pkgStart", "pkgNet", "pkgKm", "pkgJobs", "pkgDoneAt", "pkgHistory",
        "refuelHistory", "lastOffer", "autoWeekSaved", "autoMonthSaved",
        "workDayStart", "workDayLastStart", "workDayLastEnd",
        "balanceBase", "balanceAt",
    )

    /**
     * Kayıtları sıfırlar: işler, vardiyalar, harcamalar, gelen paralar, yakıt alımları, paket ve saat
     * istatistikleri. Ayarlara dokunmaz (14.12 18:13 kaydı: sıfırlama otomatik kabulü ve otomatik yol tarifini
     * de kapatmıştı, 220 ve 296 TL'lik işler perdede bekleyip kaçtı).
     * Önce yedek alınır; yedek alınamazsa hiçbir şey silinmez. Yedek dosyasını döner (silinmediyse null).
     */
    fun resetAll(ctx: Context): File? {
        if (Tracker.shiftActive) return null
        val backup = Backup.export(ctx) ?: return null
        Store.allFiles(ctx).forEach { it.delete() }
        Store.bumpAll(); Finance.clear()
        Tracker.clearCaches()
        Expenses.resetMigration(); Ledger.resetMigration()
        val ed = ctx.getSharedPreferences("tag_asistan", Context.MODE_PRIVATE).edit()
        RECORD_KEYS.forEach { ed.remove(it) }
        ed.putLong("workDayLastEnd", System.currentTimeMillis()).commit()
        Recorder.log(ctx, "RAPOR", "Kayıtlar sıfırlandı, ayarlar korundu · yedek: ${backup.name}")
        return backup
    }

    private fun saveToDownloads(ctx: Context, name: String, mime: String, content: String) {
        PublicFiles.save(ctx, PublicFiles.REPORTS, name, mime) { it.write(content.toByteArray()) }
    }

    // ------------------------------------------------------------ istatistik ve öneri

    /** Saat önerileri ve trafik notları. En az 30 dk çalışılmış saatler dikkate alınır. */
    fun recommendations(ctx: Context): List<String> {
        val hours = Store.readObj(ctx, Store.HOURS)
        data class Slot(val day: Int, val hour: Int, val onlineH: Double, val net: Double, val speed: Double, val offers: Double)
        val slots = hours.keys().asSequence().mapNotNull { k ->
            val parts = k.split("-")
            val b = hours.optJSONObject(k) ?: return@mapNotNull null
            val online = b.optDouble("onlineSec", 0.0) / 3600.0
            if (online < 0.5) return@mapNotNull null
            val moveH = b.optDouble("moveSec", 0.0) / 3600.0
            val speed = if (moveH > 0.05) b.optDouble("km", 0.0) / moveH else 0.0
            Slot(parts[0].toInt(), parts[1].toInt(), online, b.optDouble("net", 0.0), speed, b.optDouble("offers", 0.0))
        }.toList()
        if (slots.size < 4) return listOf("Öneri için biraz daha veri lazım (en az birkaç vardiya).")

        val out = mutableListOf<String>()
        val todayIdx = ((Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1
        val todays = slots.filter { it.day == todayIdx }.sortedByDescending { it.net / it.onlineH }
        if (todays.isNotEmpty()) {
            out += "Bugün (${DAYS[todayIdx - 1]}) en kârlı saatler: " + todays.take(3).joinToString(", ") {
                "${it.hour}:00 (${money(it.net / it.onlineH)}/sa)"
            }
        }
        val byHour = slots.groupBy { it.hour }.mapValues { (_, l) -> l.sumOf { it.net } / l.sumOf { it.onlineH } }
        val best = byHour.entries.sortedByDescending { it.value }.take(3)
        out += "Genel en kârlı saatler: " + best.joinToString(", ") { "${it.key}:00 (${money(it.value)}/sa)" }
        val worst = byHour.entries.sortedBy { it.value }.take(2)
        out += "En az kazandıran saatler: " + worst.joinToString(", ") { "${it.key}:00 (${money(it.value)}/sa)" }
        val slow = slots.filter { it.speed > 0 }.groupBy { it.hour }
            .mapValues { (_, l) -> l.map { it.speed }.average() }.entries.sortedBy { it.value }.take(2)
        if (slow.isNotEmpty()) {
            out += "Trafiğin en yoğun olduğu saatler: " + slow.joinToString(", ") {
                "${it.key}:00 (ort. ${it.value.roundToInt()} km/sa)"
            }
        }
        return out
    }

    /** Son 4 haftanın GPS km ortalamasıyla paket payını günceller (en az 7 günlük veri varsa). */
    fun updateExpectedKm(ctx: Context) {
        val since = System.currentTimeMillis() - 28L * 24 * 3600 * 1000
        val shifts = Store.readAll(ctx, Store.SHIFTS).filter { it.optLong("start") >= since }
        if (shifts.isEmpty()) return
        val first = shifts.minOf { it.optLong("start") }
        val days = (System.currentTimeMillis() - first) / (24.0 * 3600 * 1000)
        if (days < 7) return
        // Şahsi yol ("Müsait değil"ken) paketin iş km'sine girmez
        val kmTotal = shifts.sumOf { it.optDouble("empty", 0.0) + it.optDouble("pickup", 0.0) + it.optDouble("trip", 0.0) }
        val perWeek = kmTotal / (days / 7.0)
        if (perWeek > 50) Prefs(ctx).expectedKmPerWeek = perWeek.toFloat()
    }

    // ------------------------------------------------------------ GPS'ten öğrenilenler

    /** Biten işlerden km oranını yeniden hesaplar ve saklar ([GpsLearn.factors]). */
    fun updateKmFactors(ctx: Context): GpsLearn.Factors {
        val samples = Store.readAll(ctx, Store.JOBS)
            .filter { it.optString("status") == "tamam" && !it.optBoolean("multiStop", false) }
            .map {
                GpsLearn.Sample(
                    it.optDouble("offerPickupKm", 0.0), it.optDouble("offerTripKm", 0.0),
                    it.optDouble("gpsPickupKm", 0.0), it.optDouble("gpsTripKm", 0.0),
                )
            }
        val f = GpsLearn.factors(samples)
        Prefs(ctx).saveKmFactors(f)
        return f
    }

    /** Yakıt alımları ile vardiya km'sinden ölçülen tüketim (L/100 km); veri azsa null. */
    fun realConsumption(ctx: Context): Double? {
        val fills = Store.readAll(ctx, Store.FUEL).mapNotNull { o ->
            o.optDouble("liters", 0.0).takeIf { it > 0 }?.let { GpsLearn.Fill(o.optLong("t"), it) }
        }
        if (fills.size < 3) return null
        val shifts = Store.readAll(ctx, Store.SHIFTS)
        return GpsLearn.consumption(fills) { a, b ->
            shifts.filter { it.optLong("start") in a..b }.sumOf {
                it.optDouble("empty", 0.0) + it.optDouble("pickup", 0.0) + it.optDouble("trip", 0.0) + it.optDouble("personal", 0.0)
            }
        }
    }

    /**
     * Otomatik günlük hedef: son 4 haftada en az 1 saat çalışılan günlerin net ortancası, 50'ye yuvarlı (en az 5 gün).
     * Günler çalışma günüdür ([daily]).
     */
    fun updateAutoTarget(ctx: Context) {
        val start = dayStart() - 28L * 24 * 3600 * 1000
        val days = daily(ctx, start, 28).filter { it.onlineMin >= 60 }.map { it.net }
        if (days.size < 5) return
        val v = Earnings.round50(GpsLearn.median(days))
        if (v > 0) Prefs(ctx).autoDailyTarget = v.toFloat()
    }

    /** Gün × saat ısı haritası için saat başı net (TL/saat); 30 dk'dan az çalışılan saat null. [0..6][0..23], 0 = Pazartesi. */
    fun hourGrid(ctx: Context): Array<Array<Double?>> {
        val hours = Store.readObj(ctx, Store.HOURS)
        val g = Array(7) { arrayOfNulls<Double>(24) }
        hours.keys().forEach { k ->
            val p = k.split("-"); if (p.size != 2) return@forEach
            val d = (p[0].toIntOrNull() ?: return@forEach) - 1
            val h = p[1].toIntOrNull() ?: return@forEach
            if (d !in 0..6 || h !in 0..23) return@forEach
            val b = hours.optJSONObject(k) ?: return@forEach
            val online = b.optDouble("onlineSec", 0.0) / 3600.0
            if (online >= 0.5) g[d][h] = b.optDouble("net", 0.0) / online
        }
        return g
    }

    /** Bölge sayaçları ([Store.ZONES]). */
    fun zones(ctx: Context): List<GpsLearn.Zone> {
        val o = Store.readObj(ctx, Store.ZONES)
        return o.keys().asSequence().mapNotNull { k ->
            val b = o.optJSONObject(k) ?: return@mapNotNull null
            GpsLearn.Zone(k, b.optDouble("offers", 0.0).toInt(), b.optDouble("jobs", 0.0).toInt(), b.optDouble("net", 0.0))
        }.toList()
    }
}

/**
 * Çalışma günü: ilk vardiya başlayınca açılır, sürücü "Günü bitir" diyene kadar açık kalır.
 * Mola için vardiyayı bitirmek günü kapatmaz; gece yarısı da kapatmaz.
 */
object WorkDay {
    private const val STALE_GAP_MS = 4 * 3_600_000L
    private fun sp(ctx: Context) = ctx.getSharedPreferences("tag_asistan", Context.MODE_PRIVATE)

    fun start(ctx: Context): Long = sp(ctx).getLong("workDayStart", 0L)
    fun isOpen(ctx: Context) = start(ctx) > 0L
    fun lastStart(ctx: Context): Long = sp(ctx).getLong("workDayLastStart", 0L)
    fun lastEnd(ctx: Context): Long = sp(ctx).getLong("workDayLastEnd", 0L)

    /**
     * Açık günün giderlerinin sayılmaya başladığı an: bir önceki günün kapanışı. Gün kapalıyken
     * (vardiya başlamadan) alınan yakıt ve paket böylece yeni güne yazılır. İlk günde takvim gününün başı.
     */
    fun expFrom(ctx: Context): Long {
        val s = start(ctx); val le = lastEnd(ctx)
        return if (le in 1 until s) le + 1 else minOf(s, Reports.dayStart(s))
    }

    /** Son kapatılan günün gider başlangıcı. */
    fun lastExpFrom(ctx: Context): Long = sp(ctx).getLong("workDayLastExpFrom", lastStart(ctx))

    /** Gün açık değilse açar. İlk kullanımda bugün daha önce yapılan işler de güne dahil edilir. */
    fun open(ctx: Context, now: Long) {
        if (isOpen(ctx)) return
        val first = !sp(ctx).contains("workDayLastEnd")
        val from = if (first) minOf(now, Reports.dayStart(now)) else now
        sp(ctx).edit().putLong("workDayStart", from).apply()
        Store.bumpAll()
        Recorder.log(ctx, "GÜN", "Yeni gün başladı")
    }

    fun lastShiftEnd(ctx: Context): Long =
        Store.readAll(ctx, Store.SHIFTS).maxOfOrNull { it.optLong("end") } ?: 0L

    /** Önceki bir tarihte başlamış ve uzun süredir çalışılmamış açık gün: sürücüye sorulur. */
    fun stale(ctx: Context, now: Long = System.currentTimeMillis()): Boolean {
        val s = start(ctx)
        if (s <= 0L || Tracker.shiftActive) return false
        if (Reports.dayStart(s) >= Reports.dayStart(now)) return false
        return now - maxOf(lastShiftEnd(ctx), s) >= STALE_GAP_MS
    }

    /** Günü [end] anında kapatır, günlük raporu yazar, özet metni döner. Vardiya açıkken çağrılmaz. */
    fun close(ctx: Context, end: Long): String {
        val s = start(ctx)
        if (s <= 0L || Tracker.shiftActive) return ""
        val e = end.coerceAtLeast(s)
        val xf = expFrom(ctx)
        sp(ctx).edit().putLong("workDayLastStart", s).putLong("workDayLastEnd", e)
            .putLong("workDayLastExpFrom", xf).remove("workDayStart").apply()
        // 18.12 kaydı: kapanan gün kaydedilir; hafta çubukları ve otomatik hedef takvim günü yerine bu günlerden hesaplanır
        Store.append(ctx, Store.DAYS, JSONObject().put("start", s).put("end", e).put("expFrom", xf))
        Store.bumpAll()
        val t = Reports.load(ctx).workDay("Günlük rapor (Z)", Earnings.Span(s, e, xf))
        val summary = Reports.dayText(t, e)
        Recorder.log(ctx, "GÜN", "Bitti · " + summary.replace("\n", " · "))
        try { Reports.export(ctx, t) } catch (ex: Exception) { Recorder.log(ctx, "RAPOR", "Gün raporu yazılamadı: ${ex.message}") }
        return summary
    }
}
