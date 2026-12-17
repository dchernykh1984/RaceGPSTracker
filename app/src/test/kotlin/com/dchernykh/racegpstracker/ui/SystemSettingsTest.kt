package com.dchernykh.racegpstracker.ui

import android.Manifest
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private val fine = Manifest.permission.ACCESS_FINE_LOCATION

    @Test
    fun aFirstRequestTheRiderDismissedOpensNoSettings() {
        val refused = mapOf(fine to false)
        assertNull(SystemSettings.refusedForGood(refused, located = false, rationale = { false }, asked = { false }))
    }

    @Test
    fun theLocationRefusedForGoodOpensItsSettingsAndOnlyThen() {
        val refused = mapOf(fine to false)
        assertEquals(
            Warning.LOCATION,
            SystemSettings.refusedForGood(refused, false, rationale = { false }, asked = { true }),
        )
        // The system may still ask: no settings yet.
        assertNull(SystemSettings.refusedForGood(refused, false, rationale = { true }, asked = { true }))
        assertNull(SystemSettings.refusedForGood(mapOf(fine to true), true, rationale = { false }, asked = { true }))
    }

    @Test
    fun theStorageRefusedForGoodOpensItsSettingsTooTheLocationsFirst() {
        val storage = Manifest.permission.WRITE_EXTERNAL_STORAGE
        val located = mapOf(fine to true, storage to false)
        assertEquals(
            Warning.STORAGE,
            SystemSettings.refusedForGood(located, true, rationale = { false }, asked = { true }),
        )
        val neither = mapOf(fine to false, storage to false)
        assertEquals(
            Warning.LOCATION,
            SystemSettings.refusedForGood(neither, false, rationale = { false }, asked = { true }),
        )
    }
}
