package com.hakan.tagasistan

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Android Auto'daki Co-Pilot paneli: perdenin araç sürümü.
 * Solda perde kartına benzeyen büyük görsel (saat, durum, tutar), sağda kısa satırlar, altta en çok iki düğme
 * (perdedeki düğmelerin aynısı: Kabul et / Geç, Adresteyim, Yolcuyu ara, Bitir…).
 * Asistan servisi her perde çiziminde [publish] eder; panel açıksa kendini yeniler.
 */
object CarPanel {
    class Line(val icon: Ico.Kind, val title: String, val text: String)

    class Info(
        val caption: String = "Co-Pilot",
        val big: String = "Vardiya kapalı",
        val sub: String = "Telefonda vardiyayı başlatınca burada iş bilgileri görünür.",
        val lines: List<Line> = emptyList(),
        val buttons: List<Cover.Btn> = emptyList(),
        /** İş iptal edilebilir: başlıkta "İptal" düğmesi (sebep listesi açar). */
        val cancelable: Boolean = false,
    ) {
        /** Aynı mı (düğmelerin işlevleri her çizimde yeniden üretildiği için yalnız yazılara bakılır). */
        val sig: String = listOf(caption, big, sub, lines.joinToString("¦") { it.title + it.text },
            buttons.joinToString("¦") { it.label }, cancelable.toString()).joinToString("|")
    }

    @Volatile var info = Info(); private set
    /** Araç ekranında iptal sebebi seçildi (null = vazgeçildi). Asistan servisi bağlar. */
    @Volatile var onCancel: ((String?) -> Unit)? = null
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun publish(next: Info) {
        val changed = next.sig != info.sig
        info = next   // düğme işlevleri her zaman en yenisi olsun
        if (changed) main.post { listeners.forEach { it() } }
    }

    /** Perde durumunu panel bilgisine çevirir. */
    fun fromCover(s: Cover.State, todayLine: String): Info {
        val lines = mutableListOf<Line>()
        s.lines.take(2).forEach { lines += Line(Ico.Kind.PIN, it.substringBefore(":").take(24).ifBlank { "Bilgi" },
            if (it.contains(":")) it.substringAfter(":").trim() else it) }
        if (s.pay.isNotBlank()) lines += Line(Ico.Kind.CASH, "Ödeme", s.pay)
        s.chat.lastOrNull()?.let { lines += Line(Ico.Kind.BELL, "Yazışma", it) }
        if (todayLine.isNotBlank()) lines += Line(Ico.Kind.CHART, "Bugün", todayLine)
        // Düğmeler: perdenin kart düğmeleri önce, sonra kısayollar (Harita hariç: harita zaten araç ekranında)
        // İptal düğmesi araç ekranında başlıkta durur (sebep listesi ayrı ekranda); sebep seçilirken yalnız "vazgeç"
        val btns = (if (s.cancelPicking) s.cardButtons.filter { it.color == Cover.GREEN }
            else (s.cardButtons + s.shortcuts.filter { it.label != "Harita" }).filter { it.label != "İşi iptal et" })
            .sortedByDescending { it.color == Cover.GREEN }
            .take(2)
        return Info(
            caption = s.caption.ifBlank { "Durum" } + (if (s.headNote.isNotBlank()) " · ${s.headNote}" else ""),
            big = listOf(s.big, s.verdict).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Bekleniyor" },
            sub = s.note.ifBlank { s.lines.firstOrNull().orEmpty() },
            lines = lines.take(4),
            buttons = btns,
            cancelable = s.cancelable || s.cancelPicking,
        )
    }

    internal fun listen(l: () -> Unit) { listeners += l }
    internal fun unlisten(l: () -> Unit) { listeners -= l }

    // ------------------------------------------------------------ çizim yardımcıları

    fun icon(kind: Ico.Kind, color: Int = Color.WHITE): CarIcon {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val d = Ico(kind, color, 1.9f); d.setBounds(0, 0, size, size); d.draw(Canvas(bmp))
        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }

    /** Perde kartına benzeyen görsel: koyu yarı saydam kutu, büyük saat, durum ve büyük yazı. */
    fun coverImage(i: Info): CarIcon {
        val w = 720; val h = 720
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 27, 33) }
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 56f, 56f, box)
        fun p(size: Float, col: Int, face: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; color = col; typeface = face
        }
        val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
        val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val regular = Typeface.create("sans-serif", Typeface.NORMAL)
        val tr = Locale("tr", "TR")
        c.drawText(SimpleDateFormat("HH:mm", tr).format(Date()), 56f, 200f, p(170f, Color.rgb(230, 232, 236), light))
        c.drawText(SimpleDateFormat("d MMMM EEEE", tr).format(Date()), 60f, 262f, p(38f, Color.rgb(150, 157, 168), regular))
        fun fit(text: String, paint: Paint, max: Float): String {
            var t = text
            while (t.length > 1 && paint.measureText(t) > max) t = t.dropLast(2) + "…"
            return t
        }
        val capP = p(36f, Color.rgb(150, 157, 168), medium)
        c.drawText(fit(i.caption, capP, w - 112f), 60f, 400f, capP)
        val bigP = p(68f, Color.rgb(230, 232, 236), medium)
        c.drawText(fit(i.big, bigP, w - 112f), 60f, 490f, bigP)
        val subP = p(36f, Color.rgb(196, 201, 209), regular)
        c.drawText(fit(i.sub, subP, w - 112f), 60f, 560f, subP)
        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }
}

class CarPanelService : CarAppService() {
    // Uygulama Play Store dışından kuruluyor: her Android Auto sürümüne izin verilir
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = CarPanelScreen(carContext)
    }
}

class CarPanelScreen(ctx: CarContext) : Screen(ctx) {
    private val h = Handler(Looper.getMainLooper())
    private var lastDraw = 0L
    private var queued = false

    /** Android Auto sık yenilemeyi sınırlar: en çok 2 sn'de bir çizilir. Saat için de dakikada bir yenilenir. */
    private val onChange: () -> Unit = {
        val wait = 2000 - (System.currentTimeMillis() - lastDraw)
        if (wait <= 0) invalidate()
        else if (!queued) { queued = true; h.postDelayed({ queued = false; invalidate() }, wait) }
    }
    private val minute = object : Runnable { override fun run() { onChange(); h.postDelayed(this, 60_000) } }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { Car.onSession(true); CarPanel.listen(onChange); h.postDelayed(minute, 60_000) }
            override fun onStop(owner: LifecycleOwner) { CarPanel.unlisten(onChange); h.removeCallbacks(minute) }
        })
    }

    override fun onGetTemplate(): Template {
        lastDraw = System.currentTimeMillis()
        val info = CarPanel.info
        val pane = Pane.Builder()
        val rows = info.lines.ifEmpty { listOf(CarPanel.Line(Ico.Kind.WHEEL, info.big, info.sub)) }
        rows.forEach { l ->
            val row = Row.Builder().setTitle(l.title).setImage(CarPanel.icon(l.icon))
            l.text.lines().filter { it.isNotBlank() }.take(2).forEach { row.addText(it) }
            pane.addRow(row.build())
        }
        // Perde görünümlü büyük görsel (Android Auto sürümü destekliyorsa)
        if (carContext.carAppApiLevel >= 4) {
            try { pane.setImage(CarPanel.coverImage(info)) } catch (_: Exception) {}
        }
        info.buttons.forEachIndexed { i, b ->
            val a = Action.Builder().setTitle(b.label)
            b.icon?.let { a.setIcon(CarPanel.icon(it)) }
            if (i == 0) a.setBackgroundColor(CarColor.createCustom(Color.rgb(58, 64, 76), Color.rgb(58, 64, 76)))
            a.setOnClickListener {
                Recorder.log(carContext, "ARAÇ", "Araç ekranında düğme: ${b.label}")
                try { b.action() } catch (e: Exception) { Recorder.log(carContext, "ARAÇ", "Düğme çalışmadı: ${e.message}") }
            }
            pane.addAction(a.build())
        }
        val t = PaneTemplate.Builder(pane.build())
            .setTitle(info.caption)
            .setHeaderAction(Action.APP_ICON)
        if (info.cancelable) {
            t.setActionStrip(ActionStrip.Builder().addAction(Action.Builder().setTitle("İptal")
                .setOnClickListener {
                    Recorder.log(carContext, "ARAÇ", "Araç ekranında düğme: İptal")
                    screenManager.push(CarCancelScreen(carContext))
                }.build()).build())
        }
        return t.build()
    }
}

/** Araç ekranında iptal sebebi listesi (Martı'nın sebepleri + "İptal etmek istemiyorum"). */
class CarCancelScreen(ctx: CarContext) : Screen(ctx) {
    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        fun choose(reason: String?) {
            Recorder.log(carContext, "ARAÇ", "Araç ekranında iptal: " + (reason?.trimEnd('.') ?: "vazgeçildi"))
            try { CarPanel.onCancel?.invoke(reason) } catch (e: Exception) { Recorder.log(carContext, "ARAÇ", "İptal çalışmadı: ${e.message}") }
            screenManager.pop()
        }
        list.addItem(Row.Builder().setTitle("İptal etmek istemiyorum").setImage(CarPanel.icon(Ico.Kind.CHECK))
            .setOnClickListener { choose(null) }.build())
        MartiScreen.CANCEL_REASONS.take(5).forEach { r ->
            list.addItem(Row.Builder().setTitle(r.trimEnd('.')).setOnClickListener { choose(r) }.build())
        }
        return ListTemplate.Builder()
            .setTitle("İşi neden iptal ediyorsun?")
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}
