package com.hakan.tagasistan

import kotlin.math.abs

/**
 * Perdenin Android'e bağlı olmayan kararları (birim testleri için ayrı): hareket, yerleşim ve yazışma satırları.
 *
 * Hareket: perdede yukarı kaydırma YOK. Android'in hareketli gezinmesinde alttan yukarı kaydırma "ana ekran / son
 * uygulamalar" demektir, kenardan yana kaydırma "geri"; perdenin kendi hareketleri bunlarla çakışıyordu ve kart
 * listesinin kaydırılmasıyla da karışıyordu. Martı'ya geçiş artık üstteki büyük "Martı" düğmesiyle yapılır. Kalan tek
 * hareket (yana kaydırınca Haritalar) yalnız ekranın ortasında başlarsa sayılır; sistem hareket kenarlarında
 * başlayan dokunuş yok sayılır.
 */
object CoverPlan {
    /** Normal katmanın çizeceği günün özeti: seçili mod Gizli ise (zorunlu ekran) kazanç gösterilmez. */
    fun <T> forcedDay(style: String, day: T?): T? = if (style == "gizli") null else day

    enum class Swipe { NONE, MAPS }

    /** Haritalar için en az yatay yol (dp). */
    const val MAPS_SWIPE_DP = 160f

    /** Sistemin hareket kenarı bilinmiyorsa (eski Android) varsayılan kenar kalınlığı (dp). */
    const val EDGE_FALLBACK_DP = 24f

    /**
     * Dokunuş sistemin hareket kenarında mı başladı? (alt: ana ekran çubuğu, sol/sağ: geri hareketi)
     * Kenar kalınlıkları piksel; [minEdgePx] sistemin bildirmediği durumda kullanılan en az kalınlık.
     */
    fun startsOnSystemEdge(x: Float, y: Float, w: Int, h: Int, left: Int, right: Int, bottom: Int, minEdgePx: Int): Boolean {
        val l = maxOf(left, minEdgePx)
        val r = maxOf(right, minEdgePx)
        val b = maxOf(bottom, minEdgePx)
        return x < l || x > w - r || y > h - b
    }

    /** Bırakılan dokunuşun anlamı. [dx]/[dy] piksel, [density] dp→px oranı. */
    fun swipe(dx: Float, dy: Float, density: Float, startedOnEdge: Boolean): Swipe {
        if (startedOnEdge) return Swipe.NONE
        return if (abs(dx) > MAPS_SWIPE_DP * density && abs(dx) > abs(dy) * 1.5f) Swipe.MAPS else Swipe.NONE
    }

    // ------------------------------------------------------------ yerleşim

    /** Bugün bilgisinin yeri: sabit şerit (bilgi sütununda), yan sütunda (yatay) ya da başlıkta tek satır. */
    enum class Today { STRIP, SIDE, HEADER }

    /**
     * Ekran boyuna göre yerleşim. Dikey sıra: başlık → ana kart → Bugün → yazışma → eylemler (yazışma başparmağın
     * hemen üstünde). Öncelik: ana kart (para / karar) > yazışma > Bugün. Boy yetmezse önce yazışma
     * satırı azalır, sonra Bugün şeridi başlıkta tek satıra iner; hiçbir şey ekranın dışına taşmaz.
     *  - [landscape]: eylem yuvası sağ sütuna geçer (yatayda alt alta sığmaz); Bugün şeridi onun üstünde.
     *  - [chatRows]: yazışma alanının en fazla satırı (1–4).
     *  - [todayJob]: iş/teklif sürerken Bugün'ün yeri. Beklerken ana kart küçük, şerit her boyda sığar ([todayIdle]).
     *  - [showWeek]: beklerken Bugün şeridinin altında haftalık çubuklar.
     *  - [bigClock]: beklerken büyük saat.
     *  - [tightDock]: kısa ekranda asıl eylem ve karolar 64 dp (en az dokunma ölçüsü).
     *
     * Eşikler 393x852 dp çizimden ölçüldü: başlık ~127, eylem yuvası ~247, yolcuya giderken ana kart ~190,
     * yazışma satırı ~34 (+20 iç boşluk), Bugün şeridi ~77 dp; üstüne gezinme çubuğu için ~24 dp pay.
     */
    data class Layout(
        val landscape: Boolean,
        val chatRows: Int,
        val todayJob: Today,
        val showWeek: Boolean,
        val bigClock: Boolean,
        val tightDock: Boolean,
    ) {
        val todayIdle: Today get() = if (landscape) Today.SIDE else Today.STRIP
    }

    fun layout(widthDp: Float, heightDp: Float): Layout {
        val h = heightDp
        if (widthDp > h && h < 600f) return Layout(true, if (h >= 400f) 2 else 1, Today.SIDE, false, false, h < 360f)
        val week = h >= 760f
        return when {
            h >= 840f -> Layout(false, 4, Today.STRIP, week, true, false)
            h >= 800f -> Layout(false, 3, Today.STRIP, week, week, false)
            h >= 770f -> Layout(false, 2, Today.STRIP, week, week, false)
            h >= 690f -> Layout(false, 2, Today.HEADER, false, false, false)
            else -> Layout(false, 1, Today.HEADER, false, false, h < 660f)
        }
    }

    // ------------------------------------------------------------ sığdırma (ölçülen boya göre)

    /** Saat boyu: 0 tam (beklerken), 1 kompakt (iş sürerken), 2 sıkı (yer çok darsa). Başlık hiç gizlenmez. */
    const val CLOCK_FULL = 0
    const val CLOCK_COMPACT = 1
    const val CLOCK_TIGHT = 2

    /** Kart listesinin (para / karar) istenen en az boyu (dp); içerik daha kısaysa içerik kadar. */
    const val FIT_CARDS_DP = 160f

    /**
     * Bilgi sütununun o anki sığdırma ayarı: haftalık çubuklar kapalı mı, yazışmanın en çok kaç satırı görünür,
     * saat boyu, Bugün şeridi başlığa (saatin yanına tek rakam) indi mi.
     */
    data class Fit(val weekOff: Boolean, val chatCap: Int, val clock: Int, val todayHead: Boolean)

    /**
     * Ölçülen kullanılabilir boy kart listesine yetmiyorsa bir adım küçült; küçültecek bir şey kalmadıysa null.
     * Sıra: haftalık çubuklar → yazışma satırları (en az 1) → saat kompakt → saat sıkı → Bugün başlığa.
     * Başlık (saat, tarih, hava) hiçbir adımda gizlenmez.
     */
    fun shrink(f: Fit, weekOn: Boolean, chatLines: Int, stripOn: Boolean): Fit? {
        val cap = minOf(f.chatCap, chatLines)
        return when {
            weekOn && !f.weekOff -> f.copy(weekOff = true)
            cap > 1 -> f.copy(chatCap = cap - 1)
            f.clock < CLOCK_TIGHT -> f.copy(clock = f.clock + 1)
            stripOn && !f.todayHead -> f.copy(todayHead = true)
            else -> null
        }
    }

    /**
     * "Sırada ve aramalar" kartı ana kartın altına bütün olarak sığmıyorsa sıradaki adım (kart yarım şerit olarak
     * kesik kalmaz, görmek için kaydırmak gerekmez). Sıra: haftalık çubuklar → yazışma 2 satıra → Bugün başlığa →
     * yazışma 1 satıra → kartın en eski satırları (en yeni / sıradaki iş kalır) → kart başlığı → kart gizlenir.
     */
    enum class ExtraStep { WEEK, CHAT, TODAY_HEAD, LINE, TITLE, HIDE }

    fun extraStep(f: Fit, weekOn: Boolean, chatLines: Int, stripOn: Boolean, lines: Int, titleOn: Boolean): ExtraStep {
        val cap = minOf(f.chatCap, chatLines)
        return when {
            weekOn && !f.weekOff -> ExtraStep.WEEK
            cap > 2 -> ExtraStep.CHAT
            stripOn && !f.todayHead -> ExtraStep.TODAY_HEAD
            cap > 1 -> ExtraStep.CHAT
            lines > 1 -> ExtraStep.LINE
            titleOn -> ExtraStep.TITLE
            else -> ExtraStep.HIDE
        }
    }

    /** Kartın kısaltılmış yazısı: ilk [keep] satır; düşenlerin sayısı son satırın ucunda ("· +2 daha"). */
    fun extraText(all: List<String>, keep: Int): String {
        val k = keep.coerceIn(1, maxOf(1, all.size))
        if (k >= all.size) return all.joinToString("\n")
        return all.take(k).joinToString("\n") + " · +${all.size - k} daha"
    }

    /**
     * v0.9.62 yolculuk ayrıntıları (ana karttaki küçük kutular; değer → etiket). Yolcuya giderken: alış saati,
     * işin neti, net ₺/km, yolculuk km. Yolcu araçtayken: varış saati, yolda geçen süre, net, net ₺/km.
     * Bilinmeyen kutu hiç çizilmez; en çok dört kutu.
     */
    fun rideStats(dropoff: Boolean, nowMs: Long, etaMin: Int?, pickedUpMs: Long, net: Double?, netPerKm: Double?,
                  tripKm: Double?): List<Pair<String, String>> {
        val l = ArrayList<Pair<String, String>>()
        if (etaMin != null && etaMin > 0) {
            val c = java.util.Calendar.getInstance().apply { timeInMillis = nowMs + etaMin * 60_000L }
            l += "%02d:%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE)) to
                (if (dropoff) "varış saati" else "alış saati")
        }
        if (dropoff && pickedUpMs in 1..nowMs) {
            val m = ((nowMs - pickedUpMs) / 60_000L).toInt()
            if (m < 600) l += "$m dk" to "yolda"
        }
        if (net != null) l += ((if (net < 0) "-₺" else "₺") + Math.round(Math.abs(net))) to "net"
        if (netPerKm != null) l += ("₺" + Math.round(netPerKm)) to "net / km"
        if (!dropoff && tripKm != null && tripKm > 0) l += (String.format(java.util.Locale("tr", "TR"), "%.1f km", tripKm)) to "yolculuk"
        return l.take(4)
    }

    /**
     * v0.9.66 iş kartının tek satır ayrıntısı (kalan süre büyük yazıldığında): saat kutuları başlık notuna taşındığı
     * için burada yok. Örn. "9 dk yolda · net ₺212 · ₺24/km".
     */
    fun rideLine(stats: List<Pair<String, String>>): String = stats.mapNotNull { (v, l) ->
        when (l) {
            "varış saati", "alış saati" -> null
            "yolda" -> "$v yolda"
            "net" -> "net $v"
            "net / km" -> "$v/km"
            else -> "$v $l"
        }
    }.joinToString(" · ")

    /** Yolun ne kadarı geride kaldı (0..1): geçen süre / (geçen + kalan). Bilinmiyorsa null. */
    fun rideProgress(elapsedMs: Long, etaMin: Int?): Float? {
        if (etaMin == null || etaMin <= 0 || elapsedMs < 0) return null
        val left = etaMin * 60_000f
        return (elapsedMs / (elapsedMs + left)).coerceIn(0.02f, 0.98f)
    }

    // ------------------------------------------------------------ iş kartı: iki bacak (yolcuya · yolculuk)

    /**
     * v0.9.67 işin iki bacağı: yolcuya gidilen yol ve yolculuğun kendisi. [pickupKm] / [tripKm] teklifte yazan km,
     * [pickupGps] / [tripGps] o bacakta GPS'in ölçtüğü (gidilen) km. [dropoff]: yolcu araçta.
     */
    data class Legs(val dropoff: Boolean, val pickupKm: Double?, val pickupGps: Double, val tripKm: Double?, val tripGps: Double)

    const val LEG_NEXT = 0
    const val LEG_ACTIVE = 1
    const val LEG_DONE = 2

    /** İş kartındaki bacak hücresi: etiket, büyük değer, alt yazı ve durumu (sırada / sürüyor / bitti). */
    data class LegCell(val label: String, val value: String, val sub: String, val state: Int)

    private fun km1(v: Double) = String.format(java.util.Locale("tr", "TR"), "%.1f km", v)

    /**
     * Bacak hücreleri: "Yolcuya 2,1 km · 0,8 km gittin", "Yolculuk 6,4 km · sırada". Teklifin km'si bilinmiyorsa
     * büyük değer GPS'in ölçtüğüdür. İkisi de bilinmeyen bacak hiç çizilmez.
     */
    fun legCells(l: Legs): List<LegCell> {
        val out = ArrayList<LegCell>()
        fun went(v: Double) = if (v >= 0.05) "${km1(v)} gittin" else null
        val pPlan = l.pickupKm?.takeIf { it > 0 }
        val tPlan = l.tripKm?.takeIf { it > 0 }
        if (pPlan != null || l.pickupGps >= 0.05) out += LegCell("Yolcuya", km1(pPlan ?: l.pickupGps),
            listOfNotNull(if (l.dropoff) "alındı" else "gidiyorsun", went(l.pickupGps).takeIf { pPlan != null }).joinToString(" · "),
            if (l.dropoff) LEG_DONE else LEG_ACTIVE)
        if (tPlan != null || (l.dropoff && l.tripGps >= 0.05)) out += LegCell("Yolculuk", km1(tPlan ?: l.tripGps),
            if (!l.dropoff) "sırada" else listOfNotNull("sürüyor".takeIf { tPlan == null || l.tripGps < 0.05 }, went(l.tripGps).takeIf { tPlan != null }).joinToString(" · "),
            if (l.dropoff) LEG_ACTIVE else LEG_NEXT)
        return out
    }

    // ------------------------------------------------------------ başlık biçimi (tek satır / kısa / alt alta)

    /**
     * Başlık tek satırdır: saat solda, hemen sağında iki satır (tarih / hava), Geri en sağda. Bilgi sütununa kalan
     * genişlik yetmezse satır kısalır (tarih "16 Ara Çar", hava yalnız derece); kısası da sığmazsa eski alt alta
     * düzene dönülür ([stacked]: tarih ve hava saatin altında, tam genişlikte ve uzun biçimde).
     */
    data class HeadForm(val stacked: Boolean, val dateShort: Boolean, val weatherShort: Boolean)

    /** Genişlikler dp; hava yoksa ikisi de 0 verilir. Tarih ve hava ayrı satırda olduğu için ayrı ayrı kısalır. */
    fun headForm(roomDp: Float, dateFull: Float, dateShort: Float, weatherFull: Float, weatherShort: Float): HeadForm {
        val ds = dateFull > roomDp
        val ws = weatherFull > roomDp
        if ((ds && dateShort > roomDp) || (ws && weatherShort > roomDp)) return HeadForm(true, false, false)
        return HeadForm(false, ds, ws)
    }

    // ------------------------------------------------------------ ana kart: satır düşürme ve boşluk paylaşımı

    /** Ana kartın yer daralınca alttan düşen satırları. Geri sayım, karar ve tutar bu listede yok: hiç düşmez. */
    enum class Row { NOTE, ADDRESS, LEGS, FARE, SCALE, CAPTION, HEAD, PAD, HERO, STATS }

    /**
     * Kart görünüme sığmıyorsa satırların düşme sırası (baştaki ilk gider). Kart düz çizgiyle yarım satırdan
     * kesilmez; en az önemli satır tümüyle kalkar.
     *  - teklif: not → adresler (sondan başa, satır satır) → yol çubuğu → ücret satırı → en son eşik çubuğu
     *    (₺/km rakamı kalır)
     *  - iş: not → adresler (sondan başa) → "iş tutarı" alt yazısı → en son etiket satırı (ad ve tutar kalır)
     *  - ikisinde de son çare: kartın dikey iç boşluğu daralır; teklifte en son net tutar 56 → 44 sp
     */
    fun dropOrder(offer: Boolean, addressLines: Int): List<Row> {
        val l = ArrayList<Row>()
        l += Row.NOTE
        if (!offer) l += Row.STATS
        repeat(addressLines.coerceAtLeast(0)) { l += Row.ADDRESS }
        if (offer) { l += Row.LEGS; l += Row.FARE; l += Row.SCALE } else { l += Row.CAPTION; l += Row.HEAD }
        l += Row.PAD
        if (offer) l += Row.HERO
        return l
    }

    /** Haftalık çubukların boyu (dp): en az ve boş yer varken en çok. */
    const val WEEK_BARS_DP = 56f
    const val WEEK_BARS_MAX_DP = 110f

    /** v0.9.63: iş / teklif kartında boş yer varken satır arasına en çok eklenen boşluk (dp); kart şişmez. */
    const val CARD_GAP_MAX_DP = 4f

    /** Boş yer paylaşılırken iki satır arasına en çok eklenen boşluk (dp). */
    const val FLEX_GAP_MAX_DP = 24f

    /** Boş yerin paylaşımı (dp): çubuklara eklenen boy, her satır arasına eklenen, her iç kenara eklenen. */
    data class Spread(val bars: Float, val gap: Float, val pad: Float)

    /**
     * Kart listesinin altında kalan sahipsiz boşluk ([slackDp]) içeriğe dağıtılır; ekranın ortasında delik kalmaz.
     * Sıra: önce haftalık çubuklar uzar ([barsRoomDp] kadar), sonra satır araları eşit açılır (her biri en çok
     * [FLEX_GAP_MAX_DP]), artan [pads] iç kenara eşit bölünür. Toplam her zaman [slackDp] eder.
     */
    fun spread(slackDp: Float, barsRoomDp: Float, gaps: Int, pads: Int): Spread {
        var rest = slackDp.coerceAtLeast(0f)
        val bars = minOf(rest, barsRoomDp.coerceAtLeast(0f))
        rest -= bars
        val gap = if (gaps > 0) minOf(FLEX_GAP_MAX_DP, rest / gaps) else 0f
        rest -= gap * gaps
        val pad = if (pads > 0) rest / pads else 0f
        return Spread(bars, gap, pad)
    }

    // ------------------------------------------------------------ yazışma

    /** Yazışmada "kim" sütununun genişliği (dp): en az 48 (büyük yazıda "Yolcu" kesilmesin), en çok 96. */
    const val CHAT_WHO_MIN_DP = 48f
    const val CHAT_WHO_MAX_DP = 96f
    fun chatWhoWidth(widestDp: Float): Float = widestDp.coerceIn(CHAT_WHO_MIN_DP, CHAT_WHO_MAX_DP)

    /** Yolcunun son mesajı iki satıra çıkabilir (en yeni satır yolcununsa); diğerleri tek satır. */
    fun chatMaxLines(index: Int, count: Int, mine: Boolean): Int = if (index == count - 1 && !mine) 2 else 1

    /** Perdedeki bir yazışma satırı: [mine] sürücü/asistanın gönderdiği ("Sen"). */
    data class ChatLine(val who: String, val text: String, val mine: Boolean)

    /** "Yolcu: Geliyorum" → ChatLine. Ön eki olmayan satır yolcu sayılmaz, olduğu gibi gösterilir. */
    fun parseChat(raw: String): ChatLine {
        val i = raw.indexOf(": ")
        if (i in 1..24) {
            val who = raw.substring(0, i).trim()
            val text = raw.substring(i + 2).trim()
            return ChatLine(who, text, who.equals("Sen", true))
        }
        return ChatLine("", raw.trim(), false)
    }

    /** Son [max] mesaj, en yenisi en altta; boşlar atlanır. */
    fun chatLines(raw: List<String>, max: Int): List<ChatLine> =
        raw.map { parseChat(it) }.filter { it.text.isNotBlank() }.takeLast(max.coerceAtLeast(1))

    /**
     * Yolcudan yeni mesaj geldi mi? Önceki ve şimdiki listedeki yolcu mesajı sayısı ve sonuncusu karşılaştırılır
     * (liste en fazla 8 satır tutup baştan kırpıldığı için yalnız sayıya bakılmaz).
     */
    fun newPassengerMessage(prev: List<String>, now: List<String>): Boolean {
        val last = now.lastOrNull()?.let { parseChat(it) } ?: return false
        if (last.mine) return false
        if (prev.isEmpty()) return true
        if (prev == now) return false
        // Liste aynı kalıp sona bir satır eklendiyse ya da kırpılıp kaydıysa: son satır yeni
        return prev.lastOrNull() != now.lastOrNull() || now.size > prev.size
    }
}
