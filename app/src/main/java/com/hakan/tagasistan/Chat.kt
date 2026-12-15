package com.hakan.tagasistan

/**
 * Martı sohbet ekranını yazılardan çözer (Android'e bağlı değil).
 * 13.12.2026 kaydı: mesaj balonu tek öğe, açıklaması "Geliyorum\n01:53" (metin + alt satırda saat).
 * Hazır cevap düğmeleri (Neredesiniz?, Adrese geldim., Tamam, 👍 ...) saat taşımaz, mesaj sayılmaz.
 */
object Chat {
    data class Msg(val text: String, val time: String) {
        val key: String get() = "$time|$text"
    }

    private val msgRe = Regex("""^(.+)\n\s*(\d{1,2}:\d{2})\s*$""", RegexOption.DOT_MATCHES_ALL)

    /** Ekrandaki mesaj balonları (sırayla). Boş balonlar ve Martı'nın sistem satırları mesaj değildir. */
    fun messages(t: List<String>): List<Msg> = t.mapNotNull { s ->
        val m = msgRe.find(s.trim()) ?: return@mapNotNull null
        val body = m.groupValues[1].trim { it.isWhitespace() || it == '\u200B' || it == '\uFEFF' }
        if (body.isBlank() || body.contains("★") || body.length > 500 || isSystemLine(body)) return@mapNotNull null
        Msg(body, m.groupValues[2])
    }

    /**
     * Martı'nın sohbete kendi yazdığı satırlar (sürücüye hitap eder, yolcu yazmamıştır). 15.12 kaydında saatten önce
     * satır sonu yok ("…başlatabilirsin. 02:07"), o yüzden zaten balon sayılmıyor; Martı ileride satır sonu eklerse de
     * mesaj sayılmasın diye ayrıca tanınır.
     */
    fun isSystemLine(body: String): Boolean {
        val x = norm(body)
        return SYSTEM_MARKS.any { x.contains(it) }
    }

    private val SYSTEM_MARKS = listOf(
        "arkadaşından aldığın kodu",            // "Arkadaşından aldığın kodu girip, yolculuğu başlatabilirsin."
        "yolculuğu başlatabilirsin",
        "arkadaşın konumunda değişiklik",       // "Arkadaşın konumunda değişiklik yaptı. Tekrar rota almayı unutma."
        "tekrar rota almayı unutma",
    )

    private val timeTailRe = Regex("""\d{1,2}:\d{2}\s*$""")

    /**
     * Sohbet ekranındaki hazır cevap düğmeleri ("Neredesiniz?", "👍", "Adrese geldim.", "Tamam"; varmadan önce
     * "Yoldayım, geliyorum.", "Birazdan orada olacağım"): başlığın altındaki, saat taşımayan kısa yazılar.
     * Mesaj kutusuna yazılmakta olan yazı da böyle görünür; onu çağıran ayırır ([except]).
     */
    fun chips(t: List<String>, except: String = ""): List<String> {
        val from = t.indexOfFirst { it.equals("Yolcuyu Ara", true) }
        if (from < 0) return emptyList()
        return t.drop(from + 1).map { it.trim() }.filter { s ->
            s.isNotEmpty() && s.length <= 40 && !s.contains('\n') && !s.contains("★") && !timeTailRe.containsMatchIn(s) &&
                !s.equals("opaklık katmanı", true) && !s.equals("Yolcuyu Ara", true) &&
                (except.isBlank() || !s.equals(except.trim(), true))
        }
    }

    /** Yolcunun "mesajın var" uyarısı. */
    fun hasNewMessageBanner(t: List<String>) = t.any { it.contains("Mesajın Var", true) || it.contains("yeni mesaj", true) }

    private val phoneRe = Regex("""(?<!\d)(?:\+?\s*90[\s\-.]*|0[\s\-.]*)?\(?(5\d{2})\)?[\s\-.]*(\d{3})[\s\-.]*(\d{2})[\s\-.]*(\d{2})(?!\d)""")

    /** Mesajdaki Türkiye cep numarası → "905321234567" (yoksa null). */
    fun phoneIn(s: String): String? {
        val m = phoneRe.find(s) ?: return null
        return "90" + m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + m.groupValues[4]
    }

    /** Herhangi bir numara biçimini karşılaştırmak için son 10 hane. */
    fun last10(n: String?): String = (n ?: "").filter { it.isDigit() }.takeLast(10)

    /** Martı'nın sürücüye verdiği hat: yolcu uygulamadan arayınca çağrı bu numaradan gelir. */
    const val MARTI_LINE = "08503078247"

    /** Arayan tam olarak Martı hattı mı? Başka 0850 numaraları (banka, çağrı merkezi) Martı sayılmaz. */
    fun isMartiLine(n: String?, line: String = MARTI_LINE): Boolean {
        val want = last10(line)
        return want.length == 10 && last10(n) == want
    }

    private fun norm(s: String) = s.lowercase(java.util.Locale("tr", "TR"))

    /**
     * Türkçe harfler olmadan yazılmış gibi: küçük harf, ç→c, ğ→g, ı→i, ö→o, ş→s, ü→u, tek boşluk.
     * 15.12 22:16 kaydı: yolcu "kac dakika" yazdı, süre sorusu tanınmadı; yapay zekâ kabul mesajındaki "8 dk"dan 6 sn
     * sonra "7 dakika" yazdı.
     */
    fun fold(s: String): String = norm(s)
        .replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i').replace('ö', 'o').replace('ş', 's').replace('ü', 'u')
        .replace('â', 'a').replace('î', 'i').replace('û', 'u').replace("\u0307", "")
        .replace(Regex("\\s+"), " ").trim()

    /** "Neredesiniz?", "nerdesin", "ne zaman gelirsiniz", "kaç dakika" (Türkçe harfsiz yazılanlar da: "kac dk") */
    fun asksWhere(s: String): Boolean {
        val x = fold(s)
        return WHERE_MARKS.any { x.contains(it) }
    }

    private val WHERE_MARKS = listOf("nerede", "nerde", "ne zaman", "kac dk", "kac dak", "kacdk", "kac dakka",
        "geliyor musun", "geliyormusun", "geliyor musunuz", "yakin mi", "yakinda mi")

    /**
     * Yolcu işi iptal etmek istiyor mu ("İptal edebilir miyiz", "iptal et lütfen", "vazgeçtim", "gerek kalmadı").
     * 15.12 17:44: "İptql edebilir miyiz aciliyeyim var" mesajına yapay zekâ alakasız bir cevap yazdı.
     */
    fun asksCancel(s: String): Boolean {
        val x = norm(s).replace(Regex("[^a-zçğıöşü ]"), "")
        // "İptal etmeyin, geliyorum" iptal isteği değildir
        if (Regex("ipt[a-zçğıöşü]{0,2}l etme").containsMatchIn(x)) return false
        return Regex("ipt[a-zçğıöşü]{0,2}l").containsMatchIn(x) || x.contains("vazgeçtim") || x.contains("vazgectim") ||
            x.contains("gerek kalmadı") || x.contains("gelmeyin") || x.contains("gelmeyiniz")
    }

    /** İptal isteyen yolcuya: iptali yolcu yapsın (sürücü iptal ederse iptal oranı bozulur). */
    const val CANCEL_REPLY = "Sorun değil, uygulamadan siz iptal edebilirsiniz. İyi günler."

    /** Yolcu bir yer tarif ediyor gibi mi ("Migros'un önündeyim", "durağın karşısındayım")? */
    fun looksLikePlace(s: String): Boolean {
        val x = norm(s)
        return listOf("önünde", "önündeyim", "karşısında", "yanında", "arkasında", "köşesinde", "durağ", "sokak", "cadde",
            "caddesi", "sk.", "cd.", "kapısı", "girişi", "çıkışı", "otopark", "metro", "avm", "benzinlik").any { x.contains(it) }
    }

    /** Kısa olumlu mesajlar: cevap gerektirmez. */
    fun isAck(s: String): Boolean {
        val x = norm(s).replace(Regex("[^a-zçğıöşü0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (x.isEmpty()) return !s.contains('?')   // yalnız emoji (👍 🙏)
        if (x in ACKS) return true
        // "Tamam inşallah", "Tamamdır bekliyorum", "ok teşekkürler": onay sözüyle başlayan kısa, sorusuz mesajlar
        // (14.12 kaydı: "Tamam inşallah 🙏" mesajına yapay zekâ "Görüşmek üzere, iyi yolculuklar" yazdı)
        return x.length <= 32 && !s.contains('?') && ACK_STARTS.any { x.startsWith(it) }
    }

    private val ACKS = setOf("tamam", "ok", "okey", "peki", "teşekkürler", "teşekkür ederim", "sağolun", "sağ olun",
        "geliyorum", "bekliyorum", "hazırım", "aşağıdayım", "indim")
    private val ACK_STARTS = listOf("tamam", "tmm", "ok", "peki", "olur", "teşekkür", "tşk", "sağol", "sağ ol", "eyvallah", "anlaştık")
}
