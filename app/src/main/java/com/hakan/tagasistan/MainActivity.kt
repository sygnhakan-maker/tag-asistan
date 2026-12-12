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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private val h = Handler(Looper.getMainLooper())
    private val tr = Locale("tr", "TR")
    private val REQ_BG = 31

    // renkler
    private val bgDark = Color.rgb(16, 16, 19)
    private val card = Color.rgb(32, 32, 37)
    private val fg = Color.rgb(238, 238, 240)
    private val dim = Color.rgb(150, 150, 158)
    private val green = Color.rgb(70, 200, 110)
    private val red = Color.rgb(235, 85, 85)
    private val blue = Color.rgb(70, 140, 240)

    private lateinit var content: FrameLayout
    private lateinit var statusTv: TextView
    private lateinit var updateBtn: Button
    private val tabButtons = mutableListOf<TextView>()
    private var tab = 0
    private var reportKind = 0

    // Vardiya sekmesindeki canlı alanlar
    private var shiftBtn: Button? = null
    private var liveNet: TextView? = null
    private var liveLine: TextView? = null
    private var dayNet: TextView? = null
    private var dayLine: TextView? = null
    private var lastOfferTv: TextView? = null
    private var pkgShort: TextView? = null

    private val ticker = object : Runnable {
        override fun run() { refreshLive(); h.postDelayed(this, 3000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        speaker = Speaker(this) { prefs.speechRate }
        Tracker.restore(this)
        window.statusBarColor = bgDark
        window.navigationBarColor = card

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bgDark) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(6))
        }
        header.addView(tv("✦ Asistan ${BuildConfigInfo.version(this)}", 22f, true))
        statusTv = tv("", 13f); header.addView(statusTv)
        updateBtn = button("Güncelleme var", blue) { doUpdate() }.apply { visibility = View.GONE }
        header.addView(updateBtn)
        root.addView(header)

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(card)
            setPadding(0, dp(4), 0, dp(4))
        }
        listOf("🚗\nVardiya", "📊\nRaporlar", "⛽\nGiderler", "⚙\nAyarlar").forEachIndexed { i, s ->
            val t = TextView(this).apply {
                text = s; gravity = Gravity.CENTER; textSize = 13f; setPadding(0, dp(6), 0, dp(6))
                setOnClickListener { showTab(i) }
            }
            tabButtons += t
            bar.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(bar)
        setContentView(root)
        showTab(0)
        if (intent?.action == Updater.ACTION_INSTALL) installPendingUpdate()
        checkUpdate(false)
        Thread { Reports.autoSave(this, includeToday = false) }.start()
    }

    override fun onResume() {
        super.onResume()
        h.post(ticker)
        // Ayardan geri dönüldüyse bekleyen güncellemeyi kur
        if (Updater.pendingApk != null) installPendingUpdate()
    }
    override fun onPause() { h.removeCallbacks(ticker); super.onPause() }
    override fun onDestroy() { speaker?.shutdown(); super.onDestroy() }

    private fun showTab(i: Int) {
        tab = i
        tabButtons.forEachIndexed { j, t ->
            t.setTextColor(if (j == i) fg else dim)
            t.setTypeface(null, if (j == i) Typeface.BOLD else Typeface.NORMAL)
        }
        shiftBtn = null; liveNet = null; liveLine = null; dayNet = null; dayLine = null; lastOfferTv = null; pkgShort = null
        val col = column()
        when (i) {
            0 -> buildShiftTab(col)
            1 -> buildReportsTab(col)
            2 -> buildExpensesTab(col)
            else -> buildSettingsTab(col)
        }
        content.removeAllViews()
        content.addView(ScrollView(this).apply { addView(col) })
        refreshLive()
    }

    // ------------------------------------------------------------ 1) Vardiya

    private fun buildShiftTab(col: LinearLayout) {
        shiftBtn = button("", green) { toggleShift() }.apply { textSize = 20f; setPadding(0, dp(18), 0, dp(18)) }
        col.addView(shiftBtn)

        val c1 = cardBox(); col.addView(c1)
        c1.addView(tv("BU VARDİYA", 12f, true, dim))
        liveNet = tv("", 38f, true); c1.addView(liveNet)
        liveLine = tv("", 14f, false, dim); c1.addView(liveLine)

        val c2 = cardBox(); col.addView(c2)
        c2.addView(tv("BUGÜN", 12f, true, dim))
        dayNet = tv("", 26f, true); c2.addView(dayNet)
        dayLine = tv("", 14f, false, dim); c2.addView(dayLine)

        val c3 = cardBox(); col.addView(c3)
        c3.addView(tv("SON TEKLİF", 12f, true, dim))
        lastOfferTv = tv("", 16f, true); c3.addView(lastOfferTv)

        val c4 = cardBox(); col.addView(c4)
        c4.addView(tv("MARTI PAKETİ", 12f, true, dim))
        pkgShort = tv("", 14f); c4.addView(pkgShort)
    }

    private fun refreshLive() {
        val on = isServiceEnabled()
        statusTv.text = (if (on) "● Asistan açık" else "● Asistan kapalı — Ayarlar → Kurulum") +
            (if (KeepAwakeService.running) (if (KeepAwakeService.gpsOn) " · GPS açık" else " · GPS yok") else "")
        statusTv.setTextColor(if (on) green else red)

        shiftBtn?.let {
            val active = KeepAwakeService.running
            it.text = if (active) "■  VARDİYAYI BİTİR" else "▶  VARDİYAYI BAŞLAT"
            tint(it, if (active) red else green)
        }
        liveNet?.let { tvNet ->
            val t = Reports.live(this)
            if (t == null) {
                tvNet.text = "—"; tvNet.setTextColor(dim)
                liveLine?.text = "Vardiya kapalı. Başlatınca GPS ile km ve kazanç canlı sayılır."
            } else {
                tvNet.text = money(t.net); tvNet.setTextColor(if (t.net >= 0) green else red)
                liveLine?.text = "${hm(t.onlineMin)} · ${km(t.gpsKm)} (boş ${km(t.emptyKm)}) · ${t.jobsDone} iş\n" +
                    "Saat başı ${money(t.netPerHour)} · brüt ${money(t.gross + t.bonus)} · yakıt −${money(t.fuelTl)}"
            }
        }
        dayNet?.let {
            val d = Reports.today(this)
            it.text = money(d.net); it.setTextColor(if (d.net >= 0) green else red)
            dayLine?.text = "${d.jobsDone} iş · ${km(d.gpsKm)} · ${hm(d.onlineMin)} · saat başı ${money(d.netPerHour)}"
        }
        lastOfferTv?.text = prefs.lastOffer.ifBlank { "Henüz teklif yok" }
        pkgShort?.text = prefs.pkgSummary()
    }

    private fun toggleShift() {
        val i = Intent(this, KeepAwakeService::class.java)
        if (KeepAwakeService.running) {
            startService(i.setAction(KeepAwakeService.ACTION_STOP))
            h.postDelayed({
                val s = KeepAwakeService.lastSummary
                if (s.isNotBlank()) AlertDialog.Builder(this).setTitle("Vardiya bitti").setMessage(s)
                    .setPositiveButton("Tamam", null)
                    .setNeutralButton("Günlük rapor") { _, _ -> reportKind = 0; showTab(1) }.show()
                refreshLive()
            }, 700)
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) toast("GPS ile km için konum izni ver (Ayarlar → Kurulum 2)")
            i.action = KeepAwakeService.ACTION_START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
            h.postDelayed({ refreshLive() }, 500)
        }
    }

    // ------------------------------------------------------------ 2) Raporlar

    private fun buildReportsTab(col: LinearLayout) {
        val seg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Bugün", "Bu hafta", "Bu ay").forEachIndexed { i, s ->
            val b = button(s, if (i == reportKind) blue else card) { reportKind = i; showTab(1) }
            b.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(4); topMargin = dp(10) }
            seg.addView(b)
        }
        col.addView(seg)
        val t = when (reportKind) { 0 -> Reports.today(this); 1 -> Reports.week(this); else -> Reports.month(this) }

        val c = cardBox(); col.addView(c)
        c.addView(tv(money(t.net), 36f, true, if (t.net >= 0) green else red))
        c.addView(tv("net · saat başı ${money(t.netPerHour)}", 14f, false, dim))
        if (t.otherExpenses > 0) c.addView(tv("Harcamalar sonrası cebinde: ${money(t.pocket)}", 15f, true, if (t.pocket >= 0) green else red))
        c.addView(tv(Reports.text(t), 14f).apply { typeface = Typeface.MONOSPACE; setPadding(0, dp(10), 0, 0) })

        col.addView(tv("Raporlar otomatik kaydedilir: vardiya bitince günlük, hafta ve ay dolunca haftalık ve aylık (İndirilenler/TagAsistan).", 12f, false, dim).apply { setPadding(0, dp(10), 0, 0) })
        col.addView(button("Paylaş", blue) {
            val files = Reports.export(this, t)
            toast("Kaydedildi: İndirilenler/TagAsistan")
            shareFiles(files, t.title)
        })

        val r = cardBox(); col.addView(r)
        r.addView(tv("ÖNERİLER", 12f, true, dim))
        Reports.recommendations(this).forEach { r.addView(tv("• $it", 14f).apply { setPadding(0, dp(4), 0, 0) }) }

        val j = cardBox(); col.addView(j)
        j.addView(tv("SON İŞLER", 12f, true, dim))
        val jobs = Store.readAll(this, Store.JOBS).takeLast(15).reversed()
        if (jobs.isEmpty()) j.addView(tv("Henüz kayıtlı iş yok", 14f, false, dim))
        val f = SimpleDateFormat("dd.MM HH:mm", tr)
        jobs.forEach { o ->
            val st = o.optString("status")
            val bonus = o.optDouble("bonus", 0.0)
            val line = "${f.format(Date(o.optLong("accepted")))} · ${money(o.optDouble("passenger", 0.0))}" +
                (if (bonus > 0) " +${money(bonus)}" else "") +
                " · ${km(o.optDouble("gpsPickupKm", 0.0) + o.optDouble("gpsTripKm", 0.0))}" +
                " · net ${money(o.optDouble("net", 0.0))}" + (if (st == "iptal") " · İPTAL" else "")
            j.addView(tv(line, 13f, false, if (st == "iptal") red else fg).apply { setPadding(0, dp(3), 0, 0) })
        }
    }

    private fun shareFiles(files: List<File>, title: String) {
        val uris = ArrayList(files.map { ShareProvider.uriFor(it) })
        val clip = ClipData.newRawUri(title, uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, title)
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Raporu gönder"))
    }

    // ------------------------------------------------------------ 3) Giderler

    private fun buildExpensesTab(col: LinearLayout) {
        val c = cardBox(); col.addView(c)
        c.addView(tv("YAKIT", 12f, true, dim))
        c.addView(tv("₺${f2(prefs.fuelPrice)}/L · ${f1(prefs.consumption)} L/100 km → ₺${f2(prefs.fuelTlPerKm)}/km", 16f, true))
        c.addView(label("Tüketim (L/100 km, göstergeden)"))
        val cons = num(prefs.consumption); c.addView(cons)
        c.addView(label("Yakıt alımı: litre"))
        val lit = num(null); c.addView(lit)
        c.addView(label("Yakıt alımı: ödenen TL"))
        val amt = num(null); c.addView(amt)
        c.addView(button("⛽  Kaydet", green) {
            fun v(e: EditText) = e.text.toString().replace(',', '.').toFloatOrNull()
            v(cons)?.let { prefs.consumption = it }
            val l = v(lit); val a = v(amt)
            if (l != null && a != null && l > 0 && a > 0) {
                prefs.refuel(l, a); Recorder.log(this, "YAKIT", "$l L · ₺$a"); toast("Yakıt kaydedildi")
            } else toast("Tüketim kaydedildi")
            showTab(2)
        })
        if (prefs.refuelHistory.isNotBlank()) {
            c.addView(tv("Son alımlar:\n" + prefs.refuelHistory.lines().take(5).joinToString("\n"), 13f, false, dim))
        }

        // --- Harcamalar
        val e = cardBox(); col.addView(e)
        e.addView(tv("HARCAMALAR (BUGÜN)", 12f, true, dim))
        val todayExp = Expenses.list(this, Reports.dayStart())
        val others = todayExp.filter { it.optString("category") != "Yakıt" }.sumOf { it.optDouble("amount", 0.0) }
        e.addView(tv("Yakıt hariç: ${money(others)}", 18f, true))
        e.addView(tv("Vardiya açıkken Enpara harcama bildirimleri otomatik eklenir. Nakit harcamaları aşağıdan ekle.", 12f, false, dim))
        val f = SimpleDateFormat("HH:mm", tr)
        todayExp.takeLast(12).reversed().forEach { o ->
            e.addView(tv("${f.format(Date(o.optLong("t")))} · ${money(o.optDouble("amount", 0.0))} · ${o.optString("category")}" +
                (if (o.optString("source") == "banka") " · " + o.optString("note").take(40) else ""), 13f).apply { setPadding(0, dp(3), 0, 0) })
        }
        e.addView(label("Tutar (TL)"))
        val ea = num(null); e.addView(ea)
        e.addView(label("Kategori seç ve ekle:"))
        Expenses.CATEGORIES.filter { it != "Martı" }.chunked(3).forEach { row ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { cat ->
                val b = button(cat, card) {
                    val a = ea.text.toString().replace(',', '.').toDoubleOrNull()
                    if (a == null || a <= 0) { toast("Önce tutarı yaz"); return@button }
                    Expenses.add(this, a, cat, "elle", "elle"); toast("$cat ₺${a.roundToInt()} eklendi"); showTab(2)
                }
                b.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = dp(4); topMargin = dp(6) }
                r.addView(b)
            }
            e.addView(r)
        }

        val p = cardBox(); col.addView(p)
        p.addView(tv("MARTI PAKETİ", 12f, true, dim))
        p.addView(tv(prefs.pkgSummary(), 16f, true, if (prefs.pkgAmortized) green else fg))
        if (prefs.packageTlPerKm > 0f) {
            p.addView(tv("Paket payı: ₺${f2(prefs.packageTlPerKm)}/km (haftalık ~${prefs.expectedKmPerWeek.roundToInt()} km üzerinden)", 13f, false, dim))
        }
        p.addView(label("Paket tutarı (TL)"))
        val pa = num(prefs.pkgAmount); p.addView(pa)
        fun start(type: String) {
            val a = pa.text.toString().replace(',', '.').toFloatOrNull() ?: prefs.pkgAmount
            AlertDialog.Builder(this).setMessage("$type paket ₺${a.toInt()} şimdi başlasın mı?")
                .setPositiveButton("Evet") { _, _ ->
                    prefs.startPackage(a, type); Recorder.log(this, "PAKET", "Yeni $type ₺$a"); showTab(2)
                }.setNegativeButton("Vazgeç", null).show()
        }
        p.addView(button("Haftalık paket aldım", blue) { start("haftalık") })
        p.addView(button("Günlük paket aldım", card) { start("günlük") })
        p.addView(tv("Haftalık km, vardiyalardaki GPS ölçümünden otomatik hesaplanır (en az 7 günlük veri olunca).", 12f, false, dim))
        if (prefs.pkgHistory.isNotBlank()) p.addView(tv("Önceki paketler:\n" + prefs.pkgHistory, 13f, false, dim))
    }

    // ------------------------------------------------------------ 4) Ayarlar

    private fun buildSettingsTab(col: LinearLayout) {
        col.addView(section("Kurulum"))
        col.addView(button("1) Erişilebilirlik: Asistan'ı aç", card) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Yüklü uygulamalar → TAG Asistan → Aç")
        })
        col.addView(button("2) İzinleri ver (konum, arama, mikrofon, bildirim)", card) { askPermissions() })
        col.addView(button("Üstte göster izni" + (if (Settings.canDrawOverlays(this)) " ✓" else ""), card) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        col.addView(button("Pil: kısıtlamasız yap", card) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        })
        col.addView(button("3) Sesi dene", card) {
            speaker?.say(OfferParser.evaluate(Offer(506.0, 10.7, 14.0, 12, 26, 50.0), prefs).speech())
        })
        col.addView(button("Metin okuma motoru (Google seç)", card) {
            try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            catch (_: Exception) { toast("Ayarlar → Genel yönetim → Metin okuma") }
        })

        col.addView(section("Ses ve baloncuk"))
        col.addView(sw("Teklifleri sesli söyle", prefs.speakOffers) { prefs.speakOffers = it })
        col.addView(sw("Yüzen 'Asistan' baloncuğu (sadece vardiya açıkken)", prefs.bubble) {
            prefs.bubble = it; MartiAccessibilityService.instance?.applyPrefs()
        })
        col.addView(sw("Yolcu aramalarını telefon hoparlöründen yap (Android Auto yerine)", prefs.callOnSpeaker) { prefs.callOnSpeaker = it })
        col.addView(label("Konuşma hızı (1,0 normal · 1,4 hızlı)"))
        val rate = num(prefs.speechRate); col.addView(rate)

        if (Features.MARTI_AUTOMATION) {
            col.addView(section("Perde"))
            col.addView(tv("Vardiya açıkken Martı'nın ve arama ekranının üstünü kilit ekranı gibi görünen bir ekranla örter. Kabul, yol tarifi, arama, kod ve bitir perdeden yapılır. Yukarı kaydırınca Haritalar açılır; baloncuğa dokununca perde geri gelir. Selfie ekranında perde kendiliğinden kalkar.", 13f, false, dim))
            col.addView(sw("Perde modu", prefs.cover) {
                prefs.cover = it; MartiAccessibilityService.instance?.applyPrefs()
            })
            col.addView(button("Perde arka planı: galeriden resim seç", card) {
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                    }, REQ_BG)
                } catch (_: Exception) { toast("Galeri açılamadı") }
            })
            col.addView(button("Perde arka planını varsayılana döndür", card) {
                File(filesDir, Cover.BG_FILE).delete()
                MartiAccessibilityService.instance?.applyPrefs()
                toast("Varsayılan arka plan")
            })

            col.addView(section("Yolcuya varınca"))
            col.addView(sw("Yolcuya yaklaşınca Adresteyim'e otomatik bas", prefs.autoArrive) { prefs.autoArrive = it })
            col.addView(label("Kaç metre kala (100–300)"))
            val arriveE = num(prefs.arriveMeters); col.addView(arriveE)
            col.addView(button("Mesafeyi kaydet", card) {
                val v = arriveE.text.toString().replace(',', '.').toFloatOrNull()
                if (v != null) { prefs.arriveMeters = v.coerceIn(50f, 500f); toast("${prefs.arriveMeters.roundToInt()} m kaydedildi") }
            })
            col.addView(sw("Adresteyim'den sonra yolcuyu hoparlörden ara", prefs.callOnArrive) { prefs.callOnArrive = it })
            col.addView(sw("Kodu sesle al (mikrofon)", prefs.voiceCode) { prefs.voiceCode = it })
            col.addView(sw("Selfie'yi perdeden çıkmadan çek (kamera penceresi + otomatik çekim)", prefs.autoSelfie) { prefs.autoSelfie = it })
            col.addView(tv(
                if (prefs.linkSeen) "Martı'nın Yol Tarifi bağlantısı TAG Asistan'a geliyor ✓ (kesin konum)"
                else "Daha kesin konum için: Martı'da Yol Tarifi'ne bas, çıkan listede \"TAG Asistan (rota)\" ve \"Her zaman\" seç. Seçilmezse adres kullanılır.",
                13f, false, dim))

            col.addView(section("Otomasyon (kişisel)"))
            col.addView(sw("Talep bildirimi gelince teklifi öne getir (ekran kapalıysa uyandırır)", prefs.openOfferNotification) { prefs.openOfferNotification = it })
            col.addView(swConfirm("Kârlı ve makul işleri otomatik kabul et (vardiya açıkken)", prefs.autoAccept,
                "Otomatik kabul, Martı'nın kabul butonuna senin yerine basar. Martı bunu fark ederse hesabın askıya alınabilir. Kabulden önce ${prefs.acceptDelaySec.roundToInt()} sn beklenir ve sesli söylenir; perdede GEÇ'e ya da baloncuğa dokunursan iptal olur. Sen ekrana dokunuyorsan ya da teklif değişirse basmaz. Açılsın mı?"
            ) { prefs.autoAccept = it })
            col.addView(sw("Yolculuk sürerken gelen sıradaki işleri de otomatik kabul et", prefs.autoAcceptQueued) { prefs.autoAcceptQueued = it })
            col.addView(sw("Kabulden sonra Yol Tarifi'ne bas", prefs.autoRoute) { prefs.autoRoute = it })
            col.addView(sw("Haritalar'da Başla'ya bas", prefs.autoStartNav) { prefs.autoStartNav = it })
            col.addView(sw("Navigasyon başlayınca Martı'yı öne getir (Android Auto)", prefs.bringMartiBack) { prefs.bringMartiBack = it })
            col.addView(sw("Kabulden sonra yolcuyu ara", prefs.autoCall) { prefs.autoCall = it })
        }

        col.addView(section("Kâr eşikleri (net TL/km)"))
        col.addView(tv("Net = ücret/km − yakıt/km − paket/km (paket çıkana kadar)", 13f, false, dim))
        val cost = prefs.fuelTlPerKm + prefs.packageTlPerKm
        val gross = cardBox(); col.addView(gross)
        gross.addView(tv("ŞU AN BİR TEKLİFİN OLMASI GEREKEN", 12f, true, dim))
        gross.addView(tv("Makul: en az ${(prefs.minNetPerKm + cost).roundToInt()} TL/km\nKârlı: en az ${(prefs.goodNetPerKm + cost).roundToInt()} TL/km", 18f, true))
        gross.addView(tv("Yakıt ₺${f2(prefs.fuelTlPerKm)}/km" +
            (if (prefs.packageTlPerKm > 0f) " + paket ₺${f2(prefs.packageTlPerKm)}/km" else "") +
            " dahil. Tüketim, yakıt fiyatı ya da paket değişince kendiliğinden güncellenir.", 12f, false, dim))
        col.addView(label("Makul iş: en az")); val minE = num(prefs.minNetPerKm); col.addView(minE)
        col.addView(label("Kârlı iş: en az")); val goodE = num(prefs.goodNetPerKm); col.addView(goodE)
        col.addView(label("Yolcu en fazla kaç km uzakta")); val pickE = num(prefs.maxPickupKm); col.addView(pickE)
        col.addView(button("Kaydet", green) {
            fun v(e: EditText, d: Float) = e.text.toString().replace(',', '.').toFloatOrNull() ?: d
            prefs.speechRate = v(rate, prefs.speechRate).coerceIn(0.6f, 2.5f)
            prefs.minNetPerKm = v(minE, prefs.minNetPerKm)
            prefs.goodNetPerKm = v(goodE, prefs.goodNetPerKm)
            prefs.maxPickupKm = v(pickE, prefs.maxPickupKm)
            toast("Kaydedildi")
            showTab(3)
        })

        col.addView(section("Kayıt tutucu"))
        col.addView(tv("Martı, Haritalar, arama ve banka bildirimlerinde olanları telefona kaydeder (banka ekran görüntüsü alınmaz). Gün sonunda paylaş ile Claude'a gönder.", 13f, false, dim))
        col.addView(sw("Kayıt tutucu", prefs.recorder) { prefs.recorder = it })
        col.addView(sw("Ekran görüntüsü de al", prefs.screenshots) { prefs.screenshots = it })
        col.addView(tv("Kayıt: ${Recorder.sizeKb(this)} KB · ${Recorder.shotCount(this)} görüntü", 13f, false, dim))
        col.addView(button("Kayıtları paylaş (zip)", blue) { shareZip() })
        col.addView(button("Kayıtları temizle", card) {
            AlertDialog.Builder(this).setMessage("Kayıt tutucu dosyaları silinsin mi? (Raporlar ve işler silinmez)")
                .setPositiveButton("Sil") { _, _ -> Recorder.clear(this); showTab(3) }
                .setNegativeButton("Vazgeç", null).show()
        })

        col.addView(section("Güncelleme"))
        col.addView(button("Güncellemeleri kontrol et", card) { checkUpdate(true) })

        col.addView(section("Son görülen uygulamalar"))
        col.addView(tv(prefs.lastPackages.ifBlank { "-" }, 12f, false, dim))
    }

    // ------------------------------------------------------------ güncelleme

    private fun checkUpdate(loud: Boolean) {
        Thread {
            val info = Updater.check(this)
            runOnUiThread {
                if (info != null) {
                    updateBtn.text = "⬇  Güncelleme var: v${info.name} — dokun"
                    updateBtn.visibility = View.VISIBLE
                } else if (loud) toast("En son sürümü kullanıyorsun")
            }
        }.start()
    }

    private fun doUpdate() {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            toast("Bir kere izin ver: 'Bu kaynaktan izin ver'i aç, geri dön ve tekrar dokun")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        updateBtn.text = "İndiriliyor…"
        Thread {
            val f = Updater.download(this)
            runOnUiThread {
                if (f == null) {
                    updateBtn.text = "İndirilemedi — tekrar dokun"
                } else if (Updater.isSamsung()) {
                    updateBtn.text = "İndirildi — kurulum bekliyor"
                    askAutoBlocker(f)
                } else {
                    updateBtn.text = "Kurulum açılıyor…"
                    Updater.install(this, f)
                }
            }
        }.start()
    }

    /** Samsung Otomatik Engelleyici açıksa kurulum engellenir: ayara götür, kapatınca kendiliğinden kur. */
    private fun askAutoBlocker(f: File) {
        AlertDialog.Builder(this)
            .setTitle("Güncelleme indirildi")
            .setMessage("Kurulum için Otomatik Engelleyici kapalı olmalı.\n\n" +
                "Ayara götürüyorum: Otomatik Engelleyici'yi kapat. Kapattığın an kurulum kendiliğinden açılır " +
                "(açılmazsa geri tuşuyla buraya dön, yine kurulur).")
            .setPositiveButton("Ayara git") { _, _ ->
                Updater.openAutoBlocker(this, f)
                toast("Otomatik Engelleyici'yi kapat")
            }
            .setNeutralButton("Zaten kapalı, kur") { _, _ ->
                updateBtn.text = "Kurulum açılıyor…"
                Updater.install(this, f)
            }
            .setNegativeButton("Sonra", null)
            .show()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.action == Updater.ACTION_INSTALL) installPendingUpdate()
    }

    private fun installPendingUpdate() {
        if (Updater.installPending(this)) updateBtn.text = "Kurulum açılıyor…"
    }

    // ------------------------------------------------------------ ortak

    private fun shareZip() {
        val zip = Recorder.exportZip(this)
        if (zip == null) { toast("Zip oluşturulamadı"); return }
        val uri = ShareProvider.uriFor(zip)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, zip.name)
            clipData = ClipData.newRawUri(zip.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Kayıtları gönder"))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_BG || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.openInputStream(uri)?.use { inp ->
                File(filesDir, Cover.BG_FILE).outputStream().use { inp.copyTo(it) }
            }
            MartiAccessibilityService.instance?.applyPrefs()
            toast("Perde arka planı değişti")
        } catch (e: Exception) {
            toast("Resim alınamadı: ${e.message}")
        }
    }

    private fun askPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.CALL_PHONE, Manifest.permission.RECORD_AUDIO,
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

    // ------------------------------------------------------------ görünüm yardımcıları

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun money(v: Double) = "₺" + String.format(tr, "%,d", v.roundToInt())
    private fun km(v: Double) = String.format(tr, "%.1f km", v)
    private fun hm(m: Long) = "${m / 60} sa ${m % 60} dk"
    private fun f1(v: Float) = String.format(tr, "%.1f", v)
    private fun f2(v: Float) = String.format(tr, "%.2f", v)

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), dp(30))
    }

    private fun tv(s: String, size: Float, bold: Boolean = false, color: Int = fg) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun section(s: String) = tv(s, 17f, true).apply { setPadding(0, dp(20), 0, dp(6)) }
    private fun label(s: String) = tv(s, 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) }

    private fun cardBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply { setColor(card); cornerRadius = dp(16).toFloat() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    private fun tint(b: Button, color: Int) {
        b.background = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }
    }

    private fun button(s: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 15f; setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        tint(this, color)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
        setOnClickListener { onClick() }
    }

    private fun sw(s: String, value: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = s; textSize = 15f; isChecked = value; setTextColor(fg)
        setPadding(0, dp(10), 0, dp(10))
        setOnCheckedChangeListener { _, c -> onChange(c) }
    }

    private fun swConfirm(s: String, value: Boolean, warning: String, onChange: (Boolean) -> Unit): Switch {
        val sw = Switch(this).apply {
            text = s; textSize = 15f; isChecked = value; setTextColor(fg); setPadding(0, dp(10), 0, dp(10))
        }
        sw.setOnCheckedChangeListener { btn, c ->
            if (!c) { onChange(false); return@setOnCheckedChangeListener }
            AlertDialog.Builder(this).setTitle("Emin misin?").setMessage(warning)
                .setPositiveButton("Aç") { _, _ -> onChange(true) }
                .setNegativeButton("Vazgeç") { _, _ -> btn.isChecked = false }
                .setOnCancelListener { btn.isChecked = false }.show()
        }
        return sw
    }

    private fun num(value: Float?) = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        if (value != null) setText(value.toString().replace('.', ','))
        setTextColor(fg); setHintTextColor(dim)
    }
}
