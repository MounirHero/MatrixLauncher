package com.insidematrix.launcher

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random

class BirdTest {
    private val w = 640; private val h = 360; private val a = w / h.toDouble()

    @Test fun groundAndPictureAgree() {
        for (s in Side.values()) { val e = Demo.eye(s, a)
            for (i in Demo.car.let { s.sees.toList() }) for (c in Demo.car.corners(i)) { val q = e.see(c[0], c[1]); val g = e.ground(q[0], q[1])!!; assertEquals(c[0], g[0], 1e-6); assertEquals(c[1], g[1], 1e-6) } }
        val t = Eye(Side.DAVANTI, Demo.eye(Side.DAVANTI, a).p, a, 9.0, doubleArrayOf(.1, -.05, .04)); val q = t.see(.6, 3.0); val g = t.ground(q[0], q[1])!!
        assertEquals(.6, g[0], 1e-6); assertEquals(3.0, g[1], 1e-6)
    }

    /** Pictures in, calibration out, compared with the cameras that took the pictures. */
    private fun run(noise: Int, change: (Side, IntArray) -> IntArray = { _, g -> g }): Calibrator.Result {
        val rnd = Random(3)
        val views = Side.values().map { s ->
            val g = change(s, Demo.grey(Demo.picture(s, w, h))).let { p -> IntArray(p.size) { (p[it] + rnd.nextInt(-noise, noise + 1)).coerceIn(0, 255) } }
            val t0 = System.nanoTime(); val found = Finder.find(g, w, h); val t1 = System.nanoTime(); val seen = Calibrator.choose(s, a, found, Demo.car)
            println("$s: ${found.size} quads ${(t1 - t0) / 1000000} ms, chosen ${seen.map { it.mark }} ${(System.nanoTime() - t1) / 1000000} ms, rim ${Finder.rim(g, w, h)}")
            View(s, a, seen, Finder.rim(g, w, h), g, w)
        }
        val t = System.nanoTime(); val r = Calibrator.refine(views, Demo.car).first
        println("solve ${(System.nanoTime() - t) / 1000000} ms, px ${r.pixels}, seams ${r.seams}, moved ${r.moved.mapValues { it.value.toList() }}")
        return r
    }

    /** The largest distance between two cameras' idea of the same spot, all along the corners where they meet. */
    private fun tear(r: Calibrator.Result): Double {
        var worst = 0.0
        for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) for (k in 1..12) {
            val x = sx * (Demo.car.width / 2 + k * .12); val y = sy * (Demo.car.length / 2 + k * .12)
            val m = r.eyes[if (sy > 0) Side.DAVANTI else Side.DIETRO] ?: continue; val n = r.eyes[if (sx > 0) Side.DESTRA else Side.SINISTRA] ?: continue
            // Real spot seen by the real cameras, then placed by the calibrated ones.
            val p = Demo.eye(m.side, a).see(x, y); val q = Demo.eye(n.side, a).see(x, y)
            val g = m.ground(p[0], p[1])!!; val o = n.ground(q[0], q[1])!!; worst = maxOf(worst, hypot(g[0] - o[0], g[1] - o[1]))
        }
        println("worst tear ${worst * 100} cm"); return worst
    }

    @Test fun calibratesFromPicturesAlone() { val r = run(4); assertEquals(4, r.eyes.size); assertEquals(4, r.seams.size); assertTrue(r.seam!! < .015); assertTrue(tear(r) < .03) }

    @Test fun survivesABadCamera() { // grainy, dim and low in contrast
        val r = run(14) { _, g -> IntArray(g.size) { 20 + g[it] * 55 / 100 } }; assertEquals(4, r.eyes.size); assertTrue(tear(r) < .10)
    }

    @Test fun aMirrorCameraMissingTheRearMark() {
        val views = Side.values().map { s -> val e = Demo.eye(s, a); val m = s.sees.toList().filter { !(s == Side.SINISTRA && it == 2) }
            View(s, a, m.map { i -> Seen(i, Demo.car.corners(i, Demo.laid[i]).map { c -> e.see(c[0], c[1]) }) }) }
        val r = Calibrator.solve(views, Demo.car); println(r.seams); assertEquals(4, r.eyes.size); assertTrue(r.seam!! < .05)
    }

    @Test fun findsAMarkThatOneCameraMissed() {
        val views = Side.values().map { s -> val g = Demo.grey(Demo.picture(s, w, h)); View(s, a, Calibrator.choose(s, a, Finder.find(g, w, h), Demo.car).filter { !(s == Side.DAVANTI && it.mark == 1) }, .49, g, w) }
        val (r, v) = Calibrator.refine(views, Demo.car, look = true); println("found again ${v.map { it.seen.size }} ${r.seams}"); assertTrue(v.all { it.seen.size == 2 }); assertTrue(tear(r) < .03)
    }

    /** Some units squeeze the four pictures to fit them in one frame, and some lenses are narrower. */
    @Test fun squeezedPictureAndOtherLens() {
        val views = Side.values().map { s -> val p = Demo.eye(s, a).p.copyOf(); p[6] = .39; p[10] = .82; val e = Eye(s, p, a)
            View(s, a, s.sees.toList().map { i -> Seen(i, Demo.car.corners(i, Demo.laid[i]).map { c -> e.see(c[0], c[1]) }) }) }
        val r = Calibrator.solve(views, Demo.car); println("squeezed ${r.pixels} ${r.seams} ${r.eyes[Side.DAVANTI]!!.p.toList()}"); assertTrue(r.worst < 1.5); assertTrue(r.seam!! < .03)
    }

    @Test fun findsNothingWhereThereIsNothing() {
        val g = IntArray(w * h) { 130 + Random(it).nextInt(20) }; for (s in Side.values()) assertTrue(Calibrator.choose(s, a, Finder.find(g, w, h), Demo.car).isEmpty())
    }

    @Test fun everySpotIsFullyCovered() {
        val eyes = Side.values().map { Demo.eye(it, a) }; val m = Calibrator.masks(eyes, Demo.car, 2.6, 3.8, 60, 90)
        var holes = 0; var n = 0
        for (k in 0 until 5400) { val x = ((k % 60 + .5) / 60 * 2 - 1) * 2.6; val y = ((k / 60 + .5) / 90 * 2 - 1) * 3.8
            if (Math.abs(x) < .95 && Math.abs(y) < 2.1) continue; n++; val s = m.values.sumOf { it[k].toInt() and 255 }; if (s == 0) holes++ else assertTrue("$s", s in 252..258) }
        println("holes $holes of $n"); assertTrue(holes < n / 20)
    }
}
