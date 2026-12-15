package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 15.12 akşam kaydındaki akış hataları (20:10, 20:30, 21:13, 21:21, 21:26) ve 02:56 araç fotoğrafı olayı. */
class FlowFixTest {
    private fun screen(s: String) = s.split(" | ")

    // ------------------------------------------------------------------ 20:10: başlangıçta yolcu zaten yakın

    @Test fun nearAtStartByDistanceOrEta() {
        assertTrue(AutoCall.nearAtStart(0.3, 2, 350f))     // 20:10 kaydı: Haritalar 300 m
        assertTrue(AutoCall.nearAtStart(null, 1, 350f))    // süre ≤ 1 dk
        assertTrue(AutoCall.nearAtStart(0.35, null, 350f))
        assertFalse(AutoCall.nearAtStart(0.43, 3, 350f))
        assertFalse(AutoCall.nearAtStart(null, null, 350f))
        assertFalse(AutoCall.nearAtStart(0.0, null, 350f)) // okunamamış (0) mesafe yakın sayılmaz
    }

    // ------------------------------------------------------------------ 21:13: "Arama sonlandırıldı"

    @Test fun callEndedScreen() {
        val ended = screen("00:48 | 0 dakika 48 saniye | Arama sonlandırıldı | *** *** ** 47 | Türkiye | Kişilere ekle, Düğme")
        assertTrue(MartiScreen.isCallEnded(ended))
        assertFalse(MartiScreen.isCallEnded(screen("00:12 | Hoparlör, Düğme | Sessiz, Düğme | Sonlandır")))
    }

    // ------------------------------------------------------------------ 21:21 / 21:26: önü kapatan Martı pencereleri

    @Test fun blockers() {
        val reroute = screen("Yeniden Rota Al | Yolculuk rotasında değişiklik yapıldı. Tekrar navigasyon al! | Tamam")
        val prefs = screen("Yolculuk Tercihleri | Bu tercihlere uyum sağlamak, yolculuk deneyimini ve geri bildirimleri olumlu etkileyebilir. | Klima")
        assertTrue(MartiScreen.isKnownBlocker(reroute))
        assertTrue(MartiScreen.isKnownBlocker(prefs))
        assertFalse(MartiScreen.isUnknownBlocker(reroute))
        val sheet = screen("İptal Et | Güvenlik | TAG | Z. Ö.(4.9 ★) | ₺230 | Ödeme Yöntemi | Nakit | Yolculuk Tercihleri | 13 dk (4 km) uzaklıkta | Yol Tarifi | Adresteyim")
        assertFalse(MartiScreen.isUnknownBlocker(sheet))
        val odd = screen("Yeni kampanya! | Hemen katıl | Kapat")
        assertTrue(MartiScreen.isUnknownBlocker(odd))
        assertFalse(MartiScreen.isUnknownBlocker(emptyList()))
    }

    @Test fun flowRetriesOnceAfterUnblock() {
        val q = ArrayList<() -> Unit>()
        var now = 0L
        val log = ArrayList<String>()
        val r = FlowRunner({ _, f -> q += f }, { now }, { log += it })
        var presses = 0
        var blocked = true
        var asked = 0
        r.unblock = { _, _, _ -> asked++; blocked = false; true }
        val steps = listOf(
            Step("Panel", act = { }),
            Step("Bas", act = { presses++ }, done = { !blocked }, doneMs = 1000, tries = 1, retryFrom = "Panel"),
        )
        var ok: Boolean? = null
        r.onEnd = { _, o, _ -> ok = o }
        r.start(Flow("deneme", 1, steps))
        var guard = 0
        while (q.isNotEmpty() && guard++ < 500) { now += 400; q.removeAt(0)() }
        assertEquals(1, asked)
        assertEquals(2, presses)
        assertEquals(true, ok)
        assertTrue(log.any { it.contains("Adım yeniden deneniyor") && it.contains("'Panel' adımından") })
    }

    @Test fun flowAsksUnblockOnlyOncePerStep() {
        val q = ArrayList<() -> Unit>()
        var now = 0L
        val r = FlowRunner({ _, f -> q += f }, { now }, { })
        var asked = 0
        r.unblock = { _, _, _ -> asked++; true }
        var ok: Boolean? = null
        r.onEnd = { _, o, _ -> ok = o }
        r.start(Flow("deneme", 1, listOf(Step("Hiç olmaz", done = { false }, doneMs = 500, tries = 1))))
        var guard = 0
        while (q.isNotEmpty() && guard++ < 500) { now += 400; q.removeAt(0)() }
        assertEquals(1, asked)
        assertEquals(false, ok)
    }

    // ------------------------------------------------------------------ 20:30: selfie ikinci kez

    @Test fun selfieAwaitingConfirmIsNotACameraRequest() {
        val confirm = screen("Selfie çek | Kendin olduğunu doğrula. | Bunlara dikkat et: | Kask ve gözlüğünü çıkar. | Yolculuğa Hazırım | opaklık katmanı")
        val shoot = screen("Selfie çek | Kendin olduğunu doğrula. | Bunlara dikkat et: | Fotoğraf Çek | opaklık katmanı")
        assertTrue(MartiScreen.isSelfieAwaitingConfirm(confirm))
        assertFalse(MartiScreen.isSelfieAwaitingConfirm(shoot))
        assertTrue(MartiScreen.isSelfieIntroShoot(shoot))
    }

    @Test fun cameraButtonLabels() {
        assertTrue(MartiScreen.isCameraButtonLabel("Fotoğraf Çek"))
        assertTrue(MartiScreen.isCameraButtonLabel("Kamerayı aç"))
        assertTrue(MartiScreen.isCameraButtonLabel(" Selfie çek "))
        assertFalse(MartiScreen.isCameraButtonLabel("Selfie doğrulaması gerekli 📸"))
        assertFalse(MartiScreen.isCameraButtonLabel("Çektiğin selfie geçersiz! Fotoğrafta yüzünün açıkça göründüğünden emin ol."))
        assertTrue(MartiScreen.isCameraButtonId("com.martitech.driverapp:id/btn_take_photo"))
        assertFalse(MartiScreen.isCameraButtonId("com.martitech.driverapp:id/title"))
    }

    // ------------------------------------------------------------------ 02:56: araç fotoğrafı yerine selfie gitti

    @Test fun carPhotoNeverAutoSent() {
        assertEquals(PhotoCheck.Verdict.WRONG, PhotoCheck.verdict(car = true, faces = 1))
        assertEquals(PhotoCheck.Verdict.ASK_DRIVER, PhotoCheck.verdict(car = true, faces = 0))
        assertEquals(PhotoCheck.Verdict.ASK_DRIVER, PhotoCheck.verdict(car = true, faces = null))
    }

    @Test fun selfieAutoSentOnlyWithFace() {
        assertEquals(PhotoCheck.Verdict.SEND, PhotoCheck.verdict(car = false, faces = 1))
        assertEquals(PhotoCheck.Verdict.ASK_DRIVER, PhotoCheck.verdict(car = false, faces = 0))
        assertEquals(PhotoCheck.Verdict.ASK_DRIVER, PhotoCheck.verdict(car = false, faces = null))
    }

    @Test fun detectorSizeIsEven() {
        assertEquals(480 to 640, PhotoCheck.detectorSize(1080, 1440))
        val (w, _) = PhotoCheck.detectorSize(301, 200)
        assertEquals(0, w % 2)
        assertEquals(0 to 0, PhotoCheck.detectorSize(0, 10))
        assertEquals(2, PhotoCheck.countFaces(listOf(0.5f, 0.31f, 0.1f)))
    }

    @Test fun martiPhotoWarnings() {
        val w = screen("Araçlarım menüsünden doğru aracı seçtiğinden ve plakanın göründüğünden emin ol! | 1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE! | Google Haritası")
        assertNotNull(MartiScreen.photoWarning(w))
        assertTrue(MartiScreen.photoWarning(w)!!.startsWith("Araçlarım"))
        assertNotNull(MartiScreen.photoWarning(screen("Çektiğin selfie geçersiz! Fotoğrafta yüzünün açıkça göründüğünden emin ol. | Meşgul | Müsait")))
        assertNull(MartiScreen.photoWarning(screen("Aracının Fotoğrafını Çek | Plaka net ve okunur olsun | Fotoğraf Çek")))
    }

    @Test fun cameraFacingAndSwitch() {
        assertEquals(true, MartiScreen.cameraFacing(listOf("Flaş", "Arka kameraya geç")))
        assertEquals(false, MartiScreen.cameraFacing(listOf("Flaş", "Ön kameraya geç")))
        assertNull(MartiScreen.cameraFacing(listOf("Flaş", "Fotoğraf çek")))
        assertTrue(MartiScreen.isCameraSwitch("Ön kameraya geç", null, wantFront = true))
        assertFalse(MartiScreen.isCameraSwitch("Arka kameraya geç", null, wantFront = true))
        assertTrue(MartiScreen.isCameraSwitch("Switch camera", null, wantFront = true))
        assertTrue(MartiScreen.isCameraSwitch("", "com.sec.android.app.camera:id/switch_camera_button", wantFront = false))
        assertFalse(MartiScreen.isCameraSwitch("Flaş", "com.sec.android.app.camera:id/flash", wantFront = true))
    }
}
