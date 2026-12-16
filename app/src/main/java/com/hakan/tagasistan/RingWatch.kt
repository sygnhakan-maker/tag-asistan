package com.hakan.tagasistan

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Martı sıradaki işi kabul edince teklif zilini susturmuyor (sürücü bildirdi, 13.12).
 * Zil başka uygulamanın sesi olduğu için doğrudan kapatılamaz; asistan şunu yapar:
 *
 *  1. Kabulden 3 sn sonra telefonda çalan sesleri kayda yazar (hangi türden çaldığı öğrenilsin).
 *  2. Zil, alarm ya da bildirim türünden bir ses hâlâ çalıyorsa o ses kanalını susturur;
 *     ses bitince (ya da en geç 10 dk sonra) kanalı eski haline getirir.
 *  3. Yalnız müzik türünden sesler varsa (zil müzik kanalından çalıyor olabilir) bir kez kısa
 *     ses odağı alır: kuralına uyan çalarlar durur, müzik 1-2 sn sonra kaldığı yerden sürer.
 *
 * Kendi seslerimiz (konuşma, gizli mod sesi) navigasyon türündendir; onlara dokunulmaz.
 */
object RingWatch {
    private val h = Handler(Looper.getMainLooper())
    private val muted = mutableSetOf<Int>()
    private var mutedAt = 0L
    private const val MAX_MUTE_MS = 10 * 60_000L
    /** v0.9.45: asistanın kendi ses düzeyi değişikliği (susturma / geri açma) anı; [RingSense] bunu sıçrama saymaz. */
    @Volatile var lastOwnChangeAt = 0L
        private set

    /** Asistanın başka bir yerden (ör. [Speaker] konuşurken medya sesini açıp geri alması) yaptığı ses değişikliğini işaretle. */
    fun markOwnChange() { lastOwnChangeAt = System.currentTimeMillis() }

    /** Ses türü → susturulacak kanal. Müzik/navigasyon burada yok: onlara dokunulmaz. */
    private fun streamFor(usage: Int): Int? = when (usage) {
        AudioAttributes.USAGE_NOTIFICATION_RINGTONE -> AudioManager.STREAM_RING
        AudioAttributes.USAGE_ALARM -> AudioManager.STREAM_ALARM
        AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_NOTIFICATION_EVENT -> AudioManager.STREAM_NOTIFICATION
        else -> null
    }

    private fun usageName(u: Int) = when (u) {
        AudioAttributes.USAGE_MEDIA -> "müzik/medya"
        AudioAttributes.USAGE_GAME -> "oyun"
        AudioAttributes.USAGE_NOTIFICATION_RINGTONE -> "zil"
        AudioAttributes.USAGE_ALARM -> "alarm"
        AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_NOTIFICATION_EVENT -> "bildirim"
        AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE -> "navigasyon"
        AudioAttributes.USAGE_VOICE_COMMUNICATION -> "görüşme"
        AudioAttributes.USAGE_ASSISTANCE_SONIFICATION -> "sistem"
        AudioAttributes.USAGE_UNKNOWN -> "bilinmeyen"
        else -> "tür $u"
    }

    private fun active(am: AudioManager): List<Int> =
        try { am.activePlaybackConfigurations.map { it.audioAttributes.usage } } catch (_: Exception) { emptyList() }

    fun afterQueuedAccept(ctx: Context) {
        val app = ctx.applicationContext
        h.postDelayed({ check(app, first = true) }, 3000)
    }

    private fun check(ctx: Context, first: Boolean) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val usages = active(am)
        Recorder.log(ctx, "ZIL", (if (first) "Sıradaki iş kabulünden 3 sn sonra" else "Odak denemesinden sonra") +
            " çalan sesler: " + (usages.map { usageName(it) }.ifEmpty { listOf("yok") }.joinToString(", ")))
        val streams = usages.mapNotNull { streamFor(it) }.toSet()
        if (streams.isNotEmpty()) { mute(ctx, am, streams); return }
        val media = usages.any { it == AudioAttributes.USAGE_MEDIA || it == AudioAttributes.USAGE_GAME || it == AudioAttributes.USAGE_UNKNOWN }
        if (first && media) focusPulse(ctx, am)
    }

    private fun mute(ctx: Context, am: AudioManager, streams: Set<Int>) {
        streams.filter { it !in muted }.forEach { st ->
            try {
                lastOwnChangeAt = System.currentTimeMillis()
                am.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, 0)
                muted += st
            } catch (e: Exception) {
                Recorder.log(ctx, "ZIL", "Kanal susturulamadı ($st): ${e.message}")
            }
        }
        if (muted.isEmpty()) return
        mutedAt = System.currentTimeMillis()
        Recorder.log(ctx, "ZIL", "Martı zili susturuldu; zil bitince ses geri açılacak")
        h.removeCallbacks(watch)
        watchCtx = ctx
        h.postDelayed(watch, 1500)
    }

    private var watchCtx: Context? = null
    private val watch = object : Runnable {
        override fun run() {
            val ctx = watchCtx ?: return
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val still = active(am).mapNotNull { streamFor(it) }.any { it in muted }
            if (still && System.currentTimeMillis() - mutedAt < MAX_MUTE_MS) { h.postDelayed(this, 1500); return }
            release(ctx)
        }
    }

    /** Susturulan kanalları geri açar (servis kapanırken de çağrılır). */
    fun release(ctx: Context) {
        h.removeCallbacks(watch)
        if (muted.isEmpty()) return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        lastOwnChangeAt = System.currentTimeMillis()
        muted.forEach { st -> try { am.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0) } catch (_: Exception) {} }
        muted.clear()
        Recorder.log(ctx, "ZIL", "Ses kanalları geri açıldı")
    }

    private fun focusPulse(ctx: Context, am: AudioManager) {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs).setOnAudioFocusChangeListener { }.build()
        try { am.requestAudioFocus(req) } catch (_: Exception) { return }
        Recorder.log(ctx, "ZIL", "Zil müzik kanalından çalıyor olabilir: kısa ses odağı alındı")
        h.postDelayed({
            try { am.abandonAudioFocusRequest(req) } catch (_: Exception) {}
            h.postDelayed({ check(ctx, first = false) }, 2000)
        }, 1500)
    }
}
