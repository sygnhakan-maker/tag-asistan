package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.9.85 perdedeki mesaj panelinin modeli: kim yazdı, otomatik rozet, okunmamış sayısı, gönderim durumu
 * (Gönderiliyor… → gitti / Gönderilemedi · Yeniden dene), gizli moddaki kılık; abone işinin perde kartı.
 */
class CoverChatTest {
    @Test fun yolcuSoldaAsistanOtomatikSurucuSagda() {
        val log = CoverChat.Log()
        log.sent("Merhaba, 4 dakikaya oradayım", 1000, why = "kabul")
        log.passenger("Tamam", 2000)
        val m = log.all()
        assertEquals(listOf(CoverChat.From.AUTO, CoverChat.From.PASSENGER), m.map { it.from })
        assertEquals("kabul", m[0].why)
        assertEquals(CoverChat.Status.SENT, m[0].status)
    }

    @Test fun okunmamisPanelAcilincaSifirlanir() {
        val log = CoverChat.Log()
        log.passenger("bir", 1000); log.passenger("iki", 2000)
        log.sent("otomatik cevap", 2500, why = "cevap")
        assertEquals(2, log.unread())
        log.seen(3000)
        assertEquals(0, log.unread())
        log.passenger("üç", 4000)
        assertEquals(1, log.unread())
        log.seen(2000)   // geriye gitmez
        assertEquals(3000, log.seenAt)
        log.clear()
        assertEquals(0, log.unread()); assertTrue(log.all().isEmpty())
    }

    @Test fun surucuMesajiGonderiliyorSonraGitti() {
        val log = CoverChat.Log()
        val m = log.outgoing("  Geliyorum \n", 1000, chip = "Yoldayım, geliyorum.")!!
        assertEquals("Geliyorum", m.text)
        assertEquals(CoverChat.Status.SENDING, m.status)
        assertEquals(CoverChat.SENDING, CoverChat.statusText(m))
        // aynı yazı gönderilirken ikinci basış eklenmez
        assertNull(log.outgoing("Geliyorum", 1100))
        assertNull(log.outgoing("   ", 1100))
        // asistan gönderdi: aynı balon "gitti" olur, yeni balon eklenmez, otomatik rozeti yok
        val s = log.sent("Geliyorum", 1500, why = CoverChat.WHY_DRIVER, key = "Geliyorum")
        assertEquals(1, log.all().size)
        assertEquals(m.id, s.id)
        assertEquals(CoverChat.From.DRIVER, s.from)
        assertEquals(CoverChat.Status.SENT, s.status)
        assertEquals("", CoverChat.statusText(s))
        // gittikten sonra aynı yazı yeniden gönderilebilir
        assertNotNull(log.outgoing("Geliyorum", 2000))
    }

    @Test fun yazilamayincaBasilanHazirCevapBalondaGorunur() {
        val log = CoverChat.Log()
        log.outgoing("Konumdayım", 1000, chip = "Adrese geldim.")
        log.sent("Adrese geldim.", 1500, why = CoverChat.WHY_DRIVER, key = "Konumdayım")
        assertEquals(listOf("Adrese geldim."), log.all().map { it.text })
        assertEquals(CoverChat.Status.SENT, log.all()[0].status)
    }

    @Test fun gonderilemeyenYenidenDenenir() {
        val log = CoverChat.Log()
        val m = log.outgoing("2 dk'ya oradayım", 1000)!!
        assertFalse(log.failed("başka yazı"))
        assertTrue(log.failed("2 dk'ya oradayım"))
        assertEquals(CoverChat.FAILED, CoverChat.statusText(log.all()[0]))
        assertEquals("Gönderilemedi · Yeniden dene", CoverChat.FAILED)
        // gönderilemeyen yazı yeniden yazılabilir de (ayrı balon); yeniden dene aynı balonu sürdürür
        val again = log.retry(m.id, 5000)!!
        assertEquals(CoverChat.Status.SENDING, again.status)
        assertNull(log.retry(m.id, 5100))          // zaten gönderiliyor
        log.sent("2 dk'ya oradayım", 6000, key = "2 dk'ya oradayım")
        assertEquals(CoverChat.Status.SENT, log.all().single().status)
    }

    @Test fun gecGidenMesajBirDakikadaGonderilemediOlurSonraGiderseGitti() {
        val log = CoverChat.Log()
        log.outgoing("Geliyorum", 1000)
        assertFalse(log.expire(1000 + CoverChat.SEND_TIMEOUT_MS))
        assertTrue(log.expire(1001 + CoverChat.SEND_TIMEOUT_MS))
        assertEquals(CoverChat.Status.FAILED, log.all()[0].status)
        assertFalse(log.expire(999_999))           // ikinci kez değişmez
        log.sent("Geliyorum", 80_000, key = "Geliyorum")
        assertEquals(CoverChat.Status.SENT, log.all().single().status)
    }

    @Test fun gizliModdaKilik() {
        assertEquals("Mesajlar", CoverChat.title("Deneme Y.", hidden = true))
        assertEquals("Deneme Y.", CoverChat.title("Deneme Y.", hidden = false))
        assertEquals("Yolcu", CoverChat.title("  ", hidden = false))
        assertEquals("D. · 2 yeni", CoverChat.subtitle("Deneme Y.", "alışa 3 dk", 2, hidden = true))
        assertEquals("D.", CoverChat.subtitle("deneme", "alışa 3 dk", 0, hidden = true))
        assertEquals("Yolcu · alışa 3 dk · 2 yeni mesaj", CoverChat.subtitle("Deneme Y.", "alışa 3 dk", 2, hidden = false))
        assertEquals("Yolcu", CoverChat.subtitle("", "", 0, hidden = false))
        assertEquals("Y", CoverChat.initial(""))
        assertEquals("İ", CoverChat.initial("ilker"))
        val auto = CoverChat.Msg(1, CoverChat.From.AUTO, "Merhaba, 4 dakikaya oradayım", 0, why = "kabul")
        assertEquals("Karşılama gönderildi", CoverChat.shownText(auto, hidden = true, expanded = false))
        assertEquals(auto.text, CoverChat.shownText(auto, hidden = true, expanded = true))
        assertEquals(auto.text, CoverChat.shownText(auto, hidden = false, expanded = false))
        // yolcunun ve sürücünün yazdığı gizli modda da aynen görünür
        val p = CoverChat.Msg(2, CoverChat.From.PASSENGER, "Köşedeyim", 0)
        assertEquals("Köşedeyim", CoverChat.shownText(p, hidden = true, expanded = false))
        assertEquals("Mesaj gönderildi", CoverChat.summary("bilinmeyen"))
    }

    @Test fun dortHazirYanitVeTemizleme() {
        assertEquals(listOf("Geliyorum", "2 dk'ya oradayım", "Konumdayım", "Tam konumunuzu atar mısınız?"), CoverChat.QUICK.map { it.text })
        assertNull(CoverChat.clean(" \n "))
        assertEquals("a b", CoverChat.clean(" a \n  b "))
        assertEquals(CoverChat.MAX_LEN, CoverChat.clean("x".repeat(900))!!.length)
    }

    @Test fun kayitKirkMesajlaSinirli() {
        val log = CoverChat.Log()
        repeat(60) { log.passenger("m$it", it.toLong()) }
        assertEquals(CoverChat.MAX, log.all().size)
        assertEquals("m59", log.all().last().text)
    }

    @Test fun aboneIsiKartiVeSuresi() {
        val j = SubReply.Job("905000000000", "Abone", SubReply.Place(41.0, 29.0, "Alış yeri"), SubReply.Place(41.1, 29.1, "Varış yeri"), 350, 1_000_000L)
        val enc = SubReply.encodeJob(j)
        assertEquals(j, CoverJob.open(enc, 1_000_000L + SubReply.JOB_MS - 1))
        assertNull("süresi dolan iş perdede açık kalmaz", CoverJob.open(enc, 1_000_000L + SubReply.JOB_MS))
        assertNull(CoverJob.open("", 0))
        assertEquals(listOf("Tutar: ₺350", "Alış: Alış yeri", "Varış: Varış yeri"), CoverJob.lines(j))
        assertEquals(listOf("Alış: Alış yeri", "Varış: Varış yeri"), CoverJob.lines(j.copy(price = null)))
        assertEquals("İşi bitir", CoverJob.FINISH)
    }
}
