package com.hakan.tagasistan

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** GitHub'daki "son-surum" yayınından uygulama içi güncelleme. */
object Updater {
    private const val BASE = "https://github.com/sygnhakan-maker/tag-asistan/releases/download/son-surum/"

    data class Info(val code: Int, val name: String)

    fun currentCode(ctx: Context): Int = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION") pi.versionCode
    } catch (_: Exception) { 0 }

    /**
     * Ağ işlemi: arka planda çağır. Yeni sürüm yoksa null.
     * [quiet]: hata kayda yazılmaz (30 dk'lık arka plan kontrolü kaydı doldurmasın, [UpdateWatch]).
     */
    fun check(ctx: Context, quiet: Boolean = false): Info? = try {
        val o = JSONObject(get(BASE + "version.json").decodeToString())
        val info = Info(o.optInt("versionCode"), o.optString("versionName"))
        if (info.code > currentCode(ctx)) info else null
    } catch (e: Exception) {
        if (!quiet) Recorder.log(ctx, "GÜNCELLEME", "Kontrol edilemedi: ${e.message}")
        null
    }

    /** Ağ işlemi: APK'yı indirir. */
    fun download(ctx: Context): File? {
        // Yeni sürüm yayınlanırken dosya birkaç saniyeliğine yerinde olmaz (13.12 22:03 kaydı: HTTP 404):
        // hemen vazgeçilmez, aralıklı olarak yeniden denenir.
        var last = ""
        for (attempt in 1..4) {
            try {
                val f = File(ctx.cacheDir, "TagAsistan_guncelleme.apk")
                f.writeBytes(get(BASE + "TagAsistan.apk"))
                if (attempt > 1) Recorder.log(ctx, "GÜNCELLEME", "İndirildi ($attempt. denemede)")
                return f
            } catch (e: Exception) {
                last = e.message ?: "?"
                if (attempt < 4) try { Thread.sleep(8000) } catch (_: InterruptedException) { break }
            }
        }
        Recorder.log(ctx, "GÜNCELLEME", "İndirilemedi: $last")
        return null
    }

    /**
     * Kurulum ekranını açar. 18.12 kaydı: iş / teklif sürerken açılmaz ([UpdateGuard]); dosya [pendingApk] olarak
     * bekler, iş bitince uygulama açıldığında kurulur. Açıldıysa true.
     */
    fun install(ctx: Context, apk: File): Boolean {
        val why = UpdateGuard.whyNow(ctx)
        if (why != null) {
            pendingApk = apk
            Recorder.log(ctx, "GÜNCELLEME", "Kurulum ertelendi: $why")
            return false
        }
        val uri = ShareProvider.uriFor(apk)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(i)
        return true
    }

    // ------------------------------------------------------------ Samsung Otomatik Engelleyici
    // Açıkken mağaza dışı kurulumu engelliyor ve kapatılsa da bir süre sonra kendini açıyor.
    // Akış: indir → ayara götür → kullanıcı kapatınca (erişilebilirlik görür) ya da geri dönünce kur.

    @Volatile var pendingApk: File? = null
    @Volatile private var waitBlockerUntil = 0L

    const val ACTION_INSTALL = "com.hakan.tagasistan.KUR"

    fun isSamsung(): Boolean = Build.MANUFACTURER.equals("samsung", true)

    fun waitingForBlocker(): Boolean = pendingApk != null && System.currentTimeMillis() < waitBlockerUntil

    /** Otomatik Engelleyici ayarını açar ve kapatılmasını beklemeye başlar. */
    fun openAutoBlocker(ctx: Context, apk: File) {
        pendingApk = apk
        waitBlockerUntil = System.currentTimeMillis() + 5 * 60_000
        val candidates = listOf(
            Intent("com.samsung.android.settings.action.AUTO_BLOCKER"),
            Intent("com.samsung.android.settings.AUTO_BLOCKER_SETTINGS"),
            Intent(Settings.ACTION_SECURITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (i in candidates) {
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Recorder.log(ctx, "GÜNCELLEME", "Otomatik Engelleyici için açıldı: ${i.action}")
                return
            } catch (_: Exception) {
            }
        }
    }

    /** Erişilebilirlik servisi anahtarın kapandığını gördü: kuruluma geç. */
    fun blockerOff(ctx: Context) {
        if (!waitingForBlocker()) return
        waitBlockerUntil = 0L
        Recorder.log(ctx, "GÜNCELLEME", "Otomatik Engelleyici kapalı görüldü, kurulum başlıyor")
        ctx.startActivity(Intent(ctx, MainActivity::class.java).setAction(ACTION_INSTALL)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    /** Bekleyen indirilmiş güncelleme varsa kurar. */
    fun installPending(ctx: Context): Boolean {
        val f = pendingApk ?: return false
        pendingApk = null
        waitBlockerUntil = 0L
        if (!f.exists()) return false
        return install(ctx, f)   // iş sürüyorsa dosya yeniden beklemeye alınır
    }

    private fun get(url: String): ByteArray {
        var u = URL(url)
        repeat(5) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000; readTimeout = 60_000
            }
            val code = c.responseCode
            if (code in 300..399) {
                u = URL(u, c.getHeaderField("Location")); c.disconnect(); return@repeat
            }
            if (code != 200) throw Exception("HTTP $code")
            return c.inputStream.use { it.readBytes() }
        }
        throw Exception("Çok fazla yönlendirme")
    }
}
