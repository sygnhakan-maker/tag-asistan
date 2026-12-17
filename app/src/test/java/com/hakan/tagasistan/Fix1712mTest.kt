package com.hakan.tagasistan

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 17.12 kaydı (akşam, sürücü bildirdi): Martı'nın "Arkadaşından aldığın kodu girip, yolculuğu başlatabilirsin." satırı
 * rozeti artırınca, üstündeki eski yazısız satır yüzünden "Yolcu yazısız bir şey gönderdi" deniyordu.
 * 17.12 akşam kaydı (v0.9.71): güncellemeden sonra temizlik Martı'yı "kapalı" sandı (21:46:37), gizli modda Bitir
 * hatırlatmasındaki havale bilgisi duyulmadı (21:39:10), banka bildirimi perdede tam metniyle kart oldu (21:31:16).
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

    // ============================================================ 17.12 akşam (v0.9.71 güncellemesi, 21:31–21:46)
    @Before fun setUp() { CoverNotices.onChange = null; CoverNotices.clear() }
    @After fun tearDown() { CoverNotices.onChange = null; CoverNotices.clear() }

    // ------------------------------------------------------------ servis yeniden başlayınca durum geri yüklenir
    @Test fun durumVeSonGorulmeGeriYuklenir() {
        val now = 10_000_000L
        for (v in listOf(true, false, null)) assertEquals(v, ServiceMemory.decode(ServiceMemory.encode(v)))
        // 21:41:51'de Müsait görülen Martı, 21:46:29 yeniden başlamada (≈5 dk) geri gelir
        assertEquals(true, ServiceMemory.restoreAvailable(1, now - 5 * 60_000L, now))
        assertEquals(now - 5 * 60_000L, ServiceMemory.restoreAt(now - 5 * 60_000L, now))
        // Çok eski ya da ileri tarihli kayıt geri yüklenmez
        assertNull(ServiceMemory.restoreAvailable(1, now - ServiceMemory.VALID_MS - 1, now))
        assertNull(ServiceMemory.restoreAvailable(0, now + 5_000, now))
        assertNull(ServiceMemory.restoreAvailable(1, 0L, now))
        assertEquals(0L, ServiceMemory.restoreAt(now - ServiceMemory.VALID_MS - 1, now))
        // Diske yazım kısıtlı
        assertTrue(ServiceMemory.shouldSave(0L, now))
        assertFalse(ServiceMemory.shouldSave(now - 5_000, now))
        assertTrue(ServiceMemory.shouldSave(now - ServiceMemory.SAVE_EVERY_MS, now))
    }

    @Test fun yeniServisteMartiKapaliSayilmaz() {
        val now = 10_000_000L
        // 21:46:37: servis 8 sn önce başladı, Martı bu oturumda hiç görülmedi → öne alınıp ekrandan okunur
        assertEquals(CleanBusy.Start.BRING, CleanBusy.start(false, null, 0L, now, serviceStartedAt = now - 8_000))
        // Servis eskiyse ve Martı görülmediyse eski davranış: kapalı sayılır
        assertEquals(CleanBusy.Start.SKIP_CLOSED, CleanBusy.start(false, null, 0L, now, serviceStartedAt = now - 10 * 60_000L))
        assertEquals(CleanBusy.Start.SKIP_CLOSED, CleanBusy.start(false, null, 0L, now))
        // Bilinen Meşgul yine açılmaz
        assertEquals(CleanBusy.Start.SKIP_BUSY, CleanBusy.start(false, false, 0L, now, serviceStartedAt = now - 8_000))
    }

    @Test fun geriYuklenenMesgulEkrandanDogrulanir() {
        val now = 10_000_000L
        // Önceki oturumdan geri yüklenen Meşgul eski olabilir: Martı öne alınıp ekrandan okunur, durmaya zorlanmaz
        assertEquals(CleanBusy.Start.BRING, CleanBusy.start(false, false, 0L, now, serviceStartedAt = now - 8_000, availableRestored = true))
        assertEquals(CleanBusy.Start.BRING, CleanBusy.start(false, false, now - 60_000, now, availableRestored = true))
        assertEquals(CleanBusy.Start.BRING, CleanBusy.start(false, false, 0L, now, serviceStartedAt = now - 10 * 60_000L, availableRestored = true))
        // Geri yüklenen Müsait de öne alınır; Martı önde ise her durumda okunur
        assertEquals(CleanBusy.Start.BRING, CleanBusy.start(false, true, 0L, now, availableRestored = true))
        assertEquals(CleanBusy.Start.READ, CleanBusy.start(true, false, 0L, now, availableRestored = true))
        // Bu oturumda görülmüş Meşgul: eski davranış korunur
        assertEquals(CleanBusy.Start.SKIP_BUSY, CleanBusy.start(false, false, now - 60_000, now, availableRestored = false))
    }

    // ------------------------------------------------------------ Bitir hatırlatması gizli modda
    @Test fun parayiIcerenHatirlatmaGizliModdaDaSoylenir() {
        assertTrue(FinishSpeech.aloud("Nakit", 265.0, 265.0))
        assertFalse(FinishSpeech.aloud("Nakit", 219.0, null))
        assertTrue(FinishSpeech.aloud("Kart", 265.0, 265.0))
        assertFalse(FinishSpeech.aloud("Kart", 265.0, null))
        assertFalse(FinishSpeech.aloud(null, null, null))
    }

    @Test fun tamEslesmedeKesinSoz() {
        val exact = FinishRemind.text("Nakit", 265.0, 265.0)
        assertEquals("Varıştaysan Bitir'e bas. Bu işin havalesi geldi, 265 lira. Nakit alma.", exact)
        assertFalse(exact.contains("gibi"))
        // Tam tutmuyor ve yuvarlama da değilse iki ihtimal (yuvarlama: Fix1712nTest)
        assertTrue(FinishRemind.text("Nakit", 575.0, 617.0).contains("olabilir"))
    }

    // ------------------------------------------------------------ perdede banka bildirimi
    @Test fun bankaBildirimiYalnizOzetle() {
        val raw = "12/12/2026 tarihinde vadesiz TL hesabınıza Ad Soyad adlı göndericiden 265,00 TL tutarında para transferi " +
            "(FAST) gelmiştir. İşlem sonrası hesap bakiyesi: 6.184,50 TL"
        assertTrue(CoverNotices.post("com.enparabank.retail", "Ad Soyad", raw, 1_000))
        val n = CoverNotices.fresh(2_000).single()
        assertEquals("", n.title)
        assertFalse(n.text.contains("Ad Soyad"))
        assertFalse(n.text.contains("6.184"))
        assertFalse(n.text.contains("bakiye", true))
        assertTrue(n.text, n.text.endsWith("TL geldi") || n.text == "Yeni hesap hareketi")
        // Telefonda silinince perdeden de kalkar (kimlik ham başlıktan)
        CoverNotices.remove(CoverNotices.idOf("com.enparabank.retail", "Ad Soyad"))
        assertTrue(CoverNotices.fresh(2_000).isEmpty())
    }

    @Test fun bankaDisiMetindeBakiyeAtilir() {
        assertEquals("Hesabınıza 100 TL yüklendi", CoverNotices.cutBalance("Hesabınıza 100 TL yüklendi. İşlem sonrası hesap bakiyesi: 900 TL"))
        assertEquals("Kalan", CoverNotices.cutBalance("Kalan bakiye 50 TL"))
        assertEquals("Akşam kaçta gelirsin?", CoverNotices.cutBalance("Akşam kaçta gelirsin?"))
        CoverNotices.post("com.whatsapp", "Ayşe", "Selam", 1_000)
        assertEquals("Selam", CoverNotices.fresh(2_000).single().text)
        assertEquals("Yeni hesap hareketi", CoverNotices.bankSummary("Hesabınızda işlem yapıldı"))
    }
}
