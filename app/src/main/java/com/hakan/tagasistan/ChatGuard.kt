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
        fun isNotified(text: String) = notified.any { norm(it) == norm(text) }
    }

    /**
     * Yeni görülen balon için karar. [nowMinuteOfDay]: telefon saati ([minuteOfDay]); [driverChatting]: sürücü sohbette
     * kendi yazışıyor ([driverChatting]); [martiTouchAt]: sürücünün Martı'ya en son elle dokunduğu an;
     * [hintAt]: Martı'nın en son "mesajın var" dediği an (0 = demedi).
     */
    fun judge(
        m: Chat.Msg, s: State, now: Long, nowMinuteOfDay: Int, driverChatting: Boolean, martiTouchAt: Long, hintAt: Long = 0L,
    ): Kind {
        if (s.isSent(m.text)) return Kind.ASSISTANT
        if (s.isNotified(m.text)) return Kind.NOTIFIED
        if (driverChatting) return Kind.DRIVER_CHAT
        if (s.wasInput(m.text, now)) return Kind.OWN
        if (s.isChip(m.text) && martiTouchAt > 0L && now - martiTouchAt <= CHIP_TOUCH_MS) return Kind.OWN
        val age = ageMin(m.time, nowMinuteOfDay)
        return when {
            // Saat okunamadı ya da "ileride" (telefon saati kaymış olabilir): gerçek bir mesaj sessizce kaybolmasın
            // diye okunur, ama kendiliğinden cevaplanmaz
            age == null -> Kind.ANNOUNCE
            age <= REPLY_MAX_MIN -> Kind.PASSENGER
            age <= ANNOUNCE_MAX_MIN -> Kind.ANNOUNCE
            // Martı bu mesaj için "mesajın var" demişti ama sohbet geç açılabildi (sıra doluydu, görüşme vardı):
            // uyarıdan eski değilse yolcunundur; okunur, cevap için geçtir
            hintAt > 0L && now - hintAt in 0..HINT_MEMORY_MS && age <= ((now - hintAt) / 60_000).toInt() + 1 -> Kind.ANNOUNCE
            else -> Kind.STALE
        }
    }
}
