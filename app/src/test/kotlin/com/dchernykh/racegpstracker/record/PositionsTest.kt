package com.dchernykh.racegpstracker.record

import org.junit.Assert.assertEquals
import org.junit.Test

class PositionsTest {
    private fun fix(
        time: Long = 1_797_236_340_000,
        accuracy: Float? = 6.4f,
        speed: Float? = 8.34f,
        mock: Boolean = false,
    ) = Fix(time, 5_000_000_000, 43.2381, 76.945, accuracy, speed, mock)

    @Test
    fun aFixBecomesAPositionInTheSitesUnits() {
        val position = Positions.of(7, fix(), clock = 1_797_236_340_120, battery = 71, afterBreak = false)
        assertEquals(1_797_236_340_000, position.t)
        assertEquals(1_797_236_340_120, position.clock)
        assertEquals(43_238_100, position.lat)
        assertEquals(76_945_000, position.lon)
        assertEquals(6, position.acc)
        assertEquals(83, position.speed)
        assertEquals(71, position.battery)
        assertEquals(0, position.flags)
    }

    @Test
    fun whatThePhoneLacksGoesAsMinusOne() {
        val position = Positions.of(7, fix(accuracy = null, speed = null), 0, battery = -5, afterBreak = false)
        assertEquals(listOf(-1, -1, -1), listOf(position.acc, position.speed, position.battery))
    }

    @Test
    fun aMockedFixAndABreakAreTheFlagsTwoBits() {
        val position = Positions.of(7, fix(mock = true), 0, 50, afterBreak = true)
        assertEquals(Positions.MOCKED or Positions.AFTER_BREAK, position.flags)
    }

    @Test
    fun aFixOlderThanTheAppIsPutRightBy1024Weeks() {
        val behind = 1_797_236_340_000 - Positions.ROLLOVER_MS
        assertEquals(1_797_236_340_000, Positions.of(7, fix(time = behind), 0, 50, false).t)
        assertEquals(Positions.NOT_BEFORE, Positions.satellitesTime(Positions.NOT_BEFORE))
    }
}
