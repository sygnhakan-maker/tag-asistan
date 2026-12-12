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

/** Her uygulamanın üstünde duran, sürüklenebilir renkli asistan baloncuğu. */
class Bubble(private val ctx: Context, private val onTap: () -> Unit) {

    enum class Mode(val color: Int) {
        IDLE(Color.rgb(60, 60, 66)),
        GOOD(Color.rgb(27, 160, 70)),
        OK(Color.rgb(230, 170, 20)),
        BAD(Color.rgb(205, 40, 40)),
        BUSY(Color.rgb(40, 110, 220)),
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val size = (84 * density).toInt()
    private var shown = false
    private val bg = GradientDrawable().apply { shape = GradientDrawable.OVAL }

    private val view = TextView(ctx).apply {
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        textSize = 15f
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
        setMode(Mode.IDLE, "TAG")
        attachDrag()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag() {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                        if (shown) wm.updateViewLayout(view, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap(); true
                }
                else -> false
            }
        }
    }

    fun show() {
        if (shown) return
        try { wm.addView(view, lp); shown = true } catch (_: Exception) {}
    }

    fun hide() {
        if (!shown) return
        try { wm.removeView(view) } catch (_: Exception) {}
        shown = false
    }

    fun setMode(mode: Mode, text: String) {
        bg.setColor(mode.color)
        bg.setStroke((3 * density).toInt(), Color.argb(200, 255, 255, 255))
        view.text = text
        view.textSize = if (text.length > 9) 12f else 15f
    }
}
