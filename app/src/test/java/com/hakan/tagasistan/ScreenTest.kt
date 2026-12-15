package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * Yeni ekranlar gerçekten çiziliyor mu: perde (teklif, bekleme), baloncuk ve rapor grafikleri ölçülüp
 * bir resme çizilir. Çizimde hata olursa test düşer. Resimler app/build/ekranlar/ altına yazılır (göz kontrolü için).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xhdpi")
class ScreenTest {
    private lateinit var ctx: Context
    private val out = File("build/ekranlar").apply { mkdirs() }

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        Ui.init(ctx)
        Weather.now = null
    }

    @After fun tearDown() {
        Weather.now = null
        RuntimeEnvironment.setFontScale(1f)
    }

    /** Gerçek telefon: durum çubuğu ve gezinme çubuğu (dp) perdeye kenar boşluğu olarak bildirilir. */
    private fun applyInsets(c: Cover, topDp: Int, bottomDp: Int) {
        val d = ctx.resources.displayMetrics.density
        val ins = android.view.WindowInsets.Builder()
            .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, (topDp * d).toInt(), 0, 0))
            .setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, (bottomDp * d).toInt()))
            .build()
        c.rootForTest.dispatchApplyWindowInsets(ins)
        ShadowLooper.idleMainLooper()
    }

    private fun rainyWeather() {
        Weather.now = Weather.Now(7, "Parçalı bulutlu", "cloud", "Yağmur 18:40'ta başlıyor", "2 saat sürecek", System.currentTimeMillis())
    }

    private fun draw(v: View, name: String, w: Int, h: Int? = null): Bitmap {
        val ws = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        val hs = if (h != null) View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            else View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        // İki geçiş: kendiliğinden boyutlanan yazılar (düğmeler) ilk yerleşimden sonra boyunu bulur
        repeat(2) {
            v.measure(ws, hs)
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            ShadowLooper.idleMainLooper()
        }
        val bmp = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Ui.BG)
        v.draw(c)
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    /** Resim boş değil: zeminden farklı renkte yeterince nokta var. */
    private fun assertPainted(b: Bitmap) {
        var n = 0
        for (y in 0 until b.height step 4) for (x in 0 until b.width step 4) if (b.getPixel(x, y) != Ui.BG) n++
        assertTrue("çizim boş", n > 50)
    }

    private fun totals(net: Double, jobs: Int, onlineMin: Long) = Earnings.Totals(
        title = "Bugün", kind = Earnings.Kind.WORKDAY, from = 0, to = Long.MAX_VALUE,
        shifts = 1, onlineMin = onlineMin, emptyKm = 31.0, pickupKm = 18.0, tripKm = 74.0,
        jobsDone = jobs, jobsCancel = 0, passenger = net + 600, tips = 0.0, shortfall = 0.0, bonus = 0.0,
        cash = 0.0, transfer = 0.0, unmatchedIn = 0.0, unmatchedCount = 0,
        fuelKm = 123.0, fuelLiters = 7.6, fuelBurned = 620.0, fuelFromJobs = false,
        fuel = Earnings.Fuel(82.5, 6.2), martiShare = 0.0, weeklyDays = 0, personalKm = 4.0,
    )

    private fun cover(): Cover {
        val c = Cover(ctx, {}, {})
        c.totals = totals(1840.0, 9, 380)
        c.target = 2500.0
        c.weekDays = listOf(2210.0, 1980.0, -150.0, 2650.0, 1840.0, null, null)
        return c
    }

    private val buttons = listOf(
        Cover.Btn("Müsait", Ico.Kind.WHEEL, Cover.GREEN) {},
        Cover.Btn("Harita", Ico.Kind.PIN) {},
    )

    private fun offerState(level: Verdict.Level, net: Double, perKm: Double, countdown: Float?) = Cover.State(
        caption = "Yeni teklif", big = "₺506", bigColor = when (level) {
            Verdict.Level.GOOD -> Cover.GREEN; Verdict.Level.OK -> Cover.YELLOW; else -> Cover.RED },
        lines = listOf("Alış: Çekmeköy, Saray Cd. · 3,2 km", "Varış: Ümraniye, Alemdağ Cd."),
        headNote = if (countdown != null) "Otomatik kabul: 3 sn" else "",
        verdict = when (level) { Verdict.Level.GOOD -> "Kârlı iş"; Verdict.Level.OK -> "Makul iş"; else -> "Zarar iş" },
        offerNet = net, offerMin = 38,
        cardButtons = listOf(Cover.Btn("Kabul et", Ico.Kind.CHECK, Cover.GREEN) {}, Cover.Btn("Reddet", Ico.Kind.CLOSE, Cover.GRAY) {}),
        shortcuts = buttons,
        glance = Cover.OfferGlance(
            level = level, netTl = net, fareTl = 506.0, km = 19.6, netPerKm = perKm,
            minNetPerKm = 15.0, goodNetPerKm = 22.0, pickupKm = 3.2, tripKm = 16.4,
            pickupFar = false, countdown = countdown, kmAdjusted = true,
        ),
    )

    @Test fun perdeTeklifKarli() {
        val c = cover()
        c.render(offerState(Verdict.Level.GOOD, 402.0, 25.4, 0.6f))
        ShadowLooper.idleMainLooper()
        assertPainted(draw(c.rootForTest, "perde_teklif_karli", 786, 1704))
    }

    @Test fun perdeTeklifZarar() {
        val c = cover()
        c.render(offerState(Verdict.Level.BAD, 88.0, 9.1, null).let {
            it.copy(glance = it.glance!!.copy(pickupKm = 6.8, pickupFar = true))
        })
        ShadowLooper.idleMainLooper()
        assertPainted(draw(c.rootForTest, "perde_teklif_zarar", 786, 1704))
    }

    @Test fun perdeBekleme() {
        val c = cover()
        c.render(Cover.State(caption = "Durum", big = "Müsait · teklif bekleniyor", idle = true, shortcuts = buttons))
        ShadowLooper.idleMainLooper()
        assertPainted(draw(c.rootForTest, "perde_bekleme", 786, 1704))
    }

    private val pickupState = Cover.State(
        caption = "Yolcuya gidiyorsun", headNote = "6 dk · 2,1 km", big = "Ayşe · Nakit",
        lines = listOf("Tutar: ₺245", "Alış: Çekmeköy, Saray Cd.", "Varış: Ümraniye, Alemdağ Cd."),
        note = "Rota hazır · Başla'ya basınca yolcuya haber verilecek",
        cardButtons = listOf(Cover.Btn("İşi iptal et", Ico.Kind.CLOSE, Cover.GRAY) {}),
        chat = listOf("Sen: Merhaba, 6 dakika içinde oradayım", "Yolcu: Tamam", "Yolcu: Migros'un önündeyim, mavi mont", "Sen: Geliyorum"),
        shortcuts = listOf(
            Cover.Btn("Ara", Ico.Kind.PHONE) {}, Cover.Btn("Yol tarifi", Ico.Kind.NAV) {},
            Cover.Btn("Adresteyim", Ico.Kind.KEYPAD, Cover.GREEN) {}, Cover.Btn("Harita", Ico.Kind.PIN) {},
        ),
    )

    /** Görünümün kök içindeki üst kenarı (piksel). */
    private fun topIn(v: View, root: View): Int {
        var y = 0; var c: View? = v
        while (c != null && c !== root) { y += c.top; c = c.parent as? View }
        return y
    }

    /**
     * Bugün (şerit ya da başlık satırı), yazışma alanı ve Martı düğmesi ekranın içinde, tam boyda;
     * ana kartın (para / karar) alanı da ezilmemiş.
     */
    private fun assertInside(c: Cover, wPx: Int, hPx: Int, name: String, minCardsDp: Int,
                             state: Cover.State = pickupState, weather: Boolean = false) {
        c.render(state)
        ShadowLooper.idleMainLooper()
        val bmp = draw(c.rootForTest, name, wPx, hPx)
        assertPainted(bmp)
        val root = c.rootForTest
        val d = ctx.resources.displayMetrics.density
        assertHeader(c, hPx, weather)
        val today = if (c.todayForTest.visibility == View.VISIBLE) c.todayForTest else c.todayHeadForTest
        val parts = mutableListOf("Bugün" to today, "Geri" to c.martiForTest)
        if (state.chat.isNotEmpty()) parts += "Yazışma" to c.chatForTest
        parts.forEach { (n, v) ->
            assertTrue("$n görünmüyor", v.visibility == View.VISIBLE && v.height > 0)
            val top = topIn(v, root)
            assertTrue("$n taşıyor: $top..${top + v.height} / $hPx", top >= 0 && top + v.height <= hPx)
        }
        assertTrue("Geri düğmesi 64 dp'den küçük", c.martiForTest.height >= (64 * d).toInt() - 1)
        val cards = c.cardsForTest.height / d
        assertTrue("ana kart alanı ezildi: $cards dp", cards >= minCardsDp)
    }

    /**
     * Başlık (saat + tarih, varsa hava) ekranda, bilgi sütununun içinde ve tam boyda: saat en az "sıkı" boyda (54 dp),
     * tarih ve hava tek satırda kesilmeden ("…" yok). v0.9.40'ta sağ sütun Geri düğmesiyle daralıyor, hava ve tarih
     * kesiliyor, başlık şişip kart listesini eziyordu.
     */
    private fun assertHeader(c: Cover, hPx: Int, weather: Boolean) {
        val root = c.rootForTest
        val d = ctx.resources.displayMetrics.density
        val hd = c.headerForTest
        val col = hd.parent as View
        val top = topIn(hd, root)
        assertTrue("başlık görünmüyor", hd.visibility == View.VISIBLE && hd.height > 0)
        assertTrue("başlık ekran dışında: $top..${top + hd.height} / $hPx", top >= 0 && top + hd.height <= hPx)
        assertTrue("başlık ezildi: ${hd.bottom} > ${col.height}", hd.bottom <= col.height)
        assertTrue("başlık ölçülen boyundan kısa", hd.height >= hd.measuredHeight)
        assertTrue("saat ezildi: ${c.clockForTest.height / d} dp", c.clockForTest.height >= (54 * d).toInt() - 1)
        val date = c.dateForTest
        assertTrue("tarih görünmüyor", date.visibility == View.VISIBLE && date.height > 0 && date.text.isNotBlank())
        assertTrue("tarih kesildi: ${date.text}", (date.layout?.getEllipsisCount(0) ?: 0) == 0)
        if (weather) {
            val w = c.weatherForTest
            assertTrue("hava görünmüyor", w.visibility == View.VISIBLE && w.height > 0)
            assertTrue("hava kesildi: ${w.text}", (w.layout?.getEllipsisCount(0) ?: 0) == 0)
        }
    }

    @Test fun perdeYolcuyaYazismaUzun() {
        assertInside(cover(), 786, 1704, "perde_yolcuya_yazisma", 180)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun perdeKucukTelefon() {
        assertInside(cover(), 640, 1136, "perde_kucuk_telefon", 100)
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun perdeOrtaTelefon() {
        assertInside(cover(), 720, 1280, "perde_orta_telefon", 120)
    }

    @Test @Config(qualifiers = "w852dp-h393dp-xhdpi")
    fun perdeYatay() {
        assertInside(cover(), 1704, 786, "perde_yatay", 150)
    }

    // ---- gerçek telefon: durum çubuğu (24-48 dp), gezinme çubuğu (48 dp), büyük yazı (1,3), hava verisi

    private fun realCover(fontScale: Float, top: Int, bottom: Int, weather: Boolean): Cover {
        RuntimeEnvironment.setFontScale(fontScale)
        if (weather) rainyWeather()
        val c = cover()
        applyInsets(c, top, bottom)
        return c
    }

    @Test fun perdeGercekYolcuyaBuyukYazi() {
        val c = realCover(1.3f, 48, 48, weather = true)
        assertInside(c, 786, 1704, "perde_gercek_yolcuya_yazi13", 120, weather = true)
    }

    @Test fun perdeGercekBeklemeHava() {
        val c = realCover(1f, 36, 48, weather = true)
        assertInside(c, 786, 1704, "perde_gercek_bekleme_hava", 120,
            Cover.State(caption = "Durum", big = "Müsait · teklif bekleniyor", idle = true, shortcuts = buttons), weather = true)
        // Uzun ekranda beklerken saat tam boyda kalır
        assertTrue("beklerken saat küçüldü", c.clockLevelForTest == CoverPlan.CLOCK_FULL)
    }

    @Test fun perdeGercekBeklemeBuyukYazi() {
        val c = realCover(1.3f, 48, 48, weather = true)
        assertInside(c, 786, 1704, "perde_gercek_bekleme_yazi13", 120,
            Cover.State(caption = "Durum", big = "Müsait · teklif bekleniyor", idle = true, shortcuts = buttons), weather = true)
    }

    @Test fun perdeGercekTeklifBuyukYazi() {
        val c = realCover(1.3f, 48, 48, weather = true)
        assertInside(c, 786, 1704, "perde_gercek_teklif_yazi13", 150,
            offerState(Verdict.Level.GOOD, 402.0, 25.4, 0.6f), weather = true)
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun perdeGercekKisaTelefon() {
        val c = realCover(1.3f, 24, 48, weather = true)
        assertInside(c, 720, 1280, "perde_gercek_kisa_yazi13", 60, weather = true)
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun perdeGercekKisaTeklif() {
        val c = realCover(1.3f, 24, 48, weather = true)
        assertInside(c, 720, 1280, "perde_gercek_kisa_teklif_yazi13", 60,
            offerState(Verdict.Level.OK, 260.0, 19.0, null), weather = true)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun perdeGercekKucukTelefon() {
        val c = realCover(1.3f, 24, 48, weather = false)
        assertInside(c, 640, 1136, "perde_gercek_kucuk_yazi13", 40)
    }

    @Test @Config(qualifiers = "w852dp-h393dp-xhdpi")
    fun perdeGercekYatay() {
        val c = realCover(1.3f, 24, 48, weather = true)
        assertInside(c, 1704, 786, "perde_gercek_yatay_yazi13", 60, weather = true)
    }

    @Test fun baloncuk() {
        val row = LinearLayout(ctx).apply { setPadding(16, 16, 16, 16) }
        listOf<Pair<Bubble.Mode, Float?>>(
            Bubble.Mode.IDLE to 0.62f, Bubble.Mode.IDLE to null, Bubble.Mode.GOOD to null,
            Bubble.Mode.OK to null, Bubble.Mode.BAD to null,
        ).forEach { (m, p) ->
            val b = Bubble(ctx, {})
            b.setProgress(p); b.setMode(m)
            val v = b.viewForTest
            (v.parent as? android.view.ViewGroup)?.removeView(v)
            row.addView(v, LinearLayout.LayoutParams(148, 148).apply { marginEnd = 16 })
        }
        assertPainted(draw(row, "baloncuk", 5 * 164 + 32, 180))
    }

    @Test fun isKarti() {
        val col = Kit.vbox(ctx).apply { setPadding(16, 16, 16, 16) }
        listOf(
            Bubble.Card("Yeni teklif", "₺280", "KÂRLI İŞ", Ui.SUCCESS, "7,7 km · 36 TL/km · net ₺245",
                "Yolcu 1,7 km uzakta · yolculuk 6 km", false, "Otomatik kabul: 2 sn · REDDET ile vazgeç", false, 0.6f),
            Bubble.Card("Yeni teklif", "₺245", "KÂRLI İŞ", Ui.SUCCESS, "7,6 km · 32 TL/km · net ₺210",
                "Yolcu 5,6 km uzakta · yolculuk 2 km", true, "Otomatik kabul yok: yolcu 5,6 km uzakta (sınır 4)", true, null),
        ).forEach { c ->
            val b = Bubble(ctx, {})
            b.showOffer(c)
            assertTrue(b.isExpanded)
            (b.cardForTest.parent as? android.view.ViewGroup)?.removeView(b.cardForTest)
            col.addView(b.cardForTest, LinearLayout.LayoutParams(568, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 24 })
        }
        assertPainted(draw(col, "is_karti", 600))
    }

    @Test fun aracPaneliTeklif() {
        val st = Cover.State(caption = "Yeni teklif", big = "₺245", bigColor = Cover.GREEN,
            lines = listOf("7,6 km · 32 TL/km", "Alış: Şişli · 5,6 km", "Varış: Beyoğlu"),
            headNote = "Otomatik kabul yok: yolcu 5,6 km uzakta (sınır 4)", verdict = "Kârlı iş",
            cardButtons = listOf(Cover.Btn("Kabul et", Ico.Kind.CHECK, Cover.GREEN) {}, Cover.Btn("Reddet", Ico.Kind.CLOSE, Cover.GRAY) {}),
            shortcuts = buttons)
        val i = CarPanel.fromCover(st, "₺1.234 net · 5 iş · 68,4 km · 3 sa 40 dk")
        assertTrue(i.buttons.map { it.label } == listOf("Kabul et", "Reddet"))
        assertTrue(i.caption, i.caption.contains("yolcu 5,6 km"))
        assertTrue(i.lines.any { it.title == "Bugün" && it.text.contains("68,4 km") })
        // Araç ekranının büyük görseli hatasız çiziliyor
        assertTrue(CarPanel.coverImage(ctx, i).icon != null)
    }

    @Test fun raporGrafikleri() {
        val col = Kit.vbox(ctx).apply { setPadding(32, 32, 32, 32) }
        val c1 = Kit.card(ctx, "Gün gün net"); col.addView(c1)
        c1.addView(Charts.Bars(ctx, 140f).apply {
            set(listOf(2210.0, 1980.0, -150.0, 2650.0, 1840.0, 0.0, 0.0), listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz"), 4)
        })
        val c2 = Kit.card(ctx, "Km nereye gitti"); col.addView(c2)
        c2.addView(Kit.text(ctx, "%25", Ui.Type.FIGURE_L, Ui.SUCCESS))
        c2.addView(Kit.SplitBar(ctx).apply { set(74f to Ui.SUCCESS, 18f to Ui.WARNING, 31f to Ui.FAINT, 4f to Ui.SURFACE3) })
        val c3 = Kit.card(ctx, "Hangi saat kazandırıyor"); col.addView(c3)
        val g = Array(7) { d -> Array<Double?>(24) { h -> if (h in 7..23 && (h + d) % 5 != 0) (h * 17.0 + d * 31) % 420 - 20 else null } }
        c3.addView(Charts.Heatmap(ctx).apply { set(g) })
        val c4 = Kit.card(ctx, "Eşik çubuğu"); col.addView(c4)
        listOf(9.0, 18.0, 27.0).forEach { v -> c4.addView(Charts.ScaleBar(ctx).apply { set(v, 15.0, 22.0) }) }
        assertPainted(draw(col, "rapor_grafikleri", 786))
    }
}
