package com.hakan.tagasistan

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
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.random.Random

/**
 * v0.9.52 baloncuk temaları: sekmenin ve iş kartının dokulu zemini. Dokular resim dosyası değil, bir kez üretilen küçük
 * döşemeler (BitmapShader) ve gradyanlar; bellek ve çizim maliyeti düşük. Halka, yazı ve düğme renkleri her temada
 * aynı (durum rengi anlamı değişmez); yalnız zemin değişir.
 */
object BubbleSkin {
    enum class Theme(val key: String, val label: String) {
        KARBON("karbon", "Karbon"),
        METAL("metal", "Fırçalı metal"),
        CAM("cam", "Gece camı"),
        ASFALT("asfalt", "Asfalt"),
        DUZ("duz", "Düz");

        companion object {
            fun of(key: String): Theme = values().firstOrNull { it.key == key } ?: KARBON
        }
    }

    private val tiles = HashMap<String, Bitmap>()

    private fun tile(theme: Theme, density: Float): Bitmap? = tiles.getOrPut(theme.key + density) {
        when (theme) {
            Theme.KARBON -> carbon(density)
            Theme.METAL -> brushed(density)
            Theme.ASFALT -> grain(density, Color.TRANSPARENT, 30)
            Theme.CAM -> grain(density, Color.TRANSPARENT, 14)
            Theme.DUZ -> return null
        }
    }

    /** Karbon örgü: 2x2 hücrede dönüşümlü yatay / dikey parlak şeritler. */
    private fun carbon(density: Float): Bitmap {
        val cell = (5 * density).toInt().coerceAtLeast(4)
        val b = Bitmap.createBitmap(cell * 2, cell * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(17, 18, 21))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun weave(x: Int, y: Int, horizontal: Boolean) {
            val r = RectF(x.toFloat(), y.toFloat(), (x + cell).toFloat(), (y + cell).toFloat())
            p.shader = if (horizontal) LinearGradient(r.left, r.top, r.left, r.bottom,
                intArrayOf(Color.rgb(24, 26, 30), Color.rgb(46, 49, 55), Color.rgb(22, 23, 27)), null, Shader.TileMode.CLAMP)
            else LinearGradient(r.left, r.top, r.right, r.top,
                intArrayOf(Color.rgb(20, 21, 25), Color.rgb(38, 41, 46), Color.rgb(19, 20, 24)), null, Shader.TileMode.CLAMP)
            r.inset(density * 0.4f, density * 0.4f)
            c.drawRoundRect(r, density, density, p)
        }
        weave(0, 0, true); weave(cell, 0, false); weave(0, cell, false); weave(cell, cell, true)
        return b
    }

    /** Fırçalı metal: yatay ince çizgiler, rastgele parlaklık (sabit tohum: her açılışta aynı). */
    private fun brushed(density: Float): Bitmap {
        val w = (96 * density).toInt(); val h = (48 * density).toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(52, 56, 62))
        val p = Paint().apply { strokeWidth = 1f }
        val rnd = Random(7)
        for (y in 0 until h) {
            val v = rnd.nextInt(-14, 15)
            p.color = Color.argb(70, (128 + v * 4).coerceIn(0, 255), (128 + v * 4).coerceIn(0, 255), (132 + v * 4).coerceIn(0, 255))
            var x = 0f
            while (x < w) {
                val len = rnd.nextInt(8, 40) * density
                p.alpha = rnd.nextInt(20, 90)
                c.drawLine(x, y.toFloat(), x + len, y.toFloat(), p)
                x += len + rnd.nextInt(2, 10) * density
            }
        }
        return b
    }

    /** İnce kumlanma (asfalt, cam): küçük rastgele noktalar. */
    private fun grain(density: Float, base: Int, amount: Int): Bitmap {
        val s = (64 * density).toInt()
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        b.eraseColor(base)
        val rnd = Random(11)
        val n = s * s / 7
        repeat(n) {
            val x = rnd.nextInt(s); val y = rnd.nextInt(s)
            val light = rnd.nextBoolean()
            val a = rnd.nextInt(amount / 2, amount + 1)
            b.setPixel(x, y, if (light) Color.argb(a, 255, 255, 255) else Color.argb(a * 2, 0, 0, 0))
        }
        return b
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()

    /**
     * [rect] içine, [radius] köşeli, temanın zeminini çizer. [alpha]: 0..255 (morph sırasında sekme yarı saydam).
     */
    fun draw(c: Canvas, rect: RectF, radius: Float, theme: Theme, density: Float, alpha: Int = 255) {
        path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        val save = c.save()
        c.clipPath(path)
        paint.shader = null; paint.alpha = alpha
        when (theme) {
            Theme.DUZ -> { paint.color = Ui.withAlpha(Ui.SURFACE, alpha); c.drawRect(rect, paint) }
            Theme.KARBON -> {
                fillTile(c, rect, theme, density, alpha)
                // üstten hafif parlama
                paint.shader = LinearGradient(rect.left, rect.top, rect.left, rect.bottom,
                    Color.argb(36, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                paint.alpha = alpha; c.drawRect(rect, paint)
            }
            Theme.METAL -> {
                fillTile(c, rect, theme, density, alpha)
                // çapraz ışık süpürmesi + koyulaştırma (yazı okunsun)
                paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(Color.argb(40, 255, 255, 255), Color.argb(0, 255, 255, 255), Color.argb(28, 255, 255, 255), Color.argb(0, 0, 0, 0)),
                    floatArrayOf(0f, 0.35f, 0.55f, 1f), Shader.TileMode.CLAMP)
                paint.alpha = alpha; c.drawRect(rect, paint)
                paint.shader = null; paint.color = Color.argb(alpha * 120 / 255, 10, 11, 13); c.drawRect(rect, paint)
            }
            Theme.CAM -> {
                paint.color = Color.argb(alpha, 14, 16, 26); c.drawRect(rect, paint)
                val r = maxOf(rect.width(), rect.height())
                paint.shader = RadialGradient(rect.left + rect.width() * 0.15f, rect.top, r * 0.9f,
                    Color.argb(110, 76, 92, 190), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                paint.alpha = alpha; c.drawRect(rect, paint)
                paint.shader = RadialGradient(rect.right, rect.bottom, r * 0.8f,
                    Color.argb(90, 40, 150, 140), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                paint.alpha = alpha; c.drawRect(rect, paint)
                fillTile(c, rect, theme, density, alpha)
            }
            Theme.ASFALT -> {
                paint.color = Color.argb(alpha, 34, 36, 40); c.drawRect(rect, paint)
                fillTile(c, rect, theme, density, alpha)
                // kenarda sarı kesik şerit (yol çizgisi)
                paint.shader = null
                paint.color = Ui.withAlpha(Ui.WARNING, alpha * 150 / 255)
                val sw = 3f * density; val dash = 12f * density
                var y = rect.top + dash / 2
                val x = rect.left + 7f * density
                while (y < rect.bottom) { c.drawRect(x, y, x + sw, minOf(y + dash, rect.bottom), paint); y += dash * 2 }
            }
        }
        c.restoreToCount(save)
        paint.shader = null
    }

    private val m = Matrix()
    private fun fillTile(c: Canvas, rect: RectF, theme: Theme, density: Float, alpha: Int) {
        val t = tile(theme, density) ?: return
        val sh = BitmapShader(t, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        m.reset(); m.setTranslate(rect.left, rect.top); sh.setLocalMatrix(m)
        paint.shader = sh; paint.alpha = alpha
        c.drawRect(rect, paint)
        paint.shader = null
    }

    /** Kart zemini olarak kullanılan çizilebilir: tema + ince kenar. */
    class Bg(private val theme: Theme, private val radius: Float, private val density: Float) : Drawable() {
        private val r = RectF()
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density; color = Ui.EDGE }
        override fun draw(c: Canvas) {
            r.set(bounds)
            draw(c, r, radius, theme, density)
            r.inset(density / 2, density / 2)
            c.drawRoundRect(r, radius, radius, edge)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        override fun getOutline(outline: android.graphics.Outline) {
            outline.setRoundRect(Rect(bounds), radius)
        }
    }
}
