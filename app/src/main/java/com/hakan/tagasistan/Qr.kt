package com.hakan.tagasistan

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR kod çizimi (abone QR ekranı). Okuyucular için hep beyaz zemin, siyah kare; kenarda 2 karelik boşluk. */
object Qr {
    /** [text]'in QR'ı: kenarı en çok [maxPx] olan, kareleri tam piksele oturan (bulanık olmayan) resim. */
    fun bitmap(text: String, maxPx: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        ))
        val cell = (maxPx / m.width).coerceAtLeast(1)
        val side = m.width * cell
        val px = IntArray(side * side)
        for (y in 0 until side) for (x in 0 until side)
            px[y * side + x] = if (m.get(x / cell, y / cell)) Color.BLACK else Color.WHITE
        return Bitmap.createBitmap(px, side, side, Bitmap.Config.RGB_565)
    }
}
