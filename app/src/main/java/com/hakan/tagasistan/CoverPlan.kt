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
     * Ekran boyuna göre yerleşim. Öncelik: ana kart (para / karar) > yazışma > Bugün. Boy yetmezse önce yazışma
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

    // ------------------------------------------------------------ yazışma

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
