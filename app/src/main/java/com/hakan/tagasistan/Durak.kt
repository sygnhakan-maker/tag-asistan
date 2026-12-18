package com.hakan.tagasistan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Durak modu (v0.9.87, 1. aşama): taksi durağının kâtibi işi WhatsApp'tan atar
 * ("05321234567 / BULGURLU BAĞCILAR 1100 TL TURKUAZ TAKSİ"). Asistan kayıtlı kâtibin mesajını tanır, kâtibe "Tamamdır"
 * yazar, işi kaydeder (ücret, km, litre, yakıt TL, ödeme şekli), yolcunun numarasını durak yolcuları arasında tutar.
 *
 * Buradaki her şey saf mantıktır (Android'e bağlı değil) ve birim testlidir. Saklama ve kazanca işleme [DurakStore]'da;
 * WhatsApp'a değen taraf [MartiAccessibilityService]'tedir. Yapay zekâ bu akışta hiçbir karar vermez.
 */
object Durak {
    const val DEFAULT_ACK = "Tamamdır"
    /** Yer tutucular: {hitap} (" Ahmet Bey" ya da boş), {durakdan} ("Turkuaz Taksi'den"), {ad} (sürücünün adı). */
    const val DEFAULT_FIRST = "Merhaba{hitap}, {durakdan} {ad} ben, konum atabilir misiniz?"
    /** v0.9.88: gün başında kâtibe giden boş bildirimi; {yer}: [placeLabel] ("Ümraniye Çakmak"). */
    const val DEFAULT_FREE = "{yer} civarı boşum"
    /** v0.9.88: yer adı bilinmeden kâtibe yazılacak en kısa boş bildirimi. */
    const val FREE_NO_PLACE = "Boşum"
    /** Aynı yolcu + aynı ücret bu süre içinde yeniden gelirse aynı iştir (WhatsApp bildirimi tekrar yayınlar). */
    const val SAME_JOB_MS = 30L * 60 * 1000
    /** Kâtibin "yanlış attım / iptal" mesajı bu süre içindeki açık işe bağlanır. */
    const val CANCEL_HINT_MS = 45L * 60 * 1000
    private const val NOTES_MAX = 12
    private const val NOTES_KEEP_MS = 24L * 60 * 60 * 1000

    private val tr = Locale("tr", "TR")
    private fun low(s: String) = s.lowercase(tr)

    // ---------------------------------------------------------------- kâtipler

    /** [phone]: yalnız rakam, ülke koduyla. [name]: sürücünün verdiği ad. [contact]: rehberdeki adı (WhatsApp başlığı). */
    data class Dispatcher(val phone: String, val name: String, val contact: String)

    private fun safe(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()

    fun encodeDispatchers(list: List<Dispatcher>): String =
        list.joinToString("\n") { listOf(it.phone, safe(it.name), safe(it.contact)).joinToString("\t") }

    fun decodeDispatchers(s: String): List<Dispatcher> = s.split('\n').mapNotNull { line ->
        val f = line.split('\t')
        if (f.isEmpty() || f[0].isBlank()) null else Dispatcher(f[0], f.getOrElse(1) { "" }, f.getOrElse(2) { "" })
    }

    /** Aynı numara tek kâtiptir (yeniden eklenirse adı güncellenir). */
    fun putDispatcher(list: List<Dispatcher>, d: Dispatcher): List<Dispatcher> =
        list.filter { it.phone != d.phone } + d

    /**
     * WhatsApp bildiriminin başlığı kayıtlı bir kâtibe mi ait? Başlık numaraysa numarayla, değilse rehberdeki adla
     * (ya da sürücünün verdiği adla) eşlenir. Grup başlıkları ("… @ Grup", "Grup: Kişi") eşlenmez.
     */
    fun findDispatcher(list: List<Dispatcher>, title: String): Dispatcher? = matchDispatcher(list, title)?.dispatcher

    /** [sure]: numarayla ya da rehberdeki adla eşlendi. false: yalnız sürücünün verdiği adla (kendiliğinden yazılmaz). */
    data class DispatcherMatch(val dispatcher: Dispatcher, val sure: Boolean)

    /**
     * v0.9.87 durak modu: sürücünün verdiği ad ("Mehmet") rehberdeki başka bir kişinin adı olabilir; o kişinin mesajına
     * "Tamamdır" gitmesin. Rehber adı bilinen kâtip yalnız numara ya da rehber adıyla eşlenir; sürücünün verdiği adla
     * eşleşme yalnız rehber adı bilinmeyen kâtipte olur ve [DispatcherMatch.sure] false döner.
     */
    fun matchDispatcher(list: List<Dispatcher>, title: String): DispatcherMatch? {
        if (list.isEmpty()) return null
        Portfolio.phoneInTitle(title)?.let { p -> return list.firstOrNull { it.phone == p }?.let { DispatcherMatch(it, true) } }
        val c = low(Portfolio.cleanTitle(title))
        if (c.isEmpty() || c.contains(" @ ")) return null
        list.firstOrNull { it.contact.isNotBlank() && low(it.contact) == c }?.let { return DispatcherMatch(it, true) }
        return list.firstOrNull { it.contact.isBlank() && it.name.isNotBlank() && low(it.name) == c }?.let { DispatcherMatch(it, false) }
    }

    // ---------------------------------------------------------------- iş mesajını anlama

    /** Kâtibin attığı iş. [price] null: mesajda ücret yok (sürücüye sorulur, kendiliğinden "Tamamdır" yazılmaz). */
    data class Parsed(val phone: String, val route: String, val pickup: String, val drop: String, val price: Int?)

    /** Türkiye numarası: 05xx…, 5xx…, +90 5xx…, 0212… (boşluk, tire ya da nokta ile bölünmüş olabilir). */
    private val PHONE = Regex("""(?<![\d+])(?:\+?\s?90[\s.\-]?|0)?\(?([2-5]\d{2})\)?[\s.\-]?(\d{3})[\s.\-]?(\d{2})[\s.\-]?(\d{2})(?!\d)""")
    private val PRICE = Regex("""(?i)(?:₺\s?(\d{1,3}(?:[.,]\d{3})+|\d{2,6})|(\d{1,3}(?:[.,]\d{3})+|\d{2,6})\s?(?:tl|₺|lira|try)(?![\p{L}]))""")
    private val NOISE_WORDS = setOf("taksi", "taxi", "taksı", "durak", "durağı", "abi", "abi̇")
    private val SPLIT = Regex("""\s*(?:-|–|—|→|->|>|/|\bden\b|\bdan\b)\s*""")

    private val IBAN_ANY = Regex("""(?i)\bTR\s?\d{2}(?:\s?\d{4}){5}\s?\d{2}\b""")

    /** Mesajdaki ilk telefon numarası (ülke koduyla, yalnız rakam) ya da null. IBAN'daki rakamlar sayılmaz. */
    fun phoneIn(text: String): String? = PHONE.find(text.replace(IBAN_ANY, " "))?.let { m ->
        Portfolio.normalize("0" + m.groupValues.drop(1).joinToString(""))
    }

    /**
     * v0.9.87 durak modu: ücret birimi Türkçe küçük harfe çevrilmiş metinde aranır ("1200 LİRA": (?i) noktalı İ'yi
     * tanımıyordu). tr küçültmesi harf sayısını değiştirmez; değiştirirse (beklenmez) metnin kendisi kullanılır.
     */
    private fun priceText(text: String): String = low(text).takeIf { it.length == text.length } ?: text

    private fun priceMatches(text: String) = PRICE.findAll(priceText(text))

    private fun priceValue(m: MatchResult): Int? =
        m.groupValues[1].ifBlank { m.groupValues[2] }.replace(".", "").replace(",", "").toIntOrNull()?.takeIf { it in 50..20000 }

    /** Mesajdaki ücret (TL). 50 TL'nin altı ve 20.000 TL'nin üstü ücret sayılmaz. */
    fun priceIn(text: String): Int? = priceMatches(text).firstNotNullOfOrNull { priceValue(it) }

    /** "BULGURLU BAĞCILAR" → "Bulgurlu Bağcılar". */
    fun titleCase(s: String): String = s.split(' ').filter { it.isNotBlank() }.joinToString(" ") { w ->
        val l = w.lowercase(tr)
        l.replaceFirstChar { it.titlecase(tr) }
    }

    /**
     * Kâtibin iş mesajı mı? Telefon numarası şarttır. Güzergâh: numaradan sonra, ücretten önce yazılan (ücret satırının
     * kalanı); durağın imzası ("TURKUAZ TAKSİ") ve "taksi" sözü atılır. Numara yoksa null.
     */
    fun parseJob(input: String, stand: String): Parsed? {
        // Kâtip durak hesabının IBAN'ını da yazar ("TR12 0001 0002 …"): IBAN'daki rakamlar numara sanılmasın
        val text = input.replace(IBAN_ANY, " ")
        val pm = PHONE.find(text) ?: return null
        val phone = phoneIn(text) ?: return null
        val price = priceIn(text)
        val priceMatch = priceMatches(text).firstOrNull { priceValue(it) == price && price != null }
        val priceValueText = priceMatch?.let { text.substring(it.range) }
        // Güzergâh: numaranın bittiği yerden ücretin başladığı yere kadar; ücret numaradan önceyse ücret satırının kalanı
        val raw = when {
            priceMatch != null && priceMatch.range.first > pm.range.last -> text.substring(pm.range.last + 1, priceMatch.range.first)
            priceValueText != null -> text.lines().firstOrNull { it.contains(priceValueText) }?.replace(priceValueText, " ") ?: ""
            else -> text.substring(pm.range.last + 1).lines().firstOrNull { it.isNotBlank() } ?: ""
        }.replace(PHONE, " ")
        val route = cleanRoute(raw, stand)
        val (pick, drop) = splitRoute(route)
        return Parsed(phone, route, pick, drop, price)
    }

    /**
     * v0.9.87 durak modu: bir mesajda birden çok iş olabilir (her biri kendi numarasıyla). Mesaj her yeni numaranın
     * başından bölünür, her parça ayrı okunur. Aynı numara ikinci kez geçerse yeni iş sayılmaz.
     */
    fun parseJobs(input: String, stand: String): List<Parsed> {
        val text = input.replace(IBAN_ANY, " ")
        val starts = mutableListOf<Int>(); val seen = HashSet<String>()
        PHONE.findAll(text).forEach { m ->
            val p = Portfolio.normalize("0" + m.groupValues.drop(1).joinToString("")) ?: return@forEach
            if (seen.add(p)) starts += m.range.first
        }
        if (starts.size <= 1) return listOfNotNull(parseJob(text, stand))
        return starts.indices.mapNotNull { i ->
            val from = if (i == 0) 0 else starts[i]
            val to = if (i + 1 < starts.size) starts[i + 1] else text.length
            parseJob(text.substring(from, to), stand)
        }.distinctBy { it.phone }
    }

    private val SEP_TOKEN = Regex("""^[/\-–—>→|]+$""")
    private val STRIP_EDGE = Regex("""^[/\-–—>→|]+|[/\-–—>→|]+$""")

    private fun cleanRoute(raw: String, stand: String): String {
        val words = raw.replace('*', ' ').replace('\n', ' ').replace(Regex("""[,;:!?.()"“”]"""), " ")
            .split(Regex("""\s+""")).filter { it.isNotBlank() }
        // v0.9.87 durak modu: durağın imzası yalnız TAM ad olarak atılır ("Çekmeköy Taksi" durağında "ÇEKMEKÖY KADIKÖY"
        // işinin alışı silinmesin). Bölünmüş yazılan imza ("TUR KUAZ TAKSİ") da tam ad sayılır.
        val noStand = dropStand(words, stand)
        val kept = noStand.filter { w -> low(w) !in NOISE_WORDS }.toMutableList()
        // v0.9.87 durak modu: numaranın yanındaki ayraç ("05xx / BULGURLU BAĞCILAR") güzergâhın başında / sonunda kalmasın
        while (kept.isNotEmpty() && SEP_TOKEN.matches(kept.first())) kept.removeAt(0)
        while (kept.isNotEmpty() && SEP_TOKEN.matches(kept.last())) kept.removeAt(kept.size - 1)
        if (kept.isNotEmpty()) {
            kept[0] = kept[0].replace(STRIP_EDGE, "")
            kept[kept.size - 1] = kept[kept.size - 1].replace(STRIP_EDGE, "")
        }
        return titleCase(kept.filter { it.isNotBlank() }.joinToString(" ")).take(80)
    }

    /** [words] içinden durağın tam adını (sırasıyla bütün kelimeleri; bir kelime iki parça yazılmış olabilir) atar. */
    private fun dropStand(words: List<String>, stand: String): List<String> {
        val sw = low(stand).split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (sw.isEmpty()) return words
        val out = mutableListOf<String>(); var i = 0
        while (i < words.size) {
            val used = standAt(words, i, sw)
            if (used > 0) { i += used; continue }
            out += words[i]; i++
        }
        return out
    }

    /** [words]'ün [from]'dan başlayan kısmı durağın tam adıysa kullanılan kelime sayısı, değilse 0. */
    private fun standAt(words: List<String>, from: Int, sw: List<String>): Int {
        var i = from
        for (s in sw) {
            if (i < words.size && low(words[i]) == s) { i++; continue }
            if (i + 1 < words.size && low(words[i] + words[i + 1]) == s) { i += 2; continue }
            return 0
        }
        return i - from
    }

    /** Alış ve varış: ayraç varsa ondan, yoksa yalnız iki kelimeyse (semt semt) bölünür; bilinmiyorsa boş. */
    fun splitRoute(route: String): Pair<String, String> {
        val parts = route.split(SPLIT).map { it.trim() }.filter { it.isNotBlank() }
        if (parts.size == 2) return parts[0] to parts[1]
        val w = route.split(' ').filter { it.isNotBlank() }
        return if (w.size == 2) w[0] to w[1] else "" to ""
    }

    /** Kâtip işi geri mi aldı ("YANLIŞ ATTIM", "iptal", "vazgeçti")? Karar sürücünündür: yalnız işaret konur. */
    fun isCancel(text: String): Boolean {
        val t = low(text)
        return listOf("yanlış at", "yanlis at", "yanlış gönder", "iptal", "vazgeç", "vazgec", "gerek kalmadı", "gerek yok", "boş ver", "boşver", "almayın", "alma abi")
            .any { t.contains(it) }
    }

    // ---------------------------------------------------------------- iş

    enum class Status { OPEN, PICKED, DONE, CANCELLED }
    enum class Pay { NONE, CASH, IBAN }

    /**
     * Bir durak işi. [id]: kâtibin mesajının geldiği an (benzersiz; kazanç kaydında işin "accepted" anı olur).
     * [odoStart] / [odoPick]: işin başında ve yolcu alınınca [Tracker.odometerKm] (bilinmiyorsa −1).
     */
    data class Job(
        val id: Long,
        val dispatcher: String,
        val phone: String,
        val route: String,
        val pickup: String = "",
        val drop: String = "",
        val price: Int?,
        val status: Status = Status.OPEN,
        val pay: Pay = Pay.NONE,
        val acked: Boolean = false,
        val ackFailed: Boolean = false,
        val wrote: Boolean = false,
        val pickedAt: Long = 0L,
        val endedAt: Long = 0L,
        val odoStart: Double = -1.0,
        val odoPick: Double = -1.0,
        val pickupKm: Double = 0.0,
        val tripKm: Double = 0.0,
        val liters: Double = 0.0,
        val fuelTl: Double = 0.0,
        val kmKnown: Boolean = false,
        val passengerMsgs: Int = 0,
        val passengerLoc: Boolean = false,
        val lastPassengerMsg: String = "",
        val cancelHint: Boolean = false,
        /** v0.9.87 durak modu: [odoStart] / [odoPick] hangi vardiyanın sayacından ([Tracker.shiftStart]); sayaç her vardiya sıfırlanır. */
        val odoStartShift: Long = 0L,
        val odoPickShift: Long = 0L,
    ) {
        val open get() = status == Status.OPEN || status == Status.PICKED
        val km get() = pickupKm + tripKm
        /** Net: ücret − yakılan yakıt (ücret bilinmiyorsa 0'dan). */
        val net get() = (price ?: 0) - fuelTl
        /** Kartta görünen güzergâh: "Bulgurlu → Bağcılar" ya da kâtibin yazdığı hâli. */
        val routeLabel get() = if (pickup.isNotBlank() && drop.isNotBlank()) "$pickup → $drop" else route.ifBlank { "Güzergâh yazılmamış" }
    }

    fun toJson(j: Job): JSONObject = JSONObject()
        .put("id", j.id).put("dispatcher", j.dispatcher).put("phone", j.phone).put("route", j.route)
        .put("pickup", j.pickup).put("drop", j.drop).put("price", j.price ?: -1).put("status", j.status.name)
        .put("pay", j.pay.name).put("acked", j.acked).put("ackFailed", j.ackFailed).put("wrote", j.wrote)
        .put("pickedAt", j.pickedAt).put("endedAt", j.endedAt).put("odoStart", j.odoStart).put("odoPick", j.odoPick)
        .put("pickupKm", j.pickupKm).put("tripKm", j.tripKm).put("liters", j.liters).put("fuelTl", j.fuelTl)
        .put("kmKnown", j.kmKnown).put("passengerMsgs", j.passengerMsgs).put("passengerLoc", j.passengerLoc)
        .put("lastPassengerMsg", j.lastPassengerMsg).put("cancelHint", j.cancelHint)
        .put("odoStartShift", j.odoStartShift).put("odoPickShift", j.odoPickShift)

    fun fromJson(o: JSONObject): Job? {
        val id = o.optLong("id", 0L); val phone = o.optString("phone", "")
        if (id <= 0L || phone.isBlank()) return null
        return Job(
            id = id, dispatcher = o.optString("dispatcher", ""), phone = phone, route = o.optString("route", ""),
            pickup = o.optString("pickup", ""), drop = o.optString("drop", ""),
            price = o.optInt("price", -1).takeIf { it > 0 },
            status = try { Status.valueOf(o.optString("status", "OPEN")) } catch (_: Exception) { Status.OPEN },
            pay = try { Pay.valueOf(o.optString("pay", "NONE")) } catch (_: Exception) { Pay.NONE },
            acked = o.optBoolean("acked"), ackFailed = o.optBoolean("ackFailed"), wrote = o.optBoolean("wrote"),
            pickedAt = o.optLong("pickedAt"), endedAt = o.optLong("endedAt"),
            odoStart = o.optDouble("odoStart", -1.0), odoPick = o.optDouble("odoPick", -1.0),
            pickupKm = o.optDouble("pickupKm", 0.0), tripKm = o.optDouble("tripKm", 0.0),
            liters = o.optDouble("liters", 0.0), fuelTl = o.optDouble("fuelTl", 0.0), kmKnown = o.optBoolean("kmKnown"),
            passengerMsgs = o.optInt("passengerMsgs"), passengerLoc = o.optBoolean("passengerLoc"),
            lastPassengerMsg = o.optString("lastPassengerMsg", ""), cancelHint = o.optBoolean("cancelHint"),
            odoStartShift = o.optLong("odoStartShift", 0L), odoPickShift = o.optLong("odoPickShift", 0L),
        )
    }

    /** [shift]: sayacın ait olduğu vardiya ([Tracker.shiftStart]). */
    fun newJob(p: Parsed, dispatcher: String, now: Long, odo: Double?, shift: Long = 0L): Job =
        Job(id = now, dispatcher = dispatcher, phone = p.phone, route = p.route, pickup = p.pickup, drop = p.drop,
            price = p.price, odoStart = odo ?: -1.0, odoStartShift = shift)

    /** Aynı iş zaten kayıtlı mı (WhatsApp aynı bildirimi yeniden yayınlar; kâtip aynı işi iki kez yapıştırabilir)? */
    fun duplicate(jobs: List<Job>, p: Parsed, now: Long): Job? =
        jobs.lastOrNull { it.phone == p.phone && it.price == p.price && it.status != Status.CANCELLED && now - it.id in 0..SAME_JOB_MS }

    /** v0.9.87 durak modu: kâtibin mesajıyla ne yapılacak ([dispatch]). */
    sealed class Action {
        /** Yeni iş(ler). [total]: mesajdaki iş sayısı (birden çoksa kendiliğinden "Tamamdır" yazılmaz, sürücü karar verir). */
        data class NewJobs(val jobs: List<Parsed>, val total: Int) : Action()
        /** Açık işin yazılmamış ücreti geldi: yeni iş açılmaz, ücret o işe yazılır. */
        data class FillPrice(val job: Job, val price: Int) : Action()
        /** Aynı iş yeniden geldi (yeni bir şey yok): yalnız kayda not. */
        data class Repeat(val job: Job) : Action()
        /** Kâtip işi geri almış olabilir: [job]'a işaret konur (iş kendiliğinden iptal edilmez). */
        data class Cancel(val job: Job?) : Action()
        /** İş dışı mesaj ya da açık işle ilgili soru ("05xx KAÇ DK"): "Kâtipten son mesajlar"a. */
        object Note : Action()
    }

    /**
     * v0.9.87 durak modu: kâtibin mesajı yeni iş mi, açık işin devamı mı, geri alma mı? Numara geçen her mesaj iş
     * sayılmaz: "05xx YANLIŞ ATTIM" geri almadır, açık işin numarasıyla gelen "KAÇ DK" ya da yeniden yapıştırılan iş
     * yeni iş açmaz. Açık (OPEN / PICKED) işle aynı numara, yaşı ve ücreti ne olursa olsun aynı iştir; 30 dk'lık
     * "aynı numara + aynı ücret" kuralı yalnız bitmiş işler için kalır.
     */
    fun dispatch(jobs: List<Job>, body: String, stand: String, now: Long): Action {
        val parsed = parseJobs(body, stand)
        val open = jobs.filter { it.open }
        if (isCancel(body)) {
            val target = if (parsed.isNotEmpty()) open.lastOrNull { j -> parsed.any { it.phone == j.phone } }
                else open.lastOrNull { now - it.id in 0..CANCEL_HINT_MS }
            return Action.Cancel(target)
        }
        if (parsed.isEmpty()) return Action.Note
        val done = jobs.filter { it.status == Status.DONE }
        if (parsed.size == 1) {
            val p = parsed[0]
            val e = open.lastOrNull { it.phone == p.phone }
            if (e != null) {
                if (e.price == null && p.price != null) return Action.FillPrice(e, p.price)
                return if (extraWords(body, e, stand).isEmpty() && (p.price == null || p.price == e.price)) Action.Repeat(e) else Action.Note
            }
            duplicate(done, p, now)?.let { return Action.Repeat(it) }
            return Action.NewJobs(listOf(p), 1)
        }
        val fresh = parsed.filter { p -> open.none { it.phone == p.phone } && duplicate(done, p, now) == null }
        if (fresh.isEmpty()) return Action.Repeat(open.lastOrNull { j -> parsed.any { it.phone == j.phone } } ?: jobs.last { j -> parsed.any { it.phone == j.phone } })
        return Action.NewJobs(fresh, parsed.size)
    }

    private val UNIT_WORDS = setOf("tl", "try", "lira", "₺")

    /**
     * Mesajda açık işin kendisinden (numara, ücret, güzergâh, durağın adı) başka söz var mı? ("KAÇ DK", "KONUM AT")
     * Varsa mesaj iş tekrarı değil, kâtibin notudur.
     */
    fun extraWords(body: String, job: Job, stand: String): List<String> {
        var t = body.replace(IBAN_ANY, " ").replace(PHONE, " ")
        t = priceText(t).let { lt -> PRICE.replace(lt, " ") }
        val known = (low(job.route).split(Regex("""\s+""")) + low(stand).split(Regex("""\s+"""))).filter { it.isNotBlank() }.toSet()
        val w = low(t).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotBlank() }
        val out = mutableListOf<String>(); var i = 0
        while (i < w.size) {
            // bölünmüş yazılmış kelime ("TUR KUAZ") bilinen kelime sayılır
            if (i + 1 < w.size && (w[i] + w[i + 1]) in known) { i += 2; continue }
            val x = w[i]; i++
            if (x !in known && x !in NOISE_WORDS && x !in UNIT_WORDS && !x.all { it.isDigit() }) out += x
        }
        return out
    }

    /**
     * Yolcu alındı: alışa giden km kapanır. Kilometre sayacı yoksa (vardiya kapalı) alışa km bilinmez.
     * v0.9.87 durak modu: sayaç her vardiyada sıfırlanır; iş başka vardiyada başladıysa ([shift] farklı) alışa km
     * bilinmez sayılır (farklı vardiyaların sayaçları birbirinden çıkarılmaz).
     */
    fun pickedUp(j: Job, odo: Double?, now: Long, shift: Long = 0L): Job {
        if (j.status != Status.OPEN) return j
        val sameShift = j.odoStartShift == shift
        val pk = if (odo != null && j.odoStart >= 0 && sameShift) (odo - j.odoStart).coerceAtLeast(0.0) else 0.0
        return j.copy(status = Status.PICKED, pickedAt = now, odoPick = odo ?: -1.0, odoPickShift = shift, pickupKm = round1(pk),
            odoStart = if (sameShift) j.odoStart else -1.0)
    }

    /**
     * İş bitti: km (alışa + yolculuk), litre ve yakıt TL hesaplanır. [consumption] L/100 km, [fuelPrice] TL/L.
     * Yolcu alındı'ya basılmadıysa bütün km yolculuk sayılmaz, alışa sayılır (iş başından sona tek parça).
     * v0.9.87 durak modu: sayaç başka vardiyadan kaldıysa ([shift] farklı) o bacağın km'si bilinmez (kmKnown = false).
     */
    fun finish(j: Job, pay: Pay, odo: Double?, consumption: Double, fuelPrice: Double, now: Long, shift: Long = 0L): Job {
        if (!j.open) return j
        var pickupKm = j.pickupKm; var tripKm = 0.0; var known = false
        if (odo != null) {
            if (j.odoPick >= 0) {
                if (j.odoPickShift == shift) { tripKm = (odo - j.odoPick).coerceAtLeast(0.0); known = j.odoStart >= 0 || tripKm > 0 }
            } else if (j.odoStart >= 0 && j.odoStartShift == shift) { pickupKm = (odo - j.odoStart).coerceAtLeast(0.0); known = true }
        }
        val km = pickupKm + tripKm
        val liters = km * consumption / 100.0
        return j.copy(status = Status.DONE, pay = pay, endedAt = now, pickupKm = round1(pickupKm), tripKm = round1(tripKm),
            liters = round2(liters), fuelTl = round2(liters * fuelPrice), kmKnown = known)
    }

    fun cancel(j: Job, now: Long): Job = if (!j.open) j else j.copy(status = Status.CANCELLED, endedAt = now)

    private fun round1(d: Double) = Math.round(d * 10) / 10.0
    private fun round2(d: Double) = Math.round(d * 100) / 100.0

    // ---------------------------------------------------------------- geçmiş ve özet

    /** Bu yolcuyla biten işler (en yenisi başta). */
    fun history(jobs: List<Job>, phone: String): List<Job> =
        jobs.filter { it.phone == phone && it.status == Status.DONE }.sortedByDescending { it.id }

    private val dayFmt get() = SimpleDateFormat("d MMM", tr)

    /** Kart satırı: "3. kez · son 12 Ara, Çekmeköy → Merdivenköy, 700 TL"; ilk kezse null. [exceptId]: şimdiki iş. */
    fun historyLine(jobs: List<Job>, phone: String, exceptId: Long): String? {
        val h = history(jobs, phone).filter { it.id != exceptId }
        if (h.isEmpty()) return null
        val last = h.first()
        return "${h.size + 1}. kez · son ${dayFmt.format(Date(last.id))}, ${last.routeLabel}" + (last.price?.let { ", $it TL" } ?: "")
    }

    data class Stats(val count: Int, val gross: Int, val km: Double, val liters: Double, val fuelTl: Double, val cash: Int, val iban: Int) {
        val net get() = gross - fuelTl
    }

    /**
     * [from, to) arasında kabul edilen ([Job.id]) biten işlerin toplamı. v0.9.87 durak modu: kazanç kaydı da işi
     * "accepted" = [Job.id] ile sayar; gece yarısını / hafta başını aşan iş iki ekranda aynı güne düşsün.
     */
    fun stats(jobs: List<Job>, from: Long, to: Long): Stats {
        val d = jobs.filter { it.status == Status.DONE && it.id in from until to }
        return Stats(d.size, d.sumOf { it.price ?: 0 }, round1(d.sumOf { it.km }), round2(d.sumOf { it.liters }),
            round2(d.sumOf { it.fuelTl }), d.filter { it.pay == Pay.CASH }.sumOf { it.price ?: 0 },
            d.filter { it.pay == Pay.IBAN }.sumOf { it.price ?: 0 })
    }

    /** Durak yolcuları: numara başına iş sayısı, son iş ve toplam (portföyde "Durak yolcuları"). */
    data class Passenger(val phone: String, val name: String, val trips: Int, val total: Int, val last: Job)

    fun passengers(jobs: List<Job>, names: List<Name>): List<Passenger> =
        jobs.filter { it.status == Status.DONE }.groupBy { it.phone }.map { (phone, js) ->
            val last = js.maxByOrNull { it.id }!!
            Passenger(phone, names.firstOrNull { it.phone == phone }?.name ?: "", js.size, js.sumOf { it.price ?: 0 }, last)
        }.sortedByDescending { it.last.id }

    // ---------------------------------------------------------------- yolcu adları

    /** [hitap]: "Ahmet Bey" (mesajlarda), [contact]: rehberdeki adı (WhatsApp başlığı). */
    data class Name(val phone: String, val name: String, val contact: String)

    fun encodeNames(list: List<Name>): String =
        list.joinToString("\n") { listOf(it.phone, safe(it.name), safe(it.contact)).joinToString("\t") }

    fun decodeNames(s: String): List<Name> = s.split('\n').mapNotNull { line ->
        val f = line.split('\t')
        if (f.isEmpty() || f[0].isBlank()) null else Name(f[0], f.getOrElse(1) { "" }, f.getOrElse(2) { "" })
    }

    fun putName(list: List<Name>, n: Name): List<Name> = list.filter { it.phone != n.phone } + n

    /** WhatsApp başlığından yolcunun numarası: başlık numaraysa o, değilse rehberdeki adıyla kayıtlı durak yolcusu. */
    fun passengerPhone(names: List<Name>, title: String): String? {
        Portfolio.phoneInTitle(title)?.let { return it }
        val c = low(Portfolio.cleanTitle(title))
        if (c.isEmpty()) return null
        return names.firstOrNull { (it.contact.isNotBlank() && low(it.contact) == c) || (it.name.isNotBlank() && low(it.name) == c) }?.phone
    }

    // ---------------------------------------------------------------- mesajlar

    private const val VOWELS = "aeıioöuüAEIİOÖUÜ"
    private const val BACK = "aıouAIOU"
    private const val HARD = "fstkçşhpFSTKÇŞHP"

    /** Ayrılma eki: "Turkuaz Taksi" → "Turkuaz Taksi'den", "Yıldız Durak" → "Yıldız Durak'tan", "Durak 34" → "Durak 34'ten". */
    fun ablative(name: String): String {
        val n = name.trim()
        if (n.isEmpty()) return ""
        val last = n.last()
        if (last.isDigit()) {
            val suffix = when (last) { '0', '6', '9' -> "dan"; '3', '4', '5' -> "ten"; else -> "den" }
            return "$n'$suffix"
        }
        val lastVowel = n.lastOrNull { it in VOWELS } ?: 'e'
        val a = if (lastVowel in BACK) 'a' else 'e'
        val d = if (last in HARD) 't' else 'd'
        return "$n'$d${a}n"
    }

    /** Yolcuya ilk mesaj ([template] yer tutucuları doldurulur, fazla boşluk toplanır). */
    fun firstMessage(template: String, hitap: String, stand: String, driver: String): String =
        template.replace("{hitap}", if (hitap.isBlank()) "" else " ${hitap.trim()}")
            .replace("{durakdan}", ablative(stand)).replace("{durak}", stand.trim()).replace("{ad}", driver.trim())
            .replace(Regex("""\s+,"""), ",").replace(Regex(""" {2,}"""), " ").replace(Regex(""",\s*,"""), ",").trim()

    // ---------------------------------------------------------------- v0.9.88: kâtibe "boşum"

    private val PLACE_SUFFIX = Regex("""\s*\b(?:mahallesi|mah\.?|mh\.?)\s*$""")

    /** Yer adı parçası: boşluk toplanır, "Mahallesi / Mah. / Mh." eki atılır, BÜYÜK HARFLE yazılmışsa düzeltilir. */
    private fun placePart(raw: String?): String? {
        var s = raw?.replace(Regex("""\s+"""), " ")?.trim().orEmpty()
        if (s.isEmpty()) return null
        val l = low(s)
        PLACE_SUFFIX.find(l)?.let { m -> if (l.length == s.length) s = s.substring(0, m.range.first).trim() }
        if (s.isEmpty()) return null
        if (s.any { it.isLetter() } && s == s.uppercase(tr)) s = titleCase(s)
        return s
    }

    /**
     * v0.9.88: Geocoder adresinden kâtibe yazılacak kısa yer adı: "Ümraniye Çakmak" (ilçe + mahalle). İlçe
     * [subAdminArea], yoksa [locality]; mahalle yoksa ilçenin yanına cadde. İlçe hiç yoksa mahalle + cadde.
     * Aynı ad iki kez yazılmaz (Türkçe küçük harfle karşılaştırılır). Hiçbiri yoksa null.
     */
    fun placeLabel(subLocality: String?, subAdminArea: String?, locality: String?, thoroughfare: String?): String? {
        val ilce = placePart(subAdminArea) ?: placePart(locality)
        val mah = placePart(subLocality)
        val cad = placePart(thoroughfare)
        val parts = if (ilce != null) listOf(ilce, mah ?: cad) else listOf(mah, cad)
        val out = ArrayList<String>()
        parts.filterNotNull().forEach { p -> if (out.none { low(it) == low(p) }) out += p }
        return out.joinToString(" ").ifBlank { null }
    }

    /**
     * v0.9.88: boş bildiriminin yazısı. {yer} [place] ile doldurulur, fazla boşluk toplanır. Yer boşsa ve kalıpta {yer}
     * varsa yalnız [FREE_NO_PLACE] ("Boşum") döner (" civarı boşum" gibi yarım cümle gitmesin).
     */
    fun freeMessage(template: String, place: String): String {
        val t = template.ifBlank { DEFAULT_FREE }
        if (place.isBlank() && t.contains("{yer}")) return FREE_NO_PLACE
        return t.replace("{yer}", place.trim()).replace(Regex("""\s+"""), " ").replace(Regex("""\s+([,.!?])"""), "$1").trim()
            .ifBlank { FREE_NO_PLACE }
    }

    private fun squash(s: String?): String = (s ?: "").replace(Regex("""\s+"""), " ").trim()

    /**
     * 18.12 kaydı: WhatsApp ekranından "boşum" yazılırken Gönder, yalnız açık sohbet bu kâtibinse ([chatTitle] —
     * "<paket>:id/conversation_contact_name" — tüm kâtip listesinde [d]'ye eşleniyorsa) ve yazı alanında tam olarak
     * gidecek yazı duruyorsa basılır. Önceki kâtibin zaman aşımına uğramış sohbeti ya da yolcunun taslağı açıkken
     * Gönder'e basılmasın.
     */
    fun freeChatOk(list: List<Dispatcher>, d: Dispatcher, chatTitle: String?, entry: String?, text: String): Boolean {
        if (chatTitle.isNullOrBlank() || text.isBlank()) return false
        val m = matchDispatcher(list, chatTitle) ?: return false
        if (m.dispatcher.phone != d.phone) return false
        return squash(entry) == squash(text)
    }

    /**
     * 18.12 kaydı: kâtibin bildirimlerinin geldiği WhatsApp paketi (kâtip numarası → paket) "telefon\tpaket" satırları
     * olarak saklanır. "Boşum" WhatsApp ekranından bu paketle yazılır (İşletme hesabındaki kâtibe kişisel hesaptan
     * gitmesin).
     */
    fun putDispatcherPkg(encoded: String, phone: String, pkg: String): String {
        if (phone.isBlank() || pkg.isBlank()) return encoded
        val keep = encoded.split('\n').filter { it.isNotBlank() && it.substringBefore('\t') != phone }
        return (keep + "$phone\t$pkg").joinToString("\n")
    }

    fun dispatcherPkg(encoded: String, phone: String): String? = encoded.split('\n')
        .firstOrNull { it.substringBefore('\t') == phone }?.substringAfter('\t', "")?.trim()?.ifBlank { null }

    /**
     * 18.12 kaydı: kâtibe hangi WhatsApp'la yazılacak? Bildirimlerinin geldiği paket ([known]) kuruluysa o; bilinmiyorsa
     * kurulu olanlardan com.whatsapp önce. Hiçbiri kurulu değilse null.
     */
    fun waPackage(known: String?, installed: List<String>): String? {
        if (known != null && known in installed) return known
        return installed.sortedBy { if (it == "com.whatsapp") 0 else 1 }.firstOrNull()
    }

    /**
     * 18.12 kaydı: boş bildirimi sürerken bırakılmalı mı? Vardiya kapandıysa ("Günü bitir") da bırakılır: gün bittikten
     * sonra kâtibe "boşum" gitmesin, "Konum alınamadı" denmesin.
     */
    fun freeAbort(sameGen: Boolean, cleaning: Boolean, sleeping: Boolean, durakMode: Boolean, safeMode: Boolean,
                  shiftActive: Boolean): Boolean =
        !sameGen || cleaning || sleeping || !durakMode || safeMode || !shiftActive

    /** 18.12 kaydı: "Boşum bildir"e basıldı ama servis başlatmadı: sürücüye gösterilecek kısa neden. */
    fun freeBlockToast(reason: String): String = when (reason) {
        "durak modu kapalı" -> "Durak modu kapalı, kâtibe yazılmadı"
        "güvenli mod" -> "Güvenli modda kâtibe yazılmaz"
        "uykuda" -> "Asistan uykuda (temizlik sonrası), kâtibe yazılmadı"
        "kâtip kayıtlı değil" -> "Önce kâtibi ekle"
        "gönderim zaten sürüyor" -> "Kâtibe yazılıyor, bekle"
        "vardiya kapalı" -> "Önce günü başlat"
        else -> "Kâtibe yazılmadı: $reason"
    }

    /**
     * 18.12 kaydı: Durak ekranındaki "Son boş bildirimi" satırı. Bugünkü ([at] ≥ [dayStart]) yalnız saatle; daha eskisi
     * tarihle ("17 Ara 14:05") yazılır ki dünkü ✓ bugün kâtibe yazılmış sanılmasın. [at] 0 ise null.
     */
    fun freeStatusLine(at: Long, ok: Boolean, dayStart: Long): String? {
        if (at <= 0L) return null
        val f = java.text.SimpleDateFormat(if (at >= dayStart) "HH:mm" else "d MMM HH:mm", tr)
        return "Son boş bildirimi: " + f.format(java.util.Date(at)) + if (ok) " ✓" else " ✗ yazılamadı"
    }

    /** "tr33 0006 1005…" → "TR33 0006 1005 1978 6457 8413 26". */
    fun formatIban(raw: String): String {
        val c = raw.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)
        return c.chunked(4).joinToString(" ")
    }

    /** IBAN geçerli mi (TR + 24 rakam, mod-97 sağlaması)? */
    fun ibanOk(raw: String): Boolean {
        val c = raw.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)
        if (!Regex("""TR\d{24}""").matches(c)) return false
        val moved = c.drop(4) + c.take(4)
        val digits = moved.map { if (it.isLetter()) (it - 'A' + 10).toString() else it.toString() }.joinToString("")
        var r = 0
        for (ch in digits) r = (r * 10 + (ch - '0')) % 97
        return r == 1
    }

    /** Yolcuya giden ödeme mesajı. */
    fun ibanMessage(iban: String, owner: String, price: Int?): String = listOfNotNull(
        "IBAN: ${formatIban(iban)}",
        owner.takeIf { it.isNotBlank() }?.let { "Ad Soyad: ${it.trim()}" },
        price?.let { "Tutar: $it TL" },
    ).joinToString("\n")

    // ---------------------------------------------------------------- kâtibin iş dışı mesajları (telefonda tutulur)

    data class Note(val at: Long, val text: String)

    fun encodeNotes(list: List<Note>): String {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("t", it.at).put("x", it.text)) }
        return a.toString()
    }

    fun decodeNotes(s: String): List<Note> = try {
        val a = JSONArray(s.ifBlank { "[]" })
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Note(it.optLong("t"), it.optString("x")) } }
    } catch (_: Exception) { emptyList() }

    /** En yenisi başta; 24 saatten eskiler ve fazlası düşer; aynı yazı arka arkaya iki kez yazılmaz. */
    fun addNote(list: List<Note>, text: String, now: Long): List<Note> {
        val t = text.trim().take(300)
        if (t.isEmpty()) return list
        if (list.firstOrNull()?.let { it.text == t && now - it.at < 10 * 60_000 } == true) return list
        return (listOf(Note(now, t)) + list.filter { now - it.at < NOTES_KEEP_MS }).take(NOTES_MAX)
    }

    /**
     * v0.9.87 durak modu: işe sonradan bağlanacak gelen para. [incomes]: (gelen paranın anı, tutar); [used]: bir işe
     * zaten bağlanmış gelen paraların anı. [from]–[to] arasında gelmiş, tutarı esnek aralığa uyan ([LateTransfer.flexFits]);
     * birden çoksa tutarı ücrete en yakını, eşitse en yenisi.
     */
    fun pickTransfer(incomes: List<Pair<Long, Double>>, used: Set<Long>, owed: Double, from: Long, to: Long): Pair<Long, Double>? =
        incomes.filter { (t, a) -> t in from..to && t !in used && LateTransfer.flexFits(owed, a) }
            .minWithOrNull(compareBy<Pair<Long, Double>>({ kotlin.math.abs(it.second - owed) }, { -it.first }))

    // ---------------------------------------------------------------- kazanç kaydı

    /**
     * Biten durak işinin kazanç satırı ([Store.JOBS] biçimi): kazanç tablosu, raporlar, ana sayfa ve Enpara eşleşmesi
     * Martı işleri gibi okur. "accepted" = [Job.id]. Yakıt burada gider yazılmaz (vardiyanın km'sinden zaten düşülür).
     */
    fun incomeRecord(j: Job, fuelTlPerKm: Double): JSONObject = JSONObject()
        .put("accepted", j.id).put("ended", j.endedAt).put("status", "tamam").put("source", "durak").put("level", "Durak")
        .put("fare", (j.price ?: 0).toDouble()).put("passenger", (j.price ?: 0).toDouble()).put("finalFare", (j.price ?: 0).toDouble())
        .put("bonus", 0.0).put("gpsPickupKm", j.pickupKm).put("gpsTripKm", j.tripKm).put("offerKm", j.km)
        .put("net", (j.price ?: 0) - j.km * fuelTlPerKm)
        .put("payMethod", when (j.pay) { Pay.CASH -> "Nakit"; Pay.IBAN -> "IBAN"; Pay.NONE -> "" })
        .apply { if (j.pickedAt > 0) put("pickedUp", j.pickedAt) }
}

/**
 * Durak işlerinin telefonda saklanması ve kazanca işlenmesi. İşler [FILE]'da (her iş bir satır); biten iş ayrıca
 * [Store.JOBS]'a kazanç satırı olarak yazılır. Ana sayfa ve servis aynı işlevleri çağırır.
 */
object DurakStore {
    const val FILE = "durak.jsonl"

    fun jobs(ctx: Context): List<Durak.Job> = Store.readAll(ctx, FILE).mapNotNull { Durak.fromJson(it) }
    fun open(ctx: Context): List<Durak.Job> = jobs(ctx).filter { it.open }.sortedBy { it.id }
    fun get(ctx: Context, id: Long): Durak.Job? = jobs(ctx).firstOrNull { it.id == id }

    fun add(ctx: Context, j: Durak.Job) = Store.append(ctx, FILE, Durak.toJson(j))

    /** Kaydı değiştirir; değişen işi döndürür (yoksa null). */
    fun update(ctx: Context, id: Long, change: (Durak.Job) -> Durak.Job): Durak.Job? {
        var out: Durak.Job? = null
        Store.update(ctx, FILE) { list ->
            val i = list.indexOfFirst { it.optLong("id") == id }
            if (i < 0) return@update false
            val j = Durak.fromJson(list[i]) ?: return@update false
            val n = change(j)
            out = n
            if (n == j) return@update false
            (list as MutableList<org.json.JSONObject>)[i] = Durak.toJson(n)
            true
        }
        return out
    }

    fun dispatchers(p: Prefs) = Durak.decodeDispatchers(p.durakDispatchers)
    fun names(p: Prefs) = Durak.decodeNames(p.durakNames)
    fun notes(p: Prefs) = Durak.decodeNotes(p.durakNotes)

    fun putName(p: Prefs, n: Durak.Name) { p.durakNames = Durak.encodeNames(Durak.putName(names(p), n)) }

    fun nameOf(p: Prefs, phone: String): String = names(p).firstOrNull { it.phone == phone }?.name ?: ""

    /** Yolcu alındı. */
    fun pickedUp(ctx: Context, id: Long): Durak.Job? =
        update(ctx, id) { Durak.pickedUp(it, Tracker.odometerKm, System.currentTimeMillis(), Tracker.shiftStart) }?.also {
            Recorder.log(ctx, "DURAK", "Yolcu alındı · alışa ${it.pickupKm} km")
        }

    /**
     * İşi bitirir: km / litre / yakıt TL hesaplanır, kazanç satırı yazılır; nakitse nakit işareti konur (IBAN'sa Enpara
     * bildirimi tutarla eşleşir). Aynı iş iki kez kazanca yazılmaz.
     */
    fun finish(ctx: Context, id: Long, pay: Durak.Pay): Durak.Job? {
        val p = Prefs(ctx)
        val before = get(ctx, id) ?: return null
        if (!before.open) return before
        val done = update(ctx, id) {
            Durak.finish(it, pay, Tracker.odometerKm, p.consumption.toDouble(), p.fuelPrice.toDouble(), System.currentTimeMillis(),
                Tracker.shiftStart)
        } ?: return null
        if (done.status == Durak.Status.DONE && Store.readAll(ctx, Store.JOBS).none { it.optLong("accepted") == done.id }) {
            Store.append(ctx, Store.JOBS, Durak.incomeRecord(done, p.fuelTlPerKm.toDouble()))
            if (pay == Durak.Pay.CASH) Payments.setCash(ctx, done.id, true, (done.price ?: 0).toDouble())
            // v0.9.87 durak modu: para "IBAN'a attı"dan önce geldiyse eşleşmemişti; şimdi bu işe bağlanır
            else if (pay == Durak.Pay.IBAN) matchTransfer(ctx, done)
        }
        // v0.9.87 durak modu: iş kapanınca telefon bildirimi de kalkar (süreç yeniden başlamış / mod değişmiş olsa da)
        DurakNotify.cancel(ctx, id)
        Recorder.log(ctx, "DURAK", "İş bitti · ₺${done.price ?: "?"} · ${if (pay == Durak.Pay.CASH) "nakit" else "IBAN"} · " +
            "${done.km} km${if (done.kmKnown) "" else " (km ölçülemedi)"}")
        return done
    }

    fun cancel(ctx: Context, id: Long): Durak.Job? =
        update(ctx, id) { Durak.cancel(it, System.currentTimeMillis()) }?.also {
            Recorder.log(ctx, "DURAK", "İş iptal edildi")
            DurakNotify.cancel(ctx, id)   // v0.9.87 durak modu: kapanan işin bildirimi kalkar
        }

    /** v0.9.87 durak modu: IBAN'la biten işe, iş başladıktan sonra gelmiş ve henüz eşleşmemiş para bağlanır. */
    private fun matchTransfer(ctx: Context, j: Durak.Job) {
        val owed = (j.price ?: 0).toDouble()
        try { Expenses.matchLateTransfer(ctx, j.id, owed, j.id, System.currentTimeMillis()) } catch (_: Exception) {}
    }

    /** Bitmiş işin ödeme şeklini düzeltir (nakit ↔ IBAN). */
    fun setPay(ctx: Context, id: Long, pay: Durak.Pay): Durak.Job? {
        val j = update(ctx, id) { if (it.status == Durak.Status.DONE) it.copy(pay = pay) else it } ?: return null
        if (j.status == Durak.Status.DONE) {
            Payments.setCash(ctx, j.id, pay == Durak.Pay.CASH, (j.price ?: 0).toDouble())
            Store.update(ctx, Store.JOBS) { list ->
                val i = list.indexOfFirst { it.optLong("accepted") == j.id }
                if (i < 0) false else { list[i].put("payMethod", if (pay == Durak.Pay.CASH) "Nakit" else "IBAN"); true }
            }
            if (pay == Durak.Pay.IBAN) matchTransfer(ctx, j)
        }
        return j
    }
}
