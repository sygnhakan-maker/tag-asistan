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

    // --- Enpara hesap defteri (v0.9.85) ([Ledger])
    /** Sürücünün elle yazdığı (ya da bildirimdeki bakiyeye çekilen) bakiye tabanı. */
    var balanceBase: Double
        get() = sp.getString("balanceBase", null)?.toDoubleOrNull() ?: 0.0
        set(v) = sp.edit().putString("balanceBase", v.toString()).apply()
    /** Tabanın geçerli olduğu an: bundan sonraki hareketler bakiyeye işler. 0 = bakiye hiç girilmedi. */
    var balanceAt: Long
        get() = sp.getLong("balanceAt", 0L)
        set(v) = sp.edit().putLong("balanceAt", v).apply()

    /** Eski banka kayıtları deftere bir kez alındı mı ([Ledger] ilk açılış). */
    var ledgerImported: Boolean
        get() = sp.getBoolean("ledgerImported", false)
        set(v) = sp.edit().putBoolean("ledgerImported", v).apply()

    // --- Durak modu (v0.9.87) ([Durak], [DurakStore])
    /**
     * Çalışma modu: true = Durak (kâtip WhatsApp'tan iş atar), false = Martı. Durak modunda Martı otomasyonu (kabul,
     * rota, Martı'yı öne alma, perde) hiç çalışmaz; kazanç, gider, defter, portföy ve acil ortaktır. Modlar karışmaz.
     */
    var durakMode: Boolean
        get() = sp.getBoolean("durakMode", false)
        set(v) = sp.edit().putBoolean("durakMode", v).apply()
    /** Kayıtlı kâtipler ([Durak.encodeDispatchers]). */
    var durakDispatchers: String
        get() = sp.getString("durakDispatchers", "") ?: ""
        set(v) = sp.edit().putString("durakDispatchers", v).apply()
    /** Durağın adı ("Turkuaz Taksi"): yolcuya ilk mesajda geçer, iş mesajının sonundaki imza olarak da atılır. */
    var durakStand: String
        get() = sp.getString("durakStand", "") ?: ""
        set(v) = sp.edit().putString("durakStand", v.trim()).apply()
    /** Sürücünün yolcuya söylediği adı ("Hakan"). */
    var durakDriver: String
        get() = sp.getString("durakDriver", "") ?: ""
        set(v) = sp.edit().putString("durakDriver", v.trim()).apply()
    /** Kâtip iş atınca otomatik "Tamamdır" (güvenli modda çalışmaz). */
    var durakAutoAck: Boolean
        get() = !safeMode && sp.getBoolean("durakAutoAck", true)
        set(v) = sp.edit().putBoolean("durakAutoAck", v).apply()
    /** Kâtibe giden onay yazısı. */
    var durakAckText: String
        get() = (sp.getString("durakAckText", Durak.DEFAULT_ACK) ?: "").ifBlank { Durak.DEFAULT_ACK }
        set(v) = sp.edit().putString("durakAckText", v.trim()).apply()
    /** Yolcuya ilk mesajın kalıbı ({hitap}, {durak}, {ad} yer tutucuları; [Durak.firstMessage]). */
    var durakFirstMsg: String
        get() = (sp.getString("durakFirstMsg", Durak.DEFAULT_FIRST) ?: "").ifBlank { Durak.DEFAULT_FIRST }
        set(v) = sp.edit().putString("durakFirstMsg", v.trim()).apply()
    /** Varışa bu kadar dakika kala kâtibe "boş" yazılır (3. aşamada kullanılır; ayarı şimdiden saklanır). */
    /** v0.9.88: durak modunda sürücü günü başlatınca kâtibe yerini yazıp "boşum" der. safeMode'da kapalı. */
    var durakStartFree: Boolean
        get() = !safeMode && sp.getBoolean("durakStartFree", true)
        set(v) = sp.edit().putBoolean("durakStartFree", v).apply()
    /** v0.9.88: kâtibe giden boş bildiriminin kalıbı ({yer} yer tutucusu; [Durak.freeMessage]). */
    var durakFreeText: String
        get() = (sp.getString("durakFreeText", Durak.DEFAULT_FREE) ?: "").ifBlank { Durak.DEFAULT_FREE }
        set(v) = sp.edit().putString("durakFreeText", v.trim()).apply()
    /** v0.9.88: son boş bildiriminin anı (0: hiç) ve gidip gitmediği; Durak ekranı gösterir. */
    var durakFreeAt: Long
        get() = sp.getLong("durakFreeAt", 0L)
        set(v) = sp.edit().putLong("durakFreeAt", v).apply()
    var durakFreeOk: Boolean
        get() = sp.getBoolean("durakFreeOk", false)
        set(v) = sp.edit().putBoolean("durakFreeOk", v).apply()
    /** 18.12 kaydı: kâtip numarası → bildirimlerinin geldiği WhatsApp paketi ([Durak.putDispatcherPkg]). */
    var durakDispatcherPkgs: String
        get() = sp.getString("durakDispatcherPkgs", "") ?: ""
        set(v) = sp.edit().putString("durakDispatcherPkgs", v).apply()

    var durakFreeMin: Int
        get() = sp.getInt("durakFreeMin", 5).coerceIn(1, 30)
        set(v) = sp.edit().putInt("durakFreeMin", v.coerceIn(1, 30)).apply()
    /** Yolcuya gönderilen IBAN ve hesap sahibi. */
    var durakIban: String
        get() = sp.getString("durakIban", "") ?: ""
        set(v) = sp.edit().putString("durakIban", Durak.formatIban(v)).apply()
    var durakIbanName: String
        get() = sp.getString("durakIbanName", "") ?: ""
        set(v) = sp.edit().putString("durakIbanName", v.trim()).apply()
    /** Durak yolcularının adları ([Durak.encodeNames]): numara → ad / rehberdeki ad. */
    var durakNames: String
        get() = sp.getString("durakNames", "") ?: ""
        set(v) = sp.edit().putString("durakNames", v).apply()
    /** Kâtipten gelen son iş dışı mesajlar ([Durak.encodeNotes]); yalnız telefonda, kayda yazılmaz. */
    var durakNotes: String
        get() = sp.getString("durakNotes", "") ?: ""
        set(v) = sp.edit().putString("durakNotes", v).apply()

    // --- Abone portföyü (v0.9.81)
    /** Sürücünün WhatsApp numarası (yalnız rakam, ülke koduyla); QR kod bununla üretilir. Boş = girilmedi. */
    var waNumber: String
        get() = sp.getString("waNumber", "") ?: ""
        set(v) = sp.edit().putString("waNumber", v).apply()
    /** QR okutulunca müşterinin WhatsApp'ında hazır gelen ilk mesaj. */
    var qrGreeting: String
        get() = sp.getString("qrGreeting", Portfolio.DEFAULT_GREETING) ?: Portfolio.DEFAULT_GREETING
        set(v) = sp.edit().putString("qrGreeting", v).apply()
    /** Portföye eklenen abone rehbere (Google hesabına) da yazılsın. */
    var portfolioToContacts: Boolean
        get() = sp.getBoolean("portfolioToContacts", true)
        set(v) = sp.edit().putBoolean("portfolioToContacts", v).apply()
    /** Aboneler ([Portfolio.encode]). */
    var portfolioData: String
        get() = sp.getString("portfolioData", "") ?: ""
        set(v) = sp.edit().putString("portfolioData", v).apply()
    /** Rehberde olmayıp WhatsApp'tan yazan numaralar ([Portfolio.encodePending]). */
    var portfolioPending: String
        get() = sp.getString("portfolioPending", "") ?: ""
        set(v) = sp.edit().putString("portfolioPending", v).apply()

    // --- Abonelere otomatik cevap (v0.9.82)
    /** Portföydeki abonenin WhatsApp mesajına otomatik cevap. Varsayılan kapalı; güvenli modda çalışmaz. */
    var subAutoReply: Boolean
        get() = !safeMode && sp.getBoolean("subAutoReply", false)
        set(v) = sp.edit().putBoolean("subAutoReply", v).apply()
    /** Abone işi onaylanınca Martı Meşgul'e alınsın (yolcun varsa Martı işi bitince). Güvenli modda çalışmaz. */
    var subBusyOnConfirm: Boolean
        get() = !safeMode && sp.getBoolean("subBusyOnConfirm", true)
        set(v) = sp.edit().putBoolean("subBusyOnConfirm", v).apply()
    /** Martı'yı abone işi için asistan Meşgul'e aldı (iş bitince Müsait'e geri alınır). */
    var subBusySet: Boolean
        get() = sp.getBoolean("subBusySet", false)
        set(v) = sp.edit().putBoolean("subBusySet", v).apply()
    /** Abone tarifesi (TL): açılış, km başı, en az ücret. Km başı 0 ise cevaplarda ücret yazılmaz. */
    var tariffBase: Float get() = sp.getFloat("tariffBase", 0f); set(v) = sp.edit().putFloat("tariffBase", v).apply()
    var tariffPerKm: Float get() = sp.getFloat("tariffPerKm", 0f); set(v) = sp.edit().putFloat("tariffPerKm", v).apply()
    var tariffMin: Float get() = sp.getFloat("tariffMin", 0f); set(v) = sp.edit().putFloat("tariffMin", v).apply()
    /** Aboneye varış bu dakikadan uzunsa "uzaktayım, beklerseniz gelirim" denir. */
    var subFarMin: Float get() = sp.getFloat("subFarMin", 20f); set(v) = sp.edit().putFloat("subFarMin", v).apply()
    val subTariff get() = SubReply.Tariff(tariffBase.toDouble(), tariffPerKm.toDouble(), tariffMin.toDouble(), farMin = subFarMin.toInt())
    /** Abonenin onayladığı iş ([SubReply.encodeJob]); boş = yok. */
    var subJob: String
        get() = sp.getString("subJob", "") ?: ""
        set(v) = sp.edit().putString("subJob", v).apply()
    /** 18.12 kaydı: abone konuşmalarının adımı ([SubReply.encodeTalks]); servis yeniden başlayınca geri yüklenir. */
    var subTalks: String
        get() = sp.getString("subTalks", "") ?: ""
        set(v) = sp.edit().putString("subTalks", v).apply()

    /** Martı'nın sürücüye verdiği hat. Yolcu uygulamadan arayınca çağrı bu numaradan gelir. */
    var martiLine: String
        get() = sp.getString("martiLine", Chat.MARTI_LINE) ?: Chat.MARTI_LINE
        set(v) = sp.edit().putString("martiLine", v).apply()

    // --- Hızlı temizlik (v0.9.43)
    /** Baloncuğa / perdedeki saate üç dokunuşla hızlı temizlik. Sürücünün isteğiyle varsayılan AÇIK. */
    var quickClean: Boolean
        get() = sp.getBoolean("quickClean", true)
        set(v) = sp.edit().putBoolean("quickClean", v).apply()
    /**
     * Uyku (temizlik modu): tam temizliğin başında yazılır, her vardiya başlangıcında silinir. Kalıcıdır: servis ya da
     * süreç yeniden başlasa da asistan Martı'yı öne almaz, konuşmaz, araç kartı göndermez. commit(): süreç hemen
     * ölse de yazılmış olsun.
     */
    var sleeping: Boolean
        get() = sp.getBoolean("sleeping", false)
        set(v) { sp.edit().putBoolean("sleeping", v).commit() }
    /** Süren tam temizliğin başladığı an (0 = temizlik sürmüyor). Servis yeniden başlarsa yarım kalan temizlik buradan anlaşılır. */
    var cleanRunningAt: Long
        get() = sp.getLong("cleanRunningAt", 0L)
        set(v) { sp.edit().putLong("cleanRunningAt", v).commit() }

    // 17.12 kaydı (21:46, güncelleme): Martı durumu ve son görülme anları servis yeniden başlayınca sıfırlanıyordu;
    // telefona yazılır, [ServiceMemory] ile geri yüklenir
    var memAvailable: Int get() = sp.getInt("memAvailable", -1); set(v) { sp.edit().putInt("memAvailable", v).apply() }
    var memAvailableAt: Long get() = sp.getLong("memAvailableAt", 0L); set(v) { sp.edit().putLong("memAvailableAt", v).apply() }
    var memMartiAt: Long get() = sp.getLong("memMartiAt", 0L); set(v) { sp.edit().putLong("memMartiAt", v).apply() }
    var memMapsNavAt: Long get() = sp.getLong("memMapsNavAt", 0L); set(v) { sp.edit().putLong("memMapsNavAt", v).apply() }

    private fun f(k: String, d: Float) = sp.getFloat(k, d)
    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun putF(k: String, v: Float) = sp.edit().putFloat(k, v).apply()
    private fun putB(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    // --- Kâr eşikleri (NET TL/km: ücret/km − yakıt/km − paket/km) ---
    var minNetPerKm: Float get() = f("minNetPerKm", 15f); set(v) = putF("minNetPerKm", v)
    var goodNetPerKm: Float get() = f("goodNetPerKm", 22f); set(v) = putF("goodNetPerKm", v)
    var maxPickupKm: Float get() = f("maxPickupKm", 4f); set(v) = putF("maxPickupKm", v)

    // --- GPS'ten öğrenilen km düzeltmesi ([GpsLearn]) ---
    /** Açıkken teklif km'si, geçmiş işlerde GPS'in ölçtüğü gerçek km oranıyla düzeltilir. */
    var kmCorrection: Boolean get() = b("kmCorrection", true); set(v) = putB("kmCorrection", v)
    /** Ayardan bağımsız, son hesaplanan oranlar (Raporlar'da gösterilir). */
    val kmFactorsLearned: GpsLearn.Factors
        get() = GpsLearn.Factors(f("kmFactorPickup", 1f).toDouble(), f("kmFactorTrip", 1f).toDouble(), sp.getInt("kmFactorN", 0))
    /** Teklif değerlendirmesinde kullanılan oranlar: ayar kapalıysa ya da yeterli iş yoksa 1. */
    val kmFactors: GpsLearn.Factors
        get() = if (kmCorrection) kmFactorsLearned else GpsLearn.Factors.NONE
    fun saveKmFactors(fs: GpsLearn.Factors) = sp.edit()
        .putFloat("kmFactorPickup", fs.pickup.toFloat()).putFloat("kmFactorTrip", fs.trip.toFloat())
        .putInt("kmFactorN", fs.n).apply()

    // --- Günlük hedef ---
    /** Günlük net hedef (TL). 0: son 4 haftanın çalışılan gün ortalamasından otomatik. */
    var dailyTarget: Float get() = f("dailyTarget", 0f); set(v) = putF("dailyTarget", v)
    /** Otomatik hedefin son hesaplanan değeri. */
    var autoDailyTarget: Float get() = f("autoDailyTarget", 0f); set(v) = putF("autoDailyTarget", v)
    /** Kullanılan hedef: elle verilmişse o, yoksa otomatik; ikisi de yoksa 0 (gösterilmez). */
    val effectiveDailyTarget: Float get() = if (dailyTarget > 0f) dailyTarget else autoDailyTarget

    // --- Yakıt ---
    /** Son alımdan hesaplanan litre fiyatı. */
    var fuelPrice: Float get() = f("fuelPrice", 82.5f); set(v) = putF("fuelPrice", v)
    /** Ortalama tüketim, L/100 km. */
    var consumption: Float get() = f("consumption", 6.2f); set(v) = putF("consumption", v)
    val fuelTlPerKm: Float get() = fuelPrice * consumption / 100f
    /** Kazanç tablosunun yakıt hesabı: şimdiki litre fiyatı ve tüketim ([Earnings]). */
    val fuel: Earnings.Fuel get() = Earnings.Fuel(fuelPrice.toDouble(), consumption.toDouble())

    var refuelHistory: String
        get() = sp.getString("refuelHistory", "") ?: ""
        set(v) = sp.edit().putString("refuelHistory", v).apply()

    /**
     * Yakıt alımı: geçmişe yazar, litre fiyatını günceller. Çıkan fiyat olağan değilse ([Earnings.priceOk]) alım yine
     * yazıldığı gibi kaydedilir ama litre fiyatı eskisi kalır (kapanan vardiyalar fiyatı kalıcı saklar).
     * Fiyat ayar olduysa true döner.
     */
    fun refuel(liters: Float, amountTl: Float): Boolean {
        if (liters <= 0f || amountTl <= 0f) return false
        val price = amountTl / liters
        val ok = Earnings.priceOk(price.toDouble())
        if (ok) fuelPrice = price
        val rec = org.json.JSONObject()
            .put("t", System.currentTimeMillis()).put("liters", liters.toDouble())
            .put("amount", amountTl.toDouble()).put("price", price.toDouble())
        if (!ok) rec.put("priceKept", fuelPrice.toDouble())
        Store.append(context, Store.FUEL, rec)
        val line = "${stamp()} · ${fmt1(liters)} L · ₺${amountTl.toInt()} · ₺${fmt2(price)}/L" +
            (if (ok) "" else " (olağan değil, fiyat değişmedi)")
        refuelHistory = (line + "\n" + refuelHistory).lines().take(30).joinToString("\n")
        return ok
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
    /** Yolcu mesajlarını sesli oku. */
    var speakChat: Boolean get() = b("speakChat", true); set(v) = putB("speakChat", v)
    /** Kabulde ve yaklaşınca: mesaja kaç saniye cevap gelmezse aransın. */
    var arriveReplyWaitSec: Float get() = f("arriveReplyWaitSec", 60f); set(v) = putF("arriveReplyWaitSec", v)
    /** Vardiya açıkken gelen aramaları yönet (Martı cevapla, rehber SMS+reddet, bilinmeyen reddet). */
    var callGuard: Boolean get() = auto("callGuard", true); set(v) = putB("callGuard", v)
    var busySms: String
        get() = str("busySms", "Şu an araç kullanıyorum, seni sonra arayayım. Acil bir şey varsa mesaj at.")
        set(v) = putS("busySms", v)
    /**
     * Rota alındıktan sonra yolcuyla ilk temas: [ACCEPT_MSG] mesaj at, cevap gelmezse ara · [ACCEPT_CALL] sadece ara ·
     * [ACCEPT_NONE] hiçbiri. (v0.9.25: eski "mesaj + hemen ara" ve "sadece mesaj" seçenekleri mesaj → cevap yoksa ara oldu.)
     */
    var acceptMode: Int
        get() = if (safeMode) ACCEPT_NONE else when (sp.getInt("acceptMode", if (safeDefaults) ACCEPT_NONE else ACCEPT_MSG)) {
            ACCEPT_CALL -> ACCEPT_CALL
            ACCEPT_NONE -> ACCEPT_NONE
            else -> ACCEPT_MSG
        }
        set(v) = sp.edit().putInt("acceptMode", v).apply()
    // --- Yapay zekâ ---
    /** Araç bilgisi: yolcu "araç ne, plaka ne" diye sorarsa cevapta kullanılır. Boşsa araç bilgisi yazılmaz. */
    var carModel: String get() = str("carModel", ""); set(v) = putS("carModel", v.trim())
    var carColor: String get() = str("carColor", ""); set(v) = putS("carColor", v.trim())
    var carPlate: String get() = str("carPlate", ""); set(v) = putS("carPlate", v.trim().uppercase())
    /** "Beyaz Fiat Egea, plaka 34 ABC 123" (girilen alanlardan); hiçbiri yoksa boş. */
    val carInfo: String get() = listOf(listOf(carColor, carModel).filter { it.isNotBlank() }.joinToString(" "),
        carPlate.takeIf { it.isNotBlank() }?.let { "plaka $it" } ?: "").filter { it.isNotBlank() }.joinToString(", ")
    var geminiKey: String get() = str("geminiKey", ""); set(v) = putS("geminiKey", v.trim())
    /** Kayıtların yüklendiği gizli GitHub deposu ("kullanıcı/depo") ve sadece o depoya yazabilen anahtar. */
    var uploadRepo: String get() = str("uploadRepo", "sygnhakan-maker/tag-asistan-kayit"); set(v) = putS("uploadRepo", v.trim())
    var uploadToken: String get() = str("uploadToken", ""); set(v) = putS("uploadToken", v.trim())
    var uploadOnShiftEnd: Boolean get() = b("uploadOnShiftEnd", false); set(v) = putB("uploadOnShiftEnd", v)
    /** Geliştirici modu: vardiya açıkken 30 dk'da bir kayıt yüklenir, kayıt tutucu ayrıntı yazar ([DevMode]). */
    var devMode: Boolean get() = b("devMode", false); set(v) { putB("devMode", v); Recorder.verbose = v }
    /** Son başarılı geliştirici yüklemesinin zamanı (ms, 0: hiç). */
    var lastDevUpload: Long get() = sp.getLong("lastDevUpload", 0L); set(v) = sp.edit().putLong("lastDevUpload", v).apply()
    /** Yapay zekâ denetçisi ([Supervisor]): tanınmayan pencerede Gemini'ye güvenli bir eylem sorar. */
    var supervisor: Boolean get() = b("supervisor", true); set(v) = putB("supervisor", v)
    /** Bildirimi gösterilmiş en yeni sürüm kodu ([UpdateWatch]): aynı sürüm için bir daha bildirim çıkmaz. */
    var notifiedUpdateCode: Int get() = sp.getInt("notifiedUpdateCode", 0); set(v) = sp.edit().putInt("notifiedUpdateCode", v).apply()
    var geminiModel: String
        get() = str("geminiModel", "gemini-3.5-flash-lite").let { if (it == "gemini-flash-latest") "gemini-3.5-flash-lite" else it }
        set(v) = putS("geminiModel", v.trim())
    /** Kalıba uymayan yolcu mesajlarına yapay zekâ cevap yazsın. */
    var aiReplies: Boolean get() = auto("aiReplies", true); set(v) = putB("aiReplies", v)

    // --- Ses ---
    var speakOffers: Boolean get() = b("speakOffers", true); set(v) = putB("speakOffers", v)
    var speechRate: Float get() = f("speechRate", 1.4f); set(v) = putF("speechRate", v)
    /** Sessiz mod (kayıtlarda v0.9.85'e dek "Gizli mod" diye geçti; perdenin Gizli moduyla karışmasın): asistan konuşmaz, bildirim sesi çalar. */
    /** Android Auto kart biçimi: 0 = mesaj (WhatsApp gibi), 1 = araç uygulaması kartı, 2 = ikisi birden. */
    var discreet: Boolean get() = b("discreet", true); set(v) = putB("discreet", v)

    // --- Ekran ---
    var bubble: Boolean get() = b("bubble", true); set(v) = putB("bubble", v)
    /** v0.9.52 baloncuk teması ([BubbleSkin.Theme.key]): karbon, metal, cam, asfalt, duz. */
    var bubbleTheme: String get() = str("bubbleTheme", "karbon"); set(v) = putS("bubbleTheme", v)
    /** v0.9.52 perde görünümü: "karisim" (v0.9.53 varsayılan), "klasik" (ayrıntılı) ya da "gizli" (kilit ekranı gibi; bildirim ve araç görünümlü).
     *  v0.9.85: yalnız perdedeki Gizle / Göster düğmesi ve Ayarlar'daki seçici yazar; perde kendi kendine değiştirmez. */
    var coverStyle: String get() = str("coverStyle", "karisim"); set(v) = putS("coverStyle", v)
    /** v0.9.62'den kalan eski ayar; v0.9.85'ten beri okunmuyor (Göster hep Normal'e döner). */
    var coverStylePrev: String get() = str("coverStylePrev", ""); set(v) = putS("coverStylePrev", v)

    /**
     * v0.9.69 (bir kez): normal perde yeni cam tasarıma (Karışım) alınır. 17.12 kaydı (20:42): görünüm "Ayrıntılı"da
     * kalmıştı, v0.9.67'nin yeni perdesi kurulsa da görünmüyordu. Gizlilikten dönülecek görünüm de Karışım olur.
     * Değişiklik yapıldıysa true.
     */
    fun migrateCoverStyle(): Boolean {
        // v0.9.72: perdede yalnız iki mod var (Normal / Gizli); "Ayrıntılı" seçeneği kaldırıldı, her açılışta bakılır
        var changed = false
        if (coverStyle == "klasik") { coverStyle = "karisim"; changed = true }
        if (coverStylePrev == "klasik") { coverStylePrev = "karisim"; changed = true }
        return changed
    }
    /** Gizlilikte görünen araçlar: Portföy = günün neti, Adımlar = hedef, Antrenman = yolculuk. */
    var privPortfolio: Boolean get() = b("privPortfolio", true); set(v) = putB("privPortfolio", v)
    var privSteps: Boolean get() = b("privSteps", true); set(v) = putB("privSteps", v)
    var privWorkout: Boolean get() = b("privWorkout", true); set(v) = putB("privWorkout", v)

    // --- Otomasyon ---
    var openOfferNotification: Boolean get() = b("openOfferNotif", true); set(v) = putB("openOfferNotif", v)
    // 18.12 kaydı: Müsait ve boştayken Martı arkada kalırsa öne alınır ([BackOffer]); süre saniye
    var bgBring: Boolean get() = b("bgBring", true); set(v) = putB("bgBring", v)
    var bgBringSec: Int
        get() = sp.getInt("bgBringSec", BackOffer.DEFAULT_SEC).coerceIn(BackOffer.MIN_SEC, BackOffer.MAX_SEC)
        set(v) { sp.edit().putInt("bgBringSec", v.coerceIn(BackOffer.MIN_SEC, BackOffer.MAX_SEC)).apply() }
    var autoAccept: Boolean get() = !safeMode && b("autoAccept", false); set(v) = putB("autoAccept", v)
    var autoRoute: Boolean get() = !safeMode && b("autoRoute", false); set(v) = putB("autoRoute", v)
    /** Yolculuk sürerken gelen "sıradaki" işleri de otomatik kabul et. Varsayılan kapalı. */
    var autoAcceptQueued: Boolean get() = !safeMode && b("autoAcceptQueued", false); set(v) = putB("autoAcceptQueued", v)
    /** Otomatik kabulden önce bekleme (sn). Bu sürede iş kartında Reddet'e basınca iptal. */
    var acceptDelaySec: Float get() = f("acceptDelaySec", 3f); set(v) = putF("acceptDelaySec", v)
    // --- Otomatik kabul kuralları ([AutoAccept]); yolcu uzaklığı sınırı [maxPickupKm] ---
    var autoGood: Boolean get() = b("autoGood", true); set(v) = putB("autoGood", v)
    var autoOk: Boolean get() = b("autoOk", false); set(v) = putB("autoOk", v)
    var autoMinTripKm: Float get() = f("autoMinTripKm", 0f); set(v) = putF("autoMinTripKm", v)
    var autoMaxTripKm: Float get() = f("autoMaxTripKm", 0f); set(v) = putF("autoMaxTripKm", v)
    var autoMaxTotalKm: Float get() = f("autoMaxTotalKm", 0f); set(v) = putF("autoMaxTotalKm", v)
    var autoMinFare: Float get() = f("autoMinFare", 0f); set(v) = putF("autoMinFare", v)
    var autoMinNetTl: Float get() = f("autoMinNetTl", 0f); set(v) = putF("autoMinNetTl", v)
    var autoMinNetPerKm: Float get() = f("autoMinNetPerKm", 0f); set(v) = putF("autoMinNetPerKm", v)
    // --- Otomatik reddet ([AutoReject]) ve Martı'dan okunan Çağrı Kabul Oranı ([AcceptRate]) ---
    /**
     * 17.12 kaydı: zarar işte Martı'nın reddet (X) düğmesine basılsın. Varsayılan KAPALI, güvenli modda kapalı.
     * Oran eşiğin ([autoRejectMinRate]) altındaysa, okunamadıysa ya da eskiyse basılmaz.
     */
    var autoReject: Boolean get() = !safeMode && b("autoReject", false); set(v) = putB("autoReject", v)
    /** Otomatik ret için Çağrı Kabul Oranı en az (%; 0..100). */
    var autoRejectMinRate: Int
        get() = sp.getInt("autoRejectMinRate", 75).coerceIn(0, 100)
        set(v) = sp.edit().putInt("autoRejectMinRate", v.coerceIn(0, 100)).apply()
    /** Martı ekranından en son okunan Çağrı Kabul Oranı (−1 = bilinmiyor) ve okunduğu an. */
    var martiAcceptRate: Int get() = sp.getInt("martiAcceptRate", -1); set(v) = sp.edit().putInt("martiAcceptRate", v).apply()
    var martiAcceptRateAt: Long get() = sp.getLong("martiAcceptRateAt", 0L); set(v) = sp.edit().putLong("martiAcceptRateAt", v).apply()
    /** Son okumadan beri asistanın gördüğü kabul edilmeyen teklif / yaptığı otomatik ret sayısı (yeni okumada sıfırlanır). */
    var missedSinceRate: Int get() = sp.getInt("missedSinceRate", 0); set(v) = sp.edit().putInt("missedSinceRate", v).apply()
    var rejectsSinceRate: Int get() = sp.getInt("rejectsSinceRate", 0); set(v) = sp.edit().putInt("rejectsSinceRate", v).apply()
    val autoRules: AutoAccept.Rules
        get() = AutoAccept.Rules(
            good = autoGood, ok = autoOk, maxPickupKm = maxPickupKm.toDouble(),
            minTripKm = autoMinTripKm.toDouble(), maxTripKm = autoMaxTripKm.toDouble(), maxTotalKm = autoMaxTotalKm.toDouble(),
            minFare = autoMinFare.toDouble(), minNetTl = autoMinNetTl.toDouble(), minNetPerKm = autoMinNetPerKm.toDouble(),
            queued = autoAcceptQueued,
        )
    /** İş kartının yapıştığı kenar (true = sol) ve dikey yeri (px, ekranın üstünden). */
    var cardLeft: Boolean get() = b("cardLeft", false); set(v) = putB("cardLeft", v)
    var cardY: Int get() = sp.getInt("cardY", -1); set(v) = sp.edit().putInt("cardY", v).apply()
    /** Perde modu: vardiya açıkken Martı'nın üstünü sade bir ekranla örter. */
    var cover: Boolean get() = b("cover", true); set(v) = putB("cover", v)
    /** Perde arka plan resmi: dosyanın tam yolu ("" = resim yok, düz zemin). */
    var coverWallpaper: String get() = str("coverWallpaper", ""); set(v) = putS("coverWallpaper", v)
    /** v0.9.85 hazır perde arka planı ([CoverTheme.Theme.key]); zemin ve vurgu rengi buradan gelir. */
    var coverTheme: String get() = str("coverTheme", CoverTheme.DEFAULT); set(v) = putS("coverTheme", v)
    /** v0.9.85: zemin sürücünün kendi resmi mi (true ve dosya varsa resim; hazır tema seçilince kapanır, dosya durur). */
    var coverPhoto: Boolean get() = b("coverPhoto", true); set(v) = putB("coverPhoto", v)
    /** Yolcuya bu kadar metre kala Adresteyim'e otomatik bas. */
    var autoArrive: Boolean get() = auto("autoArrive", true); set(v) = putB("autoArrive", v)
    var arriveMeters: Float get() = f("arriveMeters", 150f); set(v) = putF("arriveMeters", v)
    /** Kodu sesle al (mikrofon). */
    var voiceCode: Boolean get() = b("voiceCode", true); set(v) = putB("voiceCode", v)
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

    // 18.12 kaydı (v0.9.79 taraması): günlük sayaç (dayJobs, dayGross, dayBonus, dayKm) yazılıyor ama hiçbir yerde
    // okunmuyordu, üstelik takvim gününe göre sıfırlanıyordu. Kaldırıldı; günün hesabı tek yerdedir ([Finance]).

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
        return justAmortized
    }

    private fun stamp() = SimpleDateFormat("dd.MM HH:mm", Locale("tr", "TR")).format(Date())
    private fun stampOf(t: Long) = SimpleDateFormat("dd.MM HH:mm", Locale("tr", "TR")).format(Date(t))
    private fun fmt1(v: Float) = String.format(Locale("tr", "TR"), "%.1f", v)
    private fun fmt2(v: Float) = String.format(Locale("tr", "TR"), "%.2f", v)

    companion object {
        /** [acceptMode] değerleri (eski sürümlerin kayıtlı sayılarıyla uyumlu). */
        const val ACCEPT_CALL = 0
        const val ACCEPT_NONE = 3
        const val ACCEPT_MSG = 4
    }
}
