package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** 18.12 kayıtları (v0.9.85 ufak işler): güncelleme koruması, sesle kod kaydı, konum türü, temizlik sonucu. */
class Fix1812dGuardsTest {
    @Test fun isSurerkenGuncellemeErtelenir() {
        val none = Tracker.Phase.NONE
        assertNull(UpdateGuard.why(none, offerOpen = false, subJob = false))
        assertFalse(UpdateGuard.busy(none, false, false))
        // Kayıttaki durum: yolcu araçtayken kurulmuştu
        assertEquals("yolcu araçta", UpdateGuard.why(Tracker.Phase.DROPOFF, false, false))
        assertEquals("yolcuya gidiliyor", UpdateGuard.why(Tracker.Phase.PICKUP, false, false))
        assertEquals("teklif ekranda", UpdateGuard.why(none, offerOpen = true, subJob = false))
        assertEquals("abone işi sürüyor", UpdateGuard.why(none, offerOpen = false, subJob = true))
        assertTrue(UpdateGuard.busy(Tracker.Phase.DROPOFF, true, true))
        assertTrue(UpdateGuard.notice("yolcu araçta").contains("yolcu araçta"))
        // Bildirim kuralı değişmedi: daha yeni ve bildirilmemiş sürüm
        assertTrue(UpdateWatch.shouldNotify(latest = 123, current = 122, lastNotified = 0))
        assertFalse(UpdateWatch.shouldNotify(latest = 123, current = 122, lastNotified = 123))
    }

    @Test fun sesleKodKaydiDuyulaniYazmaz() {
        assertEquals("Sesle kod bulundu: 1705", VoiceLog.line("1705", 3))
        val none = VoiceLog.line(null, 3)
        assertTrue(none, none.startsWith("Sesle kod bulunamadı"))
        assertTrue(VoiceLog.line(null, 0).contains("anlaşılmadı"))
        // Satırda yalnız kod ve sabit söz var: duyulan metin için yer yok
        assertFalse(none.contains("Duyulan"))
    }

    @Test fun konumTuruKosulYokkenIstenmez() {
        // Güncelleme sonrası: izin var, uygulama arkada, asistan henüz bağlı değil → istenmez, sonra yükseltilir
        assertFalse(FgsStart.withLocation(hasFine = true, hasBackground = false, appVisible = false, assistantBound = false))
        assertTrue(FgsStart.upgradeLater(hasFine = true, startedWithLocation = false))
        // Koşullardan biri yeter
        assertTrue(FgsStart.withLocation(true, false, appVisible = true, assistantBound = false))
        assertTrue(FgsStart.withLocation(true, hasBackground = true, appVisible = false, assistantBound = false))
        assertTrue(FgsStart.withLocation(true, false, appVisible = false, assistantBound = true))
        // İzin yoksa hiç istenmez ve yükseltme de beklenmez
        assertFalse(FgsStart.withLocation(hasFine = false, hasBackground = true, appVisible = true, assistantBound = true))
        assertFalse(FgsStart.upgradeLater(hasFine = false, startedWithLocation = false))
        assertFalse(FgsStart.upgradeLater(hasFine = true, startedWithLocation = true))
    }

    @Test fun dogrulanamayanAdimVarkenTamamenTemizDenmez() {
        assertTrue(CleanVerdict.unverified(ForceStop.Result.STOPPED_UNVERIFIED))
        assertTrue(CleanVerdict.unverified(ForceStop.Result.NO_TIME))
        assertFalse(CleanVerdict.unverified(ForceStop.Result.STOPPED))
        assertFalse(CleanVerdict.unverified(ForceStop.Result.ALREADY))
        // Her şey doğrulandı
        assertEquals(" · bütün adımlar tamam · tamamen temiz", CleanVerdict.overall(CleanVerdict.CLEAN, emptyList(), emptyList()))
        // Kayıttaki durum: Martı doğrulanamadı, son kontrol temiz dedi → kısmen
        val l = CleanVerdict.overall(CleanVerdict.CLEAN, emptyList(), listOf("Martı durdu mu doğrulanamadı"))
        assertTrue(l, l.endsWith("kısmen temiz"))
        assertTrue(l, l.contains("doğrulanamayanlar: Martı"))
        assertFalse(l, l.contains("tamamen temiz") || l.contains("bütün adımlar tamam"))
        // Olmayan adım da "tamamen temiz" demeyi engeller
        assertTrue(CleanVerdict.overall(CleanVerdict.CLEAN, listOf("Meşgul yapılamadı"), emptyList()).endsWith("kısmen temiz"))
        // Son kontrolün kendi sözü ("kalan: …") olduğu gibi kalır
        assertTrue(CleanVerdict.overall("kalan: silinebilir bildirim", emptyList(), listOf("x")).endsWith("kalan: silinebilir bildirim"))
        assertTrue(CleanVerdict.overall(null, emptyList(), emptyList()).endsWith("son kontrol yapılmadı"))
    }
}

/** v0.9.85 Sağlık: sorunlular üstte, Martı satırları bilgi. */
class Fix1812dHealthTest {
    private val ok = Health.Input(
        accessOn = true, accessBound = true, notifOn = true, notifBound = true, overlay = true, batteryFree = true,
        fineLocation = true, coarseLocation = true, backgroundLocation = false, canNotify = true,
        martiInstalled = true, martiBatteryFree = true,
    )

    @Test fun sorunYoksa() {
        val l = Health.items(ok)
        assertEquals(0, Health.problems(l))
        assertNull(Health.homeNote(l))
        assertEquals("Her şey yolunda", Health.headline(l).first)
        assertEquals(listOf(Health.ACCESS, Health.NOTIF_ACCESS, Health.OVERLAY, Health.BATTERY, Health.LOCATION, Health.NOTIFY,
            Health.MARTI_BATTERY, Health.MARTI_OVERLAY), l.map { it.key })
        // Martı'nın üstte gösterme izni okunamaz: her zaman bilgi + elle denetle
        val mo = l.first { it.key == Health.MARTI_OVERLAY }
        assertEquals(Health.State.INFO, mo.state); assertEquals("Denetle", mo.action); assertTrue(mo.detail.contains("elle denetle"))
        assertTrue(l.first { it.key == Health.LOCATION }.detail.contains("hassas"))
    }

    @Test fun sorunlularUstteVeSayilir() {
        val l = Health.items(ok.copy(notifOn = false, notifBound = false, batteryFree = false, martiBatteryFree = false))
        assertEquals(2, Health.problems(l))
        assertEquals(listOf(Health.NOTIF_ACCESS, Health.BATTERY), l.take(2).map { it.key })
        assertEquals("Aç", l[0].action); assertEquals("Kaldır", l[1].action)
        assertTrue(l.drop(2).none { it.state == Health.State.BAD })
        val (head, tail) = Health.headline(l)
        assertEquals("sorun var", head)
        assertEquals("Düzelmezse bakiye okunmaz ve asistan arka planda kapanabilir.", tail)
        assertEquals("Sağlık · 2 sorun: Bildirim erişimi ve 1 başka", Health.homeNote(l))
        // Martı kısıtlı görünse de sorun sayılmaz (bilgi)
        assertEquals(Health.State.INFO, l.first { it.key == Health.MARTI_BATTERY }.state)
        assertTrue(l.takeLast(2).all { it.marti })
    }

    @Test fun acikAmaBagliDegilSorundur() {
        val l = Health.items(ok.copy(accessBound = false))
        assertEquals(1, Health.problems(l))
        assertEquals(Health.ACCESS, l[0].key)
        assertTrue(l[0].detail.contains("çalışmıyor"))
        assertEquals("Sağlık · 1 sorun: Erişilebilirlik servisi", Health.homeNote(l))
        // Yaklaşık konum yetmez; Martı yoksa tek bilgi satırı
        val m = Health.items(ok.copy(fineLocation = false, martiInstalled = false, martiBatteryFree = null))
        assertEquals(Health.LOCATION, m[0].key); assertTrue(m[0].detail.startsWith("Yaklaşık"))
        assertEquals(1, m.count { it.marti })
    }
}

/** v0.9.85 gün sonu özeti: rakamlar [Finance.Day]'den, burada yalnız biçim. */
class Fix1812dDayEndTest {
    private val ist: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")
    private fun ts(s: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = ist }.parse(s)!!.time
    private val fuel = Earnings.Fuel(50.0, 10.0)

    private fun end(target: Double, balance: Double?, open: Boolean = true): Finance.End {
        val from = ts("2026-12-17 09:10"); val to = ts("2026-12-17 18:12")
        val jobs = listOf(ts("2026-12-17 09:30") to 200.0, ts("2026-12-17 16:05") to 300.0, ts("2026-12-17 16:40") to 220.0,
            ts("2026-12-17 17:20") to 180.0)
        val t = Earnings.compute(Earnings.Input(
            "Gün", Earnings.Kind.WORKDAY, from, now = to,
            shifts = listOf(Earnings.Shift(from, to, 0.0, 0.0, 0.0)),
            jobs = jobs.map { Earnings.Job(it.first, true, 700.0, 0.0, 0.0, 0.0) },
            transfers = emptyList(), incoming = emptyList(),
            expenses = listOf(Earnings.Expense(from + 1, 120.0, Earnings.PKG_CAT, pkg = "günlük")),
            fuel = fuel, zone = ist,
        ))
        return Finance.End(Finance.dayOf(t, target).copy(balance = balance), t, from, to, jobs, open, shiftOn = false)
    }

    @Test fun saatDilimleri() {
        val e = end(2500.0, null)
        val (h0, nets) = DayEnd.hourly(e.jobs, e.from, e.to, ist)
        assertEquals(9, h0)
        assertEquals(10, nets.size)                       // 09 … 18
        assertEquals(200.0, nets[0], 0.001)
        assertEquals(520.0, nets[7], 0.001)               // 16–17: iki iş
        assertEquals(180.0, nets[8], 0.001)
        assertEquals(0.0, nets[9], 0.001)
        // 24 saatten uzun gün: son 24 dilim
        assertEquals(24, DayEnd.hourly(emptyList(), e.from - 3 * 86_400_000L, e.to, ist).second.size)
        // İş yoksa tek dilim de olsa çökmez
        assertEquals(1, DayEnd.hourly(emptyList(), e.from, e.from, ist).second.size)
    }

    @Test fun ozetSozleri() {
        val e = end(2500.0, 20_262.5)
        val m = DayEnd.of(e, ist)
        assertEquals("17 Aralık Perşembe · 09:10 – 18:12", m.sub)
        assertEquals("Bugün net", m.netLabel)
        // Brüt 2800, paket 120, yakıt yok → net 2680 (ekrandaki net, Finance.Day'in neti)
        assertEquals(DayEnd.money(e.day.net), m.net)
        assertEquals("₺2.680", m.net)
        assertTrue(m.targetMet)
        assertEquals("Hedef ₺2.500 aşıldı · +₺180", m.targetLine)
        assertEquals("%107", m.pct)
        assertEquals(1f, m.progress, 0.0001f)
        assertEquals(listOf("İş", "Brüt", "Saatlik ortalama net", "Çevrim içi", "Enpara bakiyesi"), m.rows.map { it.first })
        assertEquals("4", m.rows[0].second)
        assertEquals("₺2.800", m.rows[1].second)
        assertTrue(m.rows[2].second.endsWith(" /sa"))
        assertEquals("9 sa 02 dk", m.rows[3].second)
        assertEquals("₺20.262,50", m.rows[4].second)
        assertEquals(7, m.peak)
        assertEquals(1f, m.bars[7], 0.0001f)
        assertEquals(0f, m.bars[9], 0.0001f)
        assertEquals("09", m.axisFrom); assertEquals("18", m.axisTo)
        assertEquals("saatlik iş neti · en iyi 16–17, ₺520", m.axisMid)
        assertEquals("Yakıt ₺0 · Martı ₺120 düşüldü", m.foot)
        assertTrue(m.open)
    }

    @Test fun hedefTutmadiVeBakiyeYok() {
        val m = DayEnd.of(end(4000.0, null, open = false), ist)
        assertFalse(m.targetMet)
        assertEquals("Hedef ₺4.000 · ₺1.320 kaldı", m.targetLine)
        assertEquals("%67", m.pct)
        assertEquals("girilmedi", m.rows[4].second)
        assertEquals("Son gün net", m.netLabel)
        val none = DayEnd.of(end(0.0, null), ist)
        assertEquals("Günlük hedef yok", none.targetLine); assertEquals("—", none.pct); assertEquals(0f, none.progress, 0f)
    }
}
