package com.hakan.tagasistan

import android.content.Context
import android.content.SharedPreferences

/** Uygulama ayarları. Hepsi telefonda saklanır. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("tag_asistan", Context.MODE_PRIVATE)

    /** Bu değerin altında TL/km ise "değmez". */
    var minTlPerKm: Float
        get() = sp.getFloat("minTlPerKm", 25f)
        set(v) = sp.edit().putFloat("minTlPerKm", v).apply()

    /** Bu değerin üstünde TL/km ise "çok iyi". */
    var goodTlPerKm: Float
        get() = sp.getFloat("goodTlPerKm", 32f)
        set(v) = sp.edit().putFloat("goodTlPerKm", v).apply()

    /** Km başına yakıt maliyeti (TL). 6,3 L/100 km x ~82,5 TL = ~5,2 TL. */
    var fuelTlPerKm: Float
        get() = sp.getFloat("fuelTlPerKm", 5.2f)
        set(v) = sp.edit().putFloat("fuelTlPerKm", v).apply()

    /** Yolcu bundan uzaksa uyar. */
    var maxPickupKm: Float
        get() = sp.getFloat("maxPickupKm", 4f)
        set(v) = sp.edit().putFloat("maxPickupKm", v).apply()

    /** Virgülle ayrılmış paket adı parçaları, örn. "marti,tag". */
    var packageFilter: String
        get() {
            val v = sp.getString("packageFilter", "marti") ?: "marti"
            // "tag" Instagram gibi başka uygulamalara da uyuyordu
            return if (v == "marti,tag") "marti" else v
        }
        set(v) = sp.edit().putString("packageFilter", v).apply()

    /** Keşif modu: Martı ekranındaki yazıları dosyaya kaydeder. */
    var discoveryMode: Boolean
        get() = sp.getBoolean("discoveryMode", true)
        set(v) = sp.edit().putBoolean("discoveryMode", v).apply()

    /** Teklifleri sesli oku. */
    var speakOffers: Boolean
        get() = sp.getBoolean("speakOffers", true)
        set(v) = sp.edit().putBoolean("speakOffers", v).apply()

    /** İş kabul edilince Martı'nın "Yolcuyu ara" butonuna basıp yolcuyu ara. */
    var autoCall: Boolean
        get() = sp.getBoolean("autoCall", false)
        set(v) = sp.edit().putBoolean("autoCall", v).apply()

    /** Son görülen paket adları (ayar yapmayı kolaylaştırmak için). */
    var lastPackages: String
        get() = sp.getString("lastPackages", "") ?: ""
        set(v) = sp.edit().putString("lastPackages", v).apply()

    /** Son değerlendirilen teklifin özeti. */
    var lastOffer: String
        get() = sp.getString("lastOffer", "") ?: ""
        set(v) = sp.edit().putString("lastOffer", v).apply()

    fun matchesPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val p = pkg.lowercase()
        if (p == "com.hakan.tagasistan") return false
        return packageFilter.split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .any { p.contains(it) }
    }
}
