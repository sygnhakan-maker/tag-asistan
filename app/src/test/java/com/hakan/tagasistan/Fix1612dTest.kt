package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16.12 sabah kayıtları (04:22, 04:52, 05:18; v0.9.42): Martı'nın Meşgul cezasında sessiz kalındı; otomatik kabul
 * teklifin kalan süresine bakmadı; yazısız sohbet öğesi "yolcu yazdı" sayıldı; ardışık kabul edilmeyen tekliflerde
 * uyarı yoktu; selfie kontrolünde ekran görüntüsü hata 3'te tekrar denenmedi.
 */
class Fix1612dTest {

    private val now = 1_000_000_000L

    // ------------------------------------------------------------ 1. Meşgul cezası
    @Test fun cezadaUyarilir() {
        assertTrue(MartiPenalty.warn(busyByDriverAt = 0L, shiftActive = true, sleeping = false, cleaning = false, lastWarnAt = 0L, now = now))
    }

    @Test fun uykudaTemizlikteSurucuBastiysaUyarilmaz() {
        assertFalse(MartiPenalty.warn(0L, true, sleeping = true, cleaning = false, lastWarnAt = 0L, now = now))
        assertFalse(MartiPenalty.warn(0L, true, false, cleaning = true, lastWarnAt = 0L, now = now))
        assertFalse(MartiPenalty.warn(busyByDriverAt = now - 1000, shiftActive = true, sleeping = false, cleaning = false, lastWarnAt = 0L, now = now))
        assertFalse(MartiPenalty.warn(0L, shiftActive = false, sleeping = false, cleaning = false, lastWarnAt = 0L, now = now))
    }

    @Test fun cezaUyarisiTekrariSinirli() {
        assertFalse(MartiPenalty.warn(0L, true, false, false, lastWarnAt = now - 60_000, now = now))
        assertTrue(MartiPenalty.warn(0L, true, false, false, lastWarnAt = now - BusyWatch.REPEAT_MS - 1, now = now))
    }

    // ------------------------------------------------------------ 2. Kabul beklemesi teklifin kalan süresine göre
    @Test fun kabulDugmesindekiYuzdeOkunur() {
        assertEquals(-8, AcceptTiming.timerPct(listOf("Sana Özel", "₺230", "-8%, Kabul et")))
        assertEquals(60, AcceptTiming.timerPct(listOf("6 dk (2.3 km) uzaklıkta", "60%, Kabul et")))
        assertEquals(100, AcceptTiming.timerPct(listOf("100%, Kabul et")))
        assertNull(AcceptTiming.timerPct(listOf("Kabul et")))
        assertNull(AcceptTiming.timerPct(listOf("%50 indirim", "Kabul ettiğin çağrıları")))
    }

    @Test fun yuzdeOkunamazsaAyarAynen() {
        assertEquals(3000L, AcceptTiming.delayMs(3000L, null))
    }

    @Test fun tazeTeklifteAyarAynen() {
        // %-8: ~7,5 sn kalır
        assertEquals(3000L, AcceptTiming.delayMs(3000L, -8))
        assertEquals(3000L, AcceptTiming.delayMs(3000L, 20))
    }

    @Test fun gecGorulenTeklifteBeklemeKisalir() {
        // 04:19:17: %60'ta görüldü, 3,1 sn sonra kapandı; 3 sn beklenince kaçtı
        val d = AcceptTiming.delayMs(3000L, 60)
        assertEquals(2800L - AcceptTiming.MARGIN_MS, d)
        assertTrue(d + AcceptTiming.MARGIN_MS <= AcceptTiming.remainingMs(60))
        assertTrue(d < 3000L)
    }

    @Test fun beklemeEnAz1sn() {
        // İnceleme: %79'da eskiden 0 ms (hemen) çıkıyordu; %78'de 340 ms. Bekleme en az 1 sn (eski garanti)
        assertEquals(1000L, AcceptTiming.delayMs(3000L, 78))
        assertEquals(1000L, AcceptTiming.delayMs(1000L, 79))
        assertEquals(1000L, AcceptTiming.delayMs(3000L, 77))
    }

    @Test fun azKaldiysaBileHemenBasilmaz() {
        for (p in listOf(79, 80, 96, 100)) assertEquals(AcceptTiming.MIN_DELAY_MS, AcceptTiming.delayMs(3000L, p))
    }

    @Test fun iptalPenceresiKalir() {
        // Baloncuk dokunuşu yok sayma süresi dolduktan sonra kabul basılmadan önce iptal edilebilmeli
        for (p in listOf(-8, 40, 60, 75, 79, 90, 100)) {
            val d = AcceptTiming.delayMs(1000L, p)
            assertTrue(d > AutoAccept.TAP_GRACE_MS)
            val setAt = now
            assertTrue(AutoAccept.tapCancels(setAt + AutoAccept.TAP_GRACE_MS, setAt, 0L))
            assertTrue(setAt + AutoAccept.TAP_GRACE_MS < setAt + d)
        }
    }

    @Test fun uzunAyardaTeklifKacmaz() {
        // Ayar 10 sn: eskiden her teklif kaçardı; şimdi kapanmadan önce basılır
        val d = AcceptTiming.delayMs(10_000L, -8)
        assertTrue(d + AcceptTiming.MARGIN_MS <= AcceptTiming.remainingMs(-8))
    }

    // ------------------------------------------------------------ 3. Rozet artışı aday
    @Test fun rozetAdayiYeniSatirYoksaSilinir() {
        // 04:00:57 aday, 04:01:07 okuma başladı, 04:01:08 sohbet görüldü, yeni satır yok
        val cand = now; val start = now + 10_000; val seen = now + 11_000
        assertEquals(BadgeCandidate.Result.NOT_FOUND, BadgeCandidate.resolve(cand, start, seen, rowSeenAt = now - 60_000))
    }

    @Test fun rozetAdayiYeniYolcuSatiriylaDogrulanir() {
        val cand = now; val start = now + 2_000
        assertEquals(BadgeCandidate.Result.FOUND, BadgeCandidate.resolve(cand, start, start + 1000, rowSeenAt = start + 1200))
    }

    @Test fun sohbetAcilamadiysaAdayKalir() {
        val cand = now; val start = now + 2_000
        assertEquals(BadgeCandidate.Result.UNREAD, BadgeCandidate.resolve(cand, start, chatSeenAt = now - 30_000, rowSeenAt = 0L))
    }

    @Test fun okumadanSonraGelenAdaySonrakiOkumaya() {
        val start = now; val cand = now + 3000
        assertEquals(BadgeCandidate.Result.LATER, BadgeCandidate.resolve(cand, start, start + 1000, rowSeenAt = 0L))
        assertEquals(BadgeCandidate.Result.NONE, BadgeCandidate.resolve(0L, start, start + 1000, 0L))
    }

    @Test fun adayBekledikceAranmaz() {
        // Aramadan hemen önceki kontrol: arama akışı başladıktan sonra rozet arttıysa aranmaz (v0.9.42 davranışı)
        val flowStart = now
        val block = BadgeCandidate.callBlockAt(passengerMsgAt = 0L, candidateAt = now + 1500)
        assertTrue(AutoCall.skipAfterPassengerMsg(byDriver = false, passengerMsgAt = block, flowStartAt = flowStart))
        // Sürücünün istediği arama yine yapılır
        assertFalse(AutoCall.skipAfterPassengerMsg(byDriver = true, passengerMsgAt = block, flowStartAt = flowStart))
        // Gerçek yolcu mesajı aynen sayılır
        assertEquals(now + 5, BadgeCandidate.callBlockAt(now + 5, 0L))
    }

    @Test fun yazisizOgeYaklasmaBeklemesiniAtlatmaz() {
        // Aday lastPassengerMsgAt'e yazılmadığı için yaklaşma mesajından sonra bekleme kurulur
        assertNull(AutoCall.nearWaitSkip(passengerMsgAt = 0L, nearAt = now, noAutoCall = false))
        // Gerçek metinli mesaj (v0.9.42): bekleme kurulmaz
        assertEquals("yolcu yaklaşma sırasında zaten yazdı", AutoCall.nearWaitSkip(now + 2000, now, false))
    }

    @Test fun bildirimleGelmisYazininTekrariDogrulanincaYolcuYazdiSayilir() {
        // İnceleme senaryosu: T0 "Tamam" bildirimle geldi, T1 yaklaşma mesajı (bekleme), T2 aynı yazı tekrar (rozet).
        // Satır NOTIFIED sayılsa da aday FOUND olur; yolcu yazdı anı rozet anına çekilir, bekleme düşer, aranmaz.
        val t0 = now; val t1 = now + 60_000; val t2 = now + 120_000
        val res = BadgeCandidate.resolve(t2, t2 + 500, t2 + 1500, rowSeenAt = t2 + 1600)
        assertEquals(BadgeCandidate.Result.FOUND, res)
        val msgAt = BadgeCandidate.passengerMsgAtAfter(res, t0, t2)
        assertEquals(t2, msgAt)
        assertTrue(msgAt > t1)   // pompa: lastPassengerMsgAt > waitFrom → bekleme düşer
        assertTrue(AutoCall.skipAfterPassengerMsg(byDriver = false, passengerMsgAt = msgAt, flowStartAt = t1))
    }

    @Test fun dogrulanmayanAdayYolcuYazdiSayilmaz() {
        for (r in listOf(BadgeCandidate.Result.NONE, BadgeCandidate.Result.NOT_FOUND, BadgeCandidate.Result.LATER, BadgeCandidate.Result.UNREAD))
            assertEquals(now, BadgeCandidate.passengerMsgAtAfter(r, now, now + 5000))
        // Daha yeni gerçek mesaj geri alınmaz
        assertEquals(now + 9000, BadgeCandidate.passengerMsgAtAfter(BadgeCandidate.Result.FOUND, now + 9000, now + 5000))
    }

    // ------------------------------------------------------------ 4. Ardışık kabul edilmeyen teklifler
    @Test fun dorduncuKabulEdilmeyenTekliftenSonraBirKezUyarilir() {
        var s = MissStreak.RESET
        val warns = mutableListOf<Boolean>()
        for (seq in 1L..6L) { val (n, w) = s.onMissed(seq); s = n; warns += w }
        assertEquals(listOf(false, false, false, true, false, false), warns)
        assertEquals(6, s.missed)
    }

    @Test fun ayniTeklifIkiKezSayilmaz() {
        // REDDET sonra teklif ekrandan kalktı: tek teklif
        val (a, _) = MissStreak.RESET.onMissed(1L)
        val (b, w) = a.onMissed(1L)
        assertEquals(1, b.missed)
        assertFalse(w)
        // Aynı ücret / km ile yeniden sunulan teklif (04:45:31, 04:45:51) yeni sıra numarası alır: ayrı sayılır
        assertEquals(2, b.onMissed(2L).first.missed)
    }

    @Test fun kabuldeYaDaMesgulSifirlanir() {
        var s = MissStreak.RESET
        for (seq in 1L..4L) s = s.onMissed(seq).first
        assertTrue(s.warned)
        s = MissStreak.RESET   // kabul / Meşgul
        for (seq in 5L..7L) assertFalse(s.onMissed(seq).also { s = it.first }.second)
        assertTrue(s.onMissed(8L).second)
    }

    // ------------------------------------------------------------ 5. Ekran görüntüsü hata 3
    @Test fun hata3BirKezYenidenDenenir() {
        assertTrue(ShotRetry.retry(3, retried = false))
        assertFalse(ShotRetry.retry(3, retried = true))
        assertFalse(ShotRetry.retry(1, retried = false))
    }
}
