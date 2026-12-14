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

/** Anlık, günlük, haftalık, aylık raporlar; dosyaya yazma; saat önerileri. */
object Reports {
    private val tr = Locale("tr", "TR")
    private fun money(v: Double) = "₺" + String.format(tr, "%,d", v.roundToInt())
    private fun km(v: Double) = String.format(tr, "%.1f km", v)
    private fun hm(min: Long) = "${min / 60} sa ${min % 60} dk"
    private val dayFmt = SimpleDateFormat("dd.MM.yyyy", tr)
    private val dtFmt = SimpleDateFormat("dd.MM.yyyy HH:mm", tr)
    private val timeFmt = SimpleDateFormat("HH:mm", tr)
    private val DAYS = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")

    data class Totals(
        val title: String, val from: Long, val to: Long,
        val shifts: Int, val onlineMin: Long,
        val emptyKm: Double, val pickupKm: Double, val tripKm: Double,
        val jobsDone: Int, val jobsCancel: Int,
        val gross: Double, val bonus: Double,
        val fuelTl: Double, val pkgTl: Double, val fuelBought: Double,
        val expenses: Map<String, Double> = emptyMap(),
        /** Bankaya havale ile gelen ve bir işle eşleşen ödemeler. */
        val transferIn: Double = 0.0,
    ) {
        /** Yolcudan alınan − havale = elden (nakit) alınan. */
        val cashIn get() = (gross - transferIn).coerceAtLeast(0.0)
        /** Yakıt hariç harcamalar (yakıt zaten km × fiyat olarak düşülüyor). */
        val otherExpenses get() = expenses.filterKeys { it != "Yakıt" }.values.sum()
        val pocket get() = net - otherExpenses
        val gpsKm get() = emptyKm + pickupKm + tripKm
        val net get() = gross + bonus - fuelTl - pkgTl
        val netPerHour get() = if (onlineMin > 0) net / (onlineMin / 60.0) else 0.0
        val emptyShare get() = if (gpsKm > 0) emptyKm / gpsKm * 100 else 0.0
    }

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

    fun period(ctx: Context, title: String, from: Long, to: Long = Long.MAX_VALUE): Totals {
        val p = Prefs(ctx)
        val allShifts = Store.readAll(ctx, Store.SHIFTS).toMutableList()
        if (Tracker.shiftActive) {
            allShifts += JSONObject().put("start", Tracker.shiftStart).put("end", System.currentTimeMillis())
                .put("empty", Tracker.emptyKm).put("pickup", Tracker.pickupKm).put("trip", Tracker.tripKm)
        }
        // Gece yarısını geçen vardiya iki güne bölünür: süre ve km, o güne düşen pay kadar sayılır.
        val shifts = allShifts.mapNotNull { s ->
            val st = s.optLong("start"); val en = s.optLong("end").coerceAtLeast(st)
            val a = maxOf(st, from); val b = minOf(en, to)
            if (en > st) {
                if (b <= a) return@mapNotNull null
                val part = (b - a).toDouble() / (en - st).toDouble()
                JSONObject().put("start", a).put("end", b)
                    .put("empty", s.optDouble("empty", 0.0) * part)
                    .put("pickup", s.optDouble("pickup", 0.0) * part)
                    .put("trip", s.optDouble("trip", 0.0) * part)
            } else if (st in from until to) s else null
        }
        val jobs = Store.readAll(ctx, Store.JOBS).filter { it.optLong("accepted") in from until to }
        val done = jobs.filter { it.optString("status") != "iptal" }
        val fuelBought = Store.readAll(ctx, Store.FUEL).filter { it.optLong("t") in from until to }
            .sumOf { it.optDouble("amount", 0.0) }
        val pkg = Store.readAll(ctx, Store.PKGS).filter { it.optLong("t") in from until to }
            .sumOf { it.optDouble("amount", 0.0) }

        val empty = shifts.sumOf { it.optDouble("empty", 0.0) }
        val pick = shifts.sumOf { it.optDouble("pickup", 0.0) }
        val trip = shifts.sumOf { it.optDouble("trip", 0.0) }
        val gps = empty + pick + trip
        val kmForFuel = if (gps > 0.5) gps else done.sumOf { it.optDouble("offerKm", 0.0) }
        val online = shifts.sumOf { (it.optLong("end") - it.optLong("start")).coerceAtLeast(0L) } / 60_000

        // Paket olarak işlenen Martı harcaması zaten "Martı paketi" satırında düşülür; ikinci kez gider sayılmaz.
        val exp = Expenses.list(ctx, from, to).filter { it.optString("pkg").isBlank() }.groupBy { it.optString("category", "Diğer") }
            .mapValues { (_, l) -> l.sumOf { it.optDouble("amount", 0.0) } }

        return Totals(
            title, from, to, shifts.size, online, empty, pick, trip,
            done.size, jobs.size - done.size,
            done.sumOf { it.optDouble("passenger", 0.0) }, done.sumOf { it.optDouble("bonus", 0.0) },
            kmForFuel * p.fuelTlPerKm, pkg, fuelBought, exp,
            Expenses.transferTotal(ctx, done.map { it.optLong("accepted") }.toSet()),
        )
    }

    /**
     * "Bugün" = çalışma günü: sürücü "Günü bitir" diyene kadar sürer, gece yarısında sıfırlanmaz.
     * Açık gün yoksa en son kapatılan gün gösterilir.
     */
    fun today(ctx: Context): Totals {
        val s = WorkDay.start(ctx)
        if (s > 0L) return period(ctx, "Günlük rapor (Z)", s)
        val ls = WorkDay.lastStart(ctx); val le = WorkDay.lastEnd(ctx)
        if (ls > 0L && le >= ls) return period(ctx, "Günlük rapor (Z)", ls, le + 1)
        return period(ctx, "Günlük rapor (Z)", dayStart())
    }

    /** Açık çalışma gününün başlangıcı; açık gün yoksa takvim gününün başı. */
    fun todayFrom(ctx: Context): Long = WorkDay.start(ctx).takeIf { it > 0L } ?: dayStart()

    fun dayText(t: Totals, end: Long): String =
        "Gün ${dtFmt.format(Date(t.from))} – ${timeFmt.format(Date(end))}\n" +
            "Net ${money(t.net)} · ${t.jobsDone} iş · ${km(t.gpsKm)} · ${hm(t.onlineMin)}"
    fun week(ctx: Context) = period(ctx, "Haftalık rapor", weekStart())
    fun month(ctx: Context) = period(ctx, "Aylık rapor", monthStart())

    fun live(ctx: Context): Totals? {
        if (!Tracker.shiftActive) return null
        return period(ctx, "Bu vardiya", Tracker.shiftStart)
    }

    // ------------------------------------------------------------ metin

    fun text(t: Totals): String = buildString {
        val toTxt = if (t.to == Long.MAX_VALUE) dtFmt.format(Date()) else dtFmt.format(Date(t.to))
        append("${t.title}\n${dtFmt.format(Date(t.from))} – $toTxt\n")
        append("────────────────────\n")
        append("NET KAZANÇ:     ${money(t.net)}\n")
        append("Saat başı net:  ${money(t.netPerHour)}\n")
        append("────────────────────\n")
        append("Yolcudan alınan: ${money(t.gross)}\n")
        append("  nakit ${money(t.cashIn)} · havale ${money(t.transferIn)}\n")
        append("Uzak eşleşme bonusu: ${money(t.bonus)}\n")
        append("Yakıt (km × fiyat): −${money(t.fuelTl)}\n")
        if (t.pkgTl > 0) append("Martı paketi: −${money(t.pkgTl)}\n")
        if (t.fuelBought > 0) append("(Pompada ödenen yakıt: ${money(t.fuelBought)})\n")
        append("────────────────────\n")
        append("İş: ${t.jobsDone} tamamlandı" + (if (t.jobsCancel > 0) ", ${t.jobsCancel} iptal" else "") + "\n")
        append("Çalışma: ${hm(t.onlineMin)} (${t.shifts} vardiya)\n")
        append("Km (GPS): ${km(t.gpsKm)}\n")
        append("  boş ${km(t.emptyKm)} (%${t.emptyShare.roundToInt()}) · yolcuya ${km(t.pickupKm)} · yolcuyla ${km(t.tripKm)}\n")
        if (t.gpsKm > 0) append("Km başı net: ${money(t.net / t.gpsKm)}\n")
        if (t.expenses.isNotEmpty()) {
            append("────────────────────\n")
            append("Harcamalar (vardiya sırasında):\n")
            t.expenses.entries.sortedByDescending { it.value }.forEach { (k, v) ->
                append("  $k: ${money(v)}" + (if (k == "Yakıt") " (bilgi, nete tekrar eklenmez)" else "") + "\n")
            }
            append("Toplam (yakıt hariç): −${money(t.otherExpenses)}\n")
            append("CEBİNDE KALAN:  ${money(t.pocket)}\n")
        }
    }

    fun shiftText(ctx: Context, o: JSONObject): String {
        val t = period(ctx, "Vardiya", o.optLong("start"), o.optLong("end") + 1)
        return "Vardiya ${timeFmt.format(Date(t.from))}–${timeFmt.format(Date(o.optLong("end")))}\n" +
            "Net ${money(t.net)} · ${t.jobsDone} iş · ${km(t.gpsKm)} · ${hm(t.onlineMin)}"
    }

    fun jobsCsv(ctx: Context, from: Long, to: Long = Long.MAX_VALUE): String = buildString {
        append('﻿')
        append("Tarih;Saat;Durum;Seviye;Teklif ücreti;Yolcudan;Bonus;Teklif km;GPS km;TL/km;Net;Ödeme\n")
        val paid = Store.readAll(ctx, Expenses.PAYMENTS).map { it.optLong("job") }.toSet()
        Store.readAll(ctx, Store.JOBS).filter { it.optLong("accepted") in from until to }.forEach { j ->
            val t = Date(j.optLong("accepted"))
            val gps = j.optDouble("gpsPickupKm", 0.0) + j.optDouble("gpsTripKm", 0.0)
            fun n(v: Double) = String.format(tr, "%.1f", v)
            append("${dayFmt.format(t)};${timeFmt.format(t)};${j.optString("status")};${j.optString("level")};")
            append("${n(j.optDouble("fare", 0.0))};${n(j.optDouble("passenger", 0.0))};${n(j.optDouble("bonus", 0.0))};")
            append("${n(j.optDouble("offerKm", 0.0))};${n(gps)};${n(j.optDouble("tlPerKm", 0.0))};${n(j.optDouble("net", 0.0))};")
            append((if (j.optLong("accepted") in paid) "Havale" else j.optString("payMethod", "Nakit").ifBlank { "Nakit" }) + "\n")
        }
    }

    // ------------------------------------------------------------ dosya

    private val isoDay = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val isoMonth = SimpleDateFormat("yyyy-MM", Locale.US)

    /** Raporu Belgeler/Asistan/Raporlar klasörüne yazar (aynı adlıysa üstüne); paylaşmak için kopyaları döner. */
    fun export(ctx: Context, t: Totals): List<File> {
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
                export(ctx, period(ctx, "Haftalık rapor", lastWeek, thisWeek))
                sp.edit().putLong("autoWeekSaved", lastWeek).apply()
            }
            val thisMonth = monthStart()
            val lastMonth = Calendar.getInstance().apply { timeInMillis = thisMonth; add(Calendar.MONTH, -1) }.timeInMillis
            if (sp.getLong("autoMonthSaved", 0L) < lastMonth && Store.readAll(ctx, Store.SHIFTS).any { it.optLong("start") in lastMonth until thisMonth }) {
                export(ctx, period(ctx, "Aylık rapor", lastMonth, thisMonth))
                sp.edit().putLong("autoMonthSaved", lastMonth).apply()
            }
        } catch (e: Exception) {
            Recorder.log(ctx, "RAPOR", "Otomatik kayıt hatası: ${e.message}")
        }
    }

    /**
     * Her şeyi sıfırlar: bütün kayıtlar (işler, vardiyalar, harcamalar, gelen paralar, yakıt alımları,
     * paket, saat istatistikleri) ve bütün ayarlar. Yalnız Gemini ve GitHub anahtarları kalır.
     * Önce yedek alınır; yedek alınamazsa hiçbir şey silinmez. Yedek dosyasını döner (silinmediyse null).
     */
    fun resetAll(ctx: Context): File? {
        if (Tracker.shiftActive) return null
        val backup = Backup.export(ctx) ?: return null
        Store.allFiles(ctx).forEach { it.delete() }
        Tracker.clearCaches()
        val sp = ctx.getSharedPreferences("tag_asistan", Context.MODE_PRIVATE)
        val keep = listOf("geminiKey", "geminiModel", "uploadRepo", "uploadToken")
            .mapNotNull { k -> sp.getString(k, null)?.let { k to it } }
        val ed = sp.edit().clear()
        keep.forEach { (k, v) -> ed.putString(k, v) }
        ed.putLong("workDayLastEnd", System.currentTimeMillis()).commit()
        Recorder.log(ctx, "RAPOR", "Her şey sıfırlandı · yedek: ${backup.name}")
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
        val kmTotal = shifts.sumOf { it.optDouble("empty", 0.0) + it.optDouble("pickup", 0.0) + it.optDouble("trip", 0.0) }
        val perWeek = kmTotal / (days / 7.0)
        if (perWeek > 50) Prefs(ctx).expectedKmPerWeek = perWeek.toFloat()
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
        sp(ctx).edit().putLong("workDayLastStart", s).putLong("workDayLastEnd", e).remove("workDayStart").apply()
        val t = Reports.period(ctx, "Günlük rapor (Z)", s, e + 1)
        val summary = Reports.dayText(t, e)
        Recorder.log(ctx, "GÜN", "Bitti · " + summary.replace("\n", " · "))
        try { Reports.export(ctx, t) } catch (ex: Exception) { Recorder.log(ctx, "RAPOR", "Gün raporu yazılamadı: ${ex.message}") }
        return summary
    }
}
