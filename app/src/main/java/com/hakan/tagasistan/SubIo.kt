package com.hakan.tagasistan

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.os.Bundle
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Abone cevabının Android'e değen yanı: mesajdaki yeri bulma (link açma, adres arama) ve bildirimden cevap yazma. */
object SubIo {
    /** Kısa Haritalar linkini açmadan yalnız yönlendirmelerini izler; koordinat görülen ilk adreste durur. */
    private fun followLink(link: String): Pair<Double, Double>? {
        var url = link
        repeat(5) {
            var c: HttpURLConnection? = null
            try {
                c = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false; connectTimeout = 6000; readTimeout = 6000; requestMethod = "GET"
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Mobile")
                }
                val next = c.getHeaderField("Location") ?: return null
                SubReply.coords(next)?.let { return it }
                url = if (next.startsWith("http")) next else URL(URL(url), next).toString()
            } catch (_: Exception) { return null } finally { c?.disconnect() }
        }
        return null
    }

    private fun labelOf(ctx: Context, lat: Double, lon: Double): String = try {
        @Suppress("DEPRECATION")
        Geocoder(ctx, Locale("tr")).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { a ->
            listOfNotNull(a.thoroughfare ?: a.featureName, a.subLocality ?: a.subAdminArea).distinct().joinToString(", ").ifBlank { null }
        }
    } catch (_: Exception) { null } ?: "gönderilen konum"

    /**
     * Mesajdaki yer: koordinat ya da Haritalar linki her zaman; yazılı adres yalnız [askedPlace] ise (asistan yer
     * sormuşken) haritada aranır, sürücünün [near] çevresinde. Ağ kullanır: arka planda çağrılmalı.
     */
    fun resolve(ctx: Context, text: String, askedPlace: Boolean, near: SubReply.Place?): SubReply.Place? {
        (SubReply.coords(text) ?: SubReply.mapsLink(text)?.let { followLink(it) })?.let { (la, lo) ->
            return SubReply.Place(la, lo, labelOf(ctx, la, lo))
        }
        if (!askedPlace || SubReply.mapsLink(text) != null || SubReply.isLocationPin(text) || text.trim().length < 4) return null
        if (SubReply.intent(text) in setOf(SubReply.Intent.CANCEL, SubReply.Intent.WHERE, SubReply.Intent.YES, SubReply.Intent.NO)) return null
        return find(ctx, text, near)
    }

    /**
     * Yazılı adresi haritada arar. 18.12 kaydı: ~220×250 km'lik kutuda ilk sonuç alınıyordu ("Cumhuriyet Cd." başka
     * ilçeye düşüyordu). Artık sürücünün çevresinde ~30 km'lik kutuda en çok 3 sonuç alınır; sonuçlar birbirinden uzaksa
     * ([SubReply.pickGeo]) yer seçilmez, aboneden daha açık adres istenir. Etiket bulunan yerin adıdır (abone teyit eder).
     */
    fun find(ctx: Context, text: String, near: SubReply.Place?): SubReply.Place? = try {
        val g = Geocoder(ctx, Locale("tr"))
        val q = text.trim()
        @Suppress("DEPRECATION")
        val list = (if (near != null) g.getFromLocationName(q, 3, near.lat - 0.14, near.lon - 0.18, near.lat + 0.14, near.lon + 0.18)
            else g.getFromLocationName(q, 3)) ?: emptyList()
        val places = list.map { a ->
            val label = listOfNotNull(a.thoroughfare ?: a.featureName, a.subLocality, a.subAdminArea).distinct().joinToString(", ")
            SubReply.Place(a.latitude, a.longitude, label.ifBlank { q.take(60) })
        }
        SubReply.pickGeo(places)
    } catch (_: Exception) { null }

    /** Bildirimin kendi "Yanıtla" eylemiyle cevap yazar (WhatsApp açılmaz). Eylem yoksa false. */
    fun send(ctx: Context, n: Notification, text: String): Boolean {
        val acts = (n.actions?.toList() ?: emptyList()) + try { Notification.WearableExtender(n).actions } catch (_: Exception) { emptyList() }
        val act = acts.firstOrNull { a -> a?.remoteInputs?.any { it.allowFreeFormInput } == true } ?: return false
        return try {
            val inputs = act.remoteInputs
            val b = Bundle(); inputs.forEach { b.putCharSequence(it.resultKey, text) }
            val i = Intent(); RemoteInput.addResultsToIntent(inputs, i, b)
            act.actionIntent.send(ctx, 0, i)
            true
        } catch (_: Exception) { false }
    }
}
