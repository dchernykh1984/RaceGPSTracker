package com.dchernykh.racegpstracker.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RidesTest {
    @Test
    fun startAsksNothingFromTheEventsFirstDayToItsEndAlone() {
        val end = 1_797_236_400_000L
        val known = ride(endsAt = end)
        assertFalse(Rides.onItsDays(known, "2026-12-19", end))
        assertTrue(Rides.onItsDays(known, "2026-12-20", end))
        assertTrue(Rides.onItsDays(known, "2026-12-21", end)) // an event of several days
        assertFalse(Rides.onItsDays(known, "2026-12-21", end + 1))
        assertTrue(Rides.onItsDays(ride(), "2026-12-20", end)) // no end known: its first day alone
        assertFalse(Rides.onItsDays(ride(), "2026-12-21", end))
    }
}
