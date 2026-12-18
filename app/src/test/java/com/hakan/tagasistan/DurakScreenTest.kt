package com.hakan.tagasistan

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * v0.9.87 durak modu: Durak sekmesi, Ayarlar > Durak modu ve Portföy'deki "Durak yolcuları" çiziliyor mu
 * (resimler: app/build/ekranlar/durak*.png). Numaralar ve adlar uydurmadır.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-xhdpi")
class DurakScreenTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val phone = "905321234567"

    private fun texts(v: View, out: MutableList<String>) {
        if (v is TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
    }

    @Before fun setUp() {
        Store.allFiles(ctx).forEach { it.delete() }
        Store.bumpAll(); Finance.clear()
        val p = Prefs(ctx)
        p.durakMode = true
        p.durakStand = "Turkuaz Taksi"
        p.durakDriver = "Mehmet"
        p.durakDispatchers = Durak.encodeDispatchers(listOf(Durak.Dispatcher("905550001122", "Ali Kâtip", "")))
        p.durakNames = Durak.encodeNames(listOf(Durak.Name(phone, "Ahmet Bey", "")))
        val now = System.currentTimeMillis()
        p.durakNotes = Durak.encodeNotes(Durak.addNote(emptyList(), "KAÇ DK", now - 60_000))
        // Biten bir iş (bugün, nakit), açık ücretli iş (aynı yolcu: "2. kez") ve ücret yazılmamış iş
        DurakStore.add(ctx, Durak.Job(id = now - 3_600_000, dispatcher = "Ali Kâtip", phone = phone, route = "Çekmeköy Merdivenköy",
            pickup = "Çekmeköy", drop = "Merdivenköy", price = 700, status = Durak.Status.DONE, pay = Durak.Pay.CASH,
            acked = true, endedAt = now - 1_800_000, pickupKm = 2.0, tripKm = 10.0, liters = 0.74, fuelTl = 61.0, kmKnown = true))
        DurakStore.add(ctx, Durak.Job(id = now - 600_000, dispatcher = "Ali Kâtip", phone = phone, route = "Bulgurlu Bağcılar",
            pickup = "Bulgurlu", drop = "Bağcılar", price = 1100, acked = true, passengerMsgs = 1, passengerLoc = true))
        DurakStore.add(ctx, Durak.Job(id = now - 60_000, dispatcher = "Ali Kâtip", phone = "905339998877", route = "Ümraniye",
            price = null, cancelHint = true))
    }

    private fun open(intent: Intent? = null): MainActivity =
        (if (intent != null) Robolectric.buildActivity(MainActivity::class.java, intent) else Robolectric.buildActivity(MainActivity::class.java))
            .setup().get()

    private fun showTab(a: MainActivity, i: Int) =
        MainActivity::class.java.getDeclaredMethod("showTab", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, i)

    private fun render(a: MainActivity, name: String, h: Int = 4000): List<String> {
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(768, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 768, h)
        val bmp = Bitmap.createBitmap(768, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/ekranlar").apply { mkdirs() }.resolve("$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return ArrayList<String>().also { texts(root, it) }
    }

    @Test fun durakTabShowsJobsStatsAndNotes() {
        val a = open()
        showTab(a, MainActivity.TAB_DURAK)
        val all = render(a, "durak")
        listOf("Durak", "Çalışma modu", "Martı", "Vardiyayı başlat", "Km yalnız vardiya açıkken sayılır.",
            "Açık işler (2)", "Bulgurlu → Bağcılar", "₺1.100", "Ahmet Bey · +90 532 123 45 67", "2. kez · son ",
            "Kâtibe yazıldı ✓", "Yolcu 1 mesaj yazdı · konum attı", "Yolcuya yaz", "Ara", "Yolcu alındı", "Nakit alındı",
            "IBAN gönder", "IBAN'a attı", "Adı gir", "İptal",
            "Ümraniye", "Ücret yazılmadı", "İşi al", "Ücret yaz", "Kâtip işi geri almış olabilir",
            "Bugün", "Bu hafta", "Durak payı çıktıktan sonra", "Durak ücreti ekle",
            "Son işler", "Çekmeköy → Merdivenköy", "Kâtipten son mesajlar", "KAÇ DK",
        ).forEach { assertTrue("eksik: $it · $all", all.any { t -> t.contains(it) }) }
        // Kâtip kayıtlı: "Kâtip ekle" çağrısı çıkmaz; durak modunda Martı notu çıkmaz
        assertFalse(all.any { it == "Kâtip ekle" })
        assertFalse(all.any { it.startsWith("Martı modundasın") })
    }

    @Test fun jobArrivingWhileOpenAppearsOnRefresh() {
        val a = open()
        showTab(a, MainActivity.TAB_DURAK)
        assertFalse(render(a, "durak_once").any { it.contains("Kadıköy") })
        DurakStore.add(ctx, Durak.Job(id = System.currentTimeMillis(), dispatcher = "Ali Kâtip", phone = "905441112233",
            route = "Kadıköy Moda", pickup = "Kadıköy", drop = "Moda", price = 450))
        // Ana sayfanın 3 sn'lik tazelemesi Durak sekmesini de tazeler
        MainActivity::class.java.getDeclaredMethod("refreshLive").apply { isAccessible = true }.invoke(a)
        val all = render(a, "durak_sonra")
        assertTrue(all.toString(), all.any { it.contains("Kadıköy → Moda") })
        assertTrue(all.toString(), all.any { it.contains("Açık işler (3)") })
    }

    @Test fun tabExtraOpensDurakTab() {
        val a = open(Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_DURAK))
        assertEquals(MainActivity.TAB_DURAK, MainActivity::class.java.getDeclaredField("tab").apply { isAccessible = true }.getInt(a))
    }

    @Test fun durakSettingsPage() {
        Prefs(ctx).durakIban = "TR330006100519786457841326"
        val a = open()
        MainActivity::class.java.getDeclaredField("settingsPage").apply { isAccessible = true }.setInt(a, 15)
        showTab(a, 3)
        val all = render(a, "durak_ayar")
        listOf("Durak modu", "Çalışma modu", "Kâtipler", "Ali Kâtip", "+90 555 000 11 22", "Kâtip ekle", "Durağın adı",
            "Kâtibe onay", "Yolcuya ilk mesaj", "Turkuaz Taksi'den Mehmet ben", "Varışa kaç dk kala", "3. aşamada kullanılacak.",
            "IBAN doğru.", "Hesap sahibi", "Araç bilgisi",
        ).forEach { assertTrue("eksik: $it · $all", all.any { t -> t.contains(it) }) }
    }

    @Test fun settingsSearchFindsDurakPage() {
        val a = open()
        MainActivity::class.java.getDeclaredField("settingsQuery").apply { isAccessible = true }.set(a, "kâtip")
        showTab(a, 3)
        val all = render(a, "durak_ara", 2000)
        assertTrue(all.toString(), all.any { it == "Durak modu" })
    }

    @Test fun portfolioShowsDurakPassengers() {
        val a = open()
        MainActivity::class.java.getDeclaredField("settingsPage").apply { isAccessible = true }.setInt(a, 14)
        showTab(a, 3)
        val all = render(a, "durak_portfoy", 4400)
        listOf("Durak yolcuları (1)", "Ahmet Bey", "1 iş · son ").forEach { assertTrue("eksik: $it · $all", all.any { t -> t.contains(it) }) }
    }

    @Test fun durakExpenseCategory() {
        assertTrue("Durak" in Expenses.CATEGORIES)
    }
}
