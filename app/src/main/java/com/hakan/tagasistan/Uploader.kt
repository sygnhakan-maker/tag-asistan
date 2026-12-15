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

    /**
     * Zip oluşturup yükler. [done]: (başarılı mı, kısa açıklama) ana iş parçacığında çağrılır.
     * [auto]: vardiya sonundaki otomatik gönderim; başarısız olursa ekranda kısa bir uyarı gösterilir.
     * Başarılı yüklemeden sonra telefondaki kayıt temizlenir (bir sonraki gönderim sadece yenileri taşır).
     * [quiet]: başarısızlıkta ekranda uyarı gösterilmez (geliştirici modunun 30 dk'lık yüklemesi, [DevMode]).
     */
    fun upload(ctx: Context, auto: Boolean = false, quiet: Boolean = false, done: (Boolean, String) -> Unit = { _, _ -> }) {
        val app = ctx.applicationContext
        val p = Prefs(app)
        if (!ready(p)) { done(false, "Önce depo adını ve anahtarı gir"); return }
        io.execute {
            val (ok, msg) = try {
                val zip = Recorder.exportZip(app, publicCopy = !auto) ?: throw IllegalStateException("zip oluşturulamadı")
                if (zip.length() > 40L * 1024 * 1024) throw IllegalStateException("kayıt çok büyük (${zip.length() / 1048576} MB); Ayarlar > Kayıtlar'dan kayıtları temizle")
                // Zip belleğe alınmaz, parça parça Base64'e çevrilip gönderilir (büyük kayıtta bellek taşmasın)
                val head = ("{\"message\":" + JSONObject.quote("Kayıt ${zip.name}") + ",\"content\":\"").toByteArray()
                val tail = "\"}".toByteArray()
                val b64Len = (zip.length() + 2) / 3 * 4
                val c = URL("https://api.github.com/repos/${p.uploadRepo}/contents/kayit/${zip.name}").openConnection() as HttpURLConnection
                c.requestMethod = "PUT"
                c.connectTimeout = 15_000; c.readTimeout = 60_000
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer ${p.uploadToken}")
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(head.size + b64Len + tail.size)
                c.outputStream.use { out ->
                    out.write(head)
                    zip.inputStream().use { input ->
                        val buf = ByteArray(3 * 16384)   // 3'ün katı: ara parçalarda dolgu (=) oluşmaz
                        while (true) {
                            var n = 0
                            while (n < buf.size) {
                                val r = input.read(buf, n, buf.size - n)
                                if (r < 0) break
                                n += r
                            }
                            if (n == 0) break
                            out.write(Base64.encode(buf, 0, n, Base64.NO_WRAP))
                            if (n < buf.size) break
                        }
                    }
                    out.write(tail)
                }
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
            } catch (e: Throwable) {
                false to "Gönderilemedi: ${e.message ?: e.javaClass.simpleName}"
            }
            if (ok) Recorder.clear(app)
            Recorder.log(app, "KAYIT", if (ok) "$msg · telefondaki kayıt temizlendi" else "Yükleme başarısız · $msg")
            main.post {
                if (auto && !ok && !quiet) try {
                    android.widget.Toast.makeText(app, "Kayıt gönderilemedi: $msg", android.widget.Toast.LENGTH_LONG).show()
                } catch (_: Exception) {}
                done(ok, msg)
            }
        }
    }
}
