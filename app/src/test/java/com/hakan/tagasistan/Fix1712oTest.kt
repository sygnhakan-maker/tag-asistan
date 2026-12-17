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
