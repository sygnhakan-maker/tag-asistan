package com.hakan.tagasistan

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Türkçe sesli okuma: en kaliteli yerel Türkçe sesi seçer, hızlı konuşur. */
class Speaker(context: Context, private val rate: () -> Float = { 1.4f }) : TextToSpeech.OnInitListener {
    private val tts = TextToSpeech(context.applicationContext, this)
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var pending: Pair<String, (() -> Unit)?>? = null
    private val callbacks = HashMap<String, () -> Unit>()
    var voiceInfo: String = "hazırlanıyor"
        private set

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            voiceInfo = "metin okuma motoru açılamadı"
            return
        }
        val tr = Locale("tr", "TR")
        tts.language = tr
        try {
            val best = tts.voices
                ?.filter { it.locale.language == "tr" && !it.isNetworkConnectionRequired }
                ?.maxByOrNull { it.quality }
            if (best != null) tts.voice = best
            voiceInfo = "${tts.defaultEngine} · ${tts.voice?.name ?: "varsayılan"}"
        } catch (e: Exception) {
            voiceInfo = "${tts.defaultEngine} · varsayılan"
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { fire(utteranceId) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { fire(utteranceId) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { fire(utteranceId) }
        })
        ready = true
        pending?.let { say(it.first, it.second) }
        pending = null
    }

    private fun fire(id: String?) {
        val cb = synchronized(callbacks) { id?.let { callbacks.remove(it) } } ?: return
        main.post(cb)
    }

    /** [onDone]: konuşma bitince (ya da kesilince) çağrılır. */
    fun say(text: String, onDone: (() -> Unit)? = null) {
        if (!ready) {
            pending = text to onDone
            if (onDone != null) main.postDelayed({ if (!ready) onDone() }, 3000)
            return
        }
        tts.setSpeechRate(rate())
        val id = "tag-${System.nanoTime()}"
        if (onDone != null) synchronized(callbacks) { callbacks[id] = onDone }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun shutdown() = tts.shutdown()
}
