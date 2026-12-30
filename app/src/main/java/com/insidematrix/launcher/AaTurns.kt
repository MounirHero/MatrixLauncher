package com.insidematrix.launcher

import android.graphics.*
import com.andrerinas.openheadunit.aap.NightOverlayState.Navigation
import com.andrerinas.openheadunit.aap.NightOverlayState.NavigationIcon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.cos
import kotlin.math.sin

/** Turns coming from the phone's navigation inside Android Auto, whichever app is guiding. */
object AaTurns {
    val turn = MutableStateFlow<Turn?>(null)

    @JvmStatic
    fun publish(n: Navigation?, arrival: String?) {
        turn.value = n?.let {
            val where = listOfNotNull(it.road, it.details?.takeIf(String::isNotBlank)).joinToString(", ")
            val at = arrival?.takeIf(String::isNotBlank)?.let { a -> "Arrivo $a" }
            Turn(it.distanceMeters?.let(::distance) ?: it.maneuver, listOfNotNull(where.ifEmpty { if (it.distanceMeters != null) it.maneuver else null }, at).joinToString("\n"), arrow(it.icon))
        }
    }

    fun distance(m: Int) = when { m < 20 -> "Ora"; m < 1000 -> "${(m + 5) / 10 * 10} m"; m < 10_000 -> "%.1f km".format(m / 1000f); else -> "${(m + 500) / 1000} km" }

    /** White line art, tinted by nobody: it sits on the accent colour. */
    fun arrow(i: NavigationIcon?): Bitmap {
        val s = 120; val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 13f; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND; setShadowLayer(3f, 0f, 0f, 0x80000000.toInt()) }
        val n = i?.name ?: "STRAIGHT"
        val angle = when { "U_TURN" in n -> 180.0; "SHARP" in n -> 135.0; "SLIGHT" in n || "FORK" in n || "RAMP" in n || "KEEP" in n -> 40.0; "LEFT" in n || "RIGHT" in n -> 90.0; else -> 0.0 } * if ("LEFT" in n) -1 else 1
        when {
            "ROUNDABOUT" in n -> { c.drawCircle(48f, 62f, 20f, p); c.drawLine(48f, 82f, 48f, 112f, p); c.drawLine(63f, 47f, 94f, 16f, p); head(c, p, 94f, 16f, 45.0) }
            "DEST" in n || "ARRIV" in n -> { c.drawPath(Path().apply { moveTo(40f, 110f); lineTo(40f, 14f); lineTo(92f, 32f); lineTo(40f, 52f) }, p) }
            angle == 180.0 || angle == -180.0 -> { val d = if (angle < 0) -1 else 1; c.drawPath(Path().apply { moveTo(60f - 24 * d, 110f); lineTo(60f - 24 * d, 48f); cubicTo(60f - 24 * d, 8f, 60f + 24 * d, 8f, 60f + 24 * d, 48f); lineTo(60f + 24 * d, 76f) }, p); head(c, p, 60f + 24 * d, 84f, 180.0) }
            else -> {
                val a = Math.toRadians(angle); val x = 60f - 20 * sin(a).toFloat(); val y = 62f
                val ex = x + 42 * sin(a).toFloat(); val ey = y - 42 * cos(a).toFloat()
                c.drawPath(Path().apply { moveTo(x, 112f); lineTo(x, y); lineTo(ex, ey) }, p); head(c, p, ex, ey, angle)
            }
        }
        return b
    }

    private fun head(c: Canvas, p: Paint, x: Float, y: Float, deg: Double) {
        c.save(); c.translate(x, y); c.rotate(deg.toFloat())
        c.drawPath(Path().apply { moveTo(-20f, 16f); lineTo(0f, -6f); lineTo(20f, 16f) }, p); c.restore()
    }
}
