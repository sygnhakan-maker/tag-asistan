package com.hakan.tagasistan

/**
 * v0.9.14: işin çekirdeği. Android'e dokunmayan, kayıtlarla sınanabilen üç parça:
 *  - [MapsScreen]: Haritalar ekranında ne var (navigasyon / önizleme / varış ekranı), hedef ve mesafe
 *  - [RouteCheck]: Haritalar'ın açtığı rota Martı'nın yazdığı işe mi ait
 *  - [JobQueue]: yapılacak işler tek sırada; biri öbürünü silmez
 * Her kuralın yanında hangi kayıttan çıktığı yazar.
 */
object MapsScreen {
    enum class Kind { NONE, NAV, PREVIEW, ARRIVED, SEARCHING, OTHER }

    data class View(val kind: Kind, val hedef: String = "", val km: Double? = null, val etaMin: Int? = null) {
        /** Rota ile ilgili bir şey açık (kapatılmadan yeni rota istenmez). */
        val routeUi get() = kind == Kind.NAV || kind == Kind.PREVIEW || kind == Kind.ARRIVED || kind == Kind.SEARCHING
    }

    private val etaRe = Regex("""hedefinize varacaksınız:\s*(?:(\d+)\s*sa\.?\s*)?(\d+)\s*dk""", RegexOption.IGNORE_CASE)
    private val navKmRe = Regex("""Kalan mesafe:\s*([\d.,]+)\s*(km|m)\b""", RegexOption.IGNORE_CASE)
    private val previewKmRe = Regex("""^\(([\d.,]+)\s*(km|m)\)$""")

    private fun km(num: String, unit: String): Double? {
        val v = BankParser.number(num) ?: return null
        return if (unit.equals("m", true)) v / 1000.0 else v
    }

    fun parse(t: List<String>): View {
        if (t.isEmpty()) return View(Kind.NONE)
        val start = t.any { it.equals("Başla", true) || it.equals("Başlat", true) }
        val navOn = t.any { it.equals("Navigasyonu kapat", true) }
        val hedef = t.firstOrNull { it.startsWith("Hedef,", true) }?.substringAfter(",")?.trim().orEmpty()
        return when {
            // Önizleme: süren navigasyonun üstünde de açılabilir (13.12 20:54), o yüzden önce buna bakılır
            start -> View(Kind.PREVIEW, hedef,
                t.firstNotNullOfOrNull { s -> previewKmRe.find(s.trim())?.let { km(it.groupValues[1], it.groupValues[2]) } })
            navOn -> View(Kind.NAV, hedef,
                t.firstNotNullOfOrNull { s -> navKmRe.find(s)?.let { km(it.groupValues[1], it.groupValues[2]) } },
                t.firstNotNullOfOrNull { s -> etaRe.find(s)?.let { (it.groupValues[1].toIntOrNull() ?: 0) * 60 + it.groupValues[2].toInt() } })
            t.any { it.startsWith("Varış noktası", true) || it.equals("Yeniden Başlat", true) } -> View(Kind.ARRIVED, hedef)
            t.any { it.contains("En iyi rota bulunuyor", true) } || hedef.isNotBlank() -> View(Kind.SEARCHING, hedef)
            else -> View(Kind.OTHER)
        }
    }
}

object RouteCheck {
    /** Sonuç: [ok] değilse [why] sürücüye ve kayda yazılır. */
    data class Result(val ok: Boolean, val why: String = "")

    private fun fmt(v: Double) = String.format(java.util.Locale("tr", "TR"), "%.1f", v)

    /** İki mesafe arasında kabul edilen fark: 1 km ya da Martı'nın yazdığının dörtte biri (hangisi büyükse). */
    fun slack(martiKm: Double) = maxOf(1.0, martiKm * 0.25)

    private fun norm(s: String) = s.lowercase(java.util.Locale("tr", "TR")).filter { it.isLetterOrDigit() }

    /**
     * Haritalar'ın açtığı rota bu işin mi?
     *  - [martiKm]: Martı panelinde yazan "N km uzaklıkta" (Yol Tarifi'ne basılırken okunan)
     *  - [mapsKm], [hedef]: Haritalar'ın gösterdiği
     *  - [prevHedef]: bir önceki rotanın hedefi
     *  - [fresh]: Martı'nın mesafesi az önce yazıldı (kabulün / yolcu almanın hemen ardı). Değilse araç yol almış
     *    olabilir, Haritalar'ın daha kısa göstermesi doğaldır; yalnız fazlasına bakılır.
     * Kayıtlar: 14.12 15:47 Haritalar 5,7 km · Martı 2,5 km (önceki işin adresi); 14.12 03:23 6,5 km · 5,0 km;
     * 14.12 00:12 15 km · 4,7 km. Doğru rotalarda fark en çok 0,9 km (4,6 → 5,5).
     */
    fun check(martiKm: Double?, mapsKm: Double?, hedef: String, prevHedef: String, fresh: Boolean): Result {
        if (hedef.isNotBlank() && prevHedef.isNotBlank() && norm(hedef) == norm(prevHedef))
            return Result(false, "Haritalar önceki işin adresini gösteriyor ($hedef)")
        if (martiKm == null || mapsKm == null) return Result(true)
        val s = slack(martiKm)
        if (mapsKm > martiKm + s) return Result(false, "Haritalar ${fmt(mapsKm)} km gösteriyor, Martı ${fmt(martiKm)} km diyor")
        if (fresh && mapsKm < martiKm - s) return Result(false, "Haritalar ${fmt(mapsKm)} km gösteriyor, Martı ${fmt(martiKm)} km diyor")
        return Result(true)
    }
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
        if (running?.same(t) == true || q.any { it.same(t) }) return false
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
