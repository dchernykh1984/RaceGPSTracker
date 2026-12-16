package com.dchernykh.racegpstracker.file

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.ride
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
}
