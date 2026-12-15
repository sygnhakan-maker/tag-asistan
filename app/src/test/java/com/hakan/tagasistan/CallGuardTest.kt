package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 15.12 kaydı: 20:45'te sürücünün arkadaşı (bilinmeyen numara) "yolcu olabilir" diye reddedilmedi. Yolcu aramaları
 * Martı hattından gelir; bilinmeyen numara artık hep reddedilir, tek istisna yolcuya giderken aynı numaranın 3 dk
 * içinde ikinci araması. WhatsApp aramaları da vardiyada reddedilir.
 */
class CallGuardTest {
    private val t0 = 1_000_000L

    @Test fun unknownFirstCallIsRejectedEvenOnPickup() {
        assertFalse(CallGuard.letUnknownRing(onPickup = true, lastRejectedAt = null, now = t0))
        assertFalse(CallGuard.letUnknownRing(onPickup = false, lastRejectedAt = null, now = t0))
    }

    @Test fun sameNumberWithinThreeMinutesRingsOnlyOnPickup() {
        assertTrue(CallGuard.letUnknownRing(true, t0, t0 + 60_000))
        assertTrue(CallGuard.letUnknownRing(true, t0, t0 + CallGuard.UNKNOWN_REPEAT_MS))
        assertFalse(CallGuard.letUnknownRing(false, t0, t0 + 60_000))
    }

    @Test fun sameNumberAfterThreeMinutesIsRejectedAgain() {
        assertFalse(CallGuard.letUnknownRing(true, t0, t0 + CallGuard.UNKNOWN_REPEAT_MS + 1))
    }

    @Test fun whatsAppIncomingCallRecognised() {
        assertTrue(CallGuard.isWhatsAppIncomingCall("com.whatsapp", null, listOf("Ali Veli", "Gelen sesli arama")))
        assertTrue(CallGuard.isWhatsAppIncomingCall("com.whatsapp.w4b", null, listOf("Ali", "Incoming video call")))
        assertTrue(CallGuard.isWhatsAppIncomingCall("com.whatsapp", "call", listOf("Ali Veli", "")))
    }

    @Test fun whatsAppOtherNotificationsIgnored() {
        // Mesaj, süren / giden / cevapsız arama, başka uygulama
        assertFalse(CallGuard.isWhatsAppIncomingCall("com.whatsapp", "msg", listOf("Ali", "Merhaba")))
        assertFalse(CallGuard.isWhatsAppIncomingCall("com.whatsapp", "call", listOf("Ali", "Devam eden sesli arama")))
        assertFalse(CallGuard.isWhatsAppIncomingCall("com.whatsapp", "call", listOf("Ali", "Aranıyor…")))
        assertFalse(CallGuard.isWhatsAppIncomingCall("com.whatsapp", "call", listOf("Ali", "Cevapsız sesli arama")))
        assertFalse(CallGuard.isWhatsAppIncomingCall("org.telegram.messenger", "call", listOf("Ali", "Gelen sesli arama")))
    }

    @Test fun rejectActionFound() {
        assertEquals(0, CallGuard.whatsAppRejectAction(listOf("Reddet", "Cevapla")))
        assertEquals(1, CallGuard.whatsAppRejectAction(listOf("Answer", "Decline")))
        assertEquals(1, CallGuard.whatsAppRejectAction(listOf(null, " Meşgul ")))
        assertEquals(-1, CallGuard.whatsAppRejectAction(listOf("Cevapla", "Kapat")))
        assertEquals(-1, CallGuard.whatsAppRejectAction(emptyList()))
    }

    @Test fun callerNameAndInitials() {
        assertEquals("Ali Veli", CallGuard.whatsAppCaller("Ali Veli", "Gelen sesli arama"))
        assertEquals("Ali Veli", CallGuard.whatsAppCaller("WhatsApp", "Ali Veli"))
        assertEquals("Ali Veli", CallGuard.whatsAppCaller("Gelen sesli arama", "Ali Veli"))
        assertEquals("A.V.", CallGuard.initials("Ali Veli"))
        assertEquals("Ş.", CallGuard.initials("şule"))
        assertEquals("?", CallGuard.initials(""))
    }
}
