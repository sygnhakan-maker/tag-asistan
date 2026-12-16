package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16.12 12:20 kaydı (v0.9.44): kamera fotoğrafsız kapandı, akış Martı ana ekranını başarı sayıp "Selfie tamam.
 * Müsaitsin." dedi, Müsait'e bastı; Martı selfie'yi üç kez açtı.
 */
class SelfieGuardTest {

    private val now = 1_000_000_000L

    // Kayıttaki ekranlar
    private val home = listOf("1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!", "Google Haritası", "Gümüş", "Ödüller",
        "Davet Et", "Meşgul", "Müsait", "TAG")
    private val homeSearching = home + "Yolcu aranıyor"
    private val intro = listOf("Selfie çek", "Kendin olduğunu doğrula.", "Bunlara dikkat et:", "Kask ve gözlüğünü çıkar.",
        "Fotoğraf Çek", "opaklık katmanı")
    private val awaitingReady = listOf("Selfie çek", "Kendin olduğunu doğrula.", "Yolculuğa Hazırım", "opaklık katmanı")
    private val crop = listOf("Kullan")
    private val camera = listOf("Fotoğraf çek", "Ön kameraya geç", "Fotoğrafları ve videoları görüntüle")
    private val carIntro = listOf("Aracının fotoğrafını çek", "Fotoğraf Çek")

    // ------------------------------------------------------------ 1. kanıt bayrağı
    @Test fun kanitEkranlari() {
        assertTrue(SelfieProof.isEvidence(crop))
        assertTrue(SelfieProof.isEvidence(awaitingReady))
        assertFalse(SelfieProof.isEvidence(home))
        assertFalse(SelfieProof.isEvidence(intro))
        assertFalse(SelfieProof.isEvidence(camera))
    }

    @Test fun fotografsizAnaEkranBasariSayilmaz() {
        // 12:20:58: kamera kapandı, ana ekran geldi; eskiden "Kullan" / "Fotoğraf kontrolü" / "Müsait" geçiyordu
        assertFalse(SelfieProof.advanced(home, photoTaken = false))
        assertTrue(SelfieProof.advanced(home, photoTaken = true))
        assertFalse(SelfieProof.advanced(carIntro, photoTaken = false))
        assertTrue(SelfieProof.advanced(carIntro, photoTaken = true))
        // Yolculuğa Hazırım ekranı kendisi kanıttır
        assertTrue(SelfieProof.advanced(awaitingReady, photoTaken = false))
        assertFalse(SelfieProof.advanced(intro, photoTaken = true))
    }

    @Test fun kameraFotografsizKapandi() {
        // 12:21:05: kamera yok, Martı'nın selfie ekranı önde, deklanşöre basılmadı
        assertTrue(SelfieProof.cameraLost(cameraUp = false, martiTop = true, photoTaken = false, martiTexts = intro))
        assertTrue(SelfieProof.cameraLost(false, true, false, home))
        // Kamera hâlâ açık ya da kamera önde (geçiş animasyonu): kapanma sayılmaz
        assertFalse(SelfieProof.cameraLost(true, false, false, intro))
        assertFalse(SelfieProof.cameraLost(false, false, false, intro))
        // Çekildi ya da Martı Kullan ekranını gösteriyor: kapanma değil
        assertFalse(SelfieProof.cameraLost(false, true, true, intro))
        assertFalse(SelfieProof.cameraLost(false, true, false, crop))
    }

    @Test fun kapanincaBirKezYenidenAcilir() {
        assertEquals(SelfieProof.Lost.REOPEN, SelfieProof.onLost(car = false, reopensUsed = 0, canShoot = true))
        assertEquals(SelfieProof.Lost.GIVE_UP, SelfieProof.onLost(car = false, reopensUsed = 1, canShoot = true))
        // Ana ekranda "Fotoğraf Çek" yok: Müsait'e basılmaz, bırakılır
        assertEquals(SelfieProof.Lost.GIVE_UP, SelfieProof.onLost(car = false, reopensUsed = 0, canShoot = false))
        assertEquals(SelfieProof.Lost.GIVE_UP, SelfieProof.onLost(car = true, reopensUsed = 0, canShoot = true))
    }

    @Test fun kapanmaKaydi() {
        assertEquals("Kamera fotoğrafsız kapandı (Çek, geçişten 1340 ms sonra, üstte com.martitech.driverapp)",
            SelfieProof.lostNote("Çek", 1340, "com.martitech.driverapp"))
        assertEquals("Kamera fotoğrafsız kapandı (Hazırlan, geçiş yok, üstte okunamadı)", SelfieProof.lostNote("Hazırlan", null, null))
    }

    @Test fun onKameraKameraYoksaGecmez() {
        // 12:21:05: yön "okunamadı" (null) iken kamera kapanmıştı, adım geçiyordu
        assertFalse(SelfieProof.facingDone(cameraUp = false, facing = null, wantFront = true))
        assertTrue(SelfieProof.facingDone(true, null, true))
        assertTrue(SelfieProof.facingDone(true, true, true))
        assertFalse(SelfieProof.facingDone(true, false, true))
        assertTrue(SelfieProof.facingDone(true, false, wantFront = false))
    }

    @Test fun basarisizSayimi() {
        assertTrue(SelfieProof.countsAsFail(car = false, photoSeen = false, why = "kamera fotoğrafsız kapandı (Çek)"))
        assertFalse(SelfieProof.countsAsFail(false, false, SelfieProof.WHY_DRIVER))
        assertFalse(SelfieProof.countsAsFail(false, photoSeen = true, why = "onay gelmedi"))
        assertFalse(SelfieProof.countsAsFail(car = true, photoSeen = false, why = "Kullan"))
    }

    // ------------------------------------------------------------ 2. kabul
    @Test fun selfiePenceresiGeriAcilirsaKabulEdilmedi() {
        assertTrue(SelfieAccept.rejected(intro))
        assertTrue(SelfieAccept.rejected(camera))
        assertFalse(SelfieAccept.rejected(home))
        assertFalse(SelfieAccept.rejected(homeSearching))
        // Ana ekrandaki "Selfie doğrulaması gerekli" bilgisi pencere sayılmaz
        assertFalse(SelfieAccept.rejected(home + "Selfie doğrulaması gerekli"))
    }

    @Test fun musaitYalnizEkrandanOkununca() {
        assertTrue(SelfieAccept.available(MartiScreen.statusOf(homeSearching)))
        assertFalse(SelfieAccept.available(MartiScreen.statusOf(home)))
        assertFalse(SelfieAccept.available(null))
        assertEquals("Selfie tamam. Müsaitsin.", SelfieAccept.speech(false, true))
        assertEquals("Selfie tamam.", SelfieAccept.speech(false, false))
        assertEquals("Araç fotoğrafı tamam.", SelfieAccept.speech(true, null))
    }

    // ------------------------------------------------------------ 3. döngü freni
    @Test fun onDakikadaIkiBasarisizlikFren() {
        var f = SelfieLoop.add(emptyList(), now)
        assertFalse(SelfieLoop.brake(f, now))
        f = SelfieLoop.add(f, now + 60_000)
        assertTrue(SelfieLoop.brake(f, now + 60_000))
    }

    @Test fun eskiBasarisizlikSayilmaz() {
        var f = SelfieLoop.add(emptyList(), now)
        val later = now + SelfieLoop.WINDOW_MS + 1
        f = SelfieLoop.add(f, later)
        assertEquals(1, f.size)
        assertFalse(SelfieLoop.brake(f, later))
    }

    // ------------------------------------------------------------ 4. perde
    @Test fun kameraUstundeTamPerdeYok() {
        assertTrue(SelfieCover.blocksFullCover(photoRunning = true, topIsCamera = true, selfieLayerOpen = false))
        assertFalse(SelfieCover.blocksFullCover(true, true, selfieLayerOpen = true))
        assertFalse(SelfieCover.blocksFullCover(photoRunning = false, topIsCamera = true, selfieLayerOpen = false))
        assertFalse(SelfieCover.blocksFullCover(true, topIsCamera = false, selfieLayerOpen = false))
        assertEquals("selfie katmanı", SelfieCover.kind(true))
        assertEquals("tam perde", SelfieCover.kind(false))
    }

    @Test fun geriAkisBoyunca() {
        assertFalse(SelfieCover.endPeek(peekForPhoto = true, photoRunning = true))
        assertTrue(SelfieCover.endPeek(peekForPhoto = true, photoRunning = false))
        assertFalse(SelfieCover.endPeek(peekForPhoto = false, photoRunning = false))
    }

    // ------------------------------------------------------------ 5. inceleme düzeltmeleri
    @Test fun akisBaslarkenKaldirmaBiter() {
        // Geri akıştan 0,2 sn önce basıldı: yeni akış başlarken kaldırma biter, selfie katmanı görünür
        assertTrue(SelfieCover.clearPeekOnStart(peekActive = true, reopen = false))
        // Aynı akışta kamera yeniden açılıyor: sürücünün akış içindeki kaldırması sürer
        assertFalse(SelfieCover.clearPeekOnStart(peekActive = true, reopen = true))
        assertFalse(SelfieCover.clearPeekOnStart(peekActive = false, reopen = false))
    }

    @Test fun frenOtuzDakikadaKalkar() {
        assertFalse(SelfieLoop.brakeExpired(0L, now))
        assertFalse(SelfieLoop.brakeExpired(now, now + SelfieLoop.BRAKE_MS - 1))
        assertTrue(SelfieLoop.brakeExpired(now, now + SelfieLoop.BRAKE_MS))
        assertTrue(SelfieLoop.BRAKE_MS > SelfieLoop.WINDOW_MS)
    }

    @Test fun akisSonrasiMusaitYoklamasi() {
        assertEquals(SelfieAccept.Verify.AVAILABLE, SelfieAccept.verify(false, homeSearching, 1))
        assertEquals(SelfieAccept.Verify.WAIT, SelfieAccept.verify(false, home, 1))
        assertEquals(SelfieAccept.Verify.UNREAD, SelfieAccept.verify(false, home, SelfieAccept.VERIFY_TRIES))
        assertEquals(SelfieAccept.Verify.REJECTED, SelfieAccept.verify(false, intro, 1))
        // Araç fotoğrafında selfie penceresi ret sayılmaz
        assertEquals(SelfieAccept.Verify.WAIT, SelfieAccept.verify(true, intro, 1))
        // Toplam yoklama süresi eski 8 sn'lik adımla aynı mertebede
        assertTrue(SelfieAccept.VERIFY_EVERY_MS * SelfieAccept.VERIFY_TRIES in 6_000L..10_000L)
    }
}
