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
    /** [sig]: ham başlık + metnin özeti (yalnız bellekte): özeti aynı görünen iki ayrı bildirim ayırt edilir. */
    data class Notice(val id: String, val pkg: String, val title: String, val text: String, val at: Long, val sig: Int = 0)

    /**
     * v0.9.85 perdede uygulama (paket) başına TEK satır: ad, son bildirimin zamanı ve sayısı ("YouTube Music · 4").
     * 18.12 kaydı: kart kimliği paket|başlık olduğu için her şarkı değişimi yeni kart açıyor, perde bildirimle doluyordu.
     * [priority]: banka (ödeme) bildirimi; gruplama sınırının dışında, özetiyle ([title]/[text]) gösterilir.
     */
    data class Group(val pkg: String, val count: Int, val at: Long, val title: String, val text: String, val priority: Boolean)

    /** Bellekte tutulan en çok uygulama, uygulama başına en çok bildirim ve bir satırın perdede kalma süresi. */
    const val KEEP = 8
    const val KEEP_PER_APP = 6
    const val TTL_MS = 15 * 60_000L
    /** Aynı uygulamadan bu süre içinde art arda gelenler tek bildirim sayılır (iki kaynak, mesaj + özet çifti). */
    const val PAIR_MS = 1_500L
    /** Uygulama başına sayısı tutulan en çok bildirim kimliği. */
    const val KEEP_IDS = 40

    private class Bucket(val pkg: String) {
        var at = 0L; var priority = false
        val items = ArrayList<Notice>()
        /**
         * 18.12 kaydı (inceleme): sayaç uygulama başına tek sayıydı, bir bildirim silinince yalnız 1 düşüyordu (5 mesajı
         * taşıyan sohbet okununca "6" → "5"; oysa bekleyen 1). Sayı bildirim kimliği başına tutulur, satır toplamı gösterir.
         */
        val counts = LinkedHashMap<String, Int>()
        val count: Int get() = counts.values.sum().coerceAtLeast(if (items.isEmpty()) 0 else 1)
    }
    private val list = ArrayList<Bucket>()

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
                own: Boolean, marti: Boolean, maps: Boolean, media: Boolean = false): Boolean {
        if (own || marti || maps || ongoing || groupSummary || media) return false
        if (pkg == "android" || SKIP_PARTS.any { pkg.contains(it, true) }) return false
        return title.isNotBlank() || text.isNotBlank()
    }

    /**
     * Medya oynatıcı bildirimi mi (çalan şarkı): kategori "transport", MediaStyle şablonu ya da medya oturumu taşıyan
     * bildirim. Bunlar perdede satır açmaz ve sayılmaz (duraklatılınca "süren" olmaktan çıkıp her şarkıda yeniden düşüyordu).
     */
    fun isMedia(category: String?, template: String?, hasSession: Boolean): Boolean =
        hasSession || category == "transport" || (template?.substringAfterLast('$')?.contains("Media") == true)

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

    /**
     * Bildirimi uygulamasının satırına ekler. Aynı gönderenin aynı içeriği (iki kaynak: erişilebilirlik + dinleyici)
     * yenilenmez; aynı uygulamadan [PAIR_MS] içinde gelen ikinci bildirim sayıyı artırmaz. Görünen bir şey değiştiyse true.
     */
    fun post(pkg: String, title: String, text: String, now: Long): Boolean {
        val (st, sx) = shown(pkg, title, text)
        val n = Notice(idOf(pkg, title), pkg, st.trim(), sx.trim(), now, (title.trim() + "\u0001" + text.trim()).hashCode())
        val pri = Recorder.isBankNotice(pkg, "$title · $text")
        val changed = synchronized(list) {
            var b = list.firstOrNull { it.pkg == pkg }
            val i = b?.items?.indexOfFirst { it.id == n.id } ?: -1
            // 18.12 kaydı (inceleme): banka satırı yalnız özetle ("250 TL geldi") karşılaştırılıyordu; aynı tutarlı ikinci
            // ödeme yineleme sayılıp satırda görünmüyordu. Yineleme, ham içeriği de aynı olandır (iki kaynak, yeniden yayın).
            if (b != null && i >= 0 && b.items[i].text == n.text && b.items[i].sig == n.sig) return false
            val pair = b != null && now - b.at in 0..PAIR_MS
            if (b == null) b = Bucket(pkg) else list.remove(b)
            if (i >= 0) b.items.removeAt(i)
            b.items.add(n)
            while (b.items.size > KEEP_PER_APP) b.items.removeAt(0)
            b.counts[n.id] = (b.counts[n.id] ?: 0) + (if (!pair || b.counts.isEmpty()) 1 else 0)
            while (b.counts.size > KEEP_IDS) b.counts.remove(b.counts.keys.first())
            b.at = now; b.priority = pri
            list.add(b)
            while (list.size > KEEP) list.removeAt(0)
            true
        }
        if (changed) onChange?.invoke()
        return changed
    }

    /** Bildirim telefonda silindi: uygulamanın sayısı o bildirimin taşıdığı kadar düşer; son bildirimi de gittiyse satırı kalkar. */
    fun remove(id: String) {
        val changed = synchronized(list) {
            val b = list.firstOrNull { g -> g.counts.containsKey(id) || g.items.any { it.id == id } } ?: return
            b.items.removeAll { it.id == id }
            b.counts.remove(id)
            if (b.items.isEmpty()) list.remove(b)
            true
        }
        if (changed) onChange?.invoke()
    }

    /** Sürücü perdede uygulamanın satırına dokundu: o uygulamanın bütün bildirimleri kalkar. */
    fun removePkg(pkg: String) {
        val changed = synchronized(list) { list.removeAll { it.pkg == pkg } }
        if (changed) onChange?.invoke()
    }

    fun clear() {
        val changed = synchronized(list) { val had = list.isNotEmpty(); list.clear(); had }
        if (changed) onChange?.invoke()
    }

    private fun prune(now: Long) { list.removeAll { now - it.at > TTL_MS || it.at - now > 60_000L } }

    /** Süresi dolmamış bildirimler (uygulama başına saklananlar), en yenisi başta. */
    fun fresh(now: Long): List<Notice> = synchronized(list) {
        prune(now)
        list.flatMap { it.items }.sortedByDescending { it.at }
    }

    /** Süresi dolmamış uygulama satırları, en yenisi başta. Başlık / metin son bildirimindir. */
    fun groups(now: Long): List<Group> = synchronized(list) {
        prune(now)
        list.reversed().map { b -> val l = b.items.last(); Group(b.pkg, b.count, b.at, l.title, l.text, b.priority) }
    }

    /** Perdenin durumu: bildirimlere ne kadar yer var. */
    enum class Phase { WAIT, OFFER, JOB, IN_CAR }

    /**
     * Perdede görünecek satırlar. [priority] (ödeme) satırları sınırın dışındadır ve hep görünür; kalanlardan beklerken
     * en çok 2, teklifte ve iş sürerken 1 uygulama, gerisi [more] ("+N bildirim daha · M uygulama"). Yolcu araçtayken
     * uygulama satırı çizilmez, yalnız [quiet] ("Bildirimler sessizde · N bekliyor").
     */
    data class Plan(val priority: List<Group>, val rows: List<Group>, val moreCount: Int, val moreApps: Int, val quietCount: Int) {
        val more: String get() = if (moreCount > 0) "+$moreCount bildirim daha · $moreApps uygulama" else ""
        val quiet: String get() = if (quietCount > 0) "Bildirimler sessizde · $quietCount bekliyor" else ""
        val empty: Boolean get() = priority.isEmpty() && rows.isEmpty() && moreCount == 0 && quietCount == 0
        /** Değişiklik imzası (perde yalnız görünen bir şey değişince yeniden çizer). */
        fun sig(now: Long): String = (priority + rows).joinToString(",") { it.pkg + it.count + it.text + ago(it.at, now) } + "|$moreCount|$moreApps|$quietCount"
    }

    const val MAX_PRIORITY = 2

    fun plan(groups: List<Group>, phase: Phase): Plan {
        val pri = groups.filter { it.priority }.take(MAX_PRIORITY)
        val rest = groups.filter { g -> pri.none { it.pkg == g.pkg } }
        if (phase == Phase.IN_CAR) return Plan(pri, emptyList(), 0, 0, rest.sumOf { it.count })
        val max = if (phase == Phase.WAIT) 2 else 1
        val hidden = rest.drop(max)
        return Plan(pri, rest.take(max), hidden.sumOf { it.count }, hidden.size, 0)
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
