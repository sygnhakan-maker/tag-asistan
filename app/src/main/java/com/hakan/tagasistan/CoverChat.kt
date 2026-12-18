package com.hakan.tagasistan

import java.util.Locale

/**
 * v0.9.85 perdedeki mesaj panelinin saf modeli (Android'e bağlı değil).
 * Yazışma asistanın zaten okuduğu / gönderdiği mesajlardan birikir ([Log]); panel Martı'yı öne getirmez.
 * Sürücünün panelden yazdığı mesaj asistanın mevcut mesaj sırasıyla gider; burada yalnız durumu izlenir
 * (Gönderiliyor… → gitti / Gönderilemedi · Yeniden dene).
 */
object CoverChat {
    enum class From { PASSENGER, DRIVER, AUTO }
    enum class Status { SENT, SENDING, FAILED }

    /** [why]: otomatik mesajın sebebi ("kabul", "yaklaşma", "adres", "cevap"). [chip]: yazılamazsa basılacak hazır cevap. */
    data class Msg(
        val id: Long, val from: From, val text: String, val at: Long,
        val status: Status = Status.SENT, val why: String = "", val chip: String? = null,
    )

    /** Hazır yanıt: [text] yazılır; yazılamazsa Martı'nın kendi hazır cevabı [chip] basılır. */
    data class Quick(val text: String, val chip: String? = null)

    /** Sürücünün panelden yazdığı mesajın sıradaki adı ([JobQueue.Task.why]). */
    const val WHY_DRIVER = "sürücü"
    const val MAX = 40
    const val MAX_LEN = 300
    /** Bu kadar sürede gitmeyen mesaj "Gönderilemedi" sayılır (sonradan giderse yine "gitti" olur). */
    const val SEND_TIMEOUT_MS = 60_000L

    val QUICK = listOf(
        Quick("Geliyorum", "Yoldayım, geliyorum."),
        Quick("2 dk'ya oradayım", "Birazdan orada olacağım"),
        Quick("Konumdayım", "Adrese geldim."),
        Quick("Tam konumunuzu atar mısınız?"),
    )

    const val SENDING = "Gönderiliyor…"
    const val FAILED = "Gönderilemedi · Yeniden dene"

    /** Gizli modda otomatik mesajın tek satır özeti; metnin kendisi dokununca açılır. */
    fun summary(why: String): String = when (why) {
        "kabul" -> "Karşılama gönderildi"
        "yaklaşma" -> "Yaklaşma haberi gönderildi"
        "adres" -> "Varış haberi gönderildi"
        "cevap" -> "Otomatik cevap gönderildi"
        else -> "Mesaj gönderildi"
    }

    private val tr = Locale("tr", "TR")

    /** Adın baş harfi ("E"); ad yoksa "Y" (yolcu). */
    fun initial(name: String): String =
        name.trim().firstOrNull { it.isLetter() }?.toString()?.uppercase(tr) ?: "Y"

    /** Panel başlığı: normalde yolcunun adı, gizli modda "Mesajlar". */
    fun title(name: String, hidden: Boolean): String = if (hidden) "Mesajlar" else name.trim().ifBlank { "Yolcu" }

    /** Başlığın alt satırı. Normal: "Yolcu · alışa 3 dk · 2 yeni mesaj". Gizli: "E. · 2 yeni". */
    fun subtitle(name: String, note: String, unread: Int, hidden: Boolean): String =
        if (hidden) listOfNotNull(initial(name) + ".", if (unread > 0) "$unread yeni" else null).joinToString(" · ")
        else listOfNotNull("Yolcu", note.trim().ifBlank { null }, if (unread > 0) "$unread yeni mesaj" else null).joinToString(" · ")

    /** Balonun altındaki durum yazısı (gitmiş mesajda boş: yalnız saat yazılır). */
    fun statusText(m: Msg): String = when (m.status) {
        Status.SENDING -> SENDING
        Status.FAILED -> FAILED
        Status.SENT -> ""
    }

    /** Balonda görünen yazı: gizli modda otomatik mesaj açılmadıkça özet. */
    fun shownText(m: Msg, hidden: Boolean, expanded: Boolean): String =
        if (hidden && m.from == From.AUTO && !expanded) summary(m.why) else m.text

    /** Gönderilecek yazı: baş / son boşluk atılır, satır sonu boşluğa döner, [MAX_LEN] ile sınırlanır; boşsa null. */
    fun clean(raw: String): String? =
        raw.replace('\n', ' ').replace(Regex("\\s+"), " ").trim().take(MAX_LEN).trim().ifBlank { null }

    /** Bir işin yazışması. İş bitince [clear]. */
    class Log {
        private val list = ArrayList<Msg>()
        private var nextId = 1L
        /** Sürücünün paneli en son açık gördüğü an: bundan sonraki yolcu mesajları okunmamıştır. */
        var seenAt = 0L
            private set

        fun all(): List<Msg> = list.toList()
        fun clear() { list.clear(); seenAt = 0L }

        private fun put(m: Msg): Msg {
            list += m
            while (list.size > MAX) list.removeAt(0)
            return m
        }

        fun passenger(text: String, at: Long): Msg = put(Msg(nextId++, From.PASSENGER, text, at))

        /**
         * Sürücü panelden yazdı: "Gönderiliyor…" olarak eklenir. Aynı yazı zaten gönderiliyorsa ikinci kez eklenmez (null).
         */
        fun outgoing(raw: String, at: Long, chip: String? = null): Msg? {
            val text = clean(raw) ?: return null
            if (list.any { it.from == From.DRIVER && it.status == Status.SENDING && it.text == text }) return null
            return put(Msg(nextId++, From.DRIVER, text, at, Status.SENDING, WHY_DRIVER, chip))
        }

        /**
         * Asistan bir mesajı gerçekten gönderdi. [key] sürücünün panelden yazdığı metinse (sıradaki görevin yazısı) o balon
         * "gitti" olur ([shown] farklıysa, ör. yazılamayıp hazır cevap basıldıysa, balon gidenle değişir). Değilse asistanın
         * kendi mesajıdır: "otomatik" rozetiyle eklenir.
         */
        fun sent(shown: String, at: Long, why: String = "", key: String? = null): Msg {
            if (key != null) {
                val i = list.indexOfLast { it.from == From.DRIVER && it.status != Status.SENT && it.text == key }
                if (i >= 0) { list[i] = list[i].copy(text = shown, status = Status.SENT, at = at); return list[i] }
                return put(Msg(nextId++, From.DRIVER, shown, at, Status.SENT, WHY_DRIVER))
            }
            return put(Msg(nextId++, From.AUTO, shown, at, Status.SENT, why))
        }

        /** Sürücünün [key] yazılı mesajı gönderilemedi. */
        fun failed(key: String): Boolean {
            val i = list.indexOfLast { it.from == From.DRIVER && it.status == Status.SENDING && it.text == key }
            if (i < 0) return false
            list[i] = list[i].copy(status = Status.FAILED)
            return true
        }

        /** "Yeniden dene": gönderilemeyen mesaj yeniden "Gönderiliyor…" olur; gönderilecek mesajı döner. */
        fun retry(id: Long, at: Long): Msg? {
            val i = list.indexOfFirst { it.id == id && it.status == Status.FAILED }
            if (i < 0) return null
            list[i] = list[i].copy(status = Status.SENDING, at = at)
            return list[i]
        }

        /** [SEND_TIMEOUT_MS] içinde gitmeyenler "Gönderilemedi" olur. Değişen varsa true. */
        fun expire(now: Long): Boolean {
            var any = false
            for (i in list.indices) {
                val m = list[i]
                if (m.status == Status.SENDING && now - m.at > SEND_TIMEOUT_MS) { list[i] = m.copy(status = Status.FAILED); any = true }
            }
            return any
        }

        fun unread(): Int = list.count { it.from == From.PASSENGER && it.at > seenAt }
        fun seen(now: Long) { if (now > seenAt) seenAt = now }
    }

    /**
     * Perdeye verilen yazışma ([Cover.State.talk]). [note]: başlığın alt satırındaki kısa durum ("alışa 3 dk").
     * [send]: yazı ve yazılamazsa basılacak hazır cevap. [call]: panel başlığındaki "Ara" (yoksa düğme çizilmez).
     */
    class Talk(
        val name: String,
        val note: String,
        val msgs: List<Msg>,
        val unread: Int,
        val seenAt: Long,
        val send: (text: String, chip: String?) -> Unit,
        val retry: (Msg) -> Unit,
        val seen: () -> Unit,
        val call: (() -> Unit)? = null,
    ) {
        fun sig(): String = name + "|" + note + "|" + unread + "|" + msgs.joinToString("¦") { "${it.id}:${it.status}:${it.text.hashCode()}" }
    }
}

/**
 * v0.9.85 abone işinin perdedeki kartı ([SubReply.Job]): Martı işi yokken, iş açıkken yolculuk kartı dilinde görünür;
 * ana düğme "İşi bitir" ana sayfadaki aynı işlevi çağırır.
 */
object CoverJob {
    const val CAPTION = "Abone işi"
    const val FINISH = "İşi bitir"

    /** Kayıtlı abone işi hâlâ açık mı (ana sayfadaki kartla aynı süre: [SubReply.JOB_MS]). */
    fun open(encoded: String, now: Long): SubReply.Job? =
        SubReply.decodeJob(encoded)?.takeIf { now - it.at < SubReply.JOB_MS }

    /** Kartın satırları: tutar (varsa), alış, varış. */
    fun lines(j: SubReply.Job): List<String> = listOfNotNull(
        j.price?.let { "Tutar: ₺$it" },
        j.pickup.label.trim().ifBlank { null }?.let { "Alış: $it" },
        j.drop.label.trim().ifBlank { null }?.let { "Varış: $it" },
    )
}
