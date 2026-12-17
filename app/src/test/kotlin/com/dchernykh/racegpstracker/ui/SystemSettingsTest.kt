package com.dchernykh.racegpstracker.ui

import android.Manifest
import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemSettingsTest {
    @Test
    fun startAsksTheStorageUpToAndroid9AndTheNotificationsFrom13() {
        val nine = SystemSettings.needed(Build.VERSION_CODES.P)
        assertTrue(Manifest.permission.WRITE_EXTERNAL_STORAGE in nine)
        assertFalse(Manifest.permission.POST_NOTIFICATIONS in nine)
        val sixteen = SystemSettings.needed(Build.VERSION_CODES.BAKLAVA)
        assertFalse(Manifest.permission.WRITE_EXTERNAL_STORAGE in sixteen)
        assertTrue(Manifest.permission.POST_NOTIFICATIONS in sixteen)
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in sixteen)
    }
}
