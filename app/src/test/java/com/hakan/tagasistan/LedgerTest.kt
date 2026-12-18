package com.hakan.tagasistan

import android.content.Context
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** v0.9.85 Enpara hesap defteri: bakiye, mutabakat, bildirimin iki yoldan tek kez işlenmesi, düzeltme / silme. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerTest {
    private lateinit var ctx: Context
    private val enpara = "com.enparabank.retail"
    private val outRaw = "12/12/2026 tarihinde vadesiz TL hesabınızdan Ad Soyad adlı alıcıya 3,000.00 TL tutarında " +
        "para transferi (FAST) yapıldı. İşlem sonrası hesap bakiyesi: 6,184.50 TL"
    private val inRaw = "12/12/2026 tarihinde vadesiz TL hesabınıza Ad Soyad adlı göndericiden 265,00 TL tutarında para " +
        "transferi (FAST) gelmiştir. İşlem sonrası hesap bakiyesi: 6.449,50 TL"
    private val cardRaw = "Vadesiz TL hesabınıza bağlı 0000 ile biten Encard'ınızla 12/12/2026 tarihinde ORNEK MARKET " +
        "ISTANBUL TR firmasında 115,00 TL tutarında harcama yapıldı."

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        Store.allFiles(ctx).forEach { it.delete() }
        Store.bumpAll(); Finance.clear(); Expenses.resetMigration(); Ledger.resetMigration()
        Prefs(ctx).apply { balanceAt = 0L; balanceBase = 0.0; ledgerImported = false }
    }

    private fun e(id: Long, t: Long, incoming: Boolean, amount: Double, bal: Double? = null, deleted: Boolean = false) =
        Ledger.Entry(id, t, incoming, amount, "x", if (bal != null) Ledger.BANK else Ledger.MANUAL, bal = bal, deleted = deleted)

    // ------------------------------------------------------------ ayrıştırma
    @Test fun bildirimdekiBakiyeOkunur() {
        assertEquals(6184.50, BankParser.parse(outRaw).balance!!, 0.001)
        assertEquals(3000.0, BankParser.parse(outRaw).amount!!, 0.001)
        assertEquals(6449.50, BankParser.parse(inRaw).balance!!, 0.001)
        assertEquals(265.0, BankParser.parse(inRaw).amount!!, 0.001)
        assertNull(BankParser.parse(cardRaw).balance)
        assertEquals(900.0, BankParser.balance("Hesabınıza 100 TL yüklendi. Kalan bakiyeniz 900 TL")!!, 0.001)
    }

    @Test fun bankaPaketiDaraltildi() {
        assertTrue(Recorder.isBank(enpara))
        assertTrue(Recorder.isBank("com.garanti.cepsubesi"))
        assertTrue(Recorder.isBank("com.teb"))
        // Adında "bank" / "finans" geçen ama banka olmayan uygulama para işlemez
        assertFalse(Recorder.isBank("com.ornek.powerbank"))
        assertFalse(Recorder.isBank("com.ornek.finanshaber"))
        assertFalse(Recorder.isBank("com.ornek.notebook"))
        assertFalse(Recorder.isBankNotice("com.ornek.finanshaber", "Dolar 45 TL oldu"))
        assertFalse(Recorder.isBankNotice("com.ornek.sohbet", outRaw))
        // Bilinmeyen ama banka olabilecek uygulama: yalnız metni hesap hareketi olarak ayrışıyorsa
        assertTrue(Recorder.isBankNotice("com.yenibank.mobil", outRaw))
        // Gizlilik tarafı geniş kalır
        assertTrue(Recorder.isBankLike("com.ornek.powerbank"))
        // Perdede: banka olmayan uygulamanın bildirimi "hesap hareketi" özetine çevrilmez
        assertEquals("Dolar 45 TL oldu", CoverNotices.shown("com.ornek.finanshaber", "", "Dolar 45 TL oldu").second)
        assertEquals("" to "3000 TL gönderildi", CoverNotices.shown(enpara, "Ad Soyad", outRaw))
    }

    // ------------------------------------------------------------ saf hesap
    @Test fun bakiyeTabanVeSonrakiHareketler() {
        val list = listOf(e(1, 50, true, 999.0), e(2, 100, true, 400.0), e(3, 200, false, 150.25), e(4, 300, true, 50.0, deleted = true))
        // Tabandan önceki (ve tabanla aynı andaki) hareket sayılmaz; silinen sayılmaz
        assertEquals(1249.75, Ledger.balance(1000.0, 50, list), 0.001)
        assertEquals(1400.0, Ledger.balance(1000.0, 50, list, upTo = 100), 0.001)
        val s = Ledger.summary(1000.0, 50, list, dayFrom = 100)
        assertEquals(1249.75, s.balance!!, 0.001)
        assertEquals(400.0, s.todayIn, 0.001); assertEquals(150.25, s.todayOut, 0.001); assertEquals(2, s.todayCount)
        assertNull(Ledger.summary(null, 0, list, 0).balance)
    }

    @Test fun mutabakatFarki() {
        // Taban 1000; +400 yakalandı; 120'lik bir harcama yakalanmadı; sonraki bildirim bakiyeyi 1080 gösteriyor
        val list = listOf(e(1, 100, true, 400.0), e(2, 200, false, 200.0, bal = 1080.0), e(3, 300, true, 50.0))
        val r = Ledger.recon(1000.0, 10, list)!!
        assertEquals(1200.0, r.ledgerBal!!, 0.001)
        assertEquals(-120.0, r.diff!!, 0.001)
        assertTrue(r.mismatch)
        // Düzelt: taban bildirimdeki bakiye; ondan sonraki hareket saymaya devam eder
        val (b, at) = Ledger.fixed(r)
        assertEquals(1130.0, Ledger.balance(b, at, list), 0.001)
        assertNull(Ledger.summary(b, at, list, 0).diff)
        // Tutuyorsa uyarı yok
        assertFalse(Ledger.recon(1000.0, 10, listOf(e(1, 100, false, 200.0, bal = 800.0)))!!.mismatch)
        // Taban bildirimden sonra yazıldıysa karşılaştırma yok; taban yoksa bildirimdeki bakiye önerilir
        assertNull(Ledger.recon(1000.0, 500, list))
        assertNull(Ledger.recon(null, 0, list)!!.diff)
    }

    // ------------------------------------------------------------ tekilleştirme
    @Test fun ayniBildirimIkiYoldanTekKayit() {
        val g = BankInbox.Gate()
        // Erişilebilirlik olayı "metin"i, dinleyici "uzun metin"i de taşıyabilir; boşluk farkı anahtarı değiştirmez
        val a = BankInbox.key(enpara, outRaw, "", 5_000L)
        val b = BankInbox.key(enpara, outRaw.take(40), outRaw.replace(" ", "  "), 5_000L)
        assertEquals(a, b)
        assertTrue(g.fresh(a, 1_000))
        assertFalse(g.fresh(b, 1_200))
        // Aynı bildirimin saatler sonraki yeniden yayını (aynı bildirim zamanı) da geçmez
        assertFalse(g.fresh(a, 1_000 + 6 * 3_600_000L))
        // Bakiyesi farklı (ayrı işlem) bildirim geçer
        assertTrue(g.fresh(BankInbox.key(enpara, inRaw, "", 6_000L), 1_300))
        // Bildirim zamanı yoksa: aynı metin 2 dk içinde geçmez, sonra geçer
        val k0 = BankInbox.key(enpara, cardRaw, "", 0L)
        assertTrue(g.fresh(k0, 2_000)); assertFalse(g.fresh(k0, 60_000)); assertTrue(g.fresh(k0, 2_000 + BankInbox.WINDOW_MS))
    }

    @Test fun ikiYoldanGelenBildirimDeftereBirKezYazilir() {
        Ledger.setBase(ctx, 9184.50, at = System.currentTimeMillis() - 1000)
        // 1) erişilebilirlik olayı  2) bildirim erişimi (aynı Notification: aynı zaman)
        val w = System.currentTimeMillis()   // bildirimin kendi zamanı (eski bildirim işlenmez: güncel olmalı)
        BankInbox.handle(ctx, enpara, "Enpara", outRaw, "", "", w)
        BankInbox.handle(ctx, enpara, "Enpara", outRaw, outRaw, "", w, " (bildirim erişimi)")
        val list = Ledger.list(ctx)
        assertEquals(1, list.size)
        val x = list.single()
        assertFalse(x.incoming); assertTrue(x.auto)
        assertEquals(3000.0, x.amount, 0.001)
        assertEquals(6184.50, x.bal!!, 0.001)
        assertEquals(1, Store.readAll(ctx, Expenses.FILE).size)
        // Süreç yeniden başladı (bellekteki kapı boş): çekmecedeki bildirimin yeniden yayını defterden tanınır
        BankInbox.clear()
        Thread.sleep(5)
        assertNull(BankInbox.handle(ctx, enpara, "Enpara", "başka", outRaw, "", w))
        assertEquals(1, Ledger.list(ctx).size)
        assertEquals(1, Store.readAll(ctx, Expenses.FILE).size)
        // Bakiye tutuyor: uyarı yok
        val s = Ledger.summary(ctx)
        assertEquals(6184.50, s.balance!!, 0.001)
        assertNull(s.diff)
    }

    @Test fun enparaDisiBankaDeftereYazilmaz() {
        assertTrue(Ledger.list(ctx).isEmpty())   // defter açıldı (eski kayıt alımı bir kez yapıldı)
        BankInbox.handle(ctx, "com.garanti.cepsubesi", "Banka", cardRaw, "", "", System.currentTimeMillis())
        assertEquals(1, Store.readAll(ctx, Expenses.FILE).size)   // gider yine yakalanır
        assertTrue(Ledger.list(ctx).isEmpty())                     // ama Enpara bakiyesini etkilemez
        // Banka olmayan uygulama hiçbir şey yazmaz
        BankInbox.handle(ctx, "com.ornek.sohbet", "x", inRaw, "", "", System.currentTimeMillis())
        assertTrue(Store.readAll(ctx, Expenses.INCOME).isEmpty())
    }

    // ------------------------------------------------------------ düzeltme / silme
    @Test fun gelenParaDuzeltilirVeSilinir() {
        val now = System.currentTimeMillis()
        Ledger.setBase(ctx, 1000.0, at = now - 60_000)
        Store.append(ctx, Store.JOBS, JSONObject().put("accepted", now - 600_000L).put("ended", now - 60_000L)
            .put("status", "tamam").put("passenger", 264.0))
        val msg = BankInbox.handle(ctx, enpara, "Enpara", inRaw, "", "", now)
        assertNotNull(msg)
        val x = Ledger.list(ctx).single()
        assertTrue(x.incoming); assertEquals(265.0, x.amount, 0.001)
        assertEquals(now - 600_000L, x.job)
        assertEquals(1.0, Store.readAll(ctx, Store.JOBS).single().optDouble("tip"), 0.001)
        assertEquals(1265.0, Ledger.summary(ctx).balance!!, 0.001)
        // Düzelt: tutar 264 → gelen para, ödeme ve bahşiş de düzelir; satır "düzeltildi" olur
        assertTrue(Ledger.edit(ctx, x.id, true, 264.0, "Yolcu ödemesi"))
        val y = Ledger.list(ctx).single()
        assertTrue(y.edited); assertEquals(x.id, y.id); assertEquals(6449.50, y.bal!!, 0.001)
        assertEquals(264.0, Store.readAll(ctx, Expenses.INCOME).single().optDouble("amount"), 0.001)
        assertEquals(264.0, Store.readAll(ctx, Expenses.PAYMENTS).single().optDouble("amount"), 0.001)
        assertEquals(0.0, Store.readAll(ctx, Store.JOBS).single().optDouble("tip"), 0.001)
        assertEquals(1264.0, Ledger.summary(ctx).balance!!, 0.001)
        // Sil: bakiyeden çıkar, gelen para ve iş eşleşmesi kalkar; aynı bildirim yeniden yazılmaz
        assertTrue(Ledger.remove(ctx, x.id))
        assertTrue(Ledger.list(ctx).isEmpty())
        assertEquals(1000.0, Ledger.summary(ctx).balance!!, 0.001)
        assertTrue(Store.readAll(ctx, Expenses.INCOME).isEmpty())
        assertTrue(Store.readAll(ctx, Expenses.PAYMENTS).isEmpty())
        assertFalse(Store.readAll(ctx, Store.JOBS).single().has("bankPaid"))
        BankInbox.clear()
        assertNull(BankInbox.handle(ctx, enpara, "Enpara", inRaw, "", "", now))
        assertTrue(Ledger.list(ctx).isEmpty())
        assertFalse(Ledger.remove(ctx, x.id))
    }

    @Test fun elleHareketBakiyeyiEtkilerNetiEtkilemez() {
        Ledger.setBase(ctx, 500.0, at = System.currentTimeMillis() - 1000)
        val a = Ledger.addManual(ctx, false, 120.0, "Nakit çekme")!!
        val b = Ledger.addManual(ctx, true, 400.0, "")!!
        assertEquals("Gelen", b.note); assertFalse(a.auto)
        assertTrue(a.id != b.id)
        assertEquals(780.0, Ledger.summary(ctx).balance!!, 0.001)
        // Defter bakiye içindir: gider satırı yazılmadı, net değişmez
        assertTrue(Store.readAll(ctx, Expenses.FILE).isEmpty())
        // İş gideri işaretlenirse tek olaydan gider satırı da doğar ve deftere bağlanır
        val c = Ledger.addManual(ctx, false, 80.0, "Otopark", business = true)!!
        val exp = Store.readAll(ctx, Expenses.FILE).single()
        assertEquals(c.exp, exp.optLong("t")); assertTrue(Expenses.isBusiness(exp))
        // Karttan yakalanan harcama: kişisel (nete girmez) ama bakiyeden düşer; yön düzeltilirse gider satırı kalkar
        Thread.sleep(3)
        BankInbox.handle(ctx, enpara, "Enpara", cardRaw, "", "", System.currentTimeMillis())
        val card = Ledger.list(ctx).first { it.auto }
        assertEquals(585.0, Ledger.summary(ctx).balance!!, 0.001)
        assertFalse(Expenses.isBusiness(Store.readAll(ctx, Expenses.FILE).first { it.optLong("t") == card.exp }))
        assertTrue(Ledger.edit(ctx, card.id, false, 150.0, ""))
        assertEquals(150.0, Store.readAll(ctx, Expenses.FILE).first { it.optLong("t") == card.exp }.optDouble("amount"), 0.001)
        assertTrue(Ledger.edit(ctx, card.id, true, 150.0, ""))
        assertEquals(1, Store.readAll(ctx, Expenses.FILE).size)
        assertEquals(850.0, Ledger.summary(ctx).balance!!, 0.001)
        assertNull(Ledger.addManual(ctx, true, 0.0, "x"))
    }

    @Test fun gunOzetindeBakiye() {
        assertNull(Finance.compute(ctx).day.balance)
        Ledger.setBase(ctx, 2000.0, at = System.currentTimeMillis() - 1000)
        Ledger.addManual(ctx, true, 250.0, "x")
        val s = Finance.compute(ctx)
        assertEquals(2250.0, s.day.balance!!, 0.001)
        assertEquals(250.0, s.account!!.todayIn, 0.001)
    }

    @Test fun eskiGelenParalarDeftereAlinir() {
        val now = System.currentTimeMillis()
        Store.append(ctx, Expenses.INCOME, JSONObject().put("t", now - 5_000).put("amount", 300.0).put("from", ""))
        Store.append(ctx, Expenses.FILE, JSONObject().put("t", now - 4_000).put("amount", 90.0).put("category", "Market")
            .put("note", "ORNEK").put("source", "banka"))
        Store.append(ctx, Expenses.FILE, JSONObject().put("t", now - 3_000).put("amount", 50.0).put("category", "Yemek")
            .put("note", "x").put("source", "elle"))
        val list = Ledger.list(ctx)
        assertEquals(2, list.size)   // elle girilen gider hesap hareketi sayılmaz
        // Taban sonradan yazılır: eski hareketler bakiyeyi etkilemez, ama düzeltilebilir / silinebilir
        Ledger.setBase(ctx, 1000.0)
        assertEquals(1000.0, Ledger.summary(ctx).balance!!, 0.001)
        assertTrue(Ledger.remove(ctx, list.first { it.incoming }.id))
        assertTrue(Store.readAll(ctx, Expenses.INCOME).isEmpty())
    }

    // ------------------------------------------------------------ 18.12 inceleme düzeltmeleri
    /** Kaçan hareket elle eklenince fark kapanır; "Düzelt" ikinci kez düşmez. */
    @Test fun kacanHareketElleEklenirseFarkKapanir() {
        // Taban 5.000 (t=1000). 100 TL'lik harcamanın bildirimi kaçtı; 5000'de bakiye yazan gelen 200 TL bildirimi geldi
        val list = listOf(e(1, 5_000, true, 200.0, bal = 5_100.0))
        val r = Ledger.recon(5_000.0, 1_000, list)!!
        assertEquals(-100.0, r.diff!!, 0.001)
        // Farkı kapatan elle hareket (giden 100) bildirimin hemen öncesine yazılır
        val t = Ledger.manualTime(r, 1_000, false, 100.0, 9_000)
        assertEquals(4_999L, t)
        val fixed = list + e(2, t, false, 100.0)
        assertFalse(Ledger.recon(5_000.0, 1_000, fixed)!!.mismatch)
        assertEquals(5_100.0, Ledger.balance(5_000.0, 1_000, fixed), 0.001)
        // Farkın bir kısmını kapatan da öne yazılır; ters yöndeki, farkı aşan ya da fark yokken eklenen "şimdi"de kalır
        assertEquals(4_999L, Ledger.manualTime(r, 1_000, false, 40.0, 9_000))
        assertEquals(9_000L, Ledger.manualTime(r, 1_000, true, 100.0, 9_000))
        assertEquals(9_000L, Ledger.manualTime(r, 1_000, false, 150.0, 9_000))
        assertEquals(9_000L, Ledger.manualTime(Ledger.recon(5_000.0, 1_000, fixed), 1_000, false, 100.0, 9_000))
        assertEquals(9_000L, Ledger.manualTime(null, 1_000, false, 100.0, 9_000))
        // Taban bildirimin hemen öncesindeyse hareket tabandan sonraya düşer (sayılır)
        assertEquals(5_000L, Ledger.manualTime(Ledger.recon(5_000.0, 4_999, list), 4_999, false, 100.0, 9_000))
    }

    @Test fun elleDuzeltmedenSonraDuzeltCiftDusmez() {
        val now = System.currentTimeMillis()
        Ledger.setBase(ctx, 1000.0, at = now - 60_000)
        // Bildirim 6.449,50 diyor; defter 1.265: 5.184,50 eksik (kaçan gelen hareket)
        BankInbox.handle(ctx, enpara, "Enpara", inRaw, "", "", now)
        assertEquals(5184.50, Ledger.summary(ctx).diff!!, 0.001)
        val m = Ledger.addManual(ctx, true, 5184.50, "Kaçan havale")!!
        val notice = Ledger.list(ctx).first { it.auto }
        assertTrue("elle hareket bildirimin öncesine yazılır", m.t < notice.t)
        val s = Ledger.summary(ctx)
        assertNull("uyarı kapandı", s.diff)
        assertEquals(6449.50, s.balance!!, 0.001)
        assertFalse("düzeltilecek fark yok", Ledger.reconcile(ctx))
        assertEquals(6449.50, Ledger.summary(ctx).balance!!, 0.001)
    }

    @Test fun eskiBildiriminYenidenYayiniIslenmez() {
        val now = 10_000_000L
        assertFalse(BankInbox.stale(now - 60_000, now))
        assertTrue(BankInbox.stale(now - BankInbox.MAX_AGE_MS - 1, now))
        assertFalse("zamanı olmayan bildirim bilinemez", BankInbox.stale(0L, now))
        // Hareketin zamanı: bildirimin kendi zamanı (makulse), yoksa işlendiği an
        assertEquals(now - 60_000, BankInbox.eventTime(now - 60_000, now))
        assertEquals(now, BankInbox.eventTime(0L, now))
        assertEquals(now, BankInbox.eventTime(now + 30_000, now))
        assertEquals(now, BankInbox.eventTime(now + 3_600_000, now))
        // Çekmecede duran 11 dk'lık bildirim (süreç yeniden başladı, kapı boş): hiçbir şey yazılmaz
        val t = System.currentTimeMillis()
        assertNull(BankInbox.handle(ctx, enpara, "Enpara", inRaw, "", "", t - 11 * 60_000))
        assertTrue(Store.readAll(ctx, Expenses.INCOME).isEmpty())
        assertTrue(Ledger.list(ctx).isEmpty())
    }

    @Test fun baskaBankadaSurecYenidenBaslayincaTekKayit() {
        val w = System.currentTimeMillis()
        val garanti = "com.garanti.cepsubesi"
        BankInbox.handle(ctx, garanti, "Banka", cardRaw, "", "", w)
        assertEquals(1, Store.readAll(ctx, Expenses.FILE).size)
        // Süreç yeniden başladı: bellekteki kapı ve son bildirim unutuldu; kalıcı anahtar aynı bildirimi tanır
        BankInbox.clear()
        assertNull(BankInbox.handle(ctx, garanti, "Banka", cardRaw, "", "", w, " (bildirim erişimi)"))
        assertEquals(1, Store.readAll(ctx, Expenses.FILE).size)
    }

    @Test fun ilkErisimBildirimseHareketTekYazilir() {
        // Defter hiç açılmadan (içe alım yapılmadan) ilk Enpara bildirimi geliyor
        val now = System.currentTimeMillis()
        Store.append(ctx, Expenses.INCOME, JSONObject().put("t", now - 5_000).put("amount", 300.0).put("from", ""))
        BankInbox.handle(ctx, enpara, "Enpara", inRaw, "", "", now)
        val list = Ledger.list(ctx)
        assertEquals("eski gelen para + yeni hareket; yeni hareket iki kez yazılmaz", 2, list.size)
        assertEquals(1, list.count { it.key.isNotEmpty() })
        assertEquals(1, list.count { kotlin.math.abs(it.amount - 265.0) < 0.001 })
    }

    @Test fun defterSirasiBildiriminZamaninaGore() {
        val now = System.currentTimeMillis()
        Ledger.setBase(ctx, 1000.0, at = now - 600_000)
        // Bakiyesiz kart harcaması 2 dk önce oldu ama bildirimi şimdi işleniyor: defterde kendi zamanında durur
        BankInbox.handle(ctx, enpara, "Enpara", cardRaw, "", "", now - 120_000)
        assertEquals(now - 120_000, Ledger.list(ctx).single().t)
    }
}
