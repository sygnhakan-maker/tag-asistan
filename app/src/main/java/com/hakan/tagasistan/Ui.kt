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
    // Zemin ve yüzeyler: nötr grafit tonları (mavi/mor ton yok, göze batmaz)
    val BG = Color.rgb(14, 16, 20)
    val SURFACE = Color.rgb(24, 27, 33)
    val SURFACE2 = Color.rgb(34, 38, 46)
    val BORDER = Color.rgb(44, 49, 58)

    // Ortak köşe yarıçapları (dp)
    const val R_CARD = 20f     // bilgi kutuları
    const val R_PILL = 14f     // düğmeler ve seçim kutuları
    const val R_FIELD = 12f    // yazı alanları
    val FG = Color.rgb(230, 232, 236)
    val MUTED = Color.rgb(150, 157, 168)
    val FAINT = Color.rgb(104, 111, 122)

    // Ana düğme: açık nötr zemin + koyu yazı (renkli değil, sadece kontrastla öne çıkar)
    val PRIMARY = Color.rgb(226, 229, 234)
    val ON_PRIMARY = Color.rgb(20, 22, 27)

    // Vurgu: soluk çelik mavisi; yalnız seçili sekme, anahtar ve ince işaretlerde
    val ACCENT = Color.rgb(132, 160, 196)

    // Durum renkleri: düşük doygunluk. Düğme zemini olarak DEĞİL, yalnız küçük simge,
    // nokta ya da kısa yazıda kullanılır.
    val SUCCESS = Color.rgb(116, 186, 148)
    val DANGER = Color.rgb(214, 128, 128)
    val WARNING = Color.rgb(208, 178, 112)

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
    fun pressable(ctx: Context, fill: Int, radiusDp: Float, stroke: Int = 0, ripple: Int = withAlpha(Color.WHITE, 26)): Drawable =
        RippleDrawable(ColorStateList.valueOf(ripple), shape(ctx, fill, radiusDp, stroke),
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
