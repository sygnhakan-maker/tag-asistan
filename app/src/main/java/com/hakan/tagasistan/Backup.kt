package com.hakan.tagasistan

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Yedek: ayarlar ve bütün kayıtlı veriler (işler, vardiyalar, harcamalar, paketler, saat istatistiği) tek zip.
 * Uygulama silinip yeniden kurulunca "Yedekten geri yükle" ile geri gelir.
 * Dosya Belgeler/Asistan/Yedek klasörüne yazılır; içinde ayarlardaki anahtarlar da vardır, başkasıyla paylaşılmamalı.
 */
object Backup {
    const val FOLDER = "Yedek"
    private const val PREFS = "tag_asistan"
    private const val SETTINGS = "ayarlar.json"
    private const val DATA = "veri/"

    /** Yedek dosyasını oluşturur (önbellekte) ve Belgeler/Asistan/Yedek'e kopyalar. Hata olursa null. */
    fun export(ctx: Context): File? = try {
        Tracker.flush(ctx)
        val name = "TagAsistan_yedek_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.zip"
        val out = File(ctx.cacheDir, name)
        ctx.cacheDir.listFiles { f -> f.name.startsWith("TagAsistan_yedek_") }?.forEach { it.delete() }
        ZipOutputStream(FileOutputStream(out)).use { zip ->
            zip.putNextEntry(ZipEntry(SETTINGS))
            zip.write(prefsJson(ctx).toString().toByteArray())
            zip.closeEntry()
            Store.allFiles(ctx).filter { it.isFile && !it.name.endsWith(".tmp") }.forEach { f ->
                zip.putNextEntry(ZipEntry(DATA + f.name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        PublicFiles.save(ctx, FOLDER, name, "application/zip") { o -> out.inputStream().use { it.copyTo(o) } }
        PublicFiles.prune(ctx, FOLDER, "TagAsistan_yedek_", 5)
        Recorder.log(ctx, "YEDEK", "Yedek alındı: $name")
        out
    } catch (e: Throwable) {
        Recorder.log(ctx, "YEDEK", "Yedek alınamadı: ${e.message ?: e.javaClass.simpleName}")
        null
    }

    /**
     * Seçilen yedek dosyasını geri yükler. Hata açıklaması döner; başarılıysa null.
     * Önce dosyanın tamamı okunur, geçerliyse eski veriler değiştirilir (yarım geri yükleme olmaz).
     */
    fun restore(ctx: Context, uri: Uri): String? = try {
        var settings: JSONObject? = null
        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IllegalStateException("dosya açılamadı")
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val bytes = zip.readBytes()
                total += bytes.size
                if (total > 200L * 1024 * 1024) throw IllegalStateException("dosya çok büyük")
                when {
                    e.name == SETTINGS -> settings = JSONObject(bytes.decodeToString())
                    e.name.startsWith(DATA) -> {
                        // Sadece düz dosya adı kabul edilir (klasör dışına yazılmasın)
                        val n = e.name.removePrefix(DATA)
                        if (n.isNotEmpty() && n.matches(Regex("""[\w.-]+""")) && !n.startsWith(".")) files[n] = bytes
                    }
                }
            }
        }
        val s = settings ?: throw IllegalStateException("bu bir Co-Pilot yedeği değil")
        applyPrefs(ctx, s)
        val dir = Store.dataDir(ctx)
        dir.listFiles()?.forEach { it.delete() }
        files.forEach { (n, b) -> File(dir, n).writeBytes(b) }
        // Yedek alınırken süren vardiya/iş geri gelmesin
        Store.delete(ctx, Store.LIVE)
        // 18.12 kaydı: dosyalar dışarıdan değişti; bellekteki kazanç kayıtları ve görüntü geçersiz
        Store.bumpAll(); Finance.clear()
        Expenses.resetMigration(); Ledger.resetMigration()
        Recorder.log(ctx, "YEDEK", "Yedek geri yüklendi: ${files.size} dosya")
        null
    } catch (e: Throwable) {
        Recorder.log(ctx, "YEDEK", "Geri yüklenemedi: ${e.message ?: e.javaClass.simpleName}")
        e.message ?: e.javaClass.simpleName
    }

    private fun prefsJson(ctx: Context): JSONObject {
        val arr = JSONArray()
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.forEach { (k, v) ->
            val o = JSONObject().put("k", k)
            when (v) {
                is Boolean -> o.put("t", "b").put("v", v)
                is Float -> o.put("t", "f").put("v", v.toDouble())
                is Int -> o.put("t", "i").put("v", v)
                is Long -> o.put("t", "l").put("v", v)
                is String -> o.put("t", "s").put("v", v)
                is Set<*> -> o.put("t", "S").put("v", JSONArray(v.map { it.toString() }))
                else -> return@forEach
            }
            arr.put(o)
        }
        return JSONObject().put("surum", 1).put("ayarlar", arr)
    }

    private fun applyPrefs(ctx: Context, s: JSONObject) {
        val arr = s.optJSONArray("ayarlar") ?: throw IllegalStateException("yedekte ayar yok")
        val ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val k = o.optString("k")
            if (k.isEmpty()) continue
            when (o.optString("t")) {
                "b" -> ed.putBoolean(k, o.optBoolean("v"))
                "f" -> ed.putFloat(k, o.optDouble("v", 0.0).toFloat())
                "i" -> ed.putInt(k, o.optInt("v"))
                "l" -> ed.putLong(k, o.optLong("v"))
                "s" -> ed.putString(k, o.optString("v"))
                "S" -> {
                    val a = o.optJSONArray("v") ?: JSONArray()
                    ed.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toSet())
                }
            }
        }
        if (!ed.commit()) throw IllegalStateException("ayarlar yazılamadı")
    }
}
