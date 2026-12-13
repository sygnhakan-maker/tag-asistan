package com.hakan.tagasistan

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.car.app.notification.CarAppExtender
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat

/**
 * Android Auto ekranındaki kısa kartlar. Android Auto, telefondan gelen bildirimlerden yalnız
 * "mesaj" biçimindekileri (cevapla + okundu işaretli) araç ekranında gösterir; kartlar bu yüzden
 * "TAG Asistan" adlı birinden gelen mesaj gibi hazırlanır. Haritalar ve müzik açıkken üstte belirir.
 *
 * Yalnız telefon araca bağlıyken ([Car.connected]) gönderilir; telefonda ayrıca kalabalık yapmaz.
 */
object CarNotify {
    private const val CHANNEL = "arac"
    const val ID_TEST = 501
    const val ID_PAY = 502
    const val ID_JOB = 503
    const val ID_CHAT = 504

    const val ACTION_REPLY = "com.hakan.tagasistan.ARAC_CEVAP"
    const val ACTION_READ = "com.hakan.tagasistan.ARAC_OKUNDU"
    const val KEY_REPLY = "cevap"
    const val EXTRA_ID = "id"

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Araç ekranı", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Android Auto'da görünen kısa kartlar (ödeme, iş, yolcu mesajı)"
        })
    }

    /**
     * Araç ekranına kart gönderir. [important] = öne çıksın (sesli uyarı + üstte belirme);
     * değilse aynı kart sessizce güncellenir. [force]: araç bağlı görünmese de gönder (deneme düğmesi).
     */
    fun post(ctx: Context, id: Int, text: String, important: Boolean = false, force: Boolean = false) {
        if (!force && Car.connected != true) return
        try {
            channel(ctx)
            val app = ctx.applicationContext
            val me = Person.Builder().setName("Sen").setKey("sen").build()
            val asistan = Person.Builder().setName("TAG Asistan").setKey("tag")
                .setIcon(IconCompat.createWithResource(app, R.drawable.ic_launcher)).build()
            val style = NotificationCompat.MessagingStyle(me)
                .addMessage(text, System.currentTimeMillis(), asistan)

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val replyPi = PendingIntent.getBroadcast(app, id * 10 + 1,
                Intent(app, CarNotifyReceiver::class.java).setAction(ACTION_REPLY).putExtra(EXTRA_ID, id), flags)
            val readPi = PendingIntent.getBroadcast(app, id * 10 + 2,
                Intent(app, CarNotifyReceiver::class.java).setAction(ACTION_READ).putExtra(EXTRA_ID, id), flags)
            val icon = android.R.drawable.ic_menu_send
            val reply = NotificationCompat.Action.Builder(icon, "Cevap ver", replyPi)
                .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Cevap").build())
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false).build()
            val read = NotificationCompat.Action.Builder(icon, "Okundu", readPi)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .setShowsUserInterface(false).build()
            val open = PendingIntent.getActivity(app, id, Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

            val n = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setStyle(style)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(open)
                .addAction(reply)
                .addInvisibleAction(read)
                .setAutoCancel(true)
                .setOnlyAlertOnce(!important)
                .setPriority(if (important) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
                // Android Auto, araç uygulamalarının bildirimlerini yalnız CarAppExtender ile uzatılmışsa araç ekranına koyar.
                .extend(CarAppExtender.Builder()
                    .setImportance(if (important) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW)
                    .setContentTitle("TAG Asistan")
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.ic_menu_compass)
                    .setContentIntent(open)
                    .build())
                .build()
            NotificationManagerCompat.from(app).notify(id, n)
        } catch (e: SecurityException) {
            Recorder.log(ctx, "ARAÇ", "Bildirim izni yok: ${e.message}")
        } catch (e: Exception) {
            Recorder.log(ctx, "ARAÇ", "Araç kartı gönderilemedi: ${e.message}")
        }
    }

    fun cancel(ctx: Context, id: Int) {
        try { NotificationManagerCompat.from(ctx).cancel(id) } catch (_: Exception) {}
    }
}

/** Araç kartındaki "Cevap ver" / "Okundu". Aşama 0: cevap yalnız kayda yazılır. */
class CarNotifyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra(CarNotify.EXTRA_ID, 0)
        when (intent.action) {
            CarNotify.ACTION_REPLY -> {
                val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CarNotify.KEY_REPLY)?.toString() ?: ""
                Recorder.log(ctx, "ARAÇ", "Araç ekranından cevap (kart $id): $reply")
                CarNotify.cancel(ctx, id)
            }
            CarNotify.ACTION_READ -> CarNotify.cancel(ctx, id)
        }
    }
}
