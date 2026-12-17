package com.hakan.tagasistan

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Vardiya açıkken gelen aramalar:
 *  - Martı hattı (ayarlardaki tam numara) ya da yolcunun sohbete yazdığı numara → 3 sn sonra cevapla, hoparlör aç
 *  - Rehberde kayıtlı → iş varken reddet + "araç kullanıyorum" SMS'i; iş yokken çalar ([jobActive], 16.12 20:30:59 kaydı)
 *  - Bilinmeyen → her zaman reddet (SMS yok). Tek istisna: yolcuya giderken AYNI numara 3 dk içinde ikinci kez
 *    ararsa çalar (yolcu kendi numarasından ısrarla arıyor olabilir). Yolcu aramaları normalde Martı hattından gelir.
 */
class CallGuard(
    private val ctx: Context,
    private val prefs: Prefs,
    private val passengerNumbers: () -> Set<String>,
    /** Yolcuya gidiliyor mu (kabul edilmiş, yolcu henüz alınmamış iş). */
    private val onPickup: () -> Boolean,
    private val onAnswered: () -> Unit,
    private val onEvent: (String) -> Unit,
    /**
     * 16.12 kaydı (20:30:59): iş yokken rehberdeki kişinin araması reddedildi, SMS gitti. İş var mı (yolculuk, ekranda
     * teklif, kabul bekliyor ya da az önce kabul edildi, bkz. [CallJob.active]).
     */
    private val jobActive: () -> Boolean = { true },
    /**
     * 18.12 kaydı (014037, 01:38:53): reddedilen telefon araması yalnız perde notuna yazılıyordu (ses ve araç kartı
     * yoktu). Reddedilen her telefon araması buraya da bildirilir: numara, rehberde mi, iş var mı.
     */
    private val onRejectedCall: (number: String, contact: Boolean, jobActive: Boolean) -> Unit = { _, _, _ -> },
) {
    enum class Kind { MARTI, PASSENGER, CONTACT, UNKNOWN }

    companion object {
        /** Bilinmeyen numara için aynı numaranın "ikinci arama" sayılacağı süre. */
        const val UNKNOWN_REPEAT_MS = 3 * 60_000L

        /**
         * Bilinmeyen numara çalsın mı (true) yoksa reddedilsin mi (false)?
         * 15.12 kaydı: 20:45'te sürücünün arkadaşı "yolcu olabilir" diye reddedilmedi. Yolcu aramaları Martı hattından
         * gelir; bilinmeyen numara artık hep reddedilir. Yalnız yolcuya giderken aynı numara 3 dk içinde tekrar ararsa çalar.
         * [lastRejectedAt]: bu numaranın son reddedildiği an (yoksa null).
         */
        fun letUnknownRing(onPickup: Boolean, lastRejectedAt: Long?, now: Long): Boolean =
            onPickup && lastRejectedAt != null && now - lastRejectedAt in 0..UNKNOWN_REPEAT_MS

        // ---------------------------------------------------------------- WhatsApp aramaları
        val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        private val WA_INCOMING = listOf("Gelen sesli arama", "Gelen görüntülü arama", "Incoming voice call", "Incoming video call")
        /** Gelen değil: süren, giden ya da cevapsız arama bildirimleri. */
        private val WA_NOT_INCOMING = listOf("Devam eden", "Ongoing", "Aranıyor", "Calling", "Çalıyor", "Ringing",
            "Cevapsız", "Missed")
        private val WA_REJECT = listOf("Reddet", "Decline", "Reject", "Meşgul")

        /**
         * WhatsApp'tan gelen sesli/görüntülü GELEN arama bildirimi mi? [category]: Notification.category.
         * Metinde açıkça "Gelen ... arama" yazıyorsa evet; yalnız kategori "call" ise süren/giden/cevapsız olmamalı.
         */
        fun isWhatsAppIncomingCall(pkg: String, category: String?, texts: List<String>): Boolean {
            if (pkg !in WHATSAPP_PACKAGES) return false
            val all = texts.joinToString(" ")
            if (WA_INCOMING.any { all.contains(it, true) }) return true
            return category == "call" && WA_NOT_INCOMING.none { all.contains(it, true) }
        }

        /** Bildirim aksiyon başlıklarından reddetme aksiyonunun sırası; yoksa -1. */
        fun whatsAppRejectAction(titles: List<String?>): Int =
            titles.indexOfFirst { t -> t != null && WA_REJECT.any { t.trim().equals(it, true) } }

        /** Arayanın adı: normalde başlıktadır; başlık "WhatsApp" ya da "Gelen ... arama" ise metindedir. */
        fun whatsAppCaller(title: String, text: String): String {
            val t = title.trim()
            val generic = t.isEmpty() || t.equals("WhatsApp", true) || t.equals("WhatsApp Business", true) ||
                WA_INCOMING.any { t.contains(it, true) }
            return if (generic && WA_INCOMING.none { text.contains(it, true) }) text.trim() else t
        }

        /** Kayıt için ad baş harfleri ("Ali Veli" → "A.V."); ad yoksa "?". */
        fun initials(name: String): String =
            name.split(Regex("\\s+")).mapNotNull { w -> w.firstOrNull { it.isLetter() }?.uppercaseChar() }
                .joinToString("") { "$it." }.ifEmpty { "?" }
    }

    /** Bilinmeyen numara (son 10 hane) → son reddedildiği an. */
    private val unknownRejectedAt = HashMap<String, Long>()

    private val h = Handler(Looper.getMainLooper())
    private var lastNumber = ""
    private var lastAt = 0L
    private var registered = false
    /** Numara (son 10 hane) → son meşgul SMS'i zamanı. Aynı kişiye 10 dk'da bir, saatte en çok 6 SMS. */
    private val smsSentAt = HashMap<String, Long>()
    private val smsTimes = ArrayList<Long>()   // son bir saatte gönderilen bütün SMS'ler
    /** Son reddedilen aramalar (perdede gösterilir). */
    val rejected = ArrayDeque<String>()
    /** Gelen ve asistanın cevapladığı arama sürüyor mu? */
    @Volatile var answeredIncomingAt = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_RINGING) return
            @Suppress("DEPRECATION")
            val number = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: return
            onRinging(number)
        }
    }

    fun start() {
        if (registered) return
        try {
            val f = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            else ctx.registerReceiver(receiver, f)
            registered = true
        } catch (e: Exception) {
            Recorder.log(ctx, "ARAMA", "Gelen arama takibi başlamadı: ${e.message}")
        }
    }

    fun stop() {
        if (!registered) return
        try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}
        registered = false
    }

    private fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun classify(number: String): Kind {
        if (Chat.isMartiLine(number, prefs.martiLine)) return Kind.MARTI
        val l10 = Chat.last10(number)
        if (l10.length == 10 && passengerNumbers().any { Chat.last10(it) == l10 }) return Kind.PASSENGER
        return if (contactName(number) != null) Kind.CONTACT else Kind.UNKNOWN
    }

    fun contactName(number: String): String? {
        if (!has(Manifest.permission.READ_CONTACTS)) return null
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: Exception) { null }
    }

    private fun onRinging(number: String) {
        val now = System.currentTimeMillis()
        if (number == lastNumber && now - lastAt < 8000) return   // aynı çağrı için iki yayın gelir
        lastNumber = number; lastAt = now
        if (!prefs.callGuard || !KeepAwakeService.running) return
        val kind = classify(number)
        val masked = "*** " + number.filter { it.isDigit() }.takeLast(2)
        Recorder.log(ctx, "ARAMA", "Gelen arama: $masked · ${kind.name}")
        when (kind) {
            // Martı hattı (tam numara) ya da yolcunun sohbete yazdığı numara: 3 sn sonra aç.
            Kind.MARTI, Kind.PASSENGER -> h.postDelayed({ answer(kind) }, 3000)
            // 16.12 kaydı: rehber araması yalnız iş varken reddedilir (iş varken davranış aynı)
            Kind.CONTACT -> if (!CallJob.rejectContact(jobActive())) {
                Recorder.log(ctx, "ARAMA", "Rehberdeki kişi arıyor: çalıyor (iş yok) · reddedilmedi, SMS gönderilmedi")
            } else {
                val name = contactName(number) ?: "Rehberden biri"
                val ok = reject()
                val sent = sendSms(number)
                remember(if (sent) "$name · reddedildi, SMS gitti" else "$name · reddedildi")
                if (ok) onRejectedCall(number, true, true)   // 18.12 kaydı: sürücüye sesle ve araç kartıyla söylenir
            }
            Kind.UNKNOWN -> {
                val key = Chat.last10(number).ifEmpty { number }
                unknownRejectedAt.entries.removeAll { now - it.value > UNKNOWN_REPEAT_MS }
                if (letUnknownRing(onPickup(), unknownRejectedAt[key], now)) {
                    unknownRejectedAt.remove(key)
                    Recorder.log(ctx, "ARAMA", "Aynı bilinmeyen numara ikinci kez arıyor (yolcuya gidiliyor): reddedilmedi")
                    onEvent("Aynı numara ikinci kez arıyor ($masked) · yolcu olabilir, çalıyor")
                } else {
                    val ok = reject()
                    unknownRejectedAt[key] = now
                    remember("Bilinmeyen numara ($masked) · reddedildi")
                    if (ok) onRejectedCall(number, false, jobActive())   // 18.12 kaydı: haber verilmeden reddediliyordu
                }
            }
        }
    }

    private fun telecom() = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager

    @Suppress("MissingPermission")
    private fun answer(kind: Kind) {
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) {
            Recorder.log(ctx, "ARAMA", "Cevaplama izni yok (Ayarlar > Kurulum > İzinler)"); return
        }
        try {
            telecom().acceptRingingCall()
            answeredIncomingAt = System.currentTimeMillis()
            Recorder.log(ctx, "ARAMA", "Gelen arama cevaplandı (${if (kind == Kind.MARTI) "Martı" else "yolcu"})")
            onEvent(if (kind == Kind.MARTI) "Martı hattından gelen arama cevaplandı" else "Yolcu aradı, cevaplandı")
            h.postDelayed({ onAnswered() }, 1500)
        } catch (e: Exception) {
            Recorder.log(ctx, "ARAMA", "Cevaplanamadı: ${e.message}")
        }
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun reject(): Boolean {
        if (Build.VERSION.SDK_INT < 28 || !has(Manifest.permission.ANSWER_PHONE_CALLS)) {
            Recorder.log(ctx, "ARAMA", "Reddetme izni yok"); return false
        }
        return try {
            val ok = telecom().endCall()
            Recorder.log(ctx, "ARAMA", "Arama reddedildi: ${if (ok) "tamam" else "olmadı"}")
            ok
        } catch (e: Exception) {
            Recorder.log(ctx, "ARAMA", "Reddedilemedi: ${e.message}")
            false
        }
    }

    private fun sendSms(number: String): Boolean {
        if (!has(Manifest.permission.SEND_SMS)) { Recorder.log(ctx, "ARAMA", "SMS izni yok"); return false }
        val now = System.currentTimeMillis()
        val key = Chat.last10(number)
        smsSentAt.entries.removeAll { now - it.value > 3_600_000L }
        smsTimes.removeAll { now - it > 3_600_000L }
        if (now - (smsSentAt[key] ?: 0L) < 600_000L || smsTimes.size >= 6) {
            Recorder.log(ctx, "ARAMA", "Meşgul SMS'i atlandı: kısa sürede tekrar / saatlik sınır"); return false
        }
        return try {
            val sms: SmsManager = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)
            else @Suppress("DEPRECATION") SmsManager.getDefault()
            sms.sendTextMessage(number, null, prefs.busySms, null, null)
            smsSentAt[key] = now
            smsTimes += now
            Recorder.log(ctx, "ARAMA", "Meşgul SMS'i gönderildi")
            true
        } catch (e: Exception) {
            Recorder.log(ctx, "ARAMA", "SMS gönderilemedi: ${e.message}")
            false
        }
    }

    /** WhatsApp araması reddedildi: perdede görünür. Ad bildirim başlığından gelir (rehberle eşleştirilmez, SMS yok). */
    fun rememberWhatsApp(name: String) {
        remember("WhatsApp · ${name.ifBlank { "Bilinmeyen" }} · reddedildi")
    }

    private fun remember(line: String) {
        val t = SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(Date())
        rejected.addFirst("$t · $line")
        while (rejected.size > 3) rejected.removeLast()
        onEvent(line)
    }
}
