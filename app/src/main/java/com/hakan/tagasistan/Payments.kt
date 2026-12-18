package com.hakan.tagasistan

import android.content.Context
import org.json.JSONObject

/**
 * Bir işin ödemesi alındı mı?
 *  - BANK: Enpara'dan gelen para bildirimi işin tutarıyla eşleşti ([Expenses.PAYMENTS]).
 *  - CASH: sürücü perdeden "Nakit ödedi"ye bastı ([CASH_FILE]).
 * İşler kabul zamanıyla (accepted) tanınır.
 */
object Payments {
    enum class Status { NONE, CASH, BANK }

    const val CASH_FILE = "nakit_isaret.json"

    private var cashCache: JSONObject? = null

    private fun cash(ctx: Context): JSONObject =
        cashCache ?: Store.readObj(ctx, CASH_FILE).also { cashCache = it }

    fun isCash(ctx: Context, job: Long) = job > 0 && cash(ctx).has(job.toString())

    fun cashJobs(ctx: Context): Set<Long> = cash(ctx).keys().asSequence().mapNotNull { it.toLongOrNull() }.toSet()

    /** Enpara'dan eşleşen tutar (yoksa null). */
    fun bankAmount(ctx: Context, job: Long): Double? =
        Store.readAll(ctx, Expenses.PAYMENTS).lastOrNull { it.optLong("job") == job }?.optDouble("amount")

    fun status(ctx: Context, job: Long?): Status {
        if (job == null || job <= 0) return Status.NONE
        if (bankAmount(ctx, job) != null) return Status.BANK
        if (isCash(ctx, job)) return Status.CASH
        return Status.NONE
    }

    /** Nakit işaretini açar/kapatır (yanlış basıldıysa geri alınabilsin). */
    fun setCash(ctx: Context, job: Long, on: Boolean, amount: Double?) {
        if (job <= 0) return
        val o = cash(ctx)
        if (on) o.put(job.toString(), JSONObject().put("t", System.currentTimeMillis()).put("amount", amount ?: 0.0))
        else o.remove(job.toString())
        Store.writeObj(ctx, CASH_FILE, o)
        Recorder.log(ctx, "ÖDEME", (if (on) "Nakit alındı" else "Nakit işareti kaldırıldı") +
            " · ₺${amount?.let { Math.round(it) } ?: "?"} · iş ${java.text.SimpleDateFormat("HH:mm", java.util.Locale("tr", "TR")).format(java.util.Date(job))}")
    }
}
