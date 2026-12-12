package com.hakan.tagasistan

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Uygulama ayarları ve günlük sayaç. Hepsi telefonda saklanır. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("tag_asistan", Context.MODE_PRIVATE)

    private fun f(k: String, d: Float) = sp.getFloat(k, d)
    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun putF(k: String, v: Float) = sp.edit().putFloat(k, v).apply()
    private fun putB(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    // --- Kâr eşikleri ---
    var minTlPerKm: Float get() = f("minTlPerKm", 25f); set(v) = putF("minTlPerKm", v)
    var goodTlPerKm: Float get() = f("goodTlPerKm", 32f); set(v) = putF("goodTlPerKm", v)
    var fuelTlPerKm: Float get() = f("fuelTlPerKm", 5.2f); set(v) = putF("fuelTlPerKm", v)
    var maxPickupKm: Float get() = f("maxPickupKm", 4f); set(v) = putF("maxPickupKm", v)

    // --- Ses ---
    var speakOffers: Boolean get() = b("speakOffers", true); set(v) = putB("speakOffers", v)
    var speechRate: Float get() = f("speechRate", 1.4f); set(v) = putF("speechRate", v)

    // --- Ekran ---
    var bubble: Boolean get() = b("bubble", true); set(v) = putB("bubble", v)

    // --- Otomasyon ---
    var openOfferNotification: Boolean get() = b("openOfferNotif", true); set(v) = putB("openOfferNotif", v)
    var autoAccept: Boolean get() = b("autoAccept", false); set(v) = putB("autoAccept", v)
    var autoRoute: Boolean get() = b("autoRoute", false); set(v) = putB("autoRoute", v)
    var autoStartNav: Boolean get() = b("autoStartNav", false); set(v) = putB("autoStartNav", v)
    var bringMartiBack: Boolean get() = b("bringMartiBack", false); set(v) = putB("bringMartiBack", v)
    var autoCall: Boolean get() = b("autoCall", false); set(v) = putB("autoCall", v)

    // --- Kayıt tutucu ---
    var recorder: Boolean get() = b("recorder", true); set(v) = putB("recorder", v)
    var screenshots: Boolean get() = b("screenshots", true); set(v) = putB("screenshots", v)

    var packageFilter: String
        get() {
            val v = sp.getString("packageFilter", "marti") ?: "marti"
            return if (v == "marti,tag") "marti" else v
        }
        set(v) = sp.edit().putString("packageFilter", v).apply()

    var lastPackages: String
        get() = sp.getString("lastPackages", "") ?: ""
        set(v) = sp.edit().putString("lastPackages", v).apply()

    var lastOffer: String
        get() = sp.getString("lastOffer", "") ?: ""
        set(v) = sp.edit().putString("lastOffer", v).apply()

    var martiPackage: String
        get() = sp.getString("martiPackage", "") ?: ""
        set(v) = sp.edit().putString("martiPackage", v).apply()

    fun matchesPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val p = pkg.lowercase()
        if (p == "com.hakan.tagasistan") return false
        return packageFilter.split(",").map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }.any { p.contains(it) }
    }

    // --- Günlük sayaç ---
    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun rollDay() {
        if (sp.getString("dayKey", "") != today()) {
            sp.edit().putString("dayKey", today())
                .putInt("dayJobs", 0).putFloat("dayGross", 0f)
                .putFloat("dayBonus", 0f).putFloat("dayKm", 0f).apply()
        }
    }

    fun addJob(passengerTl: Double, bonusTl: Double, km: Double) {
        rollDay()
        sp.edit()
            .putInt("dayJobs", sp.getInt("dayJobs", 0) + 1)
            .putFloat("dayGross", sp.getFloat("dayGross", 0f) + passengerTl.toFloat())
            .putFloat("dayBonus", sp.getFloat("dayBonus", 0f) + bonusTl.toFloat())
            .putFloat("dayKm", sp.getFloat("dayKm", 0f) + km.toFloat())
            .apply()
    }

    data class Day(val jobs: Int, val gross: Float, val bonus: Float, val km: Float, val fuel: Float) {
        val net: Float get() = gross + bonus - fuel
    }

    fun day(): Day {
        rollDay()
        val km = sp.getFloat("dayKm", 0f)
        return Day(
            sp.getInt("dayJobs", 0), sp.getFloat("dayGross", 0f),
            sp.getFloat("dayBonus", 0f), km, km * fuelTlPerKm
        )
    }
}
