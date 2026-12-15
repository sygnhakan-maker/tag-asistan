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

    /**
     * Dönemin kazanç tablosu ([Earnings.compute]): brüt, yakılan yakıt, Martı payı, diğer giderler, net.
     * [kind]: vardiya, çalışma günü ya da takvim aralığı (haftalık paketin günlere bölünmesi buna bağlıdır).
     * [expFrom]: harcamaların sayılmaya başladığı an. Çalışma gününde, bir önceki gün kapatıldıktan sonra
     * (vardiya başlamadan) girilen paket ve harcama da o günündür; onun dışında [from] ile aynıdır.
     */
    fun period(
        ctx: Context, title: String, kind: Earnings.Kind,
        from: Long, to: Long = Long.MAX_VALUE, expFrom: Long = from,
    ): Earnings.Totals = load(ctx).period(title, kind, from, to, expFrom)

    /** Dosyalardan bir kez okunmuş kayıtlar: birçok dönemi (gün gün grafik) aynı okumayla hesaplamak için. */
    class Loaded(
        private val now: Long,
        val shifts: List<Earnings.Shift>, val jobs: List<Earnings.Job>,
        private val transfers: List<Earnings.Transfer>, private val incoming: List<Earnings.Incoming>,
        private val expenses: List<Earnings.Expense>, private val fuel: Earnings.Fuel,
    ) {
        fun period(title: String, kind: Earnings.Kind, from: Long, to: Long = Long.MAX_VALUE, expFrom: Long = from) =
            Earnings.compute(Earnings.Input(title, kind, from, to, expFrom, now, shifts, jobs, transfers, incoming, expenses, fuel))
    }

    fun load(ctx: Context): Loaded {
        val now = System.currentTimeMillis()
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
        }.toMutableList()
        if (Tracker.shiftActive) {
            shifts += Earnings.Shift(Tracker.shiftStart, now, Tracker.emptyKm, Tracker.pickupKm, Tracker.tripKm,
                personalKm = Tracker.personalKm)
        }
        val jobs = Store.readAll(ctx, Store.JOBS).map { j ->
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
                it.optString("pkg"), it.optDouble("liters", 0.0),
            )
        }
        return Loaded(now, shifts, jobs, transfers, incoming, expenses, Prefs(ctx).fuel)
    }

    /** [from] gününden başlayarak [days] takvim gününün hesabı (grafik için), tek okumayla. */
    fun daily(ctx: Context, from: Long, days: Int): List<Earnings.Totals> {
        val l = load(ctx)
        return (0 until days).map { k ->
            val a = Calendar.getInstance().apply { timeInMillis = dayStart(from); add(Calendar.DAY_OF_YEAR, k) }.timeInMillis
            val b = Calendar.getInstance().apply { timeInMillis = a; add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
            l.period("Gün", Earnings.Kind.CALENDAR, a, b)
        }
    }

    /**
     * "Bugün" = çalışma günü: sürücü "Günü bitir" diyene kadar sürer, gece yarısında sıfırlanmaz.
     * Açık gün yoksa en son kapatılan gün gösterilir.
     */
    fun today(ctx: Context): Earnings.Totals {
        val s = WorkDay.start(ctx)
        val day = Earnings.Kind.WORKDAY
        if (s > 0L) return period(ctx, "Günlük rapor (Z)", day, s, expFrom = WorkDay.expFrom(ctx))
        // Gün kapalıyken harcama girildiyse (paket, yakıt alımı) sıradaki günün hesabı gösterilir
        if (todayPending(ctx)) return period(ctx, "Günlük rapor (Z)", day, WorkDay.lastEnd(ctx) + 1)
        val ls = WorkDay.lastStart(ctx); val le = WorkDay.lastEnd(ctx)
        if (ls > 0L && le >= ls) return period(ctx, "Günlük rapor (Z)", day, ls, le + 1, expFrom = WorkDay.lastExpFrom(ctx))
        return period(ctx, "Günlük rapor (Z)", day, dayStart())
    }

    /** Gün kapalı ve son gün kapatıldıktan sonra gider girilmiş: bu giderler sıradaki güne yazılır. */
    fun todayPending(ctx: Context): Boolean {
        if (WorkDay.isOpen(ctx)) return false
        val le = WorkDay.lastEnd(ctx)
        // Yakıt alımı gider değil (yaktıkça düşülür): yalnız yakıt alındıysa kapanan günün sonucu ekranda kalır
        return le > 0L && Expenses.counted(ctx, le + 1).any { it.optString("category") != "Yakıt" }
    }

    /** Bu günün giderlerinin sayılmaya başladığı an ([today] ile aynı kural). */
    fun todayFrom(ctx: Context): Long = when {
        WorkDay.isOpen(ctx) -> WorkDay.expFrom(ctx)
        WorkDay.lastEnd(ctx) > 0L -> WorkDay.lastEnd(ctx) + 1
        else -> dayStart()
    }

    fun dayText(t: Earnings.Totals, end: Long): String = Earnings.daySummary(t, end)
    fun week(ctx: Context) = period(ctx, "Haftalık rapor", Earnings.Kind.CALENDAR, weekStart())
    fun month(ctx: Context) = period(ctx, "Aylık rapor", Earnings.Kind.CALENDAR, monthStart())

    /** Süren vardiya: brüt, yakılan yakıt ve vardiya kârı ([Earnings.Totals.shiftProfit]); net günün hesabıdır. */
    fun live(ctx: Context): Earnings.Totals? {
        if (!Tracker.shiftActive) return null
        return period(ctx, "Bu vardiya", Earnings.Kind.SHIFT, Tracker.shiftStart)
    }

    // ------------------------------------------------------------ metin

    fun text(t: Earnings.Totals): String = Earnings.text(t, System.currentTimeMillis())

    fun shiftText(ctx: Context, o: JSONObject): String {
        val t = period(ctx, "Vardiya", Earnings.Kind.SHIFT, o.optLong("start"), o.optLong("end") + 1)
        return Earnings.shiftSummary(t, o.optLong("end"))
    }

    fun jobsCsv(ctx: Context, from: Long, to: Long = Long.MAX_VALUE): String = buildString {
        append('﻿')
        append("Tarih;Saat;Durum;Seviye;Teklif ücreti;Yolcudan;Bonus;Teklif km;GPS km;TL/km;Ödeme\n")
        val paid = Store.readAll(ctx, Expenses.PAYMENTS).map { it.optLong("job") }.toSet()
        Store.readAll(ctx, Store.JOBS).filter { it.optLong("accepted") in from until to }.forEach { j ->
            val t = Date(j.optLong("accepted"))
            val gps = j.optDouble("gpsPickupKm", 0.0) + j.optDouble("gpsTripKm", 0.0)
            fun n(v: Double) = String.format(tr, "%.1f", v)
            append("${dayFmt.format(t)};${timeFmt.format(t)};${j.optString("status")};${j.optString("level")};")
            append("${n(j.optDouble("fare", 0.0))};${n(j.optDouble("passenger", 0.0))};${n(j.optDouble("bonus", 0.0))};")
            append("${n(j.optDouble("offerKm", 0.0))};${n(gps)};${n(j.optDouble("tlPerKm", 0.0))};")
            append((if (j.optLong("accepted") in paid) "Havale" else j.optString("payMethod", "Nakit").ifBlank { "Nakit" }) + "\n")
        }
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
                export(ctx, period(ctx, "Haftalık rapor", Earnings.Kind.CALENDAR, lastWeek, thisWeek))
                sp.edit().putLong("autoWeekSaved", lastWeek).apply()
            }
            val thisMonth = monthStart()
            val lastMonth = Calendar.getInstance().apply { timeInMillis = thisMonth; add(Calendar.MONTH, -1) }.timeInMillis
            if (sp.getLong("autoMonthSaved", 0L) < lastMonth && Store.readAll(ctx, Store.SHIFTS).any { it.optLong("start") in lastMonth until thisMonth }) {
                export(ctx, period(ctx, "Aylık rapor", Earnings.Kind.CALENDAR, lastMonth, thisMonth))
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
        Tracker.clearCaches()
        Expenses.resetMigration()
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

    /** Otomatik günlük hedef: son 4 haftada en az 1 saat çalışılan günlerin net ortancası, 50'ye yuvarlı (en az 5 gün). */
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
        val t = Reports.period(ctx, "Günlük rapor (Z)", Earnings.Kind.WORKDAY, s, e + 1, expFrom = xf)
        val summary = Reports.dayText(t, e)
        Recorder.log(ctx, "GÜN", "Bitti · " + summary.replace("\n", " · "))
        try { Reports.export(ctx, t) } catch (ex: Exception) { Recorder.log(ctx, "RAPOR", "Gün raporu yazılamadı: ${ex.message}") }
        return summary
    }
}
