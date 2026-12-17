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

    @Test fun baslikBicimi() {
        // Yer var: uzun tarih ve uzun hava, tek satır
        assertEquals(CoverPlan.HeadForm(false, false, false), CoverPlan.headForm(140f, 127f, 70f, 118f, 40f))
        // Yalnız hava sığmıyor: hava dereceye iner, tarih uzun kalır
        assertEquals(CoverPlan.HeadForm(false, false, true), CoverPlan.headForm(130f, 127f, 70f, 150f, 40f))
        // Yalnız tarih sığmıyor: kısa tarih
        assertEquals(CoverPlan.HeadForm(false, true, false), CoverPlan.headForm(120f, 127f, 70f, 118f, 40f))
        // Kısası da sığmıyor: eski alt alta düzen, uzun biçimler
        assertEquals(CoverPlan.HeadForm(true, false, false), CoverPlan.headForm(60f, 165f, 91f, 150f, 40f))
        // Hava yok (0): yalnız tarihe bakılır
        assertEquals(CoverPlan.HeadForm(false, false, false), CoverPlan.headForm(130f, 127f, 70f, 0f, 0f))
        assertEquals(CoverPlan.HeadForm(true, false, false), CoverPlan.headForm(50f, 127f, 70f, 0f, 0f))
    }

    @Test fun kartSatirDusmeSirasi() {
        val r = CoverPlan.Row.values()
        // Teklif: not → adresler (satır satır) → yol çubuğu → ücret satırı; geri sayım ve karar listede yok
        assertEquals(listOf(CoverPlan.Row.NOTE, CoverPlan.Row.ADDRESS, CoverPlan.Row.ADDRESS, CoverPlan.Row.LEGS, CoverPlan.Row.FARE, CoverPlan.Row.SCALE, CoverPlan.Row.PAD, CoverPlan.Row.HERO),
            CoverPlan.dropOrder(offer = true, addressLines = 2))
        // İş: not → adresler → en son etiket satırı
        assertEquals(listOf(CoverPlan.Row.NOTE, CoverPlan.Row.STATS, CoverPlan.Row.ADDRESS, CoverPlan.Row.CAPTION, CoverPlan.Row.HEAD, CoverPlan.Row.PAD), CoverPlan.dropOrder(false, 1))
        assertEquals(listOf(CoverPlan.Row.NOTE, CoverPlan.Row.STATS, CoverPlan.Row.CAPTION, CoverPlan.Row.HEAD, CoverPlan.Row.PAD), CoverPlan.dropOrder(false, 0))
        assertFalse(CoverPlan.dropOrder(true, 0).contains(CoverPlan.Row.HEAD))
        assertFalse(CoverPlan.dropOrder(false, 3).contains(CoverPlan.Row.SCALE))
        assertFalse(CoverPlan.dropOrder(false, 3).contains(CoverPlan.Row.HERO))
        assertEquals(10, r.size)
    }

    @Test fun boslukPaylasimi() {
        val room = CoverPlan.WEEK_BARS_MAX_DP - CoverPlan.WEEK_BARS_DP
        // Az boşluk: hepsi çubuklara
        assertEquals(CoverPlan.Spread(30f, 0f, 0f), CoverPlan.spread(30f, room, 3, 4))
        // Çubuk üst sınırı 110 dp; artan satır aralarına (her biri en çok 24), kalanı iç kenarlara
        val s = CoverPlan.spread(200f, room, 3, 4)
        assertEquals(room, s.bars, 0.01f); assertEquals(CoverPlan.FLEX_GAP_MAX_DP, s.gap, 0.01f)
        assertEquals(200f, s.bars + s.gap * 3 + s.pad * 4, 0.01f)
        // Çubuk yok (iş kartı): satır araları eşit açılır, toplam hep boşluk kadar
        val k = CoverPlan.spread(60f, 0f, 4, 2)
        assertEquals(0f, k.bars, 0.01f); assertEquals(15f, k.gap, 0.01f); assertEquals(0f, k.pad, 0.01f)
        // Aralık yoksa hepsi iç kenara; eksi boşluk sıfır sayılır
        assertEquals(CoverPlan.Spread(0f, 0f, 20f), CoverPlan.spread(40f, 0f, 0, 2))
        assertEquals(CoverPlan.Spread(0f, 0f, 0f), CoverPlan.spread(-5f, room, 3, 4))
    }

    @Test fun yazismaKimSutunuVeSatir() {
        assertEquals(48f, CoverPlan.chatWhoWidth(22f), 0.01f)      // "Sen": en az 48 dp
        assertEquals(61f, CoverPlan.chatWhoWidth(61f), 0.01f)      // büyük yazıda "Yolcu" kesilmez
        assertEquals(96f, CoverPlan.chatWhoWidth(140f), 0.01f)
        // Yalnız en yeni satır ve yolcununsa iki satır
        assertEquals(2, CoverPlan.chatMaxLines(3, 4, mine = false))
        assertEquals(1, CoverPlan.chatMaxLines(3, 4, mine = true))
        assertEquals(1, CoverPlan.chatMaxLines(1, 4, mine = false))
    }

    /** v0.9.61: "Sırada ve aramalar" kartı sığmazsa yer açma sırası; en son çare gizlemek. */
    @Test fun aramalarKartiSirasi() {

        var f = CoverPlan.Fit(false, 4, CoverPlan.CLOCK_COMPACT, false)
        assertEquals(CoverPlan.ExtraStep.WEEK, CoverPlan.extraStep(f, true, 3, true, 3, true))
        f = f.copy(weekOff = true)
        assertEquals(CoverPlan.ExtraStep.CHAT, CoverPlan.extraStep(f, true, 3, true, 3, true))
        f = f.copy(chatCap = 2)
        assertEquals(CoverPlan.ExtraStep.TODAY_HEAD, CoverPlan.extraStep(f, true, 3, true, 3, true))
        f = f.copy(todayHead = true)
        assertEquals(CoverPlan.ExtraStep.CHAT, CoverPlan.extraStep(f, true, 3, true, 3, true))
        f = f.copy(chatCap = 1)
        assertEquals(CoverPlan.ExtraStep.LINE, CoverPlan.extraStep(f, true, 3, true, 3, true))
        assertEquals(CoverPlan.ExtraStep.TITLE, CoverPlan.extraStep(f, true, 3, true, 1, true))
        assertEquals(CoverPlan.ExtraStep.HIDE, CoverPlan.extraStep(f, true, 3, true, 1, false))
        // Yazışma yokken ve Bugün başlığa inemezken doğrudan satırlar kısalır
        assertEquals(CoverPlan.ExtraStep.LINE, CoverPlan.extraStep(CoverPlan.Fit(false, 4, 1, false), false, 0, false, 2, true))
        val all = listOf("18:25 · Gül · reddedildi", "18:11 · Oğuz · reddedildi", "17:06 · Bilinmeyen · reddedildi")
        assertEquals(all.joinToString("\n"), CoverPlan.extraText(all, 3))
        assertEquals(all[0] + "\n" + all[1] + " · +1 daha", CoverPlan.extraText(all, 2))
        assertEquals(all[0] + " · +2 daha", CoverPlan.extraText(all, 1))
    }

    /** v0.9.62: perdedeki yolculuk ayrıntıları; bilinmeyen kutu çizilmez, en çok dört kutu. */
    @Test fun yolculukAyrintilari() {
        val cal = java.util.Calendar.getInstance().apply { set(2026, 11, 17, 18, 26, 0); set(java.util.Calendar.MILLISECOND, 0) }
        val now = cal.timeInMillis
        assertEquals(listOf("19:16" to "varış saati", "12 dk" to "yolda", "₺402" to "net", "₺25" to "net / km"),
            CoverPlan.rideStats(true, now, 50, now - 12 * 60_000L - 5_000, 402.4, 24.6, 16.3))
        assertEquals(listOf("18:40" to "alış saati", "₺402" to "net", "₺25" to "net / km", "16,3 km" to "yolculuk"),
            CoverPlan.rideStats(false, now, 14, 0L, 402.4, 24.6, 16.3))
        // Süre / net bilinmiyorsa o kutular yok; zarar iş eksiyle yazılır
        assertEquals(listOf("0 dk" to "yolda"), CoverPlan.rideStats(true, now, null, now - 10_000, null, null, null))
        assertEquals(listOf("-₺35" to "net"), CoverPlan.rideStats(false, now, null, 0L, -35.2, null, 0.0))
        assertEquals(emptyList<Pair<String, String>>(), CoverPlan.rideStats(true, now, null, 0L, null, null, null))
    }

    /** v0.9.66: tek satır ayrıntı ve yolun ilerlemesi. */
    @Test fun yolculukSatiriVeIlerleme() {
        assertEquals("9 dk yolda · net ₺212 · ₺24/km",
            CoverPlan.rideLine(listOf("19:41" to "varış saati", "9 dk" to "yolda", "₺212" to "net", "₺24" to "net / km")))
        assertEquals("net ₺402 · 16,3 km yolculuk", CoverPlan.rideLine(listOf("18:40" to "alış saati", "₺402" to "net", "16,3 km" to "yolculuk")))
        assertEquals("", CoverPlan.rideLine(emptyList()))
        assertEquals(0.36f, CoverPlan.rideProgress(9 * 60_000L, 16)!!, 0.001f)
        assertEquals(null, CoverPlan.rideProgress(60_000L, null))
        assertEquals(null, CoverPlan.rideProgress(-5L, 10))
        assertEquals(0.02f, CoverPlan.rideProgress(0L, 30)!!, 0.001f)
    }

    // v0.9.67 iş kartının iki bacağı
    @Test fun bacaklarYolcuyaGiderken() {
        val c = CoverPlan.legCells(CoverPlan.Legs(false, 2.1, 0.8, 6.4, 0.0))
        assertEquals(2, c.size)
        assertEquals(CoverPlan.LegCell("Yolcuya", "2,1 km", "gidiyorsun · 0,8 km gittin", CoverPlan.LEG_ACTIVE), c[0])
        assertEquals(CoverPlan.LegCell("Yolculuk", "6,4 km", "sırada", CoverPlan.LEG_NEXT), c[1])
    }

    @Test fun bacaklarYolcuAractayken() {
        val c = CoverPlan.legCells(CoverPlan.Legs(true, 2.1, 2.3, 6.4, 2.2))
        assertEquals(CoverPlan.LegCell("Yolcuya", "2,1 km", "alındı · 2,3 km gittin", CoverPlan.LEG_DONE), c[0])
        assertEquals(CoverPlan.LegCell("Yolculuk", "6,4 km", "2,2 km gittin", CoverPlan.LEG_ACTIVE), c[1])
        // Yolculuk yeni başladı: GPS daha ölçmedi
        assertEquals("sürüyor", CoverPlan.legCells(CoverPlan.Legs(true, 2.1, 2.3, 6.4, 0.0))[1].sub)
    }

    @Test fun bacaklarTeklifKmsiYokken() {
        // Teklif okunamadı: büyük değer GPS'in ölçtüğü; hiçbir şey bilinmiyorsa hücre yok
        val c = CoverPlan.legCells(CoverPlan.Legs(true, null, 1.4, null, 3.0))
        assertEquals(CoverPlan.LegCell("Yolcuya", "1,4 km", "alındı", CoverPlan.LEG_DONE), c[0])
        assertEquals(CoverPlan.LegCell("Yolculuk", "3,0 km", "sürüyor", CoverPlan.LEG_ACTIVE), c[1])
        assertTrue(CoverPlan.legCells(CoverPlan.Legs(false, null, 0.0, null, 0.0)).isEmpty())
    }
}
