package com.hakan.tagasistan

/**
 * 16.12 akşam kayıtları (19:35–20:56, v0.9.46 / v0.9.47): arama bildiriminde rehber adı, görüntülü görüşme sırasında
 * ekran görüntüsü, iş yokken reddedilen rehber araması, geç görülen yolcu mesajları, Haritalar'ı beklerken boşa geçen süre.
 * Android'e bağlı değil; kurallar birim testleriyle sınanır.
 */

/**
 * 16.12 kaydı (20:31:00): arama ekranının bildiriminde ([BİLDİRİM …incallui] başlık=…) rehberdeki kişinin adı soyadı
 * kayda açık yazıldı; [Recorder.mask] düz adı tanımıyordu. Arama / çevirici / WhatsApp-arama bildirimlerinde başlık ve
 * metinlerdeki her ad yalnız baş harfiyle kalır ("H. D."). Bilinen genel sözcükler ("Gelen arama", "Cevapsız") korunur.
 * Kural yeniden uygulanınca sonucu değiştirmez (dışa aktarmada [Recorder.remaskLine] eski satırları yeniden maskeler).
 */
object CallPrivacy {
    private val TR = java.util.Locale("tr", "TR")

    /** Arama ekranı / çevirici / telekom paketi mi. */
    fun isCallPackage(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p.contains("incallui") || p.contains("dialer") || p.contains("telecom") || p == "com.android.phone" ||
            // 17.12 kaydı: Samsung Kişiler de asistanın arama paketlerinden (isDialer); dokunuşlarında rehber adı geçer
            (p.contains("contacts") && p.contains("samsung"))
    }

    /**
     * 17.12 kaydı (21:04:51): iş yokken yapılan kişisel arama dokunuşları ([DOKUNUŞ …dialer]) kayda giriyordu. Arama
     * paketinin dokunuşu yalnız iş varken (yolculuk ya da yolcuyla görüşme) yazılır; öteki paketler eskisi gibi.
     */
    fun logTouch(callPkg: Boolean, phaseActive: Boolean, passengerCall: Boolean): Boolean =
        !callPkg || phaseActive || passengerCall

    private val waCallWords = listOf("arama", "call", "çağrı", "görüşme")

    /** Bu bildirimin başlık / metni maskelenmeli mi (arama paketi ya da WhatsApp'ın arama bildirimi). */
    fun isCallNotif(pkg: String, fields: List<String>): Boolean =
        isCallPackage(pkg) || (pkg in CallGuard.WHATSAPP_PACKAGES && fields.any { f -> waCallWords.any { f.contains(it, true) } })

    /** Ad olmayan, bildirimlerde geçen genel sözcükler (katlanmış: küçük harf, Türkçe harfsiz). */
    private val generic = setOf(
        "gelen", "giden", "arama", "aramasi", "aramalar", "aramayi", "sesli", "goruntulu", "video", "cevapsiz", "devam",
        "eden", "suren", "araniyor", "caliyor", "baglaniyor", "baglandi", "incoming", "outgoing", "call", "calls", "voice",
        "missed", "ongoing", "calling", "ringing", "whatsapp", "business", "cagri", "cagrisi", "gorusme", "gorusmesi",
        "sonlandirildi", "bitti", "ended", "mobil", "mobile", "ad", "gizlendi", "plaka", "e-posta", "sim", "wi-fi", "hd",
        "volte", "hoparlor", "sessiz", "beklemede", "yeni", "new", "cevapla", "reddet", "answer", "decline", "mesaj",
        "message", "bilinmeyen", "unknown", "numara", "number", "ozel", "private", "gizli", "turkiye", "dakika", "saniye",
        "kapali", "acik", "dugme", "ve", "ile", "dk", "sn", "isim", "tel",
        // arama ekranı düğmeleri (16.12 inceleme: [EKRAN …incallui] satırı da maskelenir; düğme adları okunur kalsın)
        "klavye", "tus", "takimi", "kapat", "ekle", "bekle", "beklet", "sessize", "al", "bluetooth", "kaydet", "kayit",
        "keypad", "speaker", "mute", "hold", "add", "end", "telefon", "phone", "kisiler", "contacts", "son",
        // 17.12 kaydı (14:18:35): çevirici tuş takımı ve arama sonucu yazıları (EKRAN satırının devamı da maskelenir)
        "abc", "def", "ghi", "jkl", "mno", "pqrs", "tuv", "wxyz", "telesekreter", "ayrintilar", "kaydedilmemis",
        "yildiz", "isareti", "basamagi", "sil",
    )

    private fun fold(s: String) = s.lowercase(TR).replace('ı', 'i').replace('ç', 'c').replace('ğ', 'g')
        .replace('ö', 'o').replace('ş', 's').replace('ü', 'u').replace('â', 'a').replace('î', 'i').replace('û', 'u')

    private val wordRe = Regex("""\p{L}[\p{L}'’\-]*\.?""")

    /** Alandaki her ad sözcüğü baş harfine iner ("Hasan Demir" → "H. D."); genel sözcükler, rakamlar, maskeler kalır. */
    fun maskField(s: String): String = s.replace(wordRe) { m ->
        val w = m.value.trimEnd('.')
        // 17.12 kaydı (14:18:35): tek harf zaten baş harftir (çevirici tuşları ",A,B,C" okunur kalsın)
        if (w.length == 1) return@replace m.value
        if (fold(w) in generic) m.value else w.take(1).uppercase(TR) + "."
    }

    private val headRe = Regex("""\[BİLDİRİM ([^\]\s]+)] başlık=""")
    private val sepRe = Regex(""" \| (?:metin|uzun|alt)=""")

    // 16.12 kaydı (inceleme): arama ekranının yazıları "[EKRAN …incallui] Ad Soyad | Gelen arama" satırında ve
    // agac/…_arama.txt dökümünde (text="Ad Soyad") açıktı; yalnız BİLDİRİM satırı maskeleniyordu.
    private val screenRe = Regex("""\[EKRAN ([^\]\s]+)] """)
    // 17.12 kaydı (21:04:51.199): "[DOKUNUŞ …dialer] text=<rehber adı>, *** *** ** 98" satırında ad açıktı; maskLine
    // yalnız EKRAN ve BİLDİRİM satırlarını tanıyordu. Arama paketinde text= ve desc= değerleri maskelenir, id= kalır.
    private val touchRe = Regex("""\[DOKUNUŞ ([^\]\s]+)] text=([\s\S]*?) desc=([\s\S]*?) id=""")
    private val nextStampRe = Regex("""\n\[\d{2}:\d{2}:\d{2}\.\d{3}] \[""")
    private val anyHeadRe = Regex("""^\[(?:EKRAN|DOKUNUŞ|BİLDİRİM) ([^\]\s]+)] ?(.*)""")

    /**
     * 17.12 kaydı (14:18:35.988): olaylar.txt'de çok satırlı EKRAN kaydının devam satırları damgasızdır; satır satır
     * yeniden maskelemede ([Recorder.remaskLine]) tanınmıyordu. Damgalı satır arama paketinin EKRAN / DOKUNUŞ /
     * BİLDİRİM satırıysa sonraki damgasız satırlar da [maskField]'den geçer.
     */
    class Continuation {
        private var call = false
        /** Damgalı satır görüldü ([body]: damgası çıkarılmış satır): sonraki devam satırları arama paketinin mi. */
        fun head(body: String) {
            val m = anyHeadRe.find(body)
            call = m != null && isCallNotif(m.groupValues[1], listOf(m.groupValues[2]))
        }
        /** Damgasız devam satırı: arama paketininse adlar baş harfe iner. */
        fun cont(line: String): String = if (call) maskField(line) else line
    }

    private val treeHeadRe = Regex("""^# ([^\s·]+) · """)
    // 17.12 kaydı (14:18:36 agac/…_arama.txt satır 41, 43): çok satırlı desc="Ad Soyad\n…" eşleşmiyordu, ad açık kaldı
    private val treeAttrRe = Regex("""( (?:text|desc)=")([^"]*)(")""")

    /** Arama paketinin ağaç dökümü ("# paket · sebep …" ile başlar) ise text= / desc= değerleri maskelenir. */
    fun maskTree(dump: String): String {
        val pkg = treeHeadRe.find(dump)?.groupValues?.get(1) ?: return dump
        if (!isCallPackage(pkg)) return dump
        return dump.replace(treeAttrRe) { it.groupValues[1] + maskField(it.groupValues[2]) + it.groupValues[3] }
    }

    /**
     * "[BİLDİRİM paket] başlık=… | metin=… | uzun=… | alt=…" satırında arama bildirimiyse alanları maskeler;
     * "[EKRAN paket] …" satırında paket arama ekranıysa ekran yazılarının hepsi maskelenir.
     */
    fun maskLine(line: String): String {
        touchRe.find(line)?.takeIf { isCallPackage(it.groupValues[1]) }?.let { tm ->
            val g = tm.groups
            fun v(x: String) = if (x == "null") x else maskField(x)   // boş açıklama "null" yazılır, ad değil
            return line.substring(0, g[2]!!.range.first) + v(tm.groupValues[2]) +
                line.substring(g[2]!!.range.last + 1, g[3]!!.range.first) + v(tm.groupValues[3]) +
                line.substring(g[3]!!.range.last + 1)
        }
        screenRe.find(line)?.takeIf { isCallPackage(it.groupValues[1]) }?.let { sm ->
            val from = sm.range.last + 1
            // 17.12 kaydı (14:18:35.988): ekran yazısı yeni satıra geçince ("…| Y.\nAyrıntılar | Ad Soyad") devamı açık
            // kalıyordu. Satırın tamamı, metinde başka kayıt satırı varsa onun saat damgasına kadar maskelenir.
            val to = nextStampRe.find(line, from)?.range?.first ?: line.length
            return line.substring(0, from) + maskField(line.substring(from, to)) + line.substring(to)
        }
        val m = headRe.find(line) ?: return line
        val pkg = m.groupValues[1]
        val head = line.substring(0, m.range.last + 1)
        val rest = line.substring(m.range.last + 1)
        val parts = ArrayList<String>()
        val seps = ArrayList<String>()
        var i = 0
        for (s in sepRe.findAll(rest)) { parts += rest.substring(i, s.range.first); seps += s.value; i = s.range.last + 1 }
        parts += rest.substring(i)
        if (!isCallNotif(pkg, parts)) return line
        return head + parts.indices.joinToString("") { k -> maskField(parts[k]) + (seps.getOrNull(k) ?: "") }
    }
}

/**
 * 16.12 kaydı (20:30:39): Martı ekranının görüntüsü, üstteki görüntülü görüşme penceresiyle (PiP, yüzler) alındı.
 * Görüşme sürerken (ses modu zil / arama / iletişim ya da bir görüşme sesi çalıyor) ya da ekranda küçük pencere /
 * başka bir uygulama penceresi varken ekran görüntüsü alınmaz. Ağaç dökümü yalnız istenen paketin düğümlerini yazdığı
 * için sürer.
 */
object ShotPrivacy {
    /** Görüntü alınmamalıysa nedeni, alınabilirse null. */
    fun block(mode: Int, usages: List<Int>, pipOrOtherWindow: Boolean, cameraInUse: Boolean = false): String? = when {
        // 17.12 kaydı (22:50:52): görüntülü görüşme penceresi pencere listesinde yakalanamadı; kamera açıkken alınmaz
        cameraInUse -> "kamera kullanımda"
        // 16.12 kaydı (inceleme): ses modu İLETİŞİM'de takılı kalabiliyor (Android Auto / sesli asistan, bkz. [CallSense]);
        // vardiya boyu hiç görüntü alınmıyordu. İletişim modu tek başına görüşme sayılmaz: görüşme sesi çalmalı (aşağıda).
        mode == CallSense.MODE_IN_CALL || mode == CallSense.MODE_RINGTONE -> "ses modu ${CallSense.describe(mode)}"
        CallSense.USAGE_VOICE_COMMUNICATION in usages ->
            if (mode == CallSense.MODE_IN_COMMUNICATION) "ses modu ${CallSense.describe(mode)} · görüşme sesi çalıyor"
            else "görüşme sesi çalıyor"
        pipOrOtherWindow -> "ekranda küçük pencere / başka uygulama"
        else -> null
    }

    /**
     * Bu uygulama penceresi görüntüyü engeller mi ([winPkg]: pencerenin paketi, okunamadıysa null).
     * 16.12 kaydı (inceleme): Haritalar navigasyonu Martı'ya geçince küçük pencereye (PiP) iniyor; PiP denetimi paketten
     * bağımsız olduğu için yolculuk boyu Martı görüntüsü alınmıyordu. Haritalar ve asistanın kendi penceresi PiP'te de
     * engel değildir; paketi okunamayan PiP (görüntülü görüşme olabilir) engeldir.
     */
    fun blockingWindow(isPip: Boolean, winPkg: String?, pkg: String, maps: String, own: String): Boolean {
        val ours = winPkg == maps || winPkg == own
        return if (isPip) !ours else winPkg != null && winPkg != pkg && !ours
    }
}

/**
 * 17.12 kaydı (22:50:49–22:50:56): vardiya kapalı, asistan uykudayken Martı görüntüleri alındı; görüntülü görüşmenin
 * küçük penceresi (yüzler) ve konum haritası kayda girdi. Pencere yalnız TYPE_APPLICATION türünde aranıyordu; başka
 * uygulamanın üstte çizdiği pencere (TYPE_SYSTEM olarak görünür) gözden kaçıyordu.
 */
object ShotGate {
    // AccessibilityWindowInfo tür değerleri (Android'e bağlı kalmamak için burada)
    const val TYPE_APPLICATION = 1
    const val TYPE_INPUT_METHOD = 2
    const val TYPE_SYSTEM = 3
    const val TYPE_ACCESSIBILITY_OVERLAY = 4
    const val TYPE_SPLIT_SCREEN_DIVIDER = 5
    const val TYPE_MAGNIFICATION_OVERLAY = 6
    const val SYSTEM_UI = "com.android.systemui"

    /** İş yokken vardiya kapalı / uyku / temizlik: görüntü alınmaz (nedeni), alınabilirse null. Ağaç dökümü sürer. */
    fun offDuty(shiftRunning: Boolean, sleeping: Boolean, cleaning: Boolean, phaseNone: Boolean): String? = when {
        !phaseNone -> null
        !shiftRunning -> "vardiya kapalı"
        sleeping -> "asistan uykuda"
        cleaning -> "temizlik sürüyor"
        else -> null
    }

    /**
     * Bu pencere (her türden) görüntüyü engeller mi. Küçük pencere her türde [ShotPrivacy.blockingWindow] kuralıyla;
     * erişilebilirlik katmanı, klavye, bölme çizgisi, büyüteç engel değil; uygulama / sistem penceresi paketi okunur ve
     * görüntülenen paket, Haritalar, asistan, sistem arayüzü değilse engeldir.
     */
    fun blocks(type: Int, isPip: Boolean, winPkg: String?, pkg: String, maps: String, own: String): Boolean = when {
        isPip -> ShotPrivacy.blockingWindow(true, winPkg, pkg, maps, own)
        type == TYPE_ACCESSIBILITY_OVERLAY || type == TYPE_INPUT_METHOD || type == TYPE_SPLIT_SCREEN_DIVIDER ||
            type == TYPE_MAGNIFICATION_OVERLAY -> false
        winPkg == SYSTEM_UI || winPkg == "android" -> false
        else -> ShotPrivacy.blockingWindow(false, winPkg, pkg, maps, own)
    }
}

/**
 * 16.12 kaydı (20:30:59): iş yokken rehberdeki bir kişinin araması reddedildi ve "araç kullanıyorum" SMS'i gitti
 * (yalnız vardiyaya bakılıyordu). Rehber araması ve WhatsApp araması yalnız iş varken (yolculuk, ekranda teklif,
 * kabul bekliyor ya da az önce kabul edildi) reddedilir. Bilinmeyen numara kuralı değişmedi.
 */
object CallJob {
    /** Kabule basıldıktan sonra iş tanınana kadar "iş var" sayılan süre. */
    const val ACCEPT_GRACE_MS = 60_000L

    fun active(phaseActive: Boolean, offerOnScreen: Boolean, pendingAccept: Boolean, acceptTapAt: Long, now: Long): Boolean =
        phaseActive || offerOnScreen || pendingAccept || (acceptTapAt > 0L && now - acceptTapAt in 0..ACCEPT_GRACE_MS)

    /** Rehber araması reddedilip SMS gönderilsin mi (false: çalar). */
    fun rejectContact(jobActive: Boolean): Boolean = jobActive

    /** WhatsApp araması reddedilsin mi (false: çalar). */
    fun rejectWhatsApp(jobActive: Boolean): Boolean = jobActive
}

/**
 * 16.12 kaydı (19:58 → 20:01:07): yolcu mesajlarının erişilebilirlik bildirimi gelmedi, mesajlar ~3 dk sonra rozetten
 * görüldü. Bildirim erişimi verildiyse Martı'nın mesaj bildirimleri (güncellemeler dahil) [CleanNotifListener]'dan da
 * gelir. İki yol aynı bildirimi getirebilir: aynı başlık+metin kısa sürede ikinci kez işlenmez.
 */
object MsgNotif {
    const val DEDUPE_MS = 8_000L

    /** Martı'nın yolcu mesajı bildirimi mi (talep bildirimi değil). */
    fun isMessage(title: String, text: String): Boolean =
        (title + " " + text).contains("mesaj", true) && !title.contains("Yolculuk Talebi", true)

    /**
     * 16.12 kaydı (inceleme): bildirim dinleyicisi her yeniden yayında çağrılır (sessiz güncelleme, sistemin otomatik
     * gruplaması, erteleme dönüşü). Dedupe 8 sn, addNotified 10 dk hatırladığı için çekmecede kalan ESKİ mesaj yeni
     * sayılıp yeniden okunuyor ve cevaplanabiliyordu. Dinleyiciden yalnız yeni gönderim geçer: aynı bildirimde (key)
     * başlık / metin değişti, ya da bildirim zamanı (when) değişti ve gönderim "yalnız bir kez uyar" (sessiz) değil.
     */
    class ListenerGate(private val max: Int = 64) {
        private val last = LinkedHashMap<String, String>()

        @Synchronized fun fresh(key: String, title: String, text: String, whenMs: Long, onlyAlertOnce: Boolean): Boolean {
            val content = ChatGuard.norm(title) + "|" + ChatGuard.norm(text)
            val prev = last[key]
            val isNew = prev == null || prev.substringAfter('|') != content ||
                (prev.substringBefore('|') != whenMs.toString() && !onlyAlertOnce)
            last.remove(key)
            last[key] = "$whenMs|$content"
            while (last.size > max) last.remove(last.keys.first())
            return isNew
        }
    }

    class Dedupe(private val windowMs: Long = DEDUPE_MS) {
        private val seen = LinkedHashMap<String, Long>()

        /** İlk kez (ya da pencere dışında) görüldüyse true. */
        @Synchronized fun first(title: String, text: String, now: Long): Boolean {
            seen.entries.removeAll { now - it.value > windowMs }
            val k = ChatGuard.norm(title) + "|" + ChatGuard.norm(text)
            if (seen.containsKey(k)) return false
            seen[k] = now
            return true
        }
    }
}

/**
 * 16.12 kaydı (iş B, 19:36:15 → 19:37:21, kabulden kabul mesajına 64 sn): Haritalar ana ekranda kaldı, "Haritalar
 * rotayı açsın" 45 sn bekledi. Haritalar önde, ekran ne önizleme ne navigasyon (okunmuş, rota aranmıyor), basıştan
 * en az [AFTER_MS] geçmiş ve navigasyon başlatma bildirimi gelmemişse Yol Tarifi'ne BİR kez yeniden basılır.
 */
object RouteRetry {
    // 18.12 kaydı (kabul → navigasyon 17-26 sn): yeniden basış 12 sn → 6,5 sn; vazgeçme 12 sn'de kaldı ([RouteTiming])
    const val AFTER_MS = RouteTiming.REPRESS_AFTER_MS
    const val GIVE_UP_MS = RouteTiming.GIVE_UP_AFTER_MS

    fun repress(mapsTop: Boolean, kind: MapsScreen.Kind, sincePressMs: Long, navNotifAfterPress: Boolean, alreadyRetried: Boolean): Boolean =
        !alreadyRetried && mapsTop && kind == MapsScreen.Kind.OTHER && sincePressMs >= AFTER_MS && !navNotifAfterPress

    /**
     * 17.12 kaydı (13:23:03–13:23:48): yeniden basıştan sonra da Haritalar ana ekranda kaldı, adım 45 sn'yi doldurdu.
     * Yeniden basış yapıldıysa ve Haritalar yine [AFTER_MS] boyunca ana ekrandaysa adım erken başarısız sayılır.
     */
    fun giveUpAfterRetry(mapsTop: Boolean, kind: MapsScreen.Kind, sincePressMs: Long, navNotifAfterPress: Boolean, alreadyRetried: Boolean): Boolean =
        alreadyRetried && mapsTop && kind == MapsScreen.Kind.OTHER && sincePressMs >= GIVE_UP_MS && !navNotifAfterPress
}
