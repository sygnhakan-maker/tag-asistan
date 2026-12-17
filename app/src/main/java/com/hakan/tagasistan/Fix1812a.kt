package com.hakan.tagasistan

/**
 * 18.12 kaydı (23:41–00:36, v0.9.76–0.9.77). Saftır (Android'e dokunmaz) ve birim testlidir; işi yapan taraf
 * [MartiAccessibilityService]'tir. Kabul eşiği, ödeme ve Martı'daki durum değişmez.
 */

/**
 * 18.12 kaydı (00:20:29): sıradaki işte Haritalar "9 dk" derken yolcuya teklif anındaki Martı süresi ("5 dk") yazıldı ve
 * söylendi; varış 8 dk 18 sn sürdü, iş "Yolcuya ulaşılamadı" ile iptal oldu. 00:34'te de Haritalar 6 dk, mesaj 7 dk.
 * Alış süresinde doğrulanmış Haritalar süresi önce gelir; Martı'nın kabul anı süresi ([legMin]) yalnız Haritalar süresi
 * yoksa, kabulün hemen ardından ([legFresh]) ve iş sıradan gelmediyse ([fromQueue] değilse) kullanılır. Sıradaki işin
 * teklifi başka bir iş sürerken gelir; o andaki süre bugünkü konumdan değildir.
 */
object PickupEta {
    fun pick(mapsEta: Int?, legMin: Int?, fromQueue: Boolean, legFresh: Boolean): Int? =
        mapsEta?.takeIf { it > 0 } ?: legMin?.takeIf { !fromQueue && legFresh && it > 0 }

    fun acceptText(eta: Int?): String =
        if (eta != null) "Merhaba, yoldayım. Yaklaşık $eta dk içinde oradayım." else "Merhaba, yoldayım, birazdan oradayım."
}

/**
 * 18.12 kaydı (00:28:50 Adresteyim → 00:33:43 iptal, 355 TL'lik sıradaki iş): iptal akışı Martı'nın bekleme sayacı
 * ("İptal Et\n00:12") dolmadan "Yolcun seni bekliyor! … iptal oranını olumsuz etkiler … emin misin?" onayına 208 ms'de
 * kendisi bastı; iş sürücü iptali sayıldı (vardiya başında iptal oranı uyarısı vardı). Artık:
 *  - sebep beklemeyle ilgiliyse ("Yolcuya ulaşılamadı", "Yolcu uzun süre bekletti") ve sayaç sürüyorsa iptal sayaç
 *    dolana kadar ertelenir ([deferMs]); sürücü perdeden vazgeçebilir;
 *  - onay penceresi "Yolcun seni bekliyor" diyorsa ve sayaç hâlâ sürüyorsa asistan onaya basmaz, sürücüye bırakır
 *    ([holdConfirm]). Sayaç okunamıyorsa davranış eskisi gibidir.
 */
object CancelWait {
    val WAIT_REASONS = setOf("Yolcuya ulaşılamadı", "Yolcu uzun süre bekletti")

    /** Sayaç dolduktan sonra Martı'nın ekranı tazelensin diye eklenen pay. */
    const val AFTER_MS = 1500L

    /** Aynı iptal en çok bu kadar ertelenir (sayaç tutarsız okunursa döngü olmasın). */
    const val MAX_DEFERS = 3

    fun waitReason(reason: String) = reason.trim().trimEnd('.') in WAIT_REASONS

    /** "İptal Et\n00:47" düğmesindeki kalan saniye; sayaç yoksa null. */
    fun countdownSec(t: List<String>): Int? = t.firstNotNullOfOrNull { s ->
        if (!MartiScreen.isCancelButton(s)) null
        else s.lineSequence().drop(1).firstNotNullOfOrNull { mmss(it.trim()) }
    }

    fun mmss(s: String): Int? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(s) ?: return null
        val sec = m.groupValues[2].toInt()
        if (sec > 59) return null
        return m.groupValues[1].toInt() * 60 + sec
    }

    /** İptal ertelenecekse kaç ms sonra yeniden denenir; ertelenmeyecekse null. */
    fun deferMs(reason: String, countdownSec: Int?, defers: Int): Long? =
        if (waitReason(reason) && countdownSec != null && countdownSec > 0 && defers < MAX_DEFERS) countdownSec * 1000L + AFTER_MS
        else null

    /** Onay penceresi bekleme uyarısı veriyor (sayaç sürerken çıkan pencere). */
    fun waitingWarning(t: List<String>) = t.any { it.contains("Yolcun seni bekliyor", true) }

    /**
     * 18.12a kaydı: ertelenen iptal zamanı gelince yeniden denetlenir. İptal kararı "yolcuya ulaşılamadı" anına aittir;
     * bekleme sırasında yolcu binmişse (faz PICKUP değil), iş değişmişse, o an bir görüşme sürüyorsa ya da yolcu/Martı
     * hattından gelen arama cevaplandıysa iptal yapılmaz (sürücü gerekirse yeniden seçer). Asistan görüşmeyi kapatmaz.
     * Yapılmayacaksa sebebi, yapılacaksa null döner.
     */
    fun deferredSkip(pickup: Boolean, sameJob: Boolean, inCall: Boolean, answeredSince: Boolean): String? = when {
        !sameJob -> "iş artık yok"
        !pickup -> "yolcu bindi ya da alış bitti"
        inCall -> "görüşme sürüyor"
        answeredSince -> "bekleme sırasında arama cevaplandı"
        else -> null
    }

    /**
     * Onaya basılmasın mı: pencere bekleme uyarısı veriyor ve sayaç hâlâ sürüyor (ekranda okunan saniye ya da daha önce
     * okunan sayacın bitiş anı [deadline]).
     */
    fun holdConfirm(t: List<String>, deadline: Long, now: Long): Boolean =
        MartiScreen.isCancelConfirm(t) && waitingWarning(t) && ((countdownSec(t) ?: 0) > 0 || deadline > now)
}
