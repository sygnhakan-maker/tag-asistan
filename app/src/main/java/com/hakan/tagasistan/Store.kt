package com.hakan.tagasistan

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Kalıcı veriler (telefonda, uygulama klasöründe):
 *  isler.jsonl     her iş bir satır
 *  vardiyalar.jsonl her vardiya bir satır
 *  yakit.jsonl     yakıt alımları
 *  paketler.jsonl  Martı paket alımları
 *  saatler.json    gün-saat bazında istatistik ("1-17" = Pazartesi 17:00-18:00)
 */
object Store {
    private fun dir(ctx: Context) = File(ctx.filesDir, "veri").apply { mkdirs() }
    private fun file(ctx: Context, name: String) = File(dir(ctx), name)

    @Synchronized
    fun append(ctx: Context, name: String, o: JSONObject) {
        try { file(ctx, name).appendText(o.toString() + "\n") } catch (_: Exception) {}
    }

    @Synchronized
    fun readAll(ctx: Context, name: String): List<JSONObject> {
        val f = file(ctx, name)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { l ->
            if (l.isBlank()) null else try { JSONObject(l) } catch (_: Exception) { null }
        }
    }

    @Synchronized
    fun readObj(ctx: Context, name: String): JSONObject {
        val f = file(ctx, name)
        return try { if (f.exists()) JSONObject(f.readText()) else JSONObject() } catch (_: Exception) { JSONObject() }
    }

    @Synchronized
    fun writeObj(ctx: Context, name: String, o: JSONObject) {
        // Önce geçici dosyaya yaz, sonra adını değiştir: yazarken kapanırsa eski dosya bozulmaz.
        try {
            val target = file(ctx, name)
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(target)) { target.writeText(o.toString()); tmp.delete() }
        } catch (_: Exception) {}
    }

    /** Satır satır tutulan dosyayı baştan yazar (bir kaydı düzeltmek ya da silmek için). */
    @Synchronized
    fun writeAll(ctx: Context, name: String, items: List<JSONObject>) {
        try {
            val target = file(ctx, name)
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(items.joinToString("") { it.toString() + "\n" })
            if (!tmp.renameTo(target)) { target.writeText(tmp.readText()); tmp.delete() }
        } catch (_: Exception) {}
    }

    fun delete(ctx: Context, name: String) { file(ctx, name).delete() }

    /** Veri klasörü (yedekleme için). */
    fun dataDir(ctx: Context): File = dir(ctx)

    fun allFiles(ctx: Context): List<File> = dir(ctx).listFiles()?.toList() ?: emptyList()

    const val JOBS = "isler.jsonl"
    const val SHIFTS = "vardiyalar.jsonl"
    const val FUEL = "yakit.jsonl"
    const val PKGS = "paketler.jsonl"
    const val HOURS = "saatler.json"
    const val LIVE = "canli.json"
    /** Bölge sayaçları: kare → teklif, iş, net ([GpsLearn.cellOf]). */
    const val ZONES = "bolgeler.json"
}
