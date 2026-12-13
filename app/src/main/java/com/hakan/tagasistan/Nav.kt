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
 *  1) Martı'nın "Yol Tarifi" bağlantısı (geo:41.02,29.09) — Co-Pilot varsayılan seçilmişse yakalanır.
 *  2) Ekrandaki adresin telefonda konuma çevrilmesi (Geocoder).
 */
object Nav {
    data class Point(val lat: Double, val lng: Double, val source: String)

    @Volatile var pickupAddr = ""; private set
    @Volatile var dropAddr = ""; private set
    @Volatile var pickup: Point? = null; private set
    @Volatile var drop: Point? = null; private set

    /** Adresten bulunan bütün adaylar (aynı sokak adı başka ilçede de olabilir). */
    @Volatile private var pickupCands: List<Point> = emptyList()
    @Volatile private var dropCands: List<Point> = emptyList()

    /** Haritalar'dan okunan son süre/mesafe. */
    @Volatile var mapsEtaMin: Int? = null; private set
    @Volatile var mapsKm: Double? = null; private set
    @Volatile var mapsAt = 0L; private set
    /** Yeni navigasyon açılmadan hemen önce ekranda duran (eski rotaya ait) mesafe. */
    @Volatile var staleKm: Double? = null; private set
    @Volatile var staleEta: Int? = null; private set

    /**
     * Martı'da Yol Tarifi'ne basıldı: Haritalar'da o an görünen süre/mesafe eski rotanındır.
     * Yeni rota, ekrandaki süre/mesafe bundan farklılaşınca anlaşılır (eski rotayı kapatmaya gerek kalmaz).
     */
    fun markRouteRequested() {
        staleKm = mapsKm; staleEta = mapsEtaMin
        mapsEtaMin = null; mapsKm = null; mapsAt = 0L
    }

    /** Martı'nın bağlantısını bekliyoruz (Yol Tarifi'ne bastık). */
    @Volatile var expectLinkUntil = 0L
    @Volatile var lastLinkAt = 0L

    private val io = Executors.newSingleThreadExecutor()

    fun reset() {
        pickupAddr = ""; dropAddr = ""; pickup = null; drop = null
        pickupCands = emptyList(); dropCands = emptyList()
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

    /**
     * [near]: şu anki konum. [pickupKm]: Martı'nın yazdığı "yolcuya X km". [dropKm]: buradan varışa en fazla yol.
     * Bunlar verilirse adres önce o çevrede aranır; böylece aynı adlı uzak bir sokak seçilmez.
     */
    fun setAddresses(
        ctx: Context, pickupA: String?, dropA: String?,
        near: Location? = null, pickupKm: Double? = null, dropKm: Double? = null,
    ) {
        if (!pickupA.isNullOrBlank() && pickupA != pickupAddr) {
            pickupAddr = pickupA
            if (pickup?.source != "martı") pickup = null
            pickupCands = emptyList()
            geocode(ctx, pickupA, near, pickupKm) { all ->
                if (pickupAddr == pickupA) { pickupCands = all; if (pickup == null) pickup = all.first() }
            }
        }
        if (!dropA.isNullOrBlank() && dropA != dropAddr) {
            dropAddr = dropA
            if (drop?.source != "martı") drop = null
            dropCands = emptyList()
            geocode(ctx, dropA, near, dropKm) { all ->
                if (dropAddr == dropA) { dropCands = all; if (drop == null) drop = all.first() }
            }
        }
    }

    /** Kuş uçuşu mesafe, Martı'nın yazdığı yol mesafesiyle bağdaşıyor mu? (Yol her zaman kuş uçuşundan uzundur.) */
    fun plausible(p: Point, from: Location, roadKm: Double): Boolean =
        RoutePlan.km(from.latitude, from.longitude, p.lat, p.lng) <= roadKm * 1.2 + 0.7

    /**
     * Navigasyondan hemen önce: adresten bulunan nokta Martı'nın mesafesiyle bağdaşmıyorsa
     * bağdaşan başka aday seçilir; hiçbiri uymuyorsa nokta atılır (null → adres yazısıyla gidilir).
     */
    fun verified(dropLeg: Boolean, from: Location?, roadKm: Double?): Point? {
        val cur = if (dropLeg) drop else pickup
        if (cur == null || cur.source != "adres" || from == null || roadKm == null) return cur
        if (plausible(cur, from, roadKm)) return cur
        val alt = (if (dropLeg) dropCands else pickupCands).firstOrNull { plausible(it, from, roadKm) }
        if (dropLeg) drop = alt else pickup = alt
        return alt
    }

    /** Adresten bulunan noktayı at (Haritalar'ın mesafesi tutmadı). */
    fun distrust(dropLeg: Boolean) {
        if (dropLeg) { if (drop?.source == "adres") drop = null; dropCands = emptyList() }
        else { if (pickup?.source == "adres") pickup = null; pickupCands = emptyList() }
    }

    /**
     * Martı adresi → aranacak yazı. İlçe büyük ve bozuk harfle gelir ("ATAŞEHIR, Zeynur Sokak"),
     * düzeltilip sona alınır: "Zeynur Sokak, Ataşehir, İstanbul".
     */
    fun queryOf(addr: String): String {
        val clean = addr.replace("...", "").replace("…", "").trim().trimEnd(',')
        val parts = clean.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return clean + (if (clean.contains("İstanbul", true)) "" else ", İstanbul")
        if (!MartiScreen.isDistrict(parts[0])) return clean + (if (clean.contains("İstanbul", true)) "" else ", İstanbul")
        val district = MartiScreen.districtName(parts[0])
        val rest = parts.drop(1).filter { !it.contains("/") && !it.matches(Regex("""\d{5}.*""")) && !it.equals("Türkiye", true) }
        // Posta kodu aynı adlı sokakları ayırır ("34734 K..." → 34734 = Sahrayıcedit)
        val zip = parts.firstNotNullOfOrNull { Regex("""^(\d{5})\b""").find(it)?.groupValues?.get(1) }
        val body = (rest.ifEmpty { parts.drop(1) } + listOfNotNull(zip?.let { "$it $district" } ?: district)).joinToString(", ")
        return body + (if (body.contains("İstanbul", true)) "" else ", İstanbul")
    }

    /** Martı bağlantısından gelen kesin konum: hangi aşamadaysak o noktaya yazılır. */
    fun onMartiLink(lat: Double, lng: Double, phase: Tracker.Phase) {
        lastLinkAt = System.currentTimeMillis()
        val p = Point(lat, lng, "martı")
        if (phase == Tracker.Phase.DROPOFF) drop = p else pickup = p
    }

    private fun geocode(ctx: Context, addr: String, near: Location?, radiusKm: Double?, done: (List<Point>) -> Unit) {
        if (!Geocoder.isPresent()) return
        val q = queryOf(addr)
        io.execute {
            try {
                val g = Geocoder(ctx, Locale("tr", "TR"))
                var found: List<Point> = emptyList()
                // 1) Martı'nın mesafesi kadar çevrede ara
                if (near != null && radiusKm != null) {
                    val r = radiusKm * 1.2 + 1.0
                    val dLat = r / 111.0
                    val dLng = r / 84.0
                    @Suppress("DEPRECATION")
                    found = g.getFromLocationName(q, 5, near.latitude - dLat, near.longitude - dLng,
                        near.latitude + dLat, near.longitude + dLng).orEmpty()
                        .map { Point(it.latitude, it.longitude, "adres") }
                        .filter { plausible(it, near, radiusKm) }
                }
                // 2) Bulunamadıysa sınırsız ara (uygun olanlar öne)
                if (found.isEmpty()) {
                    @Suppress("DEPRECATION")
                    val all = g.getFromLocationName(q, 5).orEmpty().map { Point(it.latitude, it.longitude, "adres") }
                    found = if (near != null && radiusKm != null) all.sortedBy { if (plausible(it, near, radiusKm)) 0 else 1 } else all
                }
                if (found.isEmpty()) {
                    Recorder.log(ctx, "HARITA", "Adres konuma çevrilemedi (sonuç yok): ${MartiScreen.shortAddress(addr)}")
                    return@execute
                }
                done(found)
                val note = if (near != null && radiusKm != null && !plausible(found.first(), near, radiusKm)) " · UZAK, güvenilmez" else ""
                Recorder.log(ctx, "HARITA", "Adres konuma çevrildi: ${MartiScreen.shortAddress(addr)} (${found.size} aday)$note")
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
            address.isNotBlank() -> queryOf(address)
            else -> return false
        }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(q) + "&mode=d" + (if (avoidTolls) "&avoid=t" else "")))
            .setPackage(MartiAccessibilityService.MAPS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(i)
            staleKm = mapsKm
            mapsEtaMin = null; mapsKm = null; mapsAt = 0L
            Recorder.log(ctx, "HARITA", "Navigasyon başlatıldı → " +
                (if (target != null) "konum (${target.source})" else "adres: $q") +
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
