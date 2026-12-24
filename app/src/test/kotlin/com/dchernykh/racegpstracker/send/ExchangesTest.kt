package com.dchernykh.racegpstracker.send

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.PieceCode
import com.dchernykh.racegpstracker.data.PieceState
import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.ride
import com.dchernykh.racegpstracker.net.Reply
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
class ExchangesTest {
    private lateinit var db: TrackerDatabase
    private lateinit var cutter: Cutter
    private lateinit var exchanges: Exchanges
    private var rideId = 0L

    @Before
    fun setUp() =
        runBlocking {
            db = TrackerDatabase.open(ApplicationProvider.getApplicationContext<Context>(), name = null)
            cutter = Cutter(db) { "a1b2c3d4e5f6" }
            exchanges = Exchanges(db, cutter)
            rideId = db.rides().insert(ride(state = RideState.RECORDING))
        }

    @After
    fun close() = db.close()

    private fun record(
        count: Int,
        from: Int = 0,
    ) = runBlocking {
        repeat(count) { i ->
            val s = from + i
            db.positions().insertRow(
                Position(
                    rideId = rideId,
                    t = 1_797_236_340_000 + s * 1000L,
                    clock = 1_797_236_340_100 + s * 1000L,
                    lat = 43_238_100 + s,
                    lon = 76_945_000,
                    acc = 6,
                    speed = 83,
                    battery = 71,
                    flags = if (s == 0) 2 else 0,
                ),
            )
        }
    }

    private fun answer(
        held: String = "[]",
        piece: String? = null,
        extra: String = "",
    ) = Reply(
        200,
        """{${piece?.let {
            "\"piece\": $it,"
        } ?: ""} "held": $held, "refused": [], "waiting": [], "finished": false, "whole": false $extra}""",
    )

    private suspend fun ride() = db.rides().get(rideId)!!

    @Test
    fun nothingIsCutBeforeTheSiteGaveItsNumbers() =
        runBlocking {
            record(120)
            val first = exchanges.next(ride(), good = true, now = 0, piecesPaused = false)!!
            assertNull(first.pieceSeq) // the newest position alone
            assertEquals(1_797_236_459_000, first.body.getJSONObject("now").getLong("t"))
            exchanges.apply(rideId, first, answer(held = "[[1, 3]]"), now = 1)
            assertEquals(4, ride().firstSeq) // a database lost: above the site's highest
            assertEquals(4, exchanges.next(ride(), good = true, now = 2, piecesPaused = false)!!.pieceSeq)
        }

    @Test
    fun aThinLinksBurstOpensWithTheNewestPositionAloneAndGoesOnOnlyToWhatWaits() =
        runBlocking {
            record(30)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            val idle = exchanges.next(ride(), good = false, now = 2, piecesPaused = false, opens = true)!!
            assertEquals(
                Outcome.Answered(more = false, eventLater = false),
                exchanges.apply(rideId, idle, answer(), now = 3),
            )
            record(60, from = 30)
            val opening = exchanges.next(ride(), good = false, now = 4, piecesPaused = false, opens = true)!!
            assertNull(opening.pieceSeq) // the newest position alone, though a minute waits to be cut
            assertTrue(opening.body.has("now"))
            assertEquals(
                Outcome.Answered(more = true, eventLater = false),
                exchanges.apply(rideId, opening, answer(), now = 5),
            )
            val piece = exchanges.next(ride(), good = false, now = 6, piecesPaused = false)!!
            assertEquals(60, piece.body.getJSONObject("piece").getInt("count"))
            Rides.end(db, rideId, now = 7)
            val ended = exchanges.next(ride(), good = false, now = 8, piecesPaused = false, opens = true)!!
            // The cut piece unsent and the word finished unsaid: the burst goes on.
            assertEquals(
                Outcome.Answered(more = true, eventLater = false),
                exchanges.apply(rideId, ended, answer(), now = 9),
            )
        }

    @Test
    fun atEndWithEveryPositionCutTheLastNumberGoesInTheSameRequest() =
        runBlocking {
            record(60)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            val piece = exchanges.next(ride(), good = false, now = 2, piecesPaused = false)!!
            exchanges.apply(rideId, piece, answer(held = "[[1, 1]]", piece = """{"result": "kept"}"""), now = 3)
            Rides.end(db, rideId, now = 4)
            val end = exchanges.next(ride(), good = false, now = 5, piecesPaused = false)!!
            assertEquals(1, end.body.getJSONObject("finished").getInt("pieces")) // not a minute later
        }

    @Test
    fun aPieceIsColumnsOfDifferencesFlagsToo() =
        runBlocking {
            record(3)
            val body = Cutter.body(7, "a1b2c3d4e5f6", db.positions().oldestUncut(rideId, 3))
            assertEquals("[1797236340000,1000,1000]", body.getJSONArray("t").toString())
            assertEquals("[43238100,1,1]", body.getJSONArray("lat").toString())
            assertEquals("[2,-2,0]", body.getJSONArray("flags").toString()) // summed back to 2, 0, 0
            assertEquals("[1797236340100,1000,1000]", body.getJSONArray("clock").toString())
            assertEquals("[76945000,0,0]", body.getJSONArray("lon").toString())
            assertEquals("[6,0,0]", body.getJSONArray("acc").toString())
            assertEquals("[83,0,0]", body.getJSONArray("speed").toString())
            assertEquals("[71,0,0]", body.getJSONArray("battery").toString())
            assertEquals(7, body.getInt("seq"))
            assertEquals(3, body.getInt("count"))
            assertEquals("a1b2c3d4e5f6", body.getString("source"))
        }

    @Test
    fun aThinLinkCutsAMinuteAGoodOneUpToTen() =
        runBlocking {
            record(700)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            val good = exchanges.next(ride(), good = true, now = 2, piecesPaused = false)!!
            assertEquals(600, good.body.getJSONObject("piece").getInt("count"))
            exchanges.apply(rideId, good, answer(held = "[[1, 1]]", piece = """{"result": "kept"}"""), now = 3)
            val thin = exchanges.next(ride(), good = false, now = 4, piecesPaused = false)!!
            assertEquals(60, thin.body.getJSONObject("piece").getInt("count")) // 100 were left
        }

    @Test
    fun atEndTheLastFewAreAPieceAndTheLastNumberIsSaid() =
        runBlocking {
            record(70)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            val first = exchanges.next(ride(), good = false, now = 2, piecesPaused = false)!!
            assertEquals(60, first.body.getJSONObject("piece").getInt("count"))
            exchanges.apply(rideId, first, answer(held = "[[1, 1]]", piece = """{"result": "kept"}"""), now = 3)
            Rides.end(db, rideId, now = 4)
            val last = exchanges.next(ride(), good = false, now = 5, piecesPaused = false)!!
            assertEquals(10, last.body.getJSONObject("piece").getInt("count"))
            assertEquals(2, ride().finishedPieces)
            exchanges.apply(rideId, last, answer(held = "[[1, 2]]", piece = """{"result": "kept"}"""), now = 6)
            val finished = exchanges.next(ride(), good = false, now = 7, piecesPaused = false)!!
            assertEquals(2, finished.body.getJSONObject("finished").getInt("pieces"))
            exchanges.apply(
                rideId,
                finished,
                Reply(200, """{"held": [[1, 2]], "refused": [], "waiting": [], "finished": true, "whole": true}"""),
                8,
            )
            assertTrue(ride().finishedTold && ride().whole)
        }

    @Test
    fun theWordFinishedTheSiteLostIsSaidAgain() =
        runBlocking {
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            Rides.end(db, rideId, now = 2)
            // An earlier word answered for this one, then a piece above it took it back on the site.
            db.rides().update(ride().copy(finishedPieces = 16, finishedTold = true))
            exchanges.apply(rideId, exchanges.next(ride(), true, 3, false)!!, answer(), now = 4)
            assertFalse(ride().finishedTold)
            assertEquals(16, exchanges.next(ride(), true, 5, false)!!.finished)
        }

    @Test
    fun aRideOfNoPieceSaysZeroAndIsWhole() =
        runBlocking {
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            Rides.end(db, rideId, now = 2)
            exchanges.next(ride(), good = true, now = 3, piecesPaused = false)!! // settles the last number
            assertEquals(0, ride().finishedPieces)
            val finished = exchanges.next(ride(), good = true, now = 4, piecesPaused = false)!!
            assertEquals(0, finished.finished)
            exchanges.apply(
                rideId,
                finished,
                Reply(200, """{"held": [], "refused": [], "waiting": [], "finished": true, "whole": true}"""),
                5,
            )
            assertTrue(ride().whole)
        }

    @Test
    fun theSitesWholeCountsOnlyWhenItsRangesNameEveryNumber() =
        runBlocking {
            record(10)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            Rides.end(db, rideId, now = 2)
            val piece = exchanges.next(ride(), good = true, now = 3, piecesPaused = false)!!
            exchanges.apply(rideId, piece, answer(piece = """{"result": "kept"}"""), now = 4)
            val finished = exchanges.next(ride(), good = true, now = 5, piecesPaused = false)!!
            val lacking = """{"held": [], "refused": [], "waiting": [], "finished": true, "whole": true}"""
            exchanges.apply(rideId, finished, Reply(200, lacking), 6)
            assertFalse(ride().whole) // its ranges name no piece 1
            val named = """{"held": [[1, 1]], "refused": [], "waiting": [], "finished": true, "whole": true}"""
            exchanges.apply(rideId, Request(ride().key, JSONObject()), Reply(200, named), 7)
            assertTrue(ride().whole)
        }

    @Test
    fun aPieceOutsideTheDaysIsKnownSoThoughItsOwnAnswerWasLost() =
        runBlocking {
            record(10)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            Rides.end(db, rideId, now = 2)
            exchanges.apply(rideId, exchanges.next(ride(), good = true, now = 3, piecesPaused = false)!!, Reply.NONE, 4)
            val finished = exchanges.next(ride(), good = true, now = 5, piecesPaused = false)!!
            val answer = """{"held": [], "refused": [], "waiting": [[1, 1]], "finished": true, "whole": true}"""
            exchanges.apply(rideId, finished, Reply(200, answer), 6)
            assertTrue(ride().whole)
            assertEquals(1, db.pieces().outsideDays(rideId)) // asked about once a day
            assertEquals(PieceCode.OUTSIDE_DAYS, db.pieces().get(rideId, 1)!!.code) // and the card says why
        }

    @Test
    fun whatAWholeTrackKeepsForLaterIsOutsideTheDaysWhateverWasSaidOfItBefore() =
        runBlocking {
            record(10)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            Rides.end(db, rideId, now = 2)
            val off = answer(piece = """{"result": "later", "code": "tracking_off"}""")
            exchanges.apply(rideId, exchanges.next(ride(), good = true, now = 3, piecesPaused = false)!!, off, 4)
            assertEquals(PieceCode.TRACKING_OFF, db.pieces().get(rideId, 1)!!.code) // not whole: the site's own reason
            // The timing on again, the piece sent once more and the answer that its days are others lost: on a
            // thin link the newest position goes next, and its answer calls the ride whole.
            val finished = exchanges.next(ride(), good = true, now = 5, piecesPaused = false)!!
            val answer = """{"held": [], "refused": [], "waiting": [[1, 1]], "finished": true, "whole": true}"""
            exchanges.apply(rideId, finished, Reply(200, answer), 6)
            assertTrue(ride().whole)
            assertEquals(PieceCode.OUTSIDE_DAYS, db.pieces().get(rideId, 1)!!.code)
        }

    @Test
    fun aRideCutAfterItsDatabaseWasLostIsWholeByTheRangesAlone() =
        runBlocking {
            record(10)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(held = "[[1, 3]]"), now = 1)
            Rides.end(db, rideId, now = 2)
            val piece = exchanges.next(ride(), good = true, now = 3, piecesPaused = false)!!
            assertEquals(4, piece.pieceSeq)
            exchanges.apply(rideId, piece, answer(held = "[[1, 4]]", piece = """{"result": "kept"}"""), now = 4)
            val finished = exchanges.next(ride(), good = true, now = 5, piecesPaused = false)!!
            val answer = """{"held": [[1, 4]], "refused": [], "waiting": [], "finished": true, "whole": false}"""
            exchanges.apply(rideId, finished, Reply(200, answer), 6)
            assertTrue(ride().whole)
        }

    @Test
    fun theRangesOfAnyAnswerSettleThePiecesTheyName() =
        runBlocking {
            record(60)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            exchanges.next(ride(), good = false, now = 2, piecesPaused = false)!! // piece 1 cut, its answer lost
            exchanges.apply(rideId, Request(ride().key, JSONObject()), answer(held = "[[1, 1]]"), now = 3)
            assertEquals(PieceState.HELD, db.pieces().get(rideId, 1)!!.state)
        }

    @Test
    fun eachPiecesAnswerKeepsItsState() =
        runBlocking {
            record(180)
            exchanges.apply(rideId, exchanges.next(ride(), false, 0, false)!!, answer(), now = 1)
            val one = exchanges.next(ride(), false, 2, false)!!
            exchanges.apply(rideId, one, answer(piece = """{"result": "later", "code": "outside_days"}"""), now = 3)
            assertEquals(PieceState.LATER, db.pieces().get(rideId, 1)!!.state)
            val two = exchanges.next(ride(), false, 4, false)!! // the next goes on meanwhile
            assertEquals(2, two.pieceSeq)
            val outcome =
                exchanges.apply(
                    rideId,
                    two,
                    answer(piece = """{"result": "later", "code": "tracking_off"}"""),
                    5,
                )
            assertTrue((outcome as Outcome.Answered).eventLater)
            val again = exchanges.next(ride(), false, 6, false)!! // the event's pause over: tried again
            assertEquals(2, again.pieceSeq)
            exchanges.apply(rideId, again, answer(piece = """{"result": "refused", "code": "malformed"}"""), 7)
            assertEquals(PieceState.REFUSED, db.pieces().get(rideId, 2)!!.state)
            assertEquals("malformed", db.pieces().get(rideId, 2)!!.code)
        }

    @Test
    fun theSitesEndCountsOnceGivenWhileRecording() =
        runBlocking {
            exchanges.apply(
                rideId,
                exchanges.next(ride(), true, 0, false)!!,
                answer(extra = ""","ends_at": 1797379200000"""),
                1,
            )
            assertEquals(1_797_379_200_000, ride().endsAt)
            assertTrue(ride().endsKnown)
        }

    @Test
    fun refusalsOfTheRequestHoldTheRide() =
        runBlocking {
            record(60)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            val piece = exchanges.next(ride(), true, 2, false)!!
            assertEquals(Outcome.Held(Blocked.UPDATE), exchanges.apply(rideId, piece, Reply(400, "{}"), 3))
            assertEquals(Outcome.Held(Blocked.KEY_GONE), exchanges.apply(rideId, piece, Reply(401, "{}"), 4))
            assertEquals(Outcome.Held(Blocked.ENTRY_REJECTED), exchanges.apply(rideId, piece, Reply(403, "{}"), 5))
            assertEquals(Outcome.Failed, exchanges.apply(rideId, piece, Reply(503, ""), 6))
            assertEquals(Outcome.Failed, exchanges.apply(rideId, piece, Reply.NONE, 7))
        }

    @Test
    fun aWordFinishedTheSiteCannotReadHoldsTheTrackAsAPieceDoes() =
        runBlocking {
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            Rides.end(db, rideId, now = 2)
            exchanges.next(ride(), true, 3, false)!! // settles the last number
            val finished = exchanges.next(ride(), true, 3, false)!!
            assertEquals(0, finished.finished)
            assertEquals(Outcome.Held(Blocked.UPDATE), exchanges.apply(rideId, finished, Reply(400, "{}"), 4))
            assertNull(exchanges.next(ride(), true, 5, false)) // an ended ride: nothing till the hour
            val retry = exchanges.next(ride(), true, 4 + Exchanges.RETRY_MS, false)!!
            assertEquals(0, retry.finished)
            val took = """{"held": [], "refused": [], "waiting": [], "finished": true, "whole": true}"""
            exchanges.apply(rideId, retry, Reply(200, took), 5 + Exchanges.RETRY_MS)
            assertNull(ride().blocked) // an updated site took it
        }

    @Test
    fun aPieceTheSiteNoLongerNamesIsSentAgain() =
        runBlocking {
            record(60)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            val piece = exchanges.next(ride(), false, 2, false)!!
            exchanges.apply(rideId, piece, answer(held = "[[1, 1]]", piece = """{"result": "kept"}"""), now = 3)
            assertEquals(PieceState.HELD, db.pieces().get(rideId, 1)!!.state)
            exchanges.apply(rideId, Request(ride().key, JSONObject()), answer(held = "[]"), now = 4) // a restored site
            assertEquals(PieceState.WAITING, db.pieces().get(rideId, 1)!!.state)
            assertEquals(1, exchanges.next(ride(), false, 5, false)!!.pieceSeq)
        }

    @Test
    fun anAnswerThePhoneCannotReadIsAFailedRequestAndKeepsNothing() =
        runBlocking {
            val request = exchanges.next(ride(), true, 0, false)!!
            val broken =
                Reply(200, """{"held": [[1]], "refused": [], "waiting": [], "finished": false, "whole": false}""")
            assertEquals(Outcome.Failed, exchanges.apply(rideId, request, broken, now = 1))
            assertNull(ride().firstSeq) // nothing of it kept: the transaction rolled back
            assertNull(ride().lastAnswerAt)
        }

    @Test
    fun theWordFinishedABusySiteDidNotTakeWaitsItsPace() =
        runBlocking {
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            Rides.end(db, rideId, now = 2)
            exchanges.next(ride(), true, 3, false)!! // settles the last number
            val finished = exchanges.next(ride(), true, 4, false)!!
            assertEquals(0, finished.finished)
            assertEquals(
                Outcome.Answered(more = false, eventLater = false), // not at once again: a minute after
                exchanges.apply(rideId, finished, answer(), now = 5), // the site's lock timed out: finished false
            )
        }

    @Test
    fun aRequestWithAReplacedKeyIsSentAgainWithTheNew() =
        runBlocking {
            val old = exchanges.next(ride(), true, 0, false)!!
            db.rides().update(ride().copy(key = "new"))
            assertEquals(
                Outcome.Answered(more = true, eventLater = false),
                exchanges.apply(rideId, old, Reply(401, ""), 1),
            )
            assertNull(ride().blocked)
        }

    @Test
    fun aRejectedEntrySendsNothingUntilItsHourlyTry() =
        runBlocking {
            record(60)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            val piece = exchanges.next(ride(), true, 2, false)!!
            exchanges.apply(rideId, piece, Reply(403, "{}"), now = 10)
            assertNull(exchanges.next(ride(), true, 11, false)) // not even the newest position
            assertNull(exchanges.next(ride(), true, 10 + Exchanges.RETRY_MS - 1, false))
            val retry = exchanges.next(ride(), true, 10 + Exchanges.RETRY_MS, false)!!
            assertEquals(piece.pieceSeq, retry.pieceSeq)
            exchanges.apply(rideId, retry, answer(piece = """{"result": "kept"}"""), now = 10 + Exchanges.RETRY_MS)
            assertNull(ride().blocked) // an editor undid the rejection
        }

    @Test
    fun aPieceTheSiteCannotReadHoldsThePiecesAloneUntilTheHourlyTry() =
        runBlocking {
            record(60)
            exchanges.apply(rideId, exchanges.next(ride(), true, 0, false)!!, answer(), now = 1)
            val piece = exchanges.next(ride(), true, 2, false)!!
            exchanges.apply(rideId, piece, Reply(400, "{}"), now = 10)
            val position = exchanges.next(ride(), true, 11, false)!!
            assertNull(position.pieceSeq)
            assertTrue(position.body.has("now")) // the newest position goes on
            exchanges.apply(rideId, position, Reply(400, "{}"), now = 12) // its own request refused: nothing held
            assertEquals(10L, ride().blockedSince)
            assertEquals(piece.pieceSeq, exchanges.next(ride(), true, 10 + Exchanges.RETRY_MS, false)!!.pieceSeq)
        }

    @Test
    fun theStateAtStartSaysTheEventsEndAndWhatTheSiteHolds() =
        runBlocking {
            exchanges.state(
                rideId,
                Reply(
                    200,
                    """{"event": {"id": 1234, "ends_at": 1797379200000}, "held": [[1, 3]], "refused": [],
                    "waiting": [], "finished": false, "whole": false, "help": []}""",
                ),
                now = 1,
            )
            assertEquals(1_797_379_200_000, ride().endsAt)
            assertTrue(ride().endsKnown)
            assertEquals(4, ride().firstSeq)
            exchanges.state(rideId, Reply.NONE, now = 2) // no link: nothing changes
            assertEquals(4, ride().nextSeq)
        }

    @Test
    fun theNewestPositionSaysItsMockFlag() {
        val now =
            Exchanges.now(
                Position(rideId = 1, t = 5, clock = 6, lat = 1, lon = 2, acc = -1, speed = -1, battery = -1, flags = 1),
            )
        assertTrue(now.getBoolean("mock"))
        assertEquals(-1, now.getInt("acc"))
        assertFalse(
            Exchanges
                .now(
                    Position(
                        rideId = 1,
                        t = 5,
                        clock = 6,
                        lat = 1,
                        lon = 2,
                        acc = 1,
                        speed = 1,
                        battery = 1,
                        flags = 2,
                    ),
                ).getBoolean("mock"),
        )
    }

    @Test
    fun rangesNameTheirNumbers() {
        assertEquals(setOf(1, 2, 3, 7), Exchanges.numbers(JSONObject("""{"r": [[1, 3], [7, 7]]}""").getJSONArray("r")))
    }
}
