package com.dchernykh.racegpstracker

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.record.RecordingService
import com.dchernykh.racegpstracker.ui.SystemSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The emulator jobs build against a closed local port: Start asks no real site. */
@RunWith(AndroidJUnit4::class)
class AgreeThenStartTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val app get() = TrackerApp.of(rule.activity)

    @Before
    fun grant() {
        runBlocking { app.db.clearAllTables() } // a ride an earlier run of the app left would be a second Start
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        for (permission in SystemSettings.needed()) {
            val done = automation.executeShellCommand("pm grant ${rule.activity.packageName} $permission")
            ParcelFileDescriptor.AutoCloseInputStream(done).use { it.readBytes() }
        }
    }

    @After
    fun clean() {
        RecordingService.stop(rule.activity)
        runBlocking { app.db.clearAllTables() }
    }

    private val ride =
        Ride(
            eventId = 1,
            entryId = 2,
            key = "k",
            titles = """{"en": "Test race"}""",
            firstDay = Rides.day(System.currentTimeMillis()), // on another day Start asks first
            whoSees = "The judges",
        )

    /** Words come to the screen after its first frame -- a ride through Room's flow --: waited for. */
    private fun shown(id: Int) =
        rule.activity.getString(id).also { text ->
            rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }

    @Test
    fun endPressedWithTheStorageFullIsSaidAndTheAppGoesOn() {
        // no key: nothing of it goes to the site; the last of several cards, the note out of sight from there
        runBlocking {
            app.db.rides().insert(ride.copy(key = "", agreed = true, state = RideState.RECORDING))
            for (event in 2L..5L) app.db.rides().insert(ride.copy(eventId = event, key = ""))
        }
        val end = shown(R.string.end)
        val file = app.db.openHelper.writableDatabase
        val most = file.maximumSize
        file.execSQL("CREATE TABLE filler (b)")
        file.execSQL(
            "CREATE TRIGGER full BEFORE UPDATE ON rides BEGIN INSERT INTO filler VALUES (zeroblob(1000000)); END",
        )
        file.setMaximumSize(1) // not a page more than it has
        val said = rule.activity.getString(R.string.storage_full_tap)
        try {
            pressEnd(end)
            rule.waitUntil(10_000) { rule.onNodeWithText(said).isDisplayed() }
            pressEnd(end) // and again: said again
            rule.waitUntil(10_000) { rule.onNodeWithText(said).isDisplayed() }
        } finally {
            file.setMaximumSize(most)
            file.execSQL("DROP TRIGGER full")
            file.execSQL("DROP TABLE filler")
        }
        pressEnd(end) // the space freed, as the note asks: ended, and the note is gone
        rule.waitUntil(10_000) { rule.onAllNodesWithText(said).fetchSemanticsNodes().isEmpty() }
        assertEquals(RideState.ENDED, runBlocking { app.db.rides().all() }.single { it.eventId == 1L }.state)
    }

    private fun pressEnd(end: String) {
        rule.onNodeWithText(end).performScrollTo().performClick()
        rule.onAllNodesWithText(end).onLast().performClick()
    }

    @Test
    fun agreeingWhenStartAsksStartsTheRide() {
        val id = runBlocking { app.db.rides().insert(ride) }
        rule.onNodeWithText(shown(R.string.start)).performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.agree)).performClick()
        rule.waitUntil(10_000) {
            runBlocking {
                app.db
                    .rides()
                    .get(id)
                    ?.state
            } == RideState.RECORDING
        }
        // Stopped by [clean] before its notice shows, the service would end the whole app, and the run with it.
        rule.waitUntil(10_000) { RecordingService.listens }
    }
}
