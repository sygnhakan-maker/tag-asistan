package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (12:32:49–12:33:25): varış bacağında Martı 22,5 km / 37 dk, Haritalar ücretli yoldan 33,0 km / 28 dk.
 * Doğru rota "uyuşmadı" sayılıp yolcu araçtayken navigasyon iki kez kapatıldı; uyarı gizli modda sessiz kaldı.
 */
class Fix1712bTest {

    // ------------------------------------------------------------ RouteCheck: uzun ama hızlı rota
    @Test fun varistaUzunAmaHizliRotaUyusur() {
        val r = RouteCheck.check(22.5, 33.0, "", "", true, "", drop = true, martiMin = 37, mapsMin = 28)
        assertTrue(r.ok)
        assertTrue(r.why.contains("uzun ama hızlı"))
    }

    @Test fun sureOkunamazsaEskiKuralGecerli() {
        assertFalse(RouteCheck.check(22.5, 33.0, "", "", true, drop = true).ok)
        assertFalse(RouteCheck.check(22.5, 33.0, "", "", true, drop = true, martiMin = 37).ok)
    }

    @Test fun alisBacagindaSureyeBakilmaz() {
        // Eşikler aynı: alışta (drop=false) süre kısa olsa da fazla mesafe uyuşmazlıktır (14.12 00:12: 15 km · 4,7 km)
        assertFalse(RouteCheck.check(4.7, 15.0, "", "", true, drop = false, martiMin = 20, mapsMin = 15).ok)
    }

    @Test fun varistaYavasVeyaCokUzunRotaUyusmaz() {
        // Süre Martı'nınkinden %10'dan fazla uzun
        assertFalse(RouteCheck.check(22.5, 33.0, "", "", true, drop = true, martiMin = 37, mapsMin = 45).ok)
        // Mesafe iki katını aşıyor (başka yere gidiyor olabilir)
        assertFalse(RouteCheck.check(10.0, 21.0, "", "", true, drop = true, martiMin = 30, mapsMin = 20).ok)
    }

    @Test fun oncekiAdresKesinYanlis() {
        val r = RouteCheck.check(22.5, 22.5, "Sedef Cd. 2", "Sedef Cd. 2", true, drop = true, martiMin = 37, mapsMin = 28)
        assertFalse(r.ok)
        assertTrue(r.wrongDest)
        // 17.12 (23:24): alışta da kaba ölçüt (iki katından fazla) hedefi yanlış sayar
        assertTrue(RouteCheck.check(4.7, 15.0, "", "", true).wrongDest)
    }

    // ------------------------------------------------------------ RouteMismatch: yolcu araçtayken navigasyon kapatılmaz
    @Test fun varistaCalisanNavigasyonAcikKalir() {
        assertEquals(RouteMismatch.Act.KEEP_WARN, RouteMismatch.act(drop = true, navRunning = true, wrongDest = false, retried = 0))
        assertEquals(RouteMismatch.Act.KEEP_WARN, RouteMismatch.act(drop = true, navRunning = true, wrongDest = false, retried = 1))
    }

    @Test fun varistaOncekiAdresEskiDavranis() {
        assertEquals(RouteMismatch.Act.RETRY, RouteMismatch.act(drop = true, navRunning = true, wrongDest = true, retried = 0))
        assertEquals(RouteMismatch.Act.CLOSE_WARN, RouteMismatch.act(drop = true, navRunning = true, wrongDest = true, retried = 1))
    }

    // 17.12 inceleme kaydı: navigasyon ekranı hedefi yazmaz (hedef ""), wrongDest gerçek ekrandan kaba mesafe ölçütüyle gelmeli
    @Test fun varistaNavEkranindaKabaYanlisHedef() {
        // Martı 10 km, Haritalar 35 km'lik rotada navigasyonu doğrudan başlattı (hedef okunamıyor, süre kısa olsa bile)
        val r = RouteCheck.check(10.0, 35.0, "", "", true, "", drop = true, martiMin = 30, mapsMin = 25)
        assertFalse(r.ok)
        assertTrue(r.wrongDest)
        assertEquals(RouteMismatch.Act.RETRY, RouteMismatch.act(drop = true, navRunning = true, wrongDest = r.wrongDest, retried = 0))
        assertEquals(RouteMismatch.Act.CLOSE_WARN, RouteMismatch.act(drop = true, navRunning = true, wrongDest = r.wrongDest, retried = 1))
    }

    @Test fun varistaIkiKatinAltiYanlisHedefSayilmaz() {
        // Uyuşmuyor (yavaş) ama iki katın altında: navigasyon açık kalır
        val r = RouteCheck.check(22.5, 33.0, "", "", true, "", drop = true, martiMin = 37, mapsMin = 45)
        assertFalse(r.ok)
        assertFalse(r.wrongDest)
        assertEquals(RouteMismatch.Act.KEEP_WARN, RouteMismatch.act(drop = true, navRunning = true, wrongDest = r.wrongDest, retried = 0))
        // 17.12 (23:24): alışta da kaba ölçüt wrongDest üretir (açık navigasyon yalnız o zaman kapatılır)
        assertTrue(RouteCheck.check(4.7, 15.0, "", "", true, drop = false).wrongDest)
    }

    @Test fun alisBacagiDegismedi() {
        assertEquals(RouteMismatch.Act.RETRY, RouteMismatch.act(drop = false, navRunning = true, wrongDest = false, retried = 0))
        // 17.12 (23:24:17): alışta da açık navigasyon yalnız hedef kesin yanlışsa kapatılır
        assertEquals(RouteMismatch.Act.KEEP_WARN, RouteMismatch.act(drop = false, navRunning = true, wrongDest = false, retried = 1))
        assertEquals(RouteMismatch.Act.CLOSE_WARN, RouteMismatch.act(drop = false, navRunning = true, wrongDest = true, retried = 1))
        assertEquals(RouteMismatch.Act.WARN, RouteMismatch.act(drop = false, navRunning = false, wrongDest = false, retried = 1))
        assertEquals(RouteMismatch.Act.WARN, RouteMismatch.act(drop = true, navRunning = false, wrongDest = false, retried = 1))
    }

    @Test fun sozNavigasyonDurumunaGore() {
        assertTrue(RouteMismatch.speech(RouteMismatch.Act.CLOSE_WARN, "x").endsWith("Navigasyonu kapattım, kontrol et."))
        assertTrue(RouteMismatch.speech(RouteMismatch.Act.KEEP_WARN, "x").endsWith("Navigasyon açık, kontrol et."))
        assertTrue(RouteMismatch.speech(RouteMismatch.Act.WARN, "x").endsWith("Navigasyonu başlatmadım, kontrol et."))
    }
}
