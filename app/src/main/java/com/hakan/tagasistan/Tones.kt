package com.hakan.tagasistan

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper

/**
 * Co-Pilot'un kendi sesleri (v0.9.11: telefonun bildirim sesi kullanılmaz, her olayın ayrı sesi var):
 *  - [Kind.JOB] kârlı iş teklifi: yükselen üç nota
 *  - [Kind.JOB_OK] makul iş teklifi: aynı perdede iki nota
 *  - [Kind.JOB_BAD] zarar iş teklifi: alçalan iki kalın nota
 *  - [Kind.CANCEL] yolcu işi iptal etti: alçalan üç nota
 *  - [Kind.CASH] para geldi / nakit ödendi: yazar kasa
 *  - [Kind.NOTIFY] diğer her şey: yumuşak tek "ding"
 * Araçtaki yolcu "312 lira, kârlı iş" gibi bir şey duymaz; sadece bir ses duyar.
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

    enum class Kind(val res: Int, val label: String) {
        NOTIFY(R.raw.bildirim, "Bildirim"),
        JOB(R.raw.is_geldi, "Kârlı iş"),
        JOB_OK(R.raw.is_makul, "Makul iş"),
        JOB_BAD(R.raw.is_zarar, "Zarar iş"),
        CANCEL(R.raw.iptal, "İptal"),
        CASH(R.raw.kasa, "Ödeme (kasa)"),
    }

    /** [count] kez [kind] sesini çalar; bitince [onDone]. */
    fun play(ctx: Context, count: Int = 1, onDone: (() -> Unit)? = null) = play(ctx, Kind.NOTIFY, count, onDone)

    fun play(ctx: Context, kind: Kind, count: Int = 1, onDone: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        // v0.9.43 hızlı temizlik: uykuda (temizlik modu) ses çalınmaz
        if (!Sleep.allowed(Sleep.Act.SOUND, try { Prefs(app).sleeping } catch (_: Exception) { false })) {
            Recorder.log(app, "TEMİZLİK", "Uykuda ses çalınmadı: ${kind.label}")
            onDone?.let { main.post(it) }
            return
        }
        val myGen = stopGen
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
            // Temizlik sesleri kestiyse kalan tekrarlar çalınmaz
            if (myGen != stopGen) finish()
            else playOnce(app, kind) { if (left > 0) main.postDelayed({ next() }, 250) else finish() }
        }
        next()
    }

    private var stopGen = 0
    private val playing = HashSet<MediaPlayer>()

    /** Hızlı temizlik: çalan sesleri keser, sıradaki tekrarları iptal eder. */
    fun stopAll() {
        stopGen++
        val l = synchronized(playing) { playing.toList().also { playing.clear() } }
        l.forEach { mp -> try { if (mp.isPlaying) mp.stop() } catch (_: Exception) {}; try { mp.release() } catch (_: Exception) {} }
    }

    private fun playOnce(ctx: Context, kind: Kind, done: () -> Unit) {
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(attrs)
            ctx.resources.openRawResourceFd(kind.res).use { fd ->
                mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            var called = false
            val end = { if (!called) { called = true; done() } }
            mp.setOnCompletionListener { synchronized(playing) { playing.remove(it) }; it.release(); end() }
            mp.setOnErrorListener { p, _, _ -> synchronized(playing) { playing.remove(p) }; p.release(); end(); true }
            mp.prepare()
            mp.start()
            synchronized(playing) { playing.add(mp) }
            // Uzun bildirim sesleri 2,5 sn'de kesilir
            main.postDelayed({
                val mine = synchronized(playing) { playing.remove(mp) }
                // mine == false: ses bitti ya da temizlik kesti (oynatıcı zaten bırakıldı, bir daha dokunulmaz)
                if (mine) try { if (mp.isPlaying) mp.stop(); mp.release() } catch (_: Exception) {}
                end()
            }, 2500)
        } catch (e: Exception) {
            Recorder.log(ctx, "SES", "${kind.label} sesi çalınamadı: ${e.message}")
            done()
        }
    }
}
