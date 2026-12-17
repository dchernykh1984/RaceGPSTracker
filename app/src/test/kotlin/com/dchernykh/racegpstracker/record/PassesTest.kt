package com.dchernykh.racegpstracker.record

import android.database.sqlite.SQLiteFullException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PassesTest {
    private val now = 1_000_000L

    @Test
    fun aRideRecordingWithNoFixComingIsLookedAtEveryMinute() {
        // A restart on Android 11 and later: the ride records in Room, the service only sends.
        val minute = Passes.Then.Alarm(now + Passes.MINUTE_MS)
        // Nothing new to say: no new place.
        assertEquals(minute, Passes.then(now + 15_000, now, fed = false, recording = true, listens = true))
        // Its end looked at even while a failure's pause runs.
        assertEquals(minute, Passes.then(now + 300_000, now, fed = false, recording = true, listens = true))
        // Its key gone, nothing of it to send.
        assertEquals(minute, Passes.then(null, now, fed = false, recording = true, listens = true))
        // A backlog's burst goes at once.
        assertEquals(Passes.Then.AtOnce, Passes.then(now, now, fed = false, recording = true, listens = true))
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

    @Test
    fun aCallGoesWhenTheTracksSenderFailsAndThatSenderTriesAgainInAMinute() =
        runBlocking {
            var called = false
            val failures = mutableListOf<Throwable>()
            val next =
                Passes.senders(
                    calls = {
                        called = true
                        now + 60_000
                    },
                    track = { throw SQLiteFullException("database or disk is full") },
                    now = { now },
                ) { failures += it }
            assertEquals(true, called)
            assertEquals(1, failures.size)
            assertEquals(now + Passes.MINUTE_MS, next)
        }

    @Test
    fun aPassIsTheEarlierOfBothSendersAndNullWhenNeitherHasAnythingLeft() =
        runBlocking {
            assertEquals(now + 15_000, Passes.senders({ now + 60_000 }, { now + 15_000 }, { now }) {})
            assertEquals(null, Passes.senders({ null }, { null }, { now }) {})
        }
}
