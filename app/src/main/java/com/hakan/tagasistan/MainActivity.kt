package com.hakan.tagasistan

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private val h = Handler(Looper.getMainLooper())
    private val nf = NumberFormat.getIntegerInstance(Locale("tr", "TR"))

    private lateinit var status: TextView
    private lateinit var netTv: TextView
    private lateinit var dayTv: TextView
    private lateinit var lastOffer: TextView
    private lateinit var shiftBtn: Button
    private lateinit var recInfo: TextView
    private lateinit var packages: TextView

    private lateinit var minEt: EditText
    private lateinit var goodEt: EditText
    private lateinit var consEt: EditText
    private lateinit var litEt: EditText
    private lateinit var amtEt: EditText
    private lateinit var fuelInfo: TextView
    private lateinit var pkgAmtEt: EditText
    private lateinit var expKmEt: EditText
    private lateinit var pkgInfo: TextView
    private lateinit var pkgHist: TextView
    private lateinit var pickupEt: EditText
    private lateinit var rateEt: EditText
    private lateinit var pkgEt: EditText

    private val ticker = object : Runnable {
        override fun run() { refresh(); h.postDelayed(this, 2000) }
    }

    private val bgDark = Color.rgb(18, 18, 20)
    private val card = Color.rgb(34, 34, 38)
    private val fg = Color.rgb(235, 235, 235)
    private val dim = Color.rgb(160, 160, 165)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        speaker = Speaker(this) { prefs.speechRate }
        window.statusBarColor = bgDark

        val pad = dp(14)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, dp(40))
            setBackgroundColor(bgDark)
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(bgDark); addView(col) })

        col.addView(tv("TAG Asistan ${BuildConfigInfo.version(this)}", 24f, true))
        status = tv("", 14f)
        col.addView(status)

        // --- Bugün
        val today = cardBox()
        today.addView(tv("BUGÜN", 13f, true, dim))
        netTv = tv("", 34f, true)
        dayTv = tv("", 15f, false, dim)
        today.addView(netTv); today.addView(dayTv)
        col.addView(today)

        shiftBtn = button("") { toggleShift() }
        col.addView(shiftBtn)

        val lo = cardBox()
        lo.addView(tv("SON TEKLİF", 13f, true, dim))
        lastOffer = tv("", 17f, true)
        lo.addView(lastOffer)
        col.addView(lo)

        // --- Kurulum
        col.addView(section("Kurulum"))
        col.addView(button("1) Erişilebilirlik ayarlarını aç") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Yüklü uygulamalar → 'TAG Asistan - teklif okuyucu' → Aç")
        })
        col.addView(button("2) İzinleri ver (arama, konum, bildirim)") { askPermissions() })
        col.addView(button("3) Sesi dene") {
            val demo = Offer(506.0, 10.7, 14.0, 12, 26, 50.0)
            speaker?.say(OfferParser.evaluate(demo, prefs).speech())
        })
        col.addView(button("Metin okuma motoru ayarı (Google seç)") {
            try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            catch (_: Exception) { toast("Ayarlar → Genel yönetim → Metin okuma") }
        })

        // --- Ses ve ekran
        col.addView(section("Ses ve baloncuk"))
        col.addView(sw("Teklifleri sesli söyle", prefs.speakOffers) { prefs.speakOffers = it })
        col.addView(sw("Yüzen baloncuk", prefs.bubble) {
            prefs.bubble = it; MartiAccessibilityService.instance?.applyPrefs()
        })
        col.addView(label("Konuşma hızı (1,0 normal · 1,4 hızlı)"))
        rateEt = num(prefs.speechRate); col.addView(rateEt)

        // --- Otomasyon
        col.addView(section("Otomasyon"))
        col.addView(sw("Talep bildirimi gelince Martı'yı öne getir", prefs.openOfferNotification) {
            prefs.openOfferNotification = it
        })
        col.addView(swConfirm("Kârlı ve makul işleri otomatik kabul et (sadece vardiya açıkken)", prefs.autoAccept,
            "Otomatik kabul, Martı'nın kabul butonunu senin yerine kaydırır. Martı bunu fark ederse hesabın askıya alınabilir. Kabulden önce 1,5 saniye beklenir; baloncuğa dokunursan iptal olur. Açmak istiyor musun?"
        ) { prefs.autoAccept = it })
        col.addView(sw("Kabulden sonra Yol Tarifi'ne bas", prefs.autoRoute) { prefs.autoRoute = it })
        col.addView(sw("Haritalar'da Başla'ya bas", prefs.autoStartNav) { prefs.autoStartNav = it })
        col.addView(sw("Navigasyon başlayınca Martı'yı telefonda öne getir (Android Auto için)", prefs.bringMartiBack) {
            prefs.bringMartiBack = it
        })
        col.addView(sw("Kabulden sonra yolcuyu ara", prefs.autoCall) { prefs.autoCall = it })

        // --- Yakıt
        col.addView(section("Yakıt"))
        fuelInfo = tv("", 15f, true); col.addView(fuelInfo)
        col.addView(label("Ortalama tüketim (L/100 km, göstergeden)")); consEt = num(prefs.consumption); col.addView(consEt)
        col.addView(label("Son yakıt alımı: litre")); litEt = num(0f).apply { setText("") }; col.addView(litEt)
        col.addView(label("Son yakıt alımı: ödenen TL")); amtEt = num(0f).apply { setText("") }; col.addView(amtEt)
        col.addView(button("⛽ Yakıt aldım / tüketimi kaydet") { saveFuel() })

        // --- Martı paketi
        col.addView(section("Martı paketi"))
        pkgInfo = tv("", 15f, true); col.addView(pkgInfo)
        col.addView(label("Paket tutarı (TL)")); pkgAmtEt = num(prefs.pkgAmount); col.addView(pkgAmtEt)
        col.addView(button("Haftalık paket aldım") { startPkg("haftalık") })
        col.addView(button("Günlük paket aldım") { startPkg("günlük") })
        col.addView(label("Haftada yaklaşık kaç km yapıyorsun (paket payını km'ye bölmek için)"))
        expKmEt = num(prefs.expectedKmPerWeek); col.addView(expKmEt)
        pkgHist = tv("", 13f, false, dim); col.addView(pkgHist)

        // --- Kâr ayarları
        col.addView(section("Kâr ayarları"))
        col.addView(tv("Karar NET km başı kazanca göre verilir: ücret/km − yakıt/km − paket/km (paket çıkana kadar).", 14f, false, dim))
        col.addView(label("Makul iş: en az net TL/km")); minEt = num(prefs.minNetPerKm); col.addView(minEt)
        col.addView(label("Kârlı iş: en az net TL/km")); goodEt = num(prefs.goodNetPerKm); col.addView(goodEt)
        col.addView(label("Yolcu en fazla kaç km uzakta olsun")); pickupEt = num(prefs.maxPickupKm); col.addView(pickupEt)
        col.addView(label("Martı paket adı (değiştirme)"))
        pkgEt = EditText(this).apply { setText(prefs.packageFilter); setTextColor(fg) }
        col.addView(pkgEt)
        col.addView(button("Ayarları kaydet") { save() })

        // --- Kayıt tutucu
        col.addView(section("Kayıt tutucu"))
        col.addView(tv("Martı, Haritalar, arama ekranı ve banka bildirimlerinde ne olduğunu telefona kaydeder: ekrandaki yazılar, dokunuşlar, bildirimler, önemli anlarda ekran görüntüsü (banka uygulamaları hariç). Gün sonunda 'Kayıtları paylaş' ile Claude'a gönder.", 14f, false, dim))
        col.addView(sw("Kayıt tutucu açık", prefs.recorder) { prefs.recorder = it })
        col.addView(sw("Ekran görüntüsü de al", prefs.screenshots) { prefs.screenshots = it })
        recInfo = tv("", 14f, false, dim); col.addView(recInfo)
        col.addView(button("Kayıtları paylaş (zip)") { shareZip() })
        col.addView(button("Kayıtları temizle") {
            AlertDialog.Builder(this).setMessage("Bütün kayıtlar ve ekran görüntüleri silinsin mi?")
                .setPositiveButton("Sil") { _, _ -> Recorder.clear(this); refresh() }
                .setNegativeButton("Vazgeç", null).show()
        })

        col.addView(section("Son görülen uygulamalar"))
        packages = tv("", 13f, false, dim)
        col.addView(packages)
    }

    override fun onResume() { super.onResume(); h.post(ticker) }
    override fun onPause() { h.removeCallbacks(ticker); super.onPause() }
    override fun onDestroy() { speaker?.shutdown(); super.onDestroy() }

    private fun refresh() {
        val on = isServiceEnabled()
        status.text = if (on) "✅ Asistan açık" else "❌ Asistan kapalı — Kurulum 1'i yap"
        status.setTextColor(if (on) Color.rgb(80, 200, 110) else Color.rgb(240, 90, 90))

        val d = prefs.day()
        netTv.text = "₺" + nf.format(d.net.roundToInt())
        netTv.setTextColor(if (d.net >= 0) Color.rgb(80, 210, 120) else Color.rgb(240, 90, 90))
        dayTv.text = "${d.jobs} iş · brüt ₺${nf.format(d.gross.roundToInt())} · bonus ₺${nf.format(d.bonus.roundToInt())}\n" +
            "~${nf.format(d.km.roundToInt())} km (teklif km'si) · yakıt ~₺${nf.format(d.fuel.roundToInt())}\n" +
            "Martı paketi: " + (if (prefs.pkgAmortized) "çıktı ✅" else if (prefs.pkgActive) "%${(prefs.pkgNet / prefs.pkgAmount * 100).coerceIn(0f, 100f).toInt()}" else "girilmedi")
        lastOffer.text = prefs.lastOffer.ifBlank { "Henüz teklif yok" }
        fuelInfo.text = "₺${"%.2f".format(prefs.fuelPrice)}/L · ${"%.1f".format(prefs.consumption)} L/100 km → ₺${"%.2f".format(prefs.fuelTlPerKm)}/km"
        pkgInfo.text = prefs.pkgSummary() +
            if (prefs.packageTlPerKm > 0f) "\nPaket payı: ₺${"%.2f".format(prefs.packageTlPerKm)}/km" else ""
        pkgInfo.setTextColor(if (prefs.pkgAmortized) Color.rgb(80, 210, 120) else fg)
        pkgHist.text = if (prefs.pkgHistory.isBlank()) "" else "Önceki paketler:\n" + prefs.pkgHistory
        shiftBtn.text = if (KeepAwakeService.running) "■ Vardiyayı bitir" else "▶ Vardiyayı başlat (ekran açık kalır)"
        recInfo.text = "Kayıt: ${Recorder.sizeKb(this)} KB · ${Recorder.shotCount(this)} ekran görüntüsü"
        packages.text = prefs.lastPackages.ifBlank { "-" }
    }

    private fun toggleShift() {
        val i = Intent(this, KeepAwakeService::class.java)
        if (KeepAwakeService.running) {
            startService(i.setAction(KeepAwakeService.ACTION_STOP))
            Recorder.log(this, "ASISTAN", "Vardiya bitti")
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
            Recorder.log(this, "ASISTAN", "Vardiya başladı")
        }
        h.postDelayed({ refresh() }, 400)
    }

    private fun save() {
        fun f(et: EditText, def: Float) = et.text.toString().replace(',', '.').toFloatOrNull() ?: def
        prefs.minNetPerKm = f(minEt, prefs.minNetPerKm)
        prefs.goodNetPerKm = f(goodEt, prefs.goodNetPerKm)
        prefs.expectedKmPerWeek = f(expKmEt, prefs.expectedKmPerWeek)
        prefs.maxPickupKm = f(pickupEt, prefs.maxPickupKm)
        prefs.speechRate = f(rateEt, prefs.speechRate).coerceIn(0.6f, 2.5f)
        prefs.packageFilter = pkgEt.text.toString().ifBlank { "marti" }
        toast("Kaydedildi")
    }

    private fun saveFuel() {
        fun f(et: EditText) = et.text.toString().replace(',', '.').toFloatOrNull()
        f(consEt)?.let { prefs.consumption = it }
        val l = f(litEt); val a = f(amtEt)
        if (l != null && a != null && l > 0 && a > 0) {
            prefs.refuel(l, a)
            Recorder.log(this, "YAKIT", "$l L · ₺$a · ₺${prefs.fuelPrice}/L")
            litEt.setText(""); amtEt.setText("")
            toast("Yakıt kaydedildi")
        } else toast("Tüketim kaydedildi")
        refresh()
    }

    private fun startPkg(type: String) {
        val amt = pkgAmtEt.text.toString().replace(',', '.').toFloatOrNull() ?: prefs.pkgAmount
        AlertDialog.Builder(this).setMessage("$type paket ₺${amt.toInt()} şimdi başlasın mı?")
            .setPositiveButton("Evet") { _, _ ->
                prefs.startPackage(amt, type)
                Recorder.log(this, "PAKET", "Yeni $type paket ₺$amt")
                refresh()
            }.setNegativeButton("Vazgeç", null).show()
    }

    private fun shareZip() {
        val zip = Recorder.exportZip(this)
        if (zip == null) { toast("Zip oluşturulamadı"); return }
        val uri = ShareProvider.uriFor(zip)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, zip.name)
            clipData = ClipData.newRawUri(zip.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Kayıtları gönder"))
    }

    private fun askPermissions() {
        val perms = mutableListOf(
            Manifest.permission.CALL_PHONE,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(perms.toTypedArray(), 7)
    }

    private fun isServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = ComponentName(this, MartiAccessibilityService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    // --- görünüm yardımcıları
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun tv(s: String, size: Float, bold: Boolean = false, color: Int = fg) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun section(s: String) = tv(s, 18f, true).apply { setPadding(0, dp(22), 0, dp(6)) }
    private fun label(s: String) = tv(s, 14f, false, dim).apply { setPadding(0, dp(6), 0, 0) }

    private fun cardBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply { setColor(card); cornerRadius = dp(14).toFloat() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 15f; setOnClickListener { onClick() }
    }

    private fun sw(s: String, value: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = s; textSize = 15f; isChecked = value; setTextColor(fg)
        setPadding(0, dp(10), 0, dp(10))
        setOnCheckedChangeListener { _, checked -> onChange(checked) }
    }

    private fun swConfirm(s: String, value: Boolean, warning: String, onChange: (Boolean) -> Unit): Switch {
        val sw = Switch(this).apply {
            text = s; textSize = 15f; isChecked = value; setTextColor(fg)
            setPadding(0, dp(10), 0, dp(10))
        }
        sw.setOnCheckedChangeListener { btn, checked ->
            if (!checked) { onChange(false); return@setOnCheckedChangeListener }
            AlertDialog.Builder(this).setTitle("Emin misin?").setMessage(warning)
                .setPositiveButton("Aç") { _, _ -> onChange(true) }
                .setNegativeButton("Vazgeç") { _, _ -> btn.isChecked = false }
                .setOnCancelListener { btn.isChecked = false }
                .show()
        }
        return sw
    }

    private fun num(value: Float) = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        setText(value.toString().replace('.', ','))
        setTextColor(fg)
    }
}
