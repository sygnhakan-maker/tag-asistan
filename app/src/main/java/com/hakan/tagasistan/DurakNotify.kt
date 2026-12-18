package com.hakan.tagasistan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

/**
 * v0.9.87 durak modu: kâtipten gelen işin telefondaki bildirimi. Başlık güzergâh + ücret; eylemler "Yolcuya yaz"
 * (WhatsApp yolcunun numarası ve hazır ilk mesajla açılır, Gönder'e sürücü basar) ve "Ara" (arama ekranı numarayla
 * açılır). Dokununca Çalışma sekmesinin Durak ekranı açılır (intent ekstrası "tab").
 *
 * İş başına bir bildirim ([TAG] + işin kimliğinden sayı). İş kapanınca [sync] ya da [cancel] ile kalkar; acil temizlikte
 * [cancelAll]. Bildirim izni yoksa (Android 13+) sessizce gösterilmez. Kayda numara / ad yazılmaz.
 */
object DurakNotify {
    private const val CHANNEL = "durak_is"
    const val TAG = "durak"

    /** Bu süreçte gösterilen bildirimler (iş kimliği); [sync] yalnız bunlar varken dosyayı okur. */
    private val shown = HashSet<Long>()
    private var syncAt = 0L

    private fun nid(jobId: Long): Int = (jobId % 1_000_000L).toInt()

    private fun channel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Durak işleri", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Kâtipten gelen iş: yolcuya yaz, ara"
            // Asistan işi zaten sesli söyler; bildirim ayrıca ses çıkarmaz
            setSound(null, null)
        })
    }

    private fun allowed(ctx: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** İşin bildirimini gösterir (aynı iş için yeniden çağrılırsa günceller). */
    fun post(ctx: Context, job: Durak.Job) {
        val app = ctx.applicationContext
        if (!allowed(app)) {
            Recorder.log(app, "DURAK", "Bildirim izni yok: durak işi bildirimi gösterilmedi")
            return
        }
        try {
            val p = Prefs(app)
            val nm = app.getSystemService(NotificationManager::class.java) ?: return
            channel(nm)
            val base = nid(job.id) * 4
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val hitap = DurakStore.nameOf(p, job.phone)
            val first = Durak.firstMessage(p.durakFirstMsg, hitap, p.durakStand, p.durakDriver)
            val wa = PendingIntent.getActivity(app, base + 1,
                Intent(Intent.ACTION_VIEW, Uri.parse(Portfolio.waLink(job.phone, first))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            val dial = PendingIntent.getActivity(app, base + 2,
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:+${job.phone}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            val open = PendingIntent.getActivity(app, base + 3,
                Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_DURAK)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val title = "Durak işi: ${job.routeLabel}" + (job.price?.let { " · $it TL" } ?: " · ücret yazılmamış")
            val who = hitap.ifBlank { Portfolio.pretty(job.phone) }
            val text = who + when {
                job.price == null -> " · kâtibe yazılmadı"
                job.ackFailed -> " · kâtibe yazılamadı"
                job.acked -> " · kâtibe yazıldı"
                else -> ""
            }
            val n = Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_mono)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, "Yolcuya yaz", wa).build())
                .addAction(Notification.Action.Builder(null, "Ara", dial).build())
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setWhen(job.id)
                .setShowWhen(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .build()
            nm.notify(TAG, nid(job.id), n)
            synchronized(shown) { shown += job.id }
        } catch (e: SecurityException) {
            Recorder.log(app, "DURAK", "Bildirim izni yok: ${e.message}")
        } catch (e: Exception) {
            Recorder.log(app, "DURAK", "Durak işi bildirimi gösterilemedi: ${e.message}")
        }
    }

    /** v0.9.88: kâtibe "boşum" yazılamadı bildiriminin etiketi (iş bildirimlerinden ayrı; [sync] bunu silmez). */
    private const val FREE_TAG = "durak_bos"
    private const val FREE_ID = 1

    /**
     * v0.9.88: kâtibe boş bildirimi gitmedi (konum yok, yer adı bulunamadı ya da WhatsApp'a yazılamadı). "Kâtibe yaz"
     * eylemi WhatsApp'ı kâtibin numarası ve hazır yazıyla açar, Gönder'e sürücü basar. [why]: sürücünün göreceği kısa
     * neden. Kayda numara / yazı / yer adı yazılmaz.
     */
    fun postFree(ctx: Context, phone: String, text: String, why: String) {
        val app = ctx.applicationContext
        if (!allowed(app)) {
            Recorder.log(app, "DURAK", "Bildirim izni yok: kâtibe yaz bildirimi gösterilmedi")
            return
        }
        try {
            val nm = app.getSystemService(NotificationManager::class.java) ?: return
            channel(nm)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val wa = PendingIntent.getActivity(app, 900_001,
                Intent(Intent.ACTION_VIEW, Uri.parse(Portfolio.waLink(phone, text))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            val open = PendingIntent.getActivity(app, 900_002,
                Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_DURAK)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val n = Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_mono)
                .setContentTitle("Kâtibe boş olduğun yazılamadı")
                .setContentText(why)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, "Kâtibe yaz", wa).build())
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setShowWhen(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()
            nm.notify(FREE_TAG, FREE_ID, n)
        } catch (e: SecurityException) {
            Recorder.log(app, "DURAK", "Bildirim izni yok: ${e.message}")
        } catch (e: Exception) {
            Recorder.log(app, "DURAK", "Kâtibe yaz bildirimi gösterilemedi: ${e.message}")
        }
    }

    /** v0.9.88: kâtibe boş bildirimi gitti: eski "Kâtibe yaz" bildirimi kalkar. */
    fun cancelFree(ctx: Context) {
        try { ctx.applicationContext.getSystemService(NotificationManager::class.java)?.cancel(FREE_TAG, FREE_ID) } catch (_: Exception) {}
    }

    fun cancel(ctx: Context, jobId: Long) {
        try { ctx.applicationContext.getSystemService(NotificationManager::class.java)?.cancel(TAG, nid(jobId)) } catch (_: Exception) {}
        synchronized(shown) { shown -= jobId }
    }

    /** Acil temizlik: bütün durak işi bildirimleri silinir. */
    fun cancelAll(ctx: Context) {
        try {
            val nm = ctx.applicationContext.getSystemService(NotificationManager::class.java) ?: return
            nm.activeNotifications.filter { it.tag == TAG }.forEach { nm.cancel(TAG, it.id) }
            // v0.9.88: kâtibe yaz bildirimi de kalkar
            nm.cancel(FREE_TAG, FREE_ID)
        } catch (_: Exception) {}
        synchronized(shown) { shown.clear() }
    }

    /**
     * Kapanan (bitmiş / iptal) işlerin bildirimi kalkar. En çok 10 sn'de bir.
     * v0.9.87 durak modu: bellekteki liste yerine telefonda GÖRÜNEN bildirimlere bakılır (süreç öldürülüp yeniden
     * başlayınca liste boştu, bitmiş işin bildirimi "Yolcuya yaz / Ara" ile kalıyordu). Mod ne olursa olsun çalışır.
     */
    fun sync(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - syncAt < 10_000) return
        syncAt = now
        try {
            val nm = ctx.applicationContext.getSystemService(NotificationManager::class.java) ?: return
            val active = nm.activeNotifications.filter { it.tag == TAG }.map { it.id }
            if (active.isEmpty()) { synchronized(shown) { shown.clear() }; return }
            val open = DurakStore.open(ctx).map { nid(it.id) }.toSet()
            stale(active, open).forEach { nm.cancel(TAG, it) }
            synchronized(shown) { shown.retainAll { nid(it) in open } }
        } catch (_: Exception) {}
    }

    /** Görünen bildirimlerden ([active], bildirim numarası) açık işe ([openNids]) ait olmayanlar. */
    fun stale(active: List<Int>, openNids: Set<Int>): List<Int> = active.filter { it !in openNids }

    /** İşin bildirim numarası (testler ve [sync] için). */
    fun notifId(jobId: Long): Int = nid(jobId)
}
