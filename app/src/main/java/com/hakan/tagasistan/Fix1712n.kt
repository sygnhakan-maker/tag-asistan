package com.hakan.tagasistan

/**
 * 17.12 gece kaydı (21:46–22:42, v0.9.71→v0.9.73). Saf karar parçaları (Android'e bağlı değil, birim testli); işi yapan
 * taraf [MartiAccessibilityService], [JobQueue] ve [FinishRemind]'dir.
 */

/**
 * 17.12 kaydı (22:29:42 perdeden "Mola ver"): Martı ana ekranı (Meşgul | Müsait | Yolcu aranıyor) görünürken durum
 * akışının "Ana ekran" adımı üç kez tekrarlayıp düştü. Martı penceresi o an kayıyordu ([516,80,1522,2260]); adım yalnız
 * en üstteki Martı penceresinin yazısına bakıyordu ve ana ekranı görmeyince Geri'ye basıyordu (Martı arkaya düştü,
 * 22:31:44 "Uygulamayı açık tutmalısın!"). Hata gizli modda sessiz söylendi; sürücü Müsait kaldı, teklif kaçtı.
 */
object StatusFlow {
    /** Meşgul (mola) başarısız olursa bir kez yeniden denenmeden önce beklenen süre. */
    const val BUSY_RETRY_MS = 5000L

    /** Ana ekran (ya da durumu okunabilen "Değerlendirilmemiş" kartı) Martı pencerelerinden birinde görünüyor mu. */
    fun homeSeen(windows: List<List<String>>): Boolean =
        windows.any { MartiScreen.isHome(it) || MartiScreen.statusOf(it) != null }

    /** Adım düşünce yeniden deneme: Müsait ana ekran gelince (eski davranış), Meşgul [BUSY_RETRY_MS] sonra; ikisi de bir kez. */
    fun busyRetry(target: Boolean, retry: Boolean): Boolean = !target && !retry

    /** Sürücünün kendi istediği durum değişikliği başarısızsa söz gizli modda da sesli ([Speaker.say] always). */
    fun failSpeech(label: String): String = "$label düğmesine basamadım. Martı'yı gösteriyorum, kendin bas."
}

/**
 * 17.12 kaydı (22:27:24 Yol Tarifi → 22:27:32 "Tekrar Rota Al! / Yolcunun lokasyonu değişti!" → "Zaten sırada:
 * rota(konum değişti)"): çalışan rota(kabul) yol tarifine konum değişmeden ÖNCE basmıştı; yeni konuma rota alınmadı,
 * Haritalar eski noktaya giden 1,8 km'lik rotayı "doğrulandı" saydı. Konum değişikliği rotası ayrı iştir ([JobQueue.add]).
 */
object Reroute {
    const val WHY = "konum değişti"
    fun isReroute(t: JobQueue.Task) = t.kind == JobQueue.Kind.ROUTE && t.why == WHY
}

/**
 * 17.12 kaydı (İŞ-2, 22:27:43 "adres yanlış" → 22:27:52 "iptal"): ilk cevap sıraya girdikten sonra yolcu yeniden yazdı,
 * bayat cevap yine 22:28:01'de gitti, ardından iptal cevabı ve 22:28:20 "Mesajınızı aldım." (20 sn'de 4 otomatik mesaj).
 * Otomatik mesaj "Gönder"den hemen önce yeniden denetlenir; atlanacaksa sebebi döner (gönderilecekse null).
 */
object StaleMsg {
    /**
     * [newerReplyQueued]: sırada bu görevden sonra oluşturulmuş otomatik cevap var. [cancelAskedAt]: bu işte yolcunun
     * iptal istediği an (0: istemedi). [isCancelReply]: bu mesaj iptal talimatının kendisi.
     */
    fun skipWhy(why: String, byDriver: Boolean, createdAt: Long, newerReplyQueued: Boolean,
                cancelAskedAt: Long, isCancelReply: Boolean): String? {
        if (byDriver) return null
        return when (why) {
            "cevap" -> when {
                // 17.12 kaydı (inceleme): iptal talimatı, sonradan kurulan bir cevap yüzünden atlanıp yolcuya hiçbir şey
                // gitmeyebiliyordu (o cevap da "yolcu iptal istiyor" diye atlanıyordu). İptal talimatı hiç bayat sayılmaz.
                isCancelReply -> null
                newerReplyQueued -> "yolcu bu arada yeniden yazdı, sıradaki yeni cevap gidecek"
                cancelAskedAt > 0L && !isCancelReply -> "yolcu iptal istiyor"
                else -> null
            }
            // Kabul mesajı süreyi de verir: yalnız yolcu iptal istediyse atlanır (başka yazdıysa süre yine gerekir)
            "kabul" -> if (cancelAskedAt > 0L) "yolcu iptal istiyor" else null
            else -> null
        }
    }
}

/**
 * 17.12 kaydı (22:27:38–22:28:33, 55 sn'de 13 uygulama geçişi, ardından navigasyon önizlemeye düştü): her akışın sonundaki
 * Toparla, sırada sohbet oku / mesaj / arama / Adresteyim beklerken Haritalar'ı öne alıyor ve sohbeti kapatıyordu; bir
 * sonraki iş Martı'yı hemen geri getiriyordu. Toparla sıra boşalınca bir kez yapılır.
 */
object TidyDefer {
    private val MARTI_JOBS = setOf(JobQueue.Kind.MSG, JobQueue.Kind.CHAT_READ, JobQueue.Kind.CALL, JobQueue.Kind.ARRIVE)
    private val CHAT_JOBS = setOf(JobQueue.Kind.MSG, JobQueue.Kind.CHAT_READ)

    /** Haritalar'a dönüşü erteleyen ilk bekleyen iş (yoksa null). [wanted]: iş hâlâ gerekli mi. */
    fun frontBlocker(pending: List<JobQueue.Task>, wanted: (JobQueue.Task) -> Boolean): JobQueue.Task? =
        pending.firstOrNull { it.kind in MARTI_JOBS && wanted(it) }

    /** Sohbeti kapatmayı erteleyen ilk bekleyen iş (sohbeti yeniden açacak olan). */
    fun chatBlocker(pending: List<JobQueue.Task>, wanted: (JobQueue.Task) -> Boolean): JobQueue.Task? =
        pending.firstOrNull { it.kind in CHAT_JOBS && wanted(it) }
}

/**
 * 17.12 kaydı (22:28:12): yolcu mesajı bildirimden okundu, rozet arttı, sohbet yine okundu (22:28:24–32), yeni bir şey
 * çıkmadı; Martı ile Haritalar arasında gidip gelindi. Rozetteki artış son [WINDOW_MS]'de bildirimden okunan mesajlarla
 * açıklanıyorsa sohbet okunmaz.
 */
object BadgeNotif {
    const val WINDOW_MS = 10_000L

    fun explained(rise: Int, notifReadAt: List<Long>, now: Long): Boolean =
        rise > 0 && notifReadAt.count { now - it in 0..WINDOW_MS } >= rise
}

/**
 * 17.12 kaydı (inceleme): bekleyen otomatik cevaplar, yeni cevabın hangi yolcu mesajına ait olduğuna bakılmadan
 * siliniyordu ve bayatlık sıraya giriş anına (createdAt) göre ölçülüyordu. Gemini'nin geç gelen eski cevabı, yolcunun
 * daha yeni sorusunun cevabını (ya da iptal talimatını) silebiliyordu. Sıra artık yolcu mesajının anına ([JobQueue.Task.askedAt]) göredir.
 */
object ReplyOrder {
    fun isAuto(t: JobQueue.Task) = t.kind == JobQueue.Kind.MSG && t.why == "cevap" && !t.byDriver
    fun askedOf(t: JobQueue.Task) = if (t.askedAt > 0L) t.askedAt else t.createdAt
    fun isCancel(t: JobQueue.Task) = t.text == Chat.CANCEL_REPLY

    /** [drop]: silinecek bekleyen cevaplar; [add]: yeni cevap sıraya girsin mi; [why]: girmeyecekse sebebi. */
    class Plan(val drop: List<JobQueue.Task>, val add: Boolean, val why: String?)

    /**
     * Yeni otomatik cevap ([text], yolcu mesajının anı [askedAt]) için karar. [running]: çalışan iş (silinmez, yalnız
     * "daha yeni cevap var mı" kararına katılır). [cancelAsked]: yolcu bu işte iptal istedi.
     */
    fun plan(pending: List<JobQueue.Task>, running: JobQueue.Task?, text: String, askedAt: Long, cancelAsked: Boolean): Plan {
        val autos = pending.filter { isAuto(it) }
        // İptal talimatı: bekleyen iptal dışı cevaplar zaten atlanacaktı ([StaleMsg]); silinir, talimat girer
        if (text == Chat.CANCEL_REPLY) return Plan(autos.filter { !isCancel(it) }, true, null)
        // İptal istendiyse iptal dışı cevap sıraya girmez, bekleyen iptal talimatına dokunmaz
        if (cancelAsked) return Plan(emptyList(), false, "yolcu iptal istiyor")
        val newer = (autos + listOfNotNull(running?.takeIf { isAuto(it) })).any { askedOf(it) > askedAt }
        if (newer) return Plan(emptyList(), false, "yolcunun daha yeni mesajının cevabı sırada")
        return Plan(autos.filter { !isCancel(it) && askedOf(it) < askedAt }, true, null)
    }

    /** Çalışan [t] için: sırada daha yeni bir yolcu mesajının cevabı bekliyor mu (iptal talimatı için hep false). */
    fun newerQueued(t: JobQueue.Task, pending: List<JobQueue.Task>): Boolean =
        !isCancel(t) && pending.any { isAuto(it) && askedOf(it) > askedOf(t) }
}
