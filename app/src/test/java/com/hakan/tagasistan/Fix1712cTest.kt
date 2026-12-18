package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 kaydı (iş 13:05, alış 2 km / 27,5 dk): navigasyon önizlemeye döndü, fark edilmedi; Adresteyim 60 sn mesafe
 * okunamayınca körlemesine basıldı; "Yol tarifi açılmadı" gizli modda sessiz kaldı; yolcunun yazısız öğeleri bildirilmedi.
 */
class Fix1712cTest {

    // ------------------------------------------------------------ Adresteyim: körlemesine basılmaz
    @Test fun mesafeOkunamayincaAdresteyimeBasilmaz() {
        val near = 1_000_000L   // 13:08:52 yaklaşma (300 m)
        val t = near + 62_000   // 13:09:54
        // Önizlemede 280 m, navigasyonun mesafesi 60 sn'dir yok: basılmaz, sürücü uyarılır
        assertNull(AutoCall.arriveDue(null, near, t))
        assertTrue(AutoCall.arriveBlind(null, near, t))
        // Ne kadar beklenirse beklensin körlemesine basılmaz
        assertNull(AutoCall.arriveDue(null, near, near + 600_000))
    }

    @Test fun gecerliYuzMetreOkumasiylaBasilir() {
        val near = 1_000_000L
        assertEquals(true, AutoCall.arriveDue(90.0, near + 120_000, near + 120_000)?.contains("90 m"))
        assertFalse(AutoCall.arriveBlind(90.0, near, near + 120_000))
        assertNull(AutoCall.arriveDue(280.0, near + 120_000, near + 120_000))
    }

    @Test fun adresteyimdenSonraUzaktaysaUyarilir() {
        assertTrue(ArriveBlind.farAfterArrive(drop = false, arrived = true, km = 2.9))
        assertFalse(ArriveBlind.farAfterArrive(drop = false, arrived = true, km = 0.2))
        assertFalse(ArriveBlind.farAfterArrive(drop = false, arrived = false, km = 2.9))
        assertFalse(ArriveBlind.farAfterArrive(drop = true, arrived = true, km = 21.0))
        assertFalse(ArriveBlind.farAfterArrive(drop = false, arrived = true, km = null))
    }

    // ------------------------------------------------------------ Navigasyon önizlemeye döndü
    private val route = 100_000L          // 13:08:48 Yol Tarifi'ne asistan bastı
    private val nav = route + 4_000       // 13:08:52 navigasyon görüldü
    private val prev = nav + 18_000       // 13:09:10 önizleme önde

    private fun warn(
        active: Boolean = true, manual: Boolean = false, busy: Boolean = false, await: Boolean = false,
        routeAt: Long = route, navSeen: Long = nav, previewSince: Long = prev, closedAt: Long = 0L, warnedAt: Long = 0L,
        now: Long = prev + NavLost.HOLD_MS,
    ) = NavLost.warn(active, manual, busy, await, routeAt, navSeen, previewSince, closedAt, warnedAt, now)

    @Test fun navigasyonOnizlemeyeDonunceUyarilir() {
        assertTrue(warn())
        assertFalse(warn(now = prev + NavLost.HOLD_MS - 1))   // henüz oturmadı
    }

    @Test fun navigasyonKaybiUyarisiSinirlari() {
        assertFalse(warn(manual = true))                     // rota sürücüde
        assertFalse(warn(busy = true))                       // akış sürüyor (rota / mesaj)
        assertFalse(warn(await = true))                      // "Rota hazır, Başla'ya bas" zaten söylendi
        assertFalse(warn(active = false))                    // Adresteyim gitti / iş yok
        assertFalse(warn(routeAt = 0L))                      // rotayı asistan açmadı
        assertFalse(warn(navSeen = route - 1))               // bu bacakta navigasyon hiç görülmedi
        assertFalse(warn(previewSince = 0L))                 // önizleme önde değil
        assertFalse(warn(closedAt = nav + 500))              // navigasyonu sürücü kapattı
        assertTrue(warn(closedAt = nav - 10_000))            // eski bir kapatma sayılmaz
        assertFalse(warn(warnedAt = nav + 20_000))           // bu kayıp için bir kez
        assertTrue(warn(warnedAt = nav - 1))                 // navigasyon yeniden görüldükten sonraki kayıp yeniden uyarılır
    }

    @Test fun onizlemeSayilanEkranlar() {
        val p = MapsScreen.parse(listOf("Katmanlar", "Sürüş modu: 2 dakika", "(280 m)", "Başla", "Hedef, Latife Hanım Sk."))
        assertTrue(NavLost.isPreview(p))
        assertEquals(0.28, p.km!!, 1e-9)
        assertTrue(NavLost.isPreview(MapsScreen.parse(listOf("En iyi rota bulunuyor...", "Hedef, Latife Hanım Sk."))))
        assertFalse(NavLost.isPreview(MapsScreen.parse(listOf("Varış noktası seçin", "Yukarı git"))))
        assertFalse(NavLost.isPreview(MapsScreen.parse(listOf("Navigasyonu kapat", "Kalan mesafe: 300 m"))))
    }

    // ------------------------------------------------------------ Yol tarifi: ikinci basıştan sonra beklenmez
    // 18.12 kaydı: yeniden basış 6,5 sn'ye indi, vazgeçme 12 sn'de kaldı ([RouteRetry.GIVE_UP_MS])
    @Test fun yenidenBasistanSonraAnaEkrandaKalirsaErkenVazgecilir() {
        val o = MapsScreen.Kind.OTHER
        assertTrue(RouteRetry.giveUpAfterRetry(true, o, RouteRetry.GIVE_UP_MS, false, alreadyRetried = true))
        assertFalse(RouteRetry.giveUpAfterRetry(true, o, RouteRetry.GIVE_UP_MS, false, alreadyRetried = false))
        assertFalse(RouteRetry.giveUpAfterRetry(true, o, RouteRetry.GIVE_UP_MS - 1, false, true))
        assertFalse(RouteRetry.giveUpAfterRetry(true, MapsScreen.Kind.PREVIEW, RouteRetry.GIVE_UP_MS, false, true))
        assertFalse(RouteRetry.giveUpAfterRetry(true, o, RouteRetry.GIVE_UP_MS, navNotifAfterPress = true, alreadyRetried = true))
        assertFalse(RouteRetry.giveUpAfterRetry(false, MapsScreen.Kind.NONE, RouteRetry.GIVE_UP_MS, false, true))
        // İlk erken yeniden basış eskisi gibi
        assertTrue(RouteRetry.repress(true, o, RouteRetry.AFTER_MS, false, false))
    }

    // ------------------------------------------------------------ Yazısız sohbet satırları
    private val chat1318 = listOf(
        "S. T. (4.8 ★)", "Yolcuyu Ara",
        "Merhaba, yoldayım. Yaklaşık 5 dk içinde oradayım.\n13:05",
        "  13:07",
        "Merhaba, sizi almama yaklaşık 300 metre kaldı.\n13:09",
        "Arkadaşından aldığın kodu girip, yolculuğu başlatabilirsin. 13:09",
        "  13:18",
        "Neredesiniz?", "👍", "Adrese geldim.", "Tamam", "opaklık katmanı",
    )

    @Test fun yazisizSatirlarBulunur() {
        assertEquals(listOf("13:07#0", "13:18#0"), BlankRow.keys(chat1318))
        assertEquals(listOf("13:07#0", "13:07#1"), BlankRow.keys(listOf("Yolcuyu Ara", "13:07", " 13:07 ")))
        // Yazılı mesajlar ve sohbet dışı ekranlar sayılmaz
        assertEquals(emptyList<String>(), BlankRow.keys(listOf("Merhaba\n13:05", "13:07")))
        // Yazılı mesaj satırları Chat.messages'ta kalır, yazısız satır mesaj sayılmaz
        assertEquals(listOf("Merhaba, yoldayım. Yaklaşık 5 dk içinde oradayım.", "Merhaba, sizi almama yaklaşık 300 metre kaldı."),
            Chat.messages(chat1318).map { it.text })
    }

    /** 17.12 21:50:51.650 yaklaşma, 21:50:52.041 rozet: Martı'nın kendi öğesi; 13:08:47 rozet, 13:08:52 yaklaşma da öyle. */
    @Test fun yaklasmaAnindakiYazisizSatirBildirilmez() {
        assertTrue(BlankRow.nearExplains(candidateAt = 52_041, nearAt = 51_650))
        assertTrue(BlankRow.nearExplains(candidateAt = 47_000, nearAt = 52_000))
        assertFalse(BlankRow.nearExplains(candidateAt = 100_000, nearAt = 52_000))   // yaklaşmadan çok sonra: gerçek olabilir
        assertFalse(BlankRow.nearExplains(candidateAt = 52_041, nearAt = 0L))        // yaklaşma eşiği geçilmedi
    }

    @Test fun yazisizSatirYalnizRozetBulunamayincaBildirilir() {
        val read = 1_000L
        assertTrue(BlankRow.alert(true, read + 500, read))
        assertFalse(BlankRow.alert(true, read - 1, read))     // eski satır
        assertFalse(BlankRow.alert(true, 0L, read))
        assertFalse(BlankRow.alert(false, read + 500, read))  // yazılı satır bulundu
    }

    @Test fun yazisizSatirAdayIkinciOkumayaKalincaDaBildirilir() {
        // 1. okuma başlar, rozet artar (aday), sohbet açılınca yeni yazısız satır görülür: aday LATER
        val read1 = 1_000L; val cand = 2_000L; val blankAt = 2_500L
        assertEquals(BadgeCandidate.Result.LATER, BadgeCandidate.resolve(cand, read1, blankAt, 0L))
        // 2. okuma: aday NOT_FOUND, yazısız satır bu okumadan eski ama adaydan yeni: uyarı verilir
        val read2 = 6_000L
        assertEquals(BadgeCandidate.Result.NOT_FOUND, BadgeCandidate.resolve(cand, read2, read2 + 300, 0L))
        assertFalse(BlankRow.alert(true, blankAt, read2))                          // eski davranış: kayboluyordu
        assertTrue(BlankRow.alert(true, blankAt, BlankRow.since(read2, cand)))
        // Rozet satırdan biraz geç arttıysa da (pay içinde) sayılır; çok eski satır sayılmaz
        assertTrue(BlankRow.alert(true, 17_000L, BlankRow.since(25_000L, 20_000L)))
        assertFalse(BlankRow.alert(true, 10_000L, BlankRow.since(25_000L, 20_000L)))
        // Aday yoksa eşik okumanın başlangıcıdır
        assertEquals(read2, BlankRow.since(read2, 0L))
    }

    @Test fun perdeAcikkenOcrYapilmaz() {
        assertFalse(OcrGuard.allowed(coverShown = true))
        assertTrue(OcrGuard.allowed(coverShown = false))
    }
}
