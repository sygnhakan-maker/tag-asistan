package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (akşam, sürücü bildirdi): Martı'nın "Arkadaşından aldığın kodu girip, yolculuğu başlatabilirsin." satırı
 * rozeti artırınca, üstündeki eski yazısız satır yüzünden "Yolcu yazısız bir şey gönderdi" deniyordu.
 */
class Fix1712mTest {
    // 19:13 ağacı: yazısız satır (19:11) Martı'nın satırının üstünde
    private val chat1913 = listOf(
        "A. B. (4.9 ★)", "Yolcuyu Ara",
        "Merhaba, yoldayım. Yaklaşık 17 dk içinde oradayım.\n18:53",
        "  19:11",
        "Sizi almama yaklaşık 350 metre kaldı.\n19:12",
        "Arkadaşından aldığın kodu girip, yolculuğu başlatabilirsin. 19:13",
        "Neredesiniz?", "👍", "Adrese geldim.", "Tamam", "opaklık katmanı",
    )

    @Test fun martiSatiriVeUstundekiYazisizSatirTaninir() {
        assertEquals(listOf("Arkadaşından aldığın kodu girip, yolculuğu başlatabilirsin. 19:13"), BlankRow.systemKeys(chat1913))
        assertEquals(setOf("19:11#0"), BlankRow.keysAboveSystem(chat1913))
        // Martı satırından sonra gelen yazısız satır üstte sayılmaz (gerçekten yeni olabilir)
        val sonra = chat1913.toMutableList().apply { add(6, "  19:14") }
        assertEquals(listOf("19:11#0", "19:14#0"), BlankRow.keys(sonra))
        assertEquals(setOf("19:11#0"), BlankRow.keysAboveSystem(sonra))
        // Martı satırı yoksa hiçbiri üstte değildir
        assertEquals(emptySet<String>(), BlankRow.keysAboveSystem(listOf("Yolcuyu Ara", "  19:11")))
        assertEquals(emptyList<String>(), BlankRow.systemKeys(listOf("Yolcuyu Ara", "  19:11", "Bekliyorum\n19:12")))
    }

    @Test fun martiSatiriRozetiAciklarsaUyariYok() {
        val since = 10_000L
        // Martı satırı bu okumada yeni, yazısız satır onun üstünde: uyarı verilmez
        assertTrue(BlankRow.systemExplains(aboveSystem = true, systemNewAt = 10_500L, since = since))
        // Yazısız satır Martı satırının altında (ondan yeni): uyarı verilir
        assertFalse(BlankRow.systemExplains(aboveSystem = false, systemNewAt = 10_500L, since = since))
        // Martı satırı eskiden görülmüş: rozeti o artırmadı, uyarı verilir
        assertFalse(BlankRow.systemExplains(aboveSystem = true, systemNewAt = 9_000L, since = since))
        assertFalse(BlankRow.systemExplains(aboveSystem = true, systemNewAt = 0L, since = since))
    }
}
