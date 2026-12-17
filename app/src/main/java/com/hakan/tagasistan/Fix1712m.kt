package com.hakan.tagasistan

/**
 * 17.12 akşam kaydı (v0.9.71 güncellemesi, 21:46). Saf karar parçaları (Android'e bağlı değil, birim testli); işi yapan
 * taraf [MartiAccessibilityService], [CoverNotices] ve [CoverGlass]'tır.
 */

/**
 * 17.12 kaydı (21:46:29 servis güncellemeyle yeniden başladı, 21:46:37 temizlik): Martı'nın durumu (Müsait / Meşgul),
 * son görülme anı ve Haritalar navigasyonunun son görülme anı yalnız bellekteydi. Güncellemeden sonra hepsi sıfırlandı;
 * temizlik 5 dk önce teklif gösteren Martı'yı "kapalı" sandı, Meşgul adımını atladı. Bu üç değer telefona yazılır ve
 * servis yeniden başlayınca [VALID_MS] içindeyse geri yüklenir. Yazma [SAVE_EVERY_MS]'de bir kısıtlanır (her ekran
 * olayında diske yazılmaz); durum değişimi hemen yazılır.
 */
object ServiceMemory {
    const val VALID_MS = 15 * 60_000L
    const val SAVE_EVERY_MS = 30_000L

    /** Kayıtlı durum: -1 bilinmiyor, 0 Meşgul, 1 Müsait. */
    fun encode(v: Boolean?): Int = when (v) { true -> 1; false -> 0; null -> -1 }
    fun decode(i: Int): Boolean? = when (i) { 1 -> true; 0 -> false; else -> null }

    /** [savedAt] anında yazılan değer şimdi geri yüklenir mi (çok eskiyse ya da ileri tarihliyse hayır). */
    fun fresh(savedAt: Long, now: Long): Boolean = savedAt > 0L && now - savedAt in 0..VALID_MS

    /** Durum geri yüklemesi: kayıt taze değilse bilinmiyor. */
    fun restoreAvailable(saved: Int, savedAt: Long, now: Long): Boolean? = if (fresh(savedAt, now)) decode(saved) else null

    /** Zaman damgası geri yüklemesi: taze değilse 0 (hiç görülmedi). */
    fun restoreAt(at: Long, now: Long): Long = if (fresh(at, now)) at else 0L

    /** Bir "son görülme" anı diske yazılsın mı (son yazımdan bu yana [SAVE_EVERY_MS] geçti). */
    fun shouldSave(lastSavedAt: Long, now: Long): Boolean = now - lastSavedAt !in 0 until SAVE_EVERY_MS
}

/**
 * 17.12 kaydı (21:39:10 "Gizli mod (sessiz): ... Havaleyle 265 lira geldi ... Yolcu havale yaptıysa nakit alma."):
 * Bitir hatırlatması gizli modda yalnız 8 sn'lik araç kartıydı; ödeme yöntemi Martı'da "Nakit" görünürken çift tahsilat
 * riski vardı. Para içeren hatırlatma (eşleşen havale ya da alınacak nakit) gizli modda da söylenir ([aloud]); parasız
 * hatırlatma gizli modda bildirim sesiyle duyurulur. Bitir'e asistan yine basmaz; ödeme kaydı / eşleştirme değişmez.
 */
object FinishSpeech {
    fun aloud(payMethod: String?, fare: Double?, bankAmount: Double?): Boolean {
        // Yalnız havale gelmişken (çift tahsilat riski) gizli modda da sesli; yalnız nakitte tutar söylenmez, ton yeter.
        return bankAmount != null && bankAmount > 0
    }
}
