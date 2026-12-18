package com.hakan.tagasistan

import android.content.Context
import android.location.Location
import org.json.JSONObject
import java.util.Calendar

/**
 * Canlı durum: vardiya, GPS km sayacı, aktif iş ve saat istatistikleri.
 * Km üçe ayrılır: boş (iş ararken), yolcuya giderken, yolcuyla.
 */
object Tracker {
    enum class Phase { NONE, PICKUP, DROPOFF }

    @Volatile var phase = Phase.NONE
        private set

    // --- vardiya
    @Volatile var shiftStart = 0L; private set
    @Volatile var emptyKm = 0.0; private set
    @Volatile var pickupKm = 0.0; private set
    @Volatile var tripKm = 0.0; private set
    /** Vardiya açıkken Martı'da "Müsait değil"ken gidilen yol (mola, şahsi iş): boş km sayılmaz. */
    @Volatile var personalKm = 0.0; private set
    /** Martı'daki durum (servis bildirir). null: bilinmiyor, boş km sayılır. */
    @Volatile var martiAvailable: Boolean? = null
    @Volatile var shiftJobs = 0; private set
    @Volatile var shiftGross = 0.0; private set
    @Volatile var shiftBonus = 0.0; private set
    @Volatile var shiftPayments = 0.0; private set
    @Volatile var lastFixAt = 0L; private set
    private var lastLoc: Location? = null
    /** Son iyi konum (vardiya kapalıyken de güncellenir): hava durumu ve alış noktasına mesafe için. */
    @Volatile var lastLocation: Location? = null; private set
    private var lastSaveAt = 0L

    val shiftActive: Boolean get() = shiftStart > 0L
    val shiftKm: Double get() = emptyKm + pickupKm + tripKm
    /**
     * v0.9.87 durak modu: vardiyadaki bütün GPS km'si (Martı'da Meşgul iken sayılan [personalKm] dahil). İki an arasındaki
     * farkı bir durak işinin km'sidir; vardiya kapalıysa null (GPS yalnız vardiyada çalışır).
     */
    val odometerKm: Double? get() = if (shiftActive) emptyKm + pickupKm + tripKm + personalKm else null

    // --- aktif iş
    private var job: JSONObject? = null
    private var jobKmAtStart = 0.0
    private var jobKmAtPickup = 0.0

    /**
     * Servisin bu işteki akış durumu (alış navigasyonu, yaklaşma, kabul haberi, asistanın gönderdiği mesajlar).
     * 15.12 kaydı: servis 22:21'de iş ortasında yeniden başladı; iş geri yüklendi ama navigasyon anı (navAt) bellekte
     * kaldığı için yaklaşma mesajı, Adresteyim ve Haritalar varış algısı hiç çalışmadı; asistanın kendi mesajları da
     * "Sen yazışırken görüldü" sayıldı. Bu durum canlı kayda yazılır, geri yüklemede servise verilir.
     */
    data class FlowSave(
        val navAt: Long = 0L,
        val nearDone: Boolean = false,
        val nearMsgSent: Boolean = false,
        val contacted: Boolean = false,
        val jobFlowAt: Long = 0L,
        val kabulSentAt: Long = 0L,
        val lastPassengerMsgAt: Long = 0L,
        val sent: List<String> = emptyList(),
        val notified: List<String> = emptyList(),
        /** 16.12 kaydı: Adresteyim yaklaşma mesajından ayrıldı; yaklaşıldı ama Adresteyim hâlâ mesafeyi bekliyor. */
        val arriveWait: Boolean = false,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("navAt", navAt).put("nearDone", nearDone).put("nearMsgSent", nearMsgSent).put("contacted", contacted)
            .put("jobFlowAt", jobFlowAt).put("kabulSentAt", kabulSentAt).put("lastPassengerMsgAt", lastPassengerMsgAt)
            .put("sent", org.json.JSONArray(sent.takeLast(MAX_TEXTS))).put("notified", org.json.JSONArray(notified.takeLast(MAX_TEXTS)))
            .put("arriveWait", arriveWait)

        companion object {
            /** Kayıt şişmesin: işte en çok bu kadar mesaj hatırlanır. */
            const val MAX_TEXTS = 30

            fun fromJson(o: JSONObject?): FlowSave? {
                o ?: return null
                fun list(k: String): List<String> {
                    val a = o.optJSONArray(k) ?: return emptyList()
                    return (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
                }
                return FlowSave(
                    o.optLong("navAt", 0L), o.optBoolean("nearDone", false), o.optBoolean("nearMsgSent", false),
                    o.optBoolean("contacted", false), o.optLong("jobFlowAt", 0L), o.optLong("kabulSentAt", 0L),
                    o.optLong("lastPassengerMsgAt", 0L), list("sent"), list("notified"),
                    o.optBoolean("arriveWait", false),
                )
            }
        }
    }

    /** Süren işin servis akış durumu (iş yokken null). */
    @Volatile var flow: FlowSave? = null
        private set

    /** Servis akış durumu değişti: canlı kayda hemen yazılır (iş yokken yazılmaz). */
    fun saveFlow(ctx: Context, f: FlowSave) {
        if (phase == Phase.NONE || job == null) return
        flow = f
        saveLive(ctx, true)
    }

    // ------------------------------------------------------------ vardiya

    /** Canlı kayıt bu kadar süredir güncellenmediyse vardiya yarım kalmış sayılır ve son kayıt anında kapatılır. */
    private const val STALE_MS = 3 * 3_600_000L

    fun restore(ctx: Context) {
        if (shiftActive) return
        val o = Store.readObj(ctx, Store.LIVE)
        if (o.optLong("start", 0L) <= 0L) return
        shiftStart = o.optLong("start")
        emptyKm = o.optDouble("empty", 0.0); pickupKm = o.optDouble("pickup", 0.0)
        tripKm = o.optDouble("trip", 0.0); personalKm = o.optDouble("personal", 0.0); shiftJobs = o.optInt("jobs", 0)
        shiftGross = o.optDouble("gross", 0.0); shiftBonus = o.optDouble("bonus", 0.0)
        // Süren iş de geri yüklenir: uygulama iş ortasında kapanırsa (güncelleme, çökme) iş kaybolmasın.
        val j = o.optJSONObject("job")
        val ph = try { Phase.valueOf(o.optString("phase", "NONE")) } catch (_: Exception) { Phase.NONE }
        if (j != null && ph != Phase.NONE) {
            job = j; phase = ph
            jobKmAtStart = o.optDouble("jobKmAtStart", shiftKm)
            jobKmAtPickup = o.optDouble("jobKmAtPickup", shiftKm)
            // 15.12 kaydı: navigasyon / yaklaşma / gönderilen mesajlar da geri yüklenir (bkz. [FlowSave])
            flow = FlowSave.fromJson(o.optJSONObject("flow"))
        }
        WorkDay.open(ctx, shiftStart)
        // Telefon vardiya açıkken kapandıysa eski vardiya günler sonra devam etmesin.
        val saved = o.optLong("saved", 0L)
        val now = System.currentTimeMillis()
        if (saved > 0L && now - saved > STALE_MS) {
            Recorder.log(ctx, "VARDİYA", "Yarım kalmış vardiya son kayıt anında kapatıldı")
            if (phase != Phase.NONE) onJobEnded(ctx, cancelled = phase == Phase.PICKUP, endedAt = saved)
            closeShift(ctx, saved)
        } else if (phase != Phase.NONE) {
            Recorder.log(ctx, "YOLCULUK", "Süren iş geri yüklendi (${if (phase == Phase.PICKUP) "yolcuya gidiş" else "yolcuyla"})")
        }
    }

    /** Vardiyayı [end] anında kapatıp dosyaya yazar; vardiya kaydını döner. */
    private fun closeShift(ctx: Context, end: Long): JSONObject {
        // Yakıt hesabı vardiyayla saklanır: fiyat ya da tüketim sonradan değişince eski vardiyanın gideri değişmesin.
        val fuel = Prefs(ctx).fuel
        val o = JSONObject()
            .put("start", shiftStart).put("end", end.coerceAtLeast(shiftStart))
            .put("empty", emptyKm).put("pickup", pickupKm).put("trip", tripKm).put("personal", personalKm)
            .put("jobs", shiftJobs).put("gross", shiftGross).put("bonus", shiftBonus)
            .put("fuelPrice", fuel.price).put("consumption", fuel.consumption).put("tlPerKm", fuel.tlPerKm)
        Store.append(ctx, Store.SHIFTS, o)
        Store.delete(ctx, Store.LIVE)
        // Önce kapat, sonra özet çıkar: yoksa rapor biten vardiyayı bir de "süren vardiya" olarak sayar.
        shiftStart = 0L
        lastLoc = null
        return o
    }

    fun startShift(ctx: Context) {
        if (shiftActive) return
        shiftStart = System.currentTimeMillis()
        emptyKm = 0.0; pickupKm = 0.0; tripKm = 0.0; personalKm = 0.0
        shiftJobs = 0; shiftGross = 0.0; shiftBonus = 0.0; shiftPayments = 0.0
        lastLoc = null
        WorkDay.open(ctx, shiftStart)
        saveLive(ctx, true)
        Recorder.log(ctx, "VARDİYA", "Başladı")
    }

    /** Vardiyayı bitirir, kaydeder ve özet metni döner. */
    fun endShift(ctx: Context): String {
        if (!shiftActive) return ""
        val o = closeShift(ctx, System.currentTimeMillis())
        val summary = Reports.shiftText(ctx, o)
        Recorder.log(ctx, "VARDİYA", "Bitti · " + summary.replace("\n", " · "))
        Reports.updateExpectedKm(ctx)
        // GPS'ten öğrenilenler: hata olsa da vardiya kapanışı etkilenmesin
        try { Reports.updateKmFactors(ctx); Reports.updateAutoTarget(ctx) } catch (_: Exception) {}
        Reports.autoSave(ctx, includeToday = true)
        Prefs(ctx).let { p -> if (p.uploadOnShiftEnd && Uploader.ready(p)) Uploader.upload(ctx, auto = true) }
        return summary
    }

    private fun saveLive(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSaveAt < 30_000) return
        if (!shiftActive) return
        lastSaveAt = now
        val o = JSONObject()
            .put("start", shiftStart).put("empty", emptyKm).put("pickup", pickupKm)
            .put("trip", tripKm).put("personal", personalKm).put("jobs", shiftJobs).put("gross", shiftGross).put("bonus", shiftBonus)
            .put("saved", now).put("phase", phase.name)
        val j = job
        if (j != null && phase != Phase.NONE) {
            try {
                o.put("job", JSONObject(j.toString()))
                    .put("jobKmAtStart", jobKmAtStart).put("jobKmAtPickup", jobKmAtPickup)
                flow?.let { o.put("flow", it.toJson()) }
            } catch (_: Exception) {}
        }
        Store.writeObj(ctx, Store.LIVE, o)
    }

    // ------------------------------------------------------------ GPS

    fun onLocation(ctx: Context, loc: Location) {
        if (!loc.hasAccuracy() || loc.accuracy <= 60f) lastLocation = loc
        if (!shiftActive) return
        if (loc.hasAccuracy() && loc.accuracy > 35f) return
        val prev = lastLoc
        lastLoc = loc
        lastFixAt = System.currentTimeMillis()
        if (prev == null) return
        val dtSec = (loc.time - prev.time) / 1000.0
        if (dtSec <= 0) return
        val straight = prev.distanceTo(loc).toDouble()
        if (straight < 8) return               // yerinde titreşim
        if (straight / dtSec > 45) return      // 160 km/s üstü: hatalı ölçüm
        // Uzun GPS boşluğu (tünel, kapalı otopark): düz çizgi gerçek yoldan kısa, yol payı eklenir
        val m = GpsLearn.gapDistance(straight, dtSec)
        val km = m / 1000.0
        when (phase) {
            Phase.NONE -> if (martiAvailable == false) personalKm += km else emptyKm += km
            Phase.PICKUP -> pickupKm += km
            Phase.DROPOFF -> tripKm += km
        }
        hourAdd(ctx, "km", km)
        hourAdd(ctx, "moveSec", dtSec)
        saveLive(ctx)
    }

    /** Vardiya hizmeti her dakika çağırır. */
    fun tick(ctx: Context) {
        if (!shiftActive) return
        hourAdd(ctx, "onlineSec", 60.0)
        saveLive(ctx)
    }

    // ------------------------------------------------------------ işler

    fun onOffer(ctx: Context) {
        hourAdd(ctx, "offers", 1.0)
        zoneAdd(ctx, currentCell(), "offers", 1.0)
    }

    // ------------------------------------------------------------ bölge (yaklaşık 1 km'lik kare, yalnız telefonda)

    /** Şimdiki konumun karesi; konum yoksa ya da 2 dakikadan eskiyse null. */
    fun currentCell(): String? {
        val l = lastLocation ?: return null
        if (System.currentTimeMillis() - l.time > 120_000) return null
        return GpsLearn.cellOf(l.latitude, l.longitude)
    }

    @Synchronized
    private fun zoneAdd(ctx: Context, cell: String?, field: String, v: Double) {
        if (cell == null) return
        try {
            val all = Store.readObj(ctx, Store.ZONES)
            val b = all.optJSONObject(cell) ?: JSONObject().also { all.put(cell, it) }
            b.put(field, b.optDouble(field, 0.0) + v)
            Store.writeObj(ctx, Store.ZONES, all)
        } catch (_: Exception) {}
    }

    fun onJobAccepted(ctx: Context, v: Verdict?) {
        phase = Phase.PICKUP
        jobKmAtStart = shiftKm
        flow = null
        val now = System.currentTimeMillis()
        job = JSONObject().put("accepted", now).put("status", "aktif")
        currentCell()?.let { job!!.put("cell", it) }
        v?.let {
            job!!.put("fare", it.offer.fareTl).put("bonus", it.offer.bonusTl)
                .put("passenger", it.offer.passengerTl).put("offerKm", it.offer.totalKm)
                .put("offerPickupKm", it.offer.pickupKm ?: 0.0).put("offerTripKm", it.offer.tripKm ?: 0.0)
                .put("tlPerKm", it.tlPerKm).put("level", it.label())
                .put("offerNet", it.netTl).put("offerNetKm", it.netPerKm)
        }
        shiftJobs++
        shiftGross += v?.offer?.passengerTl ?: 0.0
        shiftBonus += v?.offer?.bonusTl ?: 0.0
        hourAdd(ctx, "jobs", 1.0)
        saveLive(ctx, true)
    }

    /** Sürmekte olan işin kabul zamanı ve tutarı (yoksa null). */
    fun activeJob(): Pair<Long, Double?>? {
        val j = job ?: return null
        val fare = j.optDouble("passenger", Double.NaN).takeIf { !it.isNaN() }
            ?: j.optDouble("sheetFare", Double.NaN).takeIf { !it.isNaN() }
        return j.optLong("accepted") to fare
    }

    /** Süren işte GPS'in ölçtüğü yol (km): yolcuya giderken ve yolcuyla. İş yoksa null. */
    fun jobGpsKm(): Pair<Double, Double>? {
        if (job == null || phase == Phase.NONE) return null
        val pickup = (if (phase == Phase.DROPOFF) jobKmAtPickup else shiftKm) - jobKmAtStart
        val trip = if (phase == Phase.DROPOFF) shiftKm - jobKmAtPickup else 0.0
        return pickup.coerceAtLeast(0.0) to trip.coerceAtLeast(0.0)
    }

    /** Aktif işin sayısal alanı (yoksa ya da 0 ise null): perdedeki yolculuk ayrıntıları için. */
    fun jobNum(key: String): Double? = job?.optDouble(key, Double.NaN)?.takeIf { !it.isNaN() && it != 0.0 }

    /** Aktif işe bilgi ekler (ödeme yöntemi, yolcu vb.). */
    fun jobPut(key: String, value: Any?) {
        if (value == null) return
        job?.put(key, value)
    }

    fun onPickedUp(ctx: Context) {
        if (phase != Phase.PICKUP) return
        phase = Phase.DROPOFF
        jobKmAtPickup = shiftKm
        job?.put("pickedUp", System.currentTimeMillis())
        saveLive(ctx, true)
    }

    /**
     * İşi kapatır. [fareTl]: Martı'nın "Yolculuk sona erdi" ekranındaki gerçek tutar
     * (teklif okunamadıysa ya da farklıysa bununla düzeltilir).
     * Martı paketi bu işle çıktıysa true döner.
     */
    fun onJobEnded(ctx: Context, cancelled: Boolean, fareTl: Double? = null, endedAt: Long = 0L): Boolean {
        if (phase == Phase.NONE) return false
        val j = job
        val now = if (endedAt > 0L) endedAt else System.currentTimeMillis()
        var amortized = false
        if (j != null) {
            val pickupGps = (if (phase == Phase.DROPOFF) jobKmAtPickup else shiftKm) - jobKmAtStart
            val tripGps = if (phase == Phase.DROPOFF) shiftKm - jobKmAtPickup else 0.0
            j.put("ended", now).put("status", if (cancelled) "iptal" else "tamam")
                .put("gpsPickupKm", pickupGps).put("gpsTripKm", tripGps)
            val prefs = Prefs(ctx)
            if (!cancelled && fareTl != null && fareTl > 0) {
                // Ekrandaki tutar = yolcudan alınan. Teklifte okunan farklıysa düzelt.
                val old = j.optDouble("passenger", 0.0)
                j.put("passenger", fareTl).put("finalFare", fareTl)
                shiftGross += fareTl - old
            }
            val gpsKm = pickupGps + tripGps
            // GPS ölçtüyse gerçek km; ölçmediyse biten işte teklif km'si, iptalde 0 (gidilmemiş yol zarar yazılmaz).
            val km = when {
                gpsKm > 0.3 -> gpsKm
                cancelled -> gpsKm.coerceAtLeast(0.0)
                else -> j.optDouble("offerKm", 0.0)
            }
            val income = if (cancelled) 0.0 else j.optDouble("passenger", 0.0) + j.optDouble("bonus", 0.0)
            val net = income - km * prefs.fuelTlPerKm
            j.put("net", net)
            if (cancelled) {
                shiftJobs = (shiftJobs - 1).coerceAtLeast(0)
                shiftGross -= j.optDouble("passenger", 0.0)
                shiftBonus -= j.optDouble("bonus", 0.0)
            } else {
                hourAdd(ctx, "net", net, j.optLong("accepted", now))
                val cell = j.optString("cell").ifBlank { null }
                zoneAdd(ctx, cell, "jobs", 1.0)
                zoneAdd(ctx, cell, "net", net)
                amortized = prefs.addJob(j.optDouble("passenger", 0.0), j.optDouble("bonus", 0.0), km)
            }
            // 18.12 kaydı: iş sürerken eşleşen havalenin tutarı ve bahşişi işin kaydında görünür (liste toplamı = brüt)
            if (!cancelled) try {
                Expenses.tipFor(ctx, j.optLong("accepted"), j.optDouble("passenger", 0.0))?.let { (got, tip) -> j.put("bankPaid", got).put("tip", tip) }
            } catch (_: Exception) {}
            Store.append(ctx, Store.JOBS, j)
            Recorder.log(ctx, "İŞ", j.toString())
        }
        job = null
        flow = null
        phase = Phase.NONE
        saveLive(ctx, true)
        return amortized
    }

    // ------------------------------------------------------------ saat istatistiği

    fun hourKey(t: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance().apply { timeInMillis = t }
        // 1=Pazartesi ... 7=Pazar
        val dow = ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1
        return "$dow-${c.get(Calendar.HOUR_OF_DAY)}"
    }

    private var hoursCache: JSONObject? = null
    private var hoursDirty = 0

    @Synchronized
    private fun hourAdd(ctx: Context, field: String, v: Double, t: Long = System.currentTimeMillis()) {
        val all = hoursCache ?: Store.readObj(ctx, Store.HOURS).also { hoursCache = it }
        val k = hourKey(t)
        val b = all.optJSONObject(k) ?: JSONObject().also { all.put(k, it) }
        b.put(field, b.optDouble(field, 0.0) + v)
        hoursDirty++
        if (hoursDirty >= 10 || field == "net" || field == "jobs") {
            Store.writeObj(ctx, Store.HOURS, all); hoursDirty = 0
        }
    }

    /** Veri dosyaları silindikten sonra bellekteki kopyalar da boşaltılır. */
    @Synchronized
    fun clearCaches() { hoursCache = null; hoursDirty = 0 }

    fun flush(ctx: Context) {
        hoursCache?.let { Store.writeObj(ctx, Store.HOURS, it) }
        hoursDirty = 0
        if (shiftActive) saveLive(ctx, true)
    }
}
