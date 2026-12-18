package com.hakan.tagasistan

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/**
 * v0.9.85 "Sağlık" ekranı (taslak çerçeve 9b, model: [Health]). Uygulama ekranıdır: vurgu sabit mavi ([Ui.ACCENT]).
 * Üstte sorun sayısı; sorunlu satırlar en üstte kırmızı çarpı ve 64dp çerçeveli düğmeyle, sağlam olanlar yeşil onayla.
 * Durum renk + ikon + yazıyla okunur. Her satır ilgili sistem ayarını açar; altta "Yeniden denetle".
 */
class HealthScreen(private val act: Activity, private val onClose: () -> Unit) {
    private fun dp(v: Float) = Kit.dp(act, v)
    private val body = Kit.vbox(act)
    val view: View
    /** Son denetimin sonucu (testler ve ana ekran uyarısı için). */
    var items: List<Health.Item> = emptyList(); private set

    init {
        val root = FrameLayout(act).apply { setBackgroundColor(Ui.BG); isClickable = true }
        val col = Kit.vbox(act).apply { setPadding(dp(16f), dp(14f), dp(16f), 0) }
        col.addView(Kit.hbox(act).apply {
            addView(ImageView(act).apply {
                setImageDrawable(Ico(Ico.Kind.BACK, Ui.FG, 2f))
                val p = dp(16f); setPadding(dp(20f), p, dp(20f), p)
                background = Ui.pressable(act, Color.TRANSPARENT, Ui.R_PILL)
                contentDescription = "Geri"
                setOnClickListener { onClose() }
            }, Kit.lp(dp(64f), dp(56f)))
            addView(Kit.text(act, "Sağlık", Ui.Type.HEADING).apply { textSize = 19f; maxLines = 1 },
                Kit.lp(0, Kit.WRAP, 1f).apply { marginStart = dp(2f) })
        }, Kit.lp(Kit.MATCH, dp(56f)).apply { marginStart = -dp(12f) })
        col.addView(ScrollView(act).apply { addView(body); isVerticalScrollBarEnabled = false }, Kit.lp(Kit.MATCH, 0, 1f))
        col.addView(Kit.hbox(act).apply {
            gravity = Gravity.CENTER
            background = Ui.pressable(act, Ui.SURFACE, 20f, Ui.SURFACE3, strokeDp = 1.5f)
            isClickable = true; isFocusable = true
            contentDescription = "Yeniden denetle"
            addView(ImageView(act).apply { setImageDrawable(Ico(Ico.Kind.RETRY, Ui.FG, 2.1f)) }, Kit.lp(dp(22f), dp(22f)))
            addView(Kit.text(act, "Yeniden denetle", Ui.Type.BUTTON).apply { textSize = 19f },
                Kit.lp(Kit.WRAP, Kit.WRAP).apply { marginStart = dp(10f) })
            setOnClickListener {
                refresh()
                val n = Health.problems(items)
                Recorder.log(act, "SAĞLIK", "Yeniden denetlendi: " + if (n == 0) "sorun yok" else "$n sorun (" +
                    items.filter { it.state == Health.State.BAD }.joinToString(", ") { it.title } + ")")
                Toast.makeText(act, if (n == 0) "Sorun yok" else "$n sorun var", Toast.LENGTH_SHORT).show()
            }
        }, Kit.lp(Kit.MATCH, dp(64f)).apply { topMargin = dp(8f); bottomMargin = dp(14f) })
        root.addView(col, FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH))
        view = root
        refresh()
    }

    /** Cihazı yeniden okur ve çizer (ayardan dönünce de çağrılır). */
    fun refresh() = render(Health.items(Health.read(act)))

    fun render(list: List<Health.Item>) {
        items = list
        body.removeAllViews()
        val n = Health.problems(list)
        val (head, tail) = Health.headline(list)
        // Özet kutusu
        body.addView(Kit.hbox(act).apply {
            background = Ui.shape(act, Ui.SURFACE, 22f, Ui.SURFACE2)
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            if (n > 0) addView(Kit.text(act, n.toString(), Ui.Type.HERO, Ui.DANGER).apply { textSize = 46f })
            else addView(ImageView(act).apply { setImageDrawable(Ico(Ico.Kind.CHECK, Ui.SUCCESS, 2.4f)) }, Kit.lp(dp(40f), dp(40f)))
            addView(Kit.vbox(act).apply {
                addView(Kit.text(act, head, Ui.Type.HEADING))
                addView(Kit.text(act, tail, Ui.Type.BODY, Ui.MUTED).apply { textSize = 14f; setLineSpacing(0f, 1.35f) })
            }, Kit.lp(0, Kit.WRAP, 1f).apply { marginStart = dp(14f) })
            contentDescription = if (n > 0) "$n $head. $tail" else "$head. $tail"
        }, Kit.lp().apply { topMargin = dp(8f); bottomMargin = dp(8f) })

        val own = list.filter { !it.marti }
        own.forEachIndexed { i, it -> body.addView(row(it, last = i == own.lastIndex)) }
        val marti = list.filter { it.marti }
        if (marti.isNotEmpty()) {
            body.addView(Kit.section(act, "Martı · bilgi"))
            body.addView(Kit.text(act,
                "Başka uygulamanın izinleri buradan okunamaz. Martı arkadayken teklif kaçıyorsa bu ikisini elle denetle.",
                Ui.Type.CAPTION, Ui.MUTED), Kit.lp().apply { bottomMargin = dp(4f) })
            marti.forEachIndexed { i, it -> body.addView(row(it, last = i == marti.lastIndex)) }
        }
        body.addView(Kit.gap(act, 12f))
    }

    private fun row(it: Health.Item, last: Boolean): View = Kit.vbox(act).apply {
        val tone = when (it.state) { Health.State.OK -> Ui.SUCCESS; Health.State.BAD -> Ui.DANGER; Health.State.INFO -> Ui.WARNING }
        val word = when (it.state) { Health.State.OK -> "tamam"; Health.State.BAD -> "sorun"; Health.State.INFO -> "bilgi" }
        addView(Kit.hbox(act).apply {
            minimumHeight = dp(72f)
            setPadding(0, dp(4f), 0, dp(4f))
            // Durum: renk + ikon
            addView(ImageView(act).apply {
                setImageDrawable(Ico(when (it.state) {
                    Health.State.OK -> Ico.Kind.CHECK; Health.State.BAD -> Ico.Kind.CLOSE; Health.State.INFO -> Ico.Kind.INFO
                }, tone, 2.6f))
                val p = dp(7.5f); setPadding(p, p, p, p)
                background = Ui.shape(act, Ui.withAlpha(tone, if (it.state == Health.State.BAD) 46 else 41), Ui.R_FULL)
            }, Kit.lp(dp(32f), dp(32f)))
            addView(Kit.vbox(act).apply {
                addView(Kit.text(act, it.title, Ui.Type.STRONG))
                addView(Kit.text(act, it.detail, Ui.Type.CAPTION,
                    if (it.state == Health.State.BAD) Color.rgb(0xE8, 0xA3, 0xA3) else Ui.MUTED).apply { setLineSpacing(0f, 1.3f) })
            }, Kit.lp(0, Kit.WRAP, 1f).apply { marginStart = dp(12f); marginEnd = dp(12f) })
            if (it.state == Health.State.BAD && it.action != null) addView(Kit.text(act, it.action, Ui.Type.BUTTON, Ui.ACCENT).apply {
                textSize = 16f; gravity = Gravity.CENTER; minWidth = dp(84f)
                setPadding(dp(14f), 0, dp(14f), 0)
                background = Ui.shape(act, Ui.withAlpha(Ui.ACCENT, 31), 18f, Ui.withAlpha(Ui.ACCENT, 153), 1.5f)
            }, Kit.lp(Kit.WRAP, dp(64f)))
            else addView(ImageView(act).apply { setImageDrawable(Ico(Ico.Kind.CHEVRON, Ui.FAINT, 2f)) }, Kit.lp(dp(20f), dp(20f)))
            background = Ui.pressable(act, Color.TRANSPARENT, 12f)
            isClickable = true; isFocusable = true
            contentDescription = "${it.title}, $word: ${it.detail}" + (it.action?.let { a -> ". $a" } ?: "")
            setOnClickListener { _ ->
                Recorder.log(act, "SAĞLIK", "Ayar açılıyor: ${it.title}")
                if (!Health.open(act, it.key)) Toast.makeText(act, "Ayar açılamadı", Toast.LENGTH_SHORT).show()
                else Health.hint(it.key)?.let { h -> Toast.makeText(act, h, Toast.LENGTH_LONG).show() }
            }
        })
        if (!last) addView(View(act).apply { setBackgroundColor(Ui.SURFACE2) }, Kit.lp(Kit.MATCH, dp(1f)))
    }
}
