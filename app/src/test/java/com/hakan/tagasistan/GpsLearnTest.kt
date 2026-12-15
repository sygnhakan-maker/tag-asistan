package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsLearnTest {
    private fun s(op: Double, ot: Double, gp: Double, gt: Double) = GpsLearn.Sample(op, ot, gp, gt)

    @Test fun azIsteOranUygulanmaz() {
        val f = GpsLearn.factors(List(10) { s(2.0, 8.0, 2.4, 9.6) })
        assertFalse(f.active)
        assertEquals(10.0, f.adjust(2.0, 8.0), 1e-9)
    }

    @Test fun yeterliIsteOrtancaOranKullanilir() {
        val f = GpsLearn.factors(List(30) { s(2.0, 10.0, 2.2, 11.5) })
        assertTrue(f.active)
        assertEquals(1.15, f.trip, 1e-9)
        assertEquals(1.10, f.pickup, 1e-9)
        assertEquals(2.0 * 1.10 + 10.0 * 1.15, f.adjust(2.0, 10.0), 1e-9)
        assertEquals(15, f.tripPercent)
    }

    @Test fun suphelIIslerAtilir() {
        // 25 normal iş + çoklu durak (iki katından fazla) + GPS ölçmemiş + çok kısa bacak
        val normal = List(25) { s(1.0, 10.0, 1.0, 10.5) }
        val bad = listOf(s(1.0, 5.0, 1.0, 14.0), s(1.0, 10.0, 0.0, 0.1), s(0.1, 0.5, 0.2, 2.0))
        val f = GpsLearn.factors(normal + bad)
        assertEquals(25, f.n)
        assertEquals(1.05, f.trip, 1e-9)
    }

    @Test fun oranSinirlanir() {
        val f = GpsLearn.factors(List(30) { s(1.0, 10.0, 1.9, 19.0) })
        assertEquals(GpsLearn.MAX_FACTOR, f.trip, 1e-9)
    }

    @Test fun yolcuyaGidisOrnegiAzsaYolculukOraniKullanilir() {
        val f = GpsLearn.factors(List(25) { s(0.0, 10.0, 0.0, 11.0) })
        assertEquals(f.trip, f.pickup, 1e-9)
    }

    @Test fun tuketim() {
        val fills = listOf(GpsLearn.Fill(0, 30.0), GpsLearn.Fill(10, 25.0), GpsLearn.Fill(20, 25.0))
        assertEquals(6.25, GpsLearn.consumption(fills) { _, _ -> 800.0 }!!, 1e-9)
        assertNull(GpsLearn.consumption(fills) { _, _ -> 100.0 })
        assertNull(GpsLearn.consumption(fills.take(2)) { _, _ -> 800.0 })
    }

    @Test fun bolgeKaresi() {
        val a = GpsLearn.cellOf(41.0255, 29.1012)
        assertEquals(a, GpsLearn.cellOf(41.0201, 29.1099))
        val b = GpsLearn.cellOf(41.0355, 29.1012)
        assertEquals(1.11, GpsLearn.cellKm(a, b)!!, 0.01)
    }

    @Test fun enIyiBolgeler() {
        val z = listOf(
            GpsLearn.Zone("a", 3, 2, 600.0),          // az teklif: sayılmaz
            GpsLearn.Zone("b", 10, 4, 800.0),
            GpsLearn.Zone("c", 20, 2, 100.0),
        )
        assertEquals(listOf("b", "c"), GpsLearn.bestZones(z).map { it.cell })
    }

    @Test fun gpsBosluguYolPayi() {
        assertEquals(100.0, GpsLearn.gapDistance(100.0, 3.0), 1e-9)
        assertEquals(1250.0, GpsLearn.gapDistance(1000.0, 90.0), 1e-9)
        assertEquals(150.0, GpsLearn.gapDistance(150.0, 90.0), 1e-9)
    }
}
