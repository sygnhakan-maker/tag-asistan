package com.hakan.tagasistan

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * Hızlı temizlikten önceki 1,5 sn'lik "Temizleniyor · vazgeçmek için dokun" şeridi. Perdenin ve baloncuğun üstünde,
 * ekranın üst ortasında durur; dokununca temizlikten vazgeçilir. Yanlış üçlü dokunuşun bedeli (vardiya kapanır,
 * Martı Meşgul olur) yüksek olduğu için şerit zorunludur.
 */
class CleanStrip(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: TextView? = null
    val shown: Boolean get() = view != null

    fun show(text: String, onCancel: () -> Unit) {
        hide()
        val v = TextView(ctx).apply {
            Ui.style(this, Ui.Type.STRONG, Ui.ON_PRIMARY)
            this.text = text
            gravity = Gravity.CENTER
            val ph = Ui.dp(ctx, 22f).toInt(); val pv = Ui.dp(ctx, 16f).toInt()
            setPadding(ph, pv, ph, pv)
            minHeight = Ui.dp(ctx, 56f).toInt()
            background = Ui.shape(ctx, Ui.WARNING, Ui.R_FULL)
            setOnClickListener { onCancel() }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = Ui.dp(ctx, 72f).toInt()
        }
        try {
            wm.addView(v, lp)
            view = v
        } catch (e: Exception) {
            Recorder.log(ctx, "TEMİZLİK", "Vazgeçme şeridi gösterilemedi: ${e.message}")
        }
    }

    fun hide() {
        val v = view ?: return
        view = null
        try { wm.removeView(v) } catch (_: Exception) {}
    }
}
