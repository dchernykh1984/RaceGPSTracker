package com.dchernykh.racegpstracker.send

import android.content.Context
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.ride
import com.dchernykh.racegpstracker.net.Reply
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SenderTest {
    private lateinit var db: TrackerDatabase
    private lateinit var sender: Sender
    private var elapsed = 1_000L
    private val sent = mutableListOf<JSONObject>()
    private var reply = Reply(200, """{"held": [], "refused": [], "waiting": [], "finished": false, "whole": false}""")

    private val link =
        object : LinkSource {
            override fun constrained(network: Network?) = false

            override fun send(
                client: TrackerClient,
                key: String,
                body: JSONObject,
                constrained: Boolean,
                network: Network?,
            ): Reply {
                sent += body
                return reply
            }
        }

    @Before
    fun setUp() {
        db = TrackerDatabase.open(ApplicationProvider.getApplicationContext<Context>(), name = null)
        val exchanges = Exchanges(db, Cutter(db) { "a1b2c3d4e5f6" })
        sender = Sender(db, exchanges, TrackerClient("https://example.test") { "en" }, link, { elapsed }, { 5L })
    }

    @After
    fun close() = db.close()

    @Test
    fun aRecordingRideIsSentAndDueAgainInFifteenSeconds() =
        runBlocking {
            db.rides().insert(ride(state = RideState.RECORDING))
            assertEquals(16_000L, sender.tick())
            assertEquals(1, sent.size)
            elapsed = 2_000
            assertEquals(16_000L, sender.tick()) // not due: nothing sent
            assertEquals(1, sent.size)
        }

    @Test
    fun aFailedRequestWaitsAndTheLinkComingBackCutsTheWait() =
        runBlocking {
            db.rides().insert(ride(state = RideState.RECORDING))
            reply = Reply.NONE
            assertEquals(6_000L, sender.tick())
            elapsed = 3_000
            sender.linkBack()
            assertEquals(13_000L, sender.tick()) // sent at once, failed again: ten seconds now
            assertEquals(2, sent.size)
        }

    @Test
    fun aRideWhoseKeyIsGoneOrWaitsForItsStartIsNotSent() =
        runBlocking {
            db.rides().insert(ride(entryId = 1, state = RideState.RECORDING).copy(blocked = Blocked.KEY_GONE))
            db.rides().insert(ride(entryId = 2))
            assertNull(sender.tick())
            assertTrue(sent.isEmpty())
        }

    @Test
    fun aRejectedEntryThatNoLongerRecordsLeavesTheServiceToTheHourlyTries() =
        runBlocking {
            db.rides().insert(ride(state = RideState.ENDED).copy(blocked = Blocked.ENTRY_REJECTED, blockedSince = 5))
            assertNull(sender.tick())
            assertTrue(sent.isEmpty()) // nothing before the hour
            assertTrue(sender.held())
        }

    @Test
    fun aRideTheSiteHoldsWholeIsSettled() =
        runBlocking {
            db.rides().insert(ride(state = RideState.ENDED).copy(whole = true, finishedTold = true))
            assertNull(sender.tick())
            assertFalse(sender.held())
            assertTrue(sent.isEmpty())
        }
}
