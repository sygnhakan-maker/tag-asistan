package com.hakan.tagasistan

import java.net.URLDecoder
import java.util.Locale
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Aboneye otomatik WhatsApp cevabı (v0.9.82). Kurallıdır, yapay zekâ kullanmaz: süre ve ücret yalnız buradaki
 * hesaptan çıkar, uydurma rakam yazılamaz. Akış: abone araç ister → alış yeri sorulur → varış sorulur → sürücünün
 * durumuna göre (boş / yolcusu var / çalışmıyor / uzakta) süre ve ücretle teklif yazılır → abone onaylarsa iş
 * sürücüye bildirilir ve aboneye sürücünün konumu gider.
 *
 * Yer bilgisi mesajdaki koordinattan ya da Haritalar linkinden okunur; adres yazıldıysa çağıran haritada arar.
 * Mesafe kuş uçuşu × [ROAD] ile yaklaşık hesaplanır; cevaplarda hep "yaklaşık" denir.
 */
object SubReply {
    private val tr = Locale("tr")
    /** Kuş uçuşu mesafeyi yol mesafesine çeviren kat sayı (şehir içi). */
    const val ROAD = 1.35
    /** Konuşma bu kadar sessiz kalırsa baştan başlar. */
    const val TALK_MS = 45L * 60 * 1000
    /** Onaylanmış iş bu kadar sonra "süresi doldu" sayılır: sürücü uyarılır, iş sürücü kapatana kadar kayıtlı kalır (18.12 kaydı). */
    const val JOB_MS = 3L * 60 * 60 * 1000

    enum class Step { IDLE, ASK_PICKUP, ASK_DROP, OFFERED, CONFIRMED }
    /** [UNSURE]: onay kelimesi var ama soru, rakam, itiraz ya da kararsızlık da var (18.12 kaydı): onay sayılmaz, sorulur. */
    enum class Intent { RIDE, PRICE, WHERE, CANCEL, YES, NO, UNSURE, OTHER }

    data class Place(val lat: Double, val lon: Double, val label: String)
    data class Talk(val step: Step = Step.IDLE, val pickup: Place? = null, val drop: Place? = null, val at: Long = 0L, val price: Int? = null)

    /** [base]: açılış, [perKm]: km başı, [minFare]: en az ücret (TL). [perKm] 0 ise ücret yazılmaz. [speedKmh]: ortalama hız. */
    data class Tariff(val base: Double, val perKm: Double, val minFare: Double, val speedKmh: Double = 28.0, val farMin: Int = 20) {
        val set get() = perKm > 0.0
    }

    sealed class Avail {
        /** Vardiya kapalı. */
        object Off : Avail()
        object Free : Avail()
        /** Yolcusu var; [leftMin]: işin bitmesine kalan süre (bilinmiyorsa null). */
        data class Busy(val leftMin: Int?) : Avail()
        /** 18.12 kaydı: başka bir abonenin onaylı işi var; yeni teklif yazılmaz, ikinci onay alınmaz (çift rezervasyon). */
        object Taken : Avail()
    }

    /**
     * [reply]: aboneye gidecek yazı (null = cevap yok). [notify]: sürücüye söylenecek kısa cümle. [confirmed]: abone
     * teklifi onayladı (iş açılır). [cancelled]: abone onaylanmış işi iptal etti.
     */
    data class Out(val reply: String?, val talk: Talk, val notify: String? = null, val confirmed: Boolean = false, val cancelled: Boolean = false)

    // ---------------------------------------------------------------- mesajı anlama

    private fun low(s: String) = s.lowercase(tr)
    private val WORD = Regex("""[\p{L}\d]+""")
    private fun words(s: String) = WORD.findAll(low(s)).map { it.value }.toList()
    private fun has(text: String, vararg keys: String) = low(text).let { t -> keys.any { t.contains(it) } }

    fun intent(text: String): Intent {
        val w = words(text)
        return when {
            has(text, "iptal", "vazgeç", "gerek kalmadı", "gelmeyin", "gelme ") -> Intent.CANCEL
            has(text, "nerdesi", "neredesi", "nerde kaldı", "nerede kaldı", "ne zaman gel", "kaç dakika", "kaç dk", "konum at", "konumunu") -> Intent.WHERE
            has(text, "ne kadar tutar", "ücret", "fiyat", "kaç para", "kaç lira", "kaç tl", "kaça ") -> Intent.PRICE
            has(text, "müsait", "araç", "araba", "alır mısın", "alabilir mi", "gelir misin", "gelebilir mi", "beni al", "yolculuk",
                "gideceğim", "gidecem", "gitmem lazım", "gitmek istiyorum", "bırakır mısın", "lazım", "rezervasyon") -> Intent.RIDE
            // 18.12 kaydı: "200 olur mu?", "tamam bir düşüneyim", "pahalı ama tamam" onay sayılıyordu (yalnız ilk
            // kelimeye bakılıyordu). Onay yalnız kısa ve kesin cevapta: soru, rakam, itiraz ya da kararsızlık varsa UNSURE.
            else -> {
                val yes = w.any { it in YES_WORDS }
                val no = w.any { it in NO_WORDS || NO_STEMS.any { s -> it.startsWith(s) } }
                val hedge = text.contains('?') || text.any { it.isDigit() } || w.any { it in HEDGE_WORDS || HEDGE_STEMS.any { s -> it.startsWith(s) } }
                when {
                    no && !yes -> Intent.NO
                    yes && !no && !hedge && w.size <= 5 -> Intent.YES
                    yes -> Intent.UNSURE
                    else -> Intent.OTHER
                }
            }
        }
    }
    private val YES_WORDS = setOf("evet", "tamam", "tamamdır", "olur", "onaylıyorum", "onay", "uygun", "bekliyorum", "beklerim", "gel", "gelin", "ok", "okey", "tm", "tmm", "peki", "anlaştık")
    private val NO_WORDS = setOf("hayır", "yok", "istemiyorum", "olmaz", "kalsın", "gerek", "vazgeçtim")
    private val NO_STEMS = listOf("pahal", "istemi", "olmaz")
    /** Kararsızlık, pazarlık ve soru ekleri: onay kelimesiyle birlikte gelirse onay sayılmaz. */
    private val HEDGE_WORDS = setOf("ama", "fakat", "ancak", "acaba", "belki", "sonra", "mi", "mı", "mu", "mü", "indirim", "pazarlık",
        "yüksek", "fazla", "biraz", "değil", "yarın", "akşam", "sabah")
    private val HEDGE_STEMS = listOf("düşün", "bakar", "bakay", "bakal", "indir", "pazarl", "misin", "mısın", "musun", "müsün", "miyiz", "mıyız")

    private val C3D4D = Regex("""!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)""")
    private val CKEY = Regex("""(?:[?&](?:q|ll|query|destination|daddr|center)=|geo:|/@|/search/|/place/)(?:loc:)?(-?\d{1,2}\.\d{3,}),\s*(-?\d{1,3}\.\d{3,})""")
    private val CBARE = Regex("""(?<![\d.])(-?\d{1,2}\.\d{4,})\s*,\s*(-?\d{1,3}\.\d{4,})(?![\d.])""")

    /** Mesajdaki ya da bir Haritalar adresindeki koordinat ("…?q=41.01,29.02", "…/@41.01,29.02,17z", "41.0123, 29.0456"). */
    fun coords(text: String): Pair<Double, Double>? {
        val t = try { URLDecoder.decode(text.replace("+", " "), "UTF-8") } catch (_: Exception) { text }
        val m = C3D4D.find(t) ?: CKEY.find(t) ?: CBARE.find(t) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) lat to lon else null
    }

    private val SHORT = Regex("""https?://(?:maps\.app\.goo\.gl|goo\.gl/maps|g\.co/kgs|maps\.google\.com|(?:www\.)?google\.[a-z.]+/maps)\S*""", RegexOption.IGNORE_CASE)
    /** Mesajdaki Haritalar linki (koordinatı içinde değilse çağıran linki açıp yönlendirmeden okur). */
    fun mapsLink(text: String): String? = SHORT.find(text)?.value?.trimEnd('.', ',', ')')

    /** WhatsApp'ın konum iğnesi bildirimi: yalnız "Konum" yazar, koordinat gelmez. */
    fun isLocationPin(text: String): Boolean =
        words(text).joinToString(" ") in setOf("konum", "location", "canlı konum", "live location")

    // ---------------------------------------------------------------- hesap

    fun airKm(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = Math.toRadians(bLat - aLat); val dLon = Math.toRadians(bLon - aLon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).pow(2)
        return 2 * 6371.0 * asin(sqrt(h))
    }
    fun roadKm(a: Place, b: Place) = airKm(a.lat, a.lon, b.lat, b.lon) * ROAD
    /** Yol süresi (dk): hıza göre, en az 3 dk; 5'in üstü 5'e yuvarlanmaz, yukarı tam dakikaya alınır. */
    fun minutes(km: Double, t: Tariff): Int = max(3, ceil(km / t.speedKmh * 60 + 2).toInt())
    /** Ücret: açılış + km × km başı, en az [Tariff.minFare]; 10 TL'ye yuvarlanır. Tarife girilmemişse null. */
    fun price(km: Double, t: Tariff): Int? =
        if (!t.set) null else ((max(t.minFare, t.base + t.perKm * km) / 10.0).roundToInt() * 10)

    fun pinLink(lat: Double, lon: Double) = String.format(Locale.US, "https://maps.google.com/?q=%.5f,%.5f", lat, lon)

    /** Cümlenin başına hitap koyar ("Ahmet Bey, müsaitim…"); hitap yoksa cümle büyük harfle başlar. */
    private fun say(hitap: String, s: String) =
        if (hitap.isBlank()) s.replaceFirstChar { it.titlecase(tr) } else "${hitap.trim()}, $s"

    private const val ASK_PICKUP = "sizi nereden alayım? Haritalar'dan konum linki ya da açık adres yazabilirsiniz."
    private const val ASK_DROP = "nereye gideceksiniz? Adres ya da Haritalar linki yazabilirsiniz."

    // ---------------------------------------------------------------- konuşma

    /**
     * Abonenin bir mesajına karşılık ne yapılacağı. [place]: mesajdan çıkan yer (koordinat, link ya da, yer sorulmuşsa,
     * haritada aranan adres); [here]: sürücünün konumu (bilinmiyorsa null).
     */
    fun step(c: Portfolio.Customer, prev: Talk?, text: String, place: Place?, avail: Avail, t: Tariff, here: Place?, now: Long,
             martiDrop: Place? = null): Out {
        var talk = prev ?: Talk()
        if (talk.step != Step.IDLE && now - talk.at > (if (talk.step == Step.CONFIRMED) JOB_MS else TALK_MS)) talk = Talk()
        val h = c.hitap
        val who = c.name
        val i = intent(text)
        fun keep(step: Step = talk.step, pickup: Place? = talk.pickup, drop: Place? = talk.drop, price: Int? = talk.price) =
            Talk(step, pickup, drop, now, price)
        fun taken() = Out(say(h, "şu an başka bir müşterim var, yeni iş alamıyorum. Müsait olunca size yazarım."), Talk(),
            "$who araç istedi, onaylı başka abone işi var")

        if (i == Intent.CANCEL && talk.step != Step.IDLE)
            return Out(say(h, "tamam, iptal ettim."), Talk(), "$who abone işini iptal etti", cancelled = talk.step == Step.CONFIRMED)

        if (i == Intent.WHERE) {
            if (here == null) return Out(null, talk, "$who nerede olduğunu soruyor, konum bilinmiyor")
            val eta = talk.pickup?.takeIf { talk.step == Step.CONFIRMED && avail !is Avail.Busy }?.let { minutes(roadKm(here, it), t) }
            return Out(say(h, "şu an buradayım: ${pinLink(here.lat, here.lon)}" + (if (eta != null) " Yaklaşık $eta dk'da yanınızdayım." else "")), talk)
        }

        if (talk.step == Step.CONFIRMED) return Out(null, talk, "$who yazdı (onaylı abone işi)")

        if (talk.step == Step.OFFERED && place == null) return when (i) {
            Intent.YES -> if (avail is Avail.Taken) taken() else {
                val loc = here?.let { " Konumum: ${pinLink(it.lat, it.lon)}" } ?: ""
                val r = if (avail is Avail.Busy) "tamamdır, sizi sıraya aldım. İşim bitince yola çıkarken haber vereceğim."
                    else "tamamdır, yola çıkıyorum.$loc"
                Out(say(h, r), keep(Step.CONFIRMED), "$who onayladı" + (talk.price?.let { ", $it lira" } ?: "") +
                    ". Alış: ${talk.pickup?.label}", confirmed = true)
            }
            Intent.NO -> Out(say(h, "tamam, başka zaman görüşmek üzere."), Talk(), "$who teklifi kabul etmedi")
            // 18.12 kaydı: belirsiz cevap onay sayılmaz; ücret tekrar edilip açık onay istenir
            Intent.UNSURE -> Out(say(h, (talk.price?.let { "ücret yaklaşık ₺$it. " } ?: "") +
                "Onaylıyorsanız yalnız \"Evet\" yazar mısınız?"), keep(), "$who teklife net cevap vermedi, onay soruldu")
            else -> Out(null, talk, "$who yazdı, teklif bekliyor")
        }

        // Yolculuk akışı başlamadıysa yalnız araç / ücret isteği ya da gönderilen konum başlatır
        if (talk.step == Step.IDLE && i != Intent.RIDE && i != Intent.PRICE && place == null && !isLocationPin(text))
            return Out(null, talk, "$who yazdı")

        if (avail is Avail.Off)
            return Out(say(h, "şu an çalışmıyorum. Mesajınızı gördüm, en kısa zamanda dönüş yapacağım."), Talk(), "$who araç istedi, vardiya kapalı")
        // 18.12 kaydı: başka abonenin onaylı işi varken teklif yazılmaz (çift rezervasyon)
        if (avail is Avail.Taken) return taken()

        if (place == null) {
            if (isLocationPin(text)) return Out(say(h, "gönderdiğiniz konumu buradan okuyamıyorum. Haritalar'dan \"Paylaş\" ile link ya da açık adres yazar mısınız?"),
                keep(if (talk.step == Step.IDLE) Step.ASK_PICKUP else talk.step))
            return when (talk.step) {
                Step.IDLE -> Out(say(h, ASK_PICKUP), keep(Step.ASK_PICKUP))
                Step.ASK_PICKUP, Step.ASK_DROP -> Out(say(h, "bu adresi haritada bulamadım ya da birden çok yer çıktı. Haritalar'dan konum linki ya da semt/ilçe ile daha açık bir adres yazar mısınız?"), keep())
                else -> Out(null, talk, "$who yazdı")
            }
        }

        // Yer geldi: alış yoksa alış, varsa varış. 18.12 kaydı: bulunan alış yeri aboneye yazılır ki yanlışı fark etsin.
        if (talk.pickup == null || talk.step == Step.ASK_PICKUP)
            return Out(say(h, "alış yeri: ${place.label}. ${ASK_DROP.replaceFirstChar { it.titlecase(tr) }}"),
                keep(Step.ASK_DROP, pickup = place, drop = null, price = null))

        val pickup = talk.pickup!!
        val tripKm = roadKm(pickup, place)
        val fare = price(tripKm, t)
        val km = String.format(tr, "%.0f", max(1.0, tripKm))
        // 18.12 kaydı: mesafe kuş uçuşundan tahmin; ücret kesin rakam gibi yazılmasın
        val fareLine = if (fare != null) "Yolculuk yaklaşık $km km, ücret yaklaşık ₺$fare." else "Yolculuk yaklaşık $km km; ücreti birazdan yazacağım."
        // 18.12 kaydı: yolcu varken süre sürücünün şu anki yerinden değil, Martı işinin varışından hesaplanır;
        // varış bilinmiyorsa toplam süre yazılmaz
        val from = if (avail is Avail.Busy) martiDrop else here
        val toYou = from?.let { minutes(roadKm(it, pickup), t) }
        val head = when (avail) {
            is Avail.Busy -> when {
                avail.leftMin == null -> "şu an yolcum var. İşim bitince sizi sıraya alabilirim."
                toYou == null -> "şu an yolcum var, yaklaşık ${avail.leftMin} dk sonra müsaitim; sizi sıraya alabilirim."
                else -> "şu an yolcum var, yaklaşık ${avail.leftMin} dk sonra müsaitim. Sizi sıraya alırsam yaklaşık ${avail.leftMin + toYou} dk'da yanınızdayım."
            }
            else -> when {
                toYou == null -> "müsaitim."
                toYou > t.farMin -> "şu an biraz uzaktayım, yaklaşık $toYou dk'da yanınızda olabilirim. Beklerseniz gelirim."
                else -> "müsaitim, yaklaşık $toYou dk'da yanınızdayım."
            }
        }
        return Out(say(h, "$head Alış: ${pickup.label}, varış: ${place.label}. $fareLine Doğruysa onaylıyor musunuz?"), keep(Step.OFFERED, drop = place, price = fare),
            if (fare == null) "$who teklif bekliyor, tarife girilmemiş: ücreti sen yaz" else null)
    }

    // ---------------------------------------------------------------- onaylı işin saklanması (tek satır)

    data class Job(val phone: String, val name: String, val pickup: Place, val drop: Place, val price: Int?, val at: Long)

    private fun safe(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()
    fun encodeJob(j: Job?): String = if (j == null) "" else listOf(j.phone, safe(j.name), j.pickup.lat, j.pickup.lon, safe(j.pickup.label),
        j.drop.lat, j.drop.lon, safe(j.drop.label), j.price ?: -1, j.at).joinToString("\t")
    fun decodeJob(s: String): Job? {
        val f = s.split('\t')
        if (f.size < 10) return null
        return try {
            Job(f[0], f[1], Place(f[2].toDouble(), f[3].toDouble(), f[4]), Place(f[5].toDouble(), f[6].toDouble(), f[7]),
                f[8].toInt().takeIf { it >= 0 }, f[9].toLong())
        } catch (_: Exception) { null }
    }

    /** Açık (süresi dolmamış) onaylı abone işi; yoksa null. */
    fun openJob(enc: String, now: Long): Job? = decodeJob(enc)?.takeIf { now - it.at < JOB_MS }
    /** Onaylı iş var ama süresi doldu (kapatılması gerekir). */
    fun expiredJob(enc: String, now: Long): Job? = decodeJob(enc)?.takeIf { now - it.at >= JOB_MS }
    /**
     * 18.12 kaydı: süre dolunca iş kendiliğinden kapatılıp Martı Müsait'e alınıyor, otomatik kabul engeli kalkıyordu
     * (araçta abone varken). İş kaydı sürücü kapatana kadar durur; otomatik kabul engeli de süreden bağımsızdır.
     */
    fun holdsAutoAccept(enc: String): Boolean = decodeJob(enc) != null
    /** Süre dolunca yalnız sürücü uyarılır; kapatma ve Müsait'e dönüş sürücünün eylemiyle olur. */
    const val EXPIRED_SPEECH = "Abone işinin süresi doldu. Bitirdiysen ana sayfada işe dokunup bitir."

    /**
     * 18.12 kaydı: müsaitlik onaylı abone işini ve sürücünün kendi Meşgul'ünü de hesaba katar. [otherJob]: başka bir
     * abonenin onaylı işi açık; [driverBusy]: sürücü Martı'da Meşgul'e kendi geçti (mola).
     */
    fun availOf(shiftActive: Boolean, phaseNone: Boolean, dropoff: Boolean, leftMin: Int?, otherJob: Boolean, driverBusy: Boolean): Avail = when {
        !shiftActive -> Avail.Off
        otherJob -> Avail.Taken
        !phaseNone -> Avail.Busy(if (dropoff) leftMin else null)
        driverBusy -> Avail.Off
        else -> Avail.Free
    }

    /**
     * 18.12 kaydı: abone başlığı yazılı adresle aranınca birden çok sonuç çıkabilir. Sonuçlar birbirinden [spreadKm]'den
     * uzaksa hangisi olduğu bilinemez: null (aboneden daha açık adres istenir).
     */
    fun pickGeo(found: List<Place>, spreadKm: Double = 2.0): Place? {
        val first = found.firstOrNull() ?: return null
        return first.takeIf { found.all { airKm(first.lat, first.lon, it.lat, it.lon) <= spreadKm } }
    }

    // ---------------------------------------------------------------- konuşmaların saklanması (18.12 kaydı)

    /** Servis yeniden başlayınca konuşma kaybolmasın diye abone başına adım prefs'e yazılır (satır başına bir abone). */
    fun encodeTalks(talks: Map<String, Talk>, now: Long): String = talks.entries
        .filter { (_, t) -> t.step != Step.IDLE && now - t.at <= (if (t.step == Step.CONFIRMED) JOB_MS else TALK_MS) }
        .joinToString("\n") { (phone, t) ->
            listOf(phone, t.step.name, t.at, t.price ?: -1, pl(t.pickup), pl(t.drop)).joinToString("\t")
        }
    private fun pl(p: Place?) = if (p == null) "\t\t" else "${p.lat}\t${p.lon}\t${safe(p.label)}"
    fun decodeTalks(s: String): Map<String, Talk> {
        val out = HashMap<String, Talk>()
        for (line in s.split('\n')) {
            val f = line.split('\t')
            if (f.size < 10) continue
            try {
                fun place(i: Int) = if (f[i].isBlank()) null else Place(f[i].toDouble(), f[i + 1].toDouble(), f[i + 2])
                out[f[0]] = Talk(Step.valueOf(f[1]), place(4), place(7), f[2].toLong(), f[3].toInt().takeIf { it >= 0 })
            } catch (_: Exception) {}
        }
        return out
    }
    /** Kayıtlı onaylı iş konuşması geri yüklenir: abonenin "iptal"i yeniden başlamadan sonra da tanınır. */
    fun talkOf(j: Job) = Talk(Step.CONFIRMED, j.pickup, j.drop, j.at, j.price)

    /** Abone işi onaylanınca Martı'nın Meşgul'e alınması (v0.9.83). */
    enum class BusyAct { NOW, WAIT, SKIP }

    /**
     * [NOW]: şimdi Meşgul'e al. [WAIT]: Martı yolcusu var ya da başka bir akış sürüyor, bitince al (Martı işi bitince
     * yeni teklif gelmesin). [SKIP]: ayar kapalı, vardiya kapalı, uyku / temizlik ya da abone işi artık yok.
     */
    fun busyAct(enabled: Boolean, shiftActive: Boolean, sleeping: Boolean, jobOpen: Boolean, martiJob: Boolean, flowRunning: Boolean): BusyAct = when {
        !enabled || !shiftActive || sleeping || !jobOpen -> BusyAct.SKIP
        martiJob || flowRunning -> BusyAct.WAIT
        else -> BusyAct.NOW
    }

    /**
     * Abone işi bitti (sürücü kapattı ya da abone iptal etti): Martı yeniden Müsait'e alınsın mı (v0.9.84)? Yalnız
     * Meşgul'e bu iş için asistan aldıysa ([weSetBusy]); sürücü molaya kendi çıktıysa dokunulmaz.
     */
    fun availableAfter(enabled: Boolean, weSetBusy: Boolean, shiftActive: Boolean, sleeping: Boolean, martiJob: Boolean): Boolean =
        enabled && weSetBusy && shiftActive && !sleeping && !martiJob

    /** Aynı bildirim yeniden yayınlanınca (WhatsApp cevabımızdan sonra bildirimi günceller) ikinci kez cevaplanmaz. */
    class Dedup(private val windowMs: Long = 10L * 60 * 1000) {
        private val seen = HashMap<String, Long>()
        fun fresh(phone: String, text: String, now: Long): Boolean {
            seen.entries.removeAll { now - it.value > windowMs }
            val k = phone + "|" + text.trim()
            if (seen.containsKey(k)) return false
            seen[k] = now
            return true
        }
    }
}
