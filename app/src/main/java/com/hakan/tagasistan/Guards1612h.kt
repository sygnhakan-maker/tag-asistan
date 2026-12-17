package com.hakan.tagasistan

/**
 * 16.12 akşam kayıtları (20:58 ve 21:02, v0.9.48): selfie kırpma ekranının görüntüsü kayda girdi, temizlik Martı'nın
 * durumunu bilmeden geçti, perdeden durum değişikliği basış doğrulanmadan ilan edildi, Haritalar bildiriminde cadde adı
 * açık yazıldı, temizliğin küçük yanlış uyarıları. Android'e bağlı değil; kurallar birim testleriyle sınanır.
 */

/**
 * 16.12 kaydı (20:58:55): selfie çekildikten sonra Martı'nın "Kullan" (kırpma / onay) ekranının görüntüsü, yani
 * sürücünün yüzü kayda girdi. Selfie / araç fotoğrafı / kamera ekranlarında, kamera paketinde ve selfie (ya da araç
 * fotoğrafı) istendikten sonra [WINDOW_MS] boyunca Martı ekranının görüntüsü alınmaz. Ağaç dökümünde resim yok, sürer.
 */
object SelfieShot {
    /** Selfie / fotoğraf istendikten sonra Martı görüntüsü alınmayan süre. */
    const val WINDOW_MS = 90_000L

    /** Kamera uygulaması paketi mi (sistem kamerası, Samsung / Google kamera). */
    fun isCameraPackage(pkg: String?): Boolean = pkg != null && pkg.lowercase().contains("camera")

    /**
     * Görüntü alınmamalıysa nedeni, alınabilirse null. [photoScreen]: ekranda selfie / araç fotoğrafı / kamera / "Kullan"
     * onayı. [marti]: görüntü Martı'nın. [photoAt]: son selfie / fotoğraf isteğinin görüldüğü an (0: hiç).
     * [offer]: teklif ekranı (teklif nedenli istek ya da yazılar teklif olarak okundu). 16.12 incelemesi: 90 sn'lik pencere
     * selfie'den hemen sonra gelen ilk teklifin görüntüsünü de engelliyordu; teklif ekranında yüz yoktur, pencere ona uygulanmaz.
     */
    fun block(photoScreen: Boolean, cameraPkg: Boolean, marti: Boolean, photoAt: Long, now: Long, offer: Boolean = false): String? = when {
        cameraPkg -> "kamera ekranı"
        photoScreen -> "selfie / fotoğraf ekranı"
        offer -> null
        marti && photoAt > 0L && now - photoAt in 0 until WINDOW_MS -> "selfie istendi ${(now - photoAt) / 1000} sn önce"
        else -> null
    }
}

/**
 * 16.12 incelemesi: tam temizlikte Meşgul adımı koşulsuz çalışınca Martı kapalıyken (durum bilinmiyor) adım Martı'yı soğuk
 * açıyordu: açılış ekranı 8-12 sn, adım 5 sn; adım her seferinde düşüyor, Martı açık kalıyor, yanlış "Meşgul yapılamadı"
 * yazılıyordu. Selfie / araç fotoğrafı ekranında da (Martı sürücüyü zaten Meşgul'de tutar) adım ana ekranı bekleyip düşüyordu.
 */
object CleanBusy {
    /** Durum bilinmiyorken Martı bu süre içinde görüldüyse arkada çalışıyor sayılır (öne almak sıcak açılıştır). */
    const val SEEN_MS = 10 * 60_000L

    enum class Start {
        /** Martı önde: ekrandan okunur / Meşgul'e basılır. */
        READ,
        /** Martı öne alınır (Müsait ya da yakın zamanda görüldü). */
        BRING,
        /** Martı önde değil ve durum Meşgul (Martı'nın kendi bildirimi / ekrandan okundu): açılmaz, Meşgul sayılır. */
        SKIP_BUSY,
        /** Martı önde değil, durum bilinmiyor ve yakın zamanda görülmedi (büyük olasılıkla kapalı): açılmaz, durmaz. */
        SKIP_CLOSED,
    }

    /** Servis bu kadar yeniyse ve Martı hiç görülmediyse durum "bilinmiyor"dur, "kapalı" değil. */
    const val FRESH_SERVICE_MS = 60_000L

    /**
     * [martiSeenAt]: Martı penceresinin son görüldüğü an (0: bu servis oturumunda hiç). [serviceStartedAt]: servisin
     * bağlandığı an (0: bilinmiyor). [availableRestored]: durum bu oturumda görülmedi, önceki oturumdan geri yüklendi.
     */
    fun start(martiTop: Boolean, available: Boolean?, martiSeenAt: Long, now: Long, serviceStartedAt: Long = 0L,
              availableRestored: Boolean = false): Start = when {
        martiTop -> Start.READ
        available == true -> Start.BRING
        // 17.12 kaydı (v0.9.71 incelemesi): önceki oturumdan geri yüklenen Meşgul 15 dk'ya kadar eski olabilir
        // (servis kapalıyken sürücü Müsait'e geçmiş olabilir); SKIP_BUSY Martı'yı ekrana bakmadan durmaya zorluyordu.
        // Geri yüklenen Meşgul ekrandan doğrulanır: Martı öne alınır.
        available == false && availableRestored -> Start.BRING
        available == false -> Start.SKIP_BUSY
        martiSeenAt > 0L && now - martiSeenAt in 0..SEEN_MS -> Start.BRING
        // 17.12 kaydı (21:46:37, güncellemeden 8 sn sonra): servis yeni başladığı için Martı hiç görülmemişti,
        // temizlik Müsait duran Martı'yı "kapalı" sandı. Servis yeniyken Martı öne alınıp ekrandan okunur.
        martiSeenAt <= 0L && serviceStartedAt > 0L && now - serviceStartedAt in 0..FRESH_SERVICE_MS -> Start.BRING
        else -> Start.SKIP_CLOSED
    }
}

/**
 * 16.12 kaydı (20:58:43 ve 21:02:05): perdeden durum akışında "Müsait" / "Meşgul" adımı basıştan sonra ekrana bakmadan
 * bitiyor, "Tamam" adımı durumu koşulsuz yazıyordu. 20:58:43'te "Müsaitsin" denildi, bir saniye sonra Martı selfie
 * istedi (Müsait olunmamıştı); 21:02'de ekrandan okunmamış Meşgul, temizliğin Martı'yı durmaya zorlamasına yol açtı.
 * Artık adım ekranda hedef durum görülene (Müsait'te selfie / fotoğraf ekranı da) ya da [VERIFY_MS] dolana kadar sürer;
 * durum yalnız ekrandan okunan değerle yazılır, doğrulanamazsa öyle söylenir.
 */
object StatusConfirm {
    const val VERIFY_MS = 4_000L

    /** Basıştan sonraki ekran okumaları. [target]: true Müsait, false Meşgul. */
    class Watch(val target: Boolean) {
        /** Ekrandan son okunan durum (okunamadıysa null). */
        var seen: Boolean? = null; private set
        var photo = false; private set

        /**
         * Bir ekran okuması: [screen] = [MartiScreen.statusOf], [searching] = [MartiScreen.isSearching],
         * [photoScreen] = selfie / araç fotoğrafı / kamera ekranı. Adım bitti mi (hedef görüldü ya da fotoğraf ekranı).
         */
        fun feed(screen: Boolean?, searching: Boolean, photoScreen: Boolean): Boolean {
            if (photoScreen) photo = true
            val v = if (screen == true || searching) true else screen
            if (v != null) seen = v
            return photo || v == target
        }

        val confirmed: Boolean get() = !photo && seen == target
    }

    /** "Tamam" adımının sonucu: yazılacak durum, kayıt satırı, söylenecek (null: söylenmez). */
    data class Outcome(val available: Boolean?, val line: String, val speech: String?)

    fun outcome(w: Watch): Outcome {
        val label = if (w.target) "Müsait" else "Meşgul"
        return when {
            // Martı selfie / fotoğraf istedi: Martı bu sırada sürücüyü Meşgul'de tutar; "Müsaitsin" denmez. Selfie sürücünün,
            // sonra Martı'nın ana ekranından okunan durum ([MartiScreen.statusOf]) Müsait'i yakalar.
            w.photo -> Outcome(false, "Durum doğrulanamadı ($label): Martı selfie / fotoğraf istiyor, çekim sürücüde", null)
            w.confirmed -> Outcome(w.target, "Durum: $label (ekrandan doğrulandı)", if (w.target) "Müsaitsin." else "Meşgule geçildi.")
            w.seen != null -> Outcome(w.seen, "Durum doğrulanamadı ($label): ekranda ${if (w.seen == true) "Müsait" else "Meşgul"} görünüyor",
                "Durum doğrulanamadı.")
            else -> Outcome(null, "Durum doğrulanamadı ($label): Martı ekranı okunamadı", "Durum doğrulanamadı.")
        }
    }
}

/**
 * 16.12 kaydı (21:01:18): Haritalar bildiriminin başlığı (cadde adı = sürücünün konumu) kayda açık yazıldı. Haritalar
 * bildirimlerinde başlık / metin yerine yalnız türü yazılır (yalnız kayıt satırı; işleyiş aynı).
 */
object MapsNotifLog {
    fun line(title: String): String = when {
        title.contains("Navigasyon başlatılıyor", true) -> "navigasyon bildirimi (başlatılıyor)"
        title.contains("devam ettir", true) -> "navigasyon bildirimi (devam ettir)"
        title.isBlank() -> "navigasyon bildirimi (başlıksız)"
        else -> "navigasyon bildirimi"
    }
}

/**
 * 16.12 kaydı (20:58:17, 21:02:40): bildirim panelinde "Temizle"ye basıldıktan sonra yeniden okununca düğme bulundu ama
 * basılamadı (panel kapanırken düğme pasif / boyutsuz kalıyor); "silinebilir bildirim kaldı" diye yanlış uyarı yazıldı.
 * Bulunan düğme basılabilir değilse [RECHECK_MS] beklenip yeniden okunur; yine öyleyse temiz sayılır.
 */
object ShadeVerify {
    const val RECHECK_MS = 600L

    enum class Next { CLEAN, RECHECK, PRESS_AGAIN, LEFT }

    /** [found]: düğme bulundu; [live]: etkin ve ekranda boyutu var; [rechecked]: bekleyip yeniden okundu; [presses]: basış sayısı. */
    fun decide(found: Boolean, live: Boolean, rechecked: Boolean, presses: Int): Next = when {
        !found -> Next.CLEAN
        !live -> if (rechecked) Next.CLEAN else Next.RECHECK
        presses < 2 -> Next.PRESS_AGAIN
        else -> Next.LEFT
    }
}

/**
 * 16.12 kaydı (20:58:18.9 → 20:58:20.1): son uygulamalar "kart kalmadı" diye doğrulandıktan 1,2 sn sonra son kontrol
 * son uygulamaları yeniden açtı. Son [FRESH_MS] içinde doğrulandıysa son kontrolün son uygulamalar kısmı atlanır.
 */
object FinalRecents {
    const val FRESH_MS = 3_000L

    fun skip(verifiedAt: Long, now: Long): Boolean = verifiedAt > 0L && now - verifiedAt in 0..FRESH_MS
}

/** 16.12 kaydı (20:58:15): durmaya zorla hedefi kalmayınca "Durmaya zorla bitti: " boş yazılıyordu. */
object ForceStopLog {
    fun done(results: List<String>): String =
        "Durmaya zorla bitti: " + if (results.isEmpty()) "hedef yok (hepsi atlandı)" else results.joinToString(" · ")
}
