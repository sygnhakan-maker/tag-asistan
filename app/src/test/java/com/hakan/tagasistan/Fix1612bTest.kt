package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 16.12 01:43–02:26 kayıtları: çift "Ara" basışı üçüncü aramayı başlattı; Adresteyim 350–500 m uzaktan basıldı; 550 m'de
 * "yaklaşık 350 metre" yazıldı; arama sonrası telefon 3 GERİ ile kapandı; zip'te eski satırlar, sürücünün adı ve
 * doğrulama kodu açıktı. Adlar, e-postalar ve kodlar uydurmadır.
 */
@RunWith(RobolectricTestRunner::class)
class Fix1612bTest {

    // ------------------------------------------------------------ 1. çift "Ara" basışı
    @Test fun aramaCalarkenIkinciBasisYokSayilir() {
        // 02:03:07.5 arama işi başladı, 02:03:12.1 "Yolcuyu ara"ya basıldı, 02:03:12.6 ikinci basış (çevirme ekranı yeni geldi)
        assertEquals(AutoCall.Tap.IGNORE, AutoCall.callTap(inCall = false, callBeganAt = 0L, pressAt = 12_131L, runDone = true, now = 12_614L))
        // Arama çalıyor / sürüyor
        assertEquals(AutoCall.Tap.IGNORE, AutoCall.callTap(true, 13_000L, 12_131L, true, 40_000L))
        assertEquals(AutoCall.Tap.IGNORE, AutoCall.callTap(true, 0L, 0L, false, 40_000L))
        // Görüşme son 8 sn içinde başladı (ses kipi anlık düşse de)
        assertEquals(AutoCall.Tap.IGNORE, AutoCall.callTap(false, 13_000L, 0L, false, 20_999L))
    }

    @Test fun aramaBitmisToparlaniyorkenYeniAramaAkisSonrasinaKalir() {
        // 15.12 21:13: görüşme bitti, akış toparlanıyor; basış yutulmaz, akış bitince aranır
        assertEquals(AutoCall.Tap.AFTER_FLOW, AutoCall.callTap(false, callBeganAt = 13_000L, pressAt = 12_131L, runDone = true, now = 45_000L))
    }

    @Test fun aramaYokkenBasisSirayaGirer() {
        assertEquals(AutoCall.Tap.ENQUEUE, AutoCall.callTap(false, 0L, 0L, false, 5_000L))
        // Eski bir görüşmeden çok sonra
        assertEquals(AutoCall.Tap.ENQUEUE, AutoCall.callTap(false, 13_000L, 12_131L, false, 200_000L))
        // Çalışan arama işi daha "Yolcuyu ara"ya basmadı: sıra kendi "zaten sırada" der
        assertEquals(AutoCall.Tap.ENQUEUE, AutoCall.callTap(false, 0L, 0L, false, 1_000L))
    }

    // ------------------------------------------------------------ 2. Adresteyim'in erken basılması
    @Test fun mesafeBiliniyorsaBaslangictaSureyeBakilmaz() {
        // 02:01:23: 550 m · 1 dk, eşik 350 m → yakın değil
        assertFalse(AutoCall.nearAtStart(0.55, 1, 350f))
        assertTrue(AutoCall.nearAtStart(0.30, 4, 350f))
        // Mesafe okunamadıysa süre kullanılır
        assertTrue(AutoCall.nearAtStart(null, 1, 350f))
        assertTrue(AutoCall.nearAtStart(0.0, 1, 350f))
        assertFalse(AutoCall.nearAtStart(null, 2, 350f))
    }

    @Test fun adresteyimYuzMetredeBasilir() {
        val near = 1_000_000L
        // 01:44:03: 350 m'de basılmıştı → bekler
        assertNull(AutoCall.arriveDue(350.0, near, near + 1_000))
        assertNull(AutoCall.arriveDue(101.0, near + 30_000, near + 30_000))
        assertNotNull(AutoCall.arriveDue(100.0, near + 40_000, near + 40_000))
        assertNotNull(AutoCall.arriveDue(40.0, near + 40_000, near + 40_000))
        // Mesafe okunuyor ve uzaksa ne kadar beklenirse beklensin basılmaz
        assertNull(AutoCall.arriveDue(300.0, near + 600_000, near + 600_000))
    }

    // 17.12 kaydı: yedek artık Adresteyim'e körlemesine basmaz, sürücüyü uyarır (bkz. Fix1712cTest)
    @Test fun mesafeOkunamazsaAdresteyimYedegeDuser() {
        val near = 1_000_000L
        assertFalse(AutoCall.arriveBlind(null, near, near + 20_000))
        assertFalse(AutoCall.arriveBlind(null, near, near + AutoCall.ARRIVE_BLIND_MS - 1))
        assertTrue(AutoCall.arriveBlind(null, near, near + AutoCall.ARRIVE_BLIND_MS))
        assertNull(AutoCall.arriveDue(null, near, near + AutoCall.ARRIVE_BLIND_MS))
        // Son okuma tazeyse sayaç oradan başlar; okunamamış (0) mesafe okuma sayılmaz
        assertFalse(AutoCall.arriveBlind(null, near + 50_000, near + 70_000))
        assertTrue(AutoCall.arriveBlind(0.0, near, near + AutoCall.ARRIVE_BLIND_MS))
        assertNull(AutoCall.arriveDue(0.0, near, near + AutoCall.ARRIVE_BLIND_MS))
    }

    @Test fun bekleyenAdresteyimAkisKaydindaKorunur() {
        val f = Tracker.FlowSave(navAt = 5L, nearDone = true, nearMsgSent = true, arriveWait = true)
        assertEquals(f, Tracker.FlowSave.fromJson(org.json.JSONObject(f.toJson().toString())))
        // Eski sürümün kaydında alan yok: beklemiyor sayılır
        assertFalse(Tracker.FlowSave.fromJson(org.json.JSONObject("""{"navAt":5,"nearDone":true}"""))!!.arriveWait)
    }

    // ------------------------------------------------------------ 3. yaklaşma mesajı
    @Test fun yaklasmaMesajiEsikleSinirlanmaz() {
        // 02:01:26: 550 m'de "yaklaşık 350 metre" yazılmıştı
        assertEquals("Merhaba, sizi almama yaklaşık 550 metre kaldı.", AutoCall.nearText(550.0))
        assertEquals("Merhaba, sizi almama yaklaşık 500 metre kaldı.", AutoCall.nearText(520.0))
        assertEquals("Merhaba, sizi almama yaklaşık 200 metre kaldı.", AutoCall.nearText(200.0))
    }

    // ------------------------------------------------------------ 4. arama sonrası telefon
    @Test fun ceviriciSayfasindaGeriYerineMarti() {
        assertTrue(AutoCall.dialerHome("com.samsung.android.dialer"))
        // Görüşme ekranı GERİ ile kapanır
        assertFalse(AutoCall.dialerHome("com.samsung.android.incallui"))
        assertFalse(AutoCall.dialerHome("com.google.android.dialer"))
        assertFalse(AutoCall.dialerHome(null))
    }

    // ------------------------------------------------------------ 5. kayıt maskesi
    @Test fun surucununAdiMaskelenir() {
        assertEquals("TAG | Hoş geldin D*** | 100%, Çağrı Kabul Oranı", Recorder.mask("TAG | Hoş geldin Deniz | 100%, Çağrı Kabul Oranı"))
        assertEquals("YAKIT HEDİYE! | Hoş geldin D***", Recorder.mask("YAKIT HEDİYE! | Hoş geldin Deniz"))
        val maps = Recorder.mask("Burada arayın | Deniz Örnek deniz.ornek@example.com\nGoogle One hesabı. olarak oturum açıldı")
        assertEquals("Burada arayın | D*** Ö*** (e-posta gizlendi)\nGoogle One hesabı. olarak oturum açıldı", maps)
        // Ad yoksa satır değişmez
        assertEquals("Hoş geldin | Ödüller", Recorder.mask("Hoş geldin | Ödüller"))
    }

    @Test fun dogrulamaKoduMaskelenir() {
        assertEquals("Yolculuk Doğrulaması | Yolcunun paylaştığı kodu gir | #### | Yolculuğu Başlat",
            Recorder.mask("Yolculuk Doğrulaması | Yolcunun paylaştığı kodu gir | 5082 | Yolculuğu Başlat"))
        assertEquals("Yolculuk Doğrulaması | Yolcunun paylaştığı kodu gir | ##",
            Recorder.mask("Yolculuk Doğrulaması | Yolcunun paylaştığı kodu gir | 50"))
        assertEquals("Kutuda: '##' · Başlat pasif", Recorder.mask("Kutuda: '50' · Başlat pasif"))
        assertEquals("Kod girilemedi: adım · kutudaki: '####'", Recorder.mask("Kod girilemedi: adım · kutudaki: '5082'"))
        assertEquals("Duyulan: # # # # / #### → ####", Recorder.mask("Duyulan: beş sıfır sekiz iki / 5082 → 5082"))
        assertEquals("Duyulan: merhaba → 4 hane yok", Recorder.mask("Duyulan: merhaba → 4 hane yok"))
        assertEquals("  EditText id= text=\"####\" [289,1276,791,1484] {tıkla yazı}",
            Recorder.mask("  EditText id= text=\"5082\" [289,1276,791,1484] {tıkla yazı}"))
        // Kod ekranı dışındaki sayılar ve ekran koordinatları kalır
        val other = "Teklif | 311 TL | 8 km"
        assertEquals(other, Recorder.mask(other))
        val tree = "  View id= desc=\"Yolculuk Doğrulaması\" [311,716,769,784]"
        assertEquals(tree, Recorder.mask(tree))
    }

    @Test fun eskiSatirlarGonderimdeYenidenMaskelenir() {
        // Eski sürümün maskesiz yazdığı satır; saat damgası korunur
        val old = "[02:20:21.885] [BİLDİRİM com.ornekbank] 16/12/2026 tarihinde Elif Deneme Örnek tarafından hesabınıza 311,00 TL geldi"
        val m = Recorder.remaskLine(old)
        assertTrue(m.startsWith("[02:20:21.885] [BİLDİRİM com.ornekbank] "))
        assertFalse(m.contains("Elif")); assertFalse(m.contains("Deneme")); assertFalse(m.contains("Örnek tarafından"))
        assertTrue(m.contains("311,00 TL"))
        assertEquals("[02:20:21.924] [PARA GELDİ] ₺311.0 · E*** D*** Ö*** · 02:06 işinin ödemesi (havale)",
            Recorder.remaskLine("[02:20:21.924] [PARA GELDİ] ₺311.0 · Elif Deneme Örnek · 02:06 işinin ödemesi (havale)"))
        // Yeni sürümün zaten baş harfle yazdığı satır ve adsız satır değişmez
        listOf("[02:20:21.924] [PARA GELDİ] ₺311.0 · E*** D*** · 02:06 işinin ödemesi (havale)",
            "[02:20:21.924] [PARA GELDİ] ₺311.0 · bir işle eşleşmedi").forEach { assertEquals(it, Recorder.remaskLine(it)) }
        assertEquals("[02:05:59.212] [EKRAN x] Yolculuk Doğrulaması | Yolcunun paylaştığı kodu gir | #### | Yolculuğu Başlat",
            Recorder.remaskLine("[02:05:59.212] [EKRAN x] Yolculuk Doğrulaması | Yolcunun paylaştığı kodu gir | 5082 | Yolculuğu Başlat"))
    }

    @Test fun maskeIkinciKezUygulanincaDegismez() {
        listOf(
            "TAG | Hoş geldin Deniz | 100%, Çağrı Kabul Oranı",
            "Burada arayın | Deniz Örnek deniz.ornek@example.com\nGoogle One hesabı. olarak oturum açıldı",
            "Yolculuk Doğrulaması | Yolcunun paylaştığı kodu gir | 5082 | Yolculuğu Başlat",
            "Duyulan: beş sıfır sekiz iki / 5082 → 5082",
            "12/12/2026 tarihinde Elif Deneme tarafından hesabınıza 3,000.00 TL · bakiyeniz: 1.234,56",
            "Gri araç, plaka 34 ABC 123, telefon 0532 111 22 33",
        ).forEach { val once = Recorder.mask(it); assertEquals(once, Recorder.mask(once)) }
    }

    // ------------------------------------------------------------ "Uygulamayı açık tutmalısın!" bildirimi
    @Test fun acikTutBildirimiBilinenSayilir() {
        assertTrue(MartiScreen.isKeepOpenNotice("Uygulamayı açık tutmalısın!", ""))
        assertFalse(MartiScreen.isKeepOpenNotice("Yeni Yolculuk Talebi", ""))
        assertFalse(MartiScreen.isKeepOpenNotice("Mesajın Var", "Bekliyorum"))
        // İçinde talep geçen bildirim hiçbir zaman yutulmaz
        assertFalse(MartiScreen.isKeepOpenNotice("Uygulamayı açık tutmalısın!", "Yeni yolculuk talebi var"))
    }
}
