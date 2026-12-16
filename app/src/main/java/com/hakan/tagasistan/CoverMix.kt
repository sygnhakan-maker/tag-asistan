package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * v0.9.53 "Karışım" perde (tasarım D · Karışım v2). Her durumda aynı iskelet:
 *  - üstte Acil (sol, kırmızı) · ortada bilgi (beklerken saat + tarih, işte adım çubuğu + durum) · Geri (sağ), 64 dp;
 *  - ortada tek büyük bilgi (beklerken hedef halkası + MÜSAİT, teklifte yay gösterge içinde net, yolculukta kalan dk);
 *  - altında tek bilgi kartı;
 *  - en altta hep aynı yerde 80 dp ana düğme ve 64 dp ikinci sıra.
 * Durum ve eylemler perdenin kendisinden ([Cover.State], [run]); burası yalnız çizer. İptal sebebi seçimi ve kod klasik
 * (eski) perdede açılır; "Diğer" düğmesi o durum için eski perdeyi gösterir (seyrek eylemler orada).
 */
class CoverMix(
    private val ctx: Context,
    private val run: (View, Cover.Btn) -> Unit,
    private val onBack: (View) -> Unit,
    private val onAcil: (View) -> Unit,
    private val onClassic: () -> Unit,
) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun dpf(v: Float) = v * d
    private val tr = Locale("tr", "TR")
    private val DIM = Cover.DIM
    private val SOFT_AMBER = Color.rgb(0xDD, 0xC3, 0x8C)

    private fun tv(type: Ui.Type, color: Int = Ui.FG) = TextView(ctx).apply {
        Ui.style(this, type, color)
        setShadowLayer(4f, 0f, 1f, Color.argb(150, 0, 0, 0))
    }
    private fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }
    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
    private fun money(v: Double) = Earnings.money(v)
    private fun fmtKm(km: Double) = String.format(tr, "%.1f", km)

    // ------------------------------------------------------------ üst satır

    private fun square(icon: Ico.Kind, label: String, ink: Int, fill: Int, stroke: Int, onTap: (View) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = Ui.pressable(ctx, fill, 20f, stroke, strokeDp = 1.5f)
        addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, ink, 2.2f)) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { bottomMargin = dp(3) })
        addView(TextView(ctx).apply { Ui.style(this, Ui.Type.CAPTION, ink); text = label; gravity = Gravity.CENTER; maxLines = 1 })
        contentDescription = label
        isClickable = true
        setOnClickListener { v -> onTap(v) }
    }

    private val acil = square(Ico.Kind.POWER, "Acil", Ui.DANGER, Ui.withAlpha(Ui.DANGER, 26), Ui.withAlpha(Ui.DANGER, 153)) { onAcil(it) }
        .apply { contentDescription = "Acil (hızlı temizlik)" }
    private val back = square(Ico.Kind.BACK, "Geri", Ui.FG, Ui.SURFACE2, 0) { onBack(it) }

    private val clockTv = tv(Ui.Type.CLOCK).apply { textSize = 46f; gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false }
    private val dateTv = tv(Ui.Type.LABEL, Ui.MUTED).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val clockCol = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        addView(clockTv, lp()); addView(dateTv, lp(top = 2))
    }
    /** Adım çubuğu: Teklif · Yolcuya · Araçta · Ödeme. */
    private val steps = List(4) { View(ctx) }
    private val stepRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        steps.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, dp(5), 1f).apply { if (i > 0) marginStart = dp(4) }) }
    }
    private val stageTv = tv(Ui.Type.LABEL).apply {
        gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; letterSpacing = 0.1f
        typeface = Typeface.create(typeface, Typeface.BOLD)
    }
    private val stageCol = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        addView(stepRow, lp()); addView(stageTv, lp(top = 6))
    }
    private val head = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(acil, LinearLayout.LayoutParams(dp(64), dp(64)))
        val mid = FrameLayout(ctx).apply {
            addView(clockCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            addView(stageCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        addView(mid, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12); marginEnd = dp(12) })
        addView(back, LinearLayout.LayoutParams(dp(64), dp(64)))
    }

    // ------------------------------------------------------------ orta: tek büyük bilgi

    /** Beklerken: hedef halkası (120 dp), ortada durum simgesi. */
    private class GoalRing(ctx: Context) : View(ctx) {
        var p = 0f; var color = Ui.SUCCESS; var icon: android.graphics.drawable.Drawable? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val dd = resources.displayMetrics.density
            val sw = 7f * dd
            r.set(sw, sw, width - sw, height - sw)
            fill.color = Ui.withAlpha(color, 18); c.drawOval(r, fill)
            paint.strokeWidth = sw
            paint.color = Color.argb(26, 242, 243, 245); c.drawArc(r, 0f, 360f, false, paint)
            paint.color = color
            if (p > 0f) c.drawArc(r, -90f, 360f * p.coerceIn(0f, 1f), false, paint)
            icon?.let {
                val s = (40 * dd).toInt()
                it.setBounds((width - s) / 2, (height - s) / 2, (width + s) / 2, (height + s) / 2); it.draw(c)
            }
        }
    }

    /** Teklif: yarım daire yay; kırmızı / amber / yeşil bölgeler, net ₺/km'ye kadar dolu yay ve beyaz nokta. */
    private class HalfGauge(ctx: Context) : View(ctx) {
        var value = 0.0; var low = 0.0; var high = 1.0; var level = Ui.SUCCESS
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val dd = resources.displayMetrics.density
            val sw = 12f * dd
            val rad = minOf(width / 2f, height.toFloat()) - sw
            val cx = width / 2f; val cy = height - sw / 2
            r.set(cx - rad, cy - rad, cx + rad, cy + rad)
            val maxV = max(high, low + 0.01) * 1.5
            fun ang(v: Double) = (v.coerceIn(0.0, maxV) / maxV * 180.0).toFloat()
            paint.strokeWidth = sw
            fun seg(a: Float, b: Float, col: Int) { if (b - a > 2f) { paint.color = col; c.drawArc(r, 180f + a + 1f, b - a - 2f, false, paint) } }
            seg(0f, ang(low), Ui.withAlpha(Ui.DANGER, 90))
            seg(ang(low), ang(high), Ui.withAlpha(Ui.WARNING, 90))
            seg(ang(high), 180f, Ui.withAlpha(Ui.SUCCESS, 90))
            val a = ang(value)
            paint.color = level
            if (a > 1f) c.drawArc(r, 180f, a, false, paint)
            val t = Math.toRadians((180f + a).toDouble())
            val px = cx + rad * cos(t).toFloat(); val py = cy + rad * sin(t).toFloat()
            dot.color = Color.BLACK; c.drawCircle(px, py, sw * 0.85f, dot)
            dot.color = Color.WHITE; c.drawCircle(px, py, sw * 0.55f, dot)
        }
    }

    private val ring = GoalRing(ctx)
    private val statusTv = tv(Ui.Type.FIGURE_L).apply {
        textSize = 40f; gravity = Gravity.CENTER; maxLines = 1; letterSpacing = 0.03f
        typeface = Typeface.create(typeface, Typeface.BOLD)
    }
    private val statusSub = tv(Ui.Type.BODY, Ui.MUTED).apply { gravity = Gravity.CENTER; maxLines = 2 }
    private val idleBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        addView(ring, LinearLayout.LayoutParams(dp(120), dp(120)))
        addView(statusTv, lp(top = 14)); addView(statusSub, lp(top = 6))
    }

    private val gauge = HalfGauge(ctx)
    private val offerNet = tv(Ui.Type.HERO).apply { textSize = 84f; gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false }
    private val offerSub = tv(Ui.Type.BODY, DIM).apply { gravity = Gravity.CENTER; maxLines = 2 }
    private val offerBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        val g = FrameLayout(ctx).apply {
            addView(gauge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(offerNet, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        addView(g, LinearLayout.LayoutParams(dp(280), dp(150)))
        addView(offerSub, lp(top = 10))
    }

    private val tripBig = tv(Ui.Type.HERO).apply { textSize = 96f; gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false }
    private val tripSub = tv(Ui.Type.BODY, DIM).apply { gravity = Gravity.CENTER; maxLines = 2 }
    private val tripBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        addView(tripBig, lp()); addView(tripSub, lp(top = 12))
    }

    private val center = FrameLayout(ctx).apply {
        listOf(idleBox, offerBox, tripBox).forEach {
            addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
    }

    // ------------------------------------------------------------ bilgi kartı (+ yolcu mesajı, not)

    private val chatTv = tv(Ui.Type.BODY).apply {
        maxLines = 3; ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = GradientDrawable().apply {
            setColor(Ui.withAlpha(Ui.ACCENT, 38)); setStroke(dp(1), Ui.withAlpha(Ui.ACCENT, 115))
            cornerRadii = floatArrayOf(dpf(18f), dpf(18f), dpf(18f), dpf(18f), dpf(18f), dpf(18f), dpf(6f), dpf(6f))
        }
    }
    private val noteTv = tv(Ui.Type.CAPTION, DIM).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(4), 0, dp(4), 0) }
    private val cardBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.SURFACE, 235)); cornerRadius = dpf(Ui.R_CARD) }
        setPadding(dp(18), dp(14), dp(18), dp(14))
    }
    private val info = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(chatTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        addView(noteTv, lp().apply { bottomMargin = dp(8) })
        addView(cardBox, lp())
    }

    private fun capTv(s: String, c: Int = Ui.MUTED) = TextView(ctx).apply { Ui.style(this, Ui.Type.CAPTION, c); text = s; maxLines = 1 }
    private fun figTv(s: String, sp: Float, c: Int = Ui.FG) = TextView(ctx).apply {
        Ui.style(this, Ui.Type.FIGURE_M, c); text = s; textSize = sp; maxLines = 1
    }

    // ------------------------------------------------------------ eylemler

    private val fbTv = tv(Ui.Type.STRONG).apply {
        gravity = Gravity.CENTER; maxLines = 2
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.SURFACE, 230)); cornerRadius = dpf(20f) }
        visibility = View.GONE
    }
    private val dock = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var countBar: View? = null

    private val col = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(head, lp())
        addView(center, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(16) })
        addView(info, lp(top = 16))
        addView(fbTv, lp(LinearLayout.LayoutParams.WRAP_CONTENT, top = 12).apply { gravity = Gravity.CENTER_HORIZONTAL })
        addView(dock, lp(top = 16))
    }

    private val wallpaper = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
    private val scrim = View(ctx).apply { setBackgroundColor(Color.argb(140, 0, 0, 0)); visibility = View.GONE }
    private val glow = StatusGlow(ctx)

    val view: FrameLayout = FrameLayout(ctx).apply {
        setBackgroundColor(Color.BLACK)
        val m = FrameLayout.LayoutParams.MATCH_PARENT
        addView(wallpaper, FrameLayout.LayoutParams(m, m)); addView(scrim, FrameLayout.LayoutParams(m, m))
        addView(glow, FrameLayout.LayoutParams(m, m))
        addView(col, FrameLayout.LayoutParams(m, m))
        isClickable = true   // altındaki eski perdeye dokunuş geçmesin
        visibility = View.GONE
    }

    init { setInsets(dp(28), dp(8), 0) }

    fun setInsets(topPx: Int, bottomPx: Int, sidePx: Int) {
        col.setPadding(sidePx + dp(16), topPx + dp(12), sidePx + dp(16), bottomPx + dp(12))
    }

    fun setWallpaper(b: Bitmap?) {
        wallpaper.setImageBitmap(b); show(wallpaper, b != null); show(scrim, b != null)
    }

    fun setClock(clock: CharSequence, date: String, weather: String) {
        if (clockTv.text.toString() != clock.toString()) clockTv.text = clock
        val dl = if (weather.isBlank()) date else "$date · $weather"
        if (dateTv.text.toString() != dl) dateTv.text = dl
    }

    fun setAcil(on: Boolean) { acil.visibility = if (on) View.VISIBLE else View.INVISIBLE }

    private val fbHide = Runnable { fbTv.visibility = View.GONE }
    fun feedback(text: String, kind: Int, holdMs: Long) {
        fbTv.text = text
        fbTv.setTextColor(when (kind) { Cover.FB_OK -> Color.rgb(0x9C, 0xD3, 0xB4); Cover.FB_FAIL -> Color.rgb(0xE8, 0xA3, 0xA3); else -> Ui.FG })
        fbTv.visibility = View.VISIBLE
        fbTv.removeCallbacks(fbHide); fbTv.postDelayed(fbHide, holdMs)
    }

    /** Bu durum Karışım'da çizilebiliyor mu (iptal sebebi seçimi eski perdede, sebepler orada alt alta). */
    fun supports(s: Cover.State): Boolean = !s.cancelPicking

    private fun isRare(b: Cover.Btn): Boolean {
        val l = b.label.lowercase(tr)
        return l.contains("iptal") || l.contains("geri al")
    }

    private fun shortLabel(l: String) = when {
        l.startsWith("Yol tarifi") -> "Tarif"
        else -> l
    }

    private var lastSig = ""
    private var lastKind = ""

    fun render(s: Cover.State, t: Earnings.Totals?, target: Double, tone: Int) {
        val offer = s.verdict.isNotBlank()
        val kind = when { offer -> "teklif"; s.idle -> "bekleme"; else -> s.caption }
        val sig = listOf(s.caption, s.big, s.bigColor, s.lines, s.note, s.headNote, s.verdict, s.pay, s.chat, s.extra,
            s.glance?.copy(countdown = null), s.idle, s.cardButtons.map { it.label + it.color }, s.shortcuts.map { it.label + it.color },
            t?.net, t?.jobsDone, t?.onlineMin, target, tone).joinToString("|")
        glow.setTone(tone, wallpaper.visibility == View.VISIBLE)
        if (sig != lastSig) {
            lastSig = sig
            draw(s, t, target, tone, offer)
            if (kind != lastKind) {
                val first = lastKind.isEmpty()
                lastKind = kind
                if (!first && view.visibility == View.VISIBLE) listOf(center, info, dock).forEachIndexed { i, v ->
                    v.animate().cancel(); v.alpha = 0f; v.translationY = dpf(14f)
                    v.animate().alpha(1f).translationY(0f).setStartDelay(i * 80L).setDuration(Ui.Motion.SLIDE + 120L)
                        .setInterpolator(Ui.Motion.ease()).start()
                }
            }
        }
        // Otomatik kabulün kalan süresi: Kabul düğmesinin altında eriyen koyu çubuk
        val cd = if (offer) s.glance?.countdown else null
        countBar?.let { b ->
            if (cd == null) b.visibility = View.GONE else {
                b.visibility = View.VISIBLE
                b.animate().cancel()
                b.animate().scaleX(cd.coerceIn(0f, 1f)).setDuration(Ui.Motion.BASE).setInterpolator(LinearInterpolator()).start()
            }
        }
    }

    private fun draw(s: Cover.State, t: Earnings.Totals?, target: Double, tone: Int, offer: Boolean) {
        val soft = Cover.softTone(tone)

        // --- üst satır
        show(clockCol, s.idle && !offer)
        show(stageCol, !(s.idle && !offer))
        val stage = when {
            offer -> 0
            s.caption.contains("Yolcuya", true) -> 1
            s.caption.contains("araçta", true) || s.caption.contains("Yolculuk", true) -> 2
            s.caption.contains("Ödeme", true) -> 3
            else -> -1
        }
        steps.forEachIndexed { i, v ->
            val c = when {
                stage < 0 -> Ui.SURFACE3
                i < stage -> Ui.withAlpha(tone, 110)
                i == stage -> tone
                else -> Ui.SURFACE3
            }
            v.background = GradientDrawable().apply { setColor(c); cornerRadius = dpf(3f) }
        }
        show(stepRow, stage >= 0)
        stageTv.text = (if (offer) s.caption.ifBlank { "Yeni teklif" } else s.caption).uppercase(tr)
        stageTv.setTextColor(soft)

        // --- orta
        show(idleBox, s.idle && !offer)
        show(offerBox, offer)
        show(tripBox, !s.idle && !offer)
        if (s.idle && !offer) {
            val busy = s.big.startsWith("Meşgul")
            val p = if (t != null && target > 0) (t.net / target).toFloat() else 0f
            ring.p = p; ring.color = tone
            ring.icon = Ico(if (busy) Ico.Kind.CUP else Ico.Kind.WHEEL, soft, 2.2f)
            ring.invalidate()
            statusTv.text = when {
                busy -> "MOLADA"
                s.big.startsWith("Müsait") -> "MÜSAİT"
                else -> s.big.uppercase(tr).ifBlank { "DURUM" }
            }
            statusTv.setTextColor(soft)
            statusTv.textSize = if (statusTv.text.length > 10) 28f else 40f
            statusSub.text = s.lines.firstOrNull() ?: ""
        } else if (offer) {
            val g = s.glance
            if (g != null) {
                gauge.value = g.netPerKm; gauge.low = g.minNetPerKm; gauge.high = g.goodNetPerKm; gauge.level = tone
                gauge.visibility = View.VISIBLE; gauge.invalidate()
                offerNet.text = money(g.netTl)
                offerNet.setTextColor(if (g.netTl < 0) Color.rgb(0xE8, 0xA3, 0xA3) else Ui.FG)
                val rate = String.format(tr, "%.1f ₺/km", g.netPerKm)
                val tail = if (g.multiStop) " net · çoklu durak, kararı sen ver" else " net · " + s.verdict.lowercase(tr)
                offerSub.text = SpannableString(rate + tail).apply {
                    setSpan(ForegroundColorSpan(soft), 0, rate.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(RelativeSizeSpan(1.25f), 0, rate.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            } else {
                gauge.visibility = View.INVISIBLE
                offerNet.text = s.big; offerNet.setTextColor(Ui.FG)
                offerSub.text = s.verdict; offerSub.setTextColor(soft)
            }
            offerNet.textSize = if (offerNet.text.length > 5) 68f else 84f
        } else {
            // Yolculuk: başlık notu "12 dk · 6,4 km" ise "12 dk" büyük, kalanı altında
            val hn = s.headNote
            val m = Regex("^(\\d+)\\s*(dk|sn|saat|sa)\\b\\s*[·•-]?\\s*(.*)$").find(hn.trim())
            if (m != null) {
                val num = m.groupValues[1]; val unit = " " + m.groupValues[2]
                tripBig.text = SpannableString(num + unit).apply {
                    setSpan(RelativeSizeSpan(0.36f), num.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(Ui.MUTED), num.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                tripBig.textSize = 96f
                tripSub.text = listOf(m.groupValues[3], s.big).filter { it.isNotBlank() }.joinToString(" · ")
            } else {
                tripBig.text = s.big.ifBlank { hn }
                tripBig.textSize = if (tripBig.text.length > 8) 34f else 56f
                tripSub.text = if (s.big.isNotBlank()) hn else ""
            }
            tripBig.setTextColor(if (s.bigColor != Ui.FG && s.bigColor != 0) Cover.softTone(s.bigColor) else Ui.FG)
            show(tripSub, tripSub.text.isNotBlank())
        }

        // --- bilgi kartı
        cardBox.removeAllViews()
        fun line(k: String) = s.lines.firstOrNull { it.startsWith("$k:") }?.substringAfter(":")?.trim()
        if (s.idle && !offer) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            left.addView(capTv("BUGÜN NET").apply { letterSpacing = 0.1f })
            if (t != null) {
                left.addView(figTv(money(t.net), 40f, if (t.net < 0) Ui.DANGER else Ui.FG))
                left.addView(capTv(listOfNotNull("${t.jobsDone} iş", if (t.onlineMin > 0) "${money(t.netPerHour)}/sa" else null,
                    if (t.onlineMin > 0) "${t.onlineMin / 60} sa ${t.onlineMin % 60} dk" else null).joinToString(" · ")))
            } else left.addView(TextView(ctx).apply { Ui.style(this, Ui.Type.BODY, Ui.FG); text = s.today.ifBlank { "Henüz kayıt yok" } })
            row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (t != null && target > 0) {
                val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
                right.addView(figTv("%${(t.net / target * 100).roundToInt().coerceIn(0, 999)}", 26f, Ui.SUCCESS).apply { gravity = Gravity.END })
                right.addView(capTv("hedef ${money(target)}").apply { gravity = Gravity.END })
                row.addView(right)
            }
            cardBox.addView(row)
        } else if (offer) {
            val g = s.glance
            if (g != null) {
                val grid = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                fun cell(cap: String, v: String, c: Int = Ui.FG) = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(capTv(cap)); addView(figTv(v, 22f, c))
                }
                g.pickupKm?.let { grid.addView(cell("Yolcuya", fmtKm(it) + " km", if (g.pickupFar) Ui.WARNING else Ui.FG),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
                grid.addView(cell("Toplam", (if (g.multiStop) "≥" else "") + fmtKm(g.km) + " km"),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                grid.addView(cell("Ücret", money(g.fareTl)), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                cardBox.addView(grid)
            }
            val from = line("Alış")?.substringBefore(",")?.substringBefore("·")?.trim()
            val to = line("Varış")?.substringBefore(",")?.substringBefore("·")?.trim()
            val route = listOfNotNull(
                listOfNotNull(from, to).joinToString(" → ").ifBlank { null },
                s.offerMin?.let { "$it dk" },
            ).joinToString(" · ")
            if (route.isNotBlank()) {
                if (cardBox.childCount > 0) cardBox.addView(View(ctx).apply { setBackgroundColor(Ui.BORDER) }, lp(h = dp(1), top = 10))
                cardBox.addView(TextView(ctx).apply {
                    Ui.style(this, Ui.Type.BODY, DIM); text = route; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, lp(top = 8))
            }
        } else {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val pickup = s.caption.contains("Yolcuya", true)
            val place = (if (pickup) line("Alış") ?: line("Varış") else line("Varış") ?: line("Alış"))
            val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val other = s.lines.filterNot { it.startsWith("Tutar:") || it.startsWith("Alış:") || it.startsWith("Varış:") }
            if (place != null) {
                left.addView(capTv(if (pickup) "Alış" else "Varış"))
                left.addView(TextView(ctx).apply { Ui.style(this, Ui.Type.STRONG, Ui.FG); text = place; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            } else if (other.isNotEmpty()) {
                left.addView(TextView(ctx).apply { Ui.style(this, Ui.Type.BODY, Ui.FG); text = other.take(3).joinToString("\n") })
            }
            row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            line("Tutar")?.let { amt ->
                val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
                right.addView(capTv("Tutar").apply { gravity = Gravity.END })
                right.addView(figTv(amt, 24f).apply { gravity = Gravity.END })
                row.addView(right, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
            }
            if (left.childCount > 0 || row.childCount > 1) cardBox.addView(row)
            if (s.pay.isNotBlank()) cardBox.addView(TextView(ctx).apply {
                Ui.style(this, Ui.Type.LABEL, if (s.payColor != Ui.FG) Cover.softTone(s.payColor) else DIM); text = s.pay; maxLines = 2
            }, lp(top = if (cardBox.childCount > 0) 8 else 0))
        }
        show(cardBox, cardBox.childCount > 0)
        val last = s.chat.lastOrNull { it.startsWith("Yolcu:") }?.removePrefix("Yolcu:")?.trim()
        if (last != null && !offer) {
            chatTv.text = SpannableString("Yolcu · $last").apply {
                setSpan(ForegroundColorSpan(Ui.ACCENT), 0, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        show(chatTv, last != null && !offer)
        noteTv.text = listOf(s.note, s.extra).filter { it.isNotBlank() }.joinToString("\n")
        show(noteTv, noteTv.text.isNotBlank() && !offer)

        // --- eylemler
        buildDock(s, offer)
    }

    private fun primaryBtn(b: Cover.Btn, withCount: Boolean): View {
        val green = b.color == Cover.GREEN
        val amber = b.color == Cover.YELLOW
        val ink = when { green -> Ui.ON_PRIMARY; amber -> Ui.WARNING; else -> Ui.FG }
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            b.icon?.let { addView(ImageView(ctx).apply { setImageDrawable(Ico(it, ink, 2.6f)) }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) }) }
            addView(TextView(ctx).apply {
                Ui.style(this, Ui.Type.BUTTON, ink); text = b.label; textSize = 20f; maxLines = 1
                typeface = Typeface.create(typeface, Typeface.BOLD)
            })
        }
        return FrameLayout(ctx).apply {
            background = when {
                green -> Ui.pressable(ctx, Ui.SUCCESS, Ui.R_ACTION)
                amber -> Ui.pressable(ctx, Ui.withAlpha(Ui.WARNING, 31), Ui.R_ACTION, Ui.withAlpha(Ui.WARNING, 140), strokeDp = 1.5f)
                else -> Ui.pressable(ctx, Ui.SURFACE2, Ui.R_ACTION)
            }
            addView(inner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (withCount) {
                val bar = View(ctx).apply {
                    setBackgroundColor(Ui.withAlpha(Ui.ON_PRIMARY, 115)); pivotX = 0f; visibility = View.GONE
                }
                countBar = bar
                addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(8), Gravity.BOTTOM))
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dpf(Ui.R_ACTION)) }
                }
            }
            contentDescription = b.label
            isClickable = true
            setOnClickListener { v -> run(v, b) }
        }
    }

    private fun secondaryBtn(label: String, icon: Ico.Kind?, ink: Int, onTap: (View) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        setPadding(dp(6), 0, dp(6), 0)
        background = Ui.pressable(ctx, Ui.SURFACE2, Ui.R_ACTION)
        icon?.let { addView(ImageView(ctx).apply { setImageDrawable(Ico(it, ink, 2.2f)) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) }) }
        addView(TextView(ctx).apply {
            Ui.style(this, Ui.Type.BUTTON, ink); text = label; maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(11, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        })
        contentDescription = label
        isClickable = true
        setOnClickListener { v -> onTap(v) }
    }

    private fun buildDock(s: Cover.State, offer: Boolean) {
        dock.removeAllViews(); countBar = null
        val primary: Cover.Btn?
        val second = ArrayList<Pair<Cover.Btn?, String>>()   // (düğme, yazı); düğme null = Diğer
        if (offer) {
            primary = s.cardButtons.firstOrNull { it.color == Cover.GREEN }
            s.cardButtons.filter { it !== primary }.take(3).forEach { second += it to it.label }
        } else {
            val all = s.shortcuts + s.cardButtons
            val common = all.filterNot { isRare(it) }
            primary = common.firstOrNull { it.color == Cover.GREEN } ?: (if (s.idle) common.firstOrNull { it.color == Cover.YELLOW } else null)
            val rest = common.filter { it !== primary }
            val rare = all.filter { isRare(it) }
            val more = rare.isNotEmpty() || rest.size > 3
            val take = if (more) 2.coerceAtMost(rest.size).let { if (rest.size <= 2) rest.size else 2 } else rest.size
            rest.take(take).forEach { second += it to shortLabel(it.label) }
            if (more) second += null to "Diğer"
        }
        if (primary != null) dock.addView(primaryBtn(primary, offer),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH_L.toInt())))
        if (second.isNotEmpty()) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            second.forEachIndexed { i, (b, label) ->
                val v = if (b == null) secondaryBtn(label, Ico.Kind.MORE, DIM) { onClassic() }
                    else secondaryBtn(label, b.icon, if (offer) DIM else Ui.FG) { v -> run(v, b) }
                row.addView(v, LinearLayout.LayoutParams(0, dp(Ui.TOUCH.toInt()), 1f).apply { if (i > 0) marginStart = dp(12) })
            }
            dock.addView(row, lp(top = if (primary != null) 12 else 0))
        }
    }
}
