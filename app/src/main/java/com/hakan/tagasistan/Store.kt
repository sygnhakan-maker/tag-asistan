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

    // 18.12 kaydı (v0.9.79 taraması): yazma ve okuma tek kilitte (oku-değiştir-yaz arasına başka yazım girmesin) ve her
    // yazım dosyanın sayacını artırır: kazanç önbelleği ([Reports], [Finance]) yazımda kendiliğinden geçersiz olur.
    private val lock = Any()
    private val versions = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()
    private val epoch = java.util.concurrent.atomic.AtomicLong()

    private fun bump(name: String) { versions.getOrPut(name) { java.util.concurrent.atomic.AtomicLong() }.incrementAndGet() }

    /** [names] dosyalarının değişiklik sayacı: herhangi birine yazılınca büyür (yalnız bu süreçte anlamlı). */
    fun version(names: Collection<String>): Long = epoch.get() * 1_000_000L + names.sumOf { versions[it]?.get() ?: 0L }

    /** Dosyalar dışarıdan değişti (yedekten dönüş, sıfırlama, gün açılıp kapanması): bütün önbellekler geçersiz. */
    fun bumpAll() { epoch.incrementAndGet() }

    fun append(ctx: Context, name: String, o: JSONObject) = synchronized(lock) {
        try { file(ctx, name).appendText(o.toString() + "\n") } catch (_: Exception) {}
        bump(name)
    }

    fun readAll(ctx: Context, name: String): List<JSONObject> = synchronized(lock) {
        val f = file(ctx, name)
        if (!f.exists()) emptyList()
        else f.readLines().mapNotNull { l ->
            if (l.isBlank()) null else try { JSONObject(l) } catch (_: Exception) { null }
        }
    }

    fun readObj(ctx: Context, name: String): JSONObject = synchronized(lock) {
        val f = file(ctx, name)
        try { if (f.exists()) JSONObject(f.readText()) else JSONObject() } catch (_: Exception) { JSONObject() }
    }

    fun writeObj(ctx: Context, name: String, o: JSONObject) = synchronized(lock) {
        // Önce geçici dosyaya yaz, sonra adını değiştir: yazarken kapanırsa eski dosya bozulmaz.
        try {
            val target = file(ctx, name)
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(target)) { target.writeText(o.toString()); tmp.delete() }
        } catch (_: Exception) {}
        bump(name)
    }

    /** Satır satır tutulan dosyayı baştan yazar (bir kaydı düzeltmek ya da silmek için). */
    fun writeAll(ctx: Context, name: String, items: List<JSONObject>) = synchronized(lock) {
        try {
            val target = file(ctx, name)
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(items.joinToString("") { it.toString() + "\n" })
            if (!tmp.renameTo(target)) { target.writeText(tmp.readText()); tmp.delete() }
        } catch (_: Exception) {}
        bump(name)
    }

    /** Oku-değiştir-yaz tek kilitte: [change] true dönerse liste geri yazılır (araya başka yazım giremez). */
    fun update(ctx: Context, name: String, change: (List<JSONObject>) -> Boolean): Boolean = synchronized(lock) {
        val all = readAll(ctx, name)
        if (change(all)) { writeAll(ctx, name, all); true } else false
    }

    /** Dosya değişmedi ama ona bağlı bir ayar değişti (hesap defterinin tabanı): önbellekler yenilensin. */
    fun touch(name: String) = bump(name)

    fun delete(ctx: Context, name: String) = synchronized(lock) { file(ctx, name).delete(); bump(name) }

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
    /** Kapatılan çalışma günleri: her gün bir satır (başlangıç, bitiş, gider başlangıcı) ([WorkDay.close]). */
    const val DAYS = "gunler.jsonl"
}
