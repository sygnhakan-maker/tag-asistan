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

    /** Kilit ekranı zemini: mor → petrol → gece. */
    fun backdrop(): Drawable = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(0x3A, 0x35, 0x50), Color.rgb(0x1F, 0x3A, 0x44), Color.rgb(0x15, 0x16, 0x1D)))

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

    /** Yuvarlak düğme (64 dp) ve altında kısa adı. */
    fun roundBtn(icon: Ico.Kind, label: String, tint: Int, ring: Int, desc: String = label, fill: Int = Color.argb(40, 255, 255, 255),
                 onTap: (View) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        val circle = FrameLayout(ctx).apply {
            background = Ui.pressable(ctx, fill, Ui.R_FULL, ring, strokeDp = 1.5f)
            addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, tint, 2.2f)) },
                FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            isClickable = true
            contentDescription = desc
            setOnClickListener { v -> onTap(v) }
        }
        addView(circle, LinearLayout.LayoutParams(dp(Ui.TOUCH.toInt()), dp(Ui.TOUCH.toInt())))
        addView(tv(Ui.Type.CAPTION, Color.argb(220, 255, 255, 255)).apply { text = label; gravity = Gravity.CENTER; maxLines = 1 },
            lp(LinearLayout.LayoutParams.WRAP_CONTENT, top = 4))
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
        var p = 0f; var color = Ui.ACCENT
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
            addView(tv(Ui.Type.CAPTION, Color.argb(170, 255, 255, 255)).apply { text = app; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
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
     * Telefonun gelen bildirimleri [box] içine dizilir (en yenisi üstte, en çok [max]; kalanı "+N bildirim daha").
     * Karta dokununca o bildirim perdeden kalkar.
     */
    fun fillNotices(box: LinearLayout, all: List<CoverNotices.Notice>, max: Int, now: Long, compact: Boolean = false,
                    bodyless: Boolean = false) {
        box.removeAllViews()
        all.take(max).forEachIndexed { i, n ->
            // 17.12 kaydı (21:31:16): Gizli görünümde yolcu yanındayken bildirim metni (banka, kişi adı) görünüyordu;
            // [bodyless] iken yalnız uygulama adı ve zaman ("Yeni bildirim") gösterilir
            if (bodyless) {
                val v = notice(Ico.Kind.BELL, Ui.ACCENT, appLabel(n.pkg) + " · " + CoverNotices.ago(n.at, now), "", "Yeni bildirim",
                    image = appIcon(n.pkg), bodyLines = 1) { CoverNotices.remove(n.id) }
                v.contentDescription = "Bildirim: ${appLabel(n.pkg)} · kapatmak için dokun"
                box.addView(v, lp(top = if (i > 0) 8 else 0))
                return@forEachIndexed
            }
            // Kompakt (iş sürerken): başlık üst satıra çıkar, metin tek satır
            val app = appLabel(n.pkg) + " · " + CoverNotices.ago(n.at, now)
            val v = if (compact) notice(Ico.Kind.BELL, Ui.ACCENT, listOf(n.title, app).filter { it.isNotBlank() }.joinToString(" · "), "",
                    n.text.ifBlank { n.title }, image = appIcon(n.pkg), bodyLines = 1) { CoverNotices.remove(n.id) }
                else notice(Ico.Kind.BELL, Ui.ACCENT, app, n.title, n.text, image = appIcon(n.pkg)) { CoverNotices.remove(n.id) }
            v.contentDescription = "Bildirim: ${appLabel(n.pkg)} · kapatmak için dokun"
            box.addView(v, lp(top = if (i > 0) 8 else 0))
        }
        if (all.size > max) box.addView(tv(Ui.Type.CAPTION, Color.argb(190, 255, 255, 255)).apply {
            text = "+${all.size - max} bildirim daha"; gravity = Gravity.CENTER
        }, lp(top = 6))
        box.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
    }
}
