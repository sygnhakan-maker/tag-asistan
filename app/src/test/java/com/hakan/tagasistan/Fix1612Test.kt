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
 * 16.12 kayıtları: baloncuk dokunuşu otomatik kabulü yanlışlıkla iptal etti; bölünmüş yolcu sorusuna iki cevap gitti;
 * yaklaşma mesajı eşiği yazdı; yolcu yazmışken "cevap gelmezse aranacak" kuruldu; kayıt maskesi plaka / banka adı kaçırdı.
 * Adlar ve plakalar uydurmadır.
 */
@RunWith(RobolectricTestRunner::class)
class Fix1612Test {

    // ------------------------------------------------------------ 1. otomatik kabul ve baloncuk dokunuşu
    // 00:44:11: kabul .666'da kuruldu, kart .729'da açıldı; dokunuş teklif gelmeden başlamıştı, .902'de işlendi
    @Test fun teklifOncesiBaslayanDokunusIptalEtmez() {
        val acceptSetAt = 11_666L; val cardAt = 11_729L
        assertFalse(AutoAccept.tapCancels(tapDownAt = 11_400L, acceptSetAt = acceptSetAt, cardOpenedAt = cardAt))
        // Dokunuş başlangıcı bilinmiyorsa (0) iptal sayılmaz
        assertFalse(AutoAccept.tapCancels(0L, acceptSetAt, cardAt))
    }

    @Test fun kartAcilirAcilmazDegenParmakIptalEtmez() {
        assertFalse(AutoAccept.tapCancels(tapDownAt = 11_729L + 300, acceptSetAt = 11_666L, cardOpenedAt = 11_729L))
        assertFalse(AutoAccept.tapCancels(tapDownAt = 11_729L + 699, acceptSetAt = 11_666L, cardOpenedAt = 11_729L))
    }

    @Test fun kartGorundiktenSonraBilincliDokunusIptalEder() {
        assertTrue(AutoAccept.tapCancels(tapDownAt = 11_729L + 900, acceptSetAt = 11_666L, cardOpenedAt = 11_729L))
        // Kart açılamadıysa (ya da eski bir teklifte açıldıysa) kabulün kurulduğu an esas alınır
        assertTrue(AutoAccept.tapCancels(tapDownAt = 11_666L + 1500, acceptSetAt = 11_666L, cardOpenedAt = 0L))
        assertFalse(AutoAccept.tapCancels(tapDownAt = 11_666L + 200, acceptSetAt = 11_666L, cardOpenedAt = 5_000L))
    }

    // ------------------------------------------------------------ 2. bölünmüş soru, tekrar cevap, soruldu anı
    @Test fun ayniOkumadakiSatirlarTekSoru() {
        val m = Reply.merge(listOf(Reply.Line("Araba ne", 2_000L), Reply.Line("Markası", 2_035L)))
        assertNotNull(m)
        assertEquals("Araba ne\nMarkası", m!!.text)
        assertEquals(2_000L, m.askedAt)
        assertNull(Reply.merge(listOf(Reply.Line("  ", 1L))))
    }

    @Test fun tamponKisaBeklerEnGecUcSaniye() {
        assertEquals(1_000L + Reply.MERGE_QUIET_MS, Reply.mergeFlushAt(1_000L, 1_000L))
        assertEquals(1_000L + Reply.MERGE_MS, Reply.mergeFlushAt(1_000L, 3_500L))
    }

    // 01:40:36 ve 01:40:38: aynı araç bilgisi iki kez
    @Test fun neredeyseAyniCevapTekrarGitmez() {
        val first = "Gri Fiat Punto, plaka 34 XYZ 999."
        val second = "Aracım gri Fiat Punto, plaka 34 XYZ 999."
        assertTrue(Reply.nearSame(first, second))
        assertTrue(Reply.isRepeat(second, listOf(first to 10_000L), 16_000L))
        // Süre geçtiyse ya da cevap farklıysa gider
        assertFalse(Reply.isRepeat(second, listOf(first to 10_000L), 10_000L + Reply.REPEAT_MS + 1))
        assertFalse(Reply.isRepeat("Birazdan oradayım.", listOf(first to 10_000L), 16_000L))
        assertFalse(Reply.nearSame("Tamam", "Tamam, 5 dk içinde oradayım"))
    }

    @Test fun aramaSonrasiOkunanMesajAramaBasinaCekilir() {
        val began = 100_000L; val end = 143_000L
        // Toparlamada (bitişten 5 sn sonra) okunan mesaj
        assertEquals(began, Reply.askedAtAfterCall(148_000L, 148_000L, began, end))
        // Aramadan çok sonra okunan mesaj olduğu gibi kalır
        assertEquals(200_000L, Reply.askedAtAfterCall(200_000L, 200_000L, began, end))
        // Arama hiç olmadıysa
        assertEquals(148_000L, Reply.askedAtAfterCall(148_000L, 148_000L, 0L, 0L))
        // Görüşme sürüyorsa (bitiş başlangıçtan önce) dokunulmaz
        assertEquals(148_000L, Reply.askedAtAfterCall(148_000L, 148_000L, 147_000L, end))
    }

    // ------------------------------------------------------------ 3. yaklaşma mesajındaki mesafe
    @Test fun yaklasmaMesajiGercekMesafeyiYazar() {
        // 01:16:15: 150 m kala "350 metre" yazılmıştı
        assertEquals("Merhaba, birazdan oradayım.", AutoCall.nearText(150.0))
        assertEquals("Merhaba, sizi almama yaklaşık 350 metre kaldı.", AutoCall.nearText(350.0))
        assertEquals("Merhaba, sizi almama yaklaşık 250 metre kaldı.", AutoCall.nearText(262.0))
        // 16.12 02:01:26 kaydı: eşikten büyük okuma artık eşikle sınırlanmaz, gerçek mesafe yazılır
        assertEquals("Merhaba, sizi almama yaklaşık 400 metre kaldı.", AutoCall.nearText(420.0))
        // Mesafe okunamadıysa sayı verilmez
        assertEquals("Merhaba, birazdan oradayım.", AutoCall.nearText(null))
        assertEquals("Merhaba, birazdan oradayım.", AutoCall.nearText(199.0))
    }

    // ------------------------------------------------------------ 4. yaklaşma mesajından sonra bekleme
    @Test fun yolcuYazdiysaYaklasmadaBeklenmez() {
        // 00:31:04.395 yaklaşma, 00:31:05.822 yolcu mesajı okundu
        assertNotNull(AutoCall.nearWaitSkip(passengerMsgAt = 5_822L, nearAt = 4_395L, noAutoCall = false))
        assertNotNull(AutoCall.nearWaitSkip(passengerMsgAt = 0L, nearAt = 4_395L, noAutoCall = true))
        // Yolcu yaklaşmadan önce yazdıysa (eski mesaj) ve arama açıksa beklenir
        assertNull(AutoCall.nearWaitSkip(passengerMsgAt = 1_000L, nearAt = 4_395L, noAutoCall = false))
        assertNull(AutoCall.nearWaitSkip(passengerMsgAt = 0L, nearAt = 4_395L, noAutoCall = false))
    }

    // ------------------------------------------------------------ 5. kayıt maskesi
    @Test fun boslukluPlakalarGizlenir() {
        listOf("34 ABC 123", "34 AB 1234", "34 A 12345", "06 BCD 12", "34ABC123", "35-KL-456", "81 Z 1234")
            .forEach { p ->
                val m = Recorder.mask("[YZ] Cevap: 'Gri araç, plaka $p.'")
                assertFalse("$p → $m", m.contains(p))
                assertTrue("$p → $m", m.contains("(plaka gizlendi)"))
            }
    }

    @Test fun plakaBenzeriOlmayanlarDokunulmaz() {
        listOf(
            "Kapalı, Hoparlör, Düğme", "Bluetooth", "Kalan 5 dk · 2,4 km", "Hasbahçe Sk. 19A, 34445",
            "00 ABC 123", "90 AB 123", "34 ÇŞ 123", "34 AB 12", "34 A 123", "34 ABCD 123", "X34 AB 123",
            "50 TL 100", "12 KM 300", "B34AB123", "₺300 | Standart | 4.85",
        ).forEach { assertEquals(it, Recorder.mask(it)) }
    }

    @Test fun bankaBildirimindeGonderenAdiGizlenir() {
        val raw = "Vadesiz TL hesabınıza 15/12/2026 tarihinde Deniz Kaya Örnek tarafından yapılan para transferi (FAST) " +
            "sonucunda 265,00 TL giriş oldu."
        val m = Recorder.mask(raw)
        assertFalse(m, m.contains("Deniz"))
        assertFalse(m, m.contains("Kaya"))
        assertTrue(m, m.contains("D*** K*** Ö*** tarafından"))
        assertTrue(m, m.contains("265,00 TL"))
        val out = Recorder.mask("12/12/2026 tarihinde vadesiz TL hesabınızdan Elif Deneme adlı alıcıya 3,000.00 TL")
        assertFalse(out, out.contains("Elif"))
        assertTrue(out, out.contains("E*** D*** adlı alıcıya"))
        // Kart harcamasındaki firma adı (kişi değil) olduğu gibi kalır
        val card = "Encard'ınızla 15/12/2026 tarihinde MECIDIYEKOY BUFE ISTANBUL TR firmasında 380,00 TL tutarında harcama yapıldı."
        assertEquals(card, Recorder.mask(card))
    }

    @Test fun adBasHarfleriyle() {
        assertEquals("D*** K***", Recorder.maskName(" Deniz  Kaya "))
        // BankParser'ın çıkardığı gönderen adı, PARA GELDİ satırına baş harfleriyle yazılır
        val tx = BankParser.parse("Vadesiz TL hesabınıza 15/12/2026 tarihinde Deniz Kaya tarafından yapılan para transferi " +
            "(FAST) sonucunda 265,00 TL giriş oldu.")
        assertEquals("D*** K***", Recorder.maskName(tx.party!!))
    }
}
