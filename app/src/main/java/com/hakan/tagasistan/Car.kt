package com.hakan.tagasistan

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import java.util.concurrent.Executors

/**
 * Telefon Android Auto'ya bağlı mı?
 * Bağlıyken Haritalar rota önizlemesini araç ekranında açar; oradaki "Başlat"a asistan basamaz
 * (13.12 22:51 kaydı: telefon 19 sn ana ekranda kaldı, navigasyon ancak sürücü araçta Başlat'a basınca başladı).
 */
object Car {
    /** true = bağlı, false = bağlı değil, null = okunamadı / henüz bakılmadı. */
    @Volatile var connected: Boolean? = null; private set
    @Volatile var checkedAt = 0L; private set

    private val io = Executors.newSingleThreadExecutor()
    private val uri = Uri.parse("content://androidx.car.app.connection")

    /** Arka planda yeniden bakar (sorgu kısa sürer; sonuç [connected]'a yazılır). */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        io.execute {
            connected = read(app)
            checkedAt = System.currentTimeMillis()
        }
    }

    private fun read(ctx: Context): Boolean? {
        val byProvider: Boolean? = try {
            ctx.contentResolver.query(uri, arrayOf("CarConnectionState"), null, null, null)?.use { c ->
                val i = c.getColumnIndex("CarConnectionState")
                if (i >= 0 && c.moveToFirst()) c.getInt(i) != 0 else null
            }
        } catch (_: Exception) { null }
        if (byProvider == true) return true
        val carMode = try {
            (ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        } catch (_: Exception) { false }
        return if (carMode) true else byProvider
    }

    /** Araç ekranında panel açıldı/kapandı: Android Auto oturumu varsa kesin bağlıdır. */
    fun onSession(active: Boolean) {
        if (active) { connected = true; checkedAt = System.currentTimeMillis() }
    }

    fun label() = when (connected) { true -> "bağlı"; false -> "bağlı değil"; null -> "okunamadı" }
}
