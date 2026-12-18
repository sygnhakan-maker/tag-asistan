package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

/** 18.12 inceleme düzeltmeleri (v0.9.85): öne alma engelleri, takılma ölçüsü, yoklama arası, panelden yazım, hedef, sayaç. */
class Fix1812eBackOfferTest {
    private fun base() = BackOffer.In(
        enabled = true, delayMs = BackOffer.delayMs(BackOffer.DEFAULT_SEC), shift = true, available = true, idle = true,
        martiTop = false, awayMs = 5_000, coverShown = false, sleeping = false, inCall = false, ringing = false,
        typing = false, mapsNav = false, sheetOpen = false, ownScreen = false, locked = false, martiBusy = false,
        sinceBringMs = -1, bounced = false)

    @Test fun sistemEkranindaOneAlinmaz() {
        assertEquals(BackOffer.Act.WARN_THEN_BRING, BackOffer.decide(base()))
        // Sağlık ekranının açtırdığı Ayarlar, kurulum ve izin ekranı: süre ne kadar uzarsa uzasın öne alınmaz
        val sys = base().copy(systemScreen = true, awayMs = 600_000)
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(sys))
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(sys.copy(coverShown = true)))
        assertTrue(BackOffer.block(sys)!!.contains("sistem ekranı"))
        // Güncelleme için Otomatik Engelleyici adımı bekleniyor
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(base().copy(updating = true)))
        assertNotNull(BackOffer.block(base().copy(updating = true)))
    }

    @Test fun sistemEkraniPaketleri() {
        listOf("com.android.settings", "com.samsung.android.settings.intelligence", "com.google.android.packageinstaller",
            "com.samsung.android.packageinstaller", "com.google.android.permissioncontroller", "com.android.permissioncontroller",
            "com.google.android.documentsui", "com.samsung.android.lool").forEach { assertTrue(it, BackOffer.isSystemScreen(it)) }
        listOf(null, "", "com.whatsapp", "com.google.android.apps.maps", "com.enparabank.retail", "com.sec.android.app.launcher")
            .forEach { assertFalse(it.toString(), BackOffer.isSystemScreen(it)) }
    }

    @Test fun surucuHaritalaraKendiGectiyseOneAlinmaz() {
        val i = base().copy(userMaps = true)
        assertEquals(BackOffer.Act.NONE, BackOffer.decide(i))
        assertTrue(BackOffer.block(i)!!.contains("Haritalar"))
        // Pencere bitince (çağıran userMaps = false verir) olağan kural geri gelir
        assertEquals(BackOffer.Act.WARN_THEN_BRING, BackOffer.decide(i.copy(userMaps = false)))
        assertEquals(3 * 60_000L, BackOffer.USER_MAPS_MS)
    }
}

class Fix1812eFlowTest {
    private val MAP = CoverLive.Step.MAP

    @Test fun uzunBekleyenAdimTakilmisSayilmaz() {
        assertEquals(CoverLive.STUCK_MS, CoverLive.stuckAfter(0, false))
        assertEquals(CoverLive.STUCK_MS, CoverLive.stuckAfter(3_000, false))
        assertEquals(49_000L, CoverLive.stuckAfter(49_000, false))
        assertEquals("yeniden denenen adım 8 sn'de takılı", CoverLive.STUCK_MS, CoverLive.stuckAfter(49_000, true))
        // "Haritalar rotayı açsın" 45 sn bekleyebilir: 20. saniyede hâlâ çalışıyor görünür
        val waiting = CoverLive.of(CoverLive.Input(running = MAP, runningSince = 100_000L, budgetMs = 49_000), 120_000L)
        assertEquals(CoverLive.Kind.WORK, waiting.kind); assertNull(waiting.retry)
        // Pay dolunca ya da adım yeniden deneniyorsa takılı
        assertEquals(CoverLive.Kind.STUCK, CoverLive.of(CoverLive.Input(running = MAP, runningSince = 100_000L, budgetMs = 49_000), 149_000L).kind)
        val retried = CoverLive.of(CoverLive.Input(running = MAP, runningSince = 100_000L, budgetMs = 49_000, retried = true), 108_000L)
        assertEquals(CoverLive.Kind.STUCK, retried.kind); assertEquals(MAP, retried.retry)
        // Pay bilinmiyorsa eski ölçü
        assertEquals(CoverLive.Kind.STUCK, CoverLive.of(CoverLive.Input(running = MAP, runningSince = 100_000L), 108_000L).kind)
    }

    @Test fun adimMotoruPayiVeYenidenDenemeyiBildirir() {
        val q = ArrayList<() -> Unit>()
        var now = 0L
        val r = FlowRunner({ _, f -> q += f }, { now }, { })
        assertEquals(0L, r.stepBudgetMs)
        var ok = false
        var acts = 0
        r.unblock = { _, _, _ -> true }
        r.start(Flow("rota", 1, listOf(
            Step("Bekle", ready = { ok }, act = { acts++ }, readyMs = 45_000, doneMs = 4_000, settleMs = 300))))
        assertEquals(49_300L, r.stepBudgetMs)
        assertFalse(r.stepRetried)
        q.removeAt(0)()
        // Süre doldu: adım tutmadı, bir kez daha deneniyor
        now += 46_000
        q.removeAt(0)()
        assertTrue(r.busy); assertTrue(r.stepRetried)
        assertEquals(now, r.stepSince)
        r.stop("test")
        // Sonuç gelmeyince basışın yinelenmesi de yeniden denemedir
        q.clear(); now = 0L
        var done = false
        r.start(Flow("mesaj", 1, listOf(Step("Gönder", act = { acts++ }, done = { done }, doneMs = 1_000, tries = 2))))
        q.removeAt(0)()
        assertFalse(r.stepRetried)
        now += 1_500; q.removeAt(0)()
        assertTrue(r.stepRetried)
        done = true
    }

    @Test fun pokeArasiYoklamaninBitisindenSayilir() {
        val q = ArrayList<() -> Unit>()
        var now = 1_000L
        val r = FlowRunner({ _, f -> q += f }, { now }, { })
        var checks = 0
        val slow = ArrayList<Long>()
        r.onSlowTick = { _, _, ms -> slow += ms }
        // Yoklamanın kendisi 400 ms sürüyor (ekran ağacı okuması)
        r.start(Flow("rota", 1, listOf(Step("Bekle", ready = { checks++; now += 400; false }))))
        q.removeAt(0)()
        assertEquals(1, checks)
        assertEquals(400L, r.lastTickMs)
        assertEquals(listOf(400L), slow)
        // Yoklama başından 400 ms geçti ama bitişinden hiç geçmedi: olay yeni yoklama başlatmaz
        r.poke(RouteTiming.POKE_MIN_MS)
        assertEquals(1, checks)
        now += RouteTiming.POKE_MIN_MS - 1
        r.poke(RouteTiming.POKE_MIN_MS)
        assertEquals(1, checks)
        now += 1
        r.poke(RouteTiming.POKE_MIN_MS)
        assertEquals(2, checks)
        assertTrue(RouteTiming.POKE_MIN_MS >= 150L)
        assertTrue(FlowRunner.SLOW_TICK_MS <= 200L)
        r.stop("test")
    }

    @Test fun haritalarinIcerikOlayiYoklatmaz() {
        assertTrue(RoutePoke.wants(marti = true, maps = false, windowState = false, content = true))
        assertTrue(RoutePoke.wants(marti = true, maps = false, windowState = true, content = false))
        assertTrue(RoutePoke.wants(marti = false, maps = true, windowState = true, content = false))
        assertFalse(RoutePoke.wants(marti = false, maps = true, windowState = false, content = true))
        assertFalse(RoutePoke.wants(marti = false, maps = false, windowState = true, content = true))
        assertFalse(RoutePoke.wants(marti = true, maps = false, windowState = false, content = false))
    }

    @Test fun atlananTurunUyusmazligiHakHarcamaz() {
        assertFalse(RouteRetryCount.counts(skippedClose = true, redo = false))
        assertTrue(RouteRetryCount.counts(skippedClose = false, redo = false))
        // Yeniden alış her zaman sayılır (döngü olmasın)
        assertTrue(RouteRetryCount.counts(skippedClose = true, redo = true))
        assertTrue(RouteRetryCount.counts(skippedClose = false, redo = true))
    }

    @Test fun perdeOdaktaykenGeriBasilmaz() {
        assertTrue(BackKey.held(coverFocused = true))
        assertFalse(BackKey.held(coverFocused = false))
    }
}

class Fix1812eDriverWroteTest {
    @Test fun paneldenYazincaOtomatikMesajGitmez() {
        val flow = 1_000_000L
        val wrote = flow + 30_000
        // Bu işte panelden yazılmadı: her şey serbest
        listOf("kabul", "yaklaşma", "adres", "cevap").forEach {
            assertTrue(it, DriverWrote.allows(it, 0L, flow, flow + 60_000))
            assertTrue("önceki işte yazılan sayılmaz: $it", DriverWrote.allows(it, flow - 5_000, flow, flow + 60_000))
        }
        // Yazıldı: kabul mesajı bu işte gitmez; yaklaşma / adres 3 dk gitmez, sonra gider
        assertFalse(DriverWrote.allows("kabul", wrote, flow, wrote + 10 * 60_000))
        assertFalse(DriverWrote.allows("yaklaşma", wrote, flow, wrote + 60_000))
        assertFalse(DriverWrote.allows("adres", wrote, flow, wrote + DriverWrote.QUIET_MS))
        assertTrue(DriverWrote.allows("yaklaşma", wrote, flow, wrote + DriverWrote.QUIET_MS + 1))
        assertTrue(DriverWrote.allows("adres", wrote, flow, wrote + DriverWrote.QUIET_MS + 1))
        // Sürücünün kendi mesajı ve öbür nedenler etkilenmez
        assertTrue(DriverWrote.allows(CoverChat.WHY_DRIVER, wrote, flow, wrote + 1))
    }

    @Test fun sorudanSonraYazildiysaHazirCevapBayat() {
        assertTrue(DriverWrote.replyStale(askedAt = 5_000, wroteAt = 9_000))
        // Yolcu sürücünün mesajından SONRA sorduysa cevap gider
        assertFalse(DriverWrote.replyStale(askedAt = 9_500, wroteAt = 9_000))
        assertFalse(DriverWrote.replyStale(askedAt = 5_000, wroteAt = 0))
    }
}

class Fix1812eFinanceTest {
    private val ist = TimeZone.getTimeZone("Europe/Istanbul")

    private fun totals(gross: Double, jobs: Int, min: Long, marti: Double = 0.0) = Earnings.compute(Earnings.Input(
        "Gün", Earnings.Kind.WORKDAY, 0L, now = 10L * 3_600_000L,
        shifts = listOf(Earnings.Shift(1000L, 1000L + min * 60_000L, 0.0, 0.0, 0.0)),
        jobs = (0 until jobs).map { Earnings.Job(2000L + it, true, gross / jobs, 0.0, 0.0, 0.0) },
        transfers = emptyList(), incoming = emptyList(),
        expenses = if (marti > 0) listOf(Earnings.Expense(500L, marti, Earnings.PKG_CAT, pkg = "günlük")) else emptyList(),
        fuel = Earnings.Fuel(0.0, 0.0), zone = ist,
    ))

    /** Hedefe 40 kuruş kala ekranda "hedefe ₺0 · ~1 iş" ve %99 yazıyordu. */
    @Test fun hedefGosterimleAyniHassasiyette() {
        val t = totals(1999.60, 4, 240)
        assertEquals(1999.60, t.net, 0.001)
        val d = Finance.dayOf(t, 2000.0)
        assertEquals(0.0, d.remaining, 0.0001)
        assertEquals(0, d.jobsLeft)
        assertEquals(100, d.pct)
        assertEquals(1f, d.progress!!, 0.0001f)
        // Yarım lira ve üstü kaldıysa hâlâ kalmıştır (ekranda ₺1 yazar)
        val near = Finance.dayOf(totals(1999.40, 4, 240), 2000.0)
        assertEquals(0.60, near.remaining, 0.001)
        assertEquals(99, near.pct); assertEquals(1, near.jobsLeft)
        assertTrue(near.progress!! < 1f)
        // Hedef aşıldıysa yüzde olduğu gibi kalır
        assertEquals(125, Finance.dayOf(totals(2500.0, 5, 240), 2000.0).pct)
        // Hedef yoksa değişiklik yok
        val none = Finance.dayOf(t, 0.0)
        assertNull(none.pct); assertNull(none.progress); assertEquals(0.0, none.remaining, 0.0001)
    }

    /** Gün kapalıyken karttan yakalanan kişisel harcama "sıradaki gün"ü başlatmaz. */
    @Test fun kisiselHarcamaSiradakiGunuBaslatmaz() {
        val le = 100_000L
        fun x(t: Long, cat: String, business: Boolean) = Earnings.Expense(t, 250.0, cat, business = business)
        assertFalse(Reports.pendingOpens(0L, le, listOf(x(le + 5, "Market", false))))
        assertFalse(Reports.pendingOpens(0L, le, listOf(x(le + 5, "Transfer", false))))
        // Yakıt alımı gider değildir (km üzerinden düşer): başlatmaz
        assertFalse(Reports.pendingOpens(0L, le, listOf(x(le + 5, Earnings.FUEL_CAT, true))))
        // İş gideri (Martı paketi, elle girilen otopark) başlatır
        assertTrue(Reports.pendingOpens(0L, le, listOf(x(le + 5, Earnings.PKG_CAT, true))))
        assertTrue(Reports.pendingOpens(0L, le, listOf(x(le + 5, "Market", false), x(le + 9, "Otopark", true))))
        // Kapanıştan önceki gider, açık gün ve hiç kapatılmamış gün
        assertFalse(Reports.pendingOpens(0L, le, listOf(x(le - 5, "Otopark", true))))
        assertFalse(Reports.pendingOpens(50_000L, le, listOf(x(le + 5, "Otopark", true))))
        assertFalse(Reports.pendingOpens(0L, 0L, listOf(x(le + 5, "Otopark", true))))
    }
}

class Fix1812eNoticesTest {
    @Before fun setUp() { CoverNotices.onChange = null; CoverNotices.clear() }

    /** Sayaç kimlik başına: 5 mesajı taşıyan sohbet okununca kalan 1 görünür ("6" → "5" değil). */
    @Test fun silinenBildirimTasidigiKadarDuser() {
        val w = "com.whatsapp"
        (1..5).forEach { CoverNotices.post(w, "Ayşe", "mesaj $it", it * 10_000L) }
        CoverNotices.post(w, "Mehmet", "Selam", 60_000)
        assertEquals(6, CoverNotices.groups(70_000).single().count)
        CoverNotices.remove(CoverNotices.idOf(w, "Ayşe"))
        val g = CoverNotices.groups(70_000).single()
        assertEquals(1, g.count); assertEquals("Mehmet", g.title)
        CoverNotices.remove(CoverNotices.idOf(w, "Mehmet"))
        assertTrue(CoverNotices.groups(70_000).isEmpty())
    }

    /** Aynı tutarlı ikinci ödeme (özeti aynı, ham metni farklı) sayılır ve saati yenilenir; aynı bildirimin yinelemesi sayılmaz. */
    @Test fun ayniTutarliIkinciOdemeSayilir() {
        val b = "com.enparabank.retail"
        fun raw(who: String, bal: String) = "12/12/2026 tarihinde vadesiz TL hesabınıza $who adlı göndericiden 250,00 TL tutarında " +
            "para transferi (FAST) gelmiştir. İşlem sonrası hesap bakiyesi: $bal TL"
        assertTrue(CoverNotices.post(b, "Enpara", raw("Ad Soyad", "1.250,00"), 10_000))
        // İkinci kaynak aynı bildirimi getirdi: değişiklik yok
        assertFalse(CoverNotices.post(b, "Enpara", raw("Ad Soyad", "1.250,00"), 10_200))
        assertEquals(1, CoverNotices.groups(11_000).single().count)
        // Başka yolcudan aynı tutar: özet aynı ("250 TL geldi") ama ayrı ödeme
        assertTrue(CoverNotices.post(b, "Enpara", raw("Baska Kisi", "1.500,00"), 90_000))
        val g = CoverNotices.groups(91_000).single()
        assertEquals(2, g.count); assertEquals(90_000L, g.at); assertEquals("250 TL geldi", g.text); assertTrue(g.priority)
    }

    @Test fun gizliSeciliykenZorunluEkranKazancsiz() {
        assertNull(CoverPlan.forcedDay("gizli", "gün"))
        assertEquals("gün", CoverPlan.forcedDay("karisim", "gün"))
        assertNull(CoverPlan.forcedDay<String>("karisim", null))
    }
}
