package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kayıtları (v0.9.52 / v0.9.53): çevirici dokunuşunda rehber adı, vardiya dışında / uykuda alınan Martı
 * görüntüsü (görüntülü görüşme penceresi), yarım kalan selfie'den sonra sessiz kalan Meşgul. Örnek adlar uydurmadır.
 */
class Fix1712Test {

    // ------------------------------------------------------------ 1. DOKUNUŞ satırında rehber adı
    @Test fun ceviriciDokunusuMaskelenir() {
        val l = "[DOKUNUŞ com.samsung.android.dialer] text=Ayşe Yılmaz, *** *** ** 98 desc=null " +
            "id=com.samsung.android.dialer:id/container_contact_list_item_content"
        assertEquals("[DOKUNUŞ com.samsung.android.dialer] text=A. Y., *** *** ** 98 desc=null " +
            "id=com.samsung.android.dialer:id/container_contact_list_item_content", CallPrivacy.maskLine(l))
    }

    @Test fun dokunusDescMaskelenirTekrarDegismez() {
        val l = "[DOKUNUŞ com.google.android.dialer] text= desc=Veli Can ara id=null"
        val m = CallPrivacy.maskLine(l)
        assertEquals("[DOKUNUŞ com.google.android.dialer] text= desc=V. C. A. id=null", m)
        assertEquals(m, CallPrivacy.maskLine(m))
    }

    @Test fun martiDokunusuDokunulmaz() {
        val l = "[DOKUNUŞ com.marti.driver] text=Müsait desc=null id=null"
        assertEquals(l, CallPrivacy.maskLine(l))
    }

    @Test fun eskiDokunusSatiriGonderimdeMaskelenir() {
        val l = "[21:04:51.199] [DOKUNUŞ com.samsung.android.dialer] text=Ali Veli, 0532 111 22 98 desc=null id=x:id/y"
        val r = Recorder.remaskLine(l)
        assertTrue(r.startsWith("[21:04:51.199] [DOKUNUŞ com.samsung.android.dialer] text=A. V., "))
        assertFalse(r.contains("Ali") || r.contains("Veli") || r.contains("111"))
        assertTrue(r.endsWith("id=x:id/y"))
    }

    @Test fun samsungKisilerAramaPaketi() {
        assertTrue(CallPrivacy.isCallPackage("com.samsung.android.app.contacts"))
        assertFalse(CallPrivacy.isCallPackage("com.google.android.apps.maps"))
    }

    @Test fun isYokkenAramaDokunusuYazilmaz() {
        assertFalse(CallPrivacy.logTouch(callPkg = true, phaseActive = false, passengerCall = false))
        assertTrue(CallPrivacy.logTouch(callPkg = true, phaseActive = true, passengerCall = false))
        assertTrue(CallPrivacy.logTouch(callPkg = true, phaseActive = false, passengerCall = true))
        assertTrue(CallPrivacy.logTouch(callPkg = false, phaseActive = false, passengerCall = false))
    }

    // ------------------------------------------------------------ 2. vardiya dışında / uykuda görüntü
    @Test fun vardiyaDisindaUykudaGoruntuYok() {
        assertNotNull(ShotGate.offDuty(shiftRunning = false, sleeping = false, cleaning = false, phaseNone = true))
        assertNotNull(ShotGate.offDuty(shiftRunning = true, sleeping = true, cleaning = false, phaseNone = true))
        assertNotNull(ShotGate.offDuty(shiftRunning = true, sleeping = false, cleaning = true, phaseNone = true))
        assertNull(ShotGate.offDuty(shiftRunning = true, sleeping = false, cleaning = false, phaseNone = true))
        // iş sürüyorsa (vardiya kaydı kapansa da) eskisi gibi
        assertNull(ShotGate.offDuty(shiftRunning = false, sleeping = true, cleaning = false, phaseNone = false))
    }

    @Test fun ustteCizilenPencereEngel() {
        val marti = "com.marti"; val maps = "com.google.android.apps.maps"; val own = "com.hakan.tagasistan"
        // görüntülü görüşme penceresi TYPE_SYSTEM olarak görünür
        assertTrue(ShotGate.blocks(ShotGate.TYPE_SYSTEM, false, "com.whatsapp", marti, maps, own))
        assertTrue(ShotGate.blocks(ShotGate.TYPE_SYSTEM, true, null, marti, maps, own))
        assertTrue(ShotGate.blocks(ShotGate.TYPE_APPLICATION, false, "com.whatsapp", marti, maps, own))
        // sistem arayüzü, asistan, klavye, erişilebilirlik katmanı engel değil
        assertFalse(ShotGate.blocks(ShotGate.TYPE_SYSTEM, false, ShotGate.SYSTEM_UI, marti, maps, own))
        assertFalse(ShotGate.blocks(ShotGate.TYPE_SYSTEM, false, own, marti, maps, own))
        assertFalse(ShotGate.blocks(ShotGate.TYPE_INPUT_METHOD, false, "com.samsung.android.honeyboard", marti, maps, own))
        assertFalse(ShotGate.blocks(ShotGate.TYPE_ACCESSIBILITY_OVERLAY, false, "x", marti, maps, own))
        assertFalse(ShotGate.blocks(ShotGate.TYPE_APPLICATION, false, marti, marti, maps, own))
        assertFalse(ShotGate.blocks(ShotGate.TYPE_APPLICATION, true, maps, marti, maps, own))
    }

    @Test fun kameraKullanimdayken() {
        assertNotNull(ShotPrivacy.block(0, emptyList(), false, cameraInUse = true))
        assertNull(ShotPrivacy.block(0, emptyList(), false, cameraInUse = false))
    }

    // ------------------------------------------------------------ 3. yarım selfie
    private val t0 = 10_000_000L

    private fun ab(photoAt: Long = t0, home: Boolean = true, status: Boolean? = false, busy: Long = 0L,
                   shift: Boolean = true, sleeping: Boolean = false, cleaning: Boolean = false, none: Boolean = true,
                   now: Long = t0 + 2_500) =
        SelfieAbort.aborted(photoAt, home, status, busy, shift, sleeping, cleaning, none, now)

    @Test fun selfieKapanincaMesgulYarimSayilir() {
        assertTrue(ab())                                  // 00:33:54 selfie → 00:33:56 ana ekran Meşgul
        assertFalse(ab(status = true))                    // Müsait: selfie tamam
        assertFalse(ab(status = null))
        assertFalse(ab(home = false))
        assertFalse(ab(photoAt = 0L))                     // selfie istenmedi
        assertFalse(ab(now = t0 + SelfieAbort.WINDOW_MS + 1))
        assertFalse(ab(busy = t0 + 1_000))                // sürücü Meşgul'e kendi geçti
        assertFalse(ab(shift = false))
        assertFalse(ab(sleeping = true))
        assertFalse(ab(cleaning = true))
        assertFalse(ab(none = false))
    }

    @Test fun uyariSirasi() {
        val a = t0
        assertFalse(SelfieAbort.due(0L, 0, 0L, a + 60_000))
        assertFalse(SelfieAbort.due(a, 0, 0L, a + 1_000))                       // geçiş için bekle
        assertTrue(SelfieAbort.due(a, 0, 0L, a + SelfieAbort.CONFIRM_MS))
        val w1 = a + SelfieAbort.CONFIRM_MS
        assertFalse(SelfieAbort.due(a, 1, w1, w1 + 30_000))
        assertTrue(SelfieAbort.due(a, 1, w1, w1 + SelfieAbort.REPEAT_MS))
        assertFalse(SelfieAbort.due(a, SelfieAbort.MAX_WARNS, w1, w1 + 10 * SelfieAbort.REPEAT_MS))
        assertEquals(SelfieAbort.SPEECH, SelfieAbort.speech(0))
        assertEquals(SelfieAbort.REPEAT_SPEECH, SelfieAbort.speech(1))
    }

    // 17.12 inceleme kaydı: ilgisiz Meşgul durumları yarım selfie sayılmaz
    @Test fun selfiedenSonraSurucuMartidaMesguleBasti() {
        val left = SelfieAbort.leftAt(t0, 0L, home = true, now = t0 + 2_000)   // selfie kapandı, ana ekran
        assertEquals(t0 + 2_000, left)
        assertEquals(left, SelfieAbort.leftAt(t0, left, home = true, now = t0 + 9_000))   // ilk an kalır
        assertEquals(0L, SelfieAbort.leftAt(t0, 0L, home = false, now = t0 + 2_000))
        assertEquals(0L, SelfieAbort.leftAt(0L, 0L, home = true, now = t0 + 2_000))
        assertEquals(t0 + 70_000, SelfieAbort.leftAt(t0 + 60_000, left, home = true, now = t0 + 70_000))  // yeni istek
        // Selfie'yi kapatan dokunuş ana ekrandan önce: yine yarım sayılır
        assertTrue(SelfieAbort.aborted(t0, true, false, 0L, true, false, false, true, t0 + 2_500,
            martiTouchAt = t0 + 1_500, photoLeftAt = left))
        // Ana ekrandan sonra Martı'da Meşgul'e basıldı
        assertFalse(SelfieAbort.aborted(t0, true, false, 0L, true, false, false, true, t0 + 60_000,
            martiTouchAt = t0 + 58_000, photoLeftAt = left))
        // Dokunuş eski: yeniden yarım sayılabilir
        assertTrue(SelfieAbort.aborted(t0, true, false, 0L, true, false, false, true, t0 + 60_000,
            martiTouchAt = t0 + 58_000 - BusyWatch.TOUCH_MS - 3_000, photoLeftAt = left))
    }

    @Test fun cezaNotuVarkenYarimSelfieDenmez() {
        assertFalse(SelfieAbort.aborted(t0, true, false, 0L, true, false, false, true, t0 + 2_500, penaltyNote = true))
        assertFalse(SelfieAbort.driverTouchedAfter(t0, 0L, t0 + 1_000))
    }
}
