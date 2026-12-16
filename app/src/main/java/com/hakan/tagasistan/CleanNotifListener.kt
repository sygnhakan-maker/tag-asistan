package com.hakan.tagasistan

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Bildirim erişimi: hızlı temizlikte silinebilir bildirimleri silmek için ([cancelAll]).
 * Teklif / ödeme bildirimleri eskisi gibi erişilebilirlik olayından ([MartiAccessibilityService.handleNotification])
 * işlenir. 16.12 kaydı (19:58 → 20:01): Martı'nın yolcu mesajı bildirimi (güncellemesi) erişilebilirlik olayı olarak
 * gelmedi, mesajlar ~3 dk sonra rozetten görüldü. Yalnız Martı'nın mesaj bildirimleri ([MsgNotif.isMessage]) servisteki
 * aynı işleyiciye ([onMartiMessage]) verilir; tekrar orada süzülür. Burada kayda bir şey yazılmaz.
 * Erişim isteğe bağlıdır (Ayarlar > Kurulum); yoksa temizliğin bildirim silme adımı atlanır.
 */
class CleanNotifListener : NotificationListenerService() {
    override fun onListenerConnected() {
        live = this
        // 16.12 kaydı (inceleme): bağlanınca çekmecedeki bildirimler "görüldü" sayılır; sonraki sessiz yeniden yayınları
        // yeni mesaj sanılmaz
        try {
            activeNotifications?.forEach { s ->
                val ex = s.notification?.extras ?: return@forEach
                gate.fresh(s.key, ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "",
                    ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "", s.notification.`when`, true)
            }
        } catch (_: Exception) {}
    }
    override fun onListenerDisconnected() { if (live === this) live = null }
    override fun onDestroy() { if (live === this) live = null; super.onDestroy() }
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val s = sbn ?: return
        val hook = onMartiMessage ?: return
        try {
            if (s.isOngoing || !Prefs(this).matchesPackage(s.packageName)) return
            val ex = s.notification?.extras ?: return
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            // 16.12 kaydı (inceleme): sessiz yeniden yayın (güncelleme, otomatik gruplama, erteleme) eski mesajı yeniden
            // getiriyordu; yalnız yeni gönderim servise verilir ([MsgNotif.ListenerGate])
            val n = s.notification
            if (MsgNotif.isMessage(title, text) &&
                gate.fresh(s.key, title, text, n.`when`, n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)) hook(title, text)
        } catch (_: Exception) {}
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {}

    companion object {
        @Volatile private var live: CleanNotifListener? = null
        private val gate = MsgNotif.ListenerGate()

        /** Erişilebilirlik servisi bağlıyken: Martı mesaj bildirimi (başlık, metin). Ana iş parçacığına servis taşır. */
        @Volatile var onMartiMessage: ((String, String) -> Unit)? = null

        /** Sürücü bildirim erişimini açmış mı (ayardan okunur). */
        fun enabled(ctx: Context): Boolean = try {
            val me = ComponentName(ctx, CleanNotifListener::class.java)
            val on = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: ""
            on.split(':').any { ComponentName.unflattenFromString(it) == me }
        } catch (_: Exception) { false }

        /** Erişim açık ve dinleyici bağlı. */
        fun ready(ctx: Context): Boolean = enabled(ctx) && live != null

        /**
         * Silinebilir bildirimlerin hepsini siler; silinen (silinebilir) bildirim sayısını döner, yapılamadıysa null.
         * Süren (ongoing) bildirimler — Martı'nın ve Haritalar'ın kalıcı bildirimi, çalan medya, süren arama — silinmez.
         */
        fun cancelAll(): Int? {
            val l = live ?: return null
            return try {
                val n = try { l.activeNotifications?.count { it.isClearable } ?: 0 } catch (_: Exception) { 0 }
                l.cancelAllNotifications()
                n
            } catch (_: Exception) { null }
        }
    }
}
