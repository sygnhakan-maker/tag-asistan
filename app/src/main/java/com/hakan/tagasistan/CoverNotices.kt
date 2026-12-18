package com.hakan.tagasistan

/**
 * v0.9.67 perdedeki bildirimler. Perde tam ekran bir katmandır: telefonun kendi bildirim balonları altında kalır,
 * sürücü perde açıkken gelen bildirimi (WhatsApp, banka, SMS …) göremiyordu. Gelen bildirimler burada tutulur,
 * perde bunları kilit ekranındaki gibi küçük kartlar olarak gösterir (uygulama adı, başlık, metin).
 *
 * Kaynak: erişilebilirlik olayı (her zaman) ve bildirim erişimi açıksa dinleyici (silinen bildirim de düşer).
 * İçerik yalnız bellekte durur; kayda ve diske YAZILMAZ (kayda yalnız paket adı düşer).
 * Android'e bağlı değildir (birim testleri için).
 */
object CoverNotices {
    data class Notice(val id: String, val pkg: String, val title: String, val text: String, val at: Long)

    /** Bellekte tutulan en çok bildirim ve bir bildirimin perdede kalma süresi. */
    const val KEEP = 8
    const val TTL_MS = 15 * 60_000L

    private val list = ArrayList<Notice>()

    /** Liste değişince (ana iş parçacığına perde taşır). */
    @Volatile var onChange: (() -> Unit)? = null

    /** Aynı sohbetin / aynı gönderenin yeni bildirimi eskisinin yerine geçer. */
    fun idOf(pkg: String, title: String): String = pkg + "|" + title.trim().lowercase()

    /** Perdede gösterilmeyen paketler: sistem arayüzü, arama ekranı, klavye (iş akışı bunları kendi gösterir). */
    private val SKIP_PARTS = listOf("systemui", "incallui", "dialer", "honeyboard", "inputmethod", "packageinstaller")

    /**
     * Bu bildirim perdede gösterilir mi? Süren (navigasyon, müzik, arama), grup özeti ve boş bildirimler gösterilmez;
     * Martı'nın, Haritalar'ın ve asistanın kendi bildirimleri de (bunlar perdede zaten iş kartı / yazışma olarak var).
     */
    fun accepts(pkg: String, title: String, text: String, ongoing: Boolean, groupSummary: Boolean,
                own: Boolean, marti: Boolean, maps: Boolean): Boolean {
        if (own || marti || maps || ongoing || groupSummary) return false
        if (pkg == "android" || SKIP_PARTS.any { pkg.contains(it, true) }) return false
        return title.isNotBlank() || text.isNotBlank()
    }

    /**
     * 17.12 kaydı (21:31:16, yolcu araçtayken): banka bildirimi perdede tam metniyle (gönderenin adı, hesap
     * bakiyesi) kart oldu. Banka paketinin ([Recorder.isBank]) bildirimi yalnız özetle gösterilir ("265 TL geldi"; başlık
     * ve kişi adı taşınmaz); her bildirimde "bakiye" geçen kısım ([BankParser.amount]'taki kesimle aynı) atılır.
     * Kartın kimliği ([idOf]) ham başlıktan kalır: telefonda silinince perdeden de kalkar.
     */
    fun shown(pkg: String, title: String, text: String): Pair<String, String> {
        if (Recorder.isBankNotice(pkg, "$title · $text")) return "" to bankSummary("$title · $text")
        return cutBalance(title) to cutBalance(text)
    }

    /** Banka bildiriminin perdedeki özeti: yalnız yön ve tutar (kişi adı, hesap, bakiye yok). */
    fun bankSummary(raw: String): String {
        val tx = BankParser.parse(raw)
        val tl = tx.amount?.takeIf { it > 0 }?.let { kotlin.math.round(it).toLong().toString() + " TL" }
        return when {
            tl == null -> "Yeni hesap hareketi"
            tx.type == BankParser.Type.IN || tx.type == BankParser.Type.OWN_DEPOSIT -> "$tl geldi"
            tx.type == BankParser.Type.REFUND -> "$tl iade"
            tx.type == BankParser.Type.OUT_CARD -> "$tl harcama"
            tx.type == BankParser.Type.OUT_TRANSFER -> "$tl gönderildi"
            else -> "Yeni hesap hareketi"
        }
    }

    private val balanceCut = Regex("""(?i)([iİI]şlem sonras[ıi]\s+)?(hesap\s+)?bakiye""")

    /** "bakiye" ve sonrası atılır (kalan sondaki noktalama temizlenir). */
    fun cutBalance(s: String): String {
        val m = balanceCut.find(s) ?: return s
        return s.substring(0, m.range.first).trimEnd(' ', '.', ',', ':', ';', '-', '·')
    }

    /** Bildirimi ekler ya da aynı gönderenin eskisini günceller. Görünen bir şey değiştiyse true. */
    fun post(pkg: String, title: String, text: String, now: Long): Boolean {
        val (st, sx) = shown(pkg, title, text)
        val n = Notice(idOf(pkg, title), pkg, st.trim(), sx.trim(), now)
        val changed = synchronized(list) {
            val i = list.indexOfFirst { it.id == n.id }
            // İki kaynaktan (erişilebilirlik + dinleyici) aynı bildirim iki kez gelir: içerik aynıysa yenilenmez
            if (i >= 0 && list[i].text == n.text) return false
            if (i >= 0) list.removeAt(i)
            list.add(n)
            while (list.size > KEEP) list.removeAt(0)
            true
        }
        if (changed) onChange?.invoke()
        return changed
    }

    /** Bildirim telefonda silindi ya da sürücü perdede dokunup kapattı. */
    fun remove(id: String) {
        val changed = synchronized(list) { list.removeAll { it.id == id } }
        if (changed) onChange?.invoke()
    }

    fun clear() {
        val changed = synchronized(list) { val had = list.isNotEmpty(); list.clear(); had }
        if (changed) onChange?.invoke()
    }

    /** Süresi dolmamış bildirimler, en yenisi başta. */
    fun fresh(now: Long): List<Notice> = synchronized(list) {
        list.removeAll { now - it.at > TTL_MS || it.at - now > 60_000L }
        list.reversed()
    }

    /** Uygulama adı bilinmiyorsa paket adından okunur bir ad ("com.whatsapp" → "Whatsapp"). */
    fun nameFromPackage(pkg: String): String {
        val skip = setOf("android", "app", "apps", "mobile", "retail", "client", "com", "org", "net")
        val part = pkg.split('.').lastOrNull { it.isNotBlank() && it !in skip } ?: pkg
        return part.replaceFirstChar { it.uppercase() }
    }

    /** Kartın üst satırındaki zaman: "şimdi", "3 dk", "1 sa". */
    fun ago(at: Long, now: Long): String {
        val m = ((now - at) / 60_000L).coerceAtLeast(0)
        return when { m < 1 -> "şimdi"; m < 60 -> "$m dk"; else -> "${m / 60} sa" }
    }
}
