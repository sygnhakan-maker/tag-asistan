package com.hakan.tagasistan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v0.9.85 perdenin üstünde açılan katman (iki görünümde de aynı): mesaj paneli, QR kartı ve vazgeçme şeridi.
 *  - Mesaj paneli alttan açılır; perde arkada kararır, saat ve halka görünür kalır. Yolcu solda, sürücü / asistan sağda;
 *    asistanın kendi gönderdiği "otomatik" rozetli. Dört hazır yanıt 56 dp, altında yazı alanı ve Gönder.
 *    Gizli modda başlık "Mesajlar", ad yerine baş harf, otomatik mesaj tek satır özet (dokununca tam metin).
 *  - QR kartı: beyaz zeminli okunur kare, altında kısa açıklama; açıkken ekran parlaklığı en yükseğe alınır.
 *  - Vazgeçme şeridi: geri alınması zahmetli eylemden önce 1,5 sn; ekrana dokunmak vazgeçer.
 * Perde penceresi normalde odak almaz; yalnız yazı alanına dokununca klavye için odak ister ([onWindow]).
 */
class CoverSheet(
    private val ctx: Context,
    private val g: CoverGlass,
    private val hidden: () -> Boolean,
    /** Pencere isteği: klavye için odak ve QR için en yüksek parlaklık. */
    private val onWindow: (focus: Boolean, bright: Boolean) -> Unit,
) {
    enum class Mode { NONE, MSG, QR, CONFIRM }

    companion object {
        /** Panelin üstünde açık kalan perde (dp): saat ve halka görünür kalır. */
        const val PEEK_DP = 160
        const val CONFIRM_MS = 1500L
        private const val TAP_GAP_MS = 800L
    }

    private val h = Handler(Looper.getMainLooper())
    private val tr = Locale("tr", "TR")
    private val timeFmt = SimpleDateFormat("HH:mm", tr)
    private fun dp(v: Int) = g.dp(v)
    private fun dpf(v: Float) = g.dpf(v)
    private fun tv(type: Ui.Type, color: Int = Ui.FG) = g.tv(type, color)
    private val W = LinearLayout.LayoutParams.WRAP_CONTENT
    private val M = LinearLayout.LayoutParams.MATCH_PARENT
    private val MUTED = CoverTheme.SECOND
    private val ACC2: Int get() = CoverTheme.accent2
    private val SOFT_RED = Color.rgb(0xE8, 0xA3, 0xA3)

    var mode = Mode.NONE
        private set
    val isOpen: Boolean get() = mode != Mode.NONE

    private var topPx = 0; private var bottomPx = 0; private var sidePx = 0; private var imePx = 0

    private fun haptic(v: View) = try {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY,
            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING)
    } catch (_: Throwable) { false }

    /** Panel zemini opak: arkadaki perde yazıları balonların içinden görünmez. */
    private fun panelBg(topOnly: Boolean) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.rgb(24, 26, 33), Color.rgb(13, 14, 18))).apply {
        val r = dpf(28f)
        cornerRadii = if (topOnly) floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) else FloatArray(8) { r }
        setStroke(dp(1), Color.argb(46, 255, 255, 255))
    }

    // ------------------------------------------------------------ mesaj paneli

    private var talk: CoverChat.Talk? = null
    private var talkSig = ""
    /** Panel açıldığı andaki "okundu" sınırı: sonrası "YENİ" ayracının altında kalır. */
    private var newFrom = 0L
    private val expanded = HashSet<Long>()
    private var lastSendAt = 0L

    private fun avatarBg() = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(Ui.withAlpha(CoverTheme.accent, 51)); setStroke(dp(1), Ui.withAlpha(CoverTheme.accent, 102))
    }
    private val avatar = tv(Ui.Type.HEADING, ACC2).apply { gravity = Gravity.CENTER; background = avatarBg() }
    private val titleTv = tv(Ui.Type.HEADING).apply { textSize = 18f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val subTv = tv(Ui.Type.CAPTION, MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val callBtn = g.topBtn(Ico.Kind.PHONE, "Yolcuyu ara") { v ->
        val t = talk ?: return@topBtn
        val call = t.call ?: return@topBtn
        haptic(v)
        Recorder.log(ctx, "PERDE", "Mesaj paneli: Ara")
        close("Ara")
        call()
    }
    private val closeBtn = g.topBtn(Ico.Kind.CLOSE, "Mesajları kapat") { close("Kapat") }

    private var dragY = 0f
    private val header = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(titleTv); addView(subTv, g.lp(top = 1))
        }, LinearLayout.LayoutParams(0, W, 1f).apply { marginStart = dp(12); marginEnd = dp(4) })
        addView(callBtn, LinearLayout.LayoutParams(dp(CoverGlass.TOP_TOUCH), dp(CoverGlass.TOP_TOUCH)))
        addView(closeBtn, LinearLayout.LayoutParams(dp(CoverGlass.TOP_TOUCH), dp(CoverGlass.TOP_TOUCH)).apply { marginEnd = -dp(CoverGlass.TOP_OUT) })
        // Başlıktan aşağı çekince kapanır
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> dragY = e.rawY
                MotionEvent.ACTION_UP -> if (e.rawY - dragY > dp(48)) close("aşağı çekildi")
            }
            true
        }
    }

    private val chatCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
    private val chatScroll = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false; isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER
        addView(chatCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun quickBtn(q: CoverChat.Quick) = TextView(ctx).apply {
        Ui.style(this, Ui.Type.BUTTON, Ui.FG)
        text = q.text; textSize = 15f; gravity = Gravity.CENTER; maxLines = 2
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = g.face(18f)
        isClickable = true
        contentDescription = "Hazır yanıt: ${q.text}"
        setOnClickListener { v -> haptic(v); submit(q.text, q.chip, "hazır yanıt") }
    }
    private val quickBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        CoverChat.QUICK.chunked(2).forEachIndexed { i, pair ->
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                pair.forEachIndexed { j, q ->
                    addView(quickBtn(q), LinearLayout.LayoutParams(0, M, 1f).apply { if (j > 0) marginStart = dp(8) })
                }
            }, g.lp(h = dp(56), top = if (i == 0) 0 else 8))
        }
    }

    private val input = EditText(ctx).apply {
        Ui.style(this, Ui.Type.BODY, Ui.FG)
        textSize = 16f
        hint = "Mesaj yaz…"; setHintTextColor(Color.argb(150, 255, 255, 255))
        setSingleLine(true); maxLines = 1
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        filters = arrayOf(android.text.InputFilter.LengthFilter(CoverChat.MAX_LEN))
        background = GradientDrawable().apply { setColor(Color.argb(77, 0, 0, 0)); cornerRadius = dpf(28f); setStroke(dp(1), Color.argb(41, 255, 255, 255)) }
        setPadding(dp(18), 0, dp(18), 0)
        gravity = Gravity.CENTER_VERTICAL
        // 18.12 kaydı (inceleme): contentDescription yazılan metnin yerine okunuyordu (TalkBack hep "Mesaj yaz" diyordu);
        // etiket ipucundan ([hint]) gelir, yazılan metin okunur
        // Perde penceresi odak almaz: yazı alanına dokununca klavye için odak istenir
        setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP && !typing) { v.performClick(); startTyping() }
            false
        }
        setOnEditorActionListener { v, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) { submit(text.toString(), null, "yazıldı"); haptic(v); true } else false
        }
    }
    private val sendIcon = ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.SEND, ACC2, 2.2f)) }
    private val sendBtn = FrameLayout(ctx).apply {
        background = g.face(Ui.R_FULL, CoverTheme.accent)
        addView(sendIcon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        isClickable = true
        contentDescription = "Gönder"
        setOnClickListener { v -> haptic(v); submit(input.text.toString(), null, "yazıldı") }
    }
    private val writeRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(input, LinearLayout.LayoutParams(0, dp(56), 1f))
        addView(sendBtn, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginStart = dp(10) })
    }

    private val msgSheet = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = panelBg(true)
        isClickable = true   // panele dokunuş arkadaki karartmaya (kapat) gitmesin
        visibility = View.GONE
        addView(View(ctx).apply { background = GradientDrawable().apply { setColor(Color.argb(77, 255, 255, 255)); cornerRadius = dpf(2f) } },
            LinearLayout.LayoutParams(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(2) })
        addView(header, g.lp())
        addView(View(ctx).apply { setBackgroundColor(Color.argb(26, 255, 255, 255)) }, g.lp(h = dp(1)))
        addView(chatScroll, LinearLayout.LayoutParams(M, 0, 1f))
        addView(quickBox, g.lp(top = 10))
        addView(writeRow, g.lp(top = 10))
    }

    private var typing = false
    private fun imm() = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

    private fun startTyping() {
        typing = true
        onWindow(true, false)
        Recorder.log(ctx, "PERDE", "Mesaj paneli: yazı alanı açıldı (klavye için odak istendi)")
        input.isFocusableInTouchMode = true
        input.post {
            input.requestFocus()
            try { imm()?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) } catch (_: Throwable) {}
            layoutSheet()
        }
        // Pencere odağı hemen gelmeyebilir: klavye açılmadıysa bir kez daha istenir
        input.postDelayed({
            if (typing) try { input.requestFocus(); imm()?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) } catch (_: Throwable) {}
        }, 300)
    }

    private fun stopTyping() {
        if (!typing) return
        typing = false
        try { imm()?.hideSoftInputFromWindow(input.windowToken, 0) } catch (_: Throwable) {}
        input.clearFocus()
        onWindow(false, mode == Mode.QR)
        imePx = 0
        layoutSheet()
    }

    private fun submit(raw: String, chip: String?, how: String) {
        val t = talk ?: return
        val text = CoverChat.clean(raw) ?: return
        val now = System.currentTimeMillis()
        if (now - lastSendAt < TAP_GAP_MS) return
        lastSendAt = now
        if (chip == null || how == "yazıldı") input.setText("")
        // Klavye kapanır, pencere odağı bırakır: asistan mesajı arkadaki Martı'ya yazarken perde araya girmesin
        stopTyping()
        Recorder.log(ctx, "PERDE", "Mesaj paneli: gönder ($how, ${text.length} harf)")
        t.send(text, chip)
    }

    private fun bubble(m: CoverChat.Msg, hide: Boolean): View {
        val mine = m.from != CoverChat.From.PASSENGER
        val failed = m.status == CoverChat.Status.FAILED
        val open = m.id in expanded
        val masked = hide && m.from == CoverChat.From.AUTO && !open
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val r = dpf(18f); val s = dpf(6f)
            background = GradientDrawable().apply {
                if (mine) { setColor(Ui.withAlpha(if (failed) Ui.DANGER else CoverTheme.accent, if (failed) 36 else 51)); setStroke(dp(1), Ui.withAlpha(if (failed) Ui.DANGER else CoverTheme.accent, 87)) }
                else { setColor(Color.argb(31, 255, 255, 255)); setStroke(dp(1), Color.argb(18, 255, 255, 255)) }
                cornerRadii = if (mine) floatArrayOf(r, r, r, r, s, s, r, r) else floatArrayOf(r, r, r, r, r, r, s, s)
            }
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }
        val maxW = (ctx.resources.displayMetrics.widthPixels * 0.8f).toInt() - dp(24)
        box.addView(tv(Ui.Type.BODY, if (masked) Color.argb(209, 255, 255, 255) else Ui.FG).apply {
            text = CoverChat.shownText(m, hide, open)
            textSize = if (masked) 14f else 16f; typeface = Ui.TEXT_MEDIUM
            maxWidth = maxW
            if (masked) { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        })
        val foot = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or (if (mine) Gravity.END else Gravity.START) }
        if (m.from == CoverChat.From.AUTO) foot.addView(tv(Ui.Type.NAV, Color.argb(209, 255, 255, 255)).apply {
            text = "otomatik"; setPadding(dp(6), dp(1), dp(6), dp(1))
            background = GradientDrawable().apply { setColor(0); cornerRadius = dpf(8f); setStroke(dp(1), Color.argb(77, 255, 255, 255)) }
        }, LinearLayout.LayoutParams(W, W).apply { marginEnd = dp(6) })
        val st = CoverChat.statusText(m)
        foot.addView(tv(Ui.Type.NAV, if (failed) SOFT_RED else MUTED).apply {
            text = st.ifBlank { timeFmt.format(Date(m.at)) }; maxLines = 1
            if (failed) typeface = Ui.TEXT_SEMIBOLD
        })
        if (mine && m.status == CoverChat.Status.SENT) foot.addView(ImageView(ctx).apply { setImageDrawable(Ico(Ico.Kind.CHECK, MUTED, 2.6f)) },
            LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginStart = dp(6) })
        box.addView(foot, g.lp(top = 3))
        when {
            failed -> {
                box.minimumHeight = dp(56)
                box.isClickable = true
                box.contentDescription = "Gönderilemedi: yeniden denemek için dokun"
                box.setOnClickListener { v ->
                    haptic(v)
                    Recorder.log(ctx, "PERDE", "Mesaj paneli: yeniden dene")
                    talk?.retry?.invoke(m)
                }
            }
            hide && m.from == CoverChat.From.AUTO -> {
                box.minimumHeight = dp(48)
                box.isClickable = true
                box.contentDescription = CoverChat.summary(m.why) + (if (open) "" else " · tam metin için dokun")
                box.setOnClickListener {
                    if (!expanded.add(m.id)) expanded.remove(m.id)
                    talkSig = ""; talk?.let { fill(it) }
                }
            }
            else -> box.contentDescription = (if (mine) "Sen: " else "Yolcu: ") + m.text + (if (st.isNotBlank()) " · $st" else "")
        }
        return FrameLayout(ctx).apply {
            addView(box, FrameLayout.LayoutParams(W, W, if (mine) Gravity.END else Gravity.START))
        }
    }

    private fun separator() = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        fun rule() = View(ctx).apply { setBackgroundColor(Ui.withAlpha(CoverTheme.accent, 89)) }
        addView(rule(), LinearLayout.LayoutParams(0, dp(1), 1f))
        addView(tv(Ui.Type.NAV, ACC2).apply { text = "YENİ"; letterSpacing = 0.08f; typeface = Ui.TEXT_SEMIBOLD },
            LinearLayout.LayoutParams(W, W).apply { marginStart = dp(8); marginEnd = dp(8) })
        addView(rule(), LinearLayout.LayoutParams(0, dp(1), 1f))
        contentDescription = "Yeni mesajlar"
    }

    private var lastHidden = false
    private fun fill(t: CoverChat.Talk) {
        val hide = hidden()
        val sig = t.sig() + "|" + hide + "|" + expanded.size
        if (sig == talkSig) return
        val grew = talkSig.isEmpty() || t.msgs.size != chatCol.tag
        talkSig = sig; lastHidden = hide
        avatar.text = CoverChat.initial(t.name)
        titleTv.text = CoverChat.title(t.name, hide)
        subTv.text = CoverChat.subtitle(t.name, t.note, if (newFrom > 0L) t.msgs.count { it.from == CoverChat.From.PASSENGER && it.at > newFrom } else 0, hide)
        callBtn.visibility = if (t.call != null) View.VISIBLE else View.GONE
        chatCol.removeAllViews()
        if (t.msgs.isEmpty()) chatCol.addView(tv(Ui.Type.BODY, MUTED).apply {
            text = "Henüz mesaj yok"; gravity = Gravity.CENTER; setPadding(0, dp(24), 0, dp(24))
        }, g.lp())
        var sep = false
        t.msgs.forEach { m ->
            if (!sep && newFrom > 0L && m.from == CoverChat.From.PASSENGER && m.at > newFrom) { sep = true; chatCol.addView(separator(), g.lp(top = 10)) }
            chatCol.addView(bubble(m, hide), g.lp(top = 8))
        }
        chatCol.tag = t.msgs.size
        if (grew) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Paneli açar. Yazışma yoksa (iş yok) açılmaz. */
    fun openMessages(t: CoverChat.Talk) {
        if (mode == Mode.CONFIRM) return
        if (mode == Mode.QR) hideQr()
        talk = t
        newFrom = if (t.unread > 0) t.seenAt else 0L
        if (newFrom == 0L && t.unread > 0) newFrom = 1L   // hiç açılmadıysa bütün yolcu mesajları yenidir
        expanded.clear(); talkSig = ""
        fill(t)
        mode = Mode.MSG
        showLayer(msgSheet)
        msgSheet.post {
            msgSheet.translationY = msgSheet.height.toFloat().coerceAtLeast(dpf(200f))
            msgSheet.animate().translationY(0f).setDuration(Ui.Motion.MORPH).setInterpolator(Ui.Motion.ease()).start()
        }
        Recorder.log(ctx, "PERDE", "Mesaj paneli açıldı · ${t.msgs.size} mesaj · ${t.unread} yeni" + if (hidden()) " · gizli" else "")
        t.seen()
    }

    /** Durum yenilendi: panel açıksa yazışma güncellenir; iş bittiyse ([t] null) panel kapanır. */
    fun update(t: CoverChat.Talk?) {
        if (mode != Mode.MSG) return
        if (t == null) { close("iş bitti"); return }
        talk = t
        fill(t)
        if (t.unread > 0) t.seen()   // panel açıkken gelen mesaj görülmüş sayılır
    }

    // ------------------------------------------------------------ QR kartı

    private val qrTitle = tv(Ui.Type.TITLE).apply { gravity = Gravity.CENTER }
    private val qrSub = tv(Ui.Type.BODY, MUTED).apply { gravity = Gravity.CENTER }
    private val qrImage = ImageView(ctx).apply {
        // Kodun zemini okuyucular için beyazdır (tema rengi değil)
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dpf(20f) }
        setPadding(dp(10), dp(10), dp(10), dp(10))
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "QR kod"
    }
    private val qrFoot = tv(Ui.Type.FIGURE_S, Ui.FG).apply { gravity = Gravity.CENTER }
    private val qrClose = TextView(ctx).apply {
        Ui.style(this, Ui.Type.BUTTON, Ui.FG); text = "Kapat"; textSize = 17f; gravity = Gravity.CENTER
        background = g.faceLine()
        isClickable = true; contentDescription = "QR kodu kapat"
        setOnClickListener { close("Kapat") }
    }
    private val qrCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        background = panelBg(false)
        setPadding(dp(20), dp(20), dp(20), dp(16))
        isClickable = true
        visibility = View.GONE
        addView(qrTitle, g.lp()); addView(qrSub, g.lp(top = 4))
        addView(qrImage, LinearLayout.LayoutParams(dp(264), dp(264)).apply { topMargin = dp(16) })
        addView(qrFoot, g.lp(top = 12))
        addView(qrClose, g.lp(h = dp(56), top = 14))
    }

    /** Kenarı QR için uygun piksel (kart 264 dp, iç boşluk 10 dp). */
    val qrSidePx: Int get() = dp(244)

    /** [bmp] null ise ([hint] dolu) kod yerine ne yapılacağı yazılır. [foot]: kodun altındaki kısa satır (numara). */
    fun openQr(bmp: Bitmap?, foot: String, hint: String = "") {
        if (mode == Mode.CONFIRM) return
        if (mode == Mode.MSG) { stopTyping(); msgSheet.visibility = View.GONE }
        val hide = hidden()
        qrTitle.text = if (bmp == null) "QR hazır değil" else if (hide) "Kod" else "WhatsApp'tan yaz"
        qrSub.text = if (bmp == null) hint else if (hide) "Kamerayı koda tut" else "Kameranı koda tut, açılan mesajı gönder"
        qrImage.setImageBitmap(bmp)
        qrImage.visibility = if (bmp != null) View.VISIBLE else View.GONE
        qrFoot.text = if (hide) "" else foot
        qrFoot.visibility = if (bmp != null && qrFoot.text.isNotBlank()) View.VISIBLE else View.GONE
        mode = Mode.QR
        showLayer(qrCard)
        qrCard.scaleX = 0.94f; qrCard.scaleY = 0.94f
        qrCard.animate().scaleX(1f).scaleY(1f).setDuration(Ui.Motion.BASE).setInterpolator(Ui.Motion.ease()).start()
        onWindow(false, bmp != null)
        Recorder.log(ctx, "PERDE", "QR kartı açıldı" + (if (bmp == null) " (kod yok: $hint)" else " · parlaklık en yüksekte") + if (hide) " · gizli" else "")
    }

    private fun hideQr() { qrCard.visibility = View.GONE; qrImage.setImageBitmap(null); onWindow(false, false) }

    // ------------------------------------------------------------ vazgeçme şeridi

    private var pending: (() -> Unit)? = null
    private var pendingLabel = ""
    private val confirmTv = tv(Ui.Type.HEADING).apply { gravity = Gravity.CENTER; maxLines = 2 }
    private val confirmBar = View(ctx).apply {
        background = GradientDrawable().apply { setColor(Ui.withAlpha(Ui.SUCCESS, 220)); cornerRadius = dpf(2f) }
        pivotX = 0f
    }
    private val confirmCancel = TextView(ctx).apply {
        Ui.style(this, Ui.Type.BUTTON, Ui.FG); text = "Vazgeç"; textSize = 19f; gravity = Gravity.CENTER
        background = g.faceLine()
        isClickable = true; contentDescription = "Vazgeç"
        setOnClickListener { cancelConfirm("Vazgeç") }
    }
    private val confirmBox = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = panelBg(false)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        isClickable = true
        visibility = View.GONE
        addView(confirmTv, g.lp())
        addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply { setColor(Color.argb(40, 255, 255, 255)); cornerRadius = dpf(2f) }
            addView(confirmBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }, g.lp(h = dp(4), top = 12))
        addView(confirmCancel, g.lp(h = dp(CoverGlass.MAIN_H), top = 12))
    }
    private val fire = Runnable {
        val a = pending ?: return@Runnable
        val label = pendingLabel
        pending = null
        hideAll()
        Recorder.log(ctx, "PERDE", "Vazgeçme süresi doldu: $label yapılıyor")
        a()
    }

    /** [label] için [ms] süreli vazgeçme şeridi; süre dolunca [action] çalışır. Ekrana dokunmak vazgeçer. */
    fun confirm(label: String, ms: Long = CONFIRM_MS, action: () -> Unit) {
        if (mode == Mode.CONFIRM) return
        if (mode == Mode.MSG) { stopTyping(); msgSheet.visibility = View.GONE }
        if (mode == Mode.QR) hideQr()
        pending = action; pendingLabel = label
        confirmTv.text = "$label…"
        confirmBox.contentDescription = "$label. Vazgeçmek için dokun."
        mode = Mode.CONFIRM
        showLayer(confirmBox)
        confirmBar.animate().cancel()
        confirmBar.scaleX = 1f
        confirmBar.animate().scaleX(0f).setDuration(ms).setInterpolator(android.view.animation.LinearInterpolator()).start()
        h.removeCallbacks(fire); h.postDelayed(fire, ms)
        Recorder.log(ctx, "PERDE", "Vazgeçme şeridi: $label (${ms} ms)")
    }

    private fun cancelConfirm(why: String) {
        if (pending == null) return
        pending = null
        h.removeCallbacks(fire)
        confirmBar.animate().cancel()
        Recorder.log(ctx, "PERDE", "Vazgeçildi ($why): $pendingLabel yapılmadı")
        hideAll()
    }

    // ------------------------------------------------------------ katman

    private val scrim = View(ctx).apply {
        setBackgroundColor(Color.argb(128, 0, 0, 0))
        isClickable = true
        contentDescription = "Kapat"
        setOnClickListener { if (mode == Mode.CONFIRM) cancelConfirm("ekrana dokunuldu") else close("boşluğa dokunuldu") }
    }

    val view: FrameLayout = FrameLayout(ctx).apply {
        val m = FrameLayout.LayoutParams.MATCH_PARENT
        visibility = View.GONE
        addView(scrim, FrameLayout.LayoutParams(m, m))
        addView(msgSheet, FrameLayout.LayoutParams(m, m))
        addView(qrCard, FrameLayout.LayoutParams(dp(304), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(confirmBox, FrameLayout.LayoutParams(m, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    private fun showLayer(panel: View) {
        listOf(msgSheet, qrCard, confirmBox).forEach { it.visibility = if (it === panel) View.VISIBLE else View.GONE }
        layoutSheet()
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
            scrim.alpha = 0f
            scrim.animate().alpha(1f).setDuration(Ui.Motion.BASE).start()
        }
    }

    private fun hideAll() {
        msgSheet.animate().cancel(); msgSheet.translationY = 0f
        listOf(msgSheet, qrCard, confirmBox).forEach { it.visibility = View.GONE }
        view.visibility = View.GONE
        mode = Mode.NONE
    }

    /** Açık paneli kapatır (vazgeçme şeridi açıksa vazgeçilir). */
    /** v0.9.85: hazır tema değişti; panelin vurgulu parçaları (baş harf, Gönder) yeni renge geçer. Balonlar sonraki çizimde. */
    fun applyTheme() {
        avatar.setTextColor(ACC2); avatar.background = avatarBg()
        sendBtn.background = g.face(Ui.R_FULL, CoverTheme.accent)
        sendIcon.setImageDrawable(Ico(Ico.Kind.SEND, ACC2, 2.2f))
        view.invalidate()
    }

    fun close(why: String = "") {
        when (mode) {
            Mode.NONE -> return
            Mode.CONFIRM -> { cancelConfirm(why.ifBlank { "kapandı" }); return }
            Mode.MSG -> {
                stopTyping()
                Recorder.log(ctx, "PERDE", "Mesaj paneli kapandı" + if (why.isNotBlank()) " ($why)" else "")
                talk = null
            }
            Mode.QR -> {
                hideQr()
                Recorder.log(ctx, "PERDE", "QR kartı kapandı" + if (why.isNotBlank()) " ($why)" else "")
            }
        }
        hideAll()
    }

    /** Kenar boşlukları ve klavyenin kapladığı yer ([ime], px). */
    fun setInsets(top: Int, bottom: Int, side: Int, ime: Int) {
        topPx = top; bottomPx = bottom; sidePx = side
        imePx = if (typing) ime else 0
        layoutSheet()
    }

    private fun layoutSheet() {
        val keys = typing && imePx > 0
        // Klavye açıkken panel yukarı uzar, hazır yanıtlar kalkar: yazı alanı klavyenin hemen üstünde görünür kalır
        (msgSheet.layoutParams as? FrameLayout.LayoutParams)?.let { p ->
            val top = topPx + dp(if (typing) 8 else PEEK_DP)
            if (p.topMargin != top) { p.topMargin = top; msgSheet.layoutParams = p }
        }
        msgSheet.setPadding(sidePx + dp(16), dp(8), sidePx + dp(16), maxOf(bottomPx, if (keys) imePx else 0) + dp(14))
        quickBox.visibility = if (typing) View.GONE else View.VISIBLE
        (confirmBox.layoutParams as? FrameLayout.LayoutParams)?.let { p ->
            val b = bottomPx + dp(12); val s = sidePx + dp(12)
            if (p.bottomMargin != b || p.leftMargin != s) { p.bottomMargin = b; p.leftMargin = s; p.rightMargin = s; confirmBox.layoutParams = p }
        }
    }

    internal val messagesForTest: View get() = msgSheet
    internal val qrForTest: View get() = qrCard
    internal val confirmForTest: View get() = confirmBox
    internal val inputForTest: EditText get() = input
    internal fun fireConfirmForTest() { h.removeCallbacks(fire); fire.run() }
}
