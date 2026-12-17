package com.hakan.tagasistan

/**
 * 17.12 kaydı (iş 13:05, alış 2 km, 27,5 dk sürdü). Haritalar'ın navigasyonu asistan Haritalar'ı öne aldıktan hemen
 * sonra aynı hedefin önizlemesine döndü, asistan fark etmedi; kalan mesafe okunamadığı için Adresteyim 60 sn sonra
 * körlemesine basıldı (son okunan 300 m / önizlemede 280 m, 6 dk sonra 2,9 km); "Yol tarifi açılmadı" gizli modda
 * sessiz kaldı; yolcunun yazısız öğeleri (sesli mesaj / konum) sürücüye hiç bildirilmedi.
 */

/**
 * Alış ya da varış navigasyonu asistanın açtığı rotada sürerken Haritalar sürücü kapatmadan önizlemeye (Başla düğmeli
 * ekran) döndü mü? Döndüyse sürücü BİR KEZ uyarılır ("Navigasyon durdu, Başla'ya bas"). Başla'ya asistan basmaz.
 */
object NavLost {
    /** Önizleme bu kadar süre kesintisiz önde kalmalı (rota akışının geçişleri ve anlık ekranlar sayılmaz). */
    const val HOLD_MS = 8_000L
    /** Sürücünün "Navigasyonu kapat" basışı son navigasyon okumasından en fazla bu kadar önce olabilir. */
    const val CLOSE_SLACK_MS = 2_000L

    /**
     * [active]: alışa (Adresteyim'den önce) ya da varışa gidiliyor. [manual]: rota sürücüde. [flowBusy]: bir akış
     * (rota, mesaj...) sürüyor. [awaitingStart]: önizleme zaten sürücüye bırakıldı ("Rota hazır, Başla'ya bas").
     * [routeAt]: bu bacakta asistanın rota açtığı an. [navSeenAt]: Haritalar'da navigasyonun en son görüldüğü an.
     * [previewSince]: önizlemenin kesintisiz önde olduğu an (0 = önizleme önde değil). [driverClosedAt]: sürücünün
     * "Navigasyonu kapat"a en son bastığı an. [warnedAt]: son uyarı.
     */
    fun warn(
        active: Boolean, manual: Boolean, flowBusy: Boolean, awaitingStart: Boolean, routeAt: Long, navSeenAt: Long,
        previewSince: Long, driverClosedAt: Long, warnedAt: Long, now: Long,
    ): Boolean =
        active && !manual && !flowBusy && !awaitingStart &&
            routeAt > 0L && navSeenAt > routeAt &&
            previewSince > 0L && previewSince >= navSeenAt && now - previewSince >= HOLD_MS &&
            !(driverClosedAt > 0L && driverClosedAt >= navSeenAt - CLOSE_SLACK_MS) &&
            warnedAt < navSeenAt

    /** Önizleme sayılan ekran: Başla düğmeli önizleme ya da aynı hedef için "En iyi rota bulunuyor" (hedef araması değil). */
    fun isPreview(v: MapsScreen.View): Boolean =
        v.kind == MapsScreen.Kind.PREVIEW || (v.kind == MapsScreen.Kind.SEARCHING && !v.search)

    const val SPEECH = "Dikkat. Navigasyon durdu. Haritalar'da Başla'ya bas."
    const val CARD = "Navigasyon durdu · Haritalar'da Başla'ya bas"
    const val STATUS = "Navigasyon durdu: Başla'ya sen bas"
}

/** Kalan mesafe uzun süre okunamayınca otomatik Adresteyim yerine sürücüye söylenecekler (bkz. [AutoCall.arriveBlind]). */
object ArriveBlind {
    const val SPEECH = "Mesafeyi okuyamıyorum. Varınca Adresteyim'e sen bas."
    const val CARD = "Mesafe okunamıyor · varınca Adresteyim'e sen bas"
    const val STATUS = "Mesafe okunamıyor: varınca Adresteyim'e sen bas"

    /** Alış rotası yeniden açıldığında Adresteyim çoktan gitmiş ve yolcu bu kadar uzaktaysa sürücü uyarılır. */
    const val FAR_KM = 0.3

    fun farAfterArrive(drop: Boolean, arrived: Boolean, km: Double?): Boolean =
        !drop && arrived && km != null && km > FAR_KM
}

/**
 * Martı sohbetinde yazısı olmayan, yalnız saat taşıyan satırlar ("  13:07"): yolcunun sesli mesajı ya da konumu
 * olabilir. Rozet arttı ama yazılı yeni yolcu satırı yoksa ve bu okumada yeni bir yazısız satır görüldüyse sürücüye
 * "Martı'da bak" denir. Rozet artışı yine "yolcu yazdı" sayılmaz (16.12 koruması).
 */
object BlankRow {
    private val timeOnly = Regex("""^\d{1,2}:\d{2}$""")

    /** Ekrandaki yazısız satırların anahtarları ("13:07#0", aynı dakikada ikincisi "13:07#1"). */
    fun keys(t: List<String>): List<String> {
        val from = t.indexOfFirst { it.trim().equals("Yolcuyu Ara", true) }
        if (from < 0) return emptyList()
        val n = HashMap<String, Int>()
        return t.drop(from + 1).map { it.trim { c -> c.isWhitespace() || c == '\u200B' || c == '\uFEFF' } }
            .filter { timeOnly.matches(it) }
            .map { s -> val i = n.getOrDefault(s, 0); n[s] = i + 1; "$s#$i" }
    }

    /**
     * 17.12 kaydı (akşam, sürücü bildirdi): Adresteyim'den sonra Martı sohbete kendi satırını yazar ("Arkadaşından aldığın
     * kodu girip, yolculuğu başlatabilirsin. 19:13"), rozet bununla artar. Sohbet o an ilk kez okunuyorsa daha eski bir
     * yazısız satır da "yeni" görünüyor, "Yolcu yazısız bir şey gönderdi" deniyordu. Ekranda Martı'nın satırının
     * ÜSTÜNDE kalan yazısız satırlar ondan eskidir; anahtarları burada döner.
     */
    fun keysAboveSystem(t: List<String>): Set<String> {
        val from = t.indexOfFirst { it.trim().equals("Yolcuyu Ara", true) }
        if (from < 0) return emptySet()
        val rows = t.drop(from + 1).map { it.trim { c -> c.isWhitespace() || c == '\u200B' || c == '\uFEFF' } }
        val lastSys = rows.indexOfLast { Chat.isSystemLine(it) }
        if (lastSys < 0) return emptySet()
        val n = HashMap<String, Int>()
        val out = HashSet<String>()
        rows.forEachIndexed { i, s ->
            if (!timeOnly.matches(s)) return@forEachIndexed
            val c = n.getOrDefault(s, 0); n[s] = c + 1
            if (i < lastSys) out.add("$s#$c")
        }
        return out
    }

    /** Ekrandaki Martı satırlarının anahtarları (yazı + saat; yenisi görülünce rozet artışı onunla açıklanır). */
    fun systemKeys(t: List<String>): List<String> {
        val from = t.indexOfFirst { it.trim().equals("Yolcuyu Ara", true) }
        if (from < 0) return emptyList()
        return t.drop(from + 1).map { it.trim() }.filter { Chat.isSystemLine(it) }
    }

    /**
     * Rozet artışını Martı'nın kendi satırı açıklıyor mu: yeni görülen yazısız satır Martı satırının üstündeyse
     * ([aboveSystem]) ve Martı'nın satırı da bu okumada yeni görüldüyse ([systemNewAt], eşik [since]) uyarı verilmez.
     */
    fun systemExplains(aboveSystem: Boolean, systemNewAt: Long, since: Long): Boolean =
        aboveSystem && systemNewAt > 0L && systemNewAt >= since

    /**
     * 17.12 kayıtları (17:14, 17:55, 19:12, 21:26, 21:50; sürücü: "yolcu yazısız bir şey gönderdi diyor, çözemedim"):
     * beş uyarının beşinde de rozet, yolcuya yaklaşma eşiğinin geçildiği saniyede arttı. Yazısız satırı yolcu değil,
     * sürücü yaklaşınca Martı kendisi ekliyor. Rozet adayı yaklaşma anına [NEAR_WINDOW_MS] kadar yakınsa uyarı verilmez.
     */
    fun nearExplains(candidateAt: Long, nearAt: Long): Boolean =
        candidateAt > 0L && nearAt > 0L && kotlin.math.abs(candidateAt - nearAt) <= NEAR_WINDOW_MS

    const val NEAR_WINDOW_MS = 30_000L

    /** Rozet adayı bulunamadı ([notFound]) ve bu okumada ([readStart]'tan sonra) yeni bir yazısız satır görüldü. */
    fun alert(notFound: Boolean, newAt: Long, readStart: Long): Boolean =
        notFound && newAt > 0L && newAt >= readStart

    /** Rozet artışından bu kadar önce görülen yazısız satır da aynı artışa sayılır (rozet ekrandan biraz geç güncellenir). */
    const val CANDIDATE_SLACK_MS = 5_000L

    /**
     * 17.12 kaydı (inceleme): yenilik okumanın başlangıcına göre ölçülüyordu. Aday bir sonraki okumaya kaldığında (LATER)
     * yazısız satır ilk okumada görülmüş oluyor, ikinci okumanın başlangıcından eski kaldığı için uyarı hiç verilmiyordu.
     * [alert]'e verilecek eşik: okumanın başlangıcı ile rozet adayının anından (payla) erken olanı.
     */
    fun since(readStart: Long, candidateAt: Long): Long =
        if (candidateAt > 0L) minOf(readStart, candidateAt - CANDIDATE_SLACK_MS) else readStart

    const val LINE = "(yazısız bir şey gönderdi: sesli mesaj ya da konum olabilir, Martı'da bak)"
    const val SPEECH = "Yolcu yazısız bir şey gönderdi. Martı'da bak."
    const val CARD = "Yolcu yazısız bir şey gönderdi (sesli mesaj / konum?) · Martı'da bak"
}

/** Ekran görüntüsünden okuma: perde açıkken görüntü perdeyi okur (17.12 13:18:12 ve 13:32:51), alınmaz. */
object OcrGuard {
    fun allowed(coverShown: Boolean): Boolean = !coverShown
}
