package com.hakan.tagasistan

/**
 * 18.12 kaydı (014037, v0.9.79). Saftır (Android'e dokunmaz) ve birim testlidir; işi yapan taraf
 * [CallGuard] ve [MartiAccessibilityService]'tir. Kabul eşiği, ödeme ve Martı'daki durum değişmez.
 */

/**
 * 18.12 kaydı (01:38:53): yolculuk sırasında bilinmeyen numara reddedildi; yalnız 20 sn'lik perde notu çıktı (perde
 * Gizli görünümdeydi), ses ve araç kartı yoktu. Sürücü iş bitince numarayı arama kaydından kendisi buldu. Artık
 * reddedilen her telefon araması sesle (Gizli modda bildirim sesiyle) ve araç kartıyla söylenir; iş bitince perdede
 * "Geri ara" çıkar. Geri ara yalnız telefon uygulamasını numarayla açar; aramayı sürücü başlatır.
 */
object MissedCall {
    /** Geri ara kısa yolu reddedilen aramadan sonra bu kadar süre perdede kalır. */
    const val KEEP_MS = 30 * 60_000L

    data class Entry(val number: String, val at: Long, val contact: Boolean)

    /** Sesle ve araç kartında söylenecek metin. Ad söylenmez (yolcu araçta olabilir). */
    fun speech(contact: Boolean, jobActive: Boolean): String {
        val who = if (contact) "Rehberdeki bir kişi aradı, reddedildi." else "Bilinmeyen numara reddedildi."
        return who + if (jobActive) " İş bitince geri arayabilirsin." else " Arama kaydından geri arayabilirsin."
    }

    /** Kartta ve düğmede numaranın yalnız son iki hanesi görünür. */
    fun masked(number: String): String = "*** " + number.filter { it.isDigit() }.takeLast(2)

    /** Perdede "Geri ara" gösterilsin mi: iş yokken ([idle]), süresi dolmamış, numarası olan son ret. */
    fun callbackFor(last: Entry?, now: Long, idle: Boolean): Entry? =
        last?.takeIf { idle && it.number.any { c -> c.isDigit() } && now - it.at in 0..KEEP_MS }

    fun buttonLabel(e: Entry): String = "Geri ara · ${masked(e.number)}"
}
