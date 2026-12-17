package com.dchernykh.racegpstracker.ui

import android.Manifest
import android.app.Application
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WarningsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun noLocationAsksForItAndApproximateAloneAsksForThePreciseOne() {
        assertTrue(Warning.LOCATION in SystemSettings.warnings(app))
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        assertTrue(Warning.PRECISE in SystemSettings.warnings(app))
        assertFalse(Warning.LOCATION in SystemSettings.warnings(app))
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertFalse(Warning.PRECISE in SystemSettings.warnings(app))
    }

    @Test
    fun locationTurnedOffIsSaidOnTheScreenToo() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val location = app.getSystemService(LocationManager::class.java)
        shadowOf(location).setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        assertTrue(Warning.LOCATION_OFF in SystemSettings.warnings(app))
        shadowOf(location).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        assertFalse(Warning.LOCATION_OFF in SystemSettings.warnings(app))
    }
}
