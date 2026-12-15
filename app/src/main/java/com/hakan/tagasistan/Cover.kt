package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Perde: vardiya açıkken Martı'nın üstünü kilit ekranı görünümlü bir ekranla örter.
 *  - Üstte büyük saat; sağında tarih ve hava durumu.
 *  - Sağ üstte her zaman görünen büyük "Martı" düğmesi: Martı'yı gösterir ([onPeek]).
 *  - Altında kaydırılabilen kartlar (teklif / iş, sıradaki ve aramalar); onların altında sabit yerleşimde
 *    yolcuyla yazışma alanı ve tek satırlık "Bugün" şeridi (kaydırmayla yer değiştirmez, yarım görünmez).
 *  - En altta eylem yuvası. Yatay ekranda eylem yuvası sağ sütuna geçer.
 *  - Yukarı kaydırma hareketi yok (Android'in alttan kaydırma hareketiyle çakışıyordu, bkz. [CoverPlan]).
 *    Ekranın ortasında başlayan yatay kaydırma Haritalar'a geçer ([onSwipe]); sistem kenarında başlayan sayılmaz.
 * Martı arkada çalışmaya devam eder; düğmeler Martı'ya erişilebilirlik komutuyla basar.
 */
class Cover(
    private val ctx: Context,
    private val onPeek: () -> Unit,
    private val onSwipe: () -> Unit,
    private val onOpenApp: () -> Unit = {},
) {
    data class Btn(val label: String, val icon: Ico.Kind? = null, val color: Int = 0, val action: () -> Unit)

    data class State(
        val caption: String,
        val big: String,
        val bigColor: Int = FG,
        val lines: List<String> = emptyList(),
        val note: String = "",
        val cardButtons: List<Btn> = emptyList(),
        val shortcuts: List<Btn> = emptyList(),
        val today: String = "",
        val extra: String = "",
        /** Ödeme durumu satırı (Enpara'dan geldi / nakit alındı / bekleniyor). */
        val pay: String = "",
        val payColor: Int = FG,
        /** Yolcuyla son yazışmalar ("Yolcu: ...", "Sen: ..."). */
        val chat: List<String> = emptyList(),
        /** Kart başlığındaki kısa not (kalan süre / mesafe, geri sayım). */
        val headNote: String = "",
        /** Teklif kartı: karar sözü ("Kârlı iş" …). Doluysa kart teklif olarak çizilir. */
        val verdict: String = "",
        /** Teklifin net kazancı (TL) ve toplam süresi (dk): "kabul edersen" satırı için. */
        val offerNet: Double? = null,
        val offerMin: Int? = null,
        /** İş yokken (bekleme): saat büyük çizilir. */
        val idle: Boolean = false,
        /** İş iptal edilebilir (araç ekranında "İptal" düğmesi). */
        val cancelable: Boolean = false,
        /** İptal sebebi soruluyor: kart düğmeleri alt alta dizilir. */
        val cancelPicking: Boolean = false,
        /** Teklif kartının bakışta okunan kısmı (doluysa çizilir). */
        val glance: OfferGlance? = null,
    )

    /**
     * Teklif kartında bakışta okunanlar: karar simgesi, tek büyük rakam (net), eşik çubuğu (net ₺/km'nin
     * sınırlara göre yeri), yolcuya giden yolun bütün yola oranı ve otomatik kabulün kalan süresi.
     */
    data class OfferGlance(
        val level: Verdict.Level,
        val netTl: Double,
        val fareTl: Double,
        val km: Double,
        val netPerKm: Double,
        val minNetPerKm: Double,
        val goodNetPerKm: Double,
        val pickupKm: Double?,
        val tripKm: Double?,
        val pickupFar: Boolean,
        /** Otomatik kabule kalan süre, 0..1 (yoksa null). */
        val countdown: Float? = null,
        /** Km, GPS'ten öğrenilen oranla düzeltildi. */
        val kmAdjusted: Boolean = false,
        val multiStop: Boolean = false,
    )

    companion object {
        val FG: Int = Ui.FG
        val DIM: Int = Color.rgb(0xC9, 0xD2, 0xDE)
        val FAINT: Int = Color.rgb(0xA9, 0xB4, 0xC4)
        val GREEN: Int = Ui.SUCCESS
        val YELLOW: Int = Ui.WARNING
        val RED: Int = Ui.DANGER
        val BLUE: Int = Ui.ACCENT
        val GRAY: Int = Color.argb(1, 0, 0, 0)          // "nötr" düğme işareti
        /** Eski sürümün arka plan dosyası (ayar boşsa hâlâ kullanılır). */
        const val BG_FILE = "perde_arka.jpg"
        /** Ayarlardan seçilen resmin kaydedildiği dosya. */
        const val WALLPAPER_FILE = "perde_arkaplan.jpg"
        private const val TAP_GUARD_MS = 900L
        /** Saat boyları ([CoverPlan.CLOCK_FULL], kompakt, sıkı): yazının en büyüğü (sp) ve satır yüksekliği (dp). */
        private val CLOCK_SP = intArrayOf(84, 58, 46)
        private val CLOCK_H = intArrayOf(96, 66, 54)
        /** Dikeyde bilgi sütununun en az boyu (dp): başlık + biraz kart; altına inerse eylem yuvası 64 dp'ye iner. */
        private const val MAIN_MIN_DP = 300

        // Duvar kâğıdı yoksa tam siyah (gece, AMOLED): uygulamanın zemini ile aynı
        private val BG_SOLID = Ui.BG
        private const val PRESS_GAP_MS = 1200L
        /** [feedback] türleri. */
        const val FB_WORK = 0
        const val FB_OK = 1
        const val FB_FAIL = 2

        // Kutular yarı saydam nötr koyu: duvar kâğıdı altından belli olur, yazı beyaz + gölgeli kalır.
        // Düğmeler renkli değil: hepsi saydam beyaz cam; ana düğme biraz daha belirgin.
        // Durum (yeşil/sarı/kırmızı) yalnız düğmenin içindeki küçük simgede ve kısa yazıda görünür.
        private val CARD = Ui.withAlpha(Ui.SURFACE, 170)
        private val EDGE = Color.argb(26, 255, 255, 255)
        private val KEY = Color.argb(30, 255, 255, 255)
        private val KEY_PRIMARY = Color.argb(58, 255, 255, 255)
        private val PILL = Ui.withAlpha(Ui.SURFACE, 170)
        private val SOFT_GREEN = Color.rgb(0x9C, 0xD3, 0xB4)
        val SOFT_AMBER = Color.rgb(0xDD, 0xC3, 0x8C)
        private val SOFT_RED = Color.rgb(0xE8, 0xA3, 0xA3)
        /** Yolcu uzaksa yol çubuğundaki "yolcuya" parçası. */
        private val WARNING_SOFT = Ui.withAlpha(Ui.WARNING, 210)

        /** Durum rengini koyu zeminde okunan açık tona çevirir (yazı için). Araç paneli de bunu kullanır. */
        fun softTone(c: Int): Int = when (c) {
            GREEN -> SOFT_GREEN
            YELLOW -> SOFT_AMBER
            RED -> SOFT_RED
            else -> c
        }
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val h = Handler(Looper.getMainLooper())
    private val tr = Locale("tr", "TR")
    private val clockFmt = SimpleDateFormat("HH:mm", tr)
    private val dateFmt = SimpleDateFormat("d MMMM EEEE", tr)

    var isShown = false
        private set
    var codeOpen = false
        private set

    /** Bugünün toplamları (servis kendi önbelleğinden verir; perde diske bakmaz). */
    var totals: Earnings.Totals? = null
    /** Bu haftanın (Pzt–Paz) hesabı: perdede haftalık net olarak görünür. */
    var week: Earnings.Totals? = null
    /** Bu haftanın gün gün neti (Pzt..Paz; gelmemiş gün null). */
    var weekDays: List<Double?> = emptyList()
    /** Günlük net hedef (0: yok). */
    var target: Double = 0.0

    private var shownAt = 0L
    private var lastSig = ""
    private var lastButtonsSig = "-"
    private var cardActions: List<Btn> = emptyList()
    private var shortcutActions: List<Btn> = emptyList()

    private fun dp(v: Int) = (v * density).toInt()
    private fun dpf(v: Float) = v * density

    /** Perde yeni geldiyse az önce Martı'ya yapılmış dokunuş düğmeye denk gelmesin. */
    private fun guarded(action: () -> Unit) {
        if (System.currentTimeMillis() - shownAt < TAP_GUARD_MS) return
        action()
    }

    /** Servis verirse düğme işi bunun içinden çalışır (akış başladı mı, bitti mi takibi). */
    var onPress: ((label: String, action: () -> Unit) -> Unit)? = null
    private var lastPressAt = 0L

    /**
     * İş düğmesine basıldı: hemen titreşim + düğme soluklaşır + "yapılıyor…" yazısı çıkar.
     * İş sürerken ikinci basış sayılmaz (çift basınca işlem iki kez başlamasın).
     */
    private fun press(v: View, label: String, action: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - shownAt < TAP_GUARD_MS) return
        if (now - lastPressAt < PRESS_GAP_MS) return
        lastPressAt = now
        try {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING)
        } catch (_: Throwable) {}
        v.alpha = 0.45f
        h.postDelayed({ v.alpha = 1f }, 1500)
        feedback("$label · yapılıyor…", FB_WORK, 20_000)
        val wrap = onPress
        if (wrap != null) wrap(label, action) else action()
    }

    private val fbHide = Runnable { fbTv.visibility = View.GONE }

    /** Basılan düğmenin sonucu: yapılıyor (beyaz) / tamam (soluk yeşil) / olmadı (soluk kırmızı). */
    fun feedback(text: String, kind: Int, holdMs: Long = 4000) {
        fbTv.text = text
        fbTv.setTextColor(when (kind) { FB_OK -> SOFT_GREEN; FB_FAIL -> SOFT_RED; else -> FG })
        fbTv.visibility = View.VISIBLE
        h.removeCallbacks(fbHide)
        h.postDelayed(fbHide, holdMs)
    }

    /** Yazı rolü temadan ([Ui.Type]); perdede her yazı gölgeli (duvar kâğıdı üstünde de okunsun). */
    private fun tv(type: Ui.Type, color: Int = FG, shadow: Boolean = false) = TextView(ctx).apply {
        Ui.style(this, type, color)
        setShadowLayer(if (shadow) 6f else 4f, 0f, 1f, Color.argb(if (shadow) 150 else 190, 0, 0, 0))
        includeFontPadding = false
    }


    private fun mlp(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { setMargins(0, dp(top), 0, dp(bottom)) }

    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }

    private fun soft(c: Int): Int = softTone(c)

    /** Düğme zemini: durum rengi ne olursa olsun nötr cam; yalnız ana düğme biraz daha açık. */
    private fun fillFor(primary: Boolean): Int = if (primary) KEY_PRIMARY else KEY

    /** Düğme simgesinin rengi: durum renginin soluk tonu, nötrse beyaz. */
    private fun iconTint(c: Int): Int = when (c) {
        GREEN -> SOFT_GREEN
        YELLOW -> SOFT_AMBER
        RED -> SOFT_RED
        else -> FG
    }

    private fun money(v: Double) = (if (Math.round(v) < 0) "−₺" else "₺") + String.format(tr, "%,d", Math.abs(Math.round(v)))

    // ------------------------------------------------------------ arka plan

    private val bgImage = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
    private val scrim = View(ctx).apply { setBackgroundColor(Color.argb(112, 0, 0, 0)); visibility = View.GONE }
    private var bgKey = "-"
    private var hasWallpaper = false

    // ------------------------------------------------------------ üst satır

    private val clockTv = tv(Ui.Type.CLOCK, FG, shadow = true).apply {
        maxLines = 1; setSingleLine(true); letterSpacing = -0.02f
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setAutoSizeTextTypeUniformWithConfiguration(30, 84, 2, TypedValue.COMPLEX_UNIT_SP)
    }
    // Tarih saatin üstünde, hava altında: tek satır, sığmazsa "…" ile kısalır (eskiden saatin yanındaki dar
    // sütunda sarıyor, haftanın günü ve hava adı kesiliyordu).
    private val dateTv = tv(Ui.Type.STRONG, FG, shadow = true).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private val weatherTv = tv(Ui.Type.LABEL, DIM, shadow = true).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; visibility = View.GONE
    }
    /** Yağmur özeti: havanın altında, en çok iki satır (yer çok darsa bir). */
    private val rainTv = tv(Ui.Type.CAPTION, FAINT, shadow = true).apply {
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END; visibility = View.GONE
    }
    /** Yer darken Bugün şeridinin yerine: Geri düğmesinin altında rakam ve altında küçük "bugün net". */
    private val todayHeadTv = tv(Ui.Type.FIGURE_S, FG, shadow = true).apply {
        gravity = Gravity.END; maxLines = 2; visibility = View.GONE
    }

    /**
     * Martı'ya geçiş: her zaman görünen, eldivenle basılan büyük düğme (64 dp). Ekranın üstünde durur: alt kenar
     * Android'in "ana ekran / son uygulamalar" hareketine, yan kenarlar "geri" hareketine ait.
     */
    private val martiBtn = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = Ui.pressable(ctx, Ui.withAlpha(Ui.SURFACE2, 235), Ui.R_ACTION, Ui.withAlpha(Ui.ACCENT, 150), strokeDp = 1.5f)
        addView(ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.BACK, Ui.ACCENT, 2.2f)) },
            LinearLayout.LayoutParams(dp(26), dp(26)).apply { bottomMargin = dp(4) })
        addView(tv(Ui.Type.BUTTON, FG).apply { text = "Geri"; gravity = Gravity.CENTER; maxLines = 1 })
        contentDescription = "Geri"
        isClickable = true
        setOnClickListener { v -> guarded { openMarti(v) } }
    }

    private fun openMarti(v: View) {
        try {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING)
        } catch (_: Throwable) {}
        // 16.12 kaydı: düğmenin adı v0.9.41'de "Geri" oldu, kayıt metni hâlâ "Martı düğmesi" diyordu
        Recorder.log(ctx, "PERDE", "Geri düğmesine basıldı · perde kaldırılıyor")
        onPeek()
    }

    /**
     * Başlık (kilit ekranı düzeni): solda alt alta tarih, büyük saat, hava ve yağmur özeti; sağda Geri düğmesi
     * (64 dp) ve yer darken altında "bugün net". Sol sütun ekran genişliğinden yalnız düğme kadar dar: tarih ve hava
     * tek satırda kesilmeden okunur (v0.9.40'ta saatin yanındaki dar sütunda sarıp kesiliyor, başlık şişiyordu).
     * Başlık bilgi sütununun ilk çocuğudur ve hiç gizlenmez; yer darsa önce yazışma ve kart listesi, sonra saat
     * küçülür ([fitMain]).
     */
    private val headLeft = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(dateTv, mlp())
        addView(clockTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(CLOCK_H[0])))
        addView(weatherTv, mlp())
        addView(rainTv, mlp(top = 2))
    }
    private val headRight = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.END
        addView(martiBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(Ui.TOUCH.toInt())).apply {
            gravity = Gravity.END
        })
        addView(todayHeadTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.END; topMargin = dp(10)
        })
        martiBtn.minimumWidth = dp(76)
    }
    private val header = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(headLeft, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(headRight, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(Ui.TOUCH_GAP.toInt())
        })
    }

    /** İstenen saat boyu: beklerken tam, iş/teklif/kod sırasında kompakt. Gerçek boyu ölçüm belirler ([fitMain]). */
    private var wantClock = CoverPlan.CLOCK_FULL
    private var clockLevel = -1

    private fun setCompact(on: Boolean) {
        val w = if (on) CoverPlan.CLOCK_COMPACT else CoverPlan.CLOCK_FULL
        if (w == wantClock) return
        wantClock = w
        mainCol.requestLayout()
    }

    private fun applyClockLevel(l: Int) {
        if (l == clockLevel) return
        clockLevel = l
        clockTv.setAutoSizeTextTypeUniformWithConfiguration(28, CLOCK_SP[l], 2, TypedValue.COMPLEX_UNIT_SP)
        val p = clockTv.layoutParams
        if (p.height != dp(CLOCK_H[l])) { p.height = dp(CLOCK_H[l]); clockTv.layoutParams = p }
        // Yer çok darsa yağmur özeti tek satır
        rainTv.maxLines = if (l == CoverPlan.CLOCK_TIGHT) 1 else 2
    }

    // ------------------------------------------------------------ bildirim kartları

    private class CardViews(val box: LinearLayout, val label: TextView, val note: TextView)

    /** Bildirim görünümlü kart: soluk çizgi simge + kaynak adı + kısa not. */
    private fun card(icon: Ico.Kind, label: String): CardViews {
        val dot = ImageView(ctx).apply { setImageDrawable(Ico(icon, DIM, 2f)) }
        val labelTv = tv(Ui.Type.LABEL, DIM).apply { text = label; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val noteTv = tv(Ui.Type.FIGURE_S, FG).apply { maxLines = 1; gravity = Gravity.END }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(dot, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            addView(labelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(noteTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(18))
            addView(head, mlp(bottom = 8))
        }
        return CardViews(box, labelTv, noteTv)
    }

    private fun cardBg(top: Boolean, bottom: Boolean) = GradientDrawable().apply {
        // Her kart ayrı, tam yuvarlak bir kutu (ana ekran widget'ları gibi)
        setColor(CARD)
        setStroke(dp(1), EDGE)
        cornerRadius = dpf(30f)
    }

    private fun titleTv() = tv(Ui.Type.HEADING, FG)
    private fun bodyTv() = tv(Ui.Type.BODY, DIM).apply { setLineSpacing(dpf(4f), 1f); setPadding(0, dp(4), 0, 0) }

    // Ana kart: teklif / iş / durum
    private val mainC = card(Ico.Kind.WHEEL, "Durum")
    private val bigTv = titleTv()
    private val linesTv = bodyTv()
    private val projTv = tv(Ui.Type.STRONG, FG).apply { setPadding(0, dp(8), 0, 0) }
    private val payTv = tv(Ui.Type.STRONG, FG).apply { setPadding(0, dp(8), 0, 0) }
    private val noteTv = tv(Ui.Type.LABEL, SOFT_AMBER).apply { setPadding(0, dp(8), 0, 0) }
    private val cardBtnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
    // Teklif: bakışta okunan kısım
    private val verdictMark = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER }
    private val heroTv = tv(Ui.Type.FIGURE_L, FG).apply { maxLines = 1 }
    private val verdictTv = tv(Ui.Type.STRONG, FG).apply { maxLines = 1; setPadding(0, dp(4), 0, 0) }
    private val deltaTv = tv(Ui.Type.FIGURE_S, FG).apply { maxLines = 1; gravity = Gravity.END }
    private val fareTv = tv(Ui.Type.CAPTION, DIM).apply { maxLines = 1; setPadding(0, dp(10), 0, 0) }
    private val scaleBar = Charts.ScaleBar(ctx)
    private val scaleTv = tv(Ui.Type.FIGURE_S, FG).apply { maxLines = 1; gravity = Gravity.END }
    private val legBar = Kit.SplitBar(ctx)
    private val legTv = tv(Ui.Type.CAPTION, DIM).apply { maxLines = 1; setPadding(0, dp(6), 0, 0) }
    private val countBar = Kit.SplitBar(ctx)
    private val offerBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(verdictMark, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(14) })
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(heroTv); addView(verdictTv)
            }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(deltaTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        }
        addView(top, mlp())
        addView(fareTv, mlp())
        val scaleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(scaleBar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(scaleTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
        }
        addView(scaleRow, mlp(top = 14))
        addView(legBar, mlp(top = 14))
        addView(legTv, mlp())
        addView(countBar, mlp(top = 12))
    }

    /** Tek bakışta para: işin tutarı (yolcuya giderken / yolculukta) ya da bekleme sırasında günün neti. */
    private val moneyTv = tv(Ui.Type.FIGURE_L, FG).apply { maxLines = 1; gravity = Gravity.END }
    private val moneyCap = tv(Ui.Type.CAPTION, FAINT).apply { maxLines = 1; gravity = Gravity.END; setPadding(0, dp(4), 0, 0) }
    private val moneyCol = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.END
        addView(moneyTv); addView(moneyCap)
    }
    private val heroRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(bigTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(moneyCol, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
    }

    private val mainCard: LinearLayout = mainC.box.apply {
        addView(offerBox)
        addView(heroRow); addView(linesTv); addView(projTv); addView(payTv); addView(noteTv)
        addView(cardBtnRow)
    }

    // Yazışma alanı: kaydırılan listenin dışında, sabit. Son birkaç mesaj, en yenisi altta; solda kim yazdı.
    private class ChatRow(val box: LinearLayout, val who: TextView, val text: TextView)

    private val chatRows: List<ChatRow> = List(4) {
        val who = tv(Ui.Type.LABEL, FAINT).apply { maxLines = 1; gravity = Gravity.CENTER_VERTICAL }
        val text = tv(Ui.Type.HEADING, FG).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(30)
            addView(who, LinearLayout.LayoutParams(dp(58), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
            addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        ChatRow(box, who, text)
    }
    private val chatBg = GradientDrawable().apply { setColor(CARD); setStroke(dp(1), EDGE); cornerRadius = dpf(Ui.R_CARD) }
    private val chatBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = chatBg
        chatRows.forEachIndexed { i, r -> addView(r.box, mlp(top = if (i > 0) 4 else 0)) }
    }

    // Bugün şeridi: sabit, tek satır (halka · net · iş ve saatlik). Haftalık çubuklar yalnız boy yeterse ve beklerken.
    private val todayLabelTv = tv(Ui.Type.LABEL, DIM).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val todayTitleTv = tv(Ui.Type.FIGURE_M, FG).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val todayBodyTv = tv(Ui.Type.CAPTION, DIM).apply {
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.END; setLineSpacing(dpf(2f), 1f)
        maxWidth = dp(150)
    }
    private val todayGrossTv = tv(Ui.Type.CAPTION, FAINT).apply { maxLines = 1; setPadding(0, dp(8), 0, 0) }
    private val todayRing = Charts.Ring(ctx, 44f, 5f)
    private val todayPctTv = tv(Ui.Type.CAPTION, DIM).apply { gravity = Gravity.CENTER; maxLines = 1; textSize = 11f }
    private val todayRingBox = FrameLayout(ctx).apply {
        addView(todayRing, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(todayPctTv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }
    private val weekBars = Charts.Bars(ctx, 56f)
    private val todayStrip: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = GradientDrawable().apply { setColor(CARD); setStroke(dp(1), EDGE); cornerRadius = dpf(Ui.R_CARD) }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(todayRingBox, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(todayLabelTv); addView(todayTitleTv) }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(todayBodyTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        }
        addView(row, mlp())
        addView(todayGrossTv, mlp())
        addView(weekBars, mlp(top = 8))
        contentDescription = "Bugün"
    }

    // Sıradaki iş ve reddedilen aramalar
    private val extraC = card(Ico.Kind.PHONE, "Sırada ve aramalar")
    private val extraTv = tv(Ui.Type.BODY, DIM).apply { setLineSpacing(dpf(4f), 1f) }
    private val extraCard: LinearLayout = extraC.box.apply { visibility = View.GONE; addView(extraTv) }

    // Kod kartı: dört hane göstergesi + yuvarlak tuşlar
    private val codeC = card(Ico.Kind.KEYPAD, "Kod girişi")
    private val codeTitleTv = titleTv().apply { text = "Yolcu kodu"; gravity = Gravity.CENTER }
    private val codeStatusTv = tv(Ui.Type.LABEL, DIM).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
    private val digitBoxes = List(4) { tv(Ui.Type.FIGURE_M, FG).apply { gravity = Gravity.CENTER } }
    private val digitRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        setPadding(0, dp(14), 0, dp(10))
        digitBoxes.forEach { addView(it, LinearLayout.LayoutParams(dp(48), dp(48)).apply { setMargins(dp(7), 0, dp(7), 0) }) }
    }
    private val keyBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val sendTv = tv(Ui.Type.BUTTON, FG).apply {
        text = "Gönder"; gravity = Gravity.CENTER
        background = Ui.pressable(ctx, KEY_PRIMARY, 28f, EDGE)
        setOnClickListener { guarded { sendCode() } }
    }
    private val codeCard: LinearLayout = codeC.box.apply {
        visibility = View.GONE
        addView(codeTitleTv, mlp()); addView(codeStatusTv, mlp()); addView(digitRow, mlp()); addView(keyBox, mlp())
        addView(sendTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(10) })
    }

    private val cards: List<LinearLayout> = listOf(mainCard, codeCard, extraCard)

    private val cardBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        cards.forEach { addView(it, mlp(bottom = 10)) }
    }

    /** Görünen kartların arka planını yeniler. */
    private fun regroup() {
        val vis = cards.filter { it.visibility == View.VISIBLE }
        vis.forEachIndexed { i, v -> v.background = cardBg(i == 0, i == vis.size - 1) }
    }

    private val scroll = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFillViewport = false
        addView(cardBox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    // ------------------------------------------------------------ alt: eylem yuvası

    /**
     * Eylem yuvası ekranın altında sabittir (başparmağın yeri, kaydırmayla yer değiştirmez):
     *  - en fazla 4 ana eylem: varsa tek "asıl" eylem (yeşil: Adresteyim / Kod / Bitir / Kabul et) tam genişlikte
     *    ve 80 dp, kalanlar altında eşit karolar (76 dp). Aralar 12 dp.
     *  - seyrek kullanılanlar (İptal, Meşgul ol, geri al, Co-Pilot, sığmayanlar) altta küçük ikinci sırada;
     *    üçten fazlaysa "Diğer" açılır.
     */
    private class Slot(val src: Int, val idx: Int, val btn: Btn)

    private val heroBtnBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val tileBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val secRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val moreBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private val dock = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(heroBtnBox, mlp())
        addView(tileBox, mlp())
        addView(moreBox, mlp())
        addView(secRow, mlp(top = Ui.TOUCH_GAP.toInt()))
    }

    /** Düğme geri bildirimi: eylem yuvasının hemen üstünde, her durumda görünür. */
    private val fbTv = tv(Ui.Type.STRONG, FG, shadow = true).apply {
        gravity = Gravity.CENTER; maxLines = 2
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.SURFACE, 220)); setStroke(dp(1), EDGE); cornerRadius = dpf(20f) }
        visibility = View.GONE
    }

    /** Ölçümü dışarıdan sarılabilen sütun: [fit] kendi ölçer, gerekirse ayarı küçültüp yeniden ölçer. */
    private class FitColumn(ctx: Context) : LinearLayout(ctx) {
        var fit: ((Int, Int) -> Unit)? = null
        fun measureNow(ws: Int, hs: Int) = super.onMeasure(ws, hs)
        override fun onMeasure(ws: Int, hs: Int) { val f = fit; if (f == null) super.onMeasure(ws, hs) else f(ws, hs) }
    }

    /** Bilgi sütunu: saat, kaydırılan kartlar, sabit yazışma ve Bugün şeridi. */
    private val mainCol: FitColumn = FitColumn(ctx).apply {
        orientation = LinearLayout.VERTICAL
        fit = { ws, hs -> fitMain(this, ws, hs) }
        addView(header, mlp())
        addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
        addView(chatBox, mlp(top = 10))
        addView(todayStrip, mlp(top = 10))
    }
    /** Eylem sütunu: geri bildirim ve eylem yuvası (dikeyde altta, yatayda sağda). */
    private val sideCol = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.BOTTOM
        addView(fbTv, mlp(top = 8))
        addView(dock, mlp(top = 12))
    }

    private val content: FitColumn = FitColumn(ctx).apply {
        orientation = LinearLayout.VERTICAL
        fit = { ws, hs -> fitContent(this, ws, hs) }
        setPadding(dp(16), dp(44), dp(16), dp(8))
        addView(mainCol, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(sideCol, mlp())
    }

    // ------------------------------------------------------------ selfie / araç fotoğrafı

    /**
     * Dikkat şeridi: amber ve siyah eğik bant (iş güvenliği bandı). Yalnız ARAÇ fotoğrafında görünür:
     * göz ucuyla bile "bu selfie değil" dedirtir (15.12: araç fotoğrafı istenirken yüz çekildi).
     */
    private class HazardStripe(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        var tone: Int = Ui.WARNING
            set(v) { field = v; invalidate() }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            c.drawColor(Color.rgb(14, 12, 8))
            p.color = tone
            val band = h * 1.1f
            var x = -h
            while (x < w + h) {
                path.reset()
                path.moveTo(x, h); path.lineTo(x + h, 0f); path.lineTo(x + h + band, 0f); path.lineTo(x + band, h); path.close()
                c.drawPath(path, p)
                x += band * 2
            }
        }
    }

    /**
     * Kadraj: ortadaki şeffaf alanın çerçevesi. Selfie'de sakin köşe çizgileri; araçta kalın amber çerçeve,
     * açılışta üç kez yavaşça "nefes alır" ve sabit kalır (sürekli yanıp sönmez).
     */
    private inner class Viewfinder : View(ctx) {
        var car = false
        var tone = Ui.ACCENT
        var glow = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val m = dpf(14f)
            r.set(m, m, width - m, height - m)
            if (r.width() <= 0 || r.height() <= 0) return
            if (car) {
                p.strokeWidth = dpf(4f + 4f * glow)
                p.color = Ui.withAlpha(tone, (150 + 105 * glow).toInt())
                c.drawRoundRect(r, dpf(28f), dpf(28f), p)
            }
            // Köşe çizgileri
            val l = dpf(if (car) 44f else 36f)
            p.strokeWidth = dpf(if (car) 7f else 4f)
            p.color = if (car) tone else Ui.withAlpha(tone, 220)
            c.drawLine(r.left, r.top + l, r.left, r.top, p); c.drawLine(r.left, r.top, r.left + l, r.top, p)
            c.drawLine(r.right - l, r.top, r.right, r.top, p); c.drawLine(r.right, r.top, r.right, r.top + l, p)
            c.drawLine(r.left, r.bottom - l, r.left, r.bottom, p); c.drawLine(r.left, r.bottom, r.left + l, r.bottom, p)
            c.drawLine(r.right - l, r.bottom, r.right, r.bottom, p); c.drawLine(r.right, r.bottom - l, r.right, r.bottom, p)
        }
    }

    private val selfieIcon = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_INSIDE }
    private val selfieTitle = tv(Ui.Type.TITLE, FG).apply { textSize = 26f; maxLines = 2 }
    private val selfieSub = tv(Ui.Type.STRONG, FG).apply { setPadding(0, dp(6), 0, 0) }
    private val selfieInfo = tv(Ui.Type.BODY, DIM).apply { setPadding(0, dp(4), 0, 0) }
    private val photoWarnTv = tv(Ui.Type.HEADING, FG).apply {
        textSize = 20f; gravity = Gravity.CENTER
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.DANGER, 210)); cornerRadius = dpf(Ui.R_FIELD) }
        visibility = View.GONE
    }
    private val stripeTop = HazardStripe(ctx)
    private val stripeBottom = HazardStripe(ctx)
    private val viewfinder = Viewfinder()
    private var vfAnim: android.animation.ValueAnimator? = null
    private val selfieBtns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private var selfieActions: List<Btn> = emptyList()
    private val selfieTop = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Ui.withAlpha(Ui.SURFACE, 245))
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(44), dp(16), dp(8))
            addView(selfieIcon, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(14) })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(selfieTitle); addView(selfieSub); addView(selfieInfo) }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(row, mlp())
        addView(photoWarnTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(16), dp(4), dp(16), dp(12)) })
        addView(stripeTop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(14)))
    }
    private val selfieLayer = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        val bottom = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.withAlpha(Ui.SURFACE, 245))
            addView(stripeBottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(14)))
            addView(selfieBtns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH.toInt() + 4))
                .apply { setMargins(dp(16), dp(14), dp(16), dp(30)) })
        }
        addView(selfieTop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(viewfinder, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(bottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    var selfieOpen = false
        private set
    private var photoCar = false

    /**
     * Tam yuvarlak köşeli büyük düğme (kart ve selfie). Zemin nötr cam; [icon] verilirse yazının
     * hemen soluna küçük, durum renginde ([color]) çizilir. Düğmenin kendisi renklenmez.
     */
    private fun roundButton(label: String, primary: Boolean, icon: Ico.Kind? = null, color: Int = 0,
                            maxSp: Int = 16, onTap: () -> Unit) = tv(Ui.Type.BUTTON, FG).apply {
        text = if (icon == null) label else SpannableString("  $label").apply {
            val d = Ui.icon(ctx, icon, iconTint(color), 18f, 2f)
            val align = if (Build.VERSION.SDK_INT >= 29) ImageSpan.ALIGN_CENTER else ImageSpan.ALIGN_BOTTOM
            setSpan(ImageSpan(d, align), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        contentDescription = label
        gravity = Gravity.CENTER
        maxLines = 1; setSingleLine(true)
        setPadding(dp(8), 0, dp(8), 0)
        setAutoSizeTextTypeUniformWithConfiguration(11, maxSp, 1, TypedValue.COMPLEX_UNIT_SP)
        background = Ui.pressable(ctx, fillFor(primary), 30f, EDGE)
        setOnClickListener { v -> press(v, label, onTap) }
    }

    /**
     * Fotoğraf panelini açar: ortası şeffaf pencere, altta kamera görünür.
     * [car] (başlıkta "Araç" geçiyorsa kendiliğinden): ARAÇ FOTOĞRAFI biçimi: büyük araç simgesi, amber dikkat
     * bantları, "SELFIE DEĞİL" başlığı ve nefes alan amber kadraj. Selfie'de yüz simgesi ve sakin mavi ton.
     */
    fun openSelfie(title: String, info: String, buttons: List<Btn>, car: Boolean = title.contains("Araç", true)) {
        selfieActions = buttons
        val wasCar = photoCar
        photoCar = car
        if (car) {
            selfieTitle.text = "ARAÇ FOTOĞRAFI — SELFIE DEĞİL"
            selfieTitle.setTextColor(Ui.WARNING)
            selfieSub.text = "Arka kamera · Plaka net görünsün · Aracın tamamı kadrajda"
            selfieIcon.setImageDrawable(Ico(Ico.Kind.CAR, Ui.WARNING, 2f))
            selfieIcon.background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.WARNING, 48)); cornerRadius = dpf(Ui.R_TILE + 6) }
            selfieTop.background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.SURFACE, 245)) }
        } else {
            selfieTitle.text = title
            selfieTitle.setTextColor(FG)
            selfieSub.text = "Ön kamera · Yüzün ortada"
            selfieIcon.setImageDrawable(Ico(Ico.Kind.FACE, Ui.ACCENT, 2f))
            selfieIcon.background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.ACCENT, 40)); cornerRadius = dpf(Ui.R_TILE + 6) }
        }
        selfieSub.setTextColor(if (car) FG else DIM)
        selfieInfo.text = info
        show(stripeTop, car); show(stripeBottom, car)
        viewfinder.car = car
        viewfinder.tone = if (photoWarnTv.visibility == View.VISIBLE) Ui.DANGER else if (car) Ui.WARNING else Ui.ACCENT
        viewfinder.invalidate()
        if (!selfieOpen) {
            selfieOpen = true
            selfieBtns.removeAllViews()
            buttons.forEachIndexed { i, b ->
                val v = roundButton(b.label, b.color == GREEN, b.icon, b.color, 18) { selfieActions.getOrNull(i)?.action?.invoke() }
                selfieBtns.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i > 0) marginStart = dp(Ui.TOUCH_GAP.toInt())
                })
            }
            root.setBackgroundColor(Color.TRANSPARENT)
            bgImage.visibility = View.GONE; scrim.visibility = View.GONE; content.visibility = View.GONE
            selfieLayer.visibility = View.VISIBLE
            selfieLayer.alpha = 0f
            selfieLayer.animate().alpha(1f).setDuration(Ui.Motion.BASE).setInterpolator(Ui.Motion.ease()).start()
        }
        if (car && (!wasCar || vfAnim == null)) breathe()
        if (!car) { vfAnim?.cancel(); vfAnim = null; viewfinder.glow = 0f }
    }

    /** Araç kadrajı üç kez yavaşça parlar, sonra sabit kalır. */
    private fun breathe() {
        vfAnim?.cancel()
        vfAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 700
            repeatCount = 5
            repeatMode = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.PathInterpolator(0.4f, 0f, 0.6f, 1f)
            addUpdateListener { viewfinder.glow = it.animatedValue as Float; viewfinder.invalidate() }
            start()
        }
    }

    fun setSelfieInfo(info: String) { selfieInfo.text = info }

    /**
     * Fotoğraf panelinde büyük kırmızı uyarı satırı (ör. "Bu bir selfie, araç fotoğrafı lazım"). null gizler.
     * Uyarı varken kadraj kırmızıya döner ve bir kez nefes alır.
     */
    fun setPhotoWarning(text: String?) {
        if (text.isNullOrBlank()) {
            photoWarnTv.visibility = View.GONE
            viewfinder.tone = if (photoCar) Ui.WARNING else Ui.ACCENT
            viewfinder.invalidate()
            return
        }
        val fresh = photoWarnTv.visibility != View.VISIBLE || photoWarnTv.text != text
        photoWarnTv.text = text
        photoWarnTv.visibility = View.VISIBLE
        viewfinder.tone = Ui.DANGER
        viewfinder.invalidate()
        if (fresh && selfieOpen) {
            photoWarnTv.alpha = 0f; photoWarnTv.translationY = -dpf(8f)
            photoWarnTv.animate().alpha(1f).translationY(0f).setDuration(Ui.Motion.BASE).setInterpolator(Ui.Motion.ease()).start()
            if (photoCar) breathe()
        }
    }

    fun closeSelfie() {
        if (!selfieOpen) return
        selfieOpen = false
        vfAnim?.cancel(); vfAnim = null
        viewfinder.glow = 0f
        photoWarnTv.visibility = View.GONE
        selfieLayer.visibility = View.GONE
        root.setBackgroundColor(BG_SOLID)
        show(bgImage, hasWallpaper); show(scrim, hasWallpaper)
        content.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------ kök ve kaydırma

    private var downX = 0f
    private var downY = 0f
    private var swipeArmed = false
    private var downOnEdge = false
    private var edgeLogAt = 0L

    /** Sistemin hareket kenarları (px): sol/sağ "geri", alt "ana ekran / son uygulamalar". */
    private var edgeL = 0; private var edgeR = 0; private var edgeB = 0
    private var insetsSig = ""

    /** Kaydırma tanındıysa true. Yalnız yatay kaydırma (Haritalar) var; kenarda başlayan dokunuş sistemindir. */
    private fun handleSwipe(dx: Float, dy: Float): Boolean {
        if (codeOpen || selfieOpen) return false
        if (downOnEdge) {
            val now = System.currentTimeMillis()
            if ((abs(dx) > dp(80) || abs(dy) > dp(80)) && now - edgeLogAt > 60_000) {
                edgeLogAt = now
                Recorder.log(ctx, "PERDE", "Kenardan başlayan kaydırma yok sayıldı (Android hareketi)")
            }
            return false
        }
        return when (CoverPlan.swipe(dx, dy, density, false)) {
            CoverPlan.Swipe.MAPS -> { Recorder.log(ctx, "PERDE", "Yatay kaydırma · Haritalar"); h.post { onSwipe() }; true }
            CoverPlan.Swipe.NONE -> false
        }
    }

    /**
     * Pencere kenar boşlukları: içerik durum çubuğunun ve gezinme çubuğunun altında kalmasın (eskiden alt satır
     * hareket çubuğunun üstüne çiziliyordu, oraya yapılan dokunuş Android'e gidiyordu). Hareket kenarları da saklanır.
     */
    private fun applyInsets(ins: android.view.WindowInsets) {
        var top = 0; var bottom = 0; var left = 0; var right = 0
        var gl = 0; var gr = 0; var gb = 0
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            top = bars.top; bottom = bars.bottom; left = bars.left; right = bars.right
            val g = ins.getInsets(android.view.WindowInsets.Type.systemGestures())
            gl = g.left; gr = g.right; gb = g.bottom
        } else {
            @Suppress("DEPRECATION")
            run { top = ins.systemWindowInsetTop; bottom = ins.systemWindowInsetBottom; left = ins.systemWindowInsetLeft; right = ins.systemWindowInsetRight }
            if (Build.VERSION.SDK_INT >= 29) { @Suppress("DEPRECATION") val g = ins.systemGestureInsets; gl = g.left; gr = g.right; gb = g.bottom }
        }
        if (bottom == 0) bottom = navBarFallback()
        edgeL = gl; edgeR = gr; edgeB = maxOf(gb, bottom)
        content.setPadding(maxOf(dp(16), left + dp(8)), maxOf(dp(44), top + dp(8)),
            maxOf(dp(16), right + dp(8)), maxOf(dp(8), bottom + dp(8)))
        val sig = "$top|$bottom|$left|$right|$gl|$gr|$gb"
        if (sig != insetsSig) {
            insetsSig = sig
            Recorder.log(ctx, "PERDE", "Kenar boşlukları: alt ${(bottom / density).toInt()} dp, " +
                "hareket kenarı sol ${(gl / density).toInt()} / sağ ${(gr / density).toInt()} / alt ${(edgeB / density).toInt()} dp")
            // Yerleşim kullanılabilir boya göre seçilir: kenar boşluğu değişince yeniden bak
            h.post { if (root.width > 0) applyLayout(root.width, root.height) }
        }
    }

    /** Sistem kenar boşluğu bildirmezse gezinme çubuğunun kaynak yüksekliği (eski sürümler). */
    private fun navBarFallback(): Int = try {
        val id = ctx.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
    } catch (_: Throwable) { 0 }

    // ------------------------------------------------------------ yerleşim (ekran boyu)

    private var plan = CoverPlan.layout(393f, 852f)
    private var planKey = ""
    private var lastState: State? = null
    private var lastIdle = true

    /** Ekran boyu değişti (ilk açılış, döndürme): sütunlar, yazışma satır sayısı, haftalık çubuklar. */
    private fun applyLayout(wPx: Int, hPx: Int) {
        if (wPx <= 0 || hPx <= 0) return
        // Ekranın tamamı değil, durum ve gezinme çubuğu düşülmüş kullanılabilir boy (eşikler 44+8 dp boşlukla ölçüldü)
        val usable = hPx - maxOf(0, content.paddingTop + content.paddingBottom - dp(52))
        val p = CoverPlan.layout(wPx / density, usable / density)
        val key = "$p"
        if (key == planKey) return
        planKey = key
        plan = p
        dockFitTight = false; sideTodayOff = false; fitKey = ""
        // Bugün şeridi: yatayda yan sütunun üstünde (eylem yuvasının üstündeki boşluk), dikeyde bilgi sütununun altında
        (todayStrip.parent as? android.view.ViewGroup)?.removeView(todayStrip)
        if (p.landscape) sideCol.addView(todayStrip, 0, mlp(bottom = 4)) else mainCol.addView(todayStrip, mlp(top = 10))
        if (p.landscape) {
            content.orientation = LinearLayout.HORIZONTAL
            mainCol.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.15f)
            sideCol.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(16) }
        } else {
            content.orientation = LinearLayout.VERTICAL
            mainCol.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            sideCol.layoutParams = mlp()
        }
        setCompact(!lastIdle)
        Recorder.log(ctx, "PERDE", "Yerleşim: ${if (p.landscape) "yatay (eylemler sağda)" else "dikey"} · " +
            "${(wPx / density).toInt()}x${(hPx / density).toInt()} dp (kullanılabilir ${(usable / density).toInt()} dp) · " +
            "saat, yazışma satırı ve Bugün yeri ölçülen boya göre")
        lastButtonsSig = "-"     // eylem ölçüleri (kısa ekranda 64 dp) yeniden kurulsun
        lastState?.let { lastSig = ""; render(it) }
    }

    private fun todayPlaceName(t: CoverPlan.Today) = when (t) {
        CoverPlan.Today.STRIP -> "sabit şerit"
        CoverPlan.Today.SIDE -> "yan sütunda şerit"
        CoverPlan.Today.HEADER -> "başlıkta tek satır"
    }

    /** Bugün şeridi ekranın içinde mi (Hata Denetçisi için: değişince kayda yazılır). */
    private var todayFit: Boolean? = null

    private fun checkTodayFit() {
        if (!isShown || codeOpen || selfieOpen || todayStrip.visibility != View.VISIBLE || root.height <= 0) return
        val a = IntArray(2); val r = IntArray(2)
        todayStrip.getLocationInWindow(a); root.getLocationInWindow(r)
        val top = a[1] - r[1]; val bottom = top + todayStrip.height
        val ok = top >= 0 && bottom <= root.height - content.paddingBottom + dp(1) && todayStrip.height > 0
        if (ok != todayFit) {
            todayFit = ok
            Recorder.log(ctx, "PERDE", if (ok) "Bugün şeridi tam görünür (${(todayStrip.height / density).toInt()} dp)"
                else "UYARI: Bugün şeridi ekrana sığmıyor (üst ${(top / density).toInt()} dp, alt ${(bottom / density).toInt()} / ${(root.height / density).toInt()} dp)")
        }
    }

    /** Çizim testleri için perdenin kök görünümü (pencereye eklemeden ölçülüp çizilir). */
    internal val rootForTest: View get() = root
    internal val todayForTest: View get() = todayStrip
    internal val chatForTest: View get() = chatBox
    internal val martiForTest: View get() = martiBtn
    internal val todayHeadForTest: View get() = todayHeadTv
    internal val cardsForTest: View get() = scroll
    internal val headerForTest: View get() = header
    internal val clockForTest: View get() = clockTv
    internal val dateForTest: TextView get() = dateTv
    internal val weatherForTest: TextView get() = weatherTv
    internal val clockLevelForTest: Int get() = clockLevel

    // ------------------------------------------------------------ sığdırma (ölçülen boya göre)

    // render'ın istediği: haftalık çubuk, brüt satırı, Bugün şeridi; yazışmada kaç satır var
    private var wantWeek = false
    private var wantGross = false
    private var wantStrip = true
    private var chatCount = 0
    /** Ölçümün seçtiği ayar ([CoverPlan.shrink] adımları). */
    private var fit = CoverPlan.Fit(false, 4, CoverPlan.CLOCK_FULL, false)
    private var fitKey = ""
    private var fitLogSig = ""
    /** Dikeyde bilgi sütununa yer kalmadıysa eylem yuvası 64 dp'ye iner (en az dokunma ölçüsü). */
    private var dockFitTight = false
    /** Yatayda yan sütun taşıyorsa Bugün şeridi saatin yanına iner. */
    private var sideTodayOff = false

    /** Seçili sığdırma ayarını görünümlere uygular (yalnız değişen görünüm yeniden ölçülür). */
    private fun applyFit() {
        applyClockLevel(fit.clock)
        if (codeOpen) return
        show(weekBars, wantWeek && !fit.weekOff)
        show(todayGrossTv, wantGross && !fit.weekOff)
        val cap = fit.chatCap.coerceAtLeast(1)
        chatRows.forEachIndexed { i, r -> if (i < chatCount) show(r.box, i >= chatCount - cap) }
        val head = fit.todayHead || sideTodayOff
        show(todayStrip, wantStrip && !head)
        show(todayHeadTv, wantStrip && head && todayHeadTv.text.isNotEmpty())
    }

    /**
     * Bilgi sütununun ölçümü: başlık (saat, tarih, hava) ilk çocuk ve tam boyda kalır. Kart listesi (para / karar)
     * [CoverPlan.FIT_CARDS_DP] kadar yer bulamazsa sırayla haftalık çubuk, yazışma satırları, saat boyu ve Bugün
     * şeridi küçülür. Ekran boyuna değil o an ölçülen gerçek boya bakar (durum çubuğu, gezinme çubuğu, yazı ölçeği,
     * geri bildirim satırı, açılan "Diğer" hepsi hesaba girer). Aynı girdiyle tekrar hesaplanmaz.
     */
    private fun fitMain(col: FitColumn, ws: Int, hs: Int) {
        if (View.MeasureSpec.getMode(hs) == View.MeasureSpec.UNSPECIFIED) { col.measureNow(ws, hs); return }
        val key = listOf(View.MeasureSpec.getSize(ws), View.MeasureSpec.getSize(hs), lastSig, codeOpen, wantClock,
            chatCount, wantWeek, wantGross, wantStrip, sideTodayOff, dateTv.text, weatherTv.visibility, weatherTv.text,
            rainTv.text, todayHeadTv.text, ctx.resources.configuration.fontScale).joinToString("|")
        if (key == fitKey) { col.measureNow(ws, hs); return }
        fitKey = key
        var f = CoverPlan.Fit(false, chatRows.size, wantClock, false)
        fit = f; applyFit(); col.measureNow(ws, hs)
        var guard = 0
        while (!cardsFit() && guard++ < 12) {
            f = CoverPlan.shrink(f, wantWeek && !codeOpen, if (codeOpen) 0 else chatCount,
                wantStrip && !plan.landscape && !codeOpen && todayHeadTv.text.isNotEmpty()) ?: break
            fit = f; applyFit(); col.measureNow(ws, hs)
        }
        logFit(View.MeasureSpec.getSize(hs))
    }

    /** Kart listesi istenen boyu buldu mu (içerik kısaysa içerik kadarı yeter). */
    private fun cardsFit(): Boolean =
        scroll.measuredHeight >= minOf(cardBox.measuredHeight, dp(CoverPlan.FIT_CARDS_DP.toInt()))

    /** İçerik ölçümü: eylem yuvası bilgi sütununu başlığın altına ezmesin; yatayda yan sütun taşmasın. */
    private fun fitContent(col: FitColumn, ws: Int, hs: Int) {
        col.measureNow(ws, hs)
        if (View.MeasureSpec.getMode(hs) == View.MeasureSpec.UNSPECIFIED || codeOpen || selfieOpen) return
        val before = "$dockFitTight|$sideTodayOff"
        if (!plan.landscape) {
            if (!dockFitTight && !plan.tightDock && mainCol.measuredHeight < dp(MAIN_MIN_DP)) {
                dockFitTight = true; applyDockSize(); col.measureNow(ws, hs)
            }
        } else if (!sideTodayOff) {
            val room = View.MeasureSpec.getSize(hs) - col.paddingTop - col.paddingBottom
            if (!dockFitTight && !plan.tightDock && sideOverflow(room) > 0) { dockFitTight = true; applyDockSize() }
            if (sideOverflow(room) > 0 && todayStrip.visibility == View.VISIBLE && todayHeadTv.text.isNotEmpty()) {
                sideTodayOff = true; applyFit()
            }
            col.measureNow(ws, hs)   // deneme ölçümünden sonra gerçek ölçü
        }
        if ("$dockFitTight|$sideTodayOff" != before) Recorder.log(ctx, "PERDE", "Yer dar: " +
            listOfNotNull(if (dockFitTight) "eylem yuvası 64 dp" else null, if (sideTodayOff) "Bugün saatin yanında" else null)
                .joinToString(" · ") + " (bilgi sütunu ${(mainCol.measuredHeight / density).toInt()} dp)")
    }

    /**
     * Yan sütunun içeriği ayrılan boyu ne kadar aşıyor (piksel; 0 ya da eksi: sığıyor). Sütun sınırsız boyla
     * yeniden ölçülür (sınırlı ölçümde taşan çocuk zaten kırpılmış görünür); ardından içerik yeniden ölçülmeli.
     */
    private fun sideOverflow(room: Int): Int {
        sideCol.measure(View.MeasureSpec.makeMeasureSpec(sideCol.measuredWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        var sum = sideCol.paddingTop + sideCol.paddingBottom
        for (i in 0 until sideCol.childCount) {
            val c = sideCol.getChildAt(i)
            if (c.visibility == View.GONE) continue
            val p = c.layoutParams as LinearLayout.LayoutParams
            sum += c.measuredHeight + p.topMargin + p.bottomMargin
        }
        return sum - room
    }

    private fun dockTight() = plan.tightDock || dockFitTight

    /** Eylem yuvasının yüksekliklerini yeniden kurmadan günceller (asıl eylem 80→64, karolar 76→64 dp). */
    private fun applyDockSize() {
        fun setH(v: View, hPx: Int) { val p = v.layoutParams; if (p != null && p.height != hPx) { p.height = hPx; v.layoutParams = p } }
        val heroH = dp((if (dockTight()) Ui.TOUCH else Ui.TOUCH_L).toInt())
        for (i in 0 until heroBtnBox.childCount) setH(heroBtnBox.getChildAt(i), heroH)
        val tileH = dp((if (dockTight()) Ui.TOUCH else 76f).toInt())
        for (i in 0 until tileBox.childCount) (tileBox.getChildAt(i) as? android.view.ViewGroup)?.let { row ->
            for (j in 0 until row.childCount) row.getChildAt(j).let { setH(it, tileH); (it as? LinearLayout)?.let { t -> styleTile(t, dockTight()) } }
        }
    }

    private fun clockName(l: Int) = when (l) { CoverPlan.CLOCK_FULL -> "tam"; CoverPlan.CLOCK_COMPACT -> "kompakt"; else -> "sıkı" }

    /** Sığdırma ayarı değişince kayda yazılır (Hata Denetçisi saatin/başlığın hangi boyda kaldığını görür). */
    private fun logFit(availPx: Int) {
        val shown = minOf(chatCount, fit.chatCap.coerceAtLeast(1))
        val sig = "$fit|$chatCount|$codeOpen"
        if (sig == fitLogSig) return
        val first = fitLogSig.isEmpty()
        fitLogSig = sig
        if (first && fit.clock == wantClock && shown == chatCount && !fit.todayHead && !fit.weekOff) {
            Recorder.log(ctx, "PERDE", "Başlık: saat ${clockName(fit.clock)} · tarih · hava ${if (weatherTv.visibility == View.VISIBLE) "var" else "yok"} · sığdırma gerekmedi")
            return
        }
        Recorder.log(ctx, "PERDE", "Başlık: saat ${clockName(fit.clock)}${if (fit.clock > wantClock) " (yer dar, küçültüldü)" else ""} · " +
            "tarih · hava ${if (weatherTv.visibility == View.VISIBLE) "var" else "yok"} · yazışma $shown/$chatCount satır · " +
            "haftalık ${if (wantWeek && !fit.weekOff) "var" else "yok"} · Bugün ${if (fit.todayHead) "saatin yanında" else "şeritte"} · " +
            "kart alanı ${(scroll.measuredHeight / density).toInt()} dp (bilgi sütunu ${(availPx / density).toInt()} dp)")
    }

    /** Başlık (saat + tarih) ekranda ve tam boyda mı: değişince kayda yazılır. */
    private var headerFit: Boolean? = null

    private fun checkHeaderFit() {
        if (!isShown || selfieOpen || root.height <= 0) return
        val a = IntArray(2); val r = IntArray(2)
        header.getLocationInWindow(a); root.getLocationInWindow(r)
        val top = a[1] - r[1]
        val ok = top >= 0 && clockTv.height > 0 && dateTv.height > 0 && header.bottom <= mainCol.height + dp(1) &&
            top + header.height <= root.height
        if (ok != headerFit) {
            headerFit = ok
            Recorder.log(ctx, "PERDE", if (ok) "Başlık tam görünür: saat (${clockName(clockLevel)}) · tarih" +
                (if (weatherTv.visibility == View.VISIBLE) " · hava" else "") + " (${(header.height / density).toInt()} dp)"
                else "UYARI: başlık ezildi (üst ${(top / density).toInt()} dp, görünen ${(minOf(header.height, mainCol.height - header.top) / density).toInt()} / ${(header.height / density).toInt()} dp)")
        }
    }

    private val root: FrameLayout = object : FrameLayout(ctx) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    swipeArmed = true
                    downOnEdge = CoverPlan.startsOnSystemEdge(e.x, e.y, width, height, edgeL, edgeR, edgeB,
                        dp(CoverPlan.EDGE_FALLBACK_DP.toInt()))
                }
                MotionEvent.ACTION_UP -> {
                    val armed = swipeArmed
                    swipeArmed = false
                    if (armed && handleSwipe(e.rawX - downX, e.rawY - downY)) {
                        // Kaydırma bir düğmenin üstünde bittiyse o düğme basılmış sayılmasın
                        val cancel = MotionEvent.obtain(e)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> swipeArmed = false
            }
            return super.dispatchTouchEvent(e)
        }

        override fun onSizeChanged(w: Int, hh: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, hh, ow, oh)
            h.post { applyLayout(w, hh) }
        }
    }.apply {
        setBackgroundColor(BG_SOLID)
        addView(bgImage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(selfieLayer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        isClickable = true   // altına dokunuş geçmesin
        setOnApplyWindowInsetsListener { _, ins -> applyInsets(ins); ins }
        viewTreeObserver.addOnGlobalLayoutListener { checkTodayFit(); checkHeaderFit() }
    }

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        // Üstteki bildirim şeridi (kamera çentiği alanı) dahil bütün ekran kaplansın
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) { fitInsetsTypes = 0; fitInsetsSides = 0 }
    }

    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            if (isShown) h.postDelayed(this, 10_000)
        }
    }

    init {
        regroup()
        loadBackground()
        applyClockLevel(CoverPlan.CLOCK_FULL)
    }

    private var lastWeatherKey = ""

    private fun updateClock() {
        val now = Date()
        clockTv.text = clockFmt.format(now)
        dateTv.text = dateFmt.format(now)
        val w = Weather.now
        if (w != null) {
            if (w.icon != lastWeatherKey) {
                lastWeatherKey = w.icon
                weatherTv.setCompoundDrawablesRelative(Ui.icon(ctx, Ui.weatherKind(w.icon), DIM, 15f, 1.8f), null, null, null)
                weatherTv.compoundDrawablePadding = dp(5)
            }
            weatherTv.text = "${w.tempC}° ${w.label}"
            weatherTv.visibility = View.VISIBLE
            val rain = listOf(w.rainLine, w.rainNext).filter { it.isNotBlank() }.joinToString("\n")
            rainTv.text = rain
            show(rainTv, rain.isNotBlank())
        } else {
            weatherTv.visibility = View.GONE
            rainTv.visibility = View.GONE
        }
    }

    /**
     * Kullanıcının seçtiği resim (Ayarlar → Perde), yoksa düz koyu zemin.
     * Resim bir kez çözülür; dosya yolu ya da değişme zamanı değişmedikçe yeniden okunmaz.
     */
    fun loadBackground() {
        try {
            val chosen = Prefs(ctx).coverWallpaper
            val f = if (chosen.isNotBlank()) File(chosen) else File(ctx.filesDir, BG_FILE)
            val key = if (f.exists()) f.path + "|" + f.lastModified() + "|" + f.length() else ""
            if (key == bgKey) return
            bgKey = key
            val bmp: Bitmap? = if (key.isEmpty()) null else decodeWallpaper(f)
            hasWallpaper = bmp != null
            bgImage.setImageBitmap(bmp)
        } catch (_: Throwable) {
            hasWallpaper = false
            try { bgImage.setImageBitmap(null) } catch (_: Throwable) {}
        }
        if (!selfieOpen) { show(bgImage, hasWallpaper); show(scrim, hasWallpaper) }
    }

    private fun decodeWallpaper(f: File): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) null else {
            var s = 1
            while (maxOf(o.outWidth, o.outHeight) / s > 2048) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        }
    } catch (_: Throwable) { null }

    // ------------------------------------------------------------ göster / gizle

    fun show() {
        if (isShown) return
        try {
            loadBackground()
            wm.addView(root, lp)
            isShown = true
            shownAt = System.currentTimeMillis()
            todayFit = null
            root.requestApplyInsets()
            Recorder.log(ctx, "PERDE", "Gösterildi · Geri düğmesi üstte · yazışma ${if (chatBox.visibility == View.VISIBLE) "görünür" else "yok"}")
            h.removeCallbacks(clockTick)
            h.post(clockTick)
        } catch (e: Exception) {
            Recorder.log(ctx, "PERDE", "Gösterilemedi: ${e.message}")
        }
    }

    fun hide() {
        if (!isShown) return
        try { wm.removeView(root) } catch (_: Exception) {}
        isShown = false
        h.removeCallbacks(clockTick)
    }

    // ------------------------------------------------------------ çizim

    private fun btnSig(l: List<Btn>) = l.joinToString(",") { it.label + it.color }

    private fun sigOf(s: State) = listOf(
        s.caption, s.big, s.bigColor.toString(), s.lines.joinToString("¦"), s.note, s.today, s.extra,
        s.pay, s.payColor.toString(), btnSig(s.cardButtons), btnSig(s.shortcuts),
        s.chat.joinToString("¦"), s.headNote, s.verdict, s.idle.toString(),
    ).joinToString("|")


    fun render(s: State) {
        updateClock()
        if (selfieOpen) return
        cardActions = s.cardButtons
        shortcutActions = s.shortcuts
        lastState = s
        if (codeOpen) return

        // Bugün: net (brüt − gider) ve günün saatlik neti (net ÷ çalışılan süre)
        val t = totals
        val todayTitle: String
        val todayBody: String
        val todayNote: String
        val todayGross: String
        if (t != null) {
            todayTitle = "${money(t.net)} net"
            todayBody = listOfNotNull(
                listOfNotNull("${t.jobsDone} iş", if (t.onlineMin > 0) "${money(t.netPerHour)}/sa" else null).joinToString(" · "),
                week?.let { "Hafta ${money(it.net)}" },
            ).joinToString("\n")
            todayGross = "brüt ${money(t.gross)}" + (if (t.cost > 0) " · gider −${money(t.cost)}" else "")
            todayNote = if (t.onlineMin > 0) "${t.onlineMin / 60} sa ${t.onlineMin % 60} dk" else ""
        } else {
            todayTitle = s.today.ifBlank { "Henüz kayıt yok" }
            todayBody = ""
            todayGross = ""
            todayNote = ""
        }

        // Teklif: kabul edilirse saatlik net ne olur (iki yanı da yakıt düşülmüş net)
        val on = s.offerNet
        val om = s.offerMin
        val proj = if (s.verdict.isNotBlank() && t != null && t.onlineMin > 0 && on != null && om != null && om > 0) {
            val after = (t.net + on) / ((t.onlineMin + om) / 60.0)
            deltaUp = after >= t.netPerHour; deltaAfter = after
            "Kabul edersen saatlik netin ${money(t.netPerHour)} → ${money(after)}"
        } else ""

        if (proj.isBlank()) deltaUp = null
        val sig = sigOf(s) + "|" + s.glance + "|" + weekDays + "|" + target + "|" + todayTitle + "|" + todayBody + "|" + todayNote + "|" + proj + "|" + planKey
        if (sig == lastSig) return
        lastSig = sig
        if (dockFitTight || sideTodayOff) { dockFitTight = false; sideTodayOff = false; applyDockSize() }  // yeni durumda yeniden ölçülür

        lastIdle = s.idle
        setCompact(!s.idle)
        val offer = s.verdict.isNotBlank()

        // Ana kart: durumun rengi başlıkta ve kartın kenarında (bekleme: Müsait yeşil / Meşgul amber; iş: mavi)
        val tone = statusTone(s)
        mainC.label.text = s.caption.uppercase(tr)
        mainC.label.setTextColor(soft(tone))
        mainC.note.text = s.headNote
        mainC.note.setTextColor(if (offer) SOFT_AMBER else FG)
        val g = if (offer) s.glance else null
        if (g != null) renderGlance(g, s, proj)
        show(offerBox, g != null)
        if (offer && g == null) {
            val txt = s.big + "  " + s.verdict
            val sp = SpannableString(txt)
            sp.setSpan(RelativeSizeSpan(0.53f), s.big.length, txt.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(ForegroundColorSpan(soft(s.bigColor)), s.big.length, txt.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            Ui.style(bigTv, Ui.Type.FIGURE_L, FG)
            bigTv.text = sp
        } else {
            Ui.style(bigTv, Ui.Type.HEADING, if (s.bigColor != FG) soft(s.bigColor) else FG)
            bigTv.text = s.big
        }
        // Para: işin tutarı satırdan büyük rakama taşınır; beklerken günün neti
        val fareLine = if (offer) null else s.lines.firstOrNull { it.startsWith("Tutar:") }
        val restLines = s.lines.filter { it != fareLine }
        when {
            fareLine != null -> { moneyTv.text = fareLine.removePrefix("Tutar:").trim(); moneyCap.text = "iş tutarı" }
            s.idle && t != null -> { moneyTv.text = money(t.net); moneyCap.text = "bugün net" }
            else -> { moneyTv.text = ""; moneyCap.text = "" }
        }
        moneyTv.setTextColor(if (s.idle && t != null && t.net < 0) SOFT_RED else FG)
        show(moneyCol, moneyTv.text.isNotBlank() && g == null)
        if (g == null && !offer) {
            Ui.style(bigTv, Ui.Type.TITLE, if (s.bigColor != FG) soft(s.bigColor) else FG)
            bigTv.textSize = 30f
        }
        show(bigTv, s.big.isNotBlank() && g == null)
        show(heroRow, g == null && (s.big.isNotBlank() || moneyTv.text.isNotBlank()))
        linesTv.text = restLines.joinToString("\n")
        show(linesTv, restLines.isNotEmpty())
        projTv.text = proj
        show(projTv, proj.isNotBlank() && g == null)
        payTv.text = s.pay
        payTv.setTextColor(if (s.payColor != FG) soft(s.payColor) else FG)
        show(payTv, s.pay.isNotBlank())
        noteTv.text = s.note
        show(noteTv, s.note.isNotBlank())
        mainCard.visibility = View.VISIBLE

        // Yazışma (sabit alan)
        renderChat(s.chat)

        // Bugün (sabit şerit: kaydırılmaz, kaymaz)
        todayLabelTv.text = if (todayNote.isBlank()) "BUGÜN" else "BUGÜN · $todayNote"
        todayTitleTv.text = todayTitle
        todayTitleTv.setTextColor(if (t != null && t.net < 0) SOFT_RED else FG)
        if (t == null) Ui.style(todayTitleTv, Ui.Type.STRONG, FG) else Ui.style(todayTitleTv, Ui.Type.FIGURE_M, if (t.net < 0) SOFT_RED else FG)
        todayBodyTv.text = todayBody
        show(todayBodyTv, todayBody.isNotBlank())
        // Haftalık çubuk ve brüt satırı beklerken istenir; sığıp sığmadığına ölçüm karar verir
        val roomy = s.idle && !plan.landscape
        todayGrossTv.text = todayGross
        wantGross = roomy && todayGross.isNotBlank()
        // Hedef halkası ve haftanın gün gün neti
        val tgt = target
        val ringOn = t != null && tgt > 0
        if (t != null && ringOn) {
            val p = (t.net / tgt).toFloat()
            todayRing.set(p, if (p >= 1f) SOFT_GREEN else Ui.withAlpha(Ui.SUCCESS, 220))
            todayPctTv.text = "%${(p * 100).toInt().coerceIn(0, 999)}"
        }
        show(todayRingBox, ringOn)
        val wd = weekDays
        if (roomy && wd.size == 7 && wd.any { it != null && it != 0.0 }) {
            val todayIdx = (java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
            weekBars.set(wd.map { it ?: 0.0 }, listOf("P", "S", "Ç", "P", "C", "C", "P"), todayIdx)
            wantWeek = true
        } else wantWeek = false
        // Yeri: dikeyde bilgi sütununda, yatayda yan sütunda şerit. Yer yetmezse ölçüm saatin yanına indirir.
        val place = if (plan.landscape) CoverPlan.Today.SIDE else CoverPlan.Today.STRIP
        todayHeadTv.text = if (t != null) SpannableString(money(t.net) + "\nbugün net").apply {
            val from = length - "bugün net".length
            setSpan(RelativeSizeSpan(0.7f), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(DIM), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else ""
        todayHeadTv.setTextColor(if (t != null && t.net < 0) SOFT_RED else FG)
        wantStrip = true
        applyFit()
        if (place != lastTodayPlace) {
            lastTodayPlace = place
            todayFit = null
            Recorder.log(ctx, "PERDE", "Bugün görünür: ${todayPlaceName(place)} (${if (s.idle) "beklemede" else "iş/teklif"})")
        }

        // Sıradaki iş, reddedilen aramalar
        extraTv.text = s.extra
        show(extraCard, s.extra.isNotBlank())

        val newButtons = btnSig(s.shortcuts) + "#" + btnSig(s.cardButtons) + "#" + offer
        if (newButtons != lastButtonsSig) { lastButtonsSig = newButtons; rebuildButtons(s, offer) }
        regroup()
        // Kartın kenarı durumun renginde (göz ucuyla da görülür); teklifte kalın
        mainCard.background = GradientDrawable().apply {
            setColor(CARD); setStroke(dp(if (g != null) 3 else 2), Ui.withAlpha(soft(tone), if (g != null) 255 else 150))
            cornerRadius = dpf(30f)
        }
        // Durum değiştiyse (bekleme → teklif → yolcuya → yolculuk) ana kart ve eylem yuvası yumuşakça yerine kayar
        val kind = when { offer -> "teklif"; s.cancelPicking -> "iptal"; s.idle -> "bekleme"; else -> s.caption }
        if (kind != lastKind) {
            val first = lastKind.isEmpty()
            lastKind = kind
            // Liste başa döner: ana kartın üstü (para / karar) hep görünür. Bugün şeridi ve yazışma sabit, kaymaz.
            scroll.scrollTo(0, 0)
            if (!first && isShown) listOf(mainCard, dock).forEachIndexed { i, v ->
                v.animate().cancel()
                v.alpha = 0f; v.translationY = dpf(18f)
                v.animate().alpha(1f).translationY(0f).setStartDelay(i * 40L)
                    .setDuration(Ui.Motion.BASE).setInterpolator(Ui.Motion.ease()).start()
            }
        }
    }

    private var lastKind = ""

    private var lastTodayPlace: CoverPlan.Today? = null
    private var chatPrev: List<String> = emptyList()
    private var chatAnim: android.animation.ValueAnimator? = null

    /**
     * Yolcuyla yazışma: son birkaç mesaj, en yenisi altta. Yolcu satırı parlak, "Sen" satırı soluk; kim yazdı solda.
     * Yolcudan yeni mesaj gelince alanın kenarı kısa bir an mavi yanar ve yeni satır yerine oturur.
     * Kayda yalnız görünürlük ve satır sayısı yazılır, mesajın kendisi yazılmaz.
     */
    private fun renderChat(raw: List<String>) {
        // En çok 4 satır; kaçının görüneceğine ölçüm karar verir (eskisi gibi en yenisi altta, eskiler önce gider)
        val lines = CoverPlan.chatLines(raw, chatRows.size)
        chatCount = lines.size
        chatRows.forEachIndexed { i, r ->
            val l = lines.getOrNull(i)
            if (l == null) { r.box.visibility = View.GONE; return@forEachIndexed }
            r.box.visibility = View.VISIBLE
            r.who.text = l.who.ifBlank { "·" }
            r.who.setTextColor(if (l.mine) FAINT else Ui.ACCENT)
            r.text.text = l.text
            r.text.setTextColor(if (l.mine) DIM else FG)
        }
        val on = lines.isNotEmpty()
        val was = chatBox.visibility == View.VISIBLE
        if (on != was) {
            show(chatBox, on)
            Recorder.log(ctx, "PERDE", if (on) "Yazışma alanı görünür · ${lines.size} satır " +
                "(yolcu ${lines.count { !it.mine }}, sen ${lines.count { it.mine }})" else "Yazışma alanı gizlendi")
        }
        if (on && CoverPlan.newPassengerMessage(chatPrev, raw)) {
            flashChat(lines.size - 1)
            Recorder.log(ctx, "PERDE", "Yazışma: yeni yolcu mesajı vurgulandı · ${lines.size} satır görünür")
        }
        chatPrev = raw
    }

    /** Yeni yolcu mesajı: kenar mavi yanıp söner (bir kez) ve son satır aşağıdan yerine oturur. */
    private fun flashChat(lastIdx: Int) {
        if (!isShown) return
        chatAnim?.cancel()
        val ev = android.animation.ArgbEvaluator()
        val hot = Ui.withAlpha(Ui.ACCENT, 230)
        val hotFill = Ui.withAlpha(Ui.blend(Ui.SURFACE, Ui.ACCENT, 0.18f), 220)
        chatAnim = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = Ui.Motion.MORPH
            startDelay = Ui.Motion.FAST
            interpolator = Ui.Motion.ease()
            addUpdateListener {
                val f = it.animatedValue as Float
                chatBg.setStroke(dp(if (f > 0.5f) 2 else 1), ev.evaluate(f, EDGE, hot) as Int)
                chatBg.setColor(ev.evaluate(f, CARD, hotFill) as Int)
            }
            start()
        }
        chatBg.setStroke(dp(2), hot); chatBg.setColor(hotFill)
        chatRows.getOrNull(lastIdx)?.box?.let { v ->
            v.animate().cancel()
            v.alpha = 0f; v.translationY = dpf(10f)
            v.animate().alpha(1f).translationY(0f).setDuration(Ui.Motion.BASE).setInterpolator(Ui.Motion.ease()).start()
        }
    }

    /** Ana kartın durum rengi. */
    private fun statusTone(s: State): Int = when {
        s.glance != null -> levelColor(s.glance.level)
        s.verdict.isNotBlank() -> s.bigColor
        s.cancelPicking -> RED
        s.idle && s.big.startsWith("Müsait") -> GREEN
        s.idle && s.big.startsWith("Meşgul") -> YELLOW
        s.idle -> Ui.FAINT
        else -> BLUE
    }

    private fun levelColor(l: Verdict.Level) = when (l) {
        Verdict.Level.GOOD -> GREEN
        Verdict.Level.OK -> YELLOW
        Verdict.Level.BAD -> RED
    }

    /** Saatlik nete etkisi: cümle yerine ok ve yeni değer. */
    private var deltaUp: Boolean? = null
    private var deltaAfter = 0.0

    private fun renderGlance(g: OfferGlance, s: State, proj: String) {
        val col = levelColor(g.level)
        val tone = soft(col)
        val icon = when (g.level) {
            Verdict.Level.GOOD -> Ico.Kind.CHECK
            Verdict.Level.OK -> Ico.Kind.ALERT
            Verdict.Level.BAD -> Ico.Kind.CLOSE
        }
        verdictMark.setImageDrawable(Ui.icon(ctx, icon, tone, 30f, 2.6f))
        verdictMark.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.withAlpha(col, 60)) }
        verdictMark.contentDescription = s.verdict
        heroTv.text = money(g.netTl)
        heroTv.setTextColor(if (g.netTl < 0) SOFT_RED else FG)
        verdictTv.text = if (g.multiStop) "Çoklu durak · kararı sen ver" else "${s.verdict} · net"
        verdictTv.setTextColor(tone)
        // Saatlik nete etkisi
        if (deltaUp != null && proj.isNotBlank()) {
            deltaTv.text = (if (deltaUp == true) "↑ " else "↓ ") + money(deltaAfter) + "/sa"
            deltaTv.setTextColor(if (deltaUp == true) SOFT_GREEN else SOFT_RED)
            deltaTv.visibility = View.VISIBLE
        } else deltaTv.visibility = View.GONE
        fareTv.text = listOfNotNull(
            "ücret ${money(g.fareTl)}",
            (if (g.multiStop) "en az " else "") + Verdict.fmtKm(g.km) + " km" + (if (g.kmAdjusted) " (GPS'e göre)" else ""),
        ).joinToString(" · ")
        scaleBar.set(g.netPerKm, g.minNetPerKm, g.goodNetPerKm)
        scaleTv.text = "${Math.round(g.netPerKm)} ₺/km"
        val pk = g.pickupKm ?: 0.0; val tk = g.tripKm ?: 0.0
        if (pk + tk > 0) {
            legBar.set(pk.toFloat() to (if (g.pickupFar) WARNING_SOFT else Ui.withAlpha(Ui.FG, 90)), tk.toFloat() to Ui.withAlpha(Ui.ACCENT, 200))
            legTv.text = (if (g.pickupKm != null) "yolcuya ${Verdict.fmtKm(pk)} km" + (if (g.pickupFar) " · uzak" else "") + " · " else "") +
                "yolculuk ${Verdict.fmtKm(tk)} km"
            legTv.setTextColor(if (g.pickupFar) SOFT_AMBER else DIM)
            legBar.visibility = View.VISIBLE; legTv.visibility = View.VISIBLE
        } else { legBar.visibility = View.GONE; legTv.visibility = View.GONE }
        val cd = g.countdown
        if (cd != null) {
            countBar.set(cd.coerceIn(0f, 1f) to tone, (1f - cd.coerceIn(0f, 1f)) to Ui.SURFACE3)
            countBar.visibility = View.VISIBLE
        } else countBar.visibility = View.GONE
    }

    /** Seyrek kullanılan, ana sıraya çıkmayan eylem: iptal, Meşgul ol, nakit "geri al". */
    private fun isRare(b: Btn): Boolean {
        val l = b.label.lowercase(tr)
        return l.contains("iptal") || l.startsWith("meşgul") || l.contains("geri al")
    }

    /** Ana eylemlerin sırası: asıl (yeşil) iş, ödeme, yol/arama, harita. Aynı sıradakiler servisin sırasını korur. */
    private fun rank(b: Btn): Int = when {
        b.color == GREEN -> 0
        b.icon == Ico.Kind.CASH -> 1
        b.icon == Ico.Kind.PIN -> 3
        else -> 2
    }

    private fun runSlot(v: View, sl: Slot) {
        if (sl.src == 2) { guarded(onOpenApp); return }
        press(v, sl.btn.label) {
            val list = if (sl.src == 0) shortcutActions else cardActions
            list.getOrNull(sl.idx)?.action?.invoke()
        }
    }

    /** Asıl eylem: tam genişlik, 80 dp, durum renginde soluk zemin ve kenar; simge solda, büyük yazı. */
    private fun heroButton(sl: Slot) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        val c = if (sl.btn.color == 0 || sl.btn.color == GRAY) FG else sl.btn.color
        background = Ui.pressable(ctx, Ui.withAlpha(c, 58), Ui.R_ACTION, Ui.withAlpha(c, 200), strokeDp = 2f)
        sl.btn.icon?.let { addView(ImageView(ctx).apply { setImageDrawable(Ico(it, soft(c), 2.4f)) },
            LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) }) }
        addView(tv(Ui.Type.BUTTON, FG).apply {
            text = sl.btn.label; textSize = 21f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        contentDescription = sl.btn.label
        isClickable = true
        setOnClickListener { v -> runSlot(v, sl) }
    }

    /** Ana eylem karosu: üstte simge, altta yazı; 76 dp. */
    private fun tileButton(sl: Slot) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = Ui.pressable(ctx, Ui.withAlpha(Ui.SURFACE2, 235), Ui.R_ACTION, EDGE)
        sl.btn.icon?.let { addView(ImageView(ctx).apply { setImageDrawable(Ico(it, iconTint(sl.btn.color), 2.2f)) },
            LinearLayout.LayoutParams(dp(28), dp(28))) }
        addView(tv(Ui.Type.BUTTON, FG).apply {
            text = sl.btn.label; gravity = Gravity.CENTER; maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(10, 16, 1, TypedValue.COMPLEX_UNIT_SP)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        styleTile(this, dockTight())
        contentDescription = sl.btn.label
        isClickable = true
        setOnClickListener { v -> runSlot(v, sl) }
    }

    /** Karo ölçüleri: 64 dp'lik sıkı yuvada simge küçülür, yazı kalan yere sığar (büyük yazı ölçeğinde de kesilmez). */
    private fun styleTile(t: LinearLayout, tight: Boolean) {
        t.setPadding(dp(6), dp(if (tight) 5 else 8), dp(6), dp(if (tight) 4 else 6))
        (t.getChildAt(0) as? ImageView)?.let { iv ->
            val p = iv.layoutParams as LinearLayout.LayoutParams
            val s = dp(if (tight) 22 else 28); val m = dp(if (tight) 2 else 4)
            if (p.width != s || p.bottomMargin != m) { p.width = s; p.height = s; p.bottomMargin = m; iv.layoutParams = p }
        }
    }

    /** İkinci sıra: küçük, sakin; tehlikeli olan (iptal) soluk kırmızı yazılır. */
    private fun chipButton(sl: Slot?, label: String, icon: Ico.Kind?, onTap: (View) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        setPadding(dp(8), 0, dp(8), 0)
        val danger = sl?.btn?.label?.lowercase(tr)?.contains("iptal") == true
        val ink = if (danger) SOFT_RED else DIM
        background = Ui.pressable(ctx, Ui.withAlpha(Ui.SURFACE, 200), Ui.R_PILL, EDGE)
        icon?.let { addView(ImageView(ctx).apply { setImageDrawable(Ico(it, ink, 2f)) },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }) }
        addView(tv(Ui.Type.LABEL, ink).apply {
            text = label; maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, TypedValue.COMPLEX_UNIT_SP)
        })
        contentDescription = label
        isClickable = true
        setOnClickListener { v -> onTap(v) }
    }

    private fun rowOf(views: List<View>, heightDp: Float) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, dp(heightDp.toInt()), 1f).apply { if (i > 0) marginStart = dp(Ui.TOUCH_GAP.toInt()) })
        }
    }

    private fun rebuildButtons(s: State, offer: Boolean) {
        heroBtnBox.removeAllViews(); tileBox.removeAllViews(); secRow.removeAllViews(); moreBox.removeAllViews()
        moreBox.visibility = View.GONE
        val gap = dp(Ui.TOUCH_GAP.toInt())

        val shortcuts = s.shortcuts.mapIndexed { i, b -> Slot(0, i, b) }
        val cards = s.cardButtons.mapIndexed { i, b -> Slot(1, i, b) }
        val primary: List<Slot>
        val rare = ArrayList<Slot>()
        if (s.cancelPicking) {
            // İptal sebepleri kartın içinde alt alta; yuvada yalnız kısayollar
            primary = shortcuts.filterNot { isRare(it.btn) }.take(4)
            rare += shortcuts.filter { it !in primary }
        } else if (offer) {
            // Teklif: Kabul et asıl eylem, Reddet altında; kısayollar ikinci sırada
            primary = cards.take(4)
            rare += cards.drop(4) + shortcuts
        } else {
            val all = shortcuts + cards
            val cand = all.filterNot { isRare(it.btn) }.sortedBy { rank(it.btn) }
            primary = cand.take(4)
            rare += all.filter { isRare(it.btn) } + cand.drop(4)
        }

        // Asıl eylem: yeşil olan ilki (teklifte Kabul et)
        val hero = primary.firstOrNull { it.btn.color == GREEN }
        val rest = primary.filter { it !== hero }
        if (hero != null) heroBtnBox.addView(heroButton(hero),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp((if (dockTight()) Ui.TOUCH else Ui.TOUCH_L).toInt())))
        val perRow = if (hero == null && rest.size == 4) 2 else 3
        rest.chunked(perRow).forEachIndexed { i, chunk ->
            tileBox.addView(rowOf(chunk.map { tileButton(it) }, if (dockTight()) Ui.TOUCH else 76f), mlp().apply {
                topMargin = if (i > 0 || hero != null) gap else 0
            })
        }
        show(heroBtnBox, hero != null)
        show(tileBox, rest.isNotEmpty())

        // İkinci sıra: seyrekler + Co-Pilot; üçten fazlaysa ilk ikisi ve "Diğer"
        val second = rare + Slot(2, -1, Btn("Co-Pilot", Ico.Kind.SPARK) {})
        val chip = { sl: Slot -> chipButton(sl, sl.btn.label, sl.btn.icon) { v -> runSlot(v, sl) } }
        val chips = if (second.size <= 3) second.map(chip) else {
            val more = second.drop(2)
            more.forEachIndexed { i, sl ->
                moreBox.addView(chip(sl), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH_S.toInt()))
                    .apply { topMargin = gap })
            }
            second.take(2).map(chip) + chipButton(null, "Diğer", Ico.Kind.MORE) { toggleMore() }
        }
        secRow.addView(rowOf(chips, Ui.TOUCH_S), mlp())
        (secRow.layoutParams as? LinearLayout.LayoutParams)?.topMargin = if (hero != null || rest.isNotEmpty()) gap else 0

        // İptal sebepleri (ve teklif dışı kart düğmeleri artık yuvada): kartın içinde yalnız sebep listesi
        cardBtnRow.removeAllViews()
        cardBtnRow.orientation = LinearLayout.VERTICAL
        if (s.cancelPicking) cards.forEachIndexed { i, sl ->
            val b = sl.btn
            val v = roundButton(b.label, b.color == GREEN, b.icon, b.color, 17) { cardActions.getOrNull(i)?.action?.invoke() }
            cardBtnRow.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH.toInt()))
                .apply { if (i > 0) topMargin = gap })
        }
        show(cardBtnRow, s.cancelPicking && cards.isNotEmpty())
    }

    private fun toggleMore() {
        val open = moreBox.visibility != View.VISIBLE
        moreBox.visibility = if (open) View.VISIBLE else View.GONE
        if (open) {
            moreBox.alpha = 0f; moreBox.translationY = dpf(12f)
            moreBox.animate().alpha(1f).translationY(0f).setDuration(Ui.Motion.FAST).setInterpolator(Ui.Motion.ease()).start()
        }
    }

    // ------------------------------------------------------------ kod kartı

    private var code = ""
    private var codeSent = false
    private var onCodeDone: ((String) -> Unit)? = null

    /** Kod kartını açar. Tuşla 4 hane girilince [onDone] çağrılır; Vazgeç'te boş metinle. */
    fun openCode(status: String, onDone: (String) -> Unit) {
        onCodeDone = onDone
        code = ""
        codeSent = false
        codeOpen = true
        refreshDigits()
        codeStatusTv.text = status
        if (keyBox.childCount == 0) buildKeypad()
        fitKey = ""
        mainCard.visibility = View.GONE
        chatBox.visibility = View.GONE
        todayStrip.visibility = View.GONE
        extraCard.visibility = View.GONE
        Recorder.log(ctx, "PERDE", "Kod kartı açıldı · yazışma ve Bugün şeridi gizlendi")
        dock.visibility = View.GONE
        codeCard.visibility = View.VISIBLE
        setCompact(true)
        regroup()
        scroll.scrollTo(0, 0)
    }

    fun setCodeStatus(text: String) { codeStatusTv.text = text }

    fun showCode(digits: String) {
        code = digits.take(4)
        // Sesle gelen kodu servis kendisi gönderir: düğme ikinci kez göndermesin
        codeSent = code.length == 4
        refreshDigits()
    }

    fun closeCode() {
        if (!codeOpen) return
        codeOpen = false
        onCodeDone = null
        codeCard.visibility = View.GONE
        mainCard.visibility = View.VISIBLE
        lastTodayPlace = null    // sonraki çizimde Bugün yeri yeniden seçilir ve kayda yazılır
        dock.visibility = View.VISIBLE
        todayFit = null
        fitKey = ""
        regroup()
        Recorder.log(ctx, "PERDE", "Kod kartı kapandı · Bugün ve yazışma yeniden gösteriliyor")
        lastSig = ""          // sonraki çizimde her şey yenilensin
        lastButtonsSig = "-"
    }

    private fun refreshDigits() {
        digitBoxes.forEachIndexed { i, t ->
            val ch = code.getOrNull(i)
            t.text = ch?.toString() ?: ""
            val active = i == code.length && code.length < 4
            t.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (ch != null) KEY_PRIMARY else Color.TRANSPARENT)
                setStroke(dp(1).coerceAtLeast(1), if (ch != null || active) FG else FAINT)
            }
        }
        sendTv.alpha = if (code.length == 4 && !codeSent) 1f else 0.45f
        // Dördüncü hanede kod kendiliğinden gönderilir; düğmeye basmak gerekmez
        sendTv.text = when {
            codeSent -> "Gönderildi · Martı'ya giriliyor…"
            code.length == 4 -> "Gönder"
            else -> "4. hanede kendiliğinden gönderilir"
        }
    }

    private fun buildKeypad() {
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Vazgeç", "0", "Sil")
        keys.chunked(3).forEach { row ->
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            row.forEach { k ->
                val v = when (k) {
                    "Sil" -> tv(Ui.Type.BUTTON, FG).apply { text = k; gravity = Gravity.CENTER }
                    "Vazgeç" -> tv(Ui.Type.LABEL, DIM).apply { text = k; gravity = Gravity.CENTER; maxLines = 1 }
                    else -> tv(Ui.Type.FIGURE_M, FG).apply { text = k; gravity = Gravity.CENTER }
                }
                v.background = Ui.pressable(ctx, KEY, 36f)
                v.setOnClickListener { guarded { key(k) } }
                r.addView(v, LinearLayout.LayoutParams(dp(72), dp(72)).apply { setMargins(dp(8), dp(5), dp(8), dp(5)) })
            }
            keyBox.addView(r, mlp())
        }
    }

    /** Dört hane tamamsa ve bu giriş daha gönderilmediyse kodu servise verir. */
    private fun sendCode() {
        if (code.length != 4 || codeSent) return
        codeSent = true
        refreshDigits()
        val c = code
        onCodeDone?.invoke(c)
    }

    private fun key(k: String) {
        when (k) {
            "Sil" -> { code = code.dropLast(1); codeSent = false }
            "Vazgeç" -> { val cb = onCodeDone; closeCode(); cb?.invoke(""); return }
            else -> if (code.length < 4) { code += k; codeSent = false }
        }
        refreshDigits()
        if (code.length == 4) sendCode()
    }
}
