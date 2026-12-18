package com.hakan.tagasistan

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Ekranın sağına ya da soluna yapışık asistan sekmesi; teklif gelince İŞ KARTINA dönüşür.
 *
 *  - Beklerken: kenarda küçük yuvarlak sekme. Dış halka günlük hedefe ne kadar gelindiğini gösterir.
 *    Dokununca perde gelir, iki kez dokununca (ya da basılı tutunca) uygulama açılır. Sürüklenir, bırakınca
 *    en yakın kenara yapışır.
 *  - Teklif gelince: daire yerinde genişleyip köşeleri yuvarlak karta dönüşür (morph, ~260 ms). Kartta ücret,
 *    km, net, yolcu uzaklığı ve KABUL ET / REDDET. Otomatik kabul geri sayımı kartın KENARINDA akan bir
 *    şerittir: tepeden başlar, saat yönünde kısalır.
 *  - Kabulde kart kısa bir yeşil "onay nabzı" atar; reddedince kenara doğru kayarak kapanır. Sonra ters
 *    morph ile yeniden daireye döner.
 *  - Perde teklif sırasında açılmaz (iş kabul edilince açılır): Instagram'dayken teklif gelince ekranın tamamı
 *    değişmez, parmağın o an değdiği yer kararı bozmaz.
 *  - Kalkan ([shield]): teklif ekrana geldiği ilk saniyelerde ekranın tamamını dokunmaya kapatır. Önceki
 *    uygulamada kaydırmakta olan parmak Martı'ya (ya da karta) değip işi bozmasın (13.12 21:01 kaydı: teklif
 *    geldikten 1,6 sn sonra eski dokunuş Martı'ya düştü, otomatik kabul iptal oldu).
 *
 * Görünürlük olayları (kart açıldı / kapandı / açılamadı / ekranda değil) kayda "PERDE" etiketiyle yazılır.
 */
class Bubble(
    private val ctx: Context,
    /** Tek dokunuş; parametre parmağın değdiği an (ACTION_DOWN, ms). 16.12 kaydı: tek dokunuş 280 ms gecikmeyle
     *  işlendiği için teklif gelmeden başlamış bir dokunuş otomatik kabulü iptal etti; artık başlangıç anı iletilir. */
    private val onTap: (Long) -> Unit,
    private val onLongPress: () -> Unit = {},
    private val onDoubleTap: () -> Unit = {},
    private val onAccept: () -> Unit = {},
    private val onReject: () -> Unit = {},
    /** Sekme bırakılınca: hangi kenar (true = sol) ve dikey yer (px). */
    private val onMoved: (Boolean, Int) -> Unit = { _, _ -> },
    /** v0.9.43 hızlı temizlik: sekmeye üç dokunuş; parametre ilk dokunuşun başladığı an. */
    private val onTripleTap: (Long) -> Unit = {},
    /** Üçlü dokunuş açık mı (ayar). Kapalıyken tek / çift dokunuş zamanlaması eskisiyle aynıdır ([TapCounter]). */
    private val tripleEnabled: () -> Boolean = { false },
) {

    enum class Mode(private val fixed: Int) {
        IDLE(Ui.FAINT),
        GOOD(Ui.SUCCESS),
        OK(Ui.WARNING),
        BAD(Ui.DANGER),
        BUSY(0);

        /** İş sürüyor rengi perdenin hazır temasından gelir (v0.9.85); karar renkleri (yeşil / kehribar / kırmızı) sabittir. */
        val color: Int get() = if (this == BUSY) CoverTheme.accent else fixed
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
        const val DOUBLE_TAP_MS = TapCounter.WINDOW_MS
        /** Kart açıldıktan sonra bu kadar süre düğmelere basılmaz (o an değen parmak sayılmasın). */
        const val ARM_MS = 700L
        /** Karar verildikten sonra ikinci basış sayılmaz. */
        const val DECIDED_MS = 1500L
        /** Geri sayımın ilk örneğinde hız bilinmez: 3 sn varsayılır, ikinci örnekte düzelir. */
        const val CD_GUESS_MS = 3000f
        const val TAG = "PERDE"
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private fun dpf(v: Float) = v * density
    /** v0.9.85: gövde 80 dp; pencere, halkanın ışığı kesilmesin diye her yandan [BubbleFace.GLOW_PAD_DP] kadar büyük. */
    private val size = dp(BubbleFace.SIZE_DP + 2 * BubbleFace.GLOW_PAD_DP)
    private val margin = dp(2f)
    private val cardW = dp(296f)
    private val cardR = dpf(Ui.R_CARD)
    private val tabInset = dpf(BubbleFace.GLOW_PAD_DP)
    private var shown = false
    private var left = false
    private var expanded = false
    private var openedAt = 0L
    private var decidedAt = 0L

    /** Sekmenin (kapalıyken) ekrandaki üst kenarı; kart açılınca da sekme buradan büyür. */
    private var dockY = dp(220f)
    /** Açıkken pencerenin içinde sekmenin üst kenarı (kart ekranın altına taşmasın diye pencere yukarı kayabilir). */
    private var tabTop = 0
    /** Açık kartın yüksekliği (px). */
    private var cardH = 0

    private var mode = Mode.IDLE
    /** Günlük hedefe ilerleme (0..1); hedef yoksa null: halka yalnız durum renginde ince çizgi. */
    private var progress: Float? = null

    /** 0 = sekme, 1 = kart. Ara değerlerde çerçeve daireden karta dönüşen şekli çizer. */
    private var morph = 0f
    private var morphAnim: ValueAnimator? = null
    /** Onay nabzı (0..1), çalışmıyorsa -1. */
    private var pulse = -1f
    private var pulseAnim: ValueAnimator? = null
    /** Kart kapanıyor (ters morph ya da kayış sürüyor). */
    private var closing = false
    /** Nabız sürerken kapat istendi: nabız bitince kapanır. */
    private var closeAfterPulse = false
    private var closeReason = ""
    /** Kart içeriği kendi hareketinde (reddedince kayış): morph içeriğin saydamlığına dokunmaz. */
    private var contentHidden = false
    private val ease = Ui.Motion.ease()
    /** v0.9.52 zemin teması (Ayarlar → Perde ve baloncuk). */
    private var skin = BubbleSkin.Theme.KARBON
    /** Sekmede halkanın içinde günün neti (büyük) ve brütü; ikisi de boşsa "Co-Pilot". v0.9.85: her modda görünür. */
    private var netText = ""
    private var grossText = ""

    // ---- v0.9.85 neon nefes: ilerleme yayının iki geniş, saydam kopyası 3,6 sn'de bir parlayıp söner (bulanıklık yok).
    // Yalnız sekme ekrandayken, ekran açıkken, beklerken ve sistem animasyonları açıkken çalışır.
    private var breath: ValueAnimator? = null
    /** Nefesin düzeyi 0..1; dururken orta değer (ışık sabit kalır). */
    private var breathLevel = BubbleFace.REST
    private var breathStep = -1
    private var tabSeen = false
    private var screenOn = true
    private var breathWhy = ""
    private val power by lazy { ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager }

    private fun syncBreath() {
        val why = BubbleFace.stillReason(shown = shown, seen = tabSeen, screenOn = screenOn, expanded = expanded || expandedLayout,
            decided = isDecided(), busy = mode == Mode.BUSY, progress = progress, animations = Ui.Motion.enabled())
        if (why == null) {
            if (breath != null) return
            breathStep = -1
            breath = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = BubbleFace.BREATH_MS; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                addUpdateListener {
                    breathLevel = BubbleFace.breath(it.animatedValue as Float)
                    // Yavaş bir alfa değişimi: her karede değil, yalnız görünür bir adım değişince yeniden çizilir (pil)
                    val q = (breathLevel * BubbleFace.STEPS).toInt()
                    if (q != breathStep) { breathStep = q; tab.invalidate() }
                }
                start()
            }
            if (breathWhy != "nefes") { breathWhy = "nefes"; Recorder.log(ctx, TAG, "Baloncuk halkası nefes alıyor (hedef %${((progress ?: 0f) * 100).toInt()})") }
        } else {
            val was = breath != null
            breath?.cancel(); breath = null
            breathLevel = BubbleFace.REST
            if (was) tab.invalidate()
            if (was && breathWhy != why) { breathWhy = why; Recorder.log(ctx, TAG, "Baloncuk halkası durdu: $why") }
            else if (!was) breathWhy = why
        }
    }

    /** Çizim testleri için: nefes animasyonu çalışıyor mu. */
    internal val breathingForTest: Boolean get() = breath?.isRunning == true
    private val tabCircle = RectF()

    /** Temayı uygular (gösterilirken ayardan okunur). */
    /** v0.9.85: perdenin hazır teması değişti; "iş sürüyor" halkası yeni vurguyla çizilir. */
    fun refreshAccent() { tab.invalidate(); frame.invalidate() }

    fun setTheme(key: String) {
        val t = BubbleSkin.Theme.of(key)
        if (t == skin && card.background is BubbleSkin.Bg) return
        skin = t
        card.background = BubbleSkin.Bg(t, cardR, density)
        tab.invalidate(); frame.invalidate()
    }

    /**
     * Günün rakamları ([Finance.Day]): büyük rakam net, altında brüt ("1.385 brüt"); ₺ ve yüzde yazılmaz, yüzdeyi halka
     * söyler. [progress] günlük hedefe ilerleme (0..1; hedef yoksa null).
     */
    fun setDay(net: Double, gross: Double, progress: Float?) {
        val n = BubbleFace.figure(net); val g = BubbleFace.figure(gross)
        val p = progress?.coerceIn(0f, 1f)
        if (n == netText && g == grossText && p == this.progress) return
        val changed = n != netText || g != grossText
        netText = n; grossText = g; this.progress = p
        tab.contentDescription = "Co-Pilot · bugün net $n, brüt $g" + (p?.let { " · hedefin yüzde ${(it * 100).toInt()}" } ?: "")
        if (changed) Recorder.log(ctx, TAG, "Baloncuk rakamı: net $n · brüt $g" + (p?.let { " · hedef %${(it * 100).toInt()}" } ?: ""))
        tab.invalidate()
        syncBreath()
    }

    // ------------------------------------------------------------ sekme

    private val tab = object : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; color = Ui.FG
            typeface = Ui.Type.NAV.face; textSize = 11f * density; letterSpacing = 0.02f
            fontFeatureSettings = Ui.TABULAR
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        private val unit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ui.MUTED; setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        private val rect = RectF()

        private fun arc(c: Canvas, widthDp: Float, color: Int, alpha: Int, sweep: Float) {
            if (alpha <= 0 || sweep <= 0.5f) return
            ring.strokeWidth = widthDp * density
            ring.color = Ui.withAlpha(color, alpha.coerceIn(0, 255))
            c.drawArc(rect, -90f, sweep, false, ring)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val inset = tabInset
            val decided = isDecided()
            tabCircle.set(inset, inset, w - inset, h - inset)
            BubbleSkin.draw(c, tabCircle, tabCircle.width() / 2, skin, density, 245)
            if (decided) {
                fill.color = Ui.withAlpha(mode.color, 70)
                c.drawCircle(w / 2, h / 2, w / 2 - inset, fill)
            }
            // Halka gövdenin kenarının hemen içinde (4 dp); ışık kopyaları gövdenin dışına, pencere payına taşar
            val half = BubbleFace.RING_DP / 2f * density
            rect.set(tabCircle); rect.inset(half + 0.5f * density, half + 0.5f * density)
            ring.strokeWidth = BubbleFace.RING_DP * density
            ring.color = Color.argb(36, 255, 255, 255)
            c.drawArc(rect, 0f, 360f, false, ring)
            val look = BubbleFace.look(decided, mode == Mode.BUSY, progress, mode.color, CoverTheme.accent, CoverTheme.accent2, Ui.SUCCESS)
            val sweep = 360f * look.sweep
            if (look.halo) {
                // Taban ışığı: tam çevre, soluk; ilerleme yayı ve kendi ışığı bunun üstüne çizilir
                arc(c, BubbleFace.GLOW_OUT_DP, look.glowColor, (BubbleFace.glowAlpha(breathLevel, outer = true) * BubbleFace.HALO_SHARE).toInt(), 360f)
                arc(c, BubbleFace.GLOW_IN_DP, look.glowColor, (BubbleFace.glowAlpha(breathLevel, outer = false) * BubbleFace.HALO_SHARE).toInt(), 360f)
                arc(c, BubbleFace.RING_DP, look.glowColor, BubbleFace.HALO_RING_ALPHA, 360f)
            }
            if (look.glow) {
                arc(c, BubbleFace.GLOW_OUT_DP, look.glowColor, BubbleFace.glowAlpha(breathLevel, outer = true), sweep)
                arc(c, BubbleFace.GLOW_IN_DP, look.glowColor, BubbleFace.glowAlpha(breathLevel, outer = false), sweep)
            }
            arc(c, BubbleFace.RING_DP, look.color, look.alpha, sweep)
            if (decided) {
                val kind = when (mode) { Mode.GOOD -> Ico.Kind.CHECK; Mode.OK -> Ico.Kind.ALERT; else -> Ico.Kind.CLOSE }
                val s = (30 * density).toInt()
                val d = Ico(kind, Ui.FG, 2.8f)
                d.setBounds(((w - s) / 2).toInt(), ((h - s) / 2).toInt(), ((w + s) / 2).toInt(), ((h + s) / 2).toInt())
                d.draw(c)
            } else if (netText.isNotBlank()) {
                // Büyük rakam net, altında brüt. Uzun tutar küçülür ama 20 dp'lik yerini korur (eldivenle bakışta okunur).
                text.typeface = Ui.FIG_SEMIBOLD; text.letterSpacing = 0f
                text.textSize = 20f * density
                text.textSize = BubbleFace.fit(text.measureText(netText), 60f * density, 20f * density, 15f * density)
                text.color = Ui.FG
                c.drawText(netText, w / 2, h / 2 + dpf(1.5f), text)
                if (grossText.isNotBlank()) {
                    text.typeface = Ui.FIG_MEDIUM
                    unit.typeface = Ui.TEXT_REGULAR
                    var num = 12.5f * density; var lab = 11f * density
                    text.textSize = num; unit.textSize = lab
                    val gap = dpf(3f)
                    val k = BubbleFace.fit(text.measureText(grossText) + gap + unit.measureText("brüt"), 56f * density, 1f, 0.8f)
                    num *= k; lab *= k
                    text.textSize = num; unit.textSize = lab
                    val nw = text.measureText(grossText); val uw = unit.measureText("brüt")
                    val x0 = w / 2 - (nw + gap + uw) / 2
                    val y = h / 2 + dpf(17f)
                    text.color = Color.argb(209, 255, 255, 255)
                    c.drawText(grossText, x0 + nw / 2, y, text)
                    c.drawText("brüt", x0 + nw + gap, y, unit)
                    text.color = Ui.FG
                }
            } else {
                text.typeface = Ui.Type.NAV.face; text.textSize = 12.5f * density; text.letterSpacing = 0.02f
                val y = h / 2 - (text.descent() + text.ascent()) / 2
                c.drawText("Co-Pilot", w / 2, y, text)
            }
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            tabSeen = isVisible
            if (isVisible) screenOn = try { power?.isInteractive != false } catch (_: Throwable) { true }
            syncBreath()
        }

        override fun onScreenStateChanged(screenState: Int) {
            super.onScreenStateChanged(screenState)
            screenOn = screenState == View.SCREEN_STATE_ON
            syncBreath()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            tabSeen = false
            syncBreath()
        }
    }.apply {
        contentDescription = "Co-Pilot"
    }

    private fun isDecided() = mode == Mode.GOOD || mode == Mode.OK || mode == Mode.BAD

    // ------------------------------------------------------------ iş kartı

    private fun tv(type: Ui.Type, color: Int = Ui.FG) = TextView(ctx).apply { Ui.style(this, type, color) }

    private val capTv = tv(Ui.Type.LABEL, Ui.MUTED)
    private val levelTv = tv(Ui.Type.LABEL).apply {
        val ph = dp(10f); val pv = dp(4f); setPadding(ph, pv, ph, pv)
    }
    private val fareTv = tv(Ui.Type.HERO).apply { maxLines = 1 }
    private val lineTv = tv(Ui.Type.STRONG)
    private val pickTv = tv(Ui.Type.BODY, Ui.MUTED)
    private val noteTv = tv(Ui.Type.CAPTION, Ui.MUTED)

    /** Geri sayımın gösterilen değeri (1 → 0); otomatik kabul yoksa < 0. Kartın kenarında akan şerit olarak çizilir. */
    private var barPart = -1f
    private var barColor = Ui.SUCCESS
    private var cdAnim: ValueAnimator? = null
    private var cdLast = -1f
    private var cdLastAt = 0L
    /** Geri sayımın hızı (birim / ms). */
    private var cdRate = 1f / CD_GUESS_MS

    private fun button(label: String, fill: Int, fg: Int, stroke: Int, action: (View) -> Unit) = tv(Ui.Type.BUTTON, fg).apply {
        text = label
        textSize = 17f
        gravity = Gravity.CENTER
        background = Ui.pressable(ctx, fill, Ui.R_PILL, stroke)
        isClickable = true
        setOnClickListener { v ->
            val now = System.currentTimeMillis()
            // Kart açılır açılmaz değen parmak (kaydırma sürerken) düğme sayılmaz; karar verildiyse ikinci basış da
            if (now - openedAt < ARM_MS || now - decidedAt < DECIDED_MS || closing || morph < 0.99f) return@setOnClickListener
            decidedAt = now
            try { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) } catch (_: Throwable) {}
            action(v)
        }
    }

    private val rejectBtn = button("REDDET", Ui.SURFACE2, Ui.DANGER, Ui.withAlpha(Ui.DANGER, 120)) {
        closeReason = "red"
        slideAway()
        onReject()
    }
    private val acceptBtn = button("KABUL ET", Ui.SUCCESS, Ui.ON_PRIMARY, 0) {
        closeReason = "kabul"
        playPulse()
        onAccept()
    }

    private val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = BubbleSkin.Bg(BubbleSkin.Theme.KARBON, dpf(Ui.R_CARD), ctx.resources.displayMetrics.density)
        val p = dp(18f)
        setPadding(p, dp(16f), p, p)
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(capTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(levelTv)
        }
        addView(head)
        addView(fareTv, mlp(top = 8f))
        addView(lineTv, mlp(top = 8f))
        addView(pickTv, mlp(top = 4f))
        addView(noteTv, mlp(top = 10f))
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(rejectBtn, LinearLayout.LayoutParams(0, dp(Ui.TOUCH), 1f))
            addView(acceptBtn, LinearLayout.LayoutParams(0, dp(Ui.TOUCH), 1.4f).apply { marginStart = dp(Ui.TOUCH_GAP) })
        }
        addView(row, mlp(top = 16f))
        visibility = View.GONE
    }

    private fun mlp(top: Float) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    // ------------------------------------------------------------ çerçeve: morph, kenar şeridi, nabız

    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shapeRect = RectF()
    private val edgePath = Path()
    private val edgeSeg = Path()
    private val edgeMeasure = PathMeasure()
    private var edgeKey = ""
    private val checkIco = Ico(Ico.Kind.CHECK, Ui.SUCCESS, 2.6f)

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Sekmenin çerçeve içindeki dairesi. */
    private fun tabRect(out: RectF, w: Float) {
        val x0 = if (left) 0f else w - size
        out.set(x0 + tabInset, tabTop + tabInset, x0 + size - tabInset, tabTop + size - tabInset)
    }

    private val frame: FrameLayout = object : FrameLayout(ctx) {
        private val from = RectF()

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val t = morph
            if (t <= 0.001f || t >= 0.999f || !expandedLayout) return
            // Daire → kart: sınırlar ve köşe yarıçapı birlikte büyür
            tabRect(from, width.toFloat())
            val full = RectF(0f, 0f, width.toFloat(), cardH.toFloat())
            shapeRect.set(lerp(from.left, full.left, t), lerp(from.top, full.top, t),
                lerp(from.right, full.right, t), lerp(from.bottom, full.bottom, t))
            val r = lerp(from.width() / 2f, cardR, t)
            BubbleSkin.draw(c, shapeRect, r, skin, density, lerp(240f, 255f, t).toInt())
            // Sekmenin halkası şekilde sönerek kalır: göz dairenin karta dönüştüğünü izler
            edgePaint.strokeWidth = dpf(lerp(BubbleFace.RING_DP, 1f, t))
            edgePaint.color = Ui.withAlpha(if (isDecided()) mode.color else Ui.FG, (200 * (1f - t)).toInt().coerceAtLeast(18))
            c.drawRoundRect(shapeRect, r, r, edgePaint)
        }

        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            if (!expandedLayout || cardH <= 0) return
            val w = width.toFloat(); val h = cardH.toFloat()
            // Geri sayım şeridi: kartın kenarında, tepeden saat yönüne; kalan süre kadar uzun
            if (barPart >= 0f && morph >= 0.999f && !closing) {
                val sw = dpf(4f)
                ensureEdgePath(w, h, sw)
                edgePaint.strokeWidth = sw
                edgePaint.strokeCap = Paint.Cap.ROUND
                edgePaint.color = Ui.withAlpha(barColor, 46)
                c.drawPath(edgePath, edgePaint)
                val len = edgeMeasure.length * barPart.coerceIn(0f, 1f)
                if (len > 1f) {
                    edgeSeg.reset()
                    edgeMeasure.getSegment(0f, len, edgeSeg, true)
                    edgePaint.color = barColor
                    c.drawPath(edgeSeg, edgePaint)
                }
                edgePaint.strokeCap = Paint.Cap.BUTT
            }
            // Onay nabzı: yeşil dolgu parlar, kenar kalınlaşıp incelir, ortada büyük onay işareti belirir
            val p = pulse
            if (p >= 0f) {
                val bump = sin(Math.PI * p).toFloat()
                shapeRect.set(0f, 0f, w, h)
                shapePaint.style = Paint.Style.FILL
                shapePaint.color = Ui.withAlpha(Ui.SUCCESS, (70 * bump).toInt())
                c.drawRoundRect(shapeRect, cardR, cardR, shapePaint)
                val sw = dpf(2f + 6f * bump)
                shapeRect.inset(sw / 2, sw / 2)
                edgePaint.strokeWidth = sw
                edgePaint.color = Ui.withAlpha(Ui.SUCCESS, (255 * bump).toInt())
                c.drawRoundRect(shapeRect, cardR, cardR, edgePaint)
                val s = dpf(56f + 16f * p)
                checkIco.alpha = (255 * bump).toInt()
                checkIco.setBounds(((w - s) / 2).toInt(), ((h - s) / 2).toInt(), ((w + s) / 2).toInt(), ((h + s) / 2).toInt())
                checkIco.draw(c)
            }
        }
    }.apply {
        setWillNotDraw(false)
        clipChildren = false
        addView(tab, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END))
        addView(card, FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
    }

    /** Pencere kart boyunda mı (açık, açılıyor ya da kapanıyor). */
    private var expandedLayout = false

    private fun ensureEdgePath(w: Float, h: Float, sw: Float) {
        val key = "$w|$h|$sw"
        if (key == edgeKey) return
        edgeKey = key
        val i = sw / 2f
        val l = i; val t = i; val r = w - i; val b = h - i
        val rad = (cardR - i).coerceAtLeast(0f)
        edgePath.reset()
        edgePath.moveTo(w / 2f, t)
        edgePath.lineTo(r - rad, t)
        edgePath.arcTo(RectF(r - 2 * rad, t, r, t + 2 * rad), 270f, 90f)
        edgePath.lineTo(r, b - rad)
        edgePath.arcTo(RectF(r - 2 * rad, b - 2 * rad, r, b), 0f, 90f)
        edgePath.lineTo(l + rad, b)
        edgePath.arcTo(RectF(l, b - 2 * rad, l + 2 * rad, b), 90f, 90f)
        edgePath.lineTo(l, t + rad)
        edgePath.arcTo(RectF(l, t, l + 2 * rad, t + 2 * rad), 180f, 90f)
        edgePath.lineTo(w / 2f, t)
        edgeMeasure.setPath(edgePath, false)
    }

    private val lp = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        y = dockY
        // Konum ekranın gerçek köşesinden ölçülsün: sistem çubukları pencereyi itip kartı ekran dışına taşımasın
        if (Build.VERSION.SDK_INT >= 30) { fitInsetsTypes = 0; fitInsetsSides = 0 }
        title = "TAG Asistan iş kartı"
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
        if (y >= 0) dockY = y
        place()
    }

    private val screenW get() = ctx.resources.displayMetrics.widthPixels
    private val screenH get() = ctx.resources.displayMetrics.heightPixels
    private val topLimit get() = dp(32f)

    private fun measureCard(): Int {
        card.measure(View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return card.measuredHeight
    }

    /**
     * Pencereyi kenara yerleştirir. Kapalıyken sekme boyunda; açıkken kart boyunda ve sekme kartın
     * kenardaki üst köşesinde kalır (kart sekmenin olduğu yerden büyür).
     */
    private fun place() {
        val sw = screenW; val sh = screenH
        dockY = dockY.coerceIn(topLimit, (sh - size - dp(24f)).coerceAtLeast(topLimit))
        if (expandedLayout) {
            if (cardH <= 0) cardH = measureCard()
            lp.width = cardW
            lp.height = cardH
            lp.x = if (left) margin else sw - cardW - margin
            lp.y = dockY.coerceAtMost((sh - cardH - dp(24f)).coerceAtLeast(topLimit))
            tabTop = (dockY - lp.y).coerceIn(0, (cardH - size).coerceAtLeast(0))
        } else {
            lp.width = size
            lp.height = size
            lp.x = if (left) margin else sw - size - margin
            lp.y = dockY
            tabTop = 0
        }
        (tab.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = Gravity.TOP or (if (left) Gravity.START else Gravity.END)
            topMargin = tabTop
        }
        (card.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = Gravity.TOP or (if (left) Gravity.START else Gravity.END)
        }
        tab.requestLayout()
        card.pivotX = if (left) 0f else cardW.toFloat()
        card.pivotY = tabTop + size / 2f
        if (shown) try { wm.updateViewLayout(frame, lp) } catch (e: Exception) {
            Recorder.log(ctx, TAG, "İş kartı penceresi yerleştirilemedi: ${e.message}")
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag() {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        var downAt = 0L
        // 16.12 kaydı: dokunuşun başladığı an da iletilir (teklif/kart öncesi başlamış dokunuş iptal sayılmasın)
        // v0.9.43: dokunuş sayımı saf [TapCounter]'da (1 = perde, 2 = uygulama, 3 = hızlı temizlik). Üçlü kapalıyken
        // sayaç eski yolu izler: ilk kalkıştan DOUBLE_TAP_MS sonra tek dokunuş, ikinci kalkışta anında çift dokunuş.
        val taps = TapCounter(tripleEnabled, { ms, r -> tab.postDelayed({ r() }, ms) },
            onTap = { at -> onTap(at) }, onDoubleTap = { onDoubleTap() }, onTripleTap = { at -> onTripleTap(at) },
            onLongPress = { onLongPress() })
        tab.setOnTouchListener { _, e ->
            if (expandedLayout) return@setOnTouchListener false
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
                        if (shown) try { wm.updateViewLayout(frame, lp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        // Bırakınca en yakın kenara yapışır
                        left = e.rawX < screenW / 2f
                        dockY = lp.y
                        place()
                        onMoved(left, dockY)
                    } else taps.up(downAt, System.currentTimeMillis(), moved = false)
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
    /** İş kartının son açıldığı an (ms, hiç açılmadıysa 0). */
    val cardOpenedAt: Long get() = openedAt

    /** Pencerenin ekrandaki yeri (asistanın kendi dokunuşu ona gelmesin diye). */
    fun rect() = android.graphics.Rect(lp.x, lp.y, lp.x + lp.width.coerceAtLeast(size), lp.y + lp.height.coerceAtLeast(size))

    fun show() {
        if (shown) {
            // Kalkan yeniden eklerken düşmüş olabilir: pencere gerçekten bağlı değilse yeniden eklenir
            if (frame.parent == null) { shown = false; Recorder.log(ctx, TAG, "Baloncuk penceresi düşmüş, yeniden ekleniyor") } else return
        }
        try {
            wm.addView(frame, lp); shown = true
        } catch (e: Exception) {
            Recorder.log(ctx, TAG, "Baloncuk gösterilemedi: ${e.javaClass.simpleName} ${e.message}")
        }
        syncBreath()
    }

    fun hide() {
        if (!shown) return
        settle()
        try { wm.removeViewImmediate(frame) } catch (_: Exception) {}
        shown = false
        syncBreath()
    }

    /** Teklifi kartta gösterir (açıksa yalnız yazıları yeniler). */
    fun showOffer(c: Card) {
        capTv.text = c.caption
        levelTv.text = c.level
        levelTv.setTextColor(c.color)
        levelTv.background = Ui.shape(ctx, Ui.wash(c.color), Ui.R_FULL)
        fareTv.text = c.fare
        fareTv.setTextColor(c.color)
        lineTv.text = c.line
        pickTv.text = c.pickup
        pickTv.setTextColor(if (c.pickupWarn) Ui.WARNING else Ui.MUTED)
        pickTv.visibility = if (c.pickup.isBlank()) View.GONE else View.VISIBLE
        noteTv.text = c.note
        noteTv.setTextColor(if (c.noteWarn) Ui.WARNING else Ui.MUTED)
        noteTv.visibility = if (c.note.isBlank()) View.GONE else View.VISIBLE
        barColor = c.color
        setCountdown(c.countdown)

        if (expanded && !closing) {
            // Açık kart: yazılar değişip boyu değiştiyse pencere de uyar
            val h = measureCard()
            if (h != cardH) { cardH = h; edgeKey = ""; place() }
            frame.invalidate()
            return
        }
        open()
    }

    private fun open() {
        val reopening = closing
        stopAnims()
        closing = false
        closeAfterPulse = false
        contentHidden = false
        closeReason = ""
        expanded = true
        expandedLayout = true
        decidedAt = 0L
        openedAt = System.currentTimeMillis()
        card.visibility = View.VISIBLE
        card.translationX = 0f
        cardH = measureCard()
        edgeKey = ""
        place()
        syncBreath()
        if (!shown) {
            // Pencere yok (perde açık, vardiya kapalı ya da ekleme başarısız): kart hazır bekler
            Recorder.log(ctx, TAG, "İş kartı açılamadı: baloncuk penceresi ekranda değil")
            applyMorph(1f)
            tab.visibility = View.GONE
            return
        }
        tab.visibility = View.VISIBLE
        val from = if (reopening) morph else 0f
        applyMorph(from)
        morphAnim = ValueAnimator.ofFloat(from, 1f).apply {
            duration = (Ui.Motion.MORPH * (1f - from)).toLong().coerceAtLeast(60L)
            interpolator = ease
            addUpdateListener { applyMorph(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) {
                    if (cancelled) return
                    applyMorph(1f)
                    tab.visibility = View.GONE
                }
            })
            start()
        }
        Recorder.log(ctx, TAG, "İş kartı açıldı: ${if (left) "sol" else "sağ"} kenar, y=${lp.y}, ${cardW}×$cardH px" +
            (if (barPart >= 0f) ", otomatik kabul geri sayımı" else ""))
        // Kartın gerçekten ekranda olduğu doğrulanır; değilse neden yazılır ve pencere yeniden eklenir
        frame.postDelayed({ verifyVisible() }, Ui.Motion.MORPH + 400)
    }

    private fun verifyVisible() {
        if (!expanded || closing) return
        val attached = frame.isAttachedToWindow
        val ok = shown && attached && frame.windowVisibility == View.VISIBLE && card.isShown && card.height > 0 && card.alpha > 0.9f
        if (ok) return
        Recorder.log(ctx, TAG, "İş kartı ekranda değil: pencere=${if (shown) "eklendi" else "yok"}, bağlı=$attached, " +
            "görünür=${frame.windowVisibility == View.VISIBLE}, kart=${card.width}×${card.height}, saydamlık=${"%.2f".format(card.alpha)}")
        if (shown && !attached) {
            try { wm.removeViewImmediate(frame) } catch (_: Exception) {}
            shown = false
            show()
        }
        applyMorph(1f)
        tab.visibility = View.GONE
    }

    /** Morph değerini uygular: sekme söner, kart içeriği belirip yerine oturur. */
    private fun applyMorph(t: Float) {
        morph = t
        tab.alpha = (1f - t / 0.35f).coerceIn(0f, 1f)
        if (!contentHidden) {
            val a = ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
            card.alpha = a
            val s = 0.9f + 0.1f * a
            card.scaleX = s; card.scaleY = s
        }
        frame.invalidate()
    }

    /** Kartı kapatıp kenardaki sekmeye döner (ters morph). */
    fun collapse() {
        if (!expanded) return
        if (closing) return
        if (pulse >= 0f) { closeAfterPulse = true; return }
        if (closeReason.isEmpty()) closeReason = "teklif kalktı"
        if (!shown) { finishClose(); return }
        closeMorph(Ui.Motion.MORPH)
    }

    private fun closeMorph(ms: Long) {
        closing = true
        morphAnim?.cancel()
        tab.visibility = View.VISIBLE
        val from = morph
        morphAnim = ValueAnimator.ofFloat(from, 0f).apply {
            duration = (ms * from).toLong().coerceAtLeast(60L)
            interpolator = ease
            addUpdateListener { applyMorph(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) { if (!cancelled) finishClose() }
            })
            start()
        }
    }

    private fun finishClose() {
        val was = expanded
        stopAnims()
        expanded = false
        expandedLayout = false
        closing = false
        closeAfterPulse = false
        pulse = -1f
        contentHidden = false
        card.visibility = View.GONE
        card.translationX = 0f
        tab.visibility = View.VISIBLE
        applyMorph(0f)
        tab.alpha = 1f
        setCountdown(null)
        place()
        syncBreath()
        if (was) Recorder.log(ctx, TAG, "İş kartı kapandı (${closeReason.ifEmpty { "teklif kalktı" }}) · " +
            "${(System.currentTimeMillis() - openedAt) / 100 / 10.0} sn açık kaldı")
        closeReason = ""
    }

    /** Kabul: kısa yeşil onay nabzı; nabız bitince (servis isterse) kart daireye döner. */
    private fun playPulse() {
        pulseAnim?.cancel()
        setCountdown(null)
        pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Ui.Motion.PULSE
            interpolator = ease
            addUpdateListener {
                val p = it.animatedValue as Float
                pulse = p
                val dip = 1f - 0.035f * sin(Math.PI * p).toFloat()
                card.scaleX = dip; card.scaleY = dip
                frame.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) {
                    pulse = -1f
                    card.scaleX = 1f; card.scaleY = 1f
                    frame.invalidate()
                    if (!cancelled && closeAfterPulse && expanded) { closeAfterPulse = false; collapse() }
                }
            })
            start()
        }
    }

    /** Ret: içerik kenara doğru kayıp söner; aynı anda kartın gövdesi ters morph ile daireye büzülür. */
    private fun slideAway() {
        if (!shown) return
        setCountdown(null)
        contentHidden = true
        val dir = if (left) -1f else 1f
        card.animate().cancel()
        card.animate().translationX(dir * cardW * 0.45f).alpha(0f)
            .setDuration(Ui.Motion.SLIDE).setInterpolator(Ui.Motion.exit()).start()
        closeMorph(Ui.Motion.MORPH)
    }

    /** Geri sayımı kenar şeridine verir. Servis yarım-bir saniyede bir örnek yollar; arası akıcı doldurulur. */
    private fun setCountdown(v: Float?) {
        if (v == null) {
            cdAnim?.cancel(); cdAnim = null
            barPart = -1f; cdLast = -1f; cdLastAt = 0L; cdRate = 1f / CD_GUESS_MS
            frame.invalidate()
            return
        }
        val c = v.coerceIn(0f, 1f)
        if (c == cdLast) return
        val now = SystemClock.uptimeMillis()
        if (cdLast >= 0f && c < cdLast && now > cdLastAt) cdRate = (cdLast - c) / (now - cdLastAt)
        cdLast = c; cdLastAt = now
        cdAnim?.cancel()
        barPart = c
        frame.invalidate()
        if (!shown || c <= 0f || cdRate <= 0f) return
        cdAnim = ValueAnimator.ofFloat(c, 0f).apply {
            duration = (c / cdRate).toLong().coerceIn(50L, 15_000L)
            interpolator = LinearInterpolator()
            addUpdateListener { barPart = it.animatedValue as Float; frame.invalidate() }
            start()
        }
    }

    private fun stopAnims() {
        morphAnim?.cancel(); morphAnim = null
        pulseAnim?.cancel(); pulseAnim = null
        card.animate().cancel()
        pulse = -1f
    }

    /** Pencere kalkarken yarım kalan hareketi bitmiş haline getirir (yarı saydam kart kalmasın). */
    private fun settle() {
        if (!expanded && !expandedLayout) return
        if (closing || closeAfterPulse || !expanded) { finishClose(); return }
        stopAnims()
        card.translationX = 0f
        applyMorph(1f)
        tab.visibility = View.GONE
    }

    /** Ekranın tamamını [ms] boyunca dokunmaya kapatır (kart da açıksa kartın altında kalır). */
    fun shield(ms: Long) {
        frame.removeCallbacks(shieldOff)
        if (!shieldOn) {
            try {
                wm.addView(shieldView, shieldLp); shieldOn = true
            } catch (e: Exception) {
                Recorder.log(ctx, TAG, "Kalkan eklenemedi: ${e.message}")
            }
            // Kart kalkanın üstünde kalsın: yeniden eklenir
            if (shieldOn && shown) {
                try { wm.removeViewImmediate(frame) } catch (_: Exception) {}
                shown = false
                show()
            }
        }
        frame.postDelayed(shieldOff, ms)
    }

    fun unshield() {
        frame.removeCallbacks(shieldOff)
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
        syncBreath()
        if (isDecided() && was != mode && shown && !expanded) {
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
        syncBreath()
    }
}

/**
 * v0.9.85 baloncuğun yüzü: ölçüler, rakam yazımı ve halkanın hali. Saf hesap; çizim [Bubble]'da.
 *
 * 18.12 kaydı: sürücü baloncukta günün brüt ve net kazancını, daha büyük ve belirgin bir baloncuk ve "neon gibi, nefes
 * alıp veren" bir halka istedi. Bulanıklık (BlurMaskFilter) pahalı olduğu için ışık, aynı yayın üst üste çizilen iki
 * geniş ve saydam kopyasıdır; yalnız saydamlıkları değişir.
 */
object BubbleFace {
    /** Gövdenin çapı ve ışığın taşması için pencerenin her yandaki payı (dp). */
    const val SIZE_DP = 80f
    const val GLOW_PAD_DP = 6f
    const val RING_DP = 4f
    const val GLOW_IN_DP = 9f
    const val GLOW_OUT_DP = 16f
    /** Bir nefes (sön → parla → sön). */
    const val BREATH_MS = 3_600L
    /** Dururken ışığın düzeyi (0..1). */
    const val REST = 0.5f
    /** Bir nefeste kaç ayrı parlaklık adımı çizilir (her kare değil). */
    const val STEPS = 40

    private val tr = java.util.Locale("tr", "TR")

    /** "1.020": binlik ayraçlı, ₺ işaretsiz; eksi tutar "−45". */
    fun figure(v: Double): String {
        val n = v.roundToInt()
        return (if (n < 0) "−" else "") + String.format(tr, "%,d", kotlin.math.abs(n))
    }

    /** Döngünün yeri (0..1) → nefes düzeyi (0..1): başta ve sonda sönük, ortada en parlak; yumuşak geçiş. */
    fun breath(phase: Float): Float = ((1.0 - cos(2.0 * Math.PI * phase)) / 2.0).toFloat().coerceIn(0f, 1f)

    /** Işık kopyasının saydamlığı (0..255). İç kopya %18 ↔ %50, dış kopya %5 ↔ %24. */
    fun glowAlpha(level: Float, outer: Boolean): Int {
        val l = level.coerceIn(0f, 1f)
        val a = if (outer) 0.05f + (0.24f - 0.05f) * l else 0.18f + (0.50f - 0.18f) * l
        return (a * 255).roundToInt()
    }

    /** Halkanın çizimi: [sweep] 0..1, [glow] ışık kopyaları çizilsin mi, [alpha] asıl yayın saydamlığı. */
    /**
     * [halo]: ilerlemeden bağımsız, tam çevre soluk taban ışığı (beklerken). 18.12 kaydı (inceleme): ilerleme sıfırken ya da
     * hedef yokken (vardiya başı, net eksi) halka da nefes de yoktu; neon halka tam baloncuğun boşta beklediği anda görünmüyordu.
     */
    data class Look(val sweep: Float, val color: Int, val alpha: Int, val glow: Boolean, val glowColor: Int, val halo: Boolean = false)

    /** Taban ışığının ilerleme ışığına oranı (soluk kalsın: ilerleme yayı üstünde okunur). */
    const val HALO_SHARE = 0.45f
    /** Taban ışığının altındaki ince tam halkanın saydamlığı (0..255). */
    const val HALO_RING_ALPHA = 84

    /**
     * Karar anında (kârlı / makul / zarar) halka dolu ve karar renginde. Beklerken ilerleme yayı tema vurgusunda ve ışıklı;
     * hedef dolunca yeşil. İş sürerken ([busy]) ışık yok ve yay solar: baloncuk dikkat çekmez. Hedef yoksa yalnız iz.
     */
    fun look(decided: Boolean, busy: Boolean, progress: Float?, decidedColor: Int, accent: Int, accent2: Int, success: Int): Look {
        if (decided) return Look(1f, decidedColor, 255, false, decidedColor)
        val p = progress?.coerceIn(0f, 1f) ?: return Look(0f, accent2, 0, false, accent, halo = !busy)
        val full = p >= 1f
        val main = if (full) success else accent2
        val halo = if (full) success else accent
        return if (busy) Look(p, main, 115, false, halo) else Look(p, main, 255, p > 0f, halo, halo = true)
    }

    /** Nefes neden duruyor; null: nefes alır. Kayda da bu söz yazılır. */
    fun stillReason(shown: Boolean, seen: Boolean, screenOn: Boolean, expanded: Boolean, decided: Boolean, busy: Boolean,
                    progress: Float?, animations: Boolean): String? = when {
        !shown || !seen -> "baloncuk ekranda değil"
        !screenOn -> "ekran kapalı"
        expanded -> "iş kartı açık"
        decided -> "teklif kararı gösteriliyor"
        busy -> "iş sürüyor"
        // 18.12 kaydı (inceleme): ilerleme yokken de taban ışığı nefes alır ([Look.halo])
        !animations -> "sistem animasyonları kapalı"
        else -> null
    }

    /** Yazı [max] genişliğe sığmıyorsa oranla küçülür, [min] altına inmez. */
    fun fit(width: Float, max: Float, size: Float, min: Float): Float =
        if (width <= max || width <= 0f) size else (size * max / width).coerceAtLeast(min)
}
