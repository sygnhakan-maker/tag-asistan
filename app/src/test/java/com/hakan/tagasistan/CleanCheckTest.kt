package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hakan.tagasistan.RecentsRead.Node as N

/** 16.12 sürücü şikâyeti: üç dokunuşta "arka planda kalıyor, bildirimler temizlenmiyor" ([CleanCheck.kt]). */
class CleanCheckTest {

    // ------------------------------------------------------------------ Durmaya zorla

    @Test fun durdurulacaklar() {
        val t = ForceStop.targets(MARTI_DEFAULT_PACKAGE)
        assertEquals(listOf("com.martitech.driverapp", "com.google.android.apps.maps", "com.google.android.apps.youtube.music"), t.map { it.first })
        // Martı paketi ayardan gelir; aynı paket iki kez yazılmaz
        assertEquals(3, ForceStop.targets("com.ornek.marti").size)
        assertEquals(2, ForceStop.targets(ForceStop.MAPS).size)
    }

    @Test fun durmayaZorlaDugmesi() {
        assertTrue(ForceStop.matchesButton("Durmaya zorla"))
        assertTrue(ForceStop.matchesButton("  durmaya  ZORLA "))
        assertTrue(ForceStop.matchesButton("Force stop"))
        assertTrue(ForceStop.matchesButton("Zorla durdur"))
        assertFalse(ForceStop.matchesButton("Durmaya zorla?"))     // onay penceresinin başlığı
        assertFalse(ForceStop.matchesButton("Kaldır"))
        assertFalse(ForceStop.matchesButton(null))
        assertEquals(2, ForceStop.pickButton(listOf("Aç" to null, "Kaldır" to null, "Durmaya zorla" to "com.android.settings:id/button3")))
        assertEquals(-1, ForceStop.pickButton(listOf("Aç" to null, "Devre dışı bırak" to null)))
    }

    @Test fun onayDugmesi() {
        // AlertDialog'un olumlu düğmesi önce (metni "Tamam" ya da "Durmaya zorla")
        val dlg = listOf("Durmaya zorla" to "com.android.settings:id/button3", "Durmaya zorla?" to "android:id/alertTitle",
            "İptal" to "android:id/button2", "Tamam" to "android:id/button1")
        assertEquals(3, ForceStop.pickConfirm(dlg, mainIndex = 0))
        val samsung = listOf("Durmaya zorla" to null, "İptal" to "android:id/button2", "Durmaya zorla" to "android:id/button1")
        assertEquals(2, ForceStop.pickConfirm(samsung, mainIndex = 0))
        // Kimlik yoksa "Tamam" / "OK"
        assertEquals(2, ForceStop.pickConfirm(listOf("Durmaya zorla" to null, "İptal" to null, "OK" to null), mainIndex = 0))
        // Kimlik ve Tamam yoksa ana düğmeden BAŞKA bir "Durmaya zorla"; ana düğmeye ikinci kez basılmaz
        assertEquals(2, ForceStop.pickConfirm(listOf("Durmaya zorla" to null, "İptal" to null, "Durmaya zorla" to null), mainIndex = 0))
        assertEquals(-1, ForceStop.pickConfirm(listOf("Durmaya zorla" to null, "Kaldır" to null), mainIndex = 0))
        // button1 kimliği başka metinle (ör. "Kaldır") gelirse basılmaz
        assertEquals(-1, ForceStop.pickConfirm(listOf("Kaldır" to "android:id/button1"), mainIndex = -1))
    }

    // ------------------------------------------------------------------ ekran oturdu mu

    @Test fun ekranOturur() {
        val s = Settle(1000)
        assertFalse(s.feed("", 1100))          // pencere yok: oturmuş sayılmaz
        assertFalse(s.feed("", 1250))
        assertFalse(s.feed("a", 1300))
        assertFalse(s.feed("b", 1450))         // değişiyor
        assertTrue(s.feed("b", 1500))          // iki ardışık okuma aynı
        assertTrue(s.reason.contains("oturdu"))
        val t = Settle(0)
        assertFalse(t.feed("a", 150)); assertFalse(t.feed("b", 300)); assertFalse(t.feed("c", 450))
        assertTrue(t.feed("d", Settle.MAX_MS))  // en çok 600 ms
        assertTrue(t.reason.contains("oturmadı"))
    }

    // ------------------------------------------------------------------ son uygulamalar

    private val closeAll = N("Tümünü kapat", null, "com.sec.android.app.launcher:id/clear_all", "android.widget.Button")

    @Test fun sonUygulamalarKartlarKaldi() {
        val r = RecentsRead.read(listOf(
            N(null, "YouTube Music", null, "com.android.quickstep.views.TaskView"),
            N(null, "Martı", null, "com.android.quickstep.views.TaskView"),
            N(null, "YouTube Music", "com.android.launcher3:id/icon", "android.widget.ImageView"),
            closeAll))
        assertFalse(r.clean)
        assertTrue(r.closeAll)
        assertEquals(2, r.cards)
        assertEquals(listOf("YouTube Music", "Martı"), r.names)
        assertEquals("kalan: YouTube Music, Martı (kilitli olabilir)", RecentsRead.describe(r))
    }

    @Test fun sonUygulamalarBos() {
        // Boş ekran yazısı başarıdır (düğme ya da kart görünse bile)
        for (t in listOf("Son kullanılan uygulama yok", "No recent items", "Yakın zamanda kullanılan öğe yok")) {
            val r = RecentsRead.read(listOf(N(t, null, null, "android.widget.TextView")))
            assertTrue(t, r.clean); assertTrue(r.empty); assertEquals(0, r.cards)
            assertEquals("boş", RecentsRead.describe(r))
        }
        // Ne düğme ne kart (One UI Tümünü kapat'tan sonra ana ekrana döner): temiz
        val home = RecentsRead.read(listOf(N("Haritalar", null, "com.sec.android.app.launcher:id/iconview_titleView", "android.widget.TextView")))
        assertTrue(home.clean); assertEquals(0, home.cards)
    }

    @Test fun sonUygulamalarYalnizDugme() {
        // Kart adı okunamıyor ama "Tümünü kapat" hâlâ görünüyor: temiz değil
        val r = RecentsRead.read(listOf(closeAll))
        assertFalse(r.clean)
        assertTrue(RecentsRead.describe(r).contains("Tümünü kapat"))
        // Kart var, adı yok: sayı yazılır
        val s = RecentsRead.read(listOf(N(null, null, "com.android.launcher3:id/snapshot", "android.view.View"), closeAll))
        assertEquals(1, s.cards)
        assertTrue(RecentsRead.describe(s).contains("1 kart"))
        // Pixel ekleri ("…, kilitli") ad sayılmaz
        val p = RecentsRead.read(listOf(N(null, "YouTube Music, kilitli", "com.android.launcher3:id/task_view", null)))
        assertEquals(listOf("YouTube Music"), p.names)
    }

    // ------------------------------------------------------------------ bildirim paneli

    @Test fun paneldeKalanlar() {
        val nodes = listOf(
            "Martı" to "android:id/app_name_text", "Yeni teklif" to "android:id/title",
            "TAG Asistan" to "android:id/app_name_text", "Android Sistemi" to "android:id/app_name_text",
            "Martı" to "android:id/app_name_text", "Tümünü temizle" to "com.android.systemui:id/clear_all")
        assertEquals(listOf("Martı", "Android Sistemi"), ShadeRead.appNames(nodes, setOf("TAG Asistan")))
        assertEquals(emptyList<String>(), ShadeRead.appNames(listOf("Bildirim yok" to "com.android.systemui:id/no_notifications")))
    }

    @Test fun sonKontrolSatiri() {
        val clean = RecentsRead.Result(empty = true, closeAll = false, cards = 0, names = emptyList())
        assertEquals("tamamen temiz", CleanVerdict.line(emptyList(), false, clean))
        val left = RecentsRead.Result(empty = false, closeAll = true, cards = 1, names = listOf("YouTube Music"))
        val l = CleanVerdict.line(listOf("Android Sistemi"), false, left)
        assertTrue(l, l.startsWith("kalan: "))
        assertTrue(l, l.contains("Android Sistemi (kalıcı)"))
        assertTrue(l, l.contains("YouTube Music (kilitli olabilir)"))
        assertTrue(CleanVerdict.line(emptyList(), true, clean).contains("silinebilir bildirim"))
        assertTrue(CleanVerdict.line(emptyList(), false, null).contains("okunamadı"))
    }

    /** 17.12 23:41 kaydı: ne düğme ne kart ne "boş" yazısı — okunamadı; bir kez yeniden açılır, sonra bırakılır. */
    @Test fun sonUygulamalarOkunamazsaYenidenAcilir() {
        assertTrue(RecentsRetry.reopen(opens = 1, maxOpens = 2, elapsedMs = 6_000))
        assertFalse(RecentsRetry.reopen(opens = 2, maxOpens = 2, elapsedMs = 6_000))
        assertFalse(RecentsRetry.reopen(opens = 1, maxOpens = 1, elapsedMs = 6_000))      // son kontrol: tek açılış
        assertFalse(RecentsRetry.reopen(opens = 1, maxOpens = 2, elapsedMs = RecentsRetry.NO_REOPEN_AFTER_MS))
        assertEquals("hiç düğüm yok", RecentsRetry.sample(emptyList()))
        val s = RecentsRetry.sample(listOf(N("Haritalar", null, "com.sec.android.app.launcher:id/iconview_titleView", "android.widget.TextView")))
        assertTrue(s.startsWith("1 düğüm") && s.contains("TextView·iconview_titleView·Haritalar"))
        // Okunamayan son uygulamalar (null) "tamamen temiz" sayılmaz
        assertTrue(CleanVerdict.line(emptyList(), false, null).contains("okunamadı"))
    }
}
