package com.insidematrix.launcher

import kotlin.math.*

/** Finds squares lying on the ground in a wide-angle picture, whatever their size, turn or bend. */
object Finder {
    class Quad(val corners: List<DoubleArray>, val dark: Boolean, val score: Double) { val middle = doubleArrayOf(corners.sumOf { it[0] } / 4, corners.sumOf { it[1] } / 4) }

    /** [g] is brightness, 0 to 255, row by row. Best first. */
    fun find(g: IntArray, w: Int, h: Int): List<Quad> {
        val all = ArrayList<Quad>()
        for (dark in listOf(true, false)) { val p = if (dark) g else IntArray(g.size) { 255 - g[it] }; for (t in 28..208 step 12) scan(p, w, h, t, dark, all) }
        // The same square comes out at many brightness levels; one that lasts is more likely real.
        val groups = ArrayList<MutableList<Quad>>()
        for (q in all) (groups.firstOrNull { hypot(it[0].middle[0] - q.middle[0], it[0].middle[1] - q.middle[1]) < .02 && it[0].dark == q.dark } ?: ArrayList<Quad>().also { groups += it }) += q
        return groups.map { l -> val b = l.maxByOrNull { it.score }!!; Quad(b.corners, b.dark, b.score * min(l.size, 6)) }.sortedByDescending { it.score }.take(14)
    }

    private fun scan(g: IntArray, w: Int, h: Int, t: Int, dark: Boolean, into: MutableList<Quad>) {
        val done = BooleanArray(w * h); val stack = IntArray(w * h); val low = w * h / 2500; val high = w * h / 7
        for (s in g.indices) {
            if (done[s] || g[s] >= t) continue
            var top = 0; var n = 0; stack[top++] = s; done[s] = true; var edge = false; val rim = ArrayList<Int>()
            while (top > 0) {
                val k = stack[--top]; n++; val x = k % w; val y = k / w
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) { edge = true; continue }
                var out = false
                for (d in intArrayOf(-1, 1, -w, w)) { val q = k + d; if (g[q] >= t) out = true else if (!done[q]) { done[q] = true; stack[top++] = q } }
                if (out) rim += k
            }
            if (edge || n < low || n > high) continue
            shape(g, w, h, t, rim, n, dark)?.let { into += it }
        }
    }

    /** A plain wide lens, good enough to make straight edges look straight in a patch of the picture. */
    private fun ray(u: Double, v: Double, a: Double): DoubleArray { val x = u - .5; val y = (v - .5) / a; val r = hypot(x, y); val t = r / .32; val k = if (r < 1e-9) 0.0 else sin(t) / r; return doubleArrayOf(x * k, y * k, cos(t)) }

    private fun shape(g: IntArray, w: Int, h: Int, t: Int, rim: List<Int>, area: Int, dark: Boolean): Quad? {
        val a = w / h.toDouble(); var light = 0.0
        // Where the brightness crosses the threshold between two pixels, not at the pixel itself.
        val pts = ArrayList<DoubleArray>()
        for (k in rim) for (d in intArrayOf(-1, 1, -w, w)) { val o = g[k + d]; if (o < t) continue
            val f = (t - g[k]).toDouble() / (o - g[k]); light += g[(k + d * 3).coerceIn(0, g.size - 1)] - g[k]
            pts += doubleArrayOf((k % w + .5 + (if (abs(d) == 1) d * f else 0.0)) / w, (k / w + .5 + (if (abs(d) == w) d / w * f else 0.0)) / h) }
        if (pts.size < 24 || light / pts.size < 22) return null
        val rays = pts.map { ray(it[0], it[1], a) }
        val z = DoubleArray(3) { i -> rays.sumOf { it[i] } }.let { v -> val n = sqrt(v.sumOf { it * it }); DoubleArray(3) { v[it] / n } }
        val x = (if (abs(z[1]) < .9) doubleArrayOf(z[2], 0.0, -z[0]) else doubleArrayOf(0.0, z[2], -z[1])).let { v -> val n = sqrt(v.sumOf { it * it }); DoubleArray(3) { v[it] / n } }
        val y = doubleArrayOf(z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0])
        fun dot(p: DoubleArray, q: DoubleArray) = p[0] * q[0] + p[1] * q[1] + p[2] * q[2]
        val flat = rays.map { r -> val c = dot(r, z); if (c < .2) return null; doubleArrayOf(dot(r, x) / c, dot(r, y) / c) }
        // Outermost points in 28 directions, and the largest quadrilateral among them.
        val hull = (0 until 28).map { i -> val an = i * PI / 14; val cx = cos(an); val cy = sin(an); flat.maxByOrNull { it[0] * cx + it[1] * cy }!! }.distinct()
        fun size(q: List<DoubleArray>): Double { var s = 0.0; for (i in q.indices) { val m = q[i]; val n = q[(i + 1) % q.size]; s += m[0] * n[1] - m[1] * n[0] }; return s / 2 }
        val whole = size(hull); if (hull.size < 4 || whole <= 0) return null
        var best = 0.0; var q = listOf<DoubleArray>()
        for (i in hull.indices) for (k in i + 2 until hull.size) {
            val p = hull[i]; val r = hull[k]
            fun far(range: List<Int>) = range.maxByOrNull { abs((r[0] - p[0]) * (hull[it][1] - p[1]) - (r[1] - p[1]) * (hull[it][0] - p[0])) }
            val m = far((i + 1 until k).toList()) ?: continue; val n = far((k + 1 until hull.size).toList() + (0 until i).toList()) ?: continue
            val c = listOf(p, hull[m], r, hull[n]); val s = size(c); if (s > best) { best = s; q = c }
        }
        if (q.isEmpty() || best < whole * .88) return null
        val sides = q.indices.map { hypot(q[(it + 1) % 4][0] - q[it][0], q[(it + 1) % 4][1] - q[it][1]) }
        if (sides.minOrNull()!! < sides.maxOrNull()!! * .1) return null
        // A straight line through each edge, leaving out the corners, which are always rounded a little.
        var miss = 0.0; var used = 0
        val lines = q.indices.map { i ->
            val p = q[i]; val n = q[(i + 1) % 4]; val dx = (n[0] - p[0]) / sides[i]; val dy = (n[1] - p[1]) / sides[i]
            val near = flat.filter { val s = ((it[0] - p[0]) * dx + (it[1] - p[1]) * dy) / sides[i]; s in .12..(.88) && abs((it[0] - p[0]) * dy - (it[1] - p[1]) * dx) < sides.minOrNull()!! * .16 }
            if (near.size < 4) return null
            val mx = near.sumOf { it[0] } / near.size; val my = near.sumOf { it[1] } / near.size
            val sxx = near.sumOf { (it[0] - mx).pow(2) }; val syy = near.sumOf { (it[1] - my).pow(2) }; val sxy = near.sumOf { (it[0] - mx) * (it[1] - my) }
            val an = .5 * atan2(2 * sxy, sxx - syy); val nx = -sin(an); val ny = cos(an)
            near.forEach { miss += abs((it[0] - mx) * nx + (it[1] - my) * ny) }; used += near.size
            doubleArrayOf(nx, ny, nx * mx + ny * my)
        }
        val rough = miss / used / sides.average(); if (rough > .022 || used < flat.size * .55) return null
        val c = q.indices.map { i ->
            val m = lines[(i + 3) % 4]; val n = lines[i]; val d = m[0] * n[1] - m[1] * n[0]; if (abs(d) < .05) return null
            doubleArrayOf((m[2] * n[1] - m[1] * n[2]) / d, (m[0] * n[2] - m[2] * n[0]) / d)
        }
        if (c.indices.any { hypot(c[it][0] - q[it][0], c[it][1] - q[it][1]) > sides.minOrNull()!! * .3 }) return null
        val back = c.map { p ->
            val r = DoubleArray(3) { z[it] + x[it] * p[0] + y[it] * p[1] }; val e = hypot(r[0], r[1]); val k = if (e < 1e-9) 0.0 else .32 * atan2(e, r[2]) / e
            doubleArrayOf(.5 + r[0] * k, .5 + r[1] * k * a)
        }
        val turned = if (size(back) < 0) back.reversed() else back
        // Filled, not an outline or a letter.
        if (area < abs(size(turned)) * w * h * .8) return null
        return Quad(turned, dark, light / pts.size / 100 * (1 - rough / .022 * .6))
    }

    /**
     * Second look at a mark once the camera is nearly known: walks along its edges on the ground, where they really are
     * straight, and reads off where dark turns to light. Gives back the old corners when the picture is not clear enough.
     */
    fun sharpen(g: IntArray, w: Int, h: Int, e: Eye, c: List<DoubleArray>): List<DoubleArray> {
        fun at(p: DoubleArray): Double? {
            val q = e.see(p[0], p[1]); val x = q[0] * w - .5; val y = q[1] * h - .5; val i = floor(x).toInt(); val j = floor(y).toInt()
            if (i < 0 || j < 0 || i >= w - 1 || j >= h - 1) return null
            val a = x - i; val b = y - j; return (g[j * w + i] * (1 - a) + g[j * w + i + 1] * a) * (1 - b) + (g[(j + 1) * w + i] * (1 - a) + g[(j + 1) * w + i + 1] * a) * b
        }
        val q = c.map { e.ground(it[0], it[1]) ?: return c }
        val lines = q.indices.map { i ->
            val a = q[i]; val b = q[(i + 1) % 4]; val l = hypot(b[0] - a[0], b[1] - a[1]); if (l < .2) return c
            val dx = (b[0] - a[0]) / l; val dy = (b[1] - a[1]) / l; val nx = -dy; val ny = dx // outwards, going clockwise
            val pts = ArrayList<DoubleArray>()
            for (k in 0..27) {
                val s = l * (.1 + .8 * k / 27); fun p(o: Double) = doubleArrayOf(a[0] + dx * s + nx * o, a[1] + dy * s + ny * o)
                val row = (-14..14).map { at(p(it * .01)) }; if (row.any { it == null }) continue
                val inside = (row[0]!! + row[1]!! + row[2]!!) / 3; val outside = (row[28]!! + row[27]!! + row[26]!!) / 3; if (abs(outside - inside) < 18) continue
                val mid = (inside + outside) / 2; val up = outside > inside
                val z = (0 until 28).filter { (row[it]!! < mid) == up && (row[it + 1]!! < mid) != up }.minByOrNull { abs(it - 14) } ?: continue
                pts += p((z - 14 + (mid - row[z]!!) / (row[z + 1]!! - row[z]!!)) * .01)
            }
            if (pts.size < 10) return c
            fun line(l: List<DoubleArray>): DoubleArray { val mx = l.sumOf { it[0] } / l.size; val my = l.sumOf { it[1] } / l.size
                val an = .5 * atan2(2 * l.sumOf { (it[0] - mx) * (it[1] - my) }, l.sumOf { (it[0] - mx).pow(2) - (it[1] - my).pow(2) }); return doubleArrayOf(-sin(an), cos(an), -sin(an) * mx + cos(an) * my) }
            val first = line(pts); line(pts.sortedBy { abs(it[0] * first[0] + it[1] * first[1] - first[2]) }.take(pts.size * 4 / 5))
        }
        return q.indices.map { i ->
            val m = lines[(i + 3) % 4]; val n = lines[i]; val d = m[0] * n[1] - m[1] * n[0]; if (abs(d) < .3) return c
            val x = (m[2] * n[1] - m[1] * n[2]) / d; val y = (m[0] * n[2] - m[2] * n[0]) / d; if (hypot(x - q[i][0], y - q[i][1]) > .2) return c
            e.see(x, y)
        }
    }

    /** Radius, in picture widths, of the round image many of these lenses leave on a black frame. */
    fun rim(g: IntArray, w: Int, h: Int): Double {
        for (i in 72 downTo 30) {
            var lit = 0; var n = 0
            for (k in 0 until 180) { val a = k * PI / 90; val x = (w * (.5 + i / 100.0 * cos(a))).toInt(); val y = (h / 2.0 + w * i / 100.0 * sin(a)).toInt(); if (x in 0 until w && y in 0 until h) { n++; if (g[y * w + x] > 30) lit++ } }
            if (n > 8 && lit > n * .6) return if (i >= 71) 9.0 else i / 100.0
        }
        return 9.0
    }
}

/** A made-up car park, to learn the procedure at home and to check the maths against a known answer. */
object Demo {
    val car = CarSize()
    /** Marks laid by a hurried person: a few centimetres and degrees off. */
    val laid = listOf(doubleArrayOf(.05, -.04, .03), doubleArrayOf(-.03, .05, -.02), doubleArrayOf(.04, .03, -.03), doubleArrayOf(-.05, -.03, .02))
    fun eye(s: Side, aspect: Double): Eye {
        val o = s.ordinal
        return Eye(s, Eye.usual(s, car).also { val d = OFF[o]; for (i in 0..10) it[i] += d[i] }, aspect, .5)
    }
    private val OFF = listOf(
        doubleArrayOf(.20, .05, .04, .05, .05, .05, -.012, .010, .008, -.006, .0), doubleArrayOf(-.12, -.06, -.05, -.08, -.03, .06, -.010, .012, -.01, .012, .0),
        doubleArrayOf(-.25, .14, .06, -.03, .10, .02, -.011, .011, .004, .01, .0), doubleArrayOf(-.18, -.12, -.05, .04, .12, -.03, -.013, .009, -.006, .004, .0))

    fun picture(s: Side, w: Int, h: Int): IntArray {
        val e = eye(s, w / h.toDouble()); val quads = (0..3).map { car.corners(it, laid[it]) }
        val out = IntArray(w * h)
        fun hash(a: Int, b: Int): Int { var k = a * 374761393 + b * 668265263; k = (k xor (k ushr 13)) * 1274126177; return (k xor (k ushr 16)) and 255 }
        fun shade(x: Double, y: Double): Int {
            if (abs(x) < car.width / 2 && abs(y) < car.length / 2) return 0x24303C
            for (q in quads) {
                var inside = true
                for (i in 0..3) { val a = q[i]; val b = q[(i + 1) % 4]; if ((b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]) > 0) { inside = false; break } }
                if (inside) return 0x17171A
            }
            if (hypot(x - 1.9, y - .4) < .3) return 0x3A3A3A                                // a manhole cover
            if (abs(x + 2.95) < .06 || abs(x - 2.95) < .06) return 0xE9E9E2                 // parking lines
            if (abs(y - 5.2) < .06) return 0xE9E9E2
            if (x > 4.3) return 0x5E7F45
            val v = 142 + hash((x * 60).toInt() + 900, (y * 60).toInt() + 900) / 14; return v shl 16 or (v shl 8) or (v - 4)
        }
        for (j in 0 until h) for (i in 0 until w) {
            var r = 0; var gr = 0; var b = 0
            for (k in 0..3) {
                val u = (i + .25 + .5 * (k and 1)) / w; val v = (j + .25 + .5 * (k shr 1)) / h
                val c = if (hypot(u - .5, (v - .5) * h / w) > .49) 0 else e.ground(u, v)?.let { if (hypot(it[0], it[1]) > 30) 0xAEB8B4 else shade(it[0], it[1]) } ?: 0xC9DCE8
                r += c shr 16 and 255; gr += c shr 8 and 255; b += c and 255
            }
            out[j * w + i] = 0xFF000000.toInt() or (r / 4 shl 16) or (gr / 4 shl 8) or (b / 4)
        }
        return out
    }

    fun grey(p: IntArray) = IntArray(p.size) { val c = p[it]; ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 }
}
