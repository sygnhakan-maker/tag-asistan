package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * v0.9.85 hazır perde arka planları. Her tema: üç duraklı geçiş + isteğe bağlı doku + vurgu rengi ([Theme.acc],
 * [Theme.acc2]). Normal perde, gizli perde ve zorunlu ekranlar (kod, iptal sebebi) aynı zemini kullanır.
 *
 * Vurgu yalnız perdede ve baloncukta temadan gelir (halka, etkin adım, rozet, baloncuk halkası). Ana eylem yeşili,
 * kehribar uyarı ve kırmızı her temada aynıdır; uygulama ekranları sabit mavi ([Ui.ACCENT]) kalır.
 *
 * Dokular resim dosyası değildir: küçük bir karo kodla bir kez çizilir, önbellekte durur ve [BitmapShader] ile
 * tekrarlanır. Karede yeniden üretilmez; bulanıklık ve büyük resim yok.
 */
object CoverTheme {
    enum class Tex(val tileDp: Int) { NONE(0), WEAVE(6), GRAIN(128), TOPO(240), GRID(24) }

    /** [angle]: CSS açısı (0 yukarı, saat yönünde); [mid]: orta durağın yeri (0..1). */
    data class Theme(
        val key: String, val name: String, val kind: String, val angle: Float,
        val c0: Int, val c1: Int, val c2: Int, val mid: Float, val tex: Tex, val acc: Int, val acc2: Int,
    )

    private fun rgb(hex: Int) = Color.rgb((hex shr 16) and 0xFF, (hex shr 8) and 0xFF, hex and 0xFF)
    private fun t(key: String, name: String, kind: String, angle: Float, c0: Int, c1: Int, c2: Int, mid: Float, tex: Tex, acc: Int, acc2: Int) =
        Theme(key, name, kind, angle, rgb(c0), rgb(c1), rgb(c2), mid, tex, rgb(acc), rgb(acc2))

    const val DEFAULT = "gece"

    /** Onaylı taslaktaki on tema (sıra seçim ekranındaki sıradır). */
    val ALL: List<Theme> = listOf(
        t("gece", "Gece moru", "düz geçiş", 135f, 0x3A3550, 0x1F3A44, 0x15161D, 0.48f, Tex.NONE, 0x8CC3FC, 0xC4E2FF),
        t("karbon", "Karbon", "örgü doku", 160f, 0x25282E, 0x17191D, 0x0E0F12, 0.50f, Tex.WEAVE, 0xA9C7EA, 0xD6E6F8),
        t("asfalt", "Asfalt", "gren doku", 170f, 0x2E3035, 0x222428, 0x17181B, 0.55f, Tex.GRAIN, 0x9FD0E8, 0xCFE9F5),
        t("deniz", "Derin deniz", "düz geçiş", 140f, 0x16305A, 0x0F3D4A, 0x0A1422, 0.50f, Tex.NONE, 0x7FD6E0, 0xC2F0F4),
        t("antrasit", "Antrasit", "düz · AMOLED", 180f, 0x0D0E11, 0x0D0E11, 0x0D0E11, 0.50f, Tex.NONE, 0x8CC3FC, 0xC4E2FF),
        t("orman", "Orman", "düz geçiş", 140f, 0x35432F, 0x1E332C, 0x11160F, 0.50f, Tex.NONE, 0xA8D8C8, 0xD5EEE5),
        t("bordo", "Bordo gece", "düz geçiş", 140f, 0x4E2838, 0x33202F, 0x15111A, 0.50f, Tex.NONE, 0xD9B8E8, 0xEEDDF6),
        t("bakir", "Kum fırtınası", "gren doku", 140f, 0x463627, 0x332720, 0x17130F, 0.50f, Tex.GRAIN, 0xE6D3B3, 0xF4EAD9),
        t("topo", "Topografik", "çizgi desen", 150f, 0x22323A, 0x18232B, 0x101419, 0.50f, Tex.TOPO, 0x8FD8D0, 0xCBEFEA),
        t("izgara", "İnce ızgara", "ızgara desen", 150f, 0x272C4A, 0x1A1E33, 0x111320, 0.50f, Tex.GRID, 0xA9B8FF, 0xD7DDFF),
    )

    /** Bilinmeyen ya da boş anahtar varsayılana (Gece moru) düşer. */
    fun of(key: String?): Theme = ALL.firstOrNull { it.key == key } ?: ALL[0]

    /** Geçerli tema; süreç açılırken ve seçim değişince [load] ile ayardan okunur. */
    @Volatile var current: Theme = ALL[0]; private set
    /** Perdenin ve baloncuğun vurgu rengi (halka, etkin adım, rozet). */
    val accent: Int get() = current.acc
    /** Vurgunun açık tonu (küçük başlık, simge). */
    val accent2: Int get() = current.acc2

    /** Ayardaki temayı geçerli yapar; değiştiyse true. */
    fun load(ctx: Context): Boolean {
        val t = try { of(Prefs(ctx).coverTheme) } catch (_: Throwable) { ALL[0] }
        val changed = t.key != current.key
        current = t
        return changed
    }

    /** Yalnız test: geçerli temayı ayara yazmadan değiştirir. */
    internal fun setForTest(key: String) { current = of(key) }

    /**
     * Seçim ekranındaki kutuya dokunuş. Hazır tema seçilince sürücünün kendi resmi kapanır (dosya silinmez);
     * "Kendi resmin" seçilince resim açılır, vurgu son seçilen temadan gelmeye devam eder.
     */
    fun choose(ctx: Context, key: String) {
        val p = Prefs(ctx)
        if (key == PHOTO) p.coverPhoto = true
        else { p.coverTheme = of(key).key; p.coverPhoto = false }
        load(ctx)
        Recorder.log(ctx, "PERDE", "Arka plan seçildi: " + (if (key == PHOTO) "kendi resmi (vurgu ${current.name})" else current.name + " (${current.kind})"))
    }

    // ------------------------------------------------------------ sürücünün kendi resmi

    /** Seçim ekranında on temanın yanında listelenen "Kendi resmin" kutusunun anahtarı. */
    const val PHOTO = "resim"

    /** Sürücünün seçtiği resim dosyası (varsa; açık olup olmadığına bakmaz). */
    fun photoFile(ctx: Context): File? = try {
        val chosen = Prefs(ctx).coverWallpaper
        val f = if (chosen.isNotBlank()) File(chosen) else File(ctx.filesDir, Cover.BG_FILE)
        if (f.exists()) f else null
    } catch (_: Throwable) { null }

    /** Perde zemininde kullanılacak resim: yalnız "Kendi resmin" seçiliyse ve dosya duruyorsa. */
    fun activePhoto(ctx: Context): File? = if (usesPhoto(Prefs(ctx).coverPhoto, photoFile(ctx) != null)) photoFile(ctx) else null

    /** Saf kural: resim zemin olur mu. */
    fun usesPhoto(photoOn: Boolean, fileExists: Boolean) = photoOn && fileExists

    /** Seçim ekranında işaretli kutunun anahtarı. */
    fun selectedKey(themeKey: String?, photoOn: Boolean, fileExists: Boolean) = if (usesPhoto(photoOn, fileExists)) PHOTO else of(themeKey).key

    // ------------------------------------------------------------ okunurluk

    /** Perdedeki ikincil yazı: %82 beyaz (taslak). */
    val SECOND: Int = Color.argb(209, 255, 255, 255)

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
    }

    /** [fg] rengi (saydamlığıyla) [bg] üstünde: WCAG kontrast oranı. */
    fun contrast(fg: Int, bg: Int): Double {
        val a = Color.alpha(fg) / 255f
        val mixed = Ui.blend(Color.rgb(Color.red(bg), Color.green(bg), Color.blue(bg)), Ui.withAlpha(fg, 255), a)
        val l1 = lum(mixed); val l2 = lum(bg)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    /** Cam kutu (beyazın [alpha]/255'i) zeminin üstüne binince oluşan renk. */
    fun underGlass(bg: Int, alpha: Int = 34): Int = Ui.blend(bg, Color.WHITE, alpha / 255f)

    // ------------------------------------------------------------ doku karoları

    /** Sabit tohumlu tam sayı karması → 0..1. */
    internal fun hash(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1274126177
        h = (h xor (h ushr 13)) * 1103515245
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 65535f
    }

    /**
     * Gren karosu: [n]×[n] beyaz piksel, saydamlığı sabit tohumlu gürültüden (taslaktaki feTurbulence karşılığı:
     * alfa = 0,42·gürültü − 0,155, alt sınır 0). Kenarları sarmalıdır: yan yana dizilince ek yeri görünmez.
     */
    internal fun grain(n: Int, seed: Int = 4): IntArray {
        val raw = FloatArray(n * n) { hash(it % n, it / n, seed) }
        fun at(x: Int, y: Int) = raw[((y + n) % n) * n + (x + n) % n]
        return IntArray(n * n) { i ->
            val x = i % n; val y = i / n
            // İki oktav: komşularla yumuşatılmış kaba katman + ham ince katman
            val soft = (at(x, y) * 4f + at(x - 1, y) + at(x + 1, y) + at(x, y - 1) + at(x, y + 1)) / 8f
            val fine = hash(x, y, seed + 17)
            val v = (0.5f + (soft - 0.5f) * 0.6f + (fine - 0.5f) * 0.2f).coerceIn(0f, 1f)
            val a = (0.42f * v - 0.155f).coerceIn(0f, 1f)
            Color.argb((a * 255f).toInt(), 255, 255, 255)
        }
    }

    /** Örgü karosu (6×6 birim): çapraz iki açık kare (%3,2 beyaz) ve iki koyu kare (%14 siyah). */
    internal fun weave(unit: Int): IntArray {
        val n = 6 * unit; val half = 3 * unit
        val light = Color.argb(8, 255, 255, 255); val dark = Color.argb(36, 0, 0, 0)
        return IntArray(n * n) { i -> if (((i % n) < half) == ((i / n) < half)) light else dark }
    }

    private val tiles = HashMap<String, Bitmap>()
    /** Kaç kez karo üretildi (test: önbellek çalışıyor mu). */
    @Volatile internal var tileBuilds = 0; private set

    /** Karonun piksel ölçeği (1 dp kaç piksel çizilir): ekran yoğunluğu, en çok 3; büyük karolarda en çok 2 (bellek). */
    internal fun tileScale(tex: Tex, density: Float): Int =
        ceil(density.toDouble()).toInt().coerceIn(1, if (tex == Tex.GRAIN || tex == Tex.TOPO) 2 else 3)

    /** Doku karosu: ilk istekte çizilir, sonra aynı Bitmap döner. */
    fun tile(tex: Tex, density: Float): Bitmap? {
        if (tex == Tex.NONE) return null
        val k = tileScale(tex, density)
        val key = tex.name + k
        synchronized(tiles) {
            tiles[key]?.let { if (!it.isRecycled) return it }
            val b = build(tex, k)
            tiles[key] = b; tileBuilds++
            return b
        }
    }

    private fun build(tex: Tex, k: Int): Bitmap {
        val n = tex.tileDp * k
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        when (tex) {
            Tex.WEAVE -> b.setPixels(weave(k), 0, n, 0, 0, n, n)
            Tex.GRAIN -> {
                // Gürültü 1 dp'lik tanelerle üretilir, karoya iki doğrultuda yumuşak büyütülür
                val m = tex.tileDp; val g = grain(m)
                val px = IntArray(n * n) { i ->
                    val fx = (i % n) / k.toFloat(); val fy = (i / n) / k.toFloat()
                    val x0 = fx.toInt() % m; val y0 = fy.toInt() % m; val x1 = (x0 + 1) % m; val y1 = (y0 + 1) % m
                    val tx = fx - fx.toInt(); val ty = fy - fy.toInt()
                    fun a(x: Int, y: Int) = Color.alpha(g[y * m + x]).toFloat()
                    val top = a(x0, y0) + (a(x1, y0) - a(x0, y0)) * tx
                    val bot = a(x0, y1) + (a(x1, y1) - a(x0, y1)) * tx
                    Color.argb((top + (bot - top) * ty).toInt().coerceIn(0, 255), 255, 255, 255)
                }
                b.setPixels(px, 0, n, 0, 0, n, n)
            }
            Tex.GRID -> {
                val c = Canvas(b); val p = Paint().apply { color = Color.argb(17, 255, 255, 255) }
                val w = k.toFloat()
                c.drawRect(0f, 0f, n.toFloat(), w, p); c.drawRect(0f, w, w, n.toFloat(), p)
            }
            Tex.TOPO -> {
                val c = Canvas(b); c.scale(k.toFloat(), k.toFloat())
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = Color.argb(19, 255, 255, 255) }
                // Eş yükselti eğrileri: karonun iki ucunda aynı yükseklikte biter, yan yana dizilince sürer
                fun wave(y0: Float, a: FloatArray) = c.drawPath(Path().apply {
                    moveTo(0f, y0); cubicTo(a[0], a[1], a[2], a[3], a[4], a[5])
                    cubicTo(2 * a[4] - a[2], 2 * a[5] - a[3], a[6], a[7], 240f, y0)
                }, p)
                wave(40f, floatArrayOf(40f, 20f, 80f, 70f, 120f, 50f, 200f, 10f))
                wave(70f, floatArrayOf(40f, 52f, 82f, 100f, 122f, 80f, 200f, 44f))
                wave(104f, floatArrayOf(44f, 90f, 84f, 132f, 124f, 112f, 198f, 82f))
                wave(200f, floatArrayOf(40f, 180f, 70f, 226f, 120f, 206f, 200f, 176f))
                wave(226f, floatArrayOf(40f, 208f, 72f, 250f, 120f, 232f, 200f, 204f))
                wave(12f, floatArrayOf(50f, -4f, 90f, 30f, 130f, 14f, 200f, -6f))
                fun hill(cx: Float, cy: Float, rot: Float, vararg r: Float) {
                    c.save(); c.rotate(rot, cx, cy)
                    var i = 0
                    while (i + 1 < r.size) { c.drawOval(RectF(cx - r[i], cy - r[i + 1], cx + r[i], cy + r[i + 1]), p); i += 2 }
                    c.restore()
                }
                hill(70f, 156f, -8f, 46f, 20f, 30f, 11f, 13f, 4f)
                hill(182f, 150f, 10f, 36f, 17f, 19f, 8f)
            }
            Tex.NONE -> {}
        }
        return b
    }

    // ------------------------------------------------------------ zemin

    /** Geçiş çizgisinin uçları (CSS linear-gradient kuralı): x0, y0, x1, y1. */
    internal fun line(w: Float, h: Float, angle: Float): FloatArray {
        val r = Math.toRadians(angle.toDouble())
        val dx = sin(r).toFloat(); val dy = -cos(r).toFloat()
        val len = abs(w * dx) + abs(h * dy)
        return floatArrayOf(w / 2 - dx * len / 2, h / 2 - dy * len / 2, w / 2 + dx * len / 2, h / 2 + dy * len / 2)
    }

    /**
     * Perde zemini. [fixed] verilmezse her çizimde geçerli temaya bakar: tema değişince görünümü yeniden çizdirmek
     * ([android.view.View.invalidate]) yeter, arka planı yeniden atamak gerekmez. Boya nesneleri yalnız tema ya da
     * ölçü değişince yeniden kurulur.
     */
    class Backdrop(private val density: Float, private val fixed: Theme? = null, private val radiusDp: Float = 0f) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tex = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var built = ""
        private var hasTex = false
        private val r = RectF()

        private fun prepare(t: Theme) {
            val b = bounds
            val key = t.key + "|" + b.width() + "x" + b.height()
            if (key == built) return
            built = key
            val l = line(b.width().toFloat(), b.height().toFloat(), t.angle)
            fill.shader = if (t.c0 == t.c1 && t.c1 == t.c2) null else
                LinearGradient(b.left + l[0], b.top + l[1], b.left + l[2], b.top + l[3], intArrayOf(t.c0, t.c1, t.c2), floatArrayOf(0f, t.mid, 1f), Shader.TileMode.CLAMP)
            fill.color = t.c0
            val bmp = tile(t.tex, density)
            hasTex = bmp != null
            tex.shader = bmp?.let {
                BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                    val s = density / tileScale(t.tex, density)
                    setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(b.left.toFloat(), b.top.toFloat()) })
                }
            }
        }

        override fun draw(c: Canvas) {
            if (bounds.isEmpty) return
            prepare(fixed ?: CoverTheme.current)
            r.set(bounds)
            val rad = radiusDp * density
            if (rad > 0f) { c.drawRoundRect(r, rad, rad, fill); if (hasTex) c.drawRoundRect(r, rad, rad, tex) }
            else { c.drawRect(r, fill); if (hasTex) c.drawRect(r, tex) }
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = if (radiusDp > 0f) PixelFormat.TRANSLUCENT else PixelFormat.OPAQUE
    }

    fun backdrop(ctx: Context, fixed: Theme? = null, radiusDp: Float = 0f): Drawable =
        Backdrop(ctx.resources.displayMetrics.density, fixed, radiusDp)
}
