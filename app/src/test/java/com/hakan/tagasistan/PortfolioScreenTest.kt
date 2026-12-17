package com.hakan.tagasistan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** v0.9.81: QR kod gerçekten okunuyor mu, Portföy sayfası çiziliyor mu (resim: app/build/ekranlar/portfoy.png). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-xhdpi")
class PortfolioScreenTest {
    @Test fun qrDecodesToWhatsAppLink() {
        val link = Portfolio.waLink("905321234567", Portfolio.DEFAULT_GREETING)
        val b = Qr.bitmap(link, 600)
        assertEquals(b.width, b.height)
        assertTrue(b.width in 300..600)
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val read = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(b.width, b.height, px))))
        assertEquals(link, read.text)
    }

    private fun texts(v: View, out: MutableList<String>) {
        if (v is TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
    }

    @Test fun portfolioPageShowsWaitingAndCustomers() {
        val p = Prefs(RuntimeEnvironment.getApplication())
        p.waNumber = "905321234567"
        PortfolioStore.put(p, Portfolio.Customer("905550001122", "Elif Demir", "Elif Hanım", "Elif Demir", 1L))
        PortfolioStore.onWhatsAppMessage(p, "+90 555 000 33 44", Portfolio.DEFAULT_GREETING, System.currentTimeMillis())
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        MainActivity::class.java.getDeclaredField("settingsPage").apply { isAccessible = true }.setInt(a, 14)
        MainActivity::class.java.getDeclaredMethod("showTab", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, 3)
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(768, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(3200, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 768, 3200)
        val all = ArrayList<String>().also { texts(root, it) }
        listOf("Abone portföyü", "QR kodu göster", "+90 555 000 33 44", "Elif Demir", "Aboneler (1)").forEach {
            assertTrue("eksik: $it", all.any { t -> t.contains(it) })
        }
        assertTrue(all.any { it.startsWith("QR mesajıyla yazdı") })
        val bmp = Bitmap.createBitmap(768, 3200, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/ekranlar").apply { mkdirs() }.resolve("portfoy.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
