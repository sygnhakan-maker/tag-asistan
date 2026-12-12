package com.hakan.tagasistan

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Türkçe sesli okuma: en kaliteli yerel Türkçe sesi seçer, hızlı konuşur. */
class Speaker(context: Context, private val rate: () -> Float = { 1.4f }) : TextToSpeech.OnInitListener {
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var pending: String? = null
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
        ready = true
        pending?.let { say(it) }
        pending = null
    }

    fun say(text: String) {
        if (!ready) {
            pending = text
            return
        }
        tts.setSpeechRate(rate())
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tag-${System.currentTimeMillis()}")
    }

    fun shutdown() = tts.shutdown()
}
