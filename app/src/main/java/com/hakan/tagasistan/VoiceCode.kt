package com.hakan.tagasistan

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Yolcunun 4 haneli kodunu sesle alır. Türkçe tanıma; "bir yedi sıfır beş" ya da "on yedi sıfır beş" olur.
 *
 * Kod kartı açık kaldığı sürece dinlemeyi sürdürür ([LISTEN_MS] boyunca). Eskiden 3 denemeden sonra bırakıyordu:
 * tanıyıcı 5 sn ses duymayınca "eşleşme yok" (7) deyip kapanıyor, hemen yeniden açılınca da "bağlantı koptu" (11)
 * veriyordu; üç hak 10 saniyede bitiyor, yolcu kodu ondan sonra söylüyordu (13.12 kayıtları: 6 işin 3'ünde).
 * Artık sessizlik hata sayılmaz, yeniden açmadan önce kısa bir ara verilir.
 */
class VoiceCode(private val ctx: Context, private val onState: (String) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private var session = 0
    private var rounds = 0
    private var hardErrors = 0
    private var deadline = 0L
    private var onCode: ((String) -> Unit)? = null
    private var onGiveUp: (() -> Unit)? = null
    var listening = false
        private set

    fun available(): Boolean =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            SpeechRecognizer.isRecognitionAvailable(ctx)

    fun listen(code: (String) -> Unit, giveUp: () -> Unit) {
        if (!available()) {
            Recorder.log(ctx, "KOD", "Sesle kod kullanılamıyor (mikrofon izni ya da tanıma yok)")
            giveUp(); return
        }
        cancel()
        onCode = code; onGiveUp = giveUp
        rounds = 0; hardErrors = 0
        deadline = System.currentTimeMillis() + LISTEN_MS
        Recorder.log(ctx, "KOD", "Sesle kod dinleniyor (en çok ${LISTEN_MS / 1000} sn)")
        next()
    }

    /** [delayMs] sonra yeniden dinle (bu arada iptal edildiyse ya da yeni dinleme başladıysa bir şey yapmaz). */
    private fun again(delayMs: Long) {
        val s = session
        h.postDelayed({ if (s == session && onCode != null) next() }, delayMs)
    }

    private fun next() {
        if (System.currentTimeMillis() > deadline) {
            Recorder.log(ctx, "KOD", "Sesle kod: süre doldu ($rounds dinleme), tuşlarla girilecek")
            finishGiveUp(); return
        }
        rounds++
        val mine = ++session
        val r = try { SpeechRecognizer.createSpeechRecognizer(ctx) } catch (e: Exception) {
            Recorder.log(ctx, "KOD", "Tanıyıcı açılamadı: ${e.message}"); finishGiveUp(); return
        }
        sr = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (mine == session) { listening = true; onState("Dinliyorum… kodu söyleyin ya da girin") } }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { if (mine == session) onState("Anlamaya çalışıyorum…") }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                if (mine != session) return
                listening = false
                destroy()
                when (error) {
                    // Kimse konuşmadı / anlaşılır söz yok: olağan, dinlemeyi sürdür
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> again(400)
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        Recorder.log(ctx, "KOD", "Tanıma hatası $error: mikrofon izni yok"); finishGiveUp()
                    }
                    else -> {
                        hardErrors++
                        Recorder.log(ctx, "KOD", "Tanıma hatası $error ($hardErrors. kez, $rounds. dinleme)")
                        if (hardErrors >= MAX_HARD) finishGiveUp() else again(1500)
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                if (mine != session) return
                listening = false
                val alts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                val code = CodeWords.code(alts)
                // 18.12 kaydı: duyulan söz (araç içi konuşma) kayda yazılmaz; yalnız kod bulundu mu
                Recorder.log(ctx, "KOD", VoiceLog.line(code, alts.size))
                destroy()
                hardErrors = 0
                if (code != null) {
                    val cb = onCode; onCode = null; onGiveUp = null
                    session++
                    cb?.invoke(code)
                } else { onState("4 hane duyamadım, tekrar söyleyin"); again(400) }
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
        session++
        val cb = onGiveUp; onCode = null; onGiveUp = null
        listening = false
        cb?.invoke()
    }

    private fun destroy() {
        try { sr?.destroy() } catch (_: Exception) {}
        sr = null
    }

    fun cancel() {
        session++
        onCode = null; onGiveUp = null; listening = false
        try { sr?.cancel() } catch (_: Exception) {}
        destroy()
    }

    companion object {
        /** Kod kartı açıkken en çok bu kadar dinlenir. */
        const val LISTEN_MS = 180_000L
        /** Sessizlik dışındaki art arda hatalardan bu kadarı olursa bırakılır. */
        const val MAX_HARD = 6
    }
}
