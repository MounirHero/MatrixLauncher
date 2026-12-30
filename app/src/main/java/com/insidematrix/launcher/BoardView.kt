package com.insidematrix.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import kotlin.math.roundToInt

/** Lays the blocks out on the grid and, while editing, lets a finger move, resize and remove them. */
@SuppressLint("ViewConstructor")
class BoardView(context: Context, private val palette: Palette) : ViewGroup(context) {
    private val items = ArrayList<Pair<Slot, View>>()
    private val gap = context.dp(5)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handle = context.dp(56).toFloat()
    var editing = false
        set(v) { field = v; setWillNotDraw(false); invalidate() }
    var onChanged: () -> Unit = {}
    var onRemove: (Slot) -> Unit = {}

    val slots get() = items.map { it.first }

    fun add(slot: Slot, view: View) { items += slot to view; addView(view) }
    fun remove(slot: Slot) { items.firstOrNull { it.first === slot }?.let { items.remove(it); removeView(it.second) } }

    private fun rect(s: Slot): RectF {
        val cw = width / Slot.COLS.toFloat(); val ch = height / Slot.ROWS.toFloat()
        return RectF(s.x * cw + gap, s.y * ch + gap, (s.x + s.w) * cw - gap, (s.y + s.h) * ch - gap)
    }

    override fun onMeasure(w: Int, h: Int) {
        val pw = MeasureSpec.getSize(w); val ph = MeasureSpec.getSize(h)
        setMeasuredDimension(pw, ph)
        for ((s, v) in items) {
            v.measure(
                MeasureSpec.makeMeasureSpec((pw * s.w / Slot.COLS - 2 * gap).coerceAtLeast(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((ph * s.h / Slot.ROWS - 2 * gap).coerceAtLeast(0), MeasureSpec.EXACTLY)
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for ((s, v) in items) rect(s).let { v.layout(it.left.toInt(), it.top.toInt(), it.left.toInt() + v.measuredWidth, it.top.toInt() + v.measuredHeight) }
    }

    private var held: Slot? = null
    private var sizing = false
    private var downX = 0f
    private var downY = 0f
    private var from = Slot(Block.MAPPA, 0, 0, 3, 2)

    override fun onInterceptTouchEvent(e: MotionEvent) = editing

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = items.lastOrNull { rect(it.first).contains(e.x, e.y) } ?: return true
                val r = rect(hit.first)
                if (e.x > r.right - handle && e.y < r.top + handle && e.y < r.centerY()) { onRemove(hit.first); return true }
                sizing = e.x > r.right - handle && e.y > r.bottom - handle
                held = hit.first; from = hit.first.copy(); downX = e.x; downY = e.y
                items.remove(hit); items += hit; hit.second.bringToFront()
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> held?.let { s ->
                val dx = ((e.x - downX) / (width / Slot.COLS.toFloat())).roundToInt()
                val dy = ((e.y - downY) / (height / Slot.ROWS.toFloat())).roundToInt()
                if (sizing) { s.w = (from.w + dx).coerceIn(3, Slot.COLS - s.x); s.h = (from.h + dy).coerceIn(2, Slot.ROWS - s.y) }
                else { s.x = from.x + dx; s.y = from.y + dy; s.clamp() }
                requestLayout(); invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (held != null) { held = null; onChanged() }
        }
        return true
    }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        if (!editing) return
        val rad = context.dp(palette.radius).toFloat()
        for ((s, _) in items) {
            val r = rect(s)
            paint.style = Paint.Style.FILL; paint.color = Color.argb(70, 0, 0, 0); c.drawRoundRect(r, rad, rad, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = context.dp(if (s === held) 4 else 2).toFloat(); paint.color = palette.accent
            c.drawRoundRect(r, rad, rad, paint)
            paint.style = Paint.Style.FILL
            val k = context.dp(18).toFloat()
            knob(c, r.right - k, r.top + k, k * .8f); knob(c, r.right - k, r.bottom - k, k * .8f)
            paint.color = palette.onAccent; paint.strokeWidth = context.dp(3).toFloat(); val q = k * .32f
            c.drawLine(r.right - k - q, r.top + k - q, r.right - k + q, r.top + k + q, paint)
            c.drawLine(r.right - k + q, r.top + k - q, r.right - k - q, r.top + k + q, paint)
            c.drawLine(r.right - k - q, r.bottom - k - q, r.right - k + q, r.bottom - k + q, paint)
            c.drawLine(r.right - k + q, r.bottom - k + q, r.right - k + q, r.bottom - k - q * .4f, paint)
            c.drawLine(r.right - k + q, r.bottom - k + q, r.right - k - q * .4f, r.bottom - k + q, paint)
            paint.typeface = Themes.bold; paint.textSize = context.dp(16).toFloat(); paint.textAlign = Paint.Align.LEFT
            val tw = paint.measureText(s.block.title)
            paint.color = palette.accent; c.drawRoundRect(RectF(r.left + 6, r.top + 6, r.left + tw + context.dp(20), r.top + context.dp(30)), rad / 2, rad / 2, paint)
            paint.color = palette.onAccent; c.drawText(s.block.title, r.left + context.dp(10), r.top + context.dp(23), paint)
        }
    }

    private fun knob(c: Canvas, x: Float, y: Float, r: Float) { paint.color = palette.accent; c.drawCircle(x, y, r, paint) }
}

/** The interface in small, drawn from the very slots the home screen uses. */
@SuppressLint("ViewConstructor")
class PreviewView(context: Context, private val prefs: Prefs, private val palette: Palette,
                  private val slots: List<Slot>, private val map: MapMode, private val gauge: Gauge, private val clock: ClockKind) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL
        val clip = android.graphics.Path().apply { addRoundRect(RectF(0f, 0f, w, h), h * .06f, h * .06f, android.graphics.Path.Direction.CW) }
        c.save(); c.clipPath(clip)
        p.color = palette.ground; c.drawRect(0f, 0f, w, h, p)
        val bar = w * .08f
        val stage = when (prefs.rail) {
            Rail.SINISTRA -> RectF(bar, 0f, w, h); Rail.DESTRA -> RectF(0f, 0f, w - bar, h)
            Rail.SOTTO -> RectF(0f, 0f, w, h - bar); Rail.NASCOSTA -> RectF(0f, 0f, w, h)
        }
        if (map == MapMode.INTERA) map(c, stage)
        for (s in slots) {
            if (s.block == Block.MAPPA && map != MapMode.PARTE) continue
            val cw = stage.width() / Slot.COLS; val ch = stage.height() / Slot.ROWS; val g = h * .012f
            block(c, s.block, RectF(stage.left + s.x * cw + g, stage.top + s.y * ch + g, stage.left + (s.x + s.w) * cw - g, stage.top + (s.y + s.h) * ch - g), h)
        }
        if (prefs.rail != Rail.NASCOSTA) {
            p.color = palette.rail; val side = prefs.rail != Rail.SOTTO
            val r = when (prefs.rail) { Rail.SINISTRA -> RectF(0f, 0f, bar, h); Rail.DESTRA -> RectF(w - bar, 0f, w, h); else -> RectF(0f, h - bar, w, h) }
            c.drawRect(r, p)
            for (i in 0..4) {
                p.color = if (i == 0) palette.accent else palette.railInk
                val t = (i + .5f) / 5
                c.drawCircle(if (side) r.centerX() else w * t, if (side) h * t else r.centerY(), bar * .22f, p)
            }
        }
        c.restore()
        if (palette.amoled) { p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = palette.line; c.drawPath(clip, p) }
    }

    private fun map(c: Canvas, r: RectF) {
        c.save(); c.clipRect(r)
        p.style = Paint.Style.FILL; p.color = palette.track; c.drawRect(r, p)
        p.style = Paint.Style.STROKE; p.color = palette.muted; p.strokeWidth = r.height() * .015f + 1
        for (i in 1..4) { c.drawLine(r.left, r.top + r.height() * i / 5, r.right, r.top + r.height() * (i - .6f) / 5, p); c.drawLine(r.left + r.width() * i / 5, r.top, r.left + r.width() * (i - .5f) / 5, r.bottom, p) }
        p.color = palette.accent; p.strokeWidth = r.height() * .04f + 2
        c.drawLine(r.centerX(), r.bottom, r.left + r.width() * .6f, r.top, p)
        c.restore(); p.style = Paint.Style.FILL
    }

    private fun bar(c: Canvas, l: Float, t: Float, w: Float, h: Float, color: Int) { p.color = color; c.drawRoundRect(RectF(l, t, l + w, t + h), h / 2, h / 2, p) }

    private fun block(c: Canvas, b: Block, r: RectF, h: Float) {
        val rad = context.dp(palette.radius) * h / resources.displayMetrics.heightPixels.coerceAtLeast(1)
        if (b == Block.MAPPA) { map(c, r); return }
        val round = b == Block.VELOCITA && gauge == Gauge.LANCETTA || b == Block.OROLOGIO && clock == ClockKind.ANALOGICO
        p.style = Paint.Style.FILL; p.color = if (b == Block.SVOLTA) palette.accent else palette.panel
        if (!round) c.drawRoundRect(r, rad, rad, p)
        if (palette.line != 0 && !round) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = palette.line; c.drawRoundRect(r, rad, rad, p); p.style = Paint.Style.FILL }
        val cx = r.centerX(); val cy = r.centerY(); val m = minOf(r.width(), r.height())
        fun text(s: String, size: Float, color: Int) {
            p.typeface = Themes.bold; p.textAlign = Paint.Align.CENTER; p.color = color; p.textSize = size
            c.drawText(s, cx, cy - (p.ascent() + p.descent()) / 2, p)
        }
        when (b) {
            Block.VELOCITA, Block.OROLOGIO -> if (round) {
                p.color = palette.panel; c.drawCircle(cx, cy, m / 2, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = m * .05f; p.color = palette.track; c.drawCircle(cx, cy, m * .45f, p)
                p.color = palette.accent; c.drawLine(cx, cy, cx - m * .27f, cy - m * .22f, p); p.style = Paint.Style.FILL
            } else if (b == Block.OROLOGIO) text("14:32", m * .6f, palette.ink)
            else {
                text("87", m * if (gauge == Gauge.CIFRE) .8f else .45f, palette.ink)
                if (gauge == Gauge.BARRA || gauge == Gauge.NASTRO) bar(c, r.left + r.width() * .1f, r.bottom - m * .2f, r.width() * .5f, m * .09f, palette.accent)
                if (gauge == Gauge.ARCO) { p.style = Paint.Style.STROKE; p.strokeWidth = m * .08f; p.color = palette.accent; c.drawArc(RectF(cx - m * .4f, cy - m * .4f, cx + m * .4f, cy + m * .4f), 140f, 170f, false, p); p.style = Paint.Style.FILL }
            }
            Block.MUSICA -> {
                p.color = palette.accent; c.drawRect(r.left + m * .15f, r.top + m * .15f, r.left + m * .55f, r.top + m * .55f, p)
                bar(c, r.left + m * .7f, r.top + m * .22f, r.width() - m * .9f, m * .09f + 1, palette.ink); bar(c, r.left + m * .7f, r.top + m * .42f, (r.width() - m * .9f) * .6f, m * .07f + 1, palette.muted)
            }
            Block.SVOLTA -> { p.strokeWidth = m * .1f; p.color = palette.onAccent; c.drawLine(r.left + m * .4f, r.bottom - m * .2f, r.left + m * .4f, cy, p); c.drawLine(r.left + m * .4f, cy, r.left + m * .75f, cy, p); bar(c, r.left + m, cy - m * .08f, (r.width() - m * 1.3f).coerceAtLeast(1f), m * .14f, palette.onAccent) }
            Block.TELEFONO -> { bar(c, r.left + m * .25f, cy - m * .07f, r.width() * .4f, m * .14f, palette.ink); p.color = palette.accent; c.drawRoundRect(RectF(r.right - r.width() * .32f, r.top + m * .2f, r.right - m * .2f, r.bottom - m * .2f), rad / 2, rad / 2, p) }
            Block.VIAGGIO -> for (i in 0..2) bar(c, r.left + r.width() * (.08f + i * .31f), cy - m * .08f, r.width() * .2f, m * .16f, if (i == 0) palette.ink else palette.muted)
            Block.AUTO -> for (i in 0..3) { bar(c, r.left + r.width() * (.06f + i * .235f), cy - m * .16f, r.width() * .17f, m * .16f, palette.ink); bar(c, r.left + r.width() * (.06f + i * .235f), cy + m * .1f, r.width() * .12f, m * .1f, palette.muted) }
            Block.BUSSOLA -> text("NE", m * .5f, palette.ink)
            Block.APP -> for (i in 0..3) { p.color = if (i == 0) palette.accent else palette.muted; c.drawCircle(r.left + r.width() * (i + .5f) / 4, cy, m * .26f, p) }
            Block.WIDGET -> text("Widget", m * .28f, palette.muted)
            Block.MAPPA -> Unit
        }
    }

    companion object {
        fun of(context: Context, prefs: Prefs, style: Style, palette: Palette) =
            if (style == prefs.style) PreviewView(context, prefs, palette, prefs.slots(style), prefs.mapMode, prefs.gauge, prefs.clock)
            else PreviewView(context, prefs, palette, prefs.slots(style), style.map, style.gauge, style.clock)
    }
}
