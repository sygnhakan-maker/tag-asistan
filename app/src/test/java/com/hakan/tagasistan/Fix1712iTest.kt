package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (17:41–17:54; v0.9.61): yapay zekâ evcil hayvan izin sorusuna "Tamam, anlaşıldı." hazırladı; perdeden
 * "Yol tarifi" görüşme sırasında "Zaten sırada" diye yutuldu; "Tekrar Rota Al!" bildirimi işlenmedi; Martı içinden
 * Müsait'e geçince eski "Meşgul'e kendim geçtim" işareti kaldı, Meşgul uyarısı çıkmadı.
 */
class Fix1712iTest {
    private val t0 = 1_700_000_000_000L
    private val facts = Reply.Facts(Reply.Leg.TO_PICKUP)

    // ------------------------------------------------------------ 1: izin sorusu, karar sürücünün
    @Test fun izinSorusuTaninir() {
        assertTrue(Reply.permissionAsk("Merhaba, köpeğimi de getirebilir miyim?"))
        assertTrue(Reply.permissionAsk("kedim var sorun olurmu"))
        assertTrue(Reply.permissionAsk("Arabada sigara içebilir miyim"))
        assertTrue(Reply.permissionAsk("2 valizim var bagaja sığar mı?"))
        assertTrue(Reply.permissionAsk("Yolda markete uğrayabilir miyiz?"))
        assertTrue(Reply.permissionAsk("5 dk bekler misiniz"))
        assertTrue(Reply.permissionAsk("4 kişiyiz olur mu"))
        // İzin değil: konum / süre sorusu, bilgi
        assertFalse(Reply.permissionAsk("Neredesiniz?"))
        assertFalse(Reply.permissionAsk("Durakta bekliyorum, ne zaman gelirsiniz?"))
        assertFalse(Reply.permissionAsk("Kapının önündeyim"))
        assertFalse(Reply.permissionAsk(""))
    }

    @Test fun izinSorusundaModelCevabiGitmez() {
        val d = Reply.decide("Tamam, anlaşıldı.", facts, message = "Köpeğimi getirebilir miyim?")
        assertNull(d.text)
        assertTrue(d.held)
        assertEquals(Reply.PERMISSION_WHY, d.rejected)
        // Ret de gönderilmez (karar sürücünün)
        assertNull(Reply.decide("Maalesef olmaz.", facts, message = "Köpeğimi getirebilir miyim?").text)
        // Model boş bıraktıysa da sürücüye karar onda denir
        assertTrue(Reply.decide("", facts, message = "Köpeğimi getirebilir miyim?").held)
        // Güvenli yedek cümle de gitmez ("sizi bekliyorum" bekleme iznine onay sayılır)
        val atPickup = Reply.Facts(Reply.Leg.AT_PICKUP)
        assertNull(Reply.decide("Tamam, bekliyorum.", atPickup, message = "5 dk bekler misiniz?").text)
    }

    @Test fun soruyaOnayReddedilir() {
        assertTrue(Reply.approves("Tamam, anlaşıldı."))
        assertTrue(Reply.approves("Olur."))
        assertTrue(Reply.approves("Tabii ki"))
        assertFalse(Reply.approves("Yoldayım, geliyorum."))
        assertEquals(Reply.APPROVE_WHY, Reply.check("Tamam, anlaşıldı.", facts, message = "Biraz geç çıksam olur mu?"))
        val d = Reply.decide("Tamam, anlaşıldı.", facts, message = "Biraz geç çıksam olur mu?")
        assertNull(d.text)
        assertTrue(d.held)
        // Soru değilse eski davranış: onay cümlesi gidebilir
        assertEquals("Tamam, anlaşıldı.", Reply.decide("Tamam, anlaşıldı.", facts, message = "Beyaz kapının önündeyim").text)
        // Soruya onaysız cevap gider
        assertEquals("Yoldayım, geliyorum.", Reply.decide("Yoldayım, geliyorum.", facts, message = "Geliyor musunuz?").text)
        // Mesaj verilmeyen eski çağrılar değişmez
        assertEquals("Tamam, anlaşıldı.", Reply.decide("Tamam, anlaşıldı.", facts).text)
    }

    // ------------------------------------------------------------ 2: görüşmede sürücünün "Yol tarifi" yutulmaz
    private fun task(k: JobQueue.Kind, why: String, byDriver: Boolean = false) = JobQueue.Task(k, "", null, why, byDriver, 0L)

    @Test fun surucununRotasiOtomatikRotaninYerineGecer() {
        val q = JobQueue()
        assertTrue(q.add(task(JobQueue.Kind.ROUTE, "kabul")))
        assertTrue(q.add(task(JobQueue.Kind.MSG, "kabul")))
        // 17:42:30 perde "Yol tarifi": eskiden false ("Zaten sırada")
        assertTrue(q.add(task(JobQueue.Kind.ROUTE, "perde", byDriver = true), front = true))
        val p = q.pending()
        assertEquals(listOf(JobQueue.Kind.ROUTE, JobQueue.Kind.MSG), p.map { it.kind })
        assertTrue(p.first().byDriver)                                    // görüşmede başlayabilir (pump kuralı)
        assertEquals(1, p.count { it.kind == JobQueue.Kind.ROUTE })       // rota iki kez alınmaz
        // İkinci basış: sıradaki zaten sürücünün → eklenmez
        assertFalse(q.add(task(JobQueue.Kind.ROUTE, "perde", byDriver = true), front = true))
        // Çalışan rota varken basış yine eklenmez (rota gerçekten alınıyor)
        val q2 = JobQueue()
        q2.add(task(JobQueue.Kind.ROUTE, "kabul")); q2.take({ true })
        assertFalse(q2.add(task(JobQueue.Kind.ROUTE, "perde", byDriver = true), front = true))
    }

    // ------------------------------------------------------------ 3: "Tekrar Rota Al!" bildirimi
    @Test fun rotaDegistiBildirimiTaninir() {
        assertTrue(MartiScreen.isRerouteBanner(listOf("Tekrar Rota Al!", "Yolcunun lokasyonu değişti!", "")))
        assertTrue(MartiScreen.isRerouteBanner(listOf("", "Yolcunun lokasyonu değişti!", "")))
        assertFalse(MartiScreen.isRerouteBanner(listOf("Yeni mesaj", "Neredesiniz?", "")))
    }

    // ------------------------------------------------------------ 4: Müsait ekrandan görülünce eski Meşgul seçimi biter
    @Test fun musaitGorulunceMesgulUyarisiCalisir() {
        // 17:26:43 perdeden Meşgul → busyByDriverAt dolu: Martı Meşgul'e alsa uyarı yok
        var busyByDriverAt = t0
        val now = t0 + 18 * 60_000L
        assertFalse(BusyWatch.warn(busyByDriverAt, true, false, false, 0L, 0L, now))
        assertEquals("sürücü Meşgul'e kendi geçti", BusyRemind.stop(false, true, busyByDriverAt, true, false, false, false))
        // 17:41:33 Martı ekranında Müsait okundu: servis busyByDriverAt'i sıfırlar
        busyByDriverAt = 0L
        // 17:44:46 Martı Meşgul'e aldı: uyarı ve hatırlatma çalışır
        assertTrue(BusyWatch.warn(busyByDriverAt, true, false, false, 0L, 0L, now))
        assertNull(BusyRemind.stop(false, true, busyByDriverAt, true, false, false, false))
    }
}
