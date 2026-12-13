package com.hakan.tagasistan

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream

/**
 * Paylaşılacak dosyalar telefonun dahili depolamasında tek yerde toplanır:
 *   Belgeler/Asistan/Raporlar  → günlük, haftalık, aylık raporlar
 *   Belgeler/Asistan/Debug     → kayıt zip dosyaları
 * Dosyalar uygulaması ile açılıp buradan paylaşılabilir. Ek izin gerekmez.
 */
object PublicFiles {
    const val REPORTS = "Raporlar"
    const val DEBUG = "Debug"
    const val WHERE = "Belgeler/Asistan"

    /** Dosyayı yazar (aynı adlıysa üstüne). Başarılıysa true. */
    fun save(ctx: Context, sub: String, name: String, mime: String, write: (OutputStream) -> Unit): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cr = ctx.contentResolver
                val col = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val rel = Environment.DIRECTORY_DOCUMENTS + "/Asistan/" + sub + "/"
                var uri: Uri? = null
                cr.query(
                    col, arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                    arrayOf(name, rel), null
                )?.use { c -> if (c.moveToFirst()) uri = ContentUris.withAppendedId(col, c.getLong(0)) }
                if (uri == null) {
                    val v = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
                    }
                    uri = cr.insert(col, v)
                }
                val u = uri ?: return false
                val out = cr.openOutputStream(u, "wt") ?: return false
                out.use { write(it) }
                true
            } else {
                val d = File(ctx.getExternalFilesDir(null), "Asistan/$sub").apply { mkdirs() }
                File(d, name).outputStream().use { write(it) }
                true
            }
        } catch (e: Exception) {
            Recorder.log(ctx, "DOSYA", "$sub/$name yazılamadı: ${e.message}")
            false
        }
    }
}
