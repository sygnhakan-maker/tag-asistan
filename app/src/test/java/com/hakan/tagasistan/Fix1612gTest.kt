package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16.12 akşam kayıtları (19:35–20:56, v0.9.46 / v0.9.47): arama bildiriminde rehber adı, görüşme sırasında ekran
 * görüntüsü, iş yokken reddedilen rehber araması, geç görülen yolcu mesajları, Haritalar'ı beklerken boşa geçen süre.
 * Örnek adlar uydurmadır.
 */
class Fix1612gTest {

    // ------------------------------------------------------------ 1. arama bildiriminde ad
    @Test fun aramaBildirimiBaslikBasHarfe() {
        val l = "[BİLDİRİM com.samsung.android.incallui] başlık=Ayşe Yılmaz | metin= | uzun= | alt="
        assertEquals("[BİLDİRİM com.samsung.android.incallui] başlık=A. Y. | metin= | uzun= | alt=", CallPrivacy.maskLine(l))
    }

    @Test fun genelSozcuklerKalir() {
        assertEquals("Gelen arama", CallPrivacy.maskField("Gelen arama"))
        assertEquals("Cevapsız arama: Ç.", CallPrivacy.maskField("Cevapsız arama: Çiğdem"))
        assertEquals("*** *** ** 62", CallPrivacy.maskField("*** *** ** 62"))
    }

    @Test fun maskeTekrarlanincaDegismez() {
        val once = CallPrivacy.maskLine("[BİLDİRİM com.google.android.dialer] başlık=Veli Can Er | metin=Gelen arama | uzun= | alt=")
        assertEquals(once, CallPrivacy.maskLine(once))
        assertTrue(once.contains("başlık=V. C. E."))
    }

    @Test fun recorderMaskVeRemaskAramaBasligini() {
        val l = "[20:31:00.777] [BİLDİRİM com.samsung.android.incallui] başlık=Ali Veli | metin= | uzun= | alt="
        val r = Recorder.remaskLine(l)
        assertTrue(r.startsWith("[20:31:00.777] "))
        assertFalse(r.contains("Ali") || r.contains("Veli"))
        assertFalse(Recorder.mask(l).contains("Veli"))
    }

    @Test fun whatsappAramasiMaskelenirMesajiDokunulmaz() {
        val call = "[BİLDİRİM com.whatsapp] başlık=Ali Veli | metin=Gelen sesli arama | uzun= | alt="
        assertTrue(CallPrivacy.maskLine(call).contains("başlık=A. V. | metin=Gelen sesli arama"))
        val other = "[BİLDİRİM com.google.android.apps.maps] başlık=Navigasyon başlatılıyor | metin=Kadıköy | uzun= | alt="
        assertEquals(other, CallPrivacy.maskLine(other))
    }

    @Test fun supervisorSatirlariMaskeli() {
        val lines = listOf("[20:31:00.777] [BİLDİRİM com.samsung.android.incallui] başlık=Ali Veli | metin= | uzun= | alt=")
        assertFalse(Supervisor.jobLines(lines).joinToString().contains("Veli"))
    }

    // ------------------------------------------------------------ 2. görüşmede ekran görüntüsü
    @Test fun gorusmedeGoruntuAlinmaz() {
        assertNotNull(ShotPrivacy.block(CallSense.MODE_IN_CALL, emptyList(), false))
        assertNotNull(ShotPrivacy.block(CallSense.MODE_IN_COMMUNICATION, listOf(CallSense.USAGE_VOICE_COMMUNICATION), false))
        assertNotNull(ShotPrivacy.block(0, listOf(CallSense.USAGE_VOICE_COMMUNICATION), false))
        assertNotNull(ShotPrivacy.block(0, emptyList(), pipOrOtherWindow = true))
        assertNull(ShotPrivacy.block(0, listOf(1), false))
    }

    // ------------------------------------------------------------ 3. iş yokken rehber araması
    @Test fun isYokkenRehberAramasiCalar() {
        val now = 1_000_000L
        assertFalse(CallJob.active(false, false, false, 0L, now))
        assertFalse(CallJob.rejectContact(CallJob.active(false, false, false, 0L, now)))
        assertFalse(CallJob.rejectWhatsApp(false))
        // eski kabul basışı iş sayılmaz
        assertFalse(CallJob.active(false, false, false, now - CallJob.ACCEPT_GRACE_MS - 1, now))
    }

    @Test fun isVarkenEskisiGibiReddedilir() {
        val now = 1_000_000L
        assertTrue(CallJob.rejectContact(CallJob.active(true, false, false, 0L, now)))
        assertTrue(CallJob.active(false, true, false, 0L, now))
        assertTrue(CallJob.active(false, false, true, 0L, now))
        assertTrue(CallJob.active(false, false, false, now - 5_000, now))
        assertTrue(CallJob.rejectWhatsApp(true))
    }

    @Test fun bilinmeyenKuraliAyni() {
        assertFalse(CallGuard.letUnknownRing(onPickup = false, lastRejectedAt = null, now = 0L))
    }

    // ------------------------------------------------------------ 4. geç görülen mesaj
    @Test fun mesajBildirimiTanınır() {
        assertTrue(MsgNotif.isMessage("Mesajın Var", "Geldim"))
        assertFalse(MsgNotif.isMessage("Yolculuk Talebi", "Yeni mesaj"))
        assertFalse(MsgNotif.isMessage("Martı", "Uygulamayı açık tutmalısın!"))
    }

    @Test fun ikiYoldanGelenAyniBildirimBirKez() {
        val d = MsgNotif.Dedupe()
        assertTrue(d.first("Mesajın Var", "Geldim", 0L))
        assertFalse(d.first("Mesajın Var", "Geldim", 2_000L))
        assertTrue(d.first("Mesajın Var", "Kapıdayım", 2_500L))   // güncelleme: yeni metin
        assertTrue(d.first("Mesajın Var", "Geldim", MsgNotif.DEDUPE_MS + 1_000L))
    }

    @Test fun uyariTetikliOkumadaOnDakikaOkunur() {
        val now = 10_000_000L
        val minute = 20 * 60 + 1
        val s = ChatGuard.State()
        val w = ChatGuard.announceWindow(hintAt = now - 1_000, now = now, pickup = true)
        assertEquals(ChatGuard.HINT_ANNOUNCE_MAX_MIN, w)
        assertEquals(ChatGuard.Kind.ANNOUNCE, ChatGuard.judge(Chat.Msg("Neredesin", "19:54"), s, now, minute, false, 0L, now - 1_000, w))
        // cevap kuralı aynı: 3+ dk'lık mesaj kendiliğinden cevaplanmaz
        assertEquals(ChatGuard.Kind.ANNOUNCE, ChatGuard.judge(Chat.Msg("Neredesin", "19:58"), s, now, minute, false, 0L, now - 1_000, w))
        assertEquals(ChatGuard.Kind.STALE, ChatGuard.judge(Chat.Msg("Eski", "19:45"), s, now, minute, false, 0L, now - 1_000, w))
    }

    @Test fun uyariYoksaYaDaPickupDegilsePencereAyni() {
        val now = 10_000_000L
        assertEquals(ChatGuard.ANNOUNCE_MAX_MIN, ChatGuard.announceWindow(0L, now, true))
        assertEquals(ChatGuard.ANNOUNCE_MAX_MIN, ChatGuard.announceWindow(now - 1_000, now, false))
        assertEquals(ChatGuard.ANNOUNCE_MAX_MIN, ChatGuard.announceWindow(now - ChatGuard.HINT_READ_MS - 1, now, true))
        val s = ChatGuard.State()
        assertEquals(ChatGuard.Kind.STALE, ChatGuard.judge(Chat.Msg("Neredesin", "19:54"), s, now, 20 * 60 + 1, false, 0L))
    }

    // ------------------------------------------------------------ 5. Haritalar ana ekranda kaldı
    @Test fun haritalarAnaEkrandaKalincaBirKezYenidenBasilir() {
        // 18.12 kaydı: bekleme 12 sn → [RouteTiming.REPRESS_AFTER_MS]
        assertTrue(RouteRetry.repress(true, MapsScreen.Kind.OTHER, RouteRetry.AFTER_MS, false, false))
        assertFalse(RouteRetry.repress(true, MapsScreen.Kind.OTHER, RouteRetry.AFTER_MS - 1, false, false))
        assertFalse(RouteRetry.repress(true, MapsScreen.Kind.OTHER, 20_000, false, alreadyRetried = true))
        assertFalse(RouteRetry.repress(true, MapsScreen.Kind.OTHER, 20_000, navNotifAfterPress = true, alreadyRetried = false))
        assertFalse(RouteRetry.repress(true, MapsScreen.Kind.PREVIEW, 20_000, false, false))
        assertFalse(RouteRetry.repress(true, MapsScreen.Kind.NAV, 20_000, false, false))
        assertFalse(RouteRetry.repress(true, MapsScreen.Kind.SEARCHING, 20_000, false, false))
        assertFalse(RouteRetry.repress(false, MapsScreen.Kind.OTHER, 20_000, false, false))
    }

    @Test fun erkenTutmayanAdimRetryFromIleYenidenDenenir() {
        val q = ArrayList<() -> Unit>()
        var now = 0L
        val log = ArrayList<String>()
        val r = FlowRunner({ _, f -> q += f }, { now }, { log += it })
        r.unblock = { _, s, _ -> s.retryFrom != null }
        var presses = 0
        var early = false
        val steps = listOf(
            Step("Panel"),
            Step("Bas", act = { presses++ }),
            Step("Bekle", ready = { presses >= 2 }, readyMs = 45_000, retryFrom = "Panel",
                failEarly = { if (!early && now >= 12_000) { early = true; true } else false }),
        )
        var ok: Boolean? = null
        r.onEnd = { _, o, _ -> ok = o }
        r.start(Flow("rota", 1, steps))
        var guard = 0
        while (q.isNotEmpty() && guard++ < 500) { now += 400; q.removeAt(0)() }
        assertEquals(2, presses)
        assertEquals(true, ok)
        assertTrue(now < 20_000)
        assertTrue(log.any { it.contains("erken") })
    }

    // ------------------------------------------------------------ inceleme düzeltmeleri
    @Test fun takiliIletisimModuGoruntuyuEngellemez() {
        // Android Auto / sesli asistan: iletişim modu, görüşme sesi yok
        assertNull(ShotPrivacy.block(CallSense.MODE_IN_COMMUNICATION, emptyList(), false))
        assertNull(ShotPrivacy.block(CallSense.MODE_IN_COMMUNICATION, listOf(1, 12), false))
        assertNotNull(ShotPrivacy.block(CallSense.MODE_RINGTONE, emptyList(), false))
    }

    @Test fun haritalarPipEngelDegil() {
        val marti = "com.marti"; val maps = "com.google.android.apps.maps"; val own = "com.hakan.tagasistan"
        assertFalse(ShotPrivacy.blockingWindow(true, maps, marti, maps, own))
        assertFalse(ShotPrivacy.blockingWindow(true, own, marti, maps, own))
        assertTrue(ShotPrivacy.blockingWindow(true, "com.whatsapp", marti, maps, own))
        assertTrue(ShotPrivacy.blockingWindow(true, null, marti, maps, own))      // okunamayan PiP: engel
        assertTrue(ShotPrivacy.blockingWindow(false, "com.whatsapp", marti, maps, own))
        assertFalse(ShotPrivacy.blockingWindow(false, marti, marti, maps, own))
        assertFalse(ShotPrivacy.blockingWindow(false, maps, marti, maps, own))
        assertFalse(ShotPrivacy.blockingWindow(false, null, marti, maps, own))
    }

    @Test fun aramaEkraniSatiriMaskelenir() {
        val l = "[EKRAN com.google.android.dialer] Veli Can | Gelen arama | Cevapla | Reddet"
        val r = CallPrivacy.maskLine(l)
        assertEquals("[EKRAN com.google.android.dialer] V. C. | Gelen arama | Cevapla | Reddet", r)
        assertEquals(r, CallPrivacy.maskLine(r))
        assertFalse(Recorder.remaskLine("[20:31:00.777] $l").contains("Veli"))
        val marti = "[EKRAN com.marti] Yolcu Ali | Adresteyim"
        assertEquals(marti, CallPrivacy.maskLine(marti))
    }

    @Test fun aramaAgacDokumuMaskelenir() {
        val d = "# com.samsung.android.incallui · arama · Wed\n  TextView id=x:id/name text=\"Veli Can\" [0,0,1,1]\n" +
            "  Button desc=\"Gelen arama\" [0,0,1,1]\n"
        val r = Recorder.mask(d)
        assertFalse(r.contains("Veli"))
        assertTrue(r.contains("text=\"V. C.\"") && r.contains("desc=\"Gelen arama\"") && r.contains("id=x:id/name"))
        val m = "# com.marti · marti · Wed\n  TextView text=\"Veli Can\" [0,0,1,1]\n"
        assertEquals(m, CallPrivacy.maskTree(m))
    }

    @Test fun sessizYenidenYayinYeniMesajDegil() {
        val g = MsgNotif.ListenerGate()
        assertTrue(g.fresh("k1", "Mesajın Var", "Neredesiniz?", 100L, false))
        // otomatik gruplama / erteleme dönüşü: aynı zaman, aynı metin
        assertFalse(g.fresh("k1", "Mesajın Var", "Neredesiniz?", 100L, false))
        // sessiz güncelleme (yalnız bir kez uyar), aynı metin
        assertFalse(g.fresh("k1", "Mesajın Var", "Neredesiniz?", 200L, true))
        // aynı bildirimde yeni metin: yeni mesaj
        assertTrue(g.fresh("k1", "Mesajın Var", "Geldim", 300L, true))
        // aynı metin yeniden ve uyarılı (yeni zaman): yeni mesaj
        assertTrue(g.fresh("k1", "Mesajın Var", "Geldim", 400L, false))
        assertTrue(g.fresh("k2", "Mesajın Var", "Geldim", 400L, false))
    }
}
