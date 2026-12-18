package com.hakan.tagasistan

import android.app.Application

/** Süreç açılırken temayı hazırlar: sayfalar, perde ve araç ekranı aynı yazı tiplerini kullanır. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Ui.init(this)
        try { CoverTheme.load(this) } catch (_: Throwable) {}
        try {
            if (Prefs(this).migrateCoverStyle()) Recorder.log(this, "PERDE", "Görünüm Normal perdeye alındı (Ayrıntılı kaldırıldı)")
        } catch (_: Throwable) {}
    }
}
