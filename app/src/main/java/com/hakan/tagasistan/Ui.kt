package com.hakan.tagasistan

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.widget.TextView

/**
 * Tema: renkler, ölçüler, yazı rolleri ve ortak çizimler. Uygulama, perde ve araç ekranı aynı dili konuşur.
 *
 * Görünüşün üç kuralı:
 *  1. Zemin tam siyah, bilgi koyu grafit kartlarda durur: gece sürüşünde parlamaz, AMOLED ekranda pil yemez.
 *  2. Renk yalnız haber verir: yeşil iyi, kehribar dikkat, mercan kötü, mavi bilgi. Süs için renk kullanılmaz.
 *  3. Rakam ve başlıklar yol tabelası karakterli dar yazıyla (Barlow Semi Condensed), metin Barlow ile yazılır.
 *
 * Sayfalar renk, ölçü ve yazı boyutunu buradan alır; sayfa içine elle değer yazılmaz.
 */
object Ui {
    // ── Zemin ve yüzeyler ──────────────────────────────────────────────────────────────────────
    val BG = Color.rgb(0, 0, 0)
    val SURFACE = Color.rgb(19, 21, 24)       // kart
    val SURFACE2 = Color.rgb(28, 31, 36)      // kart üstündeki denetimler: alan, ikincil düğme, simge kutusu
    val SURFACE3 = Color.rgb(42, 46, 53)      // kapalı anahtar, boş çubuk, basılı durum
    val BORDER = Color.rgb(38, 41, 47)        // ince ayırıcı çizgi
    val EDGE = Color.argb(18, 255, 255, 255)  // kart kenarındaki ince ışık

    // ── Yazı ───────────────────────────────────────────────────────────────────────────────────
    val FG = Color.rgb(242, 243, 245)         // inci beyazı
    val MUTED = Color.rgb(163, 169, 179)      // etiket, açıklama
    val FAINT = Color.rgb(116, 122, 133)      // ipucu, pasif

    // Ana düğme ve seçili durum: inci beyazı zemin + siyah yazı (renkle değil kontrastla öne çıkar)
    val PRIMARY = FG
    val ON_PRIMARY = Color.rgb(10, 11, 13)

    // ── Haber veren renkler (aynı parlaklıkta dört ton) ────────────────────────────────────────
    val SUCCESS = Color.rgb(97, 218, 146)     // iyi: kârlı iş, artı bakiye, açık servis
    val WARNING = Color.rgb(243, 185, 76)     // dikkat: sınırda iş, eksik ayar
    val DANGER = Color.rgb(253, 115, 109)     // kötü: zararına iş, eksi bakiye, silme
    val ACCENT = Color.rgb(140, 195, 252)     // bilgi: bağlantı, güncelleme, odak

    // ── Köşe yarıçapları (dp): büyük kap büyük köşe, içindeki denetim daha küçük ───────────────
    const val R_CARD = 24f     // kartlar ve pencereler
    const val R_PILL = 18f     // düğmeler
    const val R_FIELD = 16f    // yazı alanları, seçim kutuları, bölmeli seçici
    const val R_TILE = 12f     // simge kutusu, bölmeli seçicinin seçili parçası
    const val R_FULL = 999f    // hap biçimi: etiket, alt çubuk, anahtar

    // ── Aralıklar (dp): hepsi 4'ün katı ────────────────────────────────────────────────────────
    const val GUTTER = 16f     // sayfa kenar boşluğu
    const val PAD = 20f        // kart iç boşluğu
    const val GAP = 12f        // kartlar arası
    const val ROW = 64f        // liste satırı en az yüksekliği
    const val CONTROL = 54f    // düğme ve alan yüksekliği

    // ── Araç içi dokunma ölçüleri (dp): perde ve iş kartı, eldivenle de basılsın ───────────────
    const val TOUCH = 64f      // sürüşte basılan her hedefin en az yüksekliği
    const val TOUCH_L = 80f    // ekranın tek ana eylemi (Kabul et, Bitir, Adresteyim)
    const val TOUCH_S = 56f    // seyrek kullanılan ikinci sıra (İptal, Meşgul ol, Co-Pilot)
    const val TOUCH_GAP = 12f  // dokunma hedefleri arası en az boşluk
    const val R_ACTION = 22f   // perdedeki büyük eylem düğmeleri

    /**
     * Hareket: süreler (ms) ve eğri. Hareket durum değişimini anlatır; sürekli dönen, yanıp sönen şey yok.
     * Eğri malzeme "vurgulu" eğrisi: hızlı başlar, yumuşak oturur.
     */
    object Motion {
        const val FAST = 150L      // basış geri bildirimi, küçük solma
        const val BASE = 220L      // perde içeriği geçişi
        const val MORPH = 260L     // baloncuk ↔ iş kartı
        const val PULSE = 340L     // kabulde onay nabzı
        const val SLIDE = 200L     // reddedince kartın yana kayışı
        fun ease(): android.view.animation.Interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
        fun exit(): android.view.animation.Interpolator = android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

        /** Sistemde "animasyonları kaldır" açıksa (animatör süre ölçeği 0) false: sürekli hareket başlatılmaz, durum sabit çizilir. */
        fun enabled(): Boolean = try { android.animation.ValueAnimator.areAnimatorsEnabled() } catch (_: Throwable) { true }

        /** Basış ölçeği (v0.9.85 düğme ailesi): basılıyken %93'e iner, bırakınca yerine döner. */
        const val PRESS_SCALE = 0.93f

        /**
         * [v] basılıyken [PRESS_SCALE]'e küçülür. Basılı hali üst görünümden alan parçada da çalışır
         * (isDuplicateParentStateEnabled). Süre ölçeği 0 ise geçiş anında olur.
         */
        fun pressScale(v: android.view.View, pressed: Float = PRESS_SCALE) {
            fun to(scale: Float, ms: Long) = android.animation.AnimatorSet().apply {
                playTogether(android.animation.ObjectAnimator.ofFloat(v, android.view.View.SCALE_X, scale),
                    android.animation.ObjectAnimator.ofFloat(v, android.view.View.SCALE_Y, scale))
                duration = ms; interpolator = ease()
            }
            v.stateListAnimator = android.animation.StateListAnimator().apply {
                addState(intArrayOf(android.R.attr.state_pressed), to(pressed, 90L))
                addState(intArrayOf(), to(1f, FAST))
            }
        }
    }

    // ── Yazı tipleri ───────────────────────────────────────────────────────────────────────────
    // Dosyalar yüklenene kadar (ya da yüklenemezse) sistem yazısı kullanılır.
    var TEXT_REGULAR: Typeface = Typeface.create("sans-serif", Typeface.NORMAL); private set
    var TEXT_MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); private set
    var TEXT_SEMIBOLD: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); private set
    var FIG_LIGHT: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); private set
    var FIG_MEDIUM: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL); private set
    var FIG_SEMIBOLD: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); private set

    // Eski adlar: yeni rollere bağlanır
    val MEDIUM: Typeface get() = TEXT_MEDIUM
    val REGULAR: Typeface get() = TEXT_REGULAR
    val LIGHT: Typeface get() = FIG_LIGHT
    val CONDENSED: Typeface get() = FIG_MEDIUM

    @Volatile private var loaded = false

    /** Gömülü yazı tiplerini yükler. Süreç açılırken bir kez çağrılır; tekrar çağrılması zararsızdır. */
    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val res = ctx.applicationContext.resources
        fun font(id: Int, fallback: Typeface): Typeface = try { res.getFont(id) } catch (e: Exception) { fallback }
        TEXT_REGULAR = font(R.font.barlow_regular, TEXT_REGULAR)
        TEXT_MEDIUM = font(R.font.barlow_medium, TEXT_MEDIUM)
        TEXT_SEMIBOLD = font(R.font.barlow_semibold, TEXT_SEMIBOLD)
        FIG_LIGHT = font(R.font.barlow_semi_condensed_light, FIG_LIGHT)
        FIG_MEDIUM = font(R.font.barlow_semi_condensed_medium, FIG_MEDIUM)
        FIG_SEMIBOLD = font(R.font.barlow_semi_condensed_semibold, FIG_SEMIBOLD)
    }

    /**
     * Yazı rolleri: boyut (sp), yazı tipi, harf aralığı ve satır aralığı birlikte gelir.
     * Bir yazının rolü neyse hepsi o rolden alınır; yalnız boyutu ya da yalnız kalınlığı elle verilmez.
     */
    enum class Type(val sp: Float, val tracking: Float, val line: Float, val figure: Boolean, private val pick: () -> Typeface) {
        CLOCK(84f, -0.01f, 1f, true, { FIG_LIGHT }),          // perdedeki saat
        HERO(56f, -0.01f, 1f, true, { FIG_MEDIUM }),          // sayfanın tek büyük rakamı
        FIGURE_L(36f, 0f, 1f, true, { FIG_MEDIUM }),          // kartın ana rakamı
        FIGURE_M(26f, 0f, 1f, true, { FIG_MEDIUM }),          // kutucuk rakamı
        FIGURE_S(18f, 0f, 1f, true, { FIG_MEDIUM }),          // satır içi rakam
        TITLE(24f, 0f, 1f, false, { FIG_SEMIBOLD }),          // sayfa başlığı, marka adı
        HEADING(17f, 0f, 1.1f, false, { TEXT_SEMIBOLD }),     // pencere ve bölüm başlığı
        STRONG(15.5f, 0f, 1.1f, false, { TEXT_MEDIUM }),      // satır başlığı, vurgulu metin
        BODY(15f, 0f, 1.15f, false, { TEXT_REGULAR }),        // metin
        LABEL(13.5f, 0.005f, 1.1f, false, { TEXT_MEDIUM }),  // kart başlığı, alan etiketi
        CAPTION(12.5f, 0.01f, 1.15f, false, { TEXT_REGULAR }), // açıklama, birim
        BUTTON(15.5f, 0.005f, 1f, false, { TEXT_SEMIBOLD }),  // düğme yazısı
        NAV(12f, 0.01f, 1f, false, { TEXT_MEDIUM });          // alt çubuk sekme adı

        val face: Typeface get() = pick()
    }

    /** Bir yazıya rolünü ve rengini giydirir. */
    fun style(tv: TextView, type: Type, color: Int = FG) {
        tv.textSize = type.sp
        tv.typeface = type.face
        tv.letterSpacing = type.tracking
        tv.setLineSpacing(0f, type.line)
        tv.setTextColor(color)
        if (type.figure) tv.includeFontPadding = false
    }

    /** Alt alta hizalanan rakam sütunları için eş genişlikli rakam. Tek başına duran büyük rakamda kullanılmaz. */
    const val TABULAR = "tnum"

    fun withAlpha(c: Int, a: Int) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))

    /** İki rengi karıştırır ([t]=0: [a], 1: [b]); saydamlık [a]'dan. Vurgu zeminleri için. */
    fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun mix(x: Int, y: Int) = (x + (y - x) * k).toInt()
        return Color.argb(Color.alpha(a), mix(Color.red(a), Color.red(b)), mix(Color.green(a), Color.green(b)), mix(Color.blue(a), Color.blue(b)))
    }

    /** Renkli etiket zemini: tonun kendisi yazıda, soluk hali zeminde. */
    fun wash(c: Int) = withAlpha(c, 38)

    fun dp(ctx: Context, v: Float) = (v * ctx.resources.displayMetrics.density)

    fun shape(ctx: Context, fill: Int, radiusDp: Float, stroke: Int = 0, strokeDp: Float = 1f) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(ctx, radiusDp)
        if (stroke != 0) setStroke(dp(ctx, strokeDp).toInt().coerceAtLeast(1), stroke)
    }

    /** Kart zemini: grafit yüzey ve kenarında ince ışık. */
    fun card(ctx: Context, radiusDp: Float = R_CARD): Drawable = shape(ctx, SURFACE, radiusDp, EDGE)

    /** Dokununca hafif parlayan arka plan. */
    fun pressable(ctx: Context, fill: Int, radiusDp: Float, stroke: Int = 0, ripple: Int = withAlpha(Color.WHITE, 26),
                  strokeDp: Float = 1f): Drawable =
        RippleDrawable(ColorStateList.valueOf(ripple), shape(ctx, fill, radiusDp, stroke, strokeDp),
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
