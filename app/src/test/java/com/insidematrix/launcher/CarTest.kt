package com.insidematrix.launcher

import org.junit.Assert.*
import org.junit.Test

class CarTest {
    private fun p(vararg l: String, protocol: Int = 6) = ObdProtocol.payloads(l.toList(), protocol)

    @Test fun readsLiveValues() {
        val d = p("7E804410C1AF8").getValue("7E8")[0]
        assertEquals(1726f, Pid.GIRI.read(d.copyOfRange(2, d.size)), .01f)
        val old = p("486B1041057BA4", protocol = 3).getValue("10")[0]
        assertEquals(83f, Pid.ACQUA.read(old.copyOfRange(2, old.size)), .01f)
        val long = p("18DAF110 03 41 0D 32", protocol = 7).values.single()[0]
        assertEquals(50f, Pid.VELOCITA.read(long.copyOfRange(2, long.size)), .01f)
        assertEquals(setOf(1, 3, 4, 5, 6, 7, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20), ObdProtocol.supported(0, intArrayOf(0xBE, 0x1F, 0xA8, 0x13)))
    }

    @Test fun readsCodes() {
        assertEquals(listOf("P0301", "P0420", "U0100"), ObdProtocol.codes(p("7E8 10 08 43 03 03 01 04 20", "7E8 21 C1 00 00 00 00 00 00"), 3, true))
        assertEquals(listOf("P0143"), ObdProtocol.codes(p("48 6B 10 43 01 43 00 00 00 00 87", protocol = 1), 3, false))
        assertTrue(ObdProtocol.codes(p("7E8024300"), 3, true).isEmpty())
        // Two control units talking over each other.
        val two = p("7E8 10 08 43 03 03 01 04 20", "7E9 04 43 01 07 00", "7E8 21 01 71 00 00 00 00 00")
        assertEquals(listOf("P0301", "P0420", "P0171", "P0700"), ObdProtocol.codes(two, 3, true))
        assertEquals("C0123", ObdProtocol.code(0x41, 0x23)); assertEquals("B1234", ObdProtocol.code(0x92, 0x34))
        assertEquals("Mancata accensione nel cilindro 1", Dtc.explain("P0301")); assertTrue(Dtc.explain("P1234").contains("costruttore"))
        for (c in listOf("P0000", "P3400", "B0001", "C1A00", "U3000", "P0A80")) assertTrue(Dtc.explain(c).isNotEmpty())
    }

    @Test fun readsVinAndStatus() {
        val v = p("7E8 10 14 49 02 01 5A 46 41", "7E8 21 33 31 32 30 30 30 30", "7E8 22 30 31 32 33 34 35 36")
        assertEquals("ZFA31200000123456", ObdProtocol.vin(v, true))
        val s = ObdProtocol.status(intArrayOf(0x82, 0x07, 0x65, 0x04))!!
        assertTrue(s.lamp); assertEquals(2, s.count); assertFalse(s.diesel)
        assertEquals(listOf("Vapori carburante"), s.monitors.filter { !it.ready }.map { it.name })
    }

    @Test fun brokenAnswersDoNoHarm() {
        for (l in listOf("", "7E8", "NO DATA", "7E810", "7E8 21 00", "ZZZ", "7E80", "<DATA ERROR")) for (k in 1..9) p(l, protocol = k)
        assertNull(ObdProtocol.status(intArrayOf(1)))
    }

    @Test fun warnsOnlyWhenItShould() {
        assertTrue(Obd.advice(mapOf(Pid.GIRI to 900f, Pid.ACQUA to 92f), 14.1f, null).isEmpty())
        assertTrue(Obd.advice(mapOf(Pid.GIRI to 900f, Pid.ACQUA to 120f), 14.1f, null).single().urgent)
        assertTrue(Obd.advice(mapOf(Pid.GIRI to 900f), 11.6f, null).single().urgent)
    }

    private val roads = """{"elements":[
      {"tags":{"highway":"primary","maxspeed":"70"},"geometry":[{"lat":45.0,"lon":11.0},{"lat":45.01,"lon":11.0}]},
      {"tags":{"highway":"residential","maxspeed":"30"},"geometry":[{"lat":45.005,"lon":10.99},{"lat":45.005,"lon":11.01}]},
      {"tags":{"highway":"secondary","maxspeed:forward":"50","maxspeed:backward":"60"},"geometry":[{"lat":45.0,"lon":11.005},{"lat":45.01,"lon":11.005}]},
      {"tags":{"highway":"tertiary"},"geometry":[{"lat":45.0,"lon":11.02},{"lat":45.01,"lon":11.02}]}]}"""

    @Test fun limitOfTheRoadBeingDriven() {
        val r = Limits.parse(roads)
        assertEquals(70, Limits.match(r, 45.005, 11.00005, 2f)?.second)   // at the crossing, heading north
        assertEquals(30, Limits.match(r, 45.005, 11.00005, 88f)?.second)  // same spot, heading east
        assertEquals(50, Limits.match(r, 45.002, 11.005, 0f)?.second); assertEquals(60, Limits.match(r, 45.002, 11.005, 180f)?.second)
        assertNotNull(Limits.match(r, 45.002, 11.02, 0f)); assertNull(Limits.match(r, 45.002, 11.02, 0f)!!.second)
        assertNull(Limits.match(r, 45.002, 11.05, 0f))
        assertEquals(50, Limits.value("IT:urban")); assertEquals(48, Limits.value("30 mph")); assertNull(Limits.value("none"))
        assertTrue(Limits.url(4449, 1134).contains("44.49"))
    }

    @Test fun birdViewPutsMarksWhereTheyAre() {
        // A made-up camera on the front bumper, 60 cm up, tilted down 40 degrees: photograph the marks, then calibrate from them.
        val lens = Lens(170.0); val car = CarSize(); val t = Math.toRadians(40.0)
        fun shot(g: DoubleArray): DoubleArray {
            val f = g[1] - car.length / 2; val z = f * Math.cos(t) + .6 * Math.sin(t); val y = -f * Math.sin(t) + .6 * Math.cos(t)
            return lens.bend(g[0] / z, y / z)
        }
        val marks = BirdMath.marks(Side.DAVANTI, car); val h = BirdMath.solve(lens, Side.DAVANTI, car, marks.map(::shot))!!
        for (g in marks + listOf(doubleArrayOf(.4, 3.1), doubleArrayOf(-1.5, 4.4))) {
            val n = BirdMath.apply(h, g[0], g[1])!!; val uv = lens.bend(n[0], n[1]); val real = shot(g)
            assertEquals(real[0], uv[0], 1e-6); assertEquals(real[1], uv[1], 1e-6)
        }
        for (s in Side.values()) assertNotNull(s.name, BirdMath.solve(lens, s, car, Feed().points))
        assertNull(BirdMath.solve(lens, Side.DAVANTI, car, Feed().points.let { listOf(it[0], it[0], it[2], it[3]) }))
        val f = Feed("2", Crop.ALTO_DX, true, false, 185); assertEquals(f.write(), Feed.read(f.write()).write())
    }
}
