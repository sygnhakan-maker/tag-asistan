package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kayıtlardan alınmış gerçek ekran yazılarıyla: Haritalar okuma, rota doğrulama, iş sırası. */
class PilotTest {
    private fun screen(s: String) = s.split(" | ")

    // 14.12 15:47:19 — ikinci işte (Ovacık Sk., Martı 2,5 km) Haritalar'ın açtığı önizleme: önceki işin adresi
    private val wrongPreview = screen("Alternatif rota İstanbul - Şile Yolu ve Mimar Sinan Cd. üzerinden 11 dakika | Seçili rota Şile Otoyolu üzerinden 9 dakika, Yakıt verimliliği en yüksek rota | Araba | Seçenekler | Paylaş | Kapat | Sürüş modu: 9 dakika | 9 dk. | (5,7 km) | Trafik | Adımlar | 130 m | 3. adım, 130 m ilerleyin | Konumunuz | Başlangıç konumu, Konumunuz | Çağlayan Sk. No:6, Mimar Sinan, 34782 Dudullu Organize Sanayi Bölgesi/Çekmeköy/İstanbul | Hedef, Çağlayan Sk. No:6, Mimar Sinan, 34782 Dudullu Organize Sanayi Bölgesi/Çekmeköy/İstanbul | Başla | Başla | Durak ekle")
    // 14.12 15:47:18 — aynı önizleme, mesafe henüz yazılmamış
    private val previewNoKm = screen("Araba | Seçenekler | Kapat | Sürüş modu: | En iyi rota bulunuyor... | Konumunuz | Hedef, Çağlayan Sk. No:6, Mimar Sinan, 34782 Dudullu Organize Sanayi Bölgesi/Çekmeköy/İstanbul | Katmanlar | Başla | Başla | Durak ekle")
    // 14.12 15:42:44 — ilk işin navigasyonu
    private val nav = screen("Adım listesini açmak için etkinleştirin | 13 dk. | Şu kadar süre sonra hedefinize varacaksınız: 13 dk. | Yakıt verimliliği en yüksek rota | 6,4 km  •  15:55 | Kalan mesafe: 6,4 km, tahmini varış saati: 15:55 | Navigasyonu kapat | Park İçi Yolu yönünde ilerleyin | 20 m | 20 m ilerleyin")

    @Test fun onizlemeOkunur() {
        val v = MapsScreen.parse(wrongPreview)
        assertEquals(MapsScreen.Kind.PREVIEW, v.kind)
        assertEquals(5.7, v.km!!, 0.001)
        assertTrue(v.hedef.startsWith("Çağlayan Sk. No:6"))
        assertTrue(v.routeUi)
    }

    @Test fun mesafesizOnizleme() {
        val v = MapsScreen.parse(previewNoKm)
        assertEquals(MapsScreen.Kind.PREVIEW, v.kind)
        assertNull(v.km)
    }

    @Test fun navigasyonOkunur() {
        val v = MapsScreen.parse(nav)
        assertEquals(MapsScreen.Kind.NAV, v.kind)
        assertEquals(6.4, v.km!!, 0.001)
        assertEquals(13, v.etaMin)
        val m = MapsScreen.parse(screen("Şu kadar süre sonra hedefinize varacaksınız: 1 dk. | Kalan mesafe: 250 m, tahmini varış saati: 15:55 | Navigasyonu kapat"))
        assertEquals(0.25, m.km!!, 0.001)
    }

    @Test fun digerEkranlar() {
        assertEquals(MapsScreen.Kind.NONE, MapsScreen.parse(emptyList()).kind)
        assertEquals(MapsScreen.Kind.ARRIVED, MapsScreen.parse(screen("Varış noktası: Gedikpaşa Cd. No:12 | Yeniden Başlat")).kind)
        val home = MapsScreen.parse(screen("Burada arayın | Atakent | Yol tarifi | Katmanlar"))
        assertEquals(MapsScreen.Kind.OTHER, home.kind)
        assertFalse(home.routeUi)
    }

    /** 14.12 15:47: Martı 2,5 km diyor, Haritalar önceki işin adresine 5,7 km gösteriyor → Başla'ya basılmaz. */
    @Test fun olay_14_12_15_47() {
        val v = MapsScreen.parse(wrongPreview)
        val prev = "Çağlayan Sk. No:6, Mimar Sinan, 34782 Dudullu Organize Sanayi Bölgesi/Çekmeköy/İstanbul"
        assertFalse(RouteCheck.check(2.5, v.km, v.hedef, prev, fresh = true).ok)
        // Önceki hedef bilinmese de mesafe tek başına yakalar
        assertFalse(RouteCheck.check(2.5, v.km, v.hedef, "", fresh = true).ok)
        // Mesafe okunamasa da hedef tek başına yakalar
        assertFalse(RouteCheck.check(2.5, null, v.hedef, prev, fresh = true).ok)
    }

    /** Kayıtlardaki öbür yanlış rotalar. */
    @Test fun yanlisRotalar() {
        assertFalse(RouteCheck.check(5.0, 6.5, "İşgören Sk. No:28, Topçular, Eyüpsultan", "", true).ok)   // 14.12 03:23
        assertFalse(RouteCheck.check(4.7, 15.0, "", "", true).ok)                                          // 14.12 00:12
        assertFalse(RouteCheck.check(3.4, 13.0, "", "", true).ok)                                          // 13.12 16:57
        assertFalse(RouteCheck.check(2.9, 0.6, "", "", true).ok)                                           // 13.12 20:54
    }

    /** Kayıtlardaki doğru rotalar reddedilmemeli (Martı km → Haritalar km). */
    @Test fun dogruRotalar() {
        val ok = listOf(6.3 to 6.4, 2.5 to 2.6, 4.6 to 5.5, 7.6 to 7.6, 5.0 to 4.2, 4.1 to 3.8, 2.9 to 2.9,
            7.1 to 7.8, 17.8 to 17.0, 2.0 to 2.2, 9.5 to 9.5, 1.4 to 1.7, 5.6 to 5.6, 1.1 to 1.0, 0.47 to 0.5)
        for ((marti, maps) in ok) assertTrue("$marti → $maps", RouteCheck.check(marti, maps, "", "", true).ok)
        // Yolda yeniden alınan rota: araç yol almış, Haritalar daha kısa gösterir
        assertTrue(RouteCheck.check(5.6, 1.0, "", "", fresh = false).ok)
        assertFalse(RouteCheck.check(5.6, 9.0, "", "", fresh = false).ok)
        // Bilinmeyen mesafe: karar verilemez, engellenmez
        assertTrue(RouteCheck.check(null, 4.0, "Ak Sk. No:7", "", true).ok)
    }

    private fun task(k: JobQueue.Kind, why: String = "", text: String = "", byDriver: Boolean = false) =
        JobQueue.Task(k, text, null, why, byDriver, 0L)

    /** Kabulden sonra: rota → mesaj sırası; araya iş girince hiçbiri kaybolmaz. */
    @Test fun siraKaybolmaz() {
        val q = JobQueue()
        assertTrue(q.add(task(JobQueue.Kind.ROUTE, "kabul")))
        assertTrue(q.add(task(JobQueue.Kind.MSG, "kabul")))
        assertFalse(q.add(task(JobQueue.Kind.ROUTE, "perde")))          // aynı iş ikinci kez girmez
        val r = q.take({ true })!!
        assertEquals(JobQueue.Kind.ROUTE, r.kind)
        assertNull(q.take({ true }))                                       // biri çalışırken ikincisi başlamaz
        // 14.12 15:47: sürücü perdeden bir düğmeye bastı → rota yarıda kesildi
        assertTrue(q.finished(interrupted = true))
        assertTrue(q.add(task(JobQueue.Kind.ARRIVE, "perde", byDriver = true), front = true))
        assertEquals(listOf(JobQueue.Kind.ARRIVE, JobQueue.Kind.ROUTE, JobQueue.Kind.MSG), q.pending().map { it.kind })
        assertEquals(JobQueue.Kind.ARRIVE, q.take({ true })!!.kind); q.finished(false)
        assertEquals(JobQueue.Kind.ROUTE, q.take({ true })!!.kind); q.finished(false)
        assertEquals(JobQueue.Kind.MSG, q.take({ true })!!.kind); q.finished(false)
        assertNull(q.take({ true }))
    }

    /** Gereksiz kalan iş (yolcu yazdı → arama) başlamadan düşer; sonsuz yeniden deneme olmaz. */
    @Test fun gereksizIsDuser() {
        val q = JobQueue()
        q.add(task(JobQueue.Kind.CALL, "kabul mesajına cevap yok"))
        q.add(task(JobQueue.Kind.MSG, "cevap", "Tamamdır"))
        q.add(task(JobQueue.Kind.MSG, "cevap", "Geliyorum"))
        val dropped = ArrayList<JobQueue.Kind>()
        val t = q.take({ it.kind != JobQueue.Kind.CALL }) { dropped += it.kind }!!
        assertEquals(listOf(JobQueue.Kind.CALL), dropped)
        assertEquals("Tamamdır", t.text)
        assertTrue(q.finished(true)); q.take({ true })
        assertTrue(q.finished(true)); q.take({ true })
        assertFalse(q.finished(true))                                      // üçüncü kesintide bırakılır
        assertEquals("Geliyorum", q.take({ true })!!.text)
    }

    // 14.12 19:27 — sohbet yerine Martı'nın sol menüsü açıldı, Geri kapatmadı
    private val menu = listOf("Gümüş\nHakan Saygın\nProfilini Görüntüle", "Yolculuk Geçmişi", "Martı Pro", "Ödüller",
        "1.000 TL sana, 1.000 TL arkadaşına YAKIT HEDİYE!", "Davet Et", "Sürücü Merkezi", "Yardım", "Çıkış Yap", "v2.48.3+916")
    private val sheet = screen("İptal Et | Güvenlik | TAG | S. Ç.(4.83 ★)\n₺220 | Ödeme Yöntemi | Nakit | Yolculuk Tercihleri | 4 dk (1 km) uzaklıkta | Yol Tarifi | Adresteyim")

    @Test fun solMenuTaninir() {
        assertTrue(MartiScreen.isMenu(menu))
        assertFalse(MartiScreen.isMenu(sheet))
        assertFalse(MartiScreen.isTripSheet(menu))
        assertFalse(MartiScreen.isChat(menu))
    }

    /** Panel ikonları: [menü, sohbet, planlayıcı] sol kenarları; yalnız son ikisi seçilmeli. */
    @Test fun ikonlarPaneleGoreSecilir() {
        fun pick(sheetL: Int, sheetR: Int, lefts: List<Int>) = lefts.filter { MartiScreen.inRightHalf(it, sheetL, sheetR) }
        // 19:00:05 — pencere yerinde: panel [68…1013]
        assertEquals(listOf(799, 917), pick(68, 1013, listOf(68, 799, 917)))
        // 19:27:44 — pencere kayarak geliyor: panel [873…1731]; ekranın yarısına (540) göre menü düğmesi de seçiliyordu
        assertEquals(listOf(1537, 1644), pick(873, 1731, listOf(873, 1537, 1644)))
        // 18:58:24 — panel [941…1797]
        assertEquals(listOf(1603, 1710), pick(941, 1797, listOf(941, 1603, 1710)))
    }

    @Test fun pencereOturduMu() {
        assertTrue(MartiScreen.windowSettled(0, 1080, 1080))
        assertFalse(MartiScreen.windowSettled(811, 1792, 1080))     // 19:27:44 kayarken
        assertFalse(MartiScreen.windowSettled(36, 1108, 1080))      // 18:54:29 son kareler
        assertFalse(MartiScreen.windowSettled(29, 1051, 1080))      // 18:55:47 küçülmüş
    }

    // ---- 15.12 01:04 kaydı

    @Test fun iptalDugmesiGeriSayimla() {
        assertTrue(MartiScreen.isCancelButton("İptal Et"))
        assertTrue(MartiScreen.isCancelButton("İptal Et\n00:47"))
        assertFalse(MartiScreen.isCancelButton("İptal Etmek İstemiyorum"))
        assertFalse(MartiScreen.isCancelButton("Yolcu iptal etmemi istedi."))
    }

    @Test fun bonusPenceresi() {
        val popup = listOf("₺50 Uzak eşleşme bonusu\nYolculuk bittiğinde yolcudan ₺810 alacaksın, ₺50 akaryakıt bakiyesi ertesi gün hesabına yüklenecektir.", "Tamam", "Kapat")
        assertTrue(MartiScreen.isBonusNotice(popup))
        // Yolculuk panelinde de bonus yazar: o pencere değildir
        val sheet = screen("Güvenlik | TAG | L. İ.(5.0 ★) | Uzak Eşleşme Bonusu | ₺50 | ₺50 Uzak eşleşme bonusu dahil | Yol Tarifi | Bitir")
        assertFalse(MartiScreen.isBonusNotice(sheet))
    }

    @Test fun selfieYalnizBilgi() {
        val notice = listOf("Selfie doğrulaması gerekli 📸\nSelfie doğrulaması gerektiği için durumun meşgule alındı. Selfie çekip onaylandıktan sonra tekrar müsaite geçebilirsin.", "TAG", "Değerlendirilmemiş TAG Yolculuğun Var!")
        assertTrue(MartiScreen.isSelfieNoticeOnly(notice))
        assertFalse(MartiScreen.isHome(notice))
        assertFalse(MartiScreen.isSelfieNoticeOnly(notice + "Fotoğraf Çek"))
    }

    @Test fun hesapAdimiBeklemez() {
        var t = 0L
        val pending = ArrayList<Pair<Long, () -> Unit>>()
        val r = FlowRunner({ ms, f -> pending += (t + ms) to f }, { t }, {})
        var done = false
        r.start(Flow("x", 1, listOf(Step("a", quick = true), Step("b", quick = true)), onDone = { done = true }))
        // Zaman ilerlemeden (0 ms'lik işler) iki adım da biter
        var guard = 0
        while (pending.isNotEmpty() && guard++ < 20) {
            val now = pending.filter { it.first <= t }
            if (now.isEmpty()) break
            pending.removeAll(now); now.forEach { it.second() }
        }
        assertTrue(done)
    }
}
