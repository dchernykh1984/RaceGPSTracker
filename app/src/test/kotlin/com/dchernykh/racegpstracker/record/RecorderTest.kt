package com.dchernykh.racegpstracker.record

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.ride
import com.dchernykh.racegpstracker.file.FolderStore
import com.dchernykh.racegpstracker.file.RideFiles
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RecorderTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var db: TrackerDatabase
    private lateinit var recorder: Recorder
    private lateinit var settings: Settings
    private var rideId = 0L
    private var clock = 1_797_236_340_100L

    @Before
    fun setUp() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            db = TrackerDatabase.open(context, name = null)
            settings = Settings(context)
            val files = RideFiles(FolderStore(folder.root), db) { settings.source }
            // Each fix taken the moment it comes: elapsed realtime no later than the fix's own.
            recorder = Recorder(db, files, settings, battery = { 71 }, clock = { clock }, elapsed = { 0L })
            rideId = db.rides().insert(ride())
        }

    @After
    fun close() = db.close()

    private fun fix(second: Int) =
        Fix(1_797_236_340_000 + second * 1000L, second * 1_000_000_000L, 43.2381, 76.945, 6f, 8.3f, false)

    private fun record() = runBlocking { Rides.start(db, rideId, clock) }

    @Test
    fun nothingIsSavedBeforeStartNorAfterEnd() =
        runBlocking {
            assertEquals(Taken.NotRecording, recorder.take(rideId, fix(0)))
            record()
            assertTrue(recorder.take(rideId, fix(1)) is Taken.Saved)
            Rides.end(db, rideId, clock)
            assertEquals(Taken.NotRecording, recorder.take(rideId, fix(2)))
        }

    @Test
    fun theFirstPositionAndOneAfterAMinutesHoleComeAfterABreak() =
        runBlocking {
            record()
            val first = recorder.take(rideId, fix(0)) as Taken.Saved
            val next = recorder.take(rideId, fix(1)) as Taken.Saved
            val shortHole = recorder.take(rideId, fix(50)) as Taken.Saved
            val longHole = recorder.take(rideId, fix(111)) as Taken.Saved
            recorder.breakNext() // the location came back on
            val back = recorder.take(rideId, fix(112)) as Taken.Saved
            val flags = listOf(first, next, shortHole, longHole, back).map { it.position.flags }
            assertEquals(listOf(2, 0, 0, 2, 2), flags)
        }

    @Test
    fun theSitesEndStopsTheRecordingOnlyOnceGivenSinceThisStart() =
        runBlocking {
            db.rides().update(db.rides().get(rideId)!!.copy(endsAt = 1_797_236_345_000, endsKnown = true))
            record() // Start clears the end known before it: it waits for the site's word again
            assertTrue(recorder.take(rideId, fix(10)) is Taken.Saved)
            db.rides().update(db.rides().get(rideId)!!.copy(endsKnown = true))
            assertTrue(recorder.take(rideId, fix(11)) is Taken.Ended)
            assertEquals(RideState.ENDED, db.rides().get(rideId)!!.state)
        }

    @Test
    fun theFileHasItsHeaderAndALineAPosition() =
        runBlocking {
            record()
            recorder.take(rideId, fix(0))
            recorder.take(rideId, fix(1))
            val file = File(db.rides().get(rideId)!!.fileUri!!)
            assertEquals("1234-5678-2026-12-20.track.txt", file.name)
            val lines = file.readLines()
            assertEquals("# ride-track v1 event=1234 entry=5678 source=${settings.source}", lines[0])
            assertEquals("1797236340000#43238100#76945000#6#83#71#2#", lines[1])
            assertEquals("1797236341000#43238100#76945000#6#83#71#0#", lines[2])
        }

    @Test
    fun aLineAStopCutIsEndedBeforeTheFileGoesOn() =
        runBlocking {
            record()
            recorder.take(rideId, fix(0))
            val file = File(db.rides().get(rideId)!!.fileUri!!)
            file.appendText("1797236341000#4323") // the power went mid-line
            val files = RideFiles(FolderStore(folder.root), db) { settings.source }
            val again = Recorder(db, files, settings, battery = { 71 }, clock = { clock })
            again.take(rideId, fix(2))
            val lines = file.readLines()
            assertEquals("1797236341000#4323", lines[2])
            assertEquals("1797236342000#43238100#76945000#6#83#71#2#", lines[3])
            assertEquals(1, folder.root.listFiles()!!.size) // the same file, never a copy
        }

    @Test
    fun theSatellitesClockSetsTheTimeOfWhatHasNoFix() =
        runBlocking {
            record()
            clock = 1_797_236_339_000 // the phone's clock a second behind
            recorder.take(rideId, fix(0))
            assertEquals(1_797_236_340_000 + 5, settings.now(1_797_236_339_005))
        }

    @Test
    fun twoRidesRecordingAtOnceEachMarkItsOwnBreaks() =
        runBlocking {
            val other = db.rides().insert(ride(entryId = 99))
            record()
            Rides.start(db, other, clock)
            val flags = { taken: Taken -> (taken as Taken.Saved).position.flags and Positions.AFTER_BREAK }
            assertEquals(Positions.AFTER_BREAK, flags(recorder.take(rideId, fix(0))))
            assertEquals(Positions.AFTER_BREAK, flags(recorder.take(other, fix(0))))
            assertEquals(0, flags(recorder.take(rideId, fix(1))))
            assertEquals(0, flags(recorder.take(other, fix(1))))
            recorder.breakNext() // Start again, the location back on
            assertEquals(Positions.AFTER_BREAK, flags(recorder.take(rideId, fix(2))))
            assertEquals(Positions.AFTER_BREAK, flags(recorder.take(other, fix(2))))
        }

    @Test
    fun withNoFixARideWhoseEndPassedIsEndedByTheClockSetRight() =
        runBlocking {
            record()
            val untold = db.rides().insert(ride(entryId = 7, endsAt = clock - 1))
            Rides.start(db, untold, clock) // an end the site has not given since this Start
            db.rides().update(db.rides().get(rideId)!!.copy(endsAt = clock - 1, endsKnown = true))
            val ended = Rides.endPast(db, clock)
            assertEquals(listOf(rideId), ended.map { it.id })
            assertEquals(RideState.ENDED, db.rides().get(rideId)!!.state)
            assertEquals(RideState.RECORDING, db.rides().get(untold)!!.state)
        }

    @Test
    fun theClocksDifferenceIsTheFixsOwnMomentsNotWhenItIsTaken() =
        runBlocking {
            val files = RideFiles(FolderStore(folder.root), db) { settings.source }
            val late = Recorder(db, files, settings, battery = { 71 }, clock = { clock }, elapsed = { 5_000L + 5_000 })
            record()
            late.take(rideId, fix(5)) // came at 5 s of elapsed realtime, taken five seconds later
            assertEquals(fix(5).time - (clock - 5_000), settings.clockOffset)
        }
}
