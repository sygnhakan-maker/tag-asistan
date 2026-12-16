package com.hakan.tagasistan

/**
 * 16.12 12:20 kaydı (v0.9.44): vardiya başında Martı selfie istedi; kamera iki kez fotoğraf çekilmeden kapandı, akış
 * Martı ana ekranını başarı sayıp "Selfie tamam. Müsaitsin." dedi ve Müsait'e bastı, Martı selfie'yi yeniden açtı
 * (12:20:49, 12:21:02, 12:21:13). 13.12'de düzeltilen "akış hiçbir düğmeye basmadan geçti" hatasının geri gelmesi.
 * Buradaki kararlar saftır (Android'e dokunmaz) ve birim testlidir; işi yapan taraf [MartiAccessibilityService]'tedir.
 */
object SelfieProof {
    /** Martı'nın Kullan/kırpma ekranı ya da çekim sonrası onayı (Devam Et / Yolculuğa Hazırım / Yükle): fotoğraf var. */
    fun isEvidence(t: List<String>) = MartiScreen.isPhotoConfirm(t) || MartiScreen.isPhotoContinue(t)

    /**
     * Çekimden sonra Martı ilerledi mi ("Kullan", "Fotoğraf kontrolü", "Müsait" adımları). Ana ekran ve araç
     * fotoğrafı isteği yalnız fotoğraf çekildiyse ([photoTaken]) ilerleme sayılır; fotoğrafsız ana ekran başarı değildir.
     */
    fun advanced(t: List<String>, photoTaken: Boolean): Boolean =
        MartiScreen.isPhotoContinue(t) || (photoTaken && (MartiScreen.isHome(t) || MartiScreen.isCarPhotoRequest(t)))

    /** Kamera fotoğraf çekilmeden kapandı mı: kamera yok, Martı önde, deklanşöre basılmadı ve onay ekranı görülmedi. */
    fun cameraLost(cameraUp: Boolean, martiTop: Boolean, photoTaken: Boolean, martiTexts: List<String>): Boolean =
        !cameraUp && martiTop && !photoTaken && !isEvidence(martiTexts)

    enum class Lost { REOPEN, GIVE_UP }

    /**
     * Kamera fotoğrafsız kapanınca: selfie'de bir kez "Fotoğraf Çek"e yeniden basılır (Martı'da düğme varsa);
     * ikincisinde ya da düğme yoksa akış bırakılır. Araç fotoğrafını sürücü yönettiği için yeniden açılmaz.
     */
    fun onLost(car: Boolean, reopensUsed: Int, canShoot: Boolean): Lost =
        if (!car && reopensUsed < 1 && canShoot) Lost.REOPEN else Lost.GIVE_UP

    fun lostNote(step: String, sinceSwitchMs: Long?, top: String?): String =
        "Kamera fotoğrafsız kapandı ($step, " +
            (sinceSwitchMs?.let { "geçişten $it ms sonra" } ?: "geçiş yok") + ", üstte ${top ?: "okunamadı"})"

    /** "Ön kamera" / "Arka kamera" adımı bitti mi: kamera açık olmalı; yön okunamıyorsa eskisi gibi geçilir. */
    fun facingDone(cameraUp: Boolean, facing: Boolean?, wantFront: Boolean): Boolean =
        cameraUp && (facing == null || facing == wantFront)

    /** Döngü freninde sayılan başarısız (fotoğrafsız) selfie akışı mı. Sürücünün kendi isteği sayılmaz. */
    fun countsAsFail(car: Boolean, photoSeen: Boolean, why: String): Boolean =
        !car && !photoSeen && why != WHY_DRIVER

    const val WHY_DRIVER = "sen istedin"
}

/**
 * Döngü freni: [WINDOW_MS] içinde [MAX_FAILS] başarısız selfie akışından sonra otomatik selfie durur, sürücüye
 * "Selfie'yi kendin çek" denir. Fren Martı'da Müsait okununca (selfie sürücü tarafından tamamlandı) kalkar.
 */
object SelfieLoop {
    const val WINDOW_MS = 10 * 60_000L
    const val MAX_FAILS = 2
    const val SPEECH = "Selfie iki kez olmadı. Selfie'yi kendin çek."
    const val CARD = "Selfie'yi kendin çek · otomatik selfie iki kez olmadı"
    const val NOTE = "Selfie'yi kendin çek"

    /** Pencere dışına düşenler atılır, [now] eklenir. */
    fun add(fails: List<Long>, now: Long): List<Long> = fails.filter { now - it in 0 until WINDOW_MS } + now

    fun brake(fails: List<Long>, now: Long): Boolean = fails.count { now - it in 0 until WINDOW_MS } >= MAX_FAILS

    // 16.12 kaydı: fren süresizdi, 10 dk pencereden sonra da kalıyor, sonraki vardiyaya taşınıyordu
    const val BRAKE_MS = 30 * 60_000L

    /** Fren [BRAKE_MS] sonra kendiliğinden kalkar ([brakeAt] 0: fren yok). */
    fun brakeExpired(brakeAt: Long, now: Long): Boolean = brakeAt > 0L && now - brakeAt >= BRAKE_MS
}

/**
 * "Selfie tamam" yalnız Martı selfie'yi kabul ettiyse: Yolculuğa Hazırım'dan sonra ana ekran [SETTLE_MS] boyunca
 * kesintisiz kaldı ve selfie penceresi geri açılmadı. Müsait yalnız ekrandan okununca ("Yolcu aranıyor") yazılır.
 */
object SelfieAccept {
    const val SETTLE_MS = 3000L

    /** Selfie penceresi (ya da kamera) geri açıldı: Martı fotoğrafı kabul etmedi. */
    fun rejected(t: List<String>): Boolean =
        !MartiScreen.isHome(t) && (MartiScreen.isSelfieRequest(t) || MartiScreen.isCamera(t))

    /** Durum yalnız ekrandan Müsait okununca Müsait sayılır. */
    fun available(status: Boolean?): Boolean = status == true

    fun speech(car: Boolean, status: Boolean?): String =
        (if (car) "Araç fotoğrafı tamam." else "Selfie tamam.") + if (available(status)) " Müsaitsin." else ""

    // 16.12 kaydı: Müsait'e basıldıktan sonra "Müsait okundu" adımı akışı 8 sn açık tuttu; o sürede gelen teklif tam
    // perdede göründü, teklif takibi ve kuyruk bekledi. Doğrulama artık akış bittikten sonra ayrı, gecikmeli yoklamadır.
    const val VERIFY_EVERY_MS = 1500L
    const val VERIFY_TRIES = 6

    enum class Verify { WAIT, AVAILABLE, REJECTED, UNREAD }

    /** Akış sonrası [attempt]. yoklama (1'den başlar): Müsait okundu mu, selfie penceresi geri mi açıldı, beklenecek mi. */
    fun verify(car: Boolean, t: List<String>, attempt: Int): Verify = when {
        !car && rejected(t) -> Verify.REJECTED
        available(MartiScreen.statusOf(t)) -> Verify.AVAILABLE
        attempt >= VERIFY_TRIES -> Verify.UNREAD
        else -> Verify.WAIT
    }
}

/** Fotoğraf akışında perde: kameranın üstünde tam perde gösterilmez, yalnız selfie katmanı (ortası şeffaf). */
object SelfieCover {
    fun blocksFullCover(photoRunning: Boolean, topIsCamera: Boolean, selfieLayerOpen: Boolean): Boolean =
        photoRunning && topIsCamera && !selfieLayerOpen

    fun kind(selfieLayerOpen: Boolean): String = if (selfieLayerOpen) "selfie katmanı" else "tam perde"

    /** Akış sırasında Geri'ye basıldıysa perde kaldırma yalnız akış süresince geçerli: akış bitince kalkar. */
    fun endPeek(peekForPhoto: Boolean, photoRunning: Boolean): Boolean = peekForPhoto && !photoRunning

    /**
     * 16.12 kaydı: Geri'ye selfie akışından 0,2 sn önce basıldı, 12 saatlik kaldırma sürdü ve yeni akışta selfie katmanı
     * hiç görünmedi. Yeni (yeniden açma olmayan) fotoğraf akışı başlarken süren kaldırma biter.
     */
    fun clearPeekOnStart(peekActive: Boolean, reopen: Boolean): Boolean = peekActive && !reopen
}
