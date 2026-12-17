package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (13:05 ve 14:05 işleri): havaleyle ödenmiş nakit işte "Nakit X lira al" hatırlatması; çok duraklı
 * navigasyonun "Sonraki durağı kaldır / Navigasyondan çık" penceresi Haritalar'ı "temiz" saydırdı; çevirici ekranının
 * çok satırlı yazılarında rehber adı açık kaldı.
 */
class Fix1712dTest {

    // ------------------------------------------------------------ Bitir hatırlatması: havale eşleşmişse nakit istenmez
    @Test fun havaleEslesmisseNakitIstenmez() {
        // Tutar ücretle tam aynı: nakit alma
        val exact = FinishRemind.text("Nakit", 215.0, 215.0)
        assertFalse(exact.contains("Nakit 215 lira al"))
        assertTrue(exact.contains("havalesi geldi") && exact.contains("nakit alma", true))
        // 13:54:45 ₺600 ↔ 575 TL'lik iş: 17.12 gece kaydından beri yukarı yuvarlama kesin sayılır (bkz. Fix1712nTest);
        // yuvarlama olmayan farkta (₺620 ↔ 575) eşleşme kesin değil, iki ihtimal de söylenir
        val loose = FinishRemind.text("Nakit", 575.0, 620.0 - 3.0)
        assertTrue(loose.contains("617") && loose.contains("olabilir") && loose.contains("havale yapmadıysa nakit 575 lira al"))
        // Havale yoksa eski söz aynen
        assertEquals("Varıştaysan Bitir'e bas. Nakit 219 lira al.", FinishRemind.text("Nakit", 219.0, null))
        assertEquals("Varıştaysan Bitir'e bas. Nakit 219 lira al.", FinishRemind.text("Nakit", 219.0))
    }

    // ------------------------------------------------------------ Haritalar: durak/çıkış seçim penceresi
    private val stopMenu = listOf("Sonraki durağı kaldır", "644. Sk. No:14, Osman Yılmaz, 41400 Gebze/Kocaeli", "Navigasyondan çık")

    @Test fun durakPenceresiTemizSayilmaz() {
        val v = MapsScreen.parse(stopMenu)   // 14:05:31.118 ekranı
        assertEquals(MapsScreen.Kind.STOP_MENU, v.kind)
        assertTrue(v.routeUi)
        // Navigasyonun üstünde açılsa da pencere öncelikli
        val over = listOf("Kalan mesafe: 2,0 km, tahmini varış saati: 14:12", "Navigasyonu kapat") + stopMenu
        assertEquals(MapsScreen.Kind.STOP_MENU, MapsScreen.parse(over).kind)
        // Yeniden basış / vazgeçme kuralları bu pencereyi ana ekran saymaz
        assertFalse(RouteRetry.repress(true, v.kind, 20_000, false, false))
        assertFalse(RouteRetry.giveUpAfterRetry(true, v.kind, 20_000, false, true))
    }

    @Test fun cokDurakliNavigasyonYineNav() {
        val nav = listOf("Şu kadar süre sonra hedefinize varacaksınız: 7 dk.", "Kalan mesafe: 2,0 km, tahmini varış saati: 14:12",
            "Navigasyonu kapat", "Konumunuz", "A", "644. Sk. No:14", "B", "ZEC OFİS MOBİLYALARI")
        assertEquals(MapsScreen.Kind.NAV, MapsScreen.parse(nav).kind)
    }

    // ------------------------------------------------------------ çevirici: çok satırlı yazılarda ad
    @Test fun cokSatirliEkranSatiriTamamenMaskelenir() {
        val l = "[EKRAN com.samsung.android.dialer] Telefon | Yeni Kişi ekle | Veli\nAyrıntılar | VeliCaner\n" +
            "*** *** ** 54 | Veli Caner | *** *** ** 54 | 1,Telesekreter | 1 | 2\n,A,B,C | ABC | 2 | 3"
        val r = CallPrivacy.maskLine(l)
        assertFalse(r.contains("Veli") || r.contains("Caner"))
        assertTrue(r.contains("Ayrıntılar | V.") && r.contains(",A,B,C | ABC") && r.contains("1,Telesekreter"))
        assertEquals(r, CallPrivacy.maskLine(r))
        // Arkasından gelen başka kayıt satırına dokunulmaz
        val two = "[EKRAN com.samsung.android.dialer] Veli\nCaner\n[14:18:36.000] [ROTA] Haritalar Ceren Sk."
        assertTrue(CallPrivacy.maskLine(two).endsWith("[14:18:36.000] [ROTA] Haritalar Ceren Sk."))
    }

    @Test fun gonderimdeDevamSatirlariMaskelenir() {
        val cont = CallPrivacy.Continuation()
        val lines = listOf(
            "[14:18:35.988] [EKRAN com.samsung.android.dialer] Telefon | Y.",
            "Ayrıntılar | VeliCaner",
            "*** *** ** 54 | Veli Caner | *** *** ** 54",
            "[14:18:36.100] [EKRAN com.martitech.driverapp] Yolcu Ali",
            "Ahmet Bey",
        ).map { Recorder.remaskLine(it, cont) }
        assertEquals("Ayrıntılar | V.", lines[1])
        assertEquals("*** *** ** 54 | V. C. | *** *** ** 54", lines[2])
        // Martı satırının devamı arama paketi değil: değişmez
        assertEquals("Ahmet Bey", lines[4])
    }

    @Test fun cokSatirliAgacOzelligiMaskelenir() {
        val d = "# com.samsung.android.dialer · arama · Thu\n" +
            "  ImageView id=x:id/photo desc=\"VeliCaner\nAyrıntılar\" [0,0,1,1] {tıkla}\n" +
            "  ViewGroup id=x:id/text desc=\"VeliCaner\n*** *** ** 54\" [0,0,1,1]\n" +
            "  TextView id=x:id/main text=\"V. C.\" [0,0,1,1]\n"
        val r = CallPrivacy.maskTree(d)
        assertFalse(r.contains("VeliCaner"))
        assertTrue(r.contains("desc=\"V.\nAyrıntılar\"") && r.contains("desc=\"V.\n*** *** ** 54\"") && r.contains("text=\"V. C.\""))
        assertEquals(r, CallPrivacy.maskTree(r))
    }
}
