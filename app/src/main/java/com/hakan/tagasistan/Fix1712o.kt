package com.hakan.tagasistan

/**
 * 17.12 kayıtları (v0.9.71–0.9.73; 21:41:51, 21:47:12, 22:27:16) ve sürücü isteği. Saftır (Android'e dokunmaz) ve birim
 * testlidir; işi yapan taraf [MartiAccessibilityService]'tir. Kabul eşiği, ödeme / iptal ve Martı'daki durum değişmez.
 */

/**
 * İş yokken gelen teklif nerede gösterilir. v0.9.33'ten beri perde açık olsa da kapanıyor, teklif Martı'nın üstündeki
 * yan kartta çıkıyordu (21:41:50 perde açıldı → 21:41:51 "Teklif geldi, perde kapalı"; teklif kaçınca perde de geri
 * gelmedi). Artık perde açıkken gelen teklif perdede kalır; perde kapalıysa eskisi gibi Martı ekranı ve yan kart.
 */
object OfferPlace {
    /**
     * [coverShown]: teklif okunduğu an perde ekranda. [peeking]: sürücü perdeyi kısa süreliğine aralamış (kendiliğinden
     * geri gelecek); perde açık sayılır. Sürücü perdeyi Geri ile kaldırdıysa ikisi de false'tur: teklif yan karta gider.
     */
    fun onCover(coverShown: Boolean, peeking: Boolean): Boolean = coverShown || peeking
}
