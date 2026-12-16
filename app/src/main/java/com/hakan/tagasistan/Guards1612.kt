package com.hakan.tagasistan

/**
 * 16.12 (v0.9.42) ilk saha kayıtlarından (02:57, 03:27) çıkan kararlar. Hepsi saftır (Android'e dokunmaz) ve birim
 * testlidir; işi yapan taraf [MartiAccessibilityService]'tedir.
 */
object MapsPrivacy {
    /**
     * 16.12 kaydı (02:44–02:49): vardiya açık, iş yokken sürücü Haritalar'ı kendisi kullandı (ev adresi, arama geçmişi,
     * kendi rotası); ekran satırları, ağaç dökümü ve görüntü kayda girdi. İş yok ([phaseNone]) ve asistanın bir akışı
     * çalışmıyorken ([flowRunning]) Haritalar sürücünün kişisel kullanımıdır: kaydedilmez. Ekranın hafif okuması
     * (navigasyon işareti, eski rota işareti) sürer; yalnız seyrekleşir ([IDLE_SCAN_MS]).
     */
    fun personal(phaseNone: Boolean, flowRunning: Boolean): Boolean = phaseNone && !flowRunning

    /** İş yokken Haritalar'ın aynı pencere içindeki ekran değişiklikleri en çok bu sıklıkla okunur (iş varken 400 ms). */
    const val IDLE_SCAN_MS = 1500L
}

/**
 * 16.12 kaydı: iş iptal edilince (sürücü ya da yolcu) asistanın bu iş için açtığı Haritalar rotası açık kalıyordu.
 * İptalden sonra tek seferlik "Haritalar'ı temizle" akışı çalışır; şu durumlarda çalışmaz.
 */
object CancelCleanup {
    /**
     * null: temizlik çalışır; değilse atlanma sebebi (kayda yazılır).
     *  - [assistantRoute]: asistan bu iş için rota açtı (Yol Tarifi'ne asistan bastı / Martı'nın açtığı rota benimsendi).
     *    Bilinmiyorsa Haritalar'daki rota sürücünün kendi rotası olabilir: ASLA kapatılmaz.
     *  - [driverOwns]: rota sürücüye geçmişti ya da sürücü navigasyonu kendi kapattı (sonra kendi rotasını kurmuş olabilir).
     */
    fun skip(
        assistantRoute: Boolean, driverOwns: Boolean, inCall: Boolean, nextJob: Boolean,
        sleeping: Boolean, cleaning: Boolean, offer: Boolean = false,
    ): String? = when {
        !assistantRoute -> "bu iş için asistan rota açmadı"
        driverOwns -> "rota sende (kişisel rotan kapatılmaz)"
        nextJob -> "sırada yeni iş var"
        // 16.12 kaydı: iptalden hemen sonra gelen teklif / süren otomatik kabul varken Haritalar teklifin üstüne
        // açılıyordu; Martı arkada kalınca kabul düğmesi bulunamıyordu
        offer -> "ekranda teklif var"
        inCall -> "görüşme sürüyor"
        sleeping || cleaning -> "temizlik / uyku sürüyor"
        else -> null
    }

    /** İptal ekranı kapanıp Martı'nın boş ekranı otursun diye temizlik bu kadar sonra başlar. */
    const val DELAY_MS = 1500L
}

/**
 * 16.12 kaydı (02:43:01): Martı, sürücü ya da asistan basmadan Müsait'ten Meşgul'e düştü; kimse fark etmedi (teklif
 * gelmedi). Kısa ses + araç kartı ile haber verilir. Otomatik Müsait'e alma YOK (karar sürücünün).
 */
object BusyWatch {
    /** Sürücü bu kadar süre içinde Martı'ya dokunduysa Meşgul'e kendisi basmış sayılır. */
    const val TOUCH_MS = 15_000L
    /** Aynı uyarı en çok bu sıklıkla. */
    const val REPEAT_MS = 5 * 60_000L

    fun warn(
        busyByDriverAt: Long, shiftActive: Boolean, sleeping: Boolean, cleaning: Boolean,
        martiTouchAt: Long, lastWarnAt: Long, now: Long,
    ): Boolean = shiftActive && !sleeping && !cleaning && busyByDriverAt == 0L &&
        (martiTouchAt == 0L || now - martiTouchAt > TOUCH_MS) &&
        (lastWarnAt == 0L || now - lastWarnAt > REPEAT_MS)
}
