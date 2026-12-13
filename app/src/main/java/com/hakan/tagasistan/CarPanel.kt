package com.hakan.tagasistan

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Android Auto'daki TAG Asistan paneli: perdenin araç sürümü.
 * Aşama 0: yalnız okunur (mevcut iş, ödeme, bugün). Düğmeler sonraki aşamada.
 * Asistan servisi her perde çiziminde [publish] eder; panel açıksa kendini yeniler.
 */
object CarPanel {
    /** Panelde görünen bilgi: perde durumundan sadeleştirilmiş satırlar. */
    data class Info(
        val title: String = "TAG Asistan",
        val rows: List<Pair<String, String>> = listOf("Vardiya kapalı" to "Telefonda vardiyayı başlatınca burada iş bilgileri görünür."),
    )

    @Volatile var info = Info(); private set
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun publish(next: Info) {
        if (next == info) return
        info = next
        main.post { listeners.forEach { it() } }
    }

    /** Perde durumunu panel satırlarına çevirir (en çok 4 satır: Android Auto sınırı). */
    fun fromCover(s: Cover.State, todayLine: String): Info {
        val rows = mutableListOf<Pair<String, String>>()
        val head = listOf(s.big, s.verdict).filter { it.isNotBlank() }.joinToString(" · ")
        rows += (s.caption.ifBlank { "Durum" } + (if (s.headNote.isNotBlank()) " · ${s.headNote}" else "")) to
            listOf(head, s.lines.take(2).joinToString(" · ")).filter { it.isNotBlank() }.joinToString("\n")
        if (s.pay.isNotBlank()) rows += "Ödeme" to s.pay
        s.chat.lastOrNull()?.let { rows += "Yazışma" to it }
        if (todayLine.isNotBlank()) rows += "Bugün" to todayLine
        return Info(rows = rows.take(4).map { (a, b) -> a to b.ifBlank { "—" } })
    }

    internal fun listen(l: () -> Unit) { listeners += l }
    internal fun unlisten(l: () -> Unit) { listeners -= l }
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

    /** Android Auto sık yenilemeyi sınırlar: en çok 2 sn'de bir çizilir. */
    private val onChange: () -> Unit = {
        val wait = 2000 - (System.currentTimeMillis() - lastDraw)
        if (wait <= 0) invalidate()
        else if (!queued) { queued = true; h.postDelayed({ queued = false; invalidate() }, wait) }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { CarPanel.listen(onChange) }
            override fun onStop(owner: LifecycleOwner) { CarPanel.unlisten(onChange) }
        })
    }

    override fun onGetTemplate(): Template {
        lastDraw = System.currentTimeMillis()
        val info = CarPanel.info
        val pane = Pane.Builder()
        info.rows.forEach { (title, text) ->
            val row = Row.Builder().setTitle(title)
            text.lines().filter { it.isNotBlank() }.take(2).forEach { row.addText(it) }
            pane.addRow(row.build())
        }
        return PaneTemplate.Builder(pane.build())
            .setTitle(info.title)
            .setHeaderAction(Action.APP_ICON)
            .build()
    }
}
