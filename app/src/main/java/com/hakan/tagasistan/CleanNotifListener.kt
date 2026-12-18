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
        bank(s)
        whatsApp(s)
        val hook = onMartiMessage ?: return
        try {
            val marti = Prefs(this).matchesPackage(s.packageName)
            val ex = s.notification?.extras ?: return
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            // v0.9.67: perde açıkken de görünsün diye bildirim perdeye verilir (içerik kayda yazılmaz)
            if (!marti) {
                val big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
                if (CoverNotices.accepts(s.packageName, title, text, s.isOngoing,
                        s.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0, own = s.packageName == packageName,
                        marti = false, maps = s.packageName == "com.google.android.apps.maps",
                        media = CoverNotices.isMedia(s.notification.category, ex.getString(Notification.EXTRA_TEMPLATE),
                            ex.containsKey(Notification.EXTRA_MEDIA_SESSION))))
                    // 17.12 kaydı: perdeye konan bildirim denetlenebilsin diye kayda yalnız paket adı yazılır
                    if (CoverNotices.post(s.packageName, title, big.ifBlank { text }, System.currentTimeMillis()))
                        Recorder.log(this, "PERDE", "Bildirim perdeye alındı: ${s.packageName} (bildirim erişimi)")
                return
            }
            if (s.isOngoing) return
            // 18.12 kaydı: Martı arkadayken teklif kaçtı; talep bildiriminin erişilebilirlik olayı gelmezse buradan da
            // servise verilir (yalnız yeni gönderim; "açık tut" hatırlatması talep değildir). Kayda burada yazılmaz.
            if (RequestNotif.isRequest(title, text) && !MartiScreen.isKeepOpenNotice(title, text)) {
                val nn = s.notification
                if (gate.fresh(s.key, title, text, nn.`when`, nn.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0))
                    onMartiRequest?.invoke(title, text, nn.contentIntent)
                return
            }
            // 16.12 kaydı (inceleme): sessiz yeniden yayın (güncelleme, otomatik gruplama, erteleme) eski mesajı yeniden
            // getiriyordu; yalnız yeni gönderim servise verilir ([MsgNotif.ListenerGate])
            val n = s.notification
            if (MsgNotif.isMessage(title, text) &&
                gate.fresh(s.key, title, text, n.`when`, n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)) hook(title, text)
        } catch (_: Exception) {}
    }
    /**
     * 18.12 kaydı: banka bildirimi yalnız erişilebilirlik olayından okunuyordu; art arda gelen bildirimlerden biri
     * yutulabiliyor ve erişilebilirlik servisi bağlı değilken hiç okunmuyordu. Buradan da aynı işleyiciye ([BankInbox])
     * verilir (aynı bildirim iki yoldan gelirse tek kez işlenir); söz, servis bağlıysa ona bırakılır ([onBankMessage]).
     */
    private fun bank(s: StatusBarNotification) {
        try {
            if (s.packageName == packageName || !Recorder.isBankLike(s.packageName) || s.isOngoing) return
            val n = s.notification ?: return
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
            val ex = n.extras ?: return
            fun f(k: String) = ex.getCharSequence(k)?.toString() ?: ""
            val msg = BankInbox.handle(this, s.packageName, f(Notification.EXTRA_TITLE), f(Notification.EXTRA_TEXT),
                f(Notification.EXTRA_BIG_TEXT), f(Notification.EXTRA_SUB_TEXT), n.`when`, " (bildirim erişimi)") ?: return
            onBankMessage?.invoke(msg)
        } catch (_: Exception) {}
    }

    /**
     * v0.9.87 durak modu: kâtibin / yolcunun WhatsApp bildirimi erişilebilirlik olayıyla gelmezse buradan da servise
     * verilir (yalnız durak modunda, yalnız yeni gönderim). Servis aynı mesajı iki yoldan gelse de bir kez işler
     * (kâtip / yolcu numarası + metin ve [Durak.duplicate]); durak dışı WhatsApp mesajları buradan hiçbir yere gitmez.
     */
    private fun whatsApp(s: StatusBarNotification) {
        val hook = onWhatsApp ?: return
        try {
            if (s.packageName !in CallGuard.WHATSAPP_PACKAGES || s.isOngoing) return
            val n = s.notification ?: return
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
            if (!Prefs(this).durakMode) return
            val ex = n.extras ?: return
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            if (!gate.fresh(s.key, title, text, n.`when`, n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)) return
            hook(s.packageName, n)
        } catch (_: Exception) {}
    }

    /** Bildirim telefonda kapandıysa (okundu, silindi) perdedeki kartı da kalkar. */
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val s = sbn ?: return
        try {
            val title = s.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            CoverNotices.remove(CoverNotices.idOf(s.packageName, title))
        } catch (_: Exception) {}
    }

    companion object {
        @Volatile private var live: CleanNotifListener? = null
        private val gate = MsgNotif.ListenerGate()

        /** Erişilebilirlik servisi bağlıyken: Martı mesaj bildirimi (başlık, metin). Ana iş parçacığına servis taşır. */
        @Volatile var onMartiMessage: ((String, String) -> Unit)? = null

        /** Erişilebilirlik servisi bağlıyken: dinleyicinin yakaladığı banka hareketinin sözü (servis söyler, araca yazar). */
        @Volatile var onBankMessage: ((String) -> Unit)? = null

        /** Erişilebilirlik servisi bağlıyken: Martı'nın talep bildirimi (başlık, metin, açma bağlantısı). */
        @Volatile var onMartiRequest: ((String, String, android.app.PendingIntent?) -> Unit)? = null

        /** v0.9.87 durak modu: erişilebilirlik servisi bağlıyken WhatsApp bildirimi (paket, bildirim; yanıtla eylemi içinde). */
        @Volatile var onWhatsApp: ((String, Notification) -> Unit)? = null

        /**
         * [pkg] paketinin süren (ongoing) bildirimi var mı; dinleyici bağlı değilse null (bilinmiyor). Haritalar
         * navigasyon sürerken kalıcı bildirim gösterir ([OldRoute], [BackOffer]). İçerik okunmaz.
         */
        fun ongoing(pkg: String): Boolean? {
            val l = live ?: return null
            return try { l.activeNotifications?.any { it.packageName == pkg && it.isOngoing } ?: false } catch (_: Exception) { null }
        }

        /**
         * v0.9.88: çekmecede duran WhatsApp bildirimleri (başlık, bildirim); kâtibe "boşum" bildiriminin yanıtla eylemi
         * için. Dinleyici bağlı değilse null. Özet (grup) bildirimleri ve süren aramalar atlanır. Kayda yazılmaz.
         */
        fun whatsAppActive(): List<Pair<String, Notification>>? {
            val l = live ?: return null
            return try {
                l.activeNotifications?.filter { s ->
                    s.packageName in CallGuard.WHATSAPP_PACKAGES && !s.isOngoing &&
                        s.notification != null && s.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
                }?.map { s ->
                    (s.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "") to s.notification
                } ?: emptyList()
            } catch (_: Exception) { null }
        }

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
                CoverNotices.clear()
                n
            } catch (_: Exception) { null }
        }
    }
}
