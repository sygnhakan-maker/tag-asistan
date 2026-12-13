package com.hakan.tagasistan

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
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
    private val REQ_RESTORE = 32

    // renkler (kurumsal tema: Ui.kt)
    private val bgDark = Ui.BG
    private val card = Ui.SURFACE2
    private val fg = Ui.FG
    private val dim = Ui.MUTED
    private val green = Ui.SUCCESS
    private val red = Ui.DANGER
    private val blue = Ui.ACCENT

    private lateinit var content: FrameLayout
    private lateinit var statusTv: TextView
    private lateinit var updateBtn: Button
    private val tabButtons = mutableListOf<TextView>()
    private val tabIcons = mutableListOf<Ico>()
    private val tabBars = mutableListOf<View>()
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
        window.navigationBarColor = Ui.SURFACE

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bgDark) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(8))
        }
        // Marka satırı: logo + ad + sürüm
        val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = android.widget.ImageView(this).apply {
            background = Ui.shape(this@MainActivity, Ui.ACCENT, 14f)
            setImageDrawable(Ico(Ico.Kind.ROUTE, Color.WHITE, 2.1f))
            val pd = dp(8); setPadding(pd, pd, pd, pd)
        }
        brand.addView(logo, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(tv("TAG Asistan", 19f, true).apply { typeface = Ui.MEDIUM })
        names.addView(tv("Sürücü asistanı · ${BuildConfigInfo.version(this)}", 12.5f, false, dim))
        brand.addView(names, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(brand)
        statusTv = tv("", 12.5f).apply {
            typeface = Ui.MEDIUM
            background = Ui.shape(this@MainActivity, Ui.SURFACE, 20f)
            setPadding(dp(12), dp(7), dp(14), dp(7))
            compoundDrawablePadding = dp(8)
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(statusTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        updateBtn = button("Güncelleme var", blue) { doUpdate() }.apply { visibility = View.GONE }
        header.addView(updateBtn)
        root.addView(header)

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(View(this).apply { setBackgroundColor(Ui.BORDER) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Ui.SURFACE)
            setPadding(0, 0, 0, dp(6))
        }
        listOf(
            "Vardiya" to Ico.Kind.WHEEL, "Raporlar" to Ico.Kind.CHART,
            "Giderler" to Ico.Kind.FUEL, "Ayarlar" to Ico.Kind.SLIDERS,
        ).forEachIndexed { i, (name, kind) ->
            val ico = Ui.icon(this, kind, dim, 22f)
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = Ui.pressable(this@MainActivity, Ui.SURFACE, 0f)
                setOnClickListener { showTab(i) }
            }
            val ind = View(this).apply { setBackgroundColor(Color.TRANSPARENT) }
            cell.addView(ind, LinearLayout.LayoutParams(dp(28), dp(2)))
            val t = TextView(this).apply {
                text = name; gravity = Gravity.CENTER; textSize = 11.5f; typeface = Ui.MEDIUM
                setCompoundDrawablesRelative(null, ico, null, null)
                compoundDrawablePadding = dp(4)
                setPadding(0, dp(8), 0, dp(2))
            }
            cell.addView(t)
            tabButtons += t; tabIcons += ico; tabBars += ind
            bar.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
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
            val on = j == i
            t.setTextColor(if (on) fg else dim)
            tabIcons[j].setColor(if (on) Ui.ACCENT else dim)
            tabBars[j].setBackgroundColor(if (on) Ui.ACCENT else Color.TRANSPARENT)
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
        shiftBtn = button("", green) {
            // Vardiyayı yanlışlıkla bitirmemek için onay iste.
            if (KeepAwakeService.running) {
                AlertDialog.Builder(this)
                    .setTitle("Vardiya bitsin mi?")
                    .setMessage("Vardiya kapanır, rapor yazılır.")
                    .setPositiveButton("Bitir") { _, _ -> toggleShift() }
                    .setNegativeButton("Vazgeç", null)
                    .show()
            } else toggleShift()
        }.apply {
            textSize = 17f; setPadding(dp(24), dp(18), dp(24), dp(18))
        }
        col.addView(shiftBtn)

        val c1 = cardBox(); col.addView(c1)
        c1.addView(cap("BU VARDİYA"))
        liveNet = tv("", 38f, true); c1.addView(liveNet)
        liveLine = tv("", 14f, false, dim); c1.addView(liveLine)

        val c2 = cardBox(); col.addView(c2)
        c2.addView(cap("BUGÜN"))
        dayNet = tv("", 26f, true); c2.addView(dayNet)
        dayLine = tv("", 14f, false, dim); c2.addView(dayLine)

        val c3 = cardBox(); col.addView(c3)
        c3.addView(cap("SON TEKLİF"))
        lastOfferTv = tv("", 16f, true); c3.addView(lastOfferTv)

        val c4 = cardBox(); col.addView(c4)
        c4.addView(cap("MARTI PAKETİ"))
        pkgShort = tv("", 14f); c4.addView(pkgShort)
    }

    private fun refreshLive() {
        val on = isServiceEnabled()
        statusTv.text = (if (on) "Asistan etkin" else "Asistan kapalı · Ayarlar > Kurulum") +
            (if (KeepAwakeService.running) (if (KeepAwakeService.gpsOn) " · GPS açık" else " · GPS yok") else "")
        statusTv.setTextColor(fg)
        statusTv.setCompoundDrawablesRelative(Ui.icon(this, Ico.Kind.DOT, if (on) green else red, 12f), null, null, null)

        shiftBtn?.let {
            val active = KeepAwakeService.running
            it.text = if (active) "Vardiyayı bitir" else "Vardiyayı başlat"
            it.setCompoundDrawablesRelative(Ui.icon(this, if (active) Ico.Kind.STOP else Ico.Kind.PLAY, Color.WHITE, 20f), null, null, null)
            it.compoundDrawablePadding = dp(10)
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

    private fun toggleShift(force: Boolean = false) {
        val i = Intent(this, KeepAwakeService::class.java)
        if (KeepAwakeService.running && !force && Tracker.phase != Tracker.Phase.NONE) {
            // İş sürerken vardiya biterse o işin km'si ve kazancı eksik yazılır
            AlertDialog.Builder(this).setTitle("Süren bir yolculuk var")
                .setMessage("Vardiyayı şimdi bitirirsen bu işin km ve kazancı eksik hesaplanır. Yolculuk bitince bitirmen daha doğru.")
                .setPositiveButton("Vazgeç", null)
                .setNegativeButton("Yine de bitir") { _, _ -> toggleShift(force = true) }.show()
            return
        }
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

        col.addView(tv("Raporlar otomatik kaydedilir: vardiya bitince günlük, hafta ve ay dolunca haftalık ve aylık (Belgeler/Asistan/Raporlar; kayıt zip'leri Belgeler/Asistan/Debug).", 12f, false, dim).apply { setPadding(0, dp(10), 0, 0) })
        col.addView(button("Asistan klasörünü aç", card) { openAsistanFolder() })
        col.addView(button("Paylaş", blue) {
            val files = Reports.export(this, t)
            toast("Kaydedildi: Belgeler/Asistan/Raporlar")
            shareFiles(files, t.title)
        })

        col.addView(button("Yapay zekâ yorumu", card) {
            if (!Gemini.ready(prefs)) { toast("Ayarlar > Yapay zekâ bölümüne Gemini anahtarını gir"); return@button }
            toast("Yorumlanıyor…")
            Gemini.ask(this, prefs, Gemini.REPORT_SYSTEM, Reports.text(t)) { out ->
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Yapay zekâ yorumu · ${t.title}")
                        .setMessage(out ?: "Cevap alınamadı.").setPositiveButton("Tamam", null).show()
                }
            }
        })

        val r = cardBox(); col.addView(r)
        r.addView(cap("ÖNERİLER"))
        Reports.recommendations(this).forEach { r.addView(tv("• $it", 14f).apply { setPadding(0, dp(4), 0, 0) }) }

        val j = cardBox(); col.addView(j)
        j.addView(cap("SON İŞLER"))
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
        c.addView(cap("YAKIT"))
        c.addView(tv("₺${f2(prefs.fuelPrice)}/L · ${f1(prefs.consumption)} L/100 km → ₺${f2(prefs.fuelTlPerKm)}/km", 16f, true))
        c.addView(label("Tüketim (L/100 km, göstergeden)"))
        val cons = num(prefs.consumption); c.addView(cons)
        c.addView(label("Yakıt alımı: litre"))
        val lit = num(null); c.addView(lit)
        c.addView(label("Yakıt alımı: ödenen TL"))
        val amt = num(null); c.addView(amt)
        c.addView(button("Yakıtı kaydet", green) {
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
        e.addView(cap("HARCAMALAR (BUGÜN)"))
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
                // Üçlü sırada uzun ad ("Köprü/Otoyol") tek satıra sığsın
                b.textSize = 13f; b.maxLines = 1; b.setPadding(dp(4), dp(12), dp(4), dp(12))
                b.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = dp(4); topMargin = dp(6) }
                r.addView(b)
            }
            e.addView(r)
        }

        val p = cardBox(); col.addView(p)
        p.addView(cap("MARTI PAKETİ"))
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

    /** Ayarlar: -1 başlık listesi, 0.. alt sayfa. */
    private var settingsPage = -1
    private var settingsQuery = ""

    private class SetPage(val title: String, val keys: String, val summary: () -> String)

    private fun onOff(b: Boolean) = if (b) "açık" else "kapalı"

    private fun settingsPages(): List<SetPage> = listOf(
        SetPage("Kurulum ve izinler", "izin erişilebilirlik pil konum bildirim üstte göster kurulum") {
            if (isServiceEnabled()) "Asistan etkin" else "Asistan kapalı · önce buradan aç" },
        SetPage("Teklifler ve kabul", "teklif kabul otomatik eşik kâr makul km bildirim sıradaki") {
            "Otomatik kabul ${onOff(prefs.autoAccept)} · makul ${f1(prefs.minNetPerKm)} · kârlı ${f1(prefs.goodNetPerKm)} TL/km" },
        SetPage("Yolcuyla iletişim", "yolcu mesaj arama adresteyim kod selfie whatsapp yapay zekâ gemini anahtar cevap ses hoparlör bluetooth kulaklık android auto") {
            "Adresteyim ${onOff(prefs.autoArrive)} · WhatsApp ${onOff(prefs.whatsappAuto)} · yapay zekâ ${onOff(prefs.aiReplies)}" },
        SetPage("Gelen aramalar", "arama çağrı gelen martı hattı 0850 sms rehber reddet ses hoparlör bluetooth kulaklık android auto") {
            "Arama yönetimi ${onOff(prefs.callGuard)} · Martı hattı ${prefs.martiLine}" },
        SetPage("Perde ve baloncuk", "perde kilit ekranı arka plan resim baloncuk balon") {
            "Perde ${onOff(prefs.cover)} · baloncuk ${onOff(prefs.bubble)}" },
        SetPage("Ses ve konuşma", "ses konuşma hız hoparlör sesli oku motor") {
            "Teklif okuma ${onOff(prefs.speakOffers)} · hız ${f1(prefs.speechRate)}" },
        SetPage("Rota ve navigasyon", "rota yol tarifi harita navigasyon köprü fsm ücretli başla") {
            "Yol tarifi ${onOff(prefs.autoRoute)} · kendi rota planım ${onOff(prefs.ownRoute)}" },
        SetPage("Kayıtlar ve gizlilik", "kayıt zip debug ekran görüntüsü gizlilik klasör temizle paylaş") {
            "Kayıt tutucu ${onOff(prefs.recorder)} · ${Recorder.sizeKb(this)} KB" },
        SetPage("Güncelleme ve hakkında", "güncelleme sürüm hakkında") { BuildConfigInfo.version(this) },
    )

    /** Yazı alanı: her değişiklik anında kaydedilir, ayrı Kaydet düğmesi yoktur. */
    private fun onText(e: EditText, save: (String) -> Unit) {
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { save(s?.toString() ?: "") }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
    }
    private fun flt(s: String) = s.trim().replace(',', '.').toFloatOrNull()
    private fun textField(value: String, phone: Boolean = false) = EditText(this).apply {
        setText(value); setTextColor(fg); setHintTextColor(dim); textSize = 14.5f
        if (phone) inputType = InputType.TYPE_CLASS_PHONE
        background = Ui.shape(this@MainActivity, Ui.SURFACE2, Ui.R_FIELD)
        setPadding(dp(18), dp(12), dp(18), dp(12))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (tab == 3 && settingsPage >= 0) { settingsPage = -1; showTab(3) }
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun buildSettingsTab(col: LinearLayout) {
        val pages = settingsPages()
        if (settingsPage !in pages.indices) { buildSettingsList(col, pages); return }
        col.addView(button("‹  Ayarlar", card) { settingsPage = -1; showTab(3) })
        col.addView(tv(pages[settingsPage].title, 22f, true).apply { setPadding(0, dp(14), 0, 0) })
        if (prefs.safeMode) col.addView(tv("Güvenli mod açık: otomatik işlemler çalışmaz, buradaki otomasyon ayarları kapalı görünür. Kapatınca eski ayarların geri gelir.", 13f, false, Ui.WARNING).apply { setPadding(0, dp(8), 0, 0) })
        when (settingsPage) {
            0 -> pageSetup(col)
            1 -> pageOffers(col)
            2 -> pagePassenger(col)
            3 -> pageCalls(col)
            4 -> pageCover(col)
            5 -> pageSound(col)
            6 -> pageRoute(col)
            7 -> pageRecords(col)
            else -> pageAbout(col)
        }
        col.addView(tv("Her değişiklik anında kaydedilir.", 12f, false, dim).apply { setPadding(0, dp(18), 0, 0) })
    }

    private fun buildSettingsList(col: LinearLayout, pages: List<SetPage>) {
        val search = textField(settingsQuery).apply { hint = "Ayarlarda ara (örn. arama, perde, kabul)"; setSingleLine(true) }
        col.addView(search)

        val safe = cardBox(); col.addView(safe)
        safe.addView(sw("Güvenli mod", prefs.safeMode) {
            prefs.safeMode = it; MartiAccessibilityService.instance?.applyPrefs(); showTab(3)
        })
        safe.addView(tv("Açıkken asistan kendiliğinden hiçbir şey yapmaz: kabul, arama, mesaj, Adresteyim, WhatsApp ve yapay zekâ cevabı durur. Sadece okur ve söyler. Ayarların silinmez.", 13f, false, dim))

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        fun fill() {
            list.removeAllViews()
            val q = settingsQuery.trim().lowercase(tr)
            var shown = 0
            pages.forEachIndexed { i, p ->
                if (q.isNotEmpty() && !p.title.lowercase(tr).contains(q) && !p.keys.contains(q)) return@forEachIndexed
                if (!Features.MARTI_AUTOMATION && (i == 2 || i == 3 || i == 6)) return@forEachIndexed
                shown++
                val row = cardBox().apply {
                    isClickable = true; isFocusable = true; minimumHeight = dp(56)
                    setOnClickListener { settingsPage = i; showTab(3) }
                }
                row.addView(tv(p.title + "  ›", 16.5f, true))
                row.addView(tv(p.summary(), 13f, false, dim))
                list.addView(row)
            }
            if (shown == 0) list.addView(tv("Bu aramaya uyan başlık yok.", 13f, false, dim).apply { setPadding(0, dp(14), 0, 0) })
        }
        fill()
        onText(search) { settingsQuery = it; fill() }
    }

    private fun pageSetup(col: LinearLayout) {
        col.addView(button("1) Erişilebilirlik: Asistan'ı aç", card) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Yüklü uygulamalar → TAG Asistan → Aç")
        })
        col.addView(button("2) İzinleri ver (konum, arama, rehber, SMS, mikrofon, bildirim)", card) { askPermissions() })
        col.addView(button("Üstte göster izni" + (if (Settings.canDrawOverlays(this)) " (verildi)" else ""), card) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        col.addView(button("Pil: kısıtlamasız yap", card) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        })
        
    }

    private fun pageOffers(col: LinearLayout) {
        col.addView(section("Kabul"))
        col.addView(sw("Talep bildirimi gelince teklifi öne getir (ekran kapalıysa uyandırır)", prefs.openOfferNotification) { prefs.openOfferNotification = it })
        if (Features.MARTI_AUTOMATION) {
            col.addView(swConfirm("Kârlı ve makul işleri otomatik kabul et (vardiya açıkken)", prefs.autoAccept,
                "Otomatik kabul, Martı'nın kabul butonuna senin yerine basar. Martı bunu fark ederse hesabın askıya alınabilir. Kabulden önce ${prefs.acceptDelaySec.roundToInt()} sn beklenir ve sesli söylenir; perdede GEÇ'e ya da baloncuğa dokunursan iptal olur. Sen ekrana dokunuyorsan ya da teklif değişirse basmaz. Açılsın mı?"
            ) { prefs.autoAccept = it })
            col.addView(sw("Yolculuk sürerken gelen sıradaki işleri de otomatik kabul et", prefs.autoAcceptQueued) { prefs.autoAcceptQueued = it })
        }
        col.addView(section("Kâr eşikleri (net TL/km)"))
        col.addView(tv("Net = ücret/km − yakıt/km − paket/km (paket çıkana kadar)", 13f, false, dim))
        val cost = prefs.fuelTlPerKm + prefs.packageTlPerKm
        val gross = cardBox(); col.addView(gross)
        gross.addView(cap("ŞU AN BİR TEKLİFİN OLMASI GEREKEN"))
        gross.addView(tv("Makul: en az ${(prefs.minNetPerKm + cost).roundToInt()} TL/km\nKârlı: en az ${(prefs.goodNetPerKm + cost).roundToInt()} TL/km", 18f, true))
        gross.addView(tv("Yakıt ₺${f2(prefs.fuelTlPerKm)}/km" +
            (if (prefs.packageTlPerKm > 0f) " + paket ₺${f2(prefs.packageTlPerKm)}/km" else "") +
            " dahil. Tüketim, yakıt fiyatı ya da paket değişince kendiliğinden güncellenir.", 12f, false, dim))
        col.addView(label("Makul iş: en az"))
        col.addView(num(prefs.minNetPerKm).also { e -> onText(e) { t -> flt(t)?.let { prefs.minNetPerKm = it } } })
        col.addView(label("Kârlı iş: en az"))
        col.addView(num(prefs.goodNetPerKm).also { e -> onText(e) { t -> flt(t)?.let { prefs.goodNetPerKm = it } } })
        col.addView(label("Yolcu en fazla kaç km uzakta"))
        col.addView(num(prefs.maxPickupKm).also { e -> onText(e) { t -> flt(t)?.let { prefs.maxPickupKm = it } } })
    }

    private fun pagePassenger(col: LinearLayout) {
        col.addView(section("Yolcuya varınca"))
        col.addView(sw("Yolcuya yaklaşınca Adresteyim'e otomatik bas", prefs.autoArrive) { prefs.autoArrive = it })
        col.addView(label("Kaç metre kala (50–500)"))
        col.addView(num(prefs.arriveMeters).also { e -> onText(e) { t -> flt(t)?.let { prefs.arriveMeters = it.coerceIn(50f, 500f) } } })
        col.addView(sw("Kodu sesle al (mikrofon)", prefs.voiceCode) { prefs.voiceCode = it })
        col.addView(sw("Selfie'yi perdeden çıkmadan çek (kamera penceresi + otomatik çekim)", prefs.autoSelfie) { prefs.autoSelfie = it })
        col.addView(sw("Araç fotoğrafını perdeden çek (arka kamera, Çek'e basınca çekilir, onaylar otomatik)", prefs.autoCarPhoto) { prefs.autoCarPhoto = it })

        col.addView(section("Mesaj ve arama"))
        col.addView(chooser("İş kabul edilince", listOf("Sadece ara", "Mesaj at + hemen ara", "Sadece mesaj at", "Hiçbir şey yapma", "Mesaj at, cevap gelmezse ara"),
            { prefs.acceptMode }) { prefs.acceptMode = it })
        col.addView(chooser("Yaklaşınca (Adresteyim'den sonra)", listOf("Hemen ara", "\"Adrese geldim\" yaz + hemen ara", "Önce yaz, cevap gelmezse ara", "Arama yapma"),
            { prefs.arriveMode }) { prefs.arriveMode = it })
        col.addView(label("\"Cevap gelmezse ara\" seçiliyse (kabulde ve yaklaşınca): kaç saniye beklesin (15–300)"))
        col.addView(num(prefs.arriveReplyWaitSec).also { e -> onText(e) { t -> flt(t)?.let { prefs.arriveReplyWaitSec = it.coerceIn(15f, 300f) } } })
        // Aynı ayar "Gelen aramalar" sayfasında da durur; yolcu araması burada arandığı için buraya da kondu
        col.addView(chooser("Arama sesi nereden gelsin",
            listOf("Telefon hoparlörü", "Bluetooth (kulaklık / araç)", "Dokunma (Android Auto / telefonun seçtiği)"),
            { prefs.callRoute }) { prefs.callRoute = it })
        col.addView(sw("Yolcu sohbete numara yazarsa WhatsApp'tan konum iste (numaran yolcuya görünür)", prefs.whatsappAuto) { prefs.whatsappAuto = it })
        col.addView(label("WhatsApp mesajı"))
        col.addView(textField(prefs.whatsappText).also { e -> onText(e) { t -> t.trim().takeIf { it.length > 5 }?.let { prefs.whatsappText = it } } })

        col.addView(section("Yapay zekâ (Gemini)"))
        col.addView(sw("Yolcu mesajlarına otomatik cevap (Neredesiniz, yapay zekâ)", prefs.aiReplies) { prefs.aiReplies = it })
        col.addView(tv("aistudio.google.com → Get API key ile ücretsiz anahtar al ve buraya yapıştır. Yolcunun mesajı Google'a gönderilir; adı ve numarası gönderilmez.", 13f, false, dim))
        col.addView(label("API anahtarı" + (if (prefs.geminiKey.isNotBlank()) " (kayıtlı)" else "")))
        val keyE = EditText(this).apply {
            hint = if (prefs.geminiKey.isNotBlank()) "••••••" + prefs.geminiKey.takeLast(4) else "AIza..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(fg); setHintTextColor(dim); textSize = 14.5f
            background = Ui.shape(this@MainActivity, Ui.SURFACE2, Ui.R_FIELD)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        col.addView(keyE)
        onText(keyE) { t -> t.trim().takeIf { it.length >= 20 }?.let { prefs.geminiKey = it } }
        col.addView(chooser("Model", Gemini.FREE_MODELS, { Gemini.FREE_MODELS.indexOf(prefs.geminiModel) }) { prefs.geminiModel = Gemini.FREE_MODELS[it] }
            .also { modelBtn = it })
        col.addView(button("Modellerimi getir (bu anahtarla çalışanlar)", card) {
            keyE.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.geminiKey = it }
            if (!Gemini.ready(prefs)) { toast("Önce anahtarı yapıştır"); return@button }
            toast("Google'a soruluyor…")
            Gemini.listModels(prefs.geminiKey) { list, err ->
                runOnUiThread {
                    if (list.isNullOrEmpty()) {
                        AlertDialog.Builder(this).setTitle("Modeller alınamadı").setMessage(err.ifBlank { "Liste boş geldi." })
                            .setPositiveButton("Tamam", null).show()
                    } else {
                        AlertDialog.Builder(this).setTitle("Model seç").setItems(list.toTypedArray()) { _, i ->
                            prefs.geminiModel = list[i]; toast("Model: ${list[i]}"); showTab(3)
                        }.setNegativeButton("Vazgeç", null).show()
                    }
                }
            }
        })
        col.addView(button("Yapay zekâyı dene", card) {
            keyE.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.geminiKey = it }
            if (!Gemini.ready(prefs)) { toast("Önce anahtarı yapıştır"); return@button }
            toast("Soruluyor…")
            Gemini.ask(this, prefs, Gemini.PASSENGER_SYSTEM, "Durum: Sürücü yolcuya gidiyor, 4 dk uzakta.\nYolcunun mesajı: \"Migros'un önündeyim, kırmızı montlu\"", json = true) { out ->
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Gemini cevabı")
                        .setMessage(if (out != null) "Model: ${Gemini.lastModel}\n\n$out" else "Cevap alınamadı.\n\n${Gemini.lastError}")
                        .setPositiveButton("Tamam", null).show()
                }
            }
        })
    }

    private fun pageCalls(col: LinearLayout) {
        col.addView(tv("Vardiya açıkken: aşağıdaki Martı hattından gelen arama (yolcu uygulamadan arayınca) ve yolcunun sohbete yazdığı numara 3 sn sonra hoparlörde cevaplanır. Başka 0850 numaraları Martı sayılmaz. Rehberindeki biri ararsa reddedilir ve SMS gider; bilinmeyen numaralar SMS'siz reddedilir.", 13f, false, dim).apply { setPadding(0, dp(10), 0, 0) })
        col.addView(sw("Gelen aramaları yönet", prefs.callGuard) { prefs.callGuard = it })
        col.addView(label("Martı hattı (yolcu uygulamadan arayınca gelen numara)"))
        col.addView(textField(prefs.martiLine, phone = true).also { e ->
            onText(e) { t -> t.filter { it.isDigit() }.takeIf { it.length >= 10 }?.let { prefs.martiLine = it } } })
        col.addView(label("Rehberdekilere giden SMS"))
        col.addView(textField(prefs.busySms).also { e -> onText(e) { t -> t.trim().takeIf { it.length > 5 }?.let { prefs.busySms = it } } })
        col.addView(chooser("Arama sesi (giden ve cevaplanan aramalar)",
            listOf("Telefon hoparlörü", "Bluetooth (kulaklık / araç)", "Dokunma (Android Auto / telefonun seçtiği)"),
            { prefs.callRoute }) { prefs.callRoute = it })
    }

    private fun pageCover(col: LinearLayout) {
        if (Features.MARTI_AUTOMATION) {
            col.addView(section("Perde"))
            col.addView(tv("Vardiya açıkken Martı'nın ve arama ekranının üstünü kilit ekranı gibi görünen bir ekranla örter. Kabul, yol tarifi, arama, kod ve bitir perdeden yapılır. Yukarı kaydırınca Martı görünür, yana kaydırınca Haritalar açılır; baloncuğa dokununca perde geri gelir. Selfie ekranında perde kendiliğinden kalkar.", 13f, false, dim))
            col.addView(sw("Perde modu", prefs.cover) {
                prefs.cover = it; MartiAccessibilityService.instance?.applyPrefs()
            })
            col.addView(button("Perde arka plan resmi seç", card) {
                try {
                    startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                    }, REQ_BG)
                } catch (_: Exception) { toast("Galeri açılamadı") }
            })
            col.addView(button("Resmi kaldır", card) {
                prefs.coverWallpaper = ""
                File(filesDir, Cover.WALLPAPER_FILE).delete()
                File(filesDir, Cover.BG_FILE).delete()
                MartiAccessibilityService.instance?.applyPrefs()
                toast("Perde arka plan resmi kaldırıldı")
            })
        }
        col.addView(section("Baloncuk"))
        col.addView(sw("Yüzen 'Asistan' baloncuğu (sadece vardiya açıkken)", prefs.bubble) {
            prefs.bubble = it; MartiAccessibilityService.instance?.applyPrefs()
        })
    }

    private fun pageSound(col: LinearLayout) {
        col.addView(sw("Teklifleri sesli söyle", prefs.speakOffers) { prefs.speakOffers = it })
        col.addView(sw("Yolcu mesajlarını sesli oku", prefs.speakChat) { prefs.speakChat = it })
        col.addView(label("Konuşma hızı (1,0 normal · 1,4 hızlı)"))
        col.addView(num(prefs.speechRate).also { e -> onText(e) { t -> flt(t)?.let { prefs.speechRate = it.coerceIn(0.6f, 2.5f) } } })
        col.addView(button("Sesi dene", card) {
            speaker?.say(OfferParser.evaluate(Offer(506.0, 10.7, 14.0, 12, 26, 50.0), prefs).speech())
        })
        col.addView(button("Metin okuma motoru (Google seç)", card) {
            try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            catch (_: Exception) { toast("Ayarlar → Genel yönetim → Metin okuma") }
        })
    }

    private fun pageRoute(col: LinearLayout) {
        col.addView(sw("Kabulden sonra Yol Tarifi'ne bas", prefs.autoRoute) { prefs.autoRoute = it })
        col.addView(sw("Haritalar'da Başla'ya bas", prefs.autoStartNav) { prefs.autoStartNav = it })
        col.addView(sw("Kendi rota planım: ücretli yollardan kaçın, yaka değişirken 15 Temmuz/FSM", prefs.ownRoute) { prefs.ownRoute = it })
        col.addView(chooser("Köprü", listOf("Kısa olanı seç", "Hep FSM", "Hep 15 Temmuz"), { prefs.bridgeChoice }) { prefs.bridgeChoice = it })
        col.addView(tv(
            if (prefs.linkSeen) "Martı'nın Yol Tarifi bağlantısı TAG Asistan'a geliyor (kesin konum)"
            else "Daha kesin konum için: Martı'da Yol Tarifi'ne bas, çıkan listede \"TAG Asistan (rota)\" ve \"Her zaman\" seç. Seçilmezse adres kullanılır.",
            13f, false, dim).apply { setPadding(0, dp(12), 0, 0) })
    }

    private fun pageRecords(col: LinearLayout) {
        col.addView(tv("Martı, Haritalar, arama ekranı ve banka bildirimlerinde olanları telefona kaydeder. Banka uygulamasının ekranı kaydedilmez. Zip dosyaları ${PublicFiles.WHERE}/Debug, raporlar ${PublicFiles.WHERE}/Raporlar klasöründe durur.", 13f, false, dim).apply { setPadding(0, dp(10), 0, 0) })
        col.addView(sw("Kayıt tutucu", prefs.recorder) { prefs.recorder = it })
        col.addView(sw("Ekran görüntüsü de al", prefs.screenshots) { prefs.screenshots = it })
        col.addView(tv("Kayıt: ${Recorder.sizeKb(this)} KB · ${Recorder.shotCount(this)} görüntü", 13f, false, dim))
        col.addView(button("Kayıtları paylaş (zip)", blue) { shareZip() })
        // Kaydı gizli GitHub deposuna yükle (Claude oradan okur)
        col.addView(tv("Claude'a gönder: kayıt, aşağıdaki GİZLİ GitHub deposuna yüklenir; gönderilince telefondaki kayıt temizlenir. Depo herkese açık olmamalı (kayıtta yolcu adresleri ve mesajları var). Anahtar sadece bu telefonda durur.", 13f, false, dim).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(label("Depo (kullanıcı/depo)"))
        col.addView(textField(prefs.uploadRepo).also { e -> onText(e) { t -> prefs.uploadRepo = t } })
        col.addView(label("Erişim anahtarı" + (if (prefs.uploadToken.isNotBlank()) " (kayıtlı)" else "")))
        val tokE = EditText(this).apply {
            hint = if (prefs.uploadToken.isNotBlank()) "••••••" + prefs.uploadToken.takeLast(4) else "github_pat_..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(fg); setHintTextColor(dim); textSize = 14.5f
            background = Ui.shape(this@MainActivity, Ui.SURFACE2, Ui.R_FIELD)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        col.addView(tokE)
        onText(tokE) { t -> t.trim().takeIf { it.length >= 20 }?.let { prefs.uploadToken = it } }
        col.addView(sw("Vardiya bitince kaydı otomatik gönder", prefs.uploadOnShiftEnd) { prefs.uploadOnShiftEnd = it })
        col.addView(button("Kaydı Claude'a gönder", blue) {
            tokE.text.toString().trim().takeIf { it.length >= 20 }?.let { prefs.uploadToken = it }
            toast("Gönderiliyor…")
            Uploader.upload(this) { ok, msg -> toast(msg); if (ok && !isFinishing) showTab(3) }
        })
        col.addView(button("Asistan klasörünü aç", card) { openAsistanFolder() })
        col.addView(button("Kayıtları temizle", card) {
            AlertDialog.Builder(this).setMessage("Kayıt tutucu dosyaları silinsin mi? (Raporlar ve işler silinmez)")
                .setPositiveButton("Sil") { _, _ -> Recorder.clear(this); showTab(3) }
                .setNegativeButton("Vazgeç", null).show()
        })
    }

    private fun pageAbout(col: LinearLayout) {
        col.addView(tv("TAG Asistan ${BuildConfigInfo.version(this)}", 15f).apply { setPadding(0, dp(10), 0, 0) })
        col.addView(button("Güncellemeleri kontrol et", card) { checkUpdate(true) })
        col.addView(section("Yedek"))
        col.addView(tv("Ayarlar ve bütün geçmiş (işler, vardiyalar, harcamalar) tek dosyaya yedeklenir: ${PublicFiles.WHERE}/${Backup.FOLDER}. Uygulamayı silip yeniden kurarsan \"Yedekten geri yükle\" ile geri gelir. Dosyada anahtarların da var; kimseyle paylaşma.", 13f, false, dim))
        col.addView(button("Yedekle", blue) { backupNow() })
        col.addView(button("Yedekten geri yükle", card) { pickBackup() })
        col.addView(section("Son görülen uygulamalar"))
        col.addView(tv(prefs.lastPackages.ifBlank { "-" }, 12f, false, dim))
    }


    // ------------------------------------------------------------ güncelleme

    private fun checkUpdate(loud: Boolean) {
        Thread {
            val info = Updater.check(this)
            runOnUiThread {
                if (info != null) {
                    updateBtn.text = "Güncelleme var: v${info.name} · indir"
                    updateBtn.visibility = View.VISIBLE
                } else if (loud) toast("En son sürümü kullanıyorsun")
            }
        }.start()
    }

    private var updateForced = false

    private fun doUpdate() {
        if (Tracker.phase != Tracker.Phase.NONE && !updateForced) {
            // Kurulum asistanı yeniden başlatır: yolculuk ortasında yapılmasın (13.12 16:35'te iş kaydı bozuldu)
            AlertDialog.Builder(this).setTitle("Süren bir yolculuk var")
                .setMessage("Güncelleme kurulurken asistan kapanıp açılır. Yolculuk bitince güncellemen daha güvenli.")
                .setPositiveButton("Sonra", null)
                .setNegativeButton("Yine de güncelle") { _, _ -> updateForced = true; doUpdate() }.show()
            return
        }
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
        if (Tracker.phase != Tracker.Phase.NONE && !updateForced) {
            toast("Yolculuk bitince kurulacak (uygulamayı yeniden açman yeter)")
            return
        }
        if (Updater.installPending(this)) updateBtn.text = "Kurulum açılıyor…"
    }

    // ------------------------------------------------------------ yedek

    private fun backupNow() {
        toast("Yedekleniyor…")
        Thread {
            val f = Backup.export(this)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (f == null) { toast("Yedek alınamadı"); return@runOnUiThread }
                AlertDialog.Builder(this).setTitle("Yedek alındı")
                    .setMessage("${PublicFiles.WHERE}/${Backup.FOLDER}/${f.name}\n\nUygulamayı silsen de bu dosya telefonda kalır.")
                    .setPositiveButton("Tamam", null)
                    .setNeutralButton("Ayrıca paylaş") { _, _ -> shareFiles(listOf(f), "Yedeği gönder") }.show()
            }
        }.start()
    }

    private fun pickBackup() {
        if (KeepAwakeService.running || Tracker.phase != Tracker.Phase.NONE) {
            toast("Önce vardiyayı bitir, sonra geri yükle"); return
        }
        AlertDialog.Builder(this).setTitle("Yedekten geri yükle")
            .setMessage("Şimdiki ayarların ve geçmişin yerine yedektekiler gelir. Açılan ekranda ${PublicFiles.WHERE}/${Backup.FOLDER} klasöründeki TagAsistan_yedek_… dosyasını seç.")
            .setPositiveButton("Dosya seç") { _, _ ->
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                    }, REQ_RESTORE)
                } catch (e: Exception) { toast("Dosya seçici açılamadı") }
            }
            .setNegativeButton("Vazgeç", null).show()
    }

    private fun restoreFrom(uri: Uri) {
        toast("Geri yükleniyor…")
        Thread {
            val err = Backup.restore(this, uri)
            runOnUiThread {
                if (err != null) { toast("Geri yüklenemedi: $err"); return@runOnUiThread }
                if (isFinishing) { android.os.Process.killProcess(android.os.Process.myPid()); return@runOnUiThread }
                // Bellekteki eski ayarlar kalmasın diye uygulama kapatılır; yeniden açınca yedek geçerli olur
                AlertDialog.Builder(this).setTitle("Geri yüklendi").setCancelable(false)
                    .setMessage("Uygulama şimdi kapanacak. Yeniden aç; ayarların ve geçmişin gelmiş olacak.")
                    .setPositiveButton("Tamam") { _, _ ->
                        finishAffinity()
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }.show()
            }
        }.start()
    }

    // ------------------------------------------------------------ ortak

    private fun shareZip() {
        toast("Zip hazırlanıyor…")
        // Büyük kayıtta zip uzun sürer: ekranı dondurmamak için arka planda hazırlanır
        Thread {
            val zip = Recorder.exportZip(this)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (zip == null) { toast("Zip oluşturulamadı"); return@runOnUiThread }
                val uri = ShareProvider.uriFor(zip)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, zip.name)
                    clipData = ClipData.newRawUri(zip.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Kayıtları gönder"))
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_RESTORE && resultCode == RESULT_OK) { data?.data?.let { restoreFrom(it) }; return }
        if (requestCode != REQ_BG || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            val err = saveWallpaper(uri)
            runOnUiThread {
                if (err == null) {
                    MartiAccessibilityService.instance?.applyPrefs()
                    toast("Perde arka plan resmi değişti")
                } else toast("Resim alınamadı: $err")
            }
        }.start()
    }

    /**
     * Seçilen resmi küçültüp (uzun kenar en çok ~1600 px) JPEG olarak uygulama klasörüne yazar.
     * Arka planda çağrılır. Başarılıysa null, değilse hata metni döner.
     */
    private fun saveWallpaper(uri: Uri): String? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return "resim okunamadı"
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp: Bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return "resim okunamadı"
            // Fotoğraf yan çekildiyse düzelt
            val degrees = try {
                contentResolver.openInputStream(uri)?.use { inp ->
                    when (ExifInterface(inp).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
            } catch (_: Exception) { 0f }
            if (degrees != 0f) {
                val m = Matrix()
                m.postRotate(degrees)
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }
            val out = File(filesDir, Cover.WALLPAPER_FILE)
            val tmp = File(filesDir, Cover.WALLPAPER_FILE + ".tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) return "dosya yazılamadı"
            prefs.coverWallpaper = out.absolutePath
            return null
        } catch (e: Throwable) {
            return e.message ?: "bilinmeyen hata"
        }
    }

    private fun askPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.CALL_PHONE, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG,
            Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_CONTACTS,
            Manifest.permission.SEND_SMS,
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
    /** Dosyalar uygulamasını Belgeler/Asistan klasöründe açar (Raporlar ve Debug burada). */
    private fun openAsistanFolder() {
        // Klasör henüz yoksa açılamaz: içine küçük bir bilgi dosyası yaz.
        PublicFiles.save(this, PublicFiles.REPORTS, "okubeni.txt", "text/plain") {
            it.write("TAG Asistan raporları bu klasöre, kayıt zip dosyaları Debug klasörüne yazılır.\n".toByteArray())
        }
        val dir = android.provider.DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:Documents/Asistan")
        try {
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(dir, android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            toast("Dosyalar uygulamasında aç: ${PublicFiles.WHERE}")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun money(v: Double) = "₺" + String.format(tr, "%,d", v.roundToInt())
    private fun km(v: Double) = String.format(tr, "%.1f km", v)
    private fun hm(m: Long) = "${m / 60} sa ${m % 60} dk"
    private fun f1(v: Float) = String.format(tr, "%.1f", v)
    private fun f2(v: Float) = String.format(tr, "%.2f", v)

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(36))
    }

    private fun tv(s: String, size: Float, bold: Boolean = false, color: Int = fg) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun cap(s: String) = tv(s, 11f, true, dim).apply {
        typeface = Ui.MEDIUM; letterSpacing = 0.12f; isAllCaps = true; setPadding(0, 0, 0, dp(6))
    }

    private fun section(s: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(26), 0, dp(4))
        addView(tv(s, 12f, true, Ui.ACCENT).apply { typeface = Ui.MEDIUM; letterSpacing = 0.1f; isAllCaps = true })
        addView(View(this@MainActivity).apply { setBackgroundColor(Ui.BORDER) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply { topMargin = dp(8) })
    }
    private fun label(s: String) = tv(s, 13f, false, dim).apply { setPadding(0, dp(12), 0, dp(4)) }

    private fun cardBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(18))
        background = Ui.shape(this@MainActivity, Ui.SURFACE, Ui.R_CARD)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    private fun tint(b: Button, color: Int) {
        b.background = if (color == card) Ui.pressable(this, Ui.SURFACE2, Ui.R_PILL)
        else Ui.pressable(this, color, Ui.R_PILL)
        b.setTextColor(if (color == card) fg else Color.WHITE)
    }

    private fun button(s: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 15f
        typeface = Ui.MEDIUM
        stateListAnimator = null
        minHeight = dp(52)
        setPadding(dp(22), dp(12), dp(22), dp(12))
        tint(this, color)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
        setOnClickListener { onClick() }
    }

    private var modelBtn: View? = null

    /** Başlık + seçili değer; dokununca tek seçimli liste açılır. */
    private fun chooser(title: String, options: List<String>, get: () -> Int, set: (Int) -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.pressable(this@MainActivity, Ui.SURFACE2, Ui.R_PILL)
            setPadding(dp(22), dp(10), dp(22), dp(12))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        }
        val valueTv = tv(options.getOrNull(get()) ?: (if (title == "Model") prefs.geminiModel else options.first()), 15f, true).apply { typeface = Ui.MEDIUM }
        box.addView(tv(title, 12f, false, dim))
        box.addView(valueTv)
        box.setOnClickListener {
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(options.toTypedArray(), get().coerceAtLeast(0)) { d, i ->
                    set(i); valueTv.text = options[i]; d.dismiss()
                }.setNegativeButton("Vazgeç", null).show()
        }
        return box
    }

    private fun styleSwitch(sw: Switch) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = android.content.res.ColorStateList(states, intArrayOf(Color.WHITE, Ui.MUTED))
        sw.trackTintList = android.content.res.ColorStateList(states, intArrayOf(Ui.ACCENT, Ui.BORDER))
        sw.textSize = 14.5f; sw.setTextColor(fg)
        sw.setPadding(0, dp(12), 0, dp(12))
        sw.switchPadding = dp(16)
    }

    private fun sw(s: String, value: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = s; isChecked = value
        styleSwitch(this)
        setOnCheckedChangeListener { _, c -> onChange(c) }
    }

    private fun swConfirm(s: String, value: Boolean, warning: String, onChange: (Boolean) -> Unit): Switch {
        val sw = Switch(this).apply {
            text = s; isChecked = value
            styleSwitch(this)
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
        textSize = 15.5f
        background = Ui.shape(this@MainActivity, Ui.SURFACE2, Ui.R_FIELD)
        setPadding(dp(18), dp(12), dp(18), dp(12))
    }
}
