package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 15.12 kaydındaki üç sorun: sürücünün kendi sohbet mesajları yolcu mesajı sanıldı, yapay zekâ yanlış / bozuk mesaj
 * gönderdi, Haritalar'ın arama ekranı varış sanıldı ve asistan rotayı kendi eline almış sürücüyle çekişti.
 * Ekran yazıları kayıttan alındı; kişisel adlar ve özel adresler çıkarıldı.
 */
class AsistanTest {
    private fun screen(s: String) = s.split(" | ")

    // ------------------------------------------------------------------ Haritalar: arama ekranı varış değildir

    // 03:09:09 — sürücü "Konumunuz"a bastı, başlangıç noktası seçme ekranı açıldı
    private val startSearch = screen("Harita üzerinde seçin | Ev | Son etkinlikler | Yukarı git | Başlangıç konumunu seçin | Sesli arama | Sesli arama")
    // 03:09:11 — varış noktası seçme ekranı (eski sürüm bunu "Varış noktası" yüzünden varış sandı)
    private val destSearch = screen("Harita üzerinde seçin | Ev | Son etkinlikler | Yukarı git | Varış noktası seçin | Sesli arama | Sesli arama")
    // 03:09:10 — arama listesi önizlemenin üstünde, altta "Başla" duruyor
    private val searchOverPreview = screen("Harita üzerinde seçin | Ev | Araba | Seçenekler | Paylaş | Kapat | Sürüş modu: 12 dakika | 12 dk. | (4,5 km) | Başla | Başla | Durak ekle")
    // 03:26:25 — gerçek varış ekranı
    private val arrived = screen("Varış noktası: | İstiklal Cd., Beyoğlu/İstanbul | Kapat | Galatasaray Lisesi | Lise | Yeniden Başlat | Yaya | Park yerini kaydet | Navigasyon nasıldı?")
    // 03:26:25 — navigasyon sürüyor, adım listesinin sonunda "Varış noktası:" da yazıyor
    private val navWithList = screen("Adım listesini açmak için etkinleştirin | 7 dk. | Şu kadar süre sonra hedefinize varacaksınız: 7 dk. | 1,2 km  •  03:31 | Kalan mesafe: 1,2 km, tahmini varış saati: 03:31 | Navigasyonu kapat | 110 m | 110 m ilerleyin | Varış noktası: | İstiklal Cd., Beyoğlu/İstanbul | Kapat")
    // 03:09:08 — sürücünün kendi açtığı başka hedefin önizlemesi (hedefi yazmıyor)
    private val otherPreview = screen("Seçili rota Refik Saydam Cd. üzerinden 12 dakika | Araba | Seçenekler | Paylaş | Kapat | Sürüş modu: 12 dakika | 12 dk. | (4,5 km) | Trafik | Adımlar | Konumunuz | Başlangıç konumu, Konumunuz | Katmanlar | Başla | Başla | Durak ekle")

    @Test fun aramaEkraniVarisDegil() {
        for (s in listOf(startSearch, destSearch, searchOverPreview)) {
            val v = MapsScreen.parse(s)
            assertEquals(MapsScreen.Kind.SEARCHING, v.kind)
            assertTrue(v.search)
            assertTrue(v.routeUi)
        }
    }

    @Test fun gercekVarisEkrani() {
        assertEquals(MapsScreen.Kind.ARRIVED, MapsScreen.parse(arrived).kind)
        assertFalse(MapsScreen.parse(arrived).search)
        // Navigasyon sürerken adım listesindeki "Varış noktası:" varış sayılmaz
        val n = MapsScreen.parse(navWithList)
        assertEquals(MapsScreen.Kind.NAV, n.kind)
        assertEquals(1.2, n.km!!, 0.001)
        assertEquals(7, n.etaMin)
        // Ana ekran (arama kutusu "Burada arayın") arama ekranı değildir
        assertFalse(MapsScreen.isSearch(screen("Burada arayın | Yukarı git | Sesli arama | Keşfet")))
        assertEquals(MapsScreen.Kind.PREVIEW, MapsScreen.parse(otherPreview).kind)
    }

    // ------------------------------------------------------------------ Sohbet: kim yazdı, ne kadar eski

    // 02:10:25 — sohbet ekranı (yolcu adı ve ilk iki mesaj değiştirildi)
    private val chatScreen = listOf(
        "A. B. (4.80 ★)", "Yolcuyu Ara",
        "Merkez?\n02:00", "Geliyorum\n02:00",
        "Arkadaşından aldığın kodu girip, yolculuğu başlatabilirsin. 02:07",
        "Merhaba, sizi almama yaklaşık 150 metre kaldı.\n02:07",
        "  \n02:03",
        "Adrese geldim.\n02:09",
        "Neredesiniz?", "👍", "Adrese geldim.", "Tamam",
    )

    @Test fun balonlarVeHazirCevaplar() {
        val m = Chat.messages(chatScreen)
        assertEquals(listOf("Merkez?", "Geliyorum", "Merhaba, sizi almama yaklaşık 150 metre kaldı.", "Adrese geldim."), m.map { it.text })
        assertEquals("02:09", m.last().time)
        // Martı satır sonu eklese de sistem satırı mesaj değildir
        assertTrue(Chat.messages(listOf("Arkadaşından aldığın kodu girip, yolculuğu başlatabilirsin.\n02:07")).isEmpty())
        assertTrue(Chat.messages(listOf("Arkadaşın konumunda değişiklik yaptı. Tekrar rota almayı unutma.\n02:20")).isEmpty())
        assertEquals(listOf("Neredesiniz?", "👍", "Adrese geldim.", "Tamam"), Chat.chips(chatScreen))
        // Kutuya yazılmakta olan yazı hazır cevap sayılmaz
        assertEquals(listOf("Neredesiniz?", "👍", "Tamam"), Chat.chips(chatScreen, except = "Adrese geldim."))
        assertTrue(Chat.chips(listOf("Merhaba\n02:00")).isEmpty())
    }

    private val min0210 = 2 * 60 + 10
    private val t0 = 1_000_000_000L

    private fun judge(text: String, time: String, s: ChatGuard.State = ChatGuard.State(), now: Long = t0,
                      minute: Int = min0210, chatting: Boolean = false, touch: Long = 0L, hint: Long = 0L) =
        ChatGuard.judge(Chat.Msg(text, time), s, now, minute, chatting, touch, hint)

    @Test fun kendiHazirCevabin() {
        // 02:09: sürücü "Adrese geldim." düğmesine bastı; 02:10'da balon görüldü
        val s = ChatGuard.State().apply { addChips(Chat.chips(chatScreen)) }
        assertEquals(ChatGuard.Kind.OWN, judge("Adrese geldim.", "02:09", s, touch = t0 - 60_000))
        // Martı'ya dokunmadıysa aynı yazı yolcunun olabilir
        assertEquals(ChatGuard.Kind.PASSENGER, judge("Adrese geldim.", "02:09", s, touch = t0 - 5 * 60_000))
        assertEquals(ChatGuard.Kind.PASSENGER, judge("Adrese geldim.", "02:09", s, touch = 0L))
    }

    @Test fun kendiYazdigin() {
        val s = ChatGuard.State()
        // Harf harf yazılırken okunan hâller: yalnız en uzunu tutulur, son harfler okunamadan gönderilmiş olabilir
        s.noteInput("Ne", t0 - 20_000); s.noteInput("Neredes", t0 - 19_000); s.noteInput("Neredesini", t0 - 18_000)
        assertEquals(ChatGuard.Kind.OWN, judge("Neredesiniz?", "02:10", s))
        // Bambaşka bir yazı kendi yazdığın sayılmaz
        assertEquals(ChatGuard.Kind.PASSENGER, judge("Geldim kapıdayım", "02:10", s))
        // İki dakikadan eski yazı unutulur
        assertFalse(s.wasInput("Neredesiniz?", t0 + 3 * 60_000))
    }

    @Test fun eskiVeTazeMesaj() {
        // 02:07: asistan sohbeti açtı, 02:00'de yazılmış iki mesaj vardı
        assertEquals(ChatGuard.Kind.STALE, judge("Geliyorum", "02:00", minute = 2 * 60 + 7))
        assertEquals(ChatGuard.Kind.PASSENGER, judge("Kapıdayım", "02:10"))
        assertEquals(ChatGuard.Kind.PASSENGER, judge("Kapıdayım", "02:08"))
        assertEquals(ChatGuard.Kind.ANNOUNCE, judge("Kapıdayım", "02:07"))
        assertEquals(ChatGuard.Kind.STALE, judge("Kapıdayım", "02:06"))
        // Martı "mesajın var" dedikten sonra sohbet geç açıldı: uyarıdan yeni mesaj okunur (cevap için geç)
        assertEquals(ChatGuard.Kind.ANNOUNCE, judge("Kapıdayım", "02:04", hint = t0 - 6 * 60_000))
        assertEquals(ChatGuard.Kind.STALE, judge("Kapıdayım", "02:00", hint = t0 - 6 * 60_000))
        // Asistanın gönderdiği, bildirimden işlenen mesaj
        val s = ChatGuard.State().apply { sent += "Merhaba, yoldayım."; notified += "Neredesin" }
        assertEquals(ChatGuard.Kind.ASSISTANT, judge("merhaba,  yoldayım.", "02:10", s))
        assertEquals(ChatGuard.Kind.NOTIFIED, judge("Neredesin", "02:10", s))
        // Sürücü sohbette kendi yazışırken hiçbir balon okunmaz
        assertEquals(ChatGuard.Kind.DRIVER_CHAT, judge("Kapıdayım", "02:10", chatting = true))
    }

    @Test fun mesajYasi() {
        assertEquals(0, ChatGuard.ageMin("02:10", min0210))
        assertEquals(2, ChatGuard.ageMin("23:59", 1))          // gece yarısı
        assertEquals(0, ChatGuard.ageMin("02:11", min0210))    // bir dakika ileride
        assertNull(ChatGuard.ageMin("02:15", min0210))         // daha ileride: güvenilmez
        assertNull(ChatGuard.ageMin("2:6", min0210))
        assertEquals(ChatGuard.Kind.ANNOUNCE, judge("Kapıdayım", "02:15"))
    }

    @Test fun surucuSohbette() {
        assertFalse(ChatGuard.driverChatting(0L, 0L, t0))
        assertTrue(ChatGuard.driverChatting(t0 - 60_000, 0L, t0))
        // Sohbetten çıkalı 20 sn olunca biter
        assertTrue(ChatGuard.driverChatting(t0 - 60_000, t0 - 10_000, t0))
        assertFalse(ChatGuard.driverChatting(t0 - 60_000, t0 - 25_000, t0))
        // Sohbet açık kalsa da son dokunuştan 5 dk sonra takılı kalmaz
        assertFalse(ChatGuard.driverChatting(t0 - 6 * 60_000, 0L, t0))
    }

    // ------------------------------------------------------------------ Yapay zekâ cevabı: gerçeklerin dışına çıkamaz

    private val toPickup5 = Reply.Facts(Reply.Leg.TO_PICKUP, etaMin = 5, km = 2.1, pickup = "Kuloğlu, İstiklal Cd., Beyoğlu", drop = "Kadıköy, Moda Cd.")
    private val toPickupUnknown = Reply.Facts(Reply.Leg.TO_PICKUP, pickup = "Kuloğlu, İstiklal Cd., Beyoğlu", drop = "Kadıköy, Moda Cd.")
    private val atPickup = Reply.Facts(Reply.Leg.AT_PICKUP, pickup = "Kuloğlu, İstiklal Cd., Beyoğlu", drop = "Kadıköy, Moda Cd.")

    @Test fun bozukVeYanlisCevapReddedilir() {
        // 02:07:21'de giden mesaj: Latin olmayan rakam
        assertNotNull(Reply.check("9 dakikaya yanı ۱nıdayım.", toPickup5))
        // Bayat süre: gerçek 5 dk
        assertNotNull(Reply.check("9 dakikaya yanınızdayım.", toPickup5))
        // Süre bilinmiyorken süre
        assertNotNull(Reply.check("5 dakikaya oradayım.", toPickupUnknown))
        assertNotNull(Reply.check("Beş dakikaya oradayım.", toPickupUnknown))
        // Varmadan "geldim", vardıktan sonra "yoldayım"
        assertNotNull(Reply.check("Geldim, bekliyorum.", toPickup5))
        assertNotNull(Reply.check("Yoldayım, geliyorum.", atPickup))
        // 02:00: yolcu "sariyer" yazdı, varış başka ilçe
        assertNotNull(Reply.check("Anladım, Sarıyer'e gidiyoruz.", toPickup5))
        // Ücret, emoji, aşırı uzun
        assertNotNull(Reply.check("Ücret 300 TL olur.", toPickup5))
        assertNotNull(Reply.check("Tamam 👍", toPickup5))
        assertNotNull(Reply.check("Tamam. ".repeat(30), toPickup5))
    }

    @Test fun dogruCevapGecer() {
        assertNull(Reply.check("Yoldayım, yaklaşık 5 dk içinde oradayım.", toPickup5))
        assertNull(Reply.check("Yaklaşık altı dakikaya oradayım.", toPickup5))   // ±1 dk
        assertNull(Reply.check("Tamam, anlaşıldı.", toPickupUnknown))
        assertNull(Reply.check("Alış noktasındayım, sizi bekliyorum.", atPickup))
        assertNull(Reply.check("Tamam, Kadıköy'e gidiyoruz.", toPickup5))           // kayıtlı varış
        // Araç bilgisindeki plaka sayı / süre sayılmaz
        assertNull(Reply.check("Aracım beyaz, plakam 34 ABC 123.", toPickupUnknown, carInfo = "beyaz, plakam 34 ABC 123"))
    }

    @Test fun reddedilenCevabinYerine() {
        val d = Reply.decide("9 dakikaya yanı ۱nıdayım.", toPickup5)
        assertNotNull(d.rejected)
        assertEquals("Yoldayım, yaklaşık 5 dk içinde oradayım.", d.text)
        // Hiçbir şey bilinmiyorsa hiçbir şey gitmez
        assertNull(Reply.decide("9 dakikaya geliyorum.", toPickupUnknown).text)
        assertEquals("Alış noktasındayım, sizi bekliyorum.", Reply.decide("Yoldayım.", atPickup).text)
        // Model "cevap gerekmiyor" dedi
        assertEquals(Reply.Decision(null), Reply.decide("  ", toPickup5))
    }

    @Test fun yalnizTazeSure() {
        val now = t0
        // Bu bacağın navigasyonundan sonra, 30 sn önce okunan süre
        val ok = Reply.facts(Reply.Leg.TO_PICKUP, 6, 2.4, now - 30_000, now - 5 * 60_000, now, false, "a", "b")
        assertEquals(6, ok.etaMin); assertEquals(2.4, ok.km!!, 0.001)
        // 2 dk önce okunduysa bilinmiyor
        assertNull(Reply.facts(Reply.Leg.TO_PICKUP, 6, 2.4, now - 120_000, now - 5 * 60_000, now, false, "a", "b").etaMin)
        // Bu bacağın navigasyonundan önce okunduysa (önceki işin süresi) bilinmiyor
        assertNull(Reply.facts(Reply.Leg.TO_PICKUP, 6, 2.4, now - 30_000, now - 10_000, now, false, "a", "b").etaMin)
        // Navigasyon doğrulanmadıysa ya da rota sürücüdeyse bilinmiyor
        assertNull(Reply.facts(Reply.Leg.TO_PICKUP, 6, 2.4, now - 30_000, 0L, now, false, "a", "b").etaMin)
        assertNull(Reply.facts(Reply.Leg.TO_PICKUP, 6, 2.4, now - 30_000, now - 5 * 60_000, now, true, "a", "b").etaMin)
        // "Neredesiniz?" cevabı süre bilinmiyorsa dakika yazmaz
        assertEquals("Şu an Şişli civarındayım, yoldayım.", Reply.whereText(toPickupUnknown, "Şişli"))
        assertEquals("Şu an Şişli civarındayım, yaklaşık 5 dk içinde oradayım.", Reply.whereText(toPickup5, "Şişli"))
        assertEquals("Alış noktasındayım, sizi bekliyorum.", Reply.whereText(atPickup, "Şişli"))
        // Modele giden bilgilerde bilinmeyen açıkça yazar, varış adresi verilir
        val p = Reply.prompt(toPickupUnknown, "sariyer")
        assertTrue(p.contains("Kalan süre: bilinmiyor"))
        assertTrue(p.contains("varış adresi"))
    }

    // ------------------------------------------------------------------ "Rota sende"

    private val nav45 = MapsScreen.View(MapsScreen.Kind.NAV, km = 4.5, etaMin = 12)
    private val navNear = MapsScreen.View(MapsScreen.Kind.NAV, km = 0.3, etaMin = 1)

    @Test fun surucuNavigasyonuKapatinca() {
        val r = RouteOwner()
        r.assistantRoute(t0, "İstiklal Cd., Beyoğlu/İstanbul", "İstiklal Cd. Beyoğlu")
        r.onMaps(nav45, t0 + 60_000, true)
        // 03:06:33: sürücü navigasyonu kapattı
        assertEquals(RouteOwner.Change.ENTER, r.navClosed(t0 + 90_000, byDriver = true, canEnter = true))
        assertTrue(r.manual)
        // Sonra arama ekranı: varış sayılmaz
        r.onMaps(MapsScreen.parse(destSearch), t0 + 150_000, true)
        assertNotNull(r.arrivedPlausible(t0 + 151_000))
        // Rotayı asistandan yeniden istedi
        assertTrue(r.driverAsked())
        assertFalse(r.manual)
    }

    @Test fun asistaninKendiRotasiSurucununSayilmaz() {
        val r = RouteOwner()
        // Asistan eski rotayı kapatıp Yol Tarifi'ne bastı: 8 sn içinde görülen arama / kapatma sürücünün değil
        r.assistantActs(t0)
        assertEquals(RouteOwner.Change.NONE, r.onMaps(MapsScreen.parse(destSearch), t0 + 3_000, true))
        assertEquals(RouteOwner.Change.NONE, r.navClosed(t0 + 4_000, byDriver = true, canEnter = true))
        assertFalse(r.manual)
        // Asistanın kendi basışı hiç sayılmaz; iş yokken / beklenen adım yokken de sayılmaz
        assertEquals(RouteOwner.Change.NONE, r.navClosed(t0 + 60_000, byDriver = false, canEnter = true))
        assertEquals(RouteOwner.Change.NONE, r.onMaps(MapsScreen.parse(destSearch), t0 + 60_000, canEnter = false))
        // Sonradan sürücü arama ekranını açarsa rota ona geçer
        assertEquals(RouteOwner.Change.ENTER, r.onMaps(MapsScreen.parse(destSearch), t0 + 60_000, true))
    }

    @Test fun varistaKapatmakDogaldir() {
        val r = RouteOwner()
        r.assistantRoute(t0, "Moda Cd., Kadıköy/İstanbul", "Moda Cd. Kadıköy")
        r.onMaps(navNear, t0 + 60_000, true)
        assertEquals(RouteOwner.Change.NONE, r.navClosed(t0 + 70_000, byDriver = true, canEnter = true, arrivedLike = true))
        assertFalse(r.manual)
    }

    @Test fun baskaHedefinOnizlemesi() {
        val r = RouteOwner()
        r.assistantRoute(t0, "İstiklal Cd. No:5, Beyoğlu/İstanbul", "İstiklal Cd. Beyoğlu")
        // Aynı hedefin önizlemesi rotayı devretmez
        assertEquals(RouteOwner.Change.NONE,
            r.onMaps(MapsScreen.View(MapsScreen.Kind.PREVIEW, hedef = "İstiklal Cd. No:5, Beyoğlu/İstanbul"), t0 + 60_000, true))
        assertEquals(RouteOwner.Change.ENTER,
            r.onMaps(MapsScreen.View(MapsScreen.Kind.PREVIEW, hedef = "Refik Saydam Cd., Beyoğlu/İstanbul"), t0 + 70_000, true))
        // Yeni bacak her şeyi sıfırlar
        assertTrue(r.newLeg())
        assertFalse(r.manual)
    }

    @Test fun varisInandiriciMi() {
        val r = RouteOwner()
        r.assistantRoute(t0, "", "")
        // Navigasyon az önce sürüyordu, kalan yol kısaydı: varış
        r.onMaps(navNear, t0 + 60_000, true)
        assertNull(r.arrivedPlausible(t0 + 70_000))
        // Uzun süre navigasyon görülmediyse varış sayılmaz
        assertNotNull(r.arrivedPlausible(t0 + 120_000))
        // 4,5 km kala varış ekranı: sayılmaz
        val r2 = RouteOwner()
        r2.onMaps(nav45, t0, true)
        assertNotNull(r2.arrivedPlausible(t0 + 5_000))
        // Bu bacakta navigasyon hiç görülmediyse sayılmaz
        assertNotNull(RouteOwner().arrivedPlausible(t0))
    }

    @Test fun konusulduysaYenidenAranmaz() {
        val legStart = t0
        assertTrue(AutoCall.keepOffAtNear(t0 + 5 * 60_000, legStart, t0 + 8 * 60_000))
        // Konuşma bu alıştan önceyse ya da 10 dakikadan eskiyse arama açık
        assertFalse(AutoCall.keepOffAtNear(t0 - 60_000, legStart, t0 + 8 * 60_000))
        assertFalse(AutoCall.keepOffAtNear(t0 + 60_000, legStart, t0 + 12 * 60_000))
        assertFalse(AutoCall.keepOffAtNear(0L, legStart, t0))
    }
}
