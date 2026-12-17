package com.hakan.tagasistan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı 150505: Martı'nın canlılık selfie ekranında perde indi; güncellemeden sonra vardiya servisi konum
 * türsüz kaldı ve tür bir daha istenmedi.
 */
class Fix1712eTest {

    // ------------------------------------------------------------ canlılık selfie ekranı
    // 14:35:23.131 ve 14:35:31.042 ekran yazıları (kayıttan aynen)
    private val smile = listOf("Kimliğini Doğrulayalım", "1/1", "Gülümse", "Hareket algılandığında sonraki adıma geçilir.")
    private val shoot = listOf("Kimliğini Doğrulayalım", "1/1", "Kameraya düz bak", "Fotoğrafın çekiliyor")
    private val home = listOf("1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!", "Google Haritası", "Gümüş", "Ödüller",
        "Davet Et", "Meşgul", "Müsait", "TAG")

    @Test fun canlilikEkraniSelfieSayilir() {
        assertTrue(LivenessSelfie.isScreen(smile))
        assertTrue(LivenessSelfie.isScreen(shoot))
        assertTrue(LivenessSelfie.isScreen(listOf("Kameraya düz bak")))
        assertFalse(LivenessSelfie.isScreen(home))
        assertFalse(LivenessSelfie.isScreen(listOf("Gülümse")))   // tek başına sayılmaz
        assertFalse(MartiScreen.isSelfieRequest(smile))            // eski tanıma bu ekranı kaçırıyordu
    }

    @Test fun selfieSurerkenPerdeInmez() {
        val t0 = 1_000_000L
        // istek görüldü, ana ekran görülmedi, Martı önde: perde inmez
        assertTrue(LivenessSelfie.holdsCover(t0, 0L, true, t0 + 4_000))
        // 14:35:23 → 14:35:31 aralığı
        assertTrue(LivenessSelfie.holdsCover(t0, 0L, true, t0 + 12_000))
        // Martı ana ekranı görüldü (leftAt >= photoAt): perde inebilir
        assertFalse(LivenessSelfie.holdsCover(t0, t0 + 16_000, true, t0 + 16_500))
        // Martı önde değil: perde kuralı eskisi gibi
        assertFalse(LivenessSelfie.holdsCover(t0, 0L, false, t0 + 4_000))
        // 60 sn geçti
        assertFalse(LivenessSelfie.holdsCover(t0, 0L, true, t0 + LivenessSelfie.WINDOW_MS + 1))
        // istek yok
        assertFalse(LivenessSelfie.holdsCover(0L, 0L, true, t0))
    }

    // ------------------------------------------------------------ konum türü
    @Test fun konumTuruYenidenDenenir() {
        val t0 = 5_000_000L
        assertFalse(FgsLocation.shouldRetry(false, true, 0L, true, t0))          // tür zaten var
        assertFalse(FgsLocation.shouldRetry(true, false, 0L, true, t0))          // izin yok
        assertTrue(FgsLocation.shouldRetry(true, true, t0, true, t0 + 1))        // uygulama açıldı: hemen
        assertFalse(FgsLocation.shouldRetry(true, true, t0, false, t0 + 60_000)) // arka planda: 5 dk bekler
        assertTrue(FgsLocation.shouldRetry(true, true, t0, false, t0 + FgsLocation.RETRY_MS))
    }

    @Test fun gpsSessizligi() {
        val t0 = 9_000_000L
        assertFalse(FgsLocation.gpsSilent(false, t0, 0L, t0 + 10 * 60_000))
        assertFalse(FgsLocation.gpsSilent(true, t0, 0L, t0 + 60_000))
        assertTrue(FgsLocation.gpsSilent(true, t0, 0L, t0 + FgsLocation.SILENT_MS))
        // tür kaybından sonra konum geldiyse süre ondan sayılır
        assertFalse(FgsLocation.gpsSilent(true, t0, t0 + 100_000, t0 + 150_000))
        assertTrue(FgsLocation.gpsSilent(true, t0, t0 + 100_000, t0 + 100_000 + FgsLocation.SILENT_MS))
    }
}
