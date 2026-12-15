package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Perdenin hareket, yerleşim ve yazışma kararları. */
class CoverPlanTest {
    private val d = 2.75f   // xxhdpi

    @Test fun yukariKaydirmaArtikMartiAcmaz() {
        // Eskiden 120 dp yukarı kaydırma Martı'yı açıyordu; Android'in alttan kaydırma hareketiyle çakışıyordu
        assertEquals(CoverPlan.Swipe.NONE, CoverPlan.swipe(0f, -400 * d, d, false))
        assertEquals(CoverPlan.Swipe.NONE, CoverPlan.swipe(10f, 300 * d, d, false))
    }

    @Test fun yatayKaydirmaHaritalar() {
        assertEquals(CoverPlan.Swipe.MAPS, CoverPlan.swipe(200 * d, 20 * d, d, false))
        assertEquals(CoverPlan.Swipe.MAPS, CoverPlan.swipe(-200 * d, 0f, d, false))
        // Çapraz (yatay baskın değil) ya da kısa: yok
        assertEquals(CoverPlan.Swipe.NONE, CoverPlan.swipe(200 * d, 180 * d, d, false))
        assertEquals(CoverPlan.Swipe.NONE, CoverPlan.swipe(100 * d, 0f, d, false))
    }

    @Test fun kenardanBaslayanDokunusSisteminDir() {
        val w = 1080; val h = 2400; val min = (24 * d).toInt()
        // Alt hareket çubuğu (48 px bildirildi, en az 66 px sayılır)
        assertTrue(CoverPlan.startsOnSystemEdge(540f, 2380f, w, h, 0, 0, 48, min))
        assertTrue(CoverPlan.startsOnSystemEdge(540f, 2340f, w, h, 0, 0, 48, min))
        // Sol/sağ geri hareketi
        assertTrue(CoverPlan.startsOnSystemEdge(10f, 1200f, w, h, 60, 60, 48, min))
        assertTrue(CoverPlan.startsOnSystemEdge(1075f, 1200f, w, h, 60, 60, 48, min))
        // Orta
        assertFalse(CoverPlan.startsOnSystemEdge(540f, 1200f, w, h, 60, 60, 48, min))
        // Kenarda başlayan uzun yatay kaydırma bile Haritalar'a gitmez
        assertEquals(CoverPlan.Swipe.NONE, CoverPlan.swipe(300 * d, 0f, d, true))
    }

    @Test fun yerlesimEkranBoyunaGore() {
        val tall = CoverPlan.layout(393f, 852f)
        assertFalse(tall.landscape); assertEquals(4, tall.chatRows); assertTrue(tall.showWeek); assertTrue(tall.bigClock)
        assertEquals(CoverPlan.Today.STRIP, tall.todayJob)
        val mid = CoverPlan.layout(360f, 780f)
        assertEquals(2, mid.chatRows); assertEquals(CoverPlan.Today.STRIP, mid.todayJob)
        // Kısa ekran: iş sürerken Bugün başlıkta tek satır, beklerken yine şerit; yazışma 1 satır; eylemler 64 dp
        val small = CoverPlan.layout(320f, 568f)
        assertFalse(small.landscape); assertEquals(1, small.chatRows); assertFalse(small.showWeek)
        assertEquals(CoverPlan.Today.HEADER, small.todayJob); assertEquals(CoverPlan.Today.STRIP, small.todayIdle)
        assertTrue(small.tightDock)
        val land = CoverPlan.layout(852f, 393f)
        assertTrue(land.landscape); assertFalse(land.showWeek); assertFalse(land.bigClock)
        assertEquals(CoverPlan.Today.SIDE, land.todayJob); assertEquals(CoverPlan.Today.SIDE, land.todayIdle)
        // Tablet yatay (boy yeterli): dikey yerleşim kalabilir
        assertFalse(CoverPlan.layout(1280f, 800f).landscape)
        // Boy azaldıkça yazışma satırı hiç artmaz
        var prev = 9
        for (h in 900 downTo 560 step 10) { val r = CoverPlan.layout(360f, h.toFloat()).chatRows; assertTrue(r <= prev); prev = r }
    }

    @Test fun yazismaSatirlari() {
        val raw = listOf("Sen: Merhaba, 5 dk içinde oradayım", "Yolcu: Tamam", "Yolcu: Migros önündeyim", "Sen: Geldim")
        val l = CoverPlan.chatLines(raw, 3)
        assertEquals(3, l.size)
        assertEquals("Tamam", l[0].text)
        assertEquals("Geldim", l.last().text)          // en yenisi altta
        assertTrue(l.last().mine)
        assertFalse(l[1].mine); assertEquals("Yolcu", l[1].who)
        assertEquals("Sıradaki yolcu", CoverPlan.parseChat("Sıradaki yolcu: Neredesiniz?").who)
        assertEquals("", CoverPlan.parseChat("ön eksiz satır").who)
        assertTrue(CoverPlan.chatLines(listOf("Yolcu: "), 3).isEmpty())
    }

    @Test fun yeniYolcuMesajiVurgusu() {
        val a = listOf("Sen: Yoldayım")
        val b = a + "Yolcu: Neredesiniz?"
        assertTrue(CoverPlan.newPassengerMessage(a, b))
        assertFalse(CoverPlan.newPassengerMessage(b, b))                       // değişmedi
        assertFalse(CoverPlan.newPassengerMessage(b, b + "Sen: 3 dk"))         // son satır sürücünün
        assertTrue(CoverPlan.newPassengerMessage(emptyList(), listOf("Yolcu: Merhaba")))
        // Liste dolu ve baştan kırpılıyor: son satır değişti
        assertTrue(CoverPlan.newPassengerMessage(listOf("Sen: a", "Yolcu: b"), listOf("Yolcu: b", "Yolcu: c")))
        assertFalse(CoverPlan.newPassengerMessage(emptyList(), emptyList()))
    }

    @Test fun sigdirmaSirasiBasligiGizlemez() {
        // Sıra: haftalık → yazışma 4→1 → saat kompakt → sıkı → Bugün başlığa; sonra küçültecek bir şey yok
        var f = CoverPlan.Fit(false, 4, CoverPlan.CLOCK_FULL, false)
        val seen = ArrayList<CoverPlan.Fit>()
        while (true) { f = CoverPlan.shrink(f, weekOn = true, chatLines = 4, stripOn = true) ?: break; seen += f }
        assertEquals(listOf(
            CoverPlan.Fit(true, 4, 0, false), CoverPlan.Fit(true, 3, 0, false), CoverPlan.Fit(true, 2, 0, false),
            CoverPlan.Fit(true, 1, 0, false), CoverPlan.Fit(true, 1, 1, false), CoverPlan.Fit(true, 1, 2, false),
            CoverPlan.Fit(true, 1, 2, true),
        ), seen)
        // Yazışma 2 satırsa doğrudan 1'e iner; yazışma yoksa saat küçülür
        assertEquals(1, CoverPlan.shrink(CoverPlan.Fit(false, 4, 1, false), false, 2, false)!!.chatCap)
        assertEquals(CoverPlan.CLOCK_TIGHT, CoverPlan.shrink(CoverPlan.Fit(false, 4, 1, false), false, 0, false)!!.clock)
        assertEquals(null, CoverPlan.shrink(CoverPlan.Fit(false, 1, 2, false), false, 1, false))
    }
}
