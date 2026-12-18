package com.hakan.tagasistan

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * v0.9.85 "Enpara hesap defteri" ekranı ([Ledger]). Uygulama ekranıdır (perde değil): vurgu sabit mavi ([Ui.ACCENT]).
 * Üstte büyük bakiye ve "Bakiyeyi düzelt", altında bugünkü gelen / giden, bildirimdeki bakiye tutmuyorsa tek dokunuşluk
 * "Düzelt" uyarısı, hareket listesi ("otomatik" / "elle" rozeti, satırda kalemle düzelt / sil), altta "Hareket ekle".
 * Dolu parlak düğme yok; dokunma hedefleri 64dp.
 */
class LedgerScreen(private val act: Activity, private val onClose: () -> Unit) {
    private val tr = Locale("tr", "TR")
    private fun dp(v: Float) = Kit.dp(act, v)
    private val body = Kit.vbox(act)
    val view: View

    init {
        val root = FrameLayout(act).apply { setBackgroundColor(Ui.BG); isClickable = true }
        val col = Kit.vbox(act).apply { setPadding(dp(16f), dp(14f), dp(16f), 0) }
        // Üst çubuk: geri + başlık
        col.addView(Kit.hbox(act).apply {
            addView(ImageView(act).apply {
                setImageDrawable(Ico(Ico.Kind.BACK, Ui.FG, 2f))
                val p = dp(16f); setPadding(dp(20f), p, dp(20f), p)
                background = Ui.pressable(act, Color.TRANSPARENT, Ui.R_PILL)
                contentDescription = "Geri"
                setOnClickListener { onClose() }
            }, Kit.lp(dp(64f), dp(56f)))
            addView(Kit.text(act, "Enpara hesap defteri", Ui.Type.HEADING).apply { textSize = 19f; maxLines = 1 },
                Kit.lp(0, Kit.WRAP, 1f).apply { marginStart = dp(2f) })
        }, Kit.lp(Kit.MATCH, dp(56f)).apply { marginStart = -dp(12f) })
        col.addView(ScrollView(act).apply { addView(body); isVerticalScrollBarEnabled = false }, Kit.lp(Kit.MATCH, 0, 1f))
        // Alt düğme: koyu zemin, mavi kenar (dolu parlak düğme yok)
        col.addView(Kit.hbox(act).apply {
            gravity = Gravity.CENTER
            background = Ui.pressable(act, Ui.SURFACE, 20f, Ui.withAlpha(Ui.ACCENT, 153), strokeDp = 1.5f)
            isClickable = true; isFocusable = true
            contentDescription = "Hareket ekle"
            addView(ImageView(act).apply { setImageDrawable(Ico(Ico.Kind.PLUS, Ui.ACCENT, 2.4f)) }, Kit.lp(dp(22f), dp(22f)))
            addView(Kit.text(act, "Hareket ekle", Ui.Type.BUTTON, Ui.ACCENT).apply { textSize = 19f },
                Kit.lp(Kit.WRAP, Kit.WRAP).apply { marginStart = dp(10f) })
            setOnClickListener { askEntry(null) }
        }, Kit.lp(Kit.MATCH, dp(64f)).apply { topMargin = dp(8f); bottomMargin = dp(14f) })
        root.addView(col, FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH))
        view = root
        refresh()
    }

    /** Defteri okuyup ekranı yeniden çizer (yeni hareket geldiğinde de çağrılır). */
    fun refresh() {
        val s = Ledger.summary(act)
        render(s, Ledger.list(act), Reports.dayStart())
    }

    private fun sized(s: String, from: Int, sp: Float, color: Int) = SpannableString(s).apply {
        if (from in 0 until s.length) {
            setSpan(AbsoluteSizeSpan(sp.toInt(), true), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(color), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun render(s: Ledger.Summary, list: List<Ledger.Entry>, dayFrom: Long) {
        body.removeAllViews()
        val hm = SimpleDateFormat("HH:mm", tr)
        // Bakiye
        body.addView(Kit.text(act, when {
            s.balance == null -> "Bakiye girilmedi"
            s.lastNoticeAt > 0L -> "Bakiye · son bildirim " + stamp(s.lastNoticeAt, dayFrom)
            else -> "Bakiye · henüz bildirim yok"
        }, Ui.Type.CAPTION, Ui.MUTED))
        val big = s.balance?.let { money2(it) } ?: "₺—"
        body.addView(Kit.text(act, sized(big, big.indexOf(','), 28f, Ui.MUTED), Ui.Type.HERO).apply {
            textSize = 52f; maxLines = 1; letterSpacing = -0.01f
            contentDescription = "Bakiye " + (s.balance?.let { money2(it) } ?: "girilmedi")
        }, Kit.lp().apply { topMargin = dp(2f) })
        body.addView(Kit.hbox(act).apply {
            addView(Kit.vbox(act).apply {
                addView(Kit.text(act, "Bugün", Ui.Type.CAPTION, Ui.MUTED))
                addView(Kit.hbox(act).apply {
                    addView(Kit.text(act, "+" + money0(s.todayIn), Ui.Type.FIGURE_S, Color.rgb(0x9C, 0xD3, 0xB4)).apply { textSize = 16f })
                    addView(Kit.text(act, " · −" + money0(s.todayOut), Ui.Type.FIGURE_S, Ui.FG).apply { textSize = 16f })
                })
            }, Kit.lp(0, Kit.WRAP, 1f))
            addView(outline(Ico.Kind.PENCIL, if (s.balance == null) "Bakiyeyi yaz" else "Bakiyeyi düzelt") { askBase(s.balance) },
                Kit.lp(Kit.WRAP, dp(64f)).apply { marginStart = dp(10f) })
        }, Kit.lp().apply { topMargin = dp(6f) })
        if (s.balance == null) body.addView(Kit.text(act,
            "Hesap bakiyeni bir kez yaz; sonraki gelen ve giden hareketler Enpara bildirimlerinden kendiliğinden işlenir (vardiya kapalıyken de).",
            Ui.Type.CAPTION, Ui.MUTED), Kit.lp().apply { topMargin = dp(8f) })

        // Mutabakat uyarısı
        val r = s.recon
        if (r != null && (r.mismatch || r.diff == null)) body.addView(Kit.hbox(act).apply {
            background = Ui.shape(act, Ui.withAlpha(Ui.WARNING, 26), 20f, Ui.withAlpha(Ui.WARNING, 102))
            setPadding(dp(14f), dp(6f), dp(6f), dp(6f))
            addView(ImageView(act).apply { setImageDrawable(Ico(Ico.Kind.ALERT, Ui.WARNING, 2f)) }, Kit.lp(dp(22f), dp(22f)))
            val d = r.diff
            val amount = if (d != null) money2(abs(d)).removeSuffix(",00") else money2(r.noticeBal)
            val msg = if (d != null) "Bildirimdeki bakiye ile\n$amount fark var" else "Bildirimdeki bakiye\n$amount"
            addView(Kit.text(act, SpannableString(msg).apply {
                val i = msg.indexOf(amount)
                setSpan(AbsoluteSizeSpan(17, true), i, i + amount.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(Ui.WARNING), i, i + amount.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }, Ui.Type.BODY).apply { textSize = 14f; setLineSpacing(0f, 1.3f) },
                Kit.lp(0, Kit.WRAP, 1f).apply { marginStart = dp(10f); marginEnd = dp(10f) })
            addView(Kit.text(act, if (d != null) "Düzelt" else "Kullan", Ui.Type.BUTTON).apply {
                textSize = 16f; gravity = Gravity.CENTER
                setPadding(dp(20f), 0, dp(20f), 0)
                background = Ui.pressable(act, Ui.withAlpha(Ui.WARNING, 41), 16f, Ui.WARNING, strokeDp = 1.5f)
                isClickable = true; isFocusable = true
                setOnClickListener {
                    if (Ledger.reconcile(act)) toast("Bakiye bildirimdeki bakiyeye çekildi")
                    refresh()
                }
            }, Kit.lp(Kit.WRAP, dp(64f)))
        }, Kit.lp().apply { topMargin = dp(10f) })

        // Hareketler: bugün, sonra öncekiler
        val today = list.filter { it.t >= dayFrom }
        val older = list.filter { it.t < dayFrom }.take(OLDER_MAX)
        head("BUGÜNKÜ HAREKETLER", today.size)
        if (today.isEmpty()) body.addView(Kit.empty(act, "Bugün hareket yok."))
        today.forEachIndexed { i, e -> row(e, hm.format(Date(e.t)), last = i == today.lastIndex) }
        if (older.isNotEmpty()) {
            head("ÖNCEKİ HAREKETLER", older.size)
            val f = SimpleDateFormat("dd.MM HH:mm", tr)
            older.forEachIndexed { i, e -> row(e, f.format(Date(e.t)), last = i == older.lastIndex) }
        }
        body.addView(Kit.gap(act, 12f))
    }

    private fun stamp(t: Long, dayFrom: Long) =
        SimpleDateFormat(if (t >= dayFrom) "HH:mm" else "dd.MM HH:mm", tr).format(Date(t))

    private fun head(s: String, n: Int) = body.addView(Kit.hbox(act).apply {
        fun cap(x: String) = Kit.text(act, x, Ui.Type.CAPTION, Ui.MUTED).apply { typeface = Ui.TEXT_SEMIBOLD; letterSpacing = 0.08f }
        addView(cap(s), Kit.lp(0, Kit.WRAP, 1f))
        addView(cap(n.toString()))
    }, Kit.lp().apply { topMargin = dp(12f) })

    /** Koyu zeminli çerçeveli düğme (64dp): simge + yazı. */
    private fun outline(icon: Ico.Kind, label: String, onClick: () -> Unit) = Kit.hbox(act).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16f), 0, dp(16f), 0)
        background = Ui.pressable(act, Ui.SURFACE, 18f, Ui.SURFACE3, strokeDp = 1.5f)
        isClickable = true; isFocusable = true
        contentDescription = label
        addView(ImageView(act).apply { setImageDrawable(Ico(icon, Ui.FG, 1.9f)) }, Kit.lp(dp(19f), dp(19f)))
        addView(Kit.text(act, label, Ui.Type.BUTTON).apply { textSize = 15f; maxLines = 1 },
            Kit.lp(Kit.WRAP, Kit.WRAP).apply { marginStart = dp(8f) })
        setOnClickListener { onClick() }
    }

    private fun badge(s: String, manual: Boolean) = Kit.text(act, s, Ui.Type.CAPTION, if (manual) Ui.ACCENT else Ui.MUTED).apply {
        textSize = 12f; maxLines = 1
        setPadding(dp(7f), dp(1f), dp(7f), dp(1f))
        background = Ui.shape(act, Color.TRANSPARENT, 8f, if (manual) Ui.withAlpha(Ui.ACCENT, 128) else Ui.SURFACE3)
    }

    private fun row(e: Ledger.Entry, time: String, last: Boolean) {
        body.addView(Kit.hbox(act).apply {
            addView(ImageView(act).apply {
                setImageDrawable(Ico(if (e.incoming) Ico.Kind.MONEY_IN else Ico.Kind.MONEY_OUT, if (e.incoming) Ui.SUCCESS else Ui.MUTED, 2f))
                val p = dp(7f); setPadding(p, p, p, p)
                background = Ui.shape(act, Ui.SURFACE2, 12f)
            }, Kit.lp(dp(32f), dp(32f)))
            addView(Kit.vbox(act).apply {
                addView(Kit.text(act, e.note, Ui.Type.STRONG).apply { textSize = 15f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(Kit.hbox(act).apply {
                    addView(Kit.text(act, time, Ui.Type.CAPTION, Ui.MUTED))
                    addView(badge(if (e.auto) "otomatik" else "elle", !e.auto), Kit.lp(Kit.WRAP, Kit.WRAP).apply { marginStart = dp(6f) })
                    if (e.edited && e.auto) addView(badge("düzeltildi", true), Kit.lp(Kit.WRAP, Kit.WRAP).apply { marginStart = dp(6f) })
                })
            }, Kit.lp(0, Kit.WRAP, 1f).apply { marginStart = dp(8f) })
            addView(Kit.text(act, (if (e.incoming) "+" else "−") + money2(e.amount), Ui.Type.FIGURE_S, if (e.incoming) Ui.SUCCESS else Ui.FG).apply {
                maxLines = 1; gravity = Gravity.END; fontFeatureSettings = Ui.TABULAR
            }, Kit.lp(Kit.WRAP, Kit.WRAP).apply { marginStart = dp(8f) })
            addView(ImageView(act).apply {
                setImageDrawable(Ico(Ico.Kind.PENCIL, Ui.MUTED, 1.9f))
                setPadding(dp(14.5f), dp(22.5f), dp(14.5f), dp(22.5f))
                background = Ui.pressable(act, Color.TRANSPARENT, Ui.R_TILE)
                contentDescription = "Düzelt ya da sil"
                setOnClickListener { askEntry(e) }
            }, Kit.lp(dp(48f), dp(64f)).apply { marginEnd = -dp(12f) })
        }, Kit.lp(Kit.MATCH, dp(64f)))
        if (!last) body.addView(View(act).apply { setBackgroundColor(Ui.SURFACE2) }, Kit.lp(Kit.MATCH, dp(1f).coerceAtLeast(1)))
    }

    // ------------------------------------------------------------------ pencereler

    private fun numField(v: Double?) = EditText(act).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        if (v != null) setText(String.format(tr, "%.2f", v))
        Kit.field(this)
    }
    private fun label(s: String) = Kit.text(act, s, Ui.Type.LABEL, Ui.MUTED).apply { setPadding(dp(2f), dp(14f), dp(2f), dp(6f)) }
    private fun amountOf(e: EditText): Double? = BankParser.number(e.text.toString().replace("₺", "").replace(" ", ""))

    private fun askBase(current: Double?) {
        val box = Kit.vbox(act).apply { setPadding(dp(20f), dp(4f), dp(20f), 0) }
        box.addView(label("Şu anki hesap bakiyen (₺)"))
        val f = numField(current); box.addView(f)
        box.addView(Kit.text(act, "Bundan sonraki hareketler bu bakiyenin üstüne işlenir.", Ui.Type.CAPTION, Ui.MUTED)
            .apply { setPadding(dp(2f), dp(8f), dp(2f), 0) })
        AlertDialog.Builder(act).setTitle(if (current == null) "Bakiyeyi yaz" else "Bakiyeyi düzelt").setView(box)
            .setPositiveButton("Kaydet") { _, _ ->
                val v = amountOf(f)
                if (v == null) toast("Bakiye yazılmadı") else { Ledger.setBase(act, v); toast("Bakiye kaydedildi") }
                refresh()
            }
            .setNegativeButton("Vazgeç", null).show()
    }

    /** [e] null: yeni hareket; değilse düzelt / sil. */
    private fun askEntry(e: Ledger.Entry?) {
        var incoming = e?.incoming ?: false
        val box = Kit.vbox(act).apply { setPadding(dp(20f), dp(8f), dp(20f), 0) }
        val biz = Switch(act).apply {
            text = "İş gideri (günün netinden düşer)"; isChecked = false
            Kit.switch(this); visibility = if (e == null && !incoming) View.VISIBLE else View.GONE
        }
        box.addView(Kit.Segmented(act, listOf("Giden", "Gelen"), if (incoming) 1 else 0) { i ->
            incoming = i == 1
            biz.visibility = if (e == null && !incoming) View.VISIBLE else View.GONE
        })
        box.addView(label("Tutar (₺)"))
        val amt = numField(e?.amount); box.addView(amt)
        box.addView(label("Açıklama"))
        val note = EditText(act).apply { setText(e?.note ?: ""); maxLines = 1; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; Kit.field(this) }
        box.addView(note)
        box.addView(biz)
        if (e != null && (e.exp != 0L || e.inc != 0L)) box.addView(Kit.text(act,
            if (e.inc != 0L) "Bu hareket gelen para kaydına bağlı: düzeltince ya da silince o kayıt (ve varsa iş eşleşmesi) da düzelir."
            else "Bu hareket Giderler'deki satıra bağlı: düzeltince ya da silince o satır da düzelir.",
            Ui.Type.CAPTION, Ui.MUTED).apply { setPadding(dp(2f), dp(10f), dp(2f), 0) })
        val b = AlertDialog.Builder(act).setTitle(if (e == null) "Hareket ekle" else "Hareketi düzelt").setView(box)
            .setPositiveButton("Kaydet") { _, _ ->
                val v = amountOf(amt)
                when {
                    v == null || v <= 0.0 -> toast("Tutar yazılmadı")
                    e == null -> {
                        // 18.12 kaydı: açık farkı kapatan elle hareket bildirimin öncesine yazılır; sürücü bunu görsün
                        val at = System.currentTimeMillis()
                        val added = Ledger.addManual(act, incoming, v, note.text.toString(), biz.isChecked && !incoming, at)
                        toast(if (added != null && added.t < at) "Hareket eklendi · kaçan hareket olarak sayıldı" else "Hareket eklendi")
                    }
                    else -> { Ledger.edit(act, e.id, incoming, v, note.text.toString()); toast("Hareket düzeltildi") }
                }
                refresh()
            }
            .setNegativeButton("Vazgeç", null)
        if (e != null) b.setNeutralButton("Sil") { _, _ ->
            AlertDialog.Builder(act).setMessage("${(if (e.incoming) "+" else "−") + money2(e.amount)} · ${e.note}\n\nBu hareket defterden silinsin mi? Bakiye buna göre değişir.")
                .setPositiveButton("Sil") { _, _ -> Ledger.remove(act, e.id); toast("Silindi"); refresh() }
                .setNegativeButton("Vazgeç", null).show()
        }
        b.show()
    }

    private fun toast(s: String) = Toast.makeText(act, s, Toast.LENGTH_SHORT).show()
    private fun money2(v: Double) = (if (v < 0) "−₺" else "₺") + String.format(tr, "%,.2f", abs(v))
    private fun money0(v: Double) = "₺" + String.format(tr, "%,d", Math.round(abs(v)))

    companion object {
        /** Bugünden önceki hareketlerden listede gösterilen en çok satır. */
        const val OLDER_MAX = 40
    }
}
