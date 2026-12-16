package com.hakan.tagasistan

import java.util.Calendar
import java.util.TimeZone

/**
 * Sohbette görülen bir balon kimin, ne kadar eski, asistan ona karışsın mı? Android'e bağlı değil; saat parametredir.
 *
 * 15.12 02:07–02:13 kaydı: Martı'nın sohbet ekranında her balon, kim yazarsa yazsın, aynı biçimdedir ("yazı\nSS:DD",
 * aynı sınırlar); yazan ağaçtan okunamaz. Asistan sürücünün kendi bastığı "Adrese geldim." ve "Neredesiniz?" hazır
 * cevaplarını yolcu mesajı sanıp sesli okudu ve cevapladı; 7 dakika önce yazılmış iki mesajı da yeni diye cevapladı.
 * Buradaki kurallar yalnız "daha az karış" yönünde çalışır: emin olunamayan balon okunmaz, cevaplanmaz.
 */
object ChatGuard {
    enum class Kind {
        /** Asistanın kendi gönderdiği mesaj. */
        ASSISTANT,
        /** Martı bildiriminden zaten işlendi. */
        NOTIFIED,
        /** Sürücü sohbette kendi yazışıyor: görüldü sayılır, okunmaz, cevaplanmaz. */
        DRIVER_CHAT,
        /** Sürücünün kendi mesajı (kutuya yazdığı ya da bastığı hazır cevap). */
        OWN,
        /** Eski mesaj: okunmaz, cevaplanmaz. */
        STALE,
        /** Yolcu mesajı ama cevap için geç: yalnız okunur. */
        ANNOUNCE,
        /** Taze yolcu mesajı: okunur, gerekirse cevaplanır. */
        PASSENGER,
    }

    /** En çok bu kadar dakikalık mesaj kendiliğinden cevaplanır / sesli okunur. */
    const val REPLY_MAX_MIN = 2
    const val ANNOUNCE_MAX_MIN = 3
    /**
     * 16.12 kaydı (19:58 → 20:01:07): bildirim gelmedi, mesajlar ~3 dk sonra rozetten görüldü. Sohbet bir rozet / uyarı
     * yüzünden okunuyorsa ve yolcuya gidiliyorsa bu kadar dakikalık mesaj da sürücüye okunur (cevap kuralı aynı: yalnız
     * [REPLY_MAX_MIN] dakikaya kadar).
     */
    const val HINT_ANNOUNCE_MAX_MIN = 10
    /** Uyarıdan bu kadar süre içindeki sohbet okuması "uyarı yüzünden okunuyor" sayılır. */
    const val HINT_READ_MS = 3 * 60_000L

    /** Seslendirme penceresi (dk): uyarı tetikli okuma ve yolcuya gidiliyorsa [HINT_ANNOUNCE_MAX_MIN]. */
    fun announceWindow(hintAt: Long, now: Long, pickup: Boolean): Int =
        if (pickup && hintAt > 0L && now - hintAt in 0..HINT_READ_MS) HINT_ANNOUNCE_MAX_MIN else ANNOUNCE_MAX_MIN
    /** Sürücünün mesaj kutusuna yazdığı yazı bu kadar süre hatırlanır. */
    const val INPUT_MEMORY_MS = 120_000L
    /** Hazır cevapla aynı balon, sürücü Martı'ya bu süre içinde dokunduysa onun sayılır. */
    const val CHIP_TOUCH_MS = 90_000L
    /** Sürücü sohbet ekranından çıkalı bu kadar olunca asistan yeniden devreye girer. */
    const val CHAT_LEFT_MS = 20_000L
    /** Martı'nın "mesajın var" uyarısı bu kadar süre hatırlanır (sohbet geç açılabildiyse mesaj yine okunur). */
    const val HINT_MEMORY_MS = 10 * 60_000L
    /** Sohbet açık kalsa bile son dokunuştan bu kadar sonra "sürücü yazışıyor" sayılmaz (takılı kalmasın). */
    const val CHAT_IDLE_MS = 5 * 60_000L

    private val TR = java.util.Locale("tr", "TR")

    /**
     * 16.12 kaydı (sağlamlaştırma): bildirim/balon eşleşmesinde ±1 dk tolerans (eski NOTIFY_SLACK_MIN) dar kaldı.
     * Bildirim tarafında aynı metin [NOTIFY_REPEAT_MIN] dk içinde yeniden gelirse (Martı aynı bildirimi yeniden yayınladı, bildirim gecikti) yine tekrardır. Balon tarafında mesaj bildirimden
     * ÖNCE yazılır: balon dakikası bildirim dakikasının [−[BUBBLE_BEFORE_MIN], +[BUBBLE_AFTER_MIN]] aralığındaysa aynı mesajdır.
     */
    const val NOTIFY_REPEAT_MIN = 10
    const val BUBBLE_BEFORE_MIN = 3
    const val BUBBLE_AFTER_MIN = 1
    private val notifiedRe = Regex("""^@(\d{1,4})\|(.*)$""", RegexOption.DOT_MATCHES_ALL)

    /** "@dakika|metin" → (dakika, metin); eski kayıt (yalnız metin) → (null, metin). */
    fun decodeNotified(e: String): Pair<Int?, String> {
        val m = notifiedRe.find(e) ?: return null to e
        val min = m.groupValues[1].toInt()
        return (if (min in 0..1439) min else null) to m.groupValues[2]
    }

    /** "SS:DD" → günün dakikası (okunamazsa null). */
    fun stampMinute(stamp: String): Int? {
        val m = Regex("""^(\d{1,2}):(\d{2})$""").find(stamp.trim()) ?: return null
        val hh = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
        return if (hh > 23 || mm > 59) null else hh * 60 + mm
    }

    /** İki gün dakikası arasındaki fark (gece yarısı sarar). */
    fun minuteGap(a: Int, b: Int): Int { val d = ((a - b) % 1440 + 1440) % 1440; return minOf(d, 1440 - d) }

    /** [a] − [b] dakika, işaretli ve gece yarısını sararak (−720..719). */
    fun minuteDiff(a: Int, b: Int): Int { val d = ((a - b) % 1440 + 1440) % 1440; return if (d >= 720) d - 1440 else d }

    /** Balon dakikası [bubble], bildirim dakikası [notified]'ın [−BUBBLE_BEFORE_MIN, +BUBBLE_AFTER_MIN] aralığında mı. */
    fun bubbleMatchesNotify(bubble: Int, notified: Int): Boolean =
        minuteDiff(bubble, notified) in -BUBBLE_BEFORE_MIN..BUBBLE_AFTER_MIN
    private val stampRe = Regex("""^(\d{1,2}):(\d{2})$""")

    /** Karşılaştırma için: küçük harf, tek boşluk. */
    fun norm(s: String) = s.lowercase(TR).replace(Regex("\\s+"), " ").trim()

    /** Telefon saatine göre günün dakikası (0..1439). */
    fun minuteOfDay(nowMs: Long, tz: TimeZone = TimeZone.getDefault()): Int {
        val c = Calendar.getInstance(tz)
        c.timeInMillis = nowMs
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    /**
     * Balondaki "SS:DD" kaç dakika önce? Gece yarısı sarar (23:59 → 00:01 = 2). Bir dakikaya kadar "ileride" görünen
     * saat (Martı ile telefon saati arasındaki fark) 0 sayılır. Saat okunamıyorsa ya da daha ileriyse null.
     */
    fun ageMin(stamp: String, nowMinuteOfDay: Int): Int? {
        val m = stampRe.find(stamp.trim()) ?: return null
        val hh = m.groupValues[1].toInt()
        val mm = m.groupValues[2].toInt()
        if (hh > 23 || mm > 59) return null
        val diff = ((nowMinuteOfDay - (hh * 60 + mm)) % 1440 + 1440) % 1440
        return when {
            diff == 1439 -> 0          // 1 dk ileride
            diff > 12 * 60 -> null     // "yarım günden eski" olamaz: saat ileride demektir, güvenilmez
            else -> diff
        }
    }

    /**
     * Sürücü sohbette mi sayılır? [userChatAt]: sohbet ekranına en son elle dokunduğu an; [chatLeftAt]: bu dokunuştan
     * sonra sohbet ekranının kapandığının ilk görüldüğü an (0 = hâlâ açık).
     */
    fun driverChatting(userChatAt: Long, chatLeftAt: Long, now: Long): Boolean {
        if (userChatAt <= 0L) return false
        if (chatLeftAt > 0L && chatLeftAt >= userChatAt) return now - chatLeftAt < CHAT_LEFT_MS
        return now - userChatAt < CHAT_IDLE_MS
    }

    /** Bir işin sohbet hafızası (iş başlarken sıfırlanır). */
    class State {
        /** Asistanın gönderdiği mesajlar. */
        val sent = HashSet<String>()
        /** Bildirimden işlenen yolcu mesajları. */
        val notified = HashSet<String>()
        /** Sohbet ekranında görülen hazır cevap düğmeleri. */
        val chips = HashSet<String>()
        /** Sürücünün mesaj kutusunda görülen yazılar → en son görüldüğü an. */
        private val inputs = LinkedHashMap<String, Long>()

        fun clear() { sent.clear(); notified.clear(); chips.clear(); inputs.clear() }

        fun addChips(c: Collection<String>) { c.forEach { chips += norm(it) } }

        /**
         * Mesaj kutusunda asistanın yazmadığı bir yazı görüldü. Harf harf yazılırken her okuma bir öncekinin devamıdır:
         * yalnız en uzun hâli tutulur ("G", "Ge", "Gel" ayrı ayrı hatırlanmaz).
         */
        fun noteInput(text: String, now: Long) {
            val t = norm(text)
            if (t.isEmpty()) return
            inputs.keys.filter { it != t && (t.startsWith(it) || it.startsWith(t)) && now - (inputs[it] ?: 0L) < 15_000 }
                .forEach { inputs.remove(it) }
            inputs[t] = now
            inputs.entries.removeAll { now - it.value > INPUT_MEMORY_MS }
        }

        /** [text] son [INPUT_MEMORY_MS] içinde kutuda görülen yazı mı (son birkaç harf okunamadan gönderilmiş olabilir). */
        fun wasInput(text: String, now: Long): Boolean {
            val t = norm(text)
            return inputs.any { (k, at) ->
                now - at <= INPUT_MEMORY_MS && (k == t || (k.length >= 5 && t.startsWith(k) && t.length - k.length <= 3))
            }
        }

        fun isChip(text: String) = norm(text) in chips
        fun isSent(text: String) = sent.any { norm(it) == norm(text) }
        /**
         * 16.12 kaydı (19:08 ve 19:14 "Bekliyorum"): eşleştirme yalnız metinle olduğu için yolcunun 6 dk sonra yazdığı
         * aynı metin "bildirimden işlendi" sayılıp atlandı. Kayıt artık bildirimin dakikasını da tutar ([addNotified],
         * "@dakika|metin"); balon ancak aynı metin ve balon saati (SS:DD) bildirim dakikasına yakınsa bildirimden işlenmiş
         * sayılır. Saat okunamayan balonda ya da eski (dakikasız) kayıtta yalnız metin.
         * 16.12 kaydı (sağlamlaştırma): mesaj bildirimden önce yazılır, bildirim gecikebilir; ±1 dk yerine balon dakikası
         * bildirim dakikasının [−3, +1] aralığındaysa eşleşir ([bubbleMatchesNotify]). 19:08 bildirimi / 19:14 balonu yine yenidir.
         */
        fun isNotified(text: String, stamp: String? = null): Boolean {
            val t = norm(text)
            val at = stamp?.let { stampMinute(it) }
            return notified.any { e ->
                val (min, body) = decodeNotified(e)
                norm(body) == t && (min == null || at == null || bubbleMatchesNotify(at, min))
            }
        }

        /**
         * Bildirimden gelen yolcu mesajı ([minuteOfDay]: bildirimin geldiği dakika). Aynı metin [NOTIFY_REPEAT_MIN] dk
         * içinde zaten kaydedildiyse (aynı bildirim yeniden gönderildi / gecikti) false: ikinci kez işlenmez.
         * 16.12 kaydı (sağlamlaştırma): ±1 dk, Martı'nın aynı bildirimi geç yeniden yayınlamasında çift cevaba yol açabiliyordu.
         * Gerçekten yeni yazılmış aynı metin kaybolmaz: çağıran sohbeti okutur, balon saatiyle [isNotified] yeni sayar.
         */
        fun addNotified(text: String, minuteOfDay: Int): Boolean {
            val t = norm(text)
            if (notified.any { e -> val (min, body) = decodeNotified(e)
                    norm(body) == t && (min == null || minuteGap(min, minuteOfDay) <= NOTIFY_REPEAT_MIN) }) return false
            return notified.add("@$minuteOfDay|$text")
        }
    }

    /**
     * Yeni görülen balon için karar. [nowMinuteOfDay]: telefon saati ([minuteOfDay]); [driverChatting]: sürücü sohbette
     * kendi yazışıyor ([driverChatting]); [martiTouchAt]: sürücünün Martı'ya en son elle dokunduğu an;
     * [hintAt]: Martı'nın en son "mesajın var" dediği an (0 = demedi).
     */
    fun judge(
        m: Chat.Msg, s: State, now: Long, nowMinuteOfDay: Int, driverChatting: Boolean, martiTouchAt: Long, hintAt: Long = 0L,
        announceMaxMin: Int = ANNOUNCE_MAX_MIN,
    ): Kind {
        if (s.isSent(m.text)) return Kind.ASSISTANT
        if (s.isNotified(m.text, m.time)) return Kind.NOTIFIED
        if (driverChatting) return Kind.DRIVER_CHAT
        if (s.wasInput(m.text, now)) return Kind.OWN
        if (s.isChip(m.text) && martiTouchAt > 0L && now - martiTouchAt <= CHIP_TOUCH_MS) return Kind.OWN
        val age = ageMin(m.time, nowMinuteOfDay)
        return when {
            // Saat okunamadı ya da "ileride" (telefon saati kaymış olabilir): gerçek bir mesaj sessizce kaybolmasın
            // diye okunur, ama kendiliğinden cevaplanmaz
            age == null -> Kind.ANNOUNCE
            age <= REPLY_MAX_MIN -> Kind.PASSENGER
            age <= maxOf(ANNOUNCE_MAX_MIN, announceMaxMin) -> Kind.ANNOUNCE   // 16.12 kaydı: uyarı tetikli okumada 10 dk
            // Martı bu mesaj için "mesajın var" demişti ama sohbet geç açılabildi (sıra doluydu, görüşme vardı):
            // uyarıdan eski değilse yolcunundur; okunur, cevap için geçtir
            hintAt > 0L && now - hintAt in 0..HINT_MEMORY_MS && age <= ((now - hintAt) / 60_000).toInt() + 1 -> Kind.ANNOUNCE
            else -> Kind.STALE
        }
    }
}
