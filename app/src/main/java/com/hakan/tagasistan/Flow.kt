package com.hakan.tagasistan

/**
 * Adım adım iş akışı. Her adım:
 *   1) [Step.ready] doğru olana kadar bekler (en çok [Step.readyMs]); [Step.settleMs] verilmişse
 *      o kadar süre KESİNTİSİZ doğru kalmasını bekler (ekran oturmadan düğmeye basılmasın)
 *   2) [Step.act] bir kez çalışır
 *   3) [Step.done] doğru olana kadar bekler (en çok [Step.doneMs]); olmazsa [Step.tries] kadar yeniden dener
 * Bir adım tutmazsa: [Step.optional] ise [Step.onSkip] çağrılıp sonraki adıma geçilir, değilse akış durur
 * ve [onFail] çağrılır.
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
    val onSkip: (why: String) -> Unit = {},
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

    val current: String? get() = flow?.name
    val busy: Boolean get() = flow != null
    fun isRunning(name: String) = flow?.name == name

    /** Akışı başlatır. Daha yüksek öncelikli bir akış çalışıyorsa başlatmaz ve false döner. */
    fun start(f: Flow, force: Boolean = false): Boolean {
        val cur = flow
        if (cur != null && !force && cur.priority > f.priority) {
            log("Akış '${f.name}' başlamadı: '${cur.name}' sürüyor")
            return false
        }
        if (cur != null) log("Akış '${cur.name}' durdu, '${f.name}' başlıyor")
        else log("Akış başladı: ${f.name}")
        flow = f
        idx = 0
        gen++
        enter()
        return true
    }

    fun stop(why: String) {
        val cur = flow ?: return
        log("Akış '${cur.name}' durduruldu: $why")
        flow = null
        gen++
    }

    private fun enter() {
        val f = flow ?: return
        val s = f.steps.getOrNull(idx)
        if (s == null) {
            flow = null
            log("Akış tamam: ${f.name}")
            f.onDone()
            return
        }
        stage = 0
        readySince = 0L
        triesLeft = s.tries
        stageStart = clock()
        schedule(0)
    }

    private fun schedule(ms: Long) {
        val g = gen
        post(ms) { if (g == gen) tick() }
    }

    private fun tick() {
        val f = flow ?: return
        val s = f.steps.getOrNull(idx) ?: return enter()
        val now = clock()
        try {
            if (stage == 0) {
                val ok = s.ready()
                if (ok && readySince == 0L) readySince = now
                if (!ok) readySince = 0L
                if (ok && now - readySince >= s.settleMs) {
                    s.act()
                    stage = 1
                    stageStart = now
                    triesLeft--
                    schedule(STEP_MS)
                } else if (now - stageStart > s.readyMs + s.settleMs) {
                    fail(f, s, "hazır olmadı")
                } else schedule(STEP_MS)
            } else {
                if (s.done()) {
                    idx++
                    enter()
                } else if (now - stageStart > s.doneMs) {
                    if (triesLeft > 0 && s.ready()) {
                        log("Adım tekrar: ${s.name}")
                        s.act()
                        stageStart = now
                        triesLeft--
                        schedule(STEP_MS)
                    } else fail(f, s, "sonuç alınamadı")
                } else schedule(STEP_MS)
            }
        } catch (e: Exception) {
            fail(f, s, "hata: ${e.message}")
        }
    }

    private fun fail(f: Flow, s: Step, why: String) {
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
    }

    companion object {
        const val STEP_MS = 400L
    }
}
