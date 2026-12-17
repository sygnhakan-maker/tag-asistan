package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 18.12 kaydı (014037, 01:38:53): bilinmeyen numara yolculukta haber verilmeden reddedildi. */
class Fix1812bMissedCallTest {
    private val num = "05000000067"   // uydurma numara

    @Test fun yolculuktaBilinmeyenSoylenir() {
        val t = MissedCall.speech(contact = false, jobActive = true)
        assertTrue(t.startsWith("Bilinmeyen numara reddedildi."))
        assertTrue(t.contains("İş bitince geri arayabilirsin"))
    }

    @Test fun isYokkenPerdeyeYonlendirir() {
        assertTrue(MissedCall.speech(contact = false, jobActive = false).contains("Arama kaydından geri arayabilirsin"))
    }

    @Test fun rehberdekiKisininAdiSoylenmez() {
        val t = MissedCall.speech(contact = true, jobActive = true)
        assertTrue(t.startsWith("Rehberdeki bir kişi aradı"))
    }

    @Test fun numaraMaskelenir() {
        assertEquals("*** 67", MissedCall.masked(num))
        assertEquals("Geri ara · *** 67", MissedCall.buttonLabel(MissedCall.Entry(num, 0L, false)))
    }

    @Test fun geriAraYalnizIsBitinceVeSureIcinde() {
        val e = MissedCall.Entry(num, 1_000L, false)
        assertNull(MissedCall.callbackFor(e, 2_000L, idle = false))          // yolculuk sürüyor
        assertEquals(e, MissedCall.callbackFor(e, 2_000L, idle = true))      // iş bitti
        assertNull(MissedCall.callbackFor(e, 1_000L + MissedCall.KEEP_MS + 1, idle = true))   // süresi doldu
        assertNull(MissedCall.callbackFor(null, 2_000L, idle = true))
    }

    @Test fun numarasizKayitGeriAranmaz() {
        assertFalse(MissedCall.callbackFor(MissedCall.Entry("gizli", 0L, false), 1L, idle = true) != null)
    }
}
