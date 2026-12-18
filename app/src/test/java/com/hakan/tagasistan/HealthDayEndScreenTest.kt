package com.hakan.tagasistan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** v0.9.85: Sağlık ve gün sonu özeti ekranları çiziliyor mu (resimler: app/build/ekranlar/saglik.png, gun_sonu.png). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-xhdpi")
class HealthDayEndScreenTest {
    private fun texts(v: View, out: MutableList<String>) {
        if (v is TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
    }

    private fun shot(root: View, name: String): List<String> {
        root.measure(View.MeasureSpec.makeMeasureSpec(768, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1664, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 768, 1664)
        val bmp = Bitmap.createBitmap(768, 1664, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/ekranlar").apply { mkdirs() }.resolve(name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return ArrayList<String>().also { texts(root, it) }
    }

    private fun field(a: Any, name: String): Any? = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a)

    @Test fun saglikEkrani() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        MainActivity::class.java.getDeclaredMethod("openHealth").apply { isAccessible = true }.invoke(a)
        val s = field(a, "health") as HealthScreen
        // Test ortamında hiçbir izin yok: okunan liste sorunlu çıkar ve sorunlular üsttedir
        assertTrue(Health.problems(s.items) > 0)
        assertEquals(Health.State.BAD, s.items.first().state)
        // Taslaktaki durum: bildirim erişimi ve pil sorunlu, Martı kısıtlı görünüyor
        s.render(Health.items(Health.Input(
            accessOn = true, accessBound = true, notifOn = false, notifBound = false, overlay = true, batteryFree = false,
            fineLocation = true, coarseLocation = true, backgroundLocation = true, canNotify = true,
            martiInstalled = true, martiBatteryFree = false,
        )))
        val all = shot(a.window.decorView, "saglik.png")
        listOf("Sağlık", "2", "sorun var", "Bildirim erişimi", "Kapalı · bakiye okunamıyor", "Aç", "Pil kısıtı", "Kaldır",
            "Üstte gösterme", "Erişilebilirlik servisi", "Konum", "Her zaman · hassas", "Bildirim gönderme",
            "Martı · pil kısıtı", "Martı · üstte gösterme", "Yeniden denetle").forEach {
            assertTrue("eksik: $it · $all", all.any { t -> t.contains(it) })
        }
    }

    @Test fun gunSonuEkrani() {
        val ctx = RuntimeEnvironment.getApplication()
        Store.allFiles(ctx).forEach { it.delete() }
        Store.bumpAll(); Finance.clear(); Ledger.resetMigration()
        Prefs(ctx).ledgerImported = false
        val now = System.currentTimeMillis()
        val from = now - 5 * 3_600_000L
        // Açık gün: bir vardiya, üç iş, günlük paket; bakiye yazılı
        ctx.getSharedPreferences("tag_asistan", 0).edit().putLong("workDayStart", from).commit()
        Store.append(ctx, Store.SHIFTS, JSONObject().put("start", from).put("end", now - 60_000L))
        listOf(1 to 700.0, 2 to 650.0, 4 to 900.0).forEach { (h, tl) ->
            Store.append(ctx, Store.JOBS, JSONObject().put("accepted", from + h * 3_600_000L - 1_800_000L).put("status", "tamam")
                .put("passenger", tl).put("net", tl - 60.0))
        }
        Ledger.setBase(ctx, 20_262.5, at = now - 10_000)
        Store.bumpAll(); Finance.clear()
        Prefs(ctx).dailyTarget = 2000f

        // Veri: finans gün özeti API'si
        val e = Finance.dayEnd(ctx, now)
        assertTrue(e.open)
        assertEquals(3, e.day.jobs)
        assertEquals(2250.0, e.day.gross, 0.001)
        assertEquals(20_262.5, e.day.balance!!, 0.001)
        assertEquals(3, e.jobs.size)
        // Özetin neti ana ekranın netiyle aynı kaynaktan
        assertEquals(Finance.compute(ctx).day.net, e.day.net, 0.001)

        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        MainActivity::class.java.getDeclaredMethod("openDayEnd").apply { isAccessible = true }.invoke(a)
        val s = field(a, "dayEnd") as DayEndScreen
        s.render(DayEnd.of(e))
        assertNotNull(s.model)
        val all = shot(a.window.decorView, "gun_sonu.png")
        listOf("Gün sonu özeti", "Bugün net", DayEnd.money(e.day.net), "Hedef ₺2.000", "İş", "Brüt", "₺2.250", "Saatlik ortalama net",
            "Çevrim içi", "Enpara bakiyesi", "₺20.262,50", "saatlik iş neti", s.model!!.foot, "Günü kapat", "Hesap", "Hafta").forEach {
            assertTrue("eksik: $it · $all", all.any { t -> t.contains(it) })
        }
    }
}
