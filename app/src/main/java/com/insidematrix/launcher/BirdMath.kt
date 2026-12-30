package com.insidematrix.launcher

import kotlin.math.*

/*
 * Ground is in metres with the car's centre at zero, x to the right, y forward, z up. Pictures go from 0 to 1 on
 * both axes, v downwards. Nothing here touches Android, so the whole calibration can be tested on its own.
 */
enum class Side(val title: String, val hx: Int, val hy: Int) {
    DAVANTI("Davanti", 0, 1), DIETRO("Dietro", 0, -1), SINISTRA("Specchio sinistro", -1, 0), DESTRA("Specchio destro", 1, 0);

    /** The two marks this camera should see: the one on the left of its picture, then the one on the right. */
    val sees get() = when (this) { DAVANTI -> 0 to 1; DIETRO -> 3 to 2; SINISTRA -> 2 to 0; DESTRA -> 1 to 3 }
}

val MARKS = listOf("davanti a sinistra", "davanti a destra", "dietro a sinistra", "dietro a destra")

/** Metres. [mark] is a square's side, [between] the free space between the two of a row, [front] and [rear] from the bumpers. */
data class CarSize(val length: Double = 4.03, val width: Double = 1.69, val mark: Double = 1.0, val between: Double = 2.4, val front: Double = .3, val rear: Double = .3) {
    fun centre(i: Int): DoubleArray {
        val x = (between + mark) / 2 * if (i % 2 == 0) -1 else 1
        return doubleArrayOf(x, if (i < 2) length / 2 + front + mark / 2 else -length / 2 - rear - mark / 2)
    }

    /** Clockwise from above, starting far left. [move] is a shift in x and y and a turn. */
    fun corners(i: Int, move: DoubleArray = ZERO): List<DoubleArray> {
        val c = centre(i); val h = mark / 2; val co = cos(move[2]); val si = sin(move[2])
        return CORNERS.map { (a, b) -> doubleArrayOf(c[0] + move[0] + (a * co - b * si) * h, c[1] + move[1] + (a * si + b * co) * h) }
    }

    companion object { val ZERO = DoubleArray(3); private val CORNERS = listOf(-1 to 1, 1 to 1, 1 to -1, -1 to -1) }
}

/**
 * A wide lens somewhere on the car. [p] holds a turn away from the usual pose (3), the position (3), then the lens:
 * picture widths per radian, its bend, the centre (2) and how much taller than it should be the picture is.
 */
class Eye(val side: Side, val p: DoubleArray, val aspect: Double, val rim: Double = 9.0, val trim: DoubleArray = CarSize.ZERO) {
    /** Turns ground (x, y, 1) into right, down and forward as this camera sees them. Row by row. */
    val m: DoubleArray = run {
        val r = rotation(side, p)
        val q = DoubleArray(9)
        for (i in 0..2) { q[i * 3] = r[i * 3]; q[i * 3 + 1] = r[i * 3 + 1]; q[i * 3 + 2] = -(r[i * 3] * p[3] + r[i * 3 + 1] * p[4] + r[i * 3 + 2] * p[5]) }
        // The owner's touch-ups move the ground under the camera.
        val co = cos(trim[2]); val si = sin(trim[2])
        DoubleArray(9) { k -> val a = q[k / 3 * 3]; val b = q[k / 3 * 3 + 1]; val c = q[k / 3 * 3 + 2]; when (k % 3) { 0 -> a * co - b * si; 1 -> a * si + b * co; else -> c - a * trim[0] - b * trim[1] } }
    }

    fun see(x: Double, y: Double): DoubleArray {
        val a = m[0] * x + m[1] * y + m[2]; val b = m[3] * x + m[4] * y + m[5]; val c = m[6] * x + m[7] * y + m[8]
        val r = hypot(a, b); val t = atan2(r, c); val k = if (r < 1e-9) 0.0 else p[6] * (t + p[7] * t * t * t) / r
        return doubleArrayOf(p[8] + a * k, p[9] + b * k * aspect * p[10])
    }

    /** From straight ahead, in radians. */
    fun angle(x: Double, y: Double) = atan2(hypot(m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5]), m[6] * x + m[7] * y + m[8])

    /** Where on the ground a picture point is. Null for anything at or above the horizon. */
    fun ground(u: Double, v: Double): DoubleArray? {
        val x = u - p[8]; val y = (v - p[9]) / (aspect * p[10]); val rho = hypot(x, y)
        var t = rho / p[6]; repeat(8) { t -= (p[6] * (t + p[7] * t * t * t) - rho) / (p[6] * (1 + 3 * p[7] * t * t)) }
        if (t > PI * .95) return null
        val s = if (rho < 1e-9) 0.0 else sin(t) / rho; val dx = x * s; val dy = y * s; val dz = cos(t); val i = inverse
        // The ground point is where the ray meets it; a negative scale means it lies behind the ray.
        val k = i[6] * dx + i[7] * dy + i[8] * dz; if (k <= 1e-9) return null
        return doubleArrayOf((i[0] * dx + i[1] * dy + i[2] * dz) / k, (i[3] * dx + i[4] * dy + i[5] * dz) / k)
    }

    private val inverse by lazy(LazyThreadSafetyMode.NONE) {
        val d = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])
        doubleArrayOf(m[4] * m[8] - m[5] * m[7], m[2] * m[7] - m[1] * m[8], m[1] * m[5] - m[2] * m[4], m[5] * m[6] - m[3] * m[8], m[0] * m[8] - m[2] * m[6], m[2] * m[3] - m[0] * m[5],
            m[3] * m[7] - m[4] * m[6], m[1] * m[6] - m[0] * m[7], m[0] * m[4] - m[1] * m[3]).also { for (i in 0..8) it[i] /= d }
    }

    /** 1 where this camera's picture is usable, fading to 0 at its rim. */
    fun covers(x: Double, y: Double): Double {
        val t = angle(x, y); if (t > LIMIT) return 0.0
        val q = see(x, y); val edge = minOf(minOf(q[0], 1 - q[0]), minOf(q[1], 1 - q[1]))
        val r = hypot(q[0] - p[8], (q[1] - p[9]) / (aspect * p[10]))
        return smooth(0.0, .03, edge) * smooth(0.0, .03, rim - r) * smooth(0.0, .12, LIMIT - t)
    }

    companion object {
        const val LIMIT = 1.75
        fun smooth(a: Double, b: Double, x: Double): Double { val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }

        /** Looking outwards and 50 degrees down, then turned by p[0..2] around the camera's own axes. */
        fun rotation(side: Side, p: DoubleArray): DoubleArray {
            val co = cos(Math.toRadians(50.0)); val si = sin(Math.toRadians(50.0)); val hx = side.hx.toDouble(); val hy = side.hy.toDouble()
            val b = doubleArrayOf(hy, -hx, 0.0, -si * hx, -si * hy, -co, co * hx, co * hy, -si)
            val a = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]); if (a < 1e-12) return b
            val x = p[0] / a; val y = p[1] / a; val z = p[2] / a; val c = cos(a); val s = sin(a); val t = 1 - c
            val r = doubleArrayOf(t * x * x + c, t * x * y - s * z, t * x * z + s * y, t * x * y + s * z, t * y * y + c, t * y * z - s * x, t * x * z - s * y, t * y * z + s * x, t * z * z + c)
            return DoubleArray(9) { i -> (0..2).sumOf { r[i / 3 * 3 + it] * b[it * 3 + i % 3] } }
        }

        /** Where such a camera normally sits, before anything is known about this one. */
        fun usual(side: Side, car: CarSize, tilt: Double = 0.0, f: Double = .32): DoubleArray {
            val x = when (side) { Side.SINISTRA -> -car.width / 2 - .12; Side.DESTRA -> car.width / 2 + .12; else -> 0.0 }
            val y = when (side) { Side.DAVANTI -> car.length / 2; Side.DIETRO -> -car.length / 2; else -> car.length * .13 }
            val h = when (side) { Side.DAVANTI -> .6; Side.DIETRO -> .85; else -> .95 }
            return doubleArrayOf(tilt, 0.0, 0.0, x, y, h, f, 0.0, .5, .5, 1.0)
        }
    }
}

/** One mark as found in one picture: its four corners, clockwise. */
class Seen(val mark: Int, val corners: List<DoubleArray>)
/** [grey] is the picture itself when there is one, [w] pixels wide, for the second and finer look. */
class View(val side: Side, val aspect: Double, val seen: List<Seen>, val rim: Double = 9.0, val grey: IntArray? = null, val w: Int = 0)

object Calibrator {
    /** [pixels] is the mean miss in a picture 1000 wide; [seams] how far apart two cameras put the same mark, in metres. */
    class Result(val eyes: Map<Side, Eye>, val pixels: Map<Side, Double>, val seams: Map<Int, Double>, val moved: Map<Int, DoubleArray>) {
        val seam get() = seams.values.maxOrNull()
        val worst get() = pixels.values.maxOrNull() ?: 99.0
    }

    private const val PICTURE = .003
    private val SPREAD = doubleArrayOf(.6, .35, .35, .15, .3, .2, .08, .04, .04, .04, .12)
    private val SHIFT = doubleArrayOf(.06, .06, .035)

    /** Levenberg and Marquardt with slopes taken by hand: the problem is small, so plain is best. */
    fun fit(start: DoubleArray, steps: Int, miss: (DoubleArray) -> DoubleArray): Pair<DoubleArray, Double> {
        var x = start.copyOf(); var r = miss(x); var cost = r.sumOf { it * it }; var damp = 1e-2; val n = x.size
        for (step in 0 until steps) {
            val j = Array(n) { i -> val d = 1e-6; val y = x.copyOf(); y[i] += d; val q = miss(y); DoubleArray(r.size) { k -> (q[k] - r[k]) / d } }
            val a = Array(n) { i -> DoubleArray(n) }; val g = DoubleArray(n)
            for (i in 0 until n) { for (k in i until n) { var s = 0.0; for (q in r.indices) s += j[i][q] * j[k][q]; a[i][k] = s; a[k][i] = s }; var s = 0.0; for (q in r.indices) s += j[i][q] * r[q]; g[i] = s }
            var better = false
            for (t in 0..7) {
                val b = Array(n) { i -> DoubleArray(n + 1) { k -> if (k == n) -g[i] else if (k == i) a[i][i] * (1 + damp) + 1e-9 else a[i][k] } }
                val d = solve(b)
                if (d != null) {
                    val y = DoubleArray(n) { x[it] + d[it] }; val q = miss(y); val c = q.sumOf { it * it }
                    if (c < cost) { val gain = cost - c; x = y; r = q; cost = c; damp = max(damp / 5, 1e-9); better = gain > 1e-7 * (1 + c); break }
                }
                damp *= 6
            }
            if (!better) break
        }
        return x to cost
    }

    private fun solve(m: Array<DoubleArray>): DoubleArray? {
        val n = m.size
        for (c in 0 until n) {
            val p = (c until n).maxByOrNull { abs(m[it][c]) }!!; if (abs(m[p][c]) < 1e-14) return null
            val t = m[c]; m[c] = m[p]; m[p] = t
            for (r in c + 1 until n) { val k = m[r][c] / m[c][c]; if (k != 0.0) for (j in c..n) m[r][j] -= k * m[c][j] }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) { var s = m[r][n]; for (c in r + 1 until n) s -= m[r][c] * x[c]; x[r] = s / m[r][r] }
        return x
    }

    private fun picture(e: Eye, ground: List<DoubleArray>, seen: List<DoubleArray>): DoubleArray {
        val o = DoubleArray(ground.size * 2)
        ground.forEachIndexed { i, g -> val q = e.see(g[0], g[1]); o[i * 2] = (q[0] - seen[i][0]) / PICTURE; o[i * 2 + 1] = (q[1] - seen[i][1]) / e.aspect / PICTURE }
        return o
    }

    /** A square looks the same from four sides; starts the list at the corner that fits this camera best. */
    private fun align(e: Eye, ground: List<DoubleArray>, c: List<DoubleArray>): List<DoubleArray> {
        val want = ground.map { e.see(it[0], it[1]) }
        return (0..3).map { s -> List(4) { c[(it + s) % 4] } }.minByOrNull { l -> l.indices.sumOf { hypot(l[it][0] - want[it][0], l[it][1] - want[it][1]) } }!!
    }

    /** One camera on its own, trusting that the marks are where they should be. Lower is better. */
    fun alone(v: View, car: CarSize, quick: Boolean): Triple<DoubleArray, List<Seen>, Double> {
        var best: Triple<DoubleArray, List<Seen>, Double>? = null
        for (tilt in listOf(-.35, 0.0, .35)) for (f in if (quick) listOf(.33) else listOf(.26, .33, .42)) {
            val first = Eye.usual(v.side, car, tilt, f); val usual = Eye.usual(v.side, car)
            var seen = v.seen.map { Seen(it.mark, align(Eye(v.side, first, v.aspect), car.corners(it.mark), it.corners)) }
            var p = first; var cost = 0.0
            for (round in 0..1) {
                val s = seen
                val done = fit(p, if (quick) 10 else 40) { q -> val e = Eye(v.side, q, v.aspect)
                    s.fold(DoubleArray(11) { (q[it] - usual[it]) / SPREAD[it] }) { a, m -> a + picture(e, car.corners(m.mark), m.corners) } }
                p = done.first; cost = done.second
                val again = s.map { Seen(it.mark, align(Eye(v.side, p, v.aspect), car.corners(it.mark), it.corners)) }
                if (again.indices.all { again[it].corners[0] === s[it].corners[0] }) break
                seen = again
            }
            if (best == null || cost < best.third) best = Triple(p, seen, cost)
        }
        return best!!
    }

    /** Solves, looks at the marks again with what was learnt, and solves again. Marks in [byHand] stay where the owner put them. */
    fun refine(views: List<View>, car: CarSize, byHand: Set<Pair<Side, Int>> = emptySet(), look: Boolean = false): Pair<Result, List<View>> {
        val first = polish(views, solve(views, car), car, byHand); if (!look) return first
        val (r, v) = first
        // A mark that one camera missed but another placed: look for it near where it has to be.
        val more = v.map { x -> val e = r.eyes[x.side]; val gone = x.side.sees.toList().filter { m -> x.seen.none { it.mark == m } && m in r.moved }
            if (e == null || x.grey == null || gone.isEmpty()) return@map x
            val quads = Finder.find(x.grey, x.w, x.grey.size / x.w)
            View(x.side, x.aspect, x.seen + gone.mapNotNull { m ->
                val g = car.corners(m, r.moved.getValue(m)); val want = g.map { e.see(it[0], it[1]) }
                fun off(c: List<DoubleArray>) = c.indices.sumOf { hypot(c[it][0] - want[it][0], (c[it][1] - want[it][1]) / x.aspect) } / 4
                quads.map { align(e, g, it.corners) }.filter { c -> x.seen.none { s -> hypot(s.corners[0][0] - c[0][0], s.corners[0][1] - c[0][1]) < .03 } }.minByOrNull(::off)?.takeIf { off(it) < .09 }?.let { Seen(m, it) }
            }, x.rim, x.grey, x.w) }
        if (more.sumOf { it.seen.size } == v.sumOf { it.seen.size }) return first
        val next = polish(more, solve(more, car), car, byHand)
        return if (next.first.worst < 6) next else first
    }

    private fun polish(views: List<View>, start: Result, car: CarSize, byHand: Set<Pair<Side, Int>>): Pair<Result, List<View>> {
        var v = views; var r = start
        repeat(3) {
            val next = v.map { x -> val e = r.eyes[x.side]; if (e == null || x.grey == null) x else View(x.side, x.aspect, x.seen.map { s -> if (x.side to s.mark in byHand) s else Seen(s.mark, Finder.sharpen(x.grey, x.w, x.grey.size / x.w, e, s.corners)) }, x.rim, x.grey, x.w) }
            val n = solve(next, car); if (n.pixels.values.sum() > r.pixels.values.sum() * 1.02) return r to v
            v = next; r = n
        }
        return r to v
    }

    /** All cameras and all marks at once, so a mark laid a little off is moved instead of bending the picture. */
    fun solve(views: List<View>, car: CarSize): Result {
        val v = views.filter { it.seen.isNotEmpty() }
        val one = v.map { alone(it, car, false) }
        val marks = v.flatMap { x -> x.seen.map { it.mark } }.distinct().sorted()
        val start = one.flatMap { it.first.toList() }.toDoubleArray() + DoubleArray(marks.size * 3)
        val usual = v.map { Eye.usual(it.side, car) }
        val (x, _) = fit(start, 60) { q ->
            val out = ArrayList<Double>()
            val at = marks.withIndex().associate { (i, m) -> m to car.corners(m, q.copyOfRange(v.size * 11 + i * 3, v.size * 11 + i * 3 + 3)) }
            for (i in marks.indices) for (k in 0..2) out += q[v.size * 11 + i * 3 + k] / SHIFT[k]
            for (i in v.indices) {
                val p = q.copyOfRange(i * 11, i * 11 + 11); val e = Eye(v[i].side, p, v[i].aspect)
                for (k in 0..10) out += (p[k] - usual[i][k]) / SPREAD[k]
                // The four cameras of a kit share one lens model.
                if (i > 0) { out += (p[6] - q[6]) / .012; out += (p[7] - q[7]) / .012; out += (p[10] - q[10]) / .03 }
                for (s in one[i].second) picture(e, at.getValue(s.mark), s.corners).forEach { out += it }
            }
            out.toDoubleArray()
        }
        val eyes = v.indices.associate { v[it].side to Eye(v[it].side, x.copyOfRange(it * 11, it * 11 + 11), v[it].aspect, v[it].rim) }
        val moved = marks.withIndex().associate { (i, m) -> m to x.copyOfRange(v.size * 11 + i * 3, v.size * 11 + i * 3 + 3) }
        val px = v.indices.associate { i -> val e = eyes.getValue(v[i].side); val d = one[i].second.flatMap { s -> picture(e, car.corners(s.mark, moved.getValue(s.mark)), s.corners).toList() }; v[i].side to sqrt(d.sumOf { it * it } / (d.size / 2)) * PICTURE * 1000 }
        val seams = marks.mapNotNull { m ->
            val g = v.indices.mapNotNull { i -> one[i].second.firstOrNull { it.mark == m }?.corners?.map { c -> eyes.getValue(v[i].side).ground(c[0], c[1]) } }
            if (g.size < 2) null else m to (0..3).mapNotNull { k -> val a = g[0][k]; val b = g[1][k]; if (a == null || b == null) null else hypot(a[0] - b[0], a[1] - b[1]) }.average()
        }.toMap()
        return Result(eyes, px, seams, moved)
    }

    /** Picks, among the dark or light quadrilaterals of a picture, the two that can be this camera's marks. */
    fun choose(side: Side, aspect: Double, found: List<Finder.Quad>, car: CarSize): List<Seen> {
        val best = found.take(9); val (l, r) = side.sees
        class Try(val seen: List<Seen>, val cost: Double)
        val pairs = best.flatMap { a -> best.filter { b -> b !== a && b.dark == a.dark && a.middle[0] < b.middle[0] - .05 }.map { b -> a to b } }
            .map { (a, b) -> val s = listOf(Seen(l, a.corners), Seen(r, b.corners)); Try(s, alone(View(side, aspect, s), car, true).third) }.sortedBy { it.cost }.take(3)
            .map { Try(it.seen, alone(View(side, aspect, it.seen), car, false).third) }.minByOrNull { it.cost }
        // Marks may be off by a hand's width at this stage, so the bar is generous: about 2% of the picture.
        if (pairs != null && pairs.cost < 16 * 45.0) return pairs.seen
        return best.flatMap { q -> listOf(l, r).map { m -> Seen(m, q.corners) } }.map { Try(listOf(it), alone(View(side, aspect, listOf(it)), car, true).third) }.minByOrNull { it.cost }?.takeIf { it.cost < 40 }?.seen.orEmpty()
    }

    /**
     * How much of each camera goes into every spot of the view from above, as bytes, bottom row first. Near a corner two
     * cameras fade into each other; where one sees nothing the other takes over alone.
     */
    fun masks(eyes: Collection<Eye>, car: CarSize, ax: Double, ay: Double, w: Int, h: Int): Map<Side, ByteArray> {
        val out = eyes.associate { it.side to ByteArray(w * h) }
        for (j in 0 until h) for (i in 0 until w) {
            val x = ((i + .5) / w * 2 - 1) * ax; val y = ((j + .5) / h * 2 - 1) * ay
            val ox = abs(x) - car.width / 2; val oy = abs(y) - car.length / 2; if (ox < -.05 && oy < -.05) continue
            val d = Eye.smooth(-.3, .3, oy - ox)
            val k = eyes.map { e -> max(if (e.side.hy != 0) (if (y * e.side.hy > 0) d else 0.0) else if (x * e.side.hx > 0) 1 - d else 0.0, 4e-4) * e.covers(x, y) }
            val s = k.sum(); if (s < 1e-5) continue
            eyes.forEachIndexed { n, e -> out.getValue(e.side)[j * w + i] = (k[n] / s * 255 + .5).toInt().toByte() }
        }
        return out
    }
}
