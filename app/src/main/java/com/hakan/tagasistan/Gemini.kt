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

    /** Ücretsiz katmandaki metin modelleri (Aralık 2026). İlk sıradaki günlük sınırı en yüksek olan. */
    val FREE_MODELS = listOf(
        "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-4-hydrogen",
    )

    /** Son hatanın okunur hali ("Anahtar geçersiz", "Model bulunamadı", "Günlük sınır doldu" ...). */
    @Volatile var lastError: String = ""
    /** Son başarılı cevabı veren model. */
    @Volatile var lastModel: String = ""

    private fun explain(code: Int, body: String): String {
        val msg = try { JSONObject(body).optJSONObject("error")?.optString("message") ?: "" } catch (_: Exception) { "" }
        val head = when {
            code == 400 && (msg.contains("API key", true) || msg.contains("API_KEY", true)) -> "Anahtar geçersiz"
            code == 401 || code == 403 -> "Anahtar yetkisiz ya da bu bölgede kapalı"
            code == 404 -> "Model bulunamadı"
            code == 429 -> "Sınır doldu (dakikalık/günlük)"
            code >= 500 -> "Google tarafında geçici hata"
            else -> "Hata $code"
        }
        return if (msg.isBlank()) head else "$head: ${msg.take(180)}"
    }

    private data class Result(val text: String?, val code: Int, val error: String)

    private fun call(key: String, model: String, body: JSONObject): Result {
        var conn: HttpURLConnection? = null
        return try {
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
            if (code !in 200..299) return Result(null, code, explain(code, text))
            val out = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
                ?.let { parts -> (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text") ?: "" } }
            Result(out?.trim()?.ifBlank { null }, code, if (out.isNullOrBlank()) "Boş cevap" else "")
        } catch (e: Exception) {
            Result(null, -1, "İnternete ya da Google'a ulaşılamadı: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * [prompt]a cevap metnini [done]'a verir (olmazsa null; neden [lastError]da).
     * Seçili model bulunamaz ya da sınırı dolarsa sıradaki ücretsiz modele geçer. [done] arka planda çağrılır.
     */
    fun ask(ctx: Context, p: Prefs, system: String, prompt: String, json: Boolean = false, done: (String?) -> Unit) {
        val key = p.geminiKey.trim()
        if (key.isBlank()) { lastError = "Anahtar girilmemiş"; done(null); return }
        val first = p.geminiModel.trim().ifBlank { FREE_MODELS.first() }
        val order = (listOf(first) + FREE_MODELS).distinct()
        io.execute {
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                .put("generationConfig", JSONObject().put("temperature", 0.4).put("maxOutputTokens", 600)
                    .apply { if (json) put("responseMimeType", "application/json") })
            for (model in order) {
                val r = call(key, model, body)
                if (r.text != null) {
                    lastError = ""; lastModel = model
                    if (model != first) Recorder.log(ctx, "YZ", "$first olmadı, $model ile cevaplandı")
                    done(r.text); return@execute
                }
                lastError = "$model · ${r.error}"
                Recorder.log(ctx, "YZ", "Gemini: $lastError")
                // Anahtar/ağ hatasında başka model denemenin anlamı yok
                if (r.code == -1 || r.code == 401 || r.code == 403 || (r.code == 400 && r.error.startsWith("Anahtar"))) break
            }
            done(null)
        }
    }

    /** Bu anahtarın kullanabildiği metin modelleri (generateContent destekleyenler). */
    fun listModels(key: String, done: (List<String>?, String) -> Unit) {
        io.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 15000
                    setRequestProperty("x-goog-api-key", key.trim())
                }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code !in 200..299) { done(null, explain(code, text)); return@execute }
                val arr = JSONObject(text).optJSONArray("models") ?: JSONArray()
                val out = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                    val name = m.optString("name").removePrefix("models/")
                    if (methods.contains("generateContent") && !name.contains("embedding") && !name.contains("image") &&
                        !name.contains("tts") && !name.contains("audio") && !name.contains("live")) out += name
                }
                // Ücretsiz bilinenler önce
                done(out.sortedBy { n -> FREE_MODELS.indexOf(n).let { if (it < 0) 99 else it } }, "")
            } catch (e: Exception) {
                done(null, "İnternete ya da Google'a ulaşılamadı: ${e.message}")
            } finally {
                conn?.disconnect()
            }
        }
    }

    // 15.12 kaydı: model "9 dakikaya yanı ۱nıdayım." yazdı (bayat süre, Latin olmayan rakam) ve yolcunun yazdığı
    // "sariyer"i "Anladım, Sarıyer'e gidiyoruz." diye onayladı; işin varışı başka ilçeydi. Kurallar bu yüzden açık yazıldı;
    // model yine de uymazsa cevap gönderilmeden [Reply.check] ile denetlenir.
    private const val PASSENGER_HEAD =
        "Sen İstanbul'da çalışan bir Martı TAG sürücüsünün asistanısın. Sürücü araç kullanıyor. " +
        "Yolcunun Martı sohbetinden yazdığı mesaja sürücü adına kibar, Türkçe bir cevap yaz: 1-2 kısa cümle, en çok 90 karakter. " +
        "Yalnız Türkçe (Latin) harfler ve 0-9 rakamları kullan; emoji ve başka alfabe kullanma. " +
        "Yalnız sana verilen Bilgiler'e dayan. Bilgiler'de yazmayan süre, mesafe, ücret, yer adı ya da varış durumu ASLA yazma; " +
        "\"bilinmiyor\" yazan bilgi hakkında tahmin yürütme. Sürücü varmadıysa vardığını, vardıysa yolda olduğunu yazma. " +
        "Yolcu bir varış yeri, ücret ya da güzergâh önerir ya da sorarsa onaylama ve reddetme: yolculuğun uygulamada kayıtlı adrese göre yapılacağını yaz. " +
        // 17.12 kaydı (17:42:54): evcil hayvan izni sorusuna "Tamam, anlaşıldı." yazıldı (onay sayılır). İzin kararı sürücünün.
        "Yolcu bir şey için izin isterse (evcil hayvan, sigara, ek durak, bagaj, fazladan yolcu, bekleme) " +
        "onay da ret de yazma: reply boş olsun, summary sürücüye yolcunun ne sorduğunu ve kararın onda olduğunu söylesin. " +
        "Summary'de sürücünün bir şey söylediğini ya da onayladığını yazma. " +
        "Emin değilsen ve yolcu izin istemiyorsa kısa ve yansız bir cevap yaz (örnek: \"Mesajınızı aldım.\"). "
    private const val PASSENGER_TAIL =
        "Söz veremeyeceğin şeyleri yazma. Veda ya da iyi dilek cümlesi ekleme. " +
        "Cevap gerekmiyorsa reply boş olsun. Yolcu bulunduğu yeri tarif ediyorsa place alanına haritada aranabilecek kısa bir yer adı yaz, yoksa boş bırak. " +
        "Sadece şu JSON'u döndür: {\"reply\":\"...\",\"place\":\"...\",\"summary\":\"sürücüye sesli okunacak 1 kısa cümle\"}"

    /**
     * Yolcu mesajına cevap kuralı. [carInfo] doluysa (Ayarlar → Araç bilgisi) yolcu aracı sorduğunda o bilgi yazılır;
     * boşsa araç bilgisi verilmez. Sürücünün adı ve telefonu hiçbir durumda yazılmaz.
     * (14.12 20:26 kaydı: yolcu "araç neysi" ve "araç tog mu" diye sordu, cevap alamadı, aramak gerekti.)
     */
    fun passengerSystem(carInfo: String): String = PASSENGER_HEAD + (
        if (carInfo.isBlank()) "Plaka, araç rengi/modeli, sürücünün adı ya da telefon numarası gibi bilgileri ASLA yazma. "
        else "Sürücünün aracı: $carInfo. Yolcu aracı, rengini, modelini ya da plakasını sorarsa (ya da sürücüyü bulamadığını yazarsa) " +
            "bu bilgiyi aynen yaz; başka araç bilgisi uydurma. Sormadıysa araç bilgisi yazma. " +
            "Sürücünün adını ya da telefon numarasını ASLA yazma. ") + PASSENGER_TAIL

    const val REPORT_SYSTEM =
        "Sen bir Martı TAG sürücüsünün koçusun. Rapordaki rakamlara bakıp Türkçe, en çok 6 madde halinde kısa ve uygulanabilir yorum yap: " +
        "kârlılık (brüt = işlerden gelen para; net = brüt − yakılan yakıt − Martı payı − diğer giderler; depoya alınan yakıt gider değildir), boş km, saat başı net, hangi işler iyi/kötüydü, bir sonraki vardiya için 2 somut öneri. Uydurma rakam kullanma."
}
