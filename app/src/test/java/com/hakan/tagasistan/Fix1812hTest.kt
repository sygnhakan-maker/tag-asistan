package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 18.12 kayıtları (v0.9.88 kâtibe "boşum" denetimi): yanlış sohbette Gönder, yanlış WhatsApp hesabı, gün bittikten sonra
 * gönderim, "Boşum bildir"in yanıltıcı bildirimi ve tarihsiz "Son boş bildirimi". Numaralar ve adlar uydurmadır.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Fix1812hTest {
    private val d1 = Durak.Dispatcher("905321112233", "Ali", "Ali Kâtip")
    private val d2 = Durak.Dispatcher("905324445566", "Veli", "")
    private val list = listOf(d1, d2)
    private val text = "Ümraniye Çakmak civarı boşum"

    // ---------------------------------------------------------------- yanlış sohbette Gönder

    @Test fun gonderYalnizBuKatibinSohbetindeVeTamYaziyla() {
        assertTrue(Durak.freeChatOk(list, d1, "Ali Kâtip", text, text))
        assertTrue(Durak.freeChatOk(list, d2, "+90 532 444 55 66", "  Ümraniye  Çakmak civarı boşum ", text))
    }

    @Test fun oncekiKatibinAciktaKalanSohbetindeBasilmaz() {
        // 1. kâtibin zaman aşımına uğramış sohbeti aynı yazıyla öndeyken 2. kâtip için Gönder'e basılmaz
        assertFalse(Durak.freeChatOk(list, d2, "Ali Kâtip", text, text))
        assertFalse(Durak.freeChatOk(list, d1, "+90 532 444 55 66", text, text))
    }

    @Test fun yolcuTaslagindaVeBaslikYokkenBasilmaz() {
        // Yolcunun taslaklı sohbeti (başlık kâtip değil)
        assertFalse(Durak.freeChatOk(list, d1, "Ayşe Yolcu", "geliyorum", text))
        // Başlık bulunamadı: hangi sohbet olduğu bilinmiyor
        assertFalse(Durak.freeChatOk(list, d1, null, text, text))
        assertFalse(Durak.freeChatOk(list, d1, "", text, text))
    }

    @Test fun yaziAlaniFarkliysaBasilmaz() {
        assertFalse(Durak.freeChatOk(list, d1, "Ali Kâtip", "başka taslak", text))
        assertFalse(Durak.freeChatOk(list, d1, "Ali Kâtip", "", text))
        assertFalse(Durak.freeChatOk(list, d1, "Ali Kâtip", null, text))
        assertFalse(Durak.freeChatOk(list, d1, "Ali Kâtip", "", ""))
    }

    @Test fun grupSohbetiKatipSayilmaz() {
        assertFalse(Durak.freeChatOk(list, d1, "Ali Kâtip @ Durak Grubu", text, text))
    }

    // ---------------------------------------------------------------- WhatsApp hesabı

    @Test fun katibinPaketiSaklanirVeGuncellenir() {
        var e = ""
        e = Durak.putDispatcherPkg(e, d1.phone, "com.whatsapp.w4b")
        e = Durak.putDispatcherPkg(e, d2.phone, "com.whatsapp")
        assertEquals("com.whatsapp.w4b", Durak.dispatcherPkg(e, d1.phone))
        assertEquals("com.whatsapp", Durak.dispatcherPkg(e, d2.phone))
        e = Durak.putDispatcherPkg(e, d1.phone, "com.whatsapp")
        assertEquals("com.whatsapp", Durak.dispatcherPkg(e, d1.phone))
        assertEquals(2, e.split('\n').size)
        assertNull(Durak.dispatcherPkg(e, "905000000000"))
        assertEquals(e, Durak.putDispatcherPkg(e, "", "com.whatsapp"))
    }

    @Test fun isletmeHesabindakiKatibeIsletmedenYazilir() {
        val both = listOf("com.whatsapp", "com.whatsapp.w4b")
        assertEquals("com.whatsapp.w4b", Durak.waPackage("com.whatsapp.w4b", both))
        assertEquals("com.whatsapp", Durak.waPackage("com.whatsapp", both))
        // Bilinmiyorsa eski sıra: kişisel önce
        assertEquals("com.whatsapp", Durak.waPackage(null, both))
        // Bilinen paket kaldırılmışsa kurulu olan
        assertEquals("com.whatsapp", Durak.waPackage("com.whatsapp.w4b", listOf("com.whatsapp")))
        assertEquals("com.whatsapp.w4b", Durak.waPackage(null, listOf("com.whatsapp.w4b")))
        assertNull(Durak.waPackage("com.whatsapp", emptyList()))
    }

    @Test fun prefsPaketKaydiniSaklar() {
        val p = Prefs(org.robolectric.RuntimeEnvironment.getApplication())
        p.durakDispatcherPkgs = Durak.putDispatcherPkg(p.durakDispatcherPkgs, d1.phone, "com.whatsapp.w4b")
        assertEquals("com.whatsapp.w4b", Durak.dispatcherPkg(Prefs(org.robolectric.RuntimeEnvironment.getApplication()).durakDispatcherPkgs, d1.phone))
    }

    // ---------------------------------------------------------------- gün bitince bırakılır

    @Test fun vardiyaKapaninceGonderimBirakilir() {
        assertFalse(Durak.freeAbort(true, cleaning = false, sleeping = false, durakMode = true, safeMode = false, shiftActive = true))
        assertTrue(Durak.freeAbort(true, cleaning = false, sleeping = false, durakMode = true, safeMode = false, shiftActive = false))
        // Eski koşullar aynen
        assertTrue(Durak.freeAbort(false, false, false, true, false, true))
        assertTrue(Durak.freeAbort(true, true, false, true, false, true))
        assertTrue(Durak.freeAbort(true, false, true, true, false, true))
        assertTrue(Durak.freeAbort(true, false, false, false, false, true))
        assertTrue(Durak.freeAbort(true, false, false, true, true, true))
    }

    // ---------------------------------------------------------------- "Boşum bildir" bildirimi

    @Test fun reddedilenGonderimdeNedenSoylenir() {
        assertEquals("Asistan uykuda (temizlik sonrası), kâtibe yazılmadı", Durak.freeBlockToast("uykuda"))
        assertEquals("Güvenli modda kâtibe yazılmaz", Durak.freeBlockToast("güvenli mod"))
        assertEquals("Kâtibe yazılıyor, bekle", Durak.freeBlockToast("gönderim zaten sürüyor"))
        assertEquals("Önce günü başlat", Durak.freeBlockToast("vardiya kapalı"))
        for (r in listOf("durak modu kapalı", "güvenli mod", "uykuda", "kâtip kayıtlı değil", "gönderim zaten sürüyor", "vardiya kapalı", "x")) {
            assertFalse(Durak.freeBlockToast(r).contains("yazılacak"))
        }
    }

    // ---------------------------------------------------------------- "Son boş bildirimi"

    @Test fun dunkuSonucTarihleBugunkuSaatleYazilir() {
        val tr = Locale("tr", "TR")
        val today = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 18, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val yest1405 = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 17, 14, 5, 0) }.timeInMillis
        val today0910 = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 18, 9, 10, 0) }.timeInMillis
        assertNull(Durak.freeStatusLine(0L, true, today))
        assertEquals("Son boş bildirimi: 09:10 ✓", Durak.freeStatusLine(today0910, true, today))
        assertEquals("Son boş bildirimi: 09:10 ✗ yazılamadı", Durak.freeStatusLine(today0910, false, today))
        val y = Durak.freeStatusLine(yest1405, true, today)!!
        assertEquals("Son boş bildirimi: " + SimpleDateFormat("d MMM HH:mm", tr).format(Date(yest1405)) + " ✓", y)
        assertTrue(y.contains("17 "))
        assertFalse(y == "Son boş bildirimi: 14:05 ✓")
    }
}
