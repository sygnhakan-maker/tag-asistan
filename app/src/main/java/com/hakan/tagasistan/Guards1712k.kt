package com.hakan.tagasistan

/**
 * 17.12 kaydı (v0.9.61, 18:48) incelemesinden çıkan karar. Saftır (Android'e dokunmaz) ve birim testlidir; işi yapan
 * taraf [Cover]'dır. Yapay zekâ (Gemini) karışmaz; kabul eşiği, ödeme / iptal ve Martı'daki durum değişmez.
 */

/**
 * 17.12 kaydı (18:48:18.579 "Durum Martı ekranından okundu: Müsait" → 318 ms sonra 18:48:18.897 "PERDE Düğme: Mola ver"):
 * yolculuk bitince perdedeki tek durum düğmesi sürücünün parmağının altında "Müsait ol"dan "Mola ver"e döndü, dokunuş
 * yeni eyleme gitti ve Martı Meşgul'e alındı. Yuvadaki düğmeler (etiket / renk) değiştikten sonra [GUARD_MS] içinde
 * gelen dokunuş yutulur: sürücü eski düğmeye basmak istemişti, yeni eylemi yapmak yanlış olur. Sürücüye "yeniden bas"
 * denir.
 */
object ButtonSwap {
    /** Düğmeler değiştikten sonra bu kadar süre dokunuş sayılmaz (göz yeni yazıyı okuyup parmak karar veremez). */
    const val GUARD_MS = 700L
    const val NOTE = "Düğme değişti · yeniden bas"

    /** [changedAt]: yuvadaki düğmelerin son değiştiği an (0: hiç değişmedi). */
    fun swallow(now: Long, changedAt: Long): Boolean =
        changedAt > 0L && now - changedAt in 0 until GUARD_MS
}
