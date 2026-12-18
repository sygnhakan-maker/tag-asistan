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
            checkLocationType(appOpened = false)
            // 18.12 kaydı: iş sürerken ertelenen "Yeni sürüm var" bildirimi iş bitince gösterilir
            try { UpdateWatch.flush(this@KeepAwakeService) } catch (_: Exception) {}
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
        // 17.12 kaydı: uygulama öne geldi, eksik konum türü yeniden istenir (vardiya akışına dokunulmaz)
        if (intent?.action == ACTION_LOCATION_RETRY) {
            if (running) checkLocationType(appOpened = true)
            else { try { stopSelf() } catch (_: Exception) {} ; return START_NOT_STICKY }
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP || intent?.action == ACTION_END_DAY) {
            // STOP = mola: vardiya kapanır, gün açık kalır. END_DAY: gün de kapanır.
            lastSummary = Tracker.endShift(this)
            // 18.12 kaydı: süren kâtibe "boşum" gönderimi gün bitince bırakılır
            MartiAccessibilityService.instance?.onShiftEnded()
            if (intent.action == ACTION_END_DAY) {
                val day = WorkDay.close(this, System.currentTimeMillis())
                if (day.isNotBlank()) lastSummary = day
            }
            stopSelf()
            return START_NOT_STICKY
        }
        // 16.12 kaydı: güncelleme süreci öldürdü, vardiya kaydı açık kaldı ama servis başlamadı (19:00 "vardiya kapalı").
        // RESUME sürücü başlatması değildir: uyku bayrağına dokunulmaz, vardiya yeniden açılmaz, Martı açılmaz, Müsait'e
        // geçilmez. Gerek yoksa (vardiya kapanmış / uykuda / zaten çalışıyor) servis hiçbir şey değiştirmeden kapanır.
        if (intent?.action == ACTION_RESUME) {
            Tracker.restore(this)
            val sleeping = try { Prefs(this).sleeping } catch (_: Exception) { false }
            if (!ShiftResume.needed(Tracker.shiftActive, running, sleeping)) {
                // startForegroundService sözü tutulur (yoksa sistem uygulamayı kapatır), sonra hiçbir şey yapılmaz
                try { startForegroundCompat() } catch (_: Exception) {}
                if (!running) {
                    try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
            Recorder.log(this, "VARDİYA", ShiftResume.LOG + (intent.getStringExtra(EXTRA_WHY)?.let { " ($it)" } ?: ""))
        }
        // v0.9.43 hızlı temizlik: uyku bayrağı HER vardiya başlatma yolunda silinir (asistan sessizce uykuda kalmasın).
        // Tek istisna: sistem servisi kendiliğinden yeniden başlattıysa (intent yok) ve bayrak açıksa temizlik yarıda
        // kalmıştır (vardiya en son durdurulur) — vardiya yeniden açılmaz, temizliğin son adımı tamamlanır.
        if (intent?.action != ACTION_RESUME) try {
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
        lastFixAt = System.currentTimeMillis()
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
            .setContentText(if (locationTypeMissing) "$text · ${FgsLocation.NOTIF}" else text)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Mola (vardiyayı bitir)", stopIntent).build())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun hasBackgroundLocation() = Build.VERSION.SDK_INT >= 29 &&
        checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Uygulama şu an ekranda mı (Android 14+ konum türünde ön plan servisi yalnız o zaman başlatılabilir). */
    private fun appVisible(): Boolean = try {
        val st = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(st)
        st.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    } catch (_: Exception) { false }

    /** Konum türü istenmeden başlandı: bayrak tutulur, [checkLocationType] koşul sağlanınca yükseltir. */
    private fun markLocationMissing() {
        if (locationTypeMissing) return
        locationTypeMissing = true
        missingSince = System.currentTimeMillis()
        lastRetryAt = missingSince
        silentLogged = false
        CarNotify.post(this, CarNotify.ID_JOB, FgsLocation.CARD, important = true)
    }

    private fun startForegroundCompat() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            // 18.12 kaydı ("Konumlu başlatılamadı: Starting FGS with type location"): izin ya da ön plan koşulu yokken
            // konum türü hiç istenmez ([FgsStart]); servis türsüz başlar, koşul sağlanınca yükseltilir.
            val fine = hasLocation()
            if (!FgsStart.withLocation(fine, hasBackgroundLocation(), appVisible(), MartiAccessibilityService.instance != null)) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                if (FgsStart.upgradeLater(fine, startedWithLocation = false)) {
                    if (!locationTypeMissing) Recorder.log(this, "VARDİYA", FgsStart.LOG_DEFERRED)
                    markLocationMissing()
                }
                return
            }
            try {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                locationTypeMissing = false
            } catch (e: Exception) {
                // Koşul sağlanmış göründüğü hâlde sistem izin vermedi: türsüz sürdür, sonra yeniden dene
                Recorder.log(this, "VARDİYA", "Konumlu başlatılamadı: ${e.message}")
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                // 17.12 kaydı: tür kaybı bir daha istenmiyordu. Bayrak tutulur, [checkLocationType] yeniden dener
                markLocationMissing()
            }
        } else {
            startForeground(ID, n)
        }
    }

    /**
     * 17.12 kaydı: konum türü eksikse yeniden istenir ([FgsLocation]). Başarılıysa kayda "Konum türü geri alındı";
     * hâlâ olmuyorsa sessiz kalır. Tür eksikken 2 dk konum gelmediyse bir kez "GPS gelmiyor" yazılır.
     */
    private fun checkLocationType(appOpened: Boolean) {
        if (Build.VERSION.SDK_INT < 34 || !locationTypeMissing) return
        val now = System.currentTimeMillis()
        if (FgsLocation.gpsSilent(locationTypeMissing, missingSince, lastFixAt, now) && !silentLogged) {
            silentLogged = true
            Recorder.log(this, "VARDİYA", "GPS gelmiyor: konum türü yok, ${(now - maxOf(lastFixAt, missingSince)) / 1000} sn'dir konum gelmedi")
        }
        if (!FgsLocation.shouldRetry(locationTypeMissing, hasLocation(), lastRetryAt, appOpened, now)) return
        // 18.12 kaydı: koşul (uygulama görünür ya da "her zaman" izni) yokken sistem yine reddeder; boşuna istenmez
        if (!FgsStart.withLocation(hasLocation(), hasBackgroundLocation(), appOpened || appVisible(),
                MartiAccessibilityService.instance != null)) return
        lastRetryAt = now
        try {
            startForeground(ID, buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            locationTypeMissing = false
            Recorder.log(this, "VARDİYA", "Konum türü geri alındı" + if (appOpened) " (uygulama açıldı)" else "")
            // Konum dinleyicisi yeniden kurulur (tür yokken verilen istek sistemce kısılmış olabilir)
            try { lm?.removeUpdates(this) } catch (_: Exception) {}
            startGps()
            updateNotification()
        } catch (_: Exception) {
            // İzin verilmeyen anda yeniden denenir; her başarısızlık kayda yazılmaz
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
        locationTypeMissing = false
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
        /** 16.12 kaydı: yarım kalan vardiyayı sürdür (sürücü başlatması sayılmaz). */
        const val ACTION_RESUME = "com.hakan.tagasistan.RESUME"
        /** 17.12 kaydı: eksik konum türünü yeniden iste (uygulama öndeyken). */
        const val ACTION_LOCATION_RETRY = "com.hakan.tagasistan.LOCATION_RETRY"
        const val EXTRA_WHY = "why"
        @Volatile var running = false
        @Volatile var gpsOn = false
        /** 17.12 kaydı: servis konum türü olmadan ön planda (bkz. [FgsLocation]). */
        @Volatile var locationTypeMissing = false
        private var missingSince = 0L
        private var lastRetryAt = 0L
        private var lastFixAt = 0L
        private var silentLogged = false
        @Volatile var lastSummary: String = ""
    }
}

/**
 * 16.12 kaydı: güncelleme kurulunca (MY_PACKAGE_REPLACED) vardiya kaydı açıksa vardiya servisi sürdürülür. Bu yayın
 * ön plan servisi başlatma iznini verir; asistan servisi de bağlanınca aynı şeyi dener (ikisi birlikte zararsız).
 */
class ShiftResumeReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        try {
            Tracker.restore(ctx)
            if (!ShiftResume.needed(Tracker.shiftActive, KeepAwakeService.running, Prefs(ctx).sleeping)) return
            val i = Intent(ctx, KeepAwakeService::class.java).setAction(KeepAwakeService.ACTION_RESUME)
                .putExtra(KeepAwakeService.EXTRA_WHY, "güncelleme kuruldu")
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        } catch (e: Exception) {
            Recorder.log(ctx, "VARDİYA", "Güncelleme sonrası vardiya sürdürülemedi: ${e.message}")
        }
    }
}
