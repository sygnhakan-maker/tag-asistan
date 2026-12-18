package com.hakan.tagasistan

import java.util.Locale

/**
 * Tam temizliğin doğrulamaları (16.12 sürücü şikâyeti: "Baloncuğa 3 kez tıklayınca her şeyi kapatma düzgün çalışmıyor,
 * arka planda kalıyor, bildirimler temizlenmiyor"). 12:25 kaydı: "Tümünü kapat" son uygulamalar açıldıktan 0,7 sn sonra
 * bulundu / basıldı, 0,46 sn sonra HOME yapıldı; basışın işe yarayıp yaramadığına hiç bakılmadı.
 * Buradaki her şey saftır (Android'e dokunmaz) ve birim testlidir; işi yapan taraf [MartiAccessibilityService]'tedir.
 *
 *  - [ForceStop]: iş yokken Martı, Haritalar ve YouTube Music Ayarlar > Uygulama bilgisi > "Durmaya zorla" ile durur.
 *  - [Settle]: ekran oturdu mu (iki ardışık okumada aynı ya da en çok [Settle.MAX_MS]).
 *  - [RecentsRead]: son uygulamalar ekranında kalan kart var mı, "Tümünü kapat" hâlâ görünüyor mu, ekran boş mu.
 *  - [ShadeRead]: bildirim panelinde kalan bildirimlerin uygulama adları.
 *  - [CleanVerdict]: "Temizlik bitti" satırının sonu: "tamamen temiz" ya da "kalan: …".
 */
private fun normText(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase(Locale("tr", "TR"))

/** Ayarlar > Uygulama bilgisi > "Durmaya zorla" (Samsung One UI Türkçe; İngilizce; Pixel Türkçe "Zorla durdur"). */
object ForceStop {
    const val MAPS = "com.google.android.apps.maps"
    const val YT_MUSIC = "com.google.android.apps.youtube.music"

    /** Ana düğme metinleri. */
    val BUTTON_TEXTS = listOf("Durmaya zorla", "Zorla durdur", "Force stop")
    /** Onay penceresindeki düğme metinleri ("Durmaya zorla" da onay düğmesi olabilir). */
    val CONFIRM_TEXTS = listOf("Tamam", "OK", "Durmaya zorla", "Zorla durdur", "Force stop")
    /** Uygulama başına en uzun süre. */
    const val PER_APP_MS = 3_000L
    /** Bundan sonra yeni uygulamaya geçilmez (tam temizliğin başından beri; Tümünü kapat'a ve son kontrole süre kalsın). */
    const val BUDGET_MS = 9_000L

    /**
     * Durdurulacak paketler, sırayla (Martı paketi ayardan gelir). Yüklü olmayan atlanır (çağıran tarafta).
     * 17.12 sürücü isteği ("acile bastığımda her şeyi kapatacak"): koşul yok; Martı Meşgul doğrulanmasa da, iş sürse de,
     * araç (Android Auto) bağlı olsa da üçü de durur.
     */
    fun targets(marti: String): List<Pair<String, String>> =
        listOf(marti to "Martı", MAPS to "Google Haritalar", YT_MUSIC to "YouTube Music").distinctBy { it.first }

    fun matchesButton(s: String?): Boolean = !s.isNullOrBlank() && BUTTON_TEXTS.any { normText(it) == normText(s) }

    /** Ana düğme: metni tutan ilk aday; yoksa -1. Adaylar: (metin ya da açıklama, kimlik). */
    fun pickButton(nodes: List<Pair<String?, String?>>): Int = nodes.indexOfFirst { matchesButton(it.first) }

    /**
     * Onay düğmesi. Sıra: kimliği "android:id/button1" olan (AlertDialog'un olumlu düğmesi) → "Tamam" / "OK" →
     * ana düğmeden ([mainIndex]) BAŞKA bir "Durmaya zorla". Ana düğmeye ikinci kez basılmaz. Yoksa -1.
     */
    fun pickConfirm(nodes: List<Pair<String?, String?>>, mainIndex: Int = -1): Int {
        fun isText(s: String?) = !s.isNullOrBlank() && CONFIRM_TEXTS.any { normText(it) == normText(s) }
        val b1 = nodes.indexOfFirst { it.second?.endsWith(":id/button1") == true && (it.first.isNullOrBlank() || isText(it.first)) }
        if (b1 >= 0) return b1
        val ok = nodes.indexOfFirst { val n = it.first?.let(::normText); n == "tamam" || n == "ok" }
        if (ok >= 0) return ok
        return nodes.indices.firstOrNull { it != mainIndex && matchesButton(nodes[it].first) } ?: -1
    }

    /** Her uygulamanın sonucu (kayıt satırı için). */
    enum class Result(val label: String) {
        STOPPED("durduruldu"),
        STOPPED_UNVERIFIED("onaylandı (düğme kapanmadı, doğrulanamadı)"),
        ALREADY("zaten durmuş (düğme kapalı)"),
        NOT_INSTALLED("yüklü değil, atlandı"),
        NO_BUTTON("'Durmaya zorla' bulunamadı"),
        NO_CONFIRM("onay penceresinde 'Tamam' bulunamadı"),
        NOT_OPENED("uygulama bilgisi açılamadı"),
        NO_TIME("süre kalmadı, atlandı"),
    }
}

/** Ekran oturdu mu: iki ardışık okuma aynı imzayı verdi ya da [maxMs] geçti. */
class Settle(private val t0: Long, private val maxMs: Long = MAX_MS) {
    private var last: String? = null
    var reason = ""; private set

    fun feed(sig: String, now: Long): Boolean {
        val same = last != null && last == sig && sig.isNotEmpty()
        last = sig
        if (same) { reason = "ekran oturdu (${now - t0} ms)"; return true }
        if (now - t0 >= maxMs) { reason = "ekran $maxMs ms'de oturmadı, yine de devam"; return true }
        return false
    }

    // 16.12 kaydı (20:58:18, 21:02:41): son uygulamalar 600 ms'de oturmadı; 900 ms
    companion object { const val MAX_MS = 900L }
}

/** Son uygulamalar ekranının okunuşu. */
object RecentsRead {
    data class Node(val text: String?, val desc: String?, val id: String?, val cls: String?)
    data class Result(val empty: Boolean, val closeAll: Boolean, val cards: Int, val names: List<String>) {
        /** Kalan uygulama yok: boş ekran yazısı ya da ne düğme ne kart (One UI "Tümünü kapat"tan sonra ana ekrana döner). */
        val clean: Boolean get() = empty || (!closeAll && cards == 0)
    }

    /** "Son kullanılan uygulama yok" ve benzerleri (One UI Türkçe / İngilizce, Pixel). İçeren eşleşme. */
    val EMPTY_TEXTS = listOf("Son kullanılan uygulama yok", "Son kullanılan öğe yok", "Yakın zamanda kullanılan öğe yok",
        "Son kullanılanlar yok", "No recent items", "No recent apps", "No recently used apps")

    private fun isEmptyText(s: String?) = !s.isNullOrBlank() && EMPTY_TEXTS.any { normText(s).contains(normText(it)) }

    /** Kart düğümü: sınıfı "TaskView" ile biten ya da kimliği "task_view" / "task" olan; yoksa "snapshot" kimlikliler. */
    private fun isTask(n: Node): Boolean {
        val c = n.cls?.substringAfterLast('.') ?: ""
        val id = n.id?.substringAfterLast('/')?.lowercase(Locale.US) ?: ""
        return c.endsWith("TaskView") || id == "task_view" || id == "task" || id == "task_view_container"
    }
    private fun isSnapshot(n: Node): Boolean {
        val id = n.id?.substringAfterLast('/')?.lowercase(Locale.US) ?: ""
        return id == "snapshot" || id == "task_thumbnail" || id == "thumbnail"
    }

    fun read(nodes: List<Node>): Result {
        val empty = nodes.any { isEmptyText(it.text) || isEmptyText(it.desc) }
        val closeAll = CloseAll.pick(nodes.map { (it.text ?: it.desc) to it.id }) >= 0
        var cards = nodes.filter(::isTask)
        if (cards.isEmpty()) cards = nodes.filter(::isSnapshot)
        val names = cards.mapNotNull { n -> (n.desc ?: n.text)?.trim()?.takeIf { it.isNotEmpty() && !CloseAll.matchesText(it) } }
            .map { it.substringBefore(',').trim() }   // Pixel: "YouTube Music, kilitli" gibi ekler
            .filter { it.isNotEmpty() }.distinct()
        return Result(empty, closeAll, if (empty) 0 else cards.size, if (empty) emptyList() else names)
    }

    /** Kayıt metni: "kalan: X, Y (kilitli olabilir)" ya da "boş". */
    fun describe(r: Result): String = when {
        r.clean -> "boş"
        r.names.isNotEmpty() -> "kalan: ${r.names.joinToString(", ")} (kilitli olabilir)"
        r.cards > 0 -> "kalan: ${r.cards} kart (adı okunamadı; kilitli olabilir)"
        else -> "kalan: ? ('Tümünü kapat' hâlâ görünüyor)"
    }
}

/**
 * 17.12 23:41 kaydı (Acil düğmesi, sürücü: "hiçbir şeyi kapatmıyor"): son uygulamalar açıldı, 2,1 sn boyunca ne
 * "Tümünü kapat" ne kart ne "son kullanılan uygulama yok" yazısı görüldü; adım bunu "temiz" sayıp geçti, son kontrol de
 * "az önce doğrulandı" diye atladı ve "tamamen temiz" yazıldı. Hiçbiri görülmediyse ekran OKUNAMAMIŞTIR.
 */
object RecentsRetry {
    /** Bir adımda son uygulamalar en çok kaç kez açılır (ilk açılış dahil). */
    const val MAX_OPENS = 2
    /** Ana ekrana döndükten sonra yeniden açmadan önce beklenen süre. */
    const val HOME_MS = 450L
    /** Bildirim paneli kapatıldıktan sonra sonraki adıma geçmeden önce beklenen süre. */
    const val AFTER_SHADE_MS = 300L
    /** Tam temizliğin başından bu kadar geçtiyse yeniden açılmaz (üst sınıra takılmasın). */
    const val NO_REOPEN_AFTER_MS = 14_000L

    fun reopen(opens: Int, maxOpens: Int, elapsedMs: Long): Boolean = opens < maxOpens && elapsedMs < NO_REOPEN_AFTER_MS

    /** Kayıt için ekranda görülenlerin kısa özeti (sınıf · kimlik · metin), en çok [max] düğüm. */
    fun sample(nodes: List<RecentsRead.Node>, max: Int = 12): String {
        if (nodes.isEmpty()) return "hiç düğüm yok"
        return "${nodes.size} düğüm: " + nodes.take(max).joinToString(" | ") { n ->
            listOfNotNull(n.cls?.substringAfterLast('.'), n.id?.substringAfterLast('/'), (n.text ?: n.desc)?.trim()?.take(24))
                .filter { it.isNotEmpty() }.joinToString("·")
        }
    }
}

/** Bildirim panelinde kalan bildirimler. */
object ShadeRead {
    /** Bildirim başlığındaki uygulama adı (AOSP / One UI: "android:id/app_name_text"). */
    private val NAME_IDS = listOf("app_name_text", "header_app_name")

    /** Adaylar: (metin, kimlik). [exclude]: sayılmayanlar (asistanın kendisi: vardiya bildirimi son adımda kalkar). */
    fun appNames(nodes: List<Pair<String?, String?>>, exclude: Set<String> = emptySet()): List<String> {
        val ex = exclude.map(::normText).toSet()
        return nodes.filter { (t, id) ->
            val name = id?.substringAfterLast('/')?.lowercase(Locale.US) ?: return@filter false
            !t.isNullOrBlank() && NAME_IDS.any { name == it }
        }.mapNotNull { it.first?.trim() }.filter { normText(it) !in ex }.distinct()
    }
}

/** "Temizlik bitti" satırının sonu. */
object CleanVerdict {
    /**
     * [notifNames]: panelde kalan bildirimlerin uygulama adları; [clearable]: "Tümünü temizle" hâlâ görünüyor (silinebilir
     * bildirim kaldı); [recents]: son uygulamaların son okunuşu (okunamadıysa null). Hiçbiri yoksa "tamamen temiz".
     */
    fun line(notifNames: List<String>, clearable: Boolean, recents: RecentsRead.Result?): String {
        val parts = ArrayList<String>()
        if (notifNames.isNotEmpty()) parts += "bildirim: ${notifNames.joinToString(", ")}" + if (clearable) "" else " (kalıcı)"
        else if (clearable) parts += "silinebilir bildirim"
        if (recents != null && !recents.clean) parts += "son uygulamalar ${RecentsRead.describe(recents)}"
        if (recents == null) parts += "son uygulamalar okunamadı"
        return if (parts.isEmpty()) CLEAN else "kalan: ${parts.joinToString("; ")}"
    }

    const val CLEAN = "tamamen temiz"
    const val PARTIAL = "kısmen temiz"

    /** Basıldı ama sonucu görülemedi (düğme kapanmadı) ya da süre kalmadığı için hiç denenmedi. */
    fun unverified(r: ForceStop.Result): Boolean = r == ForceStop.Result.STOPPED_UNVERIFIED || r == ForceStop.Result.NO_TIME

    /**
     * 18.12 kaydı: "Durmaya zorla: Martı — doğrulanamadı" iken satır "bütün adımlar tamam · tamamen temiz" bitiyordu.
     * "Temizlik bitti" satırının sonu: [failed] olmayan adımlar, [unverified] sonucu doğrulanamayanlar, [finalLine] son
     * kontrolün sözü ([line]; yapılmadıysa null). Olmayan ya da doğrulanamayan adım varken son kontrol temiz dese de
     * sonuç "kısmen temiz"dir; "bütün adımlar tamam" yalnız ikisi de boşken yazılır.
     */
    fun overall(finalLine: String?, failed: List<String>, unverified: List<String>): String {
        val steps = when {
            failed.isEmpty() && unverified.isEmpty() -> " · bütün adımlar tamam"
            else -> (if (failed.isEmpty()) "" else " · olmayanlar: ${failed.joinToString("; ")}") +
                (if (unverified.isEmpty()) "" else " · doğrulanamayanlar: ${unverified.joinToString("; ")}")
        }
        val verdict = when {
            finalLine == null -> "son kontrol yapılmadı"
            finalLine == CLEAN && (failed.isNotEmpty() || unverified.isNotEmpty()) -> PARTIAL
            else -> finalLine
        }
        return "$steps · $verdict"
    }
}
