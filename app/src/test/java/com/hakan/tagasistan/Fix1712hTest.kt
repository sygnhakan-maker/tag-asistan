package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (15:48–16:13; v0.9.57): Kabul'e basıldıktan sonra talep düştü, söylenmedi; Martı kendiliğinden Meşgul'e
 * aldı, tek ton + kart oldu; görüşme yüzünden varış ekranı reddedildi; yaklaşma araması Adresteyim'den önce yapıldı.
 */
class Fix1712hTest {
    private val t0 = 1_700_000_000_000L

    // ------------------------------------------------------------ 1: Kabul'e basıldı, talep düştü
    private val lost = OfferLost.In(sameOffer = true, alreadySaid = false, planned = true, offerBack = false, jobStarted = false,
        queuedTaken = false, tripScreen = false, acceptTapped = true, skipped = false)

    // 15:48:59.530 basış → 15:49:00.884 "Bu talep artık geçerli değil": söylenir
    @Test fun basistanSonraTalepDusunceSoylenir() {
        assertTrue(TapLost.check(tappedThis = true, sinceTapMs = 1_354, bannerSeen = true, idle = true, queued = false))
        assertNull(OfferLost.silent(lost.copy(bannerAfterTap = true)))
        assertEquals("Talep geri çekildi, kabul edilemedi.", OfferLost.text(bannerSeen = true))
    }

    @Test fun basistanSonraYanlisAlarmYok() {
        // Şerit yoksa basış eskisi gibi susturur (iş başlıyor olabilir)
        assertNotNull(OfferLost.silent(lost))
        // Şerit görülse de iş başladıysa / yolculuk ekranı göründüyse söylenmez
        assertNotNull(OfferLost.silent(lost.copy(bannerAfterTap = true, jobStarted = true)))
        assertNotNull(OfferLost.silent(lost.copy(bannerAfterTap = true, tripScreen = true)))
        assertNotNull(OfferLost.silent(lost.copy(bannerAfterTap = true, alreadySaid = true)))
        assertNotNull(OfferLost.silent(lost.copy(bannerAfterTap = true, sameOffer = false)))
        // Basış eski / başka teklif / iş sürerken gelen teklif / şerit yok: kurulmaz
        assertFalse(TapLost.check(true, TapLost.BANNER_MS + 1, true, true, false))
        assertFalse(TapLost.check(false, 1_000, true, true, false))
        assertFalse(TapLost.check(true, 1_000, true, idle = false, queued = false))
        assertFalse(TapLost.check(true, 1_000, true, idle = true, queued = true))
        assertFalse(TapLost.check(true, 1_000, bannerSeen = false, idle = true, queued = false))
        assertFalse(TapLost.check(true, -5, true, true, false))
    }

    // ------------------------------------------------------------ 2: Martı kendiliğinden Meşgul'e aldı
    @Test fun mesgulSurdukceHatirlatilir() {
        val warn = t0   // 15:49:04 ilk uyarı (ton + kart)
        assertFalse(BusyRemind.due(warn, 0, 0L, warn + BusyRemind.REMIND_MS - 1))
        assertTrue(BusyRemind.due(warn, 0, 0L, warn + BusyRemind.REMIND_MS))
        val r1 = warn + BusyRemind.REMIND_MS
        assertFalse(BusyRemind.due(warn, 1, r1, r1 + 60_000))
        assertTrue(BusyRemind.due(warn, 1, r1, r1 + BusyRemind.REMIND_MS))
        // En çok üç kez
        assertFalse(BusyRemind.due(warn, BusyRemind.MAX_REMINDS, r1, r1 + 10 * BusyRemind.REMIND_MS))
        assertFalse(BusyRemind.due(0L, 0, 0L, t0))
        assertNull(BusyRemind.stop(false, idle = true, busyByDriverAt = 0L, shiftActive = true, sleeping = false,
            cleaning = false, selfieAbort = false))
    }

    @Test fun hatirlatmaNeZamanBiter() {
        fun stop(available: Boolean? = false, idle: Boolean = true, byDriver: Long = 0L, shift: Boolean = true,
                 sleeping: Boolean = false, cleaning: Boolean = false, selfie: Boolean = false) =
            BusyRemind.stop(available, idle, byDriver, shift, sleeping, cleaning, selfie)
        assertNotNull(stop(available = true))      // 15:59:01: sürücü Müsait oldu
        assertNotNull(stop(available = null))
        assertNotNull(stop(idle = false))
        assertNotNull(stop(byDriver = t0))
        assertNotNull(stop(shift = false))
        assertNotNull(stop(sleeping = true))
        assertNotNull(stop(cleaning = true))
        assertNotNull(stop(selfie = true))         // yarım selfie kendi uyarısını veriyor
    }

    // 17.12 kaydı: 3. hatırlatmadan sonra tick kurulmuyordu; "Meşgul" notu Müsait olunsa da perdede kalıyordu
    @Test fun ucuncuHatirlatmadanSonraTickSurer() {
        val warn = t0
        assertEquals(BusyRemind.REMIND_MS, BusyRemind.nextDelay(warn, 0, 0L, warn))
        assertEquals(60_000L, BusyRemind.nextDelay(warn, 0, 0L, warn + BusyRemind.REMIND_MS - 60_000))
        assertEquals(1000L, BusyRemind.nextDelay(warn, 0, 0L, warn + 10 * BusyRemind.REMIND_MS))
        // Üç hatırlatma bitti: tick yine kurulur (saniyede bir değil, REMIND_MS arayla), ama ses / kart yok
        val r3 = warn + 3 * BusyRemind.REMIND_MS
        assertEquals(BusyRemind.REMIND_MS, BusyRemind.nextDelay(warn, BusyRemind.MAX_REMINDS, r3, r3 + 10 * BusyRemind.REMIND_MS))
        assertFalse(BusyRemind.due(warn, BusyRemind.MAX_REMINDS, r3, r3 + BusyRemind.REMIND_MS))
        // Sonraki tick Müsait'i görünce durur (notu siler)
        assertNotNull(BusyRemind.stop(true, idle = true, busyByDriverAt = 0L, shiftActive = true, sleeping = false,
            cleaning = false, selfieAbort = false))
    }

    // ------------------------------------------------------------ 3: görüşme yüzünden varış ekranı reddedildi
    @Test fun gorusmeSonrasiVarisEkraniSayilir() {
        val nav = t0                       // 16:10:5x navigasyon son görüldü
        val began = nav + 1_000            // 16:10:53 arama
        val end = nav + 108_000            // 16:12:41 bitti
        assertEquals(end, ArriveAfterCall.navRef(nav, began, end, RouteOwner.ARRIVE_NAV_MS))
        // Görüşme navigasyondan çok sonra başladıysa / navigasyondan önce bittiyse / hiç yoksa değişmez
        assertEquals(nav, ArriveAfterCall.navRef(nav, nav + 40_000, nav + 90_000, RouteOwner.ARRIVE_NAV_MS))
        assertEquals(nav, ArriveAfterCall.navRef(nav, nav - 90_000, nav - 10_000, RouteOwner.ARRIVE_NAV_MS))
        assertEquals(nav, ArriveAfterCall.navRef(nav, 0L, 0L, RouteOwner.ARRIVE_NAV_MS))
        assertEquals(0L, ArriveAfterCall.navRef(0L, began, end, RouteOwner.ARRIVE_NAV_MS))

        val r = RouteOwner()
        r.assistantRoute(t0 - 60_000, "", "")
        r.onMaps(MapsScreen.View(MapsScreen.Kind.NAV, km = 0.35, etaMin = 1), nav, true)
        // 16:12:44: görüşme olmasa 110 sn eski sayılır; görüşme 3 sn önce bitti, varış sayılır
        assertNotNull(r.arrivedPlausible(nav + 111_000))
        assertNull(r.arrivedPlausible(nav + 111_000, began, end))
        // Görüşmeden sonra da uzun süre navigasyon görülmediyse sayılmaz
        assertNotNull(r.arrivedPlausible(end + RouteOwner.ARRIVE_NAV_MS + 1, began, end))
    }

    // ------------------------------------------------------------ 4: yaklaşma araması Adresteyim'den önce
    @Test fun yaklasmaBeklemesiAdresteyimdenSonra() {
        assertTrue(NearWait.afterArrive("yaklaşma", arriveWait = true, arrived = false))
        assertFalse(NearWait.afterArrive("yaklaşma", arriveWait = false, arrived = false))   // ≤ 100 m: eskisi gibi
        assertFalse(NearWait.afterArrive("yaklaşma", arriveWait = true, arrived = true))
        assertFalse(NearWait.afterArrive("adres", arriveWait = true, arrived = false))
    }

    // 16:00:23–16:01:21 konuşma; sonra kısa bir ses modu oynaması konuşmayı silmemeli
    @Test fun konusmaKisaAramayaSilinmez() {
        val talk = NearWait.talkEnd(0L, t0, t0 + 58_000, 20_000)
        assertEquals(t0 + 58_000, talk)
        val blip = NearWait.talkEnd(talk, t0 + 300_000, t0 + 302_000, 20_000)
        assertEquals(talk, blip)
        // 16:10:30 yaklaşma: konuşma 9 dk 9 sn önce, alış bacağında → arama kapalı kalır
        assertTrue(AutoCall.keepOffAtNear(blip, t0 - 38_000, t0 + 58_000 + 549_000))
    }

    @Test fun ikinciMesajdaMerhabaYazilmaz() {
        assertEquals("Merhaba, sizi almama yaklaşık 350 metre kaldı.", AutoCall.nearText(350.0))
        assertEquals("Sizi almama yaklaşık 350 metre kaldı.", AutoCall.nearText(350.0, greeted = true))
        assertEquals("Birazdan oradayım.", AutoCall.nearText(null, greeted = true))
        assertEquals("Merhaba, birazdan oradayım.", AutoCall.nearText(150.0))
    }
}
