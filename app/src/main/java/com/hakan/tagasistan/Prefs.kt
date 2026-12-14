package com.hakan.tagasistan

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Martı TAG Sürücü uygulamasının bilinen paket adı (manifestteki <queries> ile aynı). */
const val MARTI_DEFAULT_PACKAGE = "com.martitech.driverapp"

/** Uygulama ayarları ve günlük sayaç. Hepsi telefonda saklanır. */
class Prefs(private val context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("tag_asistan", Context.MODE_PRIVATE)

    /**
     * İlk kurulumda (hiç ayar yokken) otomasyonlar kapalı başlar. Daha önce kurulmuş
     * telefonda eski varsayılanlar aynen korunur ki çalışan düzen bozulmasın.
     */
    // Her okumada ayardan bakılır: sıfırlamadan sonra çalışan servis eski değeri tutmasın
    // (14.12 17:49 kaydı: sıfırlamanın ardından otomatik selfie başlamadı).
    private val safeDefaults: Boolean
        get() {
            if (!sp.contains("safeDefaults")) sp.edit().putBoolean("safeDefaults", sp.all.isEmpty()).apply()
            return sp.getBoolean("safeDefaults", false)
        }
    /** Otomasyon ayarı: yeni kurulumda kapalı, eski kurulumda [old]. */
    private fun auto(k: String, old: Boolean) = !safeMode && sp.getBoolean(k, if (safeDefaults) false else old)

    /** Güvenli mod: açıkken hiçbir otomatik işlem (kabul, arama, mesaj, Adresteyim, WhatsApp, yapay zekâ cevabı) yapılmaz. Ayarlar silinmez. */
    var safeMode: Boolean
        get() = sp.getBoolean("safeMode", false)
        set(v) = sp.edit().putBoolean("safeMode", v).apply()

    /** Martı'nın sürücüye verdiği hat. Yolcu uygulamadan arayınca çağrı bu numaradan gelir. */
    var martiLine: String
        get() = sp.getString("martiLine", Chat.MARTI_LINE) ?: Chat.MARTI_LINE
        set(v) = sp.edit().putString("martiLine", v).apply()

    private fun f(k: String, d: Float) = sp.getFloat(k, d)
    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun putF(k: String, v: Float) = sp.edit().putFloat(k, v).apply()
    private fun putB(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    // --- Kâr eşikleri (NET TL/km: ücret/km − yakıt/km − paket/km) ---
    var minNetPerKm: Float get() = f("minNetPerKm", 15f); set(v) = putF("minNetPerKm", v)
    var goodNetPerKm: Float get() = f("goodNetPerKm", 22f); set(v) = putF("goodNetPerKm", v)
    var maxPickupKm: Float get() = f("maxPickupKm", 4f); set(v) = putF("maxPickupKm", v)

    // --- Yakıt ---
    /** Son alımdan hesaplanan litre fiyatı. */
    var fuelPrice: Float get() = f("fuelPrice", 82.5f); set(v) = putF("fuelPrice", v)
    /** Ortalama tüketim, L/100 km. */
    var consumption: Float get() = f("consumption", 6.2f); set(v) = putF("consumption", v)
    val fuelTlPerKm: Float get() = fuelPrice * consumption / 100f

    var refuelHistory: String
        get() = sp.getString("refuelHistory", "") ?: ""
        set(v) = sp.edit().putString("refuelHistory", v).apply()

    /** Yakıt alımı: litre fiyatını günceller, geçmişe yazar. */
    fun refuel(liters: Float, amountTl: Float) {
        if (liters <= 0f || amountTl <= 0f) return
        fuelPrice = amountTl / liters
        Store.append(context, Store.FUEL, org.json.JSONObject()
            .put("t", System.currentTimeMillis()).put("liters", liters.toDouble())
            .put("amount", amountTl.toDouble()).put("price", fuelPrice.toDouble()))
        val line = "${stamp()} · ${fmt1(liters)} L · ₺${amountTl.toInt()} · ₺${fmt2(fuelPrice)}/L"
        refuelHistory = (line + "\n" + refuelHistory).lines().take(30).joinToString("\n")
    }

    // --- Martı paketi ---
    var pkgAmount: Float get() = f("pkgAmount", 5000f); set(v) = putF("pkgAmount", v)
    var pkgType: String
        get() = sp.getString("pkgType", "haftalık") ?: "haftalık"
        set(v) = sp.edit().putString("pkgType", v).apply()
    /** Haftalık paket başına beklenen km (paket payını km'ye bölmek için). */
    var expectedKmPerWeek: Float get() = f("expectedKmPerWeek", 800f); set(v) = putF("expectedKmPerWeek", v)
    val pkgStart: Long get() = sp.getLong("pkgStart", 0L)
    val pkgNet: Float get() = sp.getFloat("pkgNet", 0f)
    val pkgKm: Float get() = sp.getFloat("pkgKm", 0f)
    val pkgJobs: Int get() = sp.getInt("pkgJobs", 0)
    val pkgDoneAt: Long get() = sp.getLong("pkgDoneAt", 0L)
    val pkgActive: Boolean get() = pkgStart > 0L
    val pkgAmortized: Boolean get() = pkgDoneAt > 0L
    var pkgHistory: String
        get() = sp.getString("pkgHistory", "") ?: ""
        set(v) = sp.edit().putString("pkgHistory", v).apply()

    /** Paket çıkana kadar her km'ye düşen paket payı. */
    val packageTlPerKm: Float
        get() {
            if (!pkgActive || pkgAmortized) return 0f
            // Beklenen km: haftalık pakette haftalık, günlükte günlük, 3 saatlikte günün üçte biri kadar
            val km = when (pkgType) {
                "günlük" -> expectedKmPerWeek / 7f
                "3 saatlik" -> expectedKmPerWeek / 21f
                else -> expectedKmPerWeek
            }
            return if (km > 0f) pkgAmount / km else 0f
        }

    /** [at]: paketin alındığı an (banka harcamasından geliyorsa harcamanın zamanı); [exp]: bağlı harcamanın zamanı. */
    fun startPackage(amount: Float, type: String, at: Long = System.currentTimeMillis(), exp: Long = 0L) {
        if (pkgActive) pkgHistory = (pkgSummary() + "\n" + pkgHistory).lines().take(20).joinToString("\n")
        Store.append(context, Store.PKGS, org.json.JSONObject()
            .put("t", at).put("amount", amount.toDouble()).put("type", type).put("exp", exp))
        sp.edit().putFloat("pkgAmount", amount).putString("pkgType", type)
            .putLong("pkgStart", at)
            .putFloat("pkgNet", 0f).putFloat("pkgKm", 0f).putInt("pkgJobs", 0)
            .putLong("pkgDoneAt", 0L).apply()
    }

    fun pkgSummary(): String {
        if (!pkgActive) return "Paket girilmedi"
        val head = "${stampOf(pkgStart)} ${pkgType} ₺${pkgAmount.toInt()}"
        return if (pkgAmortized) {
            val hrs = (pkgDoneAt - pkgStart) / 3_600_000.0
            val dur = if (hrs < 24) "${fmt1(hrs.toFloat())} saatte" else "${fmt1((hrs / 24).toFloat())} günde"
            "$head · tamamlandı: $dur, ${pkgKm.toInt()} km'de, $pkgJobs işte çıktı"
        } else {
            val pct = (pkgNet / pkgAmount * 100).coerceIn(0f, 100f).toInt()
            "$head · ₺${pkgNet.toInt()} / ₺${pkgAmount.toInt()} (%$pct) · ${pkgKm.toInt()} km · $pkgJobs iş"
        }
    }

    // --- Yolcuyla iletişim (v0.6.5) ---
    private fun str(k: String, d: String) = sp.getString(k, d) ?: d
    private fun putS(k: String, v: String) = sp.edit().putString(k, v).apply()
    /** Kabulde aramak yerine önce Martı sohbetinden yaz; varınca cevap gelmezse ara. */
    var messageFirst: Boolean get() = b("messageFirst", true); set(v) = putB("messageFirst", v)
    /** Yolcu mesajlarını sesli oku. */
    var speakChat: Boolean get() = b("speakChat", true); set(v) = putB("speakChat", v)
    /** "Önce yaz, cevap gelmezse ara" (kabulde ve varışta): mesaja kaç saniye cevap gelmezse aransın. */
    var arriveReplyWaitSec: Float get() = f("arriveReplyWaitSec", 60f); set(v) = putF("arriveReplyWaitSec", v)
    /** Yolcu sohbete numara yazınca WhatsApp'tan konum iste. */
    var whatsappAuto: Boolean get() = auto("whatsappAuto", true); set(v) = putB("whatsappAuto", v)
    var whatsappText: String
        get() = str("whatsappText", "Merhaba, Martı TAG sürücünüzüm. Bulunduğunuz yerin konumunu buradan atar mısınız?")
        set(v) = putS("whatsappText", v)
    /** Vardiya açıkken gelen aramaları yönet (Martı cevapla, rehber SMS+reddet, bilinmeyen reddet). */
    var callGuard: Boolean get() = auto("callGuard", true); set(v) = putB("callGuard", v)
    var busySms: String
        get() = str("busySms", "Şu an araç kullanıyorum, seni sonra arayayım. Acil bir şey varsa mesaj at.")
        set(v) = putS("busySms", v)
    /** Kabulde: 0 sadece ara, 1 mesaj + ara, 2 sadece mesaj, 3 hiçbiri, 4 önce yaz, cevap yoksa ara. */
    var acceptMode: Int get() = if (safeMode) 3 else sp.getInt("acceptMode", if (safeDefaults) 3 else 1); set(v) = sp.edit().putInt("acceptMode", v).apply()
    /** Yaklaşınca (Adresteyim'den sonra): 0 hemen ara, 1 "Adrese geldim" + ara, 2 önce yaz, cevap yoksa ara, 3 aramadan sadece Adresteyim. */
    var arriveMode: Int get() = if (safeMode) 3 else sp.getInt("arriveMode", if (safeDefaults) 3 else 0); set(v) = sp.edit().putInt("arriveMode", v).apply()
    // --- Rota planı ---
    /** Kendi rota planı: ücretli yollardan kaçın, yaka değişiyorsa 15 Temmuz/FSM üzerinden iki aşamalı. */
    /**
     * Kendi rota planı (ücretli yoldan kaçın, köprü seçimi, adrese yedek rota) v0.9.8'de kaldırıldı:
     * Yalnız Martı'nın Yol Tarifi kullanılır. Eski kodlar bu bayrağa baktığı için hep false döner.
     */
    @Suppress("UNUSED_PARAMETER")
    var ownRoute: Boolean get() = false; set(v) {}
    /** Köprü: 0 kısa olan, 1 hep FSM, 2 hep 15 Temmuz. */
    var bridgeChoice: Int get() = sp.getInt("bridgeChoice", 0); set(v) = sp.edit().putInt("bridgeChoice", v).apply()
    // --- Yapay zekâ ---
    var geminiKey: String get() = str("geminiKey", ""); set(v) = putS("geminiKey", v.trim())
    /** Kayıtların yüklendiği gizli GitHub deposu ("kullanıcı/depo") ve sadece o depoya yazabilen anahtar. */
    var uploadRepo: String get() = str("uploadRepo", "sygnhakan-maker/tag-asistan-kayit"); set(v) = putS("uploadRepo", v.trim())
    var uploadToken: String get() = str("uploadToken", ""); set(v) = putS("uploadToken", v.trim())
    var uploadOnShiftEnd: Boolean get() = b("uploadOnShiftEnd", false); set(v) = putB("uploadOnShiftEnd", v)
    var geminiModel: String
        get() = str("geminiModel", "gemini-3.5-flash-lite").let { if (it == "gemini-flash-latest") "gemini-3.5-flash-lite" else it }
        set(v) = putS("geminiModel", v.trim())
    /** Kalıba uymayan yolcu mesajlarına yapay zekâ cevap yazsın. */
    var aiReplies: Boolean get() = auto("aiReplies", true); set(v) = putB("aiReplies", v)

    // --- Ses ---
    var speakOffers: Boolean get() = b("speakOffers", true); set(v) = putB("speakOffers", v)
    var speechRate: Float get() = f("speechRate", 1.4f); set(v) = putF("speechRate", v)
    /** Gizli mod: asistan konuşmaz, bildirim sesi çalar (araçtaki yolcu duymasın). */
    /** Android Auto kart biçimi: 0 = mesaj (WhatsApp gibi), 1 = araç uygulaması kartı, 2 = ikisi birden. */
    var carCardStyle: Int get() = sp.getInt("carCardStyle", 2); set(v) = sp.edit().putInt("carCardStyle", v).apply()
    var discreet: Boolean get() = b("discreet", true); set(v) = putB("discreet", v)

    // --- Ekran ---
    var bubble: Boolean get() = b("bubble", true); set(v) = putB("bubble", v)

    // --- Otomasyon ---
    var openOfferNotification: Boolean get() = b("openOfferNotif", true); set(v) = putB("openOfferNotif", v)
    var autoAccept: Boolean get() = !safeMode && b("autoAccept", false); set(v) = putB("autoAccept", v)
    var autoRoute: Boolean get() = !safeMode && b("autoRoute", false); set(v) = putB("autoRoute", v)
    var autoStartNav: Boolean get() = !safeMode && b("autoStartNav", true); set(v) = putB("autoStartNav", v)
    var bringMartiBack: Boolean get() = b("bringMartiBack", false); set(v) = putB("bringMartiBack", v)
    var autoCall: Boolean get() = b("autoCall", false); set(v) = putB("autoCall", v)
    /** Yolculuk sürerken gelen "sıradaki" işleri de otomatik kabul et. Varsayılan kapalı. */
    var autoAcceptQueued: Boolean get() = !safeMode && b("autoAcceptQueued", false); set(v) = putB("autoAcceptQueued", v)
    /** Otomatik kabulden önce bekleme (sn). Bu sürede perdeye/baloncuğa dokununca iptal. */
    var acceptDelaySec: Float get() = f("acceptDelaySec", 3f); set(v) = putF("acceptDelaySec", v)
    /** Perde modu: vardiya açıkken Martı'nın üstünü sade bir ekranla örter. */
    var cover: Boolean get() = b("cover", true); set(v) = putB("cover", v)
    /** Perde arka plan resmi: dosyanın tam yolu ("" = resim yok, düz zemin). */
    var coverWallpaper: String get() = str("coverWallpaper", ""); set(v) = putS("coverWallpaper", v)
    /** Yolcuya bu kadar metre kala Adresteyim'e otomatik bas. */
    var autoArrive: Boolean get() = auto("autoArrive", true); set(v) = putB("autoArrive", v)
    var arriveMeters: Float get() = f("arriveMeters", 150f); set(v) = putF("arriveMeters", v)
    /** Adresteyim'den sonra yolcuyu ara. */
    var callOnArrive: Boolean get() = b("callOnArrive", true); set(v) = putB("callOnArrive", v)
    /** Kodu sesle al (mikrofon). */
    var voiceCode: Boolean get() = b("voiceCode", true); set(v) = putB("voiceCode", v)
    /** Selfie doğrulamasını perdeden çık(ma)dan yap: kamera penceresi + otomatik çekim. */
    var autoSelfie: Boolean get() = auto("autoSelfie", true); set(v) = putB("autoSelfie", v)
    /** Araç fotoğrafını da perdeden çek: arka kamera açılır, sen "Çek"e basınca çekilir, Kullan/Yolculuğa Hazırım kendiliğinden. */
    var autoCarPhoto: Boolean get() = auto("autoCarPhoto", true); set(v) = putB("autoCarPhoto", v)
    /** Martı'nın araç fotoğrafı istediği son zaman (2 günde bir hatırlatma için). */
    var lastCarPhotoAt: Long
        get() = sp.getLong("lastCarPhotoAt", 0L)
        set(v) = sp.edit().putLong("lastCarPhotoAt", v).apply()
    /** Martı'nın Yol Tarifi bağlantısı Co-Pilot'a geldi mi (varsayılan seçilmiş mi). */
    var linkSeen: Boolean get() = b("linkSeen", false); set(v) = putB("linkSeen", v)
    /** Martı'dan başlayan yolcu aramalarını telefon hoparlörüne al (Android Auto yerine). */
    var callOnSpeaker: Boolean get() = b("callOnSpeaker", true); set(v) = putB("callOnSpeaker", v)
    /** Arama sesi: 0 = telefon hoparlörü, 1 = Bluetooth (kulaklık / araç), 2 = dokunma (telefon ne seçerse, Android Auto). */
    var callRoute: Int
        get() = sp.getInt("callRoute", if (callOnSpeaker) 0 else 2)
        set(v) { sp.edit().putInt("callRoute", v).apply(); callOnSpeaker = v == 0 }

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

    /**
     * Martı'nın paket adı. Martı ekranı ilk görüldüğünde kaydedilir; yeni kurulumda henüz
     * görülmemişken de Martı açılabilsin diye bilinen ad varsayılır.
     */
    var martiPackage: String
        get() = sp.getString("martiPackage", "").orEmpty().ifBlank { MARTI_DEFAULT_PACKAGE }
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

    /** İşi kaydeder. Martı paketi bu işle çıktıysa true döner. */
    fun addJob(passengerTl: Double, bonusTl: Double, km: Double): Boolean {
        var justAmortized = false
        if (pkgActive && !pkgAmortized) {
            val net = (passengerTl + bonusTl - km * fuelTlPerKm).toFloat()
            val newNet = pkgNet + net
            val e = sp.edit().putFloat("pkgNet", newNet)
                .putFloat("pkgKm", pkgKm + km.toFloat()).putInt("pkgJobs", pkgJobs + 1)
            if (newNet >= pkgAmount) { e.putLong("pkgDoneAt", System.currentTimeMillis()); justAmortized = true }
            e.apply()
        }
        rollDay()
        sp.edit()
            .putInt("dayJobs", sp.getInt("dayJobs", 0) + 1)
            .putFloat("dayGross", sp.getFloat("dayGross", 0f) + passengerTl.toFloat())
            .putFloat("dayBonus", sp.getFloat("dayBonus", 0f) + bonusTl.toFloat())
            .putFloat("dayKm", sp.getFloat("dayKm", 0f) + km.toFloat())
            .apply()
        return justAmortized
    }

    private fun stamp() = SimpleDateFormat("dd.MM HH:mm", Locale("tr", "TR")).format(Date())
    private fun stampOf(t: Long) = SimpleDateFormat("dd.MM HH:mm", Locale("tr", "TR")).format(Date(t))
    private fun fmt1(v: Float) = String.format(Locale("tr", "TR"), "%.1f", v)
    private fun fmt2(v: Float) = String.format(Locale("tr", "TR"), "%.2f", v)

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
