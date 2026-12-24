package com.dchernykh.racegpstracker.send

import android.content.Context
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Piece
import com.dchernykh.racegpstracker.data.PieceCode
import com.dchernykh.racegpstracker.data.PieceState
import com.dchernykh.racegpstracker.data.Position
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

    private var thin = false
    private var during: () -> Unit = {}

    private val link =
        object : LinkSource {
            override fun constrained(network: Network?) = thin

            override fun send(
                client: TrackerClient,
                key: String,
                body: JSONObject,
                constrained: Boolean,
                network: Network?,
            ): Reply {
                sent += body
                during()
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
    fun aThinLinksBurstBeginsWithTheNewestPositionAloneThenThePiece() =
        runBlocking {
            thin = true
            val rideId = db.rides().insert(ride(state = RideState.RECORDING).copy(firstSeq = 1))
            repeat(120) { s ->
                val t = 1_797_236_340_000 + s * 1000L
                val position =
                    Position(
                        rideId = rideId,
                        t = t,
                        clock = t,
                        lat = 43_238_100 + s,
                        lon = 76_945_000,
                        acc = 6,
                        speed = 83,
                        battery = 71,
                        flags = 0,
                    )
                db.positions().insertRow(position)
            }
            sender.tick()
            sender.tick()
            assertTrue(sent[0].has("now"))
            assertFalse(sent[0].has("piece")) // a minute waits to be cut, and goes in the next request
            assertEquals(60, sent[1].getJSONObject("piece").getInt("count"))
        }

    @Test
    fun anAnswerAfterAFailureIsALinkBackOnceForACallThatWaits() =
        runBlocking {
            var heard = 0
            sender.linkHeard = { heard++ }
            db.rides().insert(ride(state = RideState.RECORDING))
            val answer = reply
            sender.tick()
            assertEquals(0, heard) // nothing failed before it
            reply = Reply.NONE // the signal weak, the network still called connected
            repeat(2) {
                elapsed += Pace.EVERY_MS
                sender.tick()
            }
            assertEquals(0, heard) // nor at a failure after a failure
            reply = answer
            repeat(2) {
                elapsed += Pace.EVERY_MS
                sender.tick()
            }
            assertEquals(5, sent.size)
            assertEquals(1, heard)
        }

    @Test
    fun anAnswerIsALinkBackForACallWhoseOwnRequestAloneFailed() =
        runBlocking {
            var heard = 0
            var failing = true // between two of the track's requests, each of them answered
            sender.callFailing = { failing }
            sender.linkHeard = {
                heard++
                failing = false
            }
            db.rides().insert(ride(state = RideState.RECORDING))
            repeat(2) {
                sender.tick()
                elapsed += Pace.EVERY_MS
            }
            assertEquals(2, sent.size)
            assertEquals(1, heard)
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
            elapsed = 13_000
            during = { sender.linkBack() } // the word comes in the middle of a request that fails yet
            assertEquals(13_000L, sender.tick())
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

    private suspend fun wholeRide(entryId: Long): Long =
        db.rides().insert(
            ride(entryId = entryId, state = RideState.ENDED)
                .copy(whole = true, finishedTold = true, firstSeq = 1, finishedPieces = 1, nextSeq = 2),
        )

    @Test
    fun aWholeRideKeepingPiecesOutsideTheDaysAsksTheSiteAndIsSentAgainWhenTheDatesTookOneIn() =
        runBlocking {
            val outside = wholeRide(1)
            db.pieces().insert(
                Piece(outside, 1, 0, 0, "{}", state = PieceState.LATER, code = PieceCode.OUTSIDE_DAYS),
            )
            val plain = wholeRide(2)
            db.pieces().insert(Piece(plain, 1, 0, 0, "{}", state = PieceState.HELD))
            val asked = mutableListOf<String>()
            val again =
                sender.outsideDays { key ->
                    asked += key
                    Reply(
                        200,
                        """{"event": {"id": 1234, "ends_at": 1797379200000}, "held": [], "refused": [],
                        "waiting": [[1, 1]], "finished": true, "whole": false, "help": []}""",
                    )
                }
            assertTrue(again)
            assertEquals(listOf("k-1"), asked) // the ride with nothing outside the days is not asked
            assertFalse(db.rides().get(outside)!!.whole)
            assertTrue(db.rides().get(plain)!!.whole)
        }

    @Test
    fun aWholeRideAnOlderAppLeftWithoutAReasonIsAskedAboutAndHasItThen() =
        runBlocking {
            val outside = wholeRide(1)
            db.pieces().insert(Piece(outside, 1, 0, 0, "{}", state = PieceState.LATER))
            sender.outsideDays {
                Reply(
                    200,
                    """{"event": {"id": 1234, "ends_at": 1797379200000}, "held": [], "refused": [],
                    "waiting": [[1, 1]], "finished": true, "whole": true, "help": []}""",
                )
            }
            assertEquals(PieceCode.OUTSIDE_DAYS, db.pieces().get(outside, 1)!!.code)
        }

    @Test
    fun aKeyGoneEndsTheDailyLook() =
        runBlocking {
            val outside = wholeRide(1)
            db.pieces().insert(
                Piece(outside, 1, 0, 0, "{}", state = PieceState.LATER, code = PieceCode.OUTSIDE_DAYS),
            )
            assertFalse(sender.outsideDays { Reply(401, "{}") })
            assertEquals(Blocked.KEY_GONE, db.rides().get(outside)!!.blocked)
            assertFalse(sender.outsideDays { error("asked again") })
        }
}
