package com.hakan.tagasistan

/**
 * İki katmanlı yapı.
 *  - Çekirdek (her zaman): teklif değerlendirme ve sesli uyarı, GPS km, raporlar,
 *    yakıt ve paket takibi, istatistik, kayıt tutucu.
 *  - Kişisel eklenti (MARTI_AUTOMATION): Martı'da butonlara basan otomasyonlar
 *    (otomatik kabul, Yol Tarifi, Başla, Martı'yı öne getirme, yolcuyu arama, bildirimi açma).
 * Mağazada yayınlanacak sürümde MARTI_AUTOMATION = false yapılır.
 */
object Features {
    const val MARTI_AUTOMATION = true
}
