package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v0.9.87 durak modu, 1. aşama: kâtibin WhatsApp'tan attığı işin tanınması, işin km / litre / yakıt hesabı, durak
 * yolcularının geçmişi ve yolcuya giden mesajlar. Numaralar ve adlar uydurmadır.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DurakTest {
    private val stand = "Turkuaz Taksi"

    @Test fun jobFromScreenshotShape() {
        val p = Durak.parseJob("05321234567\nBULGURLU BAĞCILAR 1100 TL TURKUAZ TAKSİ", stand)!!
        assertEquals("905321234567", p.phone)
        assertEquals(1100, p.price)
        assertEquals("Bulgurlu Bağcılar", p.route)
        assertEquals("Bulgurlu" to "Bağcılar", p.pickup to p.drop)
    }

    @Test fun jobWithSpacedNumberAndStar() {
        val p = Durak.parseJob("0530 111 22 33\nCEKMEKOY MERDİVENKOY 700 TL\nTURKUAZ TAKSİ*", stand)!!
        assertEquals("905301112233", p.phone)
        assertEquals(700, p.price)
        assertEquals("Cekmekoy Merdivenkoy", p.route)
        assertEquals("Cekmekoy", p.pickup)
    }

    @Test fun jobVariants() {
        assertEquals(850, Durak.parseJob("+90 532 123 45 67 Kadıköy - Ataşehir ₺850", stand)!!.price)
        Durak.parseJob("+90 532 123 45 67 Kadıköy - Ataşehir ₺850", stand)!!.let {
            assertEquals("Kadıköy" to "Ataşehir", it.pickup to it.drop)
        }
        assertEquals(1250, Durak.parseJob("5321234567 ümraniye sabiha gökçen 1.250 tl", stand)!!.price)
        Durak.parseJob("5321234567 ümraniye sabiha gökçen 1.250 tl", stand)!!.let {
            assertEquals("Ümraniye Sabiha Gökçen", it.route)
            assertEquals("" to "", it.pickup to it.drop) // üç kelime: alış / varış tahmin edilmez
        }
        // ücretsiz iş: numara var, ücret yok → iş sayılır ama ücret bilinmez (kendiliğinden "Tamamdır" yazılmaz)
        val noPrice = Durak.parseJob("0532 123 45 67 Taşdelen Sultanbeyli", stand)!!
        assertNull(noPrice.price)
        assertEquals("Taşdelen Sultanbeyli", noPrice.route)
    }

    @Test fun notAJob() {
        assertNull(Durak.parseJob("ABİ NERDESİN", stand))
        assertNull(Durak.parseJob("VARMADAN DK YAZ", stand))
        // durak hesabının IBAN'ı numara sanılmaz
        assertNull(Durak.parseJob("DURAK HESABI\nAHMET YILMAZ\nTR12 0001 0002 0003 0004 0005 06", stand))
        assertNull(Durak.phoneIn("TR12 0001 0002 0003 0004 0005 06"))
        // 50 TL altı ve 20.000 üstü ücret değildir
        assertNull(Durak.priceIn("12 TL"))
        assertNull(Durak.priceIn("50000 TL"))
    }

    @Test fun cancelWords() {
        assertTrue(Durak.isCancel("ABİ UZAK SNA\nYANLIŞ ATTIM"))
        assertTrue(Durak.isCancel("iptal oldu abi"))
        assertTrue(Durak.isCancel("Müşteri vazgeçti"))
        assertFalse(Durak.isCancel("KAÇ DK"))
        assertFalse(Durak.isCancel("Bİ KONUM AL ABİ"))
    }

    @Test fun dispatcherMatch() {
        val list = listOf(Durak.Dispatcher("905551112233", "Kâtip", "TURKUAZ SİSTEM"))
        assertNotNull(Durak.findDispatcher(list, "TURKUAZ SİSTEM"))
        assertNotNull(Durak.findDispatcher(list, "Turkuaz Sistem (3 mesaj)"))
        assertNotNull(Durak.findDispatcher(list, "+90 555 111 22 33"))
        assertNull(Durak.findDispatcher(list, "Annem"))
        assertNull(Durak.findDispatcher(list, "+90 555 111 22 34"))
        assertNull(Durak.findDispatcher(emptyList(), "TURKUAZ SİSTEM"))
        val enc = Durak.encodeDispatchers(Durak.putDispatcher(list, Durak.Dispatcher("905551112233", "Yeni ad", "TURKUAZ SİSTEM")))
        assertEquals(listOf(Durak.Dispatcher("905551112233", "Yeni ad", "TURKUAZ SİSTEM")), Durak.decodeDispatchers(enc))
    }

    private fun job(now: Long = 1_000_000L, odo: Double? = 10.0) =
        Durak.newJob(Durak.parseJob("05321234567 BULGURLU BAĞCILAR 1100 TL", stand)!!, "Kâtip", now, odo)

    @Test fun kmLitersFuel() {
        val j = job()
        val picked = Durak.pickedUp(j, 18.5, 2_000_000L)
        assertEquals(Durak.Status.PICKED, picked.status)
        assertEquals(8.5, picked.pickupKm, 0.001)
        val done = Durak.finish(picked, Durak.Pay.CASH, 30.5, 6.0, 50.0, 3_000_000L)
        assertEquals(Durak.Status.DONE, done.status)
        assertEquals(12.0, done.tripKm, 0.001)
        assertEquals(20.5, done.km, 0.001)
        assertEquals(1.23, done.liters, 0.001)         // 20,5 km × 6 L/100
        assertEquals(61.5, done.fuelTl, 0.001)         // 1,23 L × 50 TL
        assertEquals(1100 - 61.5, done.net, 0.001)
        assertTrue(done.kmKnown)
        // bitmiş iş yeniden bitirilmez
        assertEquals(done, Durak.finish(done, Durak.Pay.IBAN, 99.0, 6.0, 50.0, 4_000_000L))
    }

    @Test fun finishWithoutPickupCountsAllAsPickup() {
        val done = Durak.finish(job(), Durak.Pay.IBAN, 25.0, 5.0, 40.0, 3_000_000L)
        assertEquals(15.0, done.pickupKm, 0.001)
        assertEquals(0.0, done.tripKm, 0.001)
        assertTrue(done.kmKnown)
    }

    @Test fun noOdometerMeansKmUnknown() {
        val done = Durak.finish(job(odo = null), Durak.Pay.CASH, null, 6.0, 50.0, 3_000_000L)
        assertEquals(0.0, done.km, 0.001)
        assertFalse(done.kmKnown)
        assertEquals(1100.0, done.net, 0.001)
    }

    @Test fun duplicateJob() {
        val j = job(now = 1_000_000L)
        val p = Durak.parseJob("05321234567 BULGURLU BAĞCILAR 1100 TL", stand)!!
        assertNotNull(Durak.duplicate(listOf(j), p, 1_000_000L + 5 * 60_000))
        assertNull(Durak.duplicate(listOf(j), p, 1_000_000L + 40 * 60_000))
        assertNull(Durak.duplicate(listOf(Durak.cancel(j, 1_100_000L)), p, 1_200_000L))
        assertNull(Durak.duplicate(listOf(j), p.copy(price = 900), 1_200_000L))
    }

    @Test fun jsonRoundTrip() {
        val j = Durak.finish(Durak.pickedUp(job(), 12.0, 2L), Durak.Pay.CASH, 20.0, 6.0, 50.0, 3L)
            .copy(passengerMsgs = 2, passengerLoc = true, lastPassengerMsg = "Konum", cancelHint = true)
        assertEquals(j, Durak.fromJson(Durak.toJson(j)))
        assertNull(Durak.fromJson(org.json.JSONObject().put("id", 0)))
    }

    @Test fun historyAndPassengers() {
        val day = 24L * 60 * 60 * 1000
        val a = Durak.finish(job(now = 1 * day), Durak.Pay.CASH, 20.0, 6.0, 50.0, 1 * day + 1)
        val b = Durak.finish(job(now = 3 * day), Durak.Pay.IBAN, 20.0, 6.0, 50.0, 3 * day + 1)
        val cur = job(now = 5 * day)
        val all = listOf(a, b, cur)
        assertEquals(listOf(b, a), Durak.history(all, cur.phone))
        val line = Durak.historyLine(all, cur.phone, cur.id)!!
        assertTrue(line, line.startsWith("3. kez · son "))
        assertTrue(line, line.endsWith("Bulgurlu → Bağcılar, 1100 TL"))
        assertNull(Durak.historyLine(listOf(cur), cur.phone, cur.id))
        val ps = Durak.passengers(all, listOf(Durak.Name(cur.phone, "Ahmet Bey", "")))
        assertEquals(1, ps.size)
        assertEquals(2, ps[0].trips)
        assertEquals(2200, ps[0].total)
        assertEquals("Ahmet Bey", ps[0].name)
        val st = Durak.stats(all, 0L, 10 * day)
        assertEquals(2, st.count)
        assertEquals(2200, st.gross)
        assertEquals(1100, st.cash)
        assertEquals(1100, st.iban)
    }

    @Test fun passengerPhoneFromTitle() {
        val names = listOf(Durak.Name("905321234567", "Ahmet Bey", "Ahmet Yılmaz"))
        assertEquals("905321234567", Durak.passengerPhone(names, "+90 532 123 45 67"))
        assertEquals("905321234567", Durak.passengerPhone(names, "Ahmet Yılmaz"))
        assertNull(Durak.passengerPhone(names, "Mehmet"))
    }

    @Test fun messages() {
        assertEquals("Turkuaz Taksi'den", Durak.ablative("Turkuaz Taksi"))
        assertEquals("Yıldız Durak'tan", Durak.ablative("Yıldız Durak"))
        assertEquals("Durak 34'ten", Durak.ablative("Durak 34"))
        assertEquals("Merhaba, Turkuaz Taksi'den Hakan ben, konum atabilir misiniz?",
            Durak.firstMessage(Durak.DEFAULT_FIRST, "", "Turkuaz Taksi", "Hakan"))
        assertEquals("Merhaba Ahmet Bey, Turkuaz Taksi'den Hakan ben, konum atabilir misiniz?",
            Durak.firstMessage(Durak.DEFAULT_FIRST, "Ahmet Bey", "Turkuaz Taksi", "Hakan"))
        assertEquals("Merhaba, Hakan ben, konum atabilir misiniz?", Durak.firstMessage(Durak.DEFAULT_FIRST, "", "", "Hakan"))
    }

    @Test fun iban() {
        // geçerli örnek IBAN (sağlama doğru, gerçek hesap değil)
        val ok = "TR330006100519786457841326"
        assertTrue(Durak.ibanOk(ok))
        assertTrue(Durak.ibanOk("tr33 0006 1005 1978 6457 8413 26"))
        assertFalse(Durak.ibanOk("TR330006100519786457841327"))
        assertEquals("TR33 0006 1005 1978 6457 8413 26", Durak.formatIban(ok.lowercase()))
        assertEquals("IBAN: TR33 0006 1005 1978 6457 8413 26\nAd Soyad: Ali Veli\nTutar: 700 TL", Durak.ibanMessage(ok, "Ali Veli", 700))
    }

    @Test fun notes() {
        var n = Durak.addNote(emptyList(), "KAÇ DK", 1000L)
        n = Durak.addNote(n, "KAÇ DK", 2000L)
        assertEquals(1, n.size)
        n = Durak.addNote(n, "ABİ NERDESİN", 3000L)
        assertEquals("ABİ NERDESİN", n.first().text)
        assertEquals(n, Durak.decodeNotes(Durak.encodeNotes(n)))
        assertEquals(1, Durak.addNote(n, "x", 3000L + 25L * 60 * 60 * 1000).size)
    }

    @Test fun incomeRecordShape() {
        val done = Durak.finish(job(), Durak.Pay.CASH, 30.0, 6.0, 50.0, 3_000_000L)
        val r = Durak.incomeRecord(done, 3.0)
        assertEquals(done.id, r.getLong("accepted"))
        assertEquals("tamam", r.getString("status"))
        assertEquals(1100.0, r.getDouble("passenger"), 0.0)
        assertEquals("Nakit", r.getString("payMethod"))
        assertEquals(1100.0 - 20.0 * 3.0, r.getDouble("net"), 0.001)
    }

    // ---------------------------------------------------------------- v0.9.87 durak modu: düzeltmeler

    private fun open(price: Int? = 1100, now: Long = 1_000_000L) =
        job(now = now).copy(price = price)

    @Test fun cancelWithNumberIsCancelNotNewJob() {
        val j = open()
        val a = Durak.dispatch(listOf(j), "05321234567 YANLIŞ ATTIM", stand, 1_000_000L + 60_000)
        assertTrue(a is Durak.Action.Cancel)
        assertEquals(j.id, (a as Durak.Action.Cancel).job?.id)
        // numarasız geri alma: son 45 dk'daki açık iş
        val b = Durak.dispatch(listOf(j), "ABİ YANLIŞ ATTIM", stand, 1_000_000L + 10 * 60_000)
        assertEquals(j.id, (b as Durak.Action.Cancel).job?.id)
        // başka numaranın geri alınması bu işe işaret koymaz
        val c = Durak.dispatch(listOf(j), "05339998877 iptal", stand, 1_000_000L + 60_000)
        assertNull((c as Durak.Action.Cancel).job)
    }

    @Test fun questionWithOpenJobNumberIsNote() {
        val j = open()
        assertEquals(Durak.Action.Note, Durak.dispatch(listOf(j), "05321234567 KAÇ DK", stand, 1_000_000L + 60_000))
        // aynı iş "KAÇ DK" eklenerek yeniden yapıştırılırsa da not (soru kaybolmaz)
        assertEquals(Durak.Action.Note,
            Durak.dispatch(listOf(j), "05321234567 BULGURLU BAĞCILAR 1100 TL KAÇ DK", stand, 1_000_000L + 60_000))
    }

    @Test fun openJobRepeatAnyAgeIsSameJob() {
        val j = open()
        // 35 dk sonra aynen yeniden yapıştırılan açık iş yeni iş değildir
        val a = Durak.dispatch(listOf(j), "05321234567 BULGURLU BAĞCILAR 1100 TL TURKUAZ TAKSİ", stand, 1_000_000L + 35 * 60_000)
        assertTrue(a is Durak.Action.Repeat)
        // yolcu alınmışken de
        val p = Durak.pickedUp(j, 12.0, 1_100_000L)
        assertTrue(Durak.dispatch(listOf(p), "05321234567\nBULGURLU BAĞCILAR 1100 TL", stand, 1_000_000L + 90 * 60_000) is Durak.Action.Repeat)
    }

    @Test fun priceArrivingLaterFillsOpenJob() {
        val j = open(price = null)
        val a = Durak.dispatch(listOf(j), "05321234567 BULGURLU BAĞCILAR 1100 TL", stand, 1_000_000L + 2 * 60_000)
        assertTrue(a is Durak.Action.FillPrice)
        assertEquals(1100, (a as Durak.Action.FillPrice).price)
        assertEquals(j.id, a.job.id)
    }

    @Test fun doneJobSameRuleOnlyWithin30Min() {
        val done = Durak.finish(open(), Durak.Pay.CASH, 20.0, 6.0, 50.0, 1_000_000L + 60_000)
        val body = "05321234567 BULGURLU BAĞCILAR 1100 TL"
        assertTrue(Durak.dispatch(listOf(done), body, stand, 1_000_000L + 5 * 60_000) is Durak.Action.Repeat)
        val later = Durak.dispatch(listOf(done), body, stand, 1_000_000L + 40 * 60_000)
        assertTrue(later is Durak.Action.NewJobs)
        val cancelled = Durak.cancel(open(), 1_100_000L)
        assertTrue(Durak.dispatch(listOf(cancelled), body, stand, 1_200_000L) is Durak.Action.NewJobs)
    }

    @Test fun twoJobsInOneMessage() {
        val body = "0530 111 22 33\nCEKMEKOY MERDİVENKOY 700 TL\n0532 222 33 44\nUMRANIYE KADIKOY 900 TL"
        val ps = Durak.parseJobs(body, stand)
        assertEquals(listOf("905301112233", "905322223344"), ps.map { it.phone })
        assertEquals(listOf(700, 900), ps.map { it.price })
        assertEquals(Durak.titleCase("UMRANIYE") to Durak.titleCase("KADIKOY"), ps[1].pickup to ps[1].drop)
        val a = Durak.dispatch(emptyList(), body, stand, 1L) as Durak.Action.NewJobs
        assertEquals(2, a.total)
        assertEquals(2, a.jobs.size)
        // tek iş: tek parça
        assertEquals(1, Durak.parseJobs("05321234567\nBULGURLU BAĞCILAR 1100 TL", stand).size)
    }

    @Test fun capitalLiraIsPrice() {
        assertEquals(1200, Durak.priceIn("1200 LİRA"))
        val p = Durak.parseJob("0530 111 22 33 ÇEKMEKÖY KADIKÖY 1200 LİRA", stand)!!
        assertEquals(1200, p.price)
        assertEquals("Çekmeköy Kadıköy", p.route)
        assertEquals(1500, Durak.priceIn("1.500 TL"))
    }

    @Test fun slashAfterNumberIsNotRoute() {
        val p = Durak.parseJob("05321234567 / BULGURLU BAĞCILAR 1100 TL TURKUAZ TAKSİ", stand)!!
        assertEquals("Bulgurlu Bağcılar", p.route)
        assertEquals("Bulgurlu" to "Bağcılar", p.pickup to p.drop)
        assertEquals("Kadıköy" to "Ataşehir", Durak.parseJob("05321234567 - Kadıköy - Ataşehir 500 TL", stand)!!.let { it.pickup to it.drop })
    }

    @Test fun standNameOnlyAsWholePhrase() {
        val st = "Çekmeköy Taksi"
        val p = Durak.parseJob("0530 111 22 33 ÇEKMEKÖY KADIKÖY 700 TL", st)!!
        assertEquals("Çekmeköy Kadıköy", p.route)
        assertEquals("Çekmeköy" to "Kadıköy", p.pickup to p.drop)
        // durağın tam adı imza olarak atılır (bölünmüş yazılsa da)
        assertEquals("Çekmeköy Kadıköy", Durak.parseJob("0530 111 22 33 ÇEKMEKÖY KADIKÖY ÇEKMEKÖY TAKSİ", st)!!.route)
        assertEquals("Bulgurlu Bağcılar", Durak.parseJob("05321234567 BULGURLU BAĞCILAR TUR KUAZ TAKSİ", stand)!!.route)
    }

    @Test fun kmAcrossShiftsIsUnknown() {
        val j = Durak.newJob(Durak.parseJob("05321234567 BULGURLU BAĞCILAR 1100 TL", stand)!!, "Kâtip", 1L, 42.0, shift = 100L)
        // vardiya kapandı, yenisi açıldı: sayaç sıfırdan
        val picked = Durak.pickedUp(j, 3.0, 2L, shift = 200L)
        assertEquals(0.0, picked.pickupKm, 0.001)
        val done = Durak.finish(picked, Durak.Pay.CASH, 8.0, 6.0, 50.0, 3L, shift = 300L)
        assertEquals(0.0, done.km, 0.001)
        assertFalse(done.kmKnown)
        // yolcu alınmadan bitti, vardiya değişti: uydurma km yok
        val d2 = Durak.finish(j, Durak.Pay.CASH, 64.0, 6.0, 50.0, 3L, shift = 200L)
        assertEquals(0.0, d2.km, 0.001)
        assertFalse(d2.kmKnown)
        // aynı vardiya: ölçülür
        val d3 = Durak.finish(Durak.pickedUp(j, 50.0, 2L, shift = 100L), Durak.Pay.CASH, 60.0, 6.0, 50.0, 3L, shift = 100L)
        assertEquals(18.0, d3.km, 0.001)
        assertTrue(d3.kmKnown)
        assertEquals(d3, Durak.fromJson(Durak.toJson(d3)))
    }

    @Test fun statsCountByAcceptedTime() {
        // 23:50'de gelen, 00:20'de biten iş: kabul anının gününde sayılır (kazanç kaydı da "accepted" = id)
        val midnight = 10L * 24 * 3_600_000
        val j = Durak.finish(job(now = midnight - 10 * 60_000), Durak.Pay.CASH, 20.0, 6.0, 50.0, midnight + 20 * 60_000)
        assertEquals(1, Durak.stats(listOf(j), midnight - 24 * 3_600_000, midnight).count)
        assertEquals(0, Durak.stats(listOf(j), midnight, Long.MAX_VALUE).count)
        assertEquals(j.id, Durak.incomeRecord(j, 3.0).getLong("accepted"))
    }

    @Test fun earlierTransferIsPicked() {
        val incomes = listOf(500L to 700.0, 1500L to 700.0, 1600L to 300.0, 2500L to 720.0)
        // iş 1000'de başladı, 3000'de bitti: 500'deki para başka iştir; 1500'deki tam tutar
        assertEquals(1500L to 700.0, Durak.pickTransfer(incomes, emptySet(), 700.0, 1000L, 3000L))
        // o para başka işe bağlanmışsa esnek aralıktaki öbürü
        assertEquals(2500L to 720.0, Durak.pickTransfer(incomes, setOf(1500L), 700.0, 1000L, 3000L))
        assertNull(Durak.pickTransfer(incomes, setOf(1500L, 2500L), 700.0, 1000L, 3000L))
    }

    @Test fun dispatcherNameFallbackOnlyWithoutContactAndNotSure() {
        val withContact = listOf(Durak.Dispatcher("905321112233", "Mehmet", "Mehmet Kâtip Turkuaz"))
        // rehber adı bilinen kâtip, sürücünün verdiği adla ("Mehmet" adlı başka kişi) eşlenmez
        assertNull(Durak.matchDispatcher(withContact, "Mehmet"))
        assertTrue(Durak.matchDispatcher(withContact, "Mehmet Kâtip Turkuaz")!!.sure)
        assertTrue(Durak.matchDispatcher(withContact, "+90 532 111 22 33")!!.sure)
        val noContact = listOf(Durak.Dispatcher("905321112233", "Mehmet", ""))
        val m = Durak.matchDispatcher(noContact, "Mehmet")!!
        assertFalse(m.sure)   // kendiliğinden "Tamamdır" yazılmaz
    }

    @Test fun extraWordsSeeQuestion() {
        val j = open()
        assertTrue(Durak.extraWords("05321234567\nBULGURLU BAĞCILAR 1100 TL TURKUAZ TAKSİ", j, stand).isEmpty())
        assertEquals(listOf("kaç", "dk"), Durak.extraWords("05321234567 BULGURLU BAĞCILAR 1100 TL KAÇ DK", j, stand))
    }

    @Test fun staleNotificationsFromActiveList() {
        val a = Durak.Job(id = 1_000_123L, dispatcher = "", phone = "905321234567", route = "", price = 1)
        val openNids = setOf(DurakNotify.notifId(a.id))
        assertEquals(listOf(DurakNotify.notifId(2_000_456L)),
            DurakNotify.stale(listOf(DurakNotify.notifId(a.id), DurakNotify.notifId(2_000_456L)), openNids))
    }

    // v0.9.88: gün başında kâtibe "boşum" — yer adı ve yazı
    @Test fun placeLabelDistrictAndNeighbourhood() {
        assertEquals("Ümraniye Çakmak", Durak.placeLabel("Çakmak Mahallesi", "Ümraniye", "İstanbul", "Alemdağ Caddesi"))
        assertEquals("Ümraniye Çakmak", Durak.placeLabel("Çakmak Mah.", "Ümraniye", null, null))
        assertEquals("Ümraniye Çakmak", Durak.placeLabel("Çakmak Mh.", null, "Ümraniye", null))
        assertEquals("Ümraniye Çakmak", Durak.placeLabel("ÇAKMAK MAHALLESİ", "ÜMRANİYE", null, null))
        assertEquals("Kadıköy Fikirtepe", Durak.placeLabel("  Fikirtepe   Mahallesi ", "Kadıköy", null, null))
    }

    @Test fun placeLabelFallbacks() {
        // Mahalle yok: ilçe + cadde
        assertEquals("Ümraniye Alemdağ Caddesi", Durak.placeLabel(null, "Ümraniye", null, "Alemdağ Caddesi"))
        // İlçe yok: mahalle + cadde
        assertEquals("Çakmak Alemdağ Caddesi", Durak.placeLabel("Çakmak Mahallesi", null, null, "Alemdağ Caddesi"))
        // Aynı ad bir kez (Türkçe küçük harfle karşılaştırılır)
        assertEquals("Ümraniye", Durak.placeLabel("ÜMRANİYE", "Ümraniye", null, null))
        assertEquals("Işıklar", Durak.placeLabel("Işıklar Mahallesi", null, "IŞIKLAR", null))
        // Hiçbiri yok
        assertNull(Durak.placeLabel(null, null, null, null))
        assertNull(Durak.placeLabel(" ", "", "Mahallesi", null))
    }

    @Test fun freeMessageFillsPlace() {
        assertEquals("Ümraniye Çakmak civarı boşum", Durak.freeMessage(Durak.DEFAULT_FREE, "Ümraniye Çakmak"))
        assertEquals("Abi Ümraniye Çakmak'tayım, boşum", Durak.freeMessage("Abi  {yer}'tayım ,  boşum", " Ümraniye Çakmak "))
        assertEquals("Boşum", Durak.freeMessage(Durak.DEFAULT_FREE, ""))
        assertEquals("Ümraniye civarı boşum", Durak.freeMessage("", "Ümraniye"))
        assertEquals("Müsaitim", Durak.freeMessage("Müsaitim", "Ümraniye"))
    }
}
