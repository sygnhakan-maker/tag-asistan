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
import java.util.Calendar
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
    private val REQ_CONTACTS = 33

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
    private var headPill: LinearLayout? = null
    private lateinit var updateBtn: Button
    private val tabButtons = mutableListOf<TextView>()
    private val tabIcons = mutableListOf<Ico>()
    private var tab = 0
    private var reportKind = 0

    // Vardiya sekmesindeki canlı alanlar
    private var liveNet: TextView? = null
    private var liveLine: TextView? = null
    // v0.9.52 ana sayfa üst kartı: hedef halkası + günün neti + haftanın çubukları
    private var heroRing: Charts.Ring? = null
    private var heroPct: TextView? = null
    private var heroNet: TextView? = null
    private var heroLine: TextView? = null
    private var heroBars: Charts.Bars? = null
    private var heroCap: TextView? = null
    private var weekTotal: TextView? = null
    private var actionBox: LinearLayout? = null
    private var actionSig = ""
    private var jobsBox: LinearLayout? = null
    /** Hafta çubukları ve Son işler dosyadan okunur: 3 sn'lik tazelemede değil, en çok 30 sn'de bir. */
    private var slowAt = 0L
    private var lastOfferTv: TextView? = null
    private var pkgShort: TextView? = null
    /** Ayarlar > Kabul: otomatik reddet durum satırını tazeler (sayfa açıkken; sayfa değişince bırakılır). */
    private var rateLineUpd: (() -> Unit)? = null
    // Ana sayfa (Gösterge): vardiya kartı ve gün kartı parçaları
    private var shiftChip: LinearLayout? = null
    private var liveGross: Kit.Stat? = null
    private var liveFuel: Kit.Stat? = null
    private var liveHour: Kit.Stat? = null
    // v0.9.87 durak modu: Durak sekmesinin içeriği; kayıt değişince (iş geldi, kâtip yazdı) yeniden kurulur
    private var durakBox: LinearLayout? = null
    private var durakSig = ""
    /** v0.9.88: Çalışma sekmesinde çizili ekran (true = Durak, false = Vardiya, null = Çalışma açık değil). */
    private var workDurak: Boolean? = null

    private val ticker = object : Runnable {
        override fun run() { refreshLive(); h.postDelayed(this, 3000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        speaker = Speaker(this, { prefs.speechRate })
        Tracker.restore(this)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        val root = Kit.vbox(this).apply { setBackgroundColor(Ui.BG) }
        val header = Kit.vbox(this).apply { setPadding(dp(20), dp(16), dp(20), dp(10)) }
        // v0.9.53 başlık: solda "Co-Pilot", sağda vardiya hapı; altında asistan / GPS durumu ve sürüm (sönük)
        val brand = Kit.hbox(this)
        brand.addView(Kit.text(this, "Co-Pilot", Ui.Type.TITLE).apply { textSize = 26f }, Kit.lp(0, Kit.WRAP, 1f))
        headPill = Kit.chip(this, "Kapalı", Ui.MUTED, dot = true)
        brand.addView(headPill)
        header.addView(brand)
        statusTv = Kit.text(this, "", Ui.Type.CAPTION, Ui.MUTED).apply {
            compoundDrawablePadding = dp(6)
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(statusTv, Kit.lp(Kit.MATCH, Kit.WRAP).apply { topMargin = dp(4) })
        updateBtn = Kit.button(this, "Güncelleme var", Kit.Btn.INFO) { doUpdate() }.apply { visibility = View.GONE }
        header.addView(updateBtn)
        root.addView(header)

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Alt çubuk: siyah zeminde duran hap; seçili sekme bir ton açık
        val bar = Kit.hbox(this).apply {
            background = Ui.shape(this@MainActivity, Ui.SURFACE, Ui.R_FULL, Ui.EDGE)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        listOf(
            // v0.9.88: Vardiya ve Durak sekmeleri "Çalışma"da birleşti (en solda, sıra 0); içinde Vardiya | Durak seçici
            "Çalışma" to Ico.Kind.WHEEL, "Raporlar" to Ico.Kind.CHART,
            "Giderler" to Ico.Kind.FUEL, "Ayarlar" to Ico.Kind.SLIDERS,
        ).forEachIndexed { i, (name, kind) ->
            val ico = Ui.icon(this, kind, Ui.MUTED, 22f)
            val t = Kit.text(this, name, Ui.Type.NAV, Ui.MUTED).apply {
                gravity = Gravity.CENTER; maxLines = 1
                setCompoundDrawablesRelative(null, ico, null, null)
                compoundDrawablePadding = dp(3)
                setPadding(0, dp(8), 0, dp(7))
                isClickable = true; isFocusable = true
                setOnClickListener { showTab(i) }
            }
            tabButtons += t; tabIcons += ico
            bar.addView(t, Kit.lp(0, Kit.WRAP, 1f))
        }
        root.addView(bar, Kit.lp().apply { setMargins(dp(12), dp(6), dp(12), dp(10)) })
        setContentView(root)
        // v0.9.87 durak modu: bildirimden gelen "tab" ekstrası o sekmeyi açar (yoksa Çalışma)
        showTab(tabExtra(intent) ?: 0)
        if (intent?.action == Updater.ACTION_INSTALL) installPendingUpdate()
        if (intent?.action == UpdateWatch.ACTION_SHOW) openUpdateSection() else checkUpdate(false)
        Thread { Reports.autoSave(this, includeToday = false) }.start()
    }

    override fun onResume() {
        super.onResume()
        Finance.addListener(financeChanged)
        h.post(ticker)
        // v0.9.85: sistem ayarından dönünce Sağlık yeniden denetlenir
        health?.refresh(); healthAt = 0L
        // Ayardan geri dönüldüyse bekleyen güncellemeyi kur
        if (Updater.pendingApk != null) installPendingUpdate()
        // v0.9.43 hızlı temizlik: hafif temizlikten sonra Co-Pilot'a dönülünce perde / baloncuk geri gelir
        // 17.12 kaydı: güncellemeden sonra vardiya konum türsüz kaldıysa uygulama öndeyken yeniden istenir
        if (KeepAwakeService.running && KeepAwakeService.locationTypeMissing) try {
            startService(Intent(this, KeepAwakeService::class.java).setAction(KeepAwakeService.ACTION_LOCATION_RETRY))
        } catch (_: Exception) {}
    }
    override fun onPause() { h.removeCallbacks(ticker); Finance.removeListener(financeChanged); super.onPause() }

    /** Kazanç görüntüsü arka planda yenilendi (iş bitti, para geldi, gider yazıldı): beklemeden çiz. */
    private val financeChanged: () -> Unit = { slowAt = 0L; try { refreshLive(); ledger?.refresh() } catch (_: Throwable) {} }
    override fun onDestroy() { speaker?.shutdown(); super.onDestroy() }

    private fun showTab(i: Int) {
        tab = i
        tabButtons.forEachIndexed { j, t ->
            val on = j == i
            t.setTextColor(if (on) Ui.FG else Ui.MUTED)
            tabIcons[j].setColor(if (on) Ui.FG else Ui.MUTED)
            t.background = if (on) Ui.shape(this, Ui.SURFACE3, Ui.R_FULL) else Ui.pressable(this, Color.TRANSPARENT, Ui.R_FULL)
            t.isSelected = on
        }
        sleepNote = null
        heroRing = null; heroPct = null; heroNet = null; heroLine = null; heroBars = null; heroCap = null
        weekTotal = null; actionBox = null; actionSig = ""; jobsBox = null; slowAt = 0L
        liveNet = null; liveLine = null; lastOfferTv = null; pkgShort = null
        rateLineUpd = null
        durakBox = null; durakSig = ""; workDurak = null
        val col = column()
        when (i) {
            0 -> buildWorkTab(col)
            1 -> buildReportsTab(col)
            2 -> buildExpensesTab(col)
            else -> buildSettingsTab(col)
        }
        content.removeAllViews()
        content.addView(ScrollView(this).apply { addView(col) })
        refreshLive()
    }

    // ------------------------------------------------------------ 1) Vardiya

    /** Temizlik modu (uyku) notu: ana sayfanın en üstünde, yalnız uykudayken görünür. */
    private var sleepNote: View? = null

    /**
     * v0.9.43 (gizli Martı): Martı'yı doğrudan açar. Erişilebilirlik servisine bağlı DEĞİL (servis kapalıyken, vardiya
     * kapalıyken ve temizlik modunda da çalışır): Martı ana ekrandan gizlenmişse tek açma yolu burasıdır.
     */
    private fun openMarti() {
        val i = try { packageManager.getLaunchIntentForPackage(prefs.martiPackage) } catch (_: Exception) { null }
        if (i == null) {
            Recorder.log(this, "ASISTAN", "Martı açılamadı (Co-Pilot düğmesi): ${prefs.martiPackage} bulunamadı")
            toast(MartiAccessibilityService.MARTI_MISSING)
            speaker?.say(MartiAccessibilityService.MARTI_MISSING)
            return
        }
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            Recorder.log(this, "ASISTAN", "Martı açıldı (Co-Pilot düğmesi)")
        } catch (e: Exception) {
            Recorder.log(this, "ASISTAN", "Martı açılamadı (Co-Pilot düğmesi): ${e.message}")
            toast(MartiAccessibilityService.MARTI_MISSING)
            speaker?.say(MartiAccessibilityService.MARTI_MISSING)
        }
    }

    /**
     * v0.9.88 Çalışma sekmesi: üstte Vardiya | Durak seçici (= çalışma modu, prefs.durakMode); altında seçili modun
     * ekranı. Seçim [setDurakMode] ile değişir (Martı işi sürerken ücret soran pencere korunur), sonra sekme yeniden çizilir.
     */
    private fun buildWorkTab(col: LinearLayout) {
        val durak = prefs.durakMode
        workDurak = durak
        col.addView(Kit.Segmented(this, listOf("Vardiya", "Durak"), if (durak) 1 else 0) { setDurakMode(it == 1) }.apply {
            contentDescription = "Çalışma modu: Vardiya ya da Durak"
        }, Kit.lp().apply { bottomMargin = dp(12) })
        if (durak) buildDurakScreen(col) else buildShiftTab(col)
    }

    /**
     * Vardiya ve Durak ekranlarının ortak üstü: temizlik notu, sağlık uyarısı, "Bugün net" kartı (hedef halkası) ve
     * eylem kutusu ([rebuildActions] doldurur). Üst kartı döndürür (açılış hareketi için).
     */
    private fun buildTop(col: LinearLayout): View {
        sleepNote = Kit.notice(this, "Temizlik modu · Vardiyayı başlatınca döner").apply {
            visibility = if (prefs.sleeping) View.VISIBLE else View.GONE
        }
        col.addView(sleepNote)
        // v0.9.85: izin / pil sorunu varsa küçük uyarı; dokununca Sağlık ekranı
        healthNote = Kit.notice(this, "", Ui.DANGER).apply {
            visibility = View.GONE
            isClickable = true; isFocusable = true
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { openHealth() }
        }
        col.addView(healthNote)
        healthAt = 0L

        // 1) Bugün net: büyük rakam solda, hedef halkası sağda; dokununca günlük rapor
        val hero = Kit.card(this).apply {
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                Ui.card(this@MainActivity, Ui.R_CARD),
                android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Ui.withAlpha(Ui.SUCCESS, 34), Color.TRANSPARENT)).apply { cornerRadius = Ui.dp(this@MainActivity, Ui.R_CARD) },
            ))
            isClickable = true
            contentDescription = "Bugün net · günlük rapor"
            setOnClickListener { reportKind = 0; showTab(1) }
        }
        col.addView(hero)
        val heroRow = Kit.hbox(this)
        val heroCol = Kit.vbox(this)
        heroCap = Kit.text(this, "Bugün net", Ui.Type.LABEL, Ui.MUTED).also { heroCol.addView(it) }
        heroNet = Kit.text(this, "—", Ui.Type.HERO).apply { textSize = 48f; maxLines = 1 }.also { heroCol.addView(it) }
        heroLine = Kit.text(this, "", Ui.Type.CAPTION, Ui.MUTED).also { heroCol.addView(it, Kit.lp().apply { topMargin = dp(4) }) }
        heroRow.addView(heroCol, Kit.lp(0, Kit.WRAP, 1f))
        val ringBox = FrameLayout(this)
        heroRing = Charts.Ring(this, 76f, 7f).also { ringBox.addView(it, FrameLayout.LayoutParams(Kit.WRAP, Kit.WRAP, Gravity.CENTER)) }
        heroPct = Kit.text(this, "", Ui.Type.FIGURE_S, Ui.SUCCESS).also {
            it.gravity = Gravity.CENTER
            ringBox.addView(it, FrameLayout.LayoutParams(Kit.WRAP, Kit.WRAP, Gravity.CENTER))
        }
        heroRow.addView(ringBox, Kit.lp(Kit.WRAP, Kit.WRAP).apply { marginStart = dp(16) })
        hero.addView(heroRow)

        // 2) Eylemler: vardiya açıkken Mola ver + Perdeyi aç; kapalıyken Vardiyayı başlat (+ Martı'yı aç, Günü bitir)
        actionBox = Kit.vbox(this).also { col.addView(it, Kit.lp().apply { topMargin = dp(12) }) }
        return hero
    }

    /** v0.9.82 abonenin onayladığı iş: rota ve kapatma buradan (Vardiya ve Durak ekranında). */
    private fun addSubJobRow(col: LinearLayout) {
        // 18.12 kaydı: süresi dolan iş gizleniyordu ("İşi bitir"e ulaşılamıyor, Meşgul kalıyordu); artık kapat önerisiyle görünür
        SubReply.decodeJob(prefs.subJob)?.let { j ->
            val expired = System.currentTimeMillis() - j.at >= SubReply.JOB_MS
            col.addView(Kit.group(this).apply {
                addView(Kit.row(this@MainActivity, Ico.Kind.PIN, "Abone işi · ${j.name}",
                    if (expired) "Süresi doldu · dokun, işi bitir" else "${j.pickup.label} → ${j.drop.label}",
                    value = j.price?.let { "₺$it" }, tone = if (expired) Ui.WARNING else Ui.SUCCESS) { subJobMenu(j) })
            })
        }
    }

    /** Açılışta kartlar sırayla, hafifçe yukarı kayarak gelir (bir kez; sürekli hareket yok). */
    private fun animateIn(views: List<View>) {
        views.forEachIndexed { i, v ->
            v.alpha = 0f; v.translationY = dp(14).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 50L).setDuration(Ui.Motion.SLIDE + 100L)
                .setInterpolator(Ui.Motion.ease()).start()
        }
    }

    /** Vardiya ekranı (Martı modu): v0.9.87'deki ana sayfa içeriği aynen. */
    private fun buildShiftTab(col: LinearLayout) {
        val hero = buildTop(col)
        addSubJobRow(col)
        // v0.9.88: "Durak işi · …" satırları kalktı; Vardiya ekranı yalnız Martı modunda çizilir (durak işleri Durak ekranında)

        // v0.9.81 abone QR kodu: yolcu okutur, WhatsApp'tan yazar. Numara girilmemişse portföy sayfası açılır.
        col.addView(Kit.group(this).apply {
            val w = PortfolioStore.pending(prefs).size
            addView(Kit.row(this@MainActivity, Ico.Kind.FACE, "Abone QR kodu", "Yolcu okutur, WhatsApp'tan sana yazar",
                value = if (w > 0) "$w yeni yazan" else null) {
                if (w > 0 || prefs.waNumber.isBlank()) { settingsPage = P.PORTFOLIO; showTab(3) } else showQr()
            })
        })

        // 3) Bu hafta: toplam ve gün gün çubuklar (bugün yeşil)
        val wk = Kit.card(this)
        col.addView(wk)
        val wkHead = Kit.hbox(this)
        wkHead.addView(Kit.text(this, "Bu hafta", Ui.Type.LABEL, Ui.MUTED), Kit.lp(0, Kit.WRAP, 1f))
        weekTotal = Kit.text(this, "—", Ui.Type.FIGURE_S).also { wkHead.addView(it) }
        wk.addView(wkHead)
        heroBars = Charts.Bars(this, 70f).also { wk.addView(it, Kit.lp().apply { topMargin = dp(10) }) }

        // 4) Son işler (bugün): saat · km · karar, sağda işin neti karar renginde
        col.addView(Kit.section(this, "Son işler"))
        jobsBox = Kit.card(this).also { col.addView(it) }

        // 5) Bu vardiya: kâr, brüt, yakıt, saat başı (canlı)
        shiftChip = Kit.chip(this, "Kapalı", Ui.MUTED, dot = true)
        val c1 = Kit.card(this, "Bu vardiya", shiftChip); col.addView(c1)
        liveNet = Kit.text(this, "—", Ui.Type.FIGURE_L); c1.addView(liveNet)
        c1.addView(Kit.text(this, "Vardiya neti · brüt − yakıt − Martı payı − iş gideri", Ui.Type.CAPTION, Ui.MUTED))
        val stats = Kit.hbox(this).apply { setPadding(0, dp(14), 0, 0) }
        liveGross = Kit.Stat(this, "Brüt", Ui.Type.FIGURE_S)
        liveFuel = Kit.Stat(this, "Yakıt", Ui.Type.FIGURE_S)
        liveHour = Kit.Stat(this, "Saat başı", Ui.Type.FIGURE_S)
        listOf(liveGross!!, liveFuel!!, liveHour!!).forEach { stats.addView(it, Kit.lp(0, Kit.WRAP, 1f)) }
        c1.addView(stats)
        liveLine = Kit.text(this, "", Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(0, dp(12), 0, 0) }
        c1.addView(liveLine)
        lastOfferTv = Kit.text(this, "", Ui.Type.CAPTION, Ui.FAINT).apply { setPadding(0, dp(6), 0, 0) }
        c1.addView(lastOfferTv)

        col.addView(packageCard())

        animateIn(listOf(hero, actionBox!!, wk, jobsBox!!))
    }

    /**
     * v0.9.88 Durak ekranı: Vardiya ekranının üst kartı ve eylem kutusu (Günü başlat / Boşum bildir / Günü bitir; Martı'ya
     * özgü düğme yok), altında eski Durak sekmesinin içeriği ([refreshDurak] kurar; 3 sn'lik tazelemede yalnız kayıt
     * değişince yeniden kurulur, üst kart ve düğmeler yeniden kurulmaz).
     */
    private fun buildDurakScreen(col: LinearLayout) {
        val hero = buildTop(col)
        addSubJobRow(col)
        buildDurakTab(col)
        animateIn(listOf(hero, actionBox!!))
    }

    /**
     * v0.9.88 "Boşum bildir": kâtibe GPS'ten bulunan yer + boşum yazılır (servis yapar). Servis yoksa WhatsApp ilk kâtibin
     * numarasıyla ve hazır yazıyla açılır (yer bilinmediği için "Boşum"); Gönder'e sürücü basar.
     */
    private fun announceFree() {
        val ds = DurakStore.dispatchers(prefs)
        if (ds.isEmpty()) { toast("Önce kâtibi ekle"); askDispatcher { showTab(tab) }; return }
        val svc = MartiAccessibilityService.instance
        if (svc != null) {
            // 18.12 kaydı: "yazılacak" yalnız gönderim başladıysa denir; başlamadıysa nedeni gösterilir
            val block = svc.durakAnnounceFree(manual = true)
            toast(if (block == null) "Konum bulunuyor, kâtibe yazılacak" else Durak.freeBlockToast(block))
            refreshDurakNow()
            return
        }
        if (openWa(ds.first().phone, Durak.freeMessage(prefs.durakFreeText, ""))) toast("Asistan kapalı: Gönder'e sen bas")
    }

    /** 64 dp eylem düğmesi (ana sayfa): [tone] verilirse soluk zemin + renkli kenar, [filled] ise dolu. */
    private fun homeBtn(label: String, icon: Ico.Kind, tone: Int?, filled: Boolean = false, onClick: () -> Unit): View =
        Kit.text(this, label, Ui.Type.BUTTON, when { filled -> Ui.ON_PRIMARY; tone != null -> tone; else -> Ui.FG }).apply {
            gravity = Gravity.CENTER; maxLines = 1
            val ink = when { filled -> Ui.ON_PRIMARY; tone != null -> tone; else -> Ui.FG }
            setCompoundDrawablesRelative(Ui.icon(this@MainActivity, icon, ink, 20f, 2.2f), null, null, null)
            compoundDrawablePadding = dp(10)
            setPadding(dp(16), 0, dp(16), 0)
            background = when {
                filled -> Ui.pressable(this@MainActivity, tone ?: Ui.SUCCESS, 20f)
                tone != null -> Ui.pressable(this@MainActivity, Ui.withAlpha(tone, 30), 20f, Ui.withAlpha(tone, 115))
                else -> Ui.pressable(this@MainActivity, Ui.SURFACE2, 20f)
            }
            isClickable = true; isFocusable = true
            contentDescription = label
            setOnClickListener { onClick() }
        }

    private fun actionRow(vararg v: View) = Kit.hbox(this).apply {
        v.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(0, dp(Ui.TOUCH.toInt()), 1f).apply { if (i > 0) marginStart = dp(12) }) }
    }

    /** Vardiya düğmesi: açıkken "Mola mı, gün bitti mi?" sorar (eskisi gibi); kapalıyken başlatır. */
    private fun onShiftButton() {
        if (KeepAwakeService.running) {
            // Mola ile gün sonu ayrı: mola günün raporunu sıfırlamaz.
            AlertDialog.Builder(this)
                .setTitle("Mola mı, gün bitti mi?")
                .setMessage("Mola: vardiya kapanır, günün raporu birikmeye devam eder.\n\nGünü bitir: günün raporu kapanır, bir sonraki başlangıç yeni gün sayılır.")
                .setPositiveButton("Mola") { _, _ -> toggleShift() }
                .setNegativeButton("Günü bitir") { _, _ -> toggleShift(endDay = true) }
                .setNeutralButton("Vazgeç", null)
                .show()
        } else if (WorkDay.stale(this)) {
            // Önceki gün kapatılmamış: sürücüye sor, kendiliğinden kapatma.
            val since = SimpleDateFormat("dd.MM HH:mm", tr).format(Date(WorkDay.start(this)))
            AlertDialog.Builder(this)
                .setTitle("Önceki gün açık kalmış")
                .setMessage("$since'de başlayan günü bitirmemişsin. Kapatıp yeni gün başlatayım mı?")
                .setPositiveButton("Kapat, yeni gün başlat") { _, _ ->
                    WorkDay.close(this, maxOf(WorkDay.lastShiftEnd(this), WorkDay.start(this)))
                    toggleShift()
                }
                .setNegativeButton("Aynı güne devam et") { _, _ -> toggleShift() }
                .setNeutralButton("Vazgeç", null)
                .show()
        } else toggleShift()
    }

    private fun onDayEnd() {
        AlertDialog.Builder(this)
            .setTitle("Gün bitsin mi?")
            .setMessage("Günün raporu kapanır. Bir sonraki vardiya yeni gün olarak başlar.")
            .setPositiveButton("Günü bitir") { _, _ ->
                WorkDay.close(this, maxOf(WorkDay.lastShiftEnd(this), WorkDay.start(this)))
                refreshLive()
                // v0.9.85: kapanan gün özet ekranında gösterilir (açıksa yenilenir)
                if (dayEnd != null) dayEnd?.refresh() else openDayEnd()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    /** Perdeyi aç: vardiya açık, perde ayarı açık ve asistan çalışıyorsa perde iner; değilse Martı açılır. */
    private fun canOpenCover() = KeepAwakeService.running && prefs.cover && MartiAccessibilityService.instance != null

    private fun rebuildActions(active: Boolean, dayOpen: Boolean) {
        val box = actionBox ?: return
        // v0.9.88: hangi ekranın düğmeleri çizileceği çizili ekrandan (Durak ekranında Martı'ya özgü düğme yok)
        val durak = workDurak == true
        val cover = !durak && canOpenCover()
        val sig = "$active|$dayOpen|$cover|${WorkDay.lastEnd(this) > 0L}|$durak"
        if (sig == actionSig) return
        actionSig = sig
        box.removeAllViews()
        fun martiOrDurak(): View = homeBtn("Martı'yı aç", Ico.Kind.CAR, null) { openMarti() }
        if (durak) {
            // Durak ekranı: kapalıyken büyük "Günü başlat" (= vardiyayı başlat); açıkken "Boşum bildir" + "Günü bitir"
            if (active) {
                box.addView(actionRow(
                    homeBtn("Boşum bildir", Ico.Kind.PIN, Ui.SUCCESS) { announceFree() },
                    // Mola / Günü bitir sorusu (Vardiya ekranındaki "Mola ver" ile aynı pencere)
                    homeBtn("Günü bitir", Ico.Kind.STOP, Ui.DANGER) { onShiftButton() },
                ))
            } else {
                box.addView(homeBtn("Günü başlat", Ico.Kind.PLAY, Ui.SUCCESS, filled = true) { onShiftButton() },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH.toInt())))
                if (dayOpen) box.addView(homeBtn("Günü bitir", Ico.Kind.STOP, Ui.DANGER) { onDayEnd() },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH.toInt())).apply { topMargin = dp(12) })
                if (dayOpen || WorkDay.lastEnd(this) > 0L) box.addView(homeBtn("Gün sonu özeti", Ico.Kind.CHART, null) { openDayEnd() },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH.toInt())).apply { topMargin = dp(12) })
            }
            return
        }
        if (active) {
            box.addView(actionRow(
                homeBtn("Mola ver", Ico.Kind.CUP, Ui.WARNING) { onShiftButton() },
                if (cover) homeBtn("Perdeyi aç", Ico.Kind.LOCK, null) {
                    Recorder.log(this, "PERDE", "Ana sayfadan perde açılıyor")
                    MartiAccessibilityService.instance?.openCoverFromApp()
                } else martiOrDurak(),
            ))
        } else {
            box.addView(homeBtn("Vardiyayı başlat", Ico.Kind.PLAY, Ui.SUCCESS, filled = true) { onShiftButton() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH.toInt())))
            val second = mutableListOf(martiOrDurak())
            if (dayOpen) second += homeBtn("Günü bitir", Ico.Kind.STOP, Ui.DANGER) { onDayEnd() }
            box.addView(actionRow(*second.toTypedArray()), Kit.lp().apply { topMargin = dp(12) })
            // v0.9.85: gün sonu özeti vardiya kapalıyken buradan yeniden açılır
            if (dayOpen || WorkDay.lastEnd(this) > 0L) box.addView(homeBtn("Gün sonu özeti", Ico.Kind.CHART, null) { openDayEnd() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(Ui.TOUCH.toInt())).apply { topMargin = dp(12) })
        }
    }

    /** Bugünün işleri (en yenisi üstte, en çok 5); iptaller soluk. Adres kaydedilmediği için saat · km · karar yazılır. */
    private fun fillJobs(box: LinearLayout) {
        box.removeAllViews()
        // 18.12 kaydı: liste dosyadan değil [Finance] görüntüsünden gelir (ana iş parçacığı dosya okumaz)
        val jobs = (Finance.snapshot(this)?.jobs ?: emptyList()).takeLast(5).reversed()
        if (jobs.isEmpty()) {
            box.addView(Kit.text(this, "Bugün henüz iş yok", Ui.Type.BODY, Ui.MUTED)); return
        }
        val f = SimpleDateFormat("HH:mm", tr)
        jobs.forEachIndexed { i, o ->
            if (i > 0) box.addView(Kit.divider(this, 58f))
            val cancelled = o.optString("status") == "iptal"
            val level = o.optString("level")
            val tone = when {
                cancelled -> Ui.FAINT
                level.contains("Zarar", true) -> Ui.DANGER
                level.contains("Makul", true) -> Ui.WARNING
                else -> Ui.SUCCESS
            }
            val kmv = (o.optDouble("gpsPickupKm", 0.0) + o.optDouble("gpsTripKm", 0.0)).takeIf { it > 0.3 } ?: o.optDouble("offerKm", 0.0)
            val row = Kit.hbox(this).apply { setPadding(0, dp(10), 0, dp(10)); minimumHeight = dp(48) }
            row.addView(Kit.text(this, f.format(Date(o.optLong("accepted"))), Ui.Type.FIGURE_S, Ui.MUTED).apply { textSize = 15f },
                Kit.lp(dp(58), Kit.WRAP))
            // 18.12 kaydı: havale fazlası (bahşiş) işin satırında görünür
            val tip = o.optDouble("tip", 0.0).takeIf { !cancelled && it >= 0.5 }?.let { "+${money(it)} bahşiş" }
            row.addView(Kit.text(this, listOfNotNull(km(kmv), if (cancelled) "iptal" else level.ifBlank { null }, tip).joinToString(" · "),
                Ui.Type.BODY, if (cancelled) Ui.FAINT else Ui.FG).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                Kit.lp(0, Kit.WRAP, 1f))
            val net = o.optDouble("net", Double.NaN)
            val amount = when {
                cancelled -> "—"
                !net.isNaN() -> (if (net >= 0) "+" else "") + money(net)
                else -> money(o.optDouble("passenger", 0.0))
            }
            row.addView(Kit.text(this, amount, Ui.Type.FIGURE_S, tone).apply { textSize = 18f })
            box.addView(row)
        }
    }

    private fun refreshLive() {
        val on = isServiceEnabled()
        statusTv.text = (if (on) "Asistan etkin" else "Asistan kapalı · Ayarlar > Kurulum") +
            (if (KeepAwakeService.running) (if (KeepAwakeService.gpsOn) " · GPS açık" else " · GPS yok") else "")
        statusTv.setTextColor(fg)
        statusTv.setCompoundDrawablesRelative(Ui.icon(this, Ico.Kind.DOT, if (on) green else red, 10f), null, null, null)

        sleepNote?.visibility = if (prefs.sleeping) View.VISIBLE else View.GONE
        // 17.12 incelemesi: oran satırı canlı değildi; Martı'da Meşgul ekranına bakıp dönünce "henüz okunmadı" kalıyordu
        rateLineUpd?.invoke()
        val active = KeepAwakeService.running
        val dayOpen = WorkDay.isOpen(this)
        headPill?.let {
            when {
                active -> Kit.setChip(it, "Vardiya açık", Ui.SUCCESS)
                dayOpen -> Kit.setChip(it, "Molada", Ui.WARNING)
                else -> Kit.setChip(it, "Kapalı", Ui.MUTED)
            }
        }
        rebuildActions(active, dayOpen)
        refreshHealthNote()
        // 18.12 kaydı (v0.9.79 taraması): burada 3 sn'de bir dosyalar okunuyor, vardiya açıkken "vardiya kârı" (brüt − yakıt)
        // net gibi gösteriliyordu; perde ve baloncuk ise günün net'ini. Artık hepsi [Finance] görüntüsünden, tek net tanımıyla.
        val fin = Finance.snapshot(this)
        heroCap?.text = when {
            fin?.pending == true -> "Sıradaki gün · vardiya başlamadı"
            dayOpen -> "Bugün net"
            WorkDay.lastEnd(this) > 0L -> "Son gün net · kapatıldı"
            else -> "Bugün net"
        }
        liveNet?.let { tvNet ->
            val t = fin?.live
            if (t == null) {
                shiftChip?.let { Kit.setChip(it, "Kapalı", Ui.MUTED) }
                tvNet.text = "₺0"; tvNet.setTextColor(Ui.FAINT)
                listOf(liveGross, liveFuel, liveHour).forEach { it?.set("—", Ui.FAINT) }
                liveFuel?.label?.text = "Yakıt"
                liveLine?.text = "Başlatınca km ve kazanç GPS ile canlı sayılır."
            } else {
                shiftChip?.let { Kit.setChip(it, hm(t.onlineMin), Ui.SUCCESS) }
                tvNet.text = money(t.net); tvNet.setTextColor(if (t.net >= 0) Ui.FG else Ui.DANGER)
                liveGross?.set(money(t.gross))
                liveFuel?.set("−" + money(t.fuelBurned))
                liveFuel?.label?.text = "Yakıt · ${lt(t.fuelLiters)}"
                liveHour?.set(money(t.netPerHour))
                liveLine?.text = "${t.jobsDone} iş · ${km(t.gpsKm)} · boş ${km(t.emptyKm)} · yakıt sonrası ${money(t.shiftProfit)}"
            }
        }
        if (fin != null) heroNet?.let { tvNet ->
            val d = fin.today
            val day = fin.day
            tvNet.text = money(d.net); tvNet.setTextColor(if (d.net >= 0) Ui.FG else Ui.DANGER)
            heroLine?.text = listOfNotNull("${d.jobsDone} iş", if (d.onlineMin > 0) "${money(d.netPerHour)}/sa" else null,
                if (d.onlineMin > 0) hm(d.onlineMin) else null).joinToString(" · ")
            heroRing?.set(if (day.target > 0) (d.net / day.target).toFloat() else 0f, Ui.SUCCESS)
            heroPct?.text = day.pct?.let { "%$it" } ?: "—"
            heroPct?.setTextColor(if (day.pct != null) Ui.SUCCESS else Ui.FAINT)
            // Hafta: çalışma gününe göre sütunlar; toplam sütunların toplamıdır
            weekTotal?.text = money(fin.weekNet)
            val todayIdx = (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7
            heroBars?.set(fin.weekDays.map { it ?: 0.0 }, listOf("P", "S", "Ç", "P", "C", "C", "P"), todayIdx)
            // Liste yalnız kayıt değişince yeniden kurulur
            if (slowAt != fin.version + 1) {
                slowAt = fin.version + 1
                jobsBox?.let { fillJobs(it) }
            }
        }
        lastOfferTv?.text = "Son teklif: " + prefs.lastOffer.ifBlank { "henüz yok" }
        // v0.9.87 durak modu: Durak ekranı açıkken gelen iş / kâtip mesajı 3 sn içinde görünür
        durakBox?.let { refreshDurak(it) }
        // v0.9.88: çalışma modu başka yerden değiştiyse (Ayarlar > Durak) Çalışma sekmesi doğru ekranı çizsin
        workDurak?.let { if (it != prefs.durakMode && tab == 0) h.post { if (tab == 0 && workDurak != null && workDurak != prefs.durakMode) showTab(0) } }
    }

    /**
     * Martı paketi kartı: son paket ne zaman alındı, ne zaman biter, ne kadar kaldı, kendini ne kadar çıkardı.
     * Ana sayfada ve Giderler'de aynı kart.
     */
    private fun packageCard(): LinearLayout {
        val now = System.currentTimeMillis()
        val end = Earnings.pkgEnd(prefs.pkgStart, prefs.pkgType)
        val left = Earnings.remaining(end, now)
        val chip = if (!prefs.pkgActive) null else Kit.chip(this, if (left.isBlank()) prefs.pkgType else left,
            if (end > 0L && end <= now) Ui.DANGER else if (end > 0L && end - now < 3 * 3_600_000L) Ui.WARNING else Ui.SUCCESS, dot = true)
        val c = Kit.card(this, "Martı paketi", chip)
        if (!prefs.pkgActive) {
            c.addView(Kit.text(this, "Paket girilmedi. Giderler'den paket aldığını yazınca burada başlangıcı ve bitişi görünür.", Ui.Type.BODY, Ui.MUTED))
            return c
        }
        val f = SimpleDateFormat("d MMMM EEEE, HH:mm", tr)
        c.addView(Kit.text(this, "${prefs.pkgType.replaceFirstChar { it.titlecase(tr) }} paket · ${money(prefs.pkgAmount.toDouble())}", Ui.Type.HEADING))
        fun line(l: String, v: String) = Kit.Line(this, l).apply { set(v); value.typeface = Ui.TEXT_MEDIUM; value.textSize = 15f }
        c.addView(line("Alındı", f.format(Date(prefs.pkgStart))), Kit.lp().apply { topMargin = Kit.dp(this@MainActivity, 8f) })
        if (end > 0L) c.addView(line(if (end <= now) "Bitti" else "Bitiyor", f.format(Date(end))))
        // Kendini çıkarma: paketin parası işlerden ne kadar geri geldi
        val pct = if (prefs.pkgAmount > 0f) (prefs.pkgNet / prefs.pkgAmount).coerceIn(0f, 1f) else 0f
        val bar = Kit.SplitBar(this).apply { set(pct to Ui.SUCCESS, (1f - pct) to Ui.SURFACE3) }
        c.addView(bar, Kit.lp().apply { topMargin = Kit.dp(this@MainActivity, 12f); bottomMargin = Kit.dp(this@MainActivity, 6f) })
        c.addView(Kit.text(this, if (prefs.pkgAmortized) "Paket kendini çıkardı · ${prefs.pkgKm.roundToInt()} km · ${prefs.pkgJobs} iş"
            else "Çıkan ${money(prefs.pkgNet.toDouble())} / ${money(prefs.pkgAmount.toDouble())} · ${prefs.pkgKm.roundToInt()} km · ${prefs.pkgJobs} iş",
            Ui.Type.CAPTION, Ui.MUTED))
        return c
    }

    private fun toggleShift(force: Boolean = false, endDay: Boolean = false) {
        val i = Intent(this, KeepAwakeService::class.java)
        if (KeepAwakeService.running && !force && Tracker.phase != Tracker.Phase.NONE) {
            // İş sürerken vardiya biterse o işin km'si ve kazancı eksik yazılır
            AlertDialog.Builder(this).setTitle("Süren bir yolculuk var")
                .setMessage("Vardiyayı şimdi bitirirsen bu işin km ve kazancı eksik hesaplanır. Yolculuk bitince bitirmen daha doğru.")
                .setPositiveButton("Vazgeç", null)
                .setNegativeButton("Yine de bitir") { _, _ -> toggleShift(force = true, endDay = endDay) }.show()
            return
        }
        if (KeepAwakeService.running) {
            startService(i.setAction(if (endDay) KeepAwakeService.ACTION_END_DAY else KeepAwakeService.ACTION_STOP))
            // v0.9.85: vardiya kapanınca metin penceresi yerine gün sonu özeti ekranı (aynı net, tek kart)
            h.postDelayed({ refreshLive(); openDayEnd() }, 700)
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

    /** Raporlar: gün gün net (hafta / ay) ve km dağılımı. Yazı yerine bakışta okunan grafik, rakamlar yanındaki satırlarda. */
    private fun buildReportCharts(col: LinearLayout, t: Earnings.Totals) {
        val d = { v: Float -> Kit.dp(this, v) }
        // Gün gün net
        if (reportKind != 0) {
            val from = if (reportKind == 1) Reports.weekStart() else Reports.monthStart()
            val now = System.currentTimeMillis()
            val n = if (reportKind == 1) 7 else ((now - from) / 86_400_000L + 1).toInt().coerceIn(1, 31)
            val days = try { Reports.daily(this, from, n) } catch (_: Exception) { emptyList() }
            if (days.any { it.jobsDone > 0 || it.net != 0.0 }) {
                val c = Kit.card(this, "Gün gün net"); col.addView(c)
                val todayIdx = ((Reports.dayStart() - Reports.dayStart(from)) / 86_400_000L).toInt()
                val labels = if (reportKind == 1) listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz")
                    else days.indices.map { i -> if (i == 0 || (i + 1) % 5 == 0) "${i + 1}" else "" }
                c.addView(Charts.Bars(this, 140f).apply { set(days.map { it.net }, labels, todayIdx) },
                    Kit.lp().apply { topMargin = d(4f) })
                val worked = days.filter { it.onlineMin > 0 }
                if (worked.isNotEmpty()) {
                    val best = days.withIndex().maxByOrNull { it.value.net }!!
                    val bestName = if (reportKind == 1) labels[best.index] else "${best.index + 1}."
                    c.addView(Kit.Line(this, "En iyi gün").apply { set("$bestName · ${money(best.value.net)}", Ui.SUCCESS) },
                        Kit.lp().apply { topMargin = d(8f) })
                    c.addView(Kit.Line(this, "Çalışılan gün ortalaması").apply { set(money(worked.sumOf { it.net } / worked.size)) })
                }
            }
        }
        // Km dağılımı
        val all = t.gpsKm + t.personalKm
        if (all > 0.5) {
            val c = Kit.card(this, "Km nereye gitti"); col.addView(c)
            c.addView(Kit.text(this, "%${t.emptyShare.roundToInt()}", Ui.Type.FIGURE_L,
                when { t.emptyShare >= 50 -> Ui.DANGER; t.emptyShare >= 35 -> Ui.WARNING; else -> Ui.SUCCESS }))
            c.addView(Kit.text(this, "boş gezme · iş ararken gidilen yolun payı", Ui.Type.CAPTION, Ui.MUTED))
            val emptyC = Ui.FAINT; val pickC = Ui.WARNING; val tripC = Ui.SUCCESS; val persC = Ui.SURFACE3
            c.addView(Kit.SplitBar(this).apply {
                set(t.tripKm.toFloat() to tripC, t.pickupKm.toFloat() to pickC, t.emptyKm.toFloat() to emptyC, t.personalKm.toFloat() to persC)
            }, Kit.lp().apply { topMargin = d(14f); bottomMargin = d(6f) })
            c.addView(Kit.Line(this, "Yolcuyla", tripC).apply { set(km(t.tripKm)) })
            c.addView(Kit.Line(this, "Yolcuya giderken", pickC).apply { set(km(t.pickupKm)) })
            c.addView(Kit.Line(this, "Boş (iş ararken)", emptyC).apply { set(km(t.emptyKm)) })
            if (t.personalKm > 0.05) c.addView(Kit.Line(this, "Müsait değilken (şahsi)", persC).apply { set(km(t.personalKm)) })
            val f = prefs.kmFactorsLearned
            val notes = listOfNotNull(
                if (f.active) "Martı'nın yazdığı yolculuk km'si gerçekte " +
                    (if (f.tripPercent == 0) "aynı" else if (f.tripPercent > 0) "%${f.tripPercent} uzun" else "%${-f.tripPercent} kısa") +
                    " çıkıyor (son ${f.n} iş)." else null,
                try { Reports.realConsumption(this) } catch (_: Exception) { null }?.let {
                    "Yakıt alımlarına göre tüketim en çok ${String.format(tr, "%.1f", it)} L/100 km (ayarda ${String.format(tr, "%.1f", prefs.consumption)}; vardiya dışı yol GPS'e girmediği için üst sınırdır)."
                },
            )
            notes.forEach { c.addView(Kit.text(this, it, Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(0, d(10f), 0, 0) }) }
        }
    }

    /** Ne zaman ve nerede kazandırıyor: gün × saat ısı haritası ve en iyi bölgeler. */
    private fun buildWhenWhere(col: LinearLayout) {
        val d = { v: Float -> Kit.dp(this, v) }
        val grid = try { Reports.hourGrid(this) } catch (_: Exception) { null }
        if (grid != null && grid.sumOf { row -> row.count { it != null } } >= 4) {
            val c = Kit.card(this, "Hangi saat kazandırıyor"); col.addView(c)
            c.addView(Charts.Heatmap(this).apply { set(grid) }, Kit.lp().apply { topMargin = d(4f) })
            c.addView(Kit.text(this, "Her kare bir saatin saat başı neti: parlak yeşil çok, koyu az, boş kare çalışılmamış saat.",
                Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(0, d(10f), 0, 0) })
        }
        val zones = try { GpsLearn.bestZones(Reports.zones(this)) } catch (_: Exception) { emptyList() }
        if (zones.isNotEmpty()) {
            val c = Kit.card(this, "Teklifin bol olduğu yerler"); col.addView(c)
            val here = Tracker.lastLocation?.let { GpsLearn.cellOf(it.latitude, it.longitude) }
            zones.forEachIndexed { i, z ->
                val where = here?.let { h -> GpsLearn.cellKm(h, z.cell)?.let { k -> if (k < 1.2) "bulunduğun yer" else "${String.format(tr, "%.1f", k)} km ${direction(h, z.cell)}" } }
                    ?: GpsLearn.centerOf(z.cell)?.let { (la, lo) -> String.format(Locale.US, "%.2f, %.2f", la, lo) } ?: z.cell
                val avg = if (z.jobs > 0) " · iş başı ${money(z.net / z.jobs)}" else ""
                c.addView(Kit.Line(this, "${i + 1}. $where").apply { set("${z.offers} teklif$avg") })
            }
            c.addView(Kit.text(this, "Konum yaklaşık 1 km'lik karelere yuvarlanır, yalnız telefonda saklanır.",
                Ui.Type.CAPTION, Ui.FAINT).apply { setPadding(0, d(8f), 0, 0) })
        }
    }

    /** [from] karesinden [to] karesine kaba yön (kuzey, kuzeydoğu …). */
    private fun direction(from: String, to: String): String {
        val a = GpsLearn.centerOf(from) ?: return ""
        val b = GpsLearn.centerOf(to) ?: return ""
        val dy = b.first - a.first
        val dx = (b.second - a.second) * Math.cos(Math.toRadians(a.first))
        val deg = (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360
        val names = listOf("kuzeyde", "kuzeydoğuda", "doğuda", "güneydoğuda", "güneyde", "güneybatıda", "batıda", "kuzeybatıda")
        return names[((deg + 22.5) / 45).toInt() % 8]
    }

    private fun buildReportsTab(col: LinearLayout) {
        col.addView(Kit.Segmented(this, listOf("Bugün", "Bu hafta", "Bu ay"), reportKind) { reportKind = it; showTab(1) },
            Kit.lp().apply { topMargin = Kit.dp(this@MainActivity, 8f) })
        val t = when (reportKind) { 0 -> Reports.today(this); 1 -> Reports.week(this); else -> Reports.month(this) }

        // Tek büyük rakam: net. Altında bütünün (brüt) parçaları: ince çubuk + satırlar
        val c = Kit.card(this, t.title); col.addView(c)
        c.addView(Kit.text(this, money(t.net), Ui.Type.HERO, if (t.net >= 0) Ui.FG else Ui.DANGER))
        c.addView(Kit.text(this, "Net · ${t.jobsDone} iş · ${hm(t.onlineMin)} · saat başı ${money(t.netPerHour)}", Ui.Type.CAPTION, Ui.MUTED))
        val g = t.gross.toFloat(); val cost = t.cost.toFloat()
        val bar = Kit.SplitBar(this)
        if (cost <= g) bar.set(cost to Ui.FAINT, (g - cost) to Ui.SUCCESS) else bar.set(g to Ui.FAINT, (cost - g) to Ui.DANGER)
        c.addView(bar, Kit.lp().apply { topMargin = Kit.dp(this@MainActivity, 16f); bottomMargin = Kit.dp(this@MainActivity, 6f) })
        if (cost > g) c.addView(Kit.text(this, "Masraf henüz çıkmadı: ${money((cost - g).toDouble())} eksik", Ui.Type.CAPTION, Ui.DANGER))
        fun line(label: String, v: String, dot: Int = 0, strong: Boolean = false) = Kit.Line(this, label, dot, strong).apply { set(v) }
        c.addView(line("Brüt", money(t.gross), strong = true))
        c.addView(line("Yolcudan alınan", money(t.passenger)))
        if (t.tips > 0) c.addView(line("Bahşiş", money(t.tips)))
        if (t.bonus > 0) c.addView(line("Martı bonusu", money(t.bonus)))
        c.addView(Kit.divider(this).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = Kit.dp(this@MainActivity, 6f) })
        c.addView(line("Gider", "−" + money(t.cost), strong = true))
        c.addView(line("Yakılan yakıt", "${lt(t.fuelLiters)} · −${money(t.fuelBurned)}", Ui.FAINT))
        c.addView(line("Martı payı", "−" + money(t.martiShare), Ui.FAINT))
        c.addView(line("Diğer iş giderleri", "−" + money(t.other), Ui.FAINT))
        // 18.12 kaydı: kişisel harcama görünür ama neti düşürmez
        if (t.personal > 0) c.addView(Kit.text(this, "Kişisel harcama ${money(t.personal)} · nete girmez", Ui.Type.CAPTION, Ui.MUTED)
            .apply { setPadding(0, Kit.dp(this@MainActivity, 6f), 0, 0) })
        Earnings.tankLine(t).takeIf { it.isNotBlank() }?.let {
            c.addView(Kit.text(this, it, Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(0, Kit.dp(this@MainActivity, 10f), 0, 0) })
        }

        buildReportCharts(col, t)

        // Tam döküm (paylaşılan / yapay zekâya giden yazı) istenince açılır
        val full = Kit.text(this, Reports.text(t), Ui.Type.CAPTION, Ui.MUTED).apply {
            typeface = Typeface.MONOSPACE; textSize = 12f; visibility = View.GONE
            setPadding(Kit.dp(this@MainActivity, Ui.PAD), 0, Kit.dp(this@MainActivity, Ui.PAD), Kit.dp(this@MainActivity, Ui.PAD))
        }
        val dump = Kit.group(this); col.addView(dump)
        dump.addView(Kit.row(this, Ico.Kind.FILE, "Tam döküm", "Paylaşılan rapor yazısı") {
            full.visibility = if (full.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })
        dump.addView(full)

        col.addView(Kit.button(this, "Paylaş", Kit.Btn.PRIMARY) {
            val files = Reports.export(this, t)
            toast("Kaydedildi: Belgeler/Asistan/Raporlar")
            shareFiles(files, t.title)
        }, Kit.lp().apply { topMargin = Kit.dp(this@MainActivity, 16f) })
        col.addView(Kit.button(this, "Yapay zekâ yorumu", Kit.Btn.SECONDARY) {
            if (!Gemini.ready(prefs)) { toast("Ayarlar > Yapay zekâ bölümüne Gemini anahtarını gir"); return@button }
            toast("Yorumlanıyor…")
            Gemini.ask(this, prefs, Gemini.REPORT_SYSTEM, Reports.text(t)) { out ->
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Yapay zekâ yorumu · ${t.title}")
                        .setMessage(out ?: "Cevap alınamadı.").setPositiveButton("Tamam", null).show()
                }
            }
        }, Kit.lp().apply { topMargin = Kit.dp(this@MainActivity, 8f) })
        col.addView(Kit.button(this, "Asistan klasörünü aç", Kit.Btn.GHOST) { openAsistanFolder() },
            Kit.lp().apply { topMargin = Kit.dp(this@MainActivity, 4f) })
        col.addView(Kit.text(this, "Raporlar kendiliğinden kaydedilir: vardiya ve gün bitince günlük, hafta ve ay dolunca haftalık ve aylık (Belgeler/Asistan/Raporlar; kayıt zip'leri Belgeler/Asistan/Debug).", Ui.Type.CAPTION, Ui.FAINT)
            .apply { setPadding(Kit.dp(this@MainActivity, 4f), Kit.dp(this@MainActivity, 8f), Kit.dp(this@MainActivity, 4f), 0) })

        val r = Kit.card(this, "Öneriler"); col.addView(r)
        Reports.recommendations(this).forEach { r.addView(Kit.text(this, "• $it", Ui.Type.BODY).apply { setPadding(0, Kit.dp(this@MainActivity, 4f), 0, 0) }) }

        buildWhenWhere(col)

        val j = Kit.card(this, "Son işler"); col.addView(j)
        val jobs = Store.readAll(this, Store.JOBS).takeLast(15).reversed()
        if (jobs.isEmpty()) j.addView(Kit.text(this, "Henüz kayıtlı iş yok", Ui.Type.BODY, Ui.MUTED))
        val f = SimpleDateFormat("dd.MM HH:mm", tr)
        jobs.forEach { o ->
            val st = o.optString("status")
            val bonus = o.optDouble("bonus", 0.0)
            val kmv = km(o.optDouble("gpsPickupKm", 0.0) + o.optDouble("gpsTripKm", 0.0))
            val ln = Kit.Line(this, "${f.format(Date(o.optLong("accepted")))} · $kmv" + (if (st == "iptal") " · iptal" else ""))
            ln.set(if (st == "iptal") "—" else money(o.optDouble("passenger", 0.0)) + (if (bonus > 0) " +${money(bonus)}" else ""),
                if (st == "iptal") Ui.FAINT else Ui.FG)
            j.addView(ln)
        }

        col.addView(Kit.section(this, "Tehlikeli"))
        col.addView(Kit.button(this, "Kayıtları sıfırla (ayarlar kalır)", Kit.Btn.DANGER) {
            if (KeepAwakeService.running || Tracker.shiftActive) { toast("Önce vardiyayı bitir, sonra sıfırla"); return@button }
            AlertDialog.Builder(this).setTitle("Kayıtlar sıfırlansın mı?")
                .setMessage("Bütün işler, vardiyalar, harcamalar, gelen paralar, yakıt alımları, Martı paketi ve saat istatistikleri silinir.\n\nAyarlara dokunulmaz: otomatik kabul, yol tarifi, kabul eşikleri, yakıt tüketimi, mesajlar ve anahtarlar olduğu gibi kalır. Silmeden önce yedek alınır; istersen \"Yedekten geri yükle\" ile geri getirirsin.")
                .setPositiveButton("Sıfırla") { _, _ ->
                    AlertDialog.Builder(this).setTitle("Emin misin?")
                        .setMessage("Bütün kayıtlar silinecek. Ayarlar kalacak.")
                        .setPositiveButton("Evet, sil") { _, _ ->
                            val f = Reports.resetAll(this)
                            if (f == null) toast("Yedek alınamadı, hiçbir şey silinmedi")
                            else {
                                MartiAccessibilityService.instance?.applyPrefs()
                                AlertDialog.Builder(this).setTitle("Kayıtlar sıfırlandı")
                                    .setMessage("Ayarların olduğu gibi duruyor.\n\nYedek: ${PublicFiles.WHERE}/${Backup.FOLDER}/${f.name}")
                                    .setPositiveButton("Tamam", null).show()
                            }
                            showTab(1)
                        }
                        .setNegativeButton("Vazgeç", null).show()
                }
                .setNegativeButton("Vazgeç", null).show()
        }, Kit.lp().apply { topMargin = Kit.dp(this@MainActivity, 8f) })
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

    // ------------------------------------------------------------ Enpara hesap defteri (v0.9.85)

    private var ledger: LedgerScreen? = null

    private var dayEnd: DayEndScreen? = null
    private var health: HealthScreen? = null

    /** v0.9.85 gün sonu özeti: vardiya kapanınca ve ana sayfadaki düğmeden açılır. */
    private fun openDayEnd() {
        if (dayEnd != null) { dayEnd?.refresh(); return }
        val s = DayEndScreen(this, onClose = { closeDayEnd() }, onEndDay = { onDayEnd() },
            onLedger = { closeDayEnd(); openLedger() },
            onWeek = { closeDayEnd(); reportKind = 1; showTab(1) })
        dayEnd = s
        addContentView(s.view, android.view.ViewGroup.LayoutParams(Kit.MATCH, Kit.MATCH))
        s.refresh()
    }

    private fun closeDayEnd() {
        val s = dayEnd ?: return
        dayEnd = null
        (s.view.parent as? android.view.ViewGroup)?.removeView(s.view)
        showTab(tab)
    }

    /** v0.9.85 Sağlık ekranı: izin ve sistem ayarı denetimi ([Health]). */
    private fun openHealth() {
        if (health != null) return
        val s = HealthScreen(this) { closeHealth() }
        health = s
        addContentView(s.view, android.view.ViewGroup.LayoutParams(Kit.MATCH, Kit.MATCH))
    }

    private fun closeHealth() {
        val s = health ?: return
        health = null
        (s.view.parent as? android.view.ViewGroup)?.removeView(s.view)
        healthAt = 0L
        showTab(tab)
    }

    private var healthNote: TextView? = null
    private var healthAt = 0L
    private val createdAt = System.currentTimeMillis()

    /**
     * Ana ekrandaki küçük sağlık uyarısı: sorun varsa görünür, dokununca Sağlık açılır. 15 sn'de bir denetlenir;
     * açılışın ilk saniyelerinde servisler henüz bağlanmamış olabilir, o yüzden beklenir.
     */
    private fun refreshHealthNote() {
        val tv = healthNote ?: return
        val now = System.currentTimeMillis()
        if (now - createdAt < 5_000 || now - healthAt < 15_000) return
        healthAt = now
        val note = try { Health.homeNote(Health.items(Health.read(this))) } catch (_: Exception) { null }
        tv.text = note?.let { "$it · dokun" } ?: ""
        tv.visibility = if (note != null) View.VISIBLE else View.GONE
    }

    /** Hesap defteri ekranını bütün sayfanın üstüne açar (geri: kapanır, alttaki sekme yenilenir). */
    private fun openLedger() {
        if (ledger != null) return
        val s = LedgerScreen(this) { closeLedger() }
        ledger = s
        addContentView(s.view, android.view.ViewGroup.LayoutParams(Kit.MATCH, Kit.MATCH))
    }

    private var coverTheme: CoverThemeScreen? = null

    /** v0.9.85 "Perde arka planı" seçim ekranı. */
    private fun openCoverTheme() {
        if (coverTheme != null) return
        val s = CoverThemeScreen(this, onClose = { closeCoverTheme() },
            onChanged = { MartiAccessibilityService.instance?.applyPrefs() },
            onPickPhoto = {
                try {
                    startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                    }, REQ_BG)
                } catch (_: Exception) { toast("Galeri açılamadı") }
            },
            onRemovePhoto = {
                prefs.coverWallpaper = ""
                File(filesDir, Cover.WALLPAPER_FILE).delete()
                File(filesDir, Cover.BG_FILE).delete()
                Recorder.log(this, "PERDE", "Arka plan resmi kaldırıldı · zemin hazır tema ${CoverTheme.of(prefs.coverTheme).name}")
                MartiAccessibilityService.instance?.applyPrefs()
                toast("Perde arka plan resmi kaldırıldı")
            })
        coverTheme = s
        addContentView(s.view, android.view.ViewGroup.LayoutParams(Kit.MATCH, Kit.MATCH))
    }

    private fun closeCoverTheme() {
        val s = coverTheme ?: return
        coverTheme = null
        (s.view.parent as? android.view.ViewGroup)?.removeView(s.view)
        showTab(tab)
    }

    private fun closeLedger() {
        val s = ledger ?: return
        ledger = null
        (s.view.parent as? android.view.ViewGroup)?.removeView(s.view)
        showTab(tab)
    }

    private fun buildExpensesTab(col: LinearLayout) {
        // v0.9.85: Enpara hesap defteri (bakiye + hareketler); gider toplamlarından ayrı, bakiye içindir
        col.addView(Kit.group(this).apply {
            val acc = Finance.snapshot(this@MainActivity)?.account
            val bal = acc?.balance
            addView(Kit.row(this@MainActivity, Ico.Kind.CASH, "Enpara hesap defteri",
                when {
                    acc == null -> "Bakiye ve hesap hareketleri"
                    bal == null -> "Bakiyeni bir kez yaz, hareketler bildirimlerden izlensin"
                    acc.diff != null -> "Bildirimdeki bakiye ile fark var · aç ve düzelt"
                    else -> "Bugün +${money(acc.todayIn)} · −${money(acc.todayOut)}"
                },
                value = bal?.let { money(it) }, tone = if (acc?.diff != null) Ui.WARNING else Ui.FG) { openLedger() })
        })
        val c = cardBox(); col.addView(c)
        c.addView(cap("YAKIT"))
        c.addView(tv("Yakıt alımı depoya alınan yakıt olarak kaydedilir, gidere yazılmaz: gider, sürdüğün km üzerinden yaktıkça düşer. Litre yazarsan litre fiyatı güncellenir.", 12f, false, dim))
        c.addView(label("Yakıt alımı: ödenen TL"))
        val amt = num(null); c.addView(amt)
        c.addView(label("Yakıt alımı: litre (bilmiyorsan boş bırak)"))
        val lit = num(null); c.addView(lit)
        c.addView(label("Tüketim (L/100 km, göstergeden; yakıt gideri ve teklif hesabında kullanılır)"))
        val cons = num(prefs.consumption); c.addView(cons)
        c.addView(tv("Yakıt hesabı: ₺${f2(prefs.fuelPrice)}/L × ${f1(prefs.consumption)} L/100 km = ₺${f2(prefs.fuelTlPerKm)}/km", 13f, false, dim))
        c.addView(button("Yakıtı kaydet", green) {
            fun v(e: EditText) = e.text.toString().replace(',', '.').toDoubleOrNull()
            // Olağan dışı tüketim ayar olmaz: kapanan vardiyalar yakıt hesabını kalıcı saklar
            val badCons = v(cons)?.let { c -> if (Earnings.consumptionOk(c)) { prefs.consumption = c.toFloat(); false } else true } ?: false
            val l = v(lit); val a = v(amt)
            if (badCons) toast("Tüketim ${Earnings.CONS_MIN.toInt()}–${Earnings.CONS_MAX.toInt()} L/100 km arası olmalı, kaydedilmedi")
            if (a != null && a > 0) {
                Expenses.addFuel(this, a, l?.takeIf { it > 0 })
                val warn = l?.takeIf { it > 0 }?.let { Earnings.priceWarning(a, it) }
                toast(warn ?: "Yakıt alımı ${money(a)} kaydedildi")
            } else if (l != null && l > 0) toast("Ödenen tutarı da yaz")
            else if (!badCons) toast("Tüketim kaydedildi")
            showTab(2)
        })
        if (prefs.refuelHistory.isNotBlank()) {
            c.addView(tv("Son alımlar:\n" + prefs.refuelHistory.lines().take(5).joinToString("\n"), 13f, false, dim))
        }

        // --- Harcamalar
        val e = cardBox(); col.addView(e)
        e.addView(cap("GİDERLER"))
        val dT = Reports.today(this); val wT = Reports.week(this)
        // Bu sekmedeki toplamlar ödemedir (pompa ve paket tam tutarıyla); net hesabındaki gider Raporlar'dadır
        val paid = Kit.hbox(this)
        val sd = Kit.Stat(this, "Bu gün ödenen", Ui.Type.FIGURE_M).apply { set(money(dT.paidTotal)) }
        val sw = Kit.Stat(this, "Bu hafta ödenen", Ui.Type.FIGURE_M).apply { set(money(wT.paidTotal)) }
        paid.addView(sd, Kit.lp(0, Kit.WRAP, 1f)); paid.addView(sw, Kit.lp(0, Kit.WRAP, 1f))
        e.addView(paid)
        e.addView(Kit.text(this, "Gün: yakıt alımı ${money(dT.tankPaid)} · Martı ${money(dT.pkgPaid)} · diğer iş gideri ${money(dT.other)} · kişisel ${money(dT.personal)}\n" +
            "Hafta (Pzt–Paz): yakıt alımı ${money(wT.tankPaid)} · Martı ${money(wT.pkgPaid)} · diğer iş gideri ${money(wT.other)} · kişisel ${money(wT.personal)}", Ui.Type.CAPTION, Ui.MUTED)
            .apply { setPadding(0, Kit.dp(this@MainActivity, 12f), 0, 0) })
        e.addView(Kit.text(this, "Ödenen = elle girdiklerin + Enpara kartından yakalananlar (kart harcamaları vardiya kapalıyken de yazılır). Neti yalnız iş giderleri düşürür: yakıt, Martı ve elle girdiklerin iş gideridir; karttan yakalanan diğer harcamalar ve giden transferler kişisel sayılır, nete girmez (iş içinse satıra dokunup \"İş gideri yap\"). Aynı yakıt ya da paket hem karttan gelip hem elle girildiyse bir kez sayılır. Net hesabında yakıt alımı değil yakılan yakıt, haftalık pakette günlük pay (1/7) düşülür. Düzeltmek ya da silmek için satıra dokun.", Ui.Type.CAPTION, Ui.FAINT)
            .apply { setPadding(0, Kit.dp(this@MainActivity, 8f), 0, 0) })
        val f = SimpleDateFormat("dd.MM HH:mm", tr)
        // Bu haftanın ve bu günün satırları (gün haftadan önce başlamış olabilir)
        val allExp = Expenses.list(this, minOf(Reports.weekStart(), Reports.todayFrom(this)))
        val dupExp = Expenses.duplicates(Store.readAll(this, Expenses.FILE))
        allExp.takeLast(40).reversed().forEach { o ->
            val et = o.optLong("t"); val eAmt = o.optDouble("amount", 0.0)
            val isFuel = o.optString("category") == "Yakıt"
            val eLit = o.optDouble("liters", 0.0)
            fun askLiters() {
                val inp = num(if (eLit > 0) eLit.toFloat() else null)
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("${money(eAmt)} yakıt · kaç litre?")
                    .setView(inp)
                    .setPositiveButton("Kaydet") { _, _ ->
                        val l = inp.text.toString().replace(',', '.').toDoubleOrNull()
                        if (l != null && l > 0) {
                            Expenses.setLiters(this@MainActivity, et, eAmt, l)
                            toast(Earnings.priceWarning(eAmt, l) ?: "${f1(l.toFloat())} L · ₺${f2((eAmt / l).toFloat())}/L")
                        } else toast("Litre yazılmadı")
                        showTab(2)
                    }
                    .setNegativeButton("Vazgeç") { _, _ -> showTab(2) }.show()
            }
            val isMarti = o.optString("category") == "Martı"
            val ePkg = o.optString("pkg")
            fun askPackage() {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("${money(eAmt)} Martı · hangi paket?")
                    .setItems(Expenses.PKG_TYPES.map { "${it.replaceFirstChar { c -> c.uppercase() }} paket" }.toTypedArray()) { _, i ->
                        Expenses.setPackage(this@MainActivity, et, eAmt, Expenses.PKG_TYPES[i])
                        toast("${Expenses.PKG_TYPES[i]} paket ${money(eAmt)}")
                        showTab(2)
                    }
                    .setNegativeButton("Vazgeç") { _, _ -> showTab(2) }.show()
            }
            // 18.12 kaydı: iş gideri / kişisel ayrımı (kişisel harcama neti düşürmez)
            val isBiz = Expenses.isBusiness(o)
            val bizPick = if (isFuel || isMarti) null else if (isBiz) "Kişisel yap (nete girmez)" else "İş gideri yap (neti düşürür)"
            val litTxt = when {
                isMarti -> if (ePkg.isNotBlank()) " · $ePkg paket" else " · paket türü seçilmedi"
                !isFuel -> ""
                eLit > 0 -> " · ${f1(eLit.toFloat())} L (₺${f2((eAmt / eLit).toFloat())}/L)"
                else -> " · litre yazılmadı"
            }
            e.addView(tv("${f.format(Date(et))} · ${money(eAmt)} · ${o.optString("category")}$litTxt ›" +
                (if (o.optString("source") == "banka") " · " + o.optString("note").take(40) else "") +
                (if (!isBiz) " · kişisel" else "") +
                (if (et in dupExp) " · elle de girilmiş, sayılmadı" else ""), 13f, false, if (et in dupExp || !isBiz) dim else fg).apply {
                setPadding(0, dp(9), 0, dp(9))
                // Dokununca kategori değiştirilir ya da harcama silinir
                setOnClickListener {
                    val head = if (isFuel) listOf("Litre yaz") else if (isMarti) listOf("Paket türünü seç") else emptyList()
                    val items = head + listOfNotNull(bizPick) + Expenses.CATEGORIES + "Harcamayı sil"
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("${money(eAmt)} · ${o.optString("note").take(40)}")
                        .setItems(items.toTypedArray()) { _, i ->
                            val pick = items[i]
                            when {
                                pick == "Litre yaz" -> { askLiters(); return@setItems }
                                pick == "Paket türünü seç" -> { askPackage(); return@setItems }
                                pick == bizPick -> {
                                    Expenses.setBusiness(this@MainActivity, et, eAmt, !isBiz)
                                    toast(if (!isBiz) "İş gideri yapıldı" else "Kişisel yapıldı")
                                }
                                pick == "Harcamayı sil" -> { Expenses.remove(this@MainActivity, et, eAmt); toast("Silindi") }
                                else -> {
                                    Expenses.setCategory(this@MainActivity, et, eAmt, pick)
                                    // Yakıt seçildiyse litreyi de sor
                                    if (pick == "Yakıt") { askLiters(); return@setItems }
                                    if (pick == "Martı") { askPackage(); return@setItems }
                                    toast("$pick yapıldı")
                                }
                            }
                            showTab(2)
                        }
                        .setNegativeButton("Vazgeç", null).show()
                }
            })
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
                    if (cat == "Yakıt") Expenses.addFuel(this, a, null) else Expenses.add(this, a, cat, "elle", "elle")
                    toast("$cat ₺${a.roundToInt()} eklendi"); showTab(2)
                }
                // Üçlü sırada uzun ad ("Köprü/Otoyol") tek satıra sığsın
                b.textSize = 13f; b.maxLines = 1; b.setPadding(dp(4), dp(12), dp(4), dp(12))
                b.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = dp(4); topMargin = dp(6) }
                r.addView(b)
            }
            e.addView(r)
        }

        val p = packageCard(); col.addView(p)
        if (prefs.packageTlPerKm > 0f) {
            p.addView(tv("Paket payı: ₺${f2(prefs.packageTlPerKm)}/km (haftalık ~${prefs.expectedKmPerWeek.roundToInt()} km üzerinden)", 13f, false, dim))
        }
        p.addView(label("Paket tutarı (TL)"))
        val pa = num(prefs.pkgAmount); p.addView(pa)
        fun start(type: String) {
            val a = pa.text.toString().replace(',', '.').toFloatOrNull() ?: prefs.pkgAmount
            AlertDialog.Builder(this).setMessage("$type paket ₺${a.toInt()} şimdi başlasın ve gider yazılsın mı?")
                .setPositiveButton("Evet") { _, _ ->
                    Expenses.addPackage(this, a.toDouble(), type); showTab(2)
                }.setNegativeButton("Vazgeç", null).show()
        }
        p.addView(button("Haftalık paket aldım", blue) { start("haftalık") })
        p.addView(button("Günlük paket aldım", card) { start("günlük") })
        p.addView(button("3 saatlik paket aldım", card) { start("3 saatlik") })
        p.addView(tv("Haftalık km, vardiyalardaki GPS ölçümünden otomatik hesaplanır (en az 7 günlük veri olunca).", 12f, false, dim))
        if (prefs.pkgHistory.isNotBlank()) p.addView(tv("Önceki paketler:\n" + prefs.pkgHistory, 13f, false, dim))
    }

    // ------------------------------------------------------------ 4) Ayarlar

    /** Ayarlar: -1 başlık listesi, yoksa açık alt sayfanın kimliği ([P]). */
    private var settingsPage = -1
    private var settingsQuery = ""

    /** Alt sayfa kimlikleri: liste sırasından bağımsız. */
    private object P {
        const val SETUP = 0; const val EVAL = 1; const val ACCEPT = 2; const val ARRIVE = 3
        const val ROUTE = 4; const val CALLS = 5; const val AI = 6; const val COVER = 7
        const val SOUND = 8; const val RECORDS = 9; const val UPLOAD = 10; const val BACKUP = 11
        const val ABOUT = 12; const val CAR = 13; const val PORTFOLIO = 14
        const val DURAK = 15
    }

    /** [automation]: yalnız kişisel Martı otomasyonları açıkken görünür. */
    private class SetPage(
        val id: Int, val group: String, val title: String, val icon: Ico.Kind, val keys: String,
        val automation: Boolean = false, val summary: () -> String,
    )

    private fun onOff(b: Boolean) = if (b) "açık" else "kapalı"

    private fun settingsPages(): List<SetPage> = listOf(
        SetPage(P.SETUP, "Başlangıç", "Kurulum ve izinler", Ico.Kind.SHIELD,
            "izin erişilebilirlik pil konum bildirim erişimi üstte göster kurulum martı gizle güvenli klasör") {
            if (isServiceEnabled()) "Asistan etkin" else "Asistan kapalı · önce buradan aç" },

        SetPage(P.EVAL, "Teklif ve yolculuk", "Teklif değerlendirme", Ico.Kind.CHART,
            "teklif eşik kâr kârlı makul km uzak yolcu net") {
            "Makul ${f1(prefs.minNetPerKm)} · kârlı ${f1(prefs.goodNetPerKm)} TL/km · yolcu en çok ${f1(prefs.maxPickupKm)} km" },
        SetPage(P.ACCEPT, "Teklif ve yolculuk", "Teklif kabulü", Ico.Kind.CHECK,
            "teklif kabul otomatik bildirim sıradaki kural yolcu mesafe yolculuk km ücret net iş kartı reddet") {
            if (Features.MARTI_AUTOMATION) (if (prefs.autoAccept) "Otomatik kabul açık · " + AutoAccept.describe(prefs.autoRules) else "Otomatik kabul kapalı")
            else "Teklifi öne getir ${onOff(prefs.openOfferNotification)}" },
        SetPage(P.ARRIVE, "Teklif ve yolculuk", "Yolcuya varış", Ico.Kind.PIN,
            "adresteyim varış kod sesle mikrofon selfie araç fotoğraf kamera", automation = true) {
            "Adresteyim ${onOff(prefs.autoArrive)} · sesle kod ${onOff(prefs.voiceCode)}" },
        SetPage(P.ROUTE, "Teklif ve yolculuk", "Rota ve navigasyon", Ico.Kind.NAV,
            "rota yol tarifi harita navigasyon başla", automation = true) {
            "Yol tarifi ${onOff(prefs.autoRoute)} · Başla'ya sen basarsın" },

        SetPage(P.CALLS, "Yolcu ve iletişim", "Aramalar ve mesajlar", Ico.Kind.PHONE,
            "yolcu mesaj arama çağrı gelen martı hattı 0850 sms rehber reddet ses hoparlör bluetooth kulaklık android auto", automation = true) {
            "Arama yönetimi ${onOff(prefs.callGuard)}" },
        SetPage(P.AI, "Yolcu ve iletişim", "Yapay zekâ", Ico.Kind.SPARK,
            "yapay zekâ gemini anahtar model cevap denetçi karar", automation = true) {
            "Otomatik cevap ${onOff(prefs.aiReplies)} · " + (if (prefs.geminiKey.isNotBlank()) "anahtar kayıtlı" else "anahtar yok") },

        SetPage(P.PORTFOLIO, "Yolcu ve iletişim", "Abone portföyü", Ico.Kind.FACE,
            "abone portföy müşteri qr kod whatsapp rehber kişi kaydet google numara otomatik cevap tarife ücret fiyat müsait konum") {
            val n = PortfolioStore.customers(prefs).size; val w = PortfolioStore.pending(prefs).size
            "$n abone" + (if (w > 0) " · $w yeni yazan" else "") + (if (prefs.waNumber.isBlank()) " · numara girilmedi" else "") },
        // v0.9.87 durak modu
        SetPage(P.DURAK, "Yolcu ve iletişim", "Durak modu", Ico.Kind.CAR,
            "durak taksi kâtip katip çalışma modu martı iş whatsapp tamamdır onay ilk mesaj yolcu iban ödeme nakit havale hesap sahibi durak ücreti boş bildirim araç boşum bosum gün başı gün başlat konum yer") {
            val n = DurakStore.dispatchers(prefs).size
            (if (prefs.durakMode) "Açık" else "Kapalı") + " · " + (if (n > 0) "$n kâtip" else "kâtip eklenmedi") +
                (if (prefs.durakStand.isNotBlank()) " · ${prefs.durakStand}" else "") },

        SetPage(P.COVER, "Ekran ve ses", "Perde ve baloncuk", Ico.Kind.LOCK,
            "perde kilit ekranı arka plan resim baloncuk balon hızlı temizlik üç dokunuş temizle gizle gizlilik tema görünüm karbon metal cam asfalt widget") {
            "Perde ${onOff(prefs.cover)}" + (if (prefs.coverStyle == "gizli") " · Gizli" else "") +
                " · baloncuk ${onOff(prefs.bubble)} · ${BubbleSkin.Theme.of(prefs.bubbleTheme).label}" },
        SetPage(P.SOUND, "Ekran ve ses", "Ses ve sessiz mod", Ico.Kind.SPEAKER,
            "ses konuşma hız sesli oku motor teklif mesaj gizli bildirim sesi yolcu duymasın") {
            if (prefs.discreet) "Sessiz mod açık · konuşma yerine bildirim sesi"
            else "Teklif okuma ${onOff(prefs.speakOffers)} · hız ${f1(prefs.speechRate)}" },
        SetPage(P.CAR, "Ekran ve ses", "Android Auto", Ico.Kind.WHEEL,
            "android auto araç ekranı panel kart bildirim") {
            "Araç: ${Car.label()} · panel ve kartlar (deneme)" },

        SetPage(P.RECORDS, "Veri ve sistem", "Kayıt tutucu", Ico.Kind.FILE,
            "kayıt zip debug ekran görüntüsü gizlilik klasör temizle paylaş") {
            "Kayıt tutucu ${onOff(prefs.recorder)} · ${Recorder.sizeKb(this)} KB" },
        SetPage(P.UPLOAD, "Veri ve sistem", "Claude'a gönderim", Ico.Kind.UP,
            "claude github depo anahtar gönder yükle geliştirici modu") {
            "Vardiya sonunda otomatik ${onOff(prefs.uploadOnShiftEnd)}" + (if (prefs.devMode) " · geliştirici modu açık" else "") },
        SetPage(P.BACKUP, "Veri ve sistem", "Yedekleme", Ico.Kind.DOWNLOAD,
            "yedek yedekle geri yükle") { "Ayarlar ve bütün geçmiş tek dosyada" },
        SetPage(P.ABOUT, "Veri ve sistem", "Güncelleme ve hakkında", Ico.Kind.INFO,
            "güncelleme sürüm hakkında tanılama") { BuildConfigInfo.version(this) },
    ).filter { Features.MARTI_AUTOMATION || !it.automation }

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
        setText(value)
        if (phone) inputType = InputType.TYPE_CLASS_PHONE
        Kit.field(this)
    }
    /** Gizli anahtar alanı: kayıtlıysa son 4 hanesi görünür. */
    private fun secretField(saved: String, hintEmpty: String) = textField("").apply {
        hint = if (saved.isNotBlank()) "••••••" + saved.takeLast(4) else hintEmpty
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (health != null) closeHealth()
        else if (dayEnd != null) closeDayEnd()
        else if (ledger != null) closeLedger()
        else if (coverTheme != null) closeCoverTheme()
        else if (tab == 3 && settingsPage >= 0) { settingsPage = -1; showTab(3) }
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun buildSettingsTab(col: LinearLayout) {
        val pages = settingsPages()
        val page = pages.firstOrNull { it.id == settingsPage }
        if (page == null) { settingsPage = -1; buildSettingsList(col, pages); return }

        // Geri satırı: düz yazı + ince ok (düğme kutusu değil)
        val back = Kit.hbox(this).apply {
            setPadding(dp(4), dp(10), dp(14), dp(10))
            background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, Ui.R_FIELD)
            isClickable = true; isFocusable = true
            setOnClickListener { settingsPage = -1; showTab(3) }
            addView(android.widget.ImageView(this@MainActivity).apply { setImageDrawable(Ico(Ico.Kind.BACK, Ui.MUTED, 2f)) },
                Kit.lp(dp(20), dp(20)).apply { marginEnd = dp(6) })
            addView(Kit.text(this@MainActivity, "Ayarlar", Ui.Type.LABEL, Ui.MUTED))
        }
        col.addView(back, Kit.lp(Kit.WRAP, Kit.WRAP).apply { topMargin = dp(2) })
        col.addView(Kit.text(this, page.title, Ui.Type.TITLE).apply { setPadding(dp(4), dp(6), dp(4), 0) })
        col.addView(Kit.text(this, page.group, Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(dp(4), dp(2), dp(4), 0) })
        if (prefs.safeMode) col.addView(Kit.notice(this, "Güvenli mod açık: otomatik işlemler çalışmaz, buradaki otomasyon ayarları kapalı görünür. Kapatınca eski ayarların geri gelir.", Ui.WARNING))
        when (page.id) {
            P.SETUP -> pageSetup(col)
            P.EVAL -> pageEval(col)
            P.ACCEPT -> pageAccept(col)
            P.ARRIVE -> pageArrive(col)
            P.ROUTE -> pageRoute(col)
            P.CALLS -> pageCalls(col)
            P.AI -> pageAi(col)
            P.PORTFOLIO -> pagePortfolio(col)
            P.DURAK -> pageDurak(col)
            P.COVER -> pageCover(col)
            P.SOUND -> pageSound(col)
            P.CAR -> pageCar(col)
            P.RECORDS -> pageRecords(col)
            P.UPLOAD -> pageUpload(col)
            P.BACKUP -> pageBackup(col)
            else -> pageAbout(col)
        }
        col.addView(Kit.text(this, "Her değişiklik anında kaydedilir.", Ui.Type.CAPTION, Ui.FAINT).apply { setPadding(dp(4), dp(20), dp(4), 0) })
    }

    private fun buildSettingsList(col: LinearLayout, pages: List<SetPage>) {
        val search = textField(settingsQuery).apply { hint = "Ayarlarda ara (örn. arama, perde, kabul)"; setSingleLine(true) }
        col.addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val safe = Kit.card(this); col.addView(safe)
        safe.addView(sw("Güvenli mod", prefs.safeMode) {
            prefs.safeMode = it; MartiAccessibilityService.instance?.applyPrefs(); showTab(3)
        })
        safe.addView(Kit.text(this, "Açıkken asistan kendiliğinden hiçbir şey yapmaz: kabul, arama, mesaj, Adresteyim, WhatsApp ve yapay zekâ cevabı durur. Sadece okur ve söyler. Ayarların silinmez.", Ui.Type.CAPTION, Ui.MUTED))

        val list = Kit.vbox(this)
        col.addView(list)
        fun fill() {
            list.removeAllViews()
            val q = settingsQuery.trim().lowercase(tr)
            val shown = pages.filter { p ->
                q.isEmpty() || p.title.lowercase(tr).contains(q) || p.group.lowercase(tr).contains(q) || p.keys.contains(q)
            }
            // Gruplar: her grup tek bir kart, satırlar ince çizgiyle ayrılır
            shown.groupBy { it.group }.forEach { (group, items) ->
                list.addView(Kit.section(this, group))
                val box = Kit.group(this)
                items.forEachIndexed { k, p ->
                    if (k > 0) box.addView(Kit.divider(this, 70f))
                    box.addView(settingsRow(p))
                }
                list.addView(box)
            }
            if (shown.isEmpty()) list.addView(Kit.empty(this, "Bu aramaya uyan ayar yok. Başka bir sözcük dene.").apply { setPadding(dp(4), dp(18), dp(4), 0) })
        }
        fill()
        onText(search) { settingsQuery = it; fill() }
    }

    /** Ayar listesi satırı: kutu içinde simge + başlık + kısa özet + ok. */
    private fun settingsRow(p: SetPage): View =
        Kit.row(this, p.icon, p.title, p.summary()) { settingsPage = p.id; showTab(3) }

    private fun pageSetup(col: LinearLayout) {
        // v0.9.85: bütün izinlerin durumu tek ekranda
        col.addView(Kit.group(this).apply {
            val n = try { Health.problems(Health.items(Health.read(this@MainActivity))) } catch (_: Exception) { 0 }
            addView(Kit.row(this@MainActivity, Ico.Kind.SHIELD, "Sağlık", "İzinler, pil kısıtı ve Martı için öneriler",
                value = if (n > 0) "$n sorun" else "Sorun yok", tone = if (n > 0) Ui.DANGER else Ui.FG) { openHealth() })
        })
        col.addView(section("Gerekli"))
        col.addView(button("1) Erişilebilirlik: Co-Pilot'u aç", card) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Yüklü uygulamalar → Co-Pilot → Aç")
        })
        col.addView(button("2) İzinleri ver (konum, arama, rehber, SMS, mikrofon, bildirim)", card) { askPermissions() })
        col.addView(section("Önerilen"))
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
        // v0.9.43 hızlı temizlik: bildirim erişimi yalnız silinebilir bildirimleri silmek için (isteğe bağlı)
        col.addView(section("İsteğe bağlı"))
        col.addView(button("Bildirim erişimi (hızlı temizlik için)" + (if (CleanNotifListener.enabled(this)) " (verildi)" else ""), card) {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                toast("Co-Pilot - hızlı temizlik → Aç")
            } catch (_: Exception) { toast("Bildirim erişimi ayarı açılamadı") }
        })
        col.addView(tv("Yalnız hızlı temizlikte silinebilir bildirimleri silmek için kullanılır; bildirimler buradan okunmaz. Verilmezse temizliğin bildirim silme adımı atlanır. Ayar gri görünürse: Ayarlar → Uygulamalar → Co-Pilot → sağ üst menü → Kısıtlı ayarlara izin ver.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(section("Martı'yı gizlemek"))
        col.addView(tv("Martı'yı ana ekrandan gizlemek için: One UI → Ana ekran ayarları → Uygulamaları gizle. Gizliyken Martı'yı Co-Pilot açar (Vardiyayı başlat ya da ana sayfadaki \"Martı'yı aç\"). Geri almak için aynı yerden gizlemeyi kaldır. Martı'yı Güvenli Klasör'e taşıma ve devre dışı bırakma: Co-Pilot oradaki uygulamayı açamaz.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
    }

    private fun pageEval(col: LinearLayout) {
        col.addView(tv("Net = ücret/km − yakıt/km (Martı paketi teklife sayılmaz, günün kazancından düşülür)", 13f, false, dim).apply { setPadding(0, dp(12), 0, 0) })
        val cost = prefs.fuelTlPerKm
        val gross = cardBox(); col.addView(gross)
        gross.addView(cap("Şu an bir teklifin olması gereken"))
        gross.addView(tv("Makul: en az ${(prefs.minNetPerKm + cost).roundToInt()} TL/km\nKârlı: en az ${(prefs.goodNetPerKm + cost).roundToInt()} TL/km", 17f).apply { typeface = Ui.MEDIUM })
        gross.addView(tv("Yakıt ₺${f2(prefs.fuelTlPerKm)}/km dahil. Tüketim ya da yakıt fiyatı değişince kendiliğinden güncellenir.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        col.addView(section("Kâr eşikleri (net TL/km)"))
        col.addView(label("Makul iş: en az"))
        col.addView(num(prefs.minNetPerKm).also { e -> onText(e) { t -> flt(t)?.let { prefs.minNetPerKm = it } } })
        col.addView(label("Kârlı iş: en az"))
        col.addView(num(prefs.goodNetPerKm).also { e -> onText(e) { t -> flt(t)?.let { prefs.goodNetPerKm = it } } })
        col.addView(section("Mesafe"))
        col.addView(label("Yolcu en fazla kaç km uzakta"))
        col.addView(num(prefs.maxPickupKm).also { e -> onText(e) { t -> flt(t)?.let { prefs.maxPickupKm = it } } })
        col.addView(section("GPS ile km düzeltmesi"))
        col.addView(sw("Teklif km'sini GPS'in ölçtüğü gerçek yola göre düzelt", prefs.kmCorrection) { prefs.kmCorrection = it })
        col.addView(tv(kmFactorText(), 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        col.addView(section("Günlük hedef"))
        col.addView(label("Günlük net hedef (TL) · 0 = otomatik"))
        col.addView(num(prefs.dailyTarget).also { e -> onText(e) { t -> flt(t)?.let { prefs.dailyTarget = it.coerceAtLeast(0f) } } })
        col.addView(tv(if (prefs.dailyTarget > 0f) "Baloncuğun halkası ve perdedeki halka bu hedefe göre dolar."
            else if (prefs.autoDailyTarget > 0f) "Otomatik: ${money(prefs.autoDailyTarget.toDouble())} (son 4 haftada çalıştığın günlerin ortası)."
            else "Otomatik hedef için en az 5 çalışma günü lazım; o zamana kadar halka gösterilmez.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
    }

    /** Km düzeltmesinin durumu: kaç işten, ne kadar sapma. */
    private fun kmFactorText(): String {
        val f = prefs.kmFactorsLearned
        if (!f.active) return "Martı'nın yazdığı km ile GPS'in ölçtüğü km karşılaştırılır. ${GpsLearn.MIN_SAMPLES} iş birikince " +
            "düzeltme başlar (şimdi ${f.n} iş). Çoklu duraklı ve GPS'in ölçemediği işler sayılmaz."
        fun pct(p: Int) = if (p == 0) "aynı" else if (p > 0) "%$p uzun" else "%${-p} kısa"
        return "Son ${f.n} işe göre gerçek yol: yolculuk ${pct(f.tripPercent)}, yolcuya gidiş ${pct(f.pickupPercent)}. " +
            "Karar ve sesli uyarı bu düzeltmeyle verilir."
    }

    private fun pageAccept(col: LinearLayout) {
        col.addView(section("Teklif gelince"))
        col.addView(sw("Talep bildirimi gelince teklifi öne getir (ekran kapalıysa uyandırır)", prefs.openOfferNotification) { prefs.openOfferNotification = it })
        // 18.12 kaydı: Martı arkadayken teklif kaçtı; Müsait ve boştayken Martı arkada kalırsa öne alınır ([BackOffer])
        col.addView(sw("Martı arkada kalırsa öne al (Müsait ve boştayken; Martı arkadayken teklif okunamaz)", prefs.bgBring) { prefs.bgBring = it })
        col.addView(tv("Kaç saniye sonra (${BackOffer.MIN_SEC}-${BackOffer.MAX_SEC})", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        col.addView(num(prefs.bgBringSec.toFloat()).also { e ->
            e.inputType = InputType.TYPE_CLASS_NUMBER
            e.setText(prefs.bgBringSec.toString())
            onText(e) { t -> t.trim().toIntOrNull()?.let { prefs.bgBringSec = it } }
        })
        col.addView(tv("Perde açıksa Martı sessizce perdenin altına alınır; başka uygulamadaysan önce kısa bir uyarı duyarsın. " +
            "Molada (Meşgul), görüşmede, yazı yazarken, navigasyon sürerken ve acil modunda yapılmaz. Öne alındıktan sonra " +
            "yeniden çıkarsan en az 30 sn beklenir.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        col.addView(sw("Teklifi kenardaki iş kartında göster (KABUL ET / REDDET; perde iş kabul edilince açılır)", prefs.bubble) { prefs.bubble = it })
        col.addView(tv("Kart ekranın sağına ya da soluna yapışır; sekmeyi sürükleyip bıraktığın kenarda kalır. Teklif ekrana " +
            "geldiği ilk 1,5 sn ekran dokunmaya kapalıdır: başka uygulamada kaydırırken değen parmağın kararı bozmaz.",
            12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        if (!Features.MARTI_AUTOMATION) return
        col.addView(section("Otomatik kabul"))
        val summary = tv("", 13f, false, dim).apply { setPadding(0, dp(6), 0, dp(4)) }
        fun upd() { summary.text = if (prefs.autoAccept) "Şu an kabul edilenler: " + AutoAccept.describe(prefs.autoRules) else "Otomatik kabul kapalı: her teklifte kararı sen verirsin." }
        col.addView(swConfirm("Otomatik kabul (vardiya açıkken, aşağıdaki kuralların HEPSİNE uyan işler)", prefs.autoAccept,
            "Otomatik kabul, Martı'nın kabul butonuna senin yerine basar. Martı bunu fark ederse hesabın askıya alınabilir. Kabulden önce ${prefs.acceptDelaySec.roundToInt()} sn beklenir (teklifin süresi azsa daha kısa, en az 1 sn); iş kartında REDDET'e basarsan iptal olur. Teklif değişirse basmaz. Açılsın mı?"
        ) { prefs.autoAccept = it; upd() })
        col.addView(summary)
        col.addView(section("Hangi işler"))
        col.addView(sw("Kârlı işler (net ≥ ${f1(prefs.goodNetPerKm)} TL/km)", prefs.autoGood) { prefs.autoGood = it; upd() })
        col.addView(sw("Makul işler (net ${f1(prefs.minNetPerKm)}–${f1(prefs.goodNetPerKm)} TL/km)", prefs.autoOk) { prefs.autoOk = it; upd() })
        col.addView(sw("Yolculuk sürerken gelen sıradaki işler", prefs.autoAcceptQueued) { prefs.autoAcceptQueued = it; upd() })
        col.addView(tv("Zarar işler ve çoklu duraklı işler hiçbir zaman otomatik kabul edilmez.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        col.addView(section("Sınırlar · 0 yazarsan sınır yok"))
        fun field(title: String, v: Float, save: (Float) -> Unit) {
            col.addView(label(title))
            col.addView(num(v).also { e -> onText(e) { t -> (if (t.isBlank()) 0f else flt(t))?.let { save(it.coerceAtLeast(0f)); upd() } } })
        }
        field("Yolcu en fazla kaç km uzakta (alışa gidilecek yol)", prefs.maxPickupKm) { prefs.maxPickupKm = it }
        field("Yolculuk en az kaç km (yolcuyla gidilecek yol)", prefs.autoMinTripKm) { prefs.autoMinTripKm = it }
        field("Yolculuk en fazla kaç km", prefs.autoMaxTripKm) { prefs.autoMaxTripKm = it }
        field("Toplam yol en fazla kaç km (yolcuya + yolcuyla)", prefs.autoMaxTotalKm) { prefs.autoMaxTotalKm = it }
        field("Ücret en az (TL)", prefs.autoMinFare) { prefs.autoMinFare = it }
        field("Yakıt düşülünce cebe kalan en az (TL)", prefs.autoMinNetTl) { prefs.autoMinNetTl = it }
        field("Net TL/km en az (kârlı / makul eşiğinin üstünde ayrı sınır)", prefs.autoMinNetPerKm) { prefs.autoMinNetPerKm = it }
        field("Kabulden önce bekleme (sn, 1–10)", prefs.acceptDelaySec) { prefs.acceptDelaySec = it.coerceIn(1f, 10f) }
        col.addView(tv("Kurala uymayan teklifte iş kartı nedenini yazar (ör. \"Otomatik kabul yok: yolcu 6,3 km uzakta (sınır 4)\"); " +
            "istersen KABUL ET'e kendin basarsın.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        // 17.12 kaydı: otomatik reddet (sürücünün isteği). Varsayılan KAPALI; açarken riskler açıkça yazılır.
        col.addView(section("Otomatik reddet"))
        val rateLine = tv("", 13f, false, dim).apply { setPadding(0, dp(6), 0, dp(4)) }
        fun updRate() {
            val at = prefs.martiAcceptRateAt
            // 17.12 incelemesi: kapalıyken "Otomatik reddet kapalı. … şu an zarar işi reddeder" diye çelişiyordu;
            // açıkken oran dışındaki engelleri (oturumda kapandı, vardiya kapalı, üst üste kaçan teklif) saymıyordu.
            val svc = MartiAccessibilityService.instance
            val other = when {
                prefs.safeMode -> "güvenli mod açık"
                svc == null -> "asistan servisi kapalı"
                else -> svc.rejectBlocker()
            }
            val status = AutoReject.statusLine(prefs.martiAcceptRate, at,
                java.text.SimpleDateFormat("HH:mm", tr).format(java.util.Date(at)), System.currentTimeMillis(),
                prefs.missedSinceRate, prefs.rejectsSinceRate, prefs.autoRejectMinRate, prefs.autoReject, other)
            if (rateLine.text.toString() != status) rateLine.text = status
        }
        rateLineUpd = { updRate() }
        col.addView(swConfirm("Otomatik reddet (zarar işler)", prefs.autoReject,
            "Otomatik reddet, zarar işte Martı'nın reddet (X) düğmesine senin yerine basar. Martı'ya göre reddedilen de " +
                "cevapsız kalan da Çağrı Kabul Oranı'nı düşürür; Martı bunu fark ederse hesabın askıya alınabilir. " +
                "Oran eşiğin altındaysa, okunamadıysa ya da 3 saatten eskiyse reddetmez; üst üste 2 teklif kabul edilmediyse " +
                "ve bir okumayla 3 retten sonra da durur. Yalnız iş yokken gelen, tek duraklı zarar işlerde çalışır. " +
                // 17.12 incelemesi: bekleme teklifin kalan süresine göre 1 sn'ye kadar kısalır; metin bunu söylemiyordu
                "Basmadan önce ${prefs.acceptDelaySec.roundToInt()} sn beklenir (teklifin süresi azsa daha kısa, en az 1 sn); " +
                "iş kartında KABUL ET'e ya da baloncuğa basarsan, ya da Martı'nın ekranına dokunursan vazgeçer. X'e basınca Martı beklenmedik bir ekran açarsa hiçbir şeye basmaz, sana söyler ve kendini kapatır. Açılsın mı?"
        ) { prefs.autoReject = it; updRate() })
        col.addView(label("Kabul oranı en az (%)"))
        col.addView(num(prefs.autoRejectMinRate.toFloat()).also { e -> onText(e) { t ->
            (if (t.isBlank()) 75f else flt(t))?.let { prefs.autoRejectMinRate = it.roundToInt().coerceIn(0, 100); updRate() }
        } })
        col.addView(rateLine)
        col.addView(tv("Martı'daki Çağrı Kabul Oranı yalnız Meşgul ekranında ve Profilim'de yazar; asistan oradan okur. " +
            "Reddetmediği işte iş kartı nedenini yazar (ör. \"Otomatik ret yok: oran %52, eşik %75\"). " +
            "İş kartındaki REDDET düğmesi eskisi gibi Martı'da hiçbir şeye basmaz.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        updRate()
        upd()
    }

    private fun pageArrive(col: LinearLayout) {
        col.addView(section("Adresteyim"))
        col.addView(sw("Yolcuya yaklaşınca Adresteyim'e otomatik bas", prefs.autoArrive) { prefs.autoArrive = it })
        col.addView(label("Kaç metre kala (50–500) · Haritalar'ın kalan mesafesine göre; yolcuya mesaj da bu mesafede gider"))
        col.addView(num(prefs.arriveMeters).also { e -> onText(e) { t -> flt(t)?.let { prefs.arriveMeters = it.coerceIn(50f, 500f) } } })
        col.addView(section("Kod ve fotoğraflar"))
        col.addView(sw("Kodu sesle al (mikrofon)", prefs.voiceCode) { prefs.voiceCode = it })
        // v0.9.45: otomatik selfie ve araç fotoğrafı kaldırıldı (ayar da yok)
        col.addView(tv("Selfie ve araç fotoğrafını sen çekersin: Martı isteyince Martı öne gelir, perde kalkar ve sesle " +
            "söylenir. Asistan kameraya, onaya ve Müsait'e basmaz.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
    }

    private fun pageCalls(col: LinearLayout) {
        col.addView(section("Yolcuyu arama ve mesaj"))
        val acceptModes = listOf(Prefs.ACCEPT_MSG, Prefs.ACCEPT_CALL, Prefs.ACCEPT_NONE)
        col.addView(chooser("Yol tarifi alındıktan sonra", listOf("Mesaj at, cevap gelmezse ara", "Sadece ara", "Hiçbir şey yapma"),
            { acceptModes.indexOf(prefs.acceptMode).coerceAtLeast(0) }) { prefs.acceptMode = acceptModes[it] })
        col.addView(label("Yolcuya yaklaşınca (mesafe Haritalar'dan okunur) sıra hep aynıdır: Martı öne gelir, \"yaklaşık … metre kaldı\" mesajı gider, Adresteyim'e basılır, kod kartı açılır; cevap gelmezse yolcu aranır."))
        col.addView(label("Mesaja cevap gelmezse aramadan önce kaç saniye beklesin (15–300)"))
        col.addView(num(prefs.arriveReplyWaitSec).also { e -> onText(e) { t -> flt(t)?.let { prefs.arriveReplyWaitSec = it.coerceIn(15f, 300f) } } })

        col.addView(section("Arama sesi"))
        col.addView(chooser("Giden ve cevaplanan aramalarda ses",
            listOf("Telefon hoparlörü", "Bluetooth (kulaklık / araç)", "Dokunma (Android Auto / telefonun seçtiği)"),
            { prefs.callRoute }) { prefs.callRoute = it })
        // GG.AA kaydı 17.12: hoparlör seçiliyken araç bağlıysa ses arabada kalır (sürücü bilsin)
        col.addView(label("Telefon hoparlörü seçiliyken araç (Android Auto) ya da Bluetooth bağlıysa araç hoparlörü kullanılır."))

        col.addView(section("Gelen aramalar"))
        col.addView(tv("Vardiya açıkken: aşağıdaki Martı hattından gelen arama (yolcu uygulamadan arayınca) ve yolcunun sohbete yazdığı numara 3 sn sonra hoparlörde cevaplanır. Başka 0850 numaraları Martı sayılmaz. Rehberindeki biri ararsa reddedilir ve SMS gider; bilinmeyen numaralar SMS'siz reddedilir. Yolcuya giderken bilinmeyen numara reddedilmez (yolcu kendi numarasından arıyor olabilir), asistanın aradığı yolcu numarası geri ararsa cevaplanır.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(sw("Gelen aramaları yönet", prefs.callGuard) { prefs.callGuard = it })
        col.addView(label("Martı hattı (yolcu uygulamadan arayınca gelen numara)"))
        col.addView(textField(prefs.martiLine, phone = true).also { e ->
            onText(e) { t -> t.filter { it.isDigit() }.takeIf { it.length >= 10 }?.let { prefs.martiLine = it } } })
        col.addView(label("Rehberdekilere giden SMS"))
        col.addView(textField(prefs.busySms).also { e -> onText(e) { t -> t.trim().takeIf { it.length > 5 }?.let { prefs.busySms = it } } })
    }

    private fun pageAi(col: LinearLayout) {
        col.addView(section("Yolcu mesajları"))
        col.addView(sw("Yolcu mesajlarına otomatik cevap (Neredesiniz, yapay zekâ)", prefs.aiReplies) { prefs.aiReplies = it })
        col.addView(section("Araç bilgisi"))
        col.addView(tv("Yolcu aracı sorarsa (\"araç ne\", \"plaka ne\", \"sizi göremiyorum\") cevapta bu bilgi yazılır. Boş bırakırsan araç bilgisi verilmez. Adın ve telefonun hiçbir durumda yazılmaz.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(label("Marka ve model (örn. Fiat Egea)"))
        col.addView(textField(prefs.carModel).also { e -> onText(e) { t -> prefs.carModel = t } })
        col.addView(label("Renk (örn. Beyaz)"))
        col.addView(textField(prefs.carColor).also { e -> onText(e) { t -> prefs.carColor = t } })
        col.addView(label("Plaka (örn. 34 ABC 123)"))
        col.addView(textField(prefs.carPlate).also { e -> onText(e) { t -> prefs.carPlate = t } })
        col.addView(section("Yapay zekâ denetçisi"))
        col.addView(sw("Yapay zekâ denetçisi", prefs.supervisor && Gemini.ready(prefs)) { prefs.supervisor = it }.apply {
            isEnabled = Gemini.ready(prefs)
        })
        col.addView(tv(if (Gemini.ready(prefs))
            "Asistan tanımadığı bir pencereye takılırsa ekrandaki yazılar (isim, numara ve plaka gizlenerek) Gemini'ye sorulur. Yalnız Tamam/Kapat gibi zararsız bir düğmeye basabilir; kabul, iptal, ödeme ve durum düğmelerine asla basmaz. Öğrenilen karar telefonda saklanır, aynı pencere bir daha sorulmaz."
            else "Gemini anahtarı girilince açılır.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        val learned = Kit.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        learned.addView(tv("Öğrenilen kararlar: ${Supervisor.learnedCount(this)}", 13f, false, dim), Kit.lp(0, Kit.WRAP, 1f))
        learned.addView(Kit.text(this, "Temizle", Ui.Type.LABEL).apply {
            setPadding(dp(14), dp(8), dp(4), dp(8))
            isClickable = true; isFocusable = true
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setMessage("Yapay zekâ denetçisinin öğrendiği kararlar silinsin mi?")
                    .setPositiveButton("Sil") { _, _ -> Supervisor.clearBook(this@MainActivity); showTab(3) }
                    .setNegativeButton("Vazgeç", null).show()
            }
        })
        col.addView(learned)
        col.addView(section("Gemini anahtarı"))
        col.addView(tv("aistudio.google.com → Get API key ile ücretsiz anahtar al ve buraya yapıştır. Yolcunun mesajı ve yukarıdaki araç bilgisi Google'a gönderilir; yolcunun adı ve numarası gönderilmez. Raporlardaki yapay zekâ yorumu da bu anahtarı kullanır.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(label("API anahtarı" + (if (prefs.geminiKey.isNotBlank()) " (kayıtlı)" else "")))
        val keyE = secretField(prefs.geminiKey, "AIza...")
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
            Gemini.ask(this, prefs, Gemini.passengerSystem(prefs.carInfo), "Durum: Sürücü alış adresine vardı, yolcuyu bekliyor.\nYolcunun mesajı: \"Sizi göremiyorum, araç ne?\"", json = true) { out ->
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Gemini cevabı")
                        .setMessage(if (out != null) "Model: ${Gemini.lastModel}\n\n$out" else "Cevap alınamadı.\n\n${Gemini.lastError}")
                        .setPositiveButton("Tamam", null).show()
                }
            }
        })
    }

    // ------------------------------------------------------------ Abone portföyü (v0.9.81)

    private fun pagePortfolio(col: LinearLayout) {
        col.addView(section("QR kod"))
        col.addView(tv("Yolcu bu kodu telefonunun kamerasıyla okutur: WhatsApp senin numaranla ve aşağıdaki hazır mesajla açılır. Mesajı gönderince numarası \"Yeni yazanlar\"a düşer.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(label("WhatsApp numaran (örn. 0532 123 45 67)"))
        col.addView(textField(if (prefs.waNumber.isBlank()) "" else Portfolio.pretty(prefs.waNumber), phone = true).also { e ->
            onText(e) { t -> prefs.waNumber = Portfolio.normalize(t) ?: "" } })
        col.addView(label("Müşterinin WhatsApp'ında hazır gelen mesaj"))
        col.addView(textField(prefs.qrGreeting).also { e -> onText(e) { t -> t.trim().takeIf { it.length >= 6 }?.let { prefs.qrGreeting = it } } })
        col.addView(button("QR kodu göster", blue) { showQr() })

        val waiting = PortfolioStore.pending(prefs)
        col.addView(section("Yeni yazanlar"))
        if (waiting.isEmpty()) col.addView(Kit.empty(this, "Rehberinde olmayan biri WhatsApp'tan yazınca burada görünür."))
        else col.addView(Kit.group(this).apply {
            val f = SimpleDateFormat("d MMM HH:mm", tr)
            waiting.forEachIndexed { k, w ->
                if (k > 0) addView(Kit.divider(this@MainActivity, 70f))
                addView(Kit.row(this@MainActivity, Ico.Kind.BELL, Portfolio.pretty(w.phone),
                    (if (w.viaQr) "QR mesajıyla yazdı · " else "") + f.format(Date(w.at)), value = "Ekle") { askCustomer(w.phone) })
            }
        })

        val list = PortfolioStore.customers(prefs).sortedBy { it.name.lowercase(tr) }
        col.addView(section("Aboneler" + if (list.isNotEmpty()) " (${list.size})" else ""))
        if (list.isEmpty()) col.addView(Kit.empty(this, "Henüz abone yok. Yeni yazanlardan ekle ya da numarayı elle gir."))
        else col.addView(Kit.group(this).apply {
            list.forEachIndexed { k, c ->
                if (k > 0) addView(Kit.divider(this@MainActivity, 70f))
                addView(Kit.row(this@MainActivity, Ico.Kind.FACE, c.name,
                    Portfolio.pretty(c.phone) + (if (c.hitap.isNotBlank()) " · ${c.hitap}" else "")) { customerMenu(c) })
            }
        })
        col.addView(button("Numarayı elle ekle", card) { askCustomer(null) })

        // v0.9.87 durak modu: durağın kâtibinden gelen yolcular (yalnız durak işi varsa görünür)
        val stand = try { Durak.passengers(DurakStore.jobs(this), DurakStore.names(prefs)) } catch (_: Exception) { emptyList() }
        if (stand.isNotEmpty()) {
            col.addView(section("Durak yolcuları (${stand.size})"))
            col.addView(Kit.group(this).apply {
                val f = SimpleDateFormat("d MMM", tr)
                stand.forEachIndexed { k, p ->
                    if (k > 0) addView(Kit.divider(this@MainActivity, 70f))
                    addView(Kit.row(this@MainActivity, Ico.Kind.CAR, p.name.ifBlank { Portfolio.pretty(p.phone) },
                        "${p.trips} iş · son ${f.format(Date(p.last.id))}, ${p.last.routeLabel}",
                        value = money(p.total.toDouble())) { durakPassengerMenu(p) })
                }
            })
        }

        col.addView(section("Otomatik cevap"))
        col.addView(swConfirm("Abonelere WhatsApp'tan otomatik cevap", prefs.subAutoReply,
            "Portföydeki bir abone araç isterse asistan senin adına yazar: alış ve varış yerini sorar, durumuna göre süre ve ücret bildirir, abone onaylarsa konumunu gönderir. Yazılan süre ve ücret yaklaşıktır (kuş uçuşu mesafeden hesaplanır).") { prefs.subAutoReply = it })
        col.addView(tv("Vardiya kapalıyken \"şu an çalışmıyorum\", yolcun varken \"şu kadar dakika sonra müsaitim, sıraya alayım\", uzaktaysan \"beklerseniz gelirim\" yazılır. Araç isteği olmayan mesajlara cevap yazılmaz, sana haber verilir. Güvenli modda çalışmaz.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        if (Features.MARTI_AUTOMATION) {
            col.addView(sw("Abone işi onaylanınca Martı'yı Meşgul'e al", prefs.subBusyOnConfirm) { prefs.subBusyOnConfirm = it })
            col.addView(tv("Martı yolcun varsa o iş bitince alınır. Abone işini ana sayfadan kapatınca (ya da abone iptal edince) Martı yeniden Müsait'e alınır.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        }
        fun money(title: String, v: Float, save: (Float) -> Unit) {
            col.addView(label(title))
            col.addView(num(v.takeIf { it > 0f }).also { e -> onText(e) { t -> save(flt(t)?.coerceIn(0f, 100000f) ?: 0f) } })
        }
        money("Açılış ücreti (₺)", prefs.tariffBase) { prefs.tariffBase = it }
        money("Km başı ücret (₺) · boşsa cevapta ücret yazılmaz", prefs.tariffPerKm) { prefs.tariffPerKm = it }
        money("En az ücret (₺)", prefs.tariffMin) { prefs.tariffMin = it }
        col.addView(label("Kaç dakikadan uzaksa \"beklerseniz gelirim\" densin (5–90)"))
        col.addView(num(prefs.subFarMin).also { e -> onText(e) { t -> flt(t)?.let { prefs.subFarMin = it.coerceIn(5f, 90f) } } })

        col.addView(section("Rehber"))
        col.addView(sw("Eklenen aboneyi rehbere de kaydet (Google hesabı)", prefs.portfolioToContacts) { prefs.portfolioToContacts = it })
        col.addView(tv("WhatsApp'tan yazan kişi portföydeyse abone sayılır; rehberindeki başka herkes (aile, arkadaş) abone sayılmaz. Portföyden çıkardığın kişi rehberinde kalır.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
    }

    /** QR ekranı: tam ekran, parlaklık en yüksekte; yolcuya gösterilir. Dokununca kapanır. */
    private fun showQr() {
        val phone = prefs.waNumber
        if (phone.isBlank()) { toast("Önce WhatsApp numaranı yaz"); settingsPage = P.PORTFOLIO; showTab(3); return }
        val side = (minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) * 0.8f).toInt()
        val bmp = try { Qr.bitmap(Portfolio.waLink(phone, prefs.qrGreeting), side) } catch (e: Exception) { toast("QR üretilemedi: ${e.message}"); return }
        val d = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = Kit.vbox(this).apply {
            setBackgroundColor(Ui.BG); gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            isClickable = true; contentDescription = "QR kod · kapatmak için dokun"
            setOnClickListener { d.dismiss() }
        }
        box.addView(Kit.text(this, "WhatsApp'tan yaz", Ui.Type.TITLE).apply { gravity = Gravity.CENTER })
        box.addView(Kit.text(this, "Kameranı koda tut, açılan mesajı gönder", Ui.Type.BODY, Ui.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(20)) })
        // Kodun zemini okuyucular için beyazdır (tema rengi değil)
        box.addView(android.widget.ImageView(this).apply {
            setImageBitmap(bmp); contentDescription = "WhatsApp QR kodu"
            background = Ui.shape(this@MainActivity, Color.WHITE, Ui.R_CARD); clipToOutline = true
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }, Kit.lp(bmp.width + dp(16), bmp.height + dp(16)))
        box.addView(Kit.text(this, Portfolio.pretty(phone), Ui.Type.FIGURE_S).apply { gravity = Gravity.CENTER; setPadding(0, dp(20), 0, 0) })
        box.addView(Kit.text(this, "Kapatmak için dokun", Ui.Type.CAPTION, Ui.FAINT).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
        d.setContentView(box)
        d.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = 1f } }
        d.show()
    }

    /** Portföye ekleme penceresi. [phone] null ise numara da sorulur (elle ekleme). */
    private fun askCustomer(phone: String?) {
        val box = Kit.vbox(this).apply { setPadding(dp(20), dp(4), dp(20), 0) }
        val phoneE = textField("", phone = true)
        if (phone == null) { box.addView(label("WhatsApp numarası")); box.addView(phoneE) }
        val nameE = textField(""); val hitapE = textField("")
        box.addView(label("Adı soyadı (rehbere böyle kaydedilir)")); box.addView(nameE)
        box.addView(label("Hitap (örn. Ahmet Bey; boş kalabilir)")); box.addView(hitapE)
        val b = AlertDialog.Builder(this).setTitle(if (phone != null) Portfolio.pretty(phone) else "Abone ekle").setView(box)
            .setPositiveButton("Portföye ekle") { _, _ ->
                val p = phone ?: Portfolio.normalize(phoneE.text.toString())
                val name = nameE.text.toString().trim()
                when {
                    p == null -> toast("Numara geçersiz, eklenmedi")
                    name.isEmpty() -> toast("Ad yazılmadı, eklenmedi")
                    else -> addCustomer(Portfolio.Customer(p, name, hitapE.text.toString().trim(), name, System.currentTimeMillis()))
                }
            }.setNegativeButton("Vazgeç", null)
        if (phone != null) b.setNeutralButton("Abone değil") { _, _ -> PortfolioStore.dropPending(prefs, phone); showTab(3) }
        b.show()
    }

    /** Rehber izni beklenirken tutulan abone (izin cevabı gelince kaydedilir). */
    private var contactWaiting: Portfolio.Customer? = null

    private fun addCustomer(c: Portfolio.Customer) {
        PortfolioStore.put(prefs, c)
        Recorder.log(this, "PORTFÖY", "Abone eklendi · toplam ${PortfolioStore.customers(prefs).size}")
        if (!prefs.portfolioToContacts) { toast("${c.name} portföye eklendi"); showTab(3); return }
        if (!ContactBook.canWrite(this)) {
            contactWaiting = c
            requestPermissions(arrayOf(Manifest.permission.WRITE_CONTACTS, Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
            return
        }
        saveContact(c)
    }

    private fun saveContact(c: Portfolio.Customer) {
        val r = ContactBook.save(this, c.name, c.phone)
        when (r) {
            is ContactBook.Result.Saved -> toast("${c.name} portföye ve rehbere eklendi (${r.account})")
            is ContactBook.Result.Exists -> {
                // WhatsApp bildiriminde rehberdeki ad görünür: eşleşme için o ad saklanır
                PortfolioStore.put(prefs, c.copy(contact = r.name))
                toast("${c.name} portföye eklendi · rehberde zaten \"${r.name}\" adıyla kayıtlı")
            }
            ContactBook.Result.NoGoogleAccount -> {
                toast("Rehberde Google hesabı bulunamadı: hesabı sen seç")
                try { startActivity(ContactBook.insertIntent(c.name, c.phone)) } catch (_: Exception) { toast("Rehber açılamadı; kişiyi elle kaydet") }
            }
            is ContactBook.Result.Failed -> toast("${c.name} portföye eklendi ama rehbere yazılamadı: ${r.why}")
        }
        Recorder.log(this, "PORTFÖY", "Rehber: ${r.javaClass.simpleName}")
        showTab(3)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CONTACTS) return
        val c = contactWaiting ?: return
        contactWaiting = null
        if (ContactBook.canWrite(this)) saveContact(c)
        else { toast("${c.name} portföye eklendi · rehber izni verilmediği için rehbere yazılmadı"); showTab(3) }
    }

    private fun subJobMenu(j: SubReply.Job) {
        fun nav(p: SubReply.Place) = try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${p.lat},${p.lon}")).setPackage("com.google.android.apps.maps"))
        } catch (_: Exception) { toast("Haritalar açılamadı") }
        AlertDialog.Builder(this).setTitle("Abone işi · ${j.name}")
            .setItems(arrayOf("Alışa rota aç", "Varışa rota aç", "WhatsApp'ta aç", "İşi bitir")) { _, i ->
                when (i) {
                    0 -> nav(j.pickup)
                    1 -> nav(j.drop)
                    2 -> try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Portfolio.waLink(j.phone, "")))) } catch (_: Exception) { toast("WhatsApp açılamadı") }
                    else -> {
                        // v0.9.85: perdedeki "İşi bitir" ile aynı işlev ([MartiAccessibilityService.finishSubJob])
                        val svc = MartiAccessibilityService.instance
                        if (svc != null) svc.finishSubJob("sürücü kapattı") else { prefs.subJob = ""; prefs.subBusySet = false }
                        showTab(0)
                    }
                }
            }.setNegativeButton("Kapat", null).show()
    }

    private fun customerMenu(c: Portfolio.Customer) {
        AlertDialog.Builder(this).setTitle(c.name)
            .setItems(arrayOf("WhatsApp'ta aç", "Portföyden çıkar")) { _, i ->
                if (i == 0) try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Portfolio.waLink(c.phone, "")))) } catch (_: Exception) { toast("WhatsApp açılamadı") }
                else AlertDialog.Builder(this).setMessage("${c.name} portföyden çıkarılsın mı? Rehberinde kalır.")
                    .setPositiveButton("Çıkar") { _, _ -> PortfolioStore.remove(prefs, c.phone); showTab(3) }
                    .setNegativeButton("Vazgeç", null).show()
            }.setNegativeButton("Kapat", null).show()
    }

    private fun pageCover(col: LinearLayout) {
        if (Features.MARTI_AUTOMATION) {
            col.addView(section("Perde"))
            col.addView(tv("Vardiya açıkken Martı'nın ve arama ekranının üstünü kilit ekranı gibi görünen bir ekranla örter. Kabul, yol tarifi, mesaj, arama, kod ve bitir perdeden yapılır. Sağ üstteki Geri Martı'yı gösterir, yana kaydırınca Haritalar açılır; baloncuğa dokununca perde geri gelir. Selfie ve araç fotoğrafı ekranında perde kalkar, çekim senin.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
            col.addView(sw("Perde modu", prefs.cover) {
                prefs.cover = it; MartiAccessibilityService.instance?.applyPrefs()
            })
            // v0.9.72 görünüm: yalnız iki mod, Normal (varsayılan) / Gizli (kilit ekranı gibi)
            col.addView(section("Görünüm"))
            col.addView(styleChooser())
            col.addView(tv("Görünüm yalnız perdedeki Gizle / Göster düğmesiyle değişir ve seçim kalıcıdır; buradan değiştirilmez.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
            if (prefs.coverStyle == "karisim") {
                col.addView(tv("Normal perdede her şey kendi adıyla yazılır: sol üstte Acil, sağ üstte Geri, saatin yanında çift halka (günlük hedef ve saatlik tempo, ortasında günün neti); beklerken altında hedefe kalan ve İş · Brüt · Net · Net/saat şeridi, iş sürerken ve yolcu araçtayken halka küçülür, yanında iş, brüt ve hedefe kalan yazar; teklifte net kazanç ve ₺/km; iş sürerken yolculuk kartı ve üstünde canlı durum satırı (yolcuya yazılıyor, harita açılıyor, yolcu aranıyor; adım takılırsa Yeniden dene). Kısayollar: Yol tarifi, Mesaj (yazışmayı perdede açar, yazıp gönderebilirsin), QR ve abone işinde İşi bitir. Telefona gelen bildirimler ve yolcunun mesajı kart olarak üstte görünür; bildirime dokununca kalkar. En altta büyük ana düğme ve yuvarlak kısayollar; \"Gizle\" Gizli moda geçer ve seçim kalıcıdır, seyrek eylemler (iptal, geri al) \"Diğer\"de. Telefon bildirimleri uygulama başına tek satırdır; yolcu araçtayken yalnız sayısı yazar. Kod ve selfie kendi ekranında açılır.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
            }
            if (prefs.coverStyle == "gizli") {
                col.addView(tv("Gizli modda perde telefonun kilit ekranı gibi durur. Yanındaki yolcu sıradan araçlar ve bildirimler görür; sen aynı bilgiyi okursun. Teklif \"fiyat alarmı\" olarak gelir: AL = Kabul et, GEÇ = Reddet. Acil sol üstte, Geri sağ üstte. \"Göster\" normal görünüme döner ve seçim kalıcıdır; perde kendiliğinden mod değiştirmez. \"Diğer\" o anki işin öteki düğmelerini aynı görünümde açar. İptal sebebi, kod ve selfie kendi ekranında açılır, bitince Gizli'ye dönülür.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
                col.addView(label("Gizlilikte ne görünsün"))
                col.addView(sw("Portföy = günün neti", prefs.privPortfolio) { prefs.privPortfolio = it })
                col.addView(sw("Adımlar = günlük hedefin yüzdesi", prefs.privSteps) { prefs.privSteps = it })
                col.addView(sw("Antrenman = süren yolculuk (kapalıyken \"Zamanlayıcı\")", prefs.privWorkout) { prefs.privWorkout = it })
            }
            // v0.9.85: on hazır arka plan + kendi resmin tek ekranda
            col.addView(section("Arka plan"))
            val bgSel = CoverTheme.selectedKey(prefs.coverTheme, prefs.coverPhoto, CoverTheme.photoFile(this) != null)
            col.addView(Kit.group(this).apply {
                addView(Kit.row(this@MainActivity, Ico.Kind.MOON, "Perde arka planı",
                    "On hazır arka plan ya da kendi resmin. Halka ve etkin adımın rengi temadan gelir.",
                    value = if (bgSel == CoverTheme.PHOTO) "Kendi resmin" else CoverTheme.of(bgSel).name) { openCoverTheme() })
            }, Kit.lp().apply { topMargin = dp(8) })
        }
        col.addView(section("Baloncuk"))
        col.addView(sw("Yüzen 'Co-Pilot' baloncuğu (sadece vardiya açıkken)", prefs.bubble) {
            prefs.bubble = it; MartiAccessibilityService.instance?.applyPrefs()
        })
        col.addView(label("Baloncuk teması"))
        col.addView(themeChooser())
        col.addView(tv("Halka, yazı ve düğme renkleri her temada aynıdır (yeşil kârlı, amber makul, kırmızı zarar); yalnız zemin değişir. Baloncukta günün neti ve brütü ₺ işareti olmadan yazar; Gizli görünümde de görünür.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
        // v0.9.43 hızlı temizlik
        col.addView(section("Hızlı temizlik"))
        col.addView(sw("Üç dokunuşla hızlı temizlik (baloncuk ya da perdedeki saat)", prefs.quickClean) { prefs.quickClean = it })
        col.addView(tv("Acil düğmesi ve üç dokunuş her durumda aynı şeyi yapar, hafif mod yoktur: 1,5 sn \"Temizleniyor · vazgeçmek için dokun\" şeridi çıkar; sonra bekleyen otomatik kabul iptal edilir, sesler kesilir, perde ve baloncuk gizlenir, iş yoksa Martı Meşgul'e alınır, müzik duraklar, navigasyon kapanır, Martı, Haritalar ve YouTube Music durmaya zorlanır, bildirimler silinir, son uygulamalar kapatılır, ana ekrana dönülür ve vardiya Mola'ya geçer. İş sürerken, görüşmede, teklif ekrandayken ve araç (Android Auto) bağlıyken de böyledir. Asistan \"temizlik modu\"nda bekler; vardiyayı başlatınca döner.\n\nYapılamayanlar: süren görüşme kapatılmaz; başka uygulamaların kalıcı bildirimleri silinemez. Bildirim silmek için Kurulum'dan bildirim erişimi ver. Kapalıyken baloncuk eskisi gibi çalışır (tek dokunuş perde, çift dokunuş uygulama).", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
    }

    /** Perde görünümü seçimi: iki önizleme kutusu (Normal / Gizli; v0.9.72: Ayrıntılı kaldırıldı); seçili olan yeşil çerçeveli. */
    private fun styleChooser(): View = Kit.hbox(this).apply {
        listOf("karisim" to "Normal", "gizli" to "Gizli").forEachIndexed { i, (key, name) ->
            val on = prefs.coverStyle == key
            val tile = Kit.vbox(this@MainActivity).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), dp(8), dp(8), dp(10))
                background = Ui.pressable(this@MainActivity, Ui.SURFACE, Ui.R_CARD, if (on) Ui.SUCCESS else Ui.BORDER, strokeDp = if (on) 2f else 1f)
                addView(stylePreview(key), Kit.lp(Kit.MATCH, dp(120)))
                addView(Kit.text(this@MainActivity, (if (on) "✓ " else "") + name, Ui.Type.STRONG, if (on) Ui.SUCCESS else Ui.FG).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
                })
                // 18.12 kaydı (inceleme): mod Ayarlar'dan da değişiyordu; yanlış dokunuş perdeyi öbür görünüme çeviriyordu.
                // Seçici yalnız bilgi verir: mod perdedeki Gizle / Göster ile değişir ([Cover.togglePrivacy]).
                contentDescription = "Perde görünümü: $name" + (if (on) ", seçili" else "") + " · perdedeki Gizle / Göster ile değişir"
            }
            addView(tile, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = dp(8); if (i > 0) marginStart = dp(12)
            })
        }
    }

    /** Görünüm önizlemesi: klasik perdenin ya da kilit ekranının küçük çizimi (gerçek veri yok). */
    private fun stylePreview(key: String): View = object : View(this) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val r = android.graphics.RectF()
        override fun onDraw(c: android.graphics.Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val d = resources.displayMetrics.density
            fun rr(l: Float, t: Float, rt: Float, b: Float, col: Int, rad: Float = 6f * d) { p.shader = null; p.color = col; r.set(l, t, rt, b); c.drawRoundRect(r, rad, rad, p) }
            if (key == "karisim") {
                rr(0f, 0f, w, h, Color.BLACK, 12 * d)
                p.shader = android.graphics.RadialGradient(w / 2, h * 0.38f, w * 0.75f, Ui.withAlpha(Ui.SUCCESS, 60), Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP)
                r.set(0f, 0f, w, h); c.drawRoundRect(r, 12 * d, 12 * d, p)
                p.shader = null
                rr(w * 0.06f, h * 0.05f, w * 0.24f, h * 0.17f, Ui.withAlpha(Ui.DANGER, 110))
                rr(w * 0.76f, h * 0.05f, w * 0.94f, h * 0.17f, Ui.SURFACE3)
                rr(w * 0.34f, h * 0.07f, w * 0.66f, h * 0.15f, Color.argb(220, 255, 255, 255), 3 * d)
                p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 3 * d
                p.color = Ui.SURFACE3; c.drawCircle(w / 2, h * 0.36f, h * 0.11f, p)
                p.color = Ui.SUCCESS; r.set(w / 2 - h * 0.11f, h * 0.25f, w / 2 + h * 0.11f, h * 0.47f); c.drawArc(r, -90f, 220f, false, p)
                p.style = android.graphics.Paint.Style.FILL
                rr(w * 0.3f, h * 0.52f, w * 0.7f, h * 0.57f, Ui.withAlpha(Ui.SUCCESS, 200), 2 * d)
                rr(w * 0.06f, h * 0.62f, w * 0.94f, h * 0.74f, Ui.SURFACE)
                rr(w * 0.06f, h * 0.78f, w * 0.94f, h * 0.88f, Ui.withAlpha(Ui.WARNING, 120))
                rr(w * 0.06f, h * 0.9f, w * 0.48f, h * 0.97f, Ui.SURFACE3)
                rr(w * 0.52f, h * 0.9f, w * 0.94f, h * 0.97f, Ui.SURFACE3)
            } else if (key == "gizli") {
                p.shader = android.graphics.LinearGradient(0f, 0f, w, h, intArrayOf(Color.rgb(0x3A, 0x35, 0x50), Color.rgb(0x1F, 0x3A, 0x44), Color.rgb(0x15, 0x16, 0x1D)), null, android.graphics.Shader.TileMode.CLAMP)
                r.set(0f, 0f, w, h); c.drawRoundRect(r, 12 * d, 12 * d, p)
                rr(w * 0.3f, h * 0.1f, w * 0.7f, h * 0.24f, Color.argb(220, 255, 255, 255), 3 * d)
                rr(w * 0.08f, h * 0.34f, w * 0.48f, h * 0.6f, Color.argb(46, 255, 255, 255))
                rr(w * 0.52f, h * 0.34f, w * 0.92f, h * 0.6f, Color.argb(46, 255, 255, 255))
                rr(w * 0.08f, h * 0.66f, w * 0.92f, h * 0.8f, Color.argb(46, 255, 255, 255))
                p.color = Ui.SUCCESS; c.drawCircle(w * 0.18f, h * 0.43f, 3 * d, p)
                rr(w * 0.08f, h * 0.85f, w * 0.92f, h * 0.95f, Ui.withAlpha(Ui.WARNING, 120))
            } else {
                rr(0f, 0f, w, h, Color.BLACK, 12 * d)
                p.shader = android.graphics.RadialGradient(w / 2, h * 0.15f, w * 0.8f, Ui.withAlpha(Ui.SUCCESS, 70), Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP)
                r.set(0f, 0f, w, h); c.drawRoundRect(r, 12 * d, 12 * d, p)
                rr(w * 0.06f, h * 0.06f, w * 0.2f, h * 0.2f, Ui.withAlpha(Ui.DANGER, 120))
                rr(w * 0.8f, h * 0.06f, w * 0.94f, h * 0.2f, Ui.withAlpha(Ui.ACCENT, 120))
                rr(w * 0.26f, h * 0.08f, w * 0.56f, h * 0.18f, Color.argb(220, 255, 255, 255), 3 * d)
                rr(w * 0.06f, h * 0.28f, w * 0.94f, h * 0.62f, Ui.SURFACE2)
                rr(w * 0.06f, h * 0.68f, w * 0.94f, h * 0.82f, Ui.withAlpha(Ui.SUCCESS, 200))
                rr(w * 0.06f, h * 0.86f, w * 0.94f, h * 0.96f, Ui.SURFACE3)
            }
        }
    }

    /** Baloncuk teması seçimi: dokulu yuvarlak örnekler, altında adı. */
    private fun themeChooser(): View = Kit.hbox(this).apply {
        val list = BubbleSkin.Theme.values().filter { it != BubbleSkin.Theme.DUZ } + BubbleSkin.Theme.DUZ
        list.forEach { t ->
            val on = BubbleSkin.Theme.of(prefs.bubbleTheme) == t
            val item = Kit.vbox(this@MainActivity).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                val sw = object : View(this@MainActivity) {
                    private val rr = android.graphics.RectF()
                    private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE }
                    override fun onDraw(c: android.graphics.Canvas) {
                        val d = resources.displayMetrics.density
                        rr.set(4 * d, 4 * d, width - 4 * d, height - 4 * d)
                        BubbleSkin.draw(c, rr, rr.width() / 2, t, d)
                        ring.strokeWidth = (if (on) 3f else 1f) * d
                        ring.color = if (on) Ui.SUCCESS else Ui.BORDER
                        c.drawOval(rr, ring)
                    }
                }
                addView(sw, Kit.lp(dp(56), dp(56)))
                addView(Kit.text(this@MainActivity, t.label, Ui.Type.CAPTION, if (on) Ui.SUCCESS else Ui.MUTED).apply {
                    gravity = Gravity.CENTER; maxLines = 2; setPadding(0, dp(4), 0, 0)
                })
                minimumHeight = dp(Ui.TOUCH.toInt())
                background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, Ui.R_TILE)
                isClickable = true
                contentDescription = "Baloncuk teması: ${t.label}"
                setOnClickListener {
                    prefs.bubbleTheme = t.key
                    Recorder.log(this@MainActivity, "BALONCUK", "Tema seçildi: ${t.label}")
                    MartiAccessibilityService.instance?.applyPrefs()
                    showTab(3)
                }
            }
            addView(item, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = dp(8) })
        }
    }

    private fun pageSound(col: LinearLayout) {
        col.addView(section("Sessiz mod"))
        col.addView(sw("Konuşma yerine bildirim sesi çal (araçtaki yolcu duymasın)", prefs.discreet) {
            prefs.discreet = it; showTab(3)
        })
        col.addView(tv("Açıkken asistan konuşmaz. Telefonun bildirim sesi kullanılmaz; Co-Pilot'un kendi sesleri çalar (Android Auto'da araç hoparlöründen, müziği kısa süre kısar):\n• Kârlı iş: yükselen üç nota\n• Makul iş: aynı perdede iki nota\n• Zarar iş: alçalan iki kalın nota\n• Yolcu işi iptal etti: alçalan notalar\n• Ödeme (Enpara'dan para ya da Nakit ödendi): kasa sesi\nDiğer her şey perdede ve araç ekranında yazılı görünür.", 13f, false, dim))
        col.addView(section("Sesleri dene"))
        Tones.Kind.values().forEach { k -> col.addView(button("${k.label} sesi", card) { Tones.play(this, k) }) }
        col.addView(section("Ne okunsun (sessiz mod kapalıyken)"))
        val quiet = prefs.discreet
        listOf(
            sw("Teklifleri sesli söyle", prefs.speakOffers) { prefs.speakOffers = it },
            sw("Yolcu mesajlarını sesli oku", prefs.speakChat) { prefs.speakChat = it },
        ).forEach { s ->
            // Gizli modda asistan zaten konuşmaz: anahtarlar kilitli ve soluk (ayar silinmez, gizli mod kapanınca geri gelir)
            s.isEnabled = !quiet
            s.alpha = if (quiet) 0.4f else 1f
            col.addView(s)
        }
        if (quiet) col.addView(tv("Sessiz mod açık: sesli okuma kapalı. Teklif gelince yalnız işin sesi çalar.", 12f, false, dim)
            .apply { setPadding(0, dp(6), 0, 0) })
        col.addView(section("Konuşma"))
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

    private fun pageCar(col: LinearLayout) {
        Car.refresh(this)
        col.addView(tv("Telefon araca bağlıyken: yeni teklif, yolcu mesajı, gelen ödeme ve yolcu iptali için araç ekranında kısa kart çıkar; kart 8 sn sonra kendiliğinden kalkar. Araçtaki uygulama listesinde \"Co-Pilot\" paneli perdenin araç sürümüdür: perdede seçtiğin duvar kâğıdı, saat, mevcut iş, ödeme, iki ana düğme ve sağ üstte İptal (sebep sorar).", 13f, false, dim).apply { setPadding(0, dp(12), 0, 0) })
        col.addView(section("Bir kerelik kurulum"))
        col.addView(tv("Uygulama Play Store'dan kurulmadığı için Android Auto onu ancak şu ayar açıkken gösterir:\n" +
            "1) Telefonda Ayarlar → Android Auto'yu aç.\n" +
            "2) En alttaki Sürüm satırına 10 kez dokun, \"Geliştirici ayarları\"na izin ver.\n" +
            "3) Sağ üst ⋮ → Geliştirici ayarları → \"Bilinmeyen kaynaklar\"ı aç.\n" +
            "4) Android Auto ayarlarında Başlatıcıyı özelleştir → Co-Pilot'u işaretle.\n" +
            "5) Telefonu araçtan çıkarıp yeniden bağla.", 13.5f).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(dp(3).toFloat(), 1f) })
        col.addView(button("Android Auto ayarlarını aç", card) {
            val i = packageManager.getLaunchIntentForPackage("com.google.android.projection.gearhead")
            try { startActivity(i ?: Intent("com.google.android.projection.gearhead.SETTINGS")) }
            catch (_: Exception) { toast("Ayarlar → Bağlı cihazlar → Android Auto") }
        })
        col.addView(section("Kartlar"))
        col.addView(tv("Araç bağlantısı: ${Car.label()}", 13.5f).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(tv("Araç ekranına dört kart gelir: yeni teklif, yolcunun mesajı, gelen ödeme, yolcunun iptali. Her kart 8 sn sonra kendiliğinden silinir, yenisi eskisinin yerine geçer; bildirim merkezinde birikmez.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(dp(3).toFloat(), 1f) })
        col.addView(button("Deneme kartı gönder", blue) {
            CarNotify.post(this, CarNotify.ID_TEST, "Deneme kartı: bunu araç ekranında görüyorsan kartlar çalışıyor.", important = true, force = true)
            Tones.play(this, Tones.Kind.NOTIFY)
            toast("Gönderildi. Araç ekranına bak.")
        })
        col.addView(tv("Kart çıkmazsa: yukarıdaki kurulum (Bilinmeyen kaynaklar) yapıldı mı, telefonun Ayarlar → Uygulamalar → Co-Pilot → Bildirimler → \"Araç ekranı\" açık mı, bak.", 12.5f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
    }

    private fun pageRoute(col: LinearLayout) {
        col.addView(section("Otomatik adımlar"))
        col.addView(sw("Kabulden sonra Yol Tarifi'ne bas", prefs.autoRoute) { prefs.autoRoute = it })
        col.addView(section("Nasıl çalışır"))
        col.addView(tv("Rota yalnız Martı'daki Yol Tarifi düğmesinden alınır. Önce Haritalar'da açık kalan eski rota kapatılır; yeni rotanın mesafesi Martı'nın yazdığıyla karşılaştırılır. Uyuşmazsa sana söylenir. Haritalar'da Başla'ya asistan basmaz: sen basarsın (telefonda ya da araç ekranında). Yolcuya \"yoldayım\" mesajı navigasyon başlayınca gider; başlatmazsan gitmez. Martı navigasyonu doğrudan başlatırsa başlamış sayılır. Yolcuya giderken Haritalar önde kalır: yaklaşma mesafesi oradan okunur.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(dp(3).toFloat(), 1f) })
    }

    private fun pageRecords(col: LinearLayout) {
        col.addView(tv("Martı, Haritalar, arama ekranı ve banka bildirimlerinde olanları telefona kaydeder. Banka uygulamasının ekranı kaydedilmez. Zip dosyaları ${PublicFiles.WHERE}/Debug, raporlar ${PublicFiles.WHERE}/Raporlar klasöründe durur.", 13f, false, dim).apply { setPadding(0, dp(12), 0, 0) })
        col.addView(section("Kayıt"))
        col.addView(sw("Kayıt tutucu", prefs.recorder) { prefs.recorder = it })
        col.addView(sw("Ekran görüntüsü de al", prefs.screenshots) { prefs.screenshots = it })
        col.addView(tv("Kayıt: ${Recorder.sizeKb(this)} KB · ${Recorder.shotCount(this)} görüntü", 13f, false, dim))
        col.addView(section("Dosyalar"))
        col.addView(button("Kayıtları paylaş (zip)", blue) { shareZip() })
        col.addView(button("Asistan klasörünü aç", card) { openAsistanFolder() })
        col.addView(button("Kayıtları temizle", card) {
            AlertDialog.Builder(this).setMessage("Kayıt tutucu dosyaları silinsin mi? (Raporlar ve işler silinmez)")
                .setPositiveButton("Sil") { _, _ -> Recorder.clear(this); showTab(3) }
                .setNegativeButton("Vazgeç", null).show()
        })
    }

    private fun pageUpload(col: LinearLayout) {
        // Kaydı gizli GitHub deposuna yükle (Claude oradan okur)
        col.addView(tv("Kayıt, aşağıdaki GİZLİ GitHub deposuna yüklenir; gönderilince telefondaki kayıt temizlenir. Depo herkese açık olmamalı (kayıtta yolcu adresleri ve mesajları var). Anahtar sadece bu telefonda durur.", 13f, false, dim).apply { setPadding(0, dp(12), 0, 0) })
        col.addView(section("Bağlantı"))
        col.addView(label("Depo (kullanıcı/depo)"))
        col.addView(textField(prefs.uploadRepo).also { e -> onText(e) { t -> prefs.uploadRepo = t } })
        col.addView(label("Erişim anahtarı" + (if (prefs.uploadToken.isNotBlank()) " (kayıtlı)" else "")))
        val tokE = secretField(prefs.uploadToken, "github_pat_...")
        col.addView(tokE)
        onText(tokE) { t -> t.trim().takeIf { it.length >= 20 }?.let { prefs.uploadToken = it } }
        col.addView(section("Gönderim"))
        col.addView(sw("Vardiya bitince kaydı otomatik gönder", prefs.uploadOnShiftEnd) { prefs.uploadOnShiftEnd = it })
        col.addView(button("Kaydı Claude'a gönder", blue) {
            tokE.text.toString().trim().takeIf { it.length >= 20 }?.let { prefs.uploadToken = it }
            toast("Gönderiliyor…")
            Uploader.upload(this) { ok, msg -> toast(msg); if (ok && !isFinishing) showTab(3) }
        })
        col.addView(section("Geliştirici modu"))
        col.addView(sw("Geliştirici modu", prefs.devMode) { prefs.devMode = it; showTab(3) })
        col.addView(tv("Açıkken vardiya sürerken kayıt 30 dakikada bir yukarıdaki depoya gönderilir (sadece yeni kayıt varsa; olmazsa sessizce bir sonrakine kalır) ve kayıt tutucu daha ayrıntılı yazar." +
            (if (prefs.devMode && !Uploader.ready(prefs)) " Önce depo ve anahtarı gir." else ""), 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(tv(DevMode.lastLine(prefs), 13f, false, dim).apply { setPadding(0, dp(6), 0, 0) })
    }

    private fun pageBackup(col: LinearLayout) {
        col.addView(tv("Ayarlar ve bütün geçmiş (işler, vardiyalar, harcamalar) tek dosyaya yedeklenir: ${PublicFiles.WHERE}/${Backup.FOLDER}. Uygulamayı silip yeniden kurarsan \"Yedekten geri yükle\" ile geri gelir. Dosyada anahtarların da var; kimseyle paylaşma.", 13f, false, dim).apply { setPadding(0, dp(12), 0, 0) })
        col.addView(button("Yedekle", blue) { backupNow() })
        col.addView(button("Yedekten geri yükle", card) { pickBackup() })
    }

    private fun pageAbout(col: LinearLayout) {
        col.addView(section("Sürüm"))
        col.addView(tv("Co-Pilot ${BuildConfigInfo.version(this)}", 15f).apply { setPadding(0, dp(10), 0, 0) })
        col.addView(button("Güncellemeleri kontrol et", card) { checkUpdate(true) })
        col.addView(section("Tanılama · son görülen uygulamalar"))
        col.addView(tv(prefs.lastPackages.ifBlank { "-" }, 12f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
    }


    // ------------------------------------------------------------ 5) Durak (v0.9.87 durak modu)

    companion object {
        /** Bildirimden açılışta gösterilecek sekme (Intent ekstrası, Int). */
        const val EXTRA_TAB = "tab"
        /** v0.9.88: Durak ayrı sekme değil; Çalışma sekmesi (sıra 0), durak modundaysa Durak ekranı görünür. */
        const val TAB_DURAK = 0
        /** Alt çubuktaki son sekme (Ayarlar). */
        private const val TAB_LAST = 3
    }

    /** Intent'teki "tab" ekstrası geçerli bir sekmeyse onu döndürür. */
    private fun tabExtra(i: Intent?): Int? = i?.getIntExtra(EXTRA_TAB, -1)?.takeIf { it in 0..TAB_LAST }

    private fun buildDurakTab(col: LinearLayout) {
        // İçerik [refreshDurak]'ta kurulur (showTab sonundaki refreshLive çağırır); kayıt değişince yeniden kurulur
        durakBox = Kit.vbox(this).also { col.addView(it) }
        durakSig = ""
    }

    /** Durak sekmesini yalnız kayıt (iş, kâtip notu, ayar, vardiya, gider) değişince yeniden kurar. */
    private fun refreshDurak(box: LinearLayout, force: Boolean = false) {
        val sig = listOf(Store.version(listOf(DurakStore.FILE, Expenses.FILE)), prefs.durakMode, KeepAwakeService.running,
            prefs.durakNotes.hashCode(), prefs.durakDispatchers.hashCode(), prefs.durakNames.hashCode(),
            prefs.durakIban.isNotBlank(), Reports.dayStart(),
            // v0.9.88: son boş bildirimi satırı
            prefs.durakFreeAt, prefs.durakFreeOk).joinToString("|")
        if (!force && sig == durakSig) return
        durakSig = sig
        box.removeAllViews()
        try { fillDurak(box) } catch (e: Exception) {
            box.addView(Kit.notice(this, "Durak ekranı kurulamadı: ${e.javaClass.simpleName}", Ui.DANGER))
        }
    }

    private fun refreshDurakNow() { durakBox?.let { refreshDurak(it, force = true) } }

    private fun fillDurak(box: LinearLayout) {
        val jobs = DurakStore.jobs(this)
        // v0.9.88: mod seçimi Çalışma sekmesinin üstünde (Vardiya | Durak); bu ekran yalnız durak modunda çizilir

        // Son boş bildirimi (gün başında ya da "Boşum bildir" ile kâtibe giden yer + boşum)
        // 18.12 kaydı: dünkü sonuç bugünkü sanılmasın: bugün değilse tarihle yazılır ([Durak.freeStatusLine])
        Durak.freeStatusLine(prefs.durakFreeAt, prefs.durakFreeOk, Reports.dayStart())?.let { line ->
            val ok = prefs.durakFreeOk
            box.addView(Kit.text(this, line, Ui.Type.CAPTION, if (ok) Ui.MUTED else Ui.WARNING).apply { setPadding(dp(4), dp(10), dp(4), 0) })
        }

        // Kâtip yoksa iş tanınmaz: önce ekle
        if (DurakStore.dispatchers(prefs).isEmpty()) box.addView(Kit.group(this).apply {
            addView(Kit.row(this@MainActivity, Ico.Kind.PLUS, "Kâtip ekle", "İşleri WhatsApp'tan atan kâtibin numarası",
                tone = Ui.WARNING) { askDispatcher { showTab(tab) } })
        })

        // Vardiya kapalıyken km sayılmaz (başlatma düğmesi üstteki "Günü başlat")
        if (!KeepAwakeService.running) {
            box.addView(Kit.text(this, "Km yalnız gün başlatılınca (vardiya açıkken) sayılır." +
                if (prefs.durakStartFree) " Gün başlayınca kâtibe yerin ve boşum yazılır." else "",
                Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(dp(4), dp(10), dp(4), 0) })
        }

        // Açık işler
        val open = jobs.filter { it.open }.sortedBy { it.id }
        box.addView(section("Açık işler" + if (open.isNotEmpty()) " (${open.size})" else ""))
        if (open.isEmpty()) box.addView(Kit.empty(this, "Kâtip iş atınca burada görünür."))
        else open.forEach { box.addView(durakJobCard(it, jobs)) }

        // Bugün
        // v0.9.87 durak modu: "Bugün" / "Bu hafta" kazanç ve raporlarla aynı sınırlar (çalışma günü, işin kabul anı)
        val book = try { Reports.load(this) } catch (_: Exception) { null }
        val dayT = book?.let { try { Reports.today(this, it) } catch (_: Exception) { null } }
        val weekT = book?.let { try { Reports.week(it) } catch (_: Exception) { null } }
        val today = Durak.stats(jobs, dayT?.from ?: Reports.dayStart(), dayT?.to ?: Long.MAX_VALUE)
        val t = Kit.card(this, "Bugün"); box.addView(t)
        fun line(c: LinearLayout, l: String, v: String, color: Int = Ui.FG, strong: Boolean = false) =
            c.addView(Kit.Line(this, l, strong = strong).apply { set(v, color) })
        line(t, "İş", "${today.count}")
        line(t, "Brüt", money(today.gross.toDouble()))
        line(t, "Km · litre", "${km(today.km)} · ${lt(today.liters)}")
        line(t, "Yakıt", "−" + money(today.fuelTl))
        line(t, "Net", money(today.net), if (today.net >= 0) Ui.FG else Ui.DANGER, strong = true)
        line(t, "Nakit / IBAN", "${money(today.cash.toDouble())} / ${money(today.iban.toDouble())}")

        // Bu hafta (Pazartesi–Pazar) ve durak ücreti
        val week = Durak.stats(jobs, weekT?.from ?: Reports.weekStart(), weekT?.to ?: Long.MAX_VALUE)
        val fee = try {
            Expenses.list(this, Reports.weekStart()).filter { it.optString("category") == "Durak" }.sumOf { it.optDouble("amount", 0.0) }
        } catch (_: Exception) { 0.0 }
        val w = Kit.card(this, "Bu hafta"); box.addView(w)
        line(w, "İş", "${week.count}")
        line(w, "Brüt", money(week.gross.toDouble()))
        line(w, "Yakıt", "−" + money(week.fuelTl))
        line(w, "Net", money(week.net))
        line(w, "Durak ücreti", if (fee > 0) "−" + money(fee) else "yazılmadı", if (fee > 0) Ui.FG else Ui.MUTED)
        line(w, "Durak payı çıktıktan sonra", money(week.net - fee), if (week.net - fee >= 0) Ui.FG else Ui.DANGER, strong = true)
        box.addView(button("Durak ücreti ekle", card) { askDurakFee() })

        // Son işler
        val done = jobs.filter { !it.open }.sortedByDescending { if (it.endedAt > 0) it.endedAt else it.id }.take(10)
        box.addView(section("Son işler"))
        if (done.isEmpty()) box.addView(Kit.empty(this, "Biten durak işi yok."))
        else box.addView(Kit.group(this).apply {
            val f = SimpleDateFormat("d MMM HH:mm", tr)
            done.forEachIndexed { k, j ->
                if (k > 0) addView(Kit.divider(this@MainActivity, 70f))
                val cancelled = j.status == Durak.Status.CANCELLED
                addView(Kit.row(this@MainActivity, if (cancelled) Ico.Kind.CLOSE else Ico.Kind.CASH, j.routeLabel,
                    "${f.format(Date(j.id))} · ${durakPassengerLabel(j.phone)}" + if (cancelled) " · iptal" else " · ${payName(j.pay)}",
                    value = if (cancelled) "—" else j.price?.let { money(it.toDouble()) } ?: "—",
                    tone = if (cancelled) Ui.MUTED else Ui.SUCCESS) { showDurakSummary(j) })
            }
        })

        // Kâtipten son mesajlar (iş olmayanlar; cevap yazılmaz)
        val notes = DurakStore.notes(prefs)
        box.addView(section("Kâtipten son mesajlar"))
        if (notes.isEmpty()) box.addView(Kit.empty(this, "Kâtibin iş dışı mesajları burada görünür."))
        else box.addView(Kit.group(this).apply {
            val f = SimpleDateFormat("HH:mm", tr)
            notes.forEachIndexed { k, n ->
                if (k > 0) addView(Kit.divider(this@MainActivity, 70f))
                addView(Kit.row(this@MainActivity, Ico.Kind.CHAT, n.text, f.format(Date(n.at))))
            }
        })
    }

    /** Çalışma modu seçimi (Ayarlar > Durak modu; Çalışma sekmesindeki Vardiya | Durak seçiciyle aynı ayar). */
    private fun durakModeCard(): View {
        val c = Kit.card(this, "Çalışma modu")
        c.addView(Kit.Segmented(this, listOf("Martı", "Durak"), if (prefs.durakMode) 1 else 0) { setDurakMode(it == 1) })
        c.addView(Kit.text(this, if (prefs.durakMode)
            "Durak: kâtibin işleri tanınır. Martı'da otomatik kabul, rota, perde ve Müsait/Meşgul çalışmaz."
            else "Martı: teklif, otomatik kabul ve perde çalışır. Kâtibin işleri tanınmaz.",
            Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(0, dp(10), 0, 0) })
        return c
    }

    private fun setDurakMode(on: Boolean) {
        if (on == prefs.durakMode) return
        fun doSwitch() {
            prefs.durakMode = on
            Recorder.log(this, "DURAK", if (on) "Çalışma modu: Durak" else "Çalışma modu: Martı")
            MartiAccessibilityService.instance?.applyPrefs()
            toast(if (on) "Durak modu açık · Martı otomasyonu durdu" else "Martı modu açık")
            showTab(tab)
        }
        // v0.9.87 durak modu: durak modunda Martı ekranı okunmaz, işin bitişi görülemez; iş açık kalırsa ücreti kazanca
        // yazılmaz, km'si o işe yazılmaya devam eder. Geçmeden önce iş sürücünün kararıyla kapatılır (bitti / iptal).
        if (on && Tracker.phase != Tracker.Phase.NONE) {
            val svc = MartiAccessibilityService.instance
            val fare0 = svc?.martiJobFare() ?: Tracker.activeJob()?.second
            val box = Kit.vbox(this).apply { setPadding(dp(20), dp(4), dp(20), 0) }
            val e = intField(fare0?.roundToInt())
            box.addView(Kit.text(this, "Durak modunda Martı ekranı okunmaz, işin bitişi görülemez. Geçmeden önce işi kapat.",
                Ui.Type.BODY, Ui.MUTED))
            box.addView(label("Ücret (₺)")); box.addView(e)
            fun end(cancelled: Boolean) {
                val fare = if (cancelled) null else flt(e.text.toString())?.toDouble() ?: fare0
                if (svc != null) svc.endMartiJob(fare, cancelled)
                else Tracker.onJobEnded(this, cancelled, fare)
                Recorder.log(this, "DURAK", "Durak moduna geçilirken Martı işi kapatıldı: " + if (cancelled) "iptal" else "bitti")
                doSwitch()
            }
            AlertDialog.Builder(this).setTitle("Martı işi sürüyor").setView(box)
                .setPositiveButton("Bitti, geç") { _, _ -> end(false) }
                .setNeutralButton("İptal oldu, geç") { _, _ -> end(true) }
                .setNegativeButton("Vazgeç") { _, _ -> showTab(tab) }
                .setOnCancelListener { showTab(tab) }.show()
        } else doSwitch()
    }

    /** "Ahmet Bey · +90 555 …" ya da yalnız numara. */
    private fun durakPassengerLabel(phone: String): String {
        val n = DurakStore.nameOf(prefs, phone)
        return if (n.isBlank()) Portfolio.pretty(phone) else "$n · ${Portfolio.pretty(phone)}"
    }

    /** Tam sayı alanı (ücret, dakika). */
    private fun intField(v: Int?) = textField(v?.toString() ?: "").apply { inputType = InputType.TYPE_CLASS_NUMBER }

    private fun payName(p: Durak.Pay) = when (p) { Durak.Pay.CASH -> "Nakit"; Durak.Pay.IBAN -> "IBAN"; Durak.Pay.NONE -> "ödeme yok" }

    private fun openWa(phone: String, text: String): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Portfolio.waLink(phone, text)))); true
    } catch (_: Exception) { toast("WhatsApp açılamadı"); false }

    private fun dial(phone: String) = try {
        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:+$phone")))
    } catch (_: Exception) { toast("Arama ekranı açılamadı") }

    /** Açık durak işinin kartı: güzergâh, ücret, yolcu, geçmiş, adımlar ve düğmeler. */
    private fun durakJobCard(j: Durak.Job, jobs: List<Durak.Job>): View {
        val picked = j.status == Durak.Status.PICKED
        val chip = Kit.chip(this, if (picked) "Yolcu araçta" else "Yolcuya git", if (picked) Ui.SUCCESS else Ui.ACCENT, dot = true)
        val c = Kit.card(this, "Durak işi · " + SimpleDateFormat("HH:mm", tr).format(Date(j.id)), chip)
        if (j.cancelHint) c.addView(Kit.notice(this, "Kâtip işi geri almış olabilir, kontrol et.", Ui.WARNING).apply {
            (layoutParams as LinearLayout.LayoutParams).apply { topMargin = 0; bottomMargin = dp(10) }
        })
        c.addView(Kit.text(this, j.routeLabel, Ui.Type.HEADING))
        c.addView(Kit.text(this, j.price?.let { money(it.toDouble()) } ?: "Ücret yazılmadı", Ui.Type.FIGURE_M,
            if (j.price == null) Ui.WARNING else Ui.FG).apply { setPadding(0, dp(4), 0, 0) })
        c.addView(Kit.text(this, durakPassengerLabel(j.phone), Ui.Type.BODY).apply { setPadding(0, dp(6), 0, 0) })
        Durak.historyLine(jobs, j.phone, j.id)?.let { c.addView(Kit.text(this, it, Ui.Type.CAPTION, Ui.MUTED)) }
        val steps = listOf(
            "İş geldi ✓",
            when { j.acked -> "Kâtibe yazıldı ✓"; j.ackFailed -> "Kâtibe yazılamadı ✗"; else -> "Kâtibe yazılmadı" },
            "Yolcuya yazıldı" + if (j.wrote) " ✓" else "",
            "Yolcu alındı" + if (picked) " ✓" else "",
            "Ödeme",
        )
        c.addView(Kit.text(this, steps.joinToString(" · "), Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(0, dp(8), 0, 0) })
        if (j.passengerMsgs > 0 || j.passengerLoc) c.addView(Kit.text(this, listOfNotNull(
            if (j.passengerMsgs > 0) "Yolcu ${j.passengerMsgs} mesaj yazdı" else null,
            if (j.passengerLoc) "konum attı" else null,
            j.lastPassengerMsg.takeIf { it.isNotBlank() }?.let { "son: \"$it\"" },
        ).joinToString(" · "), Ui.Type.CAPTION, Ui.ACCENT).apply { setPadding(0, dp(4), 0, 0) })

        val acts = mutableListOf<Triple<String, Kit.Btn, () -> Unit>>()
        fun act(s: String, style: Kit.Btn, fn: () -> Unit) { acts += Triple(s, style, fn) }
        // v0.9.87 durak modu: kâtibe yazılmamış her işte (ücret sonradan yazılmış olsa da) onay buradan gönderilir
        if (!j.acked) act("İşi al", Kit.Btn.PRIMARY) { durakTakeJob(j) }
        act("Yolcuya yaz", if (!j.wrote && (j.price != null || j.acked)) Kit.Btn.PRIMARY else Kit.Btn.SECONDARY) {
            val msg = Durak.firstMessage(prefs.durakFirstMsg, DurakStore.nameOf(prefs, j.phone), prefs.durakStand, prefs.durakDriver)
            if (openWa(j.phone, msg)) {
                DurakStore.update(this, j.id) { it.copy(wrote = true) }
                Recorder.log(this, "DURAK", "Yolcuya yaz: WhatsApp hazır mesajla açıldı")
                refreshDurakNow()
            }
        }
        act("Ara", Kit.Btn.SECONDARY) { dial(j.phone) }
        if (!picked) act("Yolcu alındı", Kit.Btn.SECONDARY) { DurakStore.pickedUp(this, j.id); refreshDurakNow() }
        if (j.price == null) act("Ücret yaz", Kit.Btn.SECONDARY) { askDurakPrice(j) { refreshDurakNow() } }
        act("Nakit alındı", Kit.Btn.SECONDARY) { durakFinish(j, Durak.Pay.CASH) }
        act("IBAN gönder", Kit.Btn.SECONDARY) {
            if (!Durak.ibanOk(prefs.durakIban)) {
                toast("Önce IBAN'ı gir (Ayarlar > Durak modu)"); settingsPage = P.DURAK; showTab(3)
            } else openWa(j.phone, Durak.ibanMessage(prefs.durakIban, prefs.durakIbanName, j.price))
        }
        act("IBAN'a attı", Kit.Btn.SECONDARY) { durakFinish(j, Durak.Pay.IBAN) }
        act("Adı gir", Kit.Btn.SECONDARY) { askDurakName(j.phone) { refreshDurakNow() } }
        act("İptal", Kit.Btn.DANGER) {
            AlertDialog.Builder(this).setTitle("İş iptal edilsin mi?").setMessage("${j.routeLabel}\nKazanca yazılmaz.")
                .setPositiveButton("İptal et") { _, _ -> DurakStore.cancel(this, j.id); refreshDurakNow() }
                .setNegativeButton("Vazgeç", null).show()
        }
        acts.chunked(2).forEach { row ->
            val r = Kit.hbox(this)
            row.forEachIndexed { i, (s, style, fn) ->
                r.addView(Kit.button(this, s, style) { fn() }, Kit.lp(0, Kit.WRAP, 1f).apply { if (i > 0) marginStart = dp(8) })
            }
            c.addView(r, Kit.lp().apply { topMargin = dp(8) })
        }
        return c
    }

    /** Ücreti yazılmamış iş: ücret (isteğe bağlı) yazılır, kâtibe onay WhatsApp'ta hazır yazıyla açılır (Gönder'e sürücü basar). */
    private fun durakTakeJob(j: Durak.Job) {
        val d = DurakStore.dispatchers(prefs).firstOrNull { it.phone == j.dispatcher || (j.dispatcher.isNotBlank() && (it.name == j.dispatcher || it.contact == j.dispatcher || Portfolio.pretty(it.phone) == j.dispatcher)) }
        val box = Kit.vbox(this).apply { setPadding(dp(20), dp(4), dp(20), 0) }
        val e = intField(j.price)
        box.addView(label("Ücret (₺) · boş kalabilir")); box.addView(e)
        AlertDialog.Builder(this).setTitle(j.routeLabel).setView(box)
            .setPositiveButton(if (d != null) "Kâtibe yaz" else "İşi al") { _, _ ->
                val price = flt(e.text.toString())?.toInt()?.takeIf { it > 0 }
                if (price != null) DurakStore.update(this, j.id) { it.copy(price = price) }
                if (d != null && openWa(d.phone, prefs.durakAckText)) DurakStore.update(this, j.id) { it.copy(acked = true, ackFailed = false) }
                else if (d == null) toast("Kâtip bulunamadı; onayı kendin yaz")
                Recorder.log(this, "DURAK", "İşi al (elle)" + if (price != null) " · ücret yazıldı" else "")
                durakRepost(j.id)
                refreshDurakNow()
            }.setNegativeButton("Vazgeç", null).show()
    }

    private fun askDurakPrice(j: Durak.Job, done: () -> Unit) {
        val box = Kit.vbox(this).apply { setPadding(dp(20), dp(4), dp(20), 0) }
        val e = intField(j.price)
        box.addView(label("Ücret (₺)")); box.addView(e)
        AlertDialog.Builder(this).setTitle(j.routeLabel).setView(box)
            .setPositiveButton("Kaydet") { _, _ ->
                val price = flt(e.text.toString())?.toInt()?.takeIf { it > 0 }
                if (price == null) { toast("Ücret yazılmadı"); return@setPositiveButton }
                DurakStore.update(this, j.id) { it.copy(price = price) }
                durakRepost(j.id)
                done()
            }.setNegativeButton("Vazgeç", null).show()
    }

    /** v0.9.87 durak modu: ücret / onay değişince açık işin telefon bildirimi güncellenir ("ücret yazılmamış" kalmasın). */
    private fun durakRepost(id: Long) {
        DurakStore.get(this, id)?.takeIf { it.open }?.let { DurakNotify.post(this, it) }
    }

    /** İşi bitirir (nakit / IBAN); ücret yoksa önce sorulur. Sonra özet gösterilir. */
    private fun durakFinish(j: Durak.Job, pay: Durak.Pay) {
        if (j.price == null) { askDurakPrice(j) { DurakStore.get(this, j.id)?.let { durakFinish(it, pay) } }; return }
        val done = DurakStore.finish(this, j.id, pay)
        refreshDurakNow()
        if (done != null) showDurakSummary(done)
    }

    /** Biten (ya da iptal edilen) işin özeti; bitmiş işte ödeme şekli düzeltilebilir. */
    private fun showDurakSummary(j: Durak.Job) {
        if (j.status == Durak.Status.CANCELLED) {
            AlertDialog.Builder(this).setTitle("İptal edilen iş")
                .setMessage("${j.routeLabel}\n${durakPassengerLabel(j.phone)}").setPositiveButton("Tamam", null).show()
            return
        }
        val lines = mutableListOf(
            "Ücret: " + (j.price?.let { money(it.toDouble()) } ?: "—"),
            "Alışa: ${km(j.pickupKm)}",
            "Yolculuk: ${km(j.tripKm)}",
            "Toplam: ${km(j.km)}",
            "Yakıt: ${lt(j.liters)} · ${money(j.fuelTl)}",
            "Net: ${money(j.net)}",
            "Ödeme: ${payName(j.pay)}",
        )
        if (!j.kmKnown) lines += "\nkm ölçülemedi (vardiya kapalıydı)"
        val b = AlertDialog.Builder(this).setTitle(j.routeLabel).setMessage(lines.joinToString("\n")).setPositiveButton("Tamam", null)
        if (j.status == Durak.Status.DONE) b.setNeutralButton("Ödemeyi düzelt") { _, _ -> durakFixPay(j) }
        b.show()
    }

    private fun durakFixPay(j: Durak.Job) {
        AlertDialog.Builder(this).setTitle("Ödeme nasıl alındı?")
            .setItems(arrayOf("Nakit", "IBAN")) { _, i ->
                val p = if (i == 0) Durak.Pay.CASH else Durak.Pay.IBAN
                DurakStore.setPay(this, j.id, p)
                toast("Ödeme: ${payName(p)}")
                refreshDurakNow()
            }.setNegativeButton("Vazgeç", null).show()
    }

    /** Haftalık durak ücreti: "Durak" gideri (iş gideri, neti düşürür). */
    private fun askDurakFee() {
        val box = Kit.vbox(this).apply { setPadding(dp(20), dp(4), dp(20), 0) }
        val e = intField(4500)
        box.addView(label("Tutar (₺)")); box.addView(e)
        AlertDialog.Builder(this).setTitle("Durak ücreti").setView(box)
            .setPositiveButton("Gider yaz") { _, _ ->
                val a = flt(e.text.toString())?.toDouble()
                if (a == null || a <= 0) { toast("Tutar yazılmadı"); return@setPositiveButton }
                Expenses.add(this, a, "Durak", "Haftalık durak ücreti", "elle")
                toast("Durak ücreti ${money(a)} gider yazıldı")
                refreshDurakNow()
            }.setNegativeButton("Vazgeç", null).show()
    }

    /** Yolcunun adı (mesajda hitap); rehbere kaydet açıksa ve izin varsa rehbere de yazılır. */
    private fun askDurakName(phone: String, done: () -> Unit) {
        val box = Kit.vbox(this).apply { setPadding(dp(20), dp(4), dp(20), 0) }
        val e = textField(DurakStore.nameOf(prefs, phone))
        box.addView(label("Adı (örn. Ahmet Bey) · mesajda böyle hitap edilir")); box.addView(e)
        AlertDialog.Builder(this).setTitle(Portfolio.pretty(phone)).setView(box)
            .setPositiveButton("Kaydet") { _, _ ->
                val name = e.text.toString().trim()
                if (name.isEmpty()) { toast("Ad yazılmadı"); return@setPositiveButton }
                var contact = ContactBook.nameOf(this, phone) ?: ""
                if (contact.isEmpty() && prefs.portfolioToContacts && ContactBook.canWrite(this)) {
                    when (val r = ContactBook.save(this, name, phone)) {
                        is ContactBook.Result.Saved -> contact = name
                        is ContactBook.Result.Exists -> contact = r.name
                        else -> {}
                    }
                }
                DurakStore.putName(prefs, Durak.Name(phone, name, contact))
                Recorder.log(this, "DURAK", "Yolcu adı girildi" + if (contact.isNotEmpty()) " (rehberde)" else "")
                toast("$name kaydedildi")
                done()
            }.setNegativeButton("Vazgeç", null).show()
    }

    /** Kâtip ekleme: ad + numara; rehberde kayıtlıysa rehberdeki adı da saklanır (WhatsApp başlığı o addır). */
    private fun askDispatcher(done: () -> Unit) {
        val box = Kit.vbox(this).apply { setPadding(dp(20), dp(4), dp(20), 0) }
        val nameE = textField(""); val phoneE = textField("", phone = true)
        box.addView(label("Kâtibin adı")); box.addView(nameE)
        box.addView(label("WhatsApp numarası")); box.addView(phoneE)
        AlertDialog.Builder(this).setTitle("Kâtip ekle").setView(box)
            .setPositiveButton("Ekle") { _, _ ->
                val p = Portfolio.normalize(phoneE.text.toString())
                if (p == null) { toast("Numara geçersiz, eklenmedi"); return@setPositiveButton }
                val contact = ContactBook.nameOf(this, p) ?: ""
                val name = nameE.text.toString().trim().ifBlank { contact }
                val list = Durak.putDispatcher(DurakStore.dispatchers(prefs), Durak.Dispatcher(p, name, contact))
                prefs.durakDispatchers = Durak.encodeDispatchers(list)
                Recorder.log(this, "DURAK", "Kâtip eklendi · toplam ${list.size}")
                toast(if (contact.isNotBlank()) "Kâtip eklendi · rehberde \"$contact\"" else "Kâtip eklendi")
                done()
            }.setNegativeButton("Vazgeç", null).show()
    }

    /** Portföy > Durak yolcuları: geçmiş, WhatsApp, Ara, Adı gir. */
    private fun durakPassengerMenu(p: Durak.Passenger) {
        val f = SimpleDateFormat("d MMM HH:mm", tr)
        val hist = Durak.history(DurakStore.jobs(this), p.phone).take(10).joinToString("\n") { j ->
            "${f.format(Date(j.id))} · ${j.routeLabel}" + (j.price?.let { " · ${money(it.toDouble())}" } ?: "")
        }
        AlertDialog.Builder(this).setTitle(p.name.ifBlank { Portfolio.pretty(p.phone) })
            .setMessage("${Portfolio.pretty(p.phone)}\n${p.trips} iş · toplam ${money(p.total.toDouble())}\n\n$hist")
            .setPositiveButton("WhatsApp'ta aç") { _, _ -> openWa(p.phone, "") }
            .setNegativeButton("Ara") { _, _ -> dial(p.phone) }
            .setNeutralButton("Adı gir") { _, _ -> askDurakName(p.phone) { showTab(tab) } }
            .show()
    }

    /** Ayarlar > Durak modu. */
    private fun pageDurak(col: LinearLayout) {
        col.addView(durakModeCard())

        col.addView(section("Kâtipler"))
        val ds = DurakStore.dispatchers(prefs)
        if (ds.isEmpty()) col.addView(Kit.empty(this, "Kâtip eklenmedi: kâtibin işleri tanınmaz."))
        else col.addView(Kit.group(this).apply {
            ds.forEachIndexed { k, d ->
                if (k > 0) addView(Kit.divider(this@MainActivity, 70f))
                val title = d.name.ifBlank { d.contact.ifBlank { Portfolio.pretty(d.phone) } }
                addView(Kit.row(this@MainActivity, Ico.Kind.CHAT, title,
                    Portfolio.pretty(d.phone) + (if (d.contact.isNotBlank() && d.contact != title) " · rehberde \"${d.contact}\"" else ""),
                    value = "Sil") {
                    AlertDialog.Builder(this@MainActivity).setMessage("$title kâtiplerden çıkarılsın mı?")
                        .setPositiveButton("Çıkar") { _, _ ->
                            prefs.durakDispatchers = Durak.encodeDispatchers(DurakStore.dispatchers(prefs).filter { it.phone != d.phone })
                            Recorder.log(this@MainActivity, "DURAK", "Kâtip çıkarıldı")
                            showTab(3)
                        }.setNegativeButton("Vazgeç", null).show()
                })
            }
        })
        col.addView(button("Kâtip ekle", if (ds.isEmpty()) blue else card) { askDispatcher { showTab(3) } })
        col.addView(tv("WhatsApp'ta kâtip numarasıyla görünüyorsa numara yeter. Rehberdeki adıyla görünüyorsa ad rehberden okunur; okunamazsa kâtibin adını rehberdekiyle aynı yaz.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })

        val preview = Kit.text(this, "", Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(dp(2), dp(8), dp(2), 0) }
        var firstText = prefs.durakFirstMsg
        fun updPreview() {
            preview.text = "Örnek: " + Durak.firstMessage(firstText.ifBlank { Durak.DEFAULT_FIRST }, "Ahmet Bey",
                prefs.durakStand.ifBlank { "Yıldız Taksi" }, prefs.durakDriver.ifBlank { "Ali" })
        }

        col.addView(section("Durak ve sen"))
        col.addView(label("Durağın adı (örn. Turkuaz Taksi)"))
        col.addView(textField(prefs.durakStand).also { e -> onText(e) { t -> prefs.durakStand = t; updPreview() } })
        col.addView(label("Adın (yolcuya giden mesajda)"))
        col.addView(textField(prefs.durakDriver).also { e -> onText(e) { t -> prefs.durakDriver = t; updPreview() } })

        col.addView(section("Kâtibe onay"))
        col.addView(sw("Ücretli işte kâtibe otomatik yaz", prefs.durakAutoAck) { prefs.durakAutoAck = it })
        col.addView(label("Kâtibe yazılan söz"))
        col.addView(textField(prefs.durakAckText).also { e -> onText(e) { t -> t.trim().takeIf { it.isNotEmpty() }?.let { prefs.durakAckText = it } } })
        col.addView(tv("Ücret yazılmamış işte kâtibe yazılmaz; kartta \"İşi al\" çıkar. Güvenli modda yazılmaz.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })

        // v0.9.88: gün başlayınca kâtibe GPS'ten bulunan yer + boşum (WhatsApp'tan, kendiliğinden)
        col.addView(section("Gün başında kâtibe boşum"))
        col.addView(sw("Gün başlayınca kâtibe boşum yaz", prefs.durakStartFree) { prefs.durakStartFree = it })
        val freePreview = Kit.text(this, "", Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(dp(2), dp(8), dp(2), 0) }
        fun updFree(t: String) { freePreview.text = "Örnek: " + Durak.freeMessage(t.ifBlank { Durak.DEFAULT_FREE }, "Ümraniye Çakmak") }
        col.addView(label("Kâtibe yazılan söz · {yer} GPS'ten bulunan yer"))
        col.addView(textField(prefs.durakFreeText).also { e -> onText(e) { t -> if (t.isNotBlank()) prefs.durakFreeText = t; updFree(t) } })
        col.addView(freePreview)
        updFree(prefs.durakFreeText)
        col.addView(tv("Gün başlayınca (ve Çalışma > Durak'taki \"Boşum bildir\" ile) konum bulunur, kâtibe WhatsApp'tan yazılır. " +
            "Konum bulunamazsa yazılmaz, bildirimle haber verilir. Açık durak işin varken ve güvenli modda gün başında yazılmaz.",
            13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })

        col.addView(section("Yolcuya ilk mesaj"))
        col.addView(tv("{hitap} yolcunun adı, {durakdan} durağın adı (\"Turkuaz Taksi'den\"), {ad} senin adın. Mesajı WhatsApp'ta Gönder'e sen basarsın.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(textField(prefs.durakFirstMsg).also { e -> onText(e) { t -> firstText = t; if (t.isNotBlank()) prefs.durakFirstMsg = t; updPreview() } })
        col.addView(preview)
        updPreview()

        col.addView(section("Boşa çıkma bildirimi"))
        col.addView(label("Varışa kaç dk kala bildirilsin (1–30)"))
        col.addView(intField(prefs.durakFreeMin)
            .also { e -> onText(e) { t -> t.trim().toIntOrNull()?.let { prefs.durakFreeMin = it } } })
        col.addView(tv("3. aşamada kullanılacak.", 12f, false, dim).apply { setPadding(0, dp(6), 0, 0) })

        col.addView(section("Ödeme (IBAN)"))
        val ibanNote = Kit.text(this, "", Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(dp(2), dp(6), dp(2), 0) }
        fun updIban(raw: String) {
            when {
                raw.isBlank() -> { ibanNote.text = "IBAN girilmedi: \"IBAN gönder\" çalışmaz."; ibanNote.setTextColor(Ui.MUTED) }
                Durak.ibanOk(raw) -> { ibanNote.text = "IBAN doğru."; ibanNote.setTextColor(Ui.SUCCESS) }
                else -> { ibanNote.text = "IBAN hatalı görünüyor (TR ile başlayan 26 hane), kontrol et."; ibanNote.setTextColor(Ui.WARNING) }
            }
        }
        col.addView(label("IBAN"))
        col.addView(textField(prefs.durakIban).also { e -> onText(e) { t -> prefs.durakIban = t; updIban(t) } })
        col.addView(ibanNote)
        updIban(prefs.durakIban)
        col.addView(label("Hesap sahibi (Ad Soyad)"))
        col.addView(textField(prefs.durakIbanName).also { e -> onText(e) { t -> prefs.durakIbanName = t } })

        col.addView(section("Araç"))
        col.addView(Kit.group(this).apply {
            addView(Kit.row(this@MainActivity, Ico.Kind.CAR, "Araç bilgisi", prefs.carInfo.ifBlank { "Girilmedi" }) {
                settingsPage = P.AI; showTab(3)
            })
        })
        col.addView(tv("Haftalık durak ücreti Giderler'de \"Durak\" olarak ya da Çalışma > Durak ekranından yazılır.", 13f, false, dim).apply { setPadding(0, dp(8), 0, 0) })
    }

    // ------------------------------------------------------------ güncelleme

    private fun checkUpdate(loud: Boolean) {
        Thread {
            val info = Updater.check(this)
            runOnUiThread {
                if (info != null) {
                    updateBtn.text = "Güncelleme var: v${info.name} · indir"
                    updateBtn.visibility = View.VISIBLE
                    // Açılışta bulunan sürüm de bir kez bildirilir (sürücü o an bakmıyorsa sonra hatırlasın)
                    if (!loud) UpdateWatch.onInfo(this, info)
                } else if (loud) toast("En son sürümü kullanıyorsun")
            }
        }.start()
    }

    private fun doUpdate() {
        // 18.12 kaydı: güncelleme yolcu araçtayken kuruldu, asistan yeniden başladı. İş / teklif sürerken kurulmaz;
        // "Yine de güncelle" kaldırıldı (13.12 16:35'te de iş kaydı böyle bozulmuştu).
        UpdateGuard.whyNow(this)?.let { why ->
            Recorder.log(this, "GÜNCELLEME", "Kurulum istendi ama ertelendi: $why")
            AlertDialog.Builder(this).setTitle("Güncelleme iş bitince")
                .setMessage("Kurulum asistanı kapatıp açar. " + UpdateGuard.notice(why))
                .setPositiveButton("Tamam", null).show()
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
                } else installOrWait(f)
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
            .setNeutralButton("Zaten kapalı, kur") { _, _ -> installOrWait(f) }
            .setNegativeButton("Sonra", null)
            .show()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.action == Updater.ACTION_INSTALL) installPendingUpdate()
        if (intent?.action == UpdateWatch.ACTION_SHOW) openUpdateSection()
        // v0.9.87 durak modu: uygulama açıkken durak bildirimine dokunuldu
        else tabExtra(intent)?.let { showTab(it) }
    }

    /** Yeni sürüm bildirimine dokunuldu: Güncelleme sayfası açılır, "Güncelleme var" düğmesi gösterilir. Kurulum sürücü dokununca. */
    private fun openUpdateSection() {
        UpdateWatch.cancel(this)
        settingsPage = P.ABOUT
        showTab(3)
        checkUpdate(true)
    }

    /** Kurulum ekranını açar; indirme sürerken iş / teklif başladıysa dosya bekler, iş bitince kurulur. */
    private fun installOrWait(f: File) {
        if (Updater.install(this, f)) updateBtn.text = "Kurulum açılıyor…"
        else {
            updateBtn.text = "İndirildi — iş bitince kurulacak"
            toast("Güncelleme indirildi. " + UpdateGuard.notice(UpdateGuard.whyNow(this) ?: "iş sürüyor"))
        }
    }

    private var updateWaitToastAt = 0L

    private fun installPendingUpdate() {
        val why = UpdateGuard.whyNow(this)
        if (why != null) {
            // onResume her dönüşte buraya gelir: söz en çok dakikada bir söylenir
            val now = System.currentTimeMillis()
            if (now - updateWaitToastAt > 60_000) { updateWaitToastAt = now; toast("Güncelleme hazır. " + UpdateGuard.notice(why)) }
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
                    // Yeni seçilen resim zemin olur ("Kendi resmin" kutusu seçili sayılır)
                    CoverTheme.choose(this, CoverTheme.PHOTO)
                    coverTheme?.refresh()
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
            Manifest.permission.SEND_SMS, Manifest.permission.WRITE_CONTACTS,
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
            it.write("Co-Pilot raporları bu klasöre, kayıt zip dosyaları Debug klasörüne yazılır.\n".toByteArray())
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
    private fun money(v: Double) = (if (v.roundToInt() < 0) "−₺" else "₺") + String.format(tr, "%,d", kotlin.math.abs(v.roundToInt()))
    private fun km(v: Double) = String.format(tr, "%.1f km", v)
    private fun lt(v: Double) = String.format(tr, "%.1f L", v)
    private fun hm(m: Long) = "${m / 60} sa ${m % 60} dk"
    private fun f1(v: Float) = String.format(tr, "%.1f", v)
    private fun f2(v: Float) = String.format(tr, "%.2f", v)

    private fun column() = Kit.vbox(this).apply {
        setPadding(dp(Ui.GUTTER.toInt()), dp(4), dp(Ui.GUTTER.toInt()), dp(28))
    }

    /**
     * Geçiş yardımcısı: eski çağrılar boyut verir, boyut en yakın yazı rolüne çevrilir.
     * Yeni yazılan kod doğrudan [Kit.text] ile rol verir.
     */
    private fun tv(s: String, size: Float, bold: Boolean = false, color: Int = fg) = Kit.text(this, s, when {
        size >= 30f -> Ui.Type.FIGURE_L
        size >= 22f -> Ui.Type.FIGURE_M
        size >= 17f -> if (bold) Ui.Type.FIGURE_S else Ui.Type.HEADING
        size >= 14f -> if (bold) Ui.Type.STRONG else Ui.Type.BODY
        else -> if (bold) Ui.Type.LABEL else Ui.Type.CAPTION
    }, color)

    /** Kart başlığı. Büyük harfle yazılmış eski başlıklar cümle düzenine çevrilir. */
    private fun cap(s: String) = Kit.text(this,
        if (s == s.uppercase(tr)) s.lowercase(tr).replaceFirstChar { it.titlecase(tr) } else s,
        Ui.Type.LABEL, Ui.MUTED).apply { setPadding(0, 0, 0, dp(8)) }

    private fun section(s: String) = Kit.section(this, s)
    private fun label(s: String) = Kit.text(this, s, Ui.Type.LABEL, Ui.MUTED).apply { setPadding(dp(2), dp(14), dp(2), dp(6)) }

    private fun cardBox() = Kit.card(this)

    /** [card] = ikincil düğme; başka her renk = sayfanın ana düğmesi (inci beyazı). */
    private fun tint(b: Button, color: Int) = Kit.style(b, if (color != card) Kit.Btn.PRIMARY else Kit.Btn.SECONDARY)

    private fun button(s: String, color: Int, onClick: () -> Unit) =
        Kit.button(this, s, if (color != card) Kit.Btn.PRIMARY else Kit.Btn.SECONDARY, onClick)

    private var modelBtn: View? = null

    /** Başlık + seçili değer; dokununca tek seçimli liste açılır. */
    private fun chooser(title: String, options: List<String>, get: () -> Int, set: (Int) -> Unit): View {
        val box = Kit.vbox(this).apply {
            background = Ui.pressable(this@MainActivity, Ui.SURFACE2, Ui.R_FIELD)
            setPadding(dp(16), dp(10), dp(16), dp(12))
            minimumHeight = dp(Ui.CONTROL.toInt())
            isClickable = true; isFocusable = true
            layoutParams = Kit.lp().apply { topMargin = dp(10) }
        }
        val valueTv = Kit.text(this, options.getOrNull(get()) ?: (if (title == "Model") prefs.geminiModel else options.first()), Ui.Type.STRONG)
        box.addView(Kit.text(this, title, Ui.Type.CAPTION, Ui.MUTED))
        valueTv.setPadding(0, dp(2), 0, 0)
        box.addView(valueTv)
        box.setOnClickListener {
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(options.toTypedArray(), get().coerceAtLeast(0)) { d, i ->
                    set(i); valueTv.text = options[i]; d.dismiss()
                }.setNegativeButton("Vazgeç", null).show()
        }
        return box
    }

    private fun styleSwitch(sw: Switch) = Kit.switch(sw)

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
        Kit.field(this)
    }
}
