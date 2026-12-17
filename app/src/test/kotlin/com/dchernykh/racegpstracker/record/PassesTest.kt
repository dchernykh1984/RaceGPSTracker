package com.dchernykh.racegpstracker.record

import org.junit.Assert.assertEquals
import org.junit.Test

class PassesTest {
    private val now = 1_000_000L

    @Test
    fun aRideRecordingWithNoFixComingIsLookedAtByTheAlarmEveryMinuteAtLeast() {
        // A restart on Android 11 and later: the ride records in Room, the service only sends.
        assertEquals(
            Passes.Then.Alarm(now + 15_000),
            Passes.then(now + 15_000, now, fed = false, recording = true, listens = true),
        )
        // Nothing of it to send -- its key gone --: its end is still looked at every minute (R2).
        assertEquals(
            Passes.Then.Alarm(now + Passes.MINUTE_MS),
            Passes.then(null, now, fed = false, recording = true, listens = true),
        )
    }

    @Test
    fun whileFixesComeTheyBringThePassAndAnAlarmStillStandsForAWaitWithoutThem() {
        assertEquals(
            Passes.Then.Alarm(now + 15_000),
            Passes.then(now + 15_000, now, fed = true, recording = true, listens = true),
        )
        assertEquals(Passes.Then.Fixes, Passes.then(null, now, fed = true, recording = false, listens = true))
    }

    @Test
    fun theServiceEndsWhenNothingIsLeftAndNothingListens() {
        assertEquals(Passes.Then.Stop, Passes.then(null, now, fed = false, recording = false, listens = false))
        assertEquals(
            Passes.Then.Alarm(now + 60_000),
            Passes.then(now + 60_000, now, fed = false, recording = false, listens = false),
        )
    }

    @Test
    fun aBacklogGoesAsABurstNotAPassAnAlarm() {
        // An answer that says more pieces wait puts the pace at now: in Doze an alarm comes once in minutes.
        assertEquals(Passes.Then.AtOnce, Passes.then(now, now, fed = false, recording = false, listens = false))
        assertEquals(Passes.Then.AtOnce, Passes.then(now - 5, now, fed = false, recording = false, listens = false))
    }

    @Test
    fun aFullStorageIsTriedAgainOnceAMinuteOnceThePhoneHasRoom() {
        val full = 1_000L
        assertEquals(false, Passes.tryRoomAgain(full, full + 59_999, freeBytes = Passes.ROOM_BYTES))
        assertEquals(false, Passes.tryRoomAgain(full, full + 60_000, freeBytes = Passes.ROOM_BYTES - 1))
        assertEquals(true, Passes.tryRoomAgain(full, full + 60_000, freeBytes = Passes.ROOM_BYTES))
    }
}
