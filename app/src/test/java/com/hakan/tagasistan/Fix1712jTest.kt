package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (inceleme): soruya onay süzgeci her "Evet / Tamam" cevabını tutuyordu ("Siyah Egea mısınız?" →
 * "Evet, …" gitmedi) ve sürücüye izin sorulmadığı hâlde "Yolcu izin soruyor" okunuyordu.
 */
class Fix1712jTest {
    private val toPickup = Reply.Facts(Reply.Leg.TO_PICKUP, etaMin = 4)
    private val onBoard = Reply.Facts(Reply.Leg.ON_BOARD)

    @Test fun ricaKalibiTaninir() {
        assertTrue(Reply.requestAsk("Biraz geç çıksam olur mu?"))
        assertTrue(Reply.requestAsk("sorun olurmu"))
        assertTrue(Reply.requestAsk("Önden binebilir miyim?"))
        assertTrue(Reply.requestAsk("telefonumu şarj edebilirmiyim"))
        assertTrue(Reply.requestAsk("Klimayı açar mısınız?"))
        assertTrue(Reply.requestAsk("Kapıya kadar gelir misiniz"))
        assertFalse(Reply.requestAsk("Siyah Egea mısınız?"))
        assertFalse(Reply.requestAsk("Beni görebiliyor musunuz?"))
        assertFalse(Reply.requestAsk("Geliyor musunuz?"))
        assertFalse(Reply.requestAsk("Neredesiniz?"))
    }

    @Test fun izinOlmayanSoruyaEvetGider() {
        val d = Reply.decide("Evet, siyah Egea.", toPickup, message = "Siyah Egea mısınız?")
        assertEquals("Evet, siyah Egea.", d.text)
        assertFalse(d.held)
        assertNull(d.speech)
        val d2 = Reply.decide("Evet, yoldayım.", onBoard, message = "Geliyor musunuz?")
        assertEquals("Evet, yoldayım.", d2.text)
        assertFalse(d2.held)
        // Öteki denetimler sürer: alış noktasına varmadan "geldim" yine gitmez
        val d3 = Reply.decide("Evet, geldim.", toPickup, message = "Beni görebiliyor musunuz?")
        assertFalse(d3.held)
        assertEquals(Reply.safe(toPickup), d3.text)
    }

    @Test fun izinOlmayanSoruyaTamamSiradanRet() {
        val d = Reply.decide("Tamam.", toPickup, message = "Beni görebiliyor musunuz?")
        assertFalse(d.held)
        assertEquals(Reply.APPROVE_PLAIN_WHY, d.rejected)
        assertEquals(Reply.safe(toPickup), d.text)
        assertNull(d.speech)
    }

    @Test fun ricaVeIzinTutulurSesliUyariAyri() {
        val rica = Reply.decide("Evet, açıyorum.", toPickup, message = "Klimayı açar mısınız?")
        assertNull(rica.text)
        assertTrue(rica.held)
        assertEquals(Reply.APPROVE_WHY, rica.rejected)
        assertEquals(Reply.HELD_REQUEST_SPEECH, rica.speech)
        val izin = Reply.decide("Tamam, anlaşıldı.", toPickup, message = "Köpeğimi getirebilir miyim?")
        assertTrue(izin.held)
        assertEquals(Reply.HELD_SPEECH, izin.speech)
        assertEquals(Reply.HELD_SPEECH, Reply.decide("", toPickup, message = "Köpeğimi getirebilir miyim?").speech)
        // İzin konusu soru olmadan da onay tutulur (eski davranış)
        assertTrue(Reply.decide("Tamam.", toPickup, message = "Köpeğim de var.").held)
    }
}
