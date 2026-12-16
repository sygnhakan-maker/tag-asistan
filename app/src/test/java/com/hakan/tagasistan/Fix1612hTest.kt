package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16.12 akşam kayıtları (20:58 ve 21:02, v0.9.48): selfie ekranının görüntüsü, temizlikte Martı durumu, perde durum
 * akışının doğrulanması, Haritalar bildiriminde konum, temizliğin küçük yanlış uyarıları.
 */
class Fix1612hTest {

    // ------------------------------------------------------------ 1. selfie ekranında görüntü yok
    @Test fun selfieEkranindaGoruntuAlinmaz() {
        // 20:58:55: yalnız "Kullan" yazan kırpma ekranı fotoğraf onayıdır
        assertTrue(MartiScreen.isPhotoConfirm(listOf("Kullan")))
        assertNotNull(SelfieShot.block(photoScreen = true, cameraPkg = false, marti = true, photoAt = 0L, now = 1_000L))
        assertNotNull(SelfieShot.block(photoScreen = false, cameraPkg = true, marti = false, photoAt = 0L, now = 1_000L))
    }

    @Test fun selfiedenSonra90snMartiGoruntusuYok() {
        val asked = 100_000L
        // 20:58:44 selfie istendi → 20:58:55 (11 sn sonra) Martı ekranı: alınmaz
        assertNotNull(SelfieShot.block(false, false, marti = true, photoAt = asked, now = asked + 11_000))
        assertNotNull(SelfieShot.block(false, false, marti = true, photoAt = asked, now = asked + SelfieShot.WINDOW_MS - 1))
        assertNull(SelfieShot.block(false, false, marti = true, photoAt = asked, now = asked + SelfieShot.WINDOW_MS))
        // Haritalar görüntüsü süreden etkilenmez; hiç selfie istenmediyse Martı görüntüsü alınır
        assertNull(SelfieShot.block(false, false, marti = false, photoAt = asked, now = asked + 1_000))
        assertNull(SelfieShot.block(false, false, marti = true, photoAt = 0L, now = asked))
    }

    @Test fun kameraPaketi() {
        assertTrue(SelfieShot.isCameraPackage("com.sec.android.app.camera"))
        assertTrue(SelfieShot.isCameraPackage("com.google.android.GoogleCamera"))
        assertFalse(SelfieShot.isCameraPackage(MARTI_DEFAULT_PACKAGE))
        assertFalse(SelfieShot.isCameraPackage(null))
    }

    // ------------------------------------------------------------ 3. perde durum akışı ekrandan doğrulanır
    private val musaitHome = listOf("Meşgul", "Müsait", "TAG\nYolcu aranıyor\nNereye?")
    private val mesgulHome = listOf("Meşgul", "Müsait", "TAG")
    private val selfie = listOf("Selfie çek", "Kendin olduğunu doğrula.", "Fotoğraf Çek")

    private fun feed(w: StatusConfirm.Watch, t: List<String>, photo: Boolean = false) =
        w.feed(MartiScreen.statusOf(t), MartiScreen.isSearching(t), photo)

    @Test fun musaitSelfieCikincaMusaitsinDenmez() {
        // 20:58:43: Müsait'e basıldı, ekran tek yazı, sonra selfie
        val w = StatusConfirm.Watch(true)
        assertFalse(feed(w, listOf("1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!")))
        assertTrue(feed(w, selfie, photo = true))
        val o = StatusConfirm.outcome(w)
        assertNull(o.speech)
        assertTrue(o.available != true)
        assertTrue(o.line.contains("doğrulanamadı") && o.line.contains("selfie"))
    }

    @Test fun musaitEkrandaGorulunceDogrulanir() {
        val w = StatusConfirm.Watch(true)
        assertFalse(feed(w, mesgulHome))   // basış öncesi ekran
        assertTrue(feed(w, musaitHome))
        val o = StatusConfirm.outcome(w)
        assertEquals(true, o.available)
        assertEquals("Müsaitsin.", o.speech)
        assertTrue(o.line.startsWith("Durum: Müsait"))
    }

    @Test fun mesgulYalnizEkrandaMesgulGorulunce() {
        val w = StatusConfirm.Watch(false)
        assertFalse(feed(w, musaitHome))
        assertTrue(feed(w, mesgulHome))
        val o = StatusConfirm.outcome(w)
        assertEquals(false, o.available)
        assertEquals("Meşgule geçildi.", o.speech)
        assertTrue(o.line.startsWith("Durum: Meşgul"))
    }

    @Test fun dogrulanamazsaYanlisIlanEdilmez() {
        // 21:02:05: Meşgul'e basıldı, ekran okunamadı → durum yazılmaz (null), "doğrulanamadı" denir
        val w = StatusConfirm.Watch(false)
        assertFalse(feed(w, listOf("1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!")))
        val o = StatusConfirm.outcome(w)
        assertNull(o.available)
        assertEquals("Durum doğrulanamadı.", o.speech)
        // Ekranda hâlâ Müsait görünüyorsa durum Müsait yazılır (Meşgul ilan edilmez)
        val m = StatusConfirm.Watch(false)
        feed(m, musaitHome)
        val o2 = StatusConfirm.outcome(m)
        assertEquals(true, o2.available)
        assertTrue(o2.line.contains("doğrulanamadı") && o2.line.contains("Müsait görünüyor"))
    }

    // ------------------------------------------------------------ 2. temizlikte Meşgul adımı hep çalışır
    @Test fun temizlikteMesgulAdimiHepCalisir() {
        for (av in listOf(true, false, null)) {
            val p = CleanPlan.plan(Tracker.Phase.NONE, av, pendingAccept = false, offerVisible = false, inCall = false,
                mapsNavRecent = false, carConnected = true, hasNotifAccess = true)
            assertTrue(CleanPlan.Step.SET_BUSY in p.steps)
            assertTrue(p.steps.indexOf(CleanPlan.Step.SET_BUSY) < p.steps.indexOf(CleanPlan.Step.FORCE_STOP))
        }
        // Martı yalnız Meşgul ekranda doğrulandıysa durur
        assertTrue(ForceStop.select(MARTI_DEFAULT_PACKAGE, martiBusy = false, carConnected = true, stillIdle = true).first.isEmpty())
        assertEquals(listOf(MARTI_DEFAULT_PACKAGE),
            ForceStop.select(MARTI_DEFAULT_PACKAGE, martiBusy = true, carConnected = true, stillIdle = true).first.map { it.first })
    }

    // ------------------------------------------------------------ 4. Haritalar bildiriminde konum yok
    @Test fun haritalarBildirimiCaddeAdiYazmaz() {
        val l = MapsNotifLog.line("Örnek Cd.")
        assertEquals("navigasyon bildirimi", l)
        assertFalse(l.contains("Cd"))
        assertEquals("navigasyon bildirimi (başlatılıyor)", MapsNotifLog.line("Navigasyon başlatılıyor…"))
        assertEquals("navigasyon bildirimi (devam ettir)", MapsNotifLog.line("Navigasyonu devam ettir"))
    }

    // ------------------------------------------------------------ 5. temizlik küçükleri
    @Test fun panelDugmesiPasifseYenidenOkunur() {
        assertEquals(ShadeVerify.Next.CLEAN, ShadeVerify.decide(found = false, live = false, rechecked = false, presses = 1))
        assertEquals(ShadeVerify.Next.RECHECK, ShadeVerify.decide(found = true, live = false, rechecked = false, presses = 1))
        assertEquals(ShadeVerify.Next.CLEAN, ShadeVerify.decide(found = true, live = false, rechecked = true, presses = 1))
        assertEquals(ShadeVerify.Next.PRESS_AGAIN, ShadeVerify.decide(found = true, live = true, rechecked = false, presses = 1))
        assertEquals(ShadeVerify.Next.LEFT, ShadeVerify.decide(found = true, live = true, rechecked = true, presses = 2))
        assertEquals(600L, ShadeVerify.RECHECK_MS)
    }

    @Test fun ekranOturmaSiniri900() {
        assertEquals(900L, Settle.MAX_MS)
        val s = Settle(0)
        assertFalse(s.feed("a", 650))
        assertTrue(s.feed("b", 900))
    }

    @Test fun durmayaZorlaBosSatir() {
        assertEquals("Durmaya zorla bitti: hedef yok (hepsi atlandı)", ForceStopLog.done(emptyList()))
        assertEquals("Durmaya zorla bitti: Martı durduruldu", ForceStopLog.done(listOf("Martı durduruldu")))
    }

    @Test fun sonUygulamalarYeniDogrulandiysaAtlanir() {
        assertTrue(FinalRecents.skip(10_000, 11_200))
        assertTrue(FinalRecents.skip(10_000, 13_000))
        assertFalse(FinalRecents.skip(10_000, 13_001))
        assertFalse(FinalRecents.skip(0L, 1_000))
    }

    // ------------------------------------------------------------ inceleme: teklif görüntüsü selfie penceresine takılmaz
    @Test fun selfiedenSonrakiTeklifGoruntusuAlinir() {
        val asked = 100_000L
        assertNull(SelfieShot.block(false, false, marti = true, photoAt = asked, now = asked + 40_000, offer = true))
        // fotoğraf ekranı / kamera teklif sayılsa da engellenir
        assertNotNull(SelfieShot.block(true, false, marti = true, photoAt = asked, now = asked + 40_000, offer = true))
        assertNotNull(SelfieShot.block(false, true, marti = false, photoAt = asked, now = asked + 40_000, offer = true))
        // teklif dışı Martı ekranı pencerede engellenmeye devam eder
        assertNotNull(SelfieShot.block(false, false, marti = true, photoAt = asked, now = asked + 40_000, offer = false))
    }

    // ------------------------------------------------------------ inceleme: temizlikte Meşgul adımı Martı'yı soğuk açmaz
    @Test fun mesgulAdimiBaslangici() {
        val now = 50 * 60_000L
        // Martı önde: her durumda ekrandan okunur
        for (av in listOf(true, false, null)) assertEquals(CleanBusy.Start.READ, CleanBusy.start(true, av, 0L, now))
        // Müsait: Martı öne alınır (Meşgul yapılmalı)
        assertEquals(CleanBusy.Start.BRING, CleanBusy.start(false, true, 0L, now))
        // Zaten Meşgul (selfie bildirimi vb.): açılmaz, Meşgul sayılır
        assertEquals(CleanBusy.Start.SKIP_BUSY, CleanBusy.start(false, false, 0L, now))
        // Bilinmiyor + servis yeni başladı / Martı uzun süredir görülmedi: açılmaz
        assertEquals(CleanBusy.Start.SKIP_CLOSED, CleanBusy.start(false, null, 0L, now))
        assertEquals(CleanBusy.Start.SKIP_CLOSED, CleanBusy.start(false, null, now - CleanBusy.SEEN_MS - 1, now))
        // Bilinmiyor ama yakın zamanda görüldü (arkada çalışıyor): öne alınır
        assertEquals(CleanBusy.Start.BRING, CleanBusy.start(false, null, now - 60_000, now))
    }
}
