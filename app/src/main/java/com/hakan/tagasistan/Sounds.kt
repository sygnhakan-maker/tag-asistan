package com.hakan.tagasistan

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

/** Kısa uygulama sesleri. */
object Sounds {
    /** Bankadan para gelince çalan yazar kasa sesi (~1,3 sn). */
    fun cashRegister(ctx: Context) {
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            ctx.resources.openRawResourceFd(R.raw.kasa).use { fd ->
                mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            mp.setOnCompletionListener { it.release() }
            mp.setOnErrorListener { p, _, _ -> p.release(); true }
            mp.prepare()
            mp.start()
        } catch (e: Exception) {
            Recorder.log(ctx, "SES", "Kasa sesi çalınamadı: ${e.message}")
        }
    }
}
