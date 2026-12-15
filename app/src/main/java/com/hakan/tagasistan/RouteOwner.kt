package com.hakan.tagasistan

/**
 * "Rota sende": sürücü navigasyonu kendi eline aldıysa asistanın otomatik adımları (yaklaşma mesajı, Adresteyim, arama,
 * Haritalar'ı öne alma, rotayı yeniden alma) bekler. Android'e bağlı değil; saat parametredir. Bacak (alış / varış /
 * durak) değişince sıfırlanır.
 *
 * 15.12 03:06–03:10 kaydı: köprü kapalıydı. Sürücü asistanın navigasyonunu kapattı (03:06:33), yolcuyu kendi aradı,
 * Haritalar'da başka bir hedef aradı (03:09:08) ve oraya navigasyon başlattı (03:09:51). Asistan bunların hiçbirini
 * anlamadı: arama ekranını varış sandı, 4,5 km uzaktayken yolcuya "150 metre kaldı" yazdı, Adresteyim'i denedi, yolcuyu
 * aradı, Haritalar'ı ve Martı'yı sürücünün elinden iki kez aldı.
 *
 * Navigasyon ekranı hedefi yazmaz ("Hedef, X" yalnız önizlemede görünür); o yüzden hedef değişikliği yalnız önizlemeden
 * ve arama ekranından anlaşılır. Kural tek yönlüdür: şüphede asistan bekler.
 */
class RouteOwner {
    enum class Change { NONE, ENTER, LEAVE }

    /** Rota sürücüde mi? */
    var manual = false; private set
    /** Neden sürücüye geçti / neden geri alındı (kayıt için). */
    var why = ""; private set

    /** Asistanın bu bacak için doğruladığı rotanın hedefi (önizlemedeki "Hedef, X") ve Martı'daki adres. Boş = bilinmiyor. */
    private var target = ""
    private var martiAddr = ""
    /** Asistan rotaya kendi dokundu (kapattı, yeniden aldı, başlattı): bu ana kadar görülenler sürücünün işi sayılmaz. */
    private var quietUntil = 0L

    /** Navigasyonun sürdüğü en son ne zaman görüldü; o bacakta en son okunan kalan mesafe / süre. */
    private var navAt = 0L
    private var lastKm: Double? = null
    private var lastEta: Int? = null
    /** Önizleme / arama / rota hesaplama ekranı en son ne zaman görüldü; navigasyon en son ne zaman kapatıldı. */
    private var otherAt = 0L
    private var closedAt = 0L
    private var driverClosedAt = 0L
    /** Rota sürücüdeyken: işin hedefini gösteren önizleme en son ne zaman görüldü; ardından navigasyon ilk ne zaman görüldü. */
    private var matchAt = 0L
    private var backAt = 0L

    /** Yeni bacak (iş başladı, yolcu alındı, durak geçildi, iş kapandı). Rota sürücüdeyse true döner. */
    fun newLeg(): Boolean {
        val was = manual
        manual = false; why = ""
        target = ""; martiAddr = ""; quietUntil = 0L
        navAt = 0L; lastKm = null; lastEta = null
        otherAt = 0L; closedAt = 0L; driverClosedAt = 0L; matchAt = 0L; backAt = 0L
        return was
    }

    /** Asistan rotaya dokunuyor (eski rotayı kapatıyor, Yol Tarifi'ne basıyor): hedef doğrulanana kadar bilinmiyor. */
    fun assistantActs(now: Long) {
        quietUntil = now + QUIET_MS
        target = ""; martiAddr = ""
        lastKm = null; lastEta = null
    }

    /** Asistan rotayı doğruladı: [hedef] Haritalar'ın gösterdiği hedef (okunamadıysa boş), [addr] Martı'daki adres. */
    fun assistantRoute(now: Long, hedef: String, addr: String) {
        quietUntil = now + QUIET_MS
        if (hedef.isNotBlank()) target = hedef.trim()
        martiAddr = addr
    }

    /** Sürücü rotayı asistandan istedi (perdede / araç ekranında "Yol tarifi"). Rota sürücüdeyse true döner. */
    fun driverAsked(): Boolean = leave("rotayı asistandan istedin")

    /** Bacak hedefine varıldı (Adresteyim gönderildi): bekleyecek otomatik adım kalmadı. Rota sürücüdeyse true döner. */
    fun reached(): Boolean = leave("adrese varıldı")

    private fun leave(w: String): Boolean {
        if (!manual) return false
        manual = false; why = w
        matchAt = 0L; backAt = 0L
        return true
    }

    private fun enter(w: String): Change {
        manual = true; why = w
        matchAt = 0L; backAt = 0L
        return Change.ENTER
    }

    private fun small(km: Double?, eta: Int?) = (km != null && km <= NEAR_KM) || (eta != null && eta <= NEAR_MIN)

    private fun sameTarget(hedef: String): Boolean {
        if (hedef.isBlank()) return false
        val a = key(hedef)
        val b = key(target)
        if (b.isNotEmpty() && (a == b || (minOf(a.length, b.length) >= 8 && (a.contains(b) || b.contains(a))))) return true
        return RouteCheck.sameStreet(martiAddr, hedef)
    }

    private fun key(s: String) = s.lowercase(java.util.Locale("tr", "TR")).filter { it.isLetterOrDigit() }

    /**
     * Haritalar'da "Navigasyonu kapat"a basıldı. [byDriver]: basan sürücü (asistanın kendi basışı değil).
     * [canEnter]: bu bacakta asistanın doğruladığı bir navigasyon sürüyor ve asistan şu an rotayla uğraşmıyor.
     * [arrivedLike]: bu bacakta hedefe yakınken kapatmak doğaldır (varışta herkes kapatır); son okunan kalan yol
     * küçükse rota sürücüye geçmez.
     */
    fun navClosed(now: Long, byDriver: Boolean, canEnter: Boolean, arrivedLike: Boolean = false): Change {
        closedAt = now
        if (!byDriver) return Change.NONE
        driverClosedAt = now
        if (manual) { matchAt = 0L; backAt = 0L; return Change.NONE }
        if (!canEnter || now < quietUntil) return Change.NONE
        if (arrivedLike && small(lastKm, lastEta)) return Change.NONE
        return enter("navigasyonu kapattın")
    }

    /**
     * Haritalar ekranı okundu. [canEnter]: bkz. [navClosed]. Rota sürücüye geçtiyse [Change.ENTER], asistana geri
     * döndüyse [Change.LEAVE].
     */
    fun onMaps(v: MapsScreen.View, now: Long, canEnter: Boolean): Change {
        when (v.kind) {
            MapsScreen.Kind.NAV -> {
                navAt = now
                if (v.km != null || v.etaMin != null) { lastKm = v.km; lastEta = v.etaMin }
            }
            MapsScreen.Kind.PREVIEW, MapsScreen.Kind.SEARCHING -> otherAt = now
            else -> {}
        }
        if (manual) {
            when {
                v.search -> { matchAt = 0L; backAt = 0L }
                v.kind == MapsScreen.Kind.PREVIEW -> {
                    backAt = 0L
                    // Navigasyon kapatılınca Haritalar çoğu kez aynı hedefin önizlemesine döner (kayıtlarda 20 kapatmanın
                    // 16'sı): asistanın hedefi okuyamadığı rotalarda (Android Auto'da doğrudan başlayan) hedef buradan öğrenilir
                    if (target.isBlank() && v.hedef.isNotBlank() && driverClosedAt > 0L && now - driverClosedAt <= LEARN_MS)
                        target = v.hedef.trim()
                    if (v.hedef.isNotBlank()) matchAt = if (sameTarget(v.hedef)) now else 0L
                }
                v.kind == MapsScreen.Kind.NAV -> {
                    // Yanlışlıkla kapatıp aynı hedefe yeniden başlattıysa: önizlemede işin hedefi görüldü, hemen ardından
                    // navigasyon başladı ve sürüyor (iki okuma). Arada arama ya da başka hedef görüldüyse sayılmaz.
                    if (matchAt > 0L && now - matchAt >= 0L) {
                        if (backAt == 0L) { if (now - matchAt <= BACK_MS) backAt = now else matchAt = 0L }
                        else if (now - backAt >= BACK_HOLD_MS) {
                            leave("Haritalar yeniden işin hedefine gidiyor")
                            quietUntil = now + QUIET_MS
                            return Change.LEAVE
                        }
                    }
                }
                else -> {}
            }
            return Change.NONE
        }
        if (!canEnter || now < quietUntil) return Change.NONE
        if (v.search) return enter("Haritalar'da hedef arıyorsun")
        // Hedef yalnız asistanın kendi doğruladığı rotadan biliniyorsa karşılaştırılır
        if (v.kind == MapsScreen.Kind.PREVIEW && v.hedef.isNotBlank() && target.isNotBlank() && !sameTarget(v.hedef))
            return enter("Haritalar başka bir hedefi gösteriyor (${v.hedef})")
        return Change.NONE
    }

    /**
     * Haritalar varış ekranını gösterdi ama yaklaşma eşiği hiç okunmadı: gerçekten varıldı mı? Varıldıysa null, değilse
     * neden sayılmadığı. Yalnız şu durumda varış sayılır: navigasyon son [ARRIVE_NAV_MS] içinde görüldü, arada önizleme /
     * arama ekranı görülmedi ve navigasyon kapatılmadı, okunan son kalan mesafe (varsa) küçüktü.
     */
    fun arrivedPlausible(now: Long): String? {
        if (manual) return "rota sende"
        if (navAt == 0L) return "bu bacakta navigasyon hiç görülmedi"
        if (now - navAt > ARRIVE_NAV_MS) return "navigasyon en son ${(now - navAt) / 1000} sn önce görüldü"
        if (otherAt >= navAt) return "arada önizleme / arama ekranı görüldü"
        if (closedAt >= navAt) return "navigasyon kapatılmıştı"
        if ((lastKm != null || lastEta != null) && !small(lastKm, lastEta))
            return "son okunan kalan yol uzaktı (" + listOfNotNull(lastKm?.let { String.format(java.util.Locale("tr", "TR"), "%.1f km", it) },
                lastEta?.let { "$it dk" }).joinToString(", ") + ")"
        return null
    }

    companion object {
        /** Asistan rotaya dokunduktan sonra bu kadar süre görülenler sürücünün işi sayılmaz. */
        const val QUIET_MS = 8_000L
        /** Varış ekranı için navigasyon en çok bu kadar önce görülmüş olmalı. */
        const val ARRIVE_NAV_MS = 30_000L
        /** "Varmak üzere" sayılan kalan yol. */
        const val NEAR_KM = 1.0
        const val NEAR_MIN = 3
        /** Kapatmadan sonra bu süre içinde görülen önizlemenin hedefi, kapatılan rotanın hedefi sayılır. */
        const val LEARN_MS = 5_000L
        /** İşin hedefini gösteren önizlemeden sonra navigasyon bu süre içinde başlamalı ve şu kadar sürdüğü görülmeli. */
        const val BACK_MS = 30_000L
        const val BACK_HOLD_MS = 1_500L
    }
}

/** Yaklaşınca yapılan otomatik arama. */
object AutoCall {
    /** Sürücü yolcuyla telefonda konuştuysa bu kadar süre yeniden aranmaz. */
    const val TALK_MEMORY_MS = 10 * 60_000L

    /**
     * Yaklaşma aşaması otomatik aramayı yeniden açar (kabuldeki kapatılan arama buradakini engellemez). Ama sürücü bu
     * alışta ([legStartAt]'ten sonra) yolcuyla az önce telefonda konuştuysa ([talkedAt]) konu konuşulmuştur: arama kapalı
     * kalır. 15.12 03:07'de sürücü yolcuyu kendi aradı, 03:10'da asistan yeniden aradı.
     */
    fun keepOffAtNear(talkedAt: Long, legStartAt: Long, now: Long): Boolean =
        talkedAt > 0L && talkedAt >= legStartAt && now - talkedAt in 0..TALK_MEMORY_MS

    /**
     * Kabulde (ya da sıradaki işe geçerken) yolcu zaten yakında mı? 15.12 20:10 kaydı: yolcu 300-430 m ötedeydi, 13 sn
     * içinde "1 dk içinde oradayım" + "350 metre kaldı" + Adresteyim gitti. Kalan mesafe yaklaşma eşiğinin altındaysa ya
     * da süre ≤ 1 dk ise kabul mesajı yerine doğrudan yaklaşma akışı (yaklaşma mesajı + Adresteyim) çalışır.
     */
    fun nearAtStart(km: Double?, etaMin: Int?, thresholdM: Float): Boolean =
        (km != null && km > 0.0 && km * 1000 <= thresholdM) || (etaMin != null && etaMin <= 1)

    /**
     * "Yolcuyu ara"ya basmadan hemen önce: otomatik aramanın akışı başladıktan sonra ([flowStartAt]) yolcu yazdıysa
     * ([passengerMsgAt]) arama yapılmaz. Sürücünün kendi istediği arama ([byDriver]) her zaman yapılır.
     * 15.12 22:02 ve 22:06 kaydı: arama akışı Martı'yı açınca yolcunun "Bekliyorum" mesajı okundu, 1 sn sonra yine arandı.
     */
    /** Adresteyim'den sonra Martı sohbete kendi satırını bu süre içinde yazar. */
    const val ARRIVE_LINE_MS = 20_000L

    /**
     * Martı panelindeki okunmamış mesaj rozeti [prev]'den [n]'ye çıktı: kaçı yolcu mesajı? Adresteyim'den ([arrivedAt])
     * sonra Martı sohbete kendi satırını yazar ("Arkadaşından aldığın kodu girip…", 15.12 22:05:46 kaydında rozet bu
     * yüzden 1 oldu, yolcunun "Bekliyorum"u 2 yaptı); bu artış bir kez ([lineCounted] değilse) yolcu sayılmaz.
     * Dönen ikinci değer: Martı'nın satırı bu artışta düşüldü mü.
     */
    fun badgePassengerRise(prev: Int, n: Int, arrivedAt: Long, now: Long, lineCounted: Boolean): Pair<Int, Boolean> {
        val rise = n - prev
        if (rise <= 0) return 0 to false
        val line = !lineCounted && arrivedAt > 0L && now - arrivedAt in 0..ARRIVE_LINE_MS
        return (if (line) rise - 1 else rise) to line
    }

    fun skipAfterPassengerMsg(byDriver: Boolean, passengerMsgAt: Long, flowStartAt: Long): Boolean =
        !byDriver && passengerMsgAt > 0L && flowStartAt > 0L && passengerMsgAt >= flowStartAt

    /** Bu mesafenin altında yaklaşma mesajı süre / mesafe vermez. */
    const val NEAR_NO_DISTANCE_M = 200.0

    /**
     * Yaklaşma mesajı. 16.12 01:16 kaydı: yolcuya 150 m kalmışken "yaklaşık 350 metre kaldı" yazıldı (eşik yazılıyordu).
     * Haritalar'dan okunan gerçek mesafe ([meters]) eşikle sınırlanıp 50 m'ye yuvarlanır; 200 m altında ya da mesafe
     * okunamadıysa sayı verilmez.
     */
    fun nearText(meters: Double?, thresholdM: Double): String {
        val d = meters?.takeIf { it > 0.0 }?.let { minOf(it, thresholdM) }
        if (d == null || d < NEAR_NO_DISTANCE_M) return "Merhaba, birazdan oradayım."
        val r = Math.round(d / 50.0) * 50
        return "Merhaba, sizi almama yaklaşık $r metre kaldı."
    }

    /**
     * Yaklaşma mesajı gitti: "cevap gelmezse ara" beklemesi kurulmasın mı? Sebebi döner (kurulacaksa null).
     * 16.12 00:31:05 ve 01:16:15 kayıtları: yolcu mesaj gönderilirken zaten yazmıştı, yine de "20 sn cevap beklenecek,
     * gelmezse aranacak" yazıldı; otomatik arama bu işte kapalıyken ([noAutoCall]) de aynı satır yazılıyordu.
     */
    fun nearWaitSkip(passengerMsgAt: Long, nearAt: Long, noAutoCall: Boolean): String? = when {
        noAutoCall -> "otomatik arama bu işte kapalı"
        passengerMsgAt > 0L && nearAt > 0L && passengerMsgAt >= nearAt -> "yolcu yaklaşma sırasında zaten yazdı"
        else -> null
    }
}
