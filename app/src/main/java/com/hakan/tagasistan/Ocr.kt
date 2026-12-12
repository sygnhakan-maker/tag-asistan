package com.hakan.tagasistan

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/**
 * Yedek yol: ekran görüntüsünden yazı tanıma (telefonda, internetsiz).
 * Martı bir mesajı yazı olarak vermezse numarayı buradan okuruz.
 */
object Ocr {
    private val io = Executors.newSingleThreadExecutor()
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Ekranı okur, bulunan tüm yazıyı [done]'a verir (olmazsa null). [done] ana iş parçacığında olmayabilir. */
    fun readScreen(service: AccessibilityService, done: (String?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { done(null); return }
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, io, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    try {
                        val hw = result.hardwareBuffer
                        val bmp = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        hw.close()
                        if (bmp == null) { done(null); return }
                        recognizer.process(InputImage.fromBitmap(bmp, 0))
                            .addOnSuccessListener { done(it.text) }
                            .addOnFailureListener { e -> Recorder.log(service, "OCR", "Tanınamadı: ${e.message}"); done(null) }
                    } catch (e: Exception) {
                        Recorder.log(service, "OCR", "Hata: ${e.message}"); done(null)
                    }
                }
                override fun onFailure(errorCode: Int) {
                    Recorder.log(service, "OCR", "Ekran görüntüsü alınamadı (kod $errorCode)"); done(null)
                }
            })
        } catch (e: Exception) {
            Recorder.log(service, "OCR", "Hata: ${e.message}"); done(null)
        }
    }
}
