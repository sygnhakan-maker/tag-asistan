package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Yapay zekâ denetçisinin saf parçaları: imza, maskeleme, yasaklı düğme, cevap çözme; geliştirici modu ve sürüm bildirimi. */
@RunWith(RobolectricTestRunner::class)
class SupervisorTest {
    private val pkg = "com.martitech.driverapp"

    // ------------------------------------------------------------ yasaklı düğmeler
    @Test fun yasakliDugmeler() {
        listOf("Kabul et", "KABUL", "iptal", "İŞİ İPTAL ET", "Reddet", "Ödeme al", "ODEME", "Nakit", "Müsait ol",
            "MEŞGUL", "Çevrimdışı ol", "cevrimdisi", "Sil", "Onayla", "Gönder", "Yolculuğu Bitir", "bitir")
            .forEach { assertTrue(it, Supervisor.isForbidden(it)) }
        listOf("Tamam", "Kapat", "Anladım", "Daha sonra", "Geri", "Yol Tarifi")
            .forEach { assertFalse(it, Supervisor.isForbidden(it)) }
    }

    // ------------------------------------------------------------ maskeleme
    @Test fun maskelemeKisiselVeriyiSiler() {
        val m = Supervisor.mask("Yolcu Ahmet Yılmaz 0532 123 45 67 numarasından aradı, araç 34 ABC 123")
        assertFalse(m, m.contains("Ahmet"))
        assertFalse(m, m.contains("Yılmaz"))
        assertFalse(m, m.contains("123 45"))
        assertFalse(m, m.contains("34 ABC"))
        assertTrue(m, m.contains("[isim]"))
        assertTrue(m, m.contains("[plaka]"))
        assertEquals("[plaka]", Supervisor.mask("34ABC123").trim().let { if (it.contains("plaka")) "[plaka]" else it })
    }

    @Test fun maskelemeDugmeleriBozmaz() {
        assertEquals("Yol Tarifi", Supervisor.mask("Yol Tarifi"))
        assertEquals("Daha Sonra", Supervisor.mask("Daha Sonra"))
        assertEquals("Tamam", Supervisor.mask("Tamam"))
        assertEquals("Kalan 5 dk · 2,4 km", Supervisor.mask("Kalan 5 dk · 2,4 km"))
    }

    // ------------------------------------------------------------ imza
    @Test fun imzaRakamVeIsimdenBagimsiz() {
        val a = Supervisor.signature(pkg, listOf("Yolcu Ahmet Yılmaz rotayı değiştirdi", "Yeni varış 12 dk", "Tamam"))
        val b = Supervisor.signature(pkg, listOf("Yolcu Ayşe Demir rotayı değiştirdi", "Yeni varış 7 dk", "Tamam"))
        assertEquals(a, b)
        assertEquals(16, a.length)
    }

    @Test fun imzaFarkliPencereyiAyirir() {
        val a = Supervisor.signature(pkg, listOf("Konum izni gerekli", "Ayarlara git", "Daha sonra"))
        val b = Supervisor.signature(pkg, listOf("Uygulama güncellemesi var", "Güncelle", "Daha sonra"))
        assertNotEquals(a, b)
        assertNotEquals(a, Supervisor.signature("com.google.android.apps.maps", listOf("Konum izni gerekli", "Ayarlara git", "Daha sonra")))
    }

    @Test fun imzaIlkOnIkiKisaYazi() {
        val base = (1..12).map { "yazı $it ${"abcdefghijkl"[it - 1]}" }
        val a = Supervisor.signature(pkg, base + "on üçüncü")
        val b = Supervisor.signature(pkg, base + "başka bir şey")
        assertEquals(a, b)   // 13. yazı imzaya girmez
        val long = "x".repeat(60)
        assertEquals(Supervisor.signature(pkg, listOf("Tamam")), Supervisor.signature(pkg, listOf(long, "Tamam")))
    }

    // ------------------------------------------------------------ cevap çözme
    @Test fun cevapCozulur() {
        assertEquals(Supervisor.Decision("bas", "Tamam", "bilgi penceresi"),
            Supervisor.parse("""{"eylem":"bas","dugme":"Tamam","neden":"bilgi penceresi"}"""))
        assertEquals("bekle", Supervisor.parse("```json\n{\"eylem\":\"bekle\",\"neden\":\"yükleniyor\"}\n```")!!.action)
        assertEquals("surucuye_sor", Supervisor.parse("""{"eylem":"sürücüye_sor","neden":"emin değilim"}""")!!.action)
        assertEquals("surucuye_sor", Supervisor.parse("""{"eylem":"bas","dugme":""}""")!!.action)
        assertNull(Supervisor.parse("""{"eylem":"kabul_et"}"""))
        assertNull(Supervisor.parse("anlamadım"))
        assertNull(Supervisor.parse(null))
    }

    @Test fun kararEkranlaDenetlenir() {
        val screen = listOf("Rota değişti", "Yolcu Ahmet Yılmaz yeni adres girdi", "TAMAM", "İptal et")
        // Ekrandaki asıl yazı döner
        assertEquals(Supervisor.Decision("bas", "TAMAM", "x"), Supervisor.resolve(Supervisor.Decision("bas", "tamam", "x"), screen))
        // Yasaklı düğme basılmaz
        assertEquals("surucuye_sor", Supervisor.resolve(Supervisor.Decision("bas", "İptal et"), screen).action)
        assertEquals("surucuye_sor", Supervisor.resolve(Supervisor.Decision("bas", "Kabul"), screen).action)
        // Ekranda olmayan düğme basılmaz
        assertEquals("surucuye_sor", Supervisor.resolve(Supervisor.Decision("bas", "Kapat"), screen).action)
        // Bekle olduğu gibi kalır
        assertEquals("bekle", Supervisor.resolve(Supervisor.Decision("bekle"), screen).action)
    }

    // ------------------------------------------------------------ sınır
    @Test fun dakikaVeGunSiniri() {
        val b = Supervisor.Budget(perMinute = 3, perDay = 5)
        val t = 1_000_000L
        assertTrue(b.tryTake(t, "d1")); assertTrue(b.tryTake(t + 1, "d1")); assertTrue(b.tryTake(t + 2, "d1"))
        assertFalse(b.tryTake(t + 3, "d1"))
        assertTrue(b.tryTake(t + 60_001, "d1")); assertTrue(b.tryTake(t + 60_002, "d1"))
        assertFalse(b.tryTake(t + 200_000, "d1"))   // günde 5
        assertTrue(b.tryTake(t + 300_000, "d2"))    // yeni gün
    }

    // ------------------------------------------------------------ iş denetimi
    @Test fun isSatirlariSecilir() {
        val lines = listOf(
            "[10:00:00.000] [İŞ] {\"onceki\":1}",
            "[10:01:00.000] [TEKLİF] 120 TL",
            "[10:01:01.000] [EKRAN com.martitech.driverapp] Kabul | Reddet",
            "[10:01:02.000] [AGAC] x",
            "[10:01:03.000] [DOKUNUŞ com.martitech.driverapp] Kabul",
            "[10:01:04.000] [GORUNTU] y",
            "[10:02:00.000] [YOLCULUK] Yolcu alındı",
            "[10:03:00.000] [ARAMA] Yolcu 0532 123 45 67 arandı",
            "[10:20:00.000] [İŞ] {\"bu\":1}",
            "",
        )
        val j = Supervisor.jobLines(lines)
        assertEquals(4, j.size)
        assertTrue(j.first().contains("TEKLİF"))
        assertTrue(j.last().contains("\"bu\""))
        assertFalse(j.any { it.contains("EKRAN") || it.contains("AGAC") || it.contains("DOKUNUŞ") || it.contains("GORUNTU") })
        assertFalse(j.joinToString().contains("123 45"))
    }

    @Test fun denetimMaddeleri() {
        val out = "1. 10:01 teklif geç okundu\n- **10:05** arama iki kez yapıldı\n\n• üç\n* dört\n5) beş\n6. altı"
        assertEquals(listOf("10:01 teklif geç okundu", "10:05 arama iki kez yapıldı", "üç", "dört", "beş"), Supervisor.reviewItems(out))
        assertTrue(Supervisor.reviewItems(null).isEmpty())
    }

    // ------------------------------------------------------------ geliştirici modu ve sürüm bildirimi
    @Test fun gelistiriciYuklemesi() {
        assertTrue(DevMode.shouldUpload(devMode = true, uploadReady = true, hasNew = true, busy = false))
        assertFalse(DevMode.shouldUpload(devMode = false, uploadReady = true, hasNew = true, busy = false))
        assertFalse(DevMode.shouldUpload(devMode = true, uploadReady = false, hasNew = true, busy = false))
        assertFalse(DevMode.shouldUpload(devMode = true, uploadReady = true, hasNew = false, busy = false))
        assertFalse(DevMode.shouldUpload(devMode = true, uploadReady = true, hasNew = true, busy = true))
    }

    @Test fun yeniKayitVarMi() {
        assertFalse(Recorder.hasMeaningful(listOf("[10:00:00.000] [KAYIT] Gönderildi: x.zip · telefondaki kayıt temizlendi", "")))
        assertTrue(Recorder.hasMeaningful(listOf("[10:00:00.000] [KAYIT] Gönderildi", "[10:01:00.000] [YOLCULUK] Yolcu alındı")))
        assertTrue(Recorder.hasMeaningful(listOf("[10:01:00.000] [EKRAN com.martitech.driverapp] Tamam")))
    }

    @Test fun surumBildirimiBirKez() {
        assertTrue(UpdateWatch.shouldNotify(latest = 75, current = 74, lastNotified = 0))
        assertFalse(UpdateWatch.shouldNotify(latest = 75, current = 74, lastNotified = 75))
        assertTrue(UpdateWatch.shouldNotify(latest = 76, current = 74, lastNotified = 75))
        assertFalse(UpdateWatch.shouldNotify(latest = 74, current = 74, lastNotified = 0))
        assertEquals("Yeni sürüm var: v0.9.38", UpdateWatch.title("0.9.38"))
        assertEquals("Yeni sürüm var: v0.9.38", UpdateWatch.title("v0.9.38"))
    }
}
