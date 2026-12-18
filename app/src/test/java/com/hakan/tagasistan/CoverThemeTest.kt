package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.math.abs

/** v0.9.85 hazır perde arka planları: tema listesi, doku karoları, okunurluk, kendi resimle çakışma ve seçim ekranı. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xhdpi")
class CoverThemeTest {
    private lateinit var ctx: Context
    private val out = File("build/ekranlar").apply { mkdirs() }

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        Ui.init(ctx)
        Weather.now = null
        Prefs(ctx).coverTheme = CoverTheme.DEFAULT
        Prefs(ctx).coverPhoto = true
        Prefs(ctx).coverWallpaper = ""
        CoverTheme.load(ctx)
    }

    @After fun tearDown() {
        Prefs(ctx).coverTheme = CoverTheme.DEFAULT
        Prefs(ctx).coverStyle = "klasik"
        CoverTheme.load(ctx)
    }

    private fun texts(v: View, out: MutableList<String>) {
        if (v is TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
    }
    private fun find(v: View, ok: (View) -> Boolean): View? {
        if (ok(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), ok)?.let { return it }
        return null
    }
    private fun near(a: Int, b: Int, tol: Int = 6) =
        abs(Color.red(a) - Color.red(b)) <= tol && abs(Color.green(a) - Color.green(b)) <= tol && abs(Color.blue(a) - Color.blue(b)) <= tol

    private fun draw(v: View, name: String, w: Int = 786, h: Int = 1704): Bitmap {
        repeat(2) {
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            ShadowLooper.idleMainLooper()
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    @Test fun onTemaVeVarsayilan() {
        assertEquals(10, CoverTheme.ALL.size)
        assertEquals(10, CoverTheme.ALL.map { it.key }.toSet().size)
        assertEquals(listOf("Gece moru", "Karbon", "Asfalt", "Derin deniz", "Antrasit", "Orman", "Bordo gece", "Kum fırtınası",
            "Topografik", "İnce ızgara"), CoverTheme.ALL.map { it.name })
        assertEquals("gece", CoverTheme.of(null).key)
        assertEquals("gece", CoverTheme.of("yok-boyle-tema").key)
        assertEquals("topo", CoverTheme.of("topo").key)
        // Varsayılan temanın vurgusu uygulamanın sabit mavisiyle aynı: güncelleyen sürücüde hiçbir şey değişmez
        assertEquals(Ui.ACCENT, CoverTheme.of("gece").acc)
        assertEquals(CoverTheme.Tex.WEAVE, CoverTheme.of("karbon").tex)
        assertEquals(CoverTheme.Tex.GRAIN, CoverTheme.of("asfalt").tex)
        assertEquals(CoverTheme.Tex.GRAIN, CoverTheme.of("bakir").tex)
        assertEquals(CoverTheme.Tex.TOPO, CoverTheme.of("topo").tex)
        assertEquals(CoverTheme.Tex.GRID, CoverTheme.of("izgara").tex)
        // Antrasit düz: üç durak aynı (AMOLED)
        CoverTheme.of("antrasit").let { assertTrue(it.c0 == it.c1 && it.c1 == it.c2 && it.tex == CoverTheme.Tex.NONE) }
    }

    @Test fun ikincilYaziHerTemadaOkunur() {
        CoverTheme.ALL.forEach { t ->
            listOf(t.c0, t.c1, t.c2).forEach { stop ->
                // En zor durum: cam kutunun (beyaz %13) üstündeki %82 beyaz yazı
                val bg = CoverTheme.underGlass(stop)
                assertTrue("${t.name}: ikincil yazı kontrastı düşük", CoverTheme.contrast(CoverTheme.SECOND, bg) >= 4.5)
                // Vurgu yazı değil çizimdir (halka, simge, nokta): 3:1 yeter; yazıda açık tonu kullanılır
                assertTrue("${t.name}: vurgu kontrastı düşük", CoverTheme.contrast(t.acc, bg) >= 3.0)
                assertTrue("${t.name}: açık vurgu kontrastı düşük", CoverTheme.contrast(t.acc2, bg) >= 4.5)
            }
        }
        assertEquals(209, Color.alpha(CoverTheme.SECOND))   // %82
    }

    @Test fun grenSabitTohumluVeHafif() {
        val a = CoverTheme.grain(64); val b = CoverTheme.grain(64)
        assertTrue("gren her üretimde aynı değil", a.contentEquals(b))
        assertTrue("tohum değişince aynı kaldı", !a.contentEquals(CoverTheme.grain(64, seed = 9)))
        val alphas = a.map { Color.alpha(it) }
        assertTrue("gren çok baskın: ${alphas.max()}", alphas.max() <= 70)   // en çok ~%27 beyaz
        val mean = alphas.average()
        assertTrue("gren ortalaması beklenenden uzak: $mean", mean in 6.0..24.0)
        assertTrue("gren düz çıktı", alphas.toSet().size > 10)
    }

    @Test fun orguKarosu() {
        val w = CoverTheme.weave(2)   // 12×12
        assertEquals(144, w.size)
        assertEquals(w[0], w[6 * 12 + 6]); assertEquals(w[6], w[6 * 12])
        assertNotEquals(w[0], w[6])
        assertEquals(0, Color.red(w[6])); assertEquals(255, Color.red(w[0]))
    }

    @Test fun karoBirKezUretilir() {
        val d = ctx.resources.displayMetrics.density
        val first = CoverTheme.tile(CoverTheme.Tex.TOPO, d)!!
        val n = CoverTheme.tileBuilds
        repeat(5) { assertSame(first, CoverTheme.tile(CoverTheme.Tex.TOPO, d)) }
        assertEquals("karo yeniden üretildi", n, CoverTheme.tileBuilds)
        assertEquals(240 * CoverTheme.tileScale(CoverTheme.Tex.TOPO, d), first.width)
        assertEquals(null, CoverTheme.tile(CoverTheme.Tex.NONE, d))
        // Büyük karolar 2 kattan büyük çizilmez (bellek), küçükler 3 kata kadar
        assertEquals(2, CoverTheme.tileScale(CoverTheme.Tex.GRAIN, 3.5f))
        assertEquals(3, CoverTheme.tileScale(CoverTheme.Tex.WEAVE, 3.5f))
        // Zemin çizilirken de yeni karo üretilmez
        val bd = CoverTheme.Backdrop(d, CoverTheme.of("topo"))
        val bmp = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888)
        bd.setBounds(0, 0, 400, 800)
        repeat(3) { bd.draw(Canvas(bmp)) }
        assertEquals(n, CoverTheme.tileBuilds)
    }

    @Test fun gecisCizgisi() {
        // 180°: yukarıdan aşağı
        CoverTheme.line(100f, 200f, 180f).let { assertEquals(0f, it[1], 0.01f); assertEquals(200f, it[3], 0.01f); assertEquals(50f, it[0], 0.01f) }
        // 135°: sol üstten sağ alta doğru (CSS: çizgi köşeleri kapsayacak kadar uzar)
        CoverTheme.line(100f, 100f, 135f).let { assertEquals(0f, it[0], 0.01f); assertEquals(0f, it[1], 0.01f); assertEquals(100f, it[2], 0.01f); assertEquals(100f, it[3], 0.01f) }
    }

    @Test fun zeminTemanınRenkleriyleCizilir() {
        val d = ctx.resources.displayMetrics.density
        CoverTheme.ALL.forEach { t ->
            val bd = CoverTheme.Backdrop(d, t)
            val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            bd.setBounds(0, 0, 200, 200); bd.draw(Canvas(bmp))
            if (t.tex == CoverTheme.Tex.NONE) {
                if (t.angle != 180f || t.c0 == t.c2) assertTrue("${t.name}: başlangıç rengi tutmuyor", near(bmp.getPixel(1, 1), t.c0, 10))
                assertTrue("${t.name}: bitiş rengi tutmuyor", near(bmp.getPixel(198, 198), t.c2, 10))
            }
            assertEquals("${t.name}: zemin saydam", 255, Color.alpha(bmp.getPixel(100, 100)))
        }
    }

    @Test fun kendiResmiTemaylaCakismaz() {
        assertTrue(CoverTheme.usesPhoto(photoOn = true, fileExists = true))
        assertTrue(!CoverTheme.usesPhoto(photoOn = true, fileExists = false))
        assertTrue(!CoverTheme.usesPhoto(photoOn = false, fileExists = true))
        assertEquals(CoverTheme.PHOTO, CoverTheme.selectedKey("orman", true, true))
        assertEquals("orman", CoverTheme.selectedKey("orman", false, true))
        assertEquals("orman", CoverTheme.selectedKey("orman", true, false))

        val f = File(ctx.filesDir, Cover.WALLPAPER_FILE)
        Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(90, 40, 40)) }
            .let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        try {
            val p = Prefs(ctx)
            p.coverWallpaper = f.absolutePath
            // Güncelleme öncesinden resmi olan sürücü: resim zemin olmaya devam eder
            assertEquals(f, CoverTheme.activePhoto(ctx))
            // Hazır tema seçilince resim kapanır ama dosya durur
            CoverTheme.choose(ctx, "bordo")
            assertEquals(null, CoverTheme.activePhoto(ctx))
            assertTrue(f.exists()); assertEquals(f, CoverTheme.photoFile(ctx))
            assertEquals("bordo", CoverTheme.current.key)
            // Kendi resmine dönünce vurgu son seçilen temadan gelir
            CoverTheme.choose(ctx, CoverTheme.PHOTO)
            assertEquals(f, CoverTheme.activePhoto(ctx))
            assertEquals("bordo", p.coverTheme)
            assertEquals(CoverTheme.of("bordo").acc, CoverTheme.accent)
        } finally { f.delete(); Prefs(ctx).coverWallpaper = "" }
    }

    @Test fun vurguYalnizPerdeVeBaloncukta() {
        CoverTheme.choose(ctx, "izgara")
        assertEquals(CoverTheme.of("izgara").acc, Bubble.Mode.BUSY.color)
        assertEquals(Ui.SUCCESS, Bubble.Mode.GOOD.color); assertEquals(Ui.WARNING, Bubble.Mode.OK.color); assertEquals(Ui.DANGER, Bubble.Mode.BAD.color)
        // Uygulamanın mavisi sabit
        assertEquals(Color.rgb(140, 195, 252), Ui.ACCENT)
        assertNotEquals(Ui.ACCENT, CoverTheme.accent)
    }

    private fun totals() = Earnings.Totals(
        title = "Bugün", kind = Earnings.Kind.WORKDAY, from = 0, to = Long.MAX_VALUE,
        shifts = 1, onlineMin = 380, emptyKm = 31.0, pickupKm = 18.0, tripKm = 74.0,
        jobsDone = 4, jobsCancel = 0, passenger = 1385.0, tips = 0.0, shortfall = 0.0, bonus = 0.0,
        cash = 0.0, transfer = 0.0, unmatchedIn = 0.0, unmatchedCount = 0,
        fuelKm = 123.0, fuelLiters = 7.6, fuelBurned = 360.0, fuelFromJobs = false,
        fuel = Earnings.Fuel(82.5, 6.2), martiShare = 0.0, weeklyDays = 0, personalKm = 4.0,
    )
    private fun cover() = Cover(ctx, {}, {}).apply { onQuickClean = {}; totals = totals(); target = 2500.0 }
    private val idle = Cover.State(caption = "Durum", big = "Müsait", idle = true, lines = listOf("Teklif bekleniyor"),
        shortcuts = listOf(Cover.Btn("Mola ver", Ico.Kind.CUP, Cover.YELLOW) {}, Cover.Btn("Harita", Ico.Kind.PIN) {}))

    @Test fun perdeHerTemadaCizilir() {
        Prefs(ctx).coverStyle = "karisim"
        CoverNotices.clear()
        val c = cover()
        c.render(idle)
        val ring = find(c.mixForTest) { it is CoverGlass.DualRing } as CoverGlass.DualRing
        CoverTheme.ALL.forEach { t ->
            CoverTheme.choose(ctx, t.key)
            c.loadBackground()     // Ayarlar'daki seçim → servis applyPrefs → burası
            c.render(idle)
            val bmp = draw(c.rootForTest, "perde_tema_${t.key}")
            assertEquals("${t.name}: halka vurgusu temadan gelmedi", t.acc, ring.color)
            // Sol üst köşe: temanın ilk durağına yakın (doku birkaç ton oynatır)
            assertTrue("${t.name}: zemin temanın rengi değil (${Integer.toHexString(bmp.getPixel(3, 3))})", near(bmp.getPixel(3, 3), t.c0, 26))
        }
        // Gizli perde de aynı zemini çizer
        Prefs(ctx).coverStyle = "gizli"
        CoverTheme.choose(ctx, "deniz"); c.loadBackground(); c.render(idle)
        val g = draw(c.rootForTest, "perde_tema_gizli_deniz")
        assertTrue("gizli perde görünmüyor", c.privacyForTest.visibility == View.VISIBLE)
        assertTrue("gizli perdede zemin temadan değil", near(g.getPixel(3, 3), CoverTheme.of("deniz").c0, 12))
    }

    @Test fun secimEkrani() {
        val a = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        var changed = 0
        val s = CoverThemeScreen(a, onClose = {}, onChanged = { changed++ }, onPickPhoto = {}, onRemovePhoto = {})
        assertEquals("gece", s.selected)
        val all = ArrayList<String>().also { texts(s.view, it) }
        (CoverTheme.ALL.map { it.name } + listOf("Perde arka planı", "Kendi resmin", "örgü doku", "düz · AMOLED")).forEach {
            assertTrue("eksik: $it · $all", all.any { t -> t.contains(it) })
        }
        draw(s.view, "perde_tema_secim", 786, 1704)
        // Üç sütun: ilk üç kutu aynı satırda
        fun tile(name: String) = find(s.view) { it.contentDescription?.startsWith("Perde arka planı: $name") == true }!!
        fun top(v: View): Int { var y = 0; var c: View? = v; while (c != null && c !== s.view) { y += c.top; c = c.parent as? View }; return y }
        assertEquals(top(tile("Gece moru")), top(tile("Asfalt")))
        assertTrue(top(tile("Derin deniz")) > top(tile("Gece moru")))
        assertTrue("kutu dokunma hedefi küçük", tile("Karbon").height >= (64 * a.resources.displayMetrics.density).toInt())
        assertTrue(tile("Gece moru").contentDescription.endsWith("seçili"))
        // Dokununca hemen uygulanır
        tile("Topografik").performClick()
        assertEquals("topo", Prefs(a).coverTheme); assertEquals("topo", s.selected); assertEquals("topo", CoverTheme.current.key)
        assertEquals(1, changed)
        draw(s.view, "perde_tema_secim_topo", 786, 1704)
        assertTrue(tile("Topografik").contentDescription.endsWith("seçili"))
    }
}
