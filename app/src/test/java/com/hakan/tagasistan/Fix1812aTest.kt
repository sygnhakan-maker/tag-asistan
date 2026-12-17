package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 18.12 kaydı: sıradaki işte teklif anındaki Martı süresi yolcuya yazıldı (Haritalar 9 dk, mesaj 5 dk). */
class Fix1812aEtaTest {
    @Test fun siradakiIsteHaritalarSuresiMesajaGecer() {
        val eta = PickupEta.pick(mapsEta = 9, legMin = 5, fromQueue = true, legFresh = true)
        assertEquals(9, eta)
        assertTrue(PickupEta.acceptText(eta).contains("9 dk"))
    }

    @Test fun siradakiIsteHaritalarYoksaMartiSuresiKullanilmaz() {
        assertNull(PickupEta.pick(mapsEta = null, legMin = 5, fromQueue = true, legFresh = true))
        assertEquals("Merhaba, yoldayım, birazdan oradayım.", PickupEta.acceptText(null))
    }

    // 00:34:08: Haritalar 6 dk, Martı 7 dk
    @Test fun normalIsteDeHaritalarOnceGelir() {
        assertEquals(6, PickupEta.pick(mapsEta = 6, legMin = 7, fromQueue = false, legFresh = true))
    }

    @Test fun haritalarYoksaTazeMartiSuresiYedek() {
        assertEquals(7, PickupEta.pick(mapsEta = null, legMin = 7, fromQueue = false, legFresh = true))
        assertNull(PickupEta.pick(mapsEta = null, legMin = 7, fromQueue = false, legFresh = false))
    }
}

/** 18.12 kaydı: sayaç "00:12" iken "Yolcun seni bekliyor" onayına 208 ms'de basıldı, iş sürücü iptali sayıldı. */
class Fix1812aCancelTest {
    private val confirm = listOf(
        "Yolcun seni bekliyor! Bu iptal işlemi iptal oranını olumsuz etkiler. İptal etmek istediğine emin misin?",
        "Vazgeç", "İptal et",
    )

    @Test fun sayacOkunur() {
        assertEquals(12, CancelWait.countdownSec(listOf("Adresteyim", "İptal Et\n00:12")))
        assertEquals(299, CancelWait.countdownSec(listOf("İptal Et\n04:59")))
        assertNull(CancelWait.countdownSec(listOf("İptal Et")))
        assertNull(CancelWait.countdownSec(listOf("Kalan 00:12")))
    }

    @Test fun beklemeSebebiyleSayacSurerkenIptalErtelenir() {
        val sec = CancelWait.countdownSec(listOf("İptal Et\n00:12"))
        assertEquals(12 * 1000L + CancelWait.AFTER_MS, CancelWait.deferMs("Yolcuya ulaşılamadı.", sec, 0))
        assertEquals(12 * 1000L + CancelWait.AFTER_MS, CancelWait.deferMs("Yolcu uzun süre bekletti.", sec, 0))
    }

    @Test fun baskaSebepVeyaSayacYoksaErtelenmez() {
        assertNull(CancelWait.deferMs("Yolcu iptal etmemi istedi.", 12, 0))
        assertNull(CancelWait.deferMs("Yolcuya ulaşılamadı.", null, 0))
        assertNull(CancelWait.deferMs("Yolcuya ulaşılamadı.", 0, 0))
        assertNull(CancelWait.deferMs("Yolcuya ulaşılamadı.", 12, CancelWait.MAX_DEFERS))
    }

    @Test fun sayacSurerkenUyariPenceresindeOnayBasilmaz() {
        val now = 1_000_000L
        // Pencerenin altında düğme hâlâ "İptal Et\n00:12" görünüyor
        assertTrue(CancelWait.holdConfirm(confirm + "İptal Et\n00:12", deadline = 0L, now = now))
        // Düğme görünmüyor ama daha önce okunan sayaç bitmedi
        assertTrue(CancelWait.holdConfirm(confirm, deadline = now + 12_000, now = now))
    }

    @Test fun sayacBittiyseVeyaBilinmiyorsaOnayEskisiGibi() {
        val now = 1_000_000L
        assertFalse(CancelWait.holdConfirm(confirm, deadline = now - 1, now = now))
        assertFalse(CancelWait.holdConfirm(confirm + "İptal Et\n00:00", deadline = 0L, now = now))
        assertFalse(CancelWait.holdConfirm(listOf("İptal etmek istediğine emin misin?", "Vazgeç", "İptal et"), now + 12_000, now))
    }
}

/** 18.12a kaydı: ertelenen iptal zamanı gelince yeniden denetlenir; yolcu bindiyse ya da görüşme sürüyorsa yapılmaz. */
class Fix1812aDeferredCancelTest {
    @Test fun alisSuruyorVeGorusmeYoksaIptalYapilir() {
        assertNull(CancelWait.deferredSkip(pickup = true, sameJob = true, inCall = false, answeredSince = false))
    }

    @Test fun yolcuBindiyseIptalYapilmaz() {
        // Faz DROPOFF'a geçti, iş kimliği aynı
        assertEquals("yolcu bindi ya da alış bitti",
            CancelWait.deferredSkip(pickup = false, sameJob = true, inCall = false, answeredSince = false))
    }

    @Test fun gorusmeSurerkenIptalYapilmazVeKapatilmaz() {
        assertEquals("görüşme sürüyor",
            CancelWait.deferredSkip(pickup = true, sameJob = true, inCall = true, answeredSince = false))
    }

    @Test fun beklemedeAramaCevaplandiysaIptalYapilmaz() {
        assertEquals("bekleme sırasında arama cevaplandı",
            CancelWait.deferredSkip(pickup = true, sameJob = true, inCall = false, answeredSince = true))
    }

    @Test fun isDegistiyseIptalYapilmaz() {
        assertEquals("iş artık yok",
            CancelWait.deferredSkip(pickup = true, sameJob = false, inCall = false, answeredSince = false))
    }
}
