package com.hakan.tagasistan

/**
 * Adım adım iş akışı. Her adım:
 *   1) [Step.ready] doğru olana kadar bekler (en çok [Step.readyMs]); [Step.settleMs] verilmişse
 *      o kadar süre KESİNTİSİZ doğru kalmasını bekler (ekran oturmadan düğmeye basılmasın)
 *   2) [Step.act] bir kez çalışır
 *   3) [Step.done] doğru olana kadar bekler (en çok [Step.doneMs]); olmazsa [Step.tries] kadar yeniden dener
 * Bir adım tutmazsa önce [FlowRunner.unblock] sorulur (önü kapanmış olabilir: beklenmedik pencere kapatılır); evet
 * derse adım ([Step.retryFrom] verilmişse o adımdan itibaren) bir kez daha denenir. Yine tutmazsa: [Step.optional]
 * ise [Step.onSkip] çağrılıp sonraki adıma geçilir, değilse akış durur ve [onFail] çağrılır.
 * Aynı anda tek akış çalışır; yenisi başlayınca eskisi durur (öncelik daha yüksekse).
 */
class Flow(
    val name: String,
    val priority: Int,
    val steps: List<Step>,
    val onFail: (step: String) -> Unit = {},
    val onDone: () -> Unit = {},
)

class Step(
    val name: String,
    val ready: () -> Boolean = { true },
    val act: () -> Unit = {},
    val done: () -> Boolean = { true },
    val readyMs: Long = 10_000,
    val doneMs: Long = 4_000,
    val tries: Int = 2,
    val optional: Boolean = false,
    val settleMs: Long = 0,
    /** Yalnız hesap yapan adım: [act]'tan hemen sonra [done]'a bakılır, bir tur ([FlowRunner.STEP_MS]) beklenmez. */
    val quick: Boolean = false,
    val onSkip: (why: String) -> Unit = {},
    /**
     * Adım tutmayıp [FlowRunner.unblock] tekrar izni verirse akış bu addaki adımdan (geriye doğru en yakını) yeniden
     * başlar. null: yalnız bu adım tekrarlanır. (15.12 21:21: "Haritalar rotayı açsın" tutmayınca Yol Tarifi'ne
     * yeniden basılması gerekir.)
     */
    val retryFrom: String? = null,
    /**
     * 16.12 kaydı (iş B, 45 sn bekleme): [ready] beklenirken doğru dönerse adım süre dolmadan "tutmadı" sayılır
     * ([FlowRunner.unblock] / [retryFrom] yolu). Bir kez doğru dönmesi çağıranın sorumluluğundadır.
     */
    val failEarly: () -> Boolean = { false },
)

class FlowRunner(
    private val post: (Long, () -> Unit) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit,
) {
    private var flow: Flow? = null
    private var idx = 0
    private var stage = 0          // 0 = hazır bekle, 1 = bitti mi bekle
    private var stageStart = 0L
    private var triesLeft = 0
    private var readySince = 0L    // ready() ne zamandan beri kesintisiz doğru (0 = değil)
    private var gen = 0
    private var pausedLogged = false
    private var tickSeq = 0
    private var lastDelay = STEP_MS
    private var lastTickAt = 0L
    private var lastTickEnd = 0L

    /**
     * 18.12 kaydı (kabul → navigasyon 17-26 sn): adımlar 400 ms'de bir yoklanıyordu. Akışa göre yoklama aralığı
     * (rota akışı için [RouteTiming.STEP_MS]); verilmezse [STEP_MS].
     */
    var stepMs: (Flow) -> Long = { STEP_MS }

    /** Şu an bir adım yoklanıyor mu ve kaçıncı yoklama (aynı turda ekran bir kez okunsun diye, bkz. mapsTexts). */
    var ticking = false
        private set
    var tickNo = 0L
        private set

    /** Başlayan ve başlatılamayan akış sayıları (perde düğmesi "algılandı mı" bilgisini buradan çıkarır). */
    var starts = 0
        private set
    var refused = 0
        private set

    /**
     * Adım tutmadı: önünü kapatan bir şey kapatıldıysa (ya da adım baştan denenmeye değerse) true → adım bir kez daha
     * denenir. Her adım için akış başına en çok bir kez sorulur. (15.12 21:21 ve 21:26 kayıtları: Martı'nın "Yolculuk
     * Tercihleri" sayfası ve "rota değişti" penceresi önü kapattı, adımlar ilk denemede bırakıldı.)
     */
    var unblock: (flow: Flow, step: Step, why: String) -> Boolean = { _, _, _ -> false }
    private val unblocked = HashSet<Int>()

    /** Doğruysa akış olduğu yerde bekler (görüşme sürüyor, sürücü Martı'da elle iş yapıyor). */
    var paused: (Flow) -> Boolean = { false }

    /** Akış bittiğinde: ad, başarılı mı, neden. */
    var onEnd: (name: String, ok: Boolean, why: String) -> Unit = { _, _, _ -> }

    val current: String? get() = flow?.name
    /** v0.9.85: çalışan akışın şu anki adımı ve o adıma girilen an (perdenin durum satırı "takıldı"yı buradan anlar). */
    val step: String? get() = flow?.steps?.getOrNull(idx)?.name
    var stepSince = 0L
        private set
    /**
     * 18.12 kaydı (inceleme): "takıldı" ölçüsü tek adımda 8 sn'ydi; beklemesi tasarım gereği uzun adımlar (Haritalar
     * rotayı açsın 45 sn, otomatik Adresteyim 120 sn) takılmış görünüyor, "Yeniden dene" çalışan akışı baştan başlatıyordu.
     * [stepBudgetMs]: şu anki adımın ilk denemedeki olağan bekleme payı (hazır + oturma + sonuç). [stepRetried]: adım bir
     * kez tutmadı, yeniden deneniyor (pay dolmadan da takılmış sayılabilir).
     */
    val stepBudgetMs: Long get() = flow?.steps?.getOrNull(idx)?.let { it.readyMs + it.settleMs + it.doneMs } ?: 0L
    var stepRetried = false
        private set
    /** Son yoklamanın sürdüğü süre (ms) ve yavaş yoklama bildirimi (ekran okuması uzadıysa kayda yazılsın). */
    var lastTickMs = 0L
        private set
    var onSlowTick: (flow: String, step: String, ms: Long) -> Unit = { _, _, _ -> }
    val busy: Boolean get() = flow != null
    fun isRunning(name: String) = flow?.name == name

    /** Akışı başlatır. Daha yüksek öncelikli bir akış çalışıyorsa başlatmaz ve false döner. */
    fun start(f: Flow, force: Boolean = false): Boolean {
        val cur = flow
        if (cur != null && !force && cur.priority > f.priority) {
            log("Akış '${f.name}' başlamadı: '${cur.name}' sürüyor")
            refused++
            return false
        }
        if (cur != null) {
            log("Akış '${cur.name}' durdu, '${f.name}' başlıyor")
            end(cur.name, false, "yerine '${f.name}' başladı")
        } else log("Akış başladı: ${f.name}")
        starts++
        pausedLogged = false
        flow = f
        idx = 0
        unblocked.clear()
        gen++
        enter()
        return true
    }

    fun stop(why: String) {
        val cur = flow ?: return
        log("Akış '${cur.name}' durduruldu: $why")
        flow = null
        gen++
        end(cur.name, false, why)
    }

    private fun end(name: String, ok: Boolean, why: String) {
        try { onEnd(name, ok, why) } catch (_: Exception) {}
    }

    private fun enter() {
        val f = flow ?: return
        val s = f.steps.getOrNull(idx)
        if (s == null) {
            flow = null
            log("Akış tamam: ${f.name}")
            f.onDone()
            end(f.name, true, "")
            return
        }
        stage = 0
        readySince = 0L
        triesLeft = s.tries
        stageStart = clock()
        stepSince = stageStart
        stepRetried = idx in unblocked
        schedule(0)
    }

    private fun schedule(ms: Long) {
        val g = gen
        val q = ++tickSeq
        lastDelay = ms
        // Araya [poke] girdiyse eski yoklama düşer (çift zincir oluşmasın)
        post(ms) { if (g == gen && q == tickSeq) tick() }
    }

    /**
     * İlgili ekran olayı geldi: sıradaki yoklama beklenmeden şimdi yapılır (18.12 kaydı). Akış yoksa, bekletiliyorsa,
     * yoklama zaten sürüyorsa ya da son yoklamanın BİTİŞİNDEN [minGapMs] geçmediyse bir şey yapmaz.
     * 18.12 kaydı (inceleme): ara yoklamanın başından sayılıyordu; yoklama (ekran ağacı okuması) aradan uzun sürünce
     * olaylar yoklamaları art arda bindiriyor, ana iş parçacığı doluyordu.
     */
    fun poke(minGapMs: Long = 0L) {
        val f = flow ?: return
        if (ticking || clock() - maxOf(lastTickAt, lastTickEnd) < minGapMs) return
        if (try { paused(f) } catch (_: Exception) { true }) return
        tickSeq++   // bekleyen yoklama düşer; tick() yenisini kurar
        tick()
    }

    private fun tick() {
        if (ticking) return
        ticking = true
        tickNo++
        val t0 = clock()
        val f = flow; val s = step
        try { tickBody() } finally {
            ticking = false
            lastTickEnd = clock()
            lastTickMs = lastTickEnd - t0
            if (lastTickMs >= SLOW_TICK_MS && f != null) try { onSlowTick(f.name, s ?: "?", lastTickMs) } catch (_: Exception) {}
        }
    }

    private fun tickBody() {
        val f = flow ?: return
        val s = f.steps.getOrNull(idx) ?: return enter()
        val now = clock()
        lastTickAt = now
        val every = try { stepMs(f) } catch (_: Exception) { STEP_MS }
        try {
            if (paused(f)) {
                if (!pausedLogged) { pausedLogged = true; log("Akış '${f.name}' bekletiliyor: ${s.name}") }
                stageStart += lastDelay   // bekleme süresi adımın süresinden yenmesin
                readySince = 0L
                schedule(every)
                return
            }
            if (pausedLogged) { pausedLogged = false; log("Akış '${f.name}' sürüyor: ${s.name}") }
            if (stage == 0) {
                val ok = s.ready()
                if (ok && readySince == 0L) readySince = now
                if (!ok) readySince = 0L
                if (ok && now - readySince >= s.settleMs) {
                    s.act()
                    stage = 1
                    stageStart = now
                    triesLeft--
                    if (s.quick && flow === f && s.done()) { idx++; enter() }
                    else schedule(every)
                } else if (now - stageStart > s.readyMs + s.settleMs) {
                    fail(f, s, "hazır olmadı")
                } else if (s.failEarly()) {
                    fail(f, s, "hazır olmayacak (erken)")
                } else schedule(every)
            } else {
                if (s.done()) {
                    idx++
                    enter()
                } else if (now - stageStart > s.doneMs) {
                    if (triesLeft > 0 && s.ready()) {
                        log("Adım tekrar: ${s.name}")
                        stepRetried = true
                        s.act()
                        stageStart = now
                        triesLeft--
                        schedule(every)
                    } else fail(f, s, "sonuç alınamadı")
                } else schedule(every)
            }
        } catch (e: Exception) {
            fail(f, s, "hata: ${e.message}")
        }
    }

    private fun fail(f: Flow, s: Step, why: String) {
        if (idx !in unblocked) {
            unblocked += idx
            val again = try { unblock(f, s, why) } catch (_: Exception) { false }
            if (flow !== f) return   // unblock akışı durdurdu
            if (again) {
                val from = s.retryFrom?.let { n -> (idx downTo 0).firstOrNull { f.steps[it].name == n } } ?: idx
                log("Adım yeniden deneniyor (${f.name}): ${s.name} · $why" +
                    if (from != idx) " · '${f.steps[from].name}' adımından" else "")
                idx = from
                enter()
                return
            }
        }
        if (s.optional) {
            log("Adım atlandı (${f.name}): ${s.name} · $why")
            try { s.onSkip(why) } catch (_: Exception) {}
            if (flow !== f) return   // onSkip akışı durdurdu ya da yenisini başlattı
            idx++
            enter()
            return
        }
        log("Akış '${f.name}' durdu: ${s.name} · $why")
        flow = null
        gen++
        f.onFail(s.name)
        end(f.name, false, "${s.name} · $why")
    }

    companion object {
        const val STEP_MS = 400L
        /** Tek yoklama bu kadar sürdüyse yavaş sayılır ([onSlowTick]). */
        const val SLOW_TICK_MS = 150L
    }
}
