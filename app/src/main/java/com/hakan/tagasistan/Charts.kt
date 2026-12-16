package com.hakan.tagasistan

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Ortak grafik parçaları. [Kit.SplitBar] ile aynı dil: ince, yuvarlak uçlu, renk yalnız haber verir
 * (yeşil iyi, kehribar dikkat, mercan kötü), üstünde süs yok. Renk, ölçü ve yazı [Ui]'dan gelir.
 *
 * Araçta bakılanlar (perde, baloncuk) iki saniyede okunmalı: tek işaret, tek renk, yazı yok ya da tek rakam.
 */
object Charts {

    /**
     * Eşik çubuğu: bir değerin "en az" ve "çok iyi" sınırlarına göre yeri. Üç bölge soluk tonda
     * (kötü / dikkat / iyi), değerin yerinde parlak bir işaret. Rakamı yanındaki yazı taşır.
     */
    class ScaleBar(ctx: Context) : View(ctx) {
        private var value = 0.0; private var low = 0.0; private var high = 1.0
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val track = Ui.dp(ctx, 8f)
        private val markW = Ui.dp(ctx, 6f)
        private val markH = Ui.dp(ctx, 20f)
        private val spacer = Ui.dp(ctx, 2f)

        /** [low]: bunun altı kötü; [high]: bunun üstü iyi. Ölçek 0'dan high'ın 1,5 katına kadar. */
        fun set(value: Double, low: Double, high: Double) {
            this.value = value; this.low = low; this.high = max(high, low + 0.01)
            invalidate()
        }

        override fun onMeasure(w: Int, h: Int) =
            setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, w), markH.toInt())

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val cy = height / 2f; val r = track / 2f
            val maxV = high * 1.5
            fun x(v: Double) = (v.coerceIn(0.0, maxV) / maxV * w).toFloat()
            val xl = x(low); val xh = x(high)
            fun seg(a: Float, b: Float, color: Int) {
                if (b - a < 1f) return
                paint.color = color; rect.set(a, cy - r, b, cy + r); c.drawRoundRect(rect, r, r, paint)
            }
            seg(0f, xl - spacer / 2, Ui.withAlpha(Ui.DANGER, 90))
            seg(xl + spacer / 2, xh - spacer / 2, Ui.withAlpha(Ui.WARNING, 90))
            seg(xh + spacer / 2, w, Ui.withAlpha(Ui.SUCCESS, 90))
            val mx = x(value).coerceIn(markW / 2, w - markW / 2)
            paint.color = Ui.BG
            rect.set(mx - markW / 2 - spacer, 0f, mx + markW / 2 + spacer, height.toFloat())
            c.drawRoundRect(rect, markW, markW, paint)
            paint.color = when { value >= high -> Ui.SUCCESS; value >= low -> Ui.WARNING; else -> Ui.DANGER }
            rect.set(mx - markW / 2, 0f, mx + markW / 2, height.toFloat())
            c.drawRoundRect(rect, markW / 2, markW / 2, paint)
        }
    }

    /**
     * Sütun grafiği: gün gün ya da saat saat. Artı değer yukarı, eksi aşağı (mercan). [highlight] sütunu
     * tam tonda, diğerleri soluk; altta kısa etiketler. Değer yazısı yoktur: rakamı yanındaki satır taşır.
     */
    class Bars(ctx: Context, heightDp: Float = 120f) : View(ctx) {
        /** Grafiğin boyu (dp). Perdede beklerken boş yer varsa uzar ([CoverPlan.spreadIdle]). */
        var heightDp: Float = heightDp
            set(v) { if (field != v) { field = v; requestLayout() } }
        private var values: List<Double> = emptyList()
        private var labels: List<String> = emptyList()
        private var highlight = -1
        private var tone = Ui.SUCCESS
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; textSize = Ui.dp(ctx, Ui.Type.CAPTION.sp - 1.5f)
            typeface = Ui.TEXT_REGULAR
        }
        private val rect = RectF()
        private val labelH = Ui.dp(ctx, 18f)
        private val gap = Ui.dp(ctx, 4f)

        fun set(values: List<Double>, labels: List<String>, highlight: Int = -1, tone: Int = Ui.SUCCESS) {
            this.values = values; this.labels = labels; this.highlight = highlight; this.tone = tone
            contentDescription = null
            invalidate()
        }

        override fun onMeasure(w: Int, h: Int) =
            setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, w), Ui.dp(context, heightDp).toInt())

        override fun onDraw(c: Canvas) {
            if (values.isEmpty()) return
            val n = values.size
            val w = width.toFloat()
            val plotH = height - (if (labels.isEmpty()) 0f else labelH)
            val pos = values.maxOf { max(it, 0.0) }
            val neg = values.maxOf { max(-it, 0.0) }
            val span = (pos + neg).takeIf { it > 0 } ?: 1.0
            val base = (plotH * (pos / span)).toFloat().let { if (neg == 0.0) plotH else it }
            val slot = w / n
            val bw = (slot - gap).coerceAtLeast(2f)
            val r = min(bw / 2f, Ui.dp(context, 4f))
            // Taban çizgisi
            paint.color = Ui.BORDER
            c.drawRect(0f, base - 0.5f, w, base + 0.5f, paint)
            values.forEachIndexed { i, v ->
                val x0 = i * slot + (slot - bw) / 2f
                val hh = (abs(v) / span * plotH).toFloat()
                if (hh >= 1f) {
                    val col = if (v < 0) Ui.DANGER else tone
                    paint.color = if (highlight < 0 || i == highlight) col else Ui.withAlpha(col, 110)
                    if (v >= 0) rect.set(x0, base - hh, x0 + bw, base) else rect.set(x0, base, x0 + bw, base + hh)
                    c.drawRoundRect(rect, r, r, paint)
                }
                labels.getOrNull(i)?.takeIf { it.isNotBlank() }?.let {
                    text.color = if (i == highlight) Ui.FG else Ui.FAINT
                    c.drawText(it, x0 + bw / 2f, height - Ui.dp(context, 4f), text)
                }
            }
        }
    }

    /** Halka: bir hedefe ilerleme (0..1, fazlası dolu). Ortası boş; ortaya ayrı yazı konur. */
    class Ring(ctx: Context, private val sizeDp: Float = 64f, strokeDp: Float = 6f) : View(ctx) {
        private var progress = 0f
        private var color = Ui.SUCCESS
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = Ui.dp(ctx, strokeDp)
        }
        private val rect = RectF()

        fun set(progress: Float, color: Int = Ui.SUCCESS) {
            this.progress = progress.coerceAtLeast(0f); this.color = color
            invalidate()
        }

        override fun onMeasure(w: Int, h: Int) {
            val s = Ui.dp(context, sizeDp).toInt(); setMeasuredDimension(s, s)
        }

        override fun onDraw(c: Canvas) = drawRing(c, width.toFloat(), height.toFloat(), paint, rect, progress, color)
    }

    /** Halkayı çizer (baloncuk da kullanır). */
    fun drawRing(c: Canvas, w: Float, h: Float, paint: Paint, rect: RectF, progress: Float, color: Int, track: Int = Ui.SURFACE3) {
        val half = paint.strokeWidth / 2f
        rect.set(half, half, w - half, h - half)
        paint.color = track
        c.drawArc(rect, 0f, 360f, false, paint)
        val sweep = 360f * progress.coerceIn(0f, 1f)
        if (sweep > 0.5f) {
            paint.color = color
            c.drawArc(rect, -90f, sweep, false, paint)
        }
    }

    /**
     * Gün × saat ısı haritası: her kare bir saatin saat başı neti. Koyu = az, parlak yeşil = çok; eksi mercan;
     * hiç çalışılmamış saat boş kare. Satırlar Pazartesi'den Pazar'a, sütunlar 0–23.
     */
    class Heatmap(ctx: Context) : View(ctx) {
        private var grid: Array<Array<Double?>> = Array(7) { arrayOfNulls<Double>(24) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = Ui.dp(ctx, Ui.Type.CAPTION.sp - 2f); typeface = Ui.TEXT_REGULAR; color = Ui.FAINT
        }
        private val rect = RectF()
        private val labelW = Ui.dp(ctx, 30f)
        private val axisH = Ui.dp(ctx, 16f)
        private val cell = Ui.dp(ctx, 2f)
        private val days = listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz")

        fun set(grid: Array<Array<Double?>>) { this.grid = grid; invalidate() }

        override fun onMeasure(w: Int, h: Int) {
            val width = getDefaultSize(suggestedMinimumWidth, w)
            val side = (width - labelW) / 24f
            setMeasuredDimension(width, (side * 7 + axisH).toInt())
        }

        override fun onDraw(c: Canvas) {
            val side = (width - labelW) / 24f
            val top = grid.flatMap { it.filterNotNull() }.maxOrNull()?.takeIf { it > 0 } ?: 1.0
            for (d in 0 until 7) {
                text.textAlign = Paint.Align.LEFT
                c.drawText(days[d], 0f, d * side + side * 0.72f, text)
                for (h in 0 until 24) {
                    val v = grid[d][h]
                    paint.color = when {
                        v == null -> Ui.SURFACE2
                        v < 0 -> Ui.withAlpha(Ui.DANGER, 170)
                        else -> Ui.withAlpha(Ui.SUCCESS, (40 + 215 * (v / top)).toInt().coerceIn(40, 255))
                    }
                    val x = labelW + h * side
                    rect.set(x + cell / 2, d * side + cell / 2, x + side - cell / 2, (d + 1) * side - cell / 2)
                    c.drawRoundRect(rect, cell, cell, paint)
                }
            }
            text.textAlign = Paint.Align.CENTER
            for (h in listOf(0, 6, 12, 18)) c.drawText("$h", labelW + h * side + side / 2, height - Ui.dp(context, 3f), text)
        }
    }
}
