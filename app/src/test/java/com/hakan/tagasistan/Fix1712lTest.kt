package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 17.12 akşam kaydı (201418, v0.9.62/64): Bitir hatırlatması, geç gelen havale, araçta hoparlör. */
class Fix1712lTest {
    private val m = 60_000L

    // --- Araç kopması varış işareti mi ---

    @Test fun yolculukOrtasindakiKopmaVarisSayilmaz() {
        // 19:15:57 nav "14 dk · 6,3 km", 19:25:03 koptu (9,1 dk; %80 = 11,2 dk)
        val leg = 0L; val read = 10_000L
        assertFalse(CarLostArrival.plausible(read + 9 * m + 6_000L, leg, 14, 6.3, read))
    }

    @Test fun etaninSonundakiKopmaVarisSayilir() {
        assertTrue(CarLostArrival.plausible(12 * m, 0L, 14, 6.3, 1_000L))
    }

    @Test fun kalanMesafeAzsaKopmaVarisSayilir() {
        assertTrue(CarLostArrival.plausible(3 * m, 0L, 14, 0.4, 2 * m))
    }

    @Test fun haritalarOkumasiYoksaEskiDavranis() {
        assertTrue(CarLostArrival.plausible(3 * m, 0L, null, null, 0L))
        // bacaktan önceki okuma yok sayılır
        assertTrue(CarLostArrival.plausible(3 * m, 5_000L, 14, 6.3, 1_000L))
    }

    @Test fun kopmaYoksaIsaretYok() {
        assertFalse(CarLostArrival.plausible(0L, 0L, 14, 0.1, 1_000L))
    }

    @Test fun aracSebebiSabitYaziyla() {
        assertEquals(FinishRemind.WHY_CAR, FinishRemind.due(true, false, false, 0L, 0L, 5L, 10L))
        // araç hatırlatmasından sonra "Varışa Az Kaldı" yine hatırlatır (done=false kalır)
        val near = 100L
        assertEquals("Martı 'Varışa Az Kaldı' dedi",
            FinishRemind.due(true, false, false, near, 0L, 0L, near + FinishRemind.NEAR_DELAY_MS))
    }

    // --- Bitir'den sonra gelen yuvarlanmış havale ---

    @Test fun bitirdenSonraGelenYuvarlakHavaleEslesir() {
        val ended = 1_000_000L
        val jobs = listOf(LateTransfer.Done(accepted = 500_000L, fare = 348.0, ended = ended))
        assertEquals(500_000L, LateTransfer.match(400.0, ended + 61_000L, jobs, emptySet()))
    }

    @Test fun eskiIsYaDaOdenmisIsEslesmez() {
        val ended = 1_000_000L
        val jobs = listOf(LateTransfer.Done(500_000L, 348.0, ended))
        assertNull(LateTransfer.match(400.0, ended + LateTransfer.RECENT_MS + 1, jobs, emptySet()))
        assertNull(LateTransfer.match(400.0, ended + 61_000L, jobs, setOf(500_000L)))
    }

    @Test fun aralikDisiTutarEslesmez() {
        val jobs = listOf(LateTransfer.Done(500_000L, 348.0, 1_000_000L))
        assertNull(LateTransfer.match(450.0, 1_060_000L, jobs, emptySet()))   // 348*1,25+5 = 440
        assertNull(LateTransfer.match(340.0, 1_060_000L, jobs, emptySet()))
    }

    @Test fun enSonBitenIsSecilir() {
        val jobs = listOf(LateTransfer.Done(1L, 350.0, 1_000_000L), LateTransfer.Done(2L, 348.0, 1_300_000L))
        assertEquals(2L, LateTransfer.match(400.0, 1_400_000L, jobs, emptySet()))
    }

    // --- Araç bağlıyken hoparlör ---

    @Test fun aracBagliykenSesArabadaKalir() {
        assertTrue(CallAudio.keepInCar(true, null))
        assertTrue(CallAudio.keepInCar(null, true))
        assertFalse(CallAudio.keepInCar(false, false))
        assertFalse(CallAudio.keepInCar(null, null))
    }

    @Test fun aramaAracBagliykenHoparlordeBaslamaz() {
        assertFalse(CallAudio.startOnSpeaker(0, true))
        assertTrue(CallAudio.startOnSpeaker(0, false))
        assertTrue(CallAudio.startOnSpeaker(0, null))
        assertFalse(CallAudio.startOnSpeaker(1, false))
    }
}
