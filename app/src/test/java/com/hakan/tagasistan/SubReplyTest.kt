package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.9.82 aboneye otomatik cevap: akış (alış → varış → teklif → onay), müsaitlik, ücret ve yer okuma. */
class SubReplyTest {
    private val c = Portfolio.Customer("905321234567", "Ahmet Yılmaz", "Ahmet Bey", "Ahmet Yılmaz", 1L)
    private val t = SubReply.Tariff(base = 50.0, perKm = 30.0, minFare = 150.0)
    private val kadikoy = SubReply.Place(40.9903, 29.0290, "Kadıköy")
    private val atasehir = SubReply.Place(40.9923, 29.1244, "Ataşehir")
    private val here = SubReply.Place(40.9850, 29.0300, "")
    private val far = SubReply.Place(41.1100, 29.0200, "")
    private val free = SubReply.Avail.Free
    private var now = 1_000_000L

    private fun go(prev: SubReply.Talk?, text: String, place: SubReply.Place? = null, avail: SubReply.Avail = free,
                   tariff: SubReply.Tariff = t, at: SubReply.Place? = here): SubReply.Out {
        now += 30_000
        return SubReply.step(c, prev, text, place, avail, tariff, at, now)
    }
    private fun offered(avail: SubReply.Avail = free, tariff: SubReply.Tariff = t, at: SubReply.Place? = here): SubReply.Out {
        val a = go(null, "Müsait misin?", avail = avail, at = at)
        val b = go(a.talk, "Kadıköy iskele", kadikoy, avail, at = at)
        return go(b.talk, "Ataşehir Palladium", atasehir, avail, tariff, at)
    }

    @Test fun intents() {
        assertEquals(SubReply.Intent.RIDE, SubReply.intent("Abi müsait misin"))
        assertEquals(SubReply.Intent.RIDE, SubReply.intent("Yarım saate araç lazım"))
        assertEquals(SubReply.Intent.PRICE, SubReply.intent("Kadıköy Ataşehir ücret ne olur"))
        assertEquals(SubReply.Intent.WHERE, SubReply.intent("Neredesiniz?"))
        assertEquals(SubReply.Intent.CANCEL, SubReply.intent("Tamam iptal edelim"))
        assertEquals(SubReply.Intent.YES, SubReply.intent("Tamam bekliyorum"))
        assertEquals(SubReply.Intent.NO, SubReply.intent("Yok kalsın"))
        assertEquals(SubReply.Intent.OTHER, SubReply.intent("Dün çok teşekkürler, iyi akşamlar"))
    }

    @Test fun coordsFromLinksAndText() {
        assertEquals(41.0123 to 29.0456, SubReply.coords("https://maps.google.com/?q=41.0123,29.0456"))
        assertEquals(41.0123 to 29.0456, SubReply.coords("https://www.google.com/maps/place/X/@41.0100,29.0400,17z/data=!3d41.0123!4d29.0456"))
        assertEquals(41.0123 to 29.0456, SubReply.coords("https://www.google.com/maps/search/?api=1&query=41.0123%2C29.0456"))
        assertEquals(41.0123 to 29.0456, SubReply.coords("Konumum 41.0123, 29.0456 buradayım"))
        assertNull(SubReply.coords("Saat 14.30, 2 kişi"))
        assertNull(SubReply.coords("https://maps.app.goo.gl/AbC123"))
        assertEquals("https://maps.app.goo.gl/AbC123", SubReply.mapsLink("Buradayım https://maps.app.goo.gl/AbC123."))
        assertTrue(SubReply.isLocationPin("📍 Konum"))
        assertFalse(SubReply.isLocationPin("Konum atıyorum şimdi"))
    }

    @Test fun priceAndMinutes() {
        assertEquals(350, SubReply.price(10.0, t))            // 50 + 300
        assertEquals(150, SubReply.price(1.0, t))             // en az ücret
        assertEquals(190, SubReply.price(4.6, t))             // 188 → 190
        assertNull(SubReply.price(10.0, SubReply.Tariff(0.0, 0.0, 0.0)))
        assertEquals(3, SubReply.minutes(0.1, t))
        assertEquals(24, SubReply.minutes(10.0, t))           // 10 km / 28 km/sa = 21,4 dk + 2
    }

    @Test fun fullFlowWhenFree() {
        val a = go(null, "Müsait misin?")
        assertEquals(SubReply.Step.ASK_PICKUP, a.talk.step)
        assertTrue(a.reply!!.startsWith("Ahmet Bey, sizi nereden alayım?"))
        val b = go(a.talk, "Kadıköy iskele", kadikoy)
        assertEquals(SubReply.Step.ASK_DROP, b.talk.step)
        assertTrue(b.reply!!.contains("Nereye gideceksiniz"))
        val o = go(b.talk, "Ataşehir Palladium", atasehir)
        assertEquals(SubReply.Step.OFFERED, o.talk.step)
        val km = SubReply.roadKm(kadikoy, atasehir)
        assertEquals(SubReply.price(km, t), o.talk.price)
        assertTrue(o.reply, o.reply!!.contains("müsaitim, yaklaşık 4 dk'da yanınızdayım"))
        assertTrue(o.reply, o.reply!!.contains("ücret yaklaşık ₺${o.talk.price}"))  // 18.12 kaydı
        assertTrue(o.reply!!.endsWith("onaylıyor musunuz?"))
        assertNull(o.notify)
        val y = go(o.talk, "Tamam gel")
        assertTrue(y.confirmed)
        assertEquals(SubReply.Step.CONFIRMED, y.talk.step)
        assertTrue(y.reply, y.reply!!.contains("yola çıkıyorum. Konumum: https://maps.google.com/?q=40.98500,29.03000"))
        assertTrue(y.notify!!.startsWith("Ahmet Yılmaz onayladı"))
    }

    @Test fun locationSentFirstIsThePickup() {
        val a = go(null, "https://maps.google.com/?q=40.9903,29.0290", kadikoy)
        assertEquals(SubReply.Step.ASK_DROP, a.talk.step)
        assertEquals(kadikoy, a.talk.pickup)
    }

    @Test fun farAwaySaysWaitAndIllCome() {
        val o = offered(at = far)
        assertTrue(o.reply, o.reply!!.contains("şu an biraz uzaktayım"))
        assertTrue(o.reply!!.contains("Beklerseniz gelirim"))
    }

    @Test fun busyOffersQueueWithRemainingTime() {
        val o = offered(avail = SubReply.Avail.Busy(12))
        assertTrue(o.reply, o.reply!!.contains("şu an yolcum var, yaklaşık 12 dk sonra müsaitim"))
        // 18.12 kaydı: Martı işinin varışı bilinmeden toplam süre yazılmaz (sürücünün şu anki yerinden hesaplanmaz)
        assertFalse(o.reply, o.reply!!.contains("dk'da yanınızdayım"))
        val y = go(o.talk, "olur", avail = SubReply.Avail.Busy(11))
        assertTrue(y.confirmed)
        assertTrue(y.reply!!.contains("sıraya aldım"))
        assertFalse(y.reply!!.contains("yola çıkıyorum"))
        // Kalan süre bilinmiyorsa dakika yazılmaz
        val u = offered(avail = SubReply.Avail.Busy(null))
        assertTrue(u.reply!!.contains("İşim bitince sizi sıraya alabilirim"))
        assertFalse(u.reply!!.contains("dk sonra"))
    }

    @Test fun shiftClosedSaysNotWorking() {
        val a = go(null, "Araç lazım", avail = SubReply.Avail.Off)
        assertTrue(a.reply!!.contains("şu an çalışmıyorum"))
        assertEquals(SubReply.Step.IDLE, a.talk.step)
        assertNotNull(a.notify)
    }

    @Test fun noTariffNoPriceAndDriverIsTold() {
        val o = offered(tariff = SubReply.Tariff(0.0, 0.0, 0.0))
        assertFalse(o.reply!!.contains("₺"))
        assertTrue(o.reply!!.contains("ücreti birazdan yazacağım"))
        assertTrue(o.notify!!.contains("tarife girilmemiş"))
    }

    @Test fun smallTalkGetsNoReply() {
        val a = go(null, "Dün için teşekkürler")
        assertNull(a.reply)
        assertEquals("Ahmet Yılmaz yazdı", a.notify)
        assertEquals(SubReply.Step.IDLE, a.talk.step)
    }

    @Test fun unknownAddressAndPinAskAgain() {
        val a = go(null, "Araç lazım")
        val b = go(a.talk, "bizim oranın orası", null)
        assertTrue(b.reply!!.contains("haritada bulamadım"))
        assertEquals(SubReply.Step.ASK_PICKUP, b.talk.step)
        val p = go(null, "📍 Konum")
        assertTrue(p.reply!!.contains("okuyamıyorum"))
        assertEquals(SubReply.Step.ASK_PICKUP, p.talk.step)
    }

    @Test fun whereSendsDriverLocation() {
        val o = offered(); val y = go(o.talk, "evet")
        val w = go(y.talk, "Neredesiniz?")
        assertTrue(w.reply, w.reply!!.contains("şu an buradayım: https://maps.google.com/?q=40.98500,29.03000 Yaklaşık 4 dk'da yanınızdayım."))
        // Konum bilinmiyorsa uydurulmaz
        val n = go(y.talk, "Neredesiniz?", at = null)
        assertNull(n.reply); assertNotNull(n.notify)
    }

    @Test fun cancelAndRefuse() {
        val o = offered()
        val no = go(o.talk, "Yok pahalı")
        assertEquals(SubReply.Step.IDLE, no.talk.step); assertFalse(no.confirmed)
        val y = go(o.talk, "tamam")
        val x = go(y.talk, "İptal edelim")
        assertTrue(x.cancelled); assertEquals(SubReply.Step.IDLE, x.talk.step)
        assertTrue(x.reply!!.contains("iptal ettim"))
        // Onaydan sonra gelen sıradan mesaja cevap yazılmaz
        assertNull(go(y.talk, "Kapıdayım").reply)
    }

    @Test fun staleTalkStartsOver() {
        val a = go(null, "Araç lazım")
        now += SubReply.TALK_MS + 1
        val b = go(a.talk, "Selam")
        assertNull(b.reply); assertEquals(SubReply.Step.IDLE, b.talk.step)
    }

    @Test fun noHitapStartsWithCapital() {
        val out = SubReply.step(c.copy(hitap = ""), null, "Araç lazım", null, free, t, here, now)
        assertTrue(out.reply!!.startsWith("Sizi nereden alayım?"))
    }

    @Test fun martiGoesBusyAfterConfirm() {
        fun act(enabled: Boolean = true, shift: Boolean = true, sleeping: Boolean = false, job: Boolean = true, marti: Boolean = false, flow: Boolean = false) =
            SubReply.busyAct(enabled, shift, sleeping, job, marti, flow)
        assertEquals(SubReply.BusyAct.NOW, act())
        // Martı yolcusu varken ya da başka akış sürerken beklenir, iş bitince alınır
        assertEquals(SubReply.BusyAct.WAIT, act(marti = true))
        assertEquals(SubReply.BusyAct.WAIT, act(flow = true))
        assertEquals(SubReply.BusyAct.SKIP, act(enabled = false))
        assertEquals(SubReply.BusyAct.SKIP, act(shift = false))
        assertEquals(SubReply.BusyAct.SKIP, act(sleeping = true))
        // Abone iptal etti ya da iş kapatıldı: beklerken vazgeçilir
        assertEquals(SubReply.BusyAct.SKIP, act(job = false, marti = true))
    }

    @Test fun martiBackToAvailableWhenJobEnds() {
        assertTrue(SubReply.availableAfter(enabled = true, weSetBusy = true, shiftActive = true, sleeping = false, martiJob = false))
        // Sürücü molaya kendi çıktıysa dokunulmaz
        assertFalse(SubReply.availableAfter(true, weSetBusy = false, shiftActive = true, sleeping = false, martiJob = false))
        assertFalse(SubReply.availableAfter(false, true, true, false, false))
        assertFalse(SubReply.availableAfter(true, true, shiftActive = false, sleeping = false, martiJob = false))
        assertFalse(SubReply.availableAfter(true, true, true, sleeping = true, martiJob = false))
        assertFalse(SubReply.availableAfter(true, true, true, false, martiJob = true))
    }

    @Test fun jobRoundTripAndDedup() {
        val j = SubReply.Job("905321234567", "Ahmet Yılmaz", kadikoy, atasehir, 350, 9L)
        assertEquals(j, SubReply.decodeJob(SubReply.encodeJob(j)))
        assertEquals(j.copy(price = null), SubReply.decodeJob(SubReply.encodeJob(j.copy(price = null))))
        assertNull(SubReply.decodeJob(""))
        val d = SubReply.Dedup()
        assertTrue(d.fresh("9053", "tamam", 0L))
        assertFalse(d.fresh("9053", "tamam", 5_000L))
        assertTrue(d.fresh("9053", "tamam", 11L * 60 * 1000))
    }
}
