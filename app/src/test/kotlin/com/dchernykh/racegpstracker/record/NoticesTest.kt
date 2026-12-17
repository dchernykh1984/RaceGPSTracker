package com.dchernykh.racegpstracker.record

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class NoticesTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)

    @Test
    fun eachKindOfNoticeStandsByItselfAndGoesWhenNoLongerTrue() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Notices.post(app, R.string.storage_full)
        Notices.post(app, R.string.location_off)
        assertEquals(2, shadowOf(manager).allNotifications.size) // neither hides the other
        Notices.clear(app, R.string.location_off)
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }
}
