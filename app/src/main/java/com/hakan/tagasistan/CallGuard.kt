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
 *  - Rehberde kayıtlı → reddet + "araç kullanıyorum" SMS'i
 *  - Bilinmeyen → reddet (SMS yok); yolcuya giderken reddedilmez (yolcu kendi numarasından arıyor olabilir), çalar
 */
class CallGuard(
    private val ctx: Context,
    private val prefs: Prefs,
    private val passengerNumbers: () -> Set<String>,
    /** Yolcuya gidiliyor mu (kabul edilmiş, yolcu henüz alınmamış iş). */
    private val onPickup: () -> Boolean,
    private val onAnswered: () -> Unit,
    private val onEvent: (String) -> Unit,
) {
    enum class Kind { MARTI, PASSENGER, CONTACT, UNKNOWN }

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
            Kind.CONTACT -> {
                val name = contactName(number) ?: "Rehberden biri"
                reject()
                val sent = sendSms(number)
                remember(if (sent) "$name · reddedildi, SMS gitti" else "$name · reddedildi")
            }
            Kind.UNKNOWN -> if (onPickup()) {
                Recorder.log(ctx, "ARAMA", "Yolcuya giderken bilinmeyen numara: yolcu olabilir, reddedilmedi")
                onEvent("Bilinmeyen numara arıyor ($masked) · yolcu olabilir")
            } else {
                reject()
                remember("Bilinmeyen numara ($masked) · reddedildi")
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
    private fun reject() {
        if (Build.VERSION.SDK_INT < 28 || !has(Manifest.permission.ANSWER_PHONE_CALLS)) {
            Recorder.log(ctx, "ARAMA", "Reddetme izni yok"); return
        }
        try {
            val ok = telecom().endCall()
            Recorder.log(ctx, "ARAMA", "Arama reddedildi: ${if (ok) "tamam" else "olmadı"}")
        } catch (e: Exception) {
            Recorder.log(ctx, "ARAMA", "Reddedilemedi: ${e.message}")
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

    private fun remember(line: String) {
        val t = SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(Date())
        rejected.addFirst("$t · $line")
        while (rejected.size > 3) rejected.removeLast()
        onEvent(line)
    }
}
