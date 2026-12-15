package com.hakan.tagasistan

import android.content.Context

/** Kısa uygulama sesleri (hepsi [Tones] üzerinden, Android Auto'da araç hoparlöründen çalar). */
object Sounds {
    /** Para geldi / nakit ödendi: yazar kasa sesi. */
    fun cashRegister(ctx: Context) = Tones.play(ctx, Tones.Kind.CASH)

    /** Yeni iş (teklif) geldi: kârlı, makul ve zarar işin sesi ayrı. */
    fun newJob(ctx: Context, level: Verdict.Level = Verdict.Level.GOOD) = Tones.play(ctx, jobTone(level))

    fun jobTone(level: Verdict.Level): Tones.Kind = when (level) {
        Verdict.Level.GOOD -> Tones.Kind.JOB
        Verdict.Level.OK -> Tones.Kind.JOB_OK
        Verdict.Level.BAD -> Tones.Kind.JOB_BAD
    }

    /** Yolcu işi iptal etti. */
    fun cancelled(ctx: Context) = Tones.play(ctx, Tones.Kind.CANCEL)
}
