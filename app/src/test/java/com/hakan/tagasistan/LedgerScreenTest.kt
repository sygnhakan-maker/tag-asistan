package com.hakan.tagasistan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** v0.9.85: hesap defteri ekranı çiziliyor mu (resim: app/build/ekranlar/hesap.png). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-xhdpi")
class LedgerScreenTest {
    private fun texts(v: View, out: MutableList<String>) {
        if (v is TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
    }

    @Test fun defterEkraniBakiyeUyariVeHareketler() {
        val ctx = RuntimeEnvironment.getApplication()
        Store.allFiles(ctx).forEach { it.delete() }
        Store.bumpAll(); Finance.clear(); Ledger.resetMigration()
        Prefs(ctx).ledgerImported = false
        val now = System.currentTimeMillis()
        Ledger.setBase(ctx, 18_000.0, at = now - 10_000)
        Ledger.addManual(ctx, true, 400.0, "Nakit yatırma", now = now - 5_000)
        Ledger.addManual(ctx, false, 600.0, "Yakıt", now = now - 4_000)
        // Bildirim bakiyesi defterle 120 TL tutmuyor
        Store.append(ctx, Ledger.FILE, Ledger.toJson(Ledger.Entry(now - 3_000, now - 3_000, true, 340.0, "Yolcu ödemesi",
            Ledger.BANK, bal = 18_260.0)))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        MainActivity::class.java.getDeclaredMethod("openLedger").apply { isAccessible = true }.invoke(a)
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(768, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1664, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 768, 1664)
        val all = ArrayList<String>().also { texts(root, it) }
        listOf("Enpara hesap defteri", "₺18.140,00", "Bakiyeyi düzelt", "₺120 fark var", "Düzelt", "BUGÜNKÜ HAREKETLER",
            "Nakit yatırma", "otomatik", "elle", "+₺340,00", "−₺600,00", "Hareket ekle").forEach {
            assertTrue("eksik: $it · $all", all.any { t -> t.contains(it) })
        }
        val bmp = Bitmap.createBitmap(768, 1664, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/ekranlar").apply { mkdirs() }.resolve("hesap.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
