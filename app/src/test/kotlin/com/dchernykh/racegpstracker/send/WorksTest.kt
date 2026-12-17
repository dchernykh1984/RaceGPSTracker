package com.dchernykh.racegpstracker.send

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.ride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @After
    fun close() = app.db.close()

    private val app get() = TrackerApp.of(context)

    private fun works(name: String) = WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()

    @Test
    fun aSendingWorkWithNothingLeftToSendEndsItsChain() =
        runBlocking {
            val result = TestListenableWorkerBuilder<SendAfterRide>(context).build().doWork()
            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(works(SendAfterRide.NAME).isEmpty())
        }

    @Test
    fun aRideA403HoldsSendsNothingAndTheWorkComesBackInAnHour() =
        runBlocking {
            val held =
                ride(
                    state = RideState.ENDED,
                ).copy(blocked = Blocked.ENTRY_REJECTED, blockedSince = app.settings.now())
            withContext(Dispatchers.IO) { app.db.rides().insert(held) }
            TestListenableWorkerBuilder<SendAfterRide>(context).build().doWork()
            assertEquals(Exchanges.RETRY_MS, works(SendAfterRide.NAME).single().initialDelayMillis)
        }

    @Test
    fun aCallsWorkForACallNoLongerKeptEndsItsChain() =
        runBlocking {
            val worker =
                TestListenableWorkerBuilder<HelpWork>(
                    context,
                ).setInputData(workDataOf("id" to "c0ffee02")).build()
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertTrue(works("help-c0ffee02").isEmpty())
        }

    @Test
    fun theDailyLookAtOutsideDaysWithNoRideThereStartsNoSending() =
        runBlocking {
            assertEquals(
                ListenableWorker.Result.success(),
                TestListenableWorkerBuilder<OutsideDays>(context).build().doWork(),
            )
            assertTrue(works(SendAfterRide.NAME).isEmpty())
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
