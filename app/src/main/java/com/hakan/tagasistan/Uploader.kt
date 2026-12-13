package com.hakan.tagasistan

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Kayıt zip'ini gizli bir GitHub deposuna yükler (Ayarlar > Kayıtlar).
 * Anahtar sadece telefonda durur; kayda ve zip'e yazılmaz.
 */
object Uploader {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun ready(p: Prefs) = p.uploadToken.isNotBlank() && p.uploadRepo.matches(Regex("""[\w.-]+/[\w.-]+"""))

    /** Zip oluşturup yükler. [done]: (başarılı mı, kısa açıklama) ana iş parçacığında çağrılır. */
    fun upload(ctx: Context, done: (Boolean, String) -> Unit = { _, _ -> }) {
        val app = ctx.applicationContext
        val p = Prefs(app)
        if (!ready(p)) { done(false, "Önce depo adını ve anahtarı gir"); return }
        io.execute {
            val (ok, msg) = try {
                val zip = Recorder.exportZip(app) ?: throw IllegalStateException("zip oluşturulamadı")
                if (zip.length() > 40L * 1024 * 1024) throw IllegalStateException("kayıt çok büyük (${zip.length() / 1048576} MB); önce kayıtları temizle")
                val body = JSONObject()
                    .put("message", "Kayıt ${zip.name}")
                    .put("content", Base64.encodeToString(zip.readBytes(), Base64.NO_WRAP))
                    .toString().toByteArray()
                val c = URL("https://api.github.com/repos/${p.uploadRepo}/contents/kayit/${zip.name}").openConnection() as HttpURLConnection
                c.requestMethod = "PUT"
                c.connectTimeout = 15_000; c.readTimeout = 60_000
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer ${p.uploadToken}")
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
                val code = c.responseCode
                c.disconnect()
                when (code) {
                    200, 201 -> true to "Gönderildi: ${zip.name}"
                    401 -> false to "Anahtar geçersiz ya da süresi dolmuş (401)"
                    403 -> false to "Anahtarın bu depoya yazma izni yok (403)"
                    404 -> false to "Depo bulunamadı ya da anahtar bu depoyu görmüyor (404)"
                    422 -> false to "Aynı adlı kayıt zaten var, bir dakika sonra tekrar dene (422)"
                    else -> false to "GitHub hatası ($code)"
                }
            } catch (e: Exception) {
                false to "Gönderilemedi: ${e.message ?: e.javaClass.simpleName}"
            }
            Recorder.log(app, "KAYIT", if (ok) msg else "Yükleme başarısız · $msg")
            main.post { done(ok, msg) }
        }
    }
}
