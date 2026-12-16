package com.hakan.tagasistan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * v0.9.45: telefonda çalan sesleri ve ses düzeyi değişikliklerini dinler ([RingSense]). Arkadaki Martı'nın ekranı
 * okunamadığı için teklif zilden anlaşılır. Hangi uygulamanın çaldığını Android söylemez; yalnız sesin türü görülür.
 *
 *  - [onRing]: zil türünden (alarm / zil) bir ses yeni başladı.
 *  - [onJump]: dinlenen bir kanalın ses düzeyi bir anda sıçradı (kanal, önceki, yeni).
 *  - [onChange]: çalan ses türleri değişti (kayıt için).
 */
class RingRadar(
    private val ctx: Context,
    private val onRing: (List<Int>) -> Unit,
    private val onJump: (stream: Int, prev: Int, now: Int) -> Unit,
    private val onChange: (List<Int>) -> Unit,
) {
    private val h = Handler(Looper.getMainLooper())
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var last: List<Int> = emptyList()
    private var started = false

    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            val now = (configs ?: emptyList<AudioPlaybackConfiguration>()).map { it.audioAttributes.usage }.sorted()
            if (now == last) return
            val before = last
            last = now
            onChange(now)
            if (RingSense.ringStarted(before, now)) onRing(now)
        }
    }

    private val volume = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action != VOLUME_CHANGED) return
            val st = i.getIntExtra(EXTRA_STREAM, -1)
            val v = i.getIntExtra(EXTRA_VALUE, -1)
            val p = i.getIntExtra(EXTRA_PREV, -1)
            if (st !in RingSense.STREAMS || v == p) return
            onJump(st, p, v)
        }
    }

    fun start() {
        if (started) return
        started = true
        last = current()
        try { am.registerAudioPlaybackCallback(playback, h) } catch (_: Exception) {}
        try {
            val f = IntentFilter(VOLUME_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(volume, f, Context.RECEIVER_EXPORTED)
            else ctx.registerReceiver(volume, f)
        } catch (_: Exception) {}
    }

    fun stop() {
        if (!started) return
        started = false
        try { am.unregisterAudioPlaybackCallback(playback) } catch (_: Exception) {}
        try { ctx.unregisterReceiver(volume) } catch (_: Exception) {}
    }

    /** Şu an çalan ses türleri. */
    fun current(): List<Int> =
        try { am.activePlaybackConfigurations.map { it.audioAttributes.usage }.sorted() } catch (_: Exception) { emptyList() }

    /** Dinlenen kanalların ses düzeyi: "medya 3/15 · alarm 7/7 · …" (kayıt için). */
    fun levels(): String = RingSense.STREAMS.joinToString(" · ") { s ->
        val v = try { am.getStreamVolume(s) } catch (_: Exception) { -1 }
        val m = try { am.getStreamMaxVolume(s) } catch (_: Exception) { -1 }
        "${RingSense.streamName(s)} $v/$m"
    } + " · zil modu " + when (try { am.ringerMode } catch (_: Exception) { -1 }) {
        AudioManager.RINGER_MODE_SILENT -> "sessiz"
        AudioManager.RINGER_MODE_VIBRATE -> "titreşim"
        AudioManager.RINGER_MODE_NORMAL -> "normal"
        else -> "?"
    }

    fun max(stream: Int): Int = try { am.getStreamMaxVolume(stream) } catch (_: Exception) { -1 }

    companion object {
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        const val EXTRA_PREV = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
    }
}
