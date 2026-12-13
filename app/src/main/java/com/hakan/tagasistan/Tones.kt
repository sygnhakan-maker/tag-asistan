package com.hakan.tagasistan

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper

/**
 * Gizli mod sesleri: asistan konuşmak yerine telefonun sıradan bildirim sesini çalar.
 * Araçtaki yolcu "312 lira, kârlı iş" gibi bir şey duymaz; sadece bir bildirim geldi sanır.
 * Uyarılar (bir şey olmadı, sen bak) aynı sesi iki kez çalar.
 *
 * Ses navigasyon sesi olarak çalınır: Android Auto'da araç hoparlöründen gelir, müziği kısa süre kısar.
 */
object Tones {
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Konuşma metninden uyarı mı anlaşılır (asistan bir şeyi yapamadı, sürücü bakmalı). */
    fun isWarning(text: String): Boolean {
        val t = text.lowercase(java.util.Locale("tr", "TR"))
        return WARN.any { t.contains(it) }
    }
    private val WARN = listOf(
        "bulamadım", "basamadım", "açamadım", "yazamadım", "gönderemedim", "alamadım", "okuyamadım",
        "açılmadı", "başlamadı", "göstermedi", "edilmedi", "girilmemiş", "ulaşılamadı", "dikkat",
        "kontrol et", "kendin", "düştü", "iptal oldu", "kilidini aç",
    )

    /** [count] kez bildirim sesi çalar; bitince [onDone]. */
    fun play(ctx: Context, count: Int = 1, onDone: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs).setOnAudioFocusChangeListener { }.build()
        try { am.requestAudioFocus(focus) } catch (_: Exception) {}
        var left = count
        lateinit var next: () -> Unit
        val finish = {
            main.postDelayed({ try { am.abandonAudioFocusRequest(focus) } catch (_: Exception) {} }, 200)
            onDone?.let { main.post(it) }
            Unit
        }
        next = {
            left--
            playOnce(app) { if (left > 0) main.postDelayed({ next() }, 250) else finish() }
        }
        next()
    }

    private fun playOnce(ctx: Context, done: () -> Unit) {
        try {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val mp = MediaPlayer()
            mp.setAudioAttributes(attrs)
            mp.setDataSource(ctx, uri)
            var called = false
            val end = { if (!called) { called = true; done() } }
            mp.setOnCompletionListener { it.release(); end() }
            mp.setOnErrorListener { p, _, _ -> p.release(); end(); true }
            mp.prepare()
            mp.start()
            // Uzun bildirim sesleri 2,5 sn'de kesilir
            main.postDelayed({ try { if (mp.isPlaying) { mp.stop(); mp.release() } } catch (_: Exception) {}; end() }, 2500)
        } catch (e: Exception) {
            Recorder.log(ctx, "SES", "Bildirim sesi çalınamadı: ${e.message}")
            done()
        }
    }
}
