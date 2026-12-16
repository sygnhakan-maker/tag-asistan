package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16.12 akşam kaydı (18:38–19:29, v0.9.46): güncelleme sonrası yarım vardiya, Martı giriş ekranının kayda düşmesi ve
 * Geri'ye basılması, aynı metinli ikinci yolcu mesajının kaybolması, varışta Bitir hatırlatmasının olmaması.
 */
class Fix1612eTest {

    // ------------------------------------------------------------ 1. yarım vardiya
    @Test fun yarimVardiyaSurdurulur() {
        assertTrue(ShiftResume.needed(shiftActive = true, running = false, sleeping = false))
    }

    @Test fun gereksizseSurdurulmez() {
        assertFalse(ShiftResume.needed(shiftActive = true, running = true, sleeping = false))
        assertFalse(ShiftResume.needed(shiftActive = false, running = false, sleeping = false))
        assertFalse(ShiftResume.needed(shiftActive = true, running = false, sleeping = true))
    }

    @Test fun cifteDegerdeIsKartiAcilir() {
        assertTrue(ShiftResume.cardShift(shiftActive = true, running = false, sleeping = false))
        assertTrue(ShiftResume.cardShift(shiftActive = false, running = true, sleeping = false))
        assertFalse(ShiftResume.cardShift(shiftActive = false, running = false, sleeping = false))
        assertFalse(ShiftResume.cardShift(shiftActive = true, running = false, sleeping = true))
    }

    // ------------------------------------------------------------ 2-3. giriş ekranı
    private val login = listOf("+90", "Kullanıcı Sözleşmesi", "’ni okuyup kabul ettiğimi ve", "Aydınlatma Metni")
    private val sms = listOf("Telefon Doğrulaması", "SMS Kodunu Gir", "numaralı telefona gönderilen SMS kodunu gir.", "1234", "Devam et")

    @Test fun girisEkraniTaninir() {
        assertTrue(MartiScreen.isLogin(login))
        assertTrue(MartiScreen.isLogin(login + "5"))
        assertTrue(MartiScreen.isLogin(sms))
    }

    @Test fun olaganEkranlarGirisSayilmaz() {
        assertFalse(MartiScreen.isLogin(listOf("TAG", "Hoş geldin", "Meşgul", "Müsait")))
        assertFalse(MartiScreen.isLogin(listOf("Yolculuk Doğrulaması", "Kodu Gir", "1", "2")))
        assertFalse(MartiScreen.isLogin(listOf("Yolcuyu Ara", "+90 555 000 00 00")))
    }

    @Test fun yolcuMesajindakiTelefonDogrulamasiGirisSayilmaz() {
        // 16.12 sağlamlaştırma: alt dize eşleşmesi yanlış pozitif veriyordu
        assertFalse(MartiScreen.isLogin(listOf("Mesajlar", "Telefon doğrulaması istedi, birazdan geliyorum", "19:10", "Mesaj yaz")))
        assertFalse(MartiScreen.isLogin(listOf("SMS kodunu gir dedi uygulama", "Kullanıcı Sözleşmesi", "+90 555 000 00 00")))
        assertTrue(MartiScreen.isLogin(listOf("  telefon doğrulaması ", "Devam et")))
        assertTrue(MartiScreen.isLogin(listOf(" +90 ", "Kullanıcı Sözleşmesi’ni okudum")))
    }

    @Test fun girisUyarisiYalnizVardiyadaSoylenir() {
        assertTrue(LoginAlert.speak(shiftActive = true, running = false))
        assertTrue(LoginAlert.speak(shiftActive = false, running = true))
        assertFalse(LoginAlert.speak(shiftActive = false, running = false))
    }

    @Test fun girisEkraniTaninmayanPencereSayilmaz() {
        assertFalse(MartiScreen.isUnknownBlocker(login))
        assertFalse(MartiScreen.isUnknownBlocker(sms))
    }

    @Test fun smsKoduMaskelenir() {
        val line = "Telefon Doğrulaması | SMS Kodunu Gir | x numaralı telefona gönderilen SMS kodunu gir. | 6821 | Kodu 29 saniye içinde tekrar gönder | Devam et"
        val m = Recorder.mask(line)
        assertFalse(m.contains("6821"))
        assertTrue(m.contains("| #### |"))
        assertTrue(m.contains("Kodu 29 saniye"))
        assertEquals(m, Recorder.mask(m))
    }

    @Test fun yarimNumaraMaskelenir() {
        val m = Recorder.mask("+90 | 507 22 | Kullanıcı Sözleşmesi")
        assertFalse(m.contains("507"))
        assertFalse(m.contains("22"))
        assertTrue(m.contains("Kullanıcı Sözleşmesi"))
        assertFalse(Recorder.mask("+90 | 5 | Kullanıcı").contains("5 "))
        assertEquals(m, Recorder.mask(m))
    }

    @Test fun olaganSatirlarDegismez() {
        val s = "[TEKLİF] 331 TL · 8,7 km · 39 TL/km"
        assertEquals(s, Recorder.mask(s))
    }

    // ------------------------------------------------------------ 4. aynı metinli ikinci mesaj
    private val now = 1_000_000_000L

    @Test fun ayniMetinFarkliSaatYeniMesajdir() {
        val s = ChatGuard.State()
        assertTrue(s.addNotified("Bekliyorum", 19 * 60 + 8))
        assertTrue(s.isNotified("Bekliyorum", "19:08"))
        assertTrue(s.isNotified("Bekliyorum", "19:09"))
        assertFalse(s.isNotified("Bekliyorum", "19:14"))
        val k = ChatGuard.judge(Chat.Msg("Bekliyorum", "19:14"), s, now, 19 * 60 + 14, false, 0L)
        assertEquals(ChatGuard.Kind.PASSENGER, k)
        assertEquals(ChatGuard.Kind.NOTIFIED, ChatGuard.judge(Chat.Msg("Bekliyorum", "19:08"), s, now, 19 * 60 + 9, false, 0L))
    }

    @Test fun ayniBildirimIkiKezIslenmez() {
        val s = ChatGuard.State()
        assertTrue(s.addNotified("Bekliyorum", 600))
        assertFalse(s.addNotified("bekliyorum", 601))
        // 16.12 sağlamlaştırma: 10 dk içinde yeniden gelen aynı metin (gecikme, yeniden yayın) yine tekrardır
        assertFalse(s.addNotified("Bekliyorum", 606))
        assertFalse(s.addNotified("Bekliyorum", 610))
        assertTrue(s.addNotified("Bekliyorum", 611))
    }

    @Test fun bildirimTekrariGeceYarisindaSarar() {
        val s = ChatGuard.State()
        assertTrue(s.addNotified("Geldim", 1435))
        assertFalse(s.addNotified("Geldim", 3))
    }

    @Test fun balonBildirimdenUcDkOnceyeKadarEslesir() {
        val s = ChatGuard.State()
        assertTrue(s.addNotified("Kapıdayım", 19 * 60 + 8))
        assertTrue(s.isNotified("Kapıdayım", "19:05"))
        assertTrue(s.isNotified("Kapıdayım", "19:07"))
        assertTrue(s.isNotified("Kapıdayım", "19:09"))
        assertFalse(s.isNotified("Kapıdayım", "19:04"))
        assertFalse(s.isNotified("Kapıdayım", "19:10"))
        assertEquals(ChatGuard.Kind.NOTIFIED, ChatGuard.judge(Chat.Msg("Kapıdayım", "19:06"), s, now, 19 * 60 + 8, false, 0L))
    }

    @Test fun balonAraligiGeceYarisindaSarar() {
        assertTrue(ChatGuard.bubbleMatchesNotify(1438, 0))
        assertTrue(ChatGuard.bubbleMatchesNotify(0, 1439))
        assertFalse(ChatGuard.bubbleMatchesNotify(2, 0))
        assertEquals(-3, ChatGuard.minuteDiff(1437, 0))
    }

    @Test fun ayniMetinAltiDkSonraBildirimleGelseDeBalonYenidir() {
        // 19:08 bildirimi işlendi; 19:14'te aynı metin bildirimle gelir → bildirim tekrar sayılır (işlenmez),
        // sohbet okunur, 19:14 balonu yeni yolcu mesajıdır
        val s = ChatGuard.State()
        assertTrue(s.addNotified("Bekliyorum", 19 * 60 + 8))
        assertFalse(s.addNotified("Bekliyorum", 19 * 60 + 14))
        assertEquals(ChatGuard.Kind.PASSENGER, ChatGuard.judge(Chat.Msg("Bekliyorum", "19:14"), s, now, 19 * 60 + 14, false, 0L))
    }

    @Test fun eskiKayitVeSaatsizBalonYalnizMetinle() {
        val s = ChatGuard.State().apply { notified += "Neredesin" }
        assertTrue(s.isNotified("Neredesin", "19:14"))
        val t = ChatGuard.State().apply { addNotified("Geldim", 10) }
        assertTrue(t.isNotified("Geldim", null))
        assertTrue(t.isNotified("Geldim", "??"))
    }

    @Test fun geceYarisiSarar() {
        val s = ChatGuard.State().apply { addNotified("Tamam", 1439) }
        assertTrue(s.isNotified("Tamam", "00:00"))
        assertEquals(1, ChatGuard.minuteGap(0, 1439))
    }

    @Test fun kayitBicimiGeriOkunur() {
        assertEquals(1148 to "a|b", ChatGuard.decodeNotified("@1148|a|b"))
        assertEquals(null to "düz metin", ChatGuard.decodeNotified("düz metin"))
    }

    // ------------------------------------------------------------ 5. Bitir hatırlatması
    @Test fun varisaAzKaldiTaninir() {
        assertTrue(FinishRemind.isNearDropoff(listOf("Varışa Az Kaldı! Yolcunun kişisel eşyalarını araçta unutmadığından emin ol.")))
        assertFalse(FinishRemind.isNearDropoff(listOf("Yol Tarifi", "Bitir")))
    }

    @Test fun varisaAzKaldidanSonraBirKez() {
        assertNull(FinishRemind.due(true, false, false, nearSeenAt = now - 30_000, etaArriveAt = 0L, carLostAt = 0L, now = now))
        assertTrue(FinishRemind.due(true, false, false, now - 60_000, 0L, 0L, now) != null)
        assertNull(FinishRemind.due(true, false, done = true, nearSeenAt = now - 60_000, etaArriveAt = 0L, carLostAt = 0L, now = now))
    }

    @Test fun etaVeAracBaglantisi() {
        val eta = FinishRemind.etaArriveAt(5, now - 8 * 60_000, pickedUpAt = now - 20 * 60_000)
        assertEquals(now - 3 * 60_000, eta)
        assertTrue(FinishRemind.due(true, false, false, 0L, eta, 0L, now) != null)
        assertNull(FinishRemind.due(true, false, false, 0L, eta + 1, 0L, now))
        assertEquals(0L, FinishRemind.etaArriveAt(5, now - 30 * 60_000, pickedUpAt = now - 20 * 60_000))
        assertTrue(FinishRemind.due(true, false, false, 0L, 0L, carLostAt = now - 1000, now = now) != null)
    }

    @Test fun kisaAracKesintisiHatirlatmayiHarcamaz() {
        // 16.12 sağlamlaştırma: kopma ancak 20 sn sürerse işaret; yeniden bağlanınca sıfırlanır
        var lost = FinishRemind.trackCarLost(0L, wasConnected = true, connected = false, now = now)
        assertEquals(now, lost)
        assertEquals(0L, FinishRemind.carLostSignal(lost, now + 19_999))
        assertNull(FinishRemind.due(true, false, false, 0L, 0L, FinishRemind.carLostSignal(lost, now + 10_000), now + 10_000))
        lost = FinishRemind.trackCarLost(lost, wasConnected = false, connected = true, now = now + 10_000)
        assertEquals(0L, lost)
        assertEquals(0L, FinishRemind.carLostSignal(lost, now + 60_000))
    }

    @Test fun uzunAracKopmasiHatirlatir() {
        var lost = FinishRemind.trackCarLost(0L, true, false, now)
        // bilinmeyen okuma kopma anını değiştirmez; kopukken yeni okuma da değiştirmez
        lost = FinishRemind.trackCarLost(lost, false, null, now + 5_000)
        lost = FinishRemind.trackCarLost(lost, false, false, now + 15_000)
        assertEquals(now, lost)
        assertEquals(now, FinishRemind.carLostSignal(lost, now + 20_000))
        assertTrue(FinishRemind.due(true, false, false, 0L, 0L, FinishRemind.carLostSignal(lost, now + 20_000), now + 20_000) != null)
        // hiç bağlanmamıştı: kopma sayılmaz
        assertEquals(0L, FinishRemind.trackCarLost(0L, null, false, now))
    }

    @Test fun alistaVeAraDuraktaHatirlatilmaz() {
        assertNull(FinishRemind.due(dropoff = false, pendingStop = false, done = false, nearSeenAt = now - 120_000, etaArriveAt = 0L, carLostAt = 0L, now = now))
        assertNull(FinishRemind.due(dropoff = true, pendingStop = true, done = false, nearSeenAt = now - 120_000, etaArriveAt = 0L, carLostAt = 0L, now = now))
    }

    @Test fun araDuraginEtasiSonVarisSayilmaz() {
        val picked = now - 20 * 60_000
        val stopPassed = now - 1000
        // Ara durağa giderken okunan "kalan 1 dk" (durak onayından önce)
        val readAt = now - 6 * 60_000
        assertTrue(FinishRemind.etaArriveAt(1, readAt, FinishRemind.legFrom(picked, 0L)) > 0L)
        val eta = FinishRemind.etaArriveAt(1, readAt, FinishRemind.legFrom(picked, stopPassed))
        assertEquals(0L, eta)
        assertNull(FinishRemind.due(true, false, false, 0L, eta, 0L, now))
        // Son bacakta yeni okuma geçerli
        assertEquals(now + 2 * 60_000, FinishRemind.etaArriveAt(2, now, FinishRemind.legFrom(picked, stopPassed)))
    }

    @Test fun nakitseTutarEklenir() {
        assertEquals("Varıştaysan Bitir'e bas. Nakit 219 lira al.", FinishRemind.text("Nakit", 219.0))
        assertEquals("Varıştaysan Bitir'e bas.", FinishRemind.text("Kart", 219.0))
        assertEquals("Varıştaysan Bitir'e bas.", FinishRemind.text(null, null))
    }
}
