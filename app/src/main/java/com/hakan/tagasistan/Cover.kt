package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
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
 *  - Altında bildirim görünümlü kartlar (teklif / iş, yazışma, bugün, sıradaki ve aramalar).
 *  - En altta sabit satır: Müsait/Meşgul, "Martı için yukarı kaydır", Harita.
 *  - Yukarı kaydırınca Martı görünür ([onPeek]); yana kaydırınca Haritalar'a geçilir ([onSwipe]).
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
    private val dateFmt = SimpleDateFormat("d MMM EEE", tr)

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
    private var compact = false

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
    private val dateTv = tv(Ui.Type.STRONG, FG, shadow = true).apply { gravity = Gravity.END; maxLines = 1 }
    private val weatherTv = tv(Ui.Type.LABEL, DIM, shadow = true).apply {
        gravity = Gravity.END; maxLines = 2; setPadding(0, dp(5), 0, 0)
    }
    private val rainTv = tv(Ui.Type.CAPTION, FAINT, shadow = true).apply {
        gravity = Gravity.END; maxLines = 3; setPadding(0, dp(4), 0, 0)
    }

    private val header = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        val right = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(6), dp(14), 0, 0)
            addView(dateTv, mlp()); addView(weatherTv, mlp()); addView(rainTv, mlp())
        }
        addView(clockTv, LinearLayout.LayoutParams(0, dp(104), 2.2f))
        addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun setCompact(on: Boolean) {
        if (compact == on) return
        compact = on
        clockTv.setAutoSizeTextTypeUniformWithConfiguration(30, if (on) 56 else 84, 2, TypedValue.COMPLEX_UNIT_SP)
        val p = clockTv.layoutParams
        p.height = dp(if (on) 70 else 104)
        clockTv.layoutParams = p
    }

    // ------------------------------------------------------------ bildirim kartları

    private class CardViews(val box: LinearLayout, val label: TextView, val note: TextView)

    /** Bildirim görünümlü kart: soluk çizgi simge + kaynak adı + kısa not. */
    private fun card(icon: Ico.Kind, label: String): CardViews {
        val dot = ImageView(ctx).apply { setImageDrawable(Ico(icon, DIM, 2f)) }
        val labelTv = tv(Ui.Type.LABEL, DIM).apply { text = label; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val noteTv = tv(Ui.Type.CAPTION, FAINT).apply { maxLines = 1; gravity = Gravity.END }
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
    private val actionRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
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

    private val mainCard: LinearLayout = mainC.box.apply {
        addView(offerBox)
        addView(bigTv); addView(linesTv); addView(projTv); addView(payTv); addView(noteTv)
        addView(actionRow); addView(cardBtnRow)
    }

    // Yazışma kartı
    private val chatC = card(Ico.Kind.BELL, "Yolcuyla yazışma")
    private val chatTv = tv(Ui.Type.BODY, FG).apply { setLineSpacing(dpf(4f), 1f) }
    private val chatCard: LinearLayout = chatC.box.apply { visibility = View.GONE; addView(chatTv) }

    // Bugün kartı
    private val todayC = card(Ico.Kind.CHART, "Bugün")
    private val todayTitleTv = titleTv()
    private val todayBodyTv = bodyTv()
    private val todayRing = Charts.Ring(ctx, 52f, 6f)
    private val todayPctTv = tv(Ui.Type.CAPTION, DIM).apply { gravity = Gravity.CENTER; maxLines = 1 }
    private val todayRingBox = FrameLayout(ctx).apply {
        addView(todayRing, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(todayPctTv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }
    private val weekBars = Charts.Bars(ctx, 64f)
    private val todayCard: LinearLayout = todayC.box.apply {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(todayRingBox, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(14) })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(todayTitleTv); addView(todayBodyTv) }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(row)
        addView(weekBars, mlp(top = 12))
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

    private val cards: List<LinearLayout> = listOf(mainCard, codeCard, chatCard, todayCard, extraCard)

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

    // ------------------------------------------------------------ alt satır

    private fun pill() = tv(Ui.Type.BUTTON, FG).apply {
        gravity = Gravity.CENTER; maxLines = 1
        // Yalnız simge: Müsait = yeşil direksiyon, Meşgul = sarı fincan, Harita = iğne
        background = Ui.pressable(ctx, PILL, 28f, EDGE)
        minHeight = dp(56); minWidth = dp(60)
        setPadding(dp(17), 0, dp(17), 0)
        compoundDrawablePadding = 0
        visibility = View.INVISIBLE
    }

    private var leftIdx = -1
    private var rightIdx = -1
    private val leftPill = pill().apply {
        setOnClickListener { v -> shortcutActions.getOrNull(leftIdx)?.let { b -> press(v, b.label) { shortcutActions.getOrNull(leftIdx)?.action?.invoke() } } }
    }
    private val rightPill = pill().apply {
        setOnClickListener { v -> shortcutActions.getOrNull(rightIdx)?.let { b -> press(v, b.label) { shortcutActions.getOrNull(rightIdx)?.action?.invoke() } } }
    }
    /** Co-Pilot uygulamasına geçiş: her durumda aynı yerde, Harita'nın solunda. */
    private val appPill = pill().apply {
        text = "Co-Pilot"
        contentDescription = "Co-Pilot'u aç"
        visibility = View.VISIBLE
        setOnClickListener { guarded(onOpenApp) }
    }
    private val lockHint = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumHeight = dp(52)
        val icon = ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.LOCK, FG, 1.9f)) }
        addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(tv(Ui.Type.NAV, DIM, shadow = true).apply {
            text = "Martı için yukarı kaydır"; gravity = Gravity.CENTER; maxLines = 2
            setPadding(dp(4), dp(4), dp(4), 0)
        })
        contentDescription = "Martı'yı göster"
        setOnClickListener { guarded(onPeek) }
    }
    /** Düğme geri bildirimi: alt satırın hemen üstünde, her durumda görünür. */
    private val fbTv = tv(Ui.Type.STRONG, FG, shadow = true).apply {
        gravity = Gravity.CENTER; maxLines = 2
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.SURFACE, 200)); setStroke(dp(1), EDGE); cornerRadius = dpf(20f) }
        visibility = View.GONE
    }
    private val bottomRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(10), 0, 0)
        addView(leftPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(lockHint, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(appPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        addView(rightPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private val content = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(44), dp(16), dp(16))
        addView(header, mlp())
        addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(14) })
        addView(fbTv, mlp(top = 8))
        addView(bottomRow, mlp())
    }

    // ------------------------------------------------------------ selfie

    // Selfie: ortası şeffaf pencere, altta kamera görünür (yüzünü görürsün), üst ve alt koyu bant
    private val selfieTitle = tv(Ui.Type.HEADING, FG).apply { gravity = Gravity.CENTER }
    private val selfieInfo = tv(Ui.Type.BODY, DIM).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
    private val selfieBtns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private var selfieActions: List<Btn> = emptyList()
    private val selfieLayer = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.withAlpha(Ui.SURFACE, 240))
            setPadding(dp(16), dp(48), dp(16), dp(14))
            addView(selfieTitle); addView(selfieInfo)
        }
        val bottom = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.withAlpha(Ui.SURFACE, 240))
            setPadding(dp(16), dp(14), dp(16), dp(30))
            addView(selfieBtns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(60)))
        }
        addView(top, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        addView(bottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    var selfieOpen = false
        private set

    /**
     * Tam yuvarlak köşeli büyük düğme (kart ve selfie). Zemin nötr cam; [icon] verilirse yazının
     * hemen soluna küçük, durum renginde ([color]) çizilir. Düğmenin kendisi renklenmez.
     */
    private fun roundButton(label: String, primary: Boolean, icon: Ico.Kind? = null, color: Int = 0,
                            maxSp: Int = 16, onTap: () -> Unit) = tv(Ui.Type.BUTTON, FG).apply {
        text = if (icon == null) label else SpannableString("\u00A0\u00A0$label").apply {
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

    /** Kamera penceresini açar: ortası şeffaf, kendi yüzünü görürsün. */
    fun openSelfie(title: String, info: String, buttons: List<Btn>) {
        selfieActions = buttons
        selfieTitle.text = title
        selfieInfo.text = info
        if (!selfieOpen) {
            selfieOpen = true
            selfieBtns.removeAllViews()
            buttons.forEachIndexed { i, b ->
                val v = roundButton(b.label, b.color == GREEN, b.icon, b.color) { selfieActions.getOrNull(i)?.action?.invoke() }
                selfieBtns.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
            }
            root.setBackgroundColor(Color.TRANSPARENT)
            bgImage.visibility = View.GONE; scrim.visibility = View.GONE; content.visibility = View.GONE
            selfieLayer.visibility = View.VISIBLE
        }
    }

    fun setSelfieInfo(info: String) { selfieInfo.text = info }

    fun closeSelfie() {
        if (!selfieOpen) return
        selfieOpen = false
        selfieLayer.visibility = View.GONE
        root.setBackgroundColor(BG_SOLID)
        show(bgImage, hasWallpaper); show(scrim, hasWallpaper)
        content.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------ kök ve kaydırma

    private var downX = 0f
    private var downY = 0f
    private var swipeArmed = false
    private var downOnScrolling = false

    /** Dokunuş, içeriği kaydırılabilen kart alanında mı başladı? (O zaman dikey hareket listeyi kaydırır.) */
    private fun startsOnScrollingList(rawY: Float): Boolean {
        if (!scroll.canScrollVertically(1) && !scroll.canScrollVertically(-1)) return false
        val loc = IntArray(2)
        scroll.getLocationOnScreen(loc)
        return rawY >= loc[1] && rawY <= loc[1] + scroll.height
    }

    /** Kaydırma tanındıysa true: yukarı = Martı'yı göster, yana = Haritalar. */
    private fun handleSwipe(dx: Float, dy: Float): Boolean {
        if (codeOpen || selfieOpen) return false
        if (abs(dx) > dp(160) && abs(dx) > abs(dy)) { h.post { onSwipe() }; return true }
        if (!downOnScrolling && dy < -dp(120) && abs(dy) > abs(dx)) { h.post { onPeek() }; return true }
        return false
    }

    /** Çizim testleri için perdenin kök görünümü (pencereye eklemeden ölçülüp çizilir). */
    internal val rootForTest: View get() = root

    private val root: FrameLayout = object : FrameLayout(ctx) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    swipeArmed = true
                    downOnScrolling = startsOnScrollingList(e.rawY)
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
    }.apply {
        setBackgroundColor(BG_SOLID)
        addView(bgImage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(selfieLayer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        isClickable = true   // altına dokunuş geçmesin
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

    private fun isAvailBtn(b: Btn) = b.label.contains("Müsait") || b.label.contains("Meşgul")
    private fun isMapsBtn(b: Btn) = b.label == "Harita"

    fun render(s: State) {
        updateClock()
        if (selfieOpen) return
        cardActions = s.cardButtons
        shortcutActions = s.shortcuts
        if (codeOpen) return

        // Bugün: net (brüt − gider) ve günün saatlik neti (net ÷ çalışılan süre)
        val t = totals
        val todayTitle: String
        val todayBody: String
        val todayNote: String
        if (t != null) {
            todayTitle = "${money(t.net)} net"
            todayBody = listOfNotNull(
                "brüt ${money(t.gross)}" + (if (t.cost > 0) " · gider −${money(t.cost)}" else ""),
                listOfNotNull("${t.jobsDone} iş", if (t.onlineMin > 0) "saatlik net ${money(t.netPerHour)}" else null).joinToString(" · "),
                week?.let { "Hafta: ${money(it.net)} net" },
            ).joinToString("\n")
            todayNote = if (t.onlineMin > 0) "${t.onlineMin / 60} sa ${t.onlineMin % 60} dk" else ""
        } else {
            todayTitle = s.today.ifBlank { "Henüz kayıt yok" }
            todayBody = ""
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
        val sig = sigOf(s) + "|" + s.glance + "|" + weekDays + "|" + target + "|" + todayTitle + "|" + todayBody + "|" + todayNote + "|" + proj
        if (sig == lastSig) return
        lastSig = sig

        setCompact(!s.idle)
        val offer = s.verdict.isNotBlank()

        // Ana kart
        mainC.label.text = s.caption
        mainC.note.text = s.headNote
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
        show(bigTv, s.big.isNotBlank() && g == null)
        linesTv.text = s.lines.joinToString("\n")
        show(linesTv, s.lines.isNotEmpty())
        projTv.text = proj
        show(projTv, proj.isNotBlank() && g == null)
        payTv.text = s.pay
        payTv.setTextColor(if (s.payColor != FG) soft(s.payColor) else FG)
        show(payTv, s.pay.isNotBlank())
        noteTv.text = s.note
        show(noteTv, s.note.isNotBlank())
        mainCard.visibility = View.VISIBLE

        // Yazışma
        chatTv.text = s.chat.joinToString("\n")
        chatC.label.text = if (s.chat.lastOrNull()?.startsWith("Yolcu") == true) "Yolcu yazdı" else "Yolcuyla yazışma"
        show(chatCard, s.chat.isNotEmpty())

        // Bugün
        todayC.note.text = todayNote
        todayTitleTv.text = todayTitle
        todayBodyTv.text = todayBody
        show(todayBodyTv, todayBody.isNotBlank())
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
        if (wd.size == 7 && wd.any { it != null && it != 0.0 }) {
            val todayIdx = (java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
            weekBars.set(wd.map { it ?: 0.0 }, listOf("P", "S", "Ç", "P", "C", "C", "P"), todayIdx)
            weekBars.visibility = View.VISIBLE
        } else weekBars.visibility = View.GONE
        todayCard.visibility = View.VISIBLE

        // Sıradaki iş, reddedilen aramalar
        extraTv.text = s.extra
        show(extraCard, s.extra.isNotBlank())

        val newButtons = btnSig(s.shortcuts) + "#" + btnSig(s.cardButtons) + "#" + offer
        if (newButtons != lastButtonsSig) { lastButtonsSig = newButtons; rebuildButtons(s, offer) }
        regroup()
        // Teklif: kartın kenarı kararın renginde (göz ucuyla da görülür)
        if (g != null) mainCard.background = GradientDrawable().apply {
            setColor(CARD); setStroke(dp(3), soft(levelColor(g.level))); cornerRadius = dpf(30f)
        }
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

    private fun setPill(p: TextView, b: Btn?) {
        if (b == null) { p.visibility = View.INVISIBLE; return }
        p.text = ""
        p.contentDescription = b.label
        val tint = iconTint(b.color)
        p.setCompoundDrawablesRelative(b.icon?.let { Ui.icon(ctx, it, tint, 26f, 2f) }, null, null, null)
        p.visibility = View.VISIBLE
    }

    private fun rebuildButtons(s: State, offer: Boolean) {
        // Alt satır: solda Müsait/Meşgul, sağda Harita. Kalan kısayollar kartın içinde düğme olur.
        leftIdx = s.shortcuts.indexOfFirst { isAvailBtn(it) }
        rightIdx = s.shortcuts.indexOfFirst { isMapsBtn(it) }
        setPill(leftPill, s.shortcuts.getOrNull(leftIdx))
        setPill(rightPill, s.shortcuts.getOrNull(rightIdx))

        actionRow.removeAllViews()
        var actions = 0
        s.shortcuts.forEachIndexed { i, b ->
            if (i == leftIdx || i == rightIdx) return@forEachIndexed
            // Asıl düğme (serviste yeşil işaretli: Adresteyim / Kod / Bitir) biraz daha açık ve geniş
            val primary = b.color == GREEN
            val v = roundButton(b.label, primary, b.icon, b.color) { shortcutActions.getOrNull(i)?.action?.invoke() }
            actionRow.addView(v, LinearLayout.LayoutParams(0, dp(56), if (primary) 1.5f else 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
            actions++
        }
        show(actionRow, actions > 0)

        cardBtnRow.removeAllViews()
        // Çok düğme (iptal sebepleri): alt alta, tam genişlik
        val stacked = s.cardButtons.size > 2
        cardBtnRow.orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        s.cardButtons.forEachIndexed { i, b ->
            val accept = offer && b.color == GREEN
            val v = roundButton(b.label, b.color == GREEN, b.icon, b.color, if (offer) 18 else 16) { cardActions.getOrNull(i)?.action?.invoke() }
            val lp = if (stacked) LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply { setMargins(0, dp(3), 0, dp(3)) }
                else LinearLayout.LayoutParams(0, dp(if (offer) 60 else 56), if (accept) 2f else 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
            cardBtnRow.addView(v, lp)
        }
        show(cardBtnRow, s.cardButtons.isNotEmpty())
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
        mainCard.visibility = View.GONE
        chatCard.visibility = View.GONE
        todayCard.visibility = View.GONE
        extraCard.visibility = View.GONE
        leftPill.visibility = View.INVISIBLE
        rightPill.visibility = View.INVISIBLE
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
        todayCard.visibility = View.VISIBLE
        regroup()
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
