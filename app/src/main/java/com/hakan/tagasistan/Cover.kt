package com.hakan.tagasistan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Perde: vardiya açıkken Martı'nın üstünü sade, kurumsal bir ekranla örter.
 *  - Üstte saat, tarih ve hava durumu (yağmur başlangıç/bitiş saatleri).
 *  - Ortada buzlu cam görünümlü iş kartı (durum, süre, adresler, ödeme).
 *  - Altta çizgi simgeli kısayol düğmeleri.
 *  - Yukarı ya da yana kaydırınca Haritalar'a geçilir ([onSwipe]).
 * Martı arkada çalışmaya devam eder; düğmeler Martı'ya erişilebilirlik komutuyla basar.
 */
class Cover(
    private val ctx: Context,
    private val onPeek: () -> Unit,
    private val onSwipe: () -> Unit,
) {
    data class Btn(val label: String, val icon: Ico.Kind? = null, val color: Int = 0, val action: () -> Unit)

    data class State(
        val caption: String,
        val big: String,
        val bigColor: Int = FG,
        val lines: List<String> = emptyList(),
        val note: String = "",
        val cardButtons: List<Btn> = emptyList(),
        val shortcuts: List<Btn> = emptyList(),
        val today: String = "",
        val extra: String = "",
        /** Ödeme durumu satırı (Enpara'dan geldi / nakit alındı / bekleniyor). */
        val pay: String = "",
        val payColor: Int = FG,
        /** Yolcuyla son yazışmalar ("Yolcu: ...", "Sen: ..."). */
        val chat: List<String> = emptyList(),
    )

    companion object {
        val FG: Int = Color.rgb(240, 243, 248)
        val DIM: Int = Color.argb(170, 240, 243, 248)
        val GREEN: Int = Ui.SUCCESS
        val YELLOW: Int = Ui.WARNING
        val RED: Int = Ui.DANGER
        val BLUE: Int = Ui.ACCENT
        val GRAY: Int = Color.argb(1, 0, 0, 0)          // "nötr" düğme işareti (cam görünümlü çizilir)
        private val GLASS = Color.argb(178, 12, 17, 26)
        private val GLASS_LIGHT = Color.argb(34, 255, 255, 255)
        private val HAIRLINE = Color.argb(40, 255, 255, 255)
        const val BG_FILE = "perde_arka.jpg"
        private const val TAP_GUARD_MS = 900L
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val h = Handler(Looper.getMainLooper())
    private val tr = Locale("tr", "TR")
    private val clockFmt = SimpleDateFormat("HH:mm", tr)
    private val dateFmt = SimpleDateFormat("d MMMM EEEE", tr)

    var isShown = false
        private set
    var codeOpen = false
        private set
    private var shownAt = 0L
    private var lastSig = ""
    private var lastButtonsSig = "-"
    private var cardActions: List<Btn> = emptyList()
    private var shortcutActions: List<Btn> = emptyList()

    private fun dp(v: Int) = (v * density).toInt()
    private fun dpf(v: Float) = v * density

    /** Perde yeni geldiyse az önce Martı'ya yapılmış dokunuş düğmeye denk gelmesin. */
    private fun guarded(action: () -> Unit) {
        if (System.currentTimeMillis() - shownAt < TAP_GUARD_MS) return
        action()
    }

    private fun tv(size: Float, color: Int = FG, face: Typeface = Ui.REGULAR) = TextView(ctx).apply {
        textSize = size; setTextColor(color); typeface = face
        setShadowLayer(6f, 0f, 1f, Color.argb(90, 0, 0, 0))
        includeFontPadding = false
    }

    private fun overline(text: String = "") = tv(11f, DIM, Ui.MEDIUM).apply {
        this.text = text; letterSpacing = 0.12f; isAllCaps = true
    }

    private fun glass(radiusDp: Int, fill: Int = GLASS) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dpf(radiusDp.toFloat()); setStroke(dp(1).coerceAtLeast(1), HAIRLINE)
    }

    private fun mlp(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { setMargins(0, dp(top), 0, dp(bottom)) }

    // ------------------------------------------------------------ görünümler

    private val bgImage = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val scrim = View(ctx).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(110, 0, 0, 0), Color.argb(20, 0, 0, 0), Color.argb(150, 0, 0, 0)))
    }

    // Üst bilgi: saat/tarih solda, hava sağda
    private val clockTv = tv(68f, FG, Ui.LIGHT).apply {
        maxLines = 1; setSingleLine(true); letterSpacing = -0.02f
        setAutoSizeTextTypeUniformWithConfiguration(36, 68, 2, android.util.TypedValue.COMPLEX_UNIT_SP)
    }
    private val dateTv = tv(15f, DIM, Ui.MEDIUM).apply { setPadding(dp(2), dp(4), 0, 0) }
    private val wIcon = ImageView(ctx)
    private val wTempTv = tv(28f, FG, Ui.LIGHT).apply { setPadding(dp(8), 0, 0, 0) }
    private val wLabelTv = tv(13f, DIM, Ui.MEDIUM).apply { gravity = Gravity.END; setPadding(0, dp(4), 0, 0) }
    private val wRainTv = tv(12.5f, FG).apply { gravity = Gravity.END; setPadding(0, dp(6), 0, 0) }
    private val wNextTv = tv(12f, DIM).apply { gravity = Gravity.END; setPadding(0, dp(2), 0, 0) }

    private val header = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        val left = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(clockTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(78)))
            addView(dateTv)
        }
        val right = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(8), dp(12), 0, 0)
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END
                addView(wIcon, LinearLayout.LayoutParams(dp(28), dp(28)))
                addView(wTempTv)
            }
            addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END })
            addView(wLabelTv); addView(wRainTv); addView(wNextTv)
        }
        addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.35f))
        addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    // Özet kartı: bugün ve sıradaki iş
    private val todayTv = tv(14f, FG)
    private val extraTv = tv(14f, FG).apply { setPadding(0, dp(6), 0, 0) }
    private val smallCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(16)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(overline("Bugün"), mlp(bottom = 6))
        addView(todayTv); addView(extraTv)
    }

    // Yazışma kartı
    private val chatTv = tv(14f, FG).apply { setLineSpacing(dpf(4f), 1f) }
    private val chatCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(16)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        visibility = View.GONE
        addView(overline("Yolcuyla yazışma"), mlp(bottom = 6))
        addView(chatTv)
    }

    // Ana iş kartı
    private val dot = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.ACCENT) } }
    private val captionTv = overline()
    private val captionRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
        addView(captionTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }
    private val bigTv = tv(32f, FG, Ui.MEDIUM).apply { setPadding(0, dp(8), 0, dp(2)); letterSpacing = -0.01f }
    private val divider = View(ctx).apply { setBackgroundColor(HAIRLINE) }
    private val linesTv = tv(15f, FG).apply { setLineSpacing(dpf(5f), 1f) }
    private val payTv = tv(15f, FG, Ui.MEDIUM).apply { setPadding(0, dp(10), 0, 0) }
    private val noteTv = tv(13.5f, Ui.WARNING, Ui.MEDIUM).apply { setPadding(0, dp(10), 0, 0) }
    private val cardBtnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
    private val mainCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(22)
        setPadding(dp(18), dp(16), dp(18), dp(18))
        addView(captionRow); addView(bigTv)
        addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply { setMargins(0, dp(10), 0, dp(10)) })
        addView(linesTv); addView(payTv); addView(noteTv); addView(cardBtnRow)
    }

    // Kod kartı: dört hane kutusu + tuş takımı
    private val codeTitleTv = overline("Yolcu kodu")
    private val digitBoxes = List(4) {
        tv(30f, FG, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
    }
    private val digitRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        setPadding(0, dp(12), 0, dp(10))
        digitBoxes.forEach { addView(it, LinearLayout.LayoutParams(dp(58), dp(66)).apply { setMargins(dp(5), 0, dp(5), 0) }) }
    }
    private val codeStatusTv = tv(13.5f, DIM).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(10)) }
    private val keyBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val codeCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(22)
        setPadding(dp(14), dp(16), dp(14), dp(14))
        visibility = View.GONE
        addView(codeTitleTv, mlp().apply { leftMargin = dp(4) })
        addView(digitRow); addView(codeStatusTv); addView(keyBox)
    }

    private val shortcutRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(0, dp(16), 0, dp(4))
    }

    private val hintTv = tv(12f, DIM).apply {
        text = "Haritalar için yukarı kaydırın"
        gravity = Gravity.CENTER_VERTICAL
        setCompoundDrawablesRelative(Ui.icon(ctx, Ico.Kind.UP, DIM, 14f, 2f), null, null, null)
        compoundDrawablePadding = dp(6)
    }
    private val peekTv = tv(12f, FG, Ui.MEDIUM).apply {
        text = "Martı'yı göster"
        background = Ui.pressable(ctx, GLASS_LIGHT, 14f)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setOnClickListener { guarded(onPeek) }
    }
    private val bottomRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, 0)
        addView(hintTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(peekTv)
    }

    private val content = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(44), dp(20), dp(18))
        addView(header)
        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        addView(smallCard, mlp(bottom = 10))
        addView(chatCard, mlp(bottom = 10))
        addView(mainCard, mlp())
        addView(codeCard, mlp())
        addView(shortcutRow, mlp())
        addView(bottomRow, mlp())
    }

    // Selfie: ortası şeffaf pencere, altta kamera görünür (yüzünü görürsün), üst ve alt koyu bant
    private val selfieTitle = tv(18f, FG, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
    private val selfieInfo = tv(14.5f, Ui.WARNING).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
    private val selfieBtns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private var selfieActions: List<Btn> = emptyList()
    private val selfieLayer = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(235, 8, 11, 16))
            setPadding(dp(16), dp(48), dp(16), dp(14))
            addView(selfieTitle); addView(selfieInfo)
        }
        val bottom = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(235, 8, 11, 16))
            setPadding(dp(16), dp(14), dp(16), dp(30))
            addView(selfieBtns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(60)))
        }
        addView(top, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        addView(bottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    var selfieOpen = false
        private set

    /** Büyük, tam genişlikte düğme (kart ve selfie). */
    private fun wideButton(b: Btn, onTap: () -> Unit) = tv(16.5f, Color.WHITE, Ui.MEDIUM).apply {
        text = b.label; gravity = Gravity.CENTER
        val neutral = b.color == 0 || b.color == GRAY
        background = if (neutral) Ui.pressable(ctx, GLASS_LIGHT, 14f, HAIRLINE) else Ui.pressable(ctx, b.color, 14f)
        b.icon?.let {
            setCompoundDrawablesRelative(Ui.icon(ctx, it, Color.WHITE, 20f, 2.1f), null, null, null)
            compoundDrawablePadding = dp(8)
        }
        setShadowLayer(0f, 0f, 0f, 0)
        setOnClickListener { guarded(onTap) }
    }

    /** Kamera penceresini açar: ortası şeffaf, kendi yüzünü görürsün. */
    fun openSelfie(title: String, info: String, buttons: List<Btn>) {
        selfieActions = buttons
        selfieTitle.text = title
        selfieInfo.text = info
        if (!selfieOpen) {
            selfieOpen = true
            selfieBtns.removeAllViews()
            buttons.forEachIndexed { i, b ->
                val v = wideButton(b) { selfieActions.getOrNull(i)?.action?.invoke() }
                selfieBtns.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
            }
            root.setBackgroundColor(Color.TRANSPARENT)
            bgImage.visibility = View.GONE; scrim.visibility = View.GONE; content.visibility = View.GONE
            selfieLayer.visibility = View.VISIBLE
        }
    }

    fun setSelfieInfo(info: String) { selfieInfo.text = info }

    fun closeSelfie() {
        if (!selfieOpen) return
        selfieOpen = false
        selfieLayer.visibility = View.GONE
        root.setBackgroundColor(Ui.BG)
        bgImage.visibility = View.VISIBLE; scrim.visibility = View.VISIBLE; content.visibility = View.VISIBLE
    }

    @SuppressLint("ClickableViewAccessibility")
    private val root = FrameLayout(ctx).apply {
        setBackgroundColor(Ui.BG)
        addView(bgImage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(selfieLayer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        isClickable = true   // altına dokunuş geçmesin
        var dx0 = 0f; var dy0 = 0f
        setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx0 = e.rawX; dy0 = e.rawY; true }
                MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - dx0; val dy = e.rawY - dy0
                    if (!codeOpen && !selfieOpen && (dy < -dp(140) || abs(dx) > dp(160))) onSwipe()
                    true
                }
                else -> true
            }
        }
    }

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            if (isShown) h.postDelayed(this, 10_000)
        }
    }

    init { loadBackground() }

    private var lastWeatherKey = ""

    private fun updateClock() {
        val now = Date()
        clockTv.text = clockFmt.format(now)
        dateTv.text = dateFmt.format(now)
        val w = Weather.now
        if (w != null) {
            if (w.icon != lastWeatherKey) {
                lastWeatherKey = w.icon
                wIcon.setImageDrawable(Ico(Ui.weatherKind(w.icon), FG, 1.6f))
            }
            wIcon.visibility = View.VISIBLE
            wTempTv.text = "${w.tempC}°"
            wLabelTv.text = w.label
            wRainTv.text = w.rainLine
            wRainTv.visibility = if (w.rainLine.isBlank()) View.GONE else View.VISIBLE
            wNextTv.text = w.rainNext
            wNextTv.visibility = if (w.rainNext.isBlank()) View.GONE else View.VISIBLE
        } else {
            wIcon.visibility = View.GONE
            wTempTv.text = ""; wLabelTv.text = ""; wRainTv.text = ""; wNextTv.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------ arka plan

    /** Kullanıcının seçtiği resim, yoksa sade lacivert-grafit bir zemin. */
    fun loadBackground() {
        val f = File(ctx.filesDir, BG_FILE)
        val dm = ctx.resources.displayMetrics
        val bmp: Bitmap? = if (f.exists()) try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var s = 1
            while (o.outWidth / (s * 2) >= dm.widthPixels && o.outHeight / (s * 2) >= dm.heightPixels) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        } catch (_: Exception) { null } else null
        bgImage.setImageBitmap(bmp ?: defaultWallpaper(dm.widthPixels / 2, dm.heightPixels / 2))
    }

    private fun defaultWallpaper(w: Int, hgt: Int): Bitmap {
        val b = Bitmap.createBitmap(w.coerceAtLeast(10), hgt.coerceAtLeast(10), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val wf = w.toFloat(); val hf = hgt.toFloat()
        p.shader = LinearGradient(0f, 0f, wf * 0.4f, hf,
            intArrayOf(Color.rgb(14, 22, 38), Color.rgb(10, 15, 25), Color.rgb(7, 10, 16)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, wf, hf, p)
        // Sağ üstte yumuşak kurumsal mavi ışık, solda çok hafif ikinci ışık
        p.shader = RadialGradient(wf * 0.9f, hf * 0.12f, wf * 0.95f,
            Color.argb(80, 47, 111, 235), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, wf, hf, p)
        p.shader = RadialGradient(wf * 0.05f, hf * 0.7f, wf * 0.8f,
            Color.argb(36, 60, 140, 170), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, wf, hf, p)
        // İnce çapraz çizgiler (çok silik doku)
        p.shader = null
        p.color = Color.argb(10, 255, 255, 255)
        p.strokeWidth = 1f
        var x = -hf
        while (x < wf) { c.drawLine(x, hf, x + hf, 0f, p); x += 26f }
        return b
    }

    // ------------------------------------------------------------ göster / gizle

    fun show() {
        if (isShown) return
        try {
            wm.addView(root, lp)
            isShown = true
            shownAt = System.currentTimeMillis()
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
        h.removeCallbacks(clockTick)
    }

    // ------------------------------------------------------------ çizim

    private fun sigOf(s: State) = listOf(
        s.caption, s.big, s.bigColor.toString(), s.lines.joinToString("¦"), s.note, s.today, s.extra,
        s.pay, s.payColor.toString(),
        s.cardButtons.joinToString(",") { it.label + it.color }, s.shortcuts.joinToString(",") { it.label + it.color },
        s.chat.joinToString("¦"),
    ).joinToString("|")

    fun render(s: State) {
        updateClock()
        if (selfieOpen) return
        if (codeOpen) { cardActions = s.cardButtons; shortcutActions = s.shortcuts; return }
        cardActions = s.cardButtons
        shortcutActions = s.shortcuts
        val sig = sigOf(s)
        if (sig == lastSig) return
        lastSig = sig

        todayTv.text = s.today
        todayTv.visibility = if (s.today.isBlank()) View.GONE else View.VISIBLE
        extraTv.text = s.extra
        extraTv.visibility = if (s.extra.isBlank()) View.GONE else View.VISIBLE
        smallCard.visibility = if (s.today.isBlank() && s.extra.isBlank()) View.GONE else View.VISIBLE
        chatTv.text = s.chat.joinToString("\n")
        chatCard.visibility = if (s.chat.isEmpty()) View.GONE else View.VISIBLE

        captionTv.text = s.caption
        (dot.background as GradientDrawable).setColor(if (s.bigColor != FG) s.bigColor else Ui.ACCENT)
        bigTv.text = s.big
        bigTv.setTextColor(s.bigColor)
        bigTv.visibility = if (s.big.isBlank()) View.GONE else View.VISIBLE
        linesTv.text = s.lines.joinToString("\n")
        linesTv.visibility = if (s.lines.isEmpty()) View.GONE else View.VISIBLE
        divider.visibility = if (s.lines.isEmpty() && s.pay.isBlank()) View.GONE else View.VISIBLE
        payTv.text = s.pay
        payTv.setTextColor(s.payColor)
        payTv.visibility = if (s.pay.isBlank()) View.GONE else View.VISIBLE
        noteTv.text = s.note
        noteTv.visibility = if (s.note.isBlank()) View.GONE else View.VISIBLE

        val newButtons = s.shortcuts.joinToString(",") { it.label + it.color } + s.cardButtons.joinToString(",") { it.label + it.color }
        if (newButtons != lastButtonsSig) { lastButtonsSig = newButtons; rebuildButtons(s) }
    }

    private fun rebuildButtons(s: State) {
        cardBtnRow.removeAllViews()
        s.cardButtons.forEachIndexed { i, b ->
            val v = wideButton(b) { cardActions.getOrNull(i)?.action?.invoke() }
            cardBtnRow.addView(v, LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        cardBtnRow.visibility = if (s.cardButtons.isEmpty()) View.GONE else View.VISIBLE

        shortcutRow.removeAllViews()
        s.shortcuts.forEachIndexed { i, b ->
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                val tint = b.color != 0 && b.color != GRAY
                val tile = ImageView(ctx).apply {
                    background = if (tint) Ui.pressable(ctx, Ui.withAlpha(b.color, 235), 18f)
                    else Ui.pressable(ctx, Color.argb(150, 14, 20, 30), 18f, HAIRLINE)
                    setImageDrawable(Ico(b.icon ?: Ico.Kind.DOT, Color.WHITE, 1.9f))
                    val pad = dp(19)
                    setPadding(pad, pad, pad, pad)
                    setOnClickListener { guarded { shortcutActions.getOrNull(i)?.action?.invoke() } }
                }
                addView(tile, LinearLayout.LayoutParams(dp(64), dp(64)))
                addView(tv(12f, FG, Ui.MEDIUM).apply { text = b.label; gravity = Gravity.CENTER; setPadding(0, dp(7), 0, 0) })
                setOnClickListener { guarded { shortcutActions.getOrNull(i)?.action?.invoke() } }
            }
            shortcutRow.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        shortcutRow.visibility = if (s.shortcuts.isEmpty()) View.INVISIBLE else View.VISIBLE
    }

    // ------------------------------------------------------------ kod kartı

    private var code = ""
    private var onCodeDone: ((String) -> Unit)? = null

    /** Kod kartını açar. Tuşla 4 hane girilince [onDone] çağrılır; Vazgeç'te boş metinle. */
    fun openCode(status: String, onDone: (String) -> Unit) {
        onCodeDone = onDone
        code = ""
        codeOpen = true
        refreshDigits()
        codeStatusTv.text = status
        if (keyBox.childCount == 0) buildKeypad()
        mainCard.visibility = View.GONE
        smallCard.visibility = View.GONE
        chatCard.visibility = View.GONE
        shortcutRow.visibility = View.GONE
        codeCard.visibility = View.VISIBLE
    }

    fun setCodeStatus(text: String) { codeStatusTv.text = text }

    fun showCode(digits: String) { code = digits.take(4); refreshDigits() }

    fun closeCode() {
        if (!codeOpen) return
        codeOpen = false
        onCodeDone = null
        codeCard.visibility = View.GONE
        mainCard.visibility = View.VISIBLE
        shortcutRow.visibility = View.VISIBLE
        lastSig = ""          // sonraki çizimde her şey yenilensin
        lastButtonsSig = "-"
    }

    private fun refreshDigits() {
        digitBoxes.forEachIndexed { i, t ->
            val ch = code.getOrNull(i)
            t.text = ch?.toString() ?: ""
            val active = i == code.length && code.length < 4
            t.background = GradientDrawable().apply {
                cornerRadius = dpf(12f)
                setColor(if (ch != null) Color.argb(60, 47, 111, 235) else Color.argb(40, 255, 255, 255))
                setStroke(dp(if (active) 2 else 1).coerceAtLeast(1),
                    if (active || ch != null) Ui.ACCENT else HAIRLINE)
            }
        }
    }

    private fun buildKeypad() {
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Vazgeç", "0", "Sil")
        keys.chunked(3).forEach { row ->
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { k ->
                val v: View = when (k) {
                    "Sil" -> ImageView(ctx).apply {
                        setImageDrawable(Ico(Ico.Kind.BACKSPACE, FG, 1.8f))
                        val p = dp(17); setPadding(p, p, p, p)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = Ui.pressable(ctx, GLASS_LIGHT, 14f)
                        contentDescription = "Sil"
                    }
                    "Vazgeç" -> tv(14.5f, FG, Ui.MEDIUM).apply {
                        text = k; gravity = Gravity.CENTER
                        background = Ui.pressable(ctx, Ui.withAlpha(Ui.DANGER, 70), 14f)
                    }
                    else -> tv(26f, FG, Ui.LIGHT).apply {
                        text = k; gravity = Gravity.CENTER
                        background = Ui.pressable(ctx, GLASS_LIGHT, 14f)
                    }
                }
                v.setOnClickListener { guarded { key(k) } }
                r.addView(v, LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            keyBox.addView(r)
        }
    }

    private fun key(k: String) {
        when (k) {
            "Sil" -> code = code.dropLast(1)
            "Vazgeç" -> { val cb = onCodeDone; closeCode(); cb?.invoke(""); return }
            else -> if (code.length < 4) code += k
        }
        refreshDigits()
        if (code.length == 4) {
            val c = code
            onCodeDone?.invoke(c)
        }
    }
}
