package com.hakan.tagasistan

/**
 * Yolcuya kendiliğinden giden cevaplar: yapay zekâya verilen gerçekler, cevabın gönderilmeden önceki denetimi ve
 * denetimden geçmeyen cevabın yerine yazılan güvenli cümle. Android'e bağlı değil; saat parametredir.
 *
 * 15.12 kaydı: 02:07:21'de "9 dakikaya yanı ۱nıdayım." gitti; dokuz saniye önce asistanın kendisi "150 metre kaldı"
 * yazmıştı (9 dk, kabul anında Martı panelinden okunan bayat süreydi; yazıda Latin olmayan bir rakam vardı).
 * 02:00:23'te yolcu "sariyer" yazınca "Anladım, Sarıyer'e gidiyoruz." gitti; işin varışı başka ilçeydi.
 * Kural: gerçeklerde olmayan süre, mesafe, yer, varış durumu yolcuya gitmez. Şüphede model cevabı hiç gönderilmez.
 */
object Reply {
    enum class Leg {
        /** Sürücü yolcuyu almaya gidiyor. */
        TO_PICKUP,
        /** Sürücü alış noktasında (Adresteyim gönderildi), yolcuyu bekliyor. */
        AT_PICKUP,
        /** Yolcu araçta, varışa gidiliyor. */
        ON_BOARD,
    }

    /** Yolcuya yazılabilecek gerçekler. null / boş = bilinmiyor. */
    data class Facts(
        val leg: Leg,
        /** Haritalar'dan az önce okunan kalan süre (dk). */
        val etaMin: Int? = null,
        /** Haritalar'dan az önce okunan kalan mesafe (km). */
        val km: Double? = null,
        val pickup: String = "",
        val drop: String = "",
    )

    /** Haritalar okuması en çok bu kadar eskiyse "şimdiki" süre sayılır. */
    const val ETA_MAX_AGE_MS = 90_000L
    const val MAX_LEN = 160

    private val TR = java.util.Locale("tr", "TR")
    private fun low(s: String) = s.lowercase(TR)
    /** Yer adı karşılaştırması için: Martı ilçeyi büyük harfle ve yanlış "I" ile yazar (ATAŞEHIR), i / ı ayrımı yapılmaz. */
    private fun letters(s: String) = s.uppercase(TR).replace('İ', 'I').filter { it.isLetterOrDigit() }

    /**
     * Canlı durumdan gerçekler. Süre ve mesafe yalnız bu bacağın navigasyonundan ([legNavAt]'ten sonra) ve en çok
     * [ETA_MAX_AGE_MS] önce okunduysa verilir; Martı panelindeki bayat süre hiç kullanılmaz. [manualRoute]: sürücü
     * rotayı kendi yönetiyor, Haritalar'daki süre başka bir hedefe ait olabilir → bilinmiyor.
     */
    fun facts(
        leg: Leg, mapsEtaMin: Int?, mapsKm: Double?, mapsAt: Long, legNavAt: Long, now: Long,
        manualRoute: Boolean, pickup: String, drop: String,
    ): Facts {
        val fresh = !manualRoute && leg != Leg.AT_PICKUP && legNavAt > 0L && mapsAt > legNavAt &&
            now - mapsAt in 0..ETA_MAX_AGE_MS
        val eta = if (fresh) mapsEtaMin?.let { (it - ((now - mapsAt) / 60_000).toInt()).coerceAtLeast(1) } else null
        return Facts(leg, eta, if (fresh) mapsKm else null, pickup.trim(), drop.trim())
    }

    private fun fmtKm(km: Double): String =
        if (km < 1.0) "${Math.round(km * 100) * 10} m" else String.format(TR, "%.1f km", km)

    /** Modele giden durum yazısı. Bilinmeyen her şey açıkça "bilinmiyor" yazılır. */
    fun prompt(f: Facts, message: String): String {
        val stage = when (f.leg) {
            Leg.TO_PICKUP -> "Sürücü yolcuyu almaya gidiyor, henüz varmadı."
            Leg.AT_PICKUP -> "Sürücü alış noktasına vardı, yolcuyu bekliyor."
            Leg.ON_BOARD -> "Yolcu araçta, varış adresine gidiliyor."
        }
        val eta = if (f.leg == Leg.AT_PICKUP) "yok (sürücü vardı)" else f.etaMin?.let { "yaklaşık $it dk" } ?: "bilinmiyor"
        val km = if (f.leg == Leg.AT_PICKUP) "yok (sürücü vardı)" else f.km?.let { fmtKm(it) } ?: "bilinmiyor"
        return "Bilgiler:\n" +
            "Durum: $stage\n" +
            "Kalan süre: $eta\n" +
            "Kalan mesafe: $km\n" +
            "Alış adresi: ${MartiScreen.shortAddress(f.pickup).ifBlank { "bilinmiyor" }}\n" +
            "Uygulamada kayıtlı varış adresi: ${MartiScreen.shortAddress(f.drop).ifBlank { "bilinmiyor" }}\n" +
            "Yolcunun mesajı: \"${message.replace("\"", "'").take(300)}\""
    }

    // ------------------------------------------------------------------ denetim

    private val allowedRe = Regex("""^[a-zA-ZçğıöşüÇĞİÖŞÜâîûÂÎÛ0-9 .,!?:;'’‘"“”()\-–…/%+]*$""")
    private val tokenRe = Regex("""\d+(?:[.,]\d+)?|\p{L}+""")
    private val clockRe = Regex("""(?<!\d)\d{1,2}[:.]\d{2}(?!\d)""")

    private val ONES = mapOf("bir" to 1, "iki" to 2, "üç" to 3, "dört" to 4, "beş" to 5, "altı" to 6, "yedi" to 7,
        "sekiz" to 8, "dokuz" to 9)
    private val TENS = mapOf("on" to 10, "yirmi" to 20, "otuz" to 30, "kırk" to 40, "elli" to 50)
    private val VAGUE = setOf("birkaç", "yarım", "çeyrek", "buçuk")

    private val ARRIVED_WORDS = setOf("geldim", "geldik", "vardım", "vardık", "ulaştım", "ulaştık", "buradayım", "buradayız",
        "kapıdayım", "kapıdayız", "adresteyim", "adresteyiz", "önündeyim", "önündeyiz", "aşağıdayım", "aşağıdayız",
        "konumdayım", "konumdayız", "noktadayım", "noktasındayım", "bekliyorum", "bekliyoruz", "beklemekteyim")
    private val ONWAY_WORDS = setOf("yoldayım", "yoldayız", "geliyorum", "geliyoruz", "yaklaşıyorum", "yaklaşıyoruz",
        "yaklaştım", "yaklaştık", "varıyorum", "oradayım", "oradayız", "geleceğim", "geleceğiz", "varacağım", "gelirim",
        "birazdan")

    private val GO_VERBS = "gidiyoruz|gideceğiz|gidiyorum|gideceğim|gideriz|gidelim|götürüyorum|götüreceğim|götürürüm|" +
        "bırakıyorum|bırakacağım|bırakırım|geçiyoruz|geçeceğiz|geçeriz|uğrarız|uğrayacağız|uğruyoruz"
    /** "Sarıyer'e gidiyoruz", "Levent'e doğru geçeriz": kesme işaretiyle yönelme eki almış özel ad + gitme fiili. */
    private val destRe = Regex("""(\p{L}[\p{L}\d]*(?: \p{Lu}[\p{L}\d]*)*)['’‘](?:y?[ea]|n[ea])\s+(?:doğru\s+)?(?:$GO_VERBS)""",
        RegexOption.IGNORE_CASE)

    private sealed class Num { class Value(val v: Double) : Num(); object Vague : Num() }

    /** [i]. sözcükten (birim) önce yazan sayı: rakam ("9"), yazıyla ("dokuz", "on beş") ya da belirsiz ("birkaç"). */
    private fun numberBefore(tok: List<String>, i: Int): Num? {
        val p = tok.getOrNull(i - 1) ?: return null
        p.replace(',', '.').toDoubleOrNull()?.let { return Num.Value(it) }
        if (p in VAGUE) return Num.Vague
        val ones = ONES[p]
        val tens = TENS[p]
        if (ones != null) return Num.Value((ones + (tok.getOrNull(i - 2)?.let { TENS[it] } ?: 0)).toDouble())
        if (tens != null) return Num.Value(tens.toDouble())
        return null
    }

    /**
     * Model cevabı yolcuya gönderilebilir mi? Gönderilebilirse null, değilse ret nedeni (kayda yazılır).
     * [carInfo]: Ayarlar'daki araç bilgisi; cevapta aynen geçiyorsa içindeki rakamlar (plaka) süre / mesafe sayılmaz.
     */
    fun check(reply: String, f: Facts, carInfo: String = "", message: String = ""): String? {
        val text = reply.replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return "boş cevap"
        if (text.length > MAX_LEN) return "$MAX_LEN karakterden uzun"
        if (!allowedRe.matches(text)) return "Türkçe / Latin olmayan karakter ya da emoji var"
        // 17.12 kaydı (17:42:54): bkz. [approves]. İzin konusuna / rica sorusuna onay sözcüğüyle başlayan cevap gitmez.
        // 17.12 kaydı (inceleme): eskiden her soruya ("Siyah Egea mısınız?") "Evet, …" de tutuluyor, sürücüye "Yolcu izin
        // soruyor" okunuyordu. Karar sürücüde yalnız izin konusu ya da rica kalıbında ("-ebilir miyim", "olur mu",
        // "açar mısınız"); başka soruya "Evet" denetimden geçebilir, öteki onay sözcükleri sıradan ret (güvenli cümle).
        if (message.isNotBlank() && approves(text)) {
            if (permissionTopic(message) || requestAsk(message)) return APPROVE_WHY
            if (isQuestion(message) && tokens(text).firstOrNull() != "evet") return APPROVE_PLAIN_WHY
        }

        val body = low(if (carInfo.isNotBlank()) text.replace(carInfo.trim(), " ", ignoreCase = true) else text)
        if (clockRe.containsMatchIn(body)) return "bilgilerde olmayan bir saat yazıyor"
        val tok = tokenRe.findAll(body).map { it.value }.toList()
        for ((i, w) in tok.withIndex()) {
            val minutes = w == "dk" || w.startsWith("dakika")
            val hours = w == "sa" || w.startsWith("saat")
            val seconds = w == "sn" || w.startsWith("saniye")
            val metres = w == "m" || w == "mt" || w.startsWith("metre")
            val kms = w == "km" || w.startsWith("kilometre")
            val money = w == "tl" || w.startsWith("lira")
            if (!(minutes || hours || seconds || metres || kms || money)) continue
            val n = numberBefore(tok, i) ?: continue
            if (money) return "ücret yazıyor"
            if (minutes || hours || seconds) {
                val eta = f.etaMin ?: return "bilgilerde süre yokken süre yazıyor"
                if (n !is Num.Value) return "belirsiz süre yazıyor"
                val said = when {
                    hours -> n.v * 60
                    seconds -> Math.ceil(n.v / 60.0)
                    else -> n.v
                }
                if (Math.abs(said - eta) > 1.0) return "süre uyuşmuyor (${said.toInt()} dk yazıyor, gerçek $eta dk)"
            } else {
                val km = f.km ?: return "bilgilerde mesafe yokken mesafe yazıyor"
                if (n !is Num.Value) return "belirsiz mesafe yazıyor"
                val said = if (metres) n.v / 1000.0 else n.v
                if (Math.abs(said - km) > maxOf(0.2, km * 0.2)) return "mesafe uyuşmuyor (${fmtKm(said)} yazıyor, gerçek ${fmtKm(km)})"
            }
        }

        val words = tok.toSet()
        if (f.leg != Leg.AT_PICKUP) words.firstOrNull { it in ARRIVED_WORDS }?.let {
            return if (f.leg == Leg.TO_PICKUP) "alış noktasına varmadan \"$it\" diyor" else "yolcu araçtayken \"$it\" diyor"
        }
        if (f.leg == Leg.AT_PICKUP) words.firstOrNull { it in ONWAY_WORDS }?.let { return "vardıktan sonra \"$it\" diyor" }

        // Yer: bilgilerde (alış / varış adresi) geçmeyen bir ilçe adı ya da kayıtlı varışta olmayan "…'e gidiyoruz"
        val known = letters(f.pickup + " " + f.drop)
        tokenRe.findAll(text).map { it.value }.firstOrNull { MartiScreen.isDistrict(it) && !known.contains(letters(it)) }
            ?.let { return "bilgilerde olmayan yer: $it" }
        val drop = letters(f.drop)
        destRe.findAll(text).forEach { m ->
            val place = m.groupValues[1]
            // "Tamam Sarıyer'e" gibi başa yapışan sözcükler: adın son sözcüğü varışta geçiyorsa yeter
            val last = letters(place.substringAfterLast(' '))
            if (last.length < 3 || !drop.contains(last)) return "kayıtlı varışta olmayan yer: $place"
        }
        return null
    }

    /** Kabul mesajı süreyi bu kadar süre "yeni" söylemiş sayılır. */
    const val KABUL_ETA_MS = 45_000L

    /**
     * Kabul mesajı (içinde varış süresi yazar) süreyi zaten veriyor mu: sırada / gönderiliyor ([kabulPending]), soru
     * geldikten ([askedAt]) sonra gitti ya da son [KABUL_ETA_MS] içinde gitti. 15.12 22:17 kaydı: "8 dk" + 6 sn sonra "7 dakika".
     */
    fun etaAlreadySent(kabulPending: Boolean, kabulSentAt: Long, askedAt: Long, now: Long): Boolean =
        kabulPending || (kabulSentAt > 0L && (kabulSentAt >= askedAt || now - kabulSentAt < KABUL_ETA_MS))

    /** Cevapta bir süre yazıyor mu ("7 dakikaya", "yedi dk", "1 saat")? */
    fun mentionsDuration(reply: String): Boolean {
        val tok = tokenRe.findAll(low(reply)).map { it.value }.toList()
        return tok.withIndex().any { (i, w) ->
            (w == "dk" || w.startsWith("dakika") || w.startsWith("dakka") || w == "sa" || w.startsWith("saat")) &&
                numberBefore(tok, i) != null
        }
    }

    /** Denetimden geçmeyen cevabın yerine: gerçeklerden kurulan cümle. Hiçbir şey bilinmiyorsa null (mesaj gitmez). */
    fun safe(f: Facts): String? = when (f.leg) {
        Leg.TO_PICKUP -> f.etaMin?.let { "Yoldayım, yaklaşık $it dk içinde oradayım." }
        Leg.AT_PICKUP -> "Alış noktasındayım, sizi bekliyorum."
        Leg.ON_BOARD -> null
    }

    /**
     * Model cevabıyla ne yapılacak: [text] gönderilir (null = hiçbir şey gitmez); [rejected] = ret nedeni.
     * [held]: karar sürücünün (izin sorusu ya da soruya onay): yerine güvenli cümle de gitmez, sürücüye [HELD_SPEECH] okunur.
     */
    data class Decision(val text: String?, val rejected: String? = null, val held: Boolean = false) {
        /** Sürücüye özet yerine okunacak cümle (tutulmadıysa null): izin sorusu ile rica sorusuna onay ayrı söylenir. */
        val speech: String? get() = when {
            !held -> null
            rejected == APPROVE_WHY -> HELD_REQUEST_SPEECH
            else -> HELD_SPEECH
        }
    }

    fun decide(reply: String, f: Facts, carInfo: String = "", message: String = ""): Decision {
        val text = reply.replace(Regex("\\s+"), " ").trim()
        // 17.12 kaydı (17:42:54): yolcu evcil hayvan için izin sordu, model "Tamam, anlaşıldı." yazdı. İzin sorusunda model
        // cevabı (ret de onay da) hiç gönderilmez; karar sürücünün.
        if (permissionAsk(message)) return Decision(null, if (text.isEmpty()) null else PERMISSION_WHY, held = true)
        // Model "cevap gerekmiyor" dedi (reply boş): eskisi gibi hiçbir şey gönderilmez
        if (text.isEmpty()) return Decision(null)
        val why = check(text, f, carInfo, message) ?: return Decision(text)
        // Soruya onay: yerine "sizi bekliyorum" gibi bir cümle de gitmez (o da onay sayılabilir)
        if (why == APPROVE_WHY) return Decision(null, why, held = true)
        return Decision(safe(f), why)
    }

    // ---------------------------------------------------------------- 17.12 kaydı (17:42:54)
    // Yolcu "köpeğimi getirebilir miyim" diye sordu; yapay zekâ sürücü adına "Tamam, anlaşıldı." yazdı (onay anlamına
    // gelir), sürücüye "Sürücü anlaşıldığını söyledi" okundu. Mesaj yalnız sıra görüşme yüzünden beklediği için gitmedi;
    // sürücü "olmaz" yazdı, yolcu iptal etti. İzin kararı (evcil hayvan, sigara, bagaj, ek durak, bekleme, fazla yolcu)
    // yalnız sürücünündür: model cevabı gönderilmez, sürücüye kararın onda olduğu söylenir.

    const val PERMISSION_WHY = "izin sorusu, karar sürücüde"
    const val APPROVE_WHY = "yolcunun sorusuna onay veriyor, karar sürücüde"
    const val HELD_SPEECH = "Yolcu izin soruyor, kararı sen ver. Otomatik cevap gönderilmedi."
    const val HELD_REQUEST_SPEECH = "Yolcu bir şey rica ediyor, otomatik onay gönderilmedi. Kararı sen ver."
    /** İzin / rica olmayan soruya "Tamam", "Olur" gibi onayla başlayan cevap: tutulmaz, sıradan ret (yerine güvenli cümle). */
    const val APPROVE_PLAIN_WHY = "soruya onay sözcüğüyle başlıyor"

    private val APPROVE_WORDS = setOf("tamam", "tamamdır", "olur", "anlaşıldı", "anladım", "tabii", "tabi", "elbette",
        "evet", "peki", "memnuniyetle", "getirebilirsiniz", "gelebilir", "olabilir", "uygun", "sorun", "problem", "sıkıntı")
    private val Q_PARTICLE = Regex("^(mı|mi|mu|mü)(yım|yim|yum|yüm|sın|sin|sun|sün|yız|yiz|yuz|yüz|sınız|siniz|sunuz|sünüz|dır|dir|dur|dür)?$")
    /** Bitişik yazılmış soru eki: "olurmu", "sorunolurmu", "getirebilirmiyim", "bekleyebilirmisiniz". */
    private val Q_GLUED = Regex("^\\p{L}{2,}(r|l|z|n|k)(mı|mi|mu|mü)(yım|yim|yum|yüm|sın|sin|sun|sün|yız|yiz|yuz|yüz|sınız|siniz|sunuz|sünüz)?$")
    private val TOPIC_PREFIX = listOf("köpe", "kedi", "hayvan", "evcil", "sigara", "bagaj", "valiz", "bavul", "uğra",
        "bekler", "bekleyebil", "bekleyin", "bekletebil", "kişiyiz")
    private val TOPIC_PHRASE = listOf("ek durak", "ara durak", "başka durak", "bir durak", "fazla yolcu", "fazla kişi")

    private fun tokens(s: String) = tokenRe.findAll(low(s)).map { it.value }.toList()

    /** Yolcunun mesajı soru mu ("?", "mı / mi / mu / mü", "olur mu", "olurmu")? */
    fun isQuestion(msg: String): Boolean =
        msg.contains('?') || tokens(msg).any { Q_PARTICLE.matches(it) || Q_GLUED.matches(it) || it == "demi" }

    /** Mesaj sürücünün izin vereceği bir konudan söz ediyor mu (evcil hayvan, sigara, bagaj, ek durak, bekleme, kişi)? */
    fun permissionTopic(msg: String): Boolean {
        val l = low(msg)
        return TOPIC_PHRASE.any { l.contains(it) } || tokens(msg).any { t -> TOPIC_PREFIX.any { t.startsWith(it) } }
    }

    /** "-ebilir miyim / misiniz", "olur mu", "sorun olur mu" (bitişik de): izin ya da rica kalıbı. */
    private val ABILIR_RE = Regex("""(?:[ae]bilir|olur)\s?(?:mı|mi|mu|mü)(?:yım|yim|yum|yüm|yız|yiz|yuz|yüz|sınız|siniz|sunuz|sünüz|sın|sin|sun|sün)?(?!\p{L})""")
    /** Sürücüye geniş zamanla rica: "açar mısınız", "gelir misin", "kapatırmısınız". */
    private val AORIST_ASK_RE = Regex("""\p{L}{2,}[aeıiuü]r\s?(?:mı|mi|mu|mü)(?:sınız|siniz|sunuz|sünüz|sın|sin|sun|sün)(?!\p{L})""")

    /** Yolcunun sorusu bir izin ya da rica mı (konu listesinde olmasa da)? Onaylayan cevap sürücünün kararıdır. */
    fun requestAsk(msg: String): Boolean {
        val l = low(msg)
        return ABILIR_RE.containsMatchIn(l) || AORIST_ASK_RE.containsMatchIn(l)
    }

    /** Yolcu sürücüden izin istiyor: izin konusu + soru. Model cevabı gönderilmez. */
    fun permissionAsk(msg: String): Boolean = msg.isNotBlank() && permissionTopic(msg) && isQuestion(msg)

    /** Cevap onay sözcüğüyle başlıyor mu ("Tamam, anlaşıldı.", "Olur.", "Tabii ki", "Sorun yok")? */
    fun approves(reply: String): Boolean = tokens(reply).firstOrNull()?.let { it in APPROVE_WORDS } == true

    /**
     * "Neredesiniz?" cevabı. Taze süre yoksa dakika yazılmaz; alış noktasına varıldıysa varıldığı yazılır.
     * [place]: konumun semt adı (yoksa null).
     */
    fun whereText(f: Facts, place: String?): String? = when (f.leg) {
        Leg.AT_PICKUP -> "Alış noktasındayım, sizi bekliyorum."
        Leg.ON_BOARD -> null
        Leg.TO_PICKUP -> {
            val p = place?.trim()?.takeIf { it.isNotEmpty() }
            val eta = f.etaMin
            when {
                p != null && eta != null -> "Şu an $p civarındayım, yaklaşık $eta dk içinde oradayım."
                p != null -> "Şu an $p civarındayım, yoldayım."
                eta != null -> "Yoldayım, yaklaşık $eta dk içinde oradayım."
                else -> "Yoldayım, geliyorum."
            }
        }
    }

    // ---------------------------------------------------------------- 16.12 kaydı (01:40:32)
    // Yolcu tek soruyu iki satıra böldü ("Araba ne", "Markası"); yapay zekâ iki kez cevap verdi, aynı araç bilgisi
    // 6 sn arayla iki kez gitti. Mesajlar arama sırasında yazılmıştı ama "soruldu" anı okunma anı alındı.

    /** Aynı okumada ya da bu kadar süre içinde gelen yolcu satırları tek yapay zekâ isteğinde birleşir. */
    const val MERGE_MS = 3000L
    /** Son satırdan sonra bu kadar beklenir (yeni satır gelmezse istek gider; en geç [MERGE_MS]). */
    const val MERGE_QUIET_MS = 1200L
    /** Aynı (ya da neredeyse aynı) cevap bu süre içinde ikinci kez gönderilmez. */
    const val REPEAT_MS = 90_000L
    /** Aramanın bitişinden bu kadar sonrasına kadar okunan mesajlar "arama sırasında yazılmış" sayılır. */
    const val AFTER_CALL_READ_MS = 15_000L

    /** Tamponda bekleyen yolcu satırı: yazı ve soruldu anı. */
    data class Line(val text: String, val askedAt: Long)

    /** Tampondaki satırlar tek soru olarak: yazılar alt alta, soruldu anı en erkeni. */
    fun merge(lines: List<Line>): Line? {
        val ls = lines.filter { it.text.isNotBlank() }
        if (ls.isEmpty()) return null
        return Line(ls.joinToString("\n") { it.text.trim() }, ls.minOf { it.askedAt })
    }

    /** Tampon ne zaman boşaltılır: son satırdan [MERGE_QUIET_MS] sonra, ama ilk satırdan en geç [MERGE_MS] sonra. */
    fun mergeFlushAt(firstAt: Long, lastAt: Long): Long = minOf(lastAt + MERGE_QUIET_MS, firstAt + MERGE_MS)

    private fun words(s: String): Set<String> =
        low(s).replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(' ').filter { it.isNotBlank() }.toSet()

    /** İki cevap aynı ya da neredeyse aynı mı (kelimelerin en az %80'i ortak ya da biri ötekini kapsıyor)? */
    fun nearSame(a: String, b: String): Boolean {
        val wa = words(a); val wb = words(b)
        if (wa.isEmpty() || wb.isEmpty()) return false
        if (wa == wb) return true
        val common = wa.intersect(wb).size
        val small = minOf(wa.size, wb.size)
        // Kısa cevapta (ör. "Tamam") tek kelimelik kapsama yetmez
        if (small >= 3 && common == small) return true
        return common.toDouble() / wa.union(wb).size >= 0.8
    }

    /** [text] son [REPEAT_MS] içinde gönderilen / sıraya konan cevaplardan biriyle aynı mı? */
    fun isRepeat(text: String, recent: List<Pair<String, Long>>, now: Long): Boolean =
        recent.any { (t, at) -> now - at in 0..REPEAT_MS && nearSame(text, t) }

    /**
     * Arama bittikten hemen sonra (toparlamada) okunan mesaj arama sırasında yazılmış olabilir: soruldu anı aramanın
     * başına çekilir; arada gerçekten konuşulduysa mevcut koruma ("arada görüşme oldu") bayat cevabı düşürür.
     */
    fun askedAtAfterCall(askedAt: Long, readAt: Long, callBeganAt: Long, callEndAt: Long): Long =
        if (callBeganAt in 1..callEndAt && readAt >= callEndAt && readAt - callEndAt <= AFTER_CALL_READ_MS)
            minOf(askedAt, callBeganAt) else askedAt
}
