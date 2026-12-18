package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Normal perde ("Karışım"). v0.9.67: Gizlilik görünümünün tasarımıyla çizilir (kilit ekranı gibi: geçişli koyu zemin,
 * ortada büyük saat, cam kutular yan yana, bildirim kartları, altta tam genişlik asıl eylem ve yuvarlak kısayollar);
 * ama kılık değiştirmez, her şey kendi adıyla yazılır.
 *  - üstte Acil (sol) · tarih, saat, durum hapı · Geri (sağ);
 *  - bildirimler: yolcunun son mesajı ve telefona gelen bildirimler (perde açıkken de görünsün);
 *  - beklerken: Bugün net + Günlük hedef, Saatlik net + Çevrim içi kutuları;
 *  - teklifte: teklif kartı (net, ₺/km, eşik çubuğu, yolcuya / yolculuk / ücret, güzergâh);
 *  - iş sürerken: iş kartı (aşama çizgisi Kabul · Yolcuya · Araçta · Ödeme, kalan süre, yol çubuğu, iki bacağın km'si,
 *    tutar / net / ₺/km, adresler, ödeme);
 *  - en altta asıl eylem (72 dp) ve yuvarlak kısayollar.
 * Durum ve eylemler perdenin kendisinden ([Cover.State], [run]); burası yalnız çizer. İptal sebebi seçimi ve kod klasik
 * (ayrıntılı) perdede açılır; "Diğer" o durum için ayrıntılı perdeyi gösterir (seyrek eylemler orada).
 */
class CoverMix(
    private val ctx: Context,
    private val run: (View, Cover.Btn) -> Unit,
    private val onBack: (View) -> Unit,
    private val onAcil: (View) -> Unit,
    /** "Gizle": Gizli moda geçer (ayar kalıcı değişir). */
    private val onPrivacy: () -> Unit = {},
) {
    private val g = CoverGlass(ctx)
    private fun dp(v: Int) = g.dp(v)
    private fun dpf(v: Float) = g.dpf(v)
    private fun tv(type: Ui.Type, color: Int = Ui.FG) = g.tv(type, color)
    private fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Int = 0) = g.lp(w, h, top)
    private val tr = Locale("tr", "TR")
    private val W = LinearLayout.LayoutParams.WRAP_CONTENT
    private val SOFT = Color.argb(215, 255, 255, 255)
    private val DIMW = Color.argb(170, 255, 255, 255)
    private val SOFT_RED = Color.rgb(0xE8, 0xA3, 0xA3)

    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
    private fun money(v: Double) = Earnings.money(v)
    private fun fmtKm(km: Double) = String.format(tr, "%.1f", km)

    // ------------------------------------------------------------ üst: yuvarlak Acil / Geri, tarih, saat, durum hapı

    // v0.9.85: Acil ve Geri 42 dp, etiketsiz (dokunma alanı 56 dp); durum hapı ikisinin arasında, çubuk 44 dp
    private val acilBtn = g.topBtn(Ico.Kind.POWER, "Acil (hızlı temizlik)", Ui.DANGER, SOFT_RED) { onAcil(it) }
    private val backBtn = g.topBtn(Ico.Kind.BACK, "Geri") { onBack(it) }

    private val clockTv = tv(Ui.Type.CLOCK).apply { gravity = Gravity.CENTER; textSize = 76f; maxLines = 1; letterSpacing = -0.02f }
    private val dateTv = tv(Ui.Type.STRONG, Color.argb(225, 255, 255, 255)).apply {
        gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private val pillTv = tv(Ui.Type.CAPTION, Ui.FG).apply {
        gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(12), dp(5), dp(12), dp(5))
        background = GradientDrawable().apply { setColor(Color.argb(66, 0, 0, 0)); cornerRadius = dpf(14f); setStroke(dp(1), Color.argb(26, 255, 255, 255)) }
    }
    private val topBar = g.topBar(acilBtn, pillTv, backBtn)
    private val hero = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        addView(dateTv, lp(top = 8)); addView(clockTv, lp())
    }

    // ------------------------------------------------------------ çizimler: aşama çizgisi, yol çubuğu, eşik çubuğu

    /** İşin aşamaları: geçilen dolu ve onaylı, şimdiki halkalı, sıradaki boş. */
    private class StageTrack(ctx: Context) : View(ctx) {
        var stage = 1; var tone = Ui.SUCCESS; var soft = Ui.SUCCESS
        val labels = listOf("Kabul", "Yolcuya", "Araçta", "Ödeme")
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG)
        private val check = Path()
        override fun onDraw(c: Canvas) {
            val dd = resources.displayMetrics.density
            val n = labels.size
            val edge = 12f * dd; val y = 13f * dd
            fun x(i: Int) = edge + i * (width - 2 * edge) / (n - 1)
            line.strokeWidth = 3f * dd
            for (i in 0 until n - 1) {
                line.color = if (i < stage) tone else Color.argb(45, 255, 255, 255)
                c.drawLine(x(i) + 13f * dd, y, x(i + 1) - 13f * dd, y, line)
            }
            text.textSize = 11.5f * resources.displayMetrics.scaledDensity
            for (i in 0 until n) {
                val cx = x(i)
                when {
                    i < stage -> {
                        fill.color = tone; c.drawCircle(cx, y, 8f * dd, fill)
                        check.reset(); check.moveTo(cx - 3.6f * dd, y + 0.2f * dd); check.lineTo(cx - 1f * dd, y + 2.8f * dd); check.lineTo(cx + 3.8f * dd, y - 2.8f * dd)
                        line.color = Ui.ON_PRIMARY; line.strokeWidth = 2f * dd; c.drawPath(check, line); line.strokeWidth = 3f * dd
                    }
                    i == stage -> {
                        fill.color = Ui.withAlpha(tone, 56); c.drawCircle(cx, y, 12f * dd, fill)
                        line.color = tone; line.strokeWidth = 2.5f * dd; c.drawCircle(cx, y, 8f * dd, line); line.strokeWidth = 3f * dd
                        fill.color = tone; c.drawCircle(cx, y, 4f * dd, fill)
                    }
                    else -> { line.color = Color.argb(80, 255, 255, 255); line.strokeWidth = 2f * dd; c.drawCircle(cx, y, 6f * dd, line); line.strokeWidth = 3f * dd }
                }
                text.typeface = if (i == stage) Ui.TEXT_SEMIBOLD else Ui.TEXT_MEDIUM
                text.color = when { i < stage -> Color.argb(190, 255, 255, 255); i == stage -> soft; else -> Color.argb(120, 255, 255, 255) }
                text.textAlign = when (i) { 0 -> Paint.Align.LEFT; n - 1 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                c.drawText(labels[i], when (i) { 0 -> 0f; n - 1 -> width.toFloat(); else -> cx }, y + 27f * dd, text)
            }
        }
    }

    /** Yolun ne kadarı geride kaldı: dolu çizgi, üstünde araç noktası, uçta varış noktası. */
    private class RoadBar(ctx: Context) : View(ctx) {
        var p = 0f; var tone = Ui.SUCCESS
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val dd = resources.displayMetrics.density
            val x0 = 8f * dd; val x1 = width - 8f * dd; val y = height / 2f
            val xp = x0 + (x1 - x0) * p.coerceIn(0f, 1f)
            line.strokeWidth = 6f * dd
            line.color = Color.argb(40, 255, 255, 255); c.drawLine(x0, y, x1, y, line)
            line.color = tone; c.drawLine(x0, y, xp, y, line)
            fill.color = Color.argb(150, 255, 255, 255); c.drawCircle(x1, y, 3f * dd, fill)
            fill.color = Color.WHITE; c.drawCircle(xp, y, 7.5f * dd, fill)
            fill.color = tone; c.drawCircle(xp, y, 4.5f * dd, fill)
        }
    }

    /** Teklif: net ₺/km'nin eşiklere göre yeri (zararına · makul · kârlı). */
    private class ThresholdBar(ctx: Context) : View(ctx) {
        var value = 0.0; var low = 0.0; var high = 1.0
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val dd = resources.displayMetrics.density
            val maxV = max(high, low + 0.01) * 1.5
            fun x(v: Double) = (v.coerceIn(0.0, maxV) / maxV * width).toFloat()
            val y = height / 2f; val hh = 3f * dd; val gap = 2f * dd
            fun seg(a: Float, b: Float, col: Int) {
                if (b - a < 2 * gap) return
                fill.color = col; r.set(a + gap / 2, y - hh, b - gap / 2, y + hh); c.drawRoundRect(r, hh, hh, fill)
            }
            seg(0f, x(low), Ui.withAlpha(Ui.DANGER, 150))
            seg(x(low), x(high), Ui.withAlpha(Ui.WARNING, 150))
            seg(x(high), width.toFloat(), Ui.withAlpha(Ui.SUCCESS, 150))
            val px = x(value).coerceIn(7f * dd, width - 7f * dd)
            fill.color = Color.argb(200, 0, 0, 0); c.drawCircle(px, y, 7.5f * dd, fill)
            fill.color = Color.WHITE; c.drawCircle(px, y, 5.5f * dd, fill)
        }
    }

    // ------------------------------------------------------------ beklerken: cam kutular

    private val netVal = tv(Ui.Type.FIGURE_M).apply { textSize = 30f; maxLines = 1 }
    private val netSub = tv(Ui.Type.CAPTION, Color.argb(190, 255, 255, 255)).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val spark = CoverGlass.Spark(ctx)
    private val netW = g.widget().apply {
        addView(g.head(Ico.Kind.CHART, "Bugün net", Ui.SUCCESS))
        addView(netVal, lp(top = 6)); addView(netSub, lp(top = 2))
        addView(spark, lp(h = dp(30), top = 6))
    }
    private val goalRing = CoverGlass.Ring(ctx)
    private val goalVal = tv(Ui.Type.FIGURE_M).apply { maxLines = 1 }
    private val goalSub = tv(Ui.Type.CAPTION, Color.argb(190, 255, 255, 255)).apply { maxLines = 2 }
    private val goalW = g.widget().apply {
        addView(g.head(Ico.Kind.WHEEL, "Günlük hedef", Ui.ACCENT))
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(goalRing, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(10) })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(goalVal); addView(goalSub) }
            addView(col, LinearLayout.LayoutParams(0, W, 1f))
        }
        addView(row, lp(top = 10))
    }
    private val rateVal = tv(Ui.Type.FIGURE_S).apply { textSize = 20f; maxLines = 1 }
    private val rateW = g.widget().apply { addView(g.head(Ico.Kind.SPARK, "Saatlik net", Ui.WARNING)); addView(rateVal, lp(top = 6)) }
    private val onlineVal = tv(Ui.Type.FIGURE_S).apply { textSize = 20f; maxLines = 1 }
    private val onlineW = g.widget().apply { addView(g.head(Ico.Kind.CLOCK, "Çevrim içi", Ui.FG)); addView(onlineVal, lp(top = 6)) }
    private val row1 = g.pair(netW, goalW)
    private val row2 = g.pair(rateW, onlineW)
    private val emptyTv = tv(Ui.Type.BODY, SOFT)
    private val emptyW = g.widget().apply { addView(g.head(Ico.Kind.CHART, "Bugün", Ui.SUCCESS)); addView(emptyTv, lp(top = 6)) }

    // ------------------------------------------------------------ bildirimler, teklif kartı, iş kartı

    private val chatBox = FrameLayout(ctx)
    private val noticeBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private fun card(a: Int) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = g.glass(24f, a)
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    private val offerCard = card(52)
    private val rideCard = card(46)
    /** v0.9.73 iptal sebebi seçimi: sebepler alt alta (eski perdeye geçilmez). */
    private val pickCard = card(52)
    private val payBox = FrameLayout(ctx)
    private val noteTv = tv(Ui.Type.LABEL, SOFT).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END }
    private val noteRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = g.glass(16f, 26); setPadding(dp(12), dp(8), dp(12), dp(8))
        addView(ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.INFO, DIMW, 2f)) }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) })
        addView(noteTv, LinearLayout.LayoutParams(0, W, 1f))
    }
    private val extraTv = tv(Ui.Type.LABEL, SOFT).apply { maxLines = 4; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(dpf(2f), 1f) }
    private val extraW = g.widget().apply { addView(g.head(Ico.Kind.BELL, "Sırada ve aramalar", Ui.ACCENT)); addView(extraTv, lp(top = 6)) }

    private fun capTv(s: String, c: Int = DIMW) = tv(Ui.Type.CAPTION, c).apply { text = s; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private fun figTv(s: String, sp: Float, c: Int = Ui.FG) = tv(Ui.Type.FIGURE_M, c).apply { text = s; textSize = sp; maxLines = 1 }
    private fun divider() = View(ctx).apply { setBackgroundColor(Color.argb(26, 255, 255, 255)) }

    /** Kart içi küçük cam hücre: etiket, değer, alt yazı. */
    private fun cell(label: String, value: String, sub: String = "", valueColor: Int = Ui.FG, labelColor: Int = DIMW, icon: Ico.Kind? = null) =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = g.glass(16f, 22)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                icon?.let { addView(ImageView(ctx).apply { setImageDrawable(Ico(it, labelColor, 2.4f)) }, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(5) }) }
                addView(capTv(label, labelColor))
            })
            addView(figTv(value, 22f, valueColor).apply { setAutoSizeTextTypeUniformWithConfiguration(14, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP) },
                lp(h = dp(28), top = 2))
            if (sub.isNotBlank()) addView(capTv(sub, Color.argb(190, 255, 255, 255)))
        }

    private fun cells(list: List<View>) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        list.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = dp(8) }) }
    }

    /** Kart başlığı: simge + büyük harfli durum (ton renginde), sağda kısa bilgi. */
    private fun cardHead(icon: Ico.Kind, title: String, soft: Int, right: View?) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(ctx).apply { setImageDrawable(Ico(icon, soft, 2.2f)) }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(7) })
        addView(tv(Ui.Type.LABEL, soft).apply {
            text = title; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; letterSpacing = 0.08f
            typeface = Typeface.create(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, W, 1f))
        right?.let { addView(it, LinearLayout.LayoutParams(W, W).apply { marginStart = dp(8) }) }
    }

    // ------------------------------------------------------------ eylemler

    private val fbTv = tv(Ui.Type.STRONG).apply {
        gravity = Gravity.CENTER; maxLines = 2
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply { setColor(Color.argb(225, 24, 26, 32)); cornerRadius = dpf(20f); setStroke(dp(1), Color.argb(30, 255, 255, 255)) }
        visibility = View.GONE
    }
    private val primaryBox = FrameLayout(ctx)
    private val roundRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private var countBar: View? = null

    private val body = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(10), 0, dp(6))
        // İş kartı hep en üstte durur (sürücü isteği, 17.12). v0.9.76: yolcu mesajı ve telefon bildirimleri bizim
        // içeriğin hepsinin altında; beklerken de (Bugün / hedef kutularının üstüne çıkıyordu).
        addView(pickCard, lp()); addView(offerCard, lp()); addView(rideCard, lp())
        addView(row1, lp()); addView(row2, lp()); addView(emptyW, lp())
        addView(payBox, lp()); addView(noteRow, lp()); addView(extraW, lp())
        addView(chatBox, lp()); addView(noticeBox, lp())
    }
    /**
     * İş kartı orta bölüme sığmıyorsa en az önemli satırlar sırayla kalkar ([droppable]: yol çubuğunun uç yazıları,
     * not, sırada ve aramalar, adresler); süre, aşama, km, tutar ve ödeme hep kalır. Yine sığmazsa orta bölüm kaydırılır.
     * Ölçüm sırasında yapılır: ekrana yarım satır çizilip sonra düzeltilmez.
     */
    private val droppable = ArrayList<View>()
    private var dropped = 0
    private inner class FitScroll : ScrollView(ctx) {
        override fun onMeasure(ws: Int, hs: Int) {
            super.onMeasure(ws, hs)
            var i = dropped
            while (measuredHeight > 0 && i < droppable.size && body.measuredHeight > measuredHeight) {
                droppable[i++].visibility = View.GONE
                super.onMeasure(ws, hs)
            }
            dropped = i
        }
    }
    private val scroll: ScrollView = FitScroll().apply { isVerticalScrollBarEnabled = false; isFillViewport = false; addView(body) }
    private val col = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(topBar, g.topBarLp())
        addView(hero, lp())
        // Basış sonucu ("… yapılıyor") orta bölümün altına biner: çıkınca kart ve düğmeler yerinden oynamaz
        addView(FrameLayout(ctx).apply {
            addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(fbTv, FrameLayout.LayoutParams(W, W, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(6) })
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(primaryBox, lp(top = 8))
        addView(roundRow, lp(top = 12))
    }

    /**
     * v0.9.73 "Diğer": alttaki sıraya sığmayan düğmeler (İptal, Geri al …) aynı tasarımda alttan açılan kutuda dizilir.
     * Eskiden bu düğme o iş için eski (ayrıntılı) perdeyi açıyordu.
     */
    private val sheetList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val sheetPanel = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.rgb(0x24, 0x2C, 0x36)); cornerRadius = dpf(26f); setStroke(dp(1), Color.argb(40, 255, 255, 255))
        }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        isClickable = true
        addView(tv(Ui.Type.LABEL, SOFT).apply { text = "DİĞER İŞLEMLER" })
        addView(sheetList, lp(top = 4))
    }
    private val sheet = FrameLayout(ctx).apply {
        setBackgroundColor(Color.argb(150, 6, 8, 12))
        visibility = View.GONE
        isClickable = true
        contentDescription = "Diğer işlemleri kapat"
        setOnClickListener { closeMore() }
        addView(ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(sheetPanel) },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, W, Gravity.BOTTOM))
    }
    private var rest: List<Cover.Btn> = emptyList()
    val moreOpen: Boolean get() = sheet.visibility == View.VISIBLE
    fun closeMore() { sheet.visibility = View.GONE }
    private fun openMore() {
        sheetList.removeAllViews()
        rest.forEach { b ->
            sheetList.addView(bigBtn(b, false, false, before = { closeMore() }), lp(h = dp(56), top = 10))
        }
        sheetList.addView(bigBtn(Cover.Btn("Kapat", null, Cover.GRAY) {}, false, false, local = { closeMore() }), lp(h = dp(56), top = 10))
        sheet.alpha = 0f; sheet.visibility = View.VISIBLE
        sheet.animate().alpha(1f).setDuration(Ui.Motion.BASE).start()
    }

    private val wallpaper = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
    private val scrim = View(ctx).apply { setBackgroundColor(Color.argb(165, 8, 9, 14)); visibility = View.GONE }

    val view: FrameLayout = FrameLayout(ctx).apply {
        background = g.backdrop()
        val m = FrameLayout.LayoutParams.MATCH_PARENT
        addView(wallpaper, FrameLayout.LayoutParams(m, m)); addView(scrim, FrameLayout.LayoutParams(m, m))
        addView(col, FrameLayout.LayoutParams(m, m))
        addView(sheet, FrameLayout.LayoutParams(m, m))
        isClickable = true   // altındaki ayrıntılı perdeye dokunuş geçmesin
        visibility = View.GONE
    }

    init { setInsets(dp(32), 0, 0) }

    /** Sistem çubuklarına göre iç boşluk (perdenin kendi ölçüsünden). */
    fun setInsets(topPx: Int, bottomPx: Int, sidePx: Int) {
        col.setPadding(sidePx + dp(16), topPx + dp(12), sidePx + dp(16), bottomPx + dp(12))
        sheet.setPadding(sidePx + dp(12), topPx + dp(12), sidePx + dp(12), bottomPx + dp(12))
    }

    /** Sürücünün seçtiği resim varsa geçişli zeminin yerine o gelir (üstünde koyu örtü, yazı okunsun). */
    fun setWallpaper(b: Bitmap?) {
        wallpaper.setImageBitmap(b); show(wallpaper, b != null); show(scrim, b != null)
    }

    fun setClock(clock: CharSequence, date: String, weather: String) {
        if (clockTv.text.toString() != clock.toString()) clockTv.text = clock
        val dl = if (weather.isBlank()) date else "$date · $weather"
        if (dateTv.text.toString() != dl) dateTv.text = dl
    }

    fun setAcil(on: Boolean) { acilBtn.visibility = if (on) View.VISIBLE else View.INVISIBLE }

    private val fbHide = Runnable { fbTv.visibility = View.GONE }
    fun feedback(text: String, kind: Int, holdMs: Long) {
        fbTv.text = text
        fbTv.setTextColor(when (kind) { Cover.FB_OK -> Color.rgb(0x9C, 0xD3, 0xB4); Cover.FB_FAIL -> SOFT_RED; else -> Ui.FG })
        fbTv.visibility = View.VISIBLE
        fbTv.removeCallbacks(fbHide); fbTv.postDelayed(fbHide, holdMs)
    }

    /** Bu durum burada çizilebiliyor mu (iptal sebebi seçimi ayrıntılı perdede, sebepler orada alt alta). */
    fun supports(s: Cover.State): Boolean = true

    private fun isRare(b: Cover.Btn): Boolean {
        val l = b.label.lowercase(tr)
        return l.contains("iptal") || l.contains("geri al")
    }

    /** Yuvarlak düğmenin altındaki kısa ad ("Yol tarifi" → "Tarif"). */
    private fun shortLabel(l: String): String = when {
        l.startsWith("Yol tarifi") -> "Tarif"
        l.length > 9 -> l.substringBefore(" ").substringBefore("·").trim()
        else -> l
    }

    private var lastSig = ""
    private var lastKind = ""
    private var lastDock = "-"

    fun render(s: Cover.State, t: Earnings.Totals?, target: Double, tone: Int, weekDays: List<Double?> = emptyList(),
               notices: List<CoverNotices.Group> = emptyList(), now: Long = System.currentTimeMillis()) {
        val offer = s.verdict.isNotBlank()
        val kind = when { offer -> "teklif"; s.cancelPicking -> "iptal"; s.idle -> "bekleme"; else -> s.caption }
        val plan = CoverNotices.plan(notices, phaseOf(s))
        val sig = listOf(s.cancelPicking, s.caption, s.big, s.bigColor, s.lines, s.note, s.headNote, s.verdict, s.pay, s.payColor, s.chat, s.extra,
            s.glance?.copy(countdown = null), s.idle, s.stats, s.eta, s.etaUnit, s.progress?.let { (it * 100).toInt() }, s.legs, s.today,
            s.cardButtons.map { it.label + it.color }, s.shortcuts.map { it.label + it.color },
            t?.net, t?.jobsDone, t?.onlineMin, target, tone, weekDays,
            plan.sig(now)).joinToString("|")
        if (sig != lastSig) {
            lastSig = sig
            draw(s, t, target, tone, offer, weekDays, plan, now)
            if (kind != lastKind) {
                val first = lastKind.isEmpty()
                lastKind = kind
                closeMore()
                scroll.scrollTo(0, 0)
                if (!first && view.visibility == View.VISIBLE) {
                    val blocks = (0 until body.childCount).map { body.getChildAt(it) }.filter { it.visibility == View.VISIBLE } + primaryBox + roundRow
                    blocks.forEachIndexed { i, v ->
                        v.animate().cancel(); v.alpha = 0f; v.translationY = dpf(-14f)
                        v.animate().alpha(1f).translationY(0f).setStartDelay(i * 40L).setDuration(Ui.Motion.BASE + 60L)
                            .setInterpolator(Ui.Motion.ease()).start()
                    }
                }
            }
        }
        // Otomatik kabulün kalan süresi: Kabul düğmesinin altında eriyen koyu çubuk
        val cd = if (offer) s.glance?.countdown else null
        countBar?.let { b ->
            if (cd == null) b.visibility = View.GONE else {
                b.visibility = View.VISIBLE
                b.animate().cancel()
                b.animate().scaleX(cd.coerceIn(0f, 1f)).setDuration(Ui.Motion.BASE).setInterpolator(LinearInterpolator()).start()
            }
        }
    }

    private fun inCar(s: Cover.State) = s.caption.contains("araçta", true) || s.caption.contains("Yolculuk", true)

    /** Bildirimlere ayrılan yer: beklerken 2 uygulama, teklifte ve iş sürerken 1, yolcu araçtayken yalnız sayaç. */
    private fun phaseOf(s: Cover.State) = when {
        s.verdict.isNotBlank() -> CoverNotices.Phase.OFFER
        s.idle && !s.cancelPicking -> CoverNotices.Phase.WAIT
        inCar(s) -> CoverNotices.Phase.IN_CAR
        else -> CoverNotices.Phase.JOB
    }
    private var lastNoticeLog = ""

    private fun line(s: Cover.State, k: String) = s.lines.firstOrNull { it.startsWith("$k:") }?.substringAfter(":")?.trim()

    private fun draw(s: Cover.State, t: Earnings.Totals?, target: Double, tone: Int, offer: Boolean, weekDays: List<Double?>,
                     notices: CoverNotices.Plan, now: Long) {
        val soft = Cover.softTone(tone)
        val pick = s.cancelPicking
        val idle = s.idle && !offer && !pick
        val job = !s.idle && !offer && !pick

        // --- üst: beklerken saat büyük; iş / teklif sürerken küçülür, yer karta kalır
        clockTv.textSize = if (idle) 76f else 46f
        val busy = idle && s.big.startsWith("Meşgul")
        pillTv.text = when {
            busy -> "◐  Molada · teklif gelmez"
            idle && s.big.startsWith("Müsait") -> "●  Müsait · teklif bekleniyor"
            idle -> "○  " + s.big.ifBlank { "Durum bilinmiyor" }
            offer -> "●  " + s.caption.ifBlank { "Yeni teklif" }
            job && inCar(s) -> "●  Yolcu araçta"
            job && s.caption.contains("Yolcuya", true) -> "●  İş sürüyor · yolcuya"
            else -> "●  " + s.caption
        }
        pillTv.setTextColor(soft)

        // --- bildirimler: yolcunun son mesajı ve telefonun bildirimleri
        chatBox.removeAllViews()
        val last = s.chat.lastOrNull { it.startsWith("Yolcu:") }?.removePrefix("Yolcu:")?.trim()
        if (last != null && !offer) chatBox.addView(
            g.notice(Ico.Kind.BELL, Color.rgb(0x3F, 0xA9, 0x6B), "Yolcu · mesaj", "", last, bodyLines = 3).apply { contentDescription = "Yolcu: $last" })
        show(chatBox, chatBox.childCount > 0)
        g.fillNotices(noticeBox, notices, now)
        // Kayıt (içerik yok, yalnız sayılar): Hata Denetçisi gruplamayı buradan doğrular
        val nl = "${notices.priority.size}|${notices.rows.size}|${notices.moreCount}|${notices.moreApps}|${notices.quietCount}"
        if (nl != lastNoticeLog) {
            lastNoticeLog = nl
            if (!notices.empty) Recorder.log(ctx, "PERDE", "Bildirimler: ${notices.rows.size} uygulama satırı" +
                (if (notices.priority.isNotEmpty()) " · ${notices.priority.size} ödeme" else "") +
                (if (notices.moreCount > 0) " · +${notices.moreCount} bildirim (${notices.moreApps} uygulama) gizli" else "") +
                (if (notices.quietCount > 0) " · sessizde ${notices.quietCount} bekliyor" else ""))
        }
        droppable.clear(); dropped = 0
        val tail = ArrayList<View>()   // adresler: en son kalkanlar

        // --- beklerken: cam kutular
        show(row1, idle && t != null)
        show(row2, idle && t != null)
        show(emptyW, idle && t == null)
        if (idle && t != null) {
            netVal.text = money(t.net); netVal.setTextColor(if (t.net < 0) Ui.DANGER else Ui.FG)
            netSub.text = "${t.jobsDone} iş · bugün"
            var acc = 0f
            spark.pts = weekDays.filterNotNull().map { acc += it.toFloat(); acc }.let { if (it.size >= 2) it else listOf(0f, t.net.toFloat()) }
            spark.color = if (t.net >= 0) Ui.SUCCESS else Ui.DANGER
            spark.invalidate()
            show(goalW, target > 0)
            if (target > 0) {
                val p = (t.net / target).toFloat()
                goalRing.p = p; goalRing.color = if (p >= 1f) Ui.SUCCESS else Ui.ACCENT; goalRing.invalidate()
                goalVal.text = "%${(p * 100).roundToInt().coerceIn(0, 999)}"
                goalSub.text = if (p >= 1f) "hedef ${money(target)} · tamam" else "${money((target - t.net).coerceAtLeast(0.0))} kaldı\nhedef ${money(target)}"
            }
            rateVal.text = if (t.onlineMin > 0) "${money(t.netPerHour)}/sa" else "—"
            onlineVal.text = "${t.onlineMin / 60} sa ${t.onlineMin % 60} dk"
        } else if (idle) emptyTv.text = s.today.ifBlank { "Henüz kayıt yok" }

        // --- iptal sebebi, teklif ve iş kartı
        show(pickCard, pick)
        if (pick) buildPick(s)
        show(offerCard, offer)
        if (offer) buildOffer(s, soft)
        show(rideCard, job)
        if (job) buildRide(s, tone, soft, tail)

        // --- son işin ödemesi (beklerken), not, sırada ve aramalar
        payBox.removeAllViews()
        if (idle && s.pay.isNotBlank()) payBox.addView(g.notice(Ico.Kind.CASH, Color.rgb(0x5B, 0x6E, 0xD6), "Ödeme", "", s.pay))
        show(payBox, payBox.childCount > 0)
        noteTv.text = s.note
        show(noteRow, s.note.isNotBlank() && !offer)
        extraTv.text = s.extra
        show(extraW, s.extra.isNotBlank() && !offer)
        if (job) { droppable += noteRow; droppable += extraW; droppable += tail }

        // Görünen bloklar arasına eşit boşluk
        var seen = false
        for (i in 0 until body.childCount) {
            val v = body.getChildAt(i)
            if (v.visibility != View.VISIBLE) continue
            (v.layoutParams as LinearLayout.LayoutParams).topMargin = if (seen) dp(10) else 0
            v.layoutParams = v.layoutParams
            seen = true
        }

        // --- eylemler (yalnız düğmeler değiştiyse yeniden kurulur: geri sayım sürerken düğme yerinde kalır)
        val dockSig = listOf(offer, pick, s.idle, s.cardButtons.map { it.label + it.color }, s.shortcuts.map { it.label + it.color }).joinToString("|")
        if (dockSig != lastDock) { lastDock = dockSig; buildDock(s, offer) }
        else actions = (s.shortcuts + s.cardButtons).associateBy { it.label + it.color }
    }

    // ------------------------------------------------------------ iptal sebebi

    private fun buildPick(s: Cover.State) {
        pickCard.removeAllViews()
        pickCard.addView(cardHead(Ico.Kind.INFO, s.caption.uppercase(tr), SOFT_RED,
            if (s.headNote.isNotBlank()) capTv(s.headNote) else null))
        pickCard.addView(tv(Ui.Type.FIGURE_L).apply { text = s.big; maxLines = 1 }, lp(top = 4))
        s.lines.firstOrNull()?.let { pickCard.addView(capTv(it), lp(top = 2)) }
        s.cardButtons.forEach { b -> pickCard.addView(bigBtn(b, true, false), lp(h = dp(54), top = 8)) }
    }

    // ------------------------------------------------------------ teklif kartı

    private fun buildOffer(s: Cover.State, soft: Int) {
        offerCard.removeAllViews()
        val gl = s.glance
        val chip = tv(Ui.Type.CAPTION, soft).apply {
            text = if (gl?.multiStop == true) "Çoklu durak" else s.verdict; maxLines = 1
            typeface = Typeface.create(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply { setColor(Ui.withAlpha(soft, 40)); cornerRadius = dpf(12f); setStroke(dp(1), Ui.withAlpha(soft, 110)) }
        }
        offerCard.addView(cardHead(Ico.Kind.CHART, s.caption.ifBlank { "Yeni teklif" }.uppercase(tr), soft, chip))
        if (gl != null) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            left.addView(tv(Ui.Type.HERO, if (gl.netTl < 0) SOFT_RED else Ui.FG).apply {
                text = money(gl.netTl); textSize = if (text.length > 6) 52f else 64f; maxLines = 1
                contentDescription = "Net ${money(gl.netTl)}"
            })
            left.addView(capTv("net kazanç"))
            row.addView(left, LinearLayout.LayoutParams(0, W, 1f))
            val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
            right.addView(figTv(String.format(tr, "%.1f ₺/km", gl.netPerKm), 28f, soft).apply { gravity = Gravity.END })
            right.addView(capTv("km başına net").apply { gravity = Gravity.END })
            row.addView(right, LinearLayout.LayoutParams(W, W).apply { marginStart = dp(12) })
            offerCard.addView(row, lp(top = 8))
            offerCard.addView(ThresholdBar(ctx).apply { value = gl.netPerKm; low = gl.minNetPerKm; high = gl.goodNetPerKm }, lp(h = dp(18), top = 8))
            val list = ArrayList<View>()
            gl.pickupKm?.let { list += cell("Yolcuya", fmtKm(it) + " km", if (gl.pickupFar) "uzak" else "", if (gl.pickupFar) Ui.WARNING else Ui.FG) }
            val trip = gl.tripKm
            list += if (trip != null && trip > 0) cell("Yolculuk", (if (gl.multiStop) "≥" else "") + fmtKm(trip) + " km")
                else cell("Toplam", (if (gl.multiStop) "≥" else "") + fmtKm(gl.km) + " km")
            list += cell("Ücret", money(gl.fareTl))
            offerCard.addView(cells(list), lp(top = 10))
        } else {
            offerCard.addView(tv(Ui.Type.HERO).apply { text = s.big; textSize = 56f; maxLines = 1 }, lp(top = 8))
            if (s.verdict.isNotBlank()) offerCard.addView(tv(Ui.Type.BODY, soft).apply { text = s.verdict; maxLines = 2 }, lp(top = 2))
        }
        val from = line(s, "Alış")?.substringBefore(",")?.substringBefore("·")?.trim()
        val to = (line(s, "Varış") ?: line(s, "Son varış"))?.substringBefore(",")?.substringBefore("·")?.trim()
        val route = listOfNotNull(from, to).joinToString(" → ")
        val sum = listOfNotNull(
            gl?.takeIf { (it.tripKm ?: 0.0) > 0 }?.let { "toplam ${fmtKm(it.km)} km" + if (it.kmAdjusted) " (düzeltilmiş)" else "" },
            s.offerMin?.let { "$it dk" },
        ).joinToString(" · ")
        if (route.isNotBlank() || sum.isNotBlank()) {
            offerCard.addView(divider(), lp(h = dp(1), top = 12))
            if (route.isNotBlank()) offerCard.addView(tv(Ui.Type.STRONG).apply { text = route; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, lp(top = 10))
            if (sum.isNotBlank()) offerCard.addView(capTv(sum), lp(top = 2))
        }
        if (s.headNote.isNotBlank()) offerCard.addView(tv(Ui.Type.LABEL, soft).apply { text = s.headNote; maxLines = 2 }, lp(top = 8))
    }

    // ------------------------------------------------------------ iş kartı

    private fun buildRide(s: Cover.State, tone: Int, soft: Int, tail: ArrayList<View>) {
        rideCard.removeAllViews()
        val pickup = s.caption.contains("Yolcuya", true)
        val inCar = inCar(s)
        val stage = when { pickup -> 1; inCar -> 2; s.caption.contains("Ödeme", true) -> 3; else -> -1 }
        // Adresteyim gönderildiyse asıl düğme "Kod" olur: yolcu bekleniyor
        val arrived = pickup && (s.shortcuts + s.cardButtons).any { it.label == "Kod" }
        val title = (if (arrived) "Adrestesin · yolcu bekleniyor" else s.caption).uppercase(tr)
        val who = if (stage >= 0 && s.big.isNotBlank()) tv(Ui.Type.STRONG).apply { text = s.big; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(150) } else null
        rideCard.addView(cardHead(when { inCar -> Ico.Kind.CAR; pickup -> Ico.Kind.ROUTE; else -> Ico.Kind.PHONE }, title, soft, who))

        if (stage >= 0) rideCard.addView(StageTrack(ctx).apply {
            this.stage = stage; this.tone = tone; this.soft = soft
            contentDescription = "Aşama: ${labels[stage]} (${stage + 1}/${labels.size})"
        }, lp(h = dp(44), top = 10))

        // Kalan süre en büyük yazı; yanında varış / alış saati ve kalan yol
        val parts = s.headNote.split("·").map { it.trim() }.filter { it.isNotBlank() }
        val clock = parts.firstOrNull { it.startsWith("varış", true) || it.startsWith("alış", true) }
        val dist = parts.firstOrNull { Regex("^[\\d.,]+\\s*(km|m)$").matches(it) }
        val old = if (s.eta == null) Regex("^(\\d+)\\s*(dk|sn|saat|sa)$").find(parts.firstOrNull() ?: "") else null
        val etaNum = s.eta?.toString() ?: old?.groupValues?.get(1)
        val etaUnit = if (s.eta != null) s.etaUnit else old?.groupValues?.get(2)?.let { "$it kaldı" }
        if (stage >= 0 && etaNum != null && etaUnit != null) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            row.addView(tv(Ui.Type.HERO).apply {
                text = SpannableString("$etaNum $etaUnit").apply {
                    setSpan(RelativeSizeSpan(0.34f), etaNum.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(SOFT), etaNum.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                textSize = 58f; maxLines = 1
                contentDescription = "$etaNum $etaUnit"
            }, LinearLayout.LayoutParams(0, W, 1f))
            val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setPadding(0, 0, 0, dp(6)) }
            clock?.let { c ->
                val k = c.substringBefore(" "); val v = c.substringAfter(" ", "")
                right.addView(figTv(v, 24f).apply { gravity = Gravity.END })
                right.addView(capTv(if (k.equals("alış", true)) "alış saati" else "varış saati").apply { gravity = Gravity.END })
            }
            if (clock == null && dist != null) {
                right.addView(figTv(dist, 24f).apply { gravity = Gravity.END })
                right.addView(capTv("kalan yol").apply { gravity = Gravity.END })
            }
            row.addView(right, LinearLayout.LayoutParams(W, W).apply { marginStart = dp(12) })
            rideCard.addView(row, lp(top = 2))
        } else {
            val big = if (stage >= 0) s.headNote.ifBlank { "Yolda" } else s.big.ifBlank { s.headNote }
            rideCard.addView(tv(Ui.Type.FIGURE_L, if (s.bigColor != Ui.FG && s.bigColor != 0) Cover.softTone(s.bigColor) else Ui.FG).apply {
                text = big; textSize = if (big.length > 14) 26f else 36f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            }, lp(top = 8))
            if (stage < 0 && s.headNote.isNotBlank()) rideCard.addView(capTv(s.headNote), lp(top = 2))
        }
        s.progress?.let { p ->
            rideCard.addView(RoadBar(ctx).apply { this.p = p; this.tone = tone; contentDescription = "Yolun %${(p * 100).roundToInt()} kadarı geride" },
                lp(h = dp(18), top = 4))
            val ends = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            ends.addView(capTv(if (pickup) "kabul" else "yolcu alındı"), LinearLayout.LayoutParams(0, W, 1f))
            ends.addView(capTv(listOfNotNull(dist?.takeIf { clock != null }?.let { "$it kaldı" }, if (pickup) "yolcu" else "varış").joinToString(" · ")))
            rideCard.addView(ends, lp(top = 0))
            droppable += ends
        }

        // İki bacak yan yana: yolcuya gidilen yol ve yolculuğun kendisi
        val legs = s.legs?.let { CoverPlan.legCells(it) } ?: emptyList()
        if (legs.isNotEmpty()) rideCard.addView(cells(legs.map { c ->
            val col = when (c.state) { CoverPlan.LEG_DONE -> Color.argb(200, 255, 255, 255); CoverPlan.LEG_ACTIVE -> soft; else -> DIMW }
            cell(c.label, c.value, c.sub, if (c.state == CoverPlan.LEG_NEXT) SOFT else Ui.FG, col,
                when (c.state) { CoverPlan.LEG_DONE -> Ico.Kind.CHECK; CoverPlan.LEG_ACTIVE -> Ico.Kind.NAV; else -> Ico.Kind.DOT })
        }), lp(top = 8))

        // Para satırı: tutar · net · net/km · yolda geçen süre
        fun stat(k: String) = s.stats.firstOrNull { it.second == k }?.first
        val nums = listOfNotNull(
            line(s, "Tutar")?.let { it to "tutar" }, stat("net")?.let { it to "net" }, stat("net / km")?.let { "$it/km" to "km başına" },
            stat("yolda")?.let { it to "yolda" },
            if (legs.isEmpty()) stat("yolculuk")?.let { it to "yolculuk" } else null,
        ).take(4)
        if (nums.isNotEmpty()) {
            rideCard.addView(divider(), lp(h = dp(1), top = 10))
            rideCard.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                nums.forEach { (v, l) ->
                    addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(figTv(v, 20f, if (l == "net" && v.startsWith("-")) SOFT_RED else Ui.FG)); addView(capTv(l))
                    }, LinearLayout.LayoutParams(0, W, 1f))
                }
            }, lp(top = 8))
        }

        if (s.pay.isNotBlank()) rideCard.addView(tv(Ui.Type.LABEL, if (s.payColor != Ui.FG) Cover.softTone(s.payColor) else SOFT).apply {
            text = s.pay; maxLines = 2
        }, lp(top = 8))

        // Adresler ve diğer satırlar
        val rows = s.lines.filterNot { it.startsWith("Tutar:") }
        if (rows.isNotEmpty()) {
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            box.addView(divider(), lp(h = dp(1), top = 10))
            val added = ArrayList<View>()
            rows.take(3).forEachIndexed { i, l ->
                val k = l.substringBefore(":", "").trim(); val v = l.substringAfter(":").trim()
                val key = k.isNotBlank() && k.length <= 12
                box.addView(LinearLayout(ctx).apply {
                    added += this
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    if (key) addView(capTv(k), LinearLayout.LayoutParams(dp(54), W))
                    addView(tv(Ui.Type.STRONG).apply { text = if (key) v else l; maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                        LinearLayout.LayoutParams(0, W, 1f))
                }, lp(top = if (i == 0) 8 else 4))
            }
            rideCard.addView(box, lp())
            // Yer daralınca adresler sondan başa kalkar (yolcuya giderken önce varış); sonuncusu ayırıcı çizgiyle birlikte
            tail += added.reversed().dropLast(1); tail += box
        }
    }

    // ------------------------------------------------------------ eylem düğmeleri

    /** Düğmeler yeniden kurulmadan durum yenilenirse (aynı yazı, yeni eylem nesnesi) güncel eylem buradan bulunur. */
    private var actions: Map<String, Cover.Btn> = emptyMap()
    private fun tap(v: View, b: Cover.Btn) = run(v, actions[b.label + b.color] ?: b)

    private fun bigBtn(b: Cover.Btn, solid: Boolean, withCount: Boolean, local: (() -> Unit)? = null, before: (() -> Unit)? = null): View {
        val c = when (b.color) { Cover.YELLOW -> Ui.WARNING; Cover.GREEN -> Ui.SUCCESS; Cover.RED -> Ui.DANGER; else -> Ui.FG }
        val filled = solid && b.color == Cover.GREEN
        val ink = if (filled) Ui.ON_PRIMARY else Ui.FG
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            b.icon?.let { addView(ImageView(ctx).apply { setImageDrawable(Ico(it, if (filled) ink else Cover.softTone(b.color).takeIf { b.color != Cover.GRAY && b.color != 0 } ?: ink, 2.6f)) },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) }) }
            addView(TextView(ctx).apply {
                Ui.style(this, Ui.Type.BUTTON, ink); text = b.label; textSize = 19f; maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(13, 19, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            }, LinearLayout.LayoutParams(W, dp(30)))
        }
        return FrameLayout(ctx).apply {
            background = when {
                filled -> g.faceFill(c)
                b.color == Cover.GRAY || b.color == 0 -> g.faceLine()
                else -> g.faceLine(c)
            }
            addView(inner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
                leftMargin = dp(10); rightMargin = dp(10)
            })
            if (withCount) {
                val bar = View(ctx).apply { setBackgroundColor(Ui.withAlpha(Ui.ON_PRIMARY, 115)); pivotX = 0f; visibility = View.GONE }
                countBar = bar
                addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(7), Gravity.BOTTOM))
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dpf(CoverGlass.MAIN_R)) }
                }
            }
            contentDescription = b.label
            isClickable = true
            setOnClickListener { v -> if (local != null) local() else { before?.invoke(); tap(v, b) } }
        }
    }

    private fun roundFor(b: Cover.Btn): View {
        val tint = when (b.color) { Cover.GREEN, Cover.YELLOW, Cover.RED -> Cover.softTone(b.color); else -> Ui.FG }
        val tone = when (b.color) { Cover.GREEN -> Ui.SUCCESS; Cover.YELLOW -> Ui.WARNING; Cover.RED -> Ui.DANGER; else -> null }
        return g.roundBtn(b.icon ?: Ico.Kind.DOT, shortLabel(b.label), tone, desc = b.label, tint = tint) { v -> tap(v, b) }
    }

    private fun buildDock(s: Cover.State, offer: Boolean) {
        primaryBox.removeAllViews(); roundRow.removeAllViews(); countBar = null
        actions = (s.shortcuts + s.cardButtons).associateBy { it.label + it.color }
        val rounds = ArrayList<View>()
        val h = dp(CoverGlass.MAIN_H)
        closeMore()
        val shown = ArrayList<Cover.Btn>()
        if (s.cancelPicking) {
            // Sebepler kartta alt alta; altta yalnız kısayollar
            shown += s.cardButtons
            s.shortcuts.filterNot { isRare(it) }.take(3).forEach { shown += it; rounds += roundFor(it) }
        } else if (offer) {
            val acc = s.cardButtons.firstOrNull { it.color == Cover.GREEN }
            val rej = s.cardButtons.firstOrNull { it !== acc }
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            rej?.let { row.addView(bigBtn(it, false, false), LinearLayout.LayoutParams(0, h, 1f)) }
            acc?.let { row.addView(bigBtn(it, true, true), LinearLayout.LayoutParams(0, h, 1.7f).apply { if (rej != null) marginStart = dp(12) }) }
            if (row.childCount > 0) primaryBox.addView(row)
            listOfNotNull(acc, rej).forEach { shown += it }
            s.cardButtons.filter { it !== acc && it !== rej }.take(3).forEach { shown += it; rounds += roundFor(it) }
        } else {
            val all = s.shortcuts + s.cardButtons
            val common = all.filterNot { isRare(it) }
            val primary = common.firstOrNull { it.color == Cover.GREEN } ?: common.firstOrNull { it.color == Cover.YELLOW }
            if (primary != null) shown += primary
            if (primary != null) primaryBox.addView(bigBtn(primary, !s.idle, false), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, h))
            // Renkli (önemli) düğmeler öne; üçten fazlası "Diğer"de
            common.filter { it !== primary }.sortedByDescending { it.color == Cover.GREEN || it.color == Cover.YELLOW }.take(3).forEach { shown += it; rounds += roundFor(it) }
            // v0.9.85: Gizli moda geçişin TEK yolu (seçim kalıcı; geri dönüş gizli perdedeki "Göster")
            rounds += g.roundBtn(Ico.Kind.LOCK, "Gizle", desc = "Perdeyi gizle") { onPrivacy() }
        }
        // Sıraya sığmayanlar "Diğer"de, aynı tasarımda açılır; kalan yoksa düğme de yok
        rest = (s.shortcuts + s.cardButtons).filter { b -> shown.none { it === b } }
        if (rest.isNotEmpty()) rounds += g.roundBtn(Ico.Kind.MORE, "Diğer", desc = "Diğer işlemler") { openMore() }
        show(primaryBox, primaryBox.childCount > 0)
        rounds.forEach { roundRow.addView(it, LinearLayout.LayoutParams(0, W, 1f)) }
    }
}
