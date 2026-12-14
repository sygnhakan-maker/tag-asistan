package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 14.12 22:25 kaydı: "Çoklu Durak" işi (E. Y., ₺202) ve 22:45 kaydı: yuvarlanan mesafe yüzünden kapatılan doğru rota. */
class MultiStopTest {
    private fun screen(s: String) = s.split(" | ")

    private val offer = screen("Sana Özel | ₺202 | Eko | 4.94 | Yüksek Puanlı Yolcu | 5 dk (2.7 km) uzaklıkta | ÜMRANIYE, Çırçır Tepe Koru Cd No:49, 34771 Ümra... | 3 dk (1 km) uzaklıkta | ÜMRANIYE, Albayrak Sokak | Çoklu Durak | Bu yolculukta yolcu, güvenlik amacıyla ses kaydı başlatabilir. | -8%, Kabul et")
    private val normalOffer = screen("Sana Özel | ₺216 | Standart | 4.71 | 9 dk (3.5 km) uzaklıkta | ATAŞEHIR, Sedef Cd 2/2B3, 34642 Ataşehir/İstanb... | 9 dk (4 km) uzaklıkta | ÜMRANIYE, Esenevler | -8%, Kabul et")
    // 22:26:29 — alışa giderken
    private val pickup = screen("İptal Et | Güvenlik | TAG | Ödeme Yöntemi | Nakit | 5 dk (3 km) uzaklıkta | ÜMRANIYE, Çırçır Tepe Koru Cd No:49, 34771 Ümra... | Abide Sokak | 9 dk (2.8 km) uzaklıkta | 3 dk (1 km) uzaklıkta | ÜMRANIYE, Albayrak Sokak | Yol Tarifi | Adresteyim")
    // 22:32:07 — kod girildi, yolcu araçta: Bitir yok, "1. Adresteyim" var
    private val toStop = screen("Güvenlik | TAG | E. Y.(4.94 ★)\n₺202 | Ödeme Yöntemi | Nakit | 9 dk (2.8 km) uzaklıkta | ÜMRANIYE, Abide Sokak | 2 dk (980 m) uzaklıkta | ÜMRANIYE, Albayrak Sokak | Yol Tarifi | 1. Adresteyim")
    // 22:39:28 — 1. durak onaylandı: aynı iki bacak duruyor, düğme Bitir oldu
    private val afterStop = screen("Güvenlik | TAG | E. Y.(4.94 ★)\n₺202 | Ödeme Yöntemi | Nakit | 9 dk (2.8 km) uzaklıkta | ÜMRANIYE, Abide Sokak | 2 dk (980 m) uzaklıkta | ÜMRANIYE, Albayrak Sokak | Yol Tarifi | Bitir")

    @Test fun teklifteCokluDurakTaninir() {
        assertTrue(MartiScreen.isMultiStopOffer(offer))
        assertFalse(MartiScreen.isMultiStopOffer(normalOffer))
    }

    @Test fun durakDugmesiAlisDugmesiDegildir() {
        assertTrue(MartiScreen.hasArrivedButton(pickup))
        assertFalse(MartiScreen.hasStopButton(pickup))
        assertFalse(MartiScreen.hasOnboardButton(pickup))

        assertFalse(MartiScreen.hasArrivedButton(toStop))   // kod akışı "1. Adresteyim"e basmaz
        assertEquals(1, MartiScreen.stopButtonNo(toStop))
        assertTrue(MartiScreen.isTripSheet(toStop))
        assertTrue(MartiScreen.hasOnboardButton(toStop))    // yolcu alındı sayılır

        assertNull(MartiScreen.stopButtonNo(afterStop))
        assertTrue(MartiScreen.hasOnboardButton(afterStop))
    }

    @Test fun etiketler() {
        assertNull(MartiScreen.stopNo("Adresteyim"))
        assertNull(MartiScreen.stopNo("76%, Adresteyim\n3"))
        assertNull(MartiScreen.stopNo("-8%, Adresteyim"))
        assertEquals(1, MartiScreen.stopNo("1. Adresteyim"))
        assertEquals(2, MartiScreen.stopNo("-8%, 2. Adresteyim"))
        assertTrue(MartiScreen.isArrivedLabel("76%, Adresteyim\n3"))
        assertFalse(MartiScreen.isArrivedLabel("1. Adresteyim"))
        assertTrue(MartiScreen.isStopConfirm(screen("1. Durağa ulaştığını onaylıyor musun? | Hayır | Evet | Kapat")))
        assertFalse(MartiScreen.isStopConfirm(screen("Yolculuğunu bitirmek istediğine emin misin? | Hayır | Evet | Kapat")))
    }

    @Test fun gidilecekBacak() {
        val a = MartiScreen.legs(toStop)
        assertEquals(2, a.size)
        val stop = MartiScreen.dropLeg(a, MartiScreen.stopButtonNo(toStop))!!
        assertEquals(2.8, stop.km!!, 0.001)
        assertTrue(stop.address.contains("Abide"))
        val last = MartiScreen.dropLeg(MartiScreen.legs(afterStop), MartiScreen.stopButtonNo(afterStop))!!
        assertTrue(last.address.contains("Albayrak"))
        // Tek duraklı (olağan) işte tek bacak vardır
        val one = MartiScreen.legs(screen("9 dk (4 km) uzaklıkta | ÜMRANIYE, Esenevler | Yol Tarifi | Bitir"))
        assertTrue(MartiScreen.dropLeg(one, null)!!.address.contains("Esenevler"))
        assertNull(MartiScreen.dropLeg(emptyList(), 1))
    }

    @Test fun yuvarlananMesafe() {
        assertEquals(3.5, MartiScreen.preferPrecise(3.5, 3.0)!!, 0.001)   // 22:45: "3.5 km" → "3 km"
        assertEquals(2.7, MartiScreen.preferPrecise(2.7, 3.0)!!, 0.001)   // 22:26: "2.7 km" → "3 km"
        assertEquals(2.0, MartiScreen.preferPrecise(3.5, 2.0)!!, 0.001)   // gerçekten değişti
        assertEquals(4.2, MartiScreen.preferPrecise(3.5, 4.2)!!, 0.001)
        assertEquals(3.0, MartiScreen.preferPrecise(null, 3.0)!!, 0.001)
        assertNull(MartiScreen.preferPrecise(3.5, null))
    }

    /** 22:45: Martı 3,5 km (panelde 3'e yuvarlandı), Haritalar 4,6 ve 4,4 km; hedef aynı sokak. Rota doğruydu. */
    @Test fun olay_14_12_22_45() {
        assertTrue(RouteCheck.check(3.5, 4.6, "", "", true).ok)
        assertTrue(RouteCheck.check(3.5, 4.4, "", "", true).ok)
        val marti = "ATAŞEHIR, Sedef Cd 2/2B3, 34642 Ataşehir/İstanb..."
        val hedef = "Lucky Lounge & Bistro, Atatürk Mh. Sedef Cd. N Fes Lounge Pub Blok No:2/2B4, iç kapı no:200, 34758 Ümraniye/İstanbul"
        assertEquals("sedefcd", RouteCheck.streetKey(marti))
        assertTrue(RouteCheck.sameStreet(marti, hedef))
        // Yuvarlanmış 3,0 ile bile: hedef aynı sokaktaysa mesafe farkı rotayı düşürmez
        assertTrue(RouteCheck.check(3.0, 4.6, hedef, "", true, marti).ok)
        // Hedef okunamadıysa (navigasyon doğrudan başladı) mesafe kuralı geçerli
        assertFalse(RouteCheck.check(3.0, 4.6, "", "", true, marti).ok)
        // Başka sokak: mesafe kuralı geçerli
        assertFalse(RouteCheck.check(3.0, 4.6, "Çağlayan Sk. No:6, Mimar Sinan", "", true, marti).ok)
        // Önceki adres aynı sokakta olsa da yakalanır
        assertFalse(RouteCheck.check(3.0, 4.6, hedef, hedef, true, marti).ok)
    }

    @Test fun sokakAnahtari() {
        assertEquals("menekşesk", RouteCheck.streetKey("ÇEKMEKÖY, Menekşe Sokak"))
        assertTrue(RouteCheck.sameStreet("ÇEKMEKÖY, Menekşe Sokak", "Menekşe Sk. No:12, Hamidiye, 34782 Çekmeköy/İstanbul"))
        assertEquals("çırçırtepekorucd", RouteCheck.streetKey("ÜMRANIYE, Çırçır Tepe Koru Cd No:49, 34771 Ümra..."))
        assertNull(RouteCheck.streetKey("ÜMRANIYE, Esenevler"))
        assertNull(RouteCheck.streetKey("Ataşehir"))
        assertFalse(RouteCheck.sameStreet("ÜMRANIYE, Esenevler", "Esenevler, Ümraniye"))
    }

    /** Eski yanlış rotalar yeni payla da yakalanır. */
    @Test fun eskiYanlisRotalar() {
        assertFalse(RouteCheck.check(5.0, 6.5, "", "", true).ok)    // 14.12 03:23
        assertFalse(RouteCheck.check(2.5, 5.7, "", "", true).ok)    // 14.12 15:47
        assertFalse(RouteCheck.check(2.9, 0.6, "", "", true).ok)    // 13.12 20:54
    }
}
