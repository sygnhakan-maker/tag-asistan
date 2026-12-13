package com.hakan.tagasistan

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/**
 * Martı'nın "Yol Tarifi" bağlantısını yakalar (TAG Asistan "Her zaman" seçilmişse).
 * Bağlantıdaki konumu kaydeder ve Haritalar'da navigasyonu doğrudan o noktaya başlatır.
 * Böylece Haritalar'da önceki yolcunun rotası açık kalsa bile yeni rota onun yerine geçer.
 */
class MapsLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent.data
        Recorder.log(this, "HARITA", "Bağlantı yakalandı: ${intent.action} ${data?.scheme}")
        val ll = data?.let { coords(it) }
        // Asistan yol tarifini Martı'dan alırken bağlantı olduğu gibi Haritalar'a gider: önizleme açılır,
        // tam adres ve ücretli geçiş oradan okunur.
        val raw = MartiAccessibilityService.instance?.wantsRawLink() == true
        if (ll != null && raw) MartiAccessibilityService.instance?.onMapsLink(ll.first, ll.second)
        if (ll != null && !raw) {
            MartiAccessibilityService.instance?.onMapsLink(ll.first, ll.second)
            // Kendi rota planımız açıksa (ücretli yollardan kaçın / köprü üzerinden) navigasyonu servis açar
            if (MartiAccessibilityService.instance?.navigateToLink(ll.first, ll.second) == true) { finish(); return }
            val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${ll.first},${ll.second}&mode=d"))
                .setPackage(MartiAccessibilityService.MAPS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStart(nav)) { finish(); return }
        }
        // Konum okunamadı: bağlantıyı olduğu gibi Haritalar'a ilet
        val forward = Intent(Intent.ACTION_VIEW, data).apply {
            setPackage(MartiAccessibilityService.MAPS)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!tryStart(forward)) {
            try { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, data), "Haritada aç")) } catch (_: Exception) {}
        }
        finish()
    }

    private fun tryStart(i: Intent): Boolean = try { startActivity(i); true } catch (e: Exception) {
        Recorder.log(this, "HARITA", "Haritalar açılamadı: ${e.message}"); false
    }

    companion object {
        private val pair = Regex("""(-?\d{1,3}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)""")
        private val keyed = Regex("""(?:destination|daddr|q)=(-?\d{1,3}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)""")

        /** geo:41.02,29.09?q=41.02,29.09 · google.navigation:q=41.02,29.09 · https://...?q=41.02,29.09 / @41.02,29.09 */
        fun coords(u: Uri): Pair<Double, Double>? {
            val s = Uri.decode(u.toString())
            fun ok(m: MatchResult): Pair<Double, Double>? {
                val lat = m.groupValues[1].toDoubleOrNull() ?: return null
                val lng = m.groupValues[2].toDoubleOrNull() ?: return null
                if (lat == 0.0 && lng == 0.0) return null
                if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
                return lat to lng
            }
            // Önce varış noktası (destination= / daddr= / q=), yoksa ilk geçerli çift ("geo:0,0?q=..." de çalışır)
            keyed.find(s)?.let { m -> ok(m)?.let { return it } }
            return pair.findAll(s).firstNotNullOfOrNull { ok(it) }
        }
    }
}
