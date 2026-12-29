package com.insidematrix.launcher

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.util.Calendar
import java.util.TimeZone

class LogicTest {
    private fun utc(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis

    @Test fun layoutsFitTheBoardAndSurviveSaving() {
        for (s in Style.values()) {
            assertTrue(s.name, s.slots.any { it.block == Block.VELOCITA } && s.slots.any { it.block == Block.MAPPA } && s.slots.any { it.block == Block.TELEFONO })
            for (a in s.slots) { assertEquals("${s.name} ${a.block}", a, a.copy().apply { clamp() }) }
            assertEquals(s.slots, Slot.parse(Slot.write(s.slots)))
            // Nothing may cover anything, except the turn panel, which only shows while navigating, and the map under it.
            val fixed = s.slots.filter { it.block != Block.SVOLTA && it.block != Block.MAPPA }
            for (a in fixed) for (b in fixed) if (a !== b) assertFalse("${s.name}: ${a.block} su ${b.block}", a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h)
        }
        assertTrue(Slot.parse("ROTTO,1;VELOCITA,1,2").isEmpty())
    }

    @Test fun versions() {
        assertTrue(Updater.newer("0.10.0", "0.9.9")); assertTrue(Updater.newer("1.0", "0.9.9")); assertFalse(Updater.newer("0.2.0", "0.2.0")); assertFalse(Updater.newer("0.1.9", "0.2"))
    }

    @Test fun hoursAcrossMidnight() {
        assertTrue(DayNight.between(12 * 60, 7 * 60, 19 * 60)); assertFalse(DayNight.between(19 * 60, 7 * 60, 19 * 60)); assertFalse(DayNight.between(60, 7 * 60, 19 * 60))
        assertTrue(DayNight.between(30, 20 * 60, 2 * 60))
    }

    @Test fun sunOverBologna() {
        val la = 44.49; val lo = 11.34 // 29 Dec: sunrise about 06:50 UTC, sunset about 15:45 UTC
        assertFalse(DayNight.sunUp(la, lo, utc(2026, 12, 29, 6, 35))); assertTrue(DayNight.sunUp(la, lo, utc(2026, 12, 29, 7, 5)))
        assertTrue(DayNight.sunUp(la, lo, utc(2026, 12, 29, 15, 30))); assertFalse(DayNight.sunUp(la, lo, utc(2026, 12, 29, 16, 0)))
        assertTrue(DayNight.sunUp(la, lo, utc(2026, 6, 21, 18, 50))); assertFalse(DayNight.sunUp(la, lo, utc(2026, 6, 21, 19, 20)))
    }

    @Test fun headings() { assertEquals("N", CompassView.name(359f)); assertEquals("NE", CompassView.name(45f)); assertEquals("O", CompassView.name(270f)); assertEquals("N", CompassView.name(0f)) }

    @Test fun bridgeAnswersOnlyNearby() {
        assertTrue(BridgeService.local(InetAddress.getByName("192.168.49.1"))); assertFalse(BridgeService.local(InetAddress.getByName("8.8.8.8")))
    }
}
