package com.dchernykh.racegpstracker.file

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.ride
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class RideFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var db: TrackerDatabase
    private val scanned = mutableListOf<String>()
    private lateinit var files: RideFiles

    @Before
    fun setUp() {
        db = TrackerDatabase.open(ApplicationProvider.getApplicationContext<Context>(), name = null)
        files = RideFiles(FolderStore(folder.root) { scanned += it }, db) { "a1b2c3d4e5f6" }
    }

    @After
    fun close() = db.close()

    private fun position(second: Int) =
        Position(
            rideId = 1,
            t = 1_797_236_340_000 + second * 1000L,
            clock = 0,
            lat = 1,
            lon = 2,
            acc = 3,
            speed = 4,
            battery = 5,
            flags = 0,
        )

    @Test
    fun theFileIsListedAtOnceAndEveryMinuteOfTheRide() =
        runBlocking {
            val id = db.rides().insert(ride())
            val ride = db.rides().get(id)!!
            for (second in 0..121) {
                files.append(
                    db.rides().get(id) ?: ride,
                    position(second),
                    elapsedMs = second * 1000L,
                )
            }
            assertEquals(3, scanned.size) // at the first line, a minute later, two minutes later
        }

    /** A store whose [failAt]th append writes half its bytes and fails, as a storage full does. */
    private class Breaking(
        private val inner: TrackStore,
        private val failAt: Int,
    ) : TrackStore by inner {
        var appends = 0

        override fun append(
            handle: String,
            bytes: ByteArray,
            sync: Boolean,
        ) {
            if (++appends == failAt) {
                inner.append(handle, bytes.copyOf(bytes.size / 2), sync)
                throw IOException("no space left")
            }
            inner.append(handle, bytes, sync)
        }
    }

    @Test
    fun aLineCutByAFailedWriteIsEndedBeforeTheNext() =
        runBlocking {
            val store = Breaking(FolderStore(folder.root), failAt = 3) // the header, a line, then half of one
            val files = RideFiles(store, db) { "a1b2c3d4e5f6" }
            val id = db.rides().insert(ride())
            assertTrue(files.append(db.rides().get(id)!!, position(0), 0))
            assertFalse(files.append(db.rides().get(id)!!, position(1), 1000))
            assertTrue(files.append(db.rides().get(id)!!, position(2), 2000))
            val lines = File(db.rides().get(id)!!.fileUri!!).readLines()
            assertEquals(RideFiles.line(position(2)).trimEnd(), lines.last())
            assertEquals(4, lines.size) // the header, the first, the cut one ended, the third
        }

    @Test
    fun aFileDeletedMidRideGivesWayToANewOneForTheRest() =
        runBlocking {
            val id = db.rides().insert(ride())
            assertTrue(files.append(db.rides().get(id)!!, position(0), 0))
            assertTrue(File(db.rides().get(id)!!.fileUri!!).delete())
            assertFalse(files.append(db.rides().get(id)!!, position(1), 1000)) // the file is gone
            assertTrue(files.append(db.rides().get(id)!!, position(2), 2000))
            val lines = File(db.rides().get(id)!!.fileUri!!).readLines()
            assertTrue(lines.first().startsWith("# ride-track v1 ")) // a new file, its header first
            assertEquals(RideFiles.line(position(2)).trimEnd(), lines.last())
        }

    @Test
    fun theFileIsSyncedEveryTenLinesAndAtABreak() =
        runBlocking {
            var syncs = 0
            val counting =
                object : TrackStore by FolderStore(folder.root) {
                    private val inner = FolderStore(folder.root)

                    override fun append(
                        handle: String,
                        bytes: ByteArray,
                        sync: Boolean,
                    ) {
                        if (sync) syncs++
                        inner.append(handle, bytes, sync)
                    }
                }
            val files = RideFiles(counting, db) { "a1b2c3d4e5f6" }
            val id = db.rides().insert(ride())
            for (second in 0 until 25) files.append(db.rides().get(id)!!, position(second), second * 1000L)
            assertEquals(3, syncs) // the header, the 10th and the 20th lines
            files.append(db.rides().get(id)!!, position(25).copy(flags = 2), 25_000) // after a break
            assertEquals(4, syncs)
        }
}
