package com.dchernykh.racegpstracker.record

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.ride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
class RecordingServiceTest {
    private companion object {
        const val WAIT_MS = 10_000L
        const val PASSES_MS = 500L // some passes of a service with nothing to send
    }

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private var service: ServiceController<RecordingService>? = null

    @After
    fun stop() {
        service?.destroy()
    }

    @Test
    fun aStartNotTheScreensKeepsAServiceThatRecords() {
        shadowOf(
            app,
        ).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val started =
            Robolectric
                .buildService(RecordingService::class.java, Intent().setAction(RecordingService.ACTION_RECORD))
                .create()
                .startCommand(0, 1)
        service = started
        assertTrue(RecordingService.listens)
        started.withIntent(Intent()).startCommand(0, 2) // the phone's start, delivered after the rider opened the app
        assertTrue(RecordingService.listens)
    }

    @Test
    fun withNothingLeftItStopsForTheStartItHeardAndNotForOneOnItsWay() {
        val started = Robolectric.buildService(RecordingService::class.java, Intent()).create().startCommand(0, 7)
        service = started
        val stopped = shadowOf(started.get())
        val until = System.currentTimeMillis() + WAIT_MS
        while (!stopped.isStoppedBySelf && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals(7, stopped.stopSelfResultId)
    }

    @Test
    fun aStartHeardInTheMiddleOfItsLastPassKeepsTheService() {
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        // its notice says "Recording" till a pass changes it
        val record = Intent().setAction(RecordingService.ACTION_RECORD)
        val started = Robolectric.buildService(RecordingService::class.java, record).create().startCommand(0, 7)
        service = started
        // a pass with nothing to do comes to its end, held till this test lets the main thread go on
        val manager = shadowOf(app.getSystemService(NotificationManager::class.java))
        val sending = app.getString(R.string.sending_title)
        turn { manager.getNotification(Notices.RECORDING_ID).extras.getString(Notification.EXTRA_TITLE) != sending }
        val db = TrackerApp.of(app).db
        runBlocking(Dispatchers.IO) { db.rides().insert(ride(state = RideState.RECORDING).copy(key = "")) }
        started.startCommand(0, 8)
        val until = System.currentTimeMillis() + PASSES_MS
        turn { System.currentTimeMillis() < until }
        assertFalse(shadowOf(started.get()).isStoppedBySelf)
        assertTrue(RecordingService.listens)
    }

    /** The main thread's tasks one by one, while [on], or till the wait is over. */
    private fun turn(on: () -> Boolean) {
        val until = System.currentTimeMillis() + WAIT_MS
        while (on() && System.currentTimeMillis() < until) {
            if (shadowOf(
                    Looper.getMainLooper(),
                ).isIdle
            ) {
                Thread.sleep(1)
            } else {
                shadowOf(Looper.getMainLooper()).runOneTask()
            }
        }
    }

    @Test
    fun aLinkThatComesIsToldToTheCallsSender() {
        service = Robolectric.buildService(RecordingService::class.java, Intent()).create()
        val links = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks
        // the pass that takes the word goes on the main thread, which this test holds
        links.single().onAvailable(ShadowNetwork.newInstance(1))
        assertTrue(
            TrackerApp
                .of(app)
                .help.back
                .get(),
        )
    }

    @Test
    fun theTracksAnswerAfterAFailureAsksForAPassTheWaitingCallGoesIn() {
        service = Robolectric.buildService(RecordingService::class.java, Intent()).create()
        TrackerApp.of(app).sender.linkHeard()
        // held from the asking until the pass, which goes on the main thread this test holds, is over
        assertTrue(ShadowPowerManager.getLatestWakeLock()?.isHeld == true)
    }

    @Test
    fun recordingAgainTakesAwayTheNoticeThatItStopped() {
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        val manager = app.getSystemService(NotificationManager::class.java)
        Notices.post(app, R.string.recording_stopped)
        assertNotNull(shadowOf(manager).getNotification(R.string.recording_stopped))
        service =
            Robolectric
                .buildService(RecordingService::class.java, Intent().setAction(RecordingService.ACTION_RECORD))
                .create()
                .startCommand(0, 1)
        assertNull(shadowOf(manager).getNotification(R.string.recording_stopped))
    }

    @Test
    fun aFullStorageEndsWithItsService() {
        shadowOf(
            app,
        ).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val started =
            Robolectric
                .buildService(RecordingService::class.java, Intent().setAction(RecordingService.ACTION_RECORD))
                .create()
                .startCommand(0, 1)
        RecordingService.storageFull = true // as a position the storage could not take sets it
        started.destroy()
        assertFalse(RecordingService.storageFull) // the screen's restart is not held back by a service gone
    }

    @Test
    fun theNoticeSaysACallUntilTheSiteHasItThenTheRideAgain() {
        // Start during a call the site has not yet received: the call first.
        assertEquals(
            R.string.help_title,
            RecordingService.passTitle(calling = true, recording = true, listens = true, fed = true),
        )
        // The call received: the ride's notice again, not the call's for the rest of the ride.
        assertEquals(
            R.string.recording_title,
            RecordingService.passTitle(calling = false, recording = true, listens = true, fed = true),
        )
        // Listening only for a call's fresh place.
        assertEquals(
            R.string.help_title,
            RecordingService.passTitle(calling = false, recording = false, listens = true, fed = true),
        )
        assertEquals(
            R.string.sending_title,
            RecordingService.passTitle(calling = false, recording = false, listens = false, fed = false),
        )
    }

    @Test
    fun aRideRoomSaysRecordsThatNoListenerRecordsIsNotCalledRecording() {
        // Restarted on Android 11 and later: Room says the ride records, the satellites are not had.
        assertEquals(
            R.string.sending_title,
            RecordingService.passTitle(calling = false, recording = true, listens = true, fed = false),
        )
        assertEquals(
            R.string.help_title,
            RecordingService.passTitle(calling = true, recording = true, listens = true, fed = false),
        )
    }
}
