package com.hakan.tagasistan

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Path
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
import java.io.File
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
    class Line(val icon: Ico.Kind, val title: String, val text: String, val color: Int = Cover.FG)

    class Info(
        val caption: String = "Co-Pilot",
        val big: String = "Vardiya kapalı",
        val sub: String = "Telefonda vardiyayı başlatınca burada iş bilgileri görünür.",
        val lines: List<Line> = emptyList(),
        val buttons: List<Cover.Btn> = emptyList(),
        /** İş iptal edilebilir: başlıkta "İptal" düğmesi (sebep listesi açar). */
        val cancelable: Boolean = false,
        /** Durum rengi (kârlı yeşil, makul sarı, zarar kırmızı…): yalnız küçük noktada ve karar sözünde kullanılır. */
        val tone: Int = Cover.FAINT,
        /** Teklifin karar sözü ("Kârlı iş"); doluysa görselde ayrı satırda, [tone] renginde yazılır. */
        val verdict: String = "",
    ) {
        /** Aynı mı (düğmelerin işlevleri her çizimde yeniden üretildiği için yalnız yazılara bakılır). */
        val sig: String = listOf(caption, big, sub, lines.joinToString("¦") { it.title + it.text },
            buttons.joinToString("¦") { it.label }, cancelable.toString(), tone.toString(), verdict).joinToString("|")
    }

    @Volatile var info = Info(); private set
    /** Araç ekranında iptal sebebi seçildi (null = vazgeçildi). Asistan servisi bağlar. */
    @Volatile var onCancel: ((String?) -> Unit)? = null
    /** Panel araç ekranında göründü: asistan servisi perdenin güncel hâlini hemen gönderir. */
    @Volatile var onOpen: (() -> Unit)? = null
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun publish(next: Info) {
        val changed = next.sig != info.sig
        info = next   // düğme işlevleri her zaman en yenisi olsun
        if (changed) main.post { listeners.forEach { it() } }
    }

    /** Perde durumunu panel bilgisine çevirir. [weekLine]: boşta iken gösterilen haftalık özet. */
    fun fromCover(s: Cover.State, todayLine: String, weekLine: String = ""): Info {
        val lines = mutableListOf<Line>()
        // Perdedeki satırlar ("Tutar: ₺298", "Alış: …", "Varış: …") kendi simgeleriyle
        s.lines.take(3).forEach {
            val title = it.substringBefore(":").take(24).ifBlank { "Bilgi" }
            val icon = when {
                title.startsWith("Tutar", true) -> Ico.Kind.CASH
                title.startsWith("Varış", true) -> Ico.Kind.ROUTE
                else -> Ico.Kind.PIN
            }
            lines += Line(icon, title, if (it.contains(":")) it.substringAfter(":").trim() else it)
        }
        if (s.pay.isNotBlank()) lines += Line(Ico.Kind.CASH, "Ödeme", s.pay, s.payColor)
        s.chat.lastOrNull()?.let { lines += Line(Ico.Kind.BELL, "Yazışma", it) }
        if (todayLine.isNotBlank()) lines += Line(Ico.Kind.CHART, "Bugün", todayLine.removePrefix("Bugün ").trim())
        if (s.idle && weekLine.isNotBlank()) lines += Line(Ico.Kind.CHART, "Bu hafta", weekLine)
        // Düğmeler: perdenin kart düğmeleri önce, sonra kısayollar (Harita hariç: harita zaten araç ekranında)
        // İptal düğmesi araç ekranında başlıkta durur (sebep listesi ayrı ekranda); sebep seçilirken yalnız "vazgeç"
        // Kartın düğmeleri (teklifte Kabul et / Reddet) her zaman önce: yeşil bir kısayol (Meşgul ol) Reddet'in yerini almasın
        val card = s.cardButtons.filter { it.label != "İşi iptal et" }.sortedByDescending { it.color == Cover.GREEN }
        val btns = (if (s.cancelPicking) s.cardButtons.filter { it.color == Cover.GREEN }
            // v0.9.85: perdenin kendi katmanını açan düğmeler (Mesaj, QR) araç ekranına çıkmaz. Perdede Ara "Diğer"e indi;
            // araç ekranında yolcuya giderken eskisi gibi asıl düğmenin yanında kalır.
            else card + s.shortcuts.filter { it.label != "Harita" && it.label != "İşi iptal et" && !it.quiet }
                .sortedByDescending { it.label == "Ara" && s.caption.contains("Yolcuya", true) }
                .sortedByDescending { it.color == Cover.GREEN })
            .take(2)
        return Info(
            caption = s.caption.ifBlank { "Durum" } + (if (s.headNote.isNotBlank()) " · ${s.headNote}" else ""),
            big = s.big.ifBlank { s.verdict }.ifBlank { "Bekleniyor" },
            sub = s.note.ifBlank { s.lines.firstOrNull().orEmpty() },
            lines = lines.take(4),
            buttons = btns,
            cancelable = s.cancelable || s.cancelPicking,
            tone = when {
                s.bigColor != Cover.FG -> s.bigColor
                s.idle -> Cover.FAINT
                else -> Cover.BLUE
            },
            verdict = if (s.big.isNotBlank()) s.verdict else "",
        )
    }

    internal fun listen(l: () -> Unit) { listeners += l }
    internal fun unlisten(l: () -> Unit) { listeners -= l }

    // ------------------------------------------------------------ çizim yardımcıları

    fun icon(kind: Ico.Kind, color: Int = Cover.FG): CarIcon {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        // "Nötr" düğme işareti (neredeyse saydam) simge rengi olmaz
        val c = if (Color.alpha(color) < 40) Cover.FG else color
        val d = Ico(kind, c, 1.9f); d.setBounds(0, 0, size, size); d.draw(Canvas(bmp))
        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }

    // Perdenin duvar kâğıdı (Ayarlar → Perde): bir kez çözülür, dosya değişmedikçe yeniden okunmaz
    private var wallKey = ""
    private var wall: Bitmap? = null

    private fun wallpaper(ctx: Context): Bitmap? {
        return try {
            // v0.9.85: yalnız "Kendi resmin" seçiliyken; hazır temada araç ekranı kendi düz zemininde kalır
            val f = CoverTheme.activePhoto(ctx)
            val key = if (f != null) f.path + "|" + f.lastModified() + "|" + f.length() else ""
            if (key != wallKey) {
                wallKey = key
                wall = if (key.isEmpty()) null else {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f!!.path, o)
                    if (o.outWidth <= 0 || o.outHeight <= 0) null else {
                        var n = 1
                        while (maxOf(o.outWidth, o.outHeight) / n > 1440) n *= 2
                        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = n })
                    }
                }
            }
            wall
        } catch (_: Throwable) { null }
    }

    /** [text]i en çok [maxLines] satıra böler; sığmayan son satır "…" ile kesilir. */
    internal fun wrap(text: String, maxLines: Int, fits: (String) -> Boolean): List<String> {
        val out = ArrayList<String>()
        var cur = ""
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        var i = 0
        while (i < words.size) {
            val next = if (cur.isEmpty()) words[i] else cur + " " + words[i]
            if (fits(next) || cur.isEmpty()) { cur = next; i++ }
            else if (out.size == maxLines - 1) break
            else { out += cur; cur = "" }
        }
        if (cur.isNotEmpty()) out += cur
        if (out.isEmpty()) return out
        var last = out.last()
        val cut = i < words.size || !fits(last)
        if (cut) {
            last += "…"
            while (last.length > 2 && !fits(last)) last = last.dropLast(2) + "…"
            out[out.size - 1] = last
        }
        return out
    }

    /**
     * Perdenin araç sürümü: duvar kâğıdı (yoksa perdenin düz koyu zemini), üstüne perdedeki karartma; büyük saat ve tarih,
     * durum hapı (renkli nokta + durum), büyük satır, karar sözü ve not. Renkler ve yazı tipleri perdeyle aynıdır.
     */
    fun coverImage(ctx: Context, i: Info): CarIcon {
        val w = 720; val h = 720
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val full = RectF(0f, 0f, w.toFloat(), h.toFloat())
        c.clipPath(Path().apply { addRoundRect(full, 56f, 56f, Path.Direction.CW) })
        val wp = wallpaper(ctx)
        if (wp != null) {
            // Ortadan kırparak doldur (perdedeki CENTER_CROP)
            val sc = maxOf(w / wp.width.toFloat(), h / wp.height.toFloat())
            val sw = w / sc; val sh = h / sc
            val src = android.graphics.Rect(((wp.width - sw) / 2).toInt(), ((wp.height - sh) / 2).toInt(),
                ((wp.width + sw) / 2).toInt(), ((wp.height + sh) / 2).toInt())
            c.drawBitmap(wp, src, full, Paint(Paint.FILTER_BITMAP_FLAG))
            c.drawColor(Color.argb(112, 0, 0, 0))   // perdedeki karartma
        } else c.drawColor(Ui.BG)
        fun p(size: Float, col: Int, face: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; color = col; typeface = face
            setShadowLayer(4f, 0f, 1f, Color.argb(190, 0, 0, 0))   // perdedeki yazı gölgesi
        }
        val tr = Locale("tr", "TR")
        val left = 56f
        val maxW = w - 2 * left
        c.drawText(SimpleDateFormat("HH:mm", tr).format(Date()), left - 6f, 196f, p(168f, Cover.FG, Ui.LIGHT))
        c.drawText(SimpleDateFormat("d MMM EEE", tr).format(Date()), left, 254f, p(36f, Cover.FG, Ui.MEDIUM))

        // Durum hapı: renkli nokta + durum yazısı (perdedeki kart başlığı)
        val capP = p(32f, Cover.FG, Ui.MEDIUM)
        val cap = wrap(i.caption, 1) { capP.measureText(it) <= maxW - 76f }.firstOrNull().orEmpty()
        val pillTop = 330f; val pillH = 64f
        val pill = RectF(left, pillTop, left + 62f + capP.measureText(cap) + 28f, pillTop + pillH)
        c.drawRoundRect(pill, pillH / 2, pillH / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.withAlpha(Ui.SURFACE, 170) })
        c.drawRoundRect(pill, pillH / 2, pillH / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2f; color = Ui.EDGE })
        c.drawCircle(left + 34f, pillTop + pillH / 2, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = i.tone })
        c.drawText(cap, left + 62f, pillTop + pillH / 2 + 11f, capP)

        var y = 478f
        // Perdede teklifin büyük satırı kalın, diğer durumlarda orta kalınlıkta
        val bigP = p(66f, Cover.FG, if (i.verdict.isNotBlank()) Ui.FIG_SEMIBOLD else Ui.MEDIUM)
        wrap(i.big, 2) { bigP.measureText(it) <= maxW }.forEach { c.drawText(it, left, y, bigP); y += 74f }
        if (i.verdict.isNotBlank()) {
            val vP = p(40f, Cover.softTone(i.tone), Ui.MEDIUM)
            c.drawText(wrap(i.verdict, 1) { vP.measureText(it) <= maxW }.firstOrNull().orEmpty(), left, y - 12f, vP)
            y += 46f
        }
        val subP = p(34f, Ui.MUTED, Ui.REGULAR)   // not satırı: renk yalnız durum için
        val room = if (y > 600f) 1 else 2
        y -= 14f
        wrap(i.sub, room) { subP.measureText(it) <= maxW }.forEach { if (y < h - 30f) { c.drawText(it, left, y, subP); y += 44f } }
        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }
}

class CarPanelService : CarAppService() {
    // Uygulama Play Store dışından kuruluyor: her Android Auto sürümüne izin verilir
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        init {
            // Oturum yalnız telefon araca bağlıyken vardır: açık kaldıkça bağlı sayılır (Car.kt, 15.12 19:00 kaydı)
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onCreate(owner: LifecycleOwner) { Car.onSession(carContext, true) }
                override fun onDestroy(owner: LifecycleOwner) { Car.onSession(carContext, false) }
            })
        }
        override fun onCreateScreen(intent: Intent): Screen {
            Recorder.log(carContext, "ARAÇ", "Panel açılıyor · Android Auto sürümü ${carContext.carAppApiLevel}")
            return CarPanelScreen(carContext)
        }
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
            override fun onStart(owner: LifecycleOwner) {
                Car.onSession(carContext, true)
                CarPanel.listen(onChange); h.postDelayed(minute, 60_000)
                try { CarPanel.onOpen?.invoke() } catch (_: Exception) {}
            }
            override fun onStop(owner: LifecycleOwner) { CarPanel.unlisten(onChange); h.removeCallbacks(minute) }
        })
    }

    private var failed = ""

    override fun onGetTemplate(): Template {
        lastDraw = System.currentTimeMillis()
        val info = CarPanel.info
        return try { full(info) } catch (e: Exception) {
            // Çizilemeyen panel Android Auto'da hata ekranı olur: sade sürüm gösterilir, sebep bir kez kayda yazılır
            val why = "${e.javaClass.simpleName}: ${e.message}"
            if (why != failed) { failed = why; Recorder.log(carContext, "ARAÇ", "Panel çizilemedi, sade görünüm: $why") }
            plain(info)
        }
    }

    /** Görselsiz, düğmesiz en sade panel (asıl çizim hata verirse). */
    private fun plain(info: CarPanel.Info): Template {
        val row = Row.Builder().setTitle(info.big.ifBlank { "Co-Pilot" })
        info.sub.lines().firstOrNull { it.isNotBlank() }?.let { row.addText(it) }
        return PaneTemplate.Builder(Pane.Builder().addRow(row.build()).build())
            .setTitle(info.caption.ifBlank { "Co-Pilot" })
            .setHeaderAction(Action.APP_ICON)
            .build()
    }

    private fun full(info: CarPanel.Info): Template {
        val pane = Pane.Builder()
        val rows = info.lines.ifEmpty { listOf(CarPanel.Line(Ico.Kind.WHEEL, info.big, info.sub.ifBlank { " " })) }
        rows.forEach { l ->
            val row = Row.Builder().setTitle(l.title.ifBlank { "Bilgi" }).setImage(CarPanel.icon(l.icon, l.color))
            l.text.lines().filter { it.isNotBlank() }.take(2).forEach { row.addText(it) }
            pane.addRow(row.build())
        }
        // Perde görünümlü büyük görsel (Android Auto sürümü destekliyorsa)
        if (carContext.carAppApiLevel >= 4) {
            try { pane.setImage(CarPanel.coverImage(carContext, info)) } catch (_: Exception) {}
        }
        info.buttons.filter { it.label.isNotBlank() }.take(2).forEachIndexed { i, b ->
            val a = Action.Builder().setTitle(b.label)
            // Durum rengi düğmenin zemininde değil simgesinde görünür (perdedeki kural); ana düğme biraz daha belirgin
            b.icon?.let { a.setIcon(CarPanel.icon(it, b.color)) }
            if (i == 0) a.setBackgroundColor(CarColor.createCustom(Color.rgb(58, 64, 76), Color.rgb(58, 64, 76)))
            a.setOnClickListener {
                Recorder.log(carContext, "ARAÇ", "Araç ekranında düğme: ${b.label}")
                try { b.action() } catch (e: Exception) { Recorder.log(carContext, "ARAÇ", "Düğme çalışmadı: ${e.message}") }
            }
            pane.addAction(a.build())
        }
        val t = PaneTemplate.Builder(pane.build())
            .setTitle(info.caption.ifBlank { "Co-Pilot" })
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
