package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Kazanç tablosu: 14.12 18:14 → 15.12 04:10 çalışma gününün kayıtlardan doğrulanmış rakamları ve kenar durumlar. */
class EarningsTest {
    private val ist: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")
    private fun ts(s: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = ist }.parse(s)!!.time

    private val fuel = Earnings.Fuel(83.4031, 6.0)   // ₺5,0041857/km

    private fun job(at: String, owed: Double, bonus: Double = 0.0, gpsKm: Double = 8.0, offerKm: Double = 7.5, done: Boolean = true) =
        Earnings.Job(ts(at), done, owed, bonus, gpsKm, offerKm)

    private fun input(
        kind: Earnings.Kind, from: Long, to: Long = Long.MAX_VALUE, expFrom: Long = from, now: Long = Long.MAX_VALUE,
        shifts: List<Earnings.Shift> = emptyList(), jobs: List<Earnings.Job> = emptyList(),
        transfers: List<Earnings.Transfer> = emptyList(), incoming: List<Earnings.Incoming> = emptyList(),
        expenses: List<Earnings.Expense> = emptyList(), title: String = "Günlük rapor (Z)",
    ) = Earnings.Input(title, kind, from, to, expFrom, now, shifts, jobs, transfers, incoming, expenses, fuel, ist)

    // ------------------------------------------------------------ 14.12 çalışma günü

    private val dayStart = ts("2026-12-14 18:14:20")
    private val dayEnd = ts("2026-12-15 04:10:01")

    /** 12 iş: yolcunun borcu sırasıyla 230, 220, 298, 240, 220, 202, 560, 810, 250, 214, 220, 806; iki işte 50 TL bonus. */
    private val dayJobs = listOf(
        job("2026-12-14 18:20:00", 230.0),
        job("2026-12-14 18:55:00", 220.0),
        job("2026-12-14 19:30:00", 298.0),
        job("2026-12-14 20:05:00", 240.0),
        job("2026-12-14 20:40:00", 220.0, bonus = 50.0),
        job("2026-12-14 21:40:00", 202.0),
        job("2026-12-14 22:10:00", 560.0),
        job("2026-12-14 23:25:00", 810.0),
        job("2026-12-15 01:31:00", 250.0),
        job("2026-12-15 02:14:00", 214.0),
        job("2026-12-15 02:53:00", 220.0, bonus = 50.0),
        job("2026-12-15 02:56:00", 806.0),
    )

    /** Eşleşen havaleler: 220, 298, 250 (240'lık iş), 220, 810, 300 (250'lik iş), 214, 806. */
    private val dayTransfers = listOf(
        Earnings.Transfer(ts("2026-12-14 19:10:00"), dayJobs[1].accepted, 220.0),
        Earnings.Transfer(ts("2026-12-14 19:50:00"), dayJobs[2].accepted, 298.0),
        Earnings.Transfer(ts("2026-12-14 20:30:00"), dayJobs[3].accepted, 250.0),
        Earnings.Transfer(ts("2026-12-14 21:00:00"), dayJobs[4].accepted, 220.0),
        Earnings.Transfer(ts("2026-12-15 00:20:00"), dayJobs[7].accepted, 810.0),
        Earnings.Transfer(ts("2026-12-15 01:54:09"), dayJobs[8].accepted, 300.0),
        Earnings.Transfer(ts("2026-12-15 02:29:43"), dayJobs[9].accepted, 214.0),
        Earnings.Transfer(ts("2026-12-15 03:34:42"), dayJobs[11].accepted, 806.0),
    )

    /** Gelen her para: eşleşenler ve hiçbir işle eşleşmeyen 1000 TL. */
    private val dayIncoming = dayTransfers.map { Earnings.Incoming(it.t, it.amount) } +
        Earnings.Incoming(ts("2026-12-14 22:45:00"), 1000.0)

    private val dayExpenses = listOf(
        // Depo vardiya başlamadan 42 sn önce yazıldı: önceki günün kapanışından sonra olduğu için bu günün kaydıdır
        Earnings.Expense(dayStart - 42_000, 3494.59, "Yakıt", liters = 41.9),
        Earnings.Expense(dayStart + 5_000, 1000.0, "Martı", pkg = "günlük"),
        Earnings.Expense(ts("2026-12-14 19:00:00"), 120.0, "Kahve"),
        Earnings.Expense(ts("2026-12-14 20:15:00"), 650.0, "Market"),
        Earnings.Expense(ts("2026-12-14 21:35:03"), 210.0, "Yemek"),
        Earnings.Expense(ts("2026-12-15 00:35:54"), 255.0, "Market"),
    )

    /** Tek vardiya, GPS 202,3 km; eski kayıt gibi yakıt hesabı saklanmamış (şimdiki ayar kullanılır). */
    private val dayShift = Earnings.Shift(dayStart, dayEnd, 78.0, 44.3, 80.0)

    private fun day() = Earnings.compute(input(
        Earnings.Kind.WORKDAY, dayStart, dayEnd + 1, expFrom = ts("2026-12-14 17:00:00"),
        shifts = listOf(dayShift), jobs = dayJobs, transfers = dayTransfers, incoming = dayIncoming, expenses = dayExpenses,
    ))

    @Test fun gun_14_12_rakamlari() {
        val t = day()
        assertEquals(12, t.jobsDone)
        assertEquals(4270.0, t.passenger, 0.001)
        assertEquals(60.0, t.tips, 0.001)
        assertEquals(0.0, t.shortfall, 0.001)
        assertEquals(100.0, t.bonus, 0.001)
        assertEquals(4430.0, t.gross, 0.001)
        assertEquals(1212.0, t.cash, 0.001)
        assertEquals(3118.0, t.transfer, 0.001)
        // nakit + havale = yolcudan alınan + bahşiş
        assertEquals(t.passenger + t.tips, t.cash + t.transfer, 0.001)

        assertEquals(202.3, t.fuelKm, 0.001)
        assertEquals(5.0041857, t.tlPerKm, 0.0000005)
        assertEquals(1012.35, t.fuelBurned, 0.005)
        assertEquals(12.14, t.fuelLiters, 0.005)
        assertFalse(t.fuelFromJobs)
        assertEquals(1000.0, t.martiShare, 0.001)
        assertEquals(0, t.weeklyDays)
        assertEquals(1235.0, t.other, 0.001)
        assertEquals(3247.35, t.cost, 0.005)
        assertEquals(1182.65, t.net, 0.005)

        assertEquals(595, t.onlineMin)
        assertEquals(119.26, t.netPerHour, 0.01)
        assertEquals(446.72, t.grossPerHour, 0.01)

        // Bilgi satırları
        assertEquals(3494.59, t.tankPaid, 0.001)
        assertEquals(41.9, t.tankLiters, 0.001)
        assertEquals(5729.59, t.paidTotal, 0.001)
        assertEquals(-1399.59, t.kasa, 0.005)
        assertEquals(1000.0, t.unmatchedIn, 0.001)
        assertEquals(1, t.unmatchedCount)
        assertEquals(3417.65, t.shiftProfit, 0.005)
    }

    @Test fun gun_14_12_rapor_metni() {
        val text = Earnings.text(day(), dayEnd, ist)
        val expected = """
            Günlük rapor (Z)
            14.12.2026 18:14 – 15.12.2026 04:10
            ────────────────────
            NET KAZANÇ                  ₺1.183
            BRÜT (işlerden gelen)       ₺4.430
              Yolcudan alınan           ₺4.270   (12 iş)
                nakit ₺1.212 · havale ₺3.118
              Bahşiş (havale fazlası)      ₺60
              Martı bonusu                ₺100
            GİDER                       ₺3.247
              Yakıt (yakılan)           ₺1.012   202,3 km · 12,1 L
              Martı payı                ₺1.000
              Diğer (iş gideri)         ₺1.235
                Market: ₺905 (2 alım)
                Yemek: ₺210 (1 alım)
                Kahve: ₺120 (1 alım)
            Saat başı net ₺119 · brüt ₺447 · 9 sa 55 dk
            Depoya alınan yakıt: ₺3.495 (41,9 L) — gidere yazılmaz, yaktıkça düşer.
            Kasa (cebe giren − ödenen): −₺1.400
            Eşleşmeyen havale: ₺1.000 (1 adet) — tabloya katılmadı.
            Yakıt hesabı: ₺83,40/L × 6,0 L/100 km = ₺5,00/km
            ────────────────────
            İş: 12 tamamlandı
            Çalışma: 9 sa 55 dk (1 vardiya)
            Km (GPS): 202,3 km
              boş 78,0 km (%39) · yolcuya 44,3 km · yolcuyla 80,0 km
            Yakıt, yakıldıkça km üzerinden düşülür. Diğer giderler: iş gideri olarak yazdıkların; karttan yakalanan kişisel harcama nete girmez.
        """.trimIndent() + "\n"
        assertEquals(expected, text)
        assertFalse(text.contains("Km'den yakıt hesabı yapılmaz"))
    }

    @Test fun gun_ve_vardiya_ozeti() {
        assertEquals(
            "Gün 14.12.2026 18:14 – 04:10 · Net ₺1.183 (brüt ₺4.430 − yakıt ₺1.012 − Martı ₺1.000 − diğer ₺1.235)",
            Earnings.daySummary(day(), dayEnd, ist).replace("\n", " · "),
        )
        // 18.12 kaydı: vardiya özeti de günle aynı net tanımını kullanır (brüt − yakıt − Martı payı − iş gideri);
        // "yakıt sonrası" ayrı adla ayrı satırdır, "net" adı tek tanıma aittir
        val s = Earnings.compute(input(
            Earnings.Kind.SHIFT, dayStart, dayEnd + 1, title = "Vardiya",
            shifts = listOf(dayShift), jobs = dayJobs, transfers = dayTransfers, incoming = dayIncoming, expenses = dayExpenses,
        ))
        assertEquals(
            "Vardiya 18:14–04:10 · Net ${Earnings.money(s.net)} (brüt ₺4.430 − yakıt ₺1.012 − Martı ${Earnings.money(s.martiShare)} − diğer ${Earnings.money(s.other)})" +
                " · 12 iş · 202,3 km · 9 sa 55 dk",
            Earnings.shiftSummary(s, dayEnd, ist).replace("\n", " · "),
        )
        assertEquals(3417.65, s.shiftProfit, 0.005)
        assertEquals(s.gross - s.fuelBurned - s.martiShare - s.other, s.net, 0.001)
        val text = Earnings.text(s, dayEnd, ist)
        fun line(label: String, value: String) = text.lines().any { it.startsWith(label) && it.endsWith(value) }
        assertTrue(line("NET KAZANÇ", " " + Earnings.money(s.net)))
        assertTrue(text.lines().any { it.startsWith("Yakıt sonrası") && it.contains(" ₺3.418   (brüt − yakıt; net değildir)") })
        assertTrue(text.contains("  Yakıt (yakılan)".padEnd(28) + "₺1.012   202,3 km · 12,1 L\n"))
        assertTrue(text.contains("Saat başı net "))
        // Eski ikinci "net" (vardiya kârı) adıyla hiçbir satır yok; kasa ve depo satırı vardiyada yazılmaz
        listOf("VARDİYA KÂRI", "Saat başı kâr", "Kasa", "Depoya alınan").forEach { assertFalse(it, text.contains(it)) }
    }

    @Test fun sifir_olan_satirlar_yazilmaz() {
        val t = Earnings.compute(input(
            Earnings.Kind.WORKDAY, dayStart, dayEnd + 1, shifts = listOf(dayShift),
            jobs = listOf(job("2026-12-14 19:00:00", 300.0)),
        ))
        val text = Earnings.text(t, dayEnd, ist)
        assertFalse(text.contains("Bahşiş"))
        assertFalse(text.contains("Eksik ödenen"))
        assertFalse(text.contains("Martı bonusu"))
        assertFalse(text.contains("Eşleşmeyen havale"))
        assertFalse(text.contains("Depoya alınan"))
        assertTrue(text.contains("Kasa (cebe giren − ödenen): ₺300"))
        assertEquals("", Earnings.tankLine(t))
    }

    // ------------------------------------------------------------ haftalık paket

    /** 17.12.2026 Perşembe 10:00'da 7000 TL'lik haftalık paket: günü 1000 TL, 17–23 Aralık. */
    private val weekly = Earnings.Expense(ts("2026-12-17 10:00:00"), 7000.0, "Martı", pkg = "haftalık")
    private val mon14 = ts("2026-12-14 00:00:00")
    private val mon21 = ts("2026-12-21 00:00:00")
    private val mon28 = ts("2026-12-28 00:00:00")

    @Test fun haftalik_paket_persembe_alindi() {
        fun week(from: Long, to: Long) = Earnings.compute(input(Earnings.Kind.CALENDAR, from, to, expenses = listOf(weekly)))
        val w1 = week(mon14, mon21)
        assertEquals(4, w1.weeklyDays)
        assertEquals(4000.0, w1.martiShare, 0.001)
        val w2 = week(mon21, mon28)
        assertEquals(3, w2.weeklyDays)
        assertEquals(3000.0, w2.martiShare, 0.001)
        assertEquals(0.0, week(mon28, ts("2027-01-04 00:00:00")).martiShare, 0.001)
        assertEquals(0.0, week(ts("2026-12-07 00:00:00"), mon14).martiShare, 0.001)
        // Ödeme ise alındığı haftanın kasasından tam düşer
        assertEquals(7000.0, w1.pkgPaid, 0.001)
        assertEquals(-7000.0, w1.kasa, 0.001)
        assertEquals(0.0, w2.pkgPaid, 0.001)
        // Ay: 7 günün hepsi Aralık'ta
        val dec = week(ts("2026-12-01 00:00:00"), ts("2027-01-01 00:00:00"))
        assertEquals(7000.0, dec.martiShare, 0.001)
    }

    @Test fun haftalik_paket_gune_yedide_bir() {
        fun day(from: String, to: String, kind: Earnings.Kind = Earnings.Kind.WORKDAY) =
            Earnings.compute(input(kind, ts(from), ts(to), expFrom = ts(from) - 3_600_000, expenses = listOf(weekly)))
        // Alındığı gün (paket vardiyadan önce alınmış)
        assertEquals(1000.0, day("2026-12-17 18:00:00", "2026-12-18 03:00:00").martiShare, 0.001)
        // Gece yarısını geçen gün, başladığı takvim gününe göre bir kez
        assertEquals(1000.0, day("2026-12-19 22:00:00", "2026-12-20 06:00:00").martiShare, 0.001)
        // 7. gün (23 Aralık) içeride, 8. gün dışarıda; alımdan önceki gün dışarıda
        assertEquals(1000.0, day("2026-12-23 23:30:00", "2026-12-24 05:00:00").martiShare, 0.001)
        assertEquals(0.0, day("2026-12-24 00:10:00", "2026-12-24 05:00:00").martiShare, 0.001)
        assertEquals(0.0, day("2026-12-16 18:00:00", "2026-12-17 03:00:00").martiShare, 0.001)
        // Vardiya da başladığı güne göre 1/7 taşır: yakıt sonrasına girmez, nete girer (tek net tanımı)
        val s = day("2026-12-18 18:00:00", "2026-12-19 02:00:00", Earnings.Kind.SHIFT)
        assertEquals(1000.0, s.martiShare, 0.001)
        assertEquals(0.0, s.shiftProfit, 0.001)
        assertEquals(-1000.0, s.net, 0.001)
        // Gün kapandıktan sonra alınan paket kapanmış günün hesabını değiştirmez
        assertEquals(0.0, day("2026-12-17 06:00:00", "2026-12-17 09:30:00").martiShare, 0.001)
    }

    @Test fun haftalik_paket_acik_haftada_baslamis_gunler() {
        fun open(now: String) = Earnings.compute(input(Earnings.Kind.CALENDAR, mon14, now = ts(now), expenses = listOf(weekly)))
        assertEquals(1, open("2026-12-17 21:00:00").weeklyDays)   // Perşembe akşamı: yalnız bugün
        assertEquals(2, open("2026-12-18 00:30:00").weeklyDays)   // Cuma başladı
        assertEquals(4, open("2026-12-20 23:59:00").weeklyDays)   // Pazar: haftanın payı tamam
        // Açık ay (1 Aralık'tan): paket günleri bittikten sonra 7'de kalır
        val dec = Earnings.compute(input(Earnings.Kind.CALENDAR, ts("2026-12-01 00:00:00"), now = ts("2026-12-29 12:00:00"), expenses = listOf(weekly)))
        assertEquals(7, dec.weeklyDays)
    }

    @Test fun gunluk_ve_tursuz_paket_tam_yazilir() {
        val from = ts("2026-12-16 18:00:00"); val to = ts("2026-12-17 03:00:00")
        val exp = listOf(
            Earnings.Expense(from - 600_000, 1000.0, "Martı", pkg = "günlük"),      // vardiyadan 10 dk önce
            Earnings.Expense(from + 3_600_000, 450.0, "Martı", pkg = "3 saatlik"),
            Earnings.Expense(from + 7_200_000, 300.0, "Martı"),                     // karttan gelmiş, türü seçilmemiş
            Earnings.Expense(from - 86_400_000, 900.0, "Martı", pkg = "günlük"),    // önceki günün paketi
        )
        val t = Earnings.compute(input(Earnings.Kind.WORKDAY, from, to, expFrom = from - 3_600_000, expenses = exp))
        assertEquals(1750.0, t.martiShare, 0.001)
        assertEquals(1750.0, t.pkgPaid, 0.001)
        assertEquals(0.0, t.other, 0.001)   // paket satırı "diğer"e karışmaz
        assertEquals(-1750.0, t.net, 0.001)
    }

    // ------------------------------------------------------------ yakıt

    @Test fun gps_olcmeyen_vardiya_islerin_kmsine_bakar() {
        val st = ts("2026-12-16 18:00:00"); val en = ts("2026-12-16 22:00:00")
        val jobs = listOf(
            job("2026-12-16 18:10:00", 300.0, gpsKm = 0.0, offerKm = 12.0),                // GPS yok: teklif km'si
            job("2026-12-16 19:00:00", 250.0, gpsKm = 9.4, offerKm = 8.0),                 // GPS var: GPS km'si
            job("2026-12-16 20:00:00", 200.0, gpsKm = 0.1, offerKm = 6.0, done = false),   // iptal, gidilmemiş: ~0
            job("2026-12-16 23:30:00", 400.0, gpsKm = 0.0, offerKm = 20.0),                // vardiyanın dışında
        )
        val t = Earnings.compute(input(
            Earnings.Kind.WORKDAY, st, en + 1, shifts = listOf(Earnings.Shift(st, en, 0.2, 0.1, 0.0)), jobs = jobs,
        ))
        assertTrue(t.fuelFromJobs)
        assertEquals(21.5, t.fuelKm, 0.001)
        assertEquals(21.5 * fuel.tlPerKm, t.fuelBurned, 0.001)
        assertEquals(21.5 * 6.0 / 100, t.fuelLiters, 0.001)
        assertEquals(0.3, t.gpsKm, 0.001)   // GPS satırı ölçüleni gösterir
        assertTrue(Earnings.text(t, en, ist).contains("21,5 km · 1,3 L (GPS yok: iş km'si)"))
        // GPS 0,5 km ve üstüyse işlerin km'sine bakılmaz
        val g = Earnings.compute(input(
            Earnings.Kind.WORKDAY, st, en + 1, shifts = listOf(Earnings.Shift(st, en, 0.3, 0.2, 0.0)), jobs = jobs,
        ))
        assertFalse(g.fuelFromJobs)
        assertEquals(0.5, g.fuelKm, 0.001)
    }

    @Test fun hafta_sinirini_asan_vardiya_bolunur() {
        // Pazar 22:00 → Pazartesi 04:00, 120 km: 2 saati (1/3) eski haftada, 4 saati (2/3) yeni haftada
        val s = Earnings.Shift(ts("2026-12-20 22:00:00"), ts("2026-12-21 04:00:00"), 30.0, 30.0, 60.0)
        val jobs = listOf(job("2026-12-20 23:00:00", 300.0), job("2026-12-21 02:00:00", 500.0))
        fun week(from: Long, to: Long) = Earnings.compute(input(Earnings.Kind.CALENDAR, from, to, shifts = listOf(s), jobs = jobs))
        val w1 = week(mon14, mon21); val w2 = week(mon21, mon28)
        assertEquals(120, w1.onlineMin); assertEquals(240, w2.onlineMin)
        assertEquals(40.0, w1.fuelKm, 0.001); assertEquals(80.0, w2.fuelKm, 0.001)
        assertEquals(40.0 * fuel.tlPerKm, w1.fuelBurned, 0.001)
        assertEquals(80.0 * fuel.tlPerKm, w2.fuelBurned, 0.001)
        assertEquals(10.0, w1.emptyKm, 0.001); assertEquals(40.0, w2.tripKm, 0.001)
        // İşler kabul edildikleri haftaya yazılır
        assertEquals(300.0, w1.gross, 0.001); assertEquals(500.0, w2.gross, 0.001)
        assertEquals(300.0 - 40.0 * fuel.tlPerKm, w1.net, 0.001)
        // İki haftanın yakıtı = vardiyanın yakıtı
        val whole = Earnings.compute(input(Earnings.Kind.SHIFT, s.start, s.end + 1, shifts = listOf(s), jobs = jobs))
        assertEquals(whole.fuelBurned, w1.fuelBurned + w2.fuelBurned, 0.001)
        assertEquals(800.0 - 120.0 * fuel.tlPerKm, whole.shiftProfit, 0.001)
    }

    @Test fun vardiyayla_saklanan_yakit_hesabi_kullanilir() {
        val old = Earnings.Shift(ts("2026-12-15 10:00:00"), ts("2026-12-15 12:00:00"), 0.0, 0.0, 100.0)   // eski kayıt: hesap yok
        val kept = Earnings.Shift(ts("2026-12-16 10:00:00"), ts("2026-12-16 12:00:00"), 0.0, 0.0, 100.0, Earnings.Fuel(60.0, 5.0))
        val t = Earnings.compute(input(Earnings.Kind.CALENDAR, mon14, mon21, shifts = listOf(old, kept)))
        assertEquals(100 * fuel.tlPerKm + 100 * 3.0, t.fuelBurned, 0.001)
        assertEquals(6.0 + 5.0, t.fuelLiters, 0.001)
        assertNull(t.fuel)   // iki ayrı hesap: tek satırda fiyat × tüketim yazılmaz
        assertTrue(Earnings.fuelLine(t).startsWith("Yakıt hesabı: ortalama ₺4,00/km"))
        val one = Earnings.compute(input(Earnings.Kind.CALENDAR, ts("2026-12-16 00:00:00"), ts("2026-12-17 00:00:00"), shifts = listOf(old, kept)))
        assertEquals(300.0, one.fuelBurned, 0.001)
        assertEquals("Yakıt hesabı: ₺60,00/L × 5,0 L/100 km = ₺3,00/km", Earnings.fuelLine(one))
    }

    // ------------------------------------------------------------ ödemeler

    @Test fun borctan_az_gelen_havale() {
        val jobs = listOf(job("2026-12-16 18:10:00", 240.0), job("2026-12-16 19:00:00", 300.0), job("2026-12-16 20:00:00", 150.0))
        val tr = listOf(
            Earnings.Transfer(ts("2026-12-16 18:40:00"), jobs[0].accepted, 236.0),   // 4 TL eksik
            Earnings.Transfer(ts("2026-12-16 19:30:00"), jobs[1].accepted, 320.0),   // 20 TL bahşiş
        )
        val t = Earnings.compute(input(
            Earnings.Kind.WORKDAY, ts("2026-12-16 18:00:00"), jobs = jobs, transfers = tr,
            incoming = tr.map { Earnings.Incoming(it.t, it.amount) },
        ))
        assertEquals(690.0, t.passenger, 0.001)
        assertEquals(20.0, t.tips, 0.001)      // eksik ödeme başka işin bahşişini silmez
        assertEquals(4.0, t.shortfall, 0.001)
        assertEquals(706.0, t.gross, 0.001)    // brüt = gerçekten gelen para
        assertEquals(150.0, t.cash, 0.001)
        assertEquals(556.0, t.transfer, 0.001)
        assertEquals(t.gross, t.cash + t.transfer, 0.001)
        assertEquals(0, t.unmatchedCount)
        assertTrue(Earnings.text(t, ts("2026-12-16 21:00:00"), ist).contains("  Eksik ödenen (havale)".padEnd(31) + "−₺4\n"))
    }

    @Test fun iptal_is_ve_donem_disi_kayitlar_sayilmaz() {
        val from = ts("2026-12-16 18:00:00"); val to = ts("2026-12-17 02:00:00")
        val jobs = listOf(
            job("2026-12-16 18:10:00", 240.0, bonus = 30.0),
            job("2026-12-16 19:00:00", 300.0, bonus = 50.0, done = false),
            job("2026-12-17 09:00:00", 500.0),
        )
        val t = Earnings.compute(input(
            Earnings.Kind.WORKDAY, from, to, expFrom = from - 1_800_000, jobs = jobs,
            incoming = listOf(Earnings.Incoming(from - 60_000, 400.0), Earnings.Incoming(to + 60_000, 700.0)),
            expenses = listOf(
                Earnings.Expense(from - 900_000, 80.0, "Yemek"),     // gün açılmadan, önceki kapanıştan sonra: sayılır
                Earnings.Expense(from - 3_600_000, 55.0, "Kahve"),   // önceki günün
                Earnings.Expense(to + 5_000, 70.0, "Otopark"),       // gün kapandıktan sonra
                Earnings.Expense(from + 60_000, 40.0, ""),           // kategorisiz → Diğer
            ),
        ))
        assertEquals(1, t.jobsDone); assertEquals(1, t.jobsCancel)
        assertEquals(270.0, t.gross, 0.001)
        assertEquals(120.0, t.other, 0.001)
        assertEquals(40.0, t.paid["Diğer"]!!, 0.001)
        assertEquals(0, t.unmatchedCount)
        assertEquals(150.0, t.net, 0.001)
    }

    @Test fun para_yazimi() {
        assertEquals("₺1.183", Earnings.money(1182.65))
        assertEquals("−₺1.400", Earnings.money(-1399.59))
        assertEquals("₺0", Earnings.money(-0.4))
        assertEquals("₺0", Earnings.money(0.0))
    }

    @Test fun olagandisiLitreFiyati() {
        // 3494,59 ₺ için 41,9 yerine 4,19 L yazılırsa litre 834 ₺ çıkar: ayar olmaz
        assertTrue(Earnings.priceOk(3494.59 / 41.9))
        assertFalse(Earnings.priceOk(3494.59 / 4.19))
        assertNull(Earnings.priceWarning(3494.59, 41.9))
        assertTrue(Earnings.priceWarning(3494.59, 4.19)!!.startsWith("Litre fiyatı ₺834,03 çıktı"))
        assertTrue(Earnings.consumptionOk(6.0))
        assertFalse(Earnings.consumptionOk(60.0))
    }

    @Test fun paketBitisi() {
        val t = 1_000_000_000_000L
        assertEquals(t + 7 * 24 * 3_600_000L, Earnings.pkgEnd(t, "haftalık"))
        assertEquals(t + 24 * 3_600_000L, Earnings.pkgEnd(t, "günlük"))
        assertEquals(t + 3 * 3_600_000L, Earnings.pkgEnd(t, "3 saatlik"))
        assertEquals(0L, Earnings.pkgEnd(0L, "haftalık"))
        assertEquals("2 gün 5 sa kaldı", Earnings.remaining(t + (53 * 60 + 10) * 60_000L, t))
        assertEquals("3 sa 10 dk kaldı", Earnings.remaining(t + 190 * 60_000L, t))
        assertEquals("Bitti", Earnings.remaining(t - 1, t))
    }
}
