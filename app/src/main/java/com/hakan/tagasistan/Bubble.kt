package com.hakan.tagasistan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

/**
 * Her uygulamanın üstünde duran, sürüklenebilir sade asistan baloncuğu.
 * Dokununca perde geri gelir; iki kez dokununca (ya da basılı tutunca) uygulama açılır.
 * Para ya da uygulama adı göstermez (yolcu ekranı görebilir). Bakışta okunanlar:
 *  - Beklerken dış halka günlük hedefe ne kadar gelindiğini gösterir (dolan yay).
 *  - Teklif gelince baloncuk kararın rengine bürünür, ortasında ✓ / ! / ✕ çıkar ve kısa bir nabız atar.
 */
class Bubble(
    private val ctx: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit = {},
    private val onDoubleTap: () -> Unit = {},
) {

    enum class Mode(val color: Int) {
        IDLE(Ui.FAINT),
        GOOD(Ui.SUCCESS),
        OK(Ui.WARNING),
        BAD(Ui.DANGER),
        BUSY(Ui.ACCENT),
    }

    private companion object { const val DOUBLE_TAP_MS = 280L }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val size = (74 * density).toInt()
    private var shown = false

    private var mode = Mode.IDLE
    /** Günlük hedefe ilerleme (0..1); hedef yoksa null: halka yalnız durum renginde ince çizgi. */
    private var progress: Float? = null

    private val view = object : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; color = Ui.FG
            typeface = Ui.Type.NAV.face; textSize = Ui.Type.NAV.sp * density; letterSpacing = 0.04f
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        private val rect = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val inset = 4 * density
            val decided = mode == Mode.GOOD || mode == Mode.OK || mode == Mode.BAD
            // Zemin: koyu grafit; kararda kararın soluk tonu
            fill.color = Ui.withAlpha(Ui.SURFACE, 235)
            c.drawCircle(w / 2, h / 2, w / 2 - inset, fill)
            if (decided) {
                fill.color = Ui.withAlpha(mode.color, 70)
                c.drawCircle(w / 2, h / 2, w / 2 - inset, fill)
            }
            // Halka
            ring.strokeWidth = (if (decided) 4f else 3.5f) * density
            c.save(); c.translate(inset - ring.strokeWidth / 2, inset - ring.strokeWidth / 2)
            val rw = w - 2 * inset + ring.strokeWidth
            val p = progress
            when {
                decided -> Charts.drawRing(c, rw, rw, ring, rect, 1f, mode.color)
                p != null -> Charts.drawRing(c, rw, rw, ring, rect, p, if (mode == Mode.BUSY) Ui.ACCENT else Ui.SUCCESS,
                    track = Ui.withAlpha(Ui.FG, 40))
                else -> Charts.drawRing(c, rw, rw, ring, rect, 1f, mode.color)
            }
            c.restore()
            // Orta: kararda simge, beklerken ad
            if (decided) {
                val kind = when (mode) { Mode.GOOD -> Ico.Kind.CHECK; Mode.OK -> Ico.Kind.ALERT; else -> Ico.Kind.CLOSE }
                val s = (30 * density).toInt()
                val d = Ico(kind, Ui.FG, 2.8f)
                d.setBounds(((w - s) / 2).toInt(), ((h - s) / 2).toInt(), ((w + s) / 2).toInt(), ((h + s) / 2).toInt())
                d.draw(c)
            } else {
                val y = h / 2 - (text.descent() + text.ascent()) / 2
                c.drawText("Co-Pilot", w / 2, y, text)
            }
        }
    }.apply {
        elevation = 8 * density
        contentDescription = "Co-Pilot"
    }

    private val lp = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = ctx.resources.displayMetrics.widthPixels - size - (12 * density).toInt()
        y = (220 * density).toInt()
    }

    init {
        setMode(Mode.IDLE)
        attachDrag()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag() {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        var downAt = 0L
        // Tek dokunuş kısa bir süre bekletilir: ikincisi gelirse çift dokunuş sayılır
        val single = Runnable { onTap() }
        var tapPending = false
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false
                    downAt = System.currentTimeMillis(); true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > 12 * density || abs(dy) > 12 * density) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                        if (shown) wm.updateViewLayout(view, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (System.currentTimeMillis() - downAt > 700) onLongPress()
                        else if (tapPending) {
                            tapPending = false
                            view.removeCallbacks(single)
                            onDoubleTap()
                        } else {
                            tapPending = true
                            view.postDelayed({ if (tapPending) { tapPending = false; single.run() } }, DOUBLE_TAP_MS)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** Baloncuğun ekrandaki yeri (asistanın kendi dokunuşu baloncuğa gelmesin diye). */
    /** Çizim testleri için baloncuğun görünümü. */
    internal val viewForTest: View get() = view

    fun rect() = android.graphics.Rect(lp.x, lp.y, lp.x + size, lp.y + size)

    fun show() {
        if (shown) return
        try { wm.addView(view, lp); shown = true } catch (_: Exception) {}
    }

    fun hide() {
        if (!shown) return
        try { wm.removeView(view) } catch (_: Exception) {}
        shown = false
    }

    /** Durumu değiştirir. [hint] gösterilmez (gizlilik); geriye dönük uyumluluk için duruyor. */
    @Suppress("UNUSED_PARAMETER")
    fun setMode(mode: Mode, hint: String = "") {
        val was = this.mode
        this.mode = mode
        view.invalidate()
        // Yeni karar: kısa nabız (göz ucuyla fark edilsin)
        val decided = mode == Mode.GOOD || mode == Mode.OK || mode == Mode.BAD
        if (decided && was != mode && shown) {
            view.animate().cancel()
            view.scaleX = 1f; view.scaleY = 1f
            view.animate().scaleX(1.12f).scaleY(1.12f).setDuration(140).withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
            }.start()
        }
    }

    /** Günlük hedefe ilerleme (0..1, fazlası dolu halka). null: hedef yok. */
    fun setProgress(p: Float?) {
        if (p == progress) return
        progress = p?.coerceIn(0f, 1f)
        view.invalidate()
    }
}
