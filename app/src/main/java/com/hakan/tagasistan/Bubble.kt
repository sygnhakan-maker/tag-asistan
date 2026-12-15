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
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Ekranın sağına ya da soluna yapışık asistan sekmesi; teklif gelince İŞ KARTINA açılır.
 *
 *  - Beklerken: kenarda küçük yuvarlak sekme. Dış halka günlük hedefe ne kadar gelindiğini gösterir.
 *    Dokununca perde gelir, iki kez dokununca (ya da basılı tutunca) uygulama açılır. Sürüklenir, bırakınca
 *    en yakın kenara yapışır.
 *  - Teklif gelince: aynı kenardan kart açılır: ücret, km, net, yolcu uzaklığı, otomatik kabul geri sayımı ve
 *    KABUL ET / REDDET. Perde teklif sırasında açılmaz (iş kabul edilince açılır): Instagram'dayken teklif
 *    gelince ekranın tamamı değişmez, parmağın o an değdiği yer kararı bozmaz.
 *  - Kalkan ([shield]): teklif ekrana geldiği ilk saniyelerde ekranın tamamını dokunmaya kapatır. Önceki
 *    uygulamada kaydırmakta olan parmak Martı'ya (ya da karta) değip işi bozmasın (13.12 21:01 kaydı: teklif
 *    geldikten 1,6 sn sonra eski dokunuş Martı'ya düştü, otomatik kabul iptal oldu).
 */
class Bubble(
    private val ctx: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit = {},
    private val onDoubleTap: () -> Unit = {},
    private val onAccept: () -> Unit = {},
    private val onReject: () -> Unit = {},
    /** Sekme bırakılınca: hangi kenar (true = sol) ve dikey yer (px). */
    private val onMoved: (Boolean, Int) -> Unit = { _, _ -> },
) {

    enum class Mode(val color: Int) {
        IDLE(Ui.FAINT),
        GOOD(Ui.SUCCESS),
        OK(Ui.WARNING),
        BAD(Ui.DANGER),
        BUSY(Ui.ACCENT),
    }

    /** Kartta gösterilecek teklif. [countdown]: 1 → 0 dolu çubuk (otomatik kabul yoksa null). */
    data class Card(
        val caption: String,
        val fare: String,
        val level: String,
        val color: Int,
        val line: String,
        val pickup: String,
        val pickupWarn: Boolean,
        val note: String,
        val noteWarn: Boolean,
        val countdown: Float?,
    )

    private companion object {
        const val DOUBLE_TAP_MS = 280L
        /** Kart açıldıktan sonra bu kadar süre düğmelere basılmaz (o an değen parmak sayılmasın). */
        const val ARM_MS = 700L
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private val size = dp(64f)
    private val margin = dp(6f)
    private val cardW = dp(284f)
    private var shown = false
    private var left = false
    private var expanded = false
    private var openedAt = 0L

    private var mode = Mode.IDLE
    /** Günlük hedefe ilerleme (0..1); hedef yoksa null: halka yalnız durum renginde ince çizgi. */
    private var progress: Float? = null

    // ------------------------------------------------------------ sekme

    private val tab = object : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; color = Ui.FG
            typeface = Ui.Type.NAV.face; textSize = 11f * density; letterSpacing = 0.02f
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        private val rect = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val inset = 4 * density
            val decided = mode == Mode.GOOD || mode == Mode.OK || mode == Mode.BAD
            fill.color = Ui.withAlpha(Ui.SURFACE, 235)
            c.drawCircle(w / 2, h / 2, w / 2 - inset, fill)
            if (decided) {
                fill.color = Ui.withAlpha(mode.color, 70)
                c.drawCircle(w / 2, h / 2, w / 2 - inset, fill)
            }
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
            if (decided) {
                val kind = when (mode) { Mode.GOOD -> Ico.Kind.CHECK; Mode.OK -> Ico.Kind.ALERT; else -> Ico.Kind.CLOSE }
                val s = (26 * density).toInt()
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

    // ------------------------------------------------------------ iş kartı

    private fun tv(type: Ui.Type, color: Int = Ui.FG) = TextView(ctx).apply { Ui.style(this, type, color) }

    private val capTv = tv(Ui.Type.LABEL, Ui.MUTED)
    private val levelTv = tv(Ui.Type.LABEL)
    private val fareTv = tv(Ui.Type.FIGURE_L)
    private val lineTv = tv(Ui.Type.STRONG)
    private val pickTv = tv(Ui.Type.BODY, Ui.MUTED)
    private val noteTv = tv(Ui.Type.CAPTION, Ui.MUTED)
    private var barPart = 0f
    private var barColor = Ui.SUCCESS
    /** Otomatik kabul geri sayımı: dolu kısım kalan süre. */
    private val bar = object : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val h = height.toFloat(); val w = width.toFloat()
            p.color = Ui.SURFACE3; r.set(0f, 0f, w, h); c.drawRoundRect(r, h / 2, h / 2, p)
            if (barPart > 0f) { p.color = barColor; r.set(0f, 0f, w * barPart, h); c.drawRoundRect(r, h / 2, h / 2, p) }
        }
    }

    private fun button(label: String, fill: Int, fg: Int, stroke: Int, action: () -> Unit) = tv(Ui.Type.BUTTON, fg).apply {
        text = label
        gravity = Gravity.CENTER
        background = Ui.pressable(ctx, fill, Ui.R_PILL, stroke)
        isClickable = true
        setOnClickListener {
            // Kart açılır açılmaz değen parmak (kaydırma sürerken) düğme sayılmaz
            if (System.currentTimeMillis() - openedAt < ARM_MS) return@setOnClickListener
            action()
        }
    }

    private val rejectBtn = button("REDDET", Ui.SURFACE2, Ui.DANGER, Ui.withAlpha(Ui.DANGER, 120)) { onReject() }
    private val acceptBtn = button("KABUL ET", Ui.SUCCESS, Ui.ON_PRIMARY, 0) { onAccept() }

    private val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.card(ctx, 22f)
        elevation = 10 * density
        val p = dp(16f)
        setPadding(p, dp(14f), p, p)
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(capTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(levelTv)
        }
        addView(head)
        addView(fareTv, mlp(top = 6f))
        addView(lineTv, mlp(top = 6f))
        addView(pickTv, mlp(top = 2f))
        addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5f)).apply { topMargin = dp(12f) })
        addView(noteTv, mlp(top = 6f))
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(rejectBtn, LinearLayout.LayoutParams(0, dp(Ui.CONTROL), 1f))
            addView(acceptBtn, LinearLayout.LayoutParams(0, dp(Ui.CONTROL), 1.35f).apply { marginStart = dp(10f) })
        }
        addView(row, mlp(top = 14f))
        visibility = View.GONE
    }

    private fun mlp(top: Float) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private val root = FrameLayout(ctx).apply {
        clipChildren = false
        addView(tab, FrameLayout.LayoutParams(size, size))
        addView(card, FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private val lp = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        y = dp(220f)
    }

    // ------------------------------------------------------------ kalkan

    @SuppressLint("ClickableViewAccessibility")
    private val shieldView = View(ctx).apply {
        setBackgroundColor(Color.TRANSPARENT)
        setOnTouchListener { _, _ -> true }   // dokunuşu yutar: alttaki uygulamaya geçmez
    }
    private var shieldOn = false
    private val shieldOff = Runnable { unshield() }
    private val shieldLp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    )

    init {
        setMode(Mode.IDLE)
        attachDrag()
        place()
    }

    /** Kenarı ve dikey yeri ayardan yükler (y < 0: varsayılan). */
    fun setDock(left: Boolean, y: Int) {
        this.left = left
        if (y >= 0) lp.y = y
        place()
    }

    private val screenW get() = ctx.resources.displayMetrics.widthPixels
    private val screenH get() = ctx.resources.displayMetrics.heightPixels

    /** Penceryi kenara yerleştirir: sekme ya da kart, yapışık olduğu kenardan. */
    private fun place() {
        val w = if (expanded) cardW else size
        lp.width = w
        lp.height = if (expanded) WindowManager.LayoutParams.WRAP_CONTENT else size
        lp.x = if (left) margin else screenW - w - margin
        // Kart ekranın altına taşmasın
        val maxY = screenH - (if (expanded) dp(330f) else size) - dp(24f)
        lp.y = lp.y.coerceIn(dp(24f), maxY.coerceAtLeast(dp(24f)))
        if (shown) try { wm.updateViewLayout(root, lp) } catch (_: Exception) {}
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag() {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        var downAt = 0L
        val single = Runnable { onTap() }
        var tapPending = false
        tab.setOnTouchListener { _, e ->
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
                        if (shown) try { wm.updateViewLayout(root, lp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        // Bırakınca en yakın kenara yapışır
                        left = e.rawX < screenW / 2f
                        place()
                        onMoved(left, lp.y)
                    } else {
                        if (System.currentTimeMillis() - downAt > 700) onLongPress()
                        else if (tapPending) {
                            tapPending = false
                            tab.removeCallbacks(single)
                            onDoubleTap()
                        } else {
                            tapPending = true
                            tab.postDelayed({ if (tapPending) { tapPending = false; single.run() } }, DOUBLE_TAP_MS)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** Çizim testleri için sekme ve kart. */
    internal val viewForTest: View get() = tab
    internal val cardForTest: View get() = card
    internal val isExpanded: Boolean get() = expanded

    /** Pencerenin ekrandaki yeri (asistanın kendi dokunuşu ona gelmesin diye). */
    fun rect() = android.graphics.Rect(lp.x, lp.y, lp.x + lp.width.coerceAtLeast(size),
        lp.y + (if (expanded) card.height.coerceAtLeast(size) else size))

    fun show() {
        if (shown) return
        try { wm.addView(root, lp); shown = true } catch (_: Exception) {}
    }

    fun hide() {
        if (!shown) return
        try { wm.removeView(root) } catch (_: Exception) {}
        shown = false
    }

    /** Teklifi kartta gösterir (açıksa yalnız yazıları yeniler). */
    fun showOffer(c: Card) {
        capTv.text = c.caption
        levelTv.text = c.level
        levelTv.setTextColor(c.color)
        fareTv.text = c.fare
        fareTv.setTextColor(c.color)
        lineTv.text = c.line
        pickTv.text = c.pickup
        pickTv.setTextColor(if (c.pickupWarn) Ui.WARNING else Ui.MUTED)
        pickTv.visibility = if (c.pickup.isBlank()) View.GONE else View.VISIBLE
        noteTv.text = c.note
        noteTv.setTextColor(if (c.noteWarn) Ui.WARNING else Ui.MUTED)
        noteTv.visibility = if (c.note.isBlank()) View.GONE else View.VISIBLE
        bar.visibility = if (c.countdown == null) View.GONE else View.VISIBLE
        barColor = c.color
        barPart = (c.countdown ?: 0f).coerceIn(0f, 1f)
        bar.invalidate()
        if (expanded) return
        expanded = true
        openedAt = System.currentTimeMillis()
        tab.visibility = View.GONE
        card.visibility = View.VISIBLE
        place()
        if (shown) {
            card.alpha = 0f
            card.translationX = (if (left) -1 else 1) * dp(40f).toFloat()
            card.animate().alpha(1f).translationX(0f).setDuration(160).start()
        }
    }

    /** Kartı kapatıp kenardaki sekmeye döner. */
    fun collapse() {
        if (!expanded) return
        expanded = false
        card.animate().cancel()
        card.visibility = View.GONE
        tab.visibility = View.VISIBLE
        place()
    }

    /** Ekranın tamamını [ms] boyunca dokunmaya kapatır (kart da açıksa kartın altında kalır). */
    fun shield(ms: Long) {
        root.removeCallbacks(shieldOff)
        if (!shieldOn) {
            try {
                wm.addView(shieldView, shieldLp); shieldOn = true
                // Kart kalkanın üstünde kalsın: yeniden eklenir
                if (shown) { wm.removeView(root); wm.addView(root, lp) }
            } catch (_: Exception) {}
        }
        root.postDelayed(shieldOff, ms)
    }

    fun unshield() {
        root.removeCallbacks(shieldOff)
        if (!shieldOn) return
        try { wm.removeView(shieldView) } catch (_: Exception) {}
        shieldOn = false
    }

    /** Durumu değiştirir. [hint] gösterilmez (gizlilik); geriye dönük uyumluluk için duruyor. */
    @Suppress("UNUSED_PARAMETER")
    fun setMode(mode: Mode, hint: String = "") {
        val was = this.mode
        this.mode = mode
        tab.invalidate()
        val decided = mode == Mode.GOOD || mode == Mode.OK || mode == Mode.BAD
        if (decided && was != mode && shown && !expanded) {
            tab.animate().cancel()
            tab.scaleX = 1f; tab.scaleY = 1f
            tab.animate().scaleX(1.12f).scaleY(1.12f).setDuration(140).withEndAction {
                tab.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
            }.start()
        }
    }

    /** Günlük hedefe ilerleme (0..1, fazlası dolu halka). null: hedef yok. */
    fun setProgress(p: Float?) {
        if (p == progress) return
        progress = p?.coerceIn(0f, 1f)
        tab.invalidate()
    }
}
