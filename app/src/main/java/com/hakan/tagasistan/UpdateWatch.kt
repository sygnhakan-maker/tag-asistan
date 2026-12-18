package com.hakan.tagasistan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Yeni sürüm bildirimi. Kurulum KENDİLİĞİNDEN yapılmaz: son-surum yayınındaki version.json'a bakılır
 * ([Updater.check]), yeni sürüm varsa (o sürüm için bir kez) bildirim gösterilir. Dokununca uygulama
 * güncelleme bölümünde açılır; indirme/kurma oradaki mevcut düğmeyle sürücü isteyince yapılır.
 * Kontrol: vardiya servisi açıkken 30 dk'da bir ve uygulama açılınca.
 */
object UpdateWatch {
    const val CHANNEL = "guncelleme"
    const val NOTIF_ID = 43
    /** Bildirime dokununca MainActivity'nin güncelleme bölümünü açması için. */
    const val ACTION_SHOW = "com.hakan.tagasistan.GUNCELLEME_GOSTER"

    /** Saf: bu sürüm için bildirim gösterilsin mi (daha yeni ve daha önce bildirilmemiş). */
    fun shouldNotify(latest: Int, current: Int, lastNotified: Int): Boolean =
        latest > current && latest > lastNotified

    fun title(versionName: String) = "Yeni sürüm var: v${versionName.removePrefix("v")}"
    const val TEXT = "Müsait olunca dokun, kurulum ekranı açılsın"

    /** Arka planda kontrol eder; yeni sürüm varsa ve bildirilmediyse bildirir. */
    fun checkAsync(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            val info = Updater.check(app, quiet = true) ?: return@Thread
            onInfo(app, info)
        }.start()
    }

    /** Başka bir kontrol (ör. uygulama açılışı) yeni sürüm bulduysa: gerekiyorsa bildir. */
    fun onInfo(ctx: Context, info: Updater.Info) {
        val p = Prefs(ctx)
        if (!shouldNotify(info.code, Updater.currentCode(ctx), p.notifiedUpdateCode)) return
        // 18.12 kaydı: iş / teklif sürerken bildirim gösterilmez; iş bitince [flush] gösterir
        val why = UpdateGuard.whyNow(ctx)
        if (why != null) {
            if (deferred?.code != info.code) Recorder.log(ctx, "GÜNCELLEME", "Yeni sürüm v${info.name} bildirimi ertelendi: $why")
            deferred = info
            return
        }
        deferred = null
        if (show(ctx, info)) {
            p.notifiedUpdateCode = info.code
            Recorder.log(ctx, "GÜNCELLEME", "Yeni sürüm bildirildi: v${info.name} (${info.code})")
        }
    }

    /** İş sürerken bulunan, bildirimi ertelenen sürüm. */
    @Volatile var deferred: Updater.Info? = null
        private set

    /** Ertelenen bildirim varsa ve iş bittiyse gösterir (vardiya servisi dakikada bir çağırır). */
    fun flush(ctx: Context) {
        val info = deferred ?: return
        if (UpdateGuard.whyNow(ctx) != null) return
        onInfo(ctx.applicationContext, info)
    }

    private fun show(ctx: Context, info: Updater.Info): Boolean = try {
        // Android 13+: bildirim izni yoksa gösterilemez; işaretlenmez, izin verilince bir sonraki kontrolde çıkar
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) false
        else {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Yeni sürüm", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Yeni sürüm çıkınca bir kez haber verir; kurulum sen dokununca açılır"
                    setSound(null, null)
                    enableVibration(false)
                })
            val open = PendingIntent.getActivity(
                ctx, 3,
                Intent(ctx, MainActivity::class.java).setAction(ACTION_SHOW)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            nm.notify(NOTIF_ID, Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title(info.name))
                .setContentText(TEXT)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build())
            true
        }
    } catch (_: Exception) { false }

    fun cancel(ctx: Context) {
        try { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) } catch (_: Exception) {}
    }
}
