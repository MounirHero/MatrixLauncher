package com.insidematrix.launcher

import kotlin.math.*

/**
 * One wide camera seen as ground. Picture coordinates go from 0 to 1 on both axes, ground is in metres with
 * the car's centre at zero, x to the right and y forward.
 */
class Lens(val fov: Double, val cx: Double = .5, val cy: Double = .5, val aspect: Double = 16 / 9.0) {
    /** Picture widths per radian: these lenses keep angles, not straight lines. */
    val f = .5 / Math.toRadians(fov / 2)

    /** Straightens a picture point. Null beyond what a flat picture can hold. */
    fun flat(u: Double, v: Double): DoubleArray? {
        val x = u - cx; val y = (v - cy) / aspect; val r = hypot(x, y); val a = r / f
        if (a > Math.toRadians(87.0)) return null
        val k = if (r < 1e-9) 1 / f else tan(a) / r
        return doubleArrayOf(x * k, y * k)
    }

    fun bend(x: Double, y: Double): DoubleArray {
        val r = hypot(x, y); val k = if (r < 1e-9) f else f * atan(r) / r
        return doubleArrayOf(cx + x * k, cy + y * k * aspect)
    }
}

object BirdMath {
    /** 3 by 3, row by row, taking each of four [from] points to its [to] point. Null when they do not form a real quadrilateral. */
    fun homography(from: List<DoubleArray>, to: List<DoubleArray>): DoubleArray? {
        val m = Array(8) { DoubleArray(9) }
        for (i in 0..3) {
            val (x, y) = from[i]; val (u, v) = to[i]
            m[i * 2] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            m[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (c in 0..7) {
            val p = (c..7).maxByOrNull { abs(m[it][c]) }!!
            if (abs(m[p][c]) < 1e-9) return null
            val t = m[c]; m[c] = m[p]; m[p] = t
            for (r in 0..7) if (r != c) { val k = m[r][c] / m[c][c]; if (k != 0.0) for (j in c..8) m[r][j] -= k * m[c][j] }
        }
        val h = DoubleArray(9) { if (it == 8) 1.0 else m[it][8] / m[it][it] }
        // In front of the camera must mean a positive third value, or the view shows up mirrored behind it.
        val z = from.map { h[6] * it[0] + h[7] * it[1] + h[8] }
        if (z.any { it * z[0] <= 0 }) return null
        return if (z[0] < 0) DoubleArray(9) { -h[it] } else h
    }

    fun apply(h: DoubleArray, x: Double, y: Double): DoubleArray? {
        val w = h[6] * x + h[7] * y + h[8]
        return if (w <= 1e-9) null else doubleArrayOf((h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w)
    }

    /** Ground corners of the marks for each side: far left, far right, near right, near left, as that camera sees them. */
    fun marks(side: Side, car: CarSize): List<DoubleArray> {
        val hw = car.width / 2; val hl = car.length / 2; val d = car.gap; val b = car.gap + car.depth; val m = car.span / 2
        return when (side) {
            Side.DAVANTI -> listOf(doubleArrayOf(-m, hl + b), doubleArrayOf(m, hl + b), doubleArrayOf(m, hl + d), doubleArrayOf(-m, hl + d))
            Side.DIETRO -> listOf(doubleArrayOf(m, -hl - b), doubleArrayOf(-m, -hl - b), doubleArrayOf(-m, -hl - d), doubleArrayOf(m, -hl - d))
            Side.SINISTRA -> listOf(doubleArrayOf(-hw - b, -m), doubleArrayOf(-hw - b, m), doubleArrayOf(-hw - d, m), doubleArrayOf(-hw - d, -m))
            Side.DESTRA -> listOf(doubleArrayOf(hw + b, m), doubleArrayOf(hw + b, -m), doubleArrayOf(hw + d, -m), doubleArrayOf(hw + d, m))
        }
    }

    fun solve(lens: Lens, side: Side, car: CarSize, points: List<DoubleArray>): DoubleArray? {
        val flat = points.map { lens.flat(it[0], it[1]) ?: return null }
        return homography(marks(side, car), flat)
    }
}

enum class Side(val title: String) { DAVANTI("Davanti"), DIETRO("Dietro"), SINISTRA("Specchio sinistro"), DESTRA("Specchio destro") }

/** Metres. [gap] is from the body to the nearer marks, [depth] between the two rows, [span] between marks in a row. */
data class CarSize(val length: Double = 4.4, val width: Double = 1.8, val gap: Double = .5, val depth: Double = 1.0, val span: Double = 1.6)
