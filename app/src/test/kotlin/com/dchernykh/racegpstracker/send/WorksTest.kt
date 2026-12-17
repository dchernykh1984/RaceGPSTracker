package com.dchernykh.racegpstracker.send

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WorksTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        val configuration = Configuration.Builder().setExecutor(SynchronousExecutor()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
    }

    @Test
    fun startEndOrAnUpdateSendsAtOnceInPlaceOfALinkWaitingItsHour() {
        SendAfterRide.enqueue(context, Exchanges.RETRY_MS) // the hourly try a refusal set
        SendAfterRide.now(context)
        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(SendAfterRide.NAME).get()
        val waiting = infos.filter { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(1, waiting.size)
        assertEquals(0L, waiting.single().initialDelayMillis)
    }

    @Test
    fun theChainsOwnNextLinkWaitsBehindTheRunInProgress() {
        SendAfterRide.enqueue(context, SendAfterRide.MOST_MS)
        SendAfterRide.enqueue(context, SendAfterRide.MOST_MS)
        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(SendAfterRide.NAME).get()
        assertEquals(2, infos.size) // appended, never replacing a run that may be sending
    }

    @Test
    fun aCallPressedOrCalledOffGoesAtOnceInPlaceOfItsWaitingLink() {
        HelpWork.enqueue(context, "c0ffee01", HelpSender.FIVE_MINUTES_MS)
        HelpWork.now(context, "c0ffee01")
        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork("help-c0ffee01").get()
        val waiting = infos.filter { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(1, waiting.size)
        assertEquals(0L, waiting.single().initialDelayMillis)
    }
}
