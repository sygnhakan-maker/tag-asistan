package com.hakan.tagasistan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

/**
 * Her uygulamanın üstünde duran, sürüklenebilir sade asistan baloncuğu.
 * Dokununca perde geri gelir; iki kez dokununca (ya da basılı tutunca) uygulama açılır.
 * Üzerinde sadece "Co-Pilot" yazar; rakam ya da uygulama adı göstermez.
 * Durum, çevresindeki ışık halkasının renginden anlaşılır.
 */
class Bubble(
    private val ctx: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit = {},
    private val onDoubleTap: () -> Unit = {},
) {

    enum class Mode(val color: Int) {
        // Soluk tonlar: baloncuk dışarıdan bakınca göze batmasın
        IDLE(Color.rgb(96, 102, 112)),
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
    private val bg = GradientDrawable().apply { shape = GradientDrawable.OVAL }

    private val view = TextView(ctx).apply {
        gravity = Gravity.CENTER
        setTextColor(Ui.FG)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 11.5f
        letterSpacing = 0.04f
        text = "Co-Pilot"
        background = bg
        elevation = 8 * density
        setShadowLayer(3f, 0f, 1f, Color.BLACK)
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

    /** Halka rengini değiştirir. [hint] gösterilmez (gizlilik); geriye dönük uyumluluk için duruyor. */
    @Suppress("UNUSED_PARAMETER")
    fun setMode(mode: Mode, hint: String = "") {
        bg.setColor(Color.argb(230, 24, 27, 33))
        val w = if (mode == Mode.IDLE) 1.5f else 2.5f
        bg.setStroke((w * density).toInt(), mode.color)
    }
}
