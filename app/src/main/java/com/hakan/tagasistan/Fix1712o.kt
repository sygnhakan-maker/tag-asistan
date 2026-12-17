package com.hakan.tagasistan

/**
 * 17.12 kayıtları (v0.9.71–0.9.73; 21:41:51, 21:47:12, 22:27:16) ve sürücü isteği. Saftır (Android'e dokunmaz) ve birim
 * testlidir; işi yapan taraf [MartiAccessibilityService]'tir. Kabul eşiği, ödeme / iptal ve Martı'daki durum değişmez.
 */

/**
 * İş yokken gelen teklif nerede gösterilir. v0.9.33'ten beri perde açık olsa da kapanıyor, teklif Martı'nın üstündeki
 * yan kartta çıkıyordu (21:41:50 perde açıldı → 21:41:51 "Teklif geldi, perde kapalı"; teklif kaçınca perde de geri
 * gelmedi). Artık perde açıkken gelen teklif perdede kalır; perde kapalıysa eskisi gibi Martı ekranı ve yan kart.
 */
object OfferPlace {
    /**
     * [coverShown]: teklif okunduğu an perde ekranda. [peeking]: sürücü perdeyi kısa süreliğine aralamış (kendiliğinden
     * geri gelecek); perde açık sayılır. Sürücü perdeyi Geri ile kaldırdıysa ikisi de false'tur: teklif yan karta gider.
     */
    fun onCover(coverShown: Boolean, peeking: Boolean): Boolean = coverShown || peeking
}

/**
 * 17.12 kaydı (23:23:45–23:36:22, 249 TL'lik iş): alış rotası "uyuşmadı" sayılıp sürücüye bırakılınca kabul haberi (mesaj ya
 * da arama) hiç gitmedi; haber yalnız navigasyon doğrulanınca veriliyordu. Yolcu 12 dk sonra "Neredesiniz?" yazdı, iş
 * iptalle bitti. Rota sürücüye bırakıldığında (uyuşmadı / açılmadı / başlamadı) kabul haberi rotasız verilir; rota yeniden
 * alınacaksa ([again]) yeni akış beklenir. Haber kendisi değişmez (ayardaki mesaj ya da arama, işte bir kez).
 */
object RouteGiveUp {
    fun contactNow(gaveUp: Boolean, again: Boolean, contacted: Boolean): Boolean = gaveUp && !again && !contacted
}

/**
 * 17.12 inceleme kaydı: alışta "navigasyon açık bırakıldı" (KEEP_WARN) yolunda iş, navigasyon hiç doğrulanmadan kalıyordu:
 * yaklaşma mesajı, otomatik Adresteyim ve yaklaşınca arama hiç çalışmıyordu (navAt 0, bekleme kurulmuyordu). Açık bırakılan
 * navigasyon artık "uyarı verildi" bayrağıyla beklenir: aynı uyarı tekrarlanmaz; rota sonradan gerçekten karşılaştırılıp
 * uyuşursa navigasyon doğrulanır ve yaklaşma / Adresteyim asistana döner. Karşılaştırma yapılamıyorsa doğrulanmaz
 * (yanlış hedefte yaklaşma mesajı / Adresteyim gitmesin): o sürece yaklaşma ve Adresteyim sürücüdedir.
 */
object KeptNav {
    enum class Step {
        /** Beklemeye devam (sessiz). */
        WAIT,
        /** Navigasyon bu işin: doğrulanır. */
        CONFIRM,
        /** Uyuşmadı: sürücü uyarılır, bekleme biter. */
        WARN,
    }

    /**
     * Sürücünün navigasyonu görüldüğünde ne yapılır. [r]: karşılaştırma sonucu (mesafe okunamadıysa null).
     * [hasPreviewKm]: bekleme önizlemeden kuruldu (altta kalan eski navigasyon uyuşmazsa beklenir).
     * [warned]: navigasyon uyuşmadığı için açık bırakılmış, sürücü zaten uyarılmış.
     */
    fun step(warned: Boolean, hasPreviewKm: Boolean, r: RouteCheck.Result?): Step = when {
        warned -> if (r != null && r.ok && r.compared) Step.CONFIRM else Step.WAIT
        r == null || r.ok -> Step.CONFIRM
        hasPreviewKm -> Step.WAIT
        else -> Step.WARN
    }

    /** Açık bırakılan alış navigasyonunda uyarıya eklenen söz (yaklaşma ve Adresteyim kimde). */
    const val SPEECH = "Rota uyuşana kadar yaklaşma ve Adresteyim sende."
    const val CONFIRMED_SPEECH = "Rota artık uyuşuyor, yaklaşmayı ben takip ediyorum."
}
