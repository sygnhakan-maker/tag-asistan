package com.hakan.tagasistan

import android.content.Context
import android.content.Intent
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

    /** Ağ işlemi: arka planda çağır. Yeni sürüm yoksa null. */
    fun check(ctx: Context): Info? = try {
        val o = JSONObject(get(BASE + "version.json").decodeToString())
        val info = Info(o.optInt("versionCode"), o.optString("versionName"))
        if (info.code > currentCode(ctx)) info else null
    } catch (e: Exception) {
        Recorder.log(ctx, "GÜNCELLEME", "Kontrol edilemedi: ${e.message}")
        null
    }

    /** Ağ işlemi: APK'yı indirir. */
    fun download(ctx: Context): File? = try {
        val f = File(ctx.cacheDir, "TagAsistan_guncelleme.apk")
        f.writeBytes(get(BASE + "TagAsistan.apk"))
        f
    } catch (e: Exception) {
        Recorder.log(ctx, "GÜNCELLEME", "İndirilemedi: ${e.message}")
        null
    }

    fun install(ctx: Context, apk: File) {
        val uri = ShareProvider.uriFor(apk)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(i)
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
