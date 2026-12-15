package com.hakan.tagasistan

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import java.util.concurrent.Executors

/**
 * Telefon Android Auto'ya bağlı mı?
 * Bağlıyken Haritalar rota önizlemesini araç ekranında açar; oradaki "Başlat"a asistan basamaz
 * (13.12 22:51 kaydı: telefon 19 sn ana ekranda kaldı, navigasyon ancak sürücü araçta Başlat'a basınca başladı).
 *
 * v0.9.36 (15.12 19:00 kaydı): telefon araca bağlıyken Android Auto'nun bağlantı bilgisi "bağlı değil" döndü; panel
 * "Vardiya kapalı"da kaldı, araç kartları hiç gitmedi. Panel açılınca "bağlı" yazılıyordu ama 30 sn'lik yeniden bakış
 * bunu yine "bağlı değil"e çeviriyordu. Artık araç ekranında Co-Pilot oturumu açık kaldıkça bağlı sayılır (oturum
 * ancak araç bağlıyken olur), Android Auto bağlantı değişince haber verir ve her değişiklik kayda yazılır.
 */
object Car {
    /** true = bağlı, false = bağlı değil, null = okunamadı / henüz bakılmadı. */
    @Volatile var connected: Boolean? = null; private set
    @Volatile var checkedAt = 0L; private set
    /** Araç ekranında Co-Pilot oturumu açık (Android Auto bağlıyken açılır, bağlantı kopunca kapanır). */
    @Volatile var session = false; private set
    /** Bağlantı değişti (asistan servisi bağlar: panel ve kartlar hemen yenilenir). */
    @Volatile var onChange: (() -> Unit)? = null

    private val io = Executors.newSingleThreadExecutor()
    private val uri = Uri.parse("content://androidx.car.app.connection")
    private const val ACTION_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"
    private var receiver: BroadcastReceiver? = null

    /** Arka planda yeniden bakar (sorgu kısa sürer; sonuç [connected]'a yazılır). */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        io.execute {
            val (got, why) = read(app)
            val now = if (session) true else got
            set(app, now, if (session && got != true) "araç ekranında panel açık ($why)" else why)
        }
    }

    private fun set(ctx: Context, now: Boolean?, why: String) {
        val before = connected
        connected = now
        checkedAt = System.currentTimeMillis()
        if (before != now) {
            Recorder.log(ctx, "ARAÇ", "Bağlantı: ${label(before)} → ${label(now)} · $why")
            try { onChange?.invoke() } catch (_: Exception) {}
        }
    }

    private fun read(ctx: Context): Pair<Boolean?, String> {
        val byProvider: Boolean? = try {
            ctx.contentResolver.query(uri, arrayOf("CarConnectionState"), null, null, null)?.use { c ->
                val i = c.getColumnIndex("CarConnectionState")
                if (i >= 0 && c.moveToFirst()) c.getInt(i) != 0 else null
            }
        } catch (_: Exception) { null }
        if (byProvider == true) return true to "Android Auto bildirdi"
        val carMode = try {
            (ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        } catch (_: Exception) { false }
        if (carMode) return true to "telefon araç modunda"
        return byProvider to (if (byProvider == null) "Android Auto cevap vermedi" else "Android Auto: bağlantı yok")
    }

    /** Araç ekranında Co-Pilot oturumu açıldı / kapandı: oturum varsa telefon kesin araca bağlıdır. */
    fun onSession(ctx: Context, active: Boolean) {
        if (session == active) return
        session = active
        val app = ctx.applicationContext
        Recorder.log(app, "ARAÇ", if (active) "Araç ekranında Co-Pilot oturumu açıldı" else "Araç ekranındaki Co-Pilot oturumu kapandı")
        if (active) set(app, true, "araç ekranında panel açıldı") else refresh(app)
    }

    /** Android Auto bağlanınca / kopunca gönderdiği haberi dinler (beklemeden yeniden bakılır). */
    fun watch(ctx: Context) {
        if (receiver != null) return
        val app = ctx.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { refresh(app) }
        }
        try {
            val f = IntentFilter(ACTION_UPDATED)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
            else app.registerReceiver(r, f)
            receiver = r
        } catch (e: Exception) {
            Recorder.log(app, "ARAÇ", "Bağlantı haberi dinlenemiyor: ${e.message}")
        }
        refresh(app)
    }

    fun unwatch(ctx: Context) {
        val r = receiver ?: return
        try { ctx.applicationContext.unregisterReceiver(r) } catch (_: Exception) {}
        receiver = null
    }

    fun label() = label(connected)
    private fun label(v: Boolean?) = when (v) { true -> "bağlı"; false -> "bağlı değil"; null -> "okunamadı" }
}
