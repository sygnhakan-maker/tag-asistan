package com.hakan.tagasistan

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Kayıt tutucu. Telefonda şunları saklar:
 *  - olaylar.txt: ekran değişimleri, okunan yazılar, dokunuşlar, bildirimler,
 *    asistanın kararları ve yaptığı her şey
 *  - agac klasörü: ekrandaki öğelerin listesi (yazı, kimlik, konum, tıklanabilir mi)
 *  - goruntu klasörü: önemli anlarda ekran görüntüsü (banka uygulamaları hariç)
 * Kayıt telefondan sadece iki yolla çıkar: "Kayıtları paylaş" ve (ayarlanmışsa) gizli GitHub deposuna
 * yükleme ([Uploader]). Yükleme başarılı olunca telefondaki kayıt temizlenir; her gönderim sadece yenileri taşır.
 * Vardiya kapalıyken ve iş yokken Martı dışındaki uygulamaların (Haritalar, arama) ekranı kaydedilmez.
 */
object Recorder {
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val fileFmt = SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US)
    private val io = Executors.newSingleThreadExecutor()
    private var lastTextLine: String? = null
    private val lastTreeAt = HashMap<String, Long>()
    private var lastShotAt = 0L
    private var shotsToday = 0
    private var shotsDay = ""

    private const val MAX_LOG_BYTES = 8_000_000L
    private const val MAX_SHOTS_PER_DAY = 400

    fun dir(ctx: Context) = File(ctx.filesDir, "kayit").apply { mkdirs() }
    private fun logFile(ctx: Context) = File(dir(ctx), "olaylar.txt")
    private fun treeDir(ctx: Context) = File(dir(ctx), "agac").apply { mkdirs() }
    private fun shotDir(ctx: Context) = File(dir(ctx), "goruntu").apply { mkdirs() }

    private fun enabled(ctx: Context) = Prefs(ctx).recorder

    /** SimpleDateFormat iş parçacığı güvenli değil; kayıt birden çok iş parçacığından yazılır. */
    @Synchronized private fun stamp(): String = timeFmt.format(Date())
    @Synchronized private fun fileStamp(): String = fileFmt.format(Date())

    /** Vardiya kapalı ve iş yokken sadece Martı ekranı kaydedilir (kişisel Haritalar kullanımı kayda girmesin). */
    private fun skipScreen(ctx: Context, pkg: String): Boolean =
        !Tracker.shiftActive && Tracker.phase == Tracker.Phase.NONE && !Prefs(ctx).matchesPackage(pkg)

    // Kayıtta kişisel bilgi kalmasın: IBAN, telefon numarası, hesap bakiyesi, kart sonu.
    private val ibanRe = Regex("""TR\d{2}(?:\s?\d{4}){5}\s?\d{2}""", RegexOption.IGNORE_CASE)
    private val phoneRe = Regex("""(?<![\d.,])(?:\+90|0)?\s?\(?[58]\d{2}\)?[\s-]?\d{3}[\s-]?\d{2}[\s-]?\d{2}(?![\d.,])""")
    private val balanceRe = Regex("""(bakiye(?:si|niz)?\s*:?\s*)[\d.,]+""", RegexOption.IGNORE_CASE)
    private val cardRe = Regex("""(\d{4})(\s*ile biten)""", RegexOption.IGNORE_CASE)
    private val mailRe = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    // 16.12 kaydı: boşluklu plakalar ("34 ABC 123") maskelenmiyordu (araç bilgisi [YZ] / [SOHBET] / [SES] satırlarında açık
    // kaldı); ters yönde arama ekranındaki bir düğme adı plaka sanıldı. Desen artık Türk plakasının biçimine uyar:
    // il kodu 01–81, plakada kullanılan harfler (Ç Ğ İ Ö Ş Ü Q W X yok), harf sayısına göre rakam sayısı
    // (1 harf: 4–5 rakam, 2 harf: 3–4, 3 harf: 2–3), boşluk ya da tire isteğe bağlı, iki yanda harf / rakam yok;
    // "50 TL 100", "12 KM 300" gibi tutar / mesafe yazıları plaka sayılmaz.
    private const val PL = "ABCDEFGHIJKLMNOPRSTUVYZ"
    private val plateRe = Regex(
        """(?<![\p{L}\p{N}])(?:0[1-9]|[1-7]\d|8[01])[ \-]?(?!(?:TL|KM)[ \-]?\d)(?:[$PL][ \-]?\d{4,5}|[$PL]{2}[ \-]?\d{3,4}|[$PL]{3}[ \-]?\d{2,3})(?![\p{L}\p{N}])""")
    // 16.12 kaydı (önceki rapordaki #8): banka bildiriminde gönderen / alıcının tam adı kayda açık yazılıyordu
    private val bankNameRe = Regex(
        """((?:tarihinde|hesabınızdan|hesabınıza)\s+)([\p{L}][\p{L} .]*?)(\s+(?:tarafından|adlı göndericiden|adlı kişiden|adlı gönderici|adlı alıcıya))""",
        RegexOption.IGNORE_CASE)

    // 16.12 kaydı: sürücünün kendi adı (Martı ana sayfası "Hoş geldin …", Haritalar hesap satırı "Ad Soyad e-posta") ve
    // yolculuk doğrulama kodu (kod ekranı, [KOD] satırları) kayıtta açıktı. Yalnız kayda yazılan metin maskelenir;
    // kod kartı kodu ekrandan / sesten okur, kayıttan değil. Kurallar yeniden uygulanınca sonucu değiştirmez
    // (bkz. [remaskLine]: eski satırlar gönderimde yeniden maskelenir).
    private val welcomeRe = Regex("""(Hoş [Gg]eldin,?[ \t]+)(\p{Lu}\p{L}*(?:[ \t]\p{Lu}\p{L}*){0,2})(?![\p{L}*])""")
    private val nameMailRe = Regex(
        """(?<![\p{L}\p{N}])((?:\p{Lu}[\p{L}.'’-]*[ \t]+){1,4})(?=[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}|\(e-posta gizlendi\))""")
    private val codeScreenRe = Regex("""Yolculuk Doğrulaması \|[^\n]*""")
    private val codeCellRe = Regex("""(?<=\| )\d{1,6}(?= \||$)""")
    private val codeBoxRe = Regex("""((?:Kutuda: '|kutudaki: '|EditText[^\n]*? text=")\s*)(\d{1,6})(?=['"])""")
    private val codeHeardRe = Regex("""(Duyulan: )([^\n]*)""")
    // Sesle söylenen kod yazıyla da gelir ("bir dokuz bir dört"): rakamlar ve sayı sözcükleri gizlenir
    private val codeWordRe = Regex(
        """\d(?! hane yok)|(?<![\p{L}\p{N}])(?:sıfır|sifir|bir|iki|üç|uc|dört|dort|beş|bes|altı|alti|yedi|sekiz|dokuz|on|yirmi|otuz|""" +
            """kırk|kirk|elli|altmış|altmis|yetmiş|yetmis|seksen|doksan|yüz|yuz|bin)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
    private fun hide(digits: String) = "#".repeat(digits.length)
    // 16.12 kaydı (19:05–19:06): Martı giriş ekranında yazılan yarım telefon numarası ("+90 | 5…") ve SMS kodu ekranındaki
    // kod hücreleri kayıtta açıktı (telefon deseni yalnız tam numarayı tanıyordu). Giriş ekranı artık hiç kaydedilmez
    // ([MartiScreen.isLogin]); maske ikinci savunmadır: SMS kod ekranı satırındaki 1–6 haneli hücreler ve "+90" yanındaki
    // rakamlar (yarım numara dahil) gizlenir.
    private val smsScreenRe = Regex("""(?:Telefon Doğrulaması|SMS Kodunu Gir)[^\n]*""", RegexOption.IGNORE_CASE)
    private val smsCellRe = Regex("""(?<=\|)\s*\d{1,6}(?=\s*\||\s*$)""")
    private val plus90Re = Regex("""(\+90[\s|]*)(\d[\d \-]*\d|\d)""")
    // Eski sürümün yazdığı "[PARA GELDİ] ₺311.0 · Ad Soyad · …" satırında gönderen adı açıktı (yeni sürüm baş harf yazar)
    private val paidByRe = Regex("""(\[PARA GELDİ] ₺[\d.,]+ · )([^·\n]+?)( · )""")

    /** Kişi adı kayıtta yalnız baş harfleriyle: "Ayşe Yılmaz" → "A*** Y***". */
    fun maskName(name: String): String =
        name.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
            .joinToString(" ") { it.take(1) + "***" }

    fun mask(s: String): String = s
        .replace(ibanRe, "TR** **** (gizlendi)")
        .replace(phoneRe) { m ->
            val d = m.value.filter { it.isDigit() }
            if (d.length >= 10) "*** *** ** " + d.takeLast(2) else m.value
        }
        .replace(balanceRe) { it.groupValues[1] + "***" }
        .replace(cardRe) { "****" + it.groupValues[2] }
        .replace(paidByRe) { it.groupValues[1] + maskName(it.groupValues[2]) + it.groupValues[3] }
        .replace(welcomeRe) { it.groupValues[1] + maskName(it.groupValues[2]) }
        .replace(nameMailRe) { maskName(it.groupValues[1]) + " " }
        .replace(codeScreenRe) { m -> m.value.replace(codeCellRe) { hide(it.value) } }
        .replace(smsScreenRe) { m -> m.value.replace(smsCellRe) { c -> c.value.replace(Regex("""\d"""), "#") } }
        .replace(plus90Re) { it.groupValues[1] + it.groupValues[2].replace(Regex("""\d"""), "#") }
        .replace(codeBoxRe) { it.groupValues[1] + hide(it.groupValues[2]) }
        .replace(codeHeardRe) { it.groupValues[1] + it.groupValues[2].replace(codeWordRe, "#") }
        .replace(mailRe, "(e-posta gizlendi)")
        .replace(bankNameRe) { it.groupValues[1] + maskName(it.groupValues[2]) + it.groupValues[3] }
        .replace(plateRe, "(plaka gizlendi)")
        // 16.12 kaydı (20:31:00): arama bildirimi satırında rehber adı açıktı; satır içinde "[BİLDİRİM …] başlık=" varsa
        // (dışa aktarmada yeniden maskeleme, Gemini denetimine giden satırlar) adlar baş harfe iner
        .let { CallPrivacy.maskLine(it) }
        // 16.12 kaydı (inceleme): arama ekranının ağaç dökümünde (yazarken ve dışa aktarmada) adlar baş harfe iner
        .let { CallPrivacy.maskTree(it) }

    private val stampRe = Regex("""^\[\d{2}:\d{2}:\d{2}\.\d{3}] """)

    /**
     * 16.12 kaydı: zip'i yeni sürüm gönderdi ama satırları eski sürüm yazmıştı; gönderen adı açık kaldı (maske yalnız
     * yazarken uygulanıyordu). Gönderimde olaylar.txt satır satır yeniden maskelenir (saat damgasına dokunulmaz).
     */
    fun remaskLine(line: String, cont: CallPrivacy.Continuation? = null): String {
        val st = stampRe.find(line)?.value ?: ""
        // 17.12 kaydı (14:18:35.988): çok satırlı arama ekranı kaydının damgasız devam satırları da maskelenir
        if (cont != null) {
            if (st.isNotEmpty()) cont.head(line.substring(st.length))
            else return mask(cont.cont(line))
        }
        return st + mask(line.substring(st.length))   // mask() arama bildirimi başlığını da kapsar (CallPrivacy)
    }

    /**
     * Geliştirici modu açıkken true: akışlar [detail] ile ekstra ayrıntı yazabilir.
     * İlk [log] çağrısında ayardan okunur; ayar değişince [Prefs.devMode] günceller.
     */
    @Volatile var verbose = false
    @Volatile private var verboseRead = false

    /** Yalnız geliştirici modunda yazılan ayrıntı satırı. */
    fun detail(ctx: Context, tag: String, msg: String) {
        if (!verboseRead) { verbose = Prefs(ctx).devMode; verboseRead = true }
        if (verbose) log(ctx, tag, msg)
    }

    /** Her şey için tek satır. */
    fun log(ctx: Context, tag: String, msg: String) {
        if (!verboseRead) { verbose = Prefs(ctx).devMode; verboseRead = true }
        if (!enabled(ctx) && tag != "ASISTAN") return
        // 16.12 kaydı (20:31:00): paket etikette olduğu için arama bildirimi maskesi etiketle birlikte uygulanır
        val line = "[${stamp()}] ${CallPrivacy.maskLine("[$tag] ${mask(msg)}")}\n"
        io.execute {
            try {
                val f = logFile(ctx)
                if (f.exists() && f.length() > MAX_LOG_BYTES) {
                    val keep = f.readText().takeLast((MAX_LOG_BYTES / 2).toInt())
                    f.writeText(keep)
                }
                f.appendText(line)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * 16.12 kaydı: Martı giriş / SMS kod ekranı açık (asistan servisi her Martı okumasında yazar). Açıkken Martı'nın ağaç
     * dökümü ve ekran görüntüsü alınmaz, dokunuşlar yazılmaz; ekran satırı yerine yalnız [LOGIN_LINE].
     */
    @Volatile var martiLogin = false

    /** 16.12 kaydı (20:58:55): son selfie / araç fotoğrafı isteğinin görüldüğü an (asistan servisi yazar, bkz. [SelfieShot]). */
    @Volatile var photoAt = 0L
    const val LOGIN_LINE = "Martı giriş ekranı (gizlendi)"

    /** Ekrandaki yazılar (aynısı tekrar gelirse yazmaz). */
    fun texts(ctx: Context, pkg: String, texts: List<String>) {
        if (texts.isEmpty() || skipScreen(ctx, pkg)) return
        // 16.12 kaydı: giriş ekranında yazılan numara ve SMS kodu kayda girmesin
        if (MartiScreen.isLogin(texts)) {
            if (lastTextLine == LOGIN_LINE) return
            lastTextLine = LOGIN_LINE
            log(ctx, "EKRAN $pkg", LOGIN_LINE)
            return
        }
        val body = texts.joinToString(" | ")
        if (body == lastTextLine) return
        lastTextLine = body
        log(ctx, "EKRAN $pkg", body)
    }

    /** Ekran öğelerinin ayrıntılı dökümü; aynı paket+sebep için 5 sn'de bir. */
    fun tree(ctx: Context, root: AccessibilityNodeInfo?, pkg: String, reason: String) {
        if (root == null || !enabled(ctx) || skipScreen(ctx, pkg)) return
        if (martiLogin && Prefs(ctx).matchesPackage(pkg)) return   // 16.12 kaydı: giriş ekranı dökülmez
        val key = "$pkg|$reason"
        val now = System.currentTimeMillis()
        if (now - (lastTreeAt[key] ?: 0L) < 5000) return
        lastTreeAt[key] = now
        val sb = StringBuilder()
        sb.append("# $pkg · $reason · ${Date()}\n")
        val end = System.currentTimeMillis() + 1200
        dump(root, sb, 0, end)
        if (System.currentTimeMillis() > end) sb.append("# (yarıda kesildi: ekran öğeleri geç geldi)\n")
        // 16.12 kaydı: döküm sırasında giriş ekranı açılmış olabilir (bayrak henüz güncellenmemiş): dosya yazılmaz
        if (MartiScreen.isLogin(listOf(sb.toString()))) return
        val name = "${fileStamp()}_${safe(reason)}.txt"
        io.execute {
            try { File(treeDir(ctx), name).writeText(mask(sb.toString())) } catch (_: Exception) {}
        }
        log(ctx, "AGAC", "$pkg · $reason → agac/$name")
    }

    private fun dump(n: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int, end: Long) {
        if (n == null || depth > 45 || System.currentTimeMillis() > end) return
        val r = Rect()
        n.getBoundsInScreen(r)
        val flags = buildString {
            if (n.isClickable) append("tıkla ")
            if (n.isEditable) append("yazı ")
            if (n.isScrollable) append("kaydır ")
            if (n.isFocused) append("odak ")
            if (!n.isEnabled) append("pasif ")
            if (n.isSelected) append("seçili ")
            if (n.isCheckable) append(if (n.isChecked) "açık " else "kapalı ")
            if (android.os.Build.VERSION.SDK_INT >= 30) n.stateDescription?.let { append("durum=").append(it).append(' ') }
        }
        sb.append("  ".repeat(depth))
            .append(n.className?.toString()?.substringAfterLast('.') ?: "?")
        n.viewIdResourceName?.let { sb.append(" id=").append(it) }
        n.text?.let { sb.append(" text=\"").append(it).append('"') }
        n.contentDescription?.let { sb.append(" desc=\"").append(it).append('"') }
        sb.append(" [").append(r.left).append(',').append(r.top).append(',')
            .append(r.right).append(',').append(r.bottom).append(']')
        if (flags.isNotEmpty()) sb.append(" {").append(flags.trim()).append('}')
        sb.append('\n')
        for (i in 0 until n.childCount) dump(n.getChild(i), sb, depth + 1, end)
    }

    /** Ekran görüntüsü (Android 11+). Banka uygulamalarında alınmaz. */
    fun shot(service: AccessibilityService, pkg: String, reason: String) {
        val p = Prefs(service)
        if (!p.recorder || !p.screenshots) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (isBankLike(pkg) || skipScreen(service, pkg)) return
        // 17.12 kaydı (22:50:49): vardiya kapalı / uykudayken Martı görüntüsü alındı (skipScreen Martı'yı muaf tutuyor).
        // İş yokken vardiya dışında ve uykuda hiçbir paketin görüntüsü alınmaz; ağaç dökümü sürer.
        if (ShotGate.offDuty(Tracker.shiftActive, p.sleeping, false, Tracker.phase == Tracker.Phase.NONE) != null) return
        if (martiLogin) return   // 16.12 kaydı: giriş / SMS kod ekranının görüntüsü alınmaz
        val now = System.currentTimeMillis()
        // 16.12 kaydı (20:58:55): selfie kırpma ekranının görüntüsü kayda girdi. İkinci güvence: kamera paketi, fotoğraf
        // nedenli istek ya da selfie isteğinden sonraki 90 sn içinde Martı görüntüsü alınmaz.
        val photoReason = listOf("selfie", "kamera", "fotograf", "fotoğraf").any { reason.contains(it, true) }
        if (SelfieShot.block(photoReason, SelfieShot.isCameraPackage(pkg), p.matchesPackage(pkg), photoAt, now,
                offer = reason == "teklif") != null) return   // 16.12 incelemesi: teklif görüntüsü pencereye takılmaz
        if (now - lastShotAt < 2500) return
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        if (day != shotsDay) { shotsDay = day; shotsToday = 0 }
        if (shotsToday >= MAX_SHOTS_PER_DAY) return
        lastShotAt = now
        shotsToday++
        val name = "${fileStamp()}_${safe(reason)}.jpg"
        try {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY, io,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val hw = result.hardwareBuffer
                            val bmp = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                            hw.close()
                            if (bmp != null) {
                                val soft = bmp.copy(Bitmap.Config.ARGB_8888, false)
                                val w = 540
                                val h = (soft.height * (w.toFloat() / soft.width)).toInt()
                                val small = Bitmap.createScaledBitmap(soft, w, h, true)
                                FileOutputStream(File(shotDir(service), name)).use {
                                    small.compress(Bitmap.CompressFormat.JPEG, 60, it)
                                }
                                log(service, "GORUNTU", "$pkg · $reason → goruntu/$name")
                            }
                        } catch (e: Exception) {
                            log(service, "GORUNTU", "kaydedilemedi: ${e.message}")
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        log(service, "GORUNTU", "alınamadı (kod $errorCode) · $reason")
                    }
                })
        } catch (e: Exception) {
            log(service, "GORUNTU", "hata: ${e.message}")
        }
    }

    // 18.12 kaydı: paket adında "bank" / "finans" geçen her uygulama (powerbank, finans haberleri) banka sayılıyor,
    // bildirimi para hareketi diye işleniyor, tanınmayan metni kayda yazılıyordu. Para işlemede yalnız bilinen bankalar
    // ([isBank]) ya da metni gerçekten hesap hareketi olarak ayrışan bildirim ([isBankNotice]) geçer. Gizlilik tarafı
    // (ekran yazısı / görüntü almama) geniş kalır ([isBankLike]): yanlış pozitifin zararı yok.
    private val BANK_PARTS = listOf("enpara", "finansbank", "qnb", "garanti", "akbank", "isbank", "iscep", "ziraat",
        "yapikredi", "halkbank", "vakifbank", "papara", "denizbank", "kuveytturk", "ingbank", "hsbc", "albaraka",
        "odeabank", "fibabanka", "sekerbank", "turkiyefinans", "anadolubank", "aktifbank", "tosla", "ininal")
    private val BANK_SEGMENTS = setOf("teb", "ykb", "tfkb")

    /** Bilinen banka uygulaması. */
    fun isBank(pkg: String): Boolean {
        val p = pkg.lowercase()
        return BANK_PARTS.any { p.contains(it) } || p.split('.').any { it in BANK_SEGMENTS }
    }

    /** Banka OLABİLİR (geniş, eski kural): ekran yazısı ve görüntüsü kayda alınmaz. */
    fun isBankLike(pkg: String): Boolean {
        val p = pkg.lowercase()
        return isBank(p) || p.contains("bank") || p.contains("finans") || p.contains("vakif")
    }

    /** Hesap defterinin izlediği hesap: Enpara. */
    fun isEnpara(pkg: String): Boolean = pkg.lowercase().contains("enpara")

    /** Bu bildirim para hareketi olarak işlenir mi: bilinen banka, ya da banka olabilir + metni tutarıyla ayrışıyor. */
    fun isBankNotice(pkg: String, raw: String): Boolean {
        if (isBank(pkg)) return true
        if (!isBankLike(pkg)) return false
        val tx = BankParser.parse(raw)
        return tx.type != BankParser.Type.UNKNOWN && (tx.amount ?: 0.0) > 0.0
    }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9]+"), "_").take(30)

    /**
     * Bütün kaydı tek bir zip dosyasına koyar. [publicCopy]: bir kopyası Belgeler/Asistan/Debug'a da yazılsın mı
     * (otomatik yüklemede yazılmaz; klasörde en yeni 5 zip tutulur).
     */
    fun exportZip(ctx: Context, publicCopy: Boolean = true): File? {
        val out = File(ctx.cacheDir, "TagAsistan_kayit_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.zip")
        return try {
            ctx.cacheDir.listFiles { f -> f.name.startsWith("TagAsistan_kayit_") }?.forEach { it.delete() }
            val base = dir(ctx)
            ZipOutputStream(FileOutputStream(out)).use { zip ->
                // Ayarların özeti
                val p = Prefs(ctx)
                val info = buildString {
                    append("Co-Pilot ${BuildConfigInfo.version(ctx)}\n")
                    append("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n")
                    append("Martı paketi: ${p.martiPackage}\n")
                    append("Eşik (net TL/km): makul ${p.minNetPerKm} · kârlı ${p.goodNetPerKm} · yakıt ${p.fuelTlPerKm}/km (₺${p.fuelPrice}/L, ${p.consumption} L/100) · paket ${p.packageTlPerKm}/km · max yolcu km ${p.maxPickupKm}\n")
                    append("Paket: ${p.pkgSummary()}\nPaket geçmişi:\n${p.pkgHistory}\nYakıt alımları:\n${p.refuelHistory}\n")
                    append("Otomatik kabul: ${p.autoAccept} · rota: ${p.autoRoute} · başlat: sürücü · sıradaki işi kabul: ${p.autoAcceptQueued}\n")
                    // 17.12 kaydı: kurallar kayda girmediği için "neden kabul etmedi" incelemesi ayarları göremiyordu
                    append("Otomatik kabul kuralları: ${AutoAccept.describe(p.autoRules)} · bekleme ${p.acceptDelaySec} sn\n")
                    append(AutoReject.infoLine(p.autoReject, p.autoRejectMinRate, p.martiAcceptRate, p.martiAcceptRateAt,
                        System.currentTimeMillis(), p.missedSinceRate, p.rejectsSinceRate) + "\n")
                    append("Kabulde: ${when (p.acceptMode) { Prefs.ACCEPT_CALL -> "sadece ara"; Prefs.ACCEPT_NONE -> "hiçbiri"; else -> "mesaj, cevap yoksa ara" }} · yaklaşınca: mesaj → Adresteyim → cevap yoksa ara · cevap bekleme: ${p.arriveReplyWaitSec.toInt()} sn · yaklaşma eşiği: ${p.arriveMeters.toInt()} m · otomatik Adresteyim: ${p.autoArrive}\n")
                    append("Son paketler:\n${p.lastPackages}\n")
                }
                zip.putNextEntry(ZipEntry("bilgi.txt")); zip.write(info.toByteArray()); zip.closeEntry()
                base.walkTopDown().filter { it.isFile }.forEach { f ->
                    zip.putNextEntry(ZipEntry(f.relativeTo(base).path))
                    // 16.12 kaydı: eski sürümün yazdığı satırlar zip'e maskesiz giriyordu. Metin dosyaları güncel maskeyle
                    // yeniden maskelenip yazılır (telefondaki dosya değişmez). olaylar.txt büyük olabilir: satır satır.
                    if (f.name == "olaylar.txt") {
                        val cont = CallPrivacy.Continuation()
                        f.bufferedReader().useLines { ls -> ls.forEach { zip.write((remaskLine(it, cont) + "\n").toByteArray()) } }
                    } else if (f.extension.equals("txt", true)) zip.write(mask(f.readText()).toByteArray())
                    else f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            // Kolay paylaşmak için bir kopyası Belgeler/Asistan/Debug klasörüne de yazılır.
            if (publicCopy) {
                PublicFiles.save(ctx, PublicFiles.DEBUG, out.name, "application/zip") { o ->
                    out.inputStream().use { it.copyTo(o) }
                }
                PublicFiles.prune(ctx, PublicFiles.DEBUG, "TagAsistan_kayit_", 5)
            }
            out
        } catch (e: Throwable) {
            log(ctx, "ASISTAN", "zip hatası: ${e.message ?: e.javaClass.simpleName}")
            null
        }
    }

    fun sizeKb(ctx: Context): Long =
        dir(ctx).walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024

    fun shotCount(ctx: Context): Int =
        shotDir(ctx).listFiles()?.size ?: 0

    /** Yükleme kendi satırını yazar; sadece bu etiketler varsa "yeni kayıt yok" sayılır. */
    private val bookkeepingTags = setOf("KAYIT", "GÜNCELLEME")

    /** Saf: kayıt başındaki satırlarda yükleme/güncelleme dışında bir satır var mı. */
    fun hasMeaningful(lines: List<String>): Boolean = lines.any { l ->
        val tag = Regex("""^\[[^\]]*] \[([^\]]*)]""").find(l)?.groupValues?.get(1) ?: return@any l.isNotBlank()
        tag !in bookkeepingTags
    }

    /** Son yüklemeden (temizlemeden) beri yeni kayıt var mı (geliştirici modu, [DevMode]). */
    fun hasNew(ctx: Context): Boolean = try {
        val base = dir(ctx)
        val f = logFile(ctx)
        when {
            (treeDir(ctx).listFiles()?.isNotEmpty() == true) || (shotDir(ctx).listFiles()?.isNotEmpty() == true) -> true
            !f.exists() || f.length() == 0L -> base.walkTopDown().any { it.isFile && it != f }
            f.length() > 8192 -> true
            else -> hasMeaningful(f.readLines())
        }
    } catch (_: Exception) { false }

    /**
     * Olay kaydının son [maxBytes] baytının satırları. Kayıt sırasıyla aynı iş parçacığında okunur:
     * önceden yazılan satırlar da içindedir. [done] arka planda çağrılır.
     */
    fun tail(ctx: Context, maxBytes: Int = 300_000, done: (List<String>) -> Unit) {
        io.execute {
            val lines = try {
                val f = logFile(ctx)
                if (!f.exists()) emptyList() else java.io.RandomAccessFile(f, "r").use { r ->
                    val start = (r.length() - maxBytes).coerceAtLeast(0L)
                    r.seek(start)
                    val buf = ByteArray((r.length() - start).toInt())
                    r.readFully(buf)
                    val all = buf.decodeToString().lines()
                    if (start > 0) all.drop(1) else all   // yarım kalan ilk satır atılır
                }
            } catch (_: Exception) { emptyList() }
            try { done(lines) } catch (_: Exception) {}
        }
    }

    fun clear(ctx: Context) {
        dir(ctx).deleteRecursively()
        lastTextLine = null
        lastTreeAt.clear()
    }
}

object BuildConfigInfo {
    fun version(ctx: Context): String = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "v${pi.versionName}"
    } catch (_: Exception) { "?" }
}
