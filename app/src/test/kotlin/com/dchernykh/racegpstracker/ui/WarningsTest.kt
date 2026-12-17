package com.dchernykh.racegpstracker.ui

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.record.Notices
import com.dchernykh.racegpstracker.record.RecordingService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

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

    @Test
    @Config(sdk = [Build.VERSION_CODES.P])
    fun upToAndroid9TheStorageIsAskedFor() {
        assertTrue(Warning.STORAGE in SystemSettings.warnings(app))
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertFalse(Warning.STORAGE in SystemSettings.warnings(app))
    }

    @Test
    fun fromAndroid10TheStorageIsNeverAskedFor() = assertFalse(Warning.STORAGE in SystemSettings.warnings(app))

    @Test
    fun aFullStorageIsSaidOnTheScreenWhileItLasts() {
        RecordingService.storageFull = true
        try {
            assertTrue(Warning.STORAGE_FULL in SystemSettings.warnings(app))
        } finally {
            RecordingService.storageFull = false
        }
        assertFalse(Warning.STORAGE_FULL in SystemSettings.warnings(app))
    }

    @Test
    fun notificationsOffOrOneOfTheChannelsOffIsSaid() {
        val manager = app.getSystemService(NotificationManager::class.java)
        Notices.channels(app)
        assertFalse(Warning.NOTIFICATIONS in SystemSettings.warnings(app))
        shadowOf(manager).setNotificationsEnabled(false)
        assertTrue(Warning.NOTIFICATIONS in SystemSettings.warnings(app))
        shadowOf(manager).setNotificationsEnabled(true)
        manager.deleteNotificationChannel(Notices.NOTICE_CHANNEL)
        manager.createNotificationChannel(
            NotificationChannel(Notices.NOTICE_CHANNEL, "off", NotificationManager.IMPORTANCE_NONE),
        )
        assertTrue(Warning.NOTIFICATIONS in SystemSettings.warnings(app))
    }

    @Test
    fun theBatteryOptimizationAndARestrictedBackgroundAreSaid() {
        val power = app.getSystemService(PowerManager::class.java)
        assertTrue(Warning.BATTERY in SystemSettings.warnings(app))
        shadowOf(power).setIgnoringBatteryOptimizations(app.packageName, true)
        assertFalse(Warning.BATTERY in SystemSettings.warnings(app))
        assertFalse(Warning.RESTRICTED in SystemSettings.warnings(app))
        shadowOf(app.getSystemService(ActivityManager::class.java)).setBackgroundRestricted(true)
        assertTrue(Warning.RESTRICTED in SystemSettings.warnings(app))
    }
}
