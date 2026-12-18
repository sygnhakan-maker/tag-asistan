package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.9.81 abone portföyü: QR ile yazan numara "Yeni yazanlar"a düşer, portföye eklenen kişi WhatsApp bildiriminde
 * tanınır; rehberdeki başka kişiler (aile, arkadaş) ve gruplar abone sayılmaz.
 */
class PortfolioTest {
    private val ahmet = Portfolio.Customer("905321234567", "Ahmet Yılmaz", "Ahmet Bey", "Ahmet Yılmaz", 1L)
    private val list = listOf(ahmet)
    private val g = Portfolio.DEFAULT_GREETING

    @Test fun sameNumberInEveryWriting() {
        listOf("0532 123 45 67", "532 123 45 67", "+90 532 123 45 67", "0090 532 123 45 67", "905321234567", "(0532) 123-45-67")
            .forEach { assertEquals(it, "905321234567", Portfolio.normalize(it)) }
        assertEquals("4915112345678", Portfolio.normalize("+49 151 12345678"))
        assertNull(Portfolio.normalize("123"))
        assertNull(Portfolio.normalize("Annem"))
    }

    @Test fun prettyAndLink() {
        assertEquals("+90 532 123 45 67", Portfolio.pretty("905321234567"))
        assertEquals("https://wa.me/905321234567?text=Merhaba%2C%20abonelik%20i%C3%A7in%20yaz%C4%B1yorum.", Portfolio.waLink("905321234567", g))
        assertEquals("https://wa.me/905321234567", Portfolio.waLink("905321234567", ""))
    }

    @Test fun unknownNumberTitleIsAPhone() {
        assertEquals("905321234567", Portfolio.phoneInTitle("+90 532 123 45 67"))
        assertEquals("905321234567", Portfolio.phoneInTitle("\u202A+90\u00A0532\u00A0123\u00A045\u00A067\u202C (2 mesaj)"))
        assertNull(Portfolio.phoneInTitle("Annem"))
        assertNull(Portfolio.phoneInTitle("+90 532 123 45 67 @ Aile grubu"))
        assertNull(Portfolio.phoneInTitle("WhatsApp"))
    }

    @Test fun customerIsRecognisedByNumberOrContactName() {
        assertEquals(ahmet, Portfolio.find(list, "+90 532 123 45 67"))
        assertEquals(ahmet, Portfolio.find(list, "Ahmet Yılmaz"))
        assertEquals(ahmet, Portfolio.find(list, "ahmet yılmaz (3 mesaj)"))
        // Rehberde başka adla kayıtlıysa o adla da tanınır
        val other = ahmet.copy(contact = "Ahmet Abi Kadıköy")
        assertEquals(other, Portfolio.find(listOf(other), "Ahmet Abi Kadıköy"))
    }

    @Test fun familyAndGroupsAreNotCustomers() {
        assertNull(Portfolio.find(list, "Annem"))
        assertEquals(Portfolio.Seen.Other, Portfolio.classify(list, emptyList(), "Annem", "Oğlum neredesin", g, 10L))
        assertEquals(Portfolio.Seen.Other, Portfolio.classify(list, emptyList(), "Aile grubu", "Annem: $g", g, 10L))
        assertEquals(Portfolio.Seen.Other, Portfolio.classify(list, emptyList(), "WhatsApp", "2 sohbetten 5 mesaj", g, 10L))
    }

    @Test fun qrMessageFromUnknownNumberGoesToWaitingList() {
        val s = Portfolio.classify(list, emptyList(), "+90 555 000 11 22", "Merhaba, abonelik için yazıyorum. Ben Elif", g, 10L)
        assertTrue(s is Portfolio.Seen.NewNumber)
        s as Portfolio.Seen.NewNumber
        assertTrue(s.viaQr)
        assertEquals(listOf(Portfolio.Pending("905550001122", 10L, true)), s.pending)
        // Sıradan bir mesaj da listeye girer ama QR işareti olmaz
        val t = Portfolio.classify(list, emptyList(), "+90 555 000 11 22", "Selam", g, 10L) as Portfolio.Seen.NewNumber
        assertFalse(t.viaQr)
    }

    @Test fun messageFromCustomerIsNotQueuedAgain() {
        assertEquals(Portfolio.Seen.FromCustomer(ahmet), Portfolio.classify(list, emptyList(), "+90 532 123 45 67", g, g, 10L))
    }

    @Test fun waitingListKeepsOneRowPerNumberNewestFirst() {
        var p = Portfolio.addPending(emptyList(), "905550001122", 10L, true)
        p = Portfolio.addPending(p, "905550003344", 20L, false)
        p = Portfolio.addPending(p, "905550001122", 30L, false)
        assertEquals(listOf(Portfolio.Pending("905550001122", 30L, true), Portfolio.Pending("905550003344", 20L, false)), p)
        // 14 günden eski düşer, en çok 20 satır
        val day = 24L * 60 * 60 * 1000
        assertEquals(1, Portfolio.addPending(p, "905550005566", 30L + 15 * day, false).size)
        var many = emptyList<Portfolio.Pending>()
        for (i in 0 until 30) many = Portfolio.addPending(many, "9055500000%02d".format(i), i.toLong(), false)
        assertEquals(20, many.size)
    }

    @Test fun nameIsReadFromTheAnswer() {
        assertEquals("Ahmet Yılmaz", Portfolio.parseName("ahmet yılmaz"))
        assertEquals("Ahmet Yılmaz", Portfolio.parseName("Ben Ahmet Yılmaz"))
        assertEquals("Elif Su Demir", Portfolio.parseName("Adım: ELİF SU DEMİR."))
        assertEquals("Işıl", Portfolio.parseName("merhaba ben ışıl"))
        assertEquals("Ahmet Yılmaz", Portfolio.parseName("Ahmet Yılmaz ben"))
        // Ad gibi durmayan cevap ad sayılmaz (yeniden sorulur)
        assertNull(Portfolio.parseName("Araç lazım"))
        assertNull(Portfolio.parseName("Tamam"))
        assertNull(Portfolio.parseName("Neden soruyorsunuz?"))
        assertNull(Portfolio.parseName("0532 123 45 67"))
        assertNull(Portfolio.parseName("Kadıköy iskeleden Ataşehir'e gideceğim yarım saate"))
        assertNull(Portfolio.parseName(Portfolio.DEFAULT_GREETING))
        assertTrue(Portfolio.welcome("Ahmet Yılmaz").startsWith("Teşekkürler Ahmet Yılmaz"))
    }

    @Test fun storageRoundTrip() {
        val odd = Portfolio.Customer("905550001122", "Elif\tDemir\n", "", "Elif Demir", 5L)
        val back = Portfolio.decode(Portfolio.encode(listOf(ahmet, odd)))
        assertEquals(ahmet, back[0])
        assertEquals(Portfolio.Customer("905550001122", "Elif Demir", "", "Elif Demir", 5L), back[1])
        assertEquals(emptyList<Portfolio.Customer>(), Portfolio.decode(""))
        val p = listOf(Portfolio.Pending("905550001122", 7L, true), Portfolio.Pending("905550003344", 8L, false))
        assertEquals(p, Portfolio.decodePending(Portfolio.encodePending(p)))
    }
}
