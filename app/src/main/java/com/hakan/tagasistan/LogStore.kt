package com.hakan.tagasistan

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Keşif modu kaydı: Martı ekranında görünen yazılar. Sadece telefonda tutulur. */
object LogStore {
    private const val FILE = "kesif_kaydi.txt"
    private const val MAX_BYTES = 2_000_000L
    private var lastLine: String? = null
    private val fmt = SimpleDateFormat("dd.MM HH:mm:ss", Locale("tr", "TR"))

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    @Synchronized
    fun append(ctx: Context, pkg: String, kind: String, texts: List<String>) {
        if (texts.isEmpty()) return
        val body = texts.joinToString(" | ")
        if (body == lastLine) return
        lastLine = body
        val f = file(ctx)
        if (f.exists() && f.length() > MAX_BYTES) {
            // Eski yarısını at
            val keep = f.readText().takeLast((MAX_BYTES / 2).toInt())
            f.writeText(keep)
        }
        f.appendText("[${fmt.format(Date())}] [$pkg] [$kind] $body\n")
    }

    @Synchronized
    fun note(ctx: Context, text: String) {
        file(ctx).appendText("[${fmt.format(Date())}] [ASISTAN] $text\n")
    }

    fun read(ctx: Context, maxChars: Int = 150_000): String {
        val f = file(ctx)
        if (!f.exists()) return ""
        return f.readText().takeLast(maxChars)
    }

    fun size(ctx: Context): Long = file(ctx).let { if (it.exists()) it.length() else 0L }

    @Synchronized
    fun clear(ctx: Context) {
        file(ctx).delete()
        lastLine = null
    }
}
