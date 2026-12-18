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
 *  - v0.9.85: saat bloğunun yanında çift halka (günlük hedef + saatlik tempo, ortada net); beklerken altında
 *    "hedefe ₺X · ~N iş" ve İŞ · BRÜT · NET · NET/SAAT şeridi; iş sürerken yolculuk kartının üstünde canlı durum satırı;
 *  - teklifte: teklif kartı (net, ₺/km, eşik çubuğu, yolcuya / yolculuk / ücret, güzergâh);
 *  - iş sürerken: iş kartı (aşama başlıkta, kalan süre, yol çubuğu, iki bacağın km'si,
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
    companion object {
        /** Çift halkanın üç boyu (dp): beklerken · iş sürerken · yolcu araçtayken. */
        const val RING_WAIT = 138; const val RING_JOB = 88; const val RING_CAR = 64
        private const val MODE_WAIT = 0; private const val MODE_JOB = 1; private const val MODE_CAR = 2
    }

    private val g = CoverGlass(ctx)
    private fun dp(v: Int) = g.dp(v)
    private fun dpf(v: Float) = g.dpf(v)
    private fun tv(type: Ui.Type, color: Int = Ui.FG) = g.tv(type, color)
    private fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Int = 0) = g.lp(w, h, top)
    private val tr = Locale("tr", "TR")
    private val W = LinearLayout.LayoutParams.WRAP_CONTENT
    private val SOFT = Color.argb(215, 255, 255, 255)
    private val DIMW = CoverTheme.SECOND
    private val SOFT_RED = Color.rgb(0xE8, 0xA3, 0xA3)
    /** Perde üstündeki ikincil yazı: gri yerine %82 beyaz (taslak). */
    private val QUIET = Color.argb(209, 255, 255, 255)
    private val STAGES = listOf("Kabul", "Yolcuya", "Araçta", "Ödeme")

    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
    private fun money(v: Double) = Earnings.money(v)
    private fun fmtKm(km: Double) = String.format(tr, "%.1f", km)

    // ------------------------------------------------------------ üst: yuvarlak Acil / Geri, tarih, saat, durum hapı

    // v0.9.85: Acil ve Geri 42 dp, etiketsiz (dokunma alanı 56 dp); durum hapı ikisinin arasında, çubuk 44 dp
    private val acilBtn = g.topBtn(Ico.Kind.POWER, "Acil (hızlı temizlik)", Ui.DANGER, SOFT_RED) { onAcil(it) }
    private val backBtn = g.topBtn(Ico.Kind.BACK, "Geri") { onBack(it) }

    // v0.9.85: saat, tarih ve hava solda; çift halka hemen yanında. Üç boy: beklerken büyük (saat 66 sp, halka 138 dp),
    // iş sürerken orta (saat 46 sp, yanında İŞ / BRÜT / HEDEFE, halka 88 dp), yolcu araçtayken küçük ve soluk (64 dp).
    private val clockTv = tv(Ui.Type.CLOCK).apply { textSize = 66f; maxLines = 1; letterSpacing = -0.02f }
    private val dateTv = tv(Ui.Type.STRONG, Color.argb(225, 255, 255, 255)).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val wxIcon = ImageView(ctx)
    private val wxTv = tv(Ui.Type.LABEL, Color.argb(225, 255, 255, 255)).apply { textSize = 14f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val wxRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(wxIcon, LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) })
        addView(wxTv, LinearLayout.LayoutParams(0, W, 1f))
    }
    private val headCol = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(dateTv, lp()); addView(clockTv, lp(top = 2)); addView(wxRow, lp(top = 4))
    }
    private val pillTv = tv(Ui.Type.CAPTION, Ui.FG).apply {
        gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(12), dp(5), dp(12), dp(5))
        background = GradientDrawable().apply { setColor(Color.argb(66, 0, 0, 0)); cornerRadius = dpf(14f); setStroke(dp(1), Color.argb(26, 255, 255, 255)) }
    }
    private val topBar = g.topBar(acilBtn, pillTv, backBtn)

    /** Küçük büyük harfli etiket ("İŞ", "BRÜT"). */
    private fun kTv(s: String) = tv(Ui.Type.NAV, QUIET).apply { text = s; letterSpacing = 0.08f; typeface = Ui.TEXT_SEMIBOLD; maxLines = 1 }
    private fun rule(a: Int = 36) = View(ctx).apply { setBackgroundColor(Color.argb(a, 255, 255, 255)) }

    private val ring = CoverGlass.DualRing(ctx)
    // iş sürerken halkanın yanında: İŞ · BRÜT, altında HEDEFE
    private val sgJobs = tv(Ui.Type.FIGURE_S).apply { textSize = 19f; maxLines = 1 }
    private val sgGross = tv(Ui.Type.FIGURE_S).apply { textSize = 19f; maxLines = 1 }
    private val sgLeftK = kTv("HEDEFE")
    private val sgLeft = tv(Ui.Type.FIGURE_S).apply { textSize = 19f; maxLines = 1 }
    private val sgBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(rule(), LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(kTv("İŞ")); addView(sgJobs) })
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(kTv("BRÜT")); addView(sgGross) },
                    LinearLayout.LayoutParams(W, W).apply { marginStart = dp(16) })
            })
            addView(sgLeftK, lp(W, top = 7)); addView(sgLeft, lp(W))
        }, LinearLayout.LayoutParams(0, W, 1f).apply { marginStart = dp(12) })
    }
    private val heroRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(headCol, LinearLayout.LayoutParams(0, W, 1f))
        addView(sgBox, LinearLayout.LayoutParams(0, W, 1f).apply { marginStart = dp(12) })
        addView(ring, LinearLayout.LayoutParams(dp(RING_WAIT), dp(RING_WAIT)).apply { marginStart = dp(12) })
    }
    // beklerken halkanın altında: "hedefe ₺1.480 · ~6 iş" ve tek şerit İŞ · BRÜT · NET · NET/SAAT
    private val togoTv = tv(Ui.Type.LABEL, QUIET).apply { gravity = Gravity.END; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val miniVals = List(4) { tv(Ui.Type.FIGURE_S).apply { textSize = 20f; gravity = Gravity.CENTER; maxLines = 1 } }
    private val mini = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(rule(), lp(h = dp(1)))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            listOf("İŞ", "BRÜT", "NET", "NET/SAAT").forEachIndexed { i, k ->
                if (i > 0) addView(rule(), LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(2), dp(9), dp(2), dp(8))
                    addView(kTv(k).apply { gravity = Gravity.CENTER }); addView(miniVals[i], lp(top = 2))
                }, LinearLayout.LayoutParams(0, W, 1f))
            }
        })
        addView(rule(), lp(h = dp(1)))
    }
    private val hero = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(heroRow, lp(top = 8)); addView(togoTv, lp(top = 8)); addView(mini, lp(top = 10))
    }

    // ------------------------------------------------------------ canlı durum satırı ([CoverLive])

    private val liveIcon = ImageView(ctx)
    private val liveText = tv(Ui.Type.HEADING).apply { textSize = 20f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val liveCount = tv(Ui.Type.FIGURE_S, QUIET).apply { textSize = 17f; maxLines = 1 }
    private val liveSteps = CoverLive.StepsView(ctx)
    private var liveRetryBtn: Cover.Btn? = null
    /** "Yeniden dene": takılan adımı yeniden sıraya koyar. 64 dp yüksek, kehribar çerçeveli. */
    private val liveRetry = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        background = g.faceLine(Ui.WARNING, 18f)
        setPadding(dp(14), 0, dp(14), 0); minimumWidth = dp(132)
        addView(ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.RETRY, Ui.WARNING, 2.4f)) }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(6) })
        addView(TextView(ctx).apply { Ui.style(this, Ui.Type.BUTTON, Ui.FG); text = "Yeniden dene"; textSize = 16f; maxLines = 1 })
        isClickable = true
        contentDescription = "Yeniden dene"
        setOnClickListener { v -> liveRetryBtn?.let { run(v, it) } }
    }
    private val liveCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(11), dp(14), dp(9))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(liveIcon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
            addView(liveText, LinearLayout.LayoutParams(0, W, 1f))
            addView(liveCount, LinearLayout.LayoutParams(W, W).apply { marginStart = dp(8) })
            addView(liveRetry, LinearLayout.LayoutParams(W, dp(64)).apply { marginStart = dp(8) })
        })
        addView(liveSteps, lp(h = dp(50), top = 9))
    }
    private val liveQuietTv = tv(Ui.Type.LABEL, Color.argb(200, 255, 255, 255)).apply { textSize = 14f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val liveQuiet = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor(Color.argb(18, 255, 255, 255)); cornerRadius = dpf(18f) }
        setPadding(dp(14), 0, dp(14), 0)
        addView(ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.CHECK, Color.argb(200, 255, 255, 255), 2.2f)) },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
        addView(liveQuietTv, LinearLayout.LayoutParams(0, W, 1f))
    }
    private val liveBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(liveCard, lp()); addView(liveQuiet, lp(h = dp(44)))
    }
    private var lastLiveLog = ""

    private fun drawLive(l: CoverLive.Line?, retry: Cover.Btn?, on: Boolean, quiet: Boolean) {
        show(liveBox, on && l != null)
        liveRetryBtn = retry
        if (!on || l == null) { if (lastLiveLog.isNotEmpty()) { lastLiveLog = ""; liveSteps.set(List(4) { CoverLive.Mark.TODO }) }; return }
        val done = l.kind == CoverLive.Kind.DONE
        val stuck = l.kind == CoverLive.Kind.STUCK
        show(liveCard, !done); show(liveQuiet, done)
        val text = l.flash.ifBlank { l.text }
        if (done) liveQuietTv.text = text else {
            // Yolcu araçtayken vurgu rengi yok: nötr beyaz
            val acc = if (quiet) Ui.FG else CoverTheme.accent
            val c = if (stuck) Ui.WARNING else acc
            liveCard.background = GradientDrawable().apply {
                setColor(Ui.withAlpha(c, if (stuck) 31 else if (quiet) 20 else 36)); cornerRadius = dpf(22f)
                setStroke(dp(1), Ui.withAlpha(c, if (stuck) 128 else if (quiet) 46 else 97))
            }
            val step = CoverLive.Step.values().getOrNull(l.marks.indexOfFirst { it == CoverLive.Mark.ACTIVE })
            liveIcon.setImageDrawable(Ico(when { stuck -> Ico.Kind.ALERT; step != null -> step.icon; else -> Ico.Kind.CLOCK }, c, 2.3f))
            liveText.text = text
            liveCount.text = l.count
            show(liveCount, !stuck); show(liveRetry, stuck && retry != null)
            liveSteps.accent = acc
            liveSteps.set(l.marks)
        }
        liveBox.contentDescription = null
        (if (done) liveQuiet else liveCard).contentDescription = "Asistan: " + CoverLive.describe(l) + if (l.flash.isNotBlank()) " · ${l.flash}" else ""
        // Kayıt: Hata Denetçisi durum satırının ne gösterdiğini buradan doğrular (adım adı ve sayaç; kişisel veri yok)
        val log = CoverLive.describe(l) + "|" + l.flash
        if (log != lastLiveLog) {
            lastLiveLog = log
            Recorder.log(ctx, "PERDE", "Durum satırı: " + CoverLive.describe(l) +
                (if (stuck) " · takıldı, Yeniden dene görünür" else "") + (if (l.flash.isNotBlank()) " · not: ${l.flash}" else ""))
        }
    }

    // ------------------------------------------------------------ çizimler: aşama çizgisi, yol çubuğu, eşik çubuğu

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
    private val extraHead = g.head(Ico.Kind.BELL, "Sırada ve aramalar", CoverTheme.accent)
    private val extraW = g.widget().apply { addView(extraHead); addView(extraTv, lp(top = 6)) }

    private fun capTv(s: String, c: Int = DIMW) = tv(Ui.Type.CAPTION, c).apply { text = s; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private fun figTv(s: String, sp: Float, c: Int = Ui.FG) = tv(Ui.Type.FIGURE_M, c).apply { text = s; textSize = sp; maxLines = 1 }

    /** Kart altındaki rakam satırının bir hücresi: küçük etiket üstte, rakam altta. */
    private class Fact(val label: String, val value: String, val color: Int = Ui.FG)

    /** Üstünde ince çizgi olan düz rakam satırı (tutar · net · km …): kutu içinde kutu yok, bakışta okunur. */
    private fun factRow(list: List<Fact>) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(rule(36), lp(h = dp(1)))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            list.forEachIndexed { i, f ->
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    contentDescription = "${f.label} ${f.value}"
                    addView(kTv(f.label.uppercase(tr)))
                    addView(figTv(f.value, 20f, f.color).apply {
                        setAutoSizeTextTypeUniformWithConfiguration(13, 20, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    }, lp(h = dp(26), top = 1))
                }, LinearLayout.LayoutParams(0, W, 1f).apply { if (i > 0) marginStart = dp(10) })
            }
        }, lp(top = 9))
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
    private val roundRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
    private var countBar: View? = null

    private val body = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(10), 0, dp(6))
        // İş kartı hep en üstte durur (sürücü isteği, 17.12). v0.9.76: yolcu mesajı ve telefon bildirimleri bizim
        // içeriğin hepsinin altında; beklerken de (Bugün / hedef kutularının üstüne çıkıyordu).
        addView(pickCard, lp()); addView(offerCard, lp()); addView(liveBox, lp()); addView(rideCard, lp())
        addView(emptyW, lp())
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

    /** v0.9.85: hazır tema değişti; zemin, halka ve vurgulu parçalar yeni renkle yeniden çizilir. */
    fun applyTheme() {
        g.tintHead(extraHead, Ico.Kind.BELL, CoverTheme.accent)
        lastSig = ""; lastKind = ""; lastDock = "-"
        view.invalidate()
    }

    /** Sürücünün seçtiği resim varsa geçişli zeminin yerine o gelir (üstünde koyu örtü, yazı okunsun). */
    fun setWallpaper(b: Bitmap?) {
        wallpaper.setImageBitmap(b); show(wallpaper, b != null); show(scrim, b != null)
    }

    private var dateFull = ""; private var dateShort = ""; private var wxFull = ""; private var wxShort = ""; private var wxKey = "-"
    private var heroMode = -1

    /** [dateShort] / [weatherShort]: iş sürerken saatin üstündeki kısa satır ("17 Ara Per · 6°"). */
    fun setClock(clock: CharSequence, date: String, weather: String, dateShort: String = date, weatherShort: String = weather) {
        if (clockTv.text.toString() != clock.toString()) clockTv.text = clock
        dateFull = date; this.dateShort = dateShort; wxFull = weather; wxShort = weatherShort
        applyHead()
    }

    /** Beklerken tam tarih ve altında ikonlu hava satırı; iş sürerken tek kısa satır (tarih · derece). */
    private fun applyHead() {
        val wait = heroMode != MODE_JOB && heroMode != MODE_CAR
        val dl = if (wait) dateFull else listOf(dateShort, wxShort).filter { it.isNotBlank() }.joinToString(" · ")
        if (dateTv.text.toString() != dl) dateTv.text = dl
        show(wxRow, wait && wxFull.isNotBlank())
        if (wait && wxFull.isNotBlank()) {
            if (wxTv.text.toString() != wxFull) wxTv.text = wxFull
            val key = Weather.now?.icon ?: ""
            if (key != wxKey) { wxKey = key; wxIcon.setImageDrawable(Ico(Ui.weatherKind(key), Color.argb(225, 255, 255, 255), 1.9f)) }
        }
    }

    internal val liveStepsForTest: CoverLive.StepsView get() = liveSteps

    /**
     * Saat bloğu ve çift halka. Halka her durumda görünür (yolcu varken de): beklerken 138 dp, iş / teklif sürerken 88 dp,
     * yolcu araçtayken 64 dp ve nötr beyaz, yayları %60 soluk; ortadaki net okunur kalır. Hedef dolunca halka yeşil.
     */
    private fun drawHero(mode: Int, day: Finance.Day?) {
        val wait = mode == MODE_WAIT; val quiet = mode == MODE_CAR
        if (mode != heroMode) {
            heroMode = mode
            clockTv.textSize = if (wait) 66f else 46f
            dateTv.textSize = if (wait) 15f else 13.5f
            (headCol.layoutParams as LinearLayout.LayoutParams).apply { width = if (wait) 0 else W; weight = if (wait) 1f else 0f }
            headCol.layoutParams = headCol.layoutParams
            val size = when (mode) { MODE_WAIT -> RING_WAIT; MODE_JOB -> RING_JOB; else -> RING_CAR }
            ring.resize(dp(size))
            applyHead()
            Recorder.log(ctx, "PERDE", "Halka: $size dp · " + when (mode) {
                MODE_WAIT -> "beklerken (saat büyük, altında dört rakam)"; MODE_JOB -> "iş sürerken (yanında iş / brüt / hedefe)"
                else -> "yolcu araçta (nötr, soluk)" } + if (day == null) " · kazanç kaydı yok, halka gizli" else "")
        }
        show(ring, day != null); show(sgBox, !wait && day != null)
        show(togoTv, wait && day != null && day.target > 0); show(mini, wait && day != null)
        if (day == null) return
        val hit = day.target > 0 && day.remaining <= 0.0
        ring.color = when { quiet -> Ui.FG; hit -> Ui.SUCCESS; else -> CoverTheme.accent }
        ring.paceColor = if (quiet) Ui.FG else Color.argb(217, 255, 255, 255)
        ring.arcAlpha = if (quiet) 0.6f else 1f
        val net = money(day.net)
        ring.label = if (wait) "bugün net" else "net"
        ring.value = if (wait) net else net.replace("₺", "").trim()
        ring.sub = if (wait) day.pct?.let { "%$it" } ?: "" else ""
        ring.valueColor = when { day.net < 0 -> SOFT_RED; quiet -> QUIET; else -> Ui.FG }
        ring.contentDescription = "Bugün net $net" + (day.pct?.let { " · hedefin yüzde $it kadarı" } ?: "")
        ring.animateTo(day.progress ?: 0f, day.pace ?: 0f)
        ring.invalidate()

        val rate = if (day.netPerHour != 0.0) money(day.netPerHour) else "—"
        val left = when { day.target <= 0 -> null; hit -> "tamam"; else -> money(day.remaining) }
        val num = if (quiet) Color.argb(199, 242, 243, 245) else Ui.FG
        sgJobs.text = day.jobs.toString(); sgGross.text = money(day.gross)
        sgLeftK.text = if (left != null) "HEDEFE" else "NET/SAAT"
        sgLeft.text = left ?: rate
        listOf(sgJobs, sgGross, sgLeft).forEach { it.setTextColor(num) }
        sgBox.contentDescription = "${day.jobs} iş, brüt ${money(day.gross)}" + if (left != null) ", hedefe $left" else ", saatte $rate"

        if (wait && day.target > 0) {
            val parts = if (hit) listOf("hedef tamam" to false) + (if (day.net > day.target) listOf(" · " to false, "+" + money(day.net - day.target) to true) else emptyList())
                else listOf("hedefe " to false, money(day.remaining) to true) +
                    (day.jobsLeft?.takeIf { it > 0 }?.let { listOf(" · " to false, "~$it iş" to true) } ?: emptyList())
            val sb = android.text.SpannableStringBuilder()
            parts.forEach { (t, strong) ->
                val a = sb.length; sb.append(t)
                if (strong) {
                    sb.setSpan(ForegroundColorSpan(Ui.FG), a, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(RelativeSizeSpan(1.18f), a, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            togoTv.text = sb
            togoTv.contentDescription = sb.toString()
        }
        if (wait) {
            val vals = listOf(day.jobs.toString(), money(day.gross), net, rate)
            miniVals.forEachIndexed { i, v -> v.text = vals[i] }
            miniVals[2].setTextColor(if (day.net < 0) SOFT_RED else Ui.FG)
            mini.contentDescription = "${day.jobs} iş, brüt ${vals[1]}, net $net, saatte $rate"
        }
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

    /** [day]: günün özeti ([Finance.Day]; kayıt yoksa null). Halka, şerit ve "hedefe kalan" buradan çizilir. */
    fun render(s: Cover.State, day: Finance.Day?, tone: Int,
               notices: List<CoverNotices.Group> = emptyList(), now: Long = System.currentTimeMillis()) {
        val offer = s.verdict.isNotBlank()
        val kind = when { offer -> "teklif"; s.cancelPicking -> "iptal"; s.idle -> "bekleme"; else -> s.caption }
        val plan = CoverNotices.plan(notices, phaseOf(s))
        val sig = listOf(s.cancelPicking, s.caption, s.big, s.bigColor, s.lines, s.note, s.headNote, s.verdict, s.pay, s.payColor, s.chat, s.extra,
            s.glance?.copy(countdown = null), s.idle, s.stats, s.eta, s.etaUnit, s.progress?.let { (it * 100).toInt() }, s.legs, s.today,
            s.cardButtons.map { it.label + it.color }, s.shortcuts.map { it.label + it.color + "/" + it.badge + it.tucked },
            day, s.live, tone,
            plan.sig(now)).joinToString("|")
        if (sig != lastSig) {
            lastSig = sig
            draw(s, day, tone, offer, plan, now)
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

    private fun draw(s: Cover.State, day: Finance.Day?, tone: Int, offer: Boolean, notices: CoverNotices.Plan, now: Long) {
        val soft = Cover.softTone(tone)
        val pick = s.cancelPicking
        val idle = s.idle && !offer && !pick
        val job = !s.idle && !offer && !pick

        // --- üst: beklerken saat ve halka büyük; iş / teklif sürerken orta; yolcu araçtayken küçük ve soluk
        val quiet = job && inCar(s)
        val mode = when { idle -> MODE_WAIT; quiet -> MODE_CAR; else -> MODE_JOB }
        drawHero(mode, day)
        val busy = idle && s.big.startsWith("Meşgul")
        pillTv.text = when {
            busy -> "◐  Molada · teklif gelmez"
            idle && s.big.startsWith("Müsait") -> "●  Müsait · teklif bekleniyor"
            idle -> "○  " + s.big.ifBlank { "Durum bilinmiyor" }
            offer -> "●  " + s.caption.ifBlank { "Yeni teklif" }
            quiet -> "●  Yolculuk sürüyor"
            job && s.caption.contains("Yolcuya", true) -> "●  İş sürüyor · yolcuya"
            else -> "●  " + s.caption
        }
        // Süs işareti (● ◐ ○) sesli okunmaz
        pillTv.contentDescription = pillTv.text.toString().trimStart('●', '◐', '○', ' ')
        pillTv.setTextColor(if (quiet) QUIET else soft)
        drawLive(s.live, s.liveRetry, job, quiet)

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

        // --- beklerken kazanç kaydı yoksa tek satır
        show(emptyW, idle && day == null)
        if (idle && day == null) emptyTv.text = s.today.ifBlank { "Henüz kayıt yok" }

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
        show(noteRow, s.note.isNotBlank() && !offer && !(job && s.live != null && s.note == s.live.text))   // aynı söz durum satırında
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
        val dockSig = listOf(offer, pick, s.idle, inCar(s), s.cardButtons.map { it.label + it.color },
            s.shortcuts.map { it.label + it.color + "/" + it.badge + it.tucked }).joinToString("|")
        if (dockSig != lastDock) { lastDock = dockSig; buildDock(s, offer) }
        else actions = (s.shortcuts + s.cardButtons).associateBy { it.label + it.color }
        syncBtnStates(s, now)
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
            val facts = ArrayList<Fact>()
            gl.pickupKm?.let { facts += Fact("Yolcuya", fmtKm(it) + " km" + if (gl.pickupFar) " · uzak" else "", if (gl.pickupFar) Ui.WARNING else Ui.FG) }
            val trip = gl.tripKm
            facts += if (trip != null && trip > 0) Fact("Yolculuk", (if (gl.multiStop) "≥" else "") + fmtKm(trip) + " km")
                else Fact("Toplam", (if (gl.multiStop) "≥" else "") + fmtKm(gl.km) + " km")
            facts += Fact("Ücret", money(gl.fareTl))
            offerCard.addView(factRow(facts), lp(top = 10))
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
            offerCard.addView(rule(26), lp(h = dp(1), top = 10))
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
        // Yolcu araçtayken renk çekilir: kart soluk, başlık ve yol çubuğu nötr beyaz (yolcunun gözüne renkli alan girmesin)
        rideCard.background = g.glass(24f, if (inCar) 23 else 34)
        val ink = if (inCar) QUIET else soft
        val stage = when { pickup -> 1; inCar -> 2; s.caption.contains("Ödeme", true) -> 3; else -> -1 }
        // Adresteyim gönderildiyse asıl düğme "Kod" olur: yolcu bekleniyor
        val arrived = pickup && (s.shortcuts + s.cardButtons).any { it.label == "Kod" }
        val title = (if (arrived) "Adrestesin · yolcu bekleniyor" else s.caption).uppercase(tr)
        // Başlık: aşama (ton renginde, büyük harf) solda, yolcu ve ödeme türü sağda. Aşama sırası ekran okuyucuya da yazılır.
        rideCard.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(tv(Ui.Type.CAPTION, ink).apply {
                text = title; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; letterSpacing = 0.08f; typeface = Ui.TEXT_SEMIBOLD
                if (stage >= 0) contentDescription = "Aşama: ${STAGES[stage]} (${stage + 1}/${STAGES.size})"
            }, LinearLayout.LayoutParams(0, W, 1f))
            if (stage >= 0 && s.big.isNotBlank()) addView(tv(Ui.Type.STRONG).apply {
                text = s.big; textSize = 16f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(170)
            }, LinearLayout.LayoutParams(W, W).apply { marginStart = dp(8) })
        })

        // Kalan süre en büyük yazı; yanında varış / alış saati ve kalan yol
        val parts = s.headNote.split("·").map { it.trim() }.filter { it.isNotBlank() }
        val clock = parts.firstOrNull { it.startsWith("varış", true) || it.startsWith("alış", true) }
        val dist = parts.firstOrNull { Regex("^[\\d.,]+\\s*(km|m)$").matches(it) }
        val old = if (s.eta == null) Regex("^(\\d+)\\s*(dk|sn|saat|sa)$").find(parts.firstOrNull() ?: "") else null
        val etaNum = s.eta?.toString() ?: old?.groupValues?.get(1)
        val etaUnit = if (s.eta != null) s.etaUnit else old?.groupValues?.get(2)?.let { "$it kaldı" }
        if (stage >= 0 && etaNum != null && etaUnit != null) {
            val unit = etaUnit.substringBefore(" ")   // "dk · yolcuya" → "dk": gerisi başlıkta yazıyor
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            row.addView(tv(Ui.Type.HERO).apply {
                text = SpannableString("$etaNum $unit").apply {
                    setSpan(RelativeSizeSpan(0.38f), etaNum.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(QUIET), etaNum.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                textSize = 58f; maxLines = 1
                contentDescription = "$etaNum $etaUnit"
            }, LinearLayout.LayoutParams(0, W, 1f))
            val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setPadding(0, 0, 0, dp(6)) }
            if (clock != null) {
                val k = clock.substringBefore(" "); val v = clock.substringAfter(" ", "")
                right.addView(figTv(v, 28f).apply { gravity = Gravity.END })
                right.addView(capTv(listOfNotNull(k.lowercase(tr), dist).joinToString(" · "), QUIET).apply { gravity = Gravity.END })
            } else if (dist != null) {
                right.addView(figTv(dist, 28f).apply { gravity = Gravity.END })
                right.addView(capTv("kalan yol", QUIET).apply { gravity = Gravity.END })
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
            rideCard.addView(RoadBar(ctx).apply {
                this.p = p; this.tone = if (inCar) Color.argb(191, 255, 255, 255) else tone
                contentDescription = "Yolun %${(p * 100).roundToInt()} kadarı geride"
            }, lp(h = dp(18), top = 4))
        }

        // Adresler ve diğer satırlar (yolcuya giderken alış önde, varış soluk)
        val rows = s.lines.filterNot { it.startsWith("Tutar:") }
        val added = ArrayList<View>()
        rows.take(3).forEachIndexed { i, l ->
            val k = l.substringBefore(":", "").trim(); val v = l.substringAfter(":").trim()
            val key = k.isNotBlank() && k.length <= 12
            rideCard.addView(LinearLayout(ctx).apply {
                added += this
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                if (key) addView(capTv(k, QUIET), LinearLayout.LayoutParams(dp(if (k.length > 6) 62 else 46), W))
                addView(tv(Ui.Type.STRONG, if (i == 0) Ui.FG else Color.argb(184, 255, 255, 255)).apply {
                    text = if (key) v else l; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, W, 1f))
            }, lp(top = if (i == 0) 6 else 4))
        }
        // Yer daralınca adresler sondan başa kalkar (yolcuya giderken önce varış)
        tail += added.reversed()

        // İki bacak tek satır: yolcuya gidilen yol ve yolculuğun kendisi (teklifin km'si ve gidilen km)
        val legs = s.legs?.let { CoverPlan.legCells(it) } ?: emptyList()
        if (legs.isNotEmpty()) {
            val legTv = capTv(legs.joinToString("   ") { c -> "${c.label} ${c.value}" + if (c.sub.isNotBlank()) " (${c.sub})" else "" }, QUIET)
            legTv.maxLines = 2
            legTv.contentDescription = legs.joinToString(", ") { "${it.label} ${it.value} ${it.sub}".trim() }
            rideCard.addView(legTv, lp(top = 6))
            droppable += legTv
        }

        // Para satırı: tutar · net · net/km · yolda geçen süre
        fun stat(k: String) = s.stats.firstOrNull { it.second == k }?.first
        val nums = listOfNotNull(
            line(s, "Tutar")?.let { Fact("Tutar", it) },
            stat("net")?.let { Fact("Net", it, if (it.startsWith("-")) SOFT_RED else Ui.FG) },
            stat("net / km")?.let { Fact("Net/km", it) },
            stat("yolda")?.let { Fact("Yolda", it) },
            if (legs.isEmpty()) stat("yolculuk")?.let { Fact("Yolculuk", it) } else null,
        ).take(4)
        if (nums.isNotEmpty()) rideCard.addView(factRow(nums), lp(top = 9))

        if (s.pay.isNotBlank()) rideCard.addView(tv(Ui.Type.LABEL, if (s.payColor != Ui.FG) Cover.softTone(s.payColor) else SOFT).apply {
            text = s.pay; maxLines = 2
        }, lp(top = 8))
    }

    // ------------------------------------------------------------ eylem düğmeleri

    /** Düğmeler yeniden kurulmadan durum yenilenirse (aynı yazı, yeni eylem nesnesi) güncel eylem buradan bulunur. */
    private var actions: Map<String, Cover.Btn> = emptyMap()
    private fun tap(v: View, b: Cover.Btn) {
        // Takılan adımın düğmesi "Yeniden dene"dir: durum satırındaki düğmeyle aynı işi yapar
        val retry = liveRetryBtn
        if (b.step != null && retry != null && CoverGlass.stateOf(v)?.state == CoverLive.BtnState.STUCK) { run(v, retry); return }
        run(v, actions[b.label + b.color] ?: b)
    }

    // v0.9.85 durum söyleyen düğmeler: hal, canlı durum satırıyla aynı adım durumundan gelir ([CoverLive.Buttons])
    private val btnStates = CoverLive.Buttons()
    private val stateBtns = ArrayList<CoverGlass.StateBtn>()
    private fun track(v: View): View {
        CoverGlass.stateOf(v)?.takeIf { it.step != null }?.let { h ->
            stateBtns += h
            h.show(btnStates.of(h.step), System.currentTimeMillis())
        }
        return v
    }
    internal val stateBtnsForTest: List<CoverGlass.StateBtn> get() = stateBtns

    private fun syncBtnStates(s: Cover.State, now: Long) {
        btnStates.update(s.live, now).forEach { (step, st) ->
            if (st != CoverLive.BtnState.IDLE) Recorder.log(ctx, "PERDE", "Düğme durumu: ${step.label} → " + CoverLive.btnLabel(step, st, step.label))
        }
        stateBtns.forEach { it.show(btnStates.of(it.step), now) }
    }

    private fun bigBtn(b: Cover.Btn, solid: Boolean, withCount: Boolean, local: (() -> Unit)? = null, before: (() -> Unit)? = null): View {
        val c = when (b.color) { Cover.YELLOW -> Ui.WARNING; Cover.GREEN -> Ui.SUCCESS; Cover.RED -> Ui.DANGER; else -> Ui.FG }
        val filled = solid && b.color == Cover.GREEN
        val ink = if (filled) Ui.ON_PRIMARY else Ui.FG
        val iconTint = if (filled) ink else Cover.softTone(b.color).takeIf { b.color != Cover.GRAY && b.color != 0 } ?: ink
        val iconView = ImageView(ctx).apply {
            b.icon?.let { setImageDrawable(Ico(it, iconTint, 2.6f)) }
            visibility = if (b.icon != null) View.VISIBLE else View.GONE
        }
        val labelTv = TextView(ctx).apply {
            Ui.style(this, Ui.Type.BUTTON, ink); text = b.label; textSize = 19f; maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(13, 19, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
            addView(labelTv, LinearLayout.LayoutParams(W, dp(30)))
        }
        val bg: () -> android.graphics.drawable.Drawable = {
            when {
                filled -> g.faceFill(c)
                b.color == Cover.GRAY || b.color == 0 -> g.faceLine()
                else -> g.faceLine(c)
            }
        }
        val fx = CoverGlass.Fx(ctx).apply { round = false; radius = dpf(CoverGlass.MAIN_R) }
        return track(FrameLayout(ctx).apply {
            background = bg()
            Ui.Motion.pressScale(this, CoverGlass.MAIN_PRESS)
            addView(fx, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            tag = CoverGlass.StateBtn(this, this, iconView, labelTv, fx, b.step, false, false,
                CoverGlass.StateBtn.Base(bg, b.icon, iconTint, ink, b.label, b.label), g)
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
        })
    }

    private fun roundFor(b: Cover.Btn): View {
        val tint = when (b.color) { Cover.GREEN, Cover.YELLOW, Cover.RED -> Cover.softTone(b.color); else -> Ui.FG }
        val tone = when (b.color) { Cover.GREEN -> Ui.SUCCESS; Cover.YELLOW -> Ui.WARNING; Cover.RED -> Ui.DANGER; else -> null }
        // Okunmamış mesaj varken düğme hafif vurgu tonunda ve sayı rozetli
        val unread = b.badge > 0
        return track(g.roundBtn(b.icon ?: Ico.Kind.DOT, shortLabel(b.label), if (unread) CoverTheme.accent else tone,
            desc = b.label + if (unread) " · ${b.badge} yeni" else "", tint = if (unread) Color.rgb(0xC4, 0xE2, 0xFF) else tint, badge = b.badge,
            step = b.step) { v -> tap(v, b) })
    }

    private fun buildDock(s: Cover.State, offer: Boolean) {
        primaryBox.removeAllViews(); roundRow.removeAllViews(); countBar = null
        stateBtns.clear()
        actions = (s.shortcuts + s.cardButtons).associateBy { it.label + it.color }
        val rounds = ArrayList<View>()
        val h = dp(CoverGlass.MAIN_H)
        closeMore()
        val shown = ArrayList<Cover.Btn>()
        if (s.cancelPicking) {
            // Sebepler kartta alt alta; altta yalnız kısayollar
            shown += s.cardButtons
            s.shortcuts.filterNot { isRare(it) || it.tucked }.take(3).forEach { shown += it; rounds += roundFor(it) }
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
            val common = all.filterNot { isRare(it) || it.tucked }
            val primary = common.firstOrNull { it.color == Cover.GREEN } ?: common.firstOrNull { it.color == Cover.YELLOW }
            if (primary != null) shown += primary
            // Yolcu araçtayken asıl düğme çerçeveli kalır (taslak 3: yolcunun gözüne renkli alan girmesin)
            if (primary != null) primaryBox.addView(bigBtn(primary, !s.idle && !inCar(s), false), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, h))
            // Renkli (önemli) düğmeler öne; üçten fazlası "Diğer"de
            // v0.9.85: iş sürerken sıra Tarif, Mesaj, Gizle, Diğer; Ara mesaj panelinin başlığında ve "Diğer"de ([Cover.Btn.tucked])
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
