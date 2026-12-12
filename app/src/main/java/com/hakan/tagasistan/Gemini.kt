package com.hakan.tagasistan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Google Gemini (yapay zekâ) istemcisi. Anahtar Ayarlar'dan girilir (aistudio.google.com → Get API key).
 * Yolcunun adı ve numarası gönderilmez; sadece mesaj metni ve kısa durum bilgisi gider.
 */
object Gemini {
    private val io = Executors.newSingleThreadExecutor()

    fun ready(p: Prefs) = p.geminiKey.isNotBlank()

    /** [prompt]a cevap metnini [done]'a verir (hata olursa null). [done] arka planda çağrılır. */
    fun ask(ctx: Context, p: Prefs, system: String, prompt: String, json: Boolean = false, done: (String?) -> Unit) {
        val key = p.geminiKey.trim()
        if (key.isBlank()) { done(null); return }
        val model = p.geminiModel.trim().ifBlank { "gemini-flash-latest" }
        io.execute {
            var conn: HttpURLConnection? = null
            try {
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                    .put("generationConfig", JSONObject().put("temperature", 0.4).put("maxOutputTokens", 600)
                        .apply { if (json) put("responseMimeType", "application/json") })
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000; readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("x-goog-api-key", key)
                }
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code !in 200..299) {
                    Recorder.log(ctx, "YZ", "Gemini hata $code: ${text.take(200)}")
                    done(null); return@execute
                }
                val out = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                    ?.let { parts -> (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text") ?: "" } }
                done(out?.trim()?.ifBlank { null })
            } catch (e: Exception) {
                Recorder.log(ctx, "YZ", "Gemini'ye ulaşılamadı: ${e.message}")
                done(null)
            } finally {
                conn?.disconnect()
            }
        }
    }

    const val PASSENGER_SYSTEM =
        "Sen İstanbul'da çalışan bir Martı TAG sürücüsünün asistanısın. Sürücü araç kullanıyor. " +
        "Yolcunun Martı sohbetinden yazdığı mesaja sürücü adına çok kısa (en çok 90 karakter), kibar, Türkçe bir cevap yaz. " +
        "Plaka, araç rengi/modeli, sürücünün adı ya da telefon numarası gibi bilgileri ASLA yazma. Söz veremeyeceğin şeyleri yazma. " +
        "Cevap gerekmiyorsa reply boş olsun. Yolcu bulunduğu yeri tarif ediyorsa place alanına haritada aranabilecek kısa bir yer adı yaz, yoksa boş bırak. " +
        "Sadece şu JSON'u döndür: {\"reply\":\"...\",\"place\":\"...\",\"summary\":\"sürücüye sesli okunacak 1 kısa cümle\"}"

    const val REPORT_SYSTEM =
        "Sen bir Martı TAG sürücüsünün koçusun. Rapordaki rakamlara bakıp Türkçe, en çok 6 madde halinde kısa ve uygulanabilir yorum yap: " +
        "kârlılık, boş km, saat başı kazanç, hangi işler iyi/kötüydü, bir sonraki vardiya için 2 somut öneri. Uydurma rakam kullanma."
}
