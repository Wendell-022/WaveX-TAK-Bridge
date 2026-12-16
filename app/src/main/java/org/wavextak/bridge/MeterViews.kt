package org.wavextak.bridge

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The S-meter: an arc from S0 to S9+60 (red past S9), an orange needle that eases to the level, a yellow peak mark. */
class SMeterView(ctx: Context) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private var target = 0f
    private var needle = 0f
    private var peak = 0f
    private var peakAt = 0L
    var open = false
        set(v) { field = v; invalidate() }

    private val arcWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp; color = 0xE0FFFFFF.toInt(); strokeCap = Paint.Cap.ROUND }
    private val arcRed = Paint(arcWhite).apply { color = 0xFFFF453A.toInt() }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 13 * dp; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val caption = Paint(label).apply { textSize = 10 * dp; color = 0xFF636366.toInt(); letterSpacing = 0.12f }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3.2f * dp; strokeCap = Paint.Cap.ROUND; color = 0xFFFF9F0A.toInt()
    }
    // The glow is a wide see-through stroke under the needle: drawn by the GPU, unlike a shadow layer.
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 10f * dp; strokeCap = Paint.Cap.ROUND; color = 0x38FF9F0A
    }
    private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp; strokeCap = Paint.Cap.ROUND; color = 0xFFFFD60A.toInt() }
    private val hubFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2C2C2E.toInt() }
    private val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp; color = 0xFF4A4A4E.toInt() }
    private val hubDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    fun setLevel(v: Int) {
        val f = v.toFloat()
        if (f >= peak) { peak = f; peakAt = SystemClock.uptimeMillis() }   // the peak text is right at once, not a frame later
        if (f == target) return
        target = f
        invalidate()
    }

    private fun rad(deg: Float) = Math.toRadians(deg.toDouble())

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (min(w * 0.55f, 240 * dp)).toInt())
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        needle += (target - needle) * 0.16f
        if (target >= peak) { peak = target; peakAt = now } else if (now - peakAt > 2000) peak = max(target, peak - 0.6f)

        val cx = width / 2f
        val cy = height - 16 * dp
        val r = min(width / 2f - 22 * dp, height - 40 * dp)
        fun px(deg: Float, rr: Float) = cx + rr * cos(rad(deg)).toFloat()
        fun py(deg: Float, rr: Float) = cy - rr * sin(rad(deg)).toFloat()
        oval.set(cx - r, cy - r, cx + r, cy + r)

        // arc: white to S9, red past it (canvas angles run clockwise from 3 o'clock)
        val a0 = Meter.angle(26f); val a9 = Meter.angle(134f); val aMax = Meter.angle(254f)
        c.drawArc(oval, -a0, a0 - a9, false, arcWhite)
        c.drawArc(oval, -a9, a9 - aMax, false, arcRed)

        val labels = mapOf(38 to "1", 62 to "3", 86 to "5", 110 to "7", 134 to "9", 174 to "+20", 214 to "+40", 254 to "+60")
        var v = 38
        while (v <= 254) {
            val a = Meter.angle(v.toFloat())
            val big = labels.containsKey(v)
            tick.strokeWidth = (if (big) 2.5f else 1.5f) * dp
            tick.color = if (v > 134) 0xFFFF453A.toInt() else 0xCCFFFFFF.toInt()
            c.drawLine(px(a, r - (if (big) 14 else 8) * dp), py(a, r - (if (big) 14 else 8) * dp), px(a, r - dp), py(a, r - dp), tick)
            if (big) {
                label.color = if (v > 134) 0xFFFF6961.toInt() else 0xFFE5E5EA.toInt()
                c.drawText(labels[v]!!, px(a, r - 30 * dp), py(a, r - 30 * dp) + 5 * dp, label)
            }
            v += if (v < 134) 12 else 20
        }
        c.drawText("S UNITS", cx, cy - r * 0.42f, caption)

        if (peak > 30) {
            val a = Meter.angle(peak)
            c.drawLine(px(a, r + 4 * dp), py(a, r + 4 * dp), px(a, r + 12 * dp), py(a, r + 12 * dp), peakPaint)
        }
        val a = Meter.angle(needle)
        c.drawLine(px(a + 180f, 14 * dp), py(a + 180f, 14 * dp), px(a, r - 20 * dp), py(a, r - 20 * dp), glowPaint)
        c.drawLine(px(a + 180f, 14 * dp), py(a + 180f, 14 * dp), px(a, r - 20 * dp), py(a, r - 20 * dp), needlePaint)
        c.drawCircle(cx, cy, 9 * dp, hubFill)
        c.drawCircle(cx, cy, 9 * dp, hubRing)
        hubDot.color = if (open) 0xFF30D158.toInt() else 0xFFFF9F0A.toInt()
        c.drawCircle(cx, cy, 3.5f * dp, hubDot)

        if (Math.abs(target - needle) > 0.3f) postInvalidateOnAnimation()
        else if (peak > target + 0.5f && peak > 30) postInvalidateDelayed(if (now - peakAt > 2000) 33 else 2000 - (now - peakAt))   // peak hold, then a gentle fall
        else needle = target
    }

    fun peakText(): String = Meter.sText(peak.toInt())
}

/** The last minute of signal, two samples a second from the radio's status: green where the squelch was open, red while sending. */
class SparkView(ctx: Context) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private var shown = -1
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * dp; color = 0xFF0A84FF.toInt() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val band = Paint()
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x06FFFFFF }
    private val path = Path()
    private var shaderH = -1f

    /** Redraw only when the radio has sent a new sample. */
    fun update() {
        if (Bridge.levelVersion == shown) return
        shown = Bridge.levelVersion
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (46 * dp).toInt())
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRoundRect(0f, 0f, w, h, 10 * dp, 10 * dp, bg)
        val hist = Bridge.levelList()
        if (hist.size < 2) return
        val step = w / 119f
        val x0 = w - (hist.size - 1) * step
        fun y(v: Int) = h - 4 * dp - min(1f, max(0f, (v - 26) / 228f)) * (h - 10 * dp)
        hist.forEachIndexed { i, p ->
            if (p.open || p.tx) {
                band.color = if (p.tx) 0x29FF453A else 0x2430D158
                c.drawRect(x0 + i * step - step / 2, 0f, x0 + i * step + step / 2 + 0.5f, h, band)
            }
        }
        if (shaderH != h) { fill.shader = LinearGradient(0f, 0f, 0f, h, 0x730A84FF, 0x000A84FF, Shader.TileMode.CLAMP); shaderH = h }
        path.reset(); path.moveTo(x0, h)
        hist.forEachIndexed { i, p -> path.lineTo(x0 + i * step, y(p.v)) }
        path.lineTo(w, h); path.close()
        c.drawPath(path, fill)
        path.reset()
        hist.forEachIndexed { i, p -> if (i == 0) path.moveTo(x0, y(p.v)) else path.lineTo(x0 + i * step, y(p.v)) }
        c.drawPath(path, line)
    }
}
