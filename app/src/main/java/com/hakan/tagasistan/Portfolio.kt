package com.hakan.tagasistan

import java.net.URLEncoder
import java.util.Locale

/**
 * Abone portföyü (v0.9.81): sürücünün kendi müşterileri. Yolcu uygulamadaki QR kodu okutur, WhatsApp sürücünün
 * numarasıyla hazır bir mesajla açılır; mesaj gelince numara "Yeni yazanlar"a düşer, sürücü tek dokunuşla portföye
 * (ve rehbere) ekler. WhatsApp bildirimi portföydeki birinden geliyorsa asistan bunu bilir; rehberdeki başka herkes
 * (aile, arkadaş) müşteri sayılmaz.
 *
 * Buradaki her şey saf mantıktır (Android'e bağlı değil), testle sınanır. Saklama [PortfolioStore]'da.
 */
object Portfolio {
    const val DEFAULT_GREETING = "Merhaba, abonelik için yazıyorum."
    private const val PENDING_MAX = 20
    private const val PENDING_KEEP_MS = 14L * 24 * 60 * 60 * 1000
    private val tr = Locale("tr")

    /**
     * [phone]: yalnız rakam, ülke koduyla ("905321234567"). [name]: portföyde görünen ad. [hitap]: cevaplarda
     * kullanılacak seslenme ("Ahmet Bey"). [contact]: rehberdeki adı (WhatsApp bildiriminin başlığı budur).
     */
    data class Customer(val phone: String, val name: String, val hitap: String, val contact: String, val addedAt: Long)

    /** Rehberde olmayan, WhatsApp'tan yazmış numara. [viaQr]: QR'daki hazır mesajla yazdı. */
    data class Pending(val phone: String, val at: Long, val viaQr: Boolean)

    /**
     * Numarayı tek biçime getirir: yalnız rakam, ülke koduyla. "0532 123 45 67", "532 123 45 67", "+90 532…" ve
     * "0090 532…" aynı numaradır. Geçersizse null.
     */
    fun normalize(raw: String): String? {
        val t = raw.trim()
        var d = t.filter { it in '0'..'9' }
        when {
            t.startsWith("+") -> {}
            d.startsWith("00") -> d = d.drop(2)
            d.length == 11 && d.startsWith("0") -> d = "90" + d.drop(1)
            d.length == 10 && d.startsWith("5") -> d = "90$d"
        }
        return d.takeIf { it.length in 10..15 }
    }

    /** Okunur biçim: "+90 532 123 45 67"; Türkiye dışı numara "+49…" diye düz yazılır. */
    fun pretty(phone: String): String =
        if (phone.length == 12 && phone.startsWith("90"))
            "+90 ${phone.substring(2, 5)} ${phone.substring(5, 8)} ${phone.substring(8, 10)} ${phone.substring(10)}"
        else "+$phone"

    /** QR'ın içeriği: okutulunca WhatsApp bu numarayla ve hazır mesajla açılır. */
    fun waLink(phone: String, text: String): String =
        "https://wa.me/$phone" + if (text.isBlank()) "" else "?text=" + URLEncoder.encode(text.trim(), "UTF-8").replace("+", "%20")

    private val COUNT_TAIL = Regex("""\s*\(\d+[^)]*\)\s*$""")
    private val PHONE_ONLY = Regex("""\+?[\d\s\-()]{10,}""")

    /** Bildirim başlığının yalın hali: sondaki "(2 mesaj)" ve görünmez yön işaretleri atılır. */
    fun cleanTitle(title: String): String =
        title.filter { Character.getType(it) != Character.FORMAT.toInt() }.replace('\u00A0', ' ')
            .replace(COUNT_TAIL, "").trim()

    /**
     * Başlık yalnız bir telefon numarasıysa (rehberde olmayan biri) o numara; değilse null. Grup başlıkları
     * ("+90 532… @ Aile") numara sayılmaz.
     */
    fun phoneInTitle(title: String): String? {
        val c = cleanTitle(title)
        return if (PHONE_ONLY.matches(c)) normalize(c) else null
    }

    /** WhatsApp bildiriminin başlığı portföydeki birine mi ait? Numarayla ya da rehberdeki / portföydeki adla eşlenir. */
    fun find(list: List<Customer>, title: String): Customer? {
        phoneInTitle(title)?.let { p -> return list.firstOrNull { it.phone == p } }
        val c = cleanTitle(title).lowercase(tr)
        if (c.isEmpty()) return null
        return list.firstOrNull { it.contact.lowercase(tr) == c } ?: list.firstOrNull { it.name.lowercase(tr) == c }
    }

    /** Mesaj QR'daki hazır mesaj mı (müşteri sonuna bir şey eklemiş olabilir)? */
    fun isQrGreeting(text: String, greeting: String): Boolean {
        val g = greeting.trim().lowercase(tr)
        return g.length >= 6 && text.lowercase(tr).contains(g)
    }

    const val ASK_NAME = "Merhaba, hoş geldiniz. Sizi kaydedebilmem için adınızı ve soyadınızı yazar mısınız?"
    const val ASK_NAME_AGAIN = "Kaydedebilmem için yalnız adınızı ve soyadınızı yazar mısınız? (örn. Ahmet Yılmaz)"
    fun welcome(name: String) = "Teşekkürler $name, sizi kaydettim. Araç lazım olduğunda buradan yazmanız yeterli."

    private val NAME_LEAD = Regex("""^(?:merhaba|selam|ben|benim|adım|ismim|adim|isim|ad|soyad|soyadım)\b[\s:,.-]*""")
    private val NAME_TAIL = Regex("""[\s,.!-]*\b(?:ben|adım|ismim|teşekkürler|tşk)?[\s.!]*$""")
    private val NAME_OK = Regex("""[\p{L}'’.-]{2,}(?: [\p{L}'’.-]{2,}){0,3}""")
    /** İsim sanılmaması gereken sözcükler (müşteri ad yerine başka bir şey yazdıysa yeniden sorulur). */
    private val NOT_NAME = setOf("evet", "hayır", "tamam", "olur", "merhaba", "selam", "araç", "araba", "lazım", "müsait", "nerede",
        "neredesin", "fiyat", "ücret", "konum", "teşekkürler", "abonelik", "için", "yazıyorum", "kimsin", "kim", "ne", "nasıl", "iptal")

    /**
     * "Adınız?" sorusunun cevabından ad soyad ("ben ahmet yılmaz" → "Ahmet Yılmaz"). Ad gibi durmuyorsa null:
     * 1-4 sözcük, yalnız harf, en çok 40 karakter, soru ya da istek değil.
     */
    fun parseName(text: String): String? {
        var t = cleanTitle(text).lowercase(tr).replace(Regex("""\s+"""), " ").trim()
        repeat(3) { t = t.replace(NAME_LEAD, "").trim() }
        t = t.replace(NAME_TAIL, "").trim()
        if (t.length !in 2..40 || !NAME_OK.matches(t)) return null
        val w = t.split(' ')
        if (w.any { it in NOT_NAME }) return null
        return w.joinToString(" ") { p -> p.replaceFirstChar { it.titlecase(tr) } }
    }

    /** Yeni yazan numarayı listeye alır: aynı numara tek satırdır, eskiler (14 gün) ve fazlası (20) düşer; en yenisi üstte. */
    fun addPending(list: List<Pending>, phone: String, at: Long, viaQr: Boolean): List<Pending> {
        val old = list.firstOrNull { it.phone == phone }
        val merged = Pending(phone, at, viaQr || old?.viaQr == true)
        return (listOf(merged) + list.filter { it.phone != phone && at - it.at < PENDING_KEEP_MS }).take(PENDING_MAX)
    }

    // ---------------------------------------------------------------- saklama biçimi (satır başına bir kayıt, sekmeyle ayrık)

    private fun safe(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()

    fun encode(list: List<Customer>): String =
        list.joinToString("\n") { listOf(it.phone, safe(it.name), safe(it.hitap), safe(it.contact), it.addedAt.toString()).joinToString("\t") }

    fun decode(s: String): List<Customer> = s.split('\n').mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 5 || f[0].isBlank()) null else Customer(f[0], f[1], f[2], f[3], f[4].toLongOrNull() ?: 0L)
    }

    fun encodePending(list: List<Pending>): String =
        list.joinToString("\n") { "${it.phone}\t${it.at}\t${if (it.viaQr) 1 else 0}" }

    fun decodePending(s: String): List<Pending> = s.split('\n').mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 3 || f[0].isBlank()) null else Pending(f[0], f[1].toLongOrNull() ?: 0L, f[2] == "1")
    }

    /** Bir WhatsApp mesaj bildiriminin portföy açısından anlamı. */
    sealed class Seen {
        /** Portföydeki bir aboneden. */
        data class FromCustomer(val customer: Customer) : Seen()
        /** Rehberde olmayan bir numaradan; "Yeni yazanlar"a alındı. */
        data class NewNumber(val pending: List<Pending>, val viaQr: Boolean) : Seen()
        /** Rehberdeki başka biri, grup ya da özet bildirimi: müşteri değil. */
        object Other : Seen()
    }

    fun classify(customers: List<Customer>, pending: List<Pending>, title: String, text: String, greeting: String, now: Long): Seen {
        find(customers, title)?.let { return Seen.FromCustomer(it) }
        val phone = phoneInTitle(title) ?: return Seen.Other
        val qr = isQrGreeting(text, greeting)
        return Seen.NewNumber(addPending(pending, phone, now, qr), qr)
    }
}

/** Portföyün telefonda saklanması (ayarlarla aynı yerde: yedeğe kendiliğinden girer). */
object PortfolioStore {
    fun customers(p: Prefs): List<Portfolio.Customer> = Portfolio.decode(p.portfolioData)
    fun pending(p: Prefs): List<Portfolio.Pending> = Portfolio.decodePending(p.portfolioPending)

    /** Ekler ya da aynı numaralı kaydı günceller; numara "Yeni yazanlar"dan düşer. */
    fun put(p: Prefs, c: Portfolio.Customer) {
        p.portfolioData = Portfolio.encode(customers(p).filter { it.phone != c.phone } + c)
        dropPending(p, c.phone)
    }

    fun remove(p: Prefs, phone: String) { setNameAsked(p, phone, 0); p.portfolioData = Portfolio.encode(customers(p).filter { it.phone != phone }) }

    /** Adı sorulmuş, cevabı beklenen aboneler (numara → kaç kez soruldu). */
    fun nameAsked(p: Prefs, phone: String): Int =
        p.portfolioNameWait.split('\n').firstOrNull { it.startsWith("$phone\t") }?.substringAfter('\t')?.toIntOrNull() ?: 0

    fun setNameAsked(p: Prefs, phone: String, times: Int) {
        val rest = p.portfolioNameWait.split('\n').filter { it.isNotBlank() && !it.startsWith("$phone\t") }
        p.portfolioNameWait = (if (times > 0) rest + "$phone\t$times" else rest).joinToString("\n")
    }

    fun dropPending(p: Prefs, phone: String) { p.portfolioPending = Portfolio.encodePending(pending(p).filter { it.phone != phone }) }

    /** WhatsApp mesaj bildirimi geldi: sınıflandırır, yeni numarayı kaydeder. */
    fun onWhatsAppMessage(p: Prefs, title: String, text: String, now: Long): Portfolio.Seen {
        val seen = Portfolio.classify(customers(p), pending(p), title, text, p.qrGreeting, now)
        if (seen is Portfolio.Seen.NewNumber) p.portfolioPending = Portfolio.encodePending(seen.pending)
        return seen
    }
}
