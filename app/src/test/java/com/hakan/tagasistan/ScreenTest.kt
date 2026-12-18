package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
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
        // Saat ve tarih sabit: yerleşim bugünün tarih yazısının uzunluğuna göre değişmesin
        Cover.nowForTest = java.util.Calendar.getInstance().apply { set(2026, 11, 17, 20, 0, 0) }.timeInMillis
        // Yerleşim testleri ayrıntılı perdeyi ölçer; Karışım kendi testinde ([perdeKarisim]) açılır
        Prefs(ctx).coverStyle = "klasik"
    }

    @After fun tearDown() {
        Cover.nowForTest = null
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
        c.onQuickClean = {}   // acil (hızlı temizlik) düğmesi görünür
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

    private val idleState = Cover.State(caption = "Durum", big = "Müsait · teklif bekleniyor", idle = true, shortcuts = buttons)

    @Test fun perdeTeklifKarli() {
        assertInside(cover(), 786, 1704, "perde_teklif_karli", 200, offerState(Verdict.Level.GOOD, 402.0, 25.4, 0.6f))
    }

    @Test fun perdeTeklifZarar() {
        assertInside(cover(), 786, 1704, "perde_teklif_zarar", 200, offerState(Verdict.Level.BAD, 88.0, 9.1, null).let {
            it.copy(glance = it.glance!!.copy(pickupKm = 6.8, pickupFar = true))
        })
    }

    @Test fun perdeBekleme() {
        val c = cover()
        assertInside(c, 786, 1704, "perde_bekleme", 60, idleState)
        // Hava yokken tarih tek satır, saatin yanında ve düşeyde ortada
        val date = c.dateForTest; val clock = c.clockForTest
        val mid = topIn(date, c.rootForTest) + date.height / 2
        val cmid = topIn(clock, c.rootForTest) + clock.height / 2
        assertTrue("tarih saatin ortasında değil: $mid / $cmid", Math.abs(mid - cmid) <= 6)
        assertIdle(c)
    }

    /** Bekleme: durum tek satır ve en az 20 sp; haftalık çubuklar 56–110 dp; Geri'nin yanı boş değil. */
    private fun assertIdle(c: Cover) {
        val d = ctx.resources.displayMetrics.density
        val sd = ctx.resources.displayMetrics.scaledDensity
        val status = c.cardTextsForTest[8]
        assertTrue("durum yazısı görünmüyor", shown(status, c.rootForTest) && status.height > 0)
        assertTrue("durum yazısı tek satır değil", status.lineCount == 1)
        assertTrue("durum yazısı 20 sp'den küçük: ${status.textSize / sd}", status.textSize / sd >= 19.9f)
        // Net tutar tek yerde: ana kartta tutar yok
        assertTrue("beklemede ana kartta tutar var", !shown(c.cardTextsForTest[7], c.rootForTest))
        val bars = c.weekBarsForTest
        if (shown(bars, c.rootForTest)) assertTrue("haftalık çubuk boyu ${bars.height / d} dp", bars.height / d in 55f..111f)
        if (!c.headFormForTest.stacked) {
            // Tarih saatin hemen sağında başlar (arada 12 dp), Geri'ye kadar olan yer bilgi sütununundur
            val gap = (topXIn(c.dateForTest, c.rootForTest) - (topXIn(c.clockForTest, c.rootForTest) + c.clockForTest.width)) / d
            assertTrue("saat ile tarih arası $gap dp", gap in 10f..14f)
        }
    }

    private fun topXIn(v: View, root: View): Int {
        var x = 0; var c: View? = v
        while (c != null && c !== root) { x += c.left; c = c.parent as? View }
        return x
    }

    // ---- sürücünün telefonu: 384x832 dp, üstte durum çubuğu, altta 14 dp hareket çubuğu

    private fun phone(weather: Boolean = true): Cover {
        if (weather) rainyWeather()
        val c = cover()
        applyInsets(c, 37, 14)
        return c
    }

    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun perdeTelefonBekleme() {
        val c = phone()
        assertInside(c, 768, 1664, "perde_telefon_bekleme", 60, idleState, weather = true)
        assertIdle(c)
        // Yer darlığından (yükseklik) saat küçülmemeli. Tarih uzunsa (ör. "18 Aralık Cuma" + hava) saat, başlık tek
        // satırda kalsın diye bilerek sıkı boya iner ([Cover.chooseHeadForm]); test artık günün tarihine bağlı düşmez.
        assertEquals("beklerken saat yer darlığından küçüldü", c.headClockCapForTest, c.clockLevelForTest)
        assertTrue("başlık tek satır değil", !c.headFormForTest.stacked)
    }

    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun perdeTelefonTeklif() {
        val c = phone()
        assertInside(c, 768, 1664, "perde_telefon_teklif", 200, offerState(Verdict.Level.GOOD, 402.0, 25.4, 0.6f), weather = true)
        assertTrue("teklifte satır düştü", c.droppedRowsForTest == 0)
    }

    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun perdeTelefonTeklifHavasiz() {
        val c = phone(weather = false)
        assertInside(c, 768, 1664, "perde_telefon_teklif_havasiz", 200, offerState(Verdict.Level.OK, 260.0, 19.0, 0.3f))
        assertTrue("teklifte satır düştü", c.droppedRowsForTest == 0)
    }

    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun perdeTelefonYolcuya() {
        val c = phone()
        assertInside(c, 768, 1664, "perde_telefon_yolcuya", 150, weather = true)
    }

    /** Yolcunun son mesajı uzunsa iki satıra çıkar; kart yine kesilmez (gerekirse alttan satır düşer). */
    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun perdeTelefonUzunMesaj() {
        val c = phone()
        val st = pickupState.copy(chat = listOf("Sen: Merhaba, 6 dakika içinde oradayım", "Yolcu: Tamam",
            "Yolcu: Migros'un önündeyim, mavi montlu, yanımda iki büyük valiz var acele etmeyin"))
        assertInside(c, 768, 1664, "perde_telefon_uzun_mesaj", 150, st, weather = true)
    }

    /** Durum değişip geri gelince (yeni mesaj, yeni teklif) sıra ve satırlar yerinde: düşen satır geri gelir. */
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun perdeSatirDusupGeriGelir() {
        val c = realCover(1.3f, 24, 48, weather = true)
        assertInside(c, 720, 1280, "perde_satir_dustu", 60, offerState(Verdict.Level.GOOD, 402.0, 25.4, 0.6f), weather = true)
        assertTrue("dar ekranda satır düşmedi", c.droppedRowsForTest > 0)
        RuntimeEnvironment.setFontScale(1f)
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

    /** Görünüm ve köke kadar bütün ataları görünür mü (kök pencereye bağlı olmadığı için View.isShown kullanılamaz). */
    private fun shown(v: View, root: View): Boolean {
        var c: View? = v
        while (c != null) { if (c.visibility != View.VISIBLE) return false; if (c === root) return true; c = c.parent as? View }
        return false
    }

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
                             state: Cover.State = pickupState, weather: Boolean = false, cardWhole: Boolean = true) {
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
        assertQuick(c, wPx, hPx)
        val cards = c.cardsForTest.height / d
        assertTrue("ana kart alanı ezildi: $cards dp", cards >= minCardsDp)
        assertOrder(c, state.chat.isNotEmpty())
        assertCard(c, state, cardWhole)
    }

    /**
     * v0.9.52: perdedeki acil (hızlı temizlik) düğmesi sol üst köşede, Geri'nin tam karşısında; Geri ile aynı boyda,
     * hiç gizlenmez, ekranın içinde; saatle ve Geri ile çakışmaz.
     */
    private fun assertQuick(c: Cover, wPx: Int, hPx: Int) {
        val root = c.rootForTest
        val d = ctx.resources.displayMetrics.density
        val q = c.quickForTest
        val g = c.martiForTest
        if (q.visibility != View.VISIBLE) {
            // Yalnız sürücünün telefonundan (384 dp) dar ekranda, başlığı alt alta itecekse düşer
            assertTrue("acil düğmesi ${wPx / d} dp genişlikte gizlendi", wPx / d < 384f)
            assertTrue("acil düğmesi gizli ama başlık yine alt alta", !c.headFormForTest.stacked)
            return
        }
        assertTrue("acil düğmesi görünmüyor", q.width > 0 && q.height > 0)
        assertEquals("acil düğmesi Geri ile aynı boyda değil", g.height, q.height)
        assertTrue("acil düğmesi çok dar: ${q.width / d} dp", q.width >= (48 * d).toInt() - 1)
        val qx = topXIn(q, root); val gx = topXIn(g, root)
        val qy = topIn(q, root)
        assertTrue("acil düğmesi ekran dışında: x $qx..${qx + q.width} / $wPx", qx >= 0 && qx + q.width <= wPx)
        assertTrue("acil düğmesi ekran dışında: y $qy..${qy + q.height} / $hPx", qy >= 0 && qy + q.height <= hPx)
        assertTrue("acil düğmesi sol yarıda değil: $qx", qx + q.width / 2 < wPx / 2)
        assertTrue("acil düğmesi Geri'ye çok yakın: $qx+${q.width} > $gx", qx + q.width + (96 * d).toInt() <= gx)
        val cx = topXIn(c.clockForTest, root)
        assertTrue("saat acil düğmesiyle çakışıyor: ${qx + q.width} > $cx", qx + q.width <= cx)
        assertEquals("Acil (hızlı temizlik)", q.contentDescription)
    }

    /**
     * Dikey sıra: kart → Bugün → yazışma → eylem yuvası (yazışma düğmelerin hemen üstünde). Yatayda Bugün yan
     * sütunda olduğu için yalnız "yazışma kartın altında" denetlenir.
     */
    private fun assertOrder(c: Cover, chat: Boolean) {
        val root = c.rootForTest
        val d = ctx.resources.displayMetrics.density
        val cardsBottom = topIn(c.cardsForTest, root) + c.cardsForTest.height
        val dockTop = topIn(c.dockForTest, root)
        val today = c.todayForTest
        val inMain = today.visibility == View.VISIBLE && today.parent === c.cardsForTest.parent
        var floor = cardsBottom
        if (inMain) {
            val top = topIn(today, root)
            assertTrue("Bugün kartın üstünde: $top < $cardsBottom", top >= cardsBottom)
            // Bloklar arası tam 12 dp
            assertTrue("kart–Bugün arası 8 dp değil: ${(top - cardsBottom) / d}", Math.abs((top - cardsBottom) / d - 8f) <= 1f)
            floor = top + today.height
            assertTrue("Bugün yuvanın altında", floor <= dockTop)
        }
        if (chat) {
            val top = topIn(c.chatForTest, root)
            assertTrue("sıra bozuk: Bugün altı $floor > yazışma üstü $top", floor <= top)
            if (c.chatForTest.parent === c.dockForTest.parent?.parent || inMain)
                assertTrue("sıra bozuk: yazışma altı ${top + c.chatForTest.height} > yuva üstü $dockTop", top + c.chatForTest.height <= dockTop)
        }
    }

    /**
     * Ana kart düz çizgiyle kesilmiyor: kart görünümün içinde bitiyor, görünen yazıları "…" ile kısalmamış
     * (adres satırları hariç: onlar bilerek satır satır düşer). Geri sayım varsa çubuğu kartın üstünde ve görünür.
     */
    private fun assertCard(c: Cover, state: Cover.State, whole: Boolean) {
        val root = c.rootForTest
        val d = ctx.resources.displayMetrics.density
        val card = c.mainCardForTest
        val view = c.cardsForTest
        val viewTop = topIn(view, root)
        assertTrue("ana kart görünmüyor", card.visibility == View.VISIBLE && card.height > 0)
        if (whole) {
            assertTrue("ana kart kesiliyor: kart ${card.height / d} dp, alan ${view.height / d} dp", card.height <= view.height + 1)
            // v0.9.63: kart boş yeri doldurmak için şişmez; satır araları en çok 4 dp açılır
            // (ölçüsü [kartSismez] testinde)
        }
        c.cardTextsForTest.filter { shown(it, root) && it.height > 0 }.forEach { t ->
            val top = topIn(t, root)
            if (whole) assertTrue("kart yazısı görünümün dışında: ${t.text}", top >= viewTop && top + t.height <= viewTop + view.height + 1)
            val l = t.layout
            // Etiket satırı yalnız "kart bütün" denetlenen ekranlarda (320 dp + 1,3 yazıda etiket dar kalıyor)
            if (l != null && (whole || t !== c.cardTextsForTest[12])) for (i in 0 until l.lineCount)
                assertTrue("kart yazısı kesildi: ${t.text}", l.getEllipsisCount(i) == 0)
        }
        if (state.glance?.countdown != null) {
            val bar = c.countBarForTest
            val top = topIn(bar, root)
            assertTrue("geri sayım görünmüyor", shown(bar, root) && bar.height > 0 && bar.width > 0)
            assertTrue("geri sayım görünümün dışında: $top", top >= viewTop && top + bar.height <= viewTop + view.height)
            assertTrue("geri sayım kartın üstünde değil: ${(top - topIn(card, root)) / d} dp", top - topIn(card, root) <= (64 * d).toInt())
        } else assertTrue("geri sayım yokken çubuk görünüyor", !shown(c.countBarForTest, root))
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
        val c = cover()
        assertInside(c, 640, 1136, "perde_kucuk_telefon", 100)
        // 320 dp genişlikte başlık alt alta düzene düşmez: saat küçülür, tarih kısalır, tek satır kalır
        assertTrue("başlık alt alta", !c.headFormForTest.stacked)
        assertTrue("tarih kısalmadı", c.headFormForTest.dateShort)
    }

    /** Yatay çevirip geri gelince sıra bozulmaz: Bugün yine yazışmanın üstünde, yazışma düğmelerin hemen üstünde. */
    @Test fun perdeDonupGeriGelinceSiraAyni() {
        val c = cover()
        assertInside(c, 786, 1704, "perde_donmeden_once", 150)
        draw(c.rootForTest, "perde_dondu_yatay", 1704, 786)
        draw(c.rootForTest, "perde_dondu_yatay", 1704, 786)
        assertTrue("yatayda Bugün yan sütuna geçmedi", c.todayForTest.parent !== c.chatForTest.parent)
        draw(c.rootForTest, "perde_dondu_geri", 786, 1704)
        assertInside(c, 786, 1704, "perde_dondu_geri", 150)
        assertTrue("Bugün bilgi sütununa dönmedi", c.todayForTest.parent === c.chatForTest.parent)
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
        assertInside(c, 786, 1704, "perde_gercek_bekleme_hava", 60,
            Cover.State(caption = "Durum", big = "Müsait · teklif bekleniyor", idle = true, shortcuts = buttons), weather = true)
        // Uzun ekranda beklerken saat tam boyda kalır
        // Yer darlığından (yükseklik) saat küçülmemeli. Tarih uzunsa (ör. "18 Aralık Cuma" + hava) saat, başlık tek
        // satırda kalsın diye bilerek sıkı boya iner ([Cover.chooseHeadForm]); test artık günün tarihine bağlı düşmez.
        assertEquals("beklerken saat yer darlığından küçüldü", c.headClockCapForTest, c.clockLevelForTest)
    }

    @Test fun perdeGercekBeklemeBuyukYazi() {
        val c = realCover(1.3f, 48, 48, weather = true)
        assertInside(c, 786, 1704, "perde_gercek_bekleme_yazi13", 60,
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
        // En uç durum (320x568, yazı 1,3, gezinme çubuğu 48 dp): kart ad + tutara iner ama yine kesilmez
        assertInside(c, 640, 1136, "perde_gercek_kucuk_yazi13", 40)
        assertTrue("dar ekranda satır düşmedi", c.droppedRowsForTest > 0)
    }

    @Test @Config(qualifiers = "w852dp-h393dp-xhdpi")
    fun perdeGercekYatay() {
        val c = realCover(1.3f, 24, 48, weather = true)
        assertInside(c, 1704, 786, "perde_gercek_yatay_yazi13", 60, weather = true)
    }

    @Test fun baloncuk() {
        val row = LinearLayout(ctx).apply { setPadding(16, 16, 16, 16) }
        // v0.9.85: 80 dp gövde + ışık payı; net ve brüt, hedef dolunca yeşil, iş sürerken soluk, uzun tutar sığar
        val side = ((BubbleFace.SIZE_DP + 2 * BubbleFace.GLOW_PAD_DP) * ctx.resources.displayMetrics.density).toInt()
        listOf<Triple<Bubble.Mode, Float?, Pair<Double, Double>?>>(
            Triple(Bubble.Mode.IDLE, 0.41f, 1020.0 to 1385.0), Triple(Bubble.Mode.IDLE, 1f, 2600.0 to 3310.0),
            Triple(Bubble.Mode.BUSY, 0.41f, 1020.0 to 1385.0), Triple(Bubble.Mode.IDLE, 0.9f, 12345.0 to 18760.0),
            Triple(Bubble.Mode.IDLE, null, null), Triple(Bubble.Mode.GOOD, null, null),
            Triple(Bubble.Mode.OK, null, null), Triple(Bubble.Mode.BAD, null, null),
        ).forEach { (m, p, day) ->
            val b = Bubble(ctx, {})
            if (day != null) b.setDay(day.first, day.second, p) else b.setProgress(p)
            b.setMode(m)
            val v = b.viewForTest
            assertEquals("baloncuk penceresi", side, v.layoutParams.width)
            if (day != null) assertTrue("rakamlar ekran okuyucuda yok", v.contentDescription.toString().contains("net ${BubbleFace.figure(day.first)}, brüt ${BubbleFace.figure(day.second)}"))
            assertTrue("pencerede değilken nefes çalışıyor", !b.breathingForTest)
            (v.parent as? android.view.ViewGroup)?.removeView(v)
            row.addView(v, LinearLayout.LayoutParams(side, side).apply { marginEnd = 16 })
        }
        val bmp = draw(row, "baloncuk", 8 * (side + 16) + 32, side + 32)
        assertPainted(bmp)
        // ışık gövdenin dışına taşar: ilk baloncukta halkanın sağ ucunun dışında (gövde kenarının 3 dp ötesi) boya var
        val d = ctx.resources.displayMetrics.density
        val cy = 16 + side / 2; val x = 16 + side - (3 * d).toInt()
        assertTrue("halkanın ışığı çizilmedi", android.graphics.Color.alpha(bmp.getPixel(x, cy)) > 0 && bmp.getPixel(x, cy) != bmp.getPixel(2, 2))
    }

    /** v0.9.85: dock düğmeleri adımın halini söyler (Ara → Aranıyor… → Arandı; takılınca Yeniden dene) ve aynı adım durumunu kullanır. */
    @Test fun perdeDugmeDurumlari() {
        Prefs(ctx).coverStyle = "karisim"
        CoverNotices.clear()
        try {
            var routed = 0; var arrived = 0; var retried = 0
            val c = cover()
            val base = Cover.State(caption = "Yolcuya gidiyorsun", headNote = "2,1 km", big = "T. A. · Nakit", eta = 6, etaUnit = "dk · yolcuya",
                lines = listOf("Tutar: ₺348"), liveRetry = Cover.Btn("Yeniden dene", Ico.Kind.RETRY, Cover.YELLOW) { retried++ },
                shortcuts = listOf(
                    Cover.Btn("Yol tarifi", Ico.Kind.NAV, step = CoverLive.Step.MAP) { routed++ },
                    Cover.Btn("Adresteyim", Ico.Kind.KEYPAD, Cover.GREEN, step = CoverLive.Step.ARRIVE) { arrived++ },
                    Cover.Btn("Ara", Ico.Kind.PHONE, tucked = true, step = CoverLive.Step.CALL) {}))
            val t0 = System.currentTimeMillis()
            fun live(i: CoverLive.Input, at: Long) = CoverLive.of(i, at)
            fun btn(desc: String) = CoverGlass.stateOf(find(c.mixForTest) { it.contentDescription?.toString()?.startsWith(desc) == true })!!
            c.render(base.copy(live = live(CoverLive.Input(), t0)))
            draw(c.rootForTest, "perde_dugme_hazir", 786, 1704)
            assertEquals(CoverLive.BtnState.IDLE, btn("Yol tarifi").state); assertEquals("Tarif", btn("Yol tarifi").text)
            // harita açılıyor: yuvarlak düğmede dönen yay ve "Açılıyor…"
            c.render(base.copy(live = live(CoverLive.Input(running = CoverLive.Step.MAP, runningSince = t0), t0 + 500)))
            assertPainted(draw(c.rootForTest, "perde_dugme_suruyor", 786, 1704))
            assertEquals(CoverLive.BtnState.BUSY, btn("Yol tarifi").state); assertEquals("Açılıyor…", btn("Yol tarifi").text)
            assertEquals("öbür düğme etkilenmedi", CoverLive.BtnState.IDLE, btn("Adresteyim").state)
            // takıldı: kehribar, hareketsiz, dokununca durum satırındaki "Yeniden dene" ile aynı iş
            c.render(base.copy(live = live(CoverLive.Input(running = CoverLive.Step.MAP, runningSince = t0), t0 + 9_000)))
            assertPainted(draw(c.rootForTest, "perde_dugme_takildi", 786, 1704))
            assertEquals(CoverLive.BtnState.STUCK, btn("Yol tarifi").state); assertEquals("Yeniden dene", btn("Yol tarifi").text)
            assertTrue("takılınca hareket durmadı", !btn("Yol tarifi").fx.moving)
            // ana düğme: Adresteyim bildiriliyor (soldan dolgu), sonra "Bildirildi"
            c.render(base.copy(live = live(CoverLive.Input(running = CoverLive.Step.ARRIVE, runningSince = t0, done = setOf(CoverLive.Step.MAP)), t0 + 4_000)))
            assertPainted(draw(c.rootForTest, "perde_dugme_bildiriliyor", 786, 1704))
            assertEquals("Bildiriliyor…", btn("Adresteyim").text)
            assertEquals("ana düğme 64 dp kalmalı", (64 * ctx.resources.displayMetrics.density).toInt(), btn("Adresteyim").root.height)
            c.render(base.copy(live = live(CoverLive.Input(done = setOf(CoverLive.Step.MAP, CoverLive.Step.ARRIVE), closed = true), t0 + 4_500)))
            assertPainted(draw(c.rootForTest, "perde_dugme_bildirildi", 786, 1704))
            assertEquals(CoverLive.BtnState.DONE, btn("Adresteyim").state); assertEquals("Bildirildi", btn("Adresteyim").text)
            // başarı kendiliğinden söner: perde yeniden çizilmese de düğme eski yazısına döner
            ShadowLooper.idleMainLooper(CoverLive.DONE_MS + 100, java.util.concurrent.TimeUnit.MILLISECONDS)
            assertEquals(CoverLive.BtnState.IDLE, btn("Adresteyim").state); assertEquals("Adresteyim", btn("Adresteyim").text)
        } finally { Prefs(ctx).coverStyle = "klasik" }
    }

    /** v0.9.52 gizlilik görünümü: kilit ekranı gibi; bekleme, teklif ve iş sürerken çizilir, düğmeler aynı eylemi çağırır. */
    @Test fun perdeGizlilik() {
        Prefs(ctx).coverStyle = "gizli"
        try {
            var accepted = false
            val c = cover()
            c.render(idleState.copy(big = "Müsait", shortcuts = listOf(
                Cover.Btn("Mola ver", Ico.Kind.CUP, Cover.YELLOW) {}, Cover.Btn("Harita", Ico.Kind.PIN) {})))
            assertPainted(draw(c.rootForTest, "perde_gizli_bekleme", 786, 1704))
            assertTrue("gizlilik katmanı görünmüyor", c.privacyForTest.visibility == View.VISIBLE)
            val st = offerState(Verdict.Level.GOOD, 231.0, 16.3, 0.7f).let {
                it.copy(cardButtons = listOf(Cover.Btn("Kabul et", Ico.Kind.CHECK, Cover.GREEN) { accepted = true }, it.cardButtons[1]))
            }
            c.render(st)
            assertPainted(draw(c.rootForTest, "perde_gizli_teklif", 786, 1704))
            c.render(pickupState)
            assertPainted(draw(c.rootForTest, "perde_gizli_yolda", 786, 1704))
            // İptal sebebi seçimi klasik perdede açılır
            c.render(pickupState.copy(cancelPicking = true))
            assertTrue("iptal seçimi gizlilikte kaldı", c.privacyForTest.visibility != View.VISIBLE)
            assertEquals("zorunlu ekran ayarı değiştirdi", "gizli", Prefs(ctx).coverStyle)
            assertTrue(!accepted)
        } finally { Prefs(ctx).coverStyle = "klasik" }
    }

    /**
     * Normal perde (Karışım), v0.9.67: Gizlilik görünümünün cam tasarımıyla; bekleme, teklif, yolcuya, yolcu araçta.
     * İş kartında aşama çizgisi, kalan süre, iki bacağın km'si; telefonun bildirimleri kart olarak; iptal sebebi
     * seçimi ayrıntılı perdede.
     */
    @Test fun perdeKarisim() {
        Prefs(ctx).coverStyle = "karisim"
        CoverNotices.clear()
        try {
            var accepted = false; var rejected = false
            val c = cover()
            c.render(idleState.copy(big = "Müsait", lines = listOf("Teklif bekleniyor"), shortcuts = listOf(
                Cover.Btn("Mola ver", Ico.Kind.CUP, Cover.YELLOW) {}, Cover.Btn("Harita", Ico.Kind.PIN) {})))
            assertPainted(draw(c.rootForTest, "perde_karisim_bekleme", 786, 1704))
            assertTrue("karışım katmanı görünmüyor", c.mixForTest.visibility == View.VISIBLE)
            assertTrue("Gizle düğmesi yok", find(c.mixForTest) { it.contentDescription == "Perdeyi gizle" } != null)
            // v0.9.85: beklerken çift halka saatin yanında, 138 dp; altında hedefe kalan ve dört rakamlık şerit
            val dn = ctx.resources.displayMetrics.density
            fun ring() = find(c.mixForTest) { it is CoverGlass.DualRing }!! as CoverGlass.DualRing
            assertEquals("beklerken halka", (CoverMix.RING_WAIT * dn).toInt(), ring().width)
            assertTrue("halka ilerlemesi", ring().p > 0.7f && ring().p < 0.8f)
            assertTrue("halkada net yok", ring().contentDescription.toString().startsWith("Bugün net ₺1.820"))
            assertTrue("hedefe kalan yok", find(c.mixForTest) { it.contentDescription?.startsWith("hedefe ₺680") == true }?.let { it.height > 0 } == true)
            assertTrue("rakam şeridi yok", find(c.mixForTest) { it.contentDescription?.startsWith("9 iş, brüt ₺2.440, net ₺1.820") == true }?.let { it.height > 0 } == true)
            assertTrue("eski kutular duruyor", all(c.mixForTest) { (it as? android.widget.TextView)?.text?.toString() in listOf("Günlük hedef", "Saatlik net", "Çevrim içi") }.isEmpty())
            // hedef dolunca halka yeşil
            c.totals = totals(2600.0, 11, 420)
            c.render(idleState.copy(big = "Müsait", lines = listOf("Teklif bekleniyor "), shortcuts = listOf(
                Cover.Btn("Mola ver", Ico.Kind.CUP, Cover.YELLOW) {}, Cover.Btn("Harita", Ico.Kind.PIN) {})))
            assertEquals("hedef dolunca halka yeşil", Ui.SUCCESS, ring().color)
            assertPainted(draw(c.rootForTest, "perde_karisim_hedef_tamam", 786, 1704))
            c.totals = totals(1840.0, 9, 380)
            // Perde açıkken gelen bildirim kart olarak görünür; dokununca kalkar
            CoverNotices.post("com.whatsapp", "Ayşe", "Akşam kaçta gelirsin?", System.currentTimeMillis())
            CoverNotices.post("com.enparabank.retail", "Para girişi", "Hesabınıza 400,00 TL geldi", System.currentTimeMillis())
            c.render(idleState.copy(big = "Meşgul", lines = listOf("Teklif gelmez"), pay = "Son iş: Nakit alındı · ₺348", shortcuts = listOf(
                Cover.Btn("Müsait ol", Ico.Kind.WHEEL, Cover.GREEN) {}, Cover.Btn("Harita", Ico.Kind.PIN) {})))
            assertPainted(draw(c.rootForTest, "perde_karisim_bildirim", 786, 1704))
            val nt = find(c.mixForTest) { it.contentDescription?.startsWith("Bildirim: Whatsapp") == true }
            assertTrue("bildirim kartı yok", nt != null && nt.height > 0)
            nt!!.performClick()
            assertEquals(1, CoverNotices.fresh(System.currentTimeMillis()).size)
            // v0.9.85: aynı uygulamadan gelenler tek satır; düğme ailesi ölçüleri (Acil / Geri 42 dp görsel, 56 dp dokunma)
            val t0 = System.currentTimeMillis() - 60_000
            CoverNotices.post("com.example.kargo", "Kargo", "Yola çıktı", t0)
            repeat(3) { CoverNotices.post("org.telegram.messenger", "Kişi $it", "m", t0 + 5_000 + it * 5_000) }
            repeat(4) { CoverNotices.post("com.whatsapp", "Kişi $it", "m", t0 + 20_000 + it * 5_000) }
            c.render(idleState.copy(big = "Müsait", shortcuts = listOf(Cover.Btn("Mola ver", Ico.Kind.CUP, Cover.YELLOW) {})))
            ShadowLooper.idleMainLooper()
            assertPainted(draw(c.rootForTest, "perde_karisim_grup", 786, 1704))
            fun rows() = all(c.mixForTest) { it.contentDescription?.startsWith("Bildirim: ") == true && it.height > 0 }
            assertEquals("beklerken ödeme + en çok 2 uygulama", 3, rows().size)
            assertTrue("sayı yok", rows().any { it.contentDescription.toString().contains("Whatsapp · 4") })
            val dd = ctx.resources.displayMetrics.density
            listOf("Acil (hızlı temizlik)", "Geri").forEach { d ->
                val b = find(c.mixForTest) { it.contentDescription == d }!!
                assertEquals("$d dokunma alanı", (56 * dd).toInt(), b.width); assertEquals((56 * dd).toInt(), b.height)
                assertEquals("$d görseli", (42 * dd).toInt(), (b as android.view.ViewGroup).getChildAt(0).width)
            }
            val gizle = find(c.mixForTest) { it.contentDescription == "Perdeyi gizle" }!!
            assertEquals("kısayol görseli", (52 * dd).toInt(), (gizle as android.view.ViewGroup).getChildAt(0).width)
            assertTrue("kısayol sütunu 56 dp'den dar", gizle.width >= (56 * dd).toInt())
            assertEquals("ana düğme", (64 * dd).toInt(), find(c.mixForTest) { it.contentDescription == "Mola ver" }!!.height)
            // Yolcu araçtayken uygulama satırı yok, yalnız sayaç (ödeme satırı kalır)
            c.render(rideWithCalls)
            ShadowLooper.idleMainLooper()
            assertPainted(draw(c.rootForTest, "perde_karisim_sessizde", 786, 1704))
            assertEquals(1, rows().size)
            assertTrue("sessizde satırı yok", find(c.mixForTest) { it.contentDescription == "Bildirimler sessizde · 8 bekliyor" } != null)
            CoverNotices.clear()
            CoverNotices.clear()

            val st = offerState(Verdict.Level.GOOD, 231.0, 16.3, 0.7f).let {
                it.copy(cardButtons = listOf(Cover.Btn("Kabul et", Ico.Kind.CHECK, Cover.GREEN) { accepted = true },
                    Cover.Btn("Reddet", Ico.Kind.CLOSE, Cover.GRAY) { rejected = true }))
            }
            c.render(st)
            assertPainted(draw(c.rootForTest, "perde_karisim_teklif", 786, 1704))
            val kabul = find(c.mixForTest) { it.contentDescription == "Kabul et" }
            val red = find(c.mixForTest) { it.contentDescription == "Reddet" }
            assertTrue("Kabul et / Reddet yan yana değil", kabul != null && red != null && kabul.width > red.width && red.width > 0)

            val now = System.currentTimeMillis()
            c.render(pickupState.copy(eta = 6, etaUnit = "dk · yolcuya", headNote = "2,1 km · alış 18:07", progress = 0.4f,
                stats = listOf("18:07" to "alış saati", "₺212" to "net", "₺24" to "net / km", "6,4 km" to "yolculuk"),
                legs = CoverPlan.Legs(false, 2.1, 0.8, 6.4, 0.0)))
            assertPainted(draw(c.rootForTest, "perde_karisim_yolcuya", 786, 1704))
            assertTrue("aşama çizgisi yok", find(c.mixForTest) { it.contentDescription == "Aşama: Yolcuya (2/4)" }?.let { it.height > 0 } == true)
            assertTrue("kalan süre yok", find(c.mixForTest) { it.contentDescription == "6 dk · yolcuya" }?.let { it.height > 0 } == true)
            assertEquals("iş sürerken halka", (CoverMix.RING_JOB * dn).toInt(), ring().width)
            assertTrue("iş sürerken iş / brüt / hedefe yok", find(c.mixForTest) { it.contentDescription == "9 iş, brüt ₺2.440, hedefe ₺680" }?.let { it.height > 0 } == true)
            assertTrue("adresler kayboldu", all(c.mixForTest) { (it as? android.widget.TextView)?.text?.toString()?.contains("Saray Cd.") == true }.any { it.height > 0 })
            // canlı durum satırı: iş kartının üstünde, etkin adım nabızlı; takılınca kehribar ve "Yeniden dene"
            var retried = 0
            val retry = Cover.Btn("Yeniden dene", Ico.Kind.RETRY, Cover.YELLOW) { retried++ }
            val ride0 = pickupState.copy(eta = 6, etaUnit = "dk · yolcuya", headNote = "2,1 km · alış 18:07", progress = 0.4f,
                stats = listOf("18:07" to "alış saati", "₺212" to "net", "₺24" to "net / km", "6,4 km" to "yolculuk"),
                legs = CoverPlan.Legs(false, 2.1, 0.8, 6.4, 0.0), liveRetry = retry)
            fun live(i: CoverLive.Input, at: Long = 50_000L) = CoverLive.of(i, at)
            c.render(ride0.copy(live = live(CoverLive.Input(running = CoverLive.Step.CALL, runningSince = 49_000L, done = setOf(CoverLive.Step.MSG)))))
            assertPainted(draw(c.rootForTest, "perde_karisim_durum", 786, 1704))
            val row = find(c.mixForTest) { it.contentDescription == "Asistan: Yolcu aranıyor… · 2 / 4" }
            assertTrue("durum satırı yok", row != null && row.height > 0)
            val card = find(c.mixForTest) { it.contentDescription == "Aşama: Yolcuya (2/4)" }!!
            assertTrue("durum satırı iş kartının üstünde değil", topIn(row!!, c.mixForTest) < topIn(card, c.mixForTest))
            assertTrue("Yeniden dene takılmadan göründü", find(c.mixForTest) { it.contentDescription == "Yeniden dene" }?.let { shown(it, c.mixForTest) } != true)
            c.render(ride0.copy(live = live(CoverLive.Input(running = CoverLive.Step.CALL, runningSince = 40_000L, done = setOf(CoverLive.Step.MSG)))))
            assertPainted(draw(c.rootForTest, "perde_karisim_takildi", 786, 1704))
            val again = find(c.mixForTest) { it.contentDescription == "Yeniden dene" }!!
            assertTrue("Yeniden dene takılınca görünmedi", shown(again, c.mixForTest))
            assertTrue("Yeniden dene 64 dp değil", again.height >= (64 * dn).toInt() && again.width >= (132 * dn).toInt())
            assertTrue("takılınca nabız durmadı", !c.mixLiveStepsForTest.pulsing)
            // yutulan basış ("Zaten sırada") satırda yazıyla görünür
            c.render(ride0.copy(live = live(CoverLive.Input(running = CoverLive.Step.MAP, runningSince = 49_000L,
                flash = "Zaten sırada · Harita", flashUntil = 60_000L))))
            draw(c.rootForTest, "perde_karisim_zaten", 786, 1704)
            assertTrue("yutulan basış görünmüyor", all(c.mixForTest) { (it as? android.widget.TextView)?.text?.toString() == "Zaten sırada · Harita" }.any { shown(it, c.mixForTest) })

            CoverNotices.post("com.whatsapp", "Ayşe", "Akşam kaçta gelirsin?", now)
            c.render(Cover.State(caption = "Yolcu araçta", headNote = "6,9 km · varış 19:41", big = "T. A. · Nakit",
                eta = 16, progress = 0.36f,
                stats = listOf("19:41" to "varış saati", "9 dk" to "yolda", "₺212" to "net", "₺24" to "net / km"),
                legs = CoverPlan.Legs(true, 2.1, 2.3, 6.4, 2.2),
                lines = listOf("Varış: Kadıköy, Moda Cd.", "Tutar: ₺348"), pay = "Ödeme bekleniyor · ₺348", payColor = Cover.YELLOW,
                chat = listOf("Yolcu: Sahil yolundan gidelim lütfen"), note = "Rota sende",
                cardButtons = listOf(Cover.Btn("Nakit ödendi", Ico.Kind.CASH, Cover.GREEN) {}),
                shortcuts = listOf(Cover.Btn("Yol tarifi", Ico.Kind.NAV) {}, Cover.Btn("Bitir", Ico.Kind.CHECK, Cover.GREEN) {},
                    Cover.Btn("Ara", Ico.Kind.PHONE) {}, Cover.Btn("Harita", Ico.Kind.PIN) {})))
            assertPainted(draw(c.rootForTest, "perde_karisim_aracta", 786, 1704))
            assertTrue("aşama çizgisi yok", find(c.mixForTest) { it.contentDescription == "Aşama: Araçta (3/4)" } != null)
            // yolcu araçtayken halka küçük ve nötr ama görünür; durum tek satıra iner
            assertEquals("yolcu araçtayken halka", (CoverMix.RING_CAR * dn).toInt(), ring().width)
            assertTrue("yolcu varken halka görünmüyor", shown(ring(), c.mixForTest) && ring().height > 0)
            assertEquals("yolcu varken halka renkli", Ui.FG, ring().color)
            assertEquals(0.6f, ring().arcAlpha, 0.001f)
            c.render(rideWithCalls.copy(live = live(CoverLive.Input(done = setOf(CoverLive.Step.MAP, CoverLive.Step.MSG), closed = true))))
            assertPainted(draw(c.rootForTest, "perde_karisim_aracta_hazir", 786, 1704))
            assertTrue("hazırlık tamam satırı yok", find(c.mixForTest) { it.contentDescription == "Asistan: Hazırlık tamam · asistan beklemede" }?.let { it.height > 0 } == true)
            c.render(Cover.State(caption = "Yolcu araçta", headNote = "6,9 km · varış 19:41", big = "T. A. · Nakit",
                eta = 16, progress = 0.36f,
                stats = listOf("19:41" to "varış saati", "9 dk" to "yolda", "₺212" to "net", "₺24" to "net / km"),
                legs = CoverPlan.Legs(true, 2.1, 2.3, 6.4, 2.2),
                lines = listOf("Varış: Kadıköy, Moda Cd.", "Tutar: ₺348"), pay = "Ödeme bekleniyor · ₺348", payColor = Cover.YELLOW,
                chat = listOf("Yolcu: Sahil yolundan gidelim lütfen"), note = "Rota sende",
                cardButtons = listOf(Cover.Btn("Nakit ödendi", Ico.Kind.CASH, Cover.GREEN) {}),
                shortcuts = listOf(Cover.Btn("Yol tarifi", Ico.Kind.NAV) {}, Cover.Btn("Bitir", Ico.Kind.CHECK, Cover.GREEN) {},
                    Cover.Btn("Ara", Ico.Kind.PHONE) {}, Cover.Btn("Harita", Ico.Kind.PIN) {})))
            val bitir = find(c.mixForTest) { it.contentDescription == "Bitir" }
            assertTrue("Bitir asıl düğme değil", bitir != null && bitir.width > 600)
            // Küçük ekranda da çizilir (orta bölüm kayar, düğmeler yerinde kalır)
            assertPainted(draw(c.rootForTest, "perde_karisim_kucuk", 720, 1280))
            val bitir2 = find(c.mixForTest) { it.contentDescription == "Bitir" }!!
            assertTrue("küçük ekranda asıl düğme ezildi", bitir2.height >= (64 * ctx.resources.displayMetrics.density).toInt() - 1)
            CoverNotices.clear()
            // Arama ekranı: aşama yok, ad büyük
            c.render(Cover.State(caption = "Yolcu aranıyor · 1. deneme", big = "T. A.", lines = listOf("Hoparlör açık"),
                note = "Sesli mesaj ya da anons duyarsan: Ulaşılamadı",
                cardButtons = listOf(Cover.Btn("Ulaşılamadı · tekrar dene", Ico.Kind.PHONE, Cover.YELLOW) {}),
                shortcuts = listOf(Cover.Btn("Hoparlör", Ico.Kind.SPEAKER) {}, Cover.Btn("Kapat", Ico.Kind.CLOSE, Cover.RED) {})))
            assertPainted(draw(c.rootForTest, "perde_karisim_arama", 786, 1704))
            c.render(pickupState.copy(cancelPicking = true))
            assertTrue("iptal seçimi eski perdeye düştü", c.mixForTest.visibility == View.VISIBLE)   // v0.9.73
            assertTrue(!accepted && !rejected)
        } finally { Prefs(ctx).coverStyle = "klasik"; CoverNotices.clear() }
    }

    private val rideWithCalls = Cover.State(caption = "Yolcu araçta", headNote = "Varış 50 dk · 16,3 km", big = "T. A. · Nakit",
        lines = listOf("Varış: Pendik, Marmara Caddesi no 40"), pay = "Ödeme bekleniyor · ₺797", payColor = Cover.YELLOW,
        extra = "18:25 · WhatsApp · Gül · reddedildi\n18:11 · Oğuz Abi · reddedildi, SMS gitti\n17:06 · Bilinmeyen numara (*** 96) · reddedildi",
        chat = listOf("Sen: Merhaba, yoldayım. Yaklaşık 14 dk sonra oradayım", "Sen: Merhaba, sizi almama yaklaşık 350 metre kaldı",
            "Yolcu: (yazısız bir şey gönderdi: sesli mesaj ya da konum olabilir, Martı'da bak)"),
        stats = listOf("19:16" to "varış saati", "12 dk" to "yolda", "₺402" to "net", "₺25" to "net / km"),
        eta = 50, progress = 0.2f,
        cardButtons = listOf(Cover.Btn("Nakit ödendi", Ico.Kind.CASH, Cover.GREEN) {}),
        shortcuts = listOf(Cover.Btn("Yol tarifi", Ico.Kind.NAV) {}, Cover.Btn("Bitir", Ico.Kind.CHECK, Cover.GREEN) {},
            Cover.Btn("Ara", Ico.Kind.PHONE) {}, Cover.Btn("Harita", Ico.Kind.PIN) {}))

    /** v0.9.63: yazışma ve arama yokken iş kartı boş yeri doldurmak için şişmez; içeriği kadar kalır. */
    @Test fun kartSismez() {
        val c = cover()
        val st = rideWithCalls.copy(extra = "", chat = emptyList(), lines = listOf("Tutar: ₺348", "Varış: Pendik, Marmara Caddesi no 40"),
            stats = listOf("19:41" to "varış saati", "9 dk" to "yolda", "₺212" to "net", "₺24" to "net / km"), eta = 16, progress = 0.36f,
            headNote = "6,9 km · varış 19:41")
        c.render(st)
        ShadowLooper.idleMainLooper()
        applyInsets(c, 24, 24)
        assertPainted(draw(c.rootForTest, "perde_kart_sismez", 822, 1782))
        val d = ctx.resources.displayMetrics.density
        val h = c.mainCardForTest.height / d
        assertTrue("iş kartı şişmiş: $h dp", h in 120f..245f)
        // v0.9.66: iş sürerken Bugün şeridi yok, net saatin yanında; kalan süre kartın en büyük yazısı
        assertTrue("Bugün şeridi iş sürerken görünüyor", c.todayForTest.visibility != View.VISIBLE)
        assertTrue("günün neti başlıkta yok", c.todayHeadForTest.visibility == View.VISIBLE)
        val eta = find(c.mainCardForTest) { it.contentDescription == "16 dk kaldı" }
        assertTrue("kalan süre görünmüyor", eta != null && eta.height > 0 && eta.width > 0)
        assertTrue("kart alanında yer yok", c.cardsForTest.height > c.mainCardForTest.height)
    }

    /** v0.9.73: "Diğer" eski perdeyi açmaz, kalan düğmeleri aynı tasarımda gösterir; iptal sebebi de normal perdede. */
    @Test fun digerEskiPerdeyiAcmaz() {
        Prefs(ctx).coverStyle = "karisim"
        try {
            var iptal = false; var sebep = false
            val c = cover()
            val ride = rideWithCalls.copy(shortcuts = rideWithCalls.shortcuts + Cover.Btn("İşi iptal et", Ico.Kind.CLOSE, Cover.RED) { iptal = true })
            c.render(ride)
            draw(c.rootForTest, "perde_karisim_diger_once", 786, 1704)
            val more = find(c.mixForTest) { it.contentDescription == "Diğer işlemler" }
            assertTrue("Diğer düğmesi yok", more != null)
            more!!.performClick()
            ShadowLooper.idleMainLooper()
            assertPainted(draw(c.rootForTest, "perde_karisim_diger", 786, 1704))
            assertTrue("normal perde kapandı (eski perde açıldı)", c.mixForTest.visibility == View.VISIBLE)
            val b = find(c.mixForTest) { it.contentDescription == "İşi iptal et" }
            assertTrue("İptal düğmesi Diğer'de yok", b != null)
            Thread.sleep(2600)   // basış korumaları gerçek saate bakar (perde yeni açıldı, düğmeler yeni değişti)
            b!!.performClick()
            ShadowLooper.idleMainLooper()
            assertTrue("iptal çalışmadı", iptal)
            // İptal sebebi seçimi de normal perdede
            c.render(Cover.State(caption = "İşi iptal et", big = "Neden?", lines = listOf("Sebebi seç, Martı'da iptal edilir"), headNote = "25 sn",
                cardButtons = listOf("Yolcu gelmedi", "Yolcu iptal istedi", "Adres yanlış", "Araç arızası", "Trafik", "Diğer").map {
                    Cover.Btn(it, null, Cover.GRAY) { sebep = true } } + Cover.Btn("İptal etmek istemiyorum", Ico.Kind.CHECK, Cover.GREEN) {},
                cancelPicking = true))
            ShadowLooper.idleMainLooper()
            assertPainted(draw(c.rootForTest, "perde_karisim_iptal", 786, 1704))
            assertTrue("iptal sebebi eski perdede", c.mixForTest.visibility == View.VISIBLE)
            val r = find(c.mixForTest) { it.contentDescription == "Yolcu gelmedi" }
            assertTrue("sebep düğmesi yok", r != null && r.height > 0)
            Thread.sleep(2600)
            r!!.performClick()
            ShadowLooper.idleMainLooper()
            assertTrue("sebep seçilemedi", sebep)
        } finally { Prefs(ctx).coverStyle = "klasik" }
    }

    /** v0.9.69: "Ayrıntılı"da kalan görünüm bir kez Karışım'a alınır; sürücü sonra yeniden seçerse dokunulmaz. */
    @Test fun gorunumBirKezKarisimaAlinir() {
        val p = Prefs(ctx)
        try {
            p.coverStyle = "gizli"; p.coverStylePrev = "klasik"
            assertTrue(p.migrateCoverStyle())
            assertEquals("gizli", p.coverStyle); assertEquals("karisim", p.coverStylePrev)
            // v0.9.72: yalnız iki mod var; "Ayrıntılı" bir daha seçili kalamaz
            p.coverStyle = "klasik"
            assertTrue(p.migrateCoverStyle())
            assertEquals("karisim", p.coverStyle)
            assertTrue("değişiklik yokken true döndü", !p.migrateCoverStyle())
        } finally { p.coverStyle = "klasik"; p.coverStylePrev = "" }
    }

    /**
     * v0.9.85: mod YALNIZ perdedeki Gizle / Göster düğmesiyle değişir ve kalıcıdır. Eski perdede kilit kutucuğu yok;
     * gizli perdede "Diğer" (dokunma ve uzun basış) modu değiştirmez, kalan düğmeleri aynı görünümde açar; durum türü
     * değişince ve zorunlu ekrandan (iptal sebebi) dönünce seçili mod korunur.
     */
    @Test fun modYalnizPerdedekiDugmeyleDegisir() {
        val p = Prefs(ctx)
        try {
            val c = cover()
            c.render(rideWithCalls)
            assertTrue("eski perdede kilit kutucuğu duruyor", find(c.dockForTest) { it.contentDescription == "Perdeyi gizle" } == null)
            p.coverStyle = "karisim"
            var iptal = false
            val ride = pickupState.copy(shortcuts = pickupState.shortcuts + Cover.Btn("İşi iptal et", Ico.Kind.CLOSE, Cover.RED) { iptal = true },
                cardButtons = emptyList())
            c.render(ride)
            ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
            Thread.sleep(2600)   // basış korumaları gerçek saate bakar
            find(c.mixForTest) { it.contentDescription == "Perdeyi gizle" }!!.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals("gizli", p.coverStyle)
            assertTrue("gizli görünüm açılmadı", c.privacyForTest.visibility == View.VISIBLE && c.mixForTest.visibility != View.VISIBLE)
            assertPainted(draw(c.rootForTest, "perde_gizli_is", 786, 1704))
            // Durum türü değişir (yolcuya → araçta → bekleme → teklif): mod aynı kalır
            listOf(rideWithCalls, idleState, offerState(Verdict.Level.GOOD, 231.0, 16.3, 0.7f), ride).forEach {
                c.render(it); ShadowLooper.idleMainLooper()
                assertEquals("gizli", p.coverStyle)
                assertTrue("durum değişince normal görünüm açıldı", c.privacyForTest.visibility == View.VISIBLE && c.mixForTest.visibility != View.VISIBLE)
            }
            // "Diğer": uzun basış hiçbir şey yapmaz; dokunuş kalan düğmeleri gizli görünümde açar
            val more = find(c.privacyForTest) { it.contentDescription == "Diğer işlemler" }
            assertTrue("gizli perdede Diğer yok", more != null)
            more!!.performLongClick()
            ShadowLooper.idleMainLooper()
            assertEquals("gizli", p.coverStyle)
            more.performClick()
            ShadowLooper.idleMainLooper()
            assertPainted(draw(c.rootForTest, "perde_gizli_diger", 786, 1704))
            assertEquals("gizli", p.coverStyle)
            assertTrue("Diğer normal görünümü açtı", c.privacyForTest.visibility == View.VISIBLE && c.mixForTest.visibility != View.VISIBLE)
            val b = find(c.privacyForTest) { it.contentDescription == "İşi iptal et" }
            assertTrue("İptal düğmesi gizli perdenin Diğer'inde yok", b != null && b.height > 0)
            Thread.sleep(2600)
            b!!.performClick()
            ShadowLooper.idleMainLooper()
            assertTrue("iptal çalışmadı", iptal)
            // Zorunlu ekran (iptal sebebi) normal görünümde açılır; ayar değişmez, bitince Gizli geri gelir
            c.render(ride.copy(cancelPicking = true))
            ShadowLooper.idleMainLooper()
            assertTrue(c.mixForTest.visibility == View.VISIBLE)
            assertEquals("zorunlu ekran ayarı değiştirdi", "gizli", p.coverStyle)
            c.render(ride)
            ShadowLooper.idleMainLooper()
            assertTrue("zorunlu ekrandan sonra Gizli'ye dönülmedi", c.privacyForTest.visibility == View.VISIBLE && c.mixForTest.visibility != View.VISIBLE)
            // Adımlar kutusu ve Göster düğmesi; Göster normal moda döner ve kalıcıdır
            val dd = ctx.resources.displayMetrics.density
            val acil = find(c.privacyForTest) { it.contentDescription == "Acil (hızlı temizlik)" }!!
            assertEquals((56 * dd).toInt(), acil.width); assertEquals((42 * dd).toInt(), (acil as android.view.ViewGroup).getChildAt(0).width)
            Thread.sleep(2600)
            find(c.privacyForTest) { it.contentDescription == "Perdeyi göster" }!!.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals("karisim", p.coverStyle)
            assertTrue("normal görünüm açılmadı", c.mixForTest.visibility == View.VISIBLE && c.privacyForTest.visibility != View.VISIBLE)
            listOf(rideWithCalls, idleState, ride).forEach {
                c.render(it); ShadowLooper.idleMainLooper()
                assertEquals("karisim", p.coverStyle)
                assertTrue(c.mixForTest.visibility == View.VISIBLE && c.privacyForTest.visibility != View.VISIBLE)
            }
        } finally { p.coverStyle = "klasik" }
    }

    private fun all(v: View, ok: (View) -> Boolean): List<View> {
        val out = ArrayList<View>()
        if (ok(v)) out += v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) out += all(v.getChildAt(i), ok)
        return out
    }

    private fun find(v: View, ok: (View) -> Boolean): View? {
        if (ok(v)) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), ok)?.let { return it }
        return null
    }

    /**
     * v0.9.61: yolculukta "Sırada ve aramalar" kartı ana kartın altında yarım şerit olarak kesilmez; ya bütün
     * olarak görünür ya hiç görünmez. Ana kart hep bütün, liste kaydırma gerektirmez.
     */
    @Test fun aramalarKartiYarimKalmaz() {
        listOf(Triple(822, 1782, "sürücünün telefonu"), Triple(786, 1704, "393 dp"), Triple(720, 1280, "küçük ekran"),
            Triple(640, 1136, "çok küçük")).forEachIndexed { i, (w, h, name) ->
            val c = cover()
            c.totals = totals(862.0, 5, 345)
            Weather.now = Weather.Now(7, "Açık", "moon", "Yağış beklenmiyor", "", System.currentTimeMillis())
            c.render(rideWithCalls)
            ShadowLooper.idleMainLooper()
            applyInsets(c, 24, 24)
            assertPainted(draw(c.rootForTest, "perde_aramalar_$i", w, h))
            val root = c.rootForTest
            val view = c.cardsForTest
            val extra = c.extraCardForTest
            val main = c.mainCardForTest
            assertTrue("$name: ana kart kesiliyor", main.height <= view.height + 1)
            if (extra.visibility == View.VISIBLE) {
                val top = topIn(extra, root); val vTop = topIn(view, root)
                assertTrue("$name: aramalar kartı yarım: ${top + extra.height} > ${vTop + view.height}",
                    extra.height > 0 && top >= vTop && top + extra.height <= vTop + view.height + 1)
                val l = c.extraTextForTest.layout
                for (k in 0 until l.lineCount) assertTrue("$name: arama satırı kesildi", l.getEllipsisCount(k) == 0)
            }
            if (i == 0) {
                // Sürücünün telefonunda kartın bütün satırları görünür
                assertTrue("aramalar kartı gizlendi", extra.visibility == View.VISIBLE)
                assertEquals(rideWithCalls.extra, c.extraTextForTest.text.toString())
            }
            val today = if (c.todayForTest.visibility == View.VISIBLE) c.todayForTest else c.todayHeadForTest
            assertTrue("$name: Bugün görünmüyor", today.visibility == View.VISIBLE && today.height > 0)
            assertTrue("$name: yazışma görünmüyor", c.chatForTest.visibility == View.VISIBLE && c.chatForTest.height > 0)
        }
    }

    /** v0.9.52: dört dokulu tema (ve düz) sekmede ve kartta hatasız çizilir; halka ve yazılar her temada aynı. */
    @Test fun baloncukTemalari() {
        val row = LinearLayout(ctx).apply { setPadding(16, 16, 16, 16) }
        val col = Kit.vbox(ctx).apply { setPadding(16, 16, 16, 16) }
        BubbleSkin.Theme.values().forEach { t ->
            val b = Bubble(ctx, {})
            b.setTheme(t.key); b.setDay(1240.0, 1685.0, 0.62f)
            val v = b.viewForTest
            (v.parent as? android.view.ViewGroup)?.removeView(v)
            row.addView(v, LinearLayout.LayoutParams(148, 148).apply { marginEnd = 16 })
            val k = Bubble(ctx, {})
            k.setTheme(t.key)
            k.showOffer(Bubble.Card("Yeni teklif", "₺231", "KÂRLI İŞ", Ui.SUCCESS, "14,2 km · 16,3 ₺/km net",
                "Yolcu 1,8 km uzakta", false, "Otomatik kabul: 8 sn", false, 0.7f))
            (k.cardForTest.parent as? android.view.ViewGroup)?.removeView(k.cardForTest)
            col.addView(k.cardForTest, LinearLayout.LayoutParams(568, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 24 })
        }
        assertPainted(draw(row, "baloncuk_temalari", 5 * 164 + 32, 180))
        assertPainted(draw(col, "baloncuk_tema_kartlari", 600))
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

    // ------------------------------------------------------------ v0.9.85 perdenin üst katmanı: mesaj, QR, işi bitir

    private fun talk(sent: ArrayList<String>, retried: ArrayList<Long>, seen: IntArray, calls: IntArray, msgs: List<CoverChat.Msg>, unread: Int) =
        CoverChat.Talk("Deneme Y.", "alışa 3 dk", msgs, unread, seenAt = 1_500L,
            send = { t, _ -> sent += t }, retry = { m -> retried += m.id }, seen = { seen[0]++ }, call = { calls[0]++ })

    private val talkMsgs = listOf(
        CoverChat.Msg(1, CoverChat.From.AUTO, "Merhaba, sürücünüzüm. 4 dakikaya alış noktasındayım.", 1_000L, why = "kabul"),
        CoverChat.Msg(2, CoverChat.From.PASSENGER, "Tamam, eczanenin önündeyim", 2_000L),
        CoverChat.Msg(3, CoverChat.From.PASSENGER, "Mavi montluyum, köşede bekliyorum", 3_000L),
        CoverChat.Msg(4, CoverChat.From.DRIVER, "Geliyorum", 4_000L, CoverChat.Status.SENDING),
        CoverChat.Msg(5, CoverChat.From.DRIVER, "Konumdayım", 5_000L, CoverChat.Status.FAILED),
    )

    private fun jobShortcuts(open: () -> Unit, unread: Int) = listOf(
        Cover.Btn("Yol tarifi", Ico.Kind.NAV) {},
        Cover.Btn("Mesaj", Ico.Kind.CHAT, badge = unread, quiet = true) { open() },
        Cover.Btn("Adresteyim", Ico.Kind.KEYPAD, Cover.GREEN) {},
        Cover.Btn("Ara", Ico.Kind.PHONE, tucked = true) {},
        Cover.Btn("Harita", Ico.Kind.PIN, tucked = true) {},
        Cover.Btn("QR", Ico.Kind.QR, quiet = true, tucked = true) {},
    )

    /** Dock sırasındaki yuvarlak düğmelerin adları (soldan sağa). */
    private fun dockLabels(root: View): List<String> {
        val gizle = find(root) { it.contentDescription == "Perdeyi gizle" || it.contentDescription == "Perdeyi göster" }!!
        val row = gizle.parent as android.view.ViewGroup
        return (0 until row.childCount).map { row.getChildAt(it).contentDescription.toString() }
    }

    /** Perde 900 ms'den eskiymiş gibi: yeni gelen perdede dokunuş koruması testte beklenmesin. */
    private fun shownLongAgo(c: Cover) {
        val f = Cover::class.java.getDeclaredField("shownAt"); f.isAccessible = true; f.setLong(c, 0L)
        val b = Cover::class.java.getDeclaredField("buttonsChangedAt"); b.isAccessible = true; b.setLong(c, 0L)
    }

    @Test fun perdeMesajPaneli() {
        Prefs(ctx).coverStyle = "karisim"
        val sent = ArrayList<String>(); val retried = ArrayList<Long>(); val seen = IntArray(1); val calls = IntArray(1)
        val c = cover()
        fun state(unread: Int) = pickupState.copy(shortcuts = jobShortcuts({ c.openMessages() }, unread),
            talk = talk(sent, retried, seen, calls, talkMsgs, unread))
        c.render(state(2))
        draw(c.rootForTest, "perde_mesaj_dugme", 786, 1704)
        // İş sürerken sıra: Tarif, Mesaj (rozetli), Gizle, Diğer; Ara ve Harita yalnız "Diğer"de
        assertEquals(listOf("Yol tarifi", "Mesaj · 2 yeni", "Perdeyi gizle", "Diğer işlemler"), dockLabels(c.mixForTest))
        assertTrue("rozet yok", find(c.mixForTest) { (it as? android.widget.TextView)?.text?.toString() == "2" && it.height > 0 } != null)
        assertEquals(CoverSheet.Mode.NONE, c.sheetMode)
        shownLongAgo(c)
        find(c.mixForTest) { it.contentDescription == "Mesaj · 2 yeni" }!!.performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(CoverSheet.Mode.MSG, c.sheetMode)
        assertEquals("panel açılınca okundu sayılmadı", 1, seen[0])
        assertPainted(draw(c.rootForTest, "perde_mesaj_paneli", 786, 1704))
        val sh = c.sheetsForTest.messagesForTest
        fun texts() = all(sh) { it is android.widget.TextView && shown(it, sh) }.map { (it as android.widget.TextView).text.toString() }
        assertTrue("ad başlıkta yok", "Deneme Y." in texts())
        assertTrue("alt satır", "Yolcu · alışa 3 dk · 2 yeni mesaj" in texts())
        assertTrue("otomatik rozeti yok", "otomatik" in texts())
        assertTrue("yeni ayracı yok", "YENİ" in texts())
        assertTrue("otomatik mesajın tam metni yok", talkMsgs[0].text in texts())
        assertTrue("gönderiliyor yok", CoverChat.SENDING in texts())
        assertTrue("gönderilemedi yok", CoverChat.FAILED in texts())
        // Panel perdenin üstünde: saat ve halka görünür kalsın diye üstten 160 dp açık
        val dn = ctx.resources.displayMetrics.density
        assertTrue("panel üstte yer bırakmadı", topIn(sh, c.rootForTest) >= (CoverSheet.PEEK_DP * dn).toInt())
        // Yolcu solda, sürücü sağda
        val left = find(sh) { it.contentDescription == "Yolcu: Tamam, eczanenin önündeyim" }!!
        val right = find(sh) { it.contentDescription?.startsWith("Sen: Geliyorum") == true }!!
        assertTrue("yolcu solda değil", left.left < sh.width / 4)
        assertTrue("sürücü sağda değil", right.right > left.right && right.left > left.left)
        // Dört hazır yanıt 56 dp, yazı alanı ve Gönder 56 dp
        val quick = all(sh) { it.contentDescription?.startsWith("Hazır yanıt: ") == true }
        assertEquals(4, quick.size)
        assertTrue("hazır yanıt 56 dp değil", quick.all { it.height >= (56 * dn).toInt() })
        assertTrue("gönder 56 dp değil", find(sh) { it.contentDescription == "Gönder" }!!.let { it.height >= (56 * dn).toInt() && it.width >= (56 * dn).toInt() })
        assertTrue("yazı alanı 56 dp değil", c.sheetsForTest.inputForTest.height >= (56 * dn).toInt())
        // Hazır yanıt tek dokunuşla gider; yazılan da Gönder ile
        quick[0].performClick()
        assertEquals(listOf("Geliyorum"), sent)
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        Thread.sleep(850)
        c.sheetsForTest.inputForTest.setText("  Kapının önündeyim ")
        find(sh) { it.contentDescription == "Gönder" }!!.performClick()
        assertEquals(listOf("Geliyorum", "Kapının önündeyim"), sent)
        assertEquals("gönderince yazı alanı boşalmadı", "", c.sheetsForTest.inputForTest.text.toString())
        // Gönderilemeyen mesaja dokununca yeniden denenir
        find(sh) { it.contentDescription == "Gönderilemedi: yeniden denemek için dokun" }!!.performClick()
        assertEquals(listOf(5L), retried)
        // Başlıktaki Ara: panel kapanır, arama istenir
        find(sh) { it.contentDescription == "Yolcuyu ara" }!!.performClick()
        assertEquals(1, calls[0])
        assertEquals(CoverSheet.Mode.NONE, c.sheetMode)
        // İş bitince (yazışma yok) açık panel kapanır
        c.openMessages(); assertEquals(CoverSheet.Mode.MSG, c.sheetMode)
        c.render(idleState)
        assertEquals(CoverSheet.Mode.NONE, c.sheetMode)
        // İş yokken Mesaj açılmaz
        c.openMessages(); assertEquals(CoverSheet.Mode.NONE, c.sheetMode)
    }

    @Test fun perdeMesajPaneliGizli() {
        Prefs(ctx).coverStyle = "gizli"
        try {
            val sent = ArrayList<String>(); val retried = ArrayList<Long>(); val seen = IntArray(1); val calls = IntArray(1)
            val c = cover()
            c.render(pickupState.copy(shortcuts = jobShortcuts({ c.openMessages() }, 2), talk = talk(sent, retried, seen, calls, talkMsgs, 2)))
            draw(c.rootForTest, "perde_gizli_mesaj_dugme", 786, 1704)
            assertEquals(listOf("Yol tarifi", "Mesaj · 2 yeni", "Perdeyi göster", "Diğer işlemler"), dockLabels(c.privacyForTest))
            c.openMessages()
            ShadowLooper.idleMainLooper()
            assertPainted(draw(c.rootForTest, "perde_gizli_mesaj_paneli", 786, 1704))
            val sh = c.sheetsForTest.messagesForTest
            fun texts() = all(sh) { it is android.widget.TextView && shown(it, sh) }.map { (it as android.widget.TextView).text.toString() }
            assertTrue("başlık Mesajlar değil", "Mesajlar" in texts())
            assertTrue("alt satır baş harf değil", "D. · 2 yeni" in texts())
            assertTrue("yolcunun adı gizli modda görünüyor", texts().none { it.contains("Deneme") })
            assertTrue("otomatik mesaj özet değil", "Karşılama gönderildi" in texts())
            assertTrue("otomatik mesajın metni açık", talkMsgs[0].text !in texts())
            assertTrue("yolcunun yazdığı görünmüyor", "Tamam, eczanenin önündeyim" in texts())
            // Özete dokununca tam metin
            find(sh) { it.contentDescription?.startsWith("Karşılama gönderildi") == true }!!.performClick()
            draw(c.rootForTest, "perde_gizli_mesaj_acik", 786, 1704)
            assertTrue("dokununca tam metin açılmadı", talkMsgs[0].text in texts())
        } finally { Prefs(ctx).coverStyle = "klasik" }
    }

    @Test fun perdeQr() {
        Prefs(ctx).coverStyle = "karisim"
        val p = Prefs(ctx)
        val c = cover()
        c.render(idleState.copy(big = "Müsait", shortcuts = listOf(
            Cover.Btn("Mola ver", Ico.Kind.CUP, Cover.YELLOW) {},
            Cover.Btn("QR", Ico.Kind.QR, quiet = true) { c.openQr() }, Cover.Btn("Harita", Ico.Kind.PIN) {})))
        draw(c.rootForTest, "perde_qr_dugme", 786, 1704)
        // Beklerken QR kısayol sırasında
        assertEquals(listOf("QR", "Harita", "Perdeyi gizle"), dockLabels(c.mixForTest))
        shownLongAgo(c)
        // Numara yazılmadıysa kod yerine ne yapılacağı yazılır
        p.waNumber = ""
        find(c.mixForTest) { it.contentDescription == "QR" }!!.performClick()
        assertEquals(CoverSheet.Mode.QR, c.sheetMode)
        val card = c.sheetsForTest.qrForTest
        draw(c.rootForTest, "perde_qr_yok", 786, 1704)
        assertTrue("kod yokken resim görünüyor", find(card) { it.contentDescription == "QR kod" }!!.visibility == View.GONE)
        find(card) { it.contentDescription == "QR kodu kapat" }!!.performClick()
        assertEquals(CoverSheet.Mode.NONE, c.sheetMode)
        try {
            p.waNumber = "905000000000"
            c.openQr()
            assertEquals(CoverSheet.Mode.QR, c.sheetMode)
            val bmp = draw(c.rootForTest, "perde_qr", 786, 1704)
            assertPainted(bmp)
            val img = find(card) { it.contentDescription == "QR kod" }!! as android.widget.ImageView
            assertTrue("QR resmi yok", img.visibility == View.VISIBLE && img.drawable != null && img.width > 0)
            // Kodun zemini beyaz, kareleri siyah (okuyucular için): kartın içinde ikisi de var
            var white = 0; var black = 0
            val x0 = (bmp.width - img.width) / 2
            val y0 = topIn(img, c.rootForTest)
            for (y in y0 until y0 + img.height step 3) for (x in x0 until x0 + img.width step 3) {
                val px = bmp.getPixel(x, y)
                if (px == android.graphics.Color.WHITE) white++ else if (px == android.graphics.Color.BLACK) black++
            }
            assertTrue("QR beyaz zeminli değil ($white beyaz, $black siyah)", white > 500 && black > 200)
            // Teklif gelince kart kapanır
            c.render(offerState(Verdict.Level.GOOD, 402.0, 25.4, null))
            assertEquals(CoverSheet.Mode.NONE, c.sheetMode)
            // Gizli modda da açılır; numara yazılmaz
            p.coverStyle = "gizli"
            c.render(idleState.copy(big = "Meşgul"))
            c.openQr()
            assertEquals(CoverSheet.Mode.QR, c.sheetMode)
            draw(c.rootForTest, "perde_gizli_qr", 786, 1704)
            assertTrue("gizli modda numara yazıyor", all(card) { it is android.widget.TextView && it.visibility == View.VISIBLE }
                .none { (it as android.widget.TextView).text.contains("500") })
        } finally { p.waNumber = ""; p.coverStyle = "klasik" }
    }

    @Test fun perdeAboneIsiBitir() {
        Prefs(ctx).coverStyle = "karisim"
        var finished = 0
        val c = cover()
        val j = SubReply.Job("905000000000", "Abone", SubReply.Place(41.0, 29.0, "Alış yeri"), SubReply.Place(41.1, 29.1, "Varış yeri"), 350, 0L)
        val st = Cover.State(caption = CoverJob.CAPTION, big = j.name, lines = CoverJob.lines(j), shortcuts = listOf(
            Cover.Btn(CoverJob.FINISH, Ico.Kind.CHECK, Cover.GREEN, quiet = true) { c.confirm("Abone işi bitiriliyor") { finished++ } },
            Cover.Btn("Alışa rota", Ico.Kind.NAV) {}, Cover.Btn("Varışa rota", Ico.Kind.PIN) {},
            Cover.Btn("Müsait ol", Ico.Kind.WHEEL, Cover.GREEN, tucked = true) {},
            Cover.Btn("QR", Ico.Kind.QR, quiet = true, tucked = true) {},
        ))
        c.render(st)
        assertPainted(draw(c.rootForTest, "perde_abone_isi", 786, 1704))
        // Abone işi yolculuk kartı dilinde: başlık, alış, varış, tutar; ana düğme "İşi bitir" 64 dp
        fun texts() = all(c.mixForTest) { it is android.widget.TextView && shown(it, c.mixForTest) }.map { (it as android.widget.TextView).text.toString() }
        assertTrue("başlık yok", "ABONE İŞİ" in texts())
        assertTrue("alış yok", "Alış yeri" in texts()); assertTrue("varış yok", "Varış yeri" in texts())
        assertTrue("tutar yok", "₺350" in texts())
        val dn = ctx.resources.displayMetrics.density
        val main = find(c.mixForTest) { it.contentDescription == CoverJob.FINISH }!!
        assertTrue("ana düğme 64 dp değil", main.height >= (CoverGlass.MAIN_H * dn).toInt() && main.width > c.mixForTest.width / 2)
        assertEquals(listOf("Alışa rota", "Varışa rota", "Perdeyi gizle", "Diğer işlemler"), dockLabels(c.mixForTest))
        shownLongAgo(c)
        // Dokununca hemen bitmez: 1,5 sn vazgeçme şeridi; Vazgeç'e basınca iş açık kalır
        main.performClick()
        assertEquals(CoverSheet.Mode.CONFIRM, c.sheetMode)
        assertEquals(0, finished)
        val box = c.sheetsForTest.confirmForTest
        // Looper'ı yürütmeden ölç (yürütülürse animasyon saati ilerletir, vazgeçme süresi dolar)
        c.rootForTest.measure(View.MeasureSpec.makeMeasureSpec(786, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1704, View.MeasureSpec.EXACTLY))
        c.rootForTest.layout(0, 0, 786, 1704)
        val cancel = find(box) { it.contentDescription == "Vazgeç" }!!
        assertTrue("Vazgeç 64 dp değil", cancel.height >= (64 * dn).toInt())
        cancel.performClick()
        assertEquals(CoverSheet.Mode.NONE, c.sheetMode)
        c.sheetsForTest.fireConfirmForTest()
        assertEquals("vazgeçilen iş bitti", 0, finished)
        // Süre dolunca aynı işlev bir kez çağrılır
        main.performClick()
        assertEquals(CoverSheet.Mode.CONFIRM, c.sheetMode)
        c.render(st)   // durum yenilense de şerit sürer
        assertEquals(CoverSheet.Mode.CONFIRM, c.sheetMode)
        // (çizim sırasında animasyon saati ilerletir; süre burada dolabilir, işlev yine bir kez çağrılır)
        assertPainted(draw(c.rootForTest, "perde_abone_vazgec", 786, 1704))
        c.sheetsForTest.fireConfirmForTest()
        assertEquals(1, finished)
        assertEquals(CoverSheet.Mode.NONE, c.sheetMode)
        c.sheetsForTest.fireConfirmForTest()
        assertEquals(1, finished)
        Prefs(ctx).coverStyle = "klasik"
    }
}
