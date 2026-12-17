package com.hakan.tagasistan

/**
 * 17.12 kaydı (150505, 14:35:19–14:35:32): Martı'nın yeni canlılık selfie ekranı ("Kimliğini Doğrulayalım · Gülümse ·
 * Kameraya düz bak · Fotoğrafın çekiliyor") selfie sayılmadı; perde selfie kamerasının üstüne indi (v0.9.45 kuralı
 * bozuldu), sürücü perdeyi elle kaldırdı.
 *
 * İki kat koruma: (1) ekran yazıları selfie sayılır ([isScreen]); (2) selfie isteği görüldükten sonra [WINDOW_MS]
 * boyunca, Martı öndeyken ve Martı ana ekranı henüz görülmediyse perde inmez ([holdsCover]) — Martı ileride yine
 * tanınmayan bir çekim ekranı gösterirse de perde kameranın üstüne inmesin. Asistan hiçbir şeye basmaz.
 */
object LivenessSelfie {
    const val WINDOW_MS = 60_000L

    /** Martı canlılık (hareketli selfie) ekranı. "Gülümse" tek başına sayılmaz (başka yerde de geçebilir). */
    fun isScreen(t: List<String>): Boolean = t.any {
        it.contains("Kimliğini Doğrulayalım", true) ||
            it.contains("Hareket algılandığında sonraki adıma", true) ||
            it.contains("Fotoğrafın çekiliyor", true) ||
            it.trim().equals("Kameraya düz bak", true)
    }

    /**
     * Selfie sürüyor: perde inmesin. [photoAt]: son selfie isteği (0: yok). [leftAt]: selfie'den sonra ilk ana ekran
     * anı ([SelfieAbort.leftAt]); [photoAt]'tan önceyse ana ekran henüz görülmedi. [martiTop]: Martı önde.
     */
    fun holdsCover(photoAt: Long, leftAt: Long, martiTop: Boolean, now: Long): Boolean =
        martiTop && photoAt > 0L && leftAt < photoAt && now - photoAt in 0..WINDOW_MS
}

/**
 * 17.12 kayıtları (150505 14:35:05, 154658 15:44:40; 16.12 20:57 de): güncellemeden sonra vardiya servisi arka planda
 * sürdürülünce Android konum türüne izin vermedi ("Konumlu başlatılamadı"), servis yalnız SPECIAL_USE ile kaldı ve
 * konum türü vardiyanın kalanında bir daha istenmedi. Android 14+ arka planda konum türü olmayan servise konum
 * vermeyebilir (km / yaklaşma eşiği etkilenebilir).
 *
 * Kural: tür eksikse uygulama öne gelince hemen, aksi halde en çok [RETRY_MS] arayla yeniden denenir (perde açıkken
 * sistem izin verebilir). Sürücüye bir kez söylenir. Eksikken [SILENT_MS] boyunca konum gelmediyse kayda yazılır.
 */
object FgsLocation {
    const val RETRY_MS = 5 * 60_000L
    const val SILENT_MS = 2 * 60_000L
    const val CARD = "Konum kısıtlı: Co-Pilot'u bir kez aç"
    const val NOTIF = "Konum kısıtlı · uygulamayı bir kez aç"

    /** Konum türü yeniden denenmeli mi. [appOpened]: sürücü uygulamayı açtı (izin verilen an), bekleme yok. */
    fun shouldRetry(missing: Boolean, hasPermission: Boolean, lastTryAt: Long, appOpened: Boolean, now: Long): Boolean =
        missing && hasPermission && (appOpened || now - lastTryAt >= RETRY_MS)

    /** Tür eksikken konum [SILENT_MS] boyunca gelmedi mi ([lastFixAt]: son konum, [missingSince]: tür kaybı anı). */
    fun gpsSilent(missing: Boolean, missingSince: Long, lastFixAt: Long, now: Long): Boolean =
        missing && missingSince > 0L && now - maxOf(lastFixAt, missingSince) >= SILENT_MS
}
