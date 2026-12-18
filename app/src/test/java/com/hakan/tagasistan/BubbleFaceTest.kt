package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.9.85 baloncuğun yüzü: rakam yazımı, halkanın hali, nefesin ne zaman durduğu; düğme durumlarının adım durumundan çıkışı. */
class BubbleFaceTest {
    private val ACC = 0xFF66AAFF.toInt(); private val ACC2 = 0xFFC4E2FF.toInt()
    private val GREEN = 0xFF61DA92.toInt(); private val RED = 0xFFE5604F.toInt()

    @Test fun rakamParaIsaretsizVeBinlikAyracli() {
        assertEquals("1.020", BubbleFace.figure(1020.4))
        assertEquals("1.385", BubbleFace.figure(1384.6))
        assertEquals("0", BubbleFace.figure(0.0))
        assertEquals("12.345", BubbleFace.figure(12345.0))
        assertEquals("−45", BubbleFace.figure(-45.2))
        assertFalse(BubbleFace.figure(980.0).contains("₺"))
    }

    @Test fun nefesSonukBaslarOrtadaParlar() {
        assertEquals(0f, BubbleFace.breath(0f), 0.001f)
        assertEquals(1f, BubbleFace.breath(0.5f), 0.001f)
        assertEquals(0f, BubbleFace.breath(1f), 0.001f)
        assertTrue(BubbleFace.breath(0.25f) > BubbleFace.breath(0.1f))
        // iç kopya %18 ↔ %50, dış kopya %5 ↔ %24
        assertEquals(46, BubbleFace.glowAlpha(0f, outer = false)); assertEquals(128, BubbleFace.glowAlpha(1f, outer = false))
        assertEquals(13, BubbleFace.glowAlpha(0f, outer = true)); assertEquals(61, BubbleFace.glowAlpha(1f, outer = true))
        assertTrue("dış kopya hep daha soluk", (0..10).all { BubbleFace.glowAlpha(it / 10f, true) < BubbleFace.glowAlpha(it / 10f, false) })
    }

    @Test fun halkaninHali() {
        val idle = BubbleFace.look(false, false, 0.41f, RED, ACC, ACC2, GREEN)
        assertEquals(0.41f, idle.sweep, 0.001f); assertTrue(idle.glow); assertEquals(ACC2, idle.color); assertEquals(ACC, idle.glowColor); assertEquals(255, idle.alpha)
        // hedef dolunca yeşil
        val full = BubbleFace.look(false, false, 1.4f, RED, ACC, ACC2, GREEN)
        assertEquals(1f, full.sweep, 0.001f); assertEquals(GREEN, full.color); assertEquals(GREEN, full.glowColor); assertTrue(full.glow)
        // iş sürerken ışık yok, yay soluk
        val busy = BubbleFace.look(false, true, 0.41f, RED, ACC, ACC2, GREEN)
        assertFalse(busy.glow); assertTrue(busy.alpha < 130); assertEquals(0.41f, busy.sweep, 0.001f)
        // hedef yok: yalnız iz
        val none = BubbleFace.look(false, false, null, RED, ACC, ACC2, GREEN)
        assertEquals(0f, none.sweep, 0.001f); assertFalse(none.glow)
        assertFalse("ilerleme sıfırken yay ışığı yok", BubbleFace.look(false, false, 0f, RED, ACC, ACC2, GREEN).glow)
        // 18.12 inceleme: beklerken taban ışığı ilerlemeden bağımsız (sıfırken ve hedef yokken de); iş ve karar anında yok
        assertTrue(none.halo); assertTrue(idle.halo); assertTrue(BubbleFace.look(false, false, 0f, RED, ACC, ACC2, GREEN).halo)
        assertFalse(busy.halo); assertFalse(BubbleFace.look(false, true, null, RED, ACC, ACC2, GREEN).halo)
        assertFalse(BubbleFace.look(true, false, 0.41f, RED, ACC, ACC2, GREEN).halo)
        assertTrue(BubbleFace.HALO_SHARE < 1f)
        // karar anı: dolu halka, karar rengi, ışıksız
        val bad = BubbleFace.look(true, false, 0.41f, RED, ACC, ACC2, GREEN)
        assertEquals(1f, bad.sweep, 0.001f); assertEquals(RED, bad.color); assertFalse(bad.glow)
    }

    @Test fun nefesNeZamanDurur() {
        fun why(shown: Boolean = true, seen: Boolean = true, screenOn: Boolean = true, expanded: Boolean = false, decided: Boolean = false,
                busy: Boolean = false, progress: Float? = 0.4f, animations: Boolean = true) =
            BubbleFace.stillReason(shown, seen, screenOn, expanded, decided, busy, progress, animations)
        assertNull(why())
        assertEquals("baloncuk ekranda değil", why(shown = false))
        assertEquals("baloncuk ekranda değil", why(seen = false))
        assertEquals("ekran kapalı", why(screenOn = false))
        assertEquals("iş kartı açık", why(expanded = true))
        assertEquals("teklif kararı gösteriliyor", why(decided = true))
        assertEquals("iş sürüyor", why(busy = true))
        // 18.12 inceleme: ilerleme yokken de (vardiya başı, hedef yok) taban ışığı nefes alır
        assertNull(why(progress = null)); assertNull(why(progress = 0f))
        assertEquals("sistem animasyonları kapalı", why(animations = false))
    }

    @Test fun uzunTutarKuculurAmaOkunur() {
        assertEquals(20f, BubbleFace.fit(50f, 60f, 20f, 15f), 0.001f)
        assertEquals(16f, BubbleFace.fit(75f, 60f, 20f, 15f), 0.001f)
        assertEquals("alt sınırın altına inmez", 15f, BubbleFace.fit(200f, 60f, 20f, 15f), 0.001f)
    }

    // ------------------------------------------------------------ düğme durumları

    private val MAP = CoverLive.Step.MAP; private val CALL = CoverLive.Step.CALL
    private fun line(i: CoverLive.Input, now: Long) = CoverLive.of(i, now)

    @Test fun dugmeAdiminHaliniIzler() {
        val b = CoverLive.Buttons()
        val t = 100_000L
        assertTrue(b.update(line(CoverLive.Input(), t), t).isEmpty())
        assertEquals(CoverLive.BtnState.IDLE, b.of(CALL).state)
        // adım başladı
        assertEquals(listOf(CALL to CoverLive.BtnState.BUSY), b.update(line(CoverLive.Input(running = CALL, runningSince = t), t + 100), t + 100))
        assertEquals(CoverLive.BtnLook(CoverLive.BtnState.BUSY, t + 100), b.of(CALL))
        // sürerken hal ve başlangıç anı değişmez (dolgu baştan başlamaz)
        assertTrue(b.update(line(CoverLive.Input(running = CALL, runningSince = t), t + 3_000), t + 3_000).isEmpty())
        assertEquals(t + 100, b.of(CALL).since)
        assertEquals("öbür adım hazır kalır", CoverLive.BtnState.IDLE, b.of(MAP).state)
        // 8 sn ilerlemedi: takıldı
        assertEquals(listOf(CALL to CoverLive.BtnState.STUCK), b.update(line(CoverLive.Input(running = CALL, runningSince = t), t + 8_000), t + 8_000))
        // sonunda bitti: başarı kısa süre görünür, sonra düğme eski haline döner
        val done = CoverLive.Input(done = setOf(CALL))
        assertEquals(listOf(CALL to CoverLive.BtnState.DONE), b.update(line(done, t + 9_000), t + 9_000))
        assertTrue(b.update(line(done, t + 10_000), t + 10_000).isEmpty())
        assertEquals(CoverLive.BtnState.DONE, b.of(CALL).state)
        assertEquals(listOf(CALL to CoverLive.BtnState.IDLE), b.update(line(done, t + 9_000 + CoverLive.DONE_MS), t + 9_000 + CoverLive.DONE_MS))
    }

    @Test fun oncedenBitmisAdimOnayNabziAtmaz() {
        // perde iş ortasında açıldı: zaten bitmiş adım "Arandı" diye parlamaz
        val b = CoverLive.Buttons()
        assertTrue(b.update(line(CoverLive.Input(done = setOf(CALL, MAP)), 5_000L), 5_000L).isEmpty())
        assertEquals(CoverLive.BtnState.IDLE, b.of(CALL).state)
        // adım bitmeden bırakıldı (sıradan düştü): başarı gösterilmez
        b.update(line(CoverLive.Input(running = CoverLive.Step.MSG, runningSince = 5_000L), 5_500L), 5_500L)
        assertEquals(listOf(CoverLive.Step.MSG to CoverLive.BtnState.IDLE), b.update(line(CoverLive.Input(), 6_000L), 6_000L).filter { it.first == CoverLive.Step.MSG })
        // iş bitti (satır yok): hepsi hazır
        b.update(null, 7_000L)
        assertTrue(CoverLive.Step.values().all { b.of(it).state == CoverLive.BtnState.IDLE })
        assertEquals("adımı olmayan düğme", CoverLive.BtnState.IDLE, b.of(null).state)
    }

    @Test fun dugmeSozleriVeDolgu() {
        assertEquals("Ara", CoverLive.btnLabel(CALL, CoverLive.BtnState.IDLE, "Ara"))
        assertEquals("Aranıyor…", CoverLive.btnLabel(CALL, CoverLive.BtnState.BUSY, "Ara"))
        assertEquals("Arandı", CoverLive.btnLabel(CALL, CoverLive.BtnState.DONE, "Ara"))
        assertEquals("Yeniden dene", CoverLive.btnLabel(CALL, CoverLive.BtnState.STUCK, "Ara"))
        assertEquals("Bildiriliyor…", CoverLive.btnLabel(CoverLive.Step.ARRIVE, CoverLive.BtnState.BUSY, "Adresteyim"))
        assertEquals("Bildirildi", CoverLive.btnLabel(CoverLive.Step.ARRIVE, CoverLive.BtnState.DONE, "Adresteyim"))
        // gizli perdede adım adı geçmez
        CoverLive.Step.values().forEach { s ->
            assertEquals("Sürüyor…", CoverLive.btnLabel(s, CoverLive.BtnState.BUSY, "x", disguise = true))
            assertEquals("Tamam", CoverLive.btnLabel(s, CoverLive.BtnState.DONE, "x", disguise = true))
        }
        // dolgu adımın başından ölçülür, takılma sınırında dolar, geri gitmez
        assertEquals(0f, CoverLive.fill(1_000L, 1_000L), 0.001f)
        assertEquals(1f, CoverLive.fill(1_000L, 1_000L + CoverLive.STUCK_MS), 0.001f)
        assertEquals(1f, CoverLive.fill(1_000L, 99_000L), 0.001f)
        assertEquals(0f, CoverLive.fill(0L, 5_000L), 0.001f)
        assertTrue(CoverLive.fill(1_000L, 3_000L) < CoverLive.fill(1_000L, 5_000L))
    }
}
