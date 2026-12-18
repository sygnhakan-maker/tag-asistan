package com.hakan.tagasistan

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * v0.9.67 "cam" parçaları: Gizlilik görünümünün dili (kilit ekranı gibi; koyu geçişli zemin, yarı saydam cam kutular,
 * yuvarlak düğmeler, bildirim kartları). Normal perde ([CoverMix]) de artık bu parçalarla çizilir; iki görünüm
 * aynı bildirim kartını kullanır.
 */
class CoverGlass(private val ctx: Context) {
    companion object {
        /** v0.9.85 düğme ailesinin ölçüleri (dp). */
        const val TOP_VISUAL = 42; const val TOP_TOUCH = 56; const val TOP_BAR = 44; const val TOP_OUT = 7
        const val ROUND_VISUAL = 52; const val ROUND_COL = 56
        const val MAIN_H = 64; const val MAIN_R = 20f
        /** Tam genişlikteki ana düğmenin basış ölçeği: %93 bu genişlikte fazla oynar (yuvarlak düğmeler %93). */
        const val MAIN_PRESS = 0.97f

        /** Düğmenin durum katmanı ([roundBtn], [mainBtn] ve perdelerin kendi kurduğu ana düğmeler kökte taşır). */
        fun stateOf(v: View?): StateBtn? = v?.tag as? StateBtn
    }

    private val d = ctx.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    fun dpf(v: Float) = v * d

    fun tv(type: Ui.Type, color: Int = Ui.FG) = TextView(ctx).apply {
        Ui.style(this, type, color)
        setShadowLayer(4f, 0f, 1f, Color.argb(120, 0, 0, 0))
    }

    fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }

    /** Cam zemin: beyazın [a] saydamlığı ve ince ışık kenarı. */
    fun glass(radiusDp: Float, a: Int = 34): GradientDrawable = GradientDrawable().apply {
        setColor(Color.argb(a, 255, 255, 255)); cornerRadius = dpf(radiusDp)
        setStroke(dp(1), Color.argb(22, 255, 255, 255))
    }

    /** Perde zemini: seçili hazır tema ([CoverTheme]); tema değişince yeniden çizdirmek yeter. */
    fun backdrop(): Drawable = CoverTheme.backdrop(ctx)

    /** [head] ile kurulan kutu başlığının simgesini yeniden boyar (tema vurgusu değişince). */
    fun tintHead(head: View, icon: Ico.Kind, color: Int) {
        ((head as? LinearLayout)?.getChildAt(0) as? ImageView)?.setImageDrawable(Ico(icon, color, 2f))
    }

    fun widget(): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(22f)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    /** Kutu başlığı: küçük simge + ad. */
    fun head(icon: Ico.Kind, label: String, color: Int) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, color, 2f)) }, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
        addView(tv(Ui.Type.CAPTION, Color.argb(210, 255, 255, 255)).apply { text = label; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
    }

    // ------------------------------------------------------------ v0.9.85 düğme ailesi

    /**
     * Cam düğme yüzü: dikey geçiş (üstte açık, altta koyu), 1 dp kenar, üstte ince ışık çizgisi ve altta yumuşak iç gölge.
     * Bulanıklık ve gölge katmanı yok; iki geçiş ve iki çizgi çizilir. [radius] büyükse (≥ yüksekliğin yarısı) daire olur.
     */
    class Face(private val top: Int, private val bottom: Int, private val edge: Int, private val radius: Float,
               private val light: Int = Color.argb(77, 255, 255, 255), private val shade: Int = Color.argb(41, 0, 0, 0),
               private val density: Float = 1f) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dark = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val r = RectF()
        private var a = 255
        override fun onBoundsChange(b: android.graphics.Rect) {
            val t = b.top.toFloat(); val h = b.height().toFloat()
            fill.shader = LinearGradient(0f, t, 0f, t + h, top, bottom, Shader.TileMode.CLAMP)
            dark.shader = LinearGradient(0f, t + h * 0.62f, 0f, t + h, Color.TRANSPARENT, shade, Shader.TileMode.CLAMP)
        }
        override fun draw(c: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val w = density
            r.set(b.left + w / 2, b.top + w / 2, b.right - w / 2, b.bottom - w / 2)
            val rad = minOf(radius, r.height() / 2f, r.width() / 2f)
            fill.alpha = a; dark.alpha = a
            c.drawRoundRect(r, rad, rad, fill)
            c.drawRoundRect(r, rad, rad, dark)
            line.strokeWidth = w
            line.shader = null; line.color = edge; line.alpha = Color.alpha(edge) * a / 255
            c.drawRoundRect(r, rad, rad, line)
            // Üst ışık: kenarın 1 dp içinde, yukarıdan aşağı sönen çizgi (yalnız üst kavis görünür)
            r.inset(w, w)
            line.shader = LinearGradient(0f, r.top, 0f, r.top + minOf(rad, r.height() * 0.4f), light, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            line.alpha = a
            c.drawRoundRect(r, (rad - w).coerceAtLeast(0f), (rad - w).coerceAtLeast(0f), line)
        }
        override fun setAlpha(alpha: Int) { a = alpha; invalidateSelf() }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    private fun press(face: Drawable, radiusDp: Float): Drawable =
        android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Color.argb(40, 255, 255, 255)), face,
            Ui.shape(ctx, Color.WHITE, radiusDp))

    /**
     * Düğme ailesinin ortak yüzü. [tone] yoksa nötr cam (beyaz %20 → %7); varsa o tonun hafif vurgusu (etkin düğme,
     * Acil'de kırmızı). Dokununca hafif parlar.
     */
    fun face(radiusDp: Float = Ui.R_FULL, tone: Int? = null): Drawable {
        val f = if (tone == null) Face(Color.argb(51, 255, 255, 255), Color.argb(18, 255, 255, 255), Color.argb(41, 255, 255, 255), dpf(radiusDp), density = d)
            else Face(Ui.withAlpha(tone, 64), Ui.withAlpha(tone, 22), Ui.withAlpha(tone, 110), dpf(radiusDp), density = d)
        return press(f, radiusDp)
    }

    /** Ana düğmenin dolu hali (iş sürerken asıl eylem): tonun kendisi, üstte ışık. Yazı koyu ([Ui.ON_PRIMARY]). */
    fun faceFill(tone: Int, radiusDp: Float = MAIN_R): Drawable =
        press(Face(Ui.blend(tone, Color.WHITE, 0.12f), Ui.blend(tone, Color.BLACK, 0.07f), Color.TRANSPARENT, dpf(radiusDp),
            light = Color.argb(115, 255, 255, 255), shade = Color.argb(20, 0, 0, 0), density = d), radiusDp)

    /** Ana düğmenin çerçeveli hali (beklerken, yolcu araçtayken): nötr cam, [tone] verilirse o tonda kenar ve hafif zemin. */
    fun faceLine(tone: Int? = null, radiusDp: Float = MAIN_R): Drawable =
        press(if (tone == null) Face(Color.argb(38, 255, 255, 255), Color.argb(15, 255, 255, 255), Color.argb(77, 255, 255, 255), dpf(radiusDp),
                light = Color.argb(66, 255, 255, 255), shade = Color.argb(31, 0, 0, 0), density = d)
            else Face(Ui.withAlpha(tone, 56), Ui.withAlpha(tone, 26), Ui.withAlpha(tone, 190), dpf(radiusDp),
                light = Color.argb(66, 255, 255, 255), shade = Color.argb(31, 0, 0, 0), density = d), radiusDp)

    /**
     * Üst çubuk düğmesi (Acil, Geri): 42 dp görsel, etiketsiz ([desc] ekran okuyucuya), dokunma alanı 56 dp.
     * Çubuk 44 dp görünsün diye dokunma alanı görselin 7 dp dışına taşar ([TOP_OUT]); yerleştiren eksi kenar boşluğu verir.
     */
    fun topBtn(icon: Ico.Kind, desc: String, tone: Int? = null, tint: Int = Ui.FG, onTap: (View) -> Unit): FrameLayout = FrameLayout(ctx).apply {
        addView(FrameLayout(ctx).apply {
            background = face(Ui.R_FULL, tone)
            isDuplicateParentStateEnabled = true
            Ui.Motion.pressScale(this)
            addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, tint, 2.1f)) }, FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
        }, FrameLayout.LayoutParams(dp(TOP_VISUAL), dp(TOP_VISUAL), Gravity.CENTER))
        minimumWidth = dp(TOP_TOUCH); minimumHeight = dp(TOP_TOUCH)
        isClickable = true
        contentDescription = desc
        setOnClickListener { v -> onTap(v) }
    }

    /**
     * Üst çubuk: solda Acil, ortada [mid] (durum hapı ya da tarih), sağda Geri. Görünen yükseklik 44 dp; düğmelerin 56 dp
     * dokunma alanı çubuğun dışına taşar (eksi kenar boşluğu; alttaki yazı dokunuşu yutmaz).
     */
    fun topBar(acil: View, mid: View, back: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        val t = dp(TOP_TOUCH); val out = -dp(TOP_OUT)
        addView(acil, LinearLayout.LayoutParams(t, t).apply { marginStart = out })
        addView(FrameLayout(ctx).apply {
            addView(mid, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(1); marginEnd = dp(1) })
        addView(back, LinearLayout.LayoutParams(t, t).apply { marginEnd = out })
    }

    /** [topBar]'ın yerleşim ölçüsü: 56 dp'lik satırın altı ve üstü 6'şar dp komşusuna taşar, görünen çubuk 44 dp kalır. */
    fun topBarLp() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(TOP_TOUCH)).apply {
        topMargin = -dp((TOP_TOUCH - TOP_BAR) / 2); bottomMargin = -dp((TOP_TOUCH - TOP_BAR) / 2)
    }

    /**
     * Yuvarlak kısayol: 52 dp cam daire ve altında kısa adı; sütun en az 56 dp. Sütunun tamamı dokunma alanıdır
     * (sıraya eşit paylaştırılınca 64 dp'yi geçer). [tone] verilirse etkin / önemli düğmenin hafif vurgusu.
     */
    fun roundBtn(icon: Ico.Kind, label: String, tone: Int? = null, desc: String = label, tint: Int = Ui.FG,
                 badge: Int = 0, step: CoverLive.Step? = null, disguise: Boolean = false, onTap: (View) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        minimumWidth = dp(ROUND_COL)
        clipChildren = false; clipToPadding = false
        val iconView = ImageView(ctx).apply { setImageDrawable(Ico(icon, tint, 2.1f)) }
        val fx = Fx(ctx).apply { round = true }
        val circle = FrameLayout(ctx).apply {
            background = face(Ui.R_FULL, tone)
            isDuplicateParentStateEnabled = true
            Ui.Motion.pressScale(this)   // basış: %93 + dalga
            addView(iconView, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            addView(fx, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        // v0.9.85 sayı rozeti (okunmamış mesaj): dairenin sağ üst köşesinde, 20 dp, vurgu renginde
        addView(FrameLayout(ctx).apply {
            clipChildren = false
            addView(circle, FrameLayout.LayoutParams(dp(ROUND_VISUAL), dp(ROUND_VISUAL)))
            isDuplicateParentStateEnabled = true
            if (badge > 0) addView(TextView(ctx).apply {
                Ui.style(this, Ui.Type.NAV, Ui.ON_PRIMARY)
                typeface = Ui.TEXT_SEMIBOLD
                text = if (badge > 9) "9+" else badge.toString(); gravity = Gravity.CENTER; includeFontPadding = false
                minWidth = dp(20); setPadding(dp(5), 0, dp(5), 0)
                background = GradientDrawable().apply { setColor(CoverTheme.accent); cornerRadius = dpf(10f) }
                translationX = dpf(4f)
            }, FrameLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(20), Gravity.TOP or Gravity.END))
        }, LinearLayout.LayoutParams(dp(ROUND_VISUAL), dp(ROUND_VISUAL)))
        val labelTv = tv(Ui.Type.NAV, Color.argb(210, 255, 255, 255)).apply { text = label; gravity = Gravity.CENTER; maxLines = 1 }
        addView(labelTv, lp(LinearLayout.LayoutParams.WRAP_CONTENT, top = 4))
        isClickable = true
        contentDescription = desc
        setOnClickListener { v -> onTap(v) }
        tag = StateBtn(this, circle, iconView, labelTv, fx, step, disguise, true,
            StateBtn.Base({ face(Ui.R_FULL, tone) }, icon, tint, labelTv.currentTextColor, label, desc), this@CoverGlass)
    }

    /**
     * Ana düğme (64 dp, tam genişlik): [filled] dolu yeşil yüz ve koyu yazı, değilse çerçeveli cam. Durum katmanı ve basış
     * ölçeği hazır gelir; [step] verilirse düğme o adımın halini gösterir ([StateBtn]).
     */
    fun mainBtn(label: String, icon: Ico.Kind?, tone: Int?, filled: Boolean, desc: String = label,
                step: CoverLive.Step? = null, disguise: Boolean = false, onTap: (View) -> Unit): FrameLayout = FrameLayout(ctx).apply {
        val ink = if (filled) Ui.ON_PRIMARY else Ui.FG
        val bg: () -> Drawable = { if (filled && tone != null) faceFill(tone) else faceLine(tone) }
        background = bg()
        val iconView = ImageView(ctx).apply { icon?.let { setImageDrawable(Ico(it, ink, 2.6f)) }; visibility = if (icon != null) View.VISIBLE else View.GONE }
        val labelTv = TextView(ctx).apply { Ui.style(this, Ui.Type.BUTTON, ink); text = label; textSize = 19f; maxLines = 1; gravity = Gravity.CENTER }
        val fx = Fx(ctx).apply { round = false; radius = dpf(MAIN_R) }
        addView(fx, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
            addView(labelTv)
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        Ui.Motion.pressScale(this, MAIN_PRESS)
        contentDescription = desc
        isClickable = true
        setOnClickListener { v -> onTap(v) }
        tag = StateBtn(this, this, iconView, labelTv, fx, step, disguise, false, StateBtn.Base(bg, icon, ink, ink, label, desc), this@CoverGlass)
    }

    /**
     * v0.9.85 düğmenin durum katmanı: yalnız çizer, dokunuş almaz.
     *  - sürüyor, yuvarlak düğme: kenarda dönen yay (1,1 sn'de bir tur);
     *  - sürüyor, ana düğme: soldan ilerleyen dolgu; yeri adımın başladığı andan ölçülür ([CoverLive.fill]),
     *    takılma sınırında dolar;
     *  - bitti: bir kez atan onay nabzı ([Ui.Motion.PULSE]);
     *  - takıldı ya da hazır: hareket yok.
     * Görünmezken ve sistem animasyonları kapalıyken animasyon çalışmaz; hal sabit çizilir.
     */
    class Fx(ctx: Context) : View(ctx) {
        var round = true
        var radius = 0f
        var accent = CoverTheme.accent
        private var state = CoverLive.BtnState.IDLE
        private var since = 0L
        private var seen = false
        private var spin: android.animation.ValueAnimator? = null
        private var beat: android.animation.ValueAnimator? = null
        private var pulse = -1f
        private var lastPx = -1
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val clip = Path()

        /** Sürekli hareket şu an çalışıyor mu (test ve kayıt için). */
        val moving: Boolean get() = spin?.isRunning == true

        init { isClickable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun set(state: CoverLive.BtnState, since: Long, beatNow: Boolean) {
            val was = this.state
            this.state = state; this.since = since
            if (state != CoverLive.BtnState.DONE) { beat?.cancel(); beat = null; pulse = -1f }
            else if (beatNow && was != CoverLive.BtnState.DONE || beatNow && beat == null && pulse < 0f) play()
            sync()
            invalidate()
        }

        private fun play() {
            beat?.cancel()
            if (!Ui.Motion.enabled() || !seen) { pulse = -1f; return }
            beat = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Ui.Motion.PULSE; interpolator = Ui.Motion.ease()
                addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: android.animation.Animator) { pulse = -1f; invalidate() }
                })
                start()
            }
        }

        private fun sync() {
            val want = seen && state == CoverLive.BtnState.BUSY && Ui.Motion.enabled()
            if (want && spin == null) spin = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SPIN_MS; repeatCount = android.animation.ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    if (round) invalidate()
                    else {
                        // Dolgu yavaş ilerler: yalnız bir piksel ilerleyince yeniden çizilir
                        val px = (width * CoverLive.fill(since, System.currentTimeMillis())).toInt()
                        if (px != lastPx) { lastPx = px; invalidate() }
                    }
                }
                start()
            } else if (!want && spin != null) { spin?.cancel(); spin = null }
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            seen = isVisible
            if (!isVisible) { beat?.cancel(); beat = null; pulse = -1f }
            sync()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            seen = false; beat?.cancel(); beat = null; pulse = -1f; sync()
        }

        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            if (state == CoverLive.BtnState.BUSY) {
                if (round) {
                    val sw = 3f * d
                    paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = sw
                    paint.color = accent
                    r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2)
                    // Açı saatten gelir: düğme yeniden kurulsa da yay kaldığı yerden döner
                    val turn = if (spin != null) (android.os.SystemClock.uptimeMillis() % SPIN_MS) / SPIN_MS.toFloat() else 0f
                    c.drawArc(r, -90f + 360f * turn, 90f, false, paint)
                } else {
                    val f = CoverLive.fill(since, System.currentTimeMillis())
                    if (f > 0f) {
                        clip.reset(); r.set(0f, 0f, w, h); clip.addRoundRect(r, radius, radius, Path.Direction.CW)
                        val save = c.save(); c.clipPath(clip)
                        paint.style = Paint.Style.FILL; paint.color = Ui.withAlpha(Ui.SUCCESS, 87)
                        c.drawRect(0f, 0f, w * f, h, paint)
                        c.restoreToCount(save)
                    }
                }
            }
            val p = pulse
            if (p >= 0f) {
                // Onay nabzı: kenardan içeri doğru incelip sönen yeşil çizgi
                val bump = kotlin.math.sin(Math.PI * p).toFloat()
                val sw = (1.5f + 5f * bump) * d
                paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.BUTT; paint.strokeWidth = sw
                paint.color = Ui.withAlpha(if (round) Ui.SUCCESS else Color.WHITE, (230 * bump).toInt().coerceIn(0, 255))
                r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2)
                val rad = if (round) h / 2f else (radius - sw / 2).coerceAtLeast(0f)
                c.drawRoundRect(r, rad, rad, paint)
            }
        }

        companion object { const val SPIN_MS = 1_100L }
    }

    /**
     * v0.9.85 durum söyleyen düğme: aynı düğme hazır / sürüyor / bitti / takıldı hallerini hem görüntüyle hem yazıyla
     * söyler (Ara → Aranıyor… → Arandı; takılınca kehribar "Yeniden dene"). Hal, canlı durum satırıyla aynı adım
     * durumundan gelir ([CoverLive.Buttons]). Düğmenin kökünde `tag` olarak durur ([CoverGlass.stateOf]).
     */
    class StateBtn(val root: View, private val face: View, private val icon: ImageView, private val label: TextView, val fx: Fx,
                   val step: CoverLive.Step?, private val disguise: Boolean, private val round: Boolean,
                   private val base: Base, private val g: CoverGlass) {
        /** Düğmenin hazır hali: yüz, simge, simge rengi, yazı rengi, yazı, ekran okuyucu sözü. */
        class Base(val bg: () -> Drawable, val icon: Ico.Kind?, val tint: Int, val ink: Int, val label: String, val desc: String)

        var state = CoverLive.BtnState.IDLE; private set
        private val revert = Runnable { show(CoverLive.BtnLook(CoverLive.BtnState.IDLE), System.currentTimeMillis()) }
        private val stroke = if (round) 2.1f else 2.6f
        // Görünümün kendi sırası pencereye bağlanana dek bekletir; geri dönüş ana iş parçacığının sırasından verilir
        private val main = android.os.Handler(android.os.Looper.getMainLooper())

        /** Düğmede şu an yazan söz (test için). */
        val text: String get() = label.text.toString()

        fun show(look: CoverLive.BtnLook, now: Long) {
            val st = if (step == null) CoverLive.BtnState.IDLE else look.state
            main.removeCallbacks(revert)
            // Başarı kısa süre görünür; perde yeniden çizilmese de düğme kendiliğinden eski haline döner
            if (st == CoverLive.BtnState.DONE) {
                val left = CoverLive.DONE_MS - (now - look.since)
                if (left <= 0L) { show(CoverLive.BtnLook(CoverLive.BtnState.IDLE), now); return }
                main.postDelayed(revert, left)
            }
            val fresh = st == CoverLive.BtnState.DONE && now - look.since < Ui.Motion.PULSE
            fx.set(st, look.since, fresh)
            if (st == state) return
            state = st
            val s = step
            label.text = if (s == null) base.label else CoverLive.btnLabel(s, st, base.label, disguise)
            root.contentDescription = if (st == CoverLive.BtnState.IDLE || s == null) base.desc
                else base.desc + " · " + CoverLive.btnLabel(s, st, base.label, disguise).trimEnd('…')
            icon.alpha = 1f
            when (st) {
                CoverLive.BtnState.IDLE -> {
                    face.background = base.bg()
                    setIcon(base.icon, base.tint); label.setTextColor(base.ink)
                }
                CoverLive.BtnState.BUSY -> {
                    face.background = if (round) base.bg() else g.faceLine(Ui.SUCCESS)
                    if (round) { setIcon(base.icon, base.tint); icon.alpha = 0.55f } else setIcon(null, 0)
                    label.setTextColor(Ui.FG)
                }
                CoverLive.BtnState.DONE -> {
                    face.background = if (round) g.face(Ui.R_FULL, Ui.SUCCESS) else g.faceFill(Ui.SUCCESS)
                    setIcon(Ico.Kind.CHECK, if (round) Ui.SUCCESS else Ui.ON_PRIMARY)
                    label.setTextColor(if (round) Ui.FG else Ui.ON_PRIMARY)
                }
                CoverLive.BtnState.STUCK -> {
                    face.background = if (round) g.face(Ui.R_FULL, Ui.WARNING) else g.faceLine(Ui.WARNING)
                    setIcon(Ico.Kind.RETRY, Ui.WARNING)
                    label.setTextColor(if (round) Ui.WARNING else Ui.FG)
                }
            }
        }

        private fun setIcon(kind: Ico.Kind?, color: Int) {
            if (kind == null) { icon.visibility = View.GONE; return }
            icon.visibility = View.VISIBLE
            icon.setImageDrawable(Ico(kind, color, stroke))
        }
    }

    fun pair(a: View, b: View, gapDp: Int = 10) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(gapDp) })
    }

    /** Küçük çizgi grafik: verilen değerlerin gidişi, altı soluk dolgulu. */
    class Spark(ctx: Context) : View(ctx) {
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

    /** Halka: [p] (0..1) kadarı [color] ile dolu. */
    class Ring(ctx: Context) : View(ctx) {
        var p = 0f; var color = CoverTheme.accent
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val s = 5f * resources.displayMetrics.density
            paint.strokeWidth = s
            r.set(s, s, width - s, height - s)
            paint.color = Color.argb(50, 255, 255, 255); c.drawArc(r, 0f, 360f, false, paint)
            paint.color = color
            if (p > 0f) c.drawArc(r, -90f, 360f * p.coerceIn(0f, 1f), false, paint)
        }
    }

    /**
     * v0.9.85 çift halka: dış kalın halka günlük hedefin ne kadarı tutuldu ([p]), iç ince halka saatlik tempo ([pace]);
     * ortada net ve yüzde. Üç boy: beklerken 138 dp (etiket + ₺ net + %), iş sürerken 88 dp ("net" + rakam), yolcu
     * araçtayken 64 dp (yalnız rakam, nötr beyaz). Değer değişimi [animateTo] ile yumuşak geçer; görünmezken animasyon
     * başlamaz, süren de durur. Ortadaki yazı dp ile ölçülür: yazı ölçeği büyüse de halkanın içinde kalır.
     */
    class DualRing(ctx: Context) : View(ctx) {
        var p = 0f; private set
        var pace = 0f; private set
        var color = CoverTheme.accent
        var paceColor = Color.argb(217, 255, 255, 255)
        var label = ""; var value = ""; var sub = ""
        var valueColor = Ui.FG
        /** Yayların saydamlık çarpanı (yolcu araçtayken 0,6); ortadaki rakam etkilenmez. */
        var arcAlpha = 1f
        private fun dim(c: Int) = Ui.withAlpha(c, (Color.alpha(c) * arcAlpha).toInt().coerceIn(0, 255))
        private var anim: android.animation.ValueAnimator? = null
        private var sizeAnim: android.animation.ValueAnimator? = null
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val r = RectF()

        /** Animasyon şu an sürüyor mu (test için). */
        val animating: Boolean get() = anim?.isRunning == true || sizeAnim?.isRunning == true

        fun animateTo(np: Float, npace: Float) {
            val tp = np.coerceIn(0f, 1f); val tc = npace.coerceIn(0f, 1f)
            anim?.cancel()
            if (!isShown || (tp == p && tc == pace)) { p = tp; pace = tc; invalidate(); return }
            val p0 = p; val c0 = pace
            anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Ui.Motion.PULSE; interpolator = Ui.Motion.ease()
                addUpdateListener { val k = it.animatedValue as Float; p = p0 + (tp - p0) * k; pace = c0 + (tc - c0) * k; invalidate() }
                start()
            }
        }

        /** Halkanın boyu (px): görünürken 300 ms'de büyür / küçülür, değilse hemen. */
        fun resize(px: Int) {
            val lp = layoutParams ?: return
            sizeAnim?.cancel()
            if (lp.width == px && lp.height == px) return
            if (!isShown || lp.width <= 0) { lp.width = px; lp.height = px; layoutParams = lp; return }
            sizeAnim = android.animation.ValueAnimator.ofInt(lp.width, px).apply {
                duration = 300L; interpolator = Ui.Motion.ease()
                addUpdateListener { val v = it.animatedValue as Int; lp.width = v; lp.height = v; layoutParams = lp }
                start()
            }
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            if (!isVisible) { anim?.end(); sizeAnim?.end() }
        }

        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); anim?.end(); sizeAnim?.end() }

        override fun onDraw(c: Canvas) {
            val s = minOf(width, height).toFloat()
            if (s <= 0f) return
            val d = resources.displayMetrics.density
            val cx = width / 2f; val cy = height / 2f
            val ow = s * 0.078f; val iw = (s * 0.027f).coerceAtLeast(1.5f * d)
            val or = s / 2f - ow / 2f - 0.5f * d
            val ir = or - ow / 2f - s * 0.045f - iw / 2f
            val track = Color.argb(43, 255, 255, 255)
            arc.strokeWidth = ow; arc.color = track; c.drawCircle(cx, cy, or, arc)
            if (p > 0.004f) { arc.color = dim(color); r.set(cx - or, cy - or, cx + or, cy + or); c.drawArc(r, -90f, 360f * p, false, arc) }
            arc.strokeWidth = iw; arc.color = track; c.drawCircle(cx, cy, ir, arc)
            if (pace > 0.004f) { arc.color = dim(paceColor); r.set(cx - ir, cy - ir, cx + ir, cy + ir); c.drawArc(r, -90f, 360f * pace, false, arc) }
            // ortadaki yazı: boya göre üç düzen
            val sd = s / d
            val room = (ir - iw) * 2f * 0.9f
            val vs = (when { sd >= 120f -> 26f; sd >= 80f -> 19f; else -> 14.5f }) * d
            text.typeface = Ui.FIG_SEMIBOLD; text.textSize = vs; text.color = valueColor
            val w = text.measureText(value)
            if (w > room && w > 0f) text.textSize = vs * room / w
            val big = sd >= 120f; val mid = sd >= 80f
            val vy = cy + text.textSize * 0.35f + (if (big) 1f * d else if (mid) 5f * d else 0f)
            text.setShadowLayer(4f, 0f, 1f, Color.argb(120, 0, 0, 0))
            c.drawText(value, cx, vy, text)
            if (mid && label.isNotBlank()) {
                text.typeface = Ui.TEXT_REGULAR; text.textSize = 12f * d; text.color = Color.argb(209, 255, 255, 255)
                c.drawText(label, cx, vy - vs * 0.82f - (if (big) 3f * d else 1f * d), text)
            }
            if (big && sub.isNotBlank()) {
                text.typeface = Ui.FIG_MEDIUM; text.textSize = 13f * d; text.color = Color.argb(209, 255, 255, 255)
                c.drawText(sub, cx, vy + 18f * d, text)
            }
        }
    }

    // ------------------------------------------------------------ bildirim kartı

    private val icons = HashMap<String, Drawable?>()
    private val labels = HashMap<String, String>()

    /** Uygulamanın kendi simgesi (bulunamazsa null: zil kutusu çizilir). */
    fun appIcon(pkg: String): Drawable? = icons.getOrPut(pkg) {
        try { ctx.packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { null }
    }

    fun appLabel(pkg: String): String = labels.getOrPut(pkg) {
        try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { CoverNotices.nameFromPackage(pkg) }
        } catch (_: Throwable) { CoverNotices.nameFromPackage(pkg) }
    }

    /**
     * Kilit ekranı bildirimi: solda simge kutusu, sağda "uygulama · şimdi", başlık ve iki satır metin.
     * [image] verilirse (uygulamanın kendi simgesi) renkli kutu yerine o çizilir. [onTap] verilirse dokununca çağrılır.
     */
    fun notice(icon: Ico.Kind, tint: Int, app: String, title: String, body: String, image: Drawable? = null,
               bodyLines: Int = 2, onTap: ((View) -> Unit)? = null): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = if (onTap != null) Ui.pressable(ctx, Color.argb(40, 255, 255, 255), 20f, Color.argb(22, 255, 255, 255)) else glass(20f, 40)
        setPadding(dp(12), dp(10), dp(14), dp(10))
        val tile: View = if (image != null) ImageView(ctx).apply { setImageDrawable(image) } else FrameLayout(ctx).apply {
            background = GradientDrawable().apply { setColor(Ui.withAlpha(tint, 200)); cornerRadius = dpf(9f) }
            addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, Color.WHITE, 2.2f)) }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        addView(tile, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) })
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(Ui.Type.CAPTION, CoverTheme.SECOND).apply { text = app; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (title.isNotBlank()) addView(tv(Ui.Type.STRONG).apply { text = title; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (body.isNotBlank()) addView(tv(Ui.Type.LABEL, Color.argb(215, 255, 255, 255)).apply {
                text = body; maxLines = bodyLines; ellipsize = TextUtils.TruncateAt.END
            })
        }
        addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (onTap != null) {
            isClickable = true
            setOnClickListener { v -> onTap(v) }
        }
    }

    /**
     * v0.9.85 telefonun bildirimleri, uygulama başına tek satır ([CoverNotices.plan]): tek cam kutuda simge, ad, son
     * zaman ve (birden çoksa) sayı; altında "+N bildirim daha · M uygulama". Ödeme (banka) satırı en üstte, özetiyle.
     * Yolcu araçtayken yalnız "Bildirimler sessizde · N bekliyor". Satıra dokununca o uygulamanın bildirimleri kalkar.
     * [hidden] (Gizli perde): satırda yalnız uygulama adı ve "Yeni bildirim" yazar (17.12 kaydı: içerik görünmesin).
     */
    fun fillNotices(box: LinearLayout, plan: CoverNotices.Plan, now: Long, hidden: Boolean = false) {
        box.removeAllViews()
        box.visibility = if (plan.empty) View.GONE else View.VISIBLE
        if (plan.empty) return
        val rows = plan.priority + plan.rows
        if (hidden) {
            rows.forEachIndexed { i, n ->
                val v = notice(Ico.Kind.BELL, CoverTheme.accent, appLabel(n.pkg) + " · " + CoverNotices.ago(n.at, now), "",
                    if (n.count > 1) "${n.count} yeni bildirim" else "Yeni bildirim", image = appIcon(n.pkg), bodyLines = 1) { CoverNotices.removePkg(n.pkg) }
                v.contentDescription = "Bildirim: ${appLabel(n.pkg)} · kapatmak için dokun"
                box.addView(v, lp(top = if (i > 0) 8 else 0))
            }
        } else if (rows.isNotEmpty() || plan.moreCount > 0) {
            val group = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = glass(20f, 30)
                setPadding(dp(14), dp(2), dp(14), dp(2))
            }
            rows.forEachIndexed { i, n ->
                if (i > 0) group.addView(View(ctx).apply { setBackgroundColor(Color.argb(23, 255, 255, 255)) }, lp(h = dp(1)))
                group.addView(noticeRow(n, now), lp(h = dp(50)))
            }
            if (plan.moreCount > 0) {
                if (rows.isNotEmpty()) group.addView(View(ctx).apply { setBackgroundColor(Color.argb(23, 255, 255, 255)) }, lp(h = dp(1)))
                group.addView(tv(Ui.Type.LABEL, CoverTheme.SECOND).apply { text = plan.more; gravity = Gravity.CENTER_VERTICAL; maxLines = 1 }, lp(h = dp(40)))
            }
            box.addView(group, lp())
        }
        if (hidden && plan.moreCount > 0) box.addView(tv(Ui.Type.CAPTION, CoverTheme.SECOND).apply {
            text = "+${plan.moreCount} bildirim daha"; gravity = Gravity.CENTER
        }, lp(top = 6))
        if (plan.quietCount > 0) box.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(Color.argb(18, 255, 255, 255)); cornerRadius = dpf(18f) }
            setPadding(dp(14), 0, dp(14), 0)
            contentDescription = plan.quiet
            addView(ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.BELL_OFF, Color.argb(200, 255, 255, 255), 1.9f)) },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
            addView(tv(Ui.Type.LABEL, Color.argb(200, 255, 255, 255)).apply { text = if (hidden) "Sessizde" else "Bildirimler sessizde"; maxLines = 1 },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(tv(Ui.Type.FIGURE_S, Color.argb(210, 255, 255, 255)).apply { text = "${plan.quietCount} bekliyor"; textSize = 17f; maxLines = 1 })
        }, lp(h = dp(44), top = if (box.childCount > 0) 8 else 0))
    }

    /** Uygulama satırı: simge, ad (ödeme satırında özet: "Hesap · 265 TL geldi"), son zaman, sağda büyük rakamla sayı. */
    private fun noticeRow(n: CoverNotices.Group, now: Long): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        val img = if (n.priority) null else appIcon(n.pkg)
        val tile: View = if (img != null) ImageView(ctx).apply { setImageDrawable(img) } else FrameLayout(ctx).apply {
            background = GradientDrawable().apply { setColor(Ui.withAlpha(if (n.priority) Ui.SUCCESS else CoverTheme.accent, 60)); cornerRadius = dpf(8f) }
            addView(ImageView(ctx).apply { setImageDrawable(Ico(if (n.priority) Ico.Kind.CASH else Ico.Kind.BELL, Color.WHITE, 2.2f)) },
                FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        }
        addView(tile, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(10) })
        // Banka adı perdede yazmaz: ödeme satırı "Hesap" diye geçer, yanında yalnız yön ve tutar
        val name = if (n.priority) listOf("Hesap", n.text).filter { it.isNotBlank() }.joinToString(" · ") else appLabel(n.pkg)
        addView(tv(Ui.Type.STRONG).apply { text = name; maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(tv(Ui.Type.CAPTION, CoverTheme.SECOND).apply { text = CoverNotices.ago(n.at, now); maxLines = 1 },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        if (n.count > 1) addView(tv(Ui.Type.FIGURE_M).apply { text = n.count.toString(); textSize = 22f; gravity = Gravity.END; minWidth = dp(26); maxLines = 1 },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        background = Ui.pressable(ctx, Color.TRANSPARENT, 12f)
        isClickable = true
        contentDescription = "Bildirim: ${if (n.priority) "Hesap" else appLabel(n.pkg)}" + (if (n.count > 1) " · ${n.count}" else "") + " · kapatmak için dokun"
        setOnClickListener { CoverNotices.removePkg(n.pkg) }
    }
}
