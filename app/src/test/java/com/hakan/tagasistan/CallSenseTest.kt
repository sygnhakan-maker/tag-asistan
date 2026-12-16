package com.hakan.tagasistan

import android.media.AudioAttributes
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallSenseTest {
    @Test fun sabitlerAndroidIleAyni() {
        assertEquals(AudioManager.MODE_RINGTONE, CallSense.MODE_RINGTONE)
        assertEquals(AudioManager.MODE_IN_CALL, CallSense.MODE_IN_CALL)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, CallSense.MODE_IN_COMMUNICATION)
        assertEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION, CallSense.USAGE_VOICE_COMMUNICATION)
    }

    @Test fun takiliIletisimModuGorusmeSayilmaz() {
        // 16.12 20:27: mod İLETİŞİM, çalan ses yok → tam temizlik
        assertFalse(CallSense.realCall(3, emptyList(), callOn = false, callScreenTop = false))
        assertFalse(CallSense.realCall(3, listOf(1), callOn = false, callScreenTop = false))
    }

    @Test fun gercekGorusmeler() {
        assertTrue(CallSense.realCall(2, emptyList(), false, false))
        assertTrue(CallSense.realCall(1, emptyList(), false, false))
        assertTrue(CallSense.realCall(3, listOf(2), false, false))
        assertTrue(CallSense.realCall(0, emptyList(), callOn = true, callScreenTop = false))
        assertTrue(CallSense.realCall(3, emptyList(), callOn = false, callScreenTop = true))
        assertFalse(CallSense.realCall(0, listOf(1, 12), false, false))
    }
}
