package com.hakan.tagasistan

import android.content.Context

/** Kısa uygulama sesleri (hepsi [Tones] üzerinden, Android Auto'da araç hoparlöründen çalar). */
object Sounds {
    /** Para geldi / nakit ödendi: yazar kasa sesi. */
    fun cashRegister(ctx: Context) = Tones.play(ctx, Tones.Kind.CASH)

    /** Yeni iş (teklif) geldi. */
    fun newJob(ctx: Context) = Tones.play(ctx, Tones.Kind.JOB)

    /** Yolcu işi iptal etti. */
    fun cancelled(ctx: Context) = Tones.play(ctx, Tones.Kind.CANCEL)
}
