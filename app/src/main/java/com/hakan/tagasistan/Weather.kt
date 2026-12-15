package com.hakan.tagasistan

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Hava durumu: Open-Meteo (ücretsiz, hesap/anahtar gerekmez). 15 dakikada bir yenilenir.
 * Konum: vardiya GPS'i, yoksa telefonun son bilinen konumu.
 */
object Weather {
    data class Now(
        val tempC: Int,
        val label: String,
        val icon: String,
        val rainLine: String,
        val rainNext: String,
        val at: Long,
    )

    @Volatile var now: Now? = null; internal set   // internal: çizim testleri hava verisi verebilsin
    @Volatile private var fetchingSince = 0L
    private val io = Executors.newSingleThreadExecutor()
    private const val EVERY_MS = 15 * 60_000L

    fun refreshIfOld(ctx: Context, onUpdate: () -> Unit) {
        val t = System.currentTimeMillis()
        val cur = now
        if (cur != null && t - cur.at < EVERY_MS) return
        if (t - fetchingSince < 60_000) return
        val loc = location(ctx) ?: return
        fetchingSince = t
        io.execute {
            try {
                val url = URL(
                    "https://api.open-meteo.com/v1/forecast?latitude=${"%.4f".format(Locale.US, loc.first)}" +
                        "&longitude=${"%.4f".format(Locale.US, loc.second)}" +
                        "&current=temperature_2m,precipitation,weather_code,is_day" +
                        "&minutely_15=precipitation&hourly=precipitation_probability,precipitation" +
                        "&forecast_days=2&timezone=auto&timeformat=unixtime"
                )
                val c = url.openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 10_000
                val body = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                now = parse(JSONObject(body), System.currentTimeMillis())
                onUpdate()
            } catch (e: Exception) {
                Recorder.log(ctx, "HAVA", "Alınamadı: ${e.message}")
            } finally {
                fetchingSince = 0L
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun location(ctx: Context): Pair<Double, Double>? {
        Tracker.lastLocation?.let { return it.latitude to it.longitude }
        return try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val l = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
                .maxByOrNull { it.time }
            l?.let { it.latitude to it.longitude }
        } catch (_: Exception) { null }
    }

    private fun parse(o: JSONObject, nowMs: Long): Now {
        val cur = o.getJSONObject("current")
        val temp = cur.optDouble("temperature_2m", 0.0).roundToInt()
        val code = cur.optInt("weather_code", 0)
        val day = cur.optInt("is_day", 1) == 1

        // 15 dakikalık dilimler (ilk ~8 saat), sonra saatlik
        val times = ArrayList<Long>(); val mm = ArrayList<Double>(); val prob = ArrayList<Int?>()
        val hourly = o.getJSONObject("hourly")
        val hT = hourly.getJSONArray("time"); val hP = hourly.getJSONArray("precipitation_probability")
        val hM = hourly.getJSONArray("precipitation")
        fun probAt(ms: Long): Int? {
            for (i in 0 until hT.length()) {
                val s = hT.getLong(i) * 1000
                if (ms >= s && ms < s + 3_600_000) return if (hP.isNull(i)) null else hP.getInt(i)
            }
            return null
        }
        var lastMinute = 0L
        o.optJSONObject("minutely_15")?.let { m ->
            val t = m.getJSONArray("time"); val p = m.getJSONArray("precipitation")
            for (i in 0 until t.length()) {
                val ms = t.getLong(i) * 1000
                if (ms < nowMs - 15 * 60_000 || ms > nowMs + 8 * 3_600_000) continue
                times += ms; mm += if (p.isNull(i)) 0.0 else p.getDouble(i); prob += probAt(ms)
                lastMinute = ms
            }
        }
        for (i in 0 until hT.length()) {
            val ms = hT.getLong(i) * 1000
            if (ms <= lastMinute || ms < nowMs - 3_600_000 || ms > nowMs + 24 * 3_600_000) continue
            times += ms; mm += if (hM.isNull(i)) 0.0 else hM.getDouble(i); prob += if (hP.isNull(i)) null else hP.getInt(i)
        }
        val fmt = SimpleDateFormat("HH:mm", Locale("tr", "TR"))
        val r = RainSummary.summarize(nowMs, times, mm, prob) { fmt.format(Date(it)) }
        val (label, icon) = describe(code, day)
        return Now(temp, label, icon, r.line, r.next, nowMs)
    }

    /** Etiket ve simge anahtarı (Ui.weatherKind ile çizilir). */
    fun describe(code: Int, day: Boolean): Pair<String, String> = when (code) {
        0 -> "Açık" to (if (day) "sun" else "moon")
        1, 2 -> "Parçalı bulutlu" to (if (day) "partly" else "cloud")
        3 -> "Kapalı" to "cloud"
        45, 48 -> "Sisli" to "fog"
        51, 53, 55, 56, 57 -> "Çisenti" to "rain"
        61 -> "Hafif yağmur" to "rain"
        63 -> "Yağmurlu" to "rain"
        65 -> "Şiddetli yağmur" to "rain"
        66, 67 -> "Dondurucu yağmur" to "rain"
        71, 73, 75, 77 -> "Karlı" to "snow"
        80 -> "Hafif sağanak" to "rain"
        81, 82 -> "Sağanak" to "rain"
        85, 86 -> "Kar sağanağı" to "snow"
        95, 96, 99 -> "Gök gürültülü" to "storm"
        else -> "—" to "cloud"
    }
}
