package com.hakan.tagasistan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (v0.9.61, 18:48): yolculuk bitince perdedeki durum düğmesi parmağın altında "Müsait ol"dan "Mola ver"e
 * döndü, 318 ms sonraki dokunuş Martı'yı Meşgul'e aldı.
 */
class Fix1712kTest {

    @Test fun degisimdenHemenSonrakiDokunusYutulur() {
        // 18:48:18.579 düğme değişti → 18:48:18.897 dokunuş (318 ms)
        assertTrue(ButtonSwap.swallow(now = 10_318L, changedAt = 10_000L))
    }

    @Test fun degisimAnindakiDokunusYutulur() {
        assertTrue(ButtonSwap.swallow(now = 10_000L, changedAt = 10_000L))
    }

    @Test fun korumaSuresiDolduktanSonraDokunusGecer() {
        assertFalse(ButtonSwap.swallow(now = 10_000L + ButtonSwap.GUARD_MS, changedAt = 10_000L))
        // 18:48:23.017 sürücü 4 sn sonra yeniden bastı: geçmeli
        assertFalse(ButtonSwap.swallow(now = 14_438L, changedAt = 10_000L))
    }

    @Test fun hicDegismediyseDokunusGecer() {
        assertFalse(ButtonSwap.swallow(now = 300L, changedAt = 0L))
    }

    @Test fun saatGeriGittiyseDokunusYutulmaz() {
        assertFalse(ButtonSwap.swallow(now = 9_000L, changedAt = 10_000L))
    }
}
