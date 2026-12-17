package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Fix1712oTest {
    @Test fun `perde acikken gelen teklif perdede kalir`() {
        assertTrue(OfferPlace.onCover(coverShown = true, peeking = false))
    }

    @Test fun `perde aralanmisken gelen teklif perdeye gelir`() {
        assertTrue(OfferPlace.onCover(coverShown = false, peeking = true))
    }

    @Test fun `perde kaldirilmissa teklif yan kartta`() {
        assertFalse(OfferPlace.onCover(coverShown = false, peeking = false))
    }

    // 17.12 21:47: 487 TL / 17 km, yakıt 5,0 TL/km. Paket payı (8,75) düşülünce net 15 → zarar; yalnız yakıtla net ~24 → makul.
    @Test fun `teklif neti yalniz yakiti duser`() {
        val perKm = 487.0 / 17.0
        assertEquals(perKm - 5.0, OfferParser.netPerKm(perKm, 5.0), 1e-9)
        assertTrue(OfferParser.netPerKm(perKm, 5.0) >= 20.0)
    }
}

/**
 * 17.12 kaydı (23:23:45–23:36:22, 249 TL'lik iş): doğru alış rotası "uyuşmadı" sayıldı, navigasyon iki kez kapatıldı,
 * kabul haberi gitmedi, "Tekrar Rota Al" sonrası ilk deneme "2. kez" sayıldı.
 */
class Fix1712oRouteTest {
    @Test fun alistaSureUyusuyorsaMesafeFarkiUyusmazlikDegil() {
        // 23:23:59: Martı 2,6 km / 9 dk, Haritalar 4,7 km / 9 dk
        val r = RouteCheck.check(2.6, 4.7, "", "", true, "", drop = false, martiMin = 9, mapsMin = 9)
        assertTrue(r.ok)
        // 23:26:36: 4,3 km / 7 dk
        assertTrue(RouteCheck.check(2.6, 4.3, "", "", false, "", drop = false, martiMin = 9, mapsMin = 7).ok)
    }

    @Test fun alistaSureYoksaYaDaCokUzunsaEskiKural() {
        assertFalse(RouteCheck.check(2.6, 4.7, "", "", true, "", drop = false, martiMin = null, mapsMin = 9).ok)
        // 9 dk × 1,25 + 2 = 13,25: 18 dk uyuşmaz
        assertFalse(RouteCheck.check(2.6, 4.7, "", "", true, "", drop = false, martiMin = 9, mapsMin = 18).ok)
        assertTrue(RouteCheck.pickupTimeOk(9, 13))
        assertFalse(RouteCheck.pickupTimeOk(9, 14))
        assertFalse(RouteCheck.pickupTimeOk(0, 5))
    }

    @Test fun alistaOncekiAdresYineYanlis() {
        val r = RouteCheck.check(2.6, 2.7, "Eski Sk", "Eski Sk", true, "", drop = false, martiMin = 9, mapsMin = 9)
        assertFalse(r.ok)
        assertTrue(r.wrongDest)
    }

    @Test fun alistaKabaFarkHedefYanlisSayilir() {
        assertTrue(RouteCheck.check(2.0, 6.0, "", "", true, "", drop = false).wrongDest)
        assertFalse(RouteCheck.check(2.6, 4.7, "", "", true, "", drop = false).wrongDest)
    }

    @Test fun alistaIkinciUyusmazliktaAcikNavigasyonKapatilmaz() {
        assertEquals(RouteMismatch.Act.RETRY, RouteMismatch.act(false, true, false, 0))
        assertEquals(RouteMismatch.Act.KEEP_WARN, RouteMismatch.act(false, true, false, 1))
        assertEquals(RouteMismatch.Act.CLOSE_WARN, RouteMismatch.act(false, true, true, 1))
        assertEquals(RouteMismatch.Act.WARN, RouteMismatch.act(false, false, false, 1))
        // varış eskisi gibi
        assertEquals(RouteMismatch.Act.KEEP_WARN, RouteMismatch.act(true, true, false, 0))
        assertEquals(RouteMismatch.Act.CLOSE_WARN, RouteMismatch.act(true, true, true, 1))
    }

    @Test fun rotaBirakilincaKabulHaberiGider() {
        assertTrue(RouteGiveUp.contactNow(gaveUp = true, again = false, contacted = false))
        assertFalse(RouteGiveUp.contactNow(gaveUp = true, again = true, contacted = false))
        assertFalse(RouteGiveUp.contactNow(gaveUp = true, again = false, contacted = true))
        assertFalse(RouteGiveUp.contactNow(gaveUp = false, again = false, contacted = false))
    }
}

class Fix1712oGrossTest {
    @Test fun alistaSureUyussaDaIkiKatindanFazlasiUyusmaz() {
        // 14.12 00:12: 15 km · 4,7 km (başka adres), süre 15 dk · 20 dk
        assertFalse(RouteCheck.check(4.7, 15.0, "", "", true, "", drop = false, martiMin = 20, mapsMin = 15).ok)
    }
}

/**
 * 17.12 inceleme kaydı: alışta açık bırakılan (KEEP_WARN) navigasyon "uyarı verildi" bayrağıyla beklenir; uyarı
 * tekrarlanmaz, rota sonradan gerçekten uyuşursa doğrulanır (yaklaşma / Adresteyim asistana döner).
 */
class Fix1712oKeptNavTest {
    // Haritalar'ın süresi okunamıyor: 2,6 km'ye 4,7 km uyuşmaz (2 katı değil: navigasyon açık bırakılır)
    private val mismatch = RouteCheck.check(2.6, 4.7, "", "", false, "", drop = false, martiMin = 9, mapsMin = null)

    @Test fun uyarilmisNavigasyonUyusmazsaUyariTekrarlanmaz() {
        assertFalse(mismatch.ok)
        assertEquals(KeptNav.Step.WAIT, KeptNav.step(warned = true, hasPreviewKm = false, r = mismatch))
    }

    @Test fun uyarilmisNavigasyonSonradanUyusursaDogrulanir() {
        // Sürücü aynı rotada 1 km yol aldı: 3,7 km ≤ 2,6 + 1,25 (yalnız fazlasına bakılır)
        val later = RouteCheck.check(2.6, 3.7, "", "", false, "", drop = false, martiMin = 9, mapsMin = null)
        assertTrue(later.ok)
        assertEquals(KeptNav.Step.CONFIRM, KeptNav.step(warned = true, hasPreviewKm = false, r = later))
        // Süre okununca da uyuşur
        val timed = RouteCheck.check(2.6, 4.7, "", "", false, "", drop = false, martiMin = 9, mapsMin = 9)
        assertEquals(KeptNav.Step.CONFIRM, KeptNav.step(warned = true, hasPreviewKm = false, r = timed))
    }

    @Test fun uyarilmisNavigasyonKarsilastirilamazsaDogrulanmaz() {
        assertEquals(KeptNav.Step.WAIT, KeptNav.step(warned = true, hasPreviewKm = false, r = null))
        val blind = RouteCheck.check(null, 3.0, "", "", false, "", drop = false)
        assertFalse(blind.compared)
        assertEquals(KeptNav.Step.WAIT, KeptNav.step(warned = true, hasPreviewKm = false, r = blind))
    }

    @Test fun uyarilmamisBeklemedeEskiDavranis() {
        assertEquals(KeptNav.Step.CONFIRM, KeptNav.step(warned = false, hasPreviewKm = false, r = null))
        assertEquals(KeptNav.Step.WARN, KeptNav.step(warned = false, hasPreviewKm = false, r = mismatch))
        assertEquals(KeptNav.Step.WAIT, KeptNav.step(warned = false, hasPreviewKm = true, r = mismatch))
        assertEquals(KeptNav.Step.CONFIRM, KeptNav.step(warned = false, hasPreviewKm = true, r = RouteCheck.Result(true)))
    }

    @Test fun acikBirakilanAlistaSozYaklasmaVeAdresteyimSende() {
        assertTrue(KeptNav.SPEECH.contains("Adresteyim sende"))
    }
}
