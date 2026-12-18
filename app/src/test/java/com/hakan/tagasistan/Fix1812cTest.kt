package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 18.12 kaydı (abone incelemesi): kesin onay, abone işi + otomatik kabul, çift rezervasyon, kalıcı konuşma, teklif. */
class Fix1812cTest {
    private val c = Portfolio.Customer("905000000001", "Abone Bir", "Bey", "Abone Bir", 1L)
    private val t = SubReply.Tariff(base = 50.0, perKm = 30.0, minFare = 150.0)
    private val pick = SubReply.Place(40.9903, 29.0290, "İskele Cd., Merkez")
    private val drop = SubReply.Place(40.9923, 29.1244, "Çarşı Sk., Doğu")
    private val here = SubReply.Place(40.9850, 29.0300, "")
    private var now = 1_000_000L

    private fun go(prev: SubReply.Talk?, text: String, place: SubReply.Place? = null, avail: SubReply.Avail = SubReply.Avail.Free,
                   martiDrop: SubReply.Place? = null): SubReply.Out {
        now += 30_000
        return SubReply.step(c, prev, text, place, avail, t, here, now, martiDrop)
    }
    private fun offered(avail: SubReply.Avail = SubReply.Avail.Free, martiDrop: SubReply.Place? = null): SubReply.Out {
        val a = go(null, "Araç lazım", avail = avail)
        val b = go(a.talk, "iskele", pick, avail)
        return go(b.talk, "çarşı", drop, avail, martiDrop)
    }

    // ---- 1) kararsızlık / pazarlık onay sayılmaz

    @Test fun hedgedRepliesAreNotYes() {
        for (s in listOf("200 olur mu?", "200 olur mu", "Tamam bir düşüneyim", "Biraz pahalı, tamam", "pahalı ama tamam",
                "ok ama olmaz", "tamam bakarım", "olur mu 300 yapsak", "Tamam yarın gel"))
            assertTrue(s, SubReply.intent(s) != SubReply.Intent.YES)
        for (s in listOf("evet", "Tamam", "Tamam gel", "olur", "Tamam bekliyorum", "Evet onaylıyorum"))
            assertEquals(s, SubReply.Intent.YES, SubReply.intent(s))
        assertEquals(SubReply.Intent.NO, SubReply.intent("Biraz pahalı"))
        assertEquals(SubReply.Intent.NO, SubReply.intent("Gerek yok"))
    }

    @Test fun unsureReplyAsksAgainWithFare() {
        val o = offered()
        val u = go(o.talk, "200 olur mu?")
        assertFalse(u.confirmed)
        assertEquals(SubReply.Step.OFFERED, u.talk.step)
        assertTrue(u.reply, u.reply!!.contains("ücret yaklaşık ₺${o.talk.price}"))
        assertTrue(u.reply!!.contains("\"Evet\""))
        val y = go(u.talk, "Evet")
        assertTrue(y.confirmed)
    }

    // ---- 2) abone işi açıkken otomatik kabul yok

    @Test fun autoAcceptWaitsForSubscriberJob() {
        val o = Offer(fareTl = 400.0, pickupKm = 1.0, tripKm = 8.0)
        val v = Verdict(o, 44.0, 30.0, 30.0, 0.0, 300.0, null, Verdict.Level.GOOD, false)
        val r = AutoAccept.Rules(good = true, ok = true, maxPickupKm = 0.0, queued = true)
        val free = AutoAccept.reject(v, r, queued = true, multiStop = false)
        assertNull(free)
        assertEquals("abone işi bekliyor", AutoAccept.reject(v, r, queued = true, multiStop = false, subJob = true))
        assertEquals("abone işi bekliyor", AutoAccept.reject(v, r, queued = false, multiStop = false, subJob = true))
        // Abone işi yokken kurallar aynı
        assertEquals(free, AutoAccept.reject(v, r, queued = true, multiStop = false, subJob = false))
    }

    @Test fun openAndExpiredJob() {
        val j = SubReply.Job("905000000001", "Abone Bir", pick, drop, 300, 1000L)
        val e = SubReply.encodeJob(j)
        assertNotNull(SubReply.openJob(e, 1000L + SubReply.JOB_MS - 1))
        assertNull(SubReply.openJob(e, 1000L + SubReply.JOB_MS))
        assertNotNull(SubReply.expiredJob(e, 1000L + SubReply.JOB_MS))
        assertNull(SubReply.openJob("", 0L))
    }

    // ---- 3) çift rezervasyon ve sürücünün kendi Meşgul'ü

    @Test fun availabilityCountsOtherJobAndDriverBusy() {
        assertEquals(SubReply.Avail.Taken, SubReply.availOf(true, phaseNone = true, dropoff = false, leftMin = null, otherJob = true, driverBusy = false))
        assertEquals(SubReply.Avail.Off, SubReply.availOf(true, phaseNone = true, dropoff = false, leftMin = null, otherJob = false, driverBusy = true))
        assertEquals(SubReply.Avail.Free, SubReply.availOf(true, phaseNone = true, dropoff = false, leftMin = null, otherJob = false, driverBusy = false))
        assertEquals(SubReply.Avail.Busy(7), SubReply.availOf(true, phaseNone = false, dropoff = true, leftMin = 7, otherJob = false, driverBusy = false))
        assertEquals(SubReply.Avail.Busy(null), SubReply.availOf(true, phaseNone = false, dropoff = false, leftMin = 7, otherJob = false, driverBusy = false))
        assertEquals(SubReply.Avail.Off, SubReply.availOf(false, true, false, null, otherJob = true, driverBusy = false))
    }

    @Test fun secondSubscriberCannotBook() {
        val a = go(null, "Araç lazım", avail = SubReply.Avail.Taken)
        assertTrue(a.reply!!.contains("başka bir müşterim var"))
        assertEquals(SubReply.Step.IDLE, a.talk.step)
        // Teklif verildikten sonra başka abone onaylandıysa ikinci onay alınmaz
        val o = offered()
        val y = go(o.talk, "Evet", avail = SubReply.Avail.Taken)
        assertFalse(y.confirmed)
        assertTrue(y.reply!!.contains("başka bir müşterim var"))
    }

    // ---- 4) konuşma kalıcı

    @Test fun talksSurviveRestartAndCancelIsRecognised() {
        val o = offered()
        val y = go(o.talk, "Evet")
        val enc = SubReply.encodeTalks(mapOf(c.phone to y.talk, "905000000002" to o.talk, "905000000003" to SubReply.Talk()), now)
        val back = SubReply.decodeTalks(enc)
        assertEquals(y.talk, back[c.phone])
        assertEquals(o.talk, back["905000000002"])
        assertFalse(back.containsKey("905000000003"))
        // Yeniden başlamadan sonra iş kaydından geri yüklenen konuşmada "iptal" tanınır
        val j = SubReply.Job(c.phone, c.name, pick, drop, 300, now)
        val x = go(SubReply.talkOf(j), "iptal edelim")
        assertTrue(x.cancelled)
        // Bayat konuşma yazılmaz
        assertEquals("", SubReply.encodeTalks(mapOf("9" to o.talk.copy(at = 0L)), SubReply.TALK_MS + 10))
    }

    // ---- 5) teklif: yer teyidi, yaklaşık ücret, yolcu varken varıştan süre, belirsiz adres

    @Test fun offerShowsPlacesAndApproximateFare() {
        val a = go(null, "Araç lazım")
        val b = go(a.talk, "iskele", pick)
        assertTrue(b.reply, b.reply!!.contains("alış yeri: İskele Cd., Merkez"))
        val o = go(b.talk, "çarşı", drop)
        assertTrue(o.reply, o.reply!!.contains("Alış: İskele Cd., Merkez, varış: Çarşı Sk., Doğu."))
        assertTrue(o.reply!!.contains("ücret yaklaşık ₺"))
    }

    @Test fun busyEtaFromMartiDropNotFromHere() {
        val martiDrop = SubReply.Place(41.1100, 29.0200, "")   // alışa ~20 km
        val o = offered(SubReply.Avail.Busy(10), martiDrop)
        val toYou = SubReply.minutes(SubReply.roadKm(martiDrop, pick), t)
        assertTrue(o.reply, o.reply!!.contains("yaklaşık ${10 + toYou} dk'da yanınızdayım"))
        val n = offered(SubReply.Avail.Busy(10), null)
        assertFalse(n.reply, n.reply!!.contains("dk'da yanınızdayım"))
    }

    @Test fun ambiguousGeocodeIsNotPicked() {
        val p1 = SubReply.Place(40.99, 29.03, "A")
        assertEquals(p1, SubReply.pickGeo(listOf(p1, SubReply.Place(40.995, 29.031, "B"))))
        assertNull(SubReply.pickGeo(listOf(p1, SubReply.Place(40.90, 29.20, "C"))))
        assertNull(SubReply.pickGeo(emptyList()))
    }

    // ---- 6) süre dolunca iş kendiliğinden kapanmaz, otomatik kabul engeli sürer

    @Test fun expiredJobStillHoldsAutoAccept() {
        val j = SubReply.Job("905000000001", "Abone Bir", pick, drop, 300, 1000L)
        val e = SubReply.encodeJob(j)
        assertTrue(SubReply.holdsAutoAccept(e))
        assertNotNull(SubReply.expiredJob(e, 1000L + SubReply.JOB_MS + 60_000))
        // Süre dolsa da kayıt durur: engel kalkmaz (kapatma yalnız sürücünün "İşi bitir"i / abone iptali)
        assertTrue(SubReply.holdsAutoAccept(e))
        assertFalse(SubReply.holdsAutoAccept(""))
        val o = Offer(fareTl = 400.0, pickupKm = 1.0, tripKm = 8.0)
        val v = Verdict(o, 44.0, 30.0, 30.0, 0.0, 300.0, null, Verdict.Level.GOOD, false)
        val r = AutoAccept.Rules(good = true, ok = true, maxPickupKm = 0.0, queued = true)
        assertEquals("abone işi bekliyor", AutoAccept.reject(v, r, queued = false, multiStop = false, subJob = SubReply.holdsAutoAccept(e)))
        assertNull(AutoAccept.reject(v, r, queued = false, multiStop = false, subJob = SubReply.holdsAutoAccept("")))
    }

    @Test fun expiryDoesNotMakeAvailableOnItsOwn() {
        // Süre dolumu Müsait'e dönüş tetiklemez; dönüş yalnız iş kapatılınca (availableAfter) değerlendirilir.
        assertTrue(SubReply.EXPIRED_SPEECH.contains("bitir"))
    }
}
