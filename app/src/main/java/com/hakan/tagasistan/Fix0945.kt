package com.hakan.tagasistan

import android.media.AudioAttributes
import android.media.AudioManager

/**
 * v0.9.45 (16.12 kayıtları ve sürücünün istekleri). Buradaki her şey saftır (Android'e dokunmaz) ve birim testlidir;
 * işi yapan taraf [MartiAccessibilityService]'tedir.
 *
 *  - [PhotoTime]: otomatik selfie / araç fotoğrafı kaldırıldı; fotoğraf istenince yalnız sürücüye söylenir.
 *  - [RingSense]: Martı arkadayken gelen teklifin zilini ses izinden tanır, Martı öne getirilir.
 *  - [FastAccept]: arkadan öne getirilen Martı'da bulunan teklif beklemeden (en az iptal penceresi) kabul edilir.
 *  - [ShadeClear]: bildirim erişimi yokken bildirim panelindeki "Tümünü temizle" düğmesi.
 */

/**
 * 16.12: sürücü otomatik selfie istemedi ("yanlış bir şey çekip gösterecek, ban yiyeceğim"). 12:20 kaydında otomatik
 * selfie üç kez kamera açtı, iki kez kamera yönünü okuyamadı. Artık asistan kameraya, deklanşöre, onaya ve Müsait'e
 * basmaz; Martı öne gelir, perde kalkar, sürücüye söylenir.
 */
object PhotoTime {
    const val SELFIE_SPEECH = "Selfie zamanı. Martı'yı açtım, selfie'yi sen çek."
    const val SELFIE_CARD = "Selfie zamanı · Martı açık, selfie'yi sen çek"
    const val SELFIE_NOTE = "Selfie zamanı · çekim sende"
    /** Aynı selfie isteği için yeniden söylenmeden önce geçen süre. */
    const val SAY_GAP_MS = 120_000L

    fun shouldSay(lastSaidAt: Long, now: Long): Boolean = lastSaidAt <= 0L || now - lastSaidAt > SAY_GAP_MS
}

/**
 * 16.12 kayıtları (03:55:42–03:55:57, 04:19, 04:22:55–04:23:43): Martı arkadayken teklif geldi, zil çaldı ama Martı
 * "Yolculuk Talebi" bildirimi göndermedi; asistan teklifi göremedi. Baloncuğa basınca Martı öne geldi, teklif son
 * saniyelerindeydi. Arkadaki uygulamanın ekranı okunamaz (Android kuralı); teklif zilden anlaşılır.
 *
 * Sürücü: "Bütün sesleri kısıp telefonu sessize aldığım hâlde zil çalmaya devam ediyor." Sessiz telefonda ses çıkarmanın
 * iki yolu var, ikisi de görülebilir:
 *  1. Alarm türünden çalmak (sessiz moddan etkilenmez) → çalan seslerde "alarm" görünür.
 *  2. Ses düzeyini kendisi açmak → ses düzeyi bir anda birkaç kademe yükselir (sürücü tuşla kademe kademe açar).
 * Hangisinin olduğu bilinmiyor: ikisi de dinlenir, her teklifte ikisi de kayda yazılır.
 */
object RingSense {
    /** Zil sayılan ses türleri (müzik/medya değil: Instagram videosu, müzik karışmasın). */
    val RING_USAGES = setOf(AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_NOTIFICATION_RINGTONE)

    /** Dinlenen ses kanalları (ses düzeyi sıçraması). */
    val STREAMS = setOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM, AudioManager.STREAM_RING,
        AudioManager.STREAM_NOTIFICATION)

    /** Tek değişimde en az bu kadar kademe yükselirse sıçrama sayılır (tuşla her basış 1 kademe). */
    const val JUMP_STEPS = 3

    /** Aynı zil için Martı yeniden öne getirilmeden önce geçen süre. */
    const val COOLDOWN_MS = 10_000L

    /** Asistanın kendi ses değişikliğinden (zil susturma / geri açma) sonra bu süre sıçrama sayılmaz. */
    const val OWN_CHANGE_MS = 3_000L

    /** Çalan seslerde zil türü var mı. */
    fun ringLike(usages: Collection<Int>): Boolean = usages.any { it in RING_USAGES }

    /** Yeni başlayan zil türü sesler (öncekinde yoktu, şimdi var). */
    fun ringStarted(before: Collection<Int>, after: Collection<Int>): Boolean =
        after.any { it in RING_USAGES && it !in before }

    /**
     * Ses düzeyi sıçraması: dinlenen kanalda tek değişimde [JUMP_STEPS] kademe ya da yarının altından en üste çıkış.
     * [max] bilinmiyorsa (≤ 0) yalnız kademe farkına bakılır.
     */
    fun volumeJump(stream: Int, prev: Int, now: Int, max: Int): Boolean {
        if (stream !in STREAMS || prev < 0 || now <= prev) return false
        if (now - prev >= JUMP_STEPS) return true
        return max > 0 && now >= max && prev <= max / 2
    }

    /**
     * Martı zil yüzünden öne getirilsin mi. Vardiya açık, Martı'da Müsait, iş yok, Martı önde değil, görüşme ve telefon
     * çalması yok, uyku / temizlik yok, teklif zaten ekranda değil ve son öne getirmeden [COOLDOWN_MS] geçti.
     */
    fun shouldBring(
        shift: Boolean, available: Boolean?, idle: Boolean, martiTop: Boolean, inCall: Boolean, phoneRinging: Boolean,
        sleeping: Boolean, cleaning: Boolean, offerVisible: Boolean, lastBringAt: Long, now: Long,
    ): Boolean = shift && available == true && idle && !martiTop && !inCall && !phoneRinging && !sleeping && !cleaning &&
        !offerVisible && (lastBringAt <= 0L || now - lastBringAt > COOLDOWN_MS)

    fun usageName(u: Int): String = when (u) {
        AudioAttributes.USAGE_MEDIA -> "müzik/medya"
        AudioAttributes.USAGE_GAME -> "oyun"
        AudioAttributes.USAGE_NOTIFICATION_RINGTONE -> "zil"
        AudioAttributes.USAGE_ALARM -> "alarm"
        AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_NOTIFICATION_EVENT -> "bildirim"
        AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE -> "navigasyon"
        AudioAttributes.USAGE_VOICE_COMMUNICATION -> "görüşme"
        AudioAttributes.USAGE_ASSISTANCE_SONIFICATION -> "sistem"
        AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY -> "erişilebilirlik"
        AudioAttributes.USAGE_UNKNOWN -> "bilinmeyen"
        else -> "tür $u"
    }

    fun streamName(s: Int): String = when (s) {
        AudioManager.STREAM_MUSIC -> "medya"
        AudioManager.STREAM_ALARM -> "alarm"
        AudioManager.STREAM_RING -> "zil"
        AudioManager.STREAM_NOTIFICATION -> "bildirim"
        else -> "kanal $s"
    }

    fun describe(usages: Collection<Int>): String = usages.map { usageName(it) }.ifEmpty { listOf("yok") }.joinToString(", ")
}

/**
 * Arkadan öne getirilen Martı'da (zil, talep bildirimi, baloncuk) bulunan teklif geç görülmüştür: 16.12 03:55 ve 04:19'da
 * teklif 3,2-3,4 sn sonra kapandı. Otomatik kabule uyan teklif en kısa beklemeyle ([AcceptTiming.MIN_DELAY_MS], iptal
 * penceresi korunur) kabul edilir. Eşikler ve karar değişmez.
 */
object FastAccept {
    /** Öne getirmeden sonra bu süre içinde okunan teklif "geç bulunmuş" sayılır. */
    const val SURFACE_WINDOW_MS = 4_000L

    fun surfaced(surfacedAt: Long, now: Long): Boolean = surfacedAt > 0L && now - surfacedAt in 0..SURFACE_WINDOW_MS

    fun delayMs(normalMs: Long, surfacedAt: Long, now: Long): Long =
        if (surfaced(surfacedAt, now)) minOf(normalMs, AcceptTiming.MIN_DELAY_MS) else normalMs
}

/**
 * 16.12 12:25 kaydı: üç dokunuşta "bildirim silme (bildirim erişimi yok)" adımı atlandı, sürücü fark etmedi. Erişim yokken
 * bildirim paneli açılıp "Tümünü temizle"ye basılır; sürücüye erişimi açması söylenir.
 */
object ShadeClear {
    /** Aranan metinler (One UI Türkçe / İngilizce, Pixel). Tam eşleşme: "Bildirim ayarları" gibi metinlere basılmaz. */
    val TEXTS = listOf("Tümünü temizle", "Tümünü sil", "Temizle", "Clear all", "Clear")
    private val IDS = listOf("clear_all", "dismiss_text", "clear_button")

    const val WAIT_MS = 1_500L
    const val NO_ACCESS_SPEECH = "Bildirim erişimi kapalı. Co-Pilot ayarlarında Kurulum'dan aç, bildirimler de silinsin."

    private fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale("tr", "TR"))

    fun matchesText(s: String?): Boolean {
        if (s.isNullOrBlank()) return false
        val n = norm(s)
        return TEXTS.any { norm(it) == n }
    }

    fun matchesId(id: String?): Boolean {
        val name = id?.substringAfterLast('/')?.lowercase(java.util.Locale.US) ?: return false
        return IDS.any { name.contains(it) }
    }

    /** Adaylar: (metin ya da açıklama, kimlik). Basılacak adayın sırası; yoksa -1. Metin kimlikten önce gelir. */
    fun pick(nodes: List<Pair<String?, String?>>): Int {
        val byText = nodes.indexOfFirst { matchesText(it.first) }
        if (byText >= 0) return byText
        return nodes.indexOfFirst { matchesId(it.second) }
    }
}
