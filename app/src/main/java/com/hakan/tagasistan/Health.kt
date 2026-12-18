package com.hakan.tagasistan

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * v0.9.85 "Sağlık" (taslak çerçeve 9b): asistanın çalışması için gereken izin ve sistem ayarlarının denetimi.
 * [items] saftır (birim testli): sorunlular üstte. [read] cihazdan okur, [open] ilgili sistem ayarını açar.
 * Başka uygulamanın (Martı) izinleri okunamaz: yalnız pil muafiyeti sorulabilir; "üstte gösterme" için elle denetim
 * bağlantısı verilir. Martı satırları bilgilendirmedir, sorun sayısına girmez.
 */
object Health {
    enum class State { OK, BAD, INFO }

    const val ACCESS = "erisim"
    const val NOTIF_ACCESS = "bildirimErisimi"
    const val OVERLAY = "ustte"
    const val BATTERY = "pil"
    const val LOCATION = "konum"
    const val NOTIFY = "bildirim"
    const val MARTI_BATTERY = "martiPil"
    const val MARTI_OVERLAY = "martiUstte"

    /**
     * [action]: sorunluysa düğme yazısı ("Aç", "Kaldır"); [risk]: düzelmezse ne olur (özet cümlesi için);
     * [marti]: Martı'ya ait bilgilendirme satırı.
     */
    data class Item(
        val key: String, val title: String, val state: State, val detail: String,
        val action: String? = null, val risk: String = "", val marti: Boolean = false,
    )

    /**
     * [accessBound] / [notifBound]: servis ayarda açık olduğu hâlde sisteme bağlı mı. [martiBatteryFree]: Martı pil
     * kısıtından muaf mı (okunamadıysa null).
     */
    data class Input(
        val accessOn: Boolean, val accessBound: Boolean,
        val notifOn: Boolean, val notifBound: Boolean,
        val overlay: Boolean, val batteryFree: Boolean,
        val fineLocation: Boolean, val coarseLocation: Boolean, val backgroundLocation: Boolean,
        val canNotify: Boolean,
        val martiInstalled: Boolean, val martiBatteryFree: Boolean?,
    )

    fun items(i: Input): List<Item> {
        val own = listOf(
            when {
                !i.accessOn -> Item(ACCESS, "Erişilebilirlik servisi", State.BAD, "Kapalı · teklif okunamıyor", "Aç", "teklifler okunmaz")
                !i.accessBound -> Item(ACCESS, "Erişilebilirlik servisi", State.BAD, "Açık ama çalışmıyor · kapatıp aç", "Aç", "teklifler okunmaz")
                else -> Item(ACCESS, "Erişilebilirlik servisi", State.OK, "Teklif okuma · bağlı")
            },
            when {
                !i.notifOn -> Item(NOTIF_ACCESS, "Bildirim erişimi", State.BAD, "Kapalı · bakiye okunamıyor", "Aç", "bakiye okunmaz")
                !i.notifBound -> Item(NOTIF_ACCESS, "Bildirim erişimi", State.BAD, "Açık ama bağlı değil · kapatıp aç", "Aç", "bakiye okunmaz")
                else -> Item(NOTIF_ACCESS, "Bildirim erişimi", State.OK, "Banka bakiyesi ve talep yedeği için")
            },
            if (i.overlay) Item(OVERLAY, "Üstte gösterme", State.OK, "Perde ve baloncuk için")
            else Item(OVERLAY, "Üstte gösterme", State.BAD, "Kapalı · perde ve baloncuk açılmaz", "Aç", "perde açılmaz"),
            if (i.batteryFree) Item(BATTERY, "Pil kısıtı", State.OK, "Kısıtsız · arka planda çalışır")
            else Item(BATTERY, "Pil kısıtı", State.BAD, "Kısıtlı · arka planda durabilir", "Kaldır", "asistan arka planda kapanabilir"),
            when {
                i.fineLocation -> Item(LOCATION, "Konum", State.OK, (if (i.backgroundLocation) "Her zaman" else "Uygulama kullanılırken") + " · hassas")
                i.coarseLocation -> Item(LOCATION, "Konum", State.BAD, "Yaklaşık · hassas konum kapalı", "Aç", "km doğru sayılmaz")
                else -> Item(LOCATION, "Konum", State.BAD, "Kapalı · km sayılamıyor", "Ver", "km sayılmaz")
            },
            if (i.canNotify) Item(NOTIFY, "Bildirim gönderme", State.OK, "Uyarılar ve araç ekranı kartları")
            else Item(NOTIFY, "Bildirim gönderme", State.BAD, "Kapalı · uyarılar görünmez", "Aç", "uyarılar görünmez"),
        )
        val marti = if (!i.martiInstalled) listOf(
            Item(MARTI_BATTERY, "Martı", State.INFO, "Bulunamadı · gizli ya da başka profilde olabilir", marti = true),
        ) else listOf(
            when (i.martiBatteryFree) {
                true -> Item(MARTI_BATTERY, "Martı · pil kısıtı", State.OK, "Kısıtsız · arka planda teklif alır", marti = true)
                false -> Item(MARTI_BATTERY, "Martı · pil kısıtı", State.INFO, "Kısıtlı görünüyor · arka planda teklif kaçabilir", "Denetle", marti = true)
                null -> Item(MARTI_BATTERY, "Martı · pil kısıtı", State.INFO, "Okunamadı · elle denetle: Pil → Kısıtlamasız", "Denetle", marti = true)
            },
            Item(MARTI_OVERLAY, "Martı · üstte gösterme", State.INFO,
                "Okunamaz · elle denetle: \"Üstte görün\" açık olmalı", "Denetle", marti = true),
        )
        // Sorunlular üstte; sırayı bozmadan (kararlı sıralama)
        return own.sortedBy { if (it.state == State.BAD) 0 else 1 } + marti
    }

    fun problems(items: List<Item>): Int = items.count { it.state == State.BAD }

    /** Özet kutusu: (başlık, açıklama). */
    fun headline(items: List<Item>): Pair<String, String> {
        val bad = items.filter { it.state == State.BAD }
        if (bad.isEmpty()) return "Her şey yolunda" to "İzinler tam; asistan arka planda çalışabilir."
        val risks = bad.map { it.risk }.filter { it.isNotBlank() }.distinct()
        val tail = when (risks.size) {
            0 -> "Düzeltmek için satıra dokun."
            1 -> "Düzelmezse ${risks[0]}."
            else -> "Düzelmezse ${risks.dropLast(1).joinToString(", ")} ve ${risks.last()}."
        }
        return "sorun var" to tail
    }

    /** Ana ekrandaki küçük uyarı (sorun yoksa null). */
    fun homeNote(items: List<Item>): String? {
        val bad = items.filter { it.state == State.BAD }
        return when (bad.size) {
            0 -> null
            1 -> "Sağlık · 1 sorun: ${bad[0].title}"
            else -> "Sağlık · ${bad.size} sorun: ${bad[0].title} ve ${bad.size - 1} başka"
        }
    }

    // ------------------------------------------------------------ cihaz

    fun read(ctx: Context): Input {
        fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val accessOn = try {
            val me = ComponentName(ctx, MartiAccessibilityService::class.java).flattenToString()
            (Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
                .split(':').any { it.equals(me, ignoreCase = true) }
        } catch (_: Exception) { false }
        val marti = Prefs(ctx).martiPackage
        val martiInstalled = try { ctx.packageManager.getPackageInfo(marti, 0); true } catch (_: Exception) { false }
        return Input(
            accessOn, MartiAccessibilityService.instance != null,
            CleanNotifListener.enabled(ctx), CleanNotifListener.ready(ctx),
            try { Settings.canDrawOverlays(ctx) } catch (_: Exception) { false },
            try { pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true } catch (_: Exception) { false },
            has(Manifest.permission.ACCESS_FINE_LOCATION), has(Manifest.permission.ACCESS_COARSE_LOCATION),
            Build.VERSION.SDK_INT >= 29 && has(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            try {
                (Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS)) &&
                    ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
            } catch (_: Exception) { false },
            martiInstalled,
            if (!martiInstalled) null else try { pm?.isIgnoringBatteryOptimizations(marti) } catch (_: Exception) { null },
        )
    }

    /** Satırın sistem ayarını açar; açılamazsa uygulama bilgisine düşer. Açıldıysa true. */
    fun open(act: Activity, key: String): Boolean {
        val me = Uri.parse("package:${act.packageName}")
        val marti = Uri.parse("package:${Prefs(act).martiPackage}")
        val tries: List<Intent> = when (key) {
            ACCESS -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            NOTIF_ACCESS -> listOf(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            OVERLAY -> listOf(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, me))
            BATTERY -> listOf(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            NOTIFY -> listOf(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName))
            MARTI_OVERLAY -> listOf(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, marti),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, marti))
            MARTI_BATTERY -> listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, marti))
            else -> emptyList()
        } + Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me)
        for (i in tries) try { act.startActivity(i); return true } catch (_: Exception) {}
        return false
    }

    /** Ayar ekranında ne yapılacağını söyleyen kısa ipucu (yoksa null). */
    fun hint(key: String): String? = when (key) {
        ACCESS -> "Yüklü uygulamalar → Co-Pilot → Aç"
        NOTIF_ACCESS -> "Co-Pilot - hızlı temizlik → Aç"
        LOCATION -> "İzinler → Konum → hassas konumu aç"
        MARTI_BATTERY -> "Pil → Kısıtlamasız"
        MARTI_OVERLAY -> "Martı → izin ver"
        else -> null
    }
}
