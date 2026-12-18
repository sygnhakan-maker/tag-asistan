package com.hakan.tagasistan

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * v0.9.85 canlı durum satırı: asistanın iş sürerken o an yaptığı adım (yolcuya mesaj → arama → harita → Adresteyim).
 *
 * 18.12 kaydı: sürücü perdede "yolcuya yazılıyor / harita açılıyor / yolcu aranıyor" gibi geri bildirim görmek istedi;
 * adım takılınca ne olduğu anlaşılmıyordu ve "Zaten sırada" denip yutulan basış perdede hiç görünmüyordu.
 *
 * Buradaki hesap saftır ([of]); veriyi servis iş sırasından ([JobQueue]) verir, perdeler yalnız çizer.
 */
object CoverLive {
    /** [busy] / [ok]: adımın düğmesinde sürerken ve bitince yazan kısa söz ("Aranıyor…" → "Arandı"). */
    enum class Step(val label: String, val doing: String, val failed: String, val icon: Ico.Kind,
                    val busy: String, val ok: String) {
        MSG("Mesaj", "Yolcuya yazılıyor…", "Mesaj gönderilemedi", Ico.Kind.CHAT, "Yazılıyor…", "Yazıldı"),
        CALL("Arama", "Yolcu aranıyor…", "Arama başlamadı", Ico.Kind.PHONE, "Aranıyor…", "Arandı"),
        MAP("Harita", "Harita açılıyor…", "Harita açılmadı", Ico.Kind.NAV, "Açılıyor…", "Açıldı"),
        ARRIVE("Adresteyim", "Adresteyim bildiriliyor…", "Adresteyim bildirilemedi", Ico.Kind.PIN, "Bildiriliyor…", "Bildirildi"),
    }

    enum class Mark { TODO, ACTIVE, DONE, STUCK }

    /** WORK: bir adım çalışıyor · STUCK: adım takıldı · WAIT: sıradaki adım bekleniyor · DONE: hazırlık bitti. */
    enum class Kind { WORK, STUCK, WAIT, DONE }

    /** Bir adım bu kadar sürede asıl işini yapamadıysa "takıldı" sayılır. */
    const val STUCK_MS = 8_000L
    /** Yutulan basışın ("Zaten sırada") satırda kaldığı süre. */
    const val FLASH_MS = 3_000L

    /**
     * [running]: şu an çalışan adım ve [runningSince] başladığı an. [acted]: adımın asıl işi yapıldı (mesaj gitti,
     * arama çalıyor…), akış yalnız toparlanıyor: takılmış sayılmaz. [paused]: akış bilerek bekletiliyor (görüşme
     * sürüyor, sürücü Martı'ya dokunuyor): takılmış sayılmaz. [done]: bu işte bitmiş adımlar. [pending]: sırada
     * bekleyenler. [closed]: hazırlık kapandı (Adresteyim gönderildi ya da yolcu araçta). [flash]: yutulan basışın
     * kısa notu, [flashUntil] anına kadar gösterilir.
     */
    data class Input(
        val running: Step? = null, val runningSince: Long = 0L, val acted: Boolean = false, val paused: Boolean = false,
        val done: Set<Step> = emptySet(), val pending: List<Step> = emptyList(), val closed: Boolean = false,
        val flash: String = "", val flashUntil: Long = 0L,
        /** Çalışan adımın olağan bekleme payı (ms; bilinmiyorsa 0) ve adımın yeniden denenip denenmediği ([stuckAfter]). */
        val budgetMs: Long = 0L, val retried: Boolean = false,
    )

    /**
     * 18.12 kaydı (inceleme): takılma sınırı her adımda 8 sn'ydi; beklemesi tasarım gereği uzun adımlar (Haritalar rotayı
     * açsın, önceki yolcu iniyor, otomatik Adresteyim) "takıldı" görünüyor, "Yeniden dene" çalışan akışı baştan
     * başlatıyordu. Adım kendi payı içindeyse takılı sayılmaz; payı aştıysa ya da yeniden deneniyorsa [STUCK_MS].
     */
    fun stuckAfter(budgetMs: Long, retried: Boolean): Long = if (retried) STUCK_MS else maxOf(STUCK_MS, budgetMs)

    /** Perdenin çizeceği satır. [count]: "2 / 4". [retry]: takılan adım (yeniden denenecek). [flash]: kısa not (boş: yok). */
    data class Line(
        val kind: Kind, val text: String, val count: String, val marks: List<Mark>,
        val retry: Step? = null, val flash: String = "",
    ) {
        /** Etkin (nabız atan) adım var mı. */
        val active: Boolean get() = marks.any { it == Mark.ACTIVE }
    }

    fun stepOf(kind: JobQueue.Kind): Step? = when (kind) {
        JobQueue.Kind.MSG -> Step.MSG
        JobQueue.Kind.CALL -> Step.CALL
        JobQueue.Kind.ROUTE -> Step.MAP
        JobQueue.Kind.ARRIVE -> Step.ARRIVE
        JobQueue.Kind.CHAT_READ -> null
    }

    fun of(i: Input, now: Long): Line {
        val all = Step.values()
        val n = all.size
        val flash = if (i.flash.isNotBlank() && now < i.flashUntil) i.flash else ""
        val run = i.running
        if (run != null) {
            val stuck = !i.acted && !i.paused && i.runningSince > 0L && now - i.runningSince >= stuckAfter(i.budgetMs, i.retried)
            val marks = all.map { s ->
                when {
                    s == run -> if (stuck) Mark.STUCK else Mark.ACTIVE
                    s in i.done -> Mark.DONE
                    else -> Mark.TODO
                }
            }
            val pos = ((i.done - run).size + 1).coerceAtMost(n)
            return Line(if (stuck) Kind.STUCK else Kind.WORK, if (stuck) run.failed else run.doing, "$pos / $n", marks,
                retry = run.takeIf { stuck }, flash = flash)
        }
        val marks = all.map { if (it in i.done) Mark.DONE else Mark.TODO }
        val doneN = i.done.size.coerceAtMost(n)
        if (i.closed || doneN == n) return Line(Kind.DONE, "Hazırlık tamam · asistan beklemede", "$doneN / $n", marks, flash = flash)
        val next = i.pending.firstOrNull()
        return Line(Kind.WAIT, if (next != null) "Sırada · ${next.label}" else "Asistan beklemede", "$doneN / $n", marks, flash = flash)
    }

    /** Gizli perdedeki kılık değiştirmiş kısa hâli: adım adı ve yolcu sözü geçmez ("Hazırlanıyor 2/4"). */
    fun disguised(l: Line): String {
        val c = l.count.replace(" ", "")
        return when (l.kind) {
            Kind.WORK -> "Hazırlanıyor $c"
            Kind.STUCK -> "Hazırlık takıldı $c · yenile"
            Kind.WAIT -> "Beklemede $c"
            Kind.DONE -> "Hazır"
        }
    }

    /** Ekran okuyucu ve kayıt için tek satır. */
    fun describe(l: Line): String = when (l.kind) {
        Kind.DONE -> l.text
        else -> "${l.text} · ${l.count}"
    }

    // ------------------------------------------------------------ düğme durumu (v0.9.85)

    /** Bir adımın perdedeki düğmesinin hali: hazır · işlem sürüyor · az önce bitti (onay nabzı) · takıldı. */
    enum class BtnState { IDLE, BUSY, DONE, STUCK }

    /** Başarı ("Arandı") düğmede bu kadar kalır, sonra düğme eski haline döner. */
    const val DONE_MS = 1_600L
    const val RETRY_LABEL = "Yeniden dene"

    /** [since]: halin başladığı an (dolgunun ve nabzın zamanı buradan ölçülür). */
    data class BtnLook(val state: BtnState, val since: Long = 0L)

    /** Düğmede yazacak söz. [disguise]: gizli perde; adım adı geçmez. */
    fun btnLabel(step: Step, state: BtnState, base: String, disguise: Boolean = false): String = when (state) {
        BtnState.IDLE -> base
        BtnState.BUSY -> if (disguise) "Sürüyor…" else step.busy
        BtnState.DONE -> if (disguise) "Tamam" else step.ok
        BtnState.STUCK -> if (disguise) "Yenile" else RETRY_LABEL
    }

    /** Ana düğmedeki dolgunun yeri (0..1): adım başladığından beri geçen sürenin takılma sınırına oranı, sonu yavaşlar. */
    fun fill(since: Long, now: Long): Float {
        if (since <= 0L) return 0f
        val x = ((now - since).toFloat() / STUCK_MS).coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x)
    }

    /**
     * Durum satırındaki adım işaretlerinden ([Line.marks]) düğme hallerini çıkarır; tek kaynak aynı adım durumudur.
     * Etkin adım BUSY, takılan STUCK; etkin ya da takılı adım bitmişe dönerse [DONE_MS] boyunca DONE. Adım bitmeden
     * bırakıldıysa (sıradan düştü) düğme sessizce eski haline döner. Saf; zamanı çağıran verir.
     */
    class Buttons {
        private val looks = HashMap<Step, BtnLook>()
        private val last = HashMap<Step, Mark>()

        /** Yeni satırı işler; hali değişen adımları döndürür (kayıt için). */
        fun update(line: Line?, now: Long): List<Pair<Step, BtnState>> {
            val changed = ArrayList<Pair<Step, BtnState>>()
            val all = Step.values()
            for ((i, step) in all.withIndex()) {
                val mark = line?.marks?.getOrNull(i) ?: Mark.TODO
                val was = last[step] ?: Mark.TODO
                val old = looks[step] ?: BtnLook(BtnState.IDLE)
                val next = when (mark) {
                    Mark.ACTIVE -> if (old.state == BtnState.BUSY) old else BtnLook(BtnState.BUSY, now)
                    Mark.STUCK -> if (old.state == BtnState.STUCK) old else BtnLook(BtnState.STUCK, now)
                    Mark.DONE -> when {
                        was == Mark.ACTIVE || was == Mark.STUCK -> BtnLook(BtnState.DONE, now)
                        old.state == BtnState.DONE && now - old.since < DONE_MS -> old
                        else -> BtnLook(BtnState.IDLE)
                    }
                    Mark.TODO -> BtnLook(BtnState.IDLE)
                }
                last[step] = mark
                if (next.state != old.state) changed += step to next.state
                looks[step] = next
            }
            return changed
        }

        fun of(step: Step?): BtnLook = step?.let { looks[it] } ?: BtnLook(BtnState.IDLE)

        fun clear() { looks.clear(); last.clear() }
    }

    // ------------------------------------------------------------ çizim: ikonlu adım noktaları

    /**
     * Dört adım yan yana: biten beyaz dolgulu ve onay işaretli, etkin olan vurgu renginde ve çevresinde nabız halkası,
     * takılan kehribar çerçeveli, sıradaki soluk. Aralarında ince bağlantı çizgisi, altlarında adları.
     * Sürekli hareket yalnız etkin adımın nabzıdır; perde görünmezken durur ([onVisibilityAggregated]).
     */
    class StepsView(ctx: Context) : View(ctx) {
        var accent = CoverTheme.accent
        private var marks: List<Mark> = List(Step.values().size) { Mark.TODO }
        private var from: List<Mark> = marks
        private var t = 1f          // geçiş 0..1
        private var pulse = 0f      // nabız 0..1
        private var seen = false
        private var fade: ValueAnimator? = null
        private var beat: ValueAnimator? = null
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val icons = Step.values().map { Ico(it.icon, Color.WHITE, 2.2f) }
        private val check = Ico(Ico.Kind.CHECK, Color.WHITE, 3f)
        private val r = RectF()

        /** Nabız şu an atıyor mu (test ve kayıt için). */
        val pulsing: Boolean get() = beat?.isRunning == true

        fun set(next: List<Mark>) {
            if (next == marks) return
            from = marks; marks = next
            fade?.cancel()
            if (seen && isShown) {
                t = 0f
                fade = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = Ui.Motion.BASE; interpolator = Ui.Motion.ease()
                    addUpdateListener { t = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else t = 1f
            contentDescription = Step.values().mapIndexed { i, s ->
                s.label + when (marks[i]) { Mark.DONE -> " tamam"; Mark.ACTIVE -> " sürüyor"; Mark.STUCK -> " takıldı"; else -> "" }
            }.joinToString(", ")
            sync()
            invalidate()
        }

        private fun sync() {
            val want = seen && marks.any { it == Mark.ACTIVE }
            if (want && beat == null) beat = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600L; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
                start()
            } else if (!want && beat != null) { beat?.cancel(); beat = null; pulse = 0f }
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            seen = isVisible
            if (!isVisible) { fade?.cancel(); t = 1f }
            sync()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            seen = false; fade?.cancel(); sync()
        }

        private fun fillOf(m: Mark) = when (m) {
            Mark.DONE -> Ui.FG
            Mark.ACTIVE -> accent
            Mark.STUCK -> Ui.withAlpha(Ui.WARNING, 41)
            Mark.TODO -> Color.argb(18, 255, 255, 255)
        }
        private fun edgeOf(m: Mark) = when (m) {
            Mark.DONE -> Ui.FG
            Mark.ACTIVE -> accent
            Mark.STUCK -> Ui.WARNING
            Mark.TODO -> Color.argb(77, 255, 255, 255)
        }
        private fun inkOf(m: Mark) = when (m) {
            Mark.DONE, Mark.ACTIVE -> Ui.ON_PRIMARY
            Mark.STUCK -> Ui.WARNING
            Mark.TODO -> Color.argb(153, 255, 255, 255)
        }
        private fun mix(a: Int, b: Int): Int {
            val k = t.coerceIn(0f, 1f)
            fun ch(x: Int, y: Int) = (x + (y - x) * k).toInt()
            return Color.argb(ch(Color.alpha(a), Color.alpha(b)), ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
        }

        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val n = marks.size
            val cell = width.toFloat() / n
            val rad = 13f * d; val cy = rad + 2f * d
            // bağlantı çizgileri: soldaki adım bittiyse parlak
            line.strokeWidth = 2f * d
            for (i in 1 until n) {
                val lit = marks[i] != Mark.TODO
                line.color = if (lit) Color.argb(178, 255, 255, 255) else Color.argb(46, 255, 255, 255)
                c.drawLine(cell * (i - 0.5f) + rad + 3f * d, cy, cell * (i + 0.5f) - rad - 3f * d, cy, line)
            }
            text.textSize = 12f * resources.displayMetrics.scaledDensity
            for (i in 0 until n) {
                val m = marks[i]; val was = from.getOrElse(i) { m }
                val cx = cell * (i + 0.5f)
                if (m == Mark.ACTIVE) {
                    // nabız: dışa açılıp sönen ince halka
                    line.strokeWidth = 2f * d
                    line.color = Ui.withAlpha(accent, (200 * (1f - pulse)).toInt().coerceIn(0, 255))
                    c.drawCircle(cx, cy, rad + 1f * d + 6f * d * pulse, line)
                }
                fill.color = mix(fillOf(was), fillOf(m)); c.drawCircle(cx, cy, rad, fill)
                line.strokeWidth = 1.5f * d; line.color = mix(edgeOf(was), edgeOf(m)); c.drawCircle(cx, cy, rad, line)
                val ic = if (m == Mark.DONE) check else icons[i]
                ic.setColor(mix(inkOf(was), inkOf(m)))
                r.set(cx - 7f * d, cy - 7f * d, cx + 7f * d, cy + 7f * d)
                ic.setBounds(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                ic.draw(c)
                text.typeface = if (m == Mark.ACTIVE || m == Mark.STUCK) Ui.TEXT_SEMIBOLD else Ui.TEXT_REGULAR
                text.color = when (m) {
                    Mark.ACTIVE -> Ui.FG; Mark.STUCK -> Ui.WARNING
                    Mark.DONE -> Color.argb(209, 255, 255, 255); Mark.TODO -> Color.argb(209, 255, 255, 255)
                }
                c.drawText(Step.values()[i].label, cx, cy + rad + 15f * d, text)
            }
        }
    }
}
