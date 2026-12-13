package com.hakan.tagasistan

import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.location.Location
import android.net.Uri
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Aktif işin alış ve varış noktaları, Haritalar'da navigasyon başlatma ve kalan mesafe.
 * Koordinat kaynakları (en iyiden kötüye):
 *  1) Martı'nın "Yol Tarifi" bağlantısı (geo:41.02,29.09) — TAG Asistan varsayılan seçilmişse yakalanır.
 *  2) Ekrandaki adresin telefonda konuma çevrilmesi (Geocoder).
 */
object Nav {
    data class Point(val lat: Double, val lng: Double, val source: String)

    @Volatile var pickupAddr = ""; private set
    @Volatile var dropAddr = ""; private set
    @Volatile var pickup: Point? = null; private set
    @Volatile var drop: Point? = null; private set

    /** Haritalar'dan okunan son süre/mesafe. */
    @Volatile var mapsEtaMin: Int? = null; private set
    @Volatile var mapsKm: Double? = null; private set
    @Volatile var mapsAt = 0L; private set

    /** Martı'nın bağlantısını bekliyoruz (Yol Tarifi'ne bastık). */
    @Volatile var expectLinkUntil = 0L
    @Volatile var lastLinkAt = 0L

    private val io = Executors.newSingleThreadExecutor()

    fun reset() {
        pickupAddr = ""; dropAddr = ""; pickup = null; drop = null
        mapsEtaMin = null; mapsKm = null; mapsAt = 0L
    }

    /** Ekrandan okunan adresler. Yeni adres gelirse eski koordinat silinir ve yeniden bulunur. */
    /** Yolcunun tarif ettiği / gönderdiği yer: Martı adresinin yerine geçer. */
    fun overridePickup(p: Point) { pickup = p }

    /** Bir yer adını alış noktası çevresinde arar (yaklaşık 4 km). */
    fun findNear(ctx: Context, name: String, around: Point?, done: (Point?) -> Unit) {
        if (!Geocoder.isPresent()) { done(null); return }
        io.execute {
            try {
                val g = Geocoder(ctx, Locale("tr", "TR"))
                @Suppress("DEPRECATION")
                val r = if (around != null) g.getFromLocationName(name, 1,
                    around.lat - 0.035, around.lng - 0.045, around.lat + 0.035, around.lng + 0.045)
                else g.getFromLocationName("$name, İstanbul", 1)
                val a = r?.firstOrNull()
                done(a?.let { Point(it.latitude, it.longitude, "yolcu") })
            } catch (_: Exception) { done(null) }
        }
    }

    /** Konumun semt/mahalle adı ("Koşuyolu", "Ünalan Mah."). */
    fun placeName(ctx: Context, lat: Double, lng: Double, done: (String?) -> Unit) {
        if (!Geocoder.isPresent()) { done(null); return }
        io.execute {
            try {
                @Suppress("DEPRECATION")
                val a = Geocoder(ctx, Locale("tr", "TR")).getFromLocation(lat, lng, 1)?.firstOrNull()
                done(a?.subLocality?.takeIf { it.isNotBlank() } ?: a?.thoroughfare ?: a?.subAdminArea)
            } catch (_: Exception) { done(null) }
        }
    }

    fun setAddresses(ctx: Context, pickupA: String?, dropA: String?) {
        if (!pickupA.isNullOrBlank() && pickupA != pickupAddr) {
            pickupAddr = pickupA
            if (pickup?.source != "martı") pickup = null
            geocode(ctx, pickupA) { p -> if (pickupAddr == pickupA && pickup == null) pickup = p }
        }
        if (!dropA.isNullOrBlank() && dropA != dropAddr) {
            dropAddr = dropA
            if (drop?.source != "martı") drop = null
            geocode(ctx, dropA) { p -> if (dropAddr == dropA && drop == null) drop = p }
        }
    }

    /** Martı bağlantısından gelen kesin konum: hangi aşamadaysak o noktaya yazılır. */
    fun onMartiLink(lat: Double, lng: Double, phase: Tracker.Phase) {
        lastLinkAt = System.currentTimeMillis()
        val p = Point(lat, lng, "martı")
        if (phase == Tracker.Phase.DROPOFF) drop = p else pickup = p
    }

    private fun geocode(ctx: Context, addr: String, done: (Point) -> Unit) {
        if (!Geocoder.isPresent()) return
        val q = addr.replace("...", "").replace("…", "").trim().trimEnd(',') +
            (if (addr.contains("İstanbul", true)) "" else ", İstanbul")
        io.execute {
            try {
                @Suppress("DEPRECATION")
                val r = Geocoder(ctx, Locale("tr", "TR")).getFromLocationName(q, 1)
                val a = r?.firstOrNull() ?: return@execute
                done(Point(a.latitude, a.longitude, "adres"))
                Recorder.log(ctx, "HARITA", "Adres konuma çevrildi: ${MartiScreen.shortAddress(addr)}")
            } catch (e: Exception) {
                Recorder.log(ctx, "HARITA", "Adres konuma çevrilemedi: ${e.message}")
            }
        }
    }

    /** Konumdan hedefe metre. Hedef ya da konum yoksa null. */
    fun metersTo(target: Point?, loc: Location?): Double? {
        if (target == null || loc == null) return null
        val out = FloatArray(1)
        Location.distanceBetween(loc.latitude, loc.longitude, target.lat, target.lng, out)
        return out[0].toDouble()
    }

    /** Haritalar'da doğrudan navigasyon başlatır (eski rota varsa yerine geçer). */
    fun startNavigation(ctx: Context, target: Point?, address: String, avoidTolls: Boolean = false): Boolean {
        val q = when {
            target != null -> "${target.lat},${target.lng}"
            address.isNotBlank() -> address.replace("...", "").replace("…", "").trim().trimEnd(',')
            else -> return false
        }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(q) + "&mode=d" + (if (avoidTolls) "&avoid=t" else "")))
            .setPackage(MartiAccessibilityService.MAPS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(i)
            mapsEtaMin = null; mapsKm = null; mapsAt = 0L
            Recorder.log(ctx, "HARITA", "Navigasyon başlatıldı → " +
                (if (target != null) "konum (${target.source})" else "adres: ${MartiScreen.shortAddress(q)}") +
                (if (avoidTolls) " · ücretli yollardan kaçınılıyor" else ""))
            true
        } catch (e: Exception) {
            Recorder.log(ctx, "HARITA", "Navigasyon başlatılamadı: ${e.message}")
            false
        }
    }

    private val etaRe = Regex("""hedefinize varacaksınız:\s*(?:(\d+)\s*sa\.?\s*)?(\d+)\s*dk""", RegexOption.IGNORE_CASE)
    private val kmRe = Regex("""Kalan mesafe:\s*([\d.,]+)\s*(km|m)\b""", RegexOption.IGNORE_CASE)

    /** Haritalar ekranından kalan süre ve mesafeyi okur. */
    fun readMaps(texts: List<String>) {
        var eta: Int? = null
        for (t in texts) {
            etaRe.find(t)?.let { m -> eta = (m.groupValues[1].toIntOrNull() ?: 0) * 60 + m.groupValues[2].toInt() }
            if (eta != null) break
        }
        var km: Double? = null
        for (t in texts) {
            kmRe.find(t)?.let { m ->
                val v = BankParser.number(m.groupValues[1])
                km = if (v != null && m.groupValues[2].equals("m", true)) v / 1000.0 else v
            }
            if (km != null) break
        }
        if (eta != null) {
            mapsEtaMin = eta; mapsKm = km; mapsAt = System.currentTimeMillis()
        }
    }

    /** Navigasyon başladıktan sonra okunmuş, taze süre. */
    fun freshEta(since: Long): Int? = mapsEtaMin?.takeIf { mapsAt > since }
}
