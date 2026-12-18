package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 18.12 kayıtları: kabul → navigasyon 17-26 sn; Martı arkadayken 42 sn ekran okunamadı, teklif kaçtı. */
class Fix1812cRouteSpeedTest {
    @Test fun sureleriTekYerdeVeKisa() {
        assertTrue(RouteTiming.STEP_MS in 150L..200L)
        assertTrue(RouteTiming.STEP_MS < FlowRunner.STEP_MS)
        assertTrue(RouteTiming.SHEET_SETTLE_MS <= 300L)
        assertTrue(RouteTiming.NAV_SETTLE_MS <= 600L)
        assertEquals(3_000L, RouteTiming.PEEK_AFTER_MS)
        assertTrue(RouteTiming.REPRESS_AFTER_MS in 6_000L..7_000L)
        assertEquals(RouteTiming.REPRESS_AFTER_MS, RouteRetry.AFTER_MS)
        // Vazgeçme (sürücüye bırakma) kısaltılmadı
        assertEquals(12_000L, RouteRetry.GIVE_UP_MS)
        // Bekleme, yoklama aralığından kısa olamaz (tek yoklamada "oturdu" sayılmasın)
        assertTrue(RouteTiming.SHEET_SETTLE_MS > RouteTiming.STEP_MS)
        assertTrue(RouteTiming.NAV_SETTLE_MS > RouteTiming.STEP_MS)
        assertTrue(RouteTiming.OVERWRITE_SETTLE_MS > RouteTiming.NAV_SETTLE_MS)
    }

    @Test fun yenidenBasisErkenVazgecmeGec() {
        val o = MapsScreen.Kind.OTHER
        assertTrue(RouteRetry.repress(true, o, 6_500, false, false))
        assertFalse(RouteRetry.repress(true, o, 6_499, false, false))
        // Yeniden basıştan 6,5 sn sonra hâlâ vazgeçilmez; 12 sn'de vazgeçilir
        assertFalse(RouteRetry.giveUpAfterRetry(true, o, 6_500, false, true))
        assertTrue(RouteRetry.giveUpAfterRetry(true, o, 12_000, false, true))
    }

    /** Akışa göre yoklama aralığı: rota akışı 180 ms'de, öbürleri 400 ms'de bir yoklanır. */
    @Test fun adimMotoruAkisaGoreYoklar() {
        val delays = ArrayList<Long>()
        val q = ArrayList<() -> Unit>()
        var now = 0L
        val r = FlowRunner({ ms, f -> delays += ms; q += f }, { now }, { })
        r.stepMs = { f -> if (f.name == "rota") RouteTiming.STEP_MS else FlowRunner.STEP_MS }
        var seen = false
        r.start(Flow("rota", 1, listOf(Step("Bekle", ready = { seen }))))
        repeat(3) { now += 180; q.removeAt(0)() }
        assertTrue(delays.drop(1).all { it == RouteTiming.STEP_MS })
        r.stop("test")
        delays.clear(); q.clear()
        r.start(Flow("mesaj", 1, listOf(Step("Bekle", ready = { seen }))))
        repeat(3) { now += 400; q.removeAt(0)() }
        assertTrue(delays.drop(1).all { it == FlowRunner.STEP_MS })
        seen = true
    }

    /** Ekran olayı gelince adım beklemeden yoklanır; bekleyen eski yoklama ikinci bir zincir başlatmaz. */
    @Test fun olayGelinceHemenYoklanir() {
        val q = ArrayList<() -> Unit>()
        var now = 0L
        val r = FlowRunner({ _, f -> q += f }, { now }, { })
        var ready = false
        var acts = 0
        var checks = 0
        var ok: Boolean? = null
        r.onEnd = { _, o, _ -> ok = o }
        r.start(Flow("rota", 1, listOf(Step("Bekle", ready = { checks++; ready }, act = { acts++ }))))
        q.removeAt(0)()            // ilk yoklama: hazır değil
        assertEquals(1, checks)
        ready = true
        now += 20
        r.poke()                   // olay: sıradaki yoklama beklenmez
        assertEquals(1, acts)
        // Eski (düşen) yoklama dahil kuyruktakiler çalışsa da adım ikinci kez işlenmez
        var guard = 0
        while (q.isNotEmpty() && guard++ < 50) { now += 180; q.removeAt(0)() }
        assertEquals(1, acts)
        assertEquals(true, ok)
        assertFalse(r.busy)
    }

    @Test fun pokeArayaVeBekletmeyeUyar() {
        val q = ArrayList<() -> Unit>()
        var now = 1000L
        val r = FlowRunner({ _, f -> q += f }, { now }, { })
        var checks = 0
        r.start(Flow("rota", 1, listOf(Step("Bekle", ready = { checks++; false }))))
        q.removeAt(0)()
        assertEquals(1, checks)
        now += 10
        r.poke(RouteTiming.POKE_MIN_MS)   // çok erken: yoklanmaz
        assertEquals(1, checks)
        now += RouteTiming.POKE_MIN_MS
        r.poke(RouteTiming.POKE_MIN_MS)
        assertEquals(2, checks)
        // Akış bekletiliyorsa (görüşme) olay adımı yürütmez
        r.paused = { true }
        now += RouteTiming.POKE_MIN_MS
        r.poke(RouteTiming.POKE_MIN_MS)
        assertEquals(2, checks)
        // Akış yokken sessiz
        r.stop("test")
        r.poke()
        assertEquals(2, checks)
    }

    /** Aynı yoklamada sayaç aynı kalır, her yoklamada artar (Haritalar tur başına bir kez okunsun diye). */
    @Test fun yoklamaSayaciTurBasinaArtar() {
        val q = ArrayList<() -> Unit>()
        val r = FlowRunner({ _, f -> q += f }, { 0L }, { })
        val seen = ArrayList<Pair<Long, Boolean>>()
        r.start(Flow("rota", 1, listOf(Step("Bekle", ready = { seen += r.tickNo to r.ticking; seen += r.tickNo to r.ticking; seen.size >= 4 }))))
        assertFalse(r.ticking)
        q.removeAt(0)(); q.removeAt(0)()
        assertEquals(seen[0].first, seen[1].first)
        assertEquals(seen[2].first, seen[3].first)
        assertTrue(seen[2].first > seen[0].first)
        assertTrue(seen.all { it.second })
        assertFalse(r.ticking)
    }

    @Test fun taramaKisitiPaketBasina() {
        val g = ScanGate()
        assertTrue(g.allow("harita", 1000, 400))
        // Haritalar az önce okundu: Martı'nın olayı düşmez
        assertTrue(g.allow("marti", 1100, 400))
        assertFalse(g.allow("harita", 1200, 400))
        assertFalse(g.allow("marti", 1300, 400))
        assertTrue(g.allow("harita", 1400, 400))
        // Pencere değişimi kısıtı aşar
        assertTrue(g.allow("marti", 1350, 400, force = true))
        assertFalse(g.allow("marti", 1500, 400))
        // Saat geri giderse kilitlenmez
        assertTrue(g.allow("marti", 100, 400))
    }

    @Test fun eskiRotaYalnizNavigasyonSuruyorsaKapatilir() {
        val old = 60_000L
        // Haritalar'da iz yok ya da rota benimsendi: tur yok
        assertFalse(OldRoute.needClose(dirty = false, adopt = false, navNotif = true, navPip = true, navSeenAgoMs = 0))
        assertFalse(OldRoute.needClose(true, adopt = true, navNotif = true, navPip = false, navSeenAgoMs = 0))
        // Navigasyon sürüyor: eskisi gibi kapatılır (üstüne yazdırılmaz)
        assertTrue(OldRoute.needClose(true, false, navNotif = true, navPip = false, navSeenAgoMs = old))
        assertTrue(OldRoute.needClose(true, false, navNotif = false, navPip = true, navSeenAgoMs = old))
        // Bildirim erişimi yok: bilinemez, eski davranış
        assertTrue(OldRoute.needClose(true, false, navNotif = null, navPip = false, navSeenAgoMs = old))
        // Navigasyon sürmüyor: Haritalar turu atlanır
        assertFalse(OldRoute.needClose(true, false, navNotif = false, navPip = false, navSeenAgoMs = old))
        // Bildirim yok ama navigasyon az önce ekrandaydı: kapatılır
        assertTrue(OldRoute.needClose(true, false, navNotif = false, navPip = false, navSeenAgoMs = OldRoute.NAV_FRESH_MS - 1))
        assertFalse(OldRoute.needClose(true, false, navNotif = false, navPip = false, navSeenAgoMs = OldRoute.NAV_FRESH_MS))
        assertTrue(OldRoute.why(true, false, false, false, old).contains("atlanıyor"))
        assertTrue(OldRoute.why(true, false, null, false, old).contains("bildirim erişimi yok"))
    }

    @Test fun rotaSohbetOkumaninOnuneGecer() {
        assertTrue(RouteFirst.preempt(JobQueue.Kind.ROUTE, front = true, running = JobQueue.Kind.CHAT_READ))
        // Sıranın sonuna giren rota kesmez
        assertFalse(RouteFirst.preempt(JobQueue.Kind.ROUTE, front = false, running = JobQueue.Kind.CHAT_READ))
        // Mesaj gönderme, arama, Adresteyim kesilmez
        for (k in listOf(JobQueue.Kind.MSG, JobQueue.Kind.CALL, JobQueue.Kind.ARRIVE, JobQueue.Kind.ROUTE, null))
            assertFalse(RouteFirst.preempt(JobQueue.Kind.ROUTE, true, k))
        // Yalnız rota keser
        for (k in listOf(JobQueue.Kind.MSG, JobQueue.Kind.CALL, JobQueue.Kind.ARRIVE, JobQueue.Kind.CHAT_READ))
            assertFalse(RouteFirst.preempt(k, true, JobQueue.Kind.CHAT_READ))
    }
}

class Fix1812cBackOfferTest {
    private fun base(awayMs: Long = 5_000, coverShown: Boolean = false) = BackOffer.In(
        enabled = true, delayMs = BackOffer.delayMs(BackOffer.DEFAULT_SEC), shift = true, available = true, idle = true,
        martiTop = false, awayMs = awayMs, coverShown = coverShown, sleeping = false, inCall = false, ringing = false,
        typing = false, mapsNav = false, sheetOpen = false, ownScreen = false, locked = false, martiBusy = false,
        sinceBringMs = -1, bounced = false)

    @Test fun besSaniyeSonraOneAlinir() {
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(base(awayMs = 4_999)))
        // Perde kapalı (sürücü başka uygulamada): önce uyarı
        assertEquals(BackOffer.Act.WARN_THEN_BRING, BackOffer.decide(base(awayMs = 5_000)))
        // Perde açık: sessizce perdenin altına
        assertEquals(BackOffer.Act.BRING_QUIET, BackOffer.decide(base(awayMs = 5_000, coverShown = true)))
    }

    @Test fun yapilmayacakDurumlar() {
        val b = base(awayMs = 60_000)
        assertNull(BackOffer.block(b))
        val blocked = listOf(
            b.copy(enabled = false), b.copy(shift = false), b.copy(sleeping = true),
            b.copy(available = false), b.copy(available = null), b.copy(idle = false), b.copy(martiTop = true),
            b.copy(inCall = true), b.copy(ringing = true), b.copy(typing = true), b.copy(mapsNav = true),
            b.copy(sheetOpen = true), b.copy(ownScreen = true), b.copy(locked = true), b.copy(martiBusy = true),
        )
        for (i in blocked) {
            assertNotNull(i.toString(), BackOffer.block(i))
            assertEquals(i.toString(), BackOffer.Act.NONE, BackOffer.decide(i))
            assertEquals(BackOffer.Act.NONE, BackOffer.decide(i.copy(coverShown = true)))
        }
        assertTrue(BackOffer.block(b.copy(available = false))!!.contains("mola"))
    }

    @Test fun geriCekilme() {
        // Asistan öne aldı, sürücü yeniden başka uygulamaya geçti: 5 sn yetmez, en az 30 sn
        val bounced = base(awayMs = 6_000).copy(sinceBringMs = 40_000, bounced = true)
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(bounced))
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(bounced.copy(awayMs = BackOffer.BACKOFF_MS - 1)))
        assertEquals(BackOffer.Act.WARN_THEN_BRING, BackOffer.decide(bounced.copy(awayMs = BackOffer.BACKOFF_MS)))
        // Öne alma tutmadıysa (Martı hiç üste gelmedi) da 30 sn'den önce yeniden denenmez
        val failed = base(awayMs = 20_000).copy(sinceBringMs = 10_000)
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(failed))
        assertEquals(BackOffer.Act.WARN_THEN_BRING, BackOffer.decide(failed.copy(awayMs = 45_000, sinceBringMs = BackOffer.BACKOFF_MS)))
        // Uzun süre sonra (sürücü itiraz etmemişti) olağan süre
        assertEquals(BackOffer.Act.WARN_THEN_BRING, BackOffer.decide(base(awayMs = 5_000).copy(sinceBringMs = 600_000)))
    }

    @Test fun sureAyari() {
        assertEquals(5_000L, BackOffer.delayMs(BackOffer.DEFAULT_SEC))
        assertEquals(BackOffer.MIN_SEC * 1000L, BackOffer.delayMs(0))
        assertEquals(BackOffer.MAX_SEC * 1000L, BackOffer.delayMs(999))
        val slow = base(awayMs = 9_000).copy(delayMs = BackOffer.delayMs(10))
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(slow))
        assertEquals(BackOffer.Act.WARN_THEN_BRING, BackOffer.decide(slow.copy(awayMs = 10_000)))
        // Süre 30 sn'den uzunsa geri çekilme onu kısaltmaz
        val long = base(awayMs = 40_000).copy(delayMs = BackOffer.delayMs(45), sinceBringMs = 50_000, bounced = true)
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(long))
        assertTrue(BackOffer.NOTIF_VERIFY_MS in 600L..800L)
    }

    @Test fun pencereSirasi() {
        val app = WindowPick.TYPE_APPLICATION
        val ws = listOf(
            WindowPick.Win(3, 9, "marti", 0),                         // sistem türü kaplama
            WindowPick.Win(app, 2, "marti", 1),
            WindowPick.Win(app, 5, "harita", 2),
            WindowPick.Win(app, 4, "marti", 3),
            WindowPick.Win(WindowPick.TYPE_INPUT_METHOD, 8, "marti", 4),  // klavye sayılmaz
            WindowPick.Win(4, 7, null, 5),
        )
        // Uygulama pencereleri önce (üstten alta), sonra öbür türler
        assertEquals(listOf(3, 1, 0), WindowPick.order(ws, "marti").map { it.index })
        assertEquals(listOf(0), WindowPick.overlays(ws, "marti").map { it.index })
        // Uygulama penceresi yoksa (teklif yalnız kaplamada) kaplama bulunur
        assertEquals(listOf(0), WindowPick.order(ws.filter { it.type != app }, "marti").map { it.index })
        assertTrue(WindowPick.order(ws, "baska").isEmpty())
        assertEquals(android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION, WindowPick.TYPE_APPLICATION)
        assertEquals(android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD, WindowPick.TYPE_INPUT_METHOD)
    }

    @Test fun talepBildirimi() {
        assertTrue(RequestNotif.isRequest("Yeni Yolculuk Talebi", ""))
        assertTrue(RequestNotif.isRequest("Martı", "Yeni bir yolculuk talebi var"))
        assertFalse(RequestNotif.isRequest("Yeni mesaj", "Merhaba"))
        // Erişilebilirlik olayı + bildirim dinleyicisi aynı bildirimi getirirse bir kez işlenir
        val d = RequestNotif.Dedupe()
        assertTrue(d.first(10_000))
        assertFalse(d.first(10_400))
        assertFalse(d.first(10_000 + RequestNotif.DEDUPE_MS - 1))
        assertTrue(d.first(10_000 + RequestNotif.DEDUPE_MS))
    }
}
