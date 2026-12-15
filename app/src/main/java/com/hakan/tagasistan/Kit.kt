package com.hakan.tagasistan

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Ortak parçalar: sayfalar, perde ve pencereler görünen her şeyi buradan kurar.
 * Renk, ölçü ve yazı rolü [Ui]'den gelir; burada yalnız parçanın biçimi vardır.
 */
object Kit {
    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(ctx: Context, v: Float): Int = Ui.dp(ctx, v).roundToInt()

    fun lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    fun vbox(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    fun hbox(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    }

    /** Dikey boşluk. */
    fun gap(ctx: Context, dpv: Float) = View(ctx).apply { layoutParams = lp(MATCH, dp(ctx, dpv)) }

    fun text(ctx: Context, s: CharSequence, type: Ui.Type = Ui.Type.BODY, color: Int = Ui.FG) =
        TextView(ctx).apply { text = s; Ui.style(this, type, color) }

    // ── Kart ───────────────────────────────────────────────────────────────────────────────────

    /** Bilgi kartı. [title] verilirse kart onunla açılır; [trailing] başlığın sağında durur (süre, etiket). */
    fun card(ctx: Context, title: String? = null, trailing: View? = null) = vbox(ctx).apply {
        val p = dp(ctx, Ui.PAD)
        setPadding(p, p, p, p)
        background = Ui.card(ctx)
        layoutParams = lp().apply { topMargin = dp(ctx, Ui.GAP) }
        if (title != null) addView(cardTitle(ctx, title, trailing))
    }

    /** Kart başlığı: küçük, sakin; rakam öne çıksın diye soluk. */
    fun cardTitle(ctx: Context, title: String, trailing: View? = null) = hbox(ctx).apply {
        addView(text(ctx, title, Ui.Type.LABEL, Ui.MUTED), lp(0, WRAP, 1f))
        if (trailing != null) addView(trailing, lp(WRAP, WRAP))
        setPadding(0, 0, 0, dp(ctx, 8f))
    }

    /** Liste kabı: satırlar ve aralarındaki çizgiler için iç boşluksuz kart. */
    fun group(ctx: Context) = vbox(ctx).apply {
        background = Ui.card(ctx)
        clipToOutline = true
        layoutParams = lp().apply { topMargin = dp(ctx, Ui.GAP) }
    }

    /** İnce ayırıcı. [insetDp]: soldan boşluk (simgeli satırlarda yazı hizasından başlasın diye). */
    fun divider(ctx: Context, insetDp: Float = 0f, endInsetDp: Float = 0f) = View(ctx).apply {
        setBackgroundColor(Ui.BORDER)
        layoutParams = lp(MATCH, max(1, dp(ctx, 1f))).apply {
            marginStart = dp(ctx, insetDp); marginEnd = dp(ctx, endInsetDp)
        }
    }

    /** Sayfa içi bölüm başlığı (kartların dışında). */
    fun section(ctx: Context, s: String) = text(ctx, s, Ui.Type.LABEL, Ui.MUTED).apply {
        setPadding(dp(ctx, 4f), dp(ctx, 24f), dp(ctx, 4f), dp(ctx, 0f))
    }

    // ── Rakam parçaları ────────────────────────────────────────────────────────────────────────

    /** Etiket üstte, rakam altta duran kutucuk. */
    class Stat(ctx: Context, label: String, type: Ui.Type = Ui.Type.FIGURE_M) : LinearLayout(ctx) {
        val label: TextView = text(ctx, label, Ui.Type.CAPTION, Ui.MUTED)
        val value: TextView = text(ctx, "—", type, Ui.FG)

        init {
            orientation = VERTICAL
            addView(this.label)
            addView(value, lp().apply { topMargin = dp(ctx, 4f) })
        }

        fun set(v: CharSequence, color: Int = Ui.FG) { value.text = v; value.setTextColor(color) }
    }

    /** Hesap satırı: solda ad, sağda alt alta hizalı rakam. [dot] verilirse adın önünde renk noktası durur. */
    class Line(ctx: Context, label: String, dot: Int = 0, strong: Boolean = false) : LinearLayout(ctx) {
        val label: TextView = text(ctx, label, if (strong) Ui.Type.STRONG else Ui.Type.BODY, if (strong) Ui.FG else Ui.MUTED)
        val value: TextView = text(ctx, "—", Ui.Type.FIGURE_S, Ui.FG).apply {
            fontFeatureSettings = Ui.TABULAR; gravity = Gravity.END
        }

        init {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 36f)
            if (dot != 0) addView(View(ctx).apply { background = Ui.shape(ctx, dot, Ui.R_FULL) },
                lp(dp(ctx, 8f), dp(ctx, 8f)).apply { marginEnd = dp(ctx, 10f) })
            addView(this.label, lp(0, WRAP, 1f))
            addView(value, lp(WRAP, WRAP).apply { marginStart = dp(ctx, 12f) })
        }

        fun set(v: CharSequence, color: Int = Ui.FG) { value.text = v; value.setTextColor(color) }
    }

    /**
     * İnce bölmeli çubuk: bir bütünün parçaları. Üstünde yazı olmaz; rakamları yanındaki satırlar taşır.
     * Sıfır olan parça çizilmez; parçalar arasında zemin renginde ince boşluk kalır.
     */
    class SplitBar(ctx: Context) : View(ctx) {
        private var parts: List<Pair<Float, Int>> = emptyList()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val thickness = Ui.dp(ctx, 8f)
        private val spacer = Ui.dp(ctx, 2f)

        fun set(vararg p: Pair<Float, Int>) {
            parts = p.filter { it.first > 0f }
            contentDescription = null
            invalidate()
        }

        override fun onMeasure(w: Int, h: Int) {
            setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, w), thickness.roundToInt())
        }

        override fun onDraw(c: Canvas) {
            val wAll = width.toFloat(); val hAll = height.toFloat(); val r = hAll / 2f
            if (parts.isEmpty()) {
                paint.color = Ui.SURFACE3; rect.set(0f, 0f, wAll, hAll); c.drawRoundRect(rect, r, r, paint); return
            }
            val total = parts.sumOf { it.first.toDouble() }.toFloat()
            val free = wAll - spacer * (parts.size - 1)
            var x = 0f
            parts.forEachIndexed { i, (v, color) ->
                val w = if (i == parts.lastIndex) wAll - x else max(hAll, free * v / total)
                paint.color = color
                rect.set(x, 0f, (x + w).coerceAtMost(wAll), hAll)
                c.drawRoundRect(rect, r, r, paint)
                x += w + spacer
            }
        }
    }

    // ── Düğme ──────────────────────────────────────────────────────────────────────────────────

    enum class Btn { PRIMARY, SECONDARY, INFO, DANGER, GHOST }

    /**
     * Tam genişlikte düğme. PRIMARY sayfanın tek ana işi içindir; ötekiler SECONDARY.
     * INFO bir haber taşır (güncelleme), DANGER geri alınmaz işi (silme, sıfırlama) gösterir.
     */
    fun button(ctx: Context, s: String, style: Btn = Btn.SECONDARY, onClick: () -> Unit) = Button(ctx).apply {
        text = s; isAllCaps = false; stateListAnimator = null
        minHeight = dp(ctx, Ui.CONTROL); minimumHeight = dp(ctx, Ui.CONTROL)
        minWidth = 0; minimumWidth = 0
        setPadding(dp(ctx, 20f), 0, dp(ctx, 20f), 0)
        style(this, style)
        layoutParams = lp().apply { topMargin = dp(ctx, Ui.GAP) }
        setOnClickListener { onClick() }
    }

    fun style(b: Button, style: Btn) {
        val ctx = b.context
        val (fill, ink) = when (style) {
            Btn.PRIMARY -> Ui.PRIMARY to Ui.ON_PRIMARY
            Btn.SECONDARY -> Ui.SURFACE2 to Ui.FG
            Btn.INFO -> Ui.wash(Ui.ACCENT) to Ui.ACCENT
            Btn.DANGER -> Ui.wash(Ui.DANGER) to Ui.DANGER
            Btn.GHOST -> Color.TRANSPARENT to Ui.FG
        }
        Ui.style(b, Ui.Type.BUTTON, ink)
        b.background = Ui.pressable(ctx, fill, Ui.R_PILL,
            ripple = if (style == Btn.PRIMARY) Ui.withAlpha(Color.BLACK, 40) else Ui.withAlpha(Color.WHITE, 26))
    }

    // ── Bölmeli seçici ─────────────────────────────────────────────────────────────────────────

    /** Birkaç seçenekten biri: seçili parça inci beyazı dolar. */
    class Segmented(ctx: Context, options: List<String>, selected: Int, private val onSelect: (Int) -> Unit) : LinearLayout(ctx) {
        private val cells = ArrayList<TextView>()
        var selected: Int = selected; private set

        init {
            orientation = HORIZONTAL
            background = Ui.shape(ctx, Ui.SURFACE2, Ui.R_FIELD)
            val p = dp(ctx, 4f); setPadding(p, p, p, p)
            options.forEachIndexed { i, s ->
                val cell = text(ctx, s, Ui.Type.BUTTON, Ui.MUTED).apply {
                    gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    minimumHeight = dp(ctx, 42f)
                    isClickable = true; isFocusable = true
                    setOnClickListener { select(i, true) }
                }
                cells.add(cell); addView(cell, lp(0, WRAP, 1f))
            }
            paint()
        }

        fun select(i: Int, notify: Boolean = false) {
            if (i == selected && notify) return
            selected = i; paint()
            if (notify) onSelect(i)
        }

        private fun paint() = cells.forEachIndexed { i, c ->
            val on = i == selected
            c.background = if (on) Ui.shape(context, Ui.PRIMARY, Ui.R_TILE) else Ui.pressable(context, Color.TRANSPARENT, Ui.R_TILE)
            c.setTextColor(if (on) Ui.ON_PRIMARY else Ui.MUTED)
            c.isSelected = on
        }
    }

    // ── Alan ve anahtar ────────────────────────────────────────────────────────────────────────

    /** Yazı alanı görünüşü: odaklanınca kenarı aydınlanır. */
    fun field(e: EditText) {
        val ctx = e.context
        Ui.style(e, Ui.Type.BODY, Ui.FG)
        e.textSize = 16f
        e.setHintTextColor(Ui.FAINT)
        e.minimumHeight = dp(ctx, Ui.CONTROL)
        e.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), Ui.shape(ctx, Ui.SURFACE2, Ui.R_FIELD, Ui.FG, 1.5f))
            addState(intArrayOf(), Ui.shape(ctx, Ui.SURFACE2, Ui.R_FIELD))
        }
        e.setPadding(dp(ctx, 16f), dp(ctx, 12f), dp(ctx, 16f), dp(ctx, 12f))
    }

    /** Anahtar görünüşü: açıkken yol inci beyazı, topuz siyah; kapalıyken sönük. */
    fun switch(sw: Switch) {
        val ctx = sw.context
        val on = intArrayOf(android.R.attr.state_checked)
        fun track(c: Int): Drawable = GradientDrawable().apply {
            setColor(c); cornerRadius = Ui.dp(ctx, Ui.R_FULL); setSize(dp(ctx, 52f), dp(ctx, 30f))
        }
        fun knob(c: Int): Drawable = InsetDrawable(GradientDrawable().apply {
            shape = GradientDrawable.OVAL; setColor(c); setSize(dp(ctx, 22f), dp(ctx, 22f))
        }, dp(ctx, 4f))
        sw.trackDrawable = StateListDrawable().apply { addState(on, track(Ui.PRIMARY)); addState(intArrayOf(), track(Ui.SURFACE3)) }
        sw.thumbDrawable = StateListDrawable().apply { addState(on, knob(Ui.ON_PRIMARY)); addState(intArrayOf(), knob(Ui.MUTED)) }
        sw.trackTintList = null; sw.thumbTintList = null
        sw.background = null
        Ui.style(sw, Ui.Type.STRONG, Ui.FG)
        sw.minimumHeight = dp(ctx, 56f)
        sw.setPadding(0, dp(ctx, 10f), 0, dp(ctx, 10f))
        sw.switchPadding = dp(ctx, 16f)
    }

    // ── Satır, etiket, simge ───────────────────────────────────────────────────────────────────

    /** Köşeleri yumuşak kutu içinde simge. */
    fun iconTile(ctx: Context, kind: Ico.Kind, tone: Int = Ui.FG, sizeDp: Float = 40f) = ImageView(ctx).apply {
        setImageDrawable(Ico(kind, tone, 1.9f))
        val pad = dp(ctx, sizeDp * 0.24f); setPadding(pad, pad, pad, pad)
        background = Ui.shape(ctx, if (tone == Ui.FG || tone == Ui.MUTED) Ui.SURFACE2 else Ui.wash(tone), Ui.R_TILE)
        layoutParams = lp(dp(ctx, sizeDp), dp(ctx, sizeDp))
    }

    /**
     * Liste satırı: simge, başlık, açıklama; sağda değer ve ok. Dokunulabiliyorsa parlayarak tepki verir.
     * [value] kısa bir durum yazısıdır (ör. "Açık", "3 kayıt").
     */
    fun row(
        ctx: Context, icon: Ico.Kind?, title: CharSequence, summary: CharSequence? = null,
        value: CharSequence? = null, chevron: Boolean = true, tone: Int = Ui.FG, onClick: (() -> Unit)? = null,
    ) = hbox(ctx).apply {
        minimumHeight = dp(ctx, Ui.ROW)
        setPadding(dp(ctx, 16f), dp(ctx, 12f), dp(ctx, 14f), dp(ctx, 12f))
        if (icon != null) addView(iconTile(ctx, icon, tone).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(ctx, 14f)
        })
        addView(vbox(ctx).apply {
            addView(text(ctx, title, Ui.Type.STRONG, if (tone == Ui.DANGER) Ui.DANGER else Ui.FG))
            if (!summary.isNullOrEmpty()) addView(text(ctx, summary, Ui.Type.CAPTION, Ui.MUTED).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            }, lp().apply { topMargin = dp(ctx, 2f) })
        }, lp(0, WRAP, 1f))
        if (!value.isNullOrEmpty()) addView(text(ctx, value, Ui.Type.LABEL, Ui.MUTED).apply {
            maxLines = 1; gravity = Gravity.END
        }, lp(WRAP, WRAP).apply { marginStart = dp(ctx, 12f) })
        if (chevron && onClick != null) addView(ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.CHEVRON, Ui.FAINT, 2f)) },
            lp(dp(ctx, 18f), dp(ctx, 18f)).apply { marginStart = dp(ctx, 6f) })
        if (onClick != null) {
            background = Ui.pressable(ctx, Color.TRANSPARENT, 0f)
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    /** Hap biçimli küçük etiket. Renkli tonda yazı tonun kendisi, zemin soluk halidir; yanında nokta olabilir. */
    fun chip(ctx: Context, s: CharSequence, tone: Int = Ui.MUTED, dot: Boolean = false) = hbox(ctx).apply {
        val neutral = tone == Ui.MUTED || tone == Ui.FG
        background = Ui.shape(ctx, if (neutral) Ui.SURFACE2 else Ui.wash(tone), Ui.R_FULL)
        setPadding(dp(ctx, 10f), dp(ctx, 5f), dp(ctx, 12f), dp(ctx, 5f))
        if (dot) addView(View(ctx).apply { background = Ui.shape(ctx, tone, Ui.R_FULL) },
            lp(dp(ctx, 7f), dp(ctx, 7f)).apply { marginEnd = dp(ctx, 7f) })
        else setPadding(dp(ctx, 12f), dp(ctx, 5f), dp(ctx, 12f), dp(ctx, 5f))
        addView(text(ctx, s, Ui.Type.LABEL, tone).apply { maxLines = 1; tag = "chip" })
    }

    /** [chip] ile kurulan etiketin yazısını ve tonunu değiştirir. */
    fun setChip(chip: LinearLayout, s: CharSequence, tone: Int = Ui.MUTED) {
        val ctx = chip.context
        val neutral = tone == Ui.MUTED || tone == Ui.FG
        chip.background = Ui.shape(ctx, if (neutral) Ui.SURFACE2 else Ui.wash(tone), Ui.R_FULL)
        for (i in 0 until chip.childCount) {
            val c = chip.getChildAt(i)
            if (c is TextView) { c.text = s; c.setTextColor(tone) } else c.background = Ui.shape(ctx, tone, Ui.R_FULL)
        }
    }

    /** Uyarı ya da bilgi kutusu: tonun soluk zemini üstünde, tonun kendi rengiyle kısa bir açıklama. */
    fun notice(ctx: Context, s: CharSequence, tone: Int = Ui.WARNING) = text(ctx, s, Ui.Type.CAPTION, tone).apply {
        background = Ui.shape(ctx, Ui.wash(tone), Ui.R_FIELD)
        setPadding(dp(ctx, 14f), dp(ctx, 10f), dp(ctx, 14f), dp(ctx, 10f))
        layoutParams = lp().apply { topMargin = dp(ctx, Ui.GAP) }
    }

    /** Boş durum: ne olmadığını ve ne yapılacağını söyleyen sakin bir satır. */
    fun empty(ctx: Context, s: CharSequence) = text(ctx, s, Ui.Type.BODY, Ui.MUTED).apply {
        setPadding(0, dp(ctx, 6f), 0, dp(ctx, 2f))
    }
}
