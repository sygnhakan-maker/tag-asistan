package com.hakan.tagasistan

/**
 * Martı ekranlarını yazılardan tanır. Android'e bağlı değildir (test edilebilir).
 * Kaynak: 12.12.2026 kayıtlarındaki ekran ağaçları (Martı v2.48.3).
 */
object MartiScreen {

    /** Bir bacak: "8 dk (2.6 km) uzaklıkta" + altındaki adres. */
    data class Leg(val min: Int?, val km: Double?, val address: String) {
        /** "KADIKÖY, Ardıç Sk. 6B, 34744 Kadıköy/İstanbul,..." → "Kadıköy, Ardıç Sk. 6B" */
        val short: String get() = shortAddress(address)
    }

    private val legRe = Regex("""((?:\d+\s*sa(?:at)?\s*)?(?:\d+\s*dk)?)\s*\(([\d.,]+)\s*(km|m)\)\s*uzaklıkta""", RegexOption.IGNORE_CASE)

    fun legs(t: List<String>): List<Leg> {
        val out = ArrayList<Leg>()
        t.forEachIndexed { i, s ->
            if (!s.contains("uzaklıkta", true)) return@forEachIndexed
            val m = legRe.find(s)
            val min = m?.groupValues?.get(1)?.let { OfferParser.minutesOf(it) }
            val km = m?.let {
                val v = it.groupValues[2].replace(',', '.').toDoubleOrNull()
                if (v != null && it.groupValues[3].equals("m", true)) v / 1000.0 else v
            }
            // Adres aynı satırda "... uzaklıkta | ADRES" olabilir ya da bir sonraki öğededir
            val after = s.substringAfter("uzaklıkta", "").trim().trimStart('|', ' ', '\n')
            val addr = after.ifBlank { t.getOrNull(i + 1)?.takeIf { !it.contains("uzaklıkta", true) } ?: "" }
            out += Leg(min, km, addr.trim())
        }
        return out
    }

    /** Ekrandaki "Ödeme Yöntemi" yanındaki değer: "Nakit", "Kart" vb. */
    fun paymentMethod(t: List<String>): String? {
        val i = t.indexOfFirst { it.equals("Ödeme Yöntemi", true) }
        if (i < 0) return null
        return t.getOrNull(i + 1)?.takeIf { it.length in 2..30 && !it.contains("uzaklıkta", true) }
    }

    fun shortAddress(a: String): String {
        val clean = a.replace("...", "").replace("…", "").trim().trimEnd(',')
        val parts = clean.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        val district = districtName(parts[0])
        val street = parts.drop(1).firstOrNull { p -> !p.contains("/") && !p.matches(Regex("""\d{5}.*""")) && !p.equals("Türkiye", true) }
        return if (street != null) "$district, $street" else district
    }

    private val TR = java.util.Locale("tr", "TR")

    /** Martı ilçeyi büyük harfle ve bazen yanlış "I" ile yazıyor (ATAŞEHIR). Bilinen adla düzelt. */
    private val DISTRICTS = listOf(
        "Adalar", "Arnavutköy", "Ataşehir", "Avcılar", "Bağcılar", "Bahçelievler", "Bakırköy", "Başakşehir",
        "Bayrampaşa", "Beşiktaş", "Beykoz", "Beylikdüzü", "Beyoğlu", "Büyükçekmece", "Çatalca", "Çekmeköy",
        "Esenler", "Esenyurt", "Eyüpsultan", "Fatih", "Gaziosmanpaşa", "Güngören", "Kadıköy", "Kağıthane",
        "Kartal", "Küçükçekmece", "Maltepe", "Pendik", "Sancaktepe", "Sarıyer", "Silivri", "Sultanbeyli",
        "Sultangazi", "Şile", "Şişli", "Tuzla", "Ümraniye", "Üsküdar", "Zeytinburnu",
    )

    private fun fold(s: String) = s.uppercase(TR).replace('İ', 'I')

    fun isDistrict(raw: String): Boolean = fold(raw.trim()).let { f -> DISTRICTS.any { fold(it) == f } }

    fun districtName(raw: String): String {
        val f = fold(raw.trim())
        DISTRICTS.firstOrNull { fold(it) == f }?.let { return it }
        return raw.trim().lowercase(TR).replaceFirstChar { it.titlecase(TR) }
    }

    // ------------------------------------------------------------ ekran türleri

    /** Yolculuk alt paneli (ana yolculuk ekranı): Yol Tarifi + Adresteyim/Kodu Gir/Bitir (çok durakta "1. Adresteyim"). */
    fun isTripSheet(t: List<String>) =
        t.any { it.equals("Yol Tarifi", true) } &&
            t.any { isArrivedLabel(it) || stopNo(it) != null || it.equals("Kodu Gir", true) || it.equals("Bitir", true) }

    /**
     * Alıştaki düğme: "Adresteyim", "76%, Adresteyim\n3", "-8%, Adresteyim". Çok duraklı işte yolcu alındıktan sonra çıkan
     * "1. Adresteyim" bu değildir: o, durağa varışı onaylar (14.12 22:31 kaydı: kod akışı ona basıp durak onayını açtı).
     */
    fun isArrivedLabel(s: String) = s.contains("Adresteyim", true) && s.length < 40 && stopNo(s) == null

    // ------------------------------------------------------------ çok duraklı iş (14.12 22:25 kaydı)

    private val stopRe = Regex("""(\d+)\s*\.\s*Adresteyim""", RegexOption.IGNORE_CASE)

    /** "1. Adresteyim" → 1: yolcu araçta, sıradaki durağın numarası. Alıştaki "Adresteyim" için null. */
    fun stopNo(s: String): Int? = if (s.length < 40) stopRe.find(s)?.groupValues?.get(1)?.toIntOrNull() else null

    fun stopButtonNo(t: List<String>): Int? = t.firstNotNullOfOrNull { stopNo(it) }
    fun hasStopButton(t: List<String>) = stopButtonNo(t) != null

    /** Yolcu araçta: panelde Bitir ya da "N. Adresteyim" var. */
    fun hasOnboardButton(t: List<String>) = hasFinishButton(t) || hasStopButton(t)

    /** "1. Durağa ulaştığını onaylıyor musun? · Hayır · Evet" penceresi. */
    fun isStopConfirm(t: List<String>) = t.any { it.contains("Durağa ulaştığını onaylıyor", true) }

    /** Teklif ekranındaki "Çoklu Durak" etiketi: ekranda yalnız alış ve SON varış yazar, aradaki duraklar görünmez. */
    fun isMultiStopOffer(t: List<String>) = t.any { it.trim().equals("Çoklu Durak", true) }

    /**
     * Yolcu araçtayken panelde gidilecek bacak. Çok durakta bacaklar sırayla yazılır (1. durak, …, son varış) ve
     * geçilen duraklar listeden silinmez: "N. Adresteyim" varken N. bacak, Bitir varken son bacak hedeftir.
     */
    fun dropLeg(legs: List<Leg>, stopNo: Int?): Leg? =
        if (stopNo != null) legs.getOrNull(stopNo - 1) ?: legs.lastOrNull() else legs.lastOrNull()

    /**
     * Martı paneli mesafeyi birkaç saniye sonra tam sayıya yuvarlar ("3.5 km" → "3 km"; 14.12 22:45 kaydı: yuvarlanan
     * 3,0 ile Haritalar'ın 4,6'sı uyuşmadı sayıldı, doğru rota iki kez kapatıldı). Yeni değer eskisinin yuvarlanmışıysa
     * eskisi (kesin olan) kalır.
     */
    fun preferPrecise(old: Double?, new: Double?): Double? =
        if (old != null && new != null && new == Math.rint(new) && Math.abs(old - new) <= 0.5) old else new

    fun hasCodeButton(t: List<String>) = t.any { it.equals("Kodu Gir", true) }
    fun hasFinishButton(t: List<String>) = t.any { it.equals("Bitir", true) }
    fun hasArrivedButton(t: List<String>) = t.any { isArrivedLabel(it) }

    /** Yolcuyla sohbet ekranı: "O. T. (4.0 ★) | Yolcuyu Ara | ..." (yazı kutusu var, Yol Tarifi yok). */
    fun isChat(t: List<String>) =
        t.any { it.equals("Yolcuyu Ara", false) } && t.none { it.equals("Yol Tarifi", true) } &&
            t.none { it.contains("Yolculuk Planlayıcı", true) }

    /** Martı'nın iptal sebepleri (en sık kullanılan önce; Martı'da liste kaydırılınca hepsi görünür). */
    val CANCEL_REASONS = listOf(
        "Yolcu iptal etmemi istedi.",
        "Yolcuya ulaşılamadı.",
        "Yolcu uzun süre bekletti.",
        "Yolcu farklı bir yere gitmek istedi.",
        "Rota bana uygun değil.",
        "Yanlışlıkla kabul ettim.",
        "Araç kapasitesinden fazla yolcu.",
    )

    /** "Eşleşmeyi neden iptal etmek istiyorsun?" sebep listesi. */
    fun isCancelReasons(t: List<String>) = t.any { it.contains("neden iptal etmek istiyorsun", true) }

    /** "Yolcun seni bekliyor! … İptal etmek istediğine emin misin? Vazgeç / İptal et" penceresi. */
    fun isCancelConfirm(t: List<String>) =
        t.any { it.contains("iptal etmek istediğine emin", true) || it.contains("Yolcun seni bekliyor", true) }

    fun isPlanner(t: List<String>) = t.any { it.contains("Yolculuk Planlayıcı", true) }

    /**
     * "Yeniden Rota Al · Yolculuk rotasında değişiklik yapıldı. Tekrar navigasyon al! · Tamam" penceresi
     * (yolcu konumunu değiştirince çıkar; 14.12 02:59 kaydı). Sohbet ekranındaki şerit pencere sayılmaz:
     * orada "Tamam" hazır cevap düğmesidir, basılırsa yolcuya mesaj gider.
     */
    fun isRerouteDialog(t: List<String>) =
        t.any { it.contains("Yeniden Rota Al", true) || it.contains("Tekrar navigasyon al", true) } && !isChat(t)

    /** Sohbetin üstünde beliren "Tekrar Rota Al! · Yolcunun lokasyonu değişti!" şeridi. */
    fun isRerouteBanner(t: List<String>) =
        t.any { it.contains("Tekrar Rota Al!", true) || it.contains("lokasyonu değişti", true) }

    fun isCodeScreen(t: List<String>) = t.any { it.contains("Yolculuk Doğrulaması", true) }

    /**
     * Martı'nın sol menüsü (profil çekmecesi): "Gümüş\nHakan Saygın\nProfilini Görüntüle | Yolculuk Geçmişi | … | Çıkış Yap".
     * Geri tuşu bu menüyü kapatmıyor (14.12 19:27 kaydı: 17 kez basıldı, menü 4,5 dk açık kaldı).
     */
    fun isMenu(t: List<String>) =
        t.any { it.contains("Profilini Görüntüle", true) } && t.any { it.equals("Çıkış Yap", true) }

    /**
     * Öğe yolculuk panelinin sağ yarısında mı (sohbet ve planlayıcı ikonları). Ekranın yarısına göre bakılmaz:
     * Martı öne gelirken pencere kayarak açılır, o sırada soldaki menü düğmesi de ekranın sağ yarısında okunur.
     * (14.12 19:27:44 kaydı: panel [873…1731], menü düğmesi 873'te; sohbet yerine menü açıldı.)
     */
    fun inRightHalf(left: Int, sheetLeft: Int, sheetRight: Int) = left > (sheetLeft + sheetRight) / 2

    /** Pencere yerine oturdu mu: öne gelirken kayar / küçülür, kökü ekranı tam kaplamaz. */
    fun windowSettled(left: Int, right: Int, screenW: Int) =
        left >= 0 && right <= screenW && right - left >= screenW - 2

    fun isFinished(t: List<String>) = t.any { it.contains("Yolculuk sona erdi", true) }

    fun isPrefsDialog(t: List<String>) = t.any { it.contains("Bu tercihlere uyum", true) }

    fun isFinishConfirm(t: List<String>) = t.any { it.contains("bitirmek istediğine emin", true) }

    fun isRequestGone(t: List<String>) = t.any { it.contains("talep artık geçerli değil", true) }

    /** Kod ekranında yanlış kod uyarısı. */
    fun isWrongCode(t: List<String>) = t.any {
        it.contains("hatalı", true) || it.contains("yanlış", true) || it.contains("geçersiz", true) ||
            it.contains("tekrar dene", true)
    }

    fun isIdle(t: List<String>) =
        t.any {
            SEARCHING.any { k -> it.contains(k, true) } || it.contains("Değerlendirilmemiş", true)
        } || (t.any { it.equals("Müsait", true) } && t.any { it.equals("Meşgul", true) })

    /**
     * Ana ekranda Müsait (yolcu aranıyor): alttaki "TAG" başlığının altında dönen bir durum yazısı vardır
     * ("TAG\nÇevrimiçisin\nNereye?\nİstanbul, İstanbul"). Meşgul'de başlık yalnız "TAG"tır.
     */
    fun isSearching(t: List<String>) = t.any { s ->
        SEARCHING.any { k -> s.contains(k, true) } || (s.startsWith("TAG\n") && s.contains("Nereye?", true))
    }

    private val SEARCHING = listOf("Yolcu aranıyor", "Yol arkadaşı aranıyor", "Çevrimiçisin", "yolculuk aranıyor")

    /** Martı'nın seviye rozetleri (açılış ekranında tek başına yazar). */
    private val LEVELS = setOf("BRONZ", "GÜMÜŞ", "GUMUS", "ALTIN", "PLATİN", "PLATIN", "ELMAS", "TAG SÜRÜCÜ")

    /**
     * Açılış (yükleniyor) ekranı: "TAG sürücü · BRONZ" rozeti, 8-12 sn sürer.
     * Ağaçta sadece seviye yazısı vardır (12.12.2026 kaydı) ya da henüz hiç yazı yoktur.
     * Bu ekranda Geri'ye basılmaz, beklenir.
     */
    fun isSplash(t: List<String>): Boolean {
        val s = t.map { it.trim() }.filter { it.isNotEmpty() }
        if (s.isEmpty()) return true
        return s.size <= 2 && s.all { it.uppercase(TR) in LEVELS }
    }

    private val badgeRe = Regex("""^TAG\s*\n\s*(\d{1,2})\s*$""")

    /**
     * Martı'nın yolculuk panelindeki okunmamış mesaj rozeti: "TAG\n1", "TAG\n2" → 1, 2; rozet yoksa ("TAG") 0;
     * panelde TAG başlığı yoksa null. 15.12 22:02 ve 22:05 kaydı: yolcu yazmıştı, rozet "1" / "2" görünüyordu, yine arandı.
     */
    fun chatBadge(t: List<String>): Int? {
        var plain = false
        for (s in t) {
            val x = s.trim()
            badgeRe.find(x)?.let { return it.groupValues[1].toInt() }
            if (x == "TAG") plain = true
        }
        return if (plain) 0 else null
    }

    /**
     * Martı durumu kendisi Meşgul'e aldı ("durumun meşgule alındı", "meşgule çekildi", "meşgule geçirildi").
     * 15.12 23:01 kaydı: "Selfie doğrulaması gerektiği için durumun meşgule alındı" yazısı tanınmadı, asistan 9 dk
     * Müsait sandı.
     */
    fun isBusyNotice(s: String): Boolean {
        val x = s.lowercase(TR)
        return BUSY_MARKS.any { x.contains(it) }
    }

    fun isBusyNotice(t: List<String>) = t.any { isBusyNotice(it) }

    /**
     * Martı'nın "Uygulamayı açık tutmalısın!" hatırlatması (16.12 02:00:53 ve 02:20:34 kayıtları; metni boş gelir).
     * Bilinen, zararsız bildirim: sürücüye okunmaz. İçinde talep / mesaj / iptal / meşgul geçen bildirim bu sayılmaz.
     */
    fun isKeepOpenNotice(title: String, text: String): Boolean {
        val x = "$title $text".lowercase(TR)
        return title.lowercase(TR).contains("açık tutmalısın") &&
            listOf("talebi", "mesaj", "iptal", "meşgul").none { x.contains(it) }
    }

    private val BUSY_MARKS = listOf("meşgule çekildi", "meşgule alındı", "meşgule geçirildi", "meşgule alındın",
        "meşgul durumuna alındı", "meşgul durumuna geçirildi")

    /** "Değerlendirilmemiş TAG Yolculuğun Var!" kartı açık (Meşgul / Müsait düğmelerini örter). */
    fun isUnratedCard(t: List<String>) = t.any { it.contains("Değerlendirilmemiş", true) }

    /**
     * Ana ekranda ya da "Değerlendirilmemiş" kartı açıkken Martı'daki durum: dönen arama yazısı varsa Müsait (true),
     * başlık yalnız "TAG" ise Meşgul (false), okunamıyorsa null. 15.12 23:01 kaydı: kart açıkken durum hiç okunmadı.
     */
    fun statusOf(t: List<String>): Boolean? {
        if (!isHome(t) && !isUnratedCard(t)) return null
        if (isSearching(t)) return true
        if (isHome(t)) return false
        // Kart açıkken: başlık tek başına "TAG" ise Meşgul; başka bir şey yazıyorsa okunamadı sayılır
        return if (t.any { it.trim() == "TAG" }) false else null
    }

    /** Ana ekran: Meşgul / Müsait düğmeleri görünüyor. */
    fun isHome(t: List<String>) = t.any { it.equals("Müsait", true) } && t.any { it.equals("Meşgul", true) }

    /** Selfie isteği: uyarı ya da "Selfie çek / Kendin olduğunu doğrula" ekranı. */
    fun isSelfieRequest(t: List<String>) = t.any {
        it.contains("Selfie doğrulaması", true) || it.contains("Selfie çek", true) || it.contains("Kendin olduğunu doğrula", true)
    }

    /**
     * Yalnız "Selfie doğrulaması gerekli … durumun meşgule alındı" bilgisi: kamera düğmesi yok, selfie ekranı
     * Müsait'e geçilince açılır (14.12 21:53 ve 23:58 kayıtları: düğme arandı, 10 sn sonra bırakıldı).
     */
    fun isSelfieNoticeOnly(t: List<String>) =
        t.any { it.contains("Selfie doğrulaması gerekli", true) } && !isCamera(t) &&
            // Bilgi yazısının kendisinde de "Selfie çekip…" geçer: yalnız kısa yazılar (düğme, başlık) sayılır
            t.none { it.equals("Fotoğraf Çek", true) || (it.length < 40 && (it.contains("Selfie çek", true) || it.contains("Kendin olduğunu doğrula", true))) }

    /**
     * Kod girilince çıkan "₺50 Uzak eşleşme bonusu · … · Tamam" bilgi penceresi. Tamam'a basılmadan yolculuk paneli
     * görünmez (15.12 00:25 kaydı: pencere 37 sn açık kaldı, "Kapat" işlemedi, yolcu alındı sayılmadı).
     */
    fun isBonusNotice(t: List<String>) =
        t.any { it.contains("eşleşme bonusu", true) } && t.any { it.equals("Tamam", true) } && t.none { it.equals("Yol Tarifi", true) }

    /** Paneldeki iptal düğmesi: "İptal Et", Adresteyim'den sonra geri sayımla "İptal Et\n00:47" (14.12 23:32 kaydı). */
    fun isCancelButton(s: String) = s.length < 30 && s.lineSequence().firstOrNull()?.trim().equals("İptal Et", true)

    fun isSelfieIntroShoot(t: List<String>) = isSelfieRequest(t) && t.any { it.equals("Fotoğraf Çek", true) }
    fun isSelfieReady(t: List<String>) = t.any { it.equals("Yolculuğa Hazırım", true) }

    /** Telefonun kamerası açık (Samsung kamera). */
    fun isCamera(t: List<String>) = t.any { it.contains("kameraya geç", true) } ||
        (t.any { it.equals("Fotoğraf çek", true) } && t.any { it.contains("Flaş", true) || it.contains("Hızlı kontroller", true) })

    fun isFrontCamera(t: List<String>) = t.any { it.contains("Arka kameraya geç", true) }

    /** Fotoğrafı onayla (kırpma) ekranı. */
    fun isPhotoConfirm(t: List<String>) = t.any { it.equals("Kullan", true) } && !isCamera(t)

    /** Çekimden sonra Martı'nın onay düğmesi: selfie'de "Devam Et", araçta "Yolculuğa Hazırım" (ya da "Yükle"). */
    fun isPhotoContinue(t: List<String>) =
        (isSelfieRequest(t) || isCarPhotoRequest(t) || isSelfieReady(t)) &&
            t.any { it.equals("Devam Et", true) || it.equals("Yolculuğa Hazırım", true) || it.equals("Yükle", true) }

    /** Araç fotoğrafı isteği (2 günde bir; ekranı henüz kayıtta yok, anahtar kelimelerle tanınır). */
    fun isCarPhotoRequest(t: List<String>) = t.any { s ->
        val l = s.lowercase(TR)
        (l.contains("araç") || l.contains("aracın") || l.contains("aracını") || l.contains("plaka")) &&
            l.contains("fotoğraf")
    }

    /** "İ. Ç.(4.63 ★)\n₺600" → "İÇ" */
    fun passengerKey(t: List<String>): String? =
        t.firstOrNull { it.contains("★") && it.contains("(") }
            ?.substringBefore("(")?.replace(".", "")?.replace(" ", "")?.trim()?.takeIf { it.isNotBlank() }

    /** "O. T.(4.0 ★)\n₺380" → "O. T." */
    fun passengerName(t: List<String>): String? =
        t.firstOrNull { it.contains("★") && it.contains("(") }?.substringBefore("(")?.trim()?.takeIf { it.isNotBlank() }

    /**
     * Telefonun arama ekranı (Samsung incallui) görüşmenin bittiğini yazıyor. 15.12 21:13 kaydı: "Arama sonlandırıldı"
     * 21:13:43'te göründü, asistan ancak 21:13:49'da anladı (ekran güncellendikçe bekleme yeniden başlıyordu).
     */
    fun isCallEnded(t: List<String>) = t.any { s ->
        s.length < 40 && (s.contains("Arama sonlandırıldı", true) || s.contains("Arama bitti", true) ||
            s.equals("Call ended", true))
    }

    /**
     * 16.12 kaydı (19:05–19:06): Martı oturumu kapanmış, giriş ekranı ("+90" + "Kullanıcı Sözleşmesi") ve SMS kod ekranı
     * ("Telefon Doğrulaması" / "SMS Kodunu Gir") açıktı. Yazılan yarım telefon numarası ve SMS kodu kayda düştü, durum akışı
     * Geri'ye bastı. Bu ekranlarda asistan hiçbir şeye basmaz, ekran kaydedilmez (bkz. [Recorder.texts]).
     */
    // 16.12 kaydı (sağlamlaştırma): alt dize eşleşmesi yolcu mesajındaki "telefon doğrulaması" ifadesiyle giriş ekranı
    // sanıyordu. Başlıklar artık tam öğe olarak aranır; "+90" de ayrı öğe olmalı (yolcu numarası "+90 555..." sayılmaz).
    fun isLogin(t: List<String>): Boolean =
        t.any { val s = it.trim(); s.equals("SMS Kodunu Gir", true) || s.equals("Telefon Doğrulaması", true) } ||
            (t.any { it.trim() == "+90" } && t.any { it.contains("Kullanıcı Sözleşmesi", true) })

    /** Önü kapatan ama tanınan Martı pencereleri/sayfaları (kapatma yolu bilinir, bkz. leaveSubScreens). */
    fun isKnownBlocker(t: List<String>) =
        isRerouteDialog(t) || isPrefsDialog(t) || isBonusNotice(t) || isPlanner(t) || isMenu(t) || isRequestGone(t)

    /** Akışın kendi başına dokunmaması gereken ya da olağan Martı ekranları (panel, sohbet, kod, iptal, selfie…). */
    fun isNormalScreen(t: List<String>) =
        isTripSheet(t) || isCodeScreen(t) || isChat(t) || isCancelReasons(t) || isCancelConfirm(t) ||
            isSelfieRequest(t) || isCamera(t) || isCarPhotoRequest(t) || isPhotoConfirm(t) || isSplash(t) || isIdle(t) ||
            isHome(t) || isSearching(t) || isFinished(t) || isFinishConfirm(t) || isStopConfirm(t) ||
            // 16.12 kaydı: giriş ekranı tanınmayan pencere sayılıp Kapat / Geri ile kapatılmaya çalışılmasın
            isLogin(t)

    /**
     * Akış adımı tutmadığında Martı'da tanınmayan bir pencere/sayfa mı açık? (15.12 21:21 ve 21:26 kayıtları.)
     * Tanınan engeller ve olağan ekranlar sayılmaz.
     */
    fun isUnknownBlocker(t: List<String>) = t.isNotEmpty() && !isKnownBlocker(t) && !isNormalScreen(t)

    /** Tanınmayan pencerede sırayla denenen kapatma düğmeleri (en son Geri tuşu). */
    val CLOSE_LABELS = listOf("Kapat", "Tamam", "Anladım", "Vazgeç", "Geri")

    /**
     * Martı'nın selfie ekranında kamerayı açan düğmenin yazısı mı (kısa yazılar; uyarı metinleri sayılmaz).
     * 15.12 20:30 kaydı: Martı selfie'yi ikinci kez istedi, "Fotoğraf Çek" dışındaki yollar denenmedi.
     */
    fun isCameraButtonLabel(s: String): Boolean {
        val x = s.trim()
        if (x.isEmpty() || x.length > 30 || x.contains("gerekli", true) || x.contains("geçersiz", true)) return false
        return CAMERA_LABELS.any { x.equals(it, true) }
    }
    val CAMERA_LABELS = listOf("Fotoğraf Çek", "Selfie çek", "Selfie Çek", "Kamerayı aç", "Kamerayı Aç", "Tekrar çek", "Yeniden çek", "Selfie'ye başla", "Başla")

    /** Kamera düğmesi olabilecek görünüm kimliği (yazısız ikon düğmesi). */
    fun isCameraButtonId(id: String?) = id != null &&
        listOf("camera", "photo", "selfie", "capture", "take_pic", "shoot").any { id.substringAfter(":id/").contains(it, true) }

    /**
     * Selfie çekilmiş, Martı yalnız onay bekliyor ("Selfie çek … Yolculuğa Hazırım"): kamera açılmaz, onaya basılır.
     * 15.12 20:30:13 kaydı: bu ekranda selfie akışı yeniden başladı, "Kamera açılıyor: düğme yok" deyip bırakıldı.
     */
    fun isSelfieAwaitingConfirm(t: List<String>) =
        isSelfieRequest(t) && isPhotoContinue(t) && t.none { it.equals("Fotoğraf Çek", true) } && !isCamera(t)

    /**
     * Martı'nın fotoğraf uyarıları: "Araçlarım menüsünden doğru aracı seçtiğinden ve plakanın göründüğünden emin ol!",
     * "Çektiğin selfie geçersiz! …". 15.12 02:55:09 kaydı: araç fotoğrafı uyarısı hiç işlenmedi (sürücü yanlışlıkla
     * selfie göndermişti, Martı aradı). Uyarı yazısını döndürür, yoksa null.
     */
    fun photoWarning(t: List<String>): String? = t.firstOrNull { s ->
        s.length in 10..220 && PHOTO_WARNINGS.any { s.contains(it, true) }
    }?.trim()
    private val PHOTO_WARNINGS = listOf("plakanın göründüğünden", "Araçlarım menüsünden", "doğru aracı seç",
        "selfie geçersiz", "fotoğraf geçersiz", "fotoğrafın geçersiz", "plaka okunamadı", "plaka görünmüyor",
        "yüzünün açıkça göründüğünden")

    /**
     * Kamera hangi yönde: true ön, false arka, null okunamadı. Samsung kamerasında geçiş düğmesi gidilecek yönü yazar:
     * önde "Arka kameraya geç", arkada "Ön kameraya geç". Okunamazsa kamera çevrilmez (yanlış yöne çevirmemek için).
     */
    fun cameraFacing(t: List<String>): Boolean? {
        val toBack = t.any { s -> TO_BACK.any { s.contains(it, true) } }
        val toFront = t.any { s -> TO_FRONT.any { s.contains(it, true) } }
        return when {
            toBack && !toFront -> true
            toFront && !toBack -> false
            else -> null
        }
    }
    private val TO_BACK = listOf("Arka kameraya geç", "Switch to rear", "Switch to back")
    private val TO_FRONT = listOf("Ön kameraya geç", "Switch to front")
    private val SWITCH_TO_FRONT = TO_FRONT + listOf("Ön kamera", "Selfie kamera")
    private val SWITCH_TO_BACK = TO_BACK + listOf("Arka kamera")

    /** Kamera geçiş düğmesi mi ([wantFront]: ön kameraya geçmek isteniyor). Yazı/açıklama ya da görünüm kimliğiyle. */
    fun isCameraSwitch(text: String, id: String?, wantFront: Boolean): Boolean {
        val x = text.trim()
        if (x.isNotEmpty() && x.length < 60) {
            val dir = if (wantFront) SWITCH_TO_FRONT else SWITCH_TO_BACK
            if (dir.any { x.contains(it, true) }) return true
            if (SWITCH_ANY.any { x.contains(it, true) }) return true
        }
        val i = id?.substringAfter(":id/")?.lowercase() ?: return false
        return i.contains("switch") || i.contains("flip") || (wantFront && i.contains("front")) || (!wantFront && i.contains("rear"))
    }
    private val SWITCH_ANY = listOf("kamera değiştir", "Kamerayı değiştir", "kamerayı çevir", "Switch camera", "Flip")
}

/**
 * Çekilen fotoğrafın içeriği doğru mu (cihaz üstünde yüz arama sonucuna göre)?
 * 15.12 02:56 kaydı: Martı araç fotoğrafı (plaka dahil) istedi, sürücü selfie sandı ve yüzünü çekti, asistan
 * "Yolculuğa Hazırım"a kendisi bastı; yanlış fotoğraf gitti, Martı aradı (tekrarlanırsa hesap askıya alınabilir).
 */
object PhotoCheck {
    enum class Verdict {
        /** Asistan onaylayabilir (yalnız selfie, yüz bulundu). */
        SEND,
        /** Sürücü perdede açıkça onaylamalı. */
        ASK_DRIVER,
        /** Yanlış fotoğraf: gönderilmez, yeniden çekilmeli (araç fotoğrafında yüz var). */
        WRONG,
    }

    /** [faces]: bulunan yüz sayısı; null = kontrol yapılamadı. Araç fotoğrafı ASLA kendiliğinden gönderilmez. */
    fun verdict(car: Boolean, faces: Int?): Verdict = when {
        car && faces != null && faces > 0 -> Verdict.WRONG
        car -> Verdict.ASK_DRIVER
        faces != null && faces > 0 -> Verdict.SEND
        else -> Verdict.ASK_DRIVER
    }

    /** android.media.FaceDetector çift genişlik ister; büyük resim küçültülür. Döner: (genişlik, yükseklik). */
    fun detectorSize(w: Int, h: Int, maxW: Int = 480): Pair<Int, Int> {
        if (w <= 0 || h <= 0) return 0 to 0
        val scale = if (w > maxW) maxW.toFloat() / w else 1f
        var nw = (w * scale).toInt()
        if (nw % 2 == 1) nw -= 1
        val nh = maxOf(1, (h * scale).toInt())
        return nw to nh
    }

    /** Güveni yeterli yüz sayısı (FaceDetector.Face.confidence; eşik 0,3). */
    fun countFaces(confidences: List<Float>, min: Float = 0.3f) = confidences.count { it >= min }
}
