package com.hakan.tagasistan

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Geliştirici modu (Ayarlar > Claude'a gönderim). Açıkken vardiya servisi ([KeepAwakeService]) 30 dk'da bir
 * kaydı gizli depoya yükler; sadece son yüklemeden beri yeni kayıt varsa. Başarısız yükleme sessizce
 * bir sonraki tura kalır. Kayıt tutucu da ayrıntı yazar ([Recorder.verbose]).
 */
object DevMode {
    const val INTERVAL_MS = 30 * 60_000L
    @Volatile private var busy = false

    /** Saf: bu turda yükleme yapılsın mı. */
    fun shouldUpload(devMode: Boolean, uploadReady: Boolean, hasNew: Boolean, busy: Boolean): Boolean =
        devMode && uploadReady && hasNew && !busy

    /** Servisin 30 dk'lık turu. Ağ işi [Uploader]'ın kendi iş parçacığında. */
    fun tick(ctx: Context) {
        val app = ctx.applicationContext
        val p = Prefs(app)
        if (!p.devMode || !Uploader.ready(p) || busy) return
        // Kayıt dosyası okuması ana iş parçacığını tutmasın
        Thread {
            if (!shouldUpload(p.devMode, Uploader.ready(p), Recorder.hasNew(app), busy)) return@Thread
            busy = true
            Uploader.upload(app, auto = true, quiet = true) { ok, _ ->
                busy = false
                if (ok) p.lastDevUpload = System.currentTimeMillis()
            }
        }.start()
    }

    /** Ayarlarda gösterilen satır: "Son geliştirici yüklemesi: HH:mm". */
    fun lastLine(p: Prefs): String {
        val t = p.lastDevUpload
        if (t <= 0L) return "Son geliştirici yüklemesi: henüz yok"
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t))
        val fmt = if (day == today) "HH:mm" else "dd.MM HH:mm"
        return "Son geliştirici yüklemesi: " + SimpleDateFormat(fmt, Locale("tr", "TR")).format(Date(t))
    }
}
