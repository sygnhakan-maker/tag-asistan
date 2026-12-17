package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 incelemesi (v0.9.59 çıkmadan): gizli modda "Otomatik kabul yok" / "Reddediyorum" duyulmuyordu; sürücünün
 * Martı'daki kendi dokunuşu bekleyen reddi durdurmuyordu; basış öncesi "düğüm değişti mi" denetimi etkisizdi; iptal
 * edilen kabul teklif dönünce yeniden kurulmuyordu; ayar sayfasındaki durum satırı kapalıyken çelişiyordu; oran okuma
 * kararı testsizdi.
 */
class Fix1712fTest {

    // ------------------------------------------------------------ gizli modda da söylenecek teklif sesi
    // 15:45:07 — "[SES] Gizli mod (Kârlı iş sesi): …": cümle söylenmedi, yalnız ton çaldı
    @Test fun kabulYokSebebiIsYokkenGizliModdaDaSoylenir() {
        assertTrue(OfferSpeech.aloud(queued = false, multiStop = false, auto = false, autoAcceptOn = true, why = "yolcu 4,2 km uzakta (sınır 4)"))
        assertTrue(OfferSpeech.aloud(false, false, auto = false, autoAcceptOn = true, why = "zarar iş"))
        // Otomatik ret kurulduysa ("Reddediyorum."): otomatik kabul ayarı kapalı olsa da
        assertTrue(OfferSpeech.aloud(false, false, auto = false, autoAcceptOn = false, why = "kapalı", rejecting = true))
    }

    @Test fun ekYokkenVeSiradakiTeklifteTonKalir() {
        // Otomatik kabul ediliyor: eskisi gibi ton
        assertFalse(OfferSpeech.aloud(false, false, auto = true, autoAcceptOn = true, why = null))
        // Otomatik kabul kapalı: ek söylenmez, ton
        assertFalse(OfferSpeech.aloud(false, false, auto = false, autoAcceptOn = false, why = "kapalı"))
        assertFalse(OfferSpeech.aloud(false, false, auto = false, autoAcceptOn = true, why = "kapalı"))
        // Sıradaki teklif (yolcu araçta) ve çoklu durak (ek yok)
        assertFalse(OfferSpeech.aloud(queued = true, multiStop = false, auto = false, autoAcceptOn = true, why = "sıradaki iş (ayar kapalı)"))
        assertFalse(OfferSpeech.aloud(false, multiStop = true, auto = false, autoAcceptOn = true, why = "çoklu durak (mesafe belirsiz)"))
    }

    // ------------------------------------------------------------ basmadan hemen önceki kapılar
    private val tap = AutoReject.Tap(enabled = true, selfDisabled = false, shiftRunning = true, sleeping = false, cleaning = false,
        phaseNone = true, acceptTapped = false, skipped = false, martiTouched = false)

    // 14:05:00.590 Kabul basışı → 14:05:02.118 yolculuk ekranı: arada phase NONE; sürücünün kendi basışı reddi durdurmalı
    @Test fun surucuMartiyaDokunduysaXeBasilmaz() {
        assertNull(AutoReject.tapStop(tap))
        assertEquals("sürücü Martı'ya dokundu", AutoReject.tapStop(tap.copy(martiTouched = true)))
    }

    @Test fun basisOncesiKapilarinHerBiriDurdurur() {
        assertEquals("ayar kapandı", AutoReject.tapStop(tap.copy(enabled = false)))
        assertEquals(AutoReject.OFF_WHY, AutoReject.tapStop(tap.copy(selfDisabled = true)))
        assertEquals("vardiya kapalı", AutoReject.tapStop(tap.copy(shiftRunning = false)))
        assertNotNull(AutoReject.tapStop(tap.copy(sleeping = true)))
        assertNotNull(AutoReject.tapStop(tap.copy(cleaning = true)))
        assertEquals("iş başladı", AutoReject.tapStop(tap.copy(phaseNone = false)))
        assertEquals("Kabul'e basıldı", AutoReject.tapStop(tap.copy(acceptTapped = true)))
        assertEquals("sürücü geçti", AutoReject.tapStop(tap.copy(skipped = true)))
    }

    // ------------------------------------------------------------ yenilenen düğüm adayla aynı mı
    private fun x(l: Int = 889, t: Int = 892, r: Int = 990, b: Int = 993, text: String? = null, desc: String? = null,
                  click: Boolean = true, enabled: Boolean = true, kids: List<RejectButton.Node> = emptyList()) =
        RejectButton.Node(text, desc, click, l, t, r, b, kids, enabled)

    @Test fun yenilenenDugumAyniysaBasilir() {
        assertTrue(RejectButton.unchanged(x(), x()))
    }

    // Kart yeni teklifle yeniden çizildi: X kaydı (çoklu durakta kartın üstü 768), ya da düğüm başka bir şeye dönüştü
    @Test fun yenilenenDugumDegistiyseBasilmaz() {
        assertFalse(RejectButton.unchanged(x(), x(t = 768, b = 869)))
        assertFalse(RejectButton.unchanged(x(), x(l = 890)))
        assertFalse(RejectButton.unchanged(x(), x(text = "₺230")))
        assertFalse(RejectButton.unchanged(x(), x(desc = "Çoklu Durak")))
        assertFalse(RejectButton.unchanged(x(), x(click = false)))
        assertFalse(RejectButton.unchanged(x(), x(enabled = false)))
        assertFalse(RejectButton.unchanged(x(), x(kids = listOf(x()))))
    }

    // ------------------------------------------------------------ iptal edilen kabul, teklif dönünce yeniden kurulur
    private val back = OfferLost.Back(cancelledForThis = true, alreadyRearmed = false, pending = false, stillAuto = true,
        sameState = true, skipped = false, acceptTapped = false, driverActed = false)

    @Test fun teklifDonunceKabulYenidenKurulur() {
        assertTrue(OfferLost.rearm(back))
        assertEquals("Teklif yeniden geldi. Kabul ediyorum.", OfferLost.BACK_SPEECH + OfferSpeech.ACCEPT)
    }

    @Test fun yenidenKurmaGuvenliTaraftaKalir() {
        assertFalse(OfferLost.rearm(back.copy(cancelledForThis = false)))   // kabul bu teklif için iptal edilmemişti
        assertFalse(OfferLost.rearm(back.copy(alreadyRearmed = true)))      // teklif başına bir kez
        assertFalse(OfferLost.rearm(back.copy(pending = true)))
        assertFalse(OfferLost.rearm(back.copy(stillAuto = false)))          // ayar kapandı / vardiya bitti / kural tutmuyor
        assertFalse(OfferLost.rearm(back.copy(sameState = false)))          // arada iş başladı
        assertFalse(OfferLost.rearm(back.copy(skipped = true)))             // sürücü REDDET dedi
        assertFalse(OfferLost.rearm(back.copy(acceptTapped = true)))
        assertFalse(OfferLost.rearm(back.copy(driverActed = true)))         // sürücü vazgeçirdi / Martı'ya dokundu
    }

    // ------------------------------------------------------------ ayar sayfasındaki durum satırı
    private val now = 1_800_000_000_000L

    // Kapalı + oran yeterli: "Otomatik reddet kapalı. … şu an zarar işi reddeder" diye çelişiyordu
    @Test fun kapaliykenDurumSatiriKosulluYazar() {
        assertEquals("Otomatik reddet kapalı. Martı'daki oranın: %80 (15:22'de okundu) · eşik %75 · açarsan şu an zarar işi reddeder",
            AutoReject.statusLine(80, now - 60_000, "15:22", now, 0, 0, 75, enabled = false))
        assertEquals("Otomatik reddet kapalı. Martı'daki oranın: %52 (15:22'de okundu) · eşik %75 · açsan da şu an reddetmez",
            AutoReject.statusLine(52, now - 60_000, "15:22", now, 0, 0, 75, enabled = false))
        assertEquals("Otomatik reddet kapalı. Oran henüz okunmadı: Martı'da Meşgul ekranına bir kez bak",
            AutoReject.statusLine(-1, 0L, "", now, 0, 0, 75, enabled = false))
        val safe = AutoReject.statusLine(80, now - 60_000, "15:22", now, 0, 0, 75, enabled = false, otherWhy = "güvenli mod açık")
        assertTrue(safe.endsWith("oran yeterli, ama açsan da şu an reddetmez (güvenli mod açık)"))
        assertFalse(safe.contains("zarar işi reddeder"))
    }

    @Test fun acikkenOranDisindakiEngelDeYazilir() {
        assertTrue(AutoReject.statusLine(80, now - 60_000, "15:22", now, 0, 0, 75).endsWith("şu an zarar işi reddeder"))
        val off = AutoReject.statusLine(80, now - 60_000, "15:22", now, 0, 0, 75, enabled = true,
            otherWhy = AutoReject.liveWhy(selfDisabled = true, shiftRunning = true, missStreak = 0, canVerify = true))
        assertTrue(off.endsWith("oran yeterli, ama şu an reddetmez (${AutoReject.OFF_WHY})"))
        // Oran yetersizse asıl sebep orandır
        assertTrue(AutoReject.statusLine(52, now - 60_000, "15:22", now, 0, 0, 75, true, "vardiya kapalı").endsWith("şu an reddetmez"))
        assertNull(AutoReject.liveWhy(false, true, 1, true))
        assertEquals("vardiya kapalı", AutoReject.liveWhy(false, false, 0, true))
        assertEquals("üst üste 2 teklif kabul edilmedi", AutoReject.liveWhy(false, true, 2, true))
        assertNotNull(AutoReject.liveWhy(false, true, 0, canVerify = false))
    }

    // liveWhy metinleri reason() ile aynı kalsın
    @Test fun canliSebepMetinleriKapilarlaAyni() {
        val i = AutoReject.In(enabled = true, automation = true, shiftRunning = true, sleeping = false, cleaning = false,
            phaseNone = true, queued = false, multiStop = false, level = Verdict.Level.BAD, acceptWhy = AutoReject.BAD_WHY,
            rate = 80, rateAt = now - 60_000, now = now, missedSinceRead = 0, rejectsSinceRead = 0, missStreak = 0,
            minRate = 75, selfDisabled = false)
        assertNull(AutoReject.reason(i))
        assertEquals(AutoReject.reason(i.copy(selfDisabled = true)), AutoReject.liveWhy(true, true, 0, true))
        assertEquals(AutoReject.reason(i.copy(shiftRunning = false)), AutoReject.liveWhy(false, false, 0, true))
        assertEquals(AutoReject.reason(i.copy(missStreak = 3)), AutoReject.liveWhy(false, true, 3, true))
        assertEquals(AutoReject.reason(i.copy(canVerify = false)), AutoReject.liveWhy(false, true, 0, false))
    }

    // ------------------------------------------------------------ B2: okuma kararı
    @Test fun ilkOkumaVeDegisenOranYazilirKaydaGecer() {
        assertEquals(AcceptRate.Read(true, "kabul %52 · önceki bilinmiyor"), AcceptRate.onRead(-1, 0L, 52, now))
        // 17.12 14:55: %49 → %52 (0,5 sn içinde): değer değiştiyse süreye bakılmaz
        assertEquals(AcceptRate.Read(true, "kabul %52 · önceki %49"), AcceptRate.onRead(49, now - 500, 52, now))
    }

    // Ana ekran açıkken 0,4 sn'de bir okunur: sayaçlar her olayda sıfırlanırsa tahmini oran hiç düşmez
    @Test fun ayniOranOtuzSaniyeIcindeYazilmazSayaclarSifirlanmaz() {
        assertEquals(AcceptRate.Read(false, null), AcceptRate.onRead(52, now - 400, 52, now))
        assertEquals(AcceptRate.Read(false, null), AcceptRate.onRead(52, now - 30_000, 52, now))
    }

    @Test fun ayniOranSonradanYenidenOkununcaTazelenirAmaKaydaYazilmaz() {
        // Yeni okuma: okuma anı tazelenir, sayaçlar sıfırlanır; değer aynı olduğundan kayıt satırı yok
        assertEquals(AcceptRate.Read(true, null), AcceptRate.onRead(52, now - 30_001, 52, now))
        // Saat geri alınmış (eski okuma gelecekte görünüyor): yeniden yazılır
        assertEquals(AcceptRate.Read(true, null), AcceptRate.onRead(52, now + 60_000, 52, now))
    }

    @Test fun gecersizOranYazilmaz() {
        assertEquals(AcceptRate.Read(false, null), AcceptRate.onRead(52, now - 60_000, 101, now))
        assertEquals(AcceptRate.Read(false, null), AcceptRate.onRead(52, now - 60_000, -1, now))
    }

    // B3 tahmini: okumadan beri kaçan her teklif 1 puan düşer; okuma başına en çok 3 ret
    @Test fun sayaclarEsikKapisiniEtkiler() {
        assertNull(AutoReject.rateReason(77, now - 60_000, now, missedSinceRead = 2, rejectsSinceRead = 2, minRate = 75))
        assertNotNull(AutoReject.rateReason(77, now - 60_000, now, missedSinceRead = 3, rejectsSinceRead = 2, minRate = 75))
        assertNotNull(AutoReject.rateReason(90, now - 60_000, now, missedSinceRead = 3, rejectsSinceRead = 3, minRate = 75))
    }
}
