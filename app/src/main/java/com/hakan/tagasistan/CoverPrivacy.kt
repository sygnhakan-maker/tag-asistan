package com.hakan.tagasistan

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.roundToInt

/**
 * v0.9.52 gizlilik görünümü: perde, telefonun kilit ekranı gibi durur. Yanındaki yolcu "taksi uygulaması" değil, sıradan
 * bildirim ve araçlar görür; sürücü aynı bilgiyi okur:
 *  - Portföy (yükselen sayı + çizgi) = günün neti · Adımlar = günlük hedefin yüzdesi · Kalori/saat = ₺/saat ·
 *    Aktif süre = çevrim içi süre · "Odak: açık" = Müsait.
 *  - Teklif: "Portföy · fiyat alarmı" bildirimi; AL = Kabul et, GEÇ = Reddet.
 *  - İş sürerken: "Antrenman · sürüyor" aracı ve asıl eylem (Bitir / Adresteyim …).
 * Gerçek marka adı / logosu yok. Düğmeler perdenin aynı eylemlerini aynı korumalarla çağırır ([run]); Acil sol üstte,
 * Geri sağ üstte (klasik perdeyle aynı yerler). "Klasik" düğmesi o durum için klasik perdeyi açar (iptal vb. için).
 */
class CoverPrivacy(
    private val ctx: Context,
    private val run: (View, Cover.Btn) -> Unit,
    private val onBack: (View) -> Unit,
    private val onAcil: (View) -> Unit,
    private val onClassic: () -> Unit,
    /** v0.9.62: "Klasik" düğmesine uzun basınca gizlilik tümüyle kapanır (önceki görünüme dönülür). */
    private val onExit: () -> Unit = {},
) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun dpf(v: Float) = v * d
    private val tr = Locale("tr", "TR")

    data class Opts(val portfolio: Boolean = true, val steps: Boolean = true, val workout: Boolean = true)

    private fun tv(type: Ui.Type, color: Int = Ui.FG) = TextView(ctx).apply {
        Ui.style(this, type, color)
        setShadowLayer(4f, 0f, 1f, Color.argb(120, 0, 0, 0))
    }

    private fun glass(radiusDp: Float, a: Int = 34) = GradientDrawable().apply {
        setColor(Color.argb(a, 255, 255, 255)); cornerRadius = dpf(radiusDp)
        setStroke(dp(1), Color.argb(22, 255, 255, 255))
    }

    private fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }

    // ------------------------------------------------------------ üst: yuvarlak Acil / Geri, saat

    private fun classicBtn() = roundBtn(Ico.Kind.MORE, "Diğer", Ui.FG, Color.argb(50, 255, 255, 255)) { onClassic() }.apply {
        getChildAt(0).setOnLongClickListener { onExit(); true }
    }

    private fun roundBtn(icon: Ico.Kind, label: String, tint: Int, ring: Int, onTap: (View) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        val circle = FrameLayout(ctx).apply {
            background = Ui.pressable(ctx, Color.argb(40, 255, 255, 255), Ui.R_FULL, ring, strokeDp = 1.5f)
            addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, tint, 2.2f)) },
                FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            isClickable = true
            contentDescription = label
            setOnClickListener { v -> onTap(v) }
        }
        addView(circle, LinearLayout.LayoutParams(dp(Ui.TOUCH.toInt()), dp(Ui.TOUCH.toInt())))
        addView(tv(Ui.Type.CAPTION, Color.argb(220, 255, 255, 255)).apply { text = label; gravity = Gravity.CENTER },
            lp(LinearLayout.LayoutParams.WRAP_CONTENT, top = 4))
    }

    private val acilBtn = roundBtn(Ico.Kind.POWER, "Acil", Color.rgb(0xE8, 0xA3, 0xA3), Ui.withAlpha(Ui.DANGER, 150)) { onAcil(it) }
    private val backBtn = roundBtn(Ico.Kind.BACK, "Geri", Ui.FG, Color.argb(60, 255, 255, 255)) { onBack(it) }

    private val clockTv = tv(Ui.Type.CLOCK).apply {
        gravity = Gravity.CENTER; textSize = 76f; maxLines = 1; letterSpacing = -0.02f
    }
    private val dateTv = tv(Ui.Type.STRONG, Color.argb(225, 255, 255, 255)).apply { gravity = Gravity.CENTER; maxLines = 1 }
    private val focusTv = tv(Ui.Type.CAPTION, Ui.FG).apply {
        gravity = Gravity.CENTER; setPadding(dp(12), dp(5), dp(12), dp(5))
    }

    private val topBar = FrameLayout(ctx).apply {
        addView(acilBtn, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START))
        addView(backBtn, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END))
        val mid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(dateTv, lp(top = 6)); addView(clockTv, lp())
            addView(focusTv, lp(LinearLayout.LayoutParams.WRAP_CONTENT, top = 2))
        }
        addView(mid, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(76); rightMargin = dp(76)
        })
    }

    // ------------------------------------------------------------ araçlar (widget)

    /** Küçük çizgi grafik (Portföy): haftanın günlerinin birikimli neti. */
    private class Spark(ctx: Context) : View(ctx) {
        var pts: List<Float> = emptyList(); var color = Ui.SUCCESS
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val f = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        override fun onDraw(c: Canvas) {
            if (pts.size < 2) return
            val w = width.toFloat(); val h = height.toFloat()
            val mn = pts.min(); val mx = pts.max(); val span = (mx - mn).takeIf { it > 0.001f } ?: 1f
            path.reset()
            pts.forEachIndexed { i, v ->
                val x = w * i / (pts.size - 1); val y = h - (v - mn) / span * (h * 0.85f) - h * 0.05f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            p.strokeWidth = 2.2f * resources.displayMetrics.density; p.color = color
            val fill = Path(path).apply { lineTo(w, h); lineTo(0f, h); close() }
            f.shader = LinearGradient(0f, 0f, 0f, h, Ui.withAlpha(color, 80), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawPath(fill, f); c.drawPath(path, p)
        }
    }

    /** Halka (Adımlar). */
    private class Ring(ctx: Context) : View(ctx) {
        var p = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val s = 5f * resources.displayMetrics.density
            paint.strokeWidth = s
            r.set(s, s, width - s, height - s)
            paint.color = Color.argb(50, 255, 255, 255); c.drawArc(r, 0f, 360f, false, paint)
            paint.color = Color.rgb(0x8C, 0xC3, 0xFC)
            if (p > 0f) c.drawArc(r, -90f, 360f * p.coerceIn(0f, 1f), false, paint)
        }
    }

    private fun widget(): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(22f)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun head(icon: Ico.Kind, label: String, color: Int) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, color, 2f)) }, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
        addView(tv(Ui.Type.CAPTION, Color.argb(210, 255, 255, 255)).apply { text = label; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
    }

    private val portVal = tv(Ui.Type.FIGURE_M, Ui.SUCCESS).apply { maxLines = 1 }
    private val portSub = tv(Ui.Type.CAPTION, Color.argb(190, 255, 255, 255)).apply { maxLines = 1 }
    private val spark = Spark(ctx)
    private val portW = widget().apply {
        addView(head(Ico.Kind.CHART, "Portföy", Ui.SUCCESS))
        addView(portVal, lp(top = 6)); addView(portSub, lp())
        addView(spark, lp(h = dp(30), top = 6))
    }
    private val stepsRing = Ring(ctx)
    private val stepsVal = tv(Ui.Type.FIGURE_S).apply { maxLines = 1 }
    private val stepsSub = tv(Ui.Type.CAPTION, Color.argb(190, 255, 255, 255)).apply { maxLines = 1 }
    private val stepsW = widget().apply {
        addView(head(Ico.Kind.WHEEL, "Adımlar", Ui.ACCENT))
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(stepsRing, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(10) })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(stepsVal); addView(stepsSub) }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(row, lp(top = 8))
    }
    private val kcalVal = tv(Ui.Type.FIGURE_S).apply { maxLines = 1 }
    private val kcalW = widget().apply {
        addView(head(Ico.Kind.SPARK, "Kalori / saat", Ui.WARNING)); addView(kcalVal, lp(top = 6))
    }
    private val activeVal = tv(Ui.Type.FIGURE_S).apply { maxLines = 1 }
    private val activeW = widget().apply {
        addView(head(Ico.Kind.CLOCK, "Aktif süre", Ui.FG)); addView(activeVal, lp(top = 6))
    }

    private fun pair(a: View, b: View) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(10) })
    }
    private val row1 = pair(portW, stepsW)
    private val row2 = pair(kcalW, activeW)

    // ------------------------------------------------------------ bildirimler

    private fun notice(icon: Ico.Kind, app: String, tint: Int): Triple<LinearLayout, TextView, TextView> {
        val title = tv(Ui.Type.STRONG).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val body = tv(Ui.Type.LABEL, Color.argb(215, 255, 255, 255)).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = glass(20f, 40)
            setPadding(dp(12), dp(10), dp(14), dp(10))
            addView(FrameLayout(ctx).apply {
                background = GradientDrawable().apply { setColor(Ui.withAlpha(tint, 200)); cornerRadius = dpf(9f) }
                addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, Color.WHITE, 2.2f)) }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) })
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(Ui.Type.CAPTION, Color.argb(170, 255, 255, 255)).apply { text = "$app · şimdi"; maxLines = 1 })
                addView(title); addView(body)
            }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        return Triple(box, title, body)
    }

    /** v0.9.67: telefona gelen gerçek bildirimler (perde açıkken görünmüyordu); karta dokununca kalkar. */
    private val glassKit = CoverGlass(ctx)
    private val noticeBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }

    private val msg = notice(Ico.Kind.BELL, "Mesajlar", Color.rgb(0x3F, 0xA9, 0x6B))
    private val bank = notice(Ico.Kind.CASH, "Banka", Color.rgb(0x5B, 0x6E, 0xD6))

    // Teklif: fiyat alarmı (sesli bildirim gibi üstte), AL / GEÇ
    private val alarmBig = tv(Ui.Type.FIGURE_L).apply { maxLines = 1 }
    private val alarmLine = tv(Ui.Type.LABEL, Color.argb(220, 255, 255, 255)).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val alarmCount = View(ctx).apply {
        background = GradientDrawable().apply { setColor(Color.argb(200, 255, 255, 255)); cornerRadius = dpf(2f) }
        pivotX = 0f
    }
    private val alarmBtns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val alarm = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(24f, 52)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        addView(head(Ico.Kind.CHART, "Portföy · fiyat alarmı", Ui.SUCCESS))
        addView(alarmBig, lp(top = 6)); addView(alarmLine, lp(top = 2))
        addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply { setColor(Color.argb(40, 255, 255, 255)); cornerRadius = dpf(2f) }
            addView(alarmCount, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }, lp(h = dp(4), top = 10))
        addView(alarmBtns, lp(top = 12))
    }

    // İş sürerken: antrenman
    private val runBig = tv(Ui.Type.FIGURE_M).apply { maxLines = 1 }
    private val runSub = tv(Ui.Type.LABEL, Color.argb(215, 255, 255, 255)).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val runHead = head(Ico.Kind.ROUTE, "Antrenman · sürüyor", Ui.ACCENT)
    private val runW = widget().apply {
        addView(runHead); addView(runBig, lp(top = 6)); addView(runSub, lp())
    }

    // Asıl eylem (tam genişlik) ve yuvarlak kısayollar
    private val primaryBox = FrameLayout(ctx)
    private val roundRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }

    private val col = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(topBar, lp())
        // İş kartı (teklif / yolculuk) hep en üstte; bildirimler altında (sürücü isteği, 17.12)
        addView(alarm, lp(top = 14))
        addView(runW, lp(top = 14))
        // v0.9.76: telefon bildirimleri en altta (beklerken kutuların üstüne çıkıyordu).
        addView(row1, lp(top = 14)); addView(row2, lp(top = 10))
        addView(msg.first, lp(top = 10)); addView(bank.first, lp(top = 10))
        addView(noticeBox, lp(top = 10))
    }
    private val bottomBar = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(primaryBox, lp())
        addView(roundRow, lp(top = 12))
    }

    val view: FrameLayout = FrameLayout(ctx).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(0x3A, 0x35, 0x50), Color.rgb(0x1F, 0x3A, 0x44), Color.rgb(0x15, 0x16, 0x1D)))
        addView(android.widget.ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
            bottomMargin = dp(170)
        })
        addView(bottomBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        isClickable = true   // altındaki klasik perdeye dokunuş geçmesin
        visibility = View.GONE
    }

    init { setInsets(dp(32), 0, 0) }

    /** Sistem çubuklarına göre iç boşluk (perdenin kendi ölçüsünden). */
    fun setInsets(topPx: Int, bottomPx: Int, sidePx: Int) {
        view.setPadding(sidePx + dp(16), topPx + dp(12), sidePx + dp(16), bottomPx + dp(12))
    }

    fun setClock(clock: CharSequence, date: String, weather: String) {
        if (clockTv.text.toString() != clock.toString()) clockTv.text = clock
        val dl = if (weather.isBlank()) date else "$date · $weather"
        if (dateTv.text.toString() != dl) dateTv.text = dl
    }

    fun setAcil(on: Boolean) { acilBtn.visibility = if (on) View.VISIBLE else View.INVISIBLE }

    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
    private fun num(v: Double) = String.format(tr, "%,d", Math.abs(v.roundToInt()))

    /** Bu durum gizlilikte gösterilebiliyor mu (iptal sebebi seçimi gibi ayrıntılı durumlar klasik perdede kalır). */
    fun supports(s: Cover.State): Boolean = !s.cancelPicking

    private var lastSig = ""

    fun render(s: Cover.State, t: Earnings.Totals?, target: Double, weekDays: List<Double?>, o: Opts,
               notices: List<CoverNotices.Notice> = emptyList(), now: Long = System.currentTimeMillis()) {
        val offer = s.verdict.isNotBlank()
        val sig = listOf(s.caption, s.big, s.headNote, s.verdict, s.lines, s.chat, s.pay, s.glance, s.idle,
            s.cardButtons.map { it.label + it.color }, s.shortcuts.map { it.label + it.color },
            t?.net, t?.onlineMin, target, weekDays, o,
            notices.map { it.id + it.text + CoverNotices.ago(it.at, now) }).joinToString("|")
        if (sig == lastSig) { updateCount(s); return }
        val newKind = (if (offer) "o" else if (s.idle) "i" else "r") != lastSig.take(1)
        lastSig = (if (offer) "o" else if (s.idle) "i" else "r") + sig

        glassKit.fillNotices(noticeBox, notices, if (offer) 1 else 2, now, bodyless = true)   // 17.12 kaydı: yalnız uygulama adı

        val busy = s.idle && s.big.startsWith("Meşgul")
        focusTv.text = when { s.idle && busy -> "◐  Odak: kapalı"; s.idle || offer -> "●  Odak: açık"; else -> "●  Antrenman" }
        focusTv.setTextColor(if (s.idle && busy) Color.rgb(0xDD, 0xC3, 0x8C) else Color.rgb(0x9C, 0xD3, 0xB4))
        focusTv.background = glass(14f, 30)

        // Araçlar (beklerken ve iş sürerken alt satır; teklifte alarm öne çıkar)
        val net = t?.net
        show(portW, o.portfolio && net != null)
        if (net != null) {
            portVal.text = (if (net >= 0) "+" else "−") + num(net)
            portVal.setTextColor(if (net >= 0) Ui.SUCCESS else Ui.DANGER)
            portSub.text = "${t!!.jobsDone} işlem · bugün"
            var acc = 0f
            spark.pts = weekDays.filterNotNull().map { acc += it.toFloat(); acc }.let { if (it.size >= 2) it else listOf(0f, net.toFloat()) }
            spark.color = if (net >= 0) Ui.SUCCESS else Ui.DANGER
            spark.invalidate()
        }
        val pct = if (net != null && target > 0) (net / target).toFloat() else null
        show(stepsW, o.steps && pct != null)
        if (pct != null) {
            stepsRing.p = pct; stepsRing.invalidate()
            stepsVal.text = num(pct.coerceAtLeast(0f) * 10_000.0)
            stepsSub.text = "/ 10.000 · %${(pct * 100).roundToInt()}"
        }
        show(row1, portW.visibility == View.VISIBLE || stepsW.visibility == View.VISIBLE)
        if (t != null) {
            kcalVal.text = if (t.onlineMin > 0) "${num(t.netPerHour)} kcal" else "—"
            activeVal.text = "${t.onlineMin / 60} sa ${t.onlineMin % 60} dk"
        }
        show(row2, t != null && !offer)

        // Teklif: fiyat alarmı
        show(alarm, offer)
        val g = s.glance
        if (offer) {
            if (g != null) {
                alarmBig.text = "${num(g.netTl)}  ${if (g.level == Verdict.Level.BAD) "▼" else "▲"} ${String.format(tr, "%.1f", g.netPerKm)}"
                alarmBig.setTextColor(when (g.level) { Verdict.Level.GOOD -> Ui.SUCCESS; Verdict.Level.OK -> Ui.WARNING; else -> Ui.DANGER })
                alarmLine.text = listOfNotNull(
                    g.pickupKm?.let { Verdict.fmtKm(it) }, Verdict.fmtKm(g.km),
                    s.lines.firstOrNull { it.startsWith("Alış:") }?.removePrefix("Alış:")?.trim()?.substringBefore(","),
                ).joinToString(" · ")
            } else {
                alarmBig.text = s.big; alarmBig.setTextColor(Ui.FG)
                alarmLine.text = s.headNote
            }
            alarmBtns.removeAllViews()
            val acc = s.cardButtons.firstOrNull { it.color == Cover.GREEN }
            val rej = s.cardButtons.firstOrNull { it !== acc }
            listOfNotNull(rej?.let { "GEÇ" to it }, acc?.let { "AL" to it }).forEachIndexed { i, (lbl, b) ->
                val green = b === acc
                alarmBtns.addView(TextView(ctx).apply {
                    Ui.style(this, Ui.Type.BUTTON, if (green) Ui.ON_PRIMARY else Ui.FG)
                    text = lbl; textSize = 19f; gravity = Gravity.CENTER
                    background = Ui.pressable(ctx, if (green) Ui.withAlpha(Ui.SUCCESS, 240) else Color.argb(46, 255, 255, 255), Ui.R_PILL)
                    contentDescription = b.label
                    isClickable = true
                    setOnClickListener { v -> run(v, b) }
                }, LinearLayout.LayoutParams(0, dp(Ui.TOUCH.toInt()), if (green) 1.4f else 1f).apply { if (i > 0) marginStart = dp(12) })
            }
        }
        updateCount(s)

        // İş sürerken: antrenman aracı
        val running = !s.idle && !offer
        show(runW, running)
        if (running) {
            (runHead.getChildAt(1) as TextView).text = if (o.workout) "Antrenman · sürüyor" else "Zamanlayıcı"
            runBig.text = s.headNote.ifBlank { s.lines.firstOrNull { it.startsWith("Tutar:") }?.removePrefix("Tutar:")?.trim() ?: "" }
            runSub.text = s.lines.firstOrNull { it.startsWith("Tutar:") }?.let { "Hedef " + it.removePrefix("Tutar:").trim() } ?: ""
            show(runSub, runSub.text.isNotBlank())
        }

        // Bildirimler: yolcu mesajı → Mesajlar; ödeme → Banka
        val last = s.chat.lastOrNull { it.startsWith("Yolcu:") }?.removePrefix("Yolcu:")?.trim()
        show(msg.first, last != null && !offer)
        if (last != null) { msg.second.text = "Y."; msg.third.text = last }
        show(bank.first, s.pay.isNotBlank() && !offer)
        if (s.pay.isNotBlank()) { bank.second.text = "Hesap hareketi"; bank.third.text = s.pay }

        // Eylemler: teklifte alarmın içinde; değilse asıl eylem + yuvarlak kısayollar
        primaryBox.removeAllViews(); roundRow.removeAllViews()
        if (!offer) {
            val all = s.shortcuts + s.cardButtons.filter { !it.label.lowercase(tr).contains("iptal") }
            val main = all.firstOrNull { it.color == Cover.GREEN } ?: if (s.idle) all.firstOrNull { it.color == Cover.YELLOW } else null
            if (main != null) primaryBox.addView(TextView(ctx).apply {
                val c = if (main.color == Cover.YELLOW) Ui.WARNING else Ui.SUCCESS
                Ui.style(this, Ui.Type.BUTTON, if (s.idle) Ui.FG else Ui.ON_PRIMARY)
                text = when { s.idle && main.color == Cover.YELLOW -> "Mola"; s.idle -> "Odak aç"; else -> main.label }
                textSize = 20f; gravity = Gravity.CENTER
                background = if (s.idle) Ui.pressable(ctx, Ui.withAlpha(c, 40), Ui.R_ACTION, Ui.withAlpha(c, 200), strokeDp = 1.5f)
                    else Ui.pressable(ctx, Ui.withAlpha(c, 240), Ui.R_ACTION)
                contentDescription = main.label
                isClickable = true
                setOnClickListener { v -> run(v, main) }
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(72)))
            show(primaryBox, main != null)
            val rest = all.filter { it !== main }.take(3)
            (rest.map { b -> roundBtn(b.icon ?: Ico.Kind.DOT, shortLabel(b.label), Ui.FG, Color.argb(50, 255, 255, 255)) { v -> run(v, b) } } +
                classicBtn())
                .forEach { roundRow.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        } else {
            show(primaryBox, false)
            roundRow.addView(classicBtn(),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

        if (newKind && view.visibility == View.VISIBLE) listOf(alarm, runW, row1).filter { it.visibility == View.VISIBLE }.forEachIndexed { i, v ->
            v.alpha = 0f; v.translationY = dpf(-14f)
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 40L).setDuration(Ui.Motion.BASE).setInterpolator(Ui.Motion.ease()).start()
        }
    }

    private fun updateCount(s: Cover.State) {
        val cd = s.glance?.countdown
        (alarmCount.parent as View).visibility = if (cd != null && s.verdict.isNotBlank()) View.VISIBLE else View.GONE
        if (cd != null) alarmCount.animate().scaleX(cd.coerceIn(0f, 1f)).setDuration(Ui.Motion.BASE).start()
    }

    /** Yuvarlak düğmenin altındaki kısa ad ("Yol tarifi" → "Tarif"). */
    private fun shortLabel(l: String): String = when {
        l.startsWith("Yol tarifi") -> "Tarif"
        l.startsWith("Mola") -> "Mola"
        l.length > 9 -> l.substringBefore(" ")
        else -> l
    }
}
