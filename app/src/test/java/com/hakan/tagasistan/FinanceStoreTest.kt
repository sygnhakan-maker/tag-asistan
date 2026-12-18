package com.hakan.tagasistan

import android.content.Context
import org.robolectric.RuntimeEnvironment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** v0.9.85 finans tek kaynak: dosyaya dokunan kısım (iş listesi toplamı, değişiklik sayacı, bellekteki kayıtlar). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinanceStoreTest {
    private lateinit var ctx: Context
    private val ist: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")
    private fun ts(s: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = ist }.parse(s)!!.time
    private val fuel = Earnings.Fuel(50.0, 10.0)

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        Store.allFiles(ctx).forEach { it.delete() }
        Store.bumpAll(); Finance.clear(); Expenses.resetMigration()
    }

    @Test fun bahsis_is_kaydinda_ve_liste_toplami_brut() {
        val t0 = ts("2026-12-14 18:00:00")
        fun j(k: Int, owed: Double, status: String = "tamam", bonus: Double = 0.0) = JSONObject()
            .put("accepted", t0 + k * 600_000L).put("status", status).put("passenger", owed).put("bonus", bonus)
        val jobs = listOf(j(0, 254.0), j(1, 330.0), j(2, 800.0, bonus = 50.0), j(3, 240.0, status = "iptal"), j(4, 300.0))
        val pays = listOf(
            JSONObject().put("t", t0 + 1).put("job", t0).put("amount", 255.0),               // 1 TL bahşiş
            JSONObject().put("t", t0 + 2).put("job", t0 + 4 * 600_000L).put("amount", 290.0), // 10 TL eksik
        )
        val csv = Reports.jobsCsv(jobs, pays, t0, t0 + 86_400_000L)
        val total = csv.trim().lines().last()
        val book = Earnings.Book(
            t0 + 86_400_000L, emptyList(),
            jobs.map { Earnings.Job(it.optLong("accepted"), it.optString("status") != "iptal", it.optDouble("passenger"), it.optDouble("bonus"), 0.0, 0.0) },
            pays.map { Earnings.Transfer(it.optLong("t"), it.optLong("job"), it.optDouble("amount")) },
            emptyList(), emptyList(), fuel, zone = ist,
        )
        val t = book.period("Gün", Earnings.Kind.WORKDAY, t0)
        assertEquals(1725.0, t.gross, 0.001)
        assertEquals("TOPLAM;;;;;1684,0;1675,0;1,0;50,0;;;;Brüt 1725,0", total)
        // Bahşişli işin satırı: borç 254, alınan 255, bahşiş 1
        assertTrue(csv.lines()[1].contains(";254,0;255,0;1,0;"))
    }

    @Test fun yazim_sayaci_artirir_ve_gorunum_yenilenir() {
        val v0 = Store.version(Reports.FINANCE_FILES)
        // Kazanca girmeyen dosya (canlı konum, saat istatistiği) sayacı oynatmaz: önbellek boşuna düşmez
        Store.writeObj(ctx, Store.LIVE, JSONObject().put("a", 1))
        assertEquals(v0, Store.version(Reports.FINANCE_FILES))
        val t0 = System.currentTimeMillis() - 3_600_000L
        // Açık çalışma günü (gece yarısına yakın çalışan testte de iş "bugün"de kalsın)
        ctx.getSharedPreferences("tag_asistan", Context.MODE_PRIVATE).edit().putLong("workDayStart", t0 - 1000L).commit()
        Store.bumpAll()
        Store.append(ctx, Store.JOBS, JSONObject().put("accepted", t0).put("status", "tamam").put("passenger", 254.0))
        assertNotEquals(v0, Store.version(Reports.FINANCE_FILES))
        val a = Finance.compute(ctx)
        assertEquals(254.0, a.today.gross, 0.001); assertEquals(1, a.day.jobs); assertEquals(1, a.jobs.size)
        // Para geldi (₺255 havale ₺254 işe): yeni görüntü brütü ve bahşişi hemen taşır
        Store.append(ctx, Expenses.PAYMENTS, JSONObject().put("t", t0 + 1000).put("job", t0).put("amount", 255.0))
        assertNotEquals(a.version, Store.version(Reports.FINANCE_FILES))
        val b = Finance.compute(ctx)
        assertEquals(255.0, b.today.gross, 0.001); assertEquals(1.0, b.today.tips, 0.001)
        // Karttan yakalanan market kişiseldir: neti düşürmez; iş gideri yapılınca düşer
        Expenses.add(ctx, 300.0, "Market", "ORNEK MARKET", "banka")
        val c = Finance.compute(ctx)
        assertEquals(b.today.net, c.today.net, 0.001); assertEquals(300.0, c.today.personal, 0.001)
        val e = Store.readAll(ctx, Expenses.FILE).last()
        assertTrue(Expenses.setBusiness(ctx, e.optLong("t"), 300.0, true))
        assertEquals(b.today.net - 300.0, Finance.compute(ctx).today.net, 0.001)
        assertFalse(Expenses.setBusiness(ctx, 1L, 1.0, true))
    }

    @Test fun oku_degistir_yaz_tek_kilitte() {
        Store.append(ctx, Store.JOBS, JSONObject().put("accepted", 1L))
        assertTrue(Store.update(ctx, Store.JOBS) { all -> all.first().put("tip", 1.0); true })
        assertEquals(1.0, Store.readAll(ctx, Store.JOBS).first().optDouble("tip"), 0.001)
        assertFalse(Store.update(ctx, Store.JOBS) { false })
    }
}
