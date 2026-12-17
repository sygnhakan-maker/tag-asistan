package com.hakan.tagasistan

/**
 * v0.9.14: işin çekirdeği. Android'e dokunmayan, kayıtlarla sınanabilen üç parça:
 *  - [MapsScreen]: Haritalar ekranında ne var (navigasyon / önizleme / varış ekranı), hedef ve mesafe
 *  - [RouteCheck]: Haritalar'ın açtığı rota Martı'nın yazdığı işe mi ait
 *  - [JobQueue]: yapılacak işler tek sırada; biri öbürünü silmez
 * Her kuralın yanında hangi kayıttan çıktığı yazar.
 */
object MapsScreen {
    /**
     * [STOP_MENU]: 17.12 kaydı (14:05:31): çok duraklı navigasyonda "Navigasyonu kapat"a basınca açılan "Sonraki durağı
     * kaldır / Navigasyondan çık" seçim penceresi. OTHER sayılıyordu; Haritalar "temiz" sanıldı, pencere açık kaldı.
     */
    enum class Kind { NONE, NAV, PREVIEW, ARRIVED, SEARCHING, OTHER, STOP_MENU }

    data class View(
        val kind: Kind, val hedef: String = "", val km: Double? = null, val etaMin: Int? = null,
        /** Hedef arama / seçme ekranı: sürücü Haritalar'da hedefi kendi arıyor ([Kind.SEARCHING] ile birlikte gelir). */
        val search: Boolean = false,
    ) {
        /** Rota ile ilgili bir şey açık (kapatılmadan yeni rota istenmez). */
        val routeUi get() = kind == Kind.NAV || kind == Kind.PREVIEW || kind == Kind.ARRIVED || kind == Kind.SEARCHING ||
            kind == Kind.STOP_MENU   // 17.12 kaydı: durak/çıkış seçim penceresi de rota katmanıdır (temiz sayılmaz)
    }

    private val etaRe = Regex("""hedefinize varacaksınız:\s*(?:(\d+)\s*sa\.?\s*)?(\d+)\s*dk""", RegexOption.IGNORE_CASE)
    private val navKmRe = Regex("""Kalan mesafe:\s*([\d.,]+)\s*(km|m)\b""", RegexOption.IGNORE_CASE)
    private val previewKmRe = Regex("""^\(([\d.,]+)\s*(km|m)\)$""")

    private fun km(num: String, unit: String): Double? {
        val v = BankParser.number(num) ?: return null
        return if (unit.equals("m", true)) v / 1000.0 else v
    }

    /**
     * Hedef arama / seçme ekranı mı ("Varış noktası seçin", "Başlangıç konumunu seçin", "Harita üzerinde seçin"; arama
     * kutusu: "Yukarı git" + "Sesli arama")? Haritalar'ın ana ekranı ("Burada arayın") arama ekranı sayılmaz.
     * 15.12 03:09 kaydı: sürücü köprü kapalı diye başka hedef ararken bu ekran "Varış noktası" yazısı yüzünden
     * varış ekranı sanıldı; 4,5 km uzaktayken yolcuya "150 metre kaldı" yazıldı, Adresteyim denendi, yolcu arandı.
     */
    fun isSearch(t: List<String>): Boolean {
        fun has(x: String) = t.any { it.trim().equals(x, true) }
        return has("Varış noktası seçin") || has("Başlangıç konumunu seçin") || has("Harita üzerinde seçin") ||
            (has("Yukarı git") && has("Sesli arama") && !has("Burada arayın"))
    }

    /**
     * Gerçek varış ekranı: "Varış noktası:" (iki noktayla) ya da "Yeniden Başlat". 36 kaydın hepsinde varış ekranı
     * tam olarak "Varış noktası:" yazar (85 kez) ve "Yeniden Başlat" düğmesi vardır; "Varış noktası seçin" yalnız
     * arama ekranındadır.
     */
    fun isArrived(t: List<String>) =
        t.any { it.trim().startsWith("Varış noktası:", true) || it.trim().equals("Yeniden Başlat", true) }

    /** Çok duraklı navigasyonun "Sonraki durağı kaldır / Navigasyondan çık" penceresi açık mı. */
    fun isStopMenu(t: List<String>) =
        t.any { it.trim().equals(EXIT_NAV, true) || it.trim().equals("Sonraki durağı kaldır", true) }

    const val EXIT_NAV = "Navigasyondan çık"

    fun parse(t: List<String>): View {
        if (t.isEmpty()) return View(Kind.NONE)
        // 17.12 kaydı (14:05:31): pencere navigasyonun üstünde açılır (modal), o yüzden en önce
        if (isStopMenu(t)) return View(Kind.STOP_MENU)
        val start = t.any { it.equals("Başla", true) || it.equals("Başlat", true) }
        val navOn = t.any { it.equals("Navigasyonu kapat", true) }
        val hedef = t.firstOrNull { it.startsWith("Hedef,", true) }?.substringAfter(",")?.trim().orEmpty()
        return when {
            // Arama ekranı önizlemenin üstünde de açılır (15.12 03:09:10: altta "Başla" duruyordu), o yüzden en önce
            isSearch(t) -> View(Kind.SEARCHING, hedef, search = true)
            // Önizleme: süren navigasyonun üstünde de açılabilir (13.12 20:54), o yüzden önce buna bakılır
            start -> View(Kind.PREVIEW, hedef,
                t.firstNotNullOfOrNull { s -> previewKmRe.find(s.trim())?.let { km(it.groupValues[1], it.groupValues[2]) } })
            navOn -> View(Kind.NAV, hedef,
                t.firstNotNullOfOrNull { s -> navKmRe.find(s)?.let { km(it.groupValues[1], it.groupValues[2]) } },
                t.firstNotNullOfOrNull { s -> etaRe.find(s)?.let { (it.groupValues[1].toIntOrNull() ?: 0) * 60 + it.groupValues[2].toInt() } })
            isArrived(t) -> View(Kind.ARRIVED, hedef)
            t.any { it.contains("En iyi rota bulunuyor", true) } || hedef.isNotBlank() -> View(Kind.SEARCHING, hedef)
            else -> View(Kind.OTHER)
        }
    }
}

object RouteCheck {
    /** Sonuç: [ok] değilse [why] sürücüye ve kayda yazılır. */
    /**
     * [compared]: rota gerçekten bir şeyle (mesafe ya da sokak) karşılaştırıldı. 16.12 kaydı (03:21): Martı'nın mesafesi
     * okunamadığında karşılaştırma yapılmadan "doğrulandı" yazılıyordu; artık kayda "karşılaştırılamadı" yazılır
     * (akış davranışı aynı: [ok] yine true).
     */
    data class Result(
        val ok: Boolean, val why: String = "", val compared: Boolean = true,
        /**
         * 17.12 kaydı: hedef kesin yanlış: Haritalar önceki adresi gösteriyor (yalnız önizlemede okunabilir) ya da varışta
         * mesafe Martı'nınkinin iki katını aşıyor ([grossOver]). Varışta açık navigasyon yalnız bu durumda kapatılır.
         */
        val wrongDest: Boolean = false,
    )

    private fun fmt(v: Double) = String.format(java.util.Locale("tr", "TR"), "%.1f", v)

    /**
     * İki mesafe arasında kabul edilen fark: 1,25 km ya da Martı'nın yazdığının dörtte biri (hangisi büyükse).
     * 14.12 22:45: doğru rotada Martı 3,5 km · Haritalar 4,6 km (fark 1,1). Yanlış rotalarda en küçük fark 1,5 (03:23).
     */
    fun slack(martiKm: Double) = maxOf(1.25, martiKm * 0.25)

    private val TR = java.util.Locale("tr", "TR")
    private fun norm(s: String) = s.lowercase(TR).filter { it.isLetterOrDigit() }

    private val streetTypes = mapOf(
        "cd" to "cd", "cad" to "cd", "caddesi" to "cd", "cadde" to "cd",
        "sk" to "sk", "sok" to "sk", "sokak" to "sk", "sokağı" to "sk",
        "blv" to "blv", "bulvarı" to "blv", "bulvar" to "blv",
    )

    private fun words(s: String) = s.lowercase(TR).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        .map { streetTypes[it] ?: it }

    /**
     * Martı adresindeki sokak adı: "ATAŞEHIR, Sedef Cd 2/2B3, 34642 Ataşehir/İstanb..." → "sedefcd".
     * Sokak türü (Cd/Sk/Blv) yoksa ya da ad çok kısaysa null: eşleşme aranmaz.
     */
    fun streetKey(martiAddr: String): String? {
        val part = martiAddr.split(",").map { it.trim() }.drop(1).firstOrNull { p -> words(p).any { it in streetTypes.values } }
            ?: return null
        val w = words(part)
        val i = w.indexOfFirst { it in streetTypes.values }
        if (i <= 0) return null
        val name = w.take(i).joinToString("")
        return if (name.length >= 4) name + w[i] else null
    }

    /** Haritalar'ın hedefi Martı'nın yazdığı sokakta mı ("…Sedef Cd. N Fes Lounge Pub Blok No:2/2B4…"). */
    fun sameStreet(martiAddr: String, hedef: String): Boolean {
        val key = streetKey(martiAddr) ?: return false
        return hedef.isNotBlank() && words(hedef).joinToString("").contains(key)
    }

    /**
     * Haritalar'ın açtığı rota bu işin mi?
     *  - [martiKm]: Martı panelinde yazan "N km uzaklıkta" (Yol Tarifi'ne basılırken okunan)
     *  - [mapsKm], [hedef]: Haritalar'ın gösterdiği
     *  - [prevHedef]: bir önceki rotanın hedefi
     *  - [fresh]: Martı'nın mesafesi az önce yazıldı (kabulün / yolcu almanın hemen ardı). Değilse araç yol almış
     *    olabilir, Haritalar'ın daha kısa göstermesi doğaldır; yalnız fazlasına bakılır.
     *  - [martiAddr]: Martı panelindeki adres. Haritalar'ın hedefi aynı sokaktaysa mesafe farkına bakılmaz.
     * Kayıtlar: 14.12 15:47 Haritalar 5,7 km · Martı 2,5 km (önceki işin adresi); 14.12 03:23 6,5 km · 5,0 km;
     * 14.12 00:12 15 km · 4,7 km. Doğru rotalarda fark en çok 1,1 km (3,5 → 4,6).
     */
    fun check(
        martiKm: Double?, mapsKm: Double?, hedef: String, prevHedef: String, fresh: Boolean, martiAddr: String = "",
        drop: Boolean = false, martiMin: Int? = null, mapsMin: Int? = null,
    ): Result {
        if (hedef.isNotBlank() && prevHedef.isNotBlank() && norm(hedef) == norm(prevHedef))
            return Result(false, "Haritalar önceki adresi gösteriyor ($hedef)", wrongDest = true)
        if (martiKm == null || mapsKm == null) return Result(true, compared = false)
        if (sameStreet(martiAddr, hedef)) return Result(true)
        val s = slack(martiKm)
        // 17.12 kaydı (12:32): varışta Martı 22,5 km / 37 dk, Haritalar ücretli yoldan 33 km / 28 dk. Rota doğruydu ama
        // "uyuşmadı" sayılıp yolcu araçtayken navigasyon iki kez kapatıldı. Eşik (slack) aynı; varış bacağında Haritalar'ın
        // süresi Martı'nınkinden kısa ise ([fastRoute]) uzun mesafe "uzun ama hızlı rota" sayılır.
        if (mapsKm > martiKm + s && drop && fastRoute(martiKm, mapsKm, martiMin, mapsMin))
            return Result(true, "uzun ama hızlı rota: Haritalar ${fmt(mapsKm)} km / $mapsMin dk, Martı ${fmt(martiKm)} km / $martiMin dk")
        // 17.12 kaydı (23:23:59, 249 TL'lik iş): alışta Martı 2,6 km / 9 dk, Haritalar 4,7 km / 9 dk. Rota doğruydu ama alışta
        // süre hiç karşılaştırılmıyordu; "uyuşmadı" sayılıp navigasyon iki kez kapatıldı, iş iptalle bitti. Alışta süre
        // uyuşuyorsa ([pickupTimeOk]) mesafe farkı (şehir içi dolambaç / tek yön) uyuşmazlık sayılmaz.
        // Mesafe iki katını aşıyorsa ([grossOver]; 14.12 00:12: 15 km · 4,7 km, başka adres) süre ne olursa olsun uyuşmaz.
        if (mapsKm > martiKm + s && !drop && !grossOver(martiKm, mapsKm) && pickupTimeOk(martiMin, mapsMin))
            return Result(true, "süre uyuşuyor: Haritalar ${fmt(mapsKm)} km / $mapsMin dk, Martı ${fmt(martiKm)} km / $martiMin dk")
        // 17.12 inceleme kaydı: navigasyon ekranı hedefi yazmaz ([RouteOwner]), o yüzden çalışan navigasyonda "önceki adres"
        // ölçütü hiç tutmuyordu ve varışta yanlış rota hiçbir mesafede kapatılmıyordu. Varışta Haritalar Martı'nın iki
        // katından fazlasını gösteriyorsa ([fastRoute]'un mesafe üst sınırı) hedef kaba ölçüyle yanlış sayılır.
        if (mapsKm > martiKm + s)
            return Result(false, "Haritalar ${fmt(mapsKm)} km gösteriyor, Martı ${fmt(martiKm)} km diyor",
                // 17.12 kaydı (23:24:17): alışta da açık navigasyon yalnız hedef kaba ölçüyle kesin yanlışsa kapatılır
            wrongDest = grossOver(martiKm, mapsKm))
        // 17.12 inceleme: alışta Haritalar belirgin kısa (ör. önceki işin yakındaki adresi) ise hedef yanlış sayılır, açık
        // navigasyon eskisi gibi kapatılır.
        if (fresh && mapsKm < martiKm - s) return Result(false, "Haritalar ${fmt(mapsKm)} km gösteriyor, Martı ${fmt(martiKm)} km diyor",
            wrongDest = !drop)
        return Result(true)
    }

    /** 17.12 inceleme kaydı: Haritalar'ın mesafesi Martı'nınkinin iki katını aşıyor (uzun ama hızlı rota bile olamaz). */
    fun grossOver(martiKm: Double, mapsKm: Double): Boolean = mapsKm > martiKm * 2

    /**
     * 17.12 kaydı: Haritalar daha uzun ama daha hızlı yolu (otoyol / ücretli) seçmiş: süresi Martı'nınkinin en çok %10
     * fazlası ve mesafesi en çok iki katı. Süre okunamadıysa false (eski kural geçerli).
     */
    fun fastRoute(martiKm: Double, mapsKm: Double, martiMin: Int?, mapsMin: Int?): Boolean =
        martiMin != null && mapsMin != null && martiMin > 0 && mapsMin > 0 &&
            mapsMin <= martiMin * 1.1 && mapsKm <= martiKm * 2

    /**
     * 17.12 kaydı (23:23:59): alış bacağında Haritalar'ın süresi Martı'nınkiyle uyuşuyor mu: en çok %25 + 2 dk fazlası.
     * Süre okunamadıysa false (mesafe kuralı geçerli).
     */
    fun pickupTimeOk(martiMin: Int?, mapsMin: Int?): Boolean =
        martiMin != null && mapsMin != null && martiMin > 0 && mapsMin > 0 && mapsMin <= martiMin * 1.25 + 2

    /**
     * 16.12 kaydı (03:21, "Uzak Eşleşme Bonusu"lu iş): Martı panelinde alış mesafesi okunamadı ("Martı: ? km"), rota
     * hiçbir şeyle karşılaştırılmadı. Alış bacağında panelin mesafesi ([legKm]) yoksa kabul edilen teklifin alış mesafesi
     * ([offerPickupKm]) yedek olarak kullanılır. Varış bacağında teklifin alış mesafesi anlamsızdır: kullanılmaz.
     */
    fun martiKm(legKm: Double?, offerPickupKm: Double?, drop: Boolean): Double? =
        legKm ?: offerPickupKm?.takeIf { !drop && it > 0.0 }
}

/**
 * Yapılacak işler tek sırada durur ve sırayla yapılır. Araya acil bir iş girerse (kod, bitir, iptal) yarım kalan iş
 * silinmez, sıranın başına geri konur. (Kayıtlar: 14.12 15:47 "Yol tarifi" düğmesi kabul mesajını ve aramayı sildi;
 * 14.12 03:23 yolcuya cevap hiç gitmedi; 14.12 00:11 ve 00:30 arama "kod" başlayınca düştü.)
 */
class JobQueue {
    enum class Kind { ROUTE, MSG, CALL, ARRIVE, CHAT_READ }

    class Task(
        val kind: Kind,
        /** MSG: gönderilecek yazı ve yazılamazsa basılacak hazır cevap. */
        val text: String = "",
        val chip: String? = null,
        /** Neden sıraya girdi (kayıt ve "bu hâlâ gerekli mi" kararı için): "kabul", "yaklaşma", "perde", "cevap"… */
        val why: String = "",
        /** Sürücü kendi istedi (perde düğmesi): otomatik kısıtlar uygulanmaz. */
        val byDriver: Boolean = false,
        val createdAt: Long = 0L,
        /** MSG(cevap): cevabın ait olduğu yolcu mesajının anı (0: bilinmiyor, [createdAt] sayılır), bkz. [ReplyOrder]. */
        val askedAt: Long = 0L,
    ) {
        var tries = 0
        /** İşin asıl adımı yapıldı (mesaj gitti, arama yapıldı, Adresteyim'e basıldı): yarıda kesilse de yeniden yapılmaz. */
        var done = false
        fun same(o: Task) = kind == o.kind && (kind != Kind.MSG || text == o.text)
        override fun toString() = when (kind) {
            Kind.MSG -> "mesaj($why)"; Kind.ROUTE -> "rota($why)"; Kind.CALL -> "arama($why)"
            Kind.ARRIVE -> "adresteyim($why)"; Kind.CHAT_READ -> "sohbet oku"
        }
    }

    private val q = ArrayDeque<Task>()
    var running: Task? = null
        private set

    val size get() = q.size
    fun has(kind: Kind) = running?.kind == kind || q.any { it.kind == kind }
    fun pending(): List<Task> = q.toList()

    /** Sıraya ekler; aynısı zaten sırada ya da çalışıyorsa eklemez. [front]: sıranın başına. */
    fun add(t: Task, front: Boolean = false): Boolean {
        // 17.12 kaydı (22:27:32): "Tekrar Rota Al" geldiğinde çalışan rota(kabul) Yol Tarifi'ne konum değişmeden önce
        // basmıştı; "Zaten sırada: rota(konum değişti)" denip yeni konuma rota alınmadı. Konum değişikliği rotası ayrı iştir:
        // yalnız bir başka konum değişikliği rotası çalışıyor / bekliyorsa eklenmez; bekleyen eski rotaların yerini alır.
        if (Reroute.isReroute(t)) {
            if (running?.let { Reroute.isReroute(it) } == true || q.any { Reroute.isReroute(it) }) return false
            // 17.12 kaydı (inceleme): sürücünün perdeden istediği bekleyen "Yol tarifi" de siliniyordu; otomatik rota görüşmede
            // başlamadığından 17:42:30'daki gibi rota alınmıyordu. Sürücünün rotası Martı'dan güncel konumu zaten alır:
            // o bekliyorsa konum değişikliği rotası eklenmez, yalnız otomatik rotaların yerini alır.
            if (q.any { it.kind == Kind.ROUTE && it.byDriver }) return false
            q.removeAll { it.kind == Kind.ROUTE && !it.byDriver }
            if (front) q.addFirst(t) else q.addLast(t)
            return true
        }
        if (running?.same(t) == true) return false
        // 17.12 kaydı (17:42:30): bekleyen rota(kabul) görüşme yüzünden başlamıyordu (görüşmede yalnız sürücünün işi başlar);
        // sürücünün perdeden bastığı "Yol tarifi" "Zaten sırada" diye yutuldu, rota 1 dk 44 sn hiç alınmadı. Sıradaki aynı
        // otomatik işin yerine sürücünün işi geçer (otomatik kısıtlar sürücünün işine uygulanmaz).
        val auto = if (t.byDriver) q.firstOrNull { it.same(t) && !it.byDriver } else null
        if (auto != null) {
            q.remove(auto)
            if (front) q.addFirst(t) else q.addLast(t)
            return true
        }
        if (q.any { it.same(t) }) return false
        if (front) q.addFirst(t) else q.addLast(t)
        return true
    }

    /** Sıradaki ilk işi çalışmaya alır ([wanted] yanlışsa o iş düşer). */
    fun take(wanted: (Task) -> Boolean, dropped: (Task) -> Unit = {}): Task? {
        if (running != null) return null
        while (true) {
            val t = q.removeFirstOrNull() ?: return null
            if (!wanted(t)) { dropped(t); continue }
            running = t
            return t
        }
    }

    /**
     * Çalışan iş bitti. [interrupted]: başka bir iş araya girdiği için yarıda kaldı → başa geri konur (en çok 3 kez).
     * Geri konduysa true döner.
     */
    fun finished(interrupted: Boolean): Boolean {
        val t = running ?: return false
        running = null
        if (!interrupted || ++t.tries >= 3) return false
        q.addFirst(t)
        return true
    }

    fun remove(pred: (Task) -> Boolean) { q.removeAll(pred) }
    fun clear() { q.clear(); running = null }
}
