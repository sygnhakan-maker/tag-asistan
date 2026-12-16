package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hakan.tagasistan.CleanPlan.Step as S

/** v0.9.43 hızlı temizlik: üç dokunuş sayacı, temizlik planı, uyku kararı, "Tümünü kapat" eşleştirici. */
class CleanTest {

    // ------------------------------------------------------------------ TapCounter

    /** Sahte saat + zamanlayıcı: [at] ile zaman ilerletilir, süresi gelen işler çalışır. */
    private class Rig(triple: Boolean = true) {
        var on = triple
        var now = 0L
        val events = ArrayList<String>()
        private val jobs = ArrayList<Pair<Long, () -> Unit>>()
        val c = TapCounter({ on }, { ms, r -> jobs += (now + ms) to r },
            onTap = { events += "tek@$it" }, onDoubleTap = { events += "çift" },
            onTripleTap = { events += "üç@$it" }, onLongPress = { events += "uzun" })
        fun at(t: Long) {
            while (true) {
                val j = jobs.filter { it.first <= t }.minByOrNull { it.first } ?: break
                jobs.remove(j); now = j.first; j.second()
            }
            now = t
        }
        /** [t] anında parmak değer, [hold] ms sonra kalkar. */
        fun tap(t: Long, hold: Long = 50, moved: Boolean = false) { at(t + hold); c.up(t, t + hold, moved) }
    }

    @Test fun tekDokunus() {
        val r = Rig()
        r.tap(1000)
        r.at(1050 + TapCounter.WINDOW_MS - 1); assertTrue(r.events.isEmpty())
        r.at(1050 + TapCounter.WINDOW_MS)
        // Tek dokunuşa parmağın DEĞDİĞİ an gider (AutoAccept.tapCancels bunu kullanır)
        assertEquals(listOf("tek@1000"), r.events)
    }

    @Test fun ciftDokunus() {
        val r = Rig()
        r.tap(1000); r.tap(1200)
        // Üçlü açıkken çift dokunuş üçüncüyü bekler
        r.at(1250 + TapCounter.THIRD_MS - 1); assertTrue(r.events.isEmpty())
        r.at(1250 + TapCounter.THIRD_MS)
        assertEquals(listOf("çift"), r.events)
        r.at(10_000); assertEquals(1, r.events.size)
    }

    @Test fun ucDokunusAnindaVeTekCiftCalismaz() {
        val r = Rig()
        r.tap(1000); r.tap(1200); r.tap(1400)
        assertEquals(listOf("üç@1000"), r.events)   // üçüncü kalkışta hemen
        r.at(10_000)
        assertEquals(listOf("üç@1000"), r.events)   // bekleyen tek / çift geri çağrıları çalışmadı
    }

    @Test fun pencereSiniri() {
        // İkinci dokunuş pencerenin son ms'sinde kalkarsa çift sayılır
        val a = Rig()
        a.tap(1000, hold = 50); a.tap(1050 + TapCounter.WINDOW_MS - 1 - 50, hold = 50)
        a.at(10_000); assertEquals(listOf("çift"), a.events)
        // Pencere dolduktan sonra kalkarsa iki ayrı tek dokunuş
        val b = Rig()
        b.tap(1000, hold = 50); b.tap(1050 + TapCounter.WINDOW_MS + 1 - 50, hold = 50)
        b.at(10_000); assertEquals(2, b.events.size); assertTrue(b.events.all { it.startsWith("tek@") })
        // Üçüncü dokunuş ikinciden sonraki pencereyi kaçırırsa: çift + tek (temizlik yok)
        val c = Rig()
        c.tap(1000); c.tap(1200); c.tap(1250 + TapCounter.THIRD_MS + 1 - 50)
        c.at(10_000); assertEquals("çift", c.events[0]); assertTrue(c.events[1].startsWith("tek@")); assertEquals(2, c.events.size)
    }

    @Test fun suruklemeVeBasiliTutmaSayilmaz() {
        val r = Rig()
        r.tap(1000); r.tap(1100, moved = true); r.tap(1200); r.tap(1300, moved = true)
        r.at(10_000)
        assertEquals(listOf("çift"), r.events)        // iki sürükleme sayılmadı: üçlü olmadı
        val l = Rig()
        l.tap(1000); l.tap(1100); l.tap(1200, hold = TapCounter.LONG_MS + 1)
        l.at(10_000)
        // Basılı tutma üçüncü dokunuş değil: o sürerken pencere dolar (çift), bırakınca basılı tutma; temizlik yok
        assertEquals(listOf("çift", "uzun"), l.events)
    }

    @Test fun kapaliykenEskiDavranis() {
        val r = Rig(triple = false)
        r.tap(1000); r.tap(1200)
        assertEquals(listOf("çift"), r.events)        // ikinci kalkışta ANINDA (v0.9.42 ile aynı)
        r.at(10_000); assertEquals(listOf("çift"), r.events)
        val s = Rig(triple = false)
        s.tap(1000)
        s.at(1050 + TapCounter.WINDOW_MS - 1); assertTrue(s.events.isEmpty())
        s.at(1050 + TapCounter.WINDOW_MS); assertEquals(listOf("tek@1000"), s.events)
        // Kapalıyken üç dokunuş: çift + tek; temizlik hiç çağrılmaz
        val t = Rig(triple = false)
        t.tap(1000); t.tap(1150); t.tap(1300); t.at(10_000)
        assertEquals("çift", t.events[0]); assertTrue(t.events.none { it.startsWith("üç") })
        val u = Rig(triple = false)
        u.tap(1000, hold = 701); assertEquals(listOf("uzun"), u.events)
    }

    /** Üçlü dokunuşun ilk dokunuşu otomatik kabulü iptal etmez: onTap hiç çağrılmaz. */
    @Test fun ucluDokunusKabulIptalEtmez() {
        val r = Rig()
        r.tap(5000); r.tap(5150); r.tap(5300); r.at(20_000)
        assertTrue(r.events.none { it.startsWith("tek") })
        // Bilinçli tek dokunuş yine iptal eder (kart göründükten sonra başladı)
        assertTrue(AutoAccept.tapCancels(5000, 3000, 3200))
    }

    // ------------------------------------------------------------------ CleanPlan

    private fun plan(
        phase: Tracker.Phase = Tracker.Phase.NONE, available: Boolean? = true, pending: Boolean = false, offer: Boolean = false,
        inCall: Boolean = false, nav: Boolean = false, car: Boolean = false, notif: Boolean = true, photo: Boolean = false,
    ) = CleanPlan.plan(phase, available, pending, offer, inCall, nav, car, notif, photo)

    @Test fun teklifVarkenBosPlan() {
        for (p in listOf(plan(pending = true), plan(offer = true), plan(phase = Tracker.Phase.PICKUP, pending = true))) {
            assertEquals(CleanPlan.Mode.NONE, p.mode); assertTrue(p.steps.isEmpty())
        }
    }

    @Test fun isSurerkenHafif() {
        for (p in listOf(plan(phase = Tracker.Phase.PICKUP), plan(phase = Tracker.Phase.DROPOFF, nav = true), plan(inCall = true), plan(photo = true))) {
            assertEquals(CleanPlan.Mode.LIGHT, p.mode)
            assertEquals(listOf(S.HIDE_OVERLAYS, S.STOP_FLOWS_AND_SOUND, S.CANCEL_ALL_NOTIFS, S.HOME, S.VIBRATE_SHORT), p.steps)
            // Martı, Haritalar, medya ve vardiyaya dokunulmaz; şerit yok
            for (no in listOf(S.SET_BUSY, S.CLOSE_MAPS_NAV, S.MEDIA_PAUSE, S.RECENTS_CLOSE_ALL, S.STOP_SHIFT, S.COUNTDOWN,
                    S.FORCE_STOP, S.FINAL_CHECK)) assertFalse(no in p.steps)   // 16.12: hafif mod değişmedi
        }
        val noAccess = plan(phase = Tracker.Phase.PICKUP, notif = false)
        assertFalse(S.CANCEL_ALL_NOTIFS in noAccess.steps)
        assertTrue(noAccess.skipped.any { it.contains("bildirim erişimi yok") })
        // v0.9.45: erişim yokken bildirim paneli temizlenir (ana ekrandan önce)
        assertEquals(listOf(S.HIDE_OVERLAYS, S.STOP_FLOWS_AND_SOUND, S.CLEAR_SHADE, S.HOME, S.VIBRATE_SHORT), noAccess.steps)
    }

    @Test fun tamTemizlikSirasi() {
        val p = plan(available = true, nav = true, car = false, notif = true)
        assertEquals(CleanPlan.Mode.FULL, p.mode)
        // 16.12 kaydı: Durmaya zorla → (erişimle silme) → bildirim paneli → son uygulamalar → son kontrol → HOME → Mola
        assertEquals(listOf(S.COUNTDOWN, S.STOP_FLOWS_AND_SOUND, S.HIDE_OVERLAYS, S.SET_BUSY, S.MEDIA_PAUSE, S.CLOSE_MAPS_NAV,
            S.CANCEL_OWN_NOTIFS, S.FORCE_STOP, S.CANCEL_ALL_NOTIFS, S.CLEAR_SHADE, S.RECENTS_CLOSE_ALL, S.FINAL_CHECK,
            S.HOME, S.STOP_SHIFT), p.steps)
        // Erişim yoksa yalnız erişimle silme düşer, panel yine çalışır
        assertEquals(listOf(S.COUNTDOWN, S.STOP_FLOWS_AND_SOUND, S.HIDE_OVERLAYS, S.SET_BUSY, S.MEDIA_PAUSE, S.CLOSE_MAPS_NAV,
            S.CANCEL_OWN_NOTIFS, S.FORCE_STOP, S.CLEAR_SHADE, S.RECENTS_CLOSE_ALL, S.FINAL_CHECK, S.HOME, S.STOP_SHIFT),
            plan(available = true, nav = true, car = false, notif = false).steps)
    }

    @Test fun tamTemizlikDegismezler() {
        for (av in listOf(true, false, null)) for (nav in listOf(true, false)) for (car in listOf(true, false)) for (nt in listOf(true, false)) {
            val p = plan(available = av, nav = nav, car = car, notif = nt)
            assertEquals(CleanPlan.Mode.FULL, p.mode)
            assertEquals(S.COUNTDOWN, p.steps.first())               // vazgeçme şeridi zorunlu ve ilk
            assertEquals(S.STOP_SHIFT, p.steps.last())               // vardiya (FGS) EN SON durur
            assertEquals(S.HOME, p.steps[p.steps.size - 2])
            assertTrue(p.steps.indexOf(S.RECENTS_CLOSE_ALL) < p.steps.indexOf(S.STOP_SHIFT))
            assertTrue(S.SET_BUSY in p.steps)                        // 16.12 kaydı: durum ne olursa olsun, ekrandan okur
            assertEquals(!car, S.MEDIA_PAUSE in p.steps)             // araç bağlıyken müzik durmaz
            assertEquals(nav && !car, S.CLOSE_MAPS_NAV in p.steps)   // navigasyon görüldüyse ve araç bağlı değilse
            assertEquals(nt, S.CANCEL_ALL_NOTIFS in p.steps)
            // 16.12 kaydı: panel erişim olsa da olmasa da temizlenir; erişim varsa önce cancelAll
            assertTrue(S.CLEAR_SHADE in p.steps)
            if (nt) assertTrue(p.steps.indexOf(S.CANCEL_ALL_NOTIFS) < p.steps.indexOf(S.CLEAR_SHADE))
            // Durmaya zorla: panelden ve son uygulamalardan ÖNCE (kalıcı bildirimler gider, Ayarlar Tümünü kapat ile kapanır)
            assertTrue(S.FORCE_STOP in p.steps)
            assertTrue(p.steps.indexOf(S.CANCEL_OWN_NOTIFS) < p.steps.indexOf(S.FORCE_STOP))
            assertTrue(p.steps.indexOf(S.FORCE_STOP) < p.steps.indexOf(S.CLEAR_SHADE))
            assertTrue(p.steps.indexOf(S.CLEAR_SHADE) < p.steps.indexOf(S.RECENTS_CLOSE_ALL))
            // Son kontrol: son uygulamalardan sonra, HOME'dan hemen önce
            assertEquals(p.steps.size - 3, p.steps.indexOf(S.FINAL_CHECK))
            assertTrue(p.steps.indexOf(S.RECENTS_CLOSE_ALL) < p.steps.indexOf(S.FINAL_CHECK))
            assertTrue(p.steps.indexOf(S.SET_BUSY) < p.steps.indexOf(S.FORCE_STOP))   // önce Meşgul (doğrulanırsa Martı durur)
            assertTrue(S.CANCEL_OWN_NOTIFS in p.steps)
            assertEquals(p.steps.size, p.steps.toSet().size)
        }
    }

    @Test fun atlananlarYazilir() {
        val p = plan(available = false, nav = true, car = true, notif = false)
        // 16.12 kaydı (20:58:14, 21:02:35): Meşgul adımı artık hiç atlanmaz (bilinmiyorken de, "zaten Meşgul"ken de)
        assertTrue(p.skipped.none { it.contains("Meşgul") })
        assertTrue(p.skipped.any { it.contains("medya") && it.contains("araç bağlı") })
        assertTrue(p.skipped.any { it.contains("Haritalar") && it.contains("araç bağlı") })
        assertTrue(p.skipped.any { it.contains("bildirim erişimi yok") })
        assertTrue(plan(available = null).skipped.none { it.contains("Meşgul") })
        assertTrue(S.SET_BUSY in plan(available = null).steps && S.SET_BUSY in plan(available = false).steps)
        assertTrue(plan(nav = false).skipped.any { it.contains("görülmedi") })
    }

    @Test fun sureSinirlari() {
        assertEquals(18_000L, CleanPlan.TOTAL_MS)
        assertEquals(1_500L, CleanPlan.COUNTDOWN_MS)
        assertEquals(5_000L, CleanPlan.BUSY_MS)
        assertEquals(1_500L, CleanPlan.CLOSE_ALL_MS)
        // Meşgul + Haritalar + Tümünü kapat en uzun halleriyle bile toplam sınırın altında
        assertTrue(CleanPlan.BUSY_MS + CleanPlan.MAPS_MS + CleanPlan.CLOSE_ALL_MS < CleanPlan.TOTAL_MS)
        // 16.12: Durmaya zorla bütçesi bitince Tümünü kapat (3 basış + doğrulama) ve son kontrole süre kalır
        val recentsWorst = Settle.MAX_MS + CleanPlan.CLOSE_ALL_MS + (1 + CleanPlan.CLOSE_ALL_RETRIES) * CleanPlan.CLOSE_ALL_VERIFY_MS
        assertTrue(ForceStop.BUDGET_MS + ForceStop.PER_APP_MS + recentsWorst < CleanPlan.TOTAL_MS)
        assertTrue(CleanPlan.FINAL_SKIP_AFTER_MS + 3_000L <= CleanPlan.TOTAL_MS)
    }

    // ------------------------------------------------------------------ uyku

    @Test fun uykudaEngellenenler() {
        for (a in Sleep.Act.values()) {
            assertTrue(Sleep.allowed(a, sleeping = false))
            assertFalse(Sleep.allowed(a, sleeping = true))
        }
        // Temizliğin kendi adımı yalnız uygulama öne almayı açar; konuşma / kart / teklif açma yine kapalı
        assertTrue(Sleep.allowed(Sleep.Act.LAUNCH, sleeping = true, cleanStep = true))
        for (a in Sleep.Act.values().filter { it != Sleep.Act.LAUNCH }) assertFalse(Sleep.allowed(a, sleeping = true, cleanStep = true))
    }

    @Test fun uykudaTalepBildirimiAcilmaz() {
        assertFalse(Sleep.openOffer(isMarti = true, automation = true, prefOpen = true, isRequest = true, sleeping = true))
        // Vardiya başlatılınca bayrak silinir: eski davranış
        assertTrue(Sleep.openOffer(isMarti = true, automation = true, prefOpen = true, isRequest = true, sleeping = false))
        // Uyku dışında eski koşulların hepsi aynen geçerli
        assertFalse(Sleep.openOffer(false, true, true, true, false))
        assertFalse(Sleep.openOffer(true, false, true, true, false))
        assertFalse(Sleep.openOffer(true, true, false, true, false))
        assertFalse(Sleep.openOffer(true, true, true, false, false))
    }

    // ------------------------------------------------------------------ "Tümünü kapat"

    @Test fun tumunuKapatMetni() {
        assertTrue(CloseAll.matchesText("Tümünü kapat"))
        assertTrue(CloseAll.matchesText("TÜMÜNÜ KAPAT"))
        assertTrue(CloseAll.matchesText("  Tümünü  kapat "))
        assertTrue(CloseAll.matchesText("Close all"))
        assertTrue(CloseAll.matchesText("CLOSE ALL"))
        assertTrue(CloseAll.matchesText("Clear all"))
        // Benzer metinlere basılmaz
        for (no in listOf("Kapat", "Close", "Tümünü kapatma", "Uygulamayı kapat", "Tümü", "Navigasyonu kapat", "", null)) assertFalse("$no", CloseAll.matchesText(no))
    }

    @Test fun tumunuKapatKimligi() {
        assertTrue(CloseAll.matchesId("com.sec.android.app.launcher:id/clear_all_button"))
        assertTrue(CloseAll.matchesId("com.android.launcher3:id/clear_all"))
        assertFalse(CloseAll.matchesId("com.sec.android.app.launcher:id/close_button"))
        assertFalse(CloseAll.matchesId(null))
    }

    @Test fun onceMetinSonraKimlik() {
        // Metin eşleşen varsa o seçilir (kimliği eşleşen daha önce gelse de)
        assertEquals(2, CloseAll.pick(listOf("Kapat" to "x:id/clear_all", "Ara" to null, "Tümünü kapat" to "x:id/btn")))
        // Metin yoksa kimlik
        assertEquals(1, CloseAll.pick(listOf("Kapat" to "x:id/close", null to "x:id/clear_all_button")))
        // Yalnız "Kapat" varsa ya da liste boşsa: basılmaz (HOME'a geçilir)
        assertEquals(-1, CloseAll.pick(listOf("Kapat" to "x:id/close", "Ayarlar" to null)))
        assertEquals(-1, CloseAll.pick(emptyList()))
    }
}
