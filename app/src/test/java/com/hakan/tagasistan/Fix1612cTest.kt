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
 * 16.12 02:57 ve 03:27 kayıtları (v0.9.42): iş yokken sürücünün Haritalar kullanımı kayda girdi; "Uzak Eşleşme
 * Bonusu"lu işte Martı'nın mesafesi okunamadı, rota karşılaştırılmadan "doğrulandı" dendi; iptalde asistanın rotası açık
 * kaldı; Martı kendiliğinden Meşgul'e düştü; sesli özette brüt km başı söylendi.
 */
@RunWith(RobolectricTestRunner::class)
class Fix1612cTest {

    // ------------------------------------------------------------ 1. iş yokken Haritalar kaydedilmez
    @Test fun isYokkenHaritalarKisiseldir() {
        assertTrue(MapsPrivacy.personal(phaseNone = true, flowRunning = false))
    }

    @Test fun isVarkenYaDaAkisSurerkenHaritalarKaydedilir() {
        // Yaklaşma / rota: iş var
        assertFalse(MapsPrivacy.personal(phaseNone = false, flowRunning = false))
        assertFalse(MapsPrivacy.personal(phaseNone = false, flowRunning = true))
        // İptal sonrası Haritalar temizliği: iş yok ama asistanın akışı sürüyor
        assertFalse(MapsPrivacy.personal(phaseNone = true, flowRunning = true))
    }

    // ------------------------------------------------------------ 2. Martı mesafesi yoksa teklifinki
    @Test fun paneldeMesafeYoksaTeklifinAlisMesafesi() {
        // 03:21:42 "Martı: ? km"; teklifte yolcu ~9 km uzaktaydı
        assertEquals(8.9, RouteCheck.martiKm(legKm = null, offerPickupKm = 8.9, drop = false)!!, 0.001)
        // Panel okunduysa onunki geçerli
        assertEquals(8.4, RouteCheck.martiKm(8.4, 8.9, false)!!, 0.001)
        // Varış bacağında teklifin alış mesafesi kullanılmaz
        assertNull(RouteCheck.martiKm(null, 8.9, drop = true))
        assertNull(RouteCheck.martiKm(null, null, false))
        assertNull(RouteCheck.martiKm(null, 0.0, false))
    }

    @Test fun teklifMesafesiyleRotaKarsilastirilir() {
        // Teklif 8,9 km · Haritalar 8,6 km: uyuşur ve karşılaştırılmıştır
        val r = RouteCheck.check(8.9, 8.6, "", "", true)
        assertTrue(r.ok); assertTrue(r.compared)
        // Teklif 3 km · Haritalar 19 km (sürücünün eski navigasyonu): uyuşmaz
        assertFalse(RouteCheck.check(3.0, 19.0, "", "", true).ok)
    }

    @Test fun veriYoksaKarsilastirilamadiAmaAkisAyni() {
        val r = RouteCheck.check(null, 8.6, "", "", true)
        assertTrue(r.ok)          // akış eskisi gibi sürer
        assertFalse(r.compared)   // kayda "karşılaştırılamadı" yazılır
        assertFalse(RouteCheck.check(5.0, null, "", "", true).compared)
        // Önceki adres yakalaması aynı kalır
        assertFalse(RouteCheck.check(null, 8.6, "Kadıköy", "Kadıköy", true).ok)
    }

    // ------------------------------------------------------------ 3. iptalde Haritalar temizliği
    @Test fun asistaninRotasiIptaldeTemizlenir() {
        assertNull(CancelCleanup.skip(assistantRoute = true, driverOwns = false, inCall = false, nextJob = false,
            sleeping = false, cleaning = false))
    }

    @Test fun surucununRotasinaDokunulmaz() {
        // Asistan rota açmadı: Haritalar'daki rota sürücünün kendisinindir
        assertNotNull(CancelCleanup.skip(false, false, false, false, false, false))
        // Rota sürücüye geçmişti / navigasyonu sürücü kapatıp kendi kurmuş olabilir
        assertNotNull(CancelCleanup.skip(true, driverOwns = true, inCall = false, nextJob = false, sleeping = false, cleaning = false))
    }

    @Test fun gorusmeSiradakiIsVeUykudaAtlanir() {
        assertNotNull(CancelCleanup.skip(true, false, inCall = true, nextJob = false, sleeping = false, cleaning = false))
        assertNotNull(CancelCleanup.skip(true, false, inCall = false, nextJob = true, sleeping = false, cleaning = false))
        assertNotNull(CancelCleanup.skip(true, false, inCall = false, nextJob = false, sleeping = true, cleaning = false))
        assertNotNull(CancelCleanup.skip(true, false, inCall = false, nextJob = false, sleeping = false, cleaning = true))
    }

    @Test fun teklifVeyaOtomatikKabulVarkenHaritalarAcilmaz() {
        // 16.12 kaydı: iptalden hemen sonra gelen teklif varken Haritalar teklifin üstüne açılıyordu
        assertNotNull(CancelCleanup.skip(true, false, inCall = false, nextJob = false, sleeping = false, cleaning = false,
            offer = true))
        assertNull(CancelCleanup.skip(true, false, inCall = false, nextJob = false, sleeping = false, cleaning = false,
            offer = false))
    }

    @Test fun rotaAcildiktanSonraKapatildiysaSurucununSayilir() {
        val o = RouteOwner()
        assertFalse(o.closedAfter(0L))       // asistan rota açmadı
        assertFalse(o.closedAfter(10_000L))
        // Asistanın rotası 10 sn'de açıldı, 50 sn'de sürücü navigasyonu kapattı (sonra kendi rotasını kurmuş olabilir)
        o.navClosed(50_000L, byDriver = true, canEnter = false)
        assertTrue(o.closedAfter(10_000L))
        // Kapatma asistanın rotasından önceyse (eski rotayı kapat adımı) sayılmaz
        assertFalse(o.closedAfter(60_000L))
        o.newLeg()
        assertFalse(o.closedAfter(10_000L))
    }

    // ------------------------------------------------------------ 5. kendiliğinden Meşgul uyarısı
    @Test fun kendiliğindenMesguldeUyarilir() {
        // 02:43:01: vardiya açık, kimse basmadı
        assertTrue(BusyWatch.warn(busyByDriverAt = 0L, shiftActive = true, sleeping = false, cleaning = false,
            martiTouchAt = 0L, lastWarnAt = 0L, now = 100_000L))
    }

    @Test fun surucuBastiysaUykudaYaDaVardiyaKapaliysaUyarilmaz() {
        val now = 100_000L
        // Perdeden Meşgul'e sürücü bastı
        assertFalse(BusyWatch.warn(90_000L, true, false, false, 0L, 0L, now))
        // Martı'da Meşgul'e sürücü kendi bastı (az önce Martı'ya dokundu)
        assertFalse(BusyWatch.warn(0L, true, false, false, martiTouchAt = 95_000L, lastWarnAt = 0L, now = now))
        // Hızlı temizlik sonrası uyku / temizlik sürüyor
        assertFalse(BusyWatch.warn(0L, true, sleeping = true, cleaning = false, martiTouchAt = 0L, lastWarnAt = 0L, now = now))
        assertFalse(BusyWatch.warn(0L, true, sleeping = false, cleaning = true, martiTouchAt = 0L, lastWarnAt = 0L, now = now))
        // Vardiya kapalı
        assertFalse(BusyWatch.warn(0L, shiftActive = false, sleeping = false, cleaning = false, martiTouchAt = 0L, lastWarnAt = 0L, now = now))
    }

    @Test fun uyariSikTekrarlanmaz() {
        assertFalse(BusyWatch.warn(0L, true, false, false, 0L, lastWarnAt = 60_000L, now = 100_000L))
        assertTrue(BusyWatch.warn(0L, true, false, false, 0L, lastWarnAt = 60_000L, now = 60_000L + BusyWatch.REPEAT_MS + 1))
        // Dokunuş eskiyse uyarılır
        assertTrue(BusyWatch.warn(0L, true, false, false, martiTouchAt = 1_000L, lastWarnAt = 0L, now = 100_000L))
    }

    // ------------------------------------------------------------ 7. sesli özet net km başı
    @Test fun sesliOzetNetKmBasiniSoyler() {
        val v = Verdict(Offer(415.0, 8.8, 8.0, bonusTl = 50.0), tlPerKm = 24.7, netPerKm = 20.1, fuelTl = 77.0,
            packageTl = 0.0, netTl = 338.0, tlPerHour = 1040.0, level = Verdict.Level.BAD, pickupTooFar = true)
        val s = v.speech()
        assertTrue(s, s.contains("Kilometre başı net 20 lira."))
        assertFalse(s, s.contains("25 lira"))
        assertTrue(s, s.startsWith("Zarar iş."))
    }
}
