package com.hakan.tagasistan

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Türkçe sesli okuma. */
class Speaker(context: Context) : TextToSpeech.OnInitListener {
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var pending: String? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale("tr", "TR")
            ready = true
            pending?.let { say(it) }
            pending = null
        }
    }

    fun say(text: String) {
        if (!ready) {
            pending = text
            return
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tag-${System.currentTimeMillis()}")
    }

    fun shutdown() {
        tts.shutdown()
    }
}
