package com.hakan.tagasistan

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * v0.9.85 "Gün sonu özeti" ekranı (taslak çerçeve 9a, model: [DayEnd], veri: [Finance.dayEnd]). Vardiya kapanınca
 * açılır; perde değil uygulama ekranıdır. Tek kart, tek büyük rakam (net) ve hedef halkası; iş, brüt, saatlik ortalama
 * net, çevrim içi süre ve Enpara bakiyesi sağa hizalı; saat saat iş neti çubukları; dipnot netten düşülenleri söyler.
 * Altta gün açıksa "Günü kapat", yanında Hesap ve Hafta.
 */
class DayEndScreen(
    private val act: Activity,
    private val onClose: () -> Unit,
    private val onEndDay: () -> Unit,
    private val onLedger: () -> Unit,
    private val onWeek: () -> Unit,
) {
    private fun dp(v: Float) = Kit.dp(act, v)
    private val soft = Ui.withAlpha(Color.WHITE, 209)      // %82 beyaz: ikincil yazı
    private val sub = Kit.text(act, "", Ui.Type.LABEL, soft)
    private val card = Kit.vbox(act)
    private val dock = Kit.vbox(act)
    val view: View
    var model: DayEnd.Model? = null; private set

    init {
        val root = FrameLayout(act).apply { setBackgroundColor(Ui.BG); isClickable = true }
        val col = Kit.vbox(act).apply { setPadding(dp(16f), dp(18f), dp(16f), 0) }
        col.addView(Kit.hbox(act).apply {
            addView(Kit.vbox(act).apply {
                addView(Kit.text(act, "Gün sonu özeti", Ui.Type.HEADING).apply { textSize = 21f })
                addView(sub, Kit.lp().apply { topMargin = dp(2f) })
            }, Kit.lp(0, Kit.WRAP, 1f))
            addView(ImageView(act).apply {
                setImageDrawable(Ico(Ico.Kind.CLOSE, Ui.FG, 2f))
                val p = dp(17f); setPadding(p, p, p, p)
                background = Ui.pressable(act, Ui.SURFACE2, Ui.R_FULL)
                contentDescription = "Kapat"
                setOnClickListener { onClose() }
            }, Kit.lp(dp(56f), dp(56f)))
        })
        card.apply {
            background = Ui.shape(act, Ui.withAlpha(Color.WHITE, 33), 24f)
            setPadding(dp(16f), dp(16f), dp(16f), dp(12f))
        }
        col.addView(ScrollView(act).apply {
            addView(Kit.vbox(act).apply { addView(card) }); isVerticalScrollBarEnabled = false
        }, Kit.lp(Kit.MATCH, 0, 1f).apply { topMargin = dp(12f) })
        col.addView(dock, Kit.lp().apply { topMargin = dp(8f); bottomMargin = dp(14f) })
        root.addView(col, FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH))
        view = root
        card.addView(Kit.text(act, "Hesaplanıyor…", Ui.Type.BODY, Ui.MUTED))
    }

    /** Veriyi arka planda okur, bitince çizer. */
    fun refresh() {
        Thread {
            val m = try { DayEnd.of(Finance.dayEnd(act.applicationContext)) } catch (e: Throwable) {
                try { Recorder.log(act, "RAPOR", "Gün sonu özeti hesaplanamadı: ${e.message ?: e.javaClass.simpleName}") } catch (_: Throwable) {}
                null
            }
            act.runOnUiThread { if (m != null) render(m) else { card.removeAllViews(); card.addView(Kit.text(act, "Özet hesaplanamadı", Ui.Type.BODY, Ui.MUTED)) } }
        }.start()
    }

    /** Değerdeki birimleri ("sa", "dk", "/sa") küçük ve soluk yazar. */
    private fun units(s: String): CharSequence = SpannableString(s).apply {
        Regex("""\s(/sa|sa|dk)\b""").findAll(s).forEach { m ->
            setSpan(AbsoluteSizeSpan(14, true), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(Ui.MUTED), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun render(m: DayEnd.Model) {
        model = m
        sub.text = m.sub
        card.removeAllViews()
        val good = Color.rgb(0xC9, 0xEB, 0xD8)
        // Üst: net + halka
        card.addView(Kit.hbox(act).apply {
            addView(Kit.vbox(act).apply {
                addView(Kit.text(act, m.netLabel, Ui.Type.LABEL, soft))
                addView(Kit.text(act, m.net, Ui.Type.HERO, if (m.netBad) Ui.DANGER else Ui.FG).apply {
                    maxLines = 1; letterSpacing = -0.01f
                    setAutoSizeTextTypeUniformWithConfiguration(30, 60, 1, TypedValue.COMPLEX_UNIT_SP)
                    contentDescription = "${m.netLabel} ${m.net}"
                }, Kit.lp(Kit.MATCH, dp(66f)).apply { topMargin = dp(4f) })
                addView(Kit.text(act, m.targetLine, Ui.Type.CAPTION, if (m.targetMet) good else soft), Kit.lp().apply { topMargin = dp(6f) })
            }, Kit.lp(0, Kit.WRAP, 1f))
            addView(FrameLayout(act).apply {
                // Halka yalnız hedef dolunca yeşil; dolmadıysa nötr beyaz
                addView(Charts.Ring(act, 84f, 7.7f).apply { set(m.progress, if (m.targetMet) Ui.SUCCESS else Ui.FG) },
                    FrameLayout.LayoutParams(Kit.WRAP, Kit.WRAP, Gravity.CENTER))
                addView(Kit.text(act, m.pct, Ui.Type.FIGURE_S).apply { textSize = if (m.pct.length > 4) 17f else 20f; typeface = Ui.Type.TITLE.face },
                    FrameLayout.LayoutParams(Kit.WRAP, Kit.WRAP, Gravity.CENTER))
                contentDescription = if (m.pct == "—") "Hedef yok" else "Hedefin ${m.pct.removePrefix("%")} yüzdesi"
            }, Kit.lp(dp(84f), dp(84f)).apply { marginStart = dp(12f) })
        })
        // Satırlar
        m.rows.forEachIndexed { i, (label, value) ->
            card.addView(View(act).apply { setBackgroundColor(Ui.withAlpha(Color.WHITE, 31)) },
                Kit.lp(Kit.MATCH, dp(1f)).apply { if (i == 0) topMargin = dp(12f) })
            card.addView(Kit.hbox(act).apply {
                addView(Kit.text(act, label, Ui.Type.BODY, soft).apply { textSize = 14.5f }, Kit.lp(0, Kit.WRAP, 1f))
                addView(Kit.text(act, units(value), Ui.Type.FIGURE_M, if (value == "—" || value == "girilmedi") Ui.MUTED else Ui.FG).apply {
                    textSize = if (value == "girilmedi") 16f else 23f; maxLines = 1
                })
                contentDescription = "$label: $value"
            }, Kit.lp(Kit.MATCH, dp(39f)))
        }
        // Saat saat çubuklar
        card.addView(Bars(act, m.bars, m.peak), Kit.lp(Kit.MATCH, dp(40f)).apply { topMargin = dp(12f) })
        card.addView(Kit.hbox(act).apply {
            addView(Kit.text(act, m.axisFrom, Ui.Type.NAV, Ui.MUTED))
            addView(Kit.text(act, m.axisMid, Ui.Type.NAV, Ui.MUTED).apply { gravity = Gravity.CENTER; maxLines = 1 }, Kit.lp(0, Kit.WRAP, 1f))
            addView(Kit.text(act, m.axisTo, Ui.Type.NAV, Ui.MUTED))
        }, Kit.lp().apply { topMargin = dp(4f) })
        card.addView(Kit.text(act, m.foot, Ui.Type.CAPTION, Ui.withAlpha(Color.WHITE, 184)).apply { gravity = Gravity.CENTER },
            Kit.lp().apply { topMargin = dp(10f) })

        // Alt düğmeler
        dock.removeAllViews()
        val canEnd = m.open && !m.shiftOn
        dock.addView(Kit.text(act, if (canEnd) "Günü kapat" else "Tamam", Ui.Type.BUTTON, if (canEnd) Ui.ON_PRIMARY else Ui.FG).apply {
            textSize = 19f; gravity = Gravity.CENTER
            background = if (canEnd) Ui.pressable(act, Ui.SUCCESS, 20f) else Ui.pressable(act, Ui.SURFACE, 20f, Ui.SURFACE3, strokeDp = 1.5f)
            isClickable = true; isFocusable = true
            setOnClickListener { if (canEnd) onEndDay() else onClose() }
        }, Kit.lp(Kit.MATCH, dp(64f)))
        dock.addView(Kit.hbox(act).apply {
            gravity = Gravity.CENTER
            addView(round(Ico.Kind.FILE, "Hesap") { onLedger() })
            addView(round(Ico.Kind.CHART, "Hafta") { onWeek() }, Kit.lp(Kit.WRAP, Kit.WRAP).apply { marginStart = dp(28f) })
        }, Kit.lp().apply { topMargin = dp(10f) })
    }

    /** 52dp yuvarlak düğme, altında adı; dokunma alanı 64dp genişlik. */
    private fun round(icon: Ico.Kind, label: String, onTap: () -> Unit): View = Kit.vbox(act).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        minimumWidth = dp(64f)
        addView(ImageView(act).apply {
            setImageDrawable(Ico(icon, Ui.FG, 2f))
            val p = dp(15f); setPadding(p, p, p, p)
            background = Ui.shape(act, Ui.SURFACE2, Ui.R_FULL, Ui.SURFACE3)
        }, Kit.lp(dp(52f), dp(52f)))
        addView(Kit.text(act, label, Ui.Type.NAV, soft).apply { gravity = Gravity.CENTER }, Kit.lp(Kit.WRAP, Kit.WRAP).apply { topMargin = dp(4f) })
        background = Ui.pressable(act, Color.TRANSPARENT, 16f)
        isClickable = true; isFocusable = true
        contentDescription = label
        setOnClickListener { onTap() }
    }

    /** Saat saat iş neti: eşit genişlikte çubuklar, en iyi saat vurgulu. */
    private class Bars(ctx: android.content.Context, private val bars: List<Float>, private val peak: Int) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            if (bars.isEmpty()) return
            val gap = Ui.dp(context, 5f); val rad = Ui.dp(context, 3f); val floor = Ui.dp(context, 2f)
            val w = (width - gap * (bars.size - 1)) / bars.size
            bars.forEachIndexed { i, v ->
                val h = maxOf(floor, height * v)
                val x = i * (w + gap)
                p.color = when { i == peak -> Ui.ACCENT; v <= 0f -> Ui.withAlpha(Color.WHITE, 46); else -> Ui.withAlpha(Color.WHITE, 102) }
                r.set(x, height - h, x + w, height.toFloat())
                c.drawRoundRect(r, rad, rad, p)
            }
        }
    }
}
