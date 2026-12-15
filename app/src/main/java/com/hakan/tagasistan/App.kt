package com.hakan.tagasistan

import android.app.Application

/** Süreç açılırken temayı hazırlar: sayfalar, perde ve araç ekranı aynı yazı tiplerini kullanır. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Ui.init(this)
    }
}
