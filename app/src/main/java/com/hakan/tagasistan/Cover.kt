package com.hakan.tagasistan

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Perde: vardiya açıkken Martı'nın üstünü örten sade tam ekran.
 * Üzerinde Martı adı, logosu ya da rengi yoktur. Martı arkada çalışmaya devam eder;
 * butonlar Martı'daki düğmelere erişilebilirlik komutuyla basar (dokunuş değil).
 */
class Cover(private val ctx: Context, private val onPeek: () -> Unit) {

    data class Btn(val label: String, val color: Int, val action: () -> Unit)

    data class State(
        val title: String,
        val big: String,
        val bigColor: Int,
        val line: String,
        val buttons: List<Btn>,
        val note: String = "",
    )

    companion object {
        val BG: Int = Color.rgb(12, 12, 14)
        val CARD: Int = Color.rgb(34, 34, 40)
        val FG: Int = Color.rgb(238, 238, 240)
        val DIM: Int = Color.rgb(140, 140, 150)
        val GREEN: Int = Color.rgb(30, 150, 70)
        val YELLOW: Int = Color.rgb(200, 150, 20)
        val RED: Int = Color.rgb(190, 50, 50)
        val BLUE: Int = Color.rgb(45, 105, 210)
        val GRAY: Int = Color.rgb(60, 60, 68)
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val h = Handler(Looper.getMainLooper())
    private val clockFmt = SimpleDateFormat("HH:mm", Locale("tr", "TR"))
    private val dateFmt = SimpleDateFormat("d MMMM EEEE", Locale("tr", "TR"))

    var isShown = false
        private set
    private var keypadOpen = false
    private var lastState: State? = null

    private fun dp(v: Int) = (v * density).toInt()

    private fun tv(size: Float, color: Int = FG, bold: Boolean = false) = TextView(ctx).apply {
        textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private val clockTv = tv(64f, FG, true)
    private val dateTv = tv(16f, DIM)
    private val titleTv = tv(15f, DIM, true)
    private val bigTv = tv(46f, FG, true)
    private val lineTv = tv(17f, FG)
    private val noteTv = tv(15f, YELLOW, true)
    private val btnBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    private val peekTv = tv(14f, DIM).apply {
        text = "Alttaki uygulamayı göster"
        setPadding(dp(12), dp(14), dp(12), dp(14))
        setOnClickListener { onPeek() }
    }

    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(BG)
        setPadding(dp(18), dp(40), dp(18), dp(18))
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true   // altına dokunuş geçmesin
        addView(clockTv)
        addView(dateTv)
        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        addView(titleTv)
        addView(bigTv)
        addView(lineTv)
        addView(noteTv)
        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        addView(btnBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(peekTv)
    }

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.OPAQUE
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private val clockTick = object : Runnable {
        override fun run() {
            val now = Date()
            clockTv.text = clockFmt.format(now)
            dateTv.text = dateFmt.format(now)
            if (isShown) h.postDelayed(this, 15_000)
        }
    }

    fun show() {
        if (isShown) return
        try {
            wm.addView(root, lp)
            isShown = true
            h.removeCallbacks(clockTick)
            h.post(clockTick)
        } catch (e: Exception) {
            Recorder.log(ctx, "PERDE", "Gösterilemedi: ${e.message}")
        }
    }

    fun hide() {
        if (!isShown) return
        try { wm.removeView(root) } catch (_: Exception) {}
        isShown = false
        keypadOpen = false
        h.removeCallbacks(clockTick)
    }

    /** Kısa süre dokunuşları alttaki uygulamaya geçirir (kaydırma hareketi için). */
    fun passThrough(ms: Long) {
        if (!isShown) return
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(root, lp) } catch (_: Exception) {}
        h.postDelayed({
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            if (isShown) try { wm.updateViewLayout(root, lp) } catch (_: Exception) {}
        }, ms)
    }

    /** Aynı içerik tekrar gelirse butonları yeniden kurma (dokunuş yarıda kalmasın). */
    private fun keyOf(s: State) =
        listOf(s.title, s.big, s.bigColor.toString(), s.line, s.note).joinToString("|") +
            "|" + s.buttons.joinToString(",") { it.label + it.color }

    fun render(s: State) {
        if (keypadOpen) return
        val old = lastState
        if (old != null && keyOf(old) == keyOf(s) && btnBox.childCount > 0) {
            lastState = s   // eylemler güncel kalsın
            currentButtons = s.buttons
            return
        }
        lastState = s
        currentButtons = s.buttons
        titleTv.text = s.title
        bigTv.text = s.big
        bigTv.setTextColor(s.bigColor)
        lineTv.text = s.line
        noteTv.text = s.note
        noteTv.visibility = if (s.note.isBlank()) View.GONE else View.VISIBLE
        btnBox.removeAllViews()
        s.buttons.withIndex().chunked(2).forEach { row ->
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { (i, b) ->
                val v = button(b)
                v.setOnClickListener { currentButtons.getOrNull(i)?.action?.invoke() }
                r.addView(v, rowParams())
            }
            btnBox.addView(r)
        }
    }

    private var currentButtons: List<Btn> = emptyList()

    private fun rowParams() = LinearLayout.LayoutParams(0, dp(78), 1f).apply {
        setMargins(dp(5), dp(5), dp(5), dp(5))
    }

    private fun button(b: Btn) = tv(20f, Color.WHITE, true).apply {
        text = b.label
        background = GradientDrawable().apply { setColor(b.color); cornerRadius = dp(18).toFloat() }
        setOnClickListener { b.action() }
    }

    /** 4 haneli kod için tuş takımı. Tamam'a basınca [onDone] çağrılır. */
    fun showKeypad(title: String, onDone: (String) -> Unit) {
        if (!isShown) return
        keypadOpen = true
        var code = ""
        titleTv.text = title
        bigTv.text = "_ _ _ _"
        bigTv.setTextColor(FG)
        lineTv.text = ""
        noteTv.visibility = View.GONE
        fun refresh() {
            bigTv.text = (code + "____".drop(code.length)).toCharArray().joinToString(" ")
        }
        btnBox.removeAllViews()
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Sil", "0", "Tamam")
        keys.chunked(3).forEach { row ->
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { k ->
                val color = when (k) { "Tamam" -> GREEN; "Sil" -> GRAY; else -> CARD }
                r.addView(button(Btn(k, color) {
                    when (k) {
                        "Sil" -> code = code.dropLast(1)
                        "Tamam" -> if (code.length == 4) {
                            keypadOpen = false
                            lastState = null
                            onDone(code)
                        }
                        else -> if (code.length < 4) code += k
                    }
                    refresh()
                }), LinearLayout.LayoutParams(0, dp(70), 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
            }
            btnBox.addView(r)
        }
        val cancel = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        cancel.addView(button(Btn("Vazgeç", GRAY) {
            keypadOpen = false
            lastState = null
            onDone("")
        }), rowParams())
        btnBox.addView(cancel)
    }
}
