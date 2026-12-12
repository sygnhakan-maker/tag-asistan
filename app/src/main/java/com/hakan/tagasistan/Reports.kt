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
    ) {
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
        val shifts = Store.readAll(ctx, Store.SHIFTS).filter { it.optLong("start") in from until to }.toMutableList()
        if (Tracker.shiftActive && Tracker.shiftStart in from until to) {
            shifts += JSONObject().put("start", Tracker.shiftStart).put("end", System.currentTimeMillis())
                .put("empty", Tracker.emptyKm).put("pickup", Tracker.pickupKm).put("trip", Tracker.tripKm)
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

        return Totals(
            title, from, to, shifts.size, online, empty, pick, trip,
            done.size, jobs.size - done.size,
            done.sumOf { it.optDouble("passenger", 0.0) }, done.sumOf { it.optDouble("bonus", 0.0) },
            kmForFuel * p.fuelTlPerKm, pkg, fuelBought
        )
    }

    fun today(ctx: Context) = period(ctx, "Günlük rapor (Z)", dayStart())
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
    }

    fun shiftText(ctx: Context, o: JSONObject): String {
        val t = period(ctx, "Vardiya", o.optLong("start"), o.optLong("end") + 1)
        return "Vardiya ${timeFmt.format(Date(t.from))}–${timeFmt.format(Date(o.optLong("end")))}\n" +
            "Net ${money(t.net)} · ${t.jobsDone} iş · ${km(t.gpsKm)} · ${hm(t.onlineMin)}"
    }

    fun jobsCsv(ctx: Context, from: Long, to: Long = Long.MAX_VALUE): String = buildString {
        append('﻿')
        append("Tarih;Saat;Durum;Seviye;Teklif ücreti;Yolcudan;Bonus;Teklif km;GPS km;TL/km;Net\n")
        Store.readAll(ctx, Store.JOBS).filter { it.optLong("accepted") in from until to }.forEach { j ->
            val t = Date(j.optLong("accepted"))
            val gps = j.optDouble("gpsPickupKm", 0.0) + j.optDouble("gpsTripKm", 0.0)
            fun n(v: Double) = String.format(tr, "%.1f", v)
            append("${dayFmt.format(t)};${timeFmt.format(t)};${j.optString("status")};${j.optString("level")};")
            append("${n(j.optDouble("fare", 0.0))};${n(j.optDouble("passenger", 0.0))};${n(j.optDouble("bonus", 0.0))};")
            append("${n(j.optDouble("offerKm", 0.0))};${n(gps)};${n(j.optDouble("tlPerKm", 0.0))};${n(j.optDouble("net", 0.0))}\n")
        }
    }

    // ------------------------------------------------------------ dosya

    /** Raporu İndirilenler/TagAsistan klasörüne yazar; paylaşmak için kopyaları döner. */
    fun export(ctx: Context, t: Totals): List<File> {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val kind = when {
            t.title.startsWith("Gün") -> "gunluk"
            t.title.startsWith("Haf") -> "haftalik"
            t.title.startsWith("Ay") -> "aylik"
            else -> "vardiya"
        }
        val txtName = "TagAsistan_${kind}_$stamp.txt"
        val csvName = "TagAsistan_${kind}_isler_$stamp.csv"
        val txt = text(t) + "\nÖneriler:\n" + recommendations(ctx).joinToString("\n") { "• $it" } + "\n"
        val csv = jobsCsv(ctx, t.from, t.to)
        saveToDownloads(ctx, txtName, "text/plain", txt)
        saveToDownloads(ctx, csvName, "text/csv", csv)
        val a = File(ctx.cacheDir, txtName).apply { writeText(txt) }
        val b = File(ctx.cacheDir, csvName).apply { writeText(csv) }
        return listOf(a, b)
    }

    private fun saveToDownloads(ctx: Context, name: String, mime: String, content: String) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TagAsistan")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
            } else {
                val d = File(ctx.getExternalFilesDir(null), "TagAsistan").apply { mkdirs() }
                File(d, name).writeText(content)
            }
        } catch (e: Exception) {
            Recorder.log(ctx, "RAPOR", "Dosya yazılamadı: ${e.message}")
        }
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
