package com.hakan.tagasistan

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Harita bağlantısı yakalama testi.
 * Martı "Yol Tarifi"ne basınca telefon hangi uygulamayla açılacağını sorarsa
 * TAG Asistan seçilir; burada bağlantı kaydedilir ve hemen Google Haritalar'a iletilir.
 * Böylece Martı'nın tam konumu nasıl gönderdiğini öğreniriz.
 */
class MapsLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        val extras = i.extras?.keySet()?.joinToString { k -> "$k=${i.extras?.get(k)}" } ?: "-"
        Recorder.log(
            this, "HARITA",
            "Bağlantı yakalandı: action=${i.action} data=${i.dataString} type=${i.type} " +
                "kaynak=${referrer} extras=[$extras]"
        )
        val forward = Intent(Intent.ACTION_VIEW, i.data).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(forward)
        } catch (e: Exception) {
            Recorder.log(this, "HARITA", "Google Haritalar açılamadı: ${e.message}")
            try {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, i.data), "Haritada aç"))
            } catch (_: Exception) {}
        }
        finish()
    }
}
