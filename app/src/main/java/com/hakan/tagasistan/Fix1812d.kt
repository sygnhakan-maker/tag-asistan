package com.hakan.tagasistan

import android.content.Context

/**
 * v0.9.85 ufak düzeltmelerin saf kuralları (Android'e dokunmayan kısımlar birim testlidir: Fix1812dTest).
 *
 *  - [UpdateGuard]: iş / teklif sürerken güncelleme bildirilmez ve kurulmaz.
 *  - [VoiceLog]: sesle kod dinlemenin kayıt satırı (duyulan konuşma yazılmaz).
 *  - [FgsStart]: vardiya servisi konum türüyle başlatılabilir mi.
 */

/**
 * 18.12 kaydı: güncelleme yolcu araçtayken kuruldu, asistan servisi yeniden başladı (iş kaydı ve akışlar yarıda kaldı).
 * Kural: yolcuya gidilirken, yolcu araçtayken, teklif ekrandayken (ya da kabul / ret beklerken) ve abone işi açıkken
 * "Yeni sürüm var" bildirimi gösterilmez, kurulum ekranı açılmaz; iş bitince kendiliğinden bildirilir.
 * "Yine de güncelle" seçeneği kaldırıldı: kurulum süreci öldürür, yarım iş kaydı düzeltilemez.
 */
object UpdateGuard {
    /** Güncelleme şu an ertelenmeli mi; neden (kayıt ve sürücüye gösterilen söz). Serbestse null. */
    fun why(phase: Tracker.Phase, offerOpen: Boolean, subJob: Boolean): String? = when {
        phase == Tracker.Phase.DROPOFF -> "yolcu araçta"
        phase == Tracker.Phase.PICKUP -> "yolcuya gidiliyor"
        offerOpen -> "teklif ekranda"
        subJob -> "abone işi sürüyor"
        else -> null
    }

    fun busy(phase: Tracker.Phase, offerOpen: Boolean, subJob: Boolean): Boolean = why(phase, offerOpen, subJob) != null

    /** Sürücüye gösterilen söz. */
    fun notice(why: String) = "Şu an kurulmaz ($why). İş bitince haber veririm."

    /** Canlı durum: [Tracker], asistan servisi (teklif) ve açık abone işi. */
    fun whyNow(ctx: Context): String? {
        val offer = try { MartiAccessibilityService.instance?.offerOpenForUpdate() == true } catch (_: Throwable) { false }
        val sub = try {
            SubReply.decodeJob(Prefs(ctx).subJob)?.let { System.currentTimeMillis() - it.at < SubReply.JOB_MS } == true
        } catch (_: Throwable) { false }
        return why(Tracker.phase, offer, sub)
    }
}

/**
 * 18.12 kaydı: "[KOD] Duyulan: …" satırı araç içindeki konuşmayı (yolcunun söyledikleri dahil) kayda yazıyordu.
 * Duyulan söz kayda girmez; yalnız bulunan kod ya da "kod bulunamadı" ve kaç seçenek geldiği yazılır.
 */
object VoiceLog {
    fun line(code: String?, alternatives: Int): String =
        if (code != null) "Sesle kod bulundu: $code"
        else "Sesle kod bulunamadı (" + (if (alternatives <= 0) "söz anlaşılmadı" else "4 hane yok") + ")"
}

/**
 * 18.12 kaydı: "Konumlu başlatılamadı: Starting FGS with type location…". Android 14+ konum türünde ön plan servisini
 * yalnız konum izni varken VE uygulama o an ön plan sayılırken başlattırır: uygulama ekranda, "her zaman" konum izni
 * var ya da asistan (erişilebilirlik) servisi bağlı. Güncelleme sonrası ve sistemin yeniden başlatmasında süreç yeni
 * doğmuştur, hiçbiri yoktur: konum türü hiç istenmez (hata da yazılmaz), servis türsüz başlar; koşul sağlanınca
 * (asistan bağlanınca, uygulama öne gelince, [FgsLocation.shouldRetry]) yükseltilir.
 */
object FgsStart {
    /** Konum türü şimdi istenebilir mi. */
    fun withLocation(hasFine: Boolean, hasBackground: Boolean, appVisible: Boolean, assistantBound: Boolean): Boolean =
        hasFine && (appVisible || hasBackground || assistantBound)

    /** Tür istenmeden başlandıysa sonradan yükseltme gerekir mi (izin hiç yoksa gerekmez: istenecek bir şey yok). */
    fun upgradeLater(hasFine: Boolean, startedWithLocation: Boolean): Boolean = hasFine && !startedWithLocation

    const val LOG_DEFERRED = "Konum türü ertelendi: uygulama arka planda ve asistan bağlı değil; koşul sağlanınca istenecek"
}
