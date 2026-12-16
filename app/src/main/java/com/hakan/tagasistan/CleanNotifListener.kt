package com.hakan.tagasistan

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Bildirim erişimi: YALNIZ hızlı temizlikte silinebilir bildirimleri silmek için ([cancelAll]).
 * Bildirim OKUMA yolu değişmedi: teklif / mesaj / ödeme bildirimleri eskisi gibi erişilebilirlik olayından
 * ([MartiAccessibilityService.handleNotification]) işlenir. Burada hiçbir bildirim okunmaz, işlenmez, kayda yazılmaz
 * (aksi halde mesaj ve teklif iki kez işlenirdi).
 * Erişim isteğe bağlıdır (Ayarlar > Kurulum); yoksa temizliğin bildirim silme adımı atlanır.
 */
class CleanNotifListener : NotificationListenerService() {
    override fun onListenerConnected() { live = this }
    override fun onListenerDisconnected() { if (live === this) live = null }
    override fun onDestroy() { if (live === this) live = null; super.onDestroy() }
    // Bilerek boş: okuma yolu erişilebilirlik servisindedir
    override fun onNotificationPosted(sbn: StatusBarNotification?) {}
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {}

    companion object {
        @Volatile private var live: CleanNotifListener? = null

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
