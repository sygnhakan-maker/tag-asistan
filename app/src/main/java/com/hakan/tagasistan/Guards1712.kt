package com.hakan.tagasistan

/**
 * 17.12 kaydı (00:33:52–00:38:38, v0.9.52): vardiya başında Müsait'e basıldı, Martı selfie istedi, selfie ekranı
 * çekim yapılmadan kapandı (geri düğmesi). Martı Meşgul'de kaldı; perde 0,3 sn sonra geri indi, ne yeniden hatırlatma
 * ne de "Meşgul'desin" uyarısı geldi (durum zaten false yazıldığı için BusyWatch'ın true→false geçişi hiç olmadı).
 *
 * Selfie / araç fotoğrafı isteği görüldükten sonra [WINDOW_MS] içinde, vardiya açık ve iş yokken Martı'nın ana ekranı
 * Meşgul okunursa (ve sürücü Meşgul'e kendi geçmediyse) "selfie yarım" sayılır. [CONFIRM_MS] sonra hâlâ Müsait
 * görülmediyse sesle + araç kartıyla + perde notuyla söylenir, [REPEAT_MS] arayla en çok [MAX_WARNS] kez. Asistan
 * selfie'ye de Müsait'e de basmaz: karar ve çekim sürücünün. Android'e bağlı değil; kurallar birim testleriyle sınanır.
 */
object SelfieAbort {
    /** Selfie isteğinden sonra Meşgul ana ekranın "selfie yarım" sayıldığı süre. */
    const val WINDOW_MS = 10 * 60_000L
    /** Meşgul görüldükten sonra ilk uyarıya kadar beklenen süre (Martı geçişte kısa süre Meşgul gösterebilir). */
    const val CONFIRM_MS = 5_000L
    /** Uyarılar arası süre. */
    const val REPEAT_MS = 120_000L
    const val MAX_WARNS = 3

    const val SPEECH = "Selfie tamamlanmadı, Martı'da Meşgul'sün. Müsait'e bas, selfie'yi sen çek."
    const val REPEAT_SPEECH = "Hâlâ Meşgul'desin, selfie bekliyor."
    const val CARD = "Selfie tamamlanmadı · Martı'da Meşgul'sün"
    const val NOTE = "Meşgul'desin · Müsait'e bas, selfie'yi sen çek"

    /**
     * Martı ana ekranı okundu: selfie yarım mı. [photoAt]: son selfie isteğinin görüldüğü an (0: yok; araç fotoğrafı sayılmaz, Müsait görülünce sıfırlanır).
     * [martiTouchAt] / [photoLeftAt]: bkz. [driverTouchedAfter]. [penaltyNote]: perdede Martı ceza notu var.
     * [home]: ana ekran, [status]: [MartiScreen.statusOf]. [busyByDriverAt] > 0: sürücü Meşgul'e kendi geçti.
     */
    fun aborted(
        photoAt: Long, home: Boolean, status: Boolean?, busyByDriverAt: Long,
        shiftRunning: Boolean, sleeping: Boolean, cleaning: Boolean, phaseNone: Boolean, now: Long,
        martiTouchAt: Long = 0L, photoLeftAt: Long = 0L, penaltyNote: Boolean = false,
    ): Boolean = shiftRunning && !sleeping && !cleaning && phaseNone && home && status == false &&
        busyByDriverAt == 0L && photoAt > 0L && now - photoAt in 0..WINDOW_MS &&
        // 17.12 inceleme kaydı: Martı Meşgul'e cezadan çektiyse neden selfie değil (MartiPenalty notu ezilmez)
        !penaltyNote &&
        // 17.12 inceleme kaydı: selfie ekranından ana ekrana dönüldükten sonra Martı'ya dokunulduysa Meşgul'e sürücü
        // kendi basmış sayılır ([BusyWatch.TOUCH_MS] gibi). Selfie'yi kapatan dokunuş ana ekrandan önce olduğu için sayılmaz.
        !driverTouchedAfter(martiTouchAt, photoLeftAt, now)

    /** Sürücü fotoğraf ekranından çıkıldıktan ([photoLeftAt]: ilk ana ekran okuması) sonra Martı'ya yakın zamanda dokundu mu. */
    fun driverTouchedAfter(martiTouchAt: Long, photoLeftAt: Long, now: Long): Boolean =
        photoLeftAt > 0L && martiTouchAt > photoLeftAt && now - martiTouchAt <= BusyWatch.TOUCH_MS

    /**
     * Fotoğraf ekranından sonraki ilk ana ekran anı. [photoAt]'tan sonra henüz ana ekran görülmediyse [now] yazılır;
     * fotoğraf ekranı yeniden görülürse ([photoAt] > [leftAt]) yeniden başlar.
     */
    fun leftAt(photoAt: Long, leftAt: Long, home: Boolean, now: Long): Long =
        if (photoAt > 0L && home && leftAt < photoAt) now else leftAt

    /** Yarım selfie [abortAt]'tan beri sürüyor: şimdi uyarı verilmeli mi ([warns]: verilen uyarı sayısı). */
    fun due(abortAt: Long, warns: Int, lastWarnAt: Long, now: Long): Boolean =
        abortAt > 0L && warns < MAX_WARNS && now - abortAt >= CONFIRM_MS &&
            (warns == 0 || now - lastWarnAt >= REPEAT_MS)

    /** Bu uyarıda söylenecek söz. */
    fun speech(warns: Int): String = if (warns == 0) SPEECH else REPEAT_SPEECH
}

/**
 * 17.12 kaydı (12:32:57–12:33:25): varış bacağında rota "uyuşmadı" sayıldı; yolcu araçtayken çalışan navigasyon önce
 * yeniden alma için, sonra "2. kez" diye kapatıldı. Uyarı gizli modda sessiz kaldı, araç kartı gitmedi ve ses
 * "Navigasyonu başlatmadım" dedi (oysa açık navigasyon kapatılmıştı).
 *
 * Kural: yolcu araçtayken ([drop]) çalışan navigasyon yalnız hedef kesin yanlışsa ([wrongDest]) ilkinde yeniden alınır,
 * ikincisinde kapatılır; aksi halde açık kalır, yalnız uyarılır. Navigasyon ekranı hedefi yazmadığı için ([RouteOwner])
 * çalışan navigasyonda "önceki adres" okunamaz; orada [wrongDest] kaba mesafe ölçütünden gelir
 * ([RouteCheck.grossOver]: Haritalar Martı'nın iki katından fazla). Önceki adres yalnız önizlemede yakalanır. Alış bacağında ilkinde yeniden alınır; ikincisinde
 * açık navigasyon yalnız hedef kesin yanlışsa kapatılır, aksi halde açık kalır ve uyarılır. Uyarı her durumda ses (gizli modda ton) + araç kartı ile verilir.
 */
object RouteMismatch {
    enum class Act {
        /** Rota kapatılıp Martı'dan yeniden alınır. */
        RETRY,
        /** Açık navigasyon kapatılır, sürücü uyarılır. */
        CLOSE_WARN,
        /** Navigasyon açık bırakılır, sürücü uyarılır. */
        KEEP_WARN,
        /** Navigasyon başlamamıştı (önizleme): sürücü uyarılır. */
        WARN,
    }

    fun act(drop: Boolean, navRunning: Boolean, wrongDest: Boolean, retried: Int): Act = when {
        drop && navRunning && !wrongDest -> Act.KEEP_WARN
        retried < 1 -> Act.RETRY
        // 17.12 kaydı (23:24:17): alışta 2. uyuşmazlıkta çalışan navigasyon kapatılıyor, sürücü navigasyonsuz kalıyordu
        // (rota doğruydu, iş iptalle bitti). Alışta da açık navigasyon yalnız hedef kesin yanlışsa kapatılır.
        navRunning && !wrongDest -> Act.KEEP_WARN
        navRunning -> Act.CLOSE_WARN
        else -> Act.WARN
    }

    fun speech(act: Act, why: String): String = "Dikkat. Rota Martı'yla uyuşmuyor. $why. " + when (act) {
        Act.CLOSE_WARN -> "Navigasyonu kapattım, kontrol et."
        Act.KEEP_WARN -> "Navigasyon açık, kontrol et."
        else -> "Navigasyonu başlatmadım, kontrol et."
    }

    const val CARD = "Rota Martı'yla uyuşmuyor · Haritalar'ı kontrol et"
}
