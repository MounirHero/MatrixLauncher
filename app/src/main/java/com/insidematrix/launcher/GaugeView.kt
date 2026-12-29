package com.insidematrix.launcher

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** GPS speed as digits, a needle dial or a bar. A null speed means there is no fix yet. */
class GaugeView(context: Context) : View(context) {
    var kind = Gauge.CIFRE
    var unit = "km/h"
    lateinit var palette: Palette
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bold get() = Themes.bold
    /** Turns the reading red above this speed; 0 is off. */
    var alert = 0
    private val hot get() = alert > 0 && (target ?: 0f) > alert
    private val ink get() = if (hot) 0xFFE5333D.toInt() else palette.ink
    private val mark get() = if (hot) 0xFFE5333D.toInt() else palette.accent
    private var target: Float? = null
    private var shown = 0f

    var speed: Float?
        get() = target
        set(v) {
            target = v
            contentDescription = if (v == null) "GPS in attesa" else "${v.toInt()} $unit"
            invalidate()
        }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, maxW: Float = Float.MAX_VALUE) {
        p.style = Paint.Style.FILL; p.typeface = bold; p.textAlign = Paint.Align.CENTER; p.color = color; p.textSize = size
        val w = p.measureText(s)
        if (w > maxW) p.textSize = size * maxW / w
        c.drawText(s, x, y - (p.ascent() + p.descent()) / 2, p)
    }

    override fun onDraw(c: Canvas) {
        if (!::palette.isInitialized) return
        val goal = target ?: 0f
        shown += (goal - shown) * .25f
        if (kotlin.math.abs(goal - shown) > .3f) postInvalidateOnAnimation() else shown = goal
        val w = width.toFloat(); val h = height.toFloat()
        val label = target?.toInt()?.toString() ?: "–"
        when (kind) {
            Gauge.CIFRE -> {
                text(c, label, w / 2, h * .42f, h * .8f, ink, w * .92f)
                text(c, if (target == null) "GPS in attesa" else unit, w / 2, h * .89f, h * .15f, palette.muted, w * .92f)
            }
            Gauge.BARRA -> {
                text(c, label, w / 2, h * .34f, h * .58f, ink, w * .9f)
                val top = h * .68f; val bh = h * .1f
                p.color = palette.track; c.drawRoundRect(RectF(w * .06f, top, w * .94f, top + bh), bh / 3, bh / 3, p)
                p.color = mark
                c.drawRoundRect(RectF(w * .06f, top, w * (.06f + .88f * (shown / 200f).coerceIn(0f, 1f)), top + bh), bh / 3, bh / 3, p)
                text(c, unit, w / 2, h * .9f, h * .13f, palette.muted)
            }
            Gauge.ARCO -> {
                val r = minOf(w / 2, h * .56f) * .88f; val cx = w / 2; val cy = h * .54f
                p.style = Paint.Style.STROKE; p.strokeWidth = r * .13f; p.strokeCap = Paint.Cap.ROUND
                val box = RectF(cx - r, cy - r, cx + r, cy + r)
                p.color = palette.track; c.drawArc(box, 145f, 250f, false, p)
                p.color = mark; c.drawArc(box, 145f, 250f * (shown / 200f).coerceIn(.002f, 1f), false, p)
                p.strokeCap = Paint.Cap.BUTT
                text(c, label, cx, cy - r * .08f, r * .85f, ink, r * 1.5f)
                text(c, unit, cx, cy + r * .5f, r * .24f, palette.muted)
            }
            Gauge.NASTRO -> {
                text(c, label, w / 2, h * .3f, h * .52f, ink, w * .6f)
                val step = w / 60f; val base = h * .94f
                c.save(); c.clipRect(w * .03f, h * .56f, w * .97f, h)
                for (v in (shown - 32).toInt()..(shown + 32).toInt()) {
                    if (v < 0) continue
                    val x = w / 2 + (v - shown) * step
                    val ten = v % 10 == 0; val five = v % 5 == 0
                    p.style = Paint.Style.STROKE; p.strokeWidth = if (ten) h * .016f else h * .008f; p.color = if (ten) palette.ink else palette.muted
                    c.drawLine(x, base, x, base - h * if (ten) .15f else if (five) .1f else .06f, p)
                    if (ten) text(c, "$v", x, h * .68f, h * .14f, palette.ink)
                }
                c.restore()
                p.style = Paint.Style.STROKE; p.strokeWidth = h * .025f; p.color = mark; c.drawLine(w / 2, h * .58f, w / 2, base, p)
                text(c, unit, w * .88f, h * .34f, h * .15f, palette.muted)
            }
            Gauge.LANCETTA -> dial(c, w / 2, h / 2, minOf(w, h) / 2 - 4f, label)
        }
    }

    private fun dial(c: Canvas, cx: Float, cy: Float, r: Float, label: String) {
        val max = 220
        p.style = Paint.Style.FILL; p.color = palette.panel; c.drawCircle(cx, cy, r, p)
        if (palette.line != 0) { p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = palette.line; c.drawCircle(cx, cy, r, p) }
        fun at(rad: Float, deg: Float): PointF {
            val a = Math.toRadians(deg.toDouble())
            return PointF(cx + rad * sin(a).toFloat(), cy - rad * cos(a).toFloat())
        }
        for (v in 0..max step 5) {
            val deg = -130f + v * 260f / max
            val big = v % 20 == 0
            val a = at(r * .96f, deg); val b = at(r * if (big) .86f else .91f, deg)
            p.style = Paint.Style.STROKE; p.strokeWidth = r * if (big) .022f else .009f
            p.color = if (v >= 140) palette.accent else palette.ink
            c.drawLine(a.x, a.y, b.x, b.y, p)
            if (big) at(r * .74f, deg).let { text(c, "$v", it.x, it.y, r * .105f, palette.ink) }
        }
        val deg = -130f + shown.coerceIn(0f, max.toFloat()) * 260f / max
        val tip = at(r * .88f, deg); val base = at(r * .3f, deg)
        p.style = Paint.Style.STROKE; p.strokeWidth = r * .035f; p.color = palette.accent
        c.drawLine(base.x, base.y, tip.x, tip.y, p)
        p.strokeWidth = r * .014f; c.drawCircle(cx, cy, r * .34f, p)
        text(c, label, cx, cy - r * .03f, r * .34f, ink, r * .58f)
        text(c, unit, cx, cy + r * .2f, r * .09f, palette.muted)
    }
}

class AnalogClockView(context: Context, private val palette: Palette) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val now = java.util.Calendar.getInstance()
        val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy) - 4f
        p.style = Paint.Style.FILL; p.color = palette.panel; c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE
        if (palette.line != 0) { p.strokeWidth = 2f; p.color = palette.line; c.drawCircle(cx, cy, r, p) }
        fun ray(deg: Float, a: Float, b: Float, width: Float, color: Int) {
            val t = Math.toRadians(deg.toDouble()); val sx = sin(t).toFloat(); val sy = -cos(t).toFloat()
            p.strokeWidth = r * width; p.color = color; c.drawLine(cx + sx * r * a, cy + sy * r * a, cx + sx * r * b, cy + sy * r * b, p)
        }
        for (i in 0 until 60) ray(i * 6f, .95f, if (i % 5 == 0) .84f else .91f, if (i % 5 == 0) .022f else .008f, if (i % 15 == 0) palette.accent else palette.ink)
        val m = now.get(java.util.Calendar.MINUTE); val h = now.get(java.util.Calendar.HOUR)
        ray((h + m / 60f) * 30f, -.08f, .5f, .055f, palette.ink); ray(m * 6f, -.08f, .76f, .035f, palette.ink)
        ray(now.get(java.util.Calendar.SECOND) * 6f, -.14f, .8f, .013f, palette.accent)
        p.style = Paint.Style.FILL; p.color = palette.accent; c.drawCircle(cx, cy, r * .05f, p)
        contentDescription = "%02d:%02d".format(now.get(java.util.Calendar.HOUR_OF_DAY), m)
    }
}

/** Heading from GPS movement, so it needs no magnetic sensor and no calibration. */
class CompassView(context: Context, private val palette: Palette) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var heading: Float? = null
        set(v) { field = v; contentDescription = v?.let(::name) ?: "Direzione in attesa"; invalidate() }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val w = width.toFloat(); val v = heading
        p.textAlign = Paint.Align.CENTER; p.typeface = Themes.bold; p.style = Paint.Style.FILL
        p.color = palette.ink; p.textSize = minOf(h * .5f, w * .32f)
        c.drawText(v?.let(::name) ?: "–", w / 2, h * .52f, p)
        p.color = palette.muted; p.textSize = minOf(h * .2f, w * .15f)
        c.drawText(v?.let { "${it.toInt()}°" } ?: "in attesa", w / 2, h * .82f, p)
    }

    companion object {
        private val NAMES = listOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        fun name(deg: Float) = NAMES[(((deg % 360 + 360) % 360 + 22.5f) / 45).toInt() % 8]
    }
}
