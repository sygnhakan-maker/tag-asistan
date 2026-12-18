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
 * Geri sağ üstte (normal perdeyle aynı yerler, aynı düğme ailesi: [CoverGlass]).
 *
 * v0.9.85: mod yalnız "Göster" düğmesiyle değişir ([onShow]; ayar kalıcı). "Diğer" artık normal görünümü AÇMAZ: alt
 * sıraya sığmayan düğmeler (iptal, geri al …) alttan açılan kutuda, gizli stilde ve kısa adlarıyla dizilir. 18.12
 * kaydı: "Diğer" o durum için normal görünümü açıyor, durum türü değişince geri dönüyordu (45 sn'de 9 gidip gelme).
 */
class CoverPrivacy(
    private val ctx: Context,
    private val run: (View, Cover.Btn) -> Unit,
    private val onBack: (View) -> Unit,
    private val onAcil: (View) -> Unit,
    /** "Göster": normal moda döner (ayar kalıcı değişir). */
    private val onShow: () -> Unit = {},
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

    private val glassKit = CoverGlass(ctx)
    private val acilBtn = glassKit.topBtn(Ico.Kind.POWER, "Acil (hızlı temizlik)", Ui.DANGER, Color.rgb(0xE8, 0xA3, 0xA3)) { onAcil(it) }
    private val backBtn = glassKit.topBtn(Ico.Kind.BACK, "Geri") { onBack(it) }

    private val clockTv = tv(Ui.Type.CLOCK).apply {
        gravity = Gravity.CENTER; textSize = 76f; maxLines = 1; letterSpacing = -0.02f
    }
    private val dateTv = tv(Ui.Type.LABEL, Color.argb(225, 255, 255, 255)).apply {
        gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private val focusTv = tv(Ui.Type.CAPTION, Ui.FG).apply {
        gravity = Gravity.CENTER; setPadding(dp(12), dp(5), dp(12), dp(5))
    }

    private val topBar = glassKit.topBar(acilBtn, dateTv, backBtn)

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
            paint.color = CoverTheme.accent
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
    private val portSub = tv(Ui.Type.CAPTION, CoverTheme.SECOND).apply { maxLines = 1 }
    private val spark = Spark(ctx)
    private val portW = widget().apply {
        addView(head(Ico.Kind.CHART, "Portföy", Ui.SUCCESS))
        addView(portVal, lp(top = 6)); addView(portSub, lp())
        addView(spark, lp(h = dp(30), top = 6))
    }
    private val stepsRing = Ring(ctx)
    private val stepsVal = tv(Ui.Type.FIGURE_S).apply { maxLines = 1 }
    private val stepsSub = tv(Ui.Type.CAPTION, CoverTheme.SECOND).apply { maxLines = 1 }
    private val stepsHead = head(Ico.Kind.STEPS, "Adımlar", CoverTheme.accent)
    private val stepsW = widget().apply {
        addView(stepsHead)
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
                addView(tv(Ui.Type.CAPTION, CoverTheme.SECOND).apply { text = "$app · şimdi"; maxLines = 1 })
                addView(title); addView(body)
            }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        return Triple(box, title, body)
    }

    /** v0.9.67: telefona gelen gerçek bildirimler (perde açıkken görünmüyordu); karta dokununca kalkar. */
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
    private val runHead = head(Ico.Kind.ROUTE, "Antrenman · sürüyor", CoverTheme.accent)
    /**
     * v0.9.85 canlı durumun kılık değiştirmiş kısa hâli ("Hazırlanıyor 2/4", "Hazır"): adım adı ve yolcu sözü geçmez.
     * Adım takıldıysa kehribar olur ve dokununca yeniden denenir ([Cover.State.liveRetry]).
     */
    private var prepRetry: Cover.Btn? = null
    private var lastPrepLog = ""
    private val prepTv = tv(Ui.Type.LABEL, Color.argb(215, 255, 255, 255)).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { v -> prepRetry?.let { run(v, it) } }
        isClickable = false
    }
    private val runW = widget().apply {
        addView(runHead); addView(runBig, lp(top = 6)); addView(runSub, lp()); addView(prepTv, lp(top = 4))
    }

    // Asıl eylem (tam genişlik) ve yuvarlak kısayollar
    private val primaryBox = FrameLayout(ctx)
    private val roundRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }

    // v0.9.85 durum söyleyen düğmeler: normal perdeyle aynı adım durumu, sözleri kılık değiştirmiş ("Sürüyor…", "Tamam", "Yenile")
    private val btnStates = CoverLive.Buttons()
    private val stateBtns = ArrayList<CoverGlass.StateBtn>()
    internal val stateBtnsForTest: List<CoverGlass.StateBtn> get() = stateBtns
    private fun track(v: View): View {
        CoverGlass.stateOf(v)?.takeIf { it.step != null }?.let { h ->
            stateBtns += h
            h.show(btnStates.of(h.step), System.currentTimeMillis())
        }
        return v
    }
    private fun tapState(v: View, b: Cover.Btn) {
        val retry = prepRetry
        if (b.step != null && retry != null && CoverGlass.stateOf(v)?.state == CoverLive.BtnState.STUCK) { run(v, retry); return }
        run(v, actions[b.label + b.color] ?: b)
    }

    private val col = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(clockTv, lp(top = 2))
        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_HORIZONTAL; addView(focusTv) }, lp(top = 2))
        // İş kartı (teklif / yolculuk) hep en üstte; bildirimler altında (sürücü isteği, 17.12)
        addView(alarm, lp(top = 14))
        addView(runW, lp(top = 14))
        // v0.9.76: telefon bildirimleri en altta (beklerken kutuların üstüne çıkıyordu).
        addView(row1, lp(top = 14)); addView(row2, lp(top = 10))
        addView(msg.first, lp(top = 10)); addView(bank.first, lp(top = 10))
        addView(noticeBox, lp(top = 10))
    }
    private val frame = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(topBar, glassKit.topBarLp())
        addView(android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(col) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(primaryBox, lp(top = 8))
        addView(roundRow, lp(top = 12))
    }

    /**
     * v0.9.85 "Diğer": alt sıraya sığmayan düğmeler alttan açılan kutuda, gizli stilde (cam satırlar, kısa adlar).
     * Normal görünüme geçilmez; boşluğa ya da "Kapat"a dokununca kapanır.
     */
    private val sheetList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val sheet = FrameLayout(ctx).apply {
        setBackgroundColor(Color.argb(150, 6, 8, 12))
        visibility = View.GONE
        isClickable = true
        contentDescription = "Diğer işlemleri kapat"
        setOnClickListener { closeMore() }
        addView(android.widget.ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.rgb(0x22, 0x27, 0x33)); cornerRadius = dpf(26f); setStroke(dp(1), Color.argb(40, 255, 255, 255))
                }
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                addView(tv(Ui.Type.LABEL, Color.argb(215, 255, 255, 255)).apply { text = "Diğer" })
                addView(sheetList, lp(top = 4))
            })
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }
    private var rest: List<Cover.Btn> = emptyList()
    /** Düğmeler yeniden kurulmadan durum yenilenirse güncel eylem buradan bulunur (aynı yazı, yeni eylem nesnesi). */
    private var actions: Map<String, Cover.Btn> = emptyMap()
    val moreOpen: Boolean get() = sheet.visibility == View.VISIBLE
    fun closeMore() { sheet.visibility = View.GONE }
    private fun sheetRow(icon: Ico.Kind?, label: String, desc: String, onTap: (View) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        background = glassKit.faceLine()
        icon?.let { addView(ImageView(ctx).apply { setImageDrawable(Ico(it, Ui.FG, 2.2f)) }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) }) }
        addView(TextView(ctx).apply { Ui.style(this, Ui.Type.BUTTON, Ui.FG); text = label; textSize = 17f; maxLines = 1 })
        isClickable = true
        contentDescription = desc
        setOnClickListener { v -> onTap(v) }
    }
    private fun openMore() {
        sheetList.removeAllViews()
        rest.forEach { b ->
            sheetList.addView(sheetRow(b.icon, sheetLabel(b.label), b.label) { v -> closeMore(); run(v, actions[b.label + b.color] ?: b) },
                lp(h = dp(56), top = 10))
        }
        sheetList.addView(sheetRow(null, "Kapat", "Kapat") { closeMore() }, lp(h = dp(56), top = 10))
        sheet.alpha = 0f; sheet.visibility = View.VISIBLE
        sheet.animate().alpha(1f).setDuration(Ui.Motion.BASE).start()
    }

    val view: FrameLayout = FrameLayout(ctx).apply {
        background = CoverTheme.backdrop(ctx)   // v0.9.85: normal perdeyle aynı hazır tema
        val m = FrameLayout.LayoutParams.MATCH_PARENT
        addView(frame, FrameLayout.LayoutParams(m, m))
        addView(sheet, FrameLayout.LayoutParams(m, m))
        isClickable = true   // altındaki klasik perdeye dokunuş geçmesin
        visibility = View.GONE
    }

    /** v0.9.85: hazır tema değişti; zemin, Adımlar halkası ve başlık simgeleri yeni vurguyla çizilir. */
    fun applyTheme() {
        glassKit.tintHead(stepsHead, Ico.Kind.STEPS, CoverTheme.accent)
        glassKit.tintHead(runHead, Ico.Kind.ROUTE, CoverTheme.accent)
        stepsRing.invalidate()
        lastSig = ""
        view.invalidate()
    }

    init { setInsets(dp(32), 0, 0) }

    /** Sistem çubuklarına göre iç boşluk (perdenin kendi ölçüsünden). */
    fun setInsets(topPx: Int, bottomPx: Int, sidePx: Int) {
        frame.setPadding(sidePx + dp(16), topPx + dp(12), sidePx + dp(16), bottomPx + dp(12))
        sheet.setPadding(sidePx + dp(12), topPx + dp(12), sidePx + dp(12), bottomPx + dp(12))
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
               notices: List<CoverNotices.Group> = emptyList(), now: Long = System.currentTimeMillis()) {
        val offer = s.verdict.isNotBlank()
        actions = (s.shortcuts + s.cardButtons).associateBy { it.label + it.color }
        val inCar = !s.idle && !offer && (s.caption.contains("araçta", true) || s.caption.contains("Yolculuk", true))
        val plan = CoverNotices.plan(notices, when {
            offer -> CoverNotices.Phase.OFFER; s.idle -> CoverNotices.Phase.WAIT
            inCar -> CoverNotices.Phase.IN_CAR; else -> CoverNotices.Phase.JOB })
        val sig = listOf(s.caption, s.big, s.headNote, s.verdict, s.lines, s.chat, s.pay, s.glance, s.idle, s.live,
            s.cardButtons.map { it.label + it.color }, s.shortcuts.map { it.label + it.color + "/" + it.badge + it.tucked },
            t?.net, t?.onlineMin, target, weekDays, o,
            plan.sig(now)).joinToString("|")
        if (sig == lastSig) { updateCount(s); return }
        val newKind = (if (offer) "o" else if (s.idle) "i" else "r") != lastSig.take(1)
        if (newKind) closeMore()
        lastSig = (if (offer) "o" else if (s.idle) "i" else "r") + sig

        glassKit.fillNotices(noticeBox, plan, now, hidden = true)   // 17.12 kaydı: yalnız uygulama adı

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
                    background = if (green) glassKit.faceFill(Ui.SUCCESS) else glassKit.faceLine()
                    contentDescription = b.label
                    isClickable = true
                    setOnClickListener { v -> run(v, b) }
                }, LinearLayout.LayoutParams(0, dp(CoverGlass.MAIN_H), if (green) 1.4f else 1f).apply { if (i > 0) marginStart = dp(12) })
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
        val live = if (running) s.live else null
        show(prepTv, live != null)
        if (live != null) {
            val stuck = live.kind == CoverLive.Kind.STUCK && s.liveRetry != null
            prepTv.text = CoverLive.disguised(live)
            prepTv.setTextColor(if (stuck) Ui.WARNING else Color.argb(215, 255, 255, 255))
            prepRetry = if (stuck) s.liveRetry else null
            prepTv.isClickable = stuck
            prepTv.minHeight = if (stuck) dp(48) else 0
            prepTv.contentDescription = prepTv.text.toString() + if (stuck) " · yeniden denemek için dokun" else ""
            if (prepTv.text.toString() != lastPrepLog) {
                lastPrepLog = prepTv.text.toString()
                Recorder.log(ctx, "PERDE", "Gizli durum satırı: $lastPrepLog")
            }
        } else { prepRetry = null; lastPrepLog = "" }

        // Bildirimler: yolcu mesajı → Mesajlar; ödeme → Banka
        val last = s.chat.lastOrNull { it.startsWith("Yolcu:") }?.removePrefix("Yolcu:")?.trim()
        show(msg.first, last != null && !offer)
        if (last != null) { msg.second.text = "Y."; msg.third.text = last }
        show(bank.first, s.pay.isNotBlank() && !offer)
        if (s.pay.isNotBlank()) { bank.second.text = "Hesap hareketi"; bank.third.text = s.pay }

        // Eylemler: teklifte alarmın içinde; değilse asıl eylem + yuvarlak kısayollar (en çok 3) + Göster + Diğer
        primaryBox.removeAllViews(); roundRow.removeAllViews()
        stateBtns.clear()
        btnStates.update(if (running) s.live else null, now).forEach { (step, st) ->
            if (st != CoverLive.BtnState.IDLE) Recorder.log(ctx, "PERDE", "Düğme durumu (gizli): ${step.label} → " + CoverLive.btnLabel(step, st, step.label, disguise = true))
        }
        val shown = ArrayList<Cover.Btn>()
        val rounds = ArrayList<View>()
        if (!offer) {
            val all = s.shortcuts + s.cardButtons
            val common = all.filterNot { isRare(it) || it.tucked }
            val main = common.firstOrNull { it.color == Cover.GREEN } ?: if (s.idle) common.firstOrNull { it.color == Cover.YELLOW } else null
            if (main != null) primaryBox.addView(track(glassKit.mainBtn(
                when { s.idle && main.color == Cover.YELLOW -> "Mola"; s.idle -> "Odak aç"; else -> main.label }, null,
                if (main.color == Cover.YELLOW) Ui.WARNING else Ui.SUCCESS, filled = !s.idle, desc = main.label,
                step = main.step, disguise = true) { v -> tapState(v, main) }),
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(CoverGlass.MAIN_H)))
            show(primaryBox, main != null)
            if (main != null) shown += main
            common.filter { it !== main }.take(3).forEach { b ->
                shown += b
                val unread = b.badge > 0
                rounds += track(glassKit.roundBtn(b.icon ?: Ico.Kind.DOT, shortLabel(b.label), if (unread) CoverTheme.accent else null,
                    desc = b.label + if (unread) " · ${b.badge} yeni" else "", tint = if (unread) Color.rgb(0xC4, 0xE2, 0xFF) else Ui.FG,
                    badge = b.badge, step = b.step, disguise = true) { v -> tapState(v, b) })
            }
            // v0.9.85: normal moda dönüşün TEK yolu (seçim kalıcı)
            rounds += glassKit.roundBtn(Ico.Kind.UNLOCK, "Göster", desc = "Perdeyi göster") { onShow() }
        } else {
            show(primaryBox, false)
            shown += s.cardButtons.filter { it.color == Cover.GREEN }.take(1)
            s.cardButtons.firstOrNull { b -> shown.none { it === b } }?.let { shown += it }
        }
        rest = (s.shortcuts + s.cardButtons).filter { b -> shown.none { it === b } }
        if (rest.isNotEmpty()) rounds += glassKit.roundBtn(Ico.Kind.MORE, "Diğer", desc = "Diğer işlemler") { openMore() }
        rounds.forEach { roundRow.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        show(roundRow, rounds.isNotEmpty())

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

    /** "Diğer" kutusundaki kısa ad: "İşi iptal et" → "İptal", "Kabulü geri al" → "Geri al"; uzun ad ilk iki sözcük. */
    private fun sheetLabel(l: String): String {
        val low = l.lowercase(tr)
        return when {
            low.contains("iptal") -> "İptal"
            low.contains("geri al") -> "Geri al"
            l.length > 16 -> l.split(" ").take(2).joinToString(" ")
            else -> l
        }
    }

    private fun isRare(b: Cover.Btn): Boolean {
        val l = b.label.lowercase(tr)
        return l.contains("iptal") || l.contains("geri al")
    }

    /** Yuvarlak düğmenin altındaki kısa ad ("Yol tarifi" → "Tarif"). */
    private fun shortLabel(l: String): String = when {
        l.startsWith("Yol tarifi") -> "Tarif"
        l.startsWith("Mola") -> "Mola"
        l.length > 9 -> l.substringBefore(" ").substringBefore("·").trim()
        else -> l
    }
}
