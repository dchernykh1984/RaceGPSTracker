package com.dchernykh.racegpstracker.record

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

@RunWith(RobolectricTestRunner::class)
class RecordingServiceTest {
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
}
