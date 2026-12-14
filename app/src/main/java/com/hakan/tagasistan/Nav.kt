package com.hakan.tagasistan

import android.content.Context
import android.location.Geocoder
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Aktif işin adres yazıları (Martı'nın panelinden) ve Haritalar'ın gösterdiği kalan süre / mesafe.
 * Adresten konum bulunmaz, kendi başına navigasyon açılmaz: rota yalnız Martı'nın Yol Tarifi düğmesinden gelir
 * (kayıtlar: adresten bulunan nokta 13.12 16:57'de başka semte, 14.12 00:12'de 15 km öteye götürdü).
 */
object Nav {
    @Volatile var pickupAddr = ""; private set
    @Volatile var dropAddr = ""; private set

    /** Haritalar'dan en son okunan kalan süre (dk) ve mesafe (km), okunduğu an. */
    @Volatile var mapsEtaMin: Int? = null; private set
    @Volatile var mapsKm: Double? = null; private set
    @Volatile var mapsAt = 0L; private set

    private val io = Executors.newSingleThreadExecutor()

    fun reset() {
        pickupAddr = ""; dropAddr = ""
        mapsEtaMin = null; mapsKm = null; mapsAt = 0L
    }

    fun setAddresses(pickupA: String?, dropA: String?) {
        if (!pickupA.isNullOrBlank()) pickupAddr = pickupA
        if (!dropA.isNullOrBlank()) dropAddr = dropA
    }

    /** Konumun semt/mahalle adı ("Koşuyolu"): yolcu "neredesiniz" diye sorunca cevaba yazılır. */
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

    /** Haritalar ekranı navigasyondayken okundu. */
    fun onMapsNav(v: MapsScreen.View, now: Long) {
        if (v.kind != MapsScreen.Kind.NAV || v.etaMin == null) return
        mapsEtaMin = v.etaMin; mapsKm = v.km; mapsAt = now
    }

    /** [since]'ten sonra okunmuş süre. */
    fun freshEta(since: Long): Int? = mapsEtaMin?.takeIf { mapsAt > since }
    /** [since]'ten sonra ve en çok [maxAgeMs] önce okunmuş kalan mesafe (km). */
    fun freshKm(since: Long, now: Long, maxAgeMs: Long): Double? = mapsKm?.takeIf { mapsAt > since && now - mapsAt <= maxAgeMs }
}
