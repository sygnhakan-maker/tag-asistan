package com.hakan.tagasistan

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Türkçe sesli okuma: en kaliteli yerel Türkçe sesi seçer, hızlı konuşur.
 * Konuşurken müzik kısılır (ses odağı), asistanın sesi yükseltilir (ses güçlendirici +
 * medya sesi düşükse konuşma süresince %80'e çıkarılır), bitince her şey eski haline döner.
 */
class Speaker(
    context: Context,
    private val rate: () -> Float = { 1.4f },
    /** true = gizli mod: konuşma yerine bildirim sesi çalınır (yolcu duymasın). */
    private val quiet: () -> Boolean = { false },
    /** true = uyku (temizlik modu): hiçbir şey söylenmez, ses çalınmaz ([always] olsa da). */
    private val muted: () -> Boolean = { false },
) : TextToSpeech.OnInitListener {
    private val appCtx = context.applicationContext
    private val tts = TextToSpeech(context.applicationContext, this)
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var pending: Pair<String, (() -> Unit)?>? = null
    /** v0.9.87 durak modu: bekleyen sözün kayda yazılacak hâli ([say] logText). */
    private var pendingLog: String? = null
    private val callbacks = HashMap<String, () -> Unit>()
    var voiceInfo: String = "hazırlanıyor"
        private set

    private val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { }
        .build()
    private val sessionId: Int = try { am.generateAudioSessionId() } catch (_: Exception) { 0 }
    private var enhancer: LoudnessEnhancer? = null
    private var speaking = 0          // süren konuşmanın sırası (0 = konuşma yok)
    private var seq = 0
    private var savedVolume = -1      // konuşma için yükseltmeden önceki medya sesi
    private var raisedTo = -1

    /** Konuşma başlarken: müziği kıs, sesi güçlendir. */
    private fun beginLoud() {
        try { am.requestAudioFocus(focusReq) } catch (_: Exception) {}
        try {
            if (sessionId > 0 && enhancer == null) {
                enhancer = LoudnessEnhancer(sessionId).apply { setTargetGain(700); enabled = true }
            }
        } catch (_: Exception) { enhancer = null }
        try {
            if (savedVolume < 0 && !am.isVolumeFixed) {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val want = (max * 0.8f).toInt()
                if (cur in 1 until want) {   // 0 = sessize alınmış: dokunma
                    savedVolume = cur; raisedTo = want
                    RingWatch.markOwnChange(); am.setStreamVolume(AudioManager.STREAM_MUSIC, want, 0)
                }
            }
        } catch (_: Exception) { savedVolume = -1 }
    }

    /** Konuşma bitince (yenisi başlamadıysa): müziği ve medya sesini eski haline getir. */
    private fun endLoud(mySeq: Int) {
        main.postDelayed({
            if (speaking != mySeq) return@postDelayed
            speaking = 0
            try {
                // Bu arada sesi sen değiştirdiysen dokunma
                if (savedVolume >= 0 && am.getStreamVolume(AudioManager.STREAM_MUSIC) == raisedTo) {
                    RingWatch.markOwnChange(); am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0)
                }
            } catch (_: Exception) {}
            savedVolume = -1; raisedTo = -1
            try { am.abandonAudioFocusRequest(focusReq) } catch (_: Exception) {}
        }, 350)
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            voiceInfo = "metin okuma motoru açılamadı"
            return
        }
        val tr = Locale("tr", "TR")
        tts.language = tr
        try { tts.setAudioAttributes(attrs) } catch (_: Exception) {}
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
        pending?.let { say(it.first, it.second, always = true, logText = pendingLog) }
        pending = null
    }

    private fun fire(id: String?) {
        id?.substringAfter("tag-", "")?.substringBefore('-')?.toIntOrNull()?.let { n -> main.post { endLoud(n) } }
        val cb = synchronized(callbacks) { id?.let { callbacks.remove(it) } } ?: return
        main.post(cb)
    }

    /** Gizli modda konuşulmayan son metin (kayıt ve ekranda gösterim için). */
    var lastQuiet: String = ""
        private set

    /**
     * [onDone]: konuşma bitince (ya da kesilince) çağrılır.
     * [always]: gizli modda da konuş (ör. selfie geri sayımı).
     * [chime]: gizli modda bildirim sesi çal. Gizli modda yalnız yeni iş gelince çalar; geri kalan her şey sessizdir
     * (yazı perdede ve araç ekranında görünür). Ödeme için kasa sesi ayrıca çalınır.
     */
    fun say(
        text: String, onDone: (() -> Unit)? = null, always: Boolean = false, chime: Boolean = false,
        tone: Tones.Kind = Tones.Kind.NOTIFY,
        /**
         * v0.9.87 durak modu: kayda yazılacak hâli. Söz mesaj metni / ad / numara taşıyorsa (kâtibin, yolcunun mesajı)
         * çağıran kayda yalnız bunu yazdırır; null ise söz olduğu gibi yazılır (eski davranış).
         */
        logText: String? = null,
    ) {
        val logged = logText ?: text
        // v0.9.43 hızlı temizlik: uykuda ya da temizliğin hemen ardından (bekleyen gecikmeli konuşmalar) susulur.
        // Tek nokta burası: servisteki bütün say çağrıları buradan geçer.
        val asleep = !Sleep.allowed(Sleep.Act.SPEAK, muted())
        if (asleep || System.currentTimeMillis() < silentUntil) {
            Recorder.log(appCtx, "TEMİZLİK", (if (asleep) "Uykuda söylenmedi: " else "Temizlik sonrası söylenmedi: ") + logged)
            onDone?.let { main.post(it) }
            return
        }
        if (!always && quiet()) {
            lastQuiet = text
            if (chime) {
                Recorder.log(appCtx, "SES", "Sessiz mod (${tone.label} sesi): $logged")
                Tones.play(appCtx, tone, 1, onDone)
            } else {
                Recorder.log(appCtx, "SES", "Sessiz mod (sessiz): $logged")
                onDone?.let { main.post(it) }
            }
            return
        }
        if (!ready) {
            pending = text to onDone
            pendingLog = logText
            if (onDone != null) main.postDelayed({ if (!ready) onDone() }, 3000)
            return
        }
        tts.setSpeechRate(rate())
        val n = ++seq
        val id = "tag-$n-${System.nanoTime()}"
        if (onDone != null) synchronized(callbacks) { callbacks[id] = onDone }
        val params = Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f)
        if (sessionId > 0) params.putInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, sessionId)
        main.post {
            speaking = n
            beginLoud()
            if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, id) != TextToSpeech.SUCCESS) endLoud(n)
        }
        // Güvenlik: motor bitişi bildirmezse de ses eski haline dönsün
        main.postDelayed({ endLoud(n) }, 30_000)
    }

    private var silentUntil = 0L

    /**
     * Hızlı temizlik: süren konuşmayı keser, yükseltilen sesi ve ses odağını hemen geri verir. Bekleyen bitiş geri
     * çağrıları ÇALIŞMAZ (kesilen konuşmanın ardından yeni iş başlamasın). [silentMs] boyunca yeni konuşma da
     * söylenmez (gecikmeyle kurulmuş konuşmalar).
     */
    fun stop(silentMs: Long = 0L) {
        if (silentMs > 0L) silentUntil = System.currentTimeMillis() + silentMs
        pending = null
        synchronized(callbacks) { callbacks.clear() }
        try { tts.stop() } catch (_: Exception) {}
        speaking = 0
        try {
            if (savedVolume >= 0 && am.getStreamVolume(AudioManager.STREAM_MUSIC) == raisedTo) {
                RingWatch.markOwnChange(); am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0)
            }
        } catch (_: Exception) {}
        savedVolume = -1; raisedTo = -1
        try { am.abandonAudioFocusRequest(focusReq) } catch (_: Exception) {}
    }

    fun shutdown() {
        try { enhancer?.release() } catch (_: Exception) {}
        try { am.abandonAudioFocusRequest(focusReq) } catch (_: Exception) {}
        tts.shutdown()
    }
}
