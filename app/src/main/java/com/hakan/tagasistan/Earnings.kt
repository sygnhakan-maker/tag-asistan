package com.hakan.tagasistan

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Kazanç tablosu: Brüt / Gider / Net hesabının tek yeri. Android'e ve dosyalara dokunmaz;
 * kayıtlar düz veri olarak verilir, hesap testlerle sınanır ([Reports] dosyaları okuyup buraya verir).
 *
 *  Brüt  = yolcudan alınan + bahşiş (havale fazlası) − eksik ödenen + Martı bonusu
 *  Gider = yakılan yakıt (km × ₺/km) + Martı payı + diğer İŞ giderleri
 *  Net   = Brüt − Gider
 *
 * 18.12 kaydı (v0.9.79 taraması): "net" her yerde bu tek tanımdır (ana ekran, perde, baloncuk, araç, vardiya özeti).
 * Kişisel harcama (market gibi karttan yakalananlar) ödenenlerde görünür ama neti düşürmez ([Expense.business]).
 *
 * Pompada ödenen para (depo) gider değildir: yakıt, yakıldıkça km üzerinden düşer. Haftalık paket yedi
 * takvim gününe bölünür. Eski "ödenen para" hesabı [Totals.kasa] olarak bilgi satırında durur.
 */
object Earnings {
    /** Neyin hesabı: tek vardiya, çalışma günü ya da takvim aralığı (hafta, ay). */
    enum class Kind { SHIFT, WORKDAY, CALENDAR }

    const val FUEL_CAT = "Yakıt"
    const val PKG_CAT = "Martı"
    const val WEEKLY = "haftalık"
    /** Vardiyanın GPS km'si bundan azsa ölçülmemiş sayılır, işlerin km'sine bakılır. */
    const val MIN_GPS_KM = 0.5
    /** İşin GPS km'si bundan azsa ölçülmemiş sayılır ([Tracker] ile aynı eşik). */
    private const val MIN_JOB_GPS_KM = 0.3
    private const val WEEK_DAYS = 7

    /** Litre fiyatı (₺/L) ve tüketim (L/100 km). */
    data class Fuel(val price: Double, val consumption: Double) {
        val tlPerKm: Double get() = price * consumption / 100.0
    }

    // Olağan sınırlar. Kapanan her vardiya o anki litre fiyatını ve tüketimi kendi kaydına yazar ve bir daha
    // yeniden fiyatlanmaz: yanlış yazılmış bir litre (ör. 4,19 yerine 41,9) kalıcı yanlış yakıt gideri olur.
    // Bu yüzden sınır dışı değer ayar olmaz; alım yine de yazıldığı gibi kaydedilir.
    /** Litre fiyatı alt sınırı, ₺/L. */
    const val PRICE_MIN = 20.0
    /** Litre fiyatı üst sınırı, ₺/L. */
    const val PRICE_MAX = 300.0
    /** Tüketim alt sınırı, L/100 km. */
    const val CONS_MIN = 3.0
    /** Tüketim üst sınırı, L/100 km. */
    const val CONS_MAX = 25.0

    /** Litre fiyatı ayar olacak kadar olağan mı ([PRICE_MIN]–[PRICE_MAX]). */
    fun priceOk(price: Double): Boolean = price.isFinite() && price >= PRICE_MIN && price <= PRICE_MAX
    /** Tüketim ayar olacak kadar olağan mı ([CONS_MIN]–[CONS_MAX]). */
    fun consumptionOk(cons: Double): Boolean = cons.isFinite() && cons >= CONS_MIN && cons <= CONS_MAX

    /**
     * Yakıt alımından çıkan litre fiyatı olağan değilse sürücüye söylenecek cümle, olağansa null.
     * "Litre fiyatı ₺838,00 çıktı, olağan değil; yakıt hesabı eski fiyatla sürüyor. Litreyi kontrol et."
     */
    fun priceWarning(amount: Double, liters: Double): String? {
        if (amount <= 0.0 || liters <= 0.0) return null
        val p = amount / liters
        return if (priceOk(p)) null
        else "Litre fiyatı ₺${f2(p)} çıktı, olağan değil; yakıt hesabı eski fiyatla sürüyor. Litreyi kontrol et."
    }

    /**
     * Martı paketinin bittiği an: haftalık 7 gün, günlük 24 saat, 3 saatlik 3 saat (alındığı andan). Tür
     * bilinmiyorsa 0.
     */
    fun pkgEnd(start: Long, type: String): Long {
        if (start <= 0L) return 0L
        val h = when {
            type.contains("hafta", true) -> 7 * 24
            type.contains("3 saat", true) || type.startsWith("3", true) -> 3
            type.contains("gün", true) -> 24
            else -> return 0L
        }
        return start + h * 3_600_000L
    }

    /**
     * Martı'ya ödenen tutardan paket türü: önce daha önce alınan paketlerin tutarı (±%3), yoksa olağan fiyat aralığı
     * (3 saatlik ≤ ₺400, günlük ₺600–₺2.000, haftalık ≥ ₺3.000). Anlaşılmazsa null (sürücü seçer).
     */
    fun guessPkgType(amount: Double, last: Map<String, Double>): String? {
        if (amount <= 0.0) return null
        last.entries.firstOrNull { (_, a) -> a > 0 && abs(a - amount) <= a * 0.03 + 1.0 }?.let { return it.key }
        return when {
            amount <= 400.0 -> "3 saatlik"
            amount in 600.0..2000.0 -> "günlük"
            amount >= 3000.0 -> "haftalık"
            else -> null
        }
    }

    /** "2 gün 5 sa kaldı" / "3 sa 10 dk kaldı" / "Bitti". */
    fun remaining(end: Long, now: Long): String {
        val m = (end - now) / 60_000L
        return when {
            end <= 0L -> ""
            m <= 0L -> "Bitti"
            m >= 24 * 60 -> "${m / (24 * 60)} gün ${(m % (24 * 60)) / 60} sa kaldı"
            m >= 60 -> "${m / 60} sa ${m % 60} dk kaldı"
            else -> "$m dk kaldı"
        }
    }

    /** Vardiya kaydı. [fuel]: vardiya kapanırken saklanan yakıt hesabı; eski kayıtlarda ve açık vardiyada null. */
    data class Shift(
        val start: Long, val end: Long,
        val emptyKm: Double, val pickupKm: Double, val tripKm: Double,
        val fuel: Fuel? = null,
        /** "Müsait değil"ken gidilen yol: boş km'ye girmez, yakıtı yine sayılır. */
        val personalKm: Double = 0.0,
    ) {
        val gpsKm: Double get() = emptyKm + pickupKm + tripKm
    }

    /** İş kaydı. [done]: tamamlandı (iptal değil). [passenger]: yolcunun borcu. */
    data class Job(
        val accepted: Long, val done: Boolean,
        val passenger: Double, val bonus: Double,
        val gpsKm: Double, val offerKm: Double,
    )

    /** Bir işle eşleşmiş gelen havale ([job] = işin kabul zamanı). */
    data class Transfer(val t: Long, val job: Long, val amount: Double)

    /** Bankaya gelen her para (eşleşsin eşleşmesin). */
    data class Incoming(val t: Long, val amount: Double)

    /** Harcama satırı. [pkg]: Martı paketinin türü; [liters]: yakıt alımının litresi (yazıldıysa). */
    data class Expense(
        val t: Long, val amount: Double, val category: String,
        val pkg: String = "", val liters: Double = 0.0,
        /** İş gideri mi: yalnız iş giderleri neti düşürür. Yakıt ve Martı her zaman iş gideridir. */
        val business: Boolean = true,
    )

    /** Çalışma günü: [end] açık günde Long.MAX_VALUE; [expFrom]: giderlerinin sayılmaya başladığı an (önceki günün kapanışı). */
    data class Span(val start: Long, val end: Long, val expFrom: Long = start)

    /**
     * [from]–[to]: dönem ([to] açık dönemde Long.MAX_VALUE). [expFrom]: harcamaların sayılmaya başladığı an
     * (çalışma gününde bir önceki günün kapanışı). [now]: açık takvim döneminde haftalık paketin bugüne kadarki
     * günleri sayılır. Listeler süzülmeden verilir (bütün kayıtlar); dönem burada uygulanır.
     * [fuel]: şimdiki ayar; yakıt hesabı saklanmamış vardiyalarda kullanılır.
     */
    data class Input(
        val title: String, val kind: Kind,
        val from: Long, val to: Long = Long.MAX_VALUE, val expFrom: Long = from,
        val now: Long,
        val shifts: List<Shift>, val jobs: List<Job>,
        val transfers: List<Transfer>, val incoming: List<Incoming>,
        val expenses: List<Expense>,
        val fuel: Fuel,
        val zone: TimeZone = TimeZone.getDefault(),
        /** Haftalık paketin payı bu döneme yazılmaz (aynı günün payı başka yerde bir kez sayılıyor). */
        val skipWeekly: Boolean = false,
        /** Harcamaların sayılmasının bittiği an (çalışma gününe yaslanmış haftada [to]'dan farklı olabilir). */
        val expTo: Long = to,
        /** Takvim aralığında haftalık paketin günleri bu sınırlara göre sayılır (dönem çalışma gününe yaslansa da). */
        val calFrom: Long = from, val calTo: Long = to,
    )

    data class Totals(
        val title: String, val kind: Kind, val from: Long, val to: Long,
        val shifts: Int, val onlineMin: Long,
        val emptyKm: Double, val pickupKm: Double, val tripKm: Double,
        val jobsDone: Int, val jobsCancel: Int,
        /** Tamamlanan işlerde yolcunun borcu. */
        val passenger: Double,
        /** Havaleyle ödenen işlerde borçtan fazla gelen. */
        val tips: Double,
        /** Havaleyle ödenen işlerde borçtan eksik gelen (artı sayı). */
        val shortfall: Double,
        /** Martı'nın uzak eşleşme bonusu. */
        val bonus: Double,
        /** Nakit: havalesi eşleşmeyen işlerin borcu. */
        val cash: Double,
        /** Havale: işlerle eşleşen gelen paralar. */
        val transfer: Double,
        /** Dönemde gelen ama hiçbir işle eşleşmeyen havaleler: tabloya katılmaz, bilgi. */
        val unmatchedIn: Double, val unmatchedCount: Int,
        /** Yakıt hesabına giren km (GPS; ölçülmediyse işlerin km'si), yakılan litre ve tutarı. */
        val fuelKm: Double, val fuelLiters: Double, val fuelBurned: Double,
        /** En az bir vardiyada GPS km'si yoktu, işlerin km'si kullanıldı. */
        val fuelFromJobs: Boolean,
        /** Dönemdeki vardiyaların yakıt hesabı; vardiyalar farklı hesapla kapandıysa null (ortalama için [tlPerKm]). */
        val fuel: Fuel?,
        /** Martı payı: 3 saatlik / günlük paketler tam, haftalık paket günlere bölünmüş. */
        val martiShare: Double,
        /** Haftalık paket(ler)den bu döneme düşen gün sayısı. */
        val weeklyDays: Int,
        /** Dönemde ÖDENEN harcamalar, kategoriye göre (pompa ve paket ödemeleri dahil): gider değil, kasa bilgisi. */
        val paid: Map<String, Double> = emptyMap(),
        /** Kategori başına kaç alım yapıldı. */
        val counts: Map<String, Int> = emptyMap(),
        /** Depoya alınan yakıtın litresi (litresi yazılan alımlar). */
        val tankLiters: Double = 0.0,
        /** "Müsait değil"ken gidilen yol (mola, şahsi iş): boş gezme oranına girmez. */
        val personalKm: Double = 0.0,
        /** Dönemde ödenen KİŞİSEL harcamalar, kategoriye göre ([paid]'in içindedir): nete girmez. */
        val personalPaid: Map<String, Double> = emptyMap(),
    ) {
        val gpsKm: Double get() = emptyKm + pickupKm + tripKm
        val emptyShare: Double get() = if (gpsKm > 0) emptyKm / gpsKm * 100 else 0.0
        val hours: Double get() = onlineMin / 60.0

        /** Brüt: işlerden gelen para. */
        val gross: Double get() = passenger + tips - shortfall + bonus
        /** Kişisel harcamalar (yakıt alımı ve Martı dışı): ödenenlerde görünür, neti düşürmez. */
        val personal: Double get() = personalPaid.filterKeys { it != FUEL_CAT && it != PKG_CAT }.values.sum()
        /** Diğer İŞ giderleri, kategoriye göre (yakıt alımı ve Martı paketi dışı; kişiseller ayıklanmış). */
        val otherByCat: Map<String, Double> get() = paid.filterKeys { it != FUEL_CAT && it != PKG_CAT }
            .mapValues { (k, v) -> v - (personalPaid[k] ?: 0.0) }.filterValues { it > 0.005 }
        /** Diğer giderler: yakıt alımı ve Martı paketi dışındaki İŞ harcamaları. */
        val other: Double get() = otherByCat.values.sum()
        /** Gider: yakılan yakıt + Martı payı + diğer iş giderleri. */
        val cost: Double get() = fuelBurned + martiShare + other
        /** Net = Brüt − Gider: tek tanım (vardiya, gün, hafta, ay; ana ekran, perde, baloncuk, araç). */
        val net: Double get() = gross - cost
        /** Yakıt sonrası: brüt − yakılan yakıt (paket ve diğer giderler düşülmeden). "Net" değildir; ayrı satırdır. */
        val shiftProfit: Double get() = gross - fuelBurned
        val netPerHour: Double get() = if (onlineMin > 0) net / hours else 0.0
        val grossPerHour: Double get() = if (onlineMin > 0) gross / hours else 0.0
        val shiftProfitPerHour: Double get() = if (onlineMin > 0) shiftProfit / hours else 0.0
        /** Ortalama ₺/km (yakılan yakıt ÷ km). */
        val tlPerKm: Double get() = if (fuelKm > 0) fuelBurned / fuelKm else (fuel?.tlPerKm ?: 0.0)

        /** Depoya alınan yakıt: pompada ödenen. Gider değil. */
        val tankPaid: Double get() = paid[FUEL_CAT] ?: 0.0
        /** Martı'ya ödenen (paketler tam tutarıyla). */
        val pkgPaid: Double get() = paid[PKG_CAT] ?: 0.0
        /** Dönemde ödenen her şey. */
        val paidTotal: Double get() = paid.values.sum()
        /** Kasa: cebe giren (bonus hariç) − ödenen. Bilgi satırı. */
        val kasa: Double get() = passenger + tips - shortfall - paidTotal
    }

    // ------------------------------------------------------------ hesap

    private fun dayStart(t: Long, zone: TimeZone): Long = Calendar.getInstance(zone).apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun addDays(dayStart: Long, n: Int, zone: TimeZone): Long = Calendar.getInstance(zone).apply {
        timeInMillis = dayStart; add(Calendar.DAY_OF_YEAR, n)
    }.timeInMillis

    /** İşin yakıt hesabına giren km'si: GPS ölçtüyse o; ölçmediyse biten işte teklif km'si, iptalde 0. */
    private fun jobKm(j: Job): Double = when {
        j.gpsKm > MIN_JOB_GPS_KM -> j.gpsKm
        !j.done -> j.gpsKm.coerceAtLeast(0.0)
        else -> j.offerKm.coerceAtLeast(0.0)
    }

    /**
     * Haftalık paketin bu döneme düşen gün sayısı. Paket, alındığı takvim gününden başlayarak 7 güne bölünür.
     *  - Vardiya / çalışma günü: başladığı takvim günü bu 7 günün içindeyse 1 gün.
     *  - Takvim aralığı: 7 günden aralığın içinde kalanlar (açık dönemde yalnız başlamış günler).
     * Dönem bittikten sonra alınan paket o döneme yazılmaz (kapanmış günün hesabı sonradan değişmesin).
     */
    private fun weeklyDays(i: Input, boughtAt: Long): Int {
        if (i.skipWeekly) return 0
        if (boughtAt >= (if (i.kind == Kind.CALENDAR) i.calTo else i.to)) return 0
        val w0 = dayStart(boughtAt, i.zone)
        return when (i.kind) {
            Kind.CALENDAR -> {
                val end = minOf(i.calTo, if (i.now == Long.MAX_VALUE) i.now else i.now + 1)
                (0 until WEEK_DAYS).count { k ->
                    val d = addDays(w0, k, i.zone)
                    d < end && addDays(w0, k + 1, i.zone) > i.calFrom
                }
            }
            else -> {
                val d = dayStart(i.from, i.zone)
                if (d >= w0 && d < addDays(w0, WEEK_DAYS, i.zone)) 1 else 0
            }
        }
    }

    fun compute(i: Input): Totals {
        // --- Vardiyalar: süre ve km; dönem sınırını aşan vardiya, döneme düşen payı kadar sayılır.
        var n = 0
        var onlineMs = 0L
        var empty = 0.0; var pick = 0.0; var trip = 0.0; var personal = 0.0
        var fuelKm = 0.0; var liters = 0.0; var burned = 0.0
        var fromJobs = false
        val used = HashSet<Fuel>()
        for (s in i.shifts) {
            val st = s.start
            val en = s.end.coerceAtLeast(st)
            val a: Long; val b: Long; val part: Double
            if (en > st) {
                a = maxOf(st, i.from); b = minOf(en, i.to)
                if (b <= a) continue
                part = (b - a).toDouble() / (en - st).toDouble()
            } else {
                if (st < i.from || st >= i.to) continue
                a = st; b = en; part = 1.0
            }
            n++
            onlineMs += b - a
            empty += s.emptyKm * part; pick += s.pickupKm * part; trip += s.tripKm * part
            personal += s.personalKm * part
            // Yakıt: GPS km (şahsi yol dahil, yakıt yine yanar); ölçülmediyse vardiyanın işlerinin km'si
            var km = s.gpsKm + s.personalKm
            if (km < MIN_GPS_KM) {
                val byJobs = i.jobs.filter { it.accepted in st..en }.sumOf { jobKm(it) }
                if (byJobs > km) { km = byJobs; fromJobs = true }
            }
            km *= part
            val f = s.fuel ?: i.fuel
            fuelKm += km
            liters += km * f.consumption / 100.0
            burned += km * f.tlPerKm
            if (km > 0) used += f
        }

        // --- İşler ve ödemeleri
        val jobs = i.jobs.filter { it.accepted >= i.from && it.accepted < i.to }
        val done = jobs.filter { it.done }
        // Havale yalnız kayıtlarda tamamlanmış görünen bir işe aitse işin ödemesidir. Sürmekte olan işle eşleşip
        // sonra iptal olan (ya da hiç kaydedilmeyen) işin havalesi hem tablodan hem "Eşleşmeyen havale"den
        // kayboluyordu: böyle havale eşleşmemiş sayılır.
        val doneAt = i.jobs.filter { it.done }.map { it.accepted }.toHashSet()
        val (matched, orphan) = i.transfers.partition { it.job in doneAt }
        val paidBy = HashMap<Long, Double>()
        matched.forEach { paidBy[it.job] = (paidBy[it.job] ?: 0.0) + it.amount }
        var passenger = 0.0; var tips = 0.0; var shortfall = 0.0; var cash = 0.0; var transfer = 0.0
        for (j in done) {
            val got = paidBy[j.accepted]
            if (got == null) {
                passenger += j.passenger; cash += j.passenger
            } else {
                // Borç okunamadıysa (0) gelen havale borcun kendisidir, bahşiş değil
                val owed = if (j.passenger > 0) j.passenger else got
                passenger += owed; transfer += got
                if (got >= owed) tips += got - owed else shortfall += owed - got
            }
        }
        fun same(a: Long, x: Double, b: Long, y: Double) = a == b && abs(x - y) < 0.005
        val unmatched = i.incoming.filter { inc ->
            inc.t >= i.from && inc.t < i.to && matched.none { same(it.t, it.amount, inc.t, inc.amount) }
        }.map { it.t to it.amount } +
            // Gelen para kaydı olmayan (eski) eşleşmesiz havale de bilgi satırına girer
            orphan.filter { o ->
                o.t >= i.from && o.t < i.to && i.incoming.none { same(it.t, it.amount, o.t, o.amount) }
            }.map { it.t to it.amount }

        // --- Harcamalar
        val inPeriod = i.expenses.filter { it.t >= i.expFrom && it.t < i.expTo }
        val byCat = inPeriod.groupBy { it.category.ifBlank { "Diğer" } }
        // 18.12 kaydı: kişisel harcama (karttan yakalanan market vb.) neti düşürmez; yakıt ve Martı hep iş gideridir
        val personalByCat = inPeriod.filter { !it.business && it.category != FUEL_CAT && it.category != PKG_CAT }
            .groupBy { it.category.ifBlank { "Diğer" } }
        var marti = 0.0
        var weekly = 0
        for (e in i.expenses) {
            if (e.category != PKG_CAT) continue
            if (e.pkg == WEEKLY) {
                val d = weeklyDays(i, e.t)
                weekly += d
                marti += e.amount / WEEK_DAYS * d
            } else if (e.t >= i.expFrom && e.t < i.expTo) marti += e.amount
        }

        return Totals(
            title = i.title, kind = i.kind, from = i.from, to = i.to,
            shifts = n, onlineMin = onlineMs / 60_000,
            emptyKm = empty, pickupKm = pick, tripKm = trip, personalKm = personal,
            jobsDone = done.size, jobsCancel = jobs.size - done.size,
            passenger = passenger, tips = tips, shortfall = shortfall,
            bonus = done.sumOf { it.bonus },
            cash = cash, transfer = transfer,
            unmatchedIn = unmatched.sumOf { it.second }, unmatchedCount = unmatched.size,
            fuelKm = fuelKm, fuelLiters = liters, fuelBurned = burned, fuelFromJobs = fromJobs,
            fuel = when (used.size) { 0 -> i.fuel; 1 -> used.first(); else -> null },
            martiShare = marti, weeklyDays = weekly,
            paid = byCat.mapValues { (_, l) -> l.sumOf { it.amount } },
            counts = byCat.mapValues { (_, l) -> l.size },
            tankLiters = inPeriod.filter { it.category == FUEL_CAT }.sumOf { it.liters.coerceAtLeast(0.0) },
            personalPaid = personalByCat.mapValues { (_, l) -> l.sumOf { it.amount } },
        )
    }

    // ------------------------------------------------------------ çalışma gününe göre gün gün

    private fun mergeMaps(a: Map<String, Double>, b: Map<String, Double>) = (a.keys + b.keys).associateWith { (a[it] ?: 0.0) + (b[it] ?: 0.0) }

    /** İki dönemin toplamı (aynı takvim gününe düşen çalışma günleri için). Başlık ve sınırlar [a]'dan. */
    fun plus(a: Totals, b: Totals): Totals = a.copy(
        shifts = a.shifts + b.shifts, onlineMin = a.onlineMin + b.onlineMin,
        emptyKm = a.emptyKm + b.emptyKm, pickupKm = a.pickupKm + b.pickupKm, tripKm = a.tripKm + b.tripKm,
        jobsDone = a.jobsDone + b.jobsDone, jobsCancel = a.jobsCancel + b.jobsCancel,
        passenger = a.passenger + b.passenger, tips = a.tips + b.tips, shortfall = a.shortfall + b.shortfall,
        bonus = a.bonus + b.bonus, cash = a.cash + b.cash, transfer = a.transfer + b.transfer,
        unmatchedIn = a.unmatchedIn + b.unmatchedIn, unmatchedCount = a.unmatchedCount + b.unmatchedCount,
        fuelKm = a.fuelKm + b.fuelKm, fuelLiters = a.fuelLiters + b.fuelLiters, fuelBurned = a.fuelBurned + b.fuelBurned,
        fuelFromJobs = a.fuelFromJobs || b.fuelFromJobs, fuel = if (a.fuel == b.fuel) a.fuel else null,
        martiShare = a.martiShare + b.martiShare, weeklyDays = a.weeklyDays + b.weeklyDays,
        paid = mergeMaps(a.paid, b.paid),
        counts = (a.counts.keys + b.counts.keys).associateWith { (a.counts[it] ?: 0) + (b.counts[it] ?: 0) },
        tankLiters = a.tankLiters + b.tankLiters, personalKm = a.personalKm + b.personalKm,
        personalPaid = mergeMaps(a.personalPaid, b.personalPaid),
    )

    /**
     * Okunmuş kayıtların tamamı + çalışma günleri: bütün dönemler aynı kayıtlardan, dosyaya dokunmadan hesaplanır.
     * [spans]: kapatılmış günler ve (varsa) açık gün. [pendingFrom]: gün kapalıyken son kapanıştan sonra gider
     * girildiyse o an (sıradaki günün gideri), yoksa 0.
     *
     * 18.12 kaydı (v0.9.79 taraması): "Bugün" çalışma günüydü, hafta çubukları, hafta toplamı ve otomatik hedef takvim
     * günü: gece yarısını geçen günün işleri ikiye bölünüyordu. Artık her yerde çalışma günü; bir çalışma günü,
     * başladığı takvim gününün sütununa yazılır. Haftalık paketin payı her takvim gününe bir kez düşer.
     */
    data class Book(
        val now: Long,
        val shifts: List<Shift>, val jobs: List<Job>,
        val transfers: List<Transfer>, val incoming: List<Incoming>,
        val expenses: List<Expense>, val fuel: Fuel,
        val spans: List<Span> = emptyList(), val pendingFrom: Long = 0L,
        val zone: TimeZone = TimeZone.getDefault(),
    ) {
        fun period(
            title: String, kind: Kind, from: Long, to: Long = Long.MAX_VALUE, expFrom: Long = from,
            skipWeekly: Boolean = false, expTo: Long = to, calFrom: Long = from, calTo: Long = to,
        ): Totals = compute(Input(title, kind, from, to, expFrom, now, shifts, jobs, transfers, incoming, expenses, fuel, zone,
            skipWeekly, expTo, calFrom, calTo))

        private val sorted: List<Span> by lazy { spans.sortedBy { it.start } }
        /** Çalışma günü kaydının başladığı an: öncesi (eski kayıtlar) takvim gününe göre sayılır. */
        private val logFrom: Long by lazy { sorted.minOfOrNull { minOf(it.start, it.expFrom) } ?: Long.MAX_VALUE }

        /** Aynı takvim gününde daha önce başlamış bir çalışma günü var mı (haftalık pay ikinci kez düşülmesin). */
        fun earlierSameDate(start: Long): Boolean {
            val d = dayStart(start, zone)
            return sorted.any { it.start < start && dayStart(it.start, zone) == d }
        }

        /** Çalışma günü: haftalık pay, aynı takvim gününde ikinci günse yazılmaz. */
        fun workDay(title: String, s: Span): Totals = period(
            title, Kind.WORKDAY, s.start, if (s.end == Long.MAX_VALUE) s.end else s.end + 1, s.expFrom,
            skipWeekly = earlierSameDate(s.start),
        )

        /** Vardiya: aynı tanımla net. Günün ilk vardiyası günün giderlerini ve paket payını taşır; sonrakiler yalnız kendi arasını. */
        fun shift(title: String, start: Long, to: Long = Long.MAX_VALUE): Totals {
            val day = sorted.lastOrNull { it.start <= start && start <= it.end }
            val prevEnd = if (day == null) null else shifts.filter { it.start >= day.start && it.start < start }.maxOfOrNull { it.end }
            return when {
                day == null -> period(title, Kind.SHIFT, start, to)
                prevEnd == null -> period(title, Kind.SHIFT, start, to, expFrom = minOf(day.expFrom, start), skipWeekly = earlierSameDate(day.start))
                else -> period(title, Kind.SHIFT, start, to, expFrom = minOf(prevEnd + 1, start), skipWeekly = true)
            }
        }

        /** [a] takvim gününe düşen haftalık paket payı (tutar, paket sayısı): gün başladıysa, pakette 7 günün biriyse. */
        private fun weeklyOn(a: Long): Pair<Double, Int> {
            if (a > now) return 0.0 to 0
            var sum = 0.0; var n = 0
            for (e in expenses) {
                if (e.category != PKG_CAT || e.pkg != WEEKLY) continue
                val w0 = dayStart(e.t, zone)
                if (a >= w0 && a < addDays(w0, WEEK_DAYS, zone)) { sum += e.amount / WEEK_DAYS; n++ }
            }
            return sum to n
        }

        /**
         * [from] gününden başlayarak [days] günün hesabı (grafik, hafta toplamı, otomatik hedef). Her sütun: o takvim
         * gününde BAŞLAYAN çalışma günleri (gece yarısını geçse de bütün olarak) + o güne düşen haftalık paket payı.
         * Çalışma günü kaydından önceki eski kayıtlar takvim gününe göre sayılır.
         */
        fun daily(from: Long, days: Int): List<Totals> {
            val d0 = dayStart(from, zone)
            return (0 until days).map { k ->
                val a = addDays(d0, k, zone); val b = addDays(d0, k + 1, zone)
                val parts = ArrayList<Totals>()
                if (a < logFrom) parts += period("Gün", Kind.CALENDAR, a, minOf(b, logFrom), skipWeekly = true)
                sorted.filter { it.start >= a && it.start < b }.forEach {
                    parts += period("Gün", Kind.WORKDAY, it.start, if (it.end == Long.MAX_VALUE) it.end else it.end + 1, it.expFrom, skipWeekly = true)
                }
                if (pendingFrom > 0L && sorted.isNotEmpty() && now >= a && now < b) {
                    parts += period("Gün", Kind.WORKDAY, pendingFrom, skipWeekly = true)
                }
                val base = if (parts.isEmpty()) period("Gün", Kind.CALENDAR, a, a, skipWeekly = true) else parts.reduce { x, y -> plus(x, y) }
                val (share, n) = weeklyOn(a)
                base.copy(from = a, to = b, martiShare = base.martiShare + share, weeklyDays = base.weeklyDays + n)
            }
        }

        /** Takvim sınırının çalışma gününe yaslanmışı: sınırı aşan gün, başladığı tarafta kalır. (işlerin sınırı, giderlerin sınırı) */
        private fun edge(c: Long): Pair<Long, Long> {
            if (c == Long.MAX_VALUE) return c to c
            val prev = sorted.lastOrNull { it.start < c } ?: return c to c
            // Açık gün sınırı aşmışsa: şu ana kadarki her şey o günün, bu döneme henüz bir şey düşmedi
            val end = if (prev.end == Long.MAX_VALUE) maxOf(now, c) else prev.end
            return maxOf(c, end + 1) to (end + 1)
        }

        /** Hafta / ay: takvim aralığı, sınırları çalışma gününe yaslanmış ([daily] sütunlarının toplamıyla aynı kural). */
        fun calendar(title: String, calFrom: Long, calTo: Long = Long.MAX_VALUE): Totals {
            val (f, xf) = edge(calFrom); val (t, xt) = edge(calTo)
            return period(title, Kind.CALENDAR, minOf(f, t), t, expFrom = minOf(xf, xt), expTo = xt, calFrom = calFrom, calTo = calTo)
        }
    }

    // ------------------------------------------------------------ yazı

    private val tr = Locale("tr", "TR")

    /** Telefonda, perdede, araç ekranında ve raporda aynı para yazımı: "₺1.183", "−₺1.400". */
    fun money(v: Double): String = (if (v.roundToInt() < 0) "−₺" else "₺") + String.format(tr, "%,d", abs(v.roundToInt()))
    /** 50'nin katına yuvarlar (hedef gibi akılda kalacak sayılar için). */
    fun round50(v: Double): Double = Math.round(v / 50.0) * 50.0
    fun km(v: Double): String = String.format(tr, "%.1f km", v)
    fun hm(min: Long): String = "${min / 60} sa ${min % 60} dk"
    private fun f1(v: Double) = String.format(tr, "%.1f", v)
    private fun f2(v: Double) = String.format(tr, "%.2f", v)
    private fun fmt(pattern: String, zone: TimeZone) = SimpleDateFormat(pattern, tr).apply { timeZone = zone }

    private const val COL = 34
    /** Rapor satırı: ad solda, tutar sağa yaslı (eş aralıklı yazıda alt alta gelir). */
    private fun row(label: String, value: String, note: String = "") =
        label + value.padStart((COL - label.length).coerceAtLeast(value.length + 1)) + (if (note.isBlank()) "" else "   $note") + "\n"

    /** "Yakıt hesabı: ₺83,40/L × 6,0 L/100 km = ₺5,00/km" */
    fun fuelLine(t: Totals): String = t.fuel?.let {
        "Yakıt hesabı: ₺${f2(it.price)}/L × ${f1(it.consumption)} L/100 km = ₺${f2(it.tlPerKm)}/km"
    } ?: "Yakıt hesabı: ortalama ₺${f2(t.tlPerKm)}/km (her vardiya kendi fiyatı ve tüketimiyle)"

    /** "Depoya alınan yakıt: ₺3.495 (41,9 L) — gidere yazılmaz, yaktıkça düşer." Alım yoksa boş. */
    fun tankLine(t: Totals): String =
        if (t.tankPaid <= 0.0) ""
        else "Depoya alınan yakıt: ${money(t.tankPaid)}" + (if (t.tankLiters > 0) " (${f1(t.tankLiters)} L)" else "") +
            " — gidere yazılmaz, yaktıkça düşer."

    /** Ayrıntılı rapor (eş aralıklı yazı): Raporlar sekmesi, dışa aktarılan dosya ve yapay zekâ yorumu. */
    fun text(t: Totals, now: Long, zone: TimeZone = TimeZone.getDefault()): String = buildString {
        val dt = fmt("dd.MM.yyyy HH:mm", zone)
        val toTxt = dt.format(Date(if (t.to == Long.MAX_VALUE) now else t.to))
        append("${t.title}\n${dt.format(Date(t.from))} – $toTxt\n")
        append("────────────────────\n")
        val shift = t.kind == Kind.SHIFT
        // 18.12 kaydı: vardiyada "vardiya kârı" (brüt − yakıt), günde "net" yazıyordu: iki ayrı rakam "net" diye okunuyordu.
        // Artık her dönemde aynı tablo; yakıt sonrası tutar ayrı adla ayrı satırdır.
        append(row("NET KAZANÇ", money(t.net)))
        append(row("BRÜT (işlerden gelen)", money(t.gross)))
        append(row("  Yolcudan alınan", money(t.passenger), "(${t.jobsDone} iş)"))
        append("    nakit ${money(t.cash)} · havale ${money(t.transfer)}\n")
        if (t.tips > 0) append(row("  Bahşiş (havale fazlası)", money(t.tips)))
        if (t.shortfall > 0) append(row("  Eksik ödenen (havale)", money(-t.shortfall)))
        if (t.bonus > 0) append(row("  Martı bonusu", money(t.bonus)))
        val fuelNote = "${km(t.fuelKm)} · ${f1(t.fuelLiters)} L" + (if (t.fuelFromJobs) " (GPS yok: iş km'si)" else "")
        append(row("GİDER", money(t.cost)))
        append(row("  Yakıt (yakılan)", money(t.fuelBurned), fuelNote))
        append(row("  Martı payı", money(t.martiShare), if (t.weeklyDays > 0) "haftalık paket: ${t.weeklyDays} gün × 1/7" else ""))
        append(row("  Diğer (iş gideri)", money(t.other)))
        fun times(k: String) = t.counts[k]?.takeIf { (t.personalPaid[k] ?: 0.0) <= 0.0 }?.let { " ($it alım)" } ?: ""
        t.otherByCat.entries.sortedByDescending { it.value }.forEach { (k, v) ->
            append("    $k: ${money(v)}${times(k)}\n")
        }
        if (shift) append(row("Yakıt sonrası", money(t.shiftProfit), "(brüt − yakıt; net değildir)"))
        if (t.onlineMin > 0) {
            append("Saat başı net ${money(t.netPerHour)} · brüt ${money(t.grossPerHour)} · ${hm(t.onlineMin)}\n")
        }
        if (t.personal > 0) append("Kişisel harcama: ${money(t.personal)} — nete girmez.\n")
        if (!shift) {
            tankLine(t).takeIf { it.isNotBlank() }?.let { append(it + "\n") }
            append("Kasa (cebe giren − ödenen): ${money(t.kasa)}\n")
        }
        if (t.unmatchedCount > 0) append("Eşleşmeyen havale: ${money(t.unmatchedIn)} (${t.unmatchedCount} adet) — tabloya katılmadı.\n")
        append(fuelLine(t) + "\n")
        append("────────────────────\n")
        append("İş: ${t.jobsDone} tamamlandı" + (if (t.jobsCancel > 0) ", ${t.jobsCancel} iptal" else "") + "\n")
        append("Çalışma: ${hm(t.onlineMin)} (${t.shifts} vardiya)\n")
        append("Km (GPS): ${km(t.gpsKm)}\n")
        append("  boş ${km(t.emptyKm)} (%${t.emptyShare.roundToInt()}) · yolcuya ${km(t.pickupKm)} · yolcuyla ${km(t.tripKm)}\n")
        append(
            if (shift) "Net = brüt − yakılan yakıt − Martı payı − iş giderleri (günle aynı tanım). Günün ilk vardiyası günün paket payını taşır.\n"
            else "Yakıt, yakıldıkça km üzerinden düşülür. Diğer giderler: iş gideri olarak yazdıkların; karttan yakalanan kişisel harcama nete girmez.\n"
        )
    }

    /**
     * Vardiya sonu özeti (kayıt satırı ve pencere): "Vardiya 18:14–04:10" + "Net … (brüt … − yakıt … − Martı … − diğer …) · N iş · km · süre".
     * 18.12 kaydı: vardiya özeti de günle aynı net tanımını kullanır.
     */
    fun shiftSummary(t: Totals, end: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val time = fmt("HH:mm", zone)
        return "Vardiya ${time.format(Date(t.from))}–${time.format(Date(end))}\n" +
            "Net ${money(t.net)} (brüt ${money(t.gross)} − yakıt ${money(t.fuelBurned)} − Martı ${money(t.martiShare)} − diğer ${money(t.other)})" +
            " · ${t.jobsDone} iş · ${km(t.fuelKm)} · ${hm(t.onlineMin)}"
    }

    /** Gün sonu özeti: "Gün 14.12.2026 18:14 – 04:10" + "Net … (brüt … − yakıt … − Martı … − diğer …)". */
    fun daySummary(t: Totals, end: Long, zone: TimeZone = TimeZone.getDefault()): String =
        "Gün ${fmt("dd.MM.yyyy HH:mm", zone).format(Date(t.from))} – ${fmt("HH:mm", zone).format(Date(end))}\n" +
            "Net ${money(t.net)} (brüt ${money(t.gross)} − yakıt ${money(t.fuelBurned)} − Martı ${money(t.martiShare)} − diğer ${money(t.other)})"

    // ------------------------------------------------------------ tutar: söz ve iş kaydı

    /**
     * Sesli tutar: "255 lira", kuruşluysa "254 lira 50 kuruş".
     * 18.12 kaydı (v0.9.79 taraması): tutar toInt() ile kırpılıyordu (₺254,99 "254 lira" deniyordu).
     */
    fun spoken(amount: Double): String {
        val kurus = Math.round(amount * 100.0)
        val lira = kurus / 100; val k = (kurus % 100).toInt()
        return if (k == 0) "$lira lira" else "$lira lira $k kuruş"
    }

    /**
     * Havaleyle ödenen işte bahşiş (borçtan fazla gelen). Borç okunamadıysa (0) gelen para borcun kendisidir: bahşiş 0.
     * [compute] ile aynı kural; iş kaydına ve iş listesine yazılır ki liste toplamı brütle tutsun.
     */
    fun tipOf(owed: Double, got: Double): Double = if (owed > 0 && got > owed) Math.round((got - owed) * 100.0) / 100.0 else 0.0

    /** İşten ele geçen: havale geldiyse gelen tutar (bahşiş dahil, eksikse eksiğiyle), gelmediyse borç. Bonus ayrıdır. */
    fun receivedOf(owed: Double, got: Double?): Double = got ?: owed
}
