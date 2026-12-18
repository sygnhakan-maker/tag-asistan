package com.hakan.tagasistan

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil

/**
 * Kazancın tek kaynağı: ana ekran, perde, baloncuk ve araç ekranı aynı anlık görüntüyü ([Snap]) okur.
 *
 * 18.12 kaydı (v0.9.79 taraması): perde ve baloncuk toplamı 30 sn'lik önbellekten geliyordu (iş bitince, para gelince,
 * gider yazılınca yenilenmiyordu), ana ekran 3 sn'de bir dosyaları ana iş parçacığında okuyordu ve vardiya açıkken
 * başka bir "net" gösteriyordu. Artık: [Store] yazınca sayaç değişir, görüntü arka planda yeniden hesaplanır,
 * okuyan son değeri alır (ana iş parçacığı dosya taramaz) ve herkes aynı net'i görür.
 */
object Finance {
    /**
     * Günün özeti: perde halkası ve baloncuk bunu kullanır.
     *  [net]: tek tanım (brüt − yakıt − günlük paket payı − iş giderleri).
     *  [remaining]: hedefe kalan ₺ (hedef yoksa ya da tutulduysa 0).
     *  [jobsLeft]: yaklaşık kaç iş kaldı = kalan ÷ iş başına yakıt sonrası ortalama (paket payı ve sabit giderler iş
     *   yaptıkça artmaz; o yüzden ortalamaya katılmaz). İş yoksa ya da hedef yoksa null; hedef tutulduysa 0.
     *  [pct]: hedef yüzdesi (0–999; hedef yoksa null).
     *  [pace]: saatlik tempo oranı 0–1 = bugünkü net/saat ÷ hedefi olağan çalışma süresinde tutturmak için gereken
     *   net/saat (hedef ÷ [plannedHours]). 1: bu tempoyla olağan sürede hedef tutar. Hedef ya da süre yoksa null.
     */
    data class Day(
        val jobs: Int, val gross: Double, val net: Double,
        val target: Double, val remaining: Double,
        val avgJob: Double?, val jobsLeft: Int?,
        val netPerHour: Double, val pct: Int?, val pace: Float?,
        val plannedHours: Double,
        /** Enpara hesap bakiyesi ([Ledger]); bakiye hiç girilmediyse null. Gün sonu özeti kullanır. */
        val balance: Double? = null,
    ) {
        /** Halka için 0–1 (hedef yoksa null). */
        val progress: Float? get() = when {
            target <= 0 -> null
            remaining <= 0.0 -> 1f   // 18.12 kaydı: hedef tam liraya tutulduysa halka da dolu
            else -> (net / target).toFloat().coerceIn(0f, 1f)
        }
    }

    /** Hedefe kalan bu tutarın altındaysa hedef tutulmuş sayılır (ekranda tam lira yazar). */
    const val TARGET_SLACK = 0.5

    /** Görüntüyü eskiten dosyalar: kazanç kayıtları + hesap defteri. */
    private val FILES = Reports.FINANCE_FILES + Ledger.FILE

    /** Geçmiş yokken olağan çalışma süresi (saat). */
    const val DEFAULT_HOURS = 8.0

    /** [t]: günün tablosu; [target]: günlük net hedef (0: yok); [plannedHours]: olağan çalışma süresi. Saf hesap. */
    fun dayOf(t: Earnings.Totals, target: Double, plannedHours: Double = DEFAULT_HOURS): Day {
        val has = target > 0
        // 18.12 kaydı: karşılaştırma kuruşlu, gösterim tam liraydı; hedefe 40 kuruş kala ekranda "hedefe ₺0 · ~1 iş" ve
        // %99 yazıyor, halka yeşile dönmüyordu. Yarım liradan az kalan, yazıldığı gibi (₺0) tutulmuş sayılır.
        val remaining = if (has) (target - t.net).let { if (it < TARGET_SLACK) 0.0 else it } else 0.0
        val avg = if (t.jobsDone > 0) t.shiftProfit / t.jobsDone else null
        val left = when {
            !has -> null
            remaining <= 0.0 -> 0
            avg == null || avg <= 0.0 -> null
            else -> ceil(remaining / avg).toInt()
        }
        val hours = plannedHours.takeIf { it > 0 } ?: DEFAULT_HOURS
        val pace = if (has && t.onlineMin > 0) (t.netPerHour / (target / hours)).toFloat().coerceIn(0f, 1f) else null
        return Day(
            t.jobsDone, t.gross, t.net, if (has) target else 0.0, remaining, avg, left, t.netPerHour,
            if (has) (t.net / target * 100).toInt().coerceIn(0, 999).let { if (remaining <= 0.0) maxOf(it, 100) else it } else null, pace, hours,
        )
    }

    /** Olağan çalışma süresi: geçmiş çalışma günlerinin (en az 1 saat) süre ortancası; 3 günden azsa [DEFAULT_HOURS]. */
    fun plannedHours(pastDays: List<Earnings.Totals>): Double {
        val h = pastDays.filter { it.onlineMin >= 60 }.map { it.hours }
        return if (h.size < 3) DEFAULT_HOURS else GpsLearn.median(h).coerceIn(2.0, 16.0)
    }

    /** Hafta toplamı: gelmiş günlerin neti (çubukların toplamı). */
    fun weekNet(days: List<Double?>): Double = days.filterNotNull().sum()

    /**
     * Anlık görüntü. [today]: çalışma günü; [live]: süren vardiya (yoksa null); [week]: bu haftanın tablosu;
     * [weekDays]: Pzt..Paz gün gün net (gelmemiş gün null), çalışma gününe göre; [day]: günün özeti;
     * [jobs]: bugünün iş kayıtları (ham, eskiden yeniye).
     */
    class Snap(
        val at: Long, val version: Long,
        val today: Earnings.Totals, val live: Earnings.Totals?, val week: Earnings.Totals,
        val weekDays: List<Double?>, val target: Double, val day: Day,
        val pending: Boolean, val jobs: List<JSONObject>,
        /** Enpara hesap defterinin özeti: bakiye, bugün gelen / giden, mutabakat farkı ([Ledger.Summary]). */
        val account: Ledger.Summary? = null,
    ) {
        val weekNet: Double get() = weekNet(weekDays)
    }

    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "finans").apply { isDaemon = true } }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val busy = AtomicBoolean(false)
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    @Volatile private var snap: Snap? = null
    @Volatile private var hoursAt = -1L
    @Volatile private var hours = DEFAULT_HOURS
    @Volatile private var autoTargetTried = false

    /** Vardiya sürerken km ve süre aktığı için görüntü bu kadar eskiyince yenilenir; yazımda hemen yenilenir. */
    private const val LIVE_MS = 3_000L
    private const val IDLE_MS = 20_000L

    /** Görüntü yenilenince (ana iş parçacığında) çağrılır: ekran beklemeden yeni rakamı çizer. */
    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    /**
     * Son görüntü (henüz hesaplanmadıysa null). Dosya okumaz, beklemez: eskidiyse ya da bir kayıt yazıldıysa arka planda
     * yenilemeyi başlatır; bitince [addListener] ile haber verilir.
     */
    fun snapshot(ctx: Context): Snap? {
        val s = snap
        val now = System.currentTimeMillis()
        val v = Store.version(FILES)
        if (s == null || s.version != v || now - s.at > (if (Tracker.shiftActive) LIVE_MS else IDLE_MS)) refresh(ctx)
        return s
    }

    /** Arka planda yeniden hesaplar (zaten hesaplanıyorsa bir daha başlatmaz). */
    fun refresh(ctx: Context) {
        if (!busy.compareAndSet(false, true)) return
        val app = ctx.applicationContext ?: ctx
        exec.execute {
            try {
                val before = snap
                val fresh = compute(app)
                snap = fresh
                if (before == null || before.version != fresh.version || before.today.net != fresh.today.net ||
                    before.today.onlineMin != fresh.today.onlineMin || before.target != fresh.target ||
                    before.account != fresh.account) {
                    main.post { listeners.forEach { l -> try { l() } catch (_: Throwable) {} } }
                }
            } catch (e: Throwable) {
                try { Recorder.log(app, "RAPOR", "Kazanç özeti hesaplanamadı: ${e.message ?: e.javaClass.simpleName}") } catch (_: Throwable) {}
            } finally { busy.set(false) }
        }
    }

    /** Görüntüyü çağıranın iş parçacığında hesaplar (arka plan işleri ve testler için; ana iş parçacığında çağrılmaz). */
    fun compute(ctx: Context): Snap {
        val v = Store.version(FILES)
        val l = Reports.load(ctx)
        val prefs = Prefs(ctx)
        // Günlük hedef: elle verilmediyse ilk seferde geçmişten otomatik çıkarılır
        if (prefs.effectiveDailyTarget <= 0f && !autoTargetTried) {
            autoTargetTried = true
            try { Reports.updateAutoTarget(ctx) } catch (_: Exception) {}
        }
        val target = prefs.effectiveDailyTarget.toDouble().coerceAtLeast(0.0)
        val today = Reports.today(ctx, l)
        val ws = Reports.weekStart()
        val days = l.daily(ws, 7)
        val weekDays = days.map { t -> if (t.from > l.now) null else t.net }
        // Olağan çalışma süresi yalnız kayıtlar değişince yeniden hesaplanır (28 günün taraması)
        if (hoursAt != v) {
            hours = try { plannedHours(l.daily(Reports.dayStart() - 28L * 86_400_000L, 28)) } catch (_: Exception) { DEFAULT_HOURS }
            hoursAt = v
        }
        val from = Reports.todayFrom(ctx)
        val jobs = Reports.rawJobs(ctx).filter { it.optLong("accepted") >= from }
        val account = try { Ledger.summary(ctx, l.now) } catch (_: Exception) { null }
        return Snap(l.now, v, today, Reports.live(l), Reports.week(l), weekDays, target,
            dayOf(today, target, hours).copy(balance = account?.balance), l.pendingFrom > 0L, jobs, account)
    }

    /**
     * Gün sonu özetinin verisi ([DayEnd], [DayEndScreen]). [day]: günün özeti (aynı net tanımı, bakiye dahil);
     * [totals]: düşülenlerin dökümü; [from]–[to]: günün başı ve son vardiyanın bitişi (vardiya açıksa şimdi);
     * [jobs]: günün işleri (kabul anı, işin neti; iptaller yok); [open]: gün hâlâ açık (kapatılabilir).
     */
    class End(
        val day: Day, val totals: Earnings.Totals, val from: Long, val to: Long,
        val jobs: List<Pair<Long, Double>>, val open: Boolean, val shiftOn: Boolean,
    )

    /**
     * Gün sonu özetini hesaplar: gün açıksa o gün, kapalıysa SON KAPATILAN gün (kapanıştan sonra girilen gider
     * "sıradaki gün"e yazılır; özet yine kapanan günü gösterir). Dosya okur: arka planda çağrılır.
     */
    fun dayEnd(ctx: Context, now: Long = System.currentTimeMillis()): End {
        val l = Reports.load(ctx)
        val title = "Gün sonu özeti"
        val s = WorkDay.start(ctx)
        val ls = WorkDay.lastStart(ctx); val le = WorkDay.lastEnd(ctx)
        val shiftOn = Tracker.shiftActive
        val t: Earnings.Totals; val from: Long; val to: Long
        when {
            s > 0L -> {
                t = l.workDay(title, Earnings.Span(s, Long.MAX_VALUE, WorkDay.expFrom(ctx)))
                from = s; to = if (shiftOn) now else maxOf(WorkDay.lastShiftEnd(ctx), s)
            }
            ls > 0L && le >= ls -> {
                t = l.workDay(title, Earnings.Span(ls, le, WorkDay.lastExpFrom(ctx)))
                from = ls; to = le
            }
            else -> { t = Reports.today(ctx, l); from = t.from; to = now }
        }
        val upTo = if (s > 0L) Long.MAX_VALUE else to
        val jobs = Reports.rawJobs(ctx).filter { it.optLong("accepted") in from..upTo && it.optString("status") != "iptal" }
            .map { o -> o.optLong("accepted") to o.optDouble("net", Double.NaN).let { n -> if (n.isNaN()) o.optDouble("passenger", 0.0) else n } }
        val target = Prefs(ctx).effectiveDailyTarget.toDouble().coerceAtLeast(0.0)
        val balance = try { Ledger.summary(ctx, now).balance } catch (_: Exception) { null }
        return End(dayOf(t, target, hours).copy(balance = balance), t, from, to, jobs, s > 0L, shiftOn)
    }

    /** Testler ve sıfırlama için: bellekteki görüntüyü unutur. */
    fun clear() { snap = null; hoursAt = -1L; autoTargetTried = false }
}
