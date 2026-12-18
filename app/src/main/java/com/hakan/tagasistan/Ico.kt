package com.hakan.tagasistan

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Uygulamanın kendi çizgi simgeleri (emoji yerine). 24x24 ızgarada çizilir, istenen boyuta ölçeklenir.
 * Tek renk, yuvarlak uçlu ince çizgi: kurumsal, sade görünüm.
 */
class Ico(private val kind: Kind, color: Int, private val strokeW: Float = 1.9f) : Drawable() {

    enum class Kind {
        WHEEL, CHART, FUEL, SLIDERS, PHONE, NAV, KEYPAD, PIN, CHECK, CLOSE, SPEAKER, PLAY, STOP,
        CASH, DOWNLOAD, SHARE, TRASH, IMAGE, SHIELD, BELL, CLOCK, ROUTE, DOT,
        SUN, MOON, CLOUD, PARTLY, RAIN, SNOW, FOG, STORM, BACKSPACE, UP, LOCK, CUP,
        SPARK, FILE, INFO, CHEVRON, BACK, ALERT, MORE, CAR, FACE, POWER,
        PENCIL, PLUS, MONEY_IN, MONEY_OUT,
        STEPS, UNLOCK, BELL_OFF,
        CHAT, RETRY,
        SEND, QR,
    }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }

    fun setColor(c: Int) { stroke.color = c; fill.color = c; invalidateSelf() }

    override fun draw(c: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        c.save()
        c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f)
        c.scale(s, s)
        stroke.strokeWidth = strokeW
        paint(c)
        c.restore()
    }

    private fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) = c.drawLine(x1, y1, x2, y2, stroke)
    private fun poly(c: Canvas, close: Boolean, vararg p: Float) {
        val path = Path(); path.moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) { path.lineTo(p[i], p[i + 1]); i += 2 }
        if (close) path.close()
        c.drawPath(path, stroke)
    }

    private fun cloud(c: Canvas, dy: Float = 0f) {
        val p = Path()
        p.moveTo(7f, 18f + dy)
        p.arcTo(RectF(3f, 11f + dy, 10f, 18f + dy), 90f, 160f)
        p.arcTo(RectF(7f, 6f + dy, 16f, 15f + dy), 200f, 150f)
        p.arcTo(RectF(13.5f, 10f + dy, 21f, 18f + dy), 270f, 180f)
        p.close()
        c.drawPath(p, stroke)
    }

    private fun paint(c: Canvas) {
        when (kind) {
            Kind.WHEEL -> {
                c.drawCircle(12f, 12f, 9f, stroke)
                c.drawCircle(12f, 12f, 2.4f, stroke)
                line(c, 9.6f, 12f, 3.2f, 12f); line(c, 14.4f, 12f, 20.8f, 12f); line(c, 12f, 14.4f, 12f, 20.8f)
            }
            Kind.CHART -> {
                line(c, 3.5f, 20f, 20.5f, 20f)
                c.drawRoundRect(RectF(5.5f, 12f, 8.5f, 20f), 0.8f, 0.8f, stroke)
                c.drawRoundRect(RectF(10.5f, 6f, 13.5f, 20f), 0.8f, 0.8f, stroke)
                c.drawRoundRect(RectF(15.5f, 9.5f, 18.5f, 20f), 0.8f, 0.8f, stroke)
            }
            Kind.FUEL -> {
                c.drawRoundRect(RectF(4.5f, 4f, 13.5f, 20f), 1.5f, 1.5f, stroke)
                line(c, 4.5f, 10f, 13.5f, 10f)
                line(c, 3f, 20f, 15f, 20f)
                poly(c, false, 13.5f, 9f, 16.5f, 9f, 18.5f, 11f, 18.5f, 16.5f, 19.8f, 16.5f, 19.8f, 8.5f, 17.2f, 5.8f)
            }
            Kind.SLIDERS -> {
                line(c, 4f, 7f, 20f, 7f); line(c, 4f, 12f, 20f, 12f); line(c, 4f, 17f, 20f, 17f)
                c.drawCircle(9f, 7f, 2.2f, fill); c.drawCircle(15.5f, 12f, 2.2f, fill); c.drawCircle(7f, 17f, 2.2f, fill)
            }
            Kind.PHONE -> {
                val p = Path()
                p.moveTo(7f, 3.5f); p.lineTo(9.6f, 3.5f); p.lineTo(11.2f, 7.8f); p.lineTo(9.2f, 9.4f)
                p.cubicTo(10.3f, 11.9f, 12.1f, 13.7f, 14.6f, 14.8f)
                p.lineTo(16.2f, 12.8f); p.lineTo(20.5f, 14.4f); p.lineTo(20.5f, 17f)
                p.cubicTo(20.5f, 18.9f, 18.9f, 20.5f, 17f, 20.5f)
                p.cubicTo(10f, 20f, 4f, 14f, 3.5f, 7f)
                p.cubicTo(3.5f, 5.1f, 5.1f, 3.5f, 7f, 3.5f)
                p.close()
                c.drawPath(p, stroke)
            }
            Kind.NAV -> poly(c, true, 12f, 3f, 19.5f, 20.5f, 12f, 16.5f, 4.5f, 20.5f)
            Kind.UP -> { line(c, 12f, 19f, 12f, 5f); poly(c, false, 6f, 11f, 12f, 5f, 18f, 11f) }
            Kind.CUP -> {
                // Dinlenme: kulplu fincan + buhar
                val p = Path()
                p.moveTo(4.5f, 10f); p.lineTo(16.5f, 10f); p.lineTo(16.5f, 15.5f)
                p.arcTo(RectF(11.5f, 13f, 16.5f, 18f), 0f, 90f)
                p.lineTo(7f, 18f)
                p.arcTo(RectF(4.5f, 13f, 9.5f, 18f), 90f, 90f)
                p.close()
                c.drawPath(p, stroke)
                c.drawArc(RectF(14f, 10.8f, 20f, 15.8f), -90f, 180f, false, stroke)
                line(c, 3.5f, 21f, 17.5f, 21f)
                line(c, 8f, 4f, 8f, 7f); line(c, 12.5f, 4f, 12.5f, 7f)
            }
            Kind.LOCK -> {
                c.drawRoundRect(RectF(5.5f, 10.5f, 18.5f, 20.5f), 2.2f, 2.2f, stroke)
                c.drawArc(RectF(8f, 3.5f, 16f, 13.5f), 180f, 180f, false, stroke)
                line(c, 8f, 8.5f, 8f, 10.5f); line(c, 16f, 8.5f, 16f, 10.5f)
                c.drawCircle(12f, 15.5f, 1.3f, fill)
            }
            Kind.KEYPAD -> {
                for (r in 0..2) for (col in 0..2) c.drawCircle(6.5f + col * 5.5f, 5f + r * 5f, 1.5f, fill)
                c.drawCircle(12f, 20f, 1.5f, fill)
            }
            Kind.PIN -> {
                val p = Path()
                p.moveTo(12f, 21f)
                p.cubicTo(8f, 16.5f, 5f, 13f, 5f, 9.5f)
                p.arcTo(RectF(5f, 2.5f, 19f, 16.5f), 180f, 180f)
                p.cubicTo(19f, 13f, 16f, 16.5f, 12f, 21f)
                p.close()
                c.drawPath(p, stroke)
                c.drawCircle(12f, 9.5f, 2.5f, stroke)
            }
            Kind.CHECK -> poly(c, false, 5f, 12.5f, 10f, 17.5f, 19f, 7f)
            Kind.CLOSE -> { line(c, 6f, 6f, 18f, 18f); line(c, 18f, 6f, 6f, 18f) }
            Kind.ALERT -> { line(c, 12f, 5f, 12f, 13.5f); c.drawCircle(12f, 18.5f, 1.4f, fill) }
            Kind.SPEAKER -> {
                poly(c, true, 4f, 9.5f, 7.5f, 9.5f, 12f, 5.5f, 12f, 18.5f, 7.5f, 14.5f, 4f, 14.5f)
                c.drawArc(RectF(10f, 8f, 18f, 16f), -50f, 100f, false, stroke)
                c.drawArc(RectF(9f, 4.5f, 22f, 19.5f), -50f, 100f, false, stroke)
            }
            Kind.PLAY -> {
                val p = Path(); p.moveTo(8f, 5f); p.lineTo(19f, 12f); p.lineTo(8f, 19f); p.close()
                c.drawPath(p, fill)
            }
            Kind.STOP -> c.drawRoundRect(RectF(6.5f, 6.5f, 17.5f, 17.5f), 1.8f, 1.8f, fill)
            Kind.CASH -> {
                c.drawRoundRect(RectF(2.5f, 6.5f, 21.5f, 17.5f), 2f, 2f, stroke)
                c.drawCircle(12f, 12f, 2.8f, stroke)
                line(c, 6f, 12f, 6.01f, 12f); line(c, 18f, 12f, 18.01f, 12f)
            }
            Kind.DOWNLOAD -> {
                line(c, 12f, 4f, 12f, 15f); poly(c, false, 7.5f, 10.5f, 12f, 15f, 16.5f, 10.5f)
                poly(c, false, 4.5f, 15.5f, 4.5f, 19.5f, 19.5f, 19.5f, 19.5f, 15.5f)
            }
            Kind.SHARE -> {
                line(c, 12f, 15f, 12f, 3.5f); poly(c, false, 7.5f, 8f, 12f, 3.5f, 16.5f, 8f)
                poly(c, false, 8f, 11f, 5f, 11f, 5f, 20.5f, 19f, 20.5f, 19f, 11f, 16f, 11f)
            }
            Kind.TRASH -> {
                line(c, 4f, 6.5f, 20f, 6.5f)
                poly(c, false, 9f, 6.5f, 9f, 4f, 15f, 4f, 15f, 6.5f)
                poly(c, false, 6f, 6.5f, 7f, 20f, 17f, 20f, 18f, 6.5f)
                line(c, 10f, 10.5f, 10f, 16.5f); line(c, 14f, 10.5f, 14f, 16.5f)
            }
            Kind.IMAGE -> {
                c.drawRoundRect(RectF(3.5f, 4.5f, 20.5f, 19.5f), 2f, 2f, stroke)
                c.drawCircle(9f, 9.5f, 1.8f, stroke)
                poly(c, false, 3.5f, 17f, 9f, 12.5f, 13f, 16f, 16f, 13.5f, 20.5f, 17f)
            }
            Kind.SHIELD -> {
                val p = Path()
                p.moveTo(12f, 3f); p.lineTo(19.5f, 6f); p.lineTo(19.5f, 11.5f)
                p.cubicTo(19.5f, 16f, 16.3f, 19.6f, 12f, 21f)
                p.cubicTo(7.7f, 19.6f, 4.5f, 16f, 4.5f, 11.5f)
                p.lineTo(4.5f, 6f); p.close()
                c.drawPath(p, stroke)
                poly(c, false, 8.8f, 12f, 11.2f, 14.4f, 15.5f, 9.8f)
            }
            Kind.BELL -> {
                val p = Path()
                p.moveTo(5f, 17f); p.lineTo(19f, 17f); p.lineTo(17.5f, 15f); p.lineTo(17.5f, 10.5f)
                p.arcTo(RectF(6.5f, 4.5f, 17.5f, 15.5f), 0f, -180f); p.lineTo(6.5f, 15f); p.close()
                c.drawPath(p, stroke)
                c.drawArc(RectF(10f, 17.5f, 14f, 21f), 0f, 180f, false, stroke)
            }
            Kind.CLOCK -> { c.drawCircle(12f, 12f, 8.5f, stroke); poly(c, false, 12f, 7.5f, 12f, 12f, 15f, 14f) }
            Kind.ROUTE -> {
                c.drawCircle(6f, 18f, 2.3f, stroke); c.drawCircle(18f, 6f, 2.3f, stroke)
                val p = Path(); p.moveTo(8.3f, 18f); p.lineTo(15f, 18f)
                p.cubicTo(18f, 18f, 18f, 12f, 15f, 12f); p.lineTo(9f, 12f)
                p.cubicTo(6f, 12f, 6f, 6f, 9f, 6f); p.lineTo(15.7f, 6f)
                c.drawPath(p, stroke)
            }
            Kind.DOT -> c.drawCircle(12f, 12f, 5f, fill)
            Kind.SUN -> {
                c.drawCircle(12f, 12f, 4f, stroke)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val cx = Math.cos(a).toFloat(); val cy = Math.sin(a).toFloat()
                    line(c, 12f + cx * 6.8f, 12f + cy * 6.8f, 12f + cx * 9f, 12f + cy * 9f)
                }
            }
            Kind.MOON -> {
                val p = Path()
                p.moveTo(15.5f, 4f)
                p.cubicTo(9.5f, 4.5f, 6.5f, 11f, 9.5f, 16f)
                p.cubicTo(12f, 20f, 17.5f, 20.5f, 20f, 18f)
                p.cubicTo(13.5f, 17.5f, 11f, 9.5f, 15.5f, 4f)
                p.close()
                c.drawPath(p, stroke)
            }
            Kind.CLOUD -> cloud(c, 1f)
            Kind.PARTLY -> {
                c.drawArc(RectF(3f, 3f, 11f, 11f), 150f, 230f, false, stroke)
                cloud(c, 2.5f)
            }
            Kind.RAIN -> {
                cloud(c, -2.5f)
                line(c, 8f, 18f, 7f, 21f); line(c, 12f, 18f, 11f, 21f); line(c, 16f, 18f, 15f, 21f)
            }
            Kind.SNOW -> {
                cloud(c, -2.5f)
                c.drawCircle(8f, 19.5f, 0.9f, fill); c.drawCircle(12f, 21f, 0.9f, fill); c.drawCircle(16f, 19.5f, 0.9f, fill)
            }
            Kind.FOG -> { line(c, 4f, 8f, 20f, 8f); line(c, 3f, 12f, 18f, 12f); line(c, 6f, 16f, 21f, 16f) }
            Kind.STORM -> {
                cloud(c, -3f)
                poly(c, false, 13f, 15.5f, 10.5f, 19f, 13.5f, 19f, 11f, 22.5f)
            }
            Kind.SPARK -> {
                // Yapay zekâ: dört köşeli yıldız
                val p = Path()
                p.moveTo(12f, 3.5f); p.quadTo(13f, 11f, 20.5f, 12f); p.quadTo(13f, 13f, 12f, 20.5f)
                p.quadTo(11f, 13f, 3.5f, 12f); p.quadTo(11f, 11f, 12f, 3.5f); p.close()
                c.drawPath(p, stroke)
            }
            Kind.FILE -> {
                poly(c, true, 6f, 3.5f, 14f, 3.5f, 18.5f, 8f, 18.5f, 20.5f, 6f, 20.5f)
                poly(c, false, 14f, 3.5f, 14f, 8f, 18.5f, 8f)
                line(c, 9f, 12.5f, 15.5f, 12.5f); line(c, 9f, 16.5f, 15.5f, 16.5f)
            }
            Kind.INFO -> {
                c.drawCircle(12f, 12f, 8.5f, stroke)
                line(c, 12f, 11f, 12f, 16.5f)
                c.drawCircle(12f, 7.8f, 1.1f, fill)
            }
            Kind.CHEVRON -> poly(c, false, 9.5f, 6f, 15.5f, 12f, 9.5f, 18f)
            // v0.9.85 hesap defteri: kalem (düzelt), artı (ekle), gelen / giden okları
            Kind.PENCIL -> poly(c, true, 4f, 20f, 5f, 16f, 16f, 5f, 19f, 8f, 8f, 19f)
            Kind.PLUS -> { line(c, 12f, 5f, 12f, 19f); line(c, 5f, 12f, 19f, 12f) }
            Kind.MONEY_IN -> { line(c, 17f, 7f, 7f, 17f); poly(c, false, 7f, 9f, 7f, 17f, 15f, 17f) }
            Kind.MONEY_OUT -> { line(c, 7f, 17f, 17f, 7f); poly(c, false, 9f, 7f, 17f, 7f, 17f, 15f) }
            Kind.BACK -> poly(c, false, 14.5f, 6f, 8.5f, 12f, 14.5f, 18f)
            // Güç / kapat: üstü açık daire ve dikey çizgi (perdedeki acil temizlik düğmesi)
            Kind.POWER -> {
                c.drawArc(RectF(5f, 5.5f, 19f, 19.5f), 300f, 300f, false, stroke)
                line(c, 12f, 3.5f, 12f, 11.5f)
            }
            // Araç (yandan): gövde, cam ve iki teker. Araç fotoğrafı panelinde büyük çizilir
            Kind.CAR -> {
                val p = Path()
                p.moveTo(2.5f, 16.5f); p.lineTo(2.5f, 12.5f); p.quadTo(2.5f, 11f, 4f, 10.8f)
                p.lineTo(6.5f, 10.3f); p.lineTo(9f, 6.8f); p.quadTo(9.6f, 6f, 10.6f, 6f)
                p.lineTo(15.2f, 6f); p.quadTo(16.2f, 6f, 16.8f, 6.8f); p.lineTo(19.2f, 10.3f)
                p.lineTo(20.3f, 10.6f); p.quadTo(21.5f, 11f, 21.5f, 12.3f); p.lineTo(21.5f, 16.5f)
                p.lineTo(19.3f, 16.5f)
                c.drawPath(p, stroke)
                line(c, 9.3f, 16.5f, 14.7f, 16.5f)
                line(c, 7f, 10.3f, 18.8f, 10.3f); line(c, 12.8f, 6.3f, 12.8f, 10.3f)
                c.drawCircle(7f, 16.8f, 2.2f, stroke); c.drawCircle(17f, 16.8f, 2.2f, stroke)
            }
            // Yüz: selfie paneli
            Kind.FACE -> {
                c.drawCircle(12f, 12f, 8.5f, stroke)
                c.drawCircle(9f, 10.3f, 1.1f, fill); c.drawCircle(15f, 10.3f, 1.1f, fill)
                val p = Path(); p.moveTo(8.6f, 14.2f); p.quadTo(12f, 17.4f, 15.4f, 14.2f); c.drawPath(p, stroke)
            }
            // Diğer: yan yana üç nokta
            Kind.MORE -> { c.drawCircle(5.5f, 12f, 1.8f, fill); c.drawCircle(12f, 12f, 1.8f, fill); c.drawCircle(18.5f, 12f, 1.8f, fill) }
            // v0.9.85 adım (ayak izi): iki taban ve topukları; gizli perdede "Adımlar" kutusunun başlığı
            Kind.STEPS -> {
                val p = Path()
                p.moveTo(6.5f, 3.5f); p.rCubicTo(1.7f, 0f, 2.8f, 1.6f, 2.8f, 4f); p.rCubicTo(0f, 2f, -0.6f, 3.2f, -0.8f, 4.5f)
                p.lineTo(5f, 12f); p.rCubicTo(-0.4f, -1.4f, -1.3f, -2.6f, -1.3f, -4.6f); p.rCubicTo(0f, -2.3f, 1.1f, -3.9f, 2.8f, -3.9f); p.close()
                p.moveTo(5.2f, 14.2f); p.lineTo(8.3f, 14.2f); p.lineTo(8.3f, 15.4f)
                p.arcTo(RectF(5.2f, 13.85f, 8.3f, 16.95f), 0f, 180f); p.close()
                p.moveTo(17.5f, 8f); p.rCubicTo(-1.7f, 0f, -2.8f, 1.6f, -2.8f, 4f); p.rCubicTo(0f, 2f, 0.6f, 3.2f, 0.8f, 4.5f)
                p.lineTo(19f, 16.5f); p.rCubicTo(0.4f, -1.4f, 1.3f, -2.6f, 1.3f, -4.6f); p.rCubicTo(0f, -2.3f, -1.1f, -3.9f, -2.8f, -3.9f); p.close()
                p.moveTo(15.7f, 18.7f); p.lineTo(18.8f, 18.7f); p.lineTo(18.8f, 19.9f)
                p.arcTo(RectF(15.7f, 18.35f, 18.8f, 21.45f), 0f, 180f); p.close()
                c.drawPath(p, stroke)
            }
            // Açık kilit: gizli perdede "Göster" (normal görünüme dön)
            Kind.UNLOCK -> {
                c.drawRoundRect(RectF(5.5f, 10.5f, 18.5f, 20.5f), 2.2f, 2.2f, stroke)
                c.drawArc(RectF(8f, 3.5f, 16f, 13.5f), 180f, 150f, false, stroke)
                line(c, 8f, 8.5f, 8f, 10.5f)
                c.drawCircle(12f, 15.5f, 1.3f, fill)
            }
            // Üstü çizili zil: bildirimler sessizde (yolcu araçtayken)
            Kind.BELL_OFF -> {
                val p = Path()
                p.moveTo(6f, 16f); p.lineTo(6f, 11f); p.arcTo(RectF(6f, 5f, 18f, 17f), 180f, 128f)
                p.moveTo(18f, 11f); p.lineTo(18f, 16f); p.lineTo(19.5f, 18f); p.lineTo(9f, 18f)
                c.drawPath(p, stroke)
                c.drawArc(RectF(10f, 18.5f, 14f, 22.5f), 0f, 180f, false, stroke)
                line(c, 4f, 4f, 20f, 20f)
            }
            // Konuşma balonu: yolcuya mesaj adımı
            Kind.CHAT -> {
                val p = Path()
                p.addRoundRect(RectF(3.5f, 4.5f, 20.5f, 16.5f), 3.2f, 3.2f, Path.Direction.CW)
                c.drawPath(p, stroke)
                poly(c, false, 8f, 16.5f, 8f, 20.5f, 12.5f, 16.5f)
            }
            // Dönen ok: yeniden dene
            Kind.RETRY -> {
                c.drawArc(RectF(5f, 5f, 19f, 19f), -50f, 300f, false, stroke)
                poly(c, false, 13.5f, 4.2f, 17.2f, 6.4f, 15f, 10f)
            }
            // Kâğıt uçak: mesajı gönder
            Kind.SEND -> {
                poly(c, true, 20.5f, 3.5f, 3.5f, 10.5f, 10.5f, 13.5f, 13.5f, 20.5f)
                line(c, 10.5f, 13.5f, 20.5f, 3.5f)
            }
            // QR kod: üç köşe karesi ve sağ altta noktalar
            Kind.QR -> {
                c.drawRoundRect(RectF(4f, 4f, 10.5f, 10.5f), 1.2f, 1.2f, stroke)
                c.drawRoundRect(RectF(13.5f, 4f, 20f, 10.5f), 1.2f, 1.2f, stroke)
                c.drawRoundRect(RectF(4f, 13.5f, 10.5f, 20f), 1.2f, 1.2f, stroke)
                line(c, 14f, 14f, 14f, 16.5f); line(c, 17.5f, 14f, 20f, 14f)
                line(c, 20f, 17.5f, 20f, 20f); line(c, 14f, 20f, 16.5f, 20f); line(c, 17f, 17f, 17f, 17.1f)
            }
            Kind.BACKSPACE -> {
                poly(c, true, 8.5f, 5.5f, 20.5f, 5.5f, 20.5f, 18.5f, 8.5f, 18.5f, 3f, 12f)
                line(c, 11.5f, 9.5f, 16.5f, 14.5f); line(c, 16.5f, 9.5f, 11.5f, 14.5f)
            }
        }
    }

    override fun setAlpha(alpha: Int) { stroke.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { stroke.colorFilter = cf; fill.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
