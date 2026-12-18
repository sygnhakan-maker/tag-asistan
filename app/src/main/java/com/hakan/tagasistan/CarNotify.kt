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
 * Android Auto ekranındaki kısa kartlar: yeni teklif, yolcunun mesajı, gelen ödeme (ve yolcu iptali).
 *
 * v0.9.26: olay başına TEK bildirim gider (eskiden mesaj biçimi + araç biçimi diye iki ayrı bildirimdi) ve
 * [LIFE_MS] sonra kendiliğinden silinir. Eskiden kartlar silinmediği için Android Auto'nun mesaj kutusunda birikiyor,
 * sonradan toplu ve bayat halde yeniden çıkıyordu. Aynı türün yeni kartı eskisinin yerine geçer.
 * Bildirim hem mesaj biçimini hem araç uygulaması uzantısını taşır: Android Auto hangisini gösteriyorsa (telefona göre
 * değişiyor) kart yine çıkar.
 *
 * Yalnız telefon araca bağlıyken ([Car.connected]) gönderilir; telefonda ayrıca kalabalık yapmaz.
 */
object CarNotify {
    // Telefonun bildirim sesi çalmaz (Co-Pilot'un kendi sesleri ayrıca çalar); önem yüksek, araç ekranında üstte belirir.
    private const val CHANNEL = "arac_sessiz"
    private const val OLD_CHANNEL = "arac"
    /** Kartın araç ekranında kaldığı süre. */
    const val LIFE_MS = 8000L

    const val ID_TEST = 501
    const val ID_PAY = 502
    const val ID_JOB = 503
    const val ID_CHAT = 504
    /** 18.12 kaydı: reddedilen arama kartı (teklif / iş kartının üstüne yazmasın diye ayrı). */
    const val ID_CALL = 505
    /** v0.9.87 durak modu: kâtipten gelen iş, kâtibin / yolcunun mesajı. */
    const val ID_DURAK = 506

    const val ACTION_REPLY = "com.hakan.tagasistan.ARAC_CEVAP"
    const val ACTION_READ = "com.hakan.tagasistan.ARAC_OKUNDU"
    const val KEY_REPLY = "cevap"
    const val EXTRA_ID = "id"

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        try { nm.deleteNotificationChannel(OLD_CHANNEL) } catch (_: Exception) {}
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Araç ekranı", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Android Auto'da görünen kısa kartlar (teklif, yolcu mesajı, ödeme)"
            setSound(null, null)
        })
    }

    /**
     * Araç ekranına kart gönderir. [important] = öne çıksın (üstte belirme); değilse aynı kart sessizce güncellenir.
     * [force]: araç bağlı görünmese de gönder (deneme düğmesi).
     * [logText]: v0.9.87 durak modu: kayda yazılacak hâli (kart mesajdan alınmış yazı / ad taşıyorsa); null ise kartın yazısı.
     */
    fun post(ctx: Context, id: Int, text: String, important: Boolean = false, force: Boolean = false, logText: String? = null) {
        // Bağlantı okunamadıysa (null) da gönderilir: yalnız kesin bağlı değilken telefon kalabalık edilmez
        if (!force && Car.connected == false) return
        // v0.9.43 hızlı temizlik: uykuda (temizlik modu) araç kartı gönderilmez (deneme düğmesi hariç)
        if (!force && !Sleep.allowed(Sleep.Act.CAR_CARD, try { Prefs(ctx).sleeping } catch (_: Exception) { false })) {
            Recorder.log(ctx, "TEMİZLİK", "Uykuda araç kartı gönderilmedi")
            return
        }
        // v0.9.25 ve öncesinin ikinci (araç biçimi) bildirimi kalmışsa temizlenir
        try { NotificationManagerCompat.from(ctx).cancel(id + 100) } catch (_: Exception) {}
        send(ctx, id, text, important)
        Recorder.log(ctx, "ARAÇ", "Kart gönderildi (tek kart, ${LIFE_MS / 1000} sn, bağlantı: ${Car.label()}): ${logText ?: text}")
    }

    private fun send(ctx: Context, id: Int, text: String, important: Boolean) {
        try {
            channel(ctx)
            val app = ctx.applicationContext
            val me = Person.Builder().setName("Sen").setKey("sen").build()
            val asistan = Person.Builder().setName("Co-Pilot").setKey("tag")
                .setIcon(IconCompat.createWithResource(app, R.drawable.ic_launcher)).build()
            val style = NotificationCompat.MessagingStyle(me)
                .setGroupConversation(false)
                .addMessage(text, System.currentTimeMillis(), asistan)

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val replyPi = PendingIntent.getBroadcast(app, id * 10 + 1,
                Intent(app, CarNotifyReceiver::class.java).setAction(ACTION_REPLY).putExtra(EXTRA_ID, id), flags)
            val readPi = PendingIntent.getBroadcast(app, id * 10 + 2,
                Intent(app, CarNotifyReceiver::class.java).setAction(ACTION_READ).putExtra(EXTRA_ID, id), flags)
            val small = R.drawable.ic_launcher_mono
            val reply = NotificationCompat.Action.Builder(small, "Cevap ver", replyPi)
                .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Cevap").build())
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false).build()
            val read = NotificationCompat.Action.Builder(small, "Okundu", readPi)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .setShowsUserInterface(false).build()
            val open = PendingIntent.getActivity(app, id, Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

            val b = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(small)
                .setStyle(style)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(open)
                .addAction(reply)
                .addInvisibleAction(read)
                .setAutoCancel(true)
                .setWhen(System.currentTimeMillis())
                // Kart kısa ömürlüdür: süresi dolunca telefondan ve araç ekranından kalkar, birikmez
                .setTimeoutAfter(LIFE_MS)
                .setOnlyAlertOnce(!important)
                .setPriority(if (important) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
                .extend(CarAppExtender.Builder()
                    .setImportance(if (important) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW)
                    .setContentTitle("Co-Pilot")
                    .setContentText(text)
                    .setSmallIcon(small)
                    .setContentIntent(open)
                    .build())
            NotificationManagerCompat.from(app).notify(id, b.build())
        } catch (e: SecurityException) {
            Recorder.log(ctx, "ARAÇ", "Bildirim izni yok: ${e.message}")
        } catch (e: Exception) {
            Recorder.log(ctx, "ARAÇ", "Araç kartı gönderilemedi: ${e.message}")
        }
    }

    /** Hızlı temizlik: asistanın bütün araç kartları (eski ikinci biçim dahil) silinir. */
    fun cancelAll(ctx: Context) = listOf(ID_TEST, ID_PAY, ID_JOB, ID_CHAT, ID_CALL, ID_DURAK).forEach { cancel(ctx, it) }

    fun cancel(ctx: Context, id: Int) {
        try { NotificationManagerCompat.from(ctx).cancel(id); NotificationManagerCompat.from(ctx).cancel(id + 100) } catch (_: Exception) {}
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
