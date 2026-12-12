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
 * Perde: vardiya açıkken Martı'nın üstünü kilit ekranı gibi görünen bir ekranla örter.
 *  - Üstte solda saat ve tarih, sağda hava durumu ve yağmur saatleri.
 *  - Ortada bildirim kartı gibi duran yarı saydam iş kartı (adres, süre, durum).
 *  - Altta kilit ekranı kısayolları gibi yuvarlak düğmeler.
 *  - Yukarı ya da yana kaydırınca Haritalar'a geçilir ([onSwipe]).
 * Martı arkada çalışmaya devam eder; düğmeler Martı'ya erişilebilirlik komutuyla basar.
 */
class Cover(
    private val ctx: Context,
    private val onPeek: () -> Unit,
    private val onSwipe: () -> Unit,
) {
    data class Btn(val label: String, val icon: String, val color: Int = 0, val action: () -> Unit)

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
        /** Ödeme durumu satırı (✓ Enpara'dan geldi / Nakit alındı / bekleniyor). */
        val pay: String = "",
        val payColor: Int = FG,
    )

    companion object {
        val FG: Int = Color.WHITE
        val DIM: Int = Color.argb(200, 255, 255, 255)
        val GREEN: Int = Color.rgb(52, 199, 89)
        val YELLOW: Int = Color.rgb(255, 204, 0)
        val RED: Int = Color.rgb(255, 69, 58)
        val BLUE: Int = Color.rgb(10, 132, 255)
        val GRAY: Int = Color.argb(110, 255, 255, 255)
        private val CARD_BG = Color.argb(105, 0, 0, 0)
        private val SMALL_BG = Color.argb(80, 0, 0, 0)
        private val KEY_BG = Color.argb(70, 255, 255, 255)
        const val BG_FILE = "perde_arka.jpg"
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
    private var lastSig = ""
    private var lastButtonsSig = "-"
    private var cardActions: List<Btn> = emptyList()
    private var shortcutActions: List<Btn> = emptyList()

    private fun dp(v: Int) = (v * density).toInt()

    private fun tv(size: Float, color: Int = FG, bold: Boolean = false, light: Boolean = false) = TextView(ctx).apply {
        textSize = size; setTextColor(color)
        typeface = when {
            bold -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            light -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            else -> Typeface.DEFAULT
        }
        setShadowLayer(8f, 0f, 1f, Color.argb(120, 0, 0, 0))
        includeFontPadding = false
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
    }

    // ------------------------------------------------------------ görünümler

    private val bgImage = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val scrim = View(ctx).apply { setBackgroundColor(Color.argb(60, 0, 0, 0)) }

    // Saat tek satır: sığmazsa yazı küçülür (alt satıra kaymaz)
    private val clockTv = tv(72f, FG, light = true).apply {
        maxLines = 1
        setSingleLine(true)
        setAutoSizeTextTypeUniformWithConfiguration(36, 72, 2, android.util.TypedValue.COMPLEX_UNIT_SP)
    }
    private val dateTv = tv(17f, FG).apply { setPadding(0, dp(6), 0, 0) }
    private val wTempTv = tv(30f, FG, light = true).apply { gravity = Gravity.END }
    private val wLabelTv = tv(14f, FG).apply { gravity = Gravity.END }
    private val wRainTv = tv(13f, FG).apply { gravity = Gravity.END; setPadding(0, dp(6), 0, 0) }
    private val wNextTv = tv(12f, DIM).apply { gravity = Gravity.END }

    private val header = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        val left = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(clockTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(84)))
            addView(dateTv)
        }
        val right = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(8), dp(14), 0, 0)
            addView(wTempTv); addView(wLabelTv); addView(wRainTv); addView(wNextTv)
        }
        addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.35f))
        addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    // Küçük bildirim kartı: bugünün özeti ve sıradaki iş
    private val todayTv = tv(14f, FG)
    private val extraTv = tv(14f, FG).apply { setPadding(0, dp(4), 0, 0) }
    private val smallCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(SMALL_BG, 18)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(todayTv); addView(extraTv)
    }

    // Ana iş kartı
    private val captionTv = tv(13f, DIM)
    private val bigTv = tv(30f, FG, bold = true).apply { setPadding(0, dp(4), 0, dp(4)) }
    private val linesTv = tv(15f, FG).apply { setLineSpacing(dp(3).toFloat(), 1f) }
    private val noteTv = tv(14f, YELLOW, bold = true).apply { setPadding(0, dp(6), 0, 0) }
    private val payTv = tv(17f, FG, bold = true).apply { setPadding(0, dp(8), 0, 0) }
    private val cardBtnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
    private val mainCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD_BG, 22)
        setPadding(dp(18), dp(14), dp(18), dp(16))
        addView(captionTv); addView(bigTv); addView(linesTv); addView(payTv); addView(noteTv); addView(cardBtnRow)
    }

    // Kod kartı
    private val codeTitleTv = tv(13f, DIM).apply { text = "Yolcunun kodu" }
    private val codeDigitsTv = tv(40f, FG, bold = true).apply { gravity = Gravity.CENTER; letterSpacing = 0.3f }
    private val codeStatusTv = tv(14f, YELLOW).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(6)) }
    private val keyBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val codeCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD_BG, 22)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        visibility = View.GONE
        addView(codeTitleTv); addView(codeDigitsTv); addView(codeStatusTv); addView(keyBox)
    }

    private val shortcutRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(0, dp(14), 0, dp(6))
    }

    private val hintTv = tv(12f, DIM).apply {
        text = "Kilidi açmak için kaydırın"
        gravity = Gravity.CENTER
    }
    private val peekTv = tv(12f, DIM).apply {
        text = "Alttakini göster"
        setPadding(dp(4), dp(10), dp(4), dp(10))
        setOnClickListener { onPeek() }
    }
    private val bottomRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(View(ctx), LinearLayout.LayoutParams(dp(90), 1))
        addView(hintTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(peekTv, LinearLayout.LayoutParams(dp(90), LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END })
        peekTv.gravity = Gravity.END
    }

    private val content = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(44), dp(22), dp(18))
        addView(header)
        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        addView(smallCard, mlp(bottom = 10))
        addView(mainCard, mlp())
        addView(codeCard, mlp())
        addView(shortcutRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(bottomRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    // Selfie: ortası şeffaf pencere, altta kamera görünür (yüzünü görürsün), üst ve alt koyu bant
    private val selfieTitle = tv(18f, FG, bold = true).apply { gravity = Gravity.CENTER }
    private val selfieInfo = tv(15f, YELLOW).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
    private val selfieBtns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private var selfieActions: List<Btn> = emptyList()
    private val selfieLayer = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(235, 0, 0, 0))
            setPadding(dp(16), dp(48), dp(16), dp(14))
            addView(selfieTitle); addView(selfieInfo)
        }
        val bottom = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(235, 0, 0, 0))
            setPadding(dp(16), dp(14), dp(16), dp(30))
            addView(selfieBtns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68)))
        }
        addView(top, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        addView(bottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    var selfieOpen = false
        private set

    /** Kamera penceresini açar: ortası şeffaf, kendi yüzünü görürsün. */
    fun openSelfie(title: String, info: String, buttons: List<Btn>) {
        selfieActions = buttons
        selfieTitle.text = title
        selfieInfo.text = info
        if (!selfieOpen) {
            selfieOpen = true
            selfieBtns.removeAllViews()
            buttons.forEachIndexed { i, b ->
                val v = tv(18f, Color.WHITE, bold = true).apply {
                    text = b.label; gravity = Gravity.CENTER
                    background = rounded(if (b.color != 0) b.color else GRAY, 18)
                    setOnClickListener { selfieActions.getOrNull(i)?.action?.invoke() }
                }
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
        root.setBackgroundColor(Color.BLACK)
        bgImage.visibility = View.VISIBLE; scrim.visibility = View.VISIBLE; content.visibility = View.VISIBLE
    }

    private fun mlp(bottom: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { setMargins(0, 0, 0, dp(bottom)) }

    @SuppressLint("ClickableViewAccessibility")
    private val root = FrameLayout(ctx).apply {
        setBackgroundColor(Color.BLACK)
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

    private fun updateClock() {
        val now = Date()
        clockTv.text = clockFmt.format(now)
        dateTv.text = dateFmt.format(now)
        val w = Weather.now
        if (w != null) {
            wTempTv.text = "${w.icon} ${w.tempC}°"
            wLabelTv.text = w.label
            wRainTv.text = w.rainLine
            wNextTv.text = w.rainNext
            wNextTv.visibility = if (w.rainNext.isBlank()) View.GONE else View.VISIBLE
        } else {
            wTempTv.text = ""; wLabelTv.text = ""; wRainTv.text = ""; wNextTv.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------ arka plan

    /** Kullanıcının seçtiği resim, yoksa kilit ekranına benzeyen renkli bir desen. */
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
        p.shader = LinearGradient(0f, 0f, w.toFloat(), hgt.toFloat(),
            intArrayOf(Color.rgb(16, 28, 66), Color.rgb(78, 42, 132), Color.rgb(196, 86, 120), Color.rgb(242, 160, 102)),
            floatArrayOf(0f, 0.45f, 0.78f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), hgt.toFloat(), p)
        fun blob(cx: Float, cy: Float, r: Float, color: Int) {
            p.shader = RadialGradient(cx, cy, r, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
        }
        blob(w * 0.15f, hgt * 0.25f, w * 0.8f, Color.argb(120, 40, 120, 200))
        blob(w * 0.9f, hgt * 0.55f, w * 0.7f, Color.argb(110, 230, 90, 160))
        blob(w * 0.3f, hgt * 0.95f, w * 0.9f, Color.argb(120, 255, 170, 90))
        return b
    }

    // ------------------------------------------------------------ göster / gizle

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
        h.removeCallbacks(clockTick)
    }

    // ------------------------------------------------------------ çizim

    private fun sigOf(s: State) = listOf(
        s.caption, s.big, s.bigColor.toString(), s.lines.joinToString("¦"), s.note, s.today, s.extra,
        s.pay, s.payColor.toString(),
        s.cardButtons.joinToString(",") { it.label + it.color }, s.shortcuts.joinToString(",") { it.label },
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

        captionTv.text = s.caption
        bigTv.text = s.big
        bigTv.setTextColor(s.bigColor)
        bigTv.visibility = if (s.big.isBlank()) View.GONE else View.VISIBLE
        linesTv.text = s.lines.joinToString("\n")
        linesTv.visibility = if (s.lines.isEmpty()) View.GONE else View.VISIBLE
        payTv.text = s.pay
        payTv.setTextColor(s.payColor)
        payTv.visibility = if (s.pay.isBlank()) View.GONE else View.VISIBLE
        noteTv.text = s.note
        noteTv.visibility = if (s.note.isBlank()) View.GONE else View.VISIBLE

        val newButtons = s.shortcuts.joinToString(",") { it.label } + s.cardButtons.joinToString(",") { it.label + it.color }
        if (newButtons != lastButtonsSig) { lastButtonsSig = newButtons; rebuildButtons(s) }
    }

    private fun rebuildButtons(s: State) {
        cardBtnRow.removeAllViews()
        s.cardButtons.forEachIndexed { i, b ->
            val v = tv(20f, Color.WHITE, bold = true).apply {
                text = b.label; gravity = Gravity.CENTER
                background = rounded(if (b.color != 0) b.color else GRAY, 18)
                setOnClickListener { cardActions.getOrNull(i)?.action?.invoke() }
            }
            cardBtnRow.addView(v, LinearLayout.LayoutParams(0, dp(68), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        cardBtnRow.visibility = if (s.cardButtons.isEmpty()) View.GONE else View.VISIBLE

        shortcutRow.removeAllViews()
        s.shortcuts.forEachIndexed { i, b ->
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                val circle = tv(24f, Color.WHITE).apply {
                    text = b.icon; gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (b.color != 0) b.color else KEY_BG)
                    }
                }
                addView(circle, LinearLayout.LayoutParams(dp(66), dp(66)))
                addView(tv(12f, FG).apply { text = b.label; gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) })
                setOnClickListener { shortcutActions.getOrNull(i)?.action?.invoke() }
                circle.setOnClickListener { shortcutActions.getOrNull(i)?.action?.invoke() }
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
        codeDigitsTv.text = (code + "____".drop(code.length)).toCharArray().joinToString(" ")
    }

    private fun buildKeypad() {
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Sil", "0", "Vazgeç")
        keys.chunked(3).forEach { row ->
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { k ->
                val v = tv(if (k.length > 1) 16f else 24f, Color.WHITE).apply {
                    text = k; gravity = Gravity.CENTER
                    background = rounded(if (k == "Vazgeç") Color.argb(90, 255, 69, 58) else KEY_BG, 16)
                    setOnClickListener { key(k) }
                }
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
