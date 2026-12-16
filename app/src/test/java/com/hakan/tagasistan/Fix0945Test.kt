package com.hakan.tagasistan

import android.media.AudioAttributes
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.9.45: otomatik selfie kaldırıldı, Martı arkadayken zil, geç bulunan teklif, bildirim paneli temizliği. */
class Fix0945Test {

    // ------------------------------------------------------------------ selfie zamanı

    @Test fun selfieSozuSeyrek() {
        assertTrue(PhotoTime.shouldSay(0L, 1_000L))
        assertFalse(PhotoTime.shouldSay(1_000L, 1_000L + PhotoTime.SAY_GAP_MS))
        assertTrue(PhotoTime.shouldSay(1_000L, 1_001L + PhotoTime.SAY_GAP_MS))
        assertTrue(PhotoTime.SELFIE_SPEECH.contains("sen çek"))
    }

    // ------------------------------------------------------------------ zil

    private val alarm = AudioAttributes.USAGE_ALARM
    private val ring = AudioAttributes.USAGE_NOTIFICATION_RINGTONE
    private val media = AudioAttributes.USAGE_MEDIA
    private val notif = AudioAttributes.USAGE_NOTIFICATION

    @Test fun zilTuruTaninir() {
        assertTrue(RingSense.ringLike(listOf(media, alarm)))
        assertTrue(RingSense.ringLike(listOf(ring)))
        // Instagram videosu, müzik ve mesaj bildirimi zil sayılmaz
        assertFalse(RingSense.ringLike(listOf(media, notif)))
        assertFalse(RingSense.ringLike(emptyList()))
    }

    @Test fun yalnizYeniBaslayanZil() {
        assertTrue(RingSense.ringStarted(listOf(media), listOf(media, alarm)))
        assertFalse(RingSense.ringStarted(listOf(alarm), listOf(alarm, media)))   // zaten çalıyordu
        assertFalse(RingSense.ringStarted(listOf(alarm), emptyList()))           // bitti
        assertFalse(RingSense.ringStarted(emptyList(), listOf(media)))
    }

    @Test fun sesDuzeyiSicramasi() {
        val m = AudioManager.STREAM_MUSIC
        // Martı sesi kendisi açar: 0 → 15 tek değişimde
        assertTrue(RingSense.volumeJump(m, 0, 15, 15))
        assertTrue(RingSense.volumeJump(AudioManager.STREAM_ALARM, 1, 4, 7))
        // Yarının altından en üste
        assertTrue(RingSense.volumeJump(AudioManager.STREAM_ALARM, 3, 7, 7))
        // Sürücü tuşla kademe kademe açar
        assertFalse(RingSense.volumeJump(m, 4, 5, 15))
        assertFalse(RingSense.volumeJump(m, 13, 15, 15))
        // Kısmak, aynı kalmak, bilinmeyen önceki değer, dinlenmeyen kanal
        assertFalse(RingSense.volumeJump(m, 15, 0, 15))
        assertFalse(RingSense.volumeJump(m, 5, 5, 15))
        assertFalse(RingSense.volumeJump(m, -1, 15, 15))
        assertFalse(RingSense.volumeJump(AudioManager.STREAM_VOICE_CALL, 0, 5, 5))
        // En çok bilinmiyorsa yalnız kademe farkı
        assertTrue(RingSense.volumeJump(m, 0, 3, -1))
        assertFalse(RingSense.volumeJump(m, 0, 2, -1))
    }

    private fun bring(
        shift: Boolean = true, available: Boolean? = true, idle: Boolean = true, top: Boolean = false, inCall: Boolean = false,
        phone: Boolean = false, sleeping: Boolean = false, cleaning: Boolean = false, offer: Boolean = false,
        last: Long = 0L, now: Long = 100_000L,
    ) = RingSense.shouldBring(shift, available, idle, top, inCall, phone, sleeping, cleaning, offer, last, now)

    @Test fun ziledeMartiOneGelir() {
        assertTrue(bring())
        assertTrue(bring(last = 100_000L - RingSense.COOLDOWN_MS - 1))
    }

    @Test fun ziledeMartiGetirilmeyenDurumlar() {
        assertFalse(bring(shift = false))
        assertFalse(bring(available = false))          // Meşgul: teklif gelmez
        assertFalse(bring(available = null))
        assertFalse(bring(idle = false))               // iş / akış sürüyor
        assertFalse(bring(top = true))                 // Martı zaten önde
        assertFalse(bring(inCall = true))
        assertFalse(bring(phone = true))               // telefon çalıyor (gelen arama zili)
        assertFalse(bring(sleeping = true))
        assertFalse(bring(cleaning = true))
        assertFalse(bring(offer = true))
        assertFalse(bring(last = 100_000L - 1_000L))   // az önce getirildi
    }

    // ------------------------------------------------------------------ geç bulunan teklif

    @Test fun gecBulunanTeklifBeklemez() {
        val now = 50_000L
        // 16.12 03:55: baloncukla öne gelen Martı'da teklif 1,2 sn sonra okundu → 3 sn yerine en kısa bekleme
        assertEquals(AcceptTiming.MIN_DELAY_MS, FastAccept.delayMs(3_000L, now - 1_200L, now))
        assertEquals(AcceptTiming.MIN_DELAY_MS, FastAccept.delayMs(3_000L, now - FastAccept.SURFACE_WINDOW_MS, now))
        // Öne getirme eski ya da hiç olmadı: bekleme değişmez
        assertEquals(3_000L, FastAccept.delayMs(3_000L, now - FastAccept.SURFACE_WINDOW_MS - 1, now))
        assertEquals(3_000L, FastAccept.delayMs(3_000L, 0L, now))
        // Zaten kısa bekleme uzamaz; iptal penceresinin altına inilmez
        assertEquals(1_000L, FastAccept.delayMs(1_000L, now - 500L, now))
        assertTrue(FastAccept.delayMs(5_000L, now - 100L, now) >= AcceptTiming.MIN_DELAY_MS)
        // Saat geri gittiyse sayılmaz
        assertFalse(FastAccept.surfaced(now + 10L, now))
    }

    // ------------------------------------------------------------------ bildirim paneli

    @Test fun tumunuTemizleDugmesi() {
        assertTrue(ShadeClear.matchesText("Tümünü temizle"))
        assertTrue(ShadeClear.matchesText("  TÜMÜNÜ   TEMİZLE "))
        assertTrue(ShadeClear.matchesText("Temizle"))
        assertTrue(ShadeClear.matchesText("Clear all"))
        assertFalse(ShadeClear.matchesText("Bildirim ayarları"))
        assertFalse(ShadeClear.matchesText("Temizlik"))
        assertFalse(ShadeClear.matchesText(null))
        assertTrue(ShadeClear.matchesId("com.android.systemui:id/clear_all"))
        assertTrue(ShadeClear.matchesId("com.android.systemui:id/dismiss_text"))
        assertFalse(ShadeClear.matchesId("com.android.systemui:id/settings_button"))
    }

    @Test fun metinKimliktenOnce() {
        val nodes = listOf<Pair<String?, String?>>(
            "Bildirim ayarları" to "com.android.systemui:id/settings",
            null to "com.android.systemui:id/clear_all",
            "Tümünü temizle" to null,
        )
        assertEquals(2, ShadeClear.pick(nodes))
        assertEquals(1, ShadeClear.pick(nodes.take(2)))
        assertEquals(-1, ShadeClear.pick(nodes.take(1)))
    }
}
