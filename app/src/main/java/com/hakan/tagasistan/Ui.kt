package com.hakan.tagasistan

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable

/** Kurumsal tema: renkler, yazı tipleri ve ortak çizimler (uygulama ve perde aynı dili konuşur). */
object Ui {
    // Zemin ve yüzeyler (gece mavisi; kutular kenarlıksız ve tam yuvarlak, ana ekran widget'ları gibi)
    val BG = Color.rgb(10, 12, 24)
    val SURFACE = Color.rgb(23, 28, 51)
    val SURFACE2 = Color.rgb(34, 41, 72)
    val BORDER = Color.rgb(48, 57, 92)

    // Ortak köşe yarıçapları (dp)
    const val R_CARD = 28f     // bilgi kutuları
    const val R_PILL = 26f     // düğmeler ve seçim kutuları (hap biçimi)
    const val R_FIELD = 20f    // yazı alanları
    val FG = Color.rgb(232, 236, 242)
    val MUTED = Color.rgb(138, 149, 167)
    val FAINT = Color.rgb(92, 104, 122)

    // Vurgu ve durum renkleri (doygunluğu düşük, resmi)
    val ACCENT = Color.rgb(47, 111, 235)
    val SUCCESS = Color.rgb(31, 157, 98)
    val DANGER = Color.rgb(214, 64, 69)
    val WARNING = Color.rgb(214, 160, 42)

    val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val REGULAR: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val LIGHT: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val CONDENSED: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)

    fun withAlpha(c: Int, a: Int) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))

    fun dp(ctx: Context, v: Float) = (v * ctx.resources.displayMetrics.density)

    fun shape(ctx: Context, fill: Int, radiusDp: Float, stroke: Int = 0, strokeDp: Float = 1f) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(ctx, radiusDp)
        if (stroke != 0) setStroke(dp(ctx, strokeDp).toInt().coerceAtLeast(1), stroke)
    }

    /** Dokununca hafif parlayan arka plan. */
    fun pressable(ctx: Context, fill: Int, radiusDp: Float, stroke: Int = 0): Drawable =
        RippleDrawable(ColorStateList.valueOf(withAlpha(Color.WHITE, 40)), shape(ctx, fill, radiusDp, stroke),
            shape(ctx, Color.WHITE, radiusDp))

    fun icon(ctx: Context, kind: Ico.Kind, color: Int, sizeDp: Float, stroke: Float = 1.9f) =
        Ico(kind, color, stroke).apply { val s = dp(ctx, sizeDp).toInt(); setBounds(0, 0, s, s) }

    fun weatherKind(key: String): Ico.Kind = when (key) {
        "sun" -> Ico.Kind.SUN
        "moon" -> Ico.Kind.MOON
        "partly" -> Ico.Kind.PARTLY
        "rain" -> Ico.Kind.RAIN
        "snow" -> Ico.Kind.SNOW
        "fog" -> Ico.Kind.FOG
        "storm" -> Ico.Kind.STORM
        else -> Ico.Kind.CLOUD
    }
}
