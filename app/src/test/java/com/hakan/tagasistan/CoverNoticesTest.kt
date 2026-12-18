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
        assertTrue(CoverNotices.post("com.whatsapp", "Ayşe", "Neredesin?", 5_000))
        assertTrue(CoverNotices.post("com.enparabank.retail", "Para girişi", "400 TL", 6_000))
        val l = CoverNotices.fresh(7_000)
        // en yeni başta; banka kartı başlıksız, yalnız özetle (Fix1712mTest)
        assertEquals(listOf("", "Ayşe"), l.map { it.title })
        assertEquals("Neredesin?", l[1].text)
        assertEquals(3, changes)
        CoverNotices.remove(CoverNotices.idOf("com.whatsapp", "ayşe"))
        assertEquals(1, CoverNotices.fresh(7_000).size)
        assertEquals(4, changes)
    }

    @Test fun suresiDolanDuserEnCokSekizUygulamaTutulur() {
        repeat(12) { CoverNotices.post("com.app$it", "Kişi $it", "m", 1_000L + it) }
        assertEquals(CoverNotices.KEEP, CoverNotices.groups(2_000).size)
        assertEquals("com.app11", CoverNotices.groups(2_000).first().pkg)
        assertTrue(CoverNotices.groups(1_000L + CoverNotices.TTL_MS + 100).isEmpty())
        assertTrue(CoverNotices.fresh(1_000L + CoverNotices.TTL_MS + 100).isEmpty())
    }

    // ------------------------------------------------------------ v0.9.85 uygulama başına tek satır

    /** 18.12 kaydı: her şarkı değişimi yeni kart açıyordu. Aynı uygulama tek satır, sayı artar, zaman sonuncununki. */
    @Test fun uygulamaBasinaTekSatir() {
        val m = "com.google.android.apps.youtube.music"
        CoverNotices.post(m, "Şarkı 1", "Sanatçı", 10_000)
        CoverNotices.post(m, "Şarkı 2", "Sanatçı", 70_000)
        CoverNotices.post(m, "Şarkı 3", "Sanatçı", 130_000)
        CoverNotices.post(m, "Şarkı 4", "Sanatçı", 190_000)
        CoverNotices.post("com.whatsapp", "Ayşe", "Selam", 200_000)
        val g = CoverNotices.groups(210_000)
        assertEquals(listOf("com.whatsapp", m), g.map { it.pkg })
        assertEquals(listOf(1, 4), g.map { it.count })
        assertEquals(190_000L, g[1].at)
        assertEquals("Şarkı 4", g[1].title)
        // Aynı sohbetten yeni mesaj: yeni satır değil, sayı artar ve satır başa geçer
        CoverNotices.post(m, "Şarkı 4", "Başka sanatçı", 260_000)
        assertEquals(m to 5, CoverNotices.groups(270_000).first().let { it.pkg to it.count })
    }

    /** İki kaynak ya da mesaj + özet çifti 0,5-1,5 sn arayla gelir: tek bildirim sayılır. */
    @Test fun kisaAraylaGelenCiftTekSayilir() {
        CoverNotices.post("com.whatsapp", "Ayşe", "Selam", 10_000)
        assertTrue("içerik güncellenir", CoverNotices.post("com.whatsapp", "Ayşe (2 mesaj)", "Selam", 10_600))
        CoverNotices.post("com.whatsapp", "WhatsApp", "2 sohbetten 3 mesaj", 11_400)
        assertEquals(1, CoverNotices.groups(12_000).single().count)
        // Süre geçince gelen yeni bildirim sayılır
        CoverNotices.post("com.whatsapp", "Mehmet", "Orada mısın", 11_400 + CoverNotices.PAIR_MS + 1)
        assertEquals(2, CoverNotices.groups(20_000).single().count)
        // Başka uygulamanın bildirimi çift sayılmaz (kendi satırı)
        CoverNotices.post("org.telegram.messenger", "Ali", "Selam", 11_400 + CoverNotices.PAIR_MS + 300)
        assertEquals(listOf(1, 2), CoverNotices.groups(20_000).map { it.count })
    }

    @Test fun silinenBildirimSayiyiDusururSatiraDokununcaUygulamaKalkar() {
        CoverNotices.post("com.whatsapp", "Ayşe", "Selam", 10_000)
        CoverNotices.post("com.whatsapp", "Mehmet", "Selam", 20_000)
        CoverNotices.post("com.whatsapp", "Ali", "Selam", 30_000)
        CoverNotices.remove(CoverNotices.idOf("com.whatsapp", "Mehmet"))
        assertEquals(2, CoverNotices.groups(40_000).single().count)
        var changes = 0
        CoverNotices.onChange = { changes++ }
        CoverNotices.removePkg("com.whatsapp")
        assertTrue(CoverNotices.groups(40_000).isEmpty())
        CoverNotices.removePkg("com.whatsapp")
        assertEquals(1, changes)
    }

    /** Medya oynatıcı (çalan şarkı) perdeye alınmaz: kategori, MediaStyle şablonu ya da medya oturumu. */
    @Test fun medyaOynaticiSayilmaz() {
        assertTrue(CoverNotices.isMedia("transport", null, false))
        assertTrue(CoverNotices.isMedia(null, "android.app.Notification\$MediaStyle", false))
        assertTrue(CoverNotices.isMedia(null, "android.app.Notification\$DecoratedMediaCustomViewStyle", false))
        assertTrue(CoverNotices.isMedia(null, null, true))
        assertFalse(CoverNotices.isMedia("msg", "android.app.Notification\$MessagingStyle", false))
        assertFalse(CoverNotices.isMedia(null, null, false))
        assertFalse(CoverNotices.accepts("com.google.android.apps.youtube.music", "Şarkı", "Sanatçı", false, false,
            own = false, marti = false, maps = false, media = true))
        assertTrue(ok("com.google.android.apps.youtube.music", "Yeni albüm", "Dinlemeye başla"))
    }

    private fun g(pkg: String, count: Int, at: Long, priority: Boolean = false) = CoverNotices.Group(pkg, count, at, "", "", priority)

    /** Görünen satır sınırı: beklerken 2 uygulama + özet, teklifte ve iş sürerken 1, yolcu araçtayken yalnız sayaç. */
    @Test fun gorunenSatirSiniri() {
        val all = listOf(g("a", 4, 400), g("b", 3, 300), g("c", 1, 200), g("d", 1, 100))
        val w = CoverNotices.plan(all, CoverNotices.Phase.WAIT)
        assertEquals(listOf("a", "b"), w.rows.map { it.pkg })
        assertEquals("+2 bildirim daha · 2 uygulama", w.more)
        assertEquals("", w.quiet)
        val j = CoverNotices.plan(all, CoverNotices.Phase.JOB)
        assertEquals(listOf("a"), j.rows.map { it.pkg })
        assertEquals("+5 bildirim daha · 3 uygulama", j.more)
        assertEquals(listOf("a"), CoverNotices.plan(all, CoverNotices.Phase.OFFER).rows.map { it.pkg })
        val c = CoverNotices.plan(all, CoverNotices.Phase.IN_CAR)
        assertTrue(c.rows.isEmpty())
        assertEquals("Bildirimler sessizde · 9 bekliyor", c.quiet)
        assertEquals("", c.more)
        // Sığanlar için özet satırı çıkmaz; boş liste boş plan
        assertEquals("", CoverNotices.plan(all.take(2), CoverNotices.Phase.WAIT).more)
        assertTrue(CoverNotices.plan(emptyList(), CoverNotices.Phase.IN_CAR).empty)
    }

    /** Ödeme (banka) satırı gruplama sınırının dışında ve öncelikli: yolcu araçtayken de görünür, sayaca girmez. */
    @Test fun odemeSatiriOncelikli() {
        val all = listOf(g("a", 4, 400), g("banka", 1, 350, priority = true), g("b", 3, 300), g("c", 1, 200))
        val w = CoverNotices.plan(all, CoverNotices.Phase.WAIT)
        assertEquals(listOf("banka"), w.priority.map { it.pkg })
        assertEquals(listOf("a", "b"), w.rows.map { it.pkg })
        assertEquals("+1 bildirim daha · 1 uygulama", w.more)
        val c = CoverNotices.plan(all, CoverNotices.Phase.IN_CAR)
        assertEquals(listOf("banka"), c.priority.map { it.pkg })
        assertEquals("Bildirimler sessizde · 8 bekliyor", c.quiet)
        // Gerçek akış: banka bildirimi öncelikli işaretlenir, perdeye yalnız özeti geçer
        CoverNotices.post("com.enparabank.retail", "Para girişi", "Hesabınıza 400,00 TL geldi", 1_000)
        val b = CoverNotices.groups(2_000).single()
        assertTrue(b.priority)
        assertEquals("400 TL geldi", b.text)
        assertFalse(CoverNotices.post("com.whatsapp", "Ayşe", "Selam", 1_000).not())
        assertFalse(CoverNotices.groups(2_000).first { it.pkg == "com.whatsapp" }.priority)
    }

    @Test fun adVeZaman() {
        assertEquals("Whatsapp", CoverNotices.nameFromPackage("com.whatsapp"))
        assertEquals("Enparabank", CoverNotices.nameFromPackage("com.enparabank.retail"))
        assertEquals("şimdi", CoverNotices.ago(1_000, 30_000))
        assertEquals("3 dk", CoverNotices.ago(0, 3 * 60_000L + 5))
        assertEquals("1 sa", CoverNotices.ago(0, 65 * 60_000L))
    }
}
