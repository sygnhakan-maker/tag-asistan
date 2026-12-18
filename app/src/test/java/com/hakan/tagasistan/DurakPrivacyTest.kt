package com.hakan.tagasistan

import org.robolectric.RuntimeEnvironment
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * v0.9.87 durak modu: kâtibin / yolcunun mesaj metni gizli modda sesin kayıt satırına ve araç kartının kayıt satırına
 * yazılmaz (kayıt yüklenir). Metinler uydurmadır.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DurakPrivacyTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()

    private fun logText(): String {
        val f = File(Recorder.dir(ctx), "olaylar.txt")
        // Recorder arka planda yazar
        repeat(50) { if (f.exists() && f.readText().isNotEmpty()) return f.readText(); Thread.sleep(20) }
        return if (f.exists()) f.readText() else ""
    }

    @Test fun discreetSpeechLogsOnlyPlaceholder() {
        Prefs(ctx).recorder = true
        val sp = Speaker(ctx, quiet = { true })
        sp.say("Kâtip: zeynep hanımı bekletme, papatya sokak önündeyim", logText = "Kâtip mesajı okundu (metin kayda yazılmaz)")
        Thread.sleep(200)
        val log = logText()
        assertTrue(log, log.contains("Kâtip mesajı okundu"))
        assertFalse(log, log.contains("zeynep", ignoreCase = true))
        assertFalse(log, log.contains("papatya", ignoreCase = true))
    }

    @Test fun carCardLogsOnlyPlaceholder() {
        Prefs(ctx).recorder = true
        CarNotify.post(ctx, CarNotify.ID_DURAK, "Durak işi: Zeynep Hanım Papatya Sok → Kadıköy · 700 TL",
            important = true, logText = "Durak işi · ₺700 (güzergâh kayda yazılmaz)")
        Thread.sleep(200)
        val log = logText()
        assertTrue(log, log.contains("güzergâh kayda yazılmaz"))
        assertFalse(log, log.contains("Papatya", ignoreCase = true))
    }
}
