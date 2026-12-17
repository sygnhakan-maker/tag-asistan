package com.hakan.tagasistan

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** v0.9.67 perdedeki bildirimler: hangi bildirim gösterilir, aynı gönderen güncellenir, süresi dolan düşer. */
class CoverNoticesTest {
    @Before fun setUp() { CoverNotices.onChange = null; CoverNotices.clear() }
    @After fun tearDown() { CoverNotices.onChange = null; CoverNotices.clear() }

    private fun ok(pkg: String, title: String = "Ayşe", text: String = "Selam", ongoing: Boolean = false, summary: Boolean = false,
                   own: Boolean = false, marti: Boolean = false, maps: Boolean = false) =
        CoverNotices.accepts(pkg, title, text, ongoing, summary, own, marti, maps)

    @Test fun hangiBildirimlerGosterilir() {
        assertTrue(ok("com.whatsapp"))
        assertTrue(ok("com.enparabank.retail", "Para girişi", "400 TL"))
        assertTrue(ok("com.google.android.apps.messaging", "", "Kargonuz yola çıktı"))
        assertFalse("süren bildirim (navigasyon, müzik)", ok("com.spotify.music", ongoing = true))
        assertFalse("grup özeti", ok("com.whatsapp", summary = true))
        assertFalse("Martı (perdede zaten iş kartı / yazışma)", ok("com.martitech.driverapp", marti = true))
        assertFalse("Haritalar", ok("com.google.android.apps.maps", maps = true))
        assertFalse("asistanın kendi bildirimi", ok("com.hakan.tagasistan", own = true))
        assertFalse("arama ekranı", ok("com.samsung.android.incallui"))
        assertFalse("sistem arayüzü", ok("com.android.systemui"))
        assertFalse("boş bildirim", ok("com.whatsapp", "", " "))
    }

    @Test fun ayniGonderenGuncellenirIkiKaynakCiftlemez() {
        var changes = 0
        CoverNotices.onChange = { changes++ }
        assertTrue(CoverNotices.post("com.whatsapp", "Ayşe", "Selam", 1_000))
        // Aynı bildirim ikinci kaynaktan (dinleyici) geldi: çiftlenmez, perde yenilenmez
        assertFalse(CoverNotices.post("com.whatsapp", "Ayşe ", "Selam", 1_200))
        assertTrue(CoverNotices.post("com.whatsapp", "Ayşe", "Neredesin?", 2_000))
        assertTrue(CoverNotices.post("com.enparabank.retail", "Para girişi", "400 TL", 3_000))
        val l = CoverNotices.fresh(4_000)
        // en yeni başta; banka kartı başlıksız, yalnız özetle (Fix1712mTest)
        assertEquals(listOf("", "Ayşe"), l.map { it.title })
        assertEquals("Neredesin?", l[1].text)
        assertEquals(3, changes)
        CoverNotices.remove(CoverNotices.idOf("com.whatsapp", "ayşe"))
        assertEquals(1, CoverNotices.fresh(4_000).size)
        assertEquals(4, changes)
    }

    @Test fun suresiDolanDuserEnCokSekizTutulur() {
        repeat(12) { CoverNotices.post("com.whatsapp", "Kişi $it", "m", 1_000L + it) }
        assertEquals(CoverNotices.KEEP, CoverNotices.fresh(2_000).size)
        assertEquals("Kişi 11", CoverNotices.fresh(2_000).first().title)
        assertTrue(CoverNotices.fresh(1_000L + CoverNotices.TTL_MS + 100).isEmpty())
    }

    @Test fun adVeZaman() {
        assertEquals("Whatsapp", CoverNotices.nameFromPackage("com.whatsapp"))
        assertEquals("Enparabank", CoverNotices.nameFromPackage("com.enparabank.retail"))
        assertEquals("şimdi", CoverNotices.ago(1_000, 30_000))
        assertEquals("3 dk", CoverNotices.ago(0, 3 * 60_000L + 5))
        assertEquals("1 sa", CoverNotices.ago(0, 65 * 60_000L))
    }
}
