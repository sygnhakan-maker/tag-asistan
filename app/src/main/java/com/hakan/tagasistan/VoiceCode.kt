package com.hakan.tagasistan

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Yolcunun 4 haneli kodunu sesle alır. Türkçe tanıma; "bir yedi sıfır beş" ya da "on yedi sıfır beş" olur.
 * Tanınamazsa en çok [maxTries] kez yeniden dinler, sonra [onGiveUp] çağrılır.
 */
class VoiceCode(private val ctx: Context, private val onState: (String) -> Unit) {
    private var sr: SpeechRecognizer? = null
    private var tries = 0
    private var maxTries = 3
    private var onCode: ((String) -> Unit)? = null
    private var onGiveUp: (() -> Unit)? = null
    var listening = false
        private set

    fun available(): Boolean =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            SpeechRecognizer.isRecognitionAvailable(ctx)

    fun listen(code: (String) -> Unit, giveUp: () -> Unit, attempts: Int = 3) {
        if (!available()) {
            Recorder.log(ctx, "KOD", "Sesle kod kullanılamıyor (mikrofon izni ya da tanıma yok)")
            giveUp(); return
        }
        cancel()
        onCode = code; onGiveUp = giveUp; tries = 0; maxTries = attempts
        next()
    }

    private fun next() {
        tries++
        val r = try { SpeechRecognizer.createSpeechRecognizer(ctx) } catch (e: Exception) {
            Recorder.log(ctx, "KOD", "Tanıyıcı açılamadı: ${e.message}"); finishGiveUp(); return
        }
        sr = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { listening = true; onState("Dinliyorum…") }
            override fun onBeginningOfSpeech() { onState("Dinliyorum…") }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { onState("Anlamaya çalışıyorum…") }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                listening = false
                Recorder.log(ctx, "KOD", "Tanıma hatası $error (deneme $tries)")
                destroy()
                if (tries < maxTries) { onState("Tekrar söyle"); next() } else finishGiveUp()
            }

            override fun onResults(results: Bundle?) {
                listening = false
                val alts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                val code = CodeWords.code(alts)
                Recorder.log(ctx, "KOD", "Duyulan: ${alts.take(3).joinToString(" / ")} → ${code ?: "4 hane yok"}")
                destroy()
                if (code != null) {
                    val cb = onCode; onCode = null; onGiveUp = null
                    cb?.invoke(code)
                } else if (tries < maxTries) { onState("4 hane duyamadım, tekrar söyle"); next() }
                else finishGiveUp()
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        try { r.startListening(i) } catch (e: Exception) {
            Recorder.log(ctx, "KOD", "Dinleme başlamadı: ${e.message}"); destroy(); finishGiveUp()
        }
    }

    private fun finishGiveUp() {
        val cb = onGiveUp; onCode = null; onGiveUp = null
        listening = false
        cb?.invoke()
    }

    private fun destroy() {
        try { sr?.destroy() } catch (_: Exception) {}
        sr = null
    }

    fun cancel() {
        onCode = null; onGiveUp = null; listening = false
        try { sr?.cancel() } catch (_: Exception) {}
        destroy()
    }
}
