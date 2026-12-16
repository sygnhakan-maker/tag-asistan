package com.hakan.tagasistan

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Perdenin süsleri (v0.9.52): yalnız çizim, hiçbir eylem taşımaz. Ağır bulanıklık / gölge yok; tek bir radyal
 * gradyan ve birkaç yay. Renk geçişleri [Ui.Motion.MORPH] sürer, sürekli hareket yok.
 */

/** Ekranın üst ortasından yayılan, durum renginde soluk ışık. */
class StatusGlow(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var color = Color.TRANSPARENT
    private var alpha0 = 0
    private var anim: ValueAnimator? = null
    private var target = Int.MIN_VALUE

    /** [tone]: durum rengi; duvar kâğıdı varken ışık daha soluk (resim zaten renkli). */
    fun setTone(tone: Int, wallpaper: Boolean) {
        val a = if (wallpaper) 46 else 74
        val want = Ui.withAlpha(tone, a)
        if (want == target) return
        target = want
        anim?.cancel()
        val from = color
        if (from == Color.TRANSPARENT || !isAttachedToWindow) { color = want; rebuild(); return }
        anim = ValueAnimator.ofObject(ArgbEvaluator(), from, want).apply {
            duration = Ui.Motion.MORPH
            interpolator = Ui.Motion.ease()
            addUpdateListener { color = it.animatedValue as Int; rebuild() }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); rebuild() }

    private fun rebuild() {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = max(w, h) * 0.62f
        paint.shader = RadialGradient(w / 2f, h * 0.16f, r,
            intArrayOf(color, Ui.withAlpha(color, Color.alpha(color) / 3), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        invalidate()
    }

    override fun onDraw(c: Canvas) { if (paint.shader != null) c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint) }
}

/**
 * Teklif kartındaki yay gösterge: 240°'lik yay kırmızı / amber / yeşil üç bölgeye ayrılır (eşikler ayardan); net
 * ₺/km'nin yerine kadar seviye renginde dolu yay ve beyaz bir nokta. Ortada karar simgesi.
 */
class ArcGauge(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()
    private var value = 0.0; private var low = 0.0; private var high = 1.0
    private var level = Ui.SUCCESS
    private var icon: Drawable? = null
    private val d = ctx.resources.displayMetrics.density

    fun set(value: Double, low: Double, high: Double, levelColor: Int, icon: Drawable) {
        this.value = value; this.low = low; this.high = max(high, low + 0.01)
        this.level = levelColor; this.icon = icon
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val sw = 6f * d
        val r = minOf(w, h) / 2f - sw
        val cx = w / 2f; val cy = h / 2f
        oval.set(cx - r, cy - r, cx + r, cy + r)
        val start = 150f; val sweep = 240f
        val maxV = high * 1.5
        fun ang(v: Double) = (v.coerceIn(0.0, maxV) / maxV * sweep).toFloat()
        val gap = 4f
        paint.strokeWidth = sw
        fun seg(a: Float, b: Float, col: Int) {
            if (b - a <= gap) return
            paint.color = col; c.drawArc(oval, start + a + gap / 2, b - a - gap, false, paint)
        }
        seg(0f, ang(low), Ui.withAlpha(Ui.DANGER, 70))
        seg(ang(low), ang(high), Ui.withAlpha(Ui.WARNING, 70))
        seg(ang(high), sweep, Ui.withAlpha(Ui.SUCCESS, 70))
        val a = ang(value)
        paint.color = level
        if (a > 1f) c.drawArc(oval, start, a, false, paint)
        val rad = Math.toRadians((start + a).toDouble())
        val px = cx + r * cos(rad).toFloat(); val py = cy + r * sin(rad).toFloat()
        dot.color = Ui.BG; c.drawCircle(px, py, sw * 0.95f, dot)
        dot.color = Color.WHITE; c.drawCircle(px, py, sw * 0.6f, dot)
        icon?.let {
            val s = (26 * d).toInt()
            it.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
            it.draw(c)
        }
    }
}
