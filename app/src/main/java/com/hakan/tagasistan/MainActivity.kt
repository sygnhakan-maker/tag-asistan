package com.hakan.tagasistan

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null

    private lateinit var status: TextView
    private lateinit var lastOffer: TextView
    private lateinit var packages: TextView
    private lateinit var awakeBtn: Button

    private lateinit var minEt: EditText
    private lateinit var goodEt: EditText
    private lateinit var fuelEt: EditText
    private lateinit var pickupEt: EditText
    private lateinit var pkgEt: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        speaker = Speaker(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val pad = dp(16)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(col) })

        col.addView(title("TAG Asistan"))
        status = text("")
        col.addView(status)

        col.addView(section("Son teklif"))
        lastOffer = text("Henüz teklif okunmadı").apply {
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
        }
        col.addView(lastOffer)

        col.addView(section("1. Kurulum"))
        col.addView(button("Erişilebilirlik ayarlarını aç") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Listede 'TAG Asistan - teklif okuyucu'yu bulup aç")
        })
        col.addView(button("İzinleri ver (bildirim, arama, konum)") { askPermissions() })
        col.addView(button("Sesli okumayı dene") {
            val demo = Offer(312.0, 2.0, 8.4, null)
            speaker?.say(OfferParser.evaluate(demo, prefs).speech())
        })

        col.addView(section("2. Sürüş"))
        awakeBtn = button("") { toggleAwake() }
        col.addView(awakeBtn)
        col.addView(switch("Teklifleri sesli oku", prefs.speakOffers) { prefs.speakOffers = it })
        col.addView(switch("Ekranda yolcu numarası görünürse otomatik ara", prefs.autoCall) {
            prefs.autoCall = it
        })

        col.addView(section("3. Kâr ayarları"))
        minEt = number("En az TL/km (altı: değmez)", prefs.minTlPerKm)
        goodEt = number("Çok iyi TL/km", prefs.goodTlPerKm)
        fuelEt = number("Yakıt maliyeti TL/km", prefs.fuelTlPerKm)
        pickupEt = number("Yolcuya en fazla km", prefs.maxPickupKm)
        col.addView(label("En az TL/km (altı: değmez)")); col.addView(minEt)
        col.addView(label("Çok iyi TL/km")); col.addView(goodEt)
        col.addView(label("Yakıt maliyeti TL/km")); col.addView(fuelEt)
        col.addView(label("Yolcuya en fazla km")); col.addView(pickupEt)
        pkgEt = EditText(this).apply {
            hint = "Martı paket adı parçaları (virgülle)"
            setText(prefs.packageFilter)
        }
        col.addView(label("Takip edilen uygulama (paket adında geçen kelimeler)"))
        col.addView(pkgEt)
        col.addView(button("Ayarları kaydet") { save() })

        col.addView(section("4. Keşif kaydı"))
        col.addView(text("Açıkken Martı ekranındaki yazılar telefonda bir dosyaya kaydedilir. Bir gün kullanıp kaydı Claude'a gönder; teklif ekranı ona göre ayarlanacak."))
        col.addView(switch("Keşif modu", prefs.discoveryMode) { prefs.discoveryMode = it })
        col.addView(button("Kaydı paylaş") { shareLog() })
        col.addView(button("Kaydı temizle") {
            LogStore.clear(this); toast("Kayıt temizlendi"); refresh()
        })

        col.addView(section("Son görülen uygulamalar"))
        packages = text("")
        col.addView(packages)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        speaker?.shutdown()
        super.onDestroy()
    }

    private fun refresh() {
        val on = isServiceEnabled()
        status.text = if (on) "✅ Teklif okuyucu açık" else "❌ Teklif okuyucu kapalı. Önce erişilebilirlik ayarından aç."
        status.setTextColor(if (on) Color.rgb(0, 120, 0) else Color.rgb(180, 0, 0))
        lastOffer.text = prefs.lastOffer.ifBlank { "Henüz teklif okunmadı" }
        packages.text = prefs.lastPackages.ifBlank { "-" } +
            "\n\nKayıt boyutu: ${LogStore.size(this) / 1024} KB"
        awakeBtn.text = if (KeepAwakeService.running) "Ekranı açık tutmayı KAPAT" else "Ekranı açık tut (sürüşe başla)"
    }

    private fun toggleAwake() {
        val i = Intent(this, KeepAwakeService::class.java)
        if (KeepAwakeService.running) {
            startService(i.setAction(KeepAwakeService.ACTION_STOP))
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
        }
        awakeBtn.postDelayed({ refresh() }, 400)
    }

    private fun save() {
        fun f(et: EditText, def: Float) = et.text.toString().replace(',', '.').toFloatOrNull() ?: def
        prefs.minTlPerKm = f(minEt, prefs.minTlPerKm)
        prefs.goodTlPerKm = f(goodEt, prefs.goodTlPerKm)
        prefs.fuelTlPerKm = f(fuelEt, prefs.fuelTlPerKm)
        prefs.maxPickupKm = f(pickupEt, prefs.maxPickupKm)
        prefs.packageFilter = pkgEt.text.toString().ifBlank { "marti,tag" }
        toast("Kaydedildi")
    }

    private fun shareLog() {
        val log = LogStore.read(this)
        if (log.isBlank()) {
            toast("Kayıt boş. Önce Martı'yı keşif modu açıkken kullan.")
            return
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "TAG Asistan keşif kaydı")
            putExtra(Intent.EXTRA_TEXT, log)
        }
        startActivity(Intent.createChooser(send, "Kaydı gönder"))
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
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val me = ComponentName(this, MartiAccessibilityService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    // --- küçük görünüm yardımcıları ---
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun title(s: String) = TextView(this).apply {
        text = s; textSize = 26f; setTypeface(typeface, Typeface.BOLD)
    }

    private fun section(s: String) = TextView(this).apply {
        text = s; textSize = 18f; setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(6))
    }

    private fun label(s: String) = TextView(this).apply { text = s; textSize = 14f }

    private fun text(s: String) = TextView(this).apply { text = s; textSize = 15f }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; setOnClickListener { onClick() }
    }

    private fun switch(s: String, value: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = s; textSize = 15f; isChecked = value
        setPadding(0, dp(8), 0, dp(8))
        setOnCheckedChangeListener { _, checked -> onChange(checked) }
    }

    private fun number(hintText: String, value: Float) = EditText(this).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        setText(value.toString().replace('.', ','))
    }
}
