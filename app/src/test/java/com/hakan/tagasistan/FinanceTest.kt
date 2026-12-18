package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** v0.9.85 finans tek kaynak: tek net tanımı, iş/kişisel gider, çalışma gününe göre hafta, günün özeti, söz, iade. */
class FinanceTest {
    private val ist: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")
    private fun ts(s: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = ist }.parse(s)!!.time
    private val fuel = Earnings.Fuel(50.0, 10.0)   // ₺5/km

    private fun job(at: String, owed: Double) = Earnings.Job(ts(at), true, owed, 0.0, 10.0, 10.0)
    private fun shift(a: String, b: String, km: Double = 0.0) = Earnings.Shift(ts(a), ts(b), 0.0, 0.0, km)
    private fun book(
        now: String, shifts: List<Earnings.Shift> = emptyList(), jobs: List<Earnings.Job> = emptyList(),
        transfers: List<Earnings.Transfer> = emptyList(), expenses: List<Earnings.Expense> = emptyList(),
        spans: List<Earnings.Span> = emptyList(), pendingFrom: Long = 0L,
    ) = Earnings.Book(ts(now), shifts, jobs, transfers, emptyList(), expenses, fuel, spans, pendingFrom, ist)

    // ------------------------------------------------------------ tek net, iş / kişisel gider

    @Test fun kisisel_harcama_neti_dusurmez_is_gideri_dusurur() {
        val from = ts("2026-12-14 18:00:00")
        val b = book(
            "2026-12-14 23:00:00",
            shifts = listOf(shift("2026-12-14 18:00:00", "2026-12-14 22:00:00", km = 20.0)),
            jobs = listOf(job("2026-12-14 18:30:00", 500.0)),
            expenses = listOf(
                Earnings.Expense(ts("2026-12-14 19:00:00"), 300.0, "Market", business = false),
                Earnings.Expense(ts("2026-12-14 19:30:00"), 40.0, "Otopark", business = true),
                Earnings.Expense(ts("2026-12-14 20:00:00"), 60.0, "Otopark", business = false),
                Earnings.Expense(ts("2026-12-14 17:00:00"), 700.0, Earnings.PKG_CAT, pkg = "günlük"),
            ),
        )
        val t = b.period("Gün", Earnings.Kind.WORKDAY, from, expFrom = ts("2026-12-14 00:00:00"))
        assertEquals(40.0, t.other, 0.001)
        assertEquals(360.0, t.personal, 0.001)
        assertEquals(mapOf("Otopark" to 40.0), t.otherByCat)
        // Net = brüt − yakıt − paket − iş gideri; kişisel 360 düşülmez ama ödenenlerde durur
        assertEquals(500.0 - 100.0 - 700.0 - 40.0, t.net, 0.001)
        assertEquals(1100.0, t.paidTotal, 0.001)
        val text = Earnings.text(t, b.now, ist)
        assertTrue(text.contains("Kişisel harcama: ₺360 — nete girmez."))
        assertFalse(text.contains("Market"))
    }

    @Test fun banka_harcamasinin_varsayilani() {
        assertTrue(Expenses.isBusiness("Yakıt", "banka", null))
        assertTrue(Expenses.isBusiness("Martı", "banka", null))
        assertFalse(Expenses.isBusiness("Market", "banka", null))
        assertFalse(Expenses.isBusiness("Transfer", "banka", null))
        assertTrue(Expenses.isBusiness("Otopark", "elle", null))
        // Sürücünün işareti varsayılanı ezer; yakıt ve Martı hep iş gideridir
        assertTrue(Expenses.isBusiness("Otopark", "banka", true))
        assertFalse(Expenses.isBusiness("Yemek", "elle", false))
        assertTrue(Expenses.isBusiness("Yakıt", "banka", false))
    }

    @Test fun vardiya_neti_gunle_ayni_tanim_ve_pay_tek_kez() {
        val day = Earnings.Span(ts("2026-12-14 10:00:00"), Long.MAX_VALUE, ts("2026-12-14 00:00:00"))
        val b = book(
            "2026-12-14 20:00:00",
            shifts = listOf(shift("2026-12-14 10:00:00", "2026-12-14 13:00:00", km = 10.0), shift("2026-12-14 15:00:00", "2026-12-14 20:00:00", km = 20.0)),
            jobs = listOf(job("2026-12-14 10:30:00", 400.0), job("2026-12-14 16:00:00", 600.0)),
            expenses = listOf(
                Earnings.Expense(ts("2026-12-13 09:00:00"), 7000.0, Earnings.PKG_CAT, pkg = Earnings.WEEKLY),
                Earnings.Expense(ts("2026-12-14 08:00:00"), 50.0, "Otopark"),
                Earnings.Expense(ts("2026-12-14 14:00:00"), 30.0, "Köprü/Otoyol"),
            ),
            spans = listOf(day),
        )
        val d = b.workDay("Gün", day)
        val s1 = b.shift("Vardiya", ts("2026-12-14 10:00:00"), ts("2026-12-14 13:00:00") + 1)
        val s2 = b.shift("Vardiya", ts("2026-12-14 15:00:00"))
        // İlk vardiya günün paket payını ve vardiyadan önceki gideri taşır; ikincisi yalnız aradaki gideri
        assertEquals(1000.0, s1.martiShare, 0.001); assertEquals(50.0, s1.other, 0.001)
        assertEquals(0.0, s2.martiShare, 0.001); assertEquals(30.0, s2.other, 0.001)
        assertEquals(400.0 - 50.0 - 1000.0 - 50.0, s1.net, 0.001)
        // Vardiyaların neti toplamı = günün neti (iki ayrı "net" yok)
        assertEquals(d.net, s1.net + s2.net, 0.001)
        assertEquals(1000.0 - 150.0 - 1000.0 - 80.0, d.net, 0.001)
    }

    // ------------------------------------------------------------ gün sınırı: her yerde çalışma günü

    @Test fun hafta_cubuklari_calisma_gunune_gore() {
        // Pazartesi 14.12 18:00 → Salı 03:00 süren gün; Salı 15.12 19:00'da yeni gün (açık)
        val mon = Earnings.Span(ts("2026-12-14 18:00:00"), ts("2026-12-15 03:00:00"), ts("2026-12-14 00:00:00"))
        val tue = Earnings.Span(ts("2026-12-15 19:00:00"), Long.MAX_VALUE, mon.end + 1)
        val b = book(
            "2026-12-15 21:00:00",
            shifts = listOf(shift("2026-12-14 18:00:00", "2026-12-15 03:00:00"), shift("2026-12-15 19:00:00", "2026-12-15 21:00:00")),
            jobs = listOf(job("2026-12-14 20:00:00", 300.0), job("2026-12-15 01:30:00", 500.0), job("2026-12-15 20:00:00", 200.0)),
            expenses = listOf(
                Earnings.Expense(ts("2026-12-14 12:00:00"), 700.0, Earnings.PKG_CAT, pkg = Earnings.WEEKLY),
                Earnings.Expense(ts("2026-12-15 10:00:00"), 40.0, "Otopark"),   // gün kapalıyken: sıradaki (Salı) günün
            ),
            spans = listOf(mon, tue),
        )
        val week = b.daily(ts("2026-12-14 00:00:00"), 7)
        // Gece yarısından sonraki 500'lük iş Pazartesi gününündür (takvim gününe bölünmez)
        assertEquals(800.0, week[0].gross, 0.001); assertEquals(2, week[0].jobsDone)
        assertEquals(200.0, week[1].gross, 0.001); assertEquals(1, week[1].jobsDone)
        assertEquals(40.0, week[1].other, 0.001)
        // Haftalık paket her güne bir kez: Pzt 100, Salı 100, gelmemiş günlere yazılmaz
        assertEquals(100.0, week[0].martiShare, 0.001); assertEquals(100.0, week[1].martiShare, 0.001)
        assertEquals(0.0, week[2].martiShare, 0.001)
        // "Bugün" ile sütun aynı rakam; hafta toplamı sütunların toplamı
        assertEquals(b.workDay("Gün", tue).net, week[1].net, 0.001)
        val total = b.calendar("Hafta", ts("2026-12-14 00:00:00"))
        assertEquals(week.take(2).sumOf { it.net }, total.net, 0.001)
        assertEquals(2, total.weeklyDays)
    }

    @Test fun pazara_baslayip_pazartesiye_sarkan_gun_pazarin_haftasinda() {
        val sun = Earnings.Span(ts("2026-12-13 20:00:00"), ts("2026-12-14 02:00:00"), ts("2026-12-13 00:00:00"))
        val b = book(
            "2026-12-14 12:00:00",
            jobs = listOf(job("2026-12-13 21:00:00", 300.0), job("2026-12-14 01:00:00", 400.0)),
            spans = listOf(sun),
        )
        val monday = ts("2026-12-14 00:00:00")
        assertEquals(0.0, b.calendar("Hafta", monday).gross, 0.001)
        assertEquals(700.0, b.calendar("Hafta", ts("2026-12-07 00:00:00"), monday).gross, 0.001)
        assertEquals(0.0, b.daily(monday, 1)[0].gross, 0.001)
        assertEquals(700.0, b.daily(ts("2026-12-13 00:00:00"), 1)[0].gross, 0.001)
    }

    @Test fun ayni_takvim_gununde_ikinci_gun_paket_payini_yeniden_almaz() {
        val a = Earnings.Span(ts("2026-12-14 08:00:00"), ts("2026-12-14 12:00:00"), ts("2026-12-14 00:00:00"))
        val c = Earnings.Span(ts("2026-12-14 16:00:00"), Long.MAX_VALUE, a.end + 1)
        val b = book(
            "2026-12-14 18:00:00",
            expenses = listOf(Earnings.Expense(ts("2026-12-14 07:00:00"), 700.0, Earnings.PKG_CAT, pkg = Earnings.WEEKLY)),
            spans = listOf(a, c),
        )
        assertEquals(100.0, b.workDay("Gün", a).martiShare, 0.001)
        assertEquals(0.0, b.workDay("Gün", c).martiShare, 0.001)
        assertEquals(100.0, b.daily(ts("2026-12-14 00:00:00"), 1)[0].martiShare, 0.001)
    }

    @Test fun gun_kaydindan_onceki_eski_kayitlar_takvim_gunuyle_sayilir_cift_sayilmaz() {
        val first = Earnings.Span(ts("2026-12-15 18:00:00"), Long.MAX_VALUE, ts("2026-12-15 00:00:00"))
        val b = book(
            "2026-12-15 20:00:00",
            jobs = listOf(job("2026-12-14 20:00:00", 300.0), job("2026-12-15 19:00:00", 200.0)),
            expenses = listOf(Earnings.Expense(ts("2026-12-15 09:00:00"), 25.0, "Otopark")),
            spans = listOf(first),
        )
        val d = b.daily(ts("2026-12-14 00:00:00"), 2)
        assertEquals(300.0, d[0].gross, 0.001)
        assertEquals(200.0, d[1].gross, 0.001)
        assertEquals(25.0, d[1].other, 0.001)
    }

    // ------------------------------------------------------------ günün özeti

    private fun totals(gross: Double, jobs: Int, min: Long, marti: Double = 0.0) = Earnings.compute(Earnings.Input(
        "Gün", Earnings.Kind.WORKDAY, 0L, now = 10L * 3_600_000L,
        shifts = listOf(Earnings.Shift(1000L, 1000L + min * 60_000L, 0.0, 0.0, 0.0)),
        jobs = (0 until jobs).map { Earnings.Job(2000L + it, true, gross / jobs, 0.0, 0.0, 0.0) },
        transfers = emptyList(), incoming = emptyList(),
        expenses = if (marti > 0) listOf(Earnings.Expense(500L, marti, Earnings.PKG_CAT, pkg = "günlük")) else emptyList(),
        fuel = fuel, zone = ist,
    ))

    @Test fun gunun_ozeti() {
        // 4 iş, brüt 1600, paket 400 → net 1200; hedef 3000; 4 saat çalışıldı
        val d = Finance.dayOf(totals(1600.0, 4, 240, marti = 400.0), 3000.0, plannedHours = 8.0)
        assertEquals(4, d.jobs); assertEquals(1600.0, d.gross, 0.001); assertEquals(1200.0, d.net, 0.001)
        assertEquals(1800.0, d.remaining, 0.001)
        // İş başına yakıt sonrası 400 (paket sabit gider: ortalamaya girmez) → 1800 ÷ 400 = 4,5 → 5 iş
        assertEquals(400.0, d.avgJob!!, 0.001); assertEquals(5, d.jobsLeft)
        assertEquals(300.0, d.netPerHour, 0.001)
        assertEquals(40, d.pct)
        // Gereken tempo 3000 ÷ 8 = 375/sa; bugünkü 300/sa → 0,8
        assertEquals(0.8f, d.pace!!, 0.001f)
        assertEquals(0.4f, d.progress!!, 0.001f)
    }

    @Test fun gunun_ozeti_kenarlar() {
        // Hedef yok: yüzde, tempo, kalan iş yok
        val none = Finance.dayOf(totals(800.0, 2, 120), 0.0)
        assertNull(none.pct); assertNull(none.pace); assertNull(none.jobsLeft); assertNull(none.progress)
        assertEquals(0.0, none.remaining, 0.001)
        // Hedef tutuldu: kalan 0, tempo 1'i aşmaz
        val done = Finance.dayOf(totals(4000.0, 8, 240), 3000.0)
        assertEquals(0.0, done.remaining, 0.001); assertEquals(0, done.jobsLeft)
        assertEquals(1f, done.pace!!, 0.001f); assertEquals(133, done.pct)
        // Henüz iş yok: kalan iş bilinmez, tempo yok (süre yok)
        val start = Finance.dayOf(totals(0.0, 0, 0), 3000.0)
        assertNull(start.jobsLeft); assertNull(start.pace); assertEquals(3000.0, start.remaining, 0.001)
        // Zararda: yüzde ve tempo eksiye inmez
        val loss = Finance.dayOf(totals(100.0, 1, 60, marti = 1000.0), 3000.0)
        assertEquals(0, loss.pct); assertEquals(0f, loss.pace!!, 0.001f)
        // Olağan süre: 3 günden az veriyle 8 saat; yeterliyse ortanca
        assertEquals(Finance.DEFAULT_HOURS, Finance.plannedHours(listOf(totals(1.0, 1, 600))), 0.001)
        assertEquals(10.0, Finance.plannedHours(listOf(totals(1.0, 1, 540), totals(1.0, 1, 600), totals(1.0, 1, 660), totals(1.0, 1, 20))), 0.001)
    }

    // ------------------------------------------------------------ söz, bahşiş, iş listesi

    @Test fun sesli_tutar_yuvarlanir_kurus_soylenir() {
        assertEquals("255 lira", Earnings.spoken(255.0))
        assertEquals("255 lira", Earnings.spoken(254.999))
        assertEquals("254 lira 50 kuruş", Earnings.spoken(254.5))
        assertEquals("999 lira 99 kuruş", Earnings.spoken(999.99))
        assertEquals("255 lira geldi. İşin ödemesi. 1 lira bahşiş.", Expenses.incomeSpeech(255.0, true, 1.0))
        assertEquals("254 lira geldi. İşin ödemesi.", Expenses.incomeSpeech(254.0, true, 0.0))
        assertEquals("400 lira geldi.", Expenses.incomeSpeech(400.0, false, 0.0))
    }

    @Test fun bahsis_kurali() {
        assertEquals(1.0, Earnings.tipOf(254.0, 255.0), 0.001)
        assertEquals(0.0, Earnings.tipOf(254.0, 250.0), 0.001)
        assertEquals(0.0, Earnings.tipOf(0.0, 255.0), 0.001)   // borç okunamadıysa gelen para borcun kendisidir
        val row = Reports.JobRow(254.0, 255.0, 0.0, true)
        assertEquals(255.0, row.gross, 0.001); assertEquals(1.0, row.tip, 0.001)
        assertEquals(10.0, Reports.JobRow(300.0, 290.0, 0.0, true).shortfall, 0.001)
        assertEquals(0.0, Reports.JobRow(300.0, null, 50.0, false).gross, 0.001)
    }

    // ------------------------------------------------------------ banka: iade

    @Test fun kart_iadesi_gelen_para_sayilmaz() {
        val refund = BankParser.parse("Vadesiz TL hesabınıza bağlı 0000 ile biten Encard'ınızla 12/12/2026 tarihinde ORNEK MARKET " +
            "firmasında yapılan 254,00 TL tutarında harcama iade edildi.")
        assertEquals(BankParser.Type.REFUND, refund.type)
        assertEquals(254.0, refund.amount!!, 0.001)
        assertEquals(BankParser.Type.REFUND, BankParser.parse("Kartınıza ORNEK işyerinden 120,00 TL iade yapıldı.").type)
        // Harcama ve gelen havale eskisi gibi
        assertEquals(BankParser.Type.OUT_CARD, BankParser.parse("Encard'ınızla 12/12/2026 tarihinde ORNEK PETROL firmasında 115,00 TL " +
            "tutarında harcama yapıldı.").type)
        assertEquals(BankParser.Type.IN, BankParser.parse("Vadesiz TL hesabınıza 15/12/2026 tarihinde ORNEK KISI tarafından yapılan para " +
            "transferi 254,00 TL gelmiştir.").type)
        assertEquals("254 TL iade", CoverNotices.bankSummary("Encard'ınızla ORNEK firmasında yapılan 254,00 TL tutarında harcama iade edildi."))
    }

    // ------------------------------------------------------------ teklif süresi yüzdesi

    @Test fun teklif_suresi_yuzdesi_0_100_arasi_yazilir() {
        assertEquals(0, AcceptTiming.shownPct(-8))
        assertEquals(60, AcceptTiming.shownPct(60))
        assertEquals(100, AcceptTiming.shownPct(100))
        // Bekleme hesabı değişmedi: ham değerle
        assertEquals(-8, AcceptTiming.timerPct(listOf("-8%, Kabul et")))
        assertEquals(108 * AcceptTiming.MS_PER_PCT, AcceptTiming.remainingMs(-8))
    }
}
