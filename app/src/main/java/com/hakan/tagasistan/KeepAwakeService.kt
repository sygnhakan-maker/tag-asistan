package com.hakan.tagasistan

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.util.Locale

/**
 * Vardiya hizmeti: ekranı açık tutar, GPS ile km sayar, her dakika istatistik yazar.
 * Bildirimden ya da uygulamadan "Vardiyayı bitir" ile kapanır.
 */
class KeepAwakeService : Service(), LocationListener {

    private var wakeLock: PowerManager.WakeLock? = null
    private var lm: LocationManager? = null
    private val h = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            Tracker.tick(this@KeepAwakeService)
            updateNotification()
            h.postDelayed(this, 60_000)
        }
    }

    // 30 dk'lık arka plan turu: geliştirici modu yüklemesi ([DevMode]) ve yeni sürüm kontrolü ([UpdateWatch]).
    // Sadece vardiya açıkken; uygulama açılışında sürüm ayrıca kontrol edilir.
    private val slowTicker = object : Runnable {
        override fun run() {
            try { DevMode.tick(this@KeepAwakeService) } catch (_: Exception) {}
            try { UpdateWatch.checkAsync(this@KeepAwakeService) } catch (_: Exception) {}
            h.postDelayed(this, DevMode.INTERVAL_MS)
        }
    }
    private val firstUpdateCheck = Runnable { try { UpdateWatch.checkAsync(this) } catch (_: Exception) {} }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || intent?.action == ACTION_END_DAY) {
            // STOP = mola: vardiya kapanır, gün açık kalır. END_DAY: gün de kapanır.
            lastSummary = Tracker.endShift(this)
            if (intent.action == ACTION_END_DAY) {
                val day = WorkDay.close(this, System.currentTimeMillis())
                if (day.isNotBlank()) lastSummary = day
            }
            stopSelf()
            return START_NOT_STICKY
        }
        // v0.9.43 hızlı temizlik: uyku bayrağı HER vardiya başlatma yolunda silinir (asistan sessizce uykuda kalmasın).
        // Tek istisna: sistem servisi kendiliğinden yeniden başlattıysa (intent yok) ve bayrak açıksa temizlik yarıda
        // kalmıştır (vardiya en son durdurulur) — vardiya yeniden açılmaz, temizliğin son adımı tamamlanır.
        try {
            val p = Prefs(this)
            if (p.sleeping) {
                if (intent == null) {
                    Recorder.log(this, "TEMİZLİK", "Yarım kalan temizlik: vardiya servisi yeniden başladı, vardiya Mola ile kapatıldı")
                    Tracker.restore(this)
                    lastSummary = Tracker.endShift(this)
                    stopSelf()
                    return START_NOT_STICKY
                }
                p.sleeping = false
                p.cleanRunningAt = 0L
                Recorder.log(this, "TEMİZLİK", "Vardiya başlatıldı: uyku bitti, asistan normal çalışıyor")
            }
        } catch (_: Exception) {}
        Tracker.restore(this)
        val userStart = intent?.action == ACTION_START && !running
        if (!Tracker.shiftActive) Tracker.startShift(this)
        startForegroundCompat()
        acquire()
        startGps()
        h.removeCallbacks(ticker)
        h.postDelayed(ticker, 60_000)
        if (!running) {
            // Servis her başlatma isteğinde zamanlayıcı baştan kurulmasın (30 dk hiç dolmazdı)
            h.removeCallbacks(slowTicker); h.removeCallbacks(firstUpdateCheck)
            h.postDelayed(slowTicker, DevMode.INTERVAL_MS)
            h.postDelayed(firstUpdateCheck, 60_000)
        }
        running = true
        MartiAccessibilityService.instance?.applyPrefs()
        // Kullanıcı "Vardiyayı başlat"a bastıysa: Martı'yı aç ve Müsait'e geç
        if (userStart) MartiAccessibilityService.instance?.onShiftStarted()
        return START_STICKY
    }

    private fun hasLocation() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (!hasLocation()) {
            Recorder.log(this, "VARDİYA", "Konum izni yok, km sayılamıyor")
            return
        }
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        try {
            lm?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 10f, this, Looper.getMainLooper())
            gpsOn = true
        } catch (e: Exception) {
            Recorder.log(this, "VARDİYA", "GPS başlatılamadı: ${e.message}")
        }
    }

    override fun onLocationChanged(location: Location) {
        Tracker.onLocation(this, location)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {
        Recorder.log(this, "VARDİYA", "GPS kapatıldı")
    }

    @Suppress("DEPRECATION")
    private fun acquire() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "TagAsistan:vardiya"
        ).apply { acquire(14 * 60 * 60 * 1000L) }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Vardiya", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, KeepAwakeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val mins = ((System.currentTimeMillis() - Tracker.shiftStart) / 60_000).coerceAtLeast(0)
        val text = "${mins / 60} sa ${mins % 60} dk · " +
            String.format(Locale("tr", "TR"), "%.1f km", Tracker.shiftKm) + " · ${Tracker.shiftJobs} iş"
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Asistan · vardiya açık")
            .setContentText(text)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Mola (vardiyayı bitir)", stopIntent).build())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startForegroundCompat() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (hasLocation()) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            try {
                startForeground(ID, n, type)
            } catch (e: Exception) {
                // Arka planda yeniden başlatılırken konum türüne izin verilmeyebilir
                Recorder.log(this, "VARDİYA", "Konumlu başlatılamadı: ${e.message}")
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }
        } else {
            startForeground(ID, n)
        }
    }

    private fun updateNotification() {
        try { getSystemService(NotificationManager::class.java).notify(ID, buildNotification()) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        h.removeCallbacks(ticker)
        h.removeCallbacks(slowTicker)
        h.removeCallbacks(firstUpdateCheck)
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
        gpsOn = false
        Tracker.flush(this)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        running = false
        MartiAccessibilityService.instance?.applyPrefs()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "vardiya"
        const val ID = 42
        const val ACTION_STOP = "com.hakan.tagasistan.STOP"
        const val ACTION_START = "com.hakan.tagasistan.START"
        const val ACTION_END_DAY = "com.hakan.tagasistan.END_DAY"
        @Volatile var running = false
        @Volatile var gpsOn = false
        @Volatile var lastSummary: String = ""
    }
}
