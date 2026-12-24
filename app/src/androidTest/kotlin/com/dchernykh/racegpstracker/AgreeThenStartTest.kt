package com.dchernykh.racegpstracker

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.record.RecordingService
import com.dchernykh.racegpstracker.ui.SystemSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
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

    @Test
    fun agreeingWhenStartAsksStartsTheRide() {
        val id =
            runBlocking {
                app.db.rides().insert(
                    Ride(
                        eventId = 1,
                        entryId = 2,
                        key = "k",
                        titles = """{"en": "Test race"}""",
                        firstDay = Rides.day(System.currentTimeMillis()), // on another day Start asks first
                        whoSees = "The judges",
                    ),
                )
            }
        val start = rule.activity.getString(R.string.start)
        // The ride comes to the screen through Room's flow, after the first frame: tapped once it is shown.
        rule.waitUntil(10_000) { rule.onAllNodesWithText(start).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(start).performClick()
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
