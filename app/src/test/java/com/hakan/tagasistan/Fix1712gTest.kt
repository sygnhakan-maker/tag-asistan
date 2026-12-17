package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (15:41–15:45; v0.9.57): kabul olmayınca sürücüye söylenmiyordu (15:43:02, 15:45:07); Çağrı Kabul Oranı hiç
 * okunmuyordu; otomatik reddet yoktu. Düğüm örnekleri 13–17.12 ağaç dökümlerinden (adresler değiştirildi).
 */
class Fix1712gTest {

    private fun verdict(level: Verdict.Level, net: Double, pickup: Double? = 2.0, far: Boolean = false) =
        Verdict(Offer(230.0, pickup, 2.0), tlPerKm = net + 5, netPerKm = net, fuelTl = 20.0, packageTl = 0.0, netTl = 199.0,
            tlPerHour = null, level = level, pickupTooFar = far)

    // ------------------------------------------------------------ A3: teklif sesi
    // 15:45:07 — kârlı iş, yolcu 4,2 km (sınır 4): "Yolcu 4 kilometre uzakta" dendi, kabul edilmeyeceği söylenmedi
    @Test fun sinirAsimiOndalikliVeSebepliSoylenir() {
        val v = verdict(Verdict.Level.GOOD, 33.0, pickup = 4.2, far = true)
        val s = OfferSpeech.build(v, queued = false, multiStop = false, auto = false, autoAcceptOn = true,
            why = "yolcu 4,2 km uzakta (sınır 4)")
        assertEquals("Kârlı iş. Kilometre başı net 33 lira. Yolcu 4,2 kilometre uzakta, sınır 4. Otomatik kabul yok.", s)
        // Otomatik kabul kapalıyken de mesafe ondalığıyla okunur, ama "otomatik kabul yok" eklenmez
        val off = OfferSpeech.build(v, false, false, auto = false, autoAcceptOn = false, why = "kapalı")
        assertEquals("Kârlı iş. Kilometre başı net 33 lira. Yolcu 4,2 kilometre uzakta.", off)
        assertEquals("4,2 kilometre", Verdict.spokenDistanceExact(4.2))
        assertEquals("5 kilometre", Verdict.spokenDistanceExact(5.0))
        assertEquals("800 metre", Verdict.spokenDistanceExact(0.8))
    }

    // 15:41:36 — zarar iş (net 23): yalnız "Zarar iş…" dendi
    @Test fun zararIsteKararSeninDenir() {
        val v = verdict(Verdict.Level.BAD, 23.0)
        assertEquals("Zarar iş. Kilometre başı net 23 lira. Otomatik kabul yok, karar senin.",
            OfferSpeech.build(v, false, false, auto = false, autoAcceptOn = true, why = "zarar iş"))
        // Otomatik ret kurulduysa
        assertEquals("Zarar iş. Kilometre başı net 23 lira. Reddediyorum.",
            OfferSpeech.build(v, false, false, auto = false, autoAcceptOn = true, why = "zarar iş", rejecting = true))
        // Otomatik kabul kapalı: ek yok
        assertEquals("Zarar iş. Kilometre başı net 23 lira.",
            OfferSpeech.build(v, false, false, auto = false, autoAcceptOn = false, why = "kapalı"))
    }

    @Test fun digerSebeplerOkunurHaleGelir() {
        val ok = verdict(Verdict.Level.OK, 22.0)
        assertEquals("Makul iş. Kilometre başı net 22 lira. Otomatik kabul yok: makul iş, yalnız kârlılar otomatik.",
            OfferSpeech.build(ok, false, false, false, true, "makul iş (yalnız kârlılar otomatik)"))
        assertEquals("Sıradaki. Makul iş. Kilometre başı net 22 lira. Otomatik kabul yok: sıradaki iş, ayar kapalı.",
            OfferSpeech.build(ok, true, false, false, true, "sıradaki iş (ayar kapalı)"))
        assertEquals("ücret 180 lira, en az 200 lira", OfferSpeech.spoken("ücret ₺180 (en az ₺200)"))
        assertEquals("yolculuk 1,5 kilometre, en az 2", OfferSpeech.spoken("yolculuk 1,5 km (en az 2)"))
        assertEquals("net 18 lira, en az 20", OfferSpeech.spoken("net 18 TL/km (en az 20)"))
        // Kabul ve çoklu durak sözleri değişmedi
        val good = verdict(Verdict.Level.GOOD, 33.0)
        assertEquals("Kârlı iş. Kilometre başı net 33 lira. Kabul ediyorum.", OfferSpeech.build(good, false, false, true, true, null))
        assertEquals("Çoklu duraklı iş. 230 lira, mesafe belirsiz. Kararı sen ver.",
            OfferSpeech.build(good, false, true, false, true, "çoklu durak (mesafe belirsiz)"))
    }

    // ------------------------------------------------------------ A1/A4: "kabul edilemedi" kararı
    private val lost = OfferLost.In(sameOffer = true, alreadySaid = false, planned = true, offerBack = false, jobStarted = false,
        queuedTaken = false, tripScreen = false, acceptTapped = false, skipped = false)

    // 15:43:02 — "Kabul ediyorum." dendi, teklif 0,15 sn'de düştü, sürücüye söylenmedi
    @Test fun bekleyenKabulVarkenTeklifKalkincaSoylenir() {
        assertNull(OfferLost.silent(lost))
        assertEquals("Teklif kapandı, kabul edilemedi.", OfferLost.text(bannerSeen = false))
        assertEquals("Talep geri çekildi, kabul edilemedi.", OfferLost.text(bannerSeen = true))
    }

    @Test fun yanlisAlarmVerilmez() {
        assertNotNull(OfferLost.silent(lost.copy(jobStarted = true)))      // sürücü Martı'da kendi kabul etti
        assertNotNull(OfferLost.silent(lost.copy(tripScreen = true)))      // yolculuk ekranı göründü
        assertNotNull(OfferLost.silent(lost.copy(queuedTaken = true)))     // "sıraya alındı"
        assertNotNull(OfferLost.silent(lost.copy(offerBack = true)))       // teklif anlık kaybolup döndü
        assertNotNull(OfferLost.silent(lost.copy(acceptTapped = true)))    // Kabul'e basıldı
        assertNotNull(OfferLost.silent(lost.copy(skipped = true)))         // sürücü geçti
        assertNotNull(OfferLost.silent(lost.copy(planned = false)))        // sürücü baloncuktan iptal etti
        assertNotNull(OfferLost.silent(lost.copy(sameOffer = false)))      // yeni teklif geldi
        assertNotNull(OfferLost.silent(lost.copy(rejected = true)))        // asistan reddetti
        assertNotNull(OfferLost.silent(lost.copy(alreadySaid = true)))     // teklif başına tek bildirim
        assertNotNull(OfferLost.silent(lost.copy(driverTouchedMarti = true)))   // sürücü Martı'da kendi bastı
    }

    // ------------------------------------------------------------ B: Çağrı Kabul Oranı
    // 17.12 ana ekranı: baştaki "51%" göstergenin TERSİ, gerçek oran %49
    @Test fun anaEkrandaOnekDegilDegerOkunur() {
        val home = listOf("TAG", "51%, Çağrı Kabul Oranı\n\n%49\nOrta", "79%, Eşleşme İptal Oranı\n\n%21\nKötü",
            "Dikkat, Eşleşme İptal Oranın Yüksek!\nKabul ettiğin çağrıları iptal etmemen gerekiyor!", "Meşgul", "Müsait")
        assertEquals(49, AcceptRate.parse(home))
        assertEquals(59, AcceptRate.parse(listOf("41%, Çağrı Kabul Oranı\n\n%59\nİyi")))
        assertEquals(67, AcceptRate.parse(listOf("33%, Çağrı Kabul Oranı\n\n%67\nİyi")))
        assertEquals(75, AcceptRate.parse(listOf("25%, Çağrı Kabul Oranı\n\n%75\nÇok İyi")))
    }

    // Yüklenirken gelen yer tutucu: %100 DEĞİL, bilinmiyor
    @Test fun yerTutucuOkunmaz() {
        val loading = listOf("TAG", "100%, Çağrı Kabul Oranı\n\n-", "100%, Eşleşme İptal Oranı\n\n-",
            "Çağrı Kabul Oranını Arttır!\nGelen talepleri kabul et ve kabul oranını yüksek tut.", "Meşgul", "Müsait")
        assertNull(AcceptRate.parse(loading))
    }

    // 14.12 13:52 Profilim ekranı: ayrı düğümler
    @Test fun profilEkranindanOkunur() {
        val profile = listOf("Talepleri Yönet", "Performansım", "%56", "%14", "Çağrı Kabul Oranı", "Eşleşme İptal Oranı",
            "İyi", "Orta", "Sürücü Puanı", "4.87")
        assertEquals(56, AcceptRate.parse(profile))
        assertEquals(52, AcceptRate.parse(listOf("Performansım", "%52", "%21", "Çağrı Kabul Oranı", "Eşleşme İptal Oranı", "İyi", "Kötü")))
    }

    @Test fun eminOlunamayanBicimdeNull() {
        // Önek + değer 100 etmiyor
        assertNull(AcceptRate.parse(listOf("51%, Çağrı Kabul Oranı\n\n%59\nİyi")))
        // İptal oranı kabul oranı sanılmaz
        assertNull(AcceptRate.parse(listOf("79%, Eşleşme İptal Oranı\n\n%21\nKötü")))
        // Yalnız önek var (değer satırı yok): önek oran değildir
        assertNull(AcceptRate.parse(listOf("51%, Çağrı Kabul Oranı")))
        assertNull(AcceptRate.parse(listOf("51%, Çağrı Kabul Oranı\n\nOrta")))
        // 0..100 dışı
        assertNull(AcceptRate.parse(listOf("Çağrı Kabul Oranı\n\n%120\nİyi")))
        // Uyarı kartı ve kılavuz cümlesi oran değildir
        assertNull(AcceptRate.parse(listOf("Çağrı Kabul Oranını Arttır!\n%75\nGelen talepleri kabul et")))
        assertNull(AcceptRate.parse(listOf("Çağrı Kabul Oranı: Aldığın her 100 çağrıdan kaçını kabul ettiğini gösterir.")))
        // Profil sırası beklenen gibi değil
        assertNull(AcceptRate.parse(listOf("Performansım", "%56", "Çağrı Kabul Oranı", "%14", "Eşleşme İptal Oranı")))
        assertNull(AcceptRate.parse(listOf("Performansım", "-", "-", "Çağrı Kabul Oranı", "Eşleşme İptal Oranı")))
        // İki kaynak çelişiyor
        assertNull(AcceptRate.parse(listOf("51%, Çağrı Kabul Oranı\n\n%49\nOrta", "41%, Çağrı Kabul Oranı\n\n%59\nİyi")))
        assertNull(AcceptRate.parse(emptyList()))
        // Öneksiz ama biçim aynı: değer okunur
        assertEquals(49, AcceptRate.parse(listOf("Çağrı Kabul Oranı\n\n%49\nOrta")))
    }

    @Test fun oranKayitSatiri() {
        assertEquals("kabul %52 · önceki %49", AcceptRate.logLine(52, 49))
        assertEquals("kabul %52 · önceki bilinmiyor", AcceptRate.logLine(52, -1))
    }

    // ------------------------------------------------------------ C2: otomatik reddet kapıları
    private val now = 10 * 3_600_000L
    private val ok = AutoReject.In(enabled = true, automation = true, shiftRunning = true, sleeping = false, cleaning = false,
        phaseNone = true, queued = false, multiStop = false, level = Verdict.Level.BAD, acceptWhy = "zarar iş",
        rate = 80, rateAt = now - 44 * 60_000L, now = now, missedSinceRead = 0, rejectsSinceRead = 0, missStreak = 0,
        minRate = 75, selfDisabled = false)

    @Test fun butunKapilarTutarsaReddedilir() {
        assertNull(AutoReject.reason(ok))
        assertNull(AutoReject.reason(ok.copy(rate = 75)))                   // eşiğe eşit: reddeder
        assertNull(AutoReject.reason(ok.copy(missStreak = 1)))
        assertNull(AutoReject.reason(ok.copy(rejectsSinceRead = 2)))
    }

    @Test fun kapilarinHerBiriDurdurur() {
        assertEquals("kapalı", AutoReject.reason(ok.copy(enabled = false)))
        assertEquals("kapalı", AutoReject.reason(ok.copy(automation = false)))
        assertEquals("vardiya kapalı", AutoReject.reason(ok.copy(shiftRunning = false)))
        assertNotNull(AutoReject.reason(ok.copy(sleeping = true)))
        assertNotNull(AutoReject.reason(ok.copy(cleaning = true)))
        assertEquals("sıradaki teklif", AutoReject.reason(ok.copy(phaseNone = false)))
        assertEquals("sıradaki teklif", AutoReject.reason(ok.copy(queued = true)))
        assertEquals("çoklu durak", AutoReject.reason(ok.copy(multiStop = true)))
        assertEquals(AutoReject.OFF_WHY, AutoReject.reason(ok.copy(selfDisabled = true)))
        // 17.12 son okuma %52, eşik %75
        assertEquals("oran %52, eşik %75", AutoReject.reason(ok.copy(rate = 52)))
        assertEquals("oran okunmadı", AutoReject.reason(ok.copy(rate = -1, rateAt = 0L)))
        assertEquals("oran okunmadı", AutoReject.reason(ok.copy(rateAt = 0L)))
        assertEquals("oran 3 saatten eski", AutoReject.reason(ok.copy(rateAt = now - AutoReject.MAX_AGE_MS - 1)))
        assertNull(AutoReject.reason(ok.copy(rateAt = now - AutoReject.MAX_AGE_MS)))
        assertEquals("oran 3 saatten eski", AutoReject.reason(ok.copy(rateAt = now + 60_000)))   // saat geri alınmış
        assertEquals("üst üste 2 teklif kabul edilmedi", AutoReject.reason(ok.copy(missStreak = 2)))
        assertEquals("bu okumayla 3 otomatik ret yapıldı", AutoReject.reason(ok.copy(rejectsSinceRead = 3)))
        // Basış sonrası ekran karşılaştırılamayacaksa (boş ekran hiç görülmedi) basılmaz
        assertNotNull(AutoReject.reason(ok.copy(canVerify = false)))
    }

    // Tahmini oran = okunan − okumadan beri kaçan (teklif başına 1 puan, yalnız aşağı)
    @Test fun okumadanBeriKacanlarOraniDusurur() {
        assertEquals(77, AutoReject.estimate(80, 3))
        assertNull(AutoReject.reason(ok.copy(rate = 77, missedSinceRead = 2)))        // 75 ≥ 75
        val why = AutoReject.reason(ok.copy(rate = 77, missedSinceRead = 3))          // 74 < 75
        assertNotNull(why)
        assertTrue(why!!, why.contains("%77") && why.contains("tahmini %74") && why.contains("eşik %75"))
    }

    // Yalnız "zarar iş" sebebi reddedilir: yolcu uzak, mesafe okunamadı, makul, kârlı ASLA
    @Test fun yalnizZararIsReddedilir() {
        assertNotNull(AutoReject.reason(ok.copy(level = Verdict.Level.OK, acceptWhy = "makul iş (yalnız kârlılar otomatik)")))
        assertNotNull(AutoReject.reason(ok.copy(level = Verdict.Level.GOOD, acceptWhy = "yolcu 4,2 km uzakta (sınır 4)")))
        assertNotNull(AutoReject.reason(ok.copy(level = Verdict.Level.GOOD, acceptWhy = "yolcunun uzaklığı okunamadı")))
        assertNotNull(AutoReject.reason(ok.copy(level = Verdict.Level.GOOD, acceptWhy = null)))
        assertNotNull(AutoReject.reason(ok.copy(acceptWhy = "çoklu durak (mesafe belirsiz)")))
        assertNotNull(AutoReject.reason(ok.copy(acceptWhy = "sıradaki iş (ayar kapalı)")))
        // AutoAccept'in zarar iş sebebi sabitle aynı (kural metni değişirse bu test düşer)
        assertEquals(AutoReject.BAD_WHY, AutoAccept.reject(verdict(Verdict.Level.BAD, 10.0), AutoAccept.Rules(), false, false))
        // Kartta sebep yalnız reddedilebilecek türde (zarar) teklifte yazar
        assertTrue(AutoReject.worthTelling(ok.copy(rate = 52)))
        assertFalse(AutoReject.worthTelling(ok.copy(enabled = false)))
        assertFalse(AutoReject.worthTelling(ok.copy(level = Verdict.Level.GOOD, acceptWhy = null)))
        assertFalse(AutoReject.worthTelling(ok.copy(queued = true)))
    }

    @Test fun retBeklemesiKabulleAyniVeEnAzBirSaniye() {
        assertEquals(3000L, AutoReject.delayMs(3000L, null))
        assertEquals(AcceptTiming.delayMs(3000L, 60), AutoReject.delayMs(3000L, 60))
        assertEquals(1000L, AutoReject.delayMs(3000L, 95))
        assertEquals(1000L, AutoReject.delayMs(500L, null))
    }

    @Test fun durumSatiriVeBilgiSatiri() {
        assertEquals("Martı'daki oranın: %52 (15:22'de okundu) · eşik %75 · şu an reddetmez",
            AutoReject.statusLine(52, now - 60_000, "15:22", now, 0, 0, 75))
        assertEquals("Martı'daki oranın: %80 (15:22'de okundu) · eşik %75 · şu an zarar işi reddeder",
            AutoReject.statusLine(80, now - 60_000, "15:22", now, 0, 0, 75))
        assertTrue(AutoReject.statusLine(-1, 0L, "", now, 0, 0, 75).startsWith("Oran henüz okunmadı"))
        assertTrue(AutoReject.statusLine(80, now - 4 * 3_600_000L, "11:00", now, 0, 0, 75).contains("okuma eski"))
        assertTrue(AutoReject.statusLine(80, now - 60_000, "15:22", now, 2, 0, 75).contains("tahmini %78"))
        assertEquals("Otomatik reddet: kapalı · eşik %75 · Martı kabul oranı %52 (okuma 44 dk önce) · okumadan beri kaçan 3 · otomatik ret 0",
            AutoReject.infoLine(false, 75, 52, now - 44 * 60_000L, now, 3, 0))
        assertTrue(AutoReject.infoLine(true, 75, -1, 0L, now, 0, 0).contains("Martı kabul oranı okunmadı"))
    }

    // ------------------------------------------------------------ C4: reddet (X) düğmesi seçicisi
    private val lineRe = Regex("""^( *)\S+(?: id=\S*)?(?: text="([^"]*)")?(?: desc="([^"]*)")? \[(-?\d+),(-?\d+),(-?\d+),(-?\d+)](?: \{([^}]*)\})?$""")

    private class Row(val depth: Int, val text: String?, val desc: String?, val box: List<Int>, val click: Boolean, val passive: Boolean) {
        val kids = ArrayList<Row>()
        fun node(): RejectButton.Node = RejectButton.Node(text, desc, click, box[0], box[1], box[2], box[3], kids.map { it.node() }, !passive)
    }

    /** Recorder ağaç dökümünü (agac/…_teklif.txt biçimi) saf düğüm ağacına çevirir. */
    private fun tree(dump: String): RejectButton.Node {
        val stack = ArrayList<Row>()
        var root: Row? = null
        for (line in dump.trimEnd().lines()) {
            val m = lineRe.find(line) ?: error("okunamayan satır: $line")
            val flags = m.groupValues[8]
            val row = Row(m.groupValues[1].length / 2, m.groups[2]?.value, m.groups[3]?.value,
                (4..7).map { m.groupValues[it].toInt() }, flags.contains("tıkla"), flags.contains("pasif"))
            while (stack.isNotEmpty() && stack.last().depth >= row.depth) stack.removeAt(stack.size - 1)
            if (stack.isEmpty()) root = row else stack.last().kids += row
            stack += row
        }
        return root!!.node()
    }

    private val head = """
FrameLayout [0,0,1080,2340]
  View id= [0,0,1080,2340]
    View id= desc="1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!" [0,0,1080,125] {tıkla}
    View id= [0,0,1080,2340]
      FrameLayout [0,0,1080,2340] {tıkla}
        TextureView desc="Google Haritası" [0,0,1080,2340] {tıkla}
          View desc="Harita İşaretleyici" [480,847,615,982] {tıkla}
""".trim('\n')

    private val tail = """
    View id= desc="Bu yolculukta yolcu, güvenlik amacıyla ses kaydı başlatabilir." [90,1792,990,2006] {tıkla}
    Button id= desc="-8%, Kabul et" [90,2051,990,2208] {tıkla}
""".trim('\n')

    // 17.12 15:41:36 teklifi (agac/1217_154136_927_teklif.txt)
    private val normalCard = """
    View id= [90,892,990,1792]
      View id= desc="Sana Özel" [124,909,314,965]
      View id= [889,892,990,993] {tıkla}
      View id= desc="₺230" [90,1016,360,1151]
      ImageView id= [113,1201,158,1246]
      View id= desc="Standart" [169,1196,335,1252]
      ImageView id= [90,1314,141,1364]
      View id= desc="4.92" [152,1311,228,1367]
      View id= desc="8 dk (3.3 km) uzaklıkta" [169,1437,755,1513]
      View id= desc="PENDIK, Örnek Sokak No:1" [169,1513,744,1581]
      View id= desc="12 dk (5 km) uzaklıkta" [169,1626,728,1702]
      View id= desc="PENDIK, Deneme Sokak No:2" [169,1702,775,1769]
""".trim('\n')

    private fun screen(card: String, head: String = this.head, tail: String = this.tail) = tree("$head\n$card\n$tail")

    @Test fun normalKarttaXBulunur() {
        val r = RejectButton.find(screen(normalCard), 1080, 2340)
        assertNull(r.why, r.why)
        assertEquals("[889,892,990,993]", r.node!!.bounds())
        assertEquals("[90,892,990,1792]", r.card!!.bounds())
    }

    // 13.12 15:58:31 — çarpanlı kart: "Sana Özel" → "1.1x" → ImageView → X → ücret
    @Test fun carpanliKarttaXBulunur() {
        val card = normalCard.replace("""      View id= [889,892,990,993] {tıkla}""",
            """      View id= desc="1.1x" [404,909,462,965]
      ImageView id= [473,911,524,962]
      View id= [889,892,990,993] {tıkla}""")
        val r = RejectButton.find(screen(card), 1080, 2340)
        assertNull(r.why, r.why)
        assertEquals("[889,892,990,993]", r.node!!.bounds())
    }

    // 14.12 22:25:56 — çoklu durak: kart yukarı uzar ([90,768,…]), altta tıklanabilir "Çoklu Durak" düğümü var
    @Test fun cokluDuraktaYalnizXSecilir() {
        val card = """
    View id= [90,768,990,1792]
      View id= desc="Sana Özel" [124,785,314,841]
      View id= [889,768,990,869] {tıkla}
      View id= desc="₺202" [90,892,359,1027]
      View id= desc="5 dk (2.7 km) uzaklıkta" [169,1314,749,1390]
      View id= desc="ÜMRANIYE, Örnek Cd No:1" [169,1390,990,1457]
      View id= desc="3 dk (1 km) uzaklıkta" [169,1502,696,1578]
      View id= desc="ÜMRANIYE, Deneme Sokak" [169,1578,747,1646]
      ImageView id= desc="Çoklu Durak" [90,1702,489,1792] {tıkla}
""".trim('\n')
        val r = RejectButton.find(screen(card), 1080, 2340)
        assertNull(r.why, r.why)
        assertEquals("[889,768,990,869]", r.node!!.bounds())   // sabit [889,892,990,993] değil
    }

    // 16.12 03:55:58 — pencere geçiş animasyonu: kök tam ekran değil, kart ile X sınırları birbirini tutmuyor
    @Test fun animasyonKaresindeBasilmaz() {
        val animHead = """
FrameLayout [50,10,1121,2330]
  View id= [19,5,1094,2335]
    View id= desc="1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!" [19,5,1094,102] {tıkla}
""".trim('\n')
        val animCard = normalCard.replace("View id= [90,892,990,1792]", "View id= [108,893,1004,1789]")
        val animTail = """
    View id= desc="Bu yolculukta yolcu, güvenlik amacıyla ses kaydı başlatabilir." [108,1789,1004,2002] {tıkla}
    Button id= desc="61%, Kabul et" [108,2047,1004,2203] {tıkla}
""".trim('\n')
        val r = RejectButton.find(screen(animCard, animHead, animTail), 1080, 2340)
        assertNull(r.node)
        assertTrue(r.why!!, r.why!!.contains("tam ekran değil"))
        // Kök tam ekran görünse bile kart / X sınırları tutarsızsa basılmaz
        val r2 = RejectButton.find(screen(animCard, tail = animTail), 1080, 2340)
        assertNull(r2.node)
        assertTrue(r2.why!!, r2.why!!.contains("sağ üst köşesinde değil"))
    }

    @Test fun ikiAdaydaYaDaAdaysizBasilmaz() {
        // Kartta ikinci bir yazısız tıklanabilir düğüm (Martı güncellemesi: bilgi / favori düğmesi)
        val two = normalCard.replace("""      View id= desc="Sana Özel" [124,909,314,965]""",
            """      View id= desc="Sana Özel" [124,909,314,965]
      View id= [780,892,881,993] {tıkla}""")
        val r = RejectButton.find(screen(two), 1080, 2340)
        assertNull(r.node)
        assertTrue(r.why!!, r.why!!.contains("aday 2 adet"))
        // X yok
        val none = normalCard.replace("      View id= [889,892,990,993] {tıkla}\n", "")
        assertTrue(RejectButton.find(screen(none), 1080, 2340).why!!.contains("aday 0 adet"))
    }

    @Test fun sartlardanBiriTutmazsaBasilmaz() {
        fun why(card: String, tail: String = this.tail) = RejectButton.find(screen(card, tail = tail), 1080, 2340).let { assertNull(it.node); it.why!! }
        val x = "View id= [889,892,990,993] {tıkla}"
        // Büyük düğüm
        assertTrue(why(normalCard.replace(x, "View id= [690,892,990,1192] {tıkla}")).contains("küçük değil"))
        // Kare değil
        assertTrue(why(normalCard.replace(x, "View id= [840,892,990,952] {tıkla}")).contains("kare değil"))
        // Sağ üst köşede değil (sol üstte)
        assertTrue(why(normalCard.replace(x, "View id= [90,892,191,993] {tıkla}")).contains("sağ üst köşesinde değil"))
        // Sonraki kardeş ücret değil
        val moved = normalCard.replace("      $x\n", "").replace("""      View id= desc="₺230" [90,1016,360,1151]""",
            """      View id= desc="₺230" [90,1016,360,1151]
      $x""")
        assertTrue(why(moved).contains("ücret değil"))
        // Pasif düğme
        assertTrue(why(normalCard.replace(x, "View id= [889,892,990,993] {tıkla pasif}")).contains("pasif"))
        // Açıklaması olan düğme (ör. "Kapat") yazısız aday sayılmaz: emin değilsek basılmaz
        assertTrue(why(normalCard.replace(x, """View id= desc="Bilgi" [889,892,990,993] {tıkla}""")).contains("aday 0 adet"))
        // Kabul et düğmesi yoksa teklif ekranı değildir
        assertTrue(why(normalCard, tail = tail.lines().first()).contains("Kabul et düğmesi 0 adet"))
        // Ekran boyutu bilinmiyor
        assertNull(RejectButton.find(screen(normalCard), 0, 0).node)
        // Yatay / farklı ekran: kök ekranla aynı değil
        assertNull(RejectButton.find(screen(normalCard), 2340, 1080).node)
    }

    // ------------------------------------------------------------ C5: basış sonrası ekran
    private val offerTexts = listOf("1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!", "Google Haritası", "Harita İşaretleyici",
        "Sana Özel", "₺230", "Standart", "4.92", "8 dk (3.3 km) uzaklıkta", "12 dk (5 km) uzaklıkta", "-8%, Kabul et")
    // 15:45:17.913 — teklif kalkınca dönen harita ekranı
    private val idleMap = listOf("1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!", "Google Haritası", "Harita İşaretleyici",
        "Gümüş", "Ödüller", "Davet Et", "Meşgul", "Müsait", "TAG\nYolcu aranıyor\nNereye?\nİstanbul, İstanbul")
    private val seen = (idleMap.dropLast(1) + "TAG\nÇevrimiçisin\nNereye?\nİstanbul, İstanbul").toSet()

    @Test fun teklifKalkipBilinenEkranGelinceReddedildi() {
        assertEquals(RejectCheck.Outcome.GONE, RejectCheck.check(idleMap, offerTexts, seen).outcome)
        // "Bu talep artık geçerli değil" şeridi olağandır
        assertEquals(RejectCheck.Outcome.GONE, RejectCheck.check(idleMap + "Bu talep artık geçerli değil", offerTexts, seen).outcome)
    }

    @Test fun teklifDuruyorsaYaDaTaninmayanEkrandaBeklenmedik() {
        assertEquals(RejectCheck.Outcome.STILL, RejectCheck.check(offerTexts, offerTexts, seen).outcome)
        assertEquals(RejectCheck.Outcome.UNREADABLE, RejectCheck.check(emptyList(), offerTexts, seen).outcome)
        // Onay / sebep penceresi ana ekranın üstünde açıldı: daha önce görülmemiş yazılar
        val dialog = RejectCheck.check(idleMap + listOf("Talebi reddetmek istediğine emin misin?", "Evet", "Vazgeç"), offerTexts, seen)
        assertEquals(RejectCheck.Outcome.UNKNOWN, dialog.outcome)
        assertEquals(listOf("Talebi reddetmek istediğine emin misin?", "Evet", "Vazgeç"), dialog.fresh)
        // Yalnız pencere (ayrı pencere kökü): boş ekran değil
        assertEquals(RejectCheck.Outcome.UNKNOWN, RejectCheck.check(listOf("Neden reddediyorsun?", "Uzak", "Gönder"), offerTexts, seen).outcome)
        // 15:45:17.410 — geçiş karesi (yalnız üst şerit): henüz boş ekran sayılmaz, izleme sürer
        assertEquals(RejectCheck.Outcome.UNKNOWN, RejectCheck.check(listOf("1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!"), offerTexts, seen).outcome)
        // Bu oturumda boş ekran hiç görülmediyse (karşılaştırma yok) emin olunamaz
        assertEquals(RejectCheck.Outcome.UNKNOWN, RejectCheck.check(idleMap, offerTexts, emptySet()).outcome)
    }
}
