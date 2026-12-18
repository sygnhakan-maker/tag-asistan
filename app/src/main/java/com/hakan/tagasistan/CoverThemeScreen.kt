package com.hakan.tagasistan

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.File

/**
 * v0.9.85 "Perde arka planı" seçim ekranı (Ayarlar → Perde ve baloncuk). Uygulama ekranıdır: zemin siyah, kendi
 * vurgusu yok; yalnız önizlemeler temanın rengini taşır.
 *
 * Üç sütunlu küçük önizleme ızgarası: her kutuda temanın zemini, mini saat, vurgu renginde halka, cam satır ve yeşil ana
 * düğme. Seçili kutu beyaz çerçeveli ve onay işaretli. Dokununca seçim hemen uygulanır (perde açıksa o an değişir).
 * Sürücünün kendi resmi on temanın yanında on birinci kutudur: seçilince zemin resim olur, vurgu son seçilen temadan
 * gelir; hazır tema seçilince resim kapanır ama silinmez.
 */
class CoverThemeScreen(
    private val act: Activity,
    private val onClose: () -> Unit,
    /** Seçim değişti: perde ve baloncuk yeniden boyansın. */
    private val onChanged: () -> Unit,
    /** Galeriden resim seçtir (sonuç gelince [refresh] çağrılır). */
    private val onPickPhoto: () -> Unit,
    /** Resmi sil. */
    private val onRemovePhoto: () -> Unit,
) {
    private fun dp(v: Float) = Kit.dp(act, v)
    private val body = Kit.vbox(act)
    val view: View

    init {
        val root = FrameLayout(act).apply { setBackgroundColor(Ui.BG); isClickable = true }
        val col = Kit.vbox(act).apply { setPadding(dp(16f), dp(14f), dp(16f), 0) }
        col.addView(Kit.hbox(act).apply {
            addView(ImageView(act).apply {
                setImageDrawable(Ico(Ico.Kind.BACK, Ui.FG, 2f))
                val p = dp(16f); setPadding(dp(20f), p, dp(20f), p)
                background = Ui.pressable(act, Color.TRANSPARENT, Ui.R_PILL)
                contentDescription = "Geri"
                setOnClickListener { onClose() }
            }, Kit.lp(dp(64f), dp(56f)))
            addView(Kit.text(act, "Perde arka planı", Ui.Type.HEADING).apply { textSize = 19f; maxLines = 1 },
                Kit.lp(0, Kit.WRAP, 1f).apply { marginStart = dp(2f) })
        }, Kit.lp(Kit.MATCH, dp(56f)).apply { marginStart = -dp(12f) })
        col.addView(ScrollView(act).apply { addView(body); isVerticalScrollBarEnabled = false; clipChildren = false }, Kit.lp(Kit.MATCH, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH))
        view = root
        refresh()
    }

    /** Seçili kutunun anahtarı (test için de). */
    val selected: String get() {
        val p = Prefs(act)
        return CoverTheme.selectedKey(p.coverTheme, p.coverPhoto, CoverTheme.photoFile(act) != null)
    }

    fun refresh() {
        body.removeAllViews()
        body.clipChildren = false
        body.addView(Kit.text(act, "Dokun, perde hemen o arka plana geçer. Normal ve gizli perdede aynı arka plan kullanılır.",
            Ui.Type.CAPTION, Ui.MUTED).apply { setLineSpacing(0f, 1.3f) })
        val sel = selected
        val photo = CoverTheme.photoFile(act)
        val cells = CoverTheme.ALL.map { it.key } + CoverTheme.PHOTO
        cells.chunked(3).forEachIndexed { r, rowKeys ->
            body.addView(Kit.hbox(act).apply {
                gravity = Gravity.TOP; clipChildren = false; clipToPadding = false
                for (i in 0 until 3) {
                    val key = rowKeys.getOrNull(i)
                    val cell: View = if (key == null) View(act) else tile(key, key == sel, photo)
                    addView(cell, LinearLayout.LayoutParams(0, Kit.WRAP, 1f).apply { if (i > 0) marginStart = dp(10f) })
                }
            }, Kit.lp().apply { topMargin = dp(12f) })
        }
        body.addView(Kit.text(act, "Vurgu rengi temayla gelir (halka, etkin adım, rozet, baloncuk halkası). Ana eylem yeşili, kehribar uyarı ve kırmızı her temada aynıdır." +
            (if (sel == CoverTheme.PHOTO) " Kendi resmin seçiliyken vurgu ${CoverTheme.of(Prefs(act).coverTheme).name} temasından gelir; gizli perde resmi göstermez." else ""),
            Ui.Type.CAPTION, Ui.MUTED).apply { setLineSpacing(0f, 1.4f); setPadding(dp(4f), dp(16f), dp(4f), 0) })
        if (photo != null) {
            body.addView(Kit.button(act, "Resmi değiştir", Kit.Btn.SECONDARY) { onPickPhoto() }.apply { minHeight = dp(56f) },
                Kit.lp(Kit.MATCH, dp(56f)).apply { topMargin = dp(16f) })
            body.addView(Kit.button(act, "Resmi kaldır", Kit.Btn.SECONDARY) { onRemovePhoto(); refresh() }.apply { minHeight = dp(56f) },
                Kit.lp(Kit.MATCH, dp(56f)).apply { topMargin = dp(12f) })
        }
        body.addView(Kit.gap(act, 24f))
    }

    private fun tile(key: String, on: Boolean, photo: File?): View {
        val isPhoto = key == CoverTheme.PHOTO
        val t = if (isPhoto) null else CoverTheme.of(key)
        val name = t?.name ?: "Kendi resmin"
        val kind = t?.kind ?: if (photo != null) "galeriden" else "resim seç"
        return Kit.vbox(act).apply {
            clipChildren = false; clipToPadding = false
            addView(FrameLayout(act).apply {
                clipChildren = false; clipToPadding = false
                addView(Preview(act, t, if (isPhoto) thumb(photo) else null, on), FrameLayout.LayoutParams(Kit.MATCH, dp(104f)))
                if (on) addView(ImageView(act).apply {
                    setImageDrawable(Ico(Ico.Kind.CHECK, Ui.ON_PRIMARY, 3.2f))
                    val p = dp(5f); setPadding(p, p, p, p)
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.FG) }
                    translationX = dp(5f).toFloat(); translationY = -dp(5f).toFloat()
                }, FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.TOP or Gravity.END))
            }, Kit.lp(Kit.MATCH, dp(104f)))
            addView(Kit.text(act, name, Ui.Type.LABEL).apply { textSize = 14f; maxLines = 1 }, Kit.lp().apply { topMargin = dp(6f) })
            addView(Kit.text(act, kind, Ui.Type.NAV, Ui.MUTED).apply { maxLines = 1 }, Kit.lp().apply { topMargin = dp(1f) })
            isClickable = true; isFocusable = true
            contentDescription = "Perde arka planı: $name, $kind" + if (on) ", seçili" else ""
            setOnClickListener {
                if (isPhoto && photo == null) { onPickPhoto(); return@setOnClickListener }
                if (on) return@setOnClickListener
                it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                CoverTheme.choose(act, key)
                onChanged()
                refresh()
            }
        }
    }

    private var thumbKey = ""
    private var thumbBmp: Bitmap? = null

    /** Sürücünün resminin küçük hâli; dosya değişmedikçe bir kez çözülür. */
    private fun thumb(f: File?): Bitmap? {
        if (f == null) { thumbKey = ""; thumbBmp = null; return null }
        val key = f.path + "|" + f.lastModified() + "|" + f.length()
        if (key == thumbKey) return thumbBmp
        thumbKey = key
        thumbBmp = try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var s = 1
            while (maxOf(o.outWidth, o.outHeight) / s > 480) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        } catch (_: Throwable) { null }
        return thumbBmp
    }

    /** Küçük perde önizlemesi (gerçek veri yok): zemin + mini saat + halka + cam satır + yeşil ana düğme. */
    private class Preview(ctx: android.content.Context, private val theme: CoverTheme.Theme?, private val photo: Bitmap?, private val on: Boolean) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val bg = theme?.let { CoverTheme.Backdrop(d, it, 16f) }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val acc = theme?.acc ?: CoverTheme.accent

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val rad = 16f * d
            r.set(0f, 0f, w, h)
            p.style = Paint.Style.FILL; p.shader = null
            if (bg != null) { bg.setBounds(0, 0, width, height); bg.draw(c) }
            else if (photo != null) {
                val s = maxOf(w / photo.width, h / photo.height)
                p.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate((w - photo.width * s) / 2, (h - photo.height * s) / 2) })
                }
                c.drawRoundRect(r, rad, rad, p)
                p.shader = null; p.color = Color.argb(165, 8, 9, 14); c.drawRoundRect(r, rad, rad, p)
            } else { p.color = Ui.SURFACE; c.drawRoundRect(r, rad, rad, p) }

            if (theme == null && photo == null) {
                // Resim yok: artı işareti
                val s = (26 * d).toInt()
                Ico(Ico.Kind.PLUS, Ui.MUTED, 2.2f).apply { setBounds(((w - s) / 2).toInt(), ((h - s) / 2).toInt(), ((w + s) / 2).toInt(), ((h + s) / 2).toInt()) }.draw(c)
            } else {
                // Mini saat
                p.color = Ui.FG; p.typeface = Ui.FIG_LIGHT; p.textSize = 19f * d; p.textAlign = Paint.Align.LEFT
                c.drawText("14:32", 9f * d, 7f * d - p.fontMetrics.ascent * 0.82f, p)
                // Halka: %41 dolu, vurgu renginde
                p.style = Paint.Style.STROKE; p.strokeWidth = 4f * d; p.strokeCap = Paint.Cap.ROUND
                val cx = w - 8f * d - 12f * d; val cy = 7f * d + 12f * d; val rr = 9.5f * d
                r.set(cx - rr, cy - rr, cx + rr, cy + rr)
                p.color = Color.argb(51, 255, 255, 255); c.drawArc(r, 0f, 360f, false, p)
                p.color = acc; c.drawArc(r, -90f, 360f * 0.41f, false, p)
                // Cam satır: vurgu noktası + yazı çizgisi
                p.style = Paint.Style.FILL
                r.set(8f * d, 40f * d, w - 8f * d, 66f * d)
                p.color = Color.argb(36, 255, 255, 255); c.drawRoundRect(r, 8f * d, 8f * d, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = Color.argb(23, 255, 255, 255); c.drawRoundRect(r, 8f * d, 8f * d, p)
                p.style = Paint.Style.FILL
                p.color = acc; c.drawCircle(8f * d + 12f * d, 40f * d + 12f * d, 5f * d, p)
                r.set(8f * d + 23f * d, 50f * d, w - 8f * d - 22f * d, 54f * d)
                p.color = Color.argb(140, 255, 255, 255); c.drawRoundRect(r, 2f * d, 2f * d, p)
                // Ana düğme: her temada aynı yeşil
                r.set(8f * d, h - 26f * d, w - 8f * d, h - 8f * d)
                p.color = Ui.SUCCESS; c.drawRoundRect(r, 7f * d, 7f * d, p)
            }
            // Çerçeve: seçiliyse beyaz 2dp
            p.style = Paint.Style.STROKE
            val sw = (if (on) 2f else 1f) * d
            p.strokeWidth = sw; p.color = if (on) Ui.FG else Color.argb(36, 255, 255, 255)
            r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2)
            c.drawRoundRect(r, rad - sw / 2, rad - sw / 2, p)
        }
    }
}
