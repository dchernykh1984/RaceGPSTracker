package com.dchernykh.racegpstracker.record

import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.data.ride
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WatchdogTest {
    private val app = ApplicationProvider.getApplicationContext<TrackerApp>()

    private fun recordingWithAPositionAt(clock: Long) =
        runBlocking {
            val id = app.db.rides().insert(ride(state = RideState.RECORDING))
            app.db.positions().insertRow(
                Position(
                    rideId = id,
                    t = clock,
                    clock = clock,
                    lat = 0,
                    lon = 0,
                    acc = 6,
                    speed = 0,
                    battery = 50,
                    flags = 0,
                ),
            )
        }

    @Test
    fun aRideWithNoPositionForTwoMinutesAndNoServiceIsStalled() =
        runBlocking {
            recordingWithAPositionAt(1_000_000)
            val now = 1_000_000 + Watchdog.STALL_MS + 1
            assertTrue(Watchdog.stalled(app, now, serviceRunning = false))
            assertFalse(Watchdog.stalled(app, now, serviceRunning = true)) // the service runs: a tunnel
            assertFalse(Watchdog.stalled(app, 1_000_000 + 60_000, serviceRunning = false))
        }

    @Test
    fun noRideRecordingIsNoStall() =
        runBlocking {
            assertFalse(Watchdog.stalled(app, Long.MAX_VALUE, serviceRunning = false))
        }

    @Test
    fun aRideWhoseKeyIsGoneIsPassedByAndEndedAtThePhonesStart() =
        runBlocking {
            recordingWithAPositionAt(1_000_000)
            val ride =
                app.db
                    .rides()
                    .recording()
                    .single()
            app.db.rides().update(ride.copy(blocked = Blocked.KEY_GONE))
            assertFalse(Watchdog.stalled(app, Long.MAX_VALUE, serviceRunning = false))
            assertEquals(listOf(ride.id), Rides.endKeyGone(app.db, now = 5).map { it.id })
            assertEquals(
                RideState.ENDED,
                app.db
                    .rides()
                    .get(ride.id)!!
                    .state,
            )
        }
}
