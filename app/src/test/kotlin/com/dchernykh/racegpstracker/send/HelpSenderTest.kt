package com.dchernykh.racegpstracker.send

import android.content.Context
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Piece
import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.ride
import com.dchernykh.racegpstracker.net.Reply
import com.dchernykh.racegpstracker.net.TrackerClient
import com.dchernykh.racegpstracker.record.Fix
import kotlinx.coroutines.flow.first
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
class HelpSenderTest {
    private lateinit var db: TrackerDatabase
    private lateinit var calls: HelpCalls
    private lateinit var help: HelpSender
    private var elapsed = 10 * 60_000L
    private var clock = 1_797_236_400_000L
    private var boot: Int? = null
    private val sent = mutableListOf<JSONObject>()
    private var reply = Reply.NONE
    private var full: SQLiteException? = null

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
        calls =
            HelpCalls(db, { elapsed }, { clock }, boot = { boot }) { call ->
                full?.let { throw it }
                db.help().put(call)
            }
        help =
            HelpSender(
                db,
                calls,
                exchanges,
                TrackerClient("https://example.test") { "en" },
                link,
            )
    }

    @After
    fun close() = db.close()

    private fun site(
        received: Boolean = true,
        calledOff: Boolean = false,
        answered: Boolean = false,
        held: String = "[]",
    ) = Reply(
        200,
        """{"help": {"id": "x", "received": $received, "called_off": $calledOff, "answered": $answered},
        "held": $held, "refused": [], "waiting": [], "finished": false, "whole": false}""",
    )

    private suspend fun press(place: Place? = null): String {
        val rideId = db.rides().insert(ride(state = RideState.RECORDING))
        return calls.press(db.rides().get(rideId)!!, clock, elapsed, place).first.id
    }

    private fun fix(elapsedMs: Long) =
        Fix(
            time = clock,
            elapsedNanos = elapsedMs * 1_000_000,
            latitude = 43.2381,
            longitude = 76.945,
            accuracy = 5f,
            speed = null,
            mock = false,
        )

    @Test
    fun aCallGoesAtOnceThenEveryMinuteUntilReceivedThenEveryFiveUntilAnswered() =
        runBlocking {
            val id = press()
            val first = elapsed
            assertEquals(first + HelpCalls.MINUTE_MS, help.tick()) // no link: again in a minute
            assertEquals(id, sent.single().getJSONObject("help").getString("id"))
            elapsed += HelpCalls.MINUTE_MS
            reply = site()
            assertEquals(elapsed + HelpSender.FIVE_MINUTES_MS, help.tick())
            assertEquals(2, sent.size)
            elapsed += HelpCalls.MINUTE_MS
            help.tick()
            assertEquals(2, sent.size) // received: not before five minutes
            elapsed += 4 * HelpCalls.MINUTE_MS
            reply = site(answered = true)
            assertNull(help.tick()) // answered: settled
            assertEquals(3, sent.size)
            assertTrue(calls.open().isEmpty())
        }

    @Test
    fun aLinkBackSendsACallTheSiteHasNotAtOnceAndOneItHasAtItsPace() =
        runBlocking {
            press()
            help.tick() // no link
            elapsed += 5_000
            help.tick()
            assertEquals(1, sent.size) // its minute not over
            assertTrue(help.failing) // the track's next answer is a link back for it
            help.linkBack() // there for seconds at a bend: the track went, the call waited out its minute (audit)
            assertFalse(help.failing)
            repeat(2) { help.tick() }
            assertEquals(2, sent.size) // gone again before the answer: tried once for one link back
            help.linkBack()
            reply = site()
            help.tick()
            assertEquals(3, sent.size)
            help.linkBack()
            help.tick()
            assertEquals(3, sent.size) // received: every five minutes
        }

    @Test
    fun aLinkBackSendsACallUnderAnOlder403TooTheEntryMayBeBack() =
        runBlocking {
            press()
            db
                .rides()
                .all()
                .single()
                .let { db.rides().update(it.copy(blocked = Blocked.ENTRY_REJECTED)) }
            assertEquals(elapsed + HelpSender.FIVE_MINUTES_MS, help.tick()) // no link
            elapsed += 10_000
            help.linkBack()
            help.tick()
            assertEquals(2, sent.size)
        }

    @Test
    fun aRejectedEntryTriesTheCallEveryFiveMinutesWithoutTheLock() =
        runBlocking {
            press()
            reply = Reply(403, "{}")
            assertEquals(elapsed + HelpSender.FIVE_MINUTES_MS, help.tick())
            assertEquals(
                Blocked.ENTRY_REJECTED,
                db
                    .rides()
                    .all()
                    .single()
                    .blocked,
            )
            assertFalse(calls.unreceived())
        }

    @Test
    fun theSitesAnswerToACallAfterA403LiftsTheRidesBlock() =
        runBlocking {
            press()
            reply = Reply(403, "{}")
            help.tick()
            elapsed += HelpSender.FIVE_MINUTES_MS
            reply = site(received = false)
            assertEquals(elapsed + HelpCalls.MINUTE_MS, help.tick()) // every minute again until received
            assertNull(
                db
                    .rides()
                    .all()
                    .single()
                    .blocked,
            )
            assertTrue(calls.unreceived())
        }

    @Test
    fun aKeyGoneEndsTheCall() =
        runBlocking {
            press()
            reply = Reply(401, "{}")
            assertNull(help.tick())
            assertTrue(calls.open().isEmpty()) // the screen: it reaches no one
        }

    @Test
    fun aFreshFixAfterAnOldPlaceSendsTheCallAtOnceAndEndsTheListening() =
        runBlocking {
            press(Place(t = clock - 600_000, lat = 1, lon = 2, elapsed = null))
            help.tick()
            assertTrue(calls.wantsFix())
            assertFalse(calls.fix(fix(elapsed - 2 * HelpCalls.MINUTE_MS))) // older than a minute at the press
            assertTrue(calls.fix(fix(elapsed + 1_000)))
            assertFalse(calls.wantsFix())
            assertFalse(calls.fix(fix(elapsed + 2_000))) // once
            help.tick()
            val now = sent.last().getJSONObject("now")
            assertEquals(43_238_100, now.getInt("lat"))
            assertEquals(2, sent.size)
        }

    @Test
    fun aReceivedCallWhoseFreshPlaceFoundNoLinkGoesWithTheLink() =
        runBlocking {
            reply = site()
            press(Place(t = clock - 600_000, lat = 1, lon = 2, elapsed = null))
            help.tick()
            reply = Reply.NONE // the signal lost as the fix comes
            calls.fix(fix(elapsed + 1_000))
            help.tick()
            assertEquals(2, sent.size)
            reply = site()
            repeat(2) {
                help.linkBack()
                help.tick()
            }
            assertEquals(3, sent.size) // the place told, at its pace again
            assertEquals(43_238_100, sent.last().getJSONObject("now").getInt("lat"))
        }

    @Test
    fun theNewestPlaceGoesWithTheCallRoomsOrTheKeptOne() =
        runBlocking {
            press(Place(t = clock - 5_000, lat = 1, lon = 2, elapsed = null))
            val rideId =
                db
                    .rides()
                    .all()
                    .single()
                    .id
            db.positions().insertRow(
                Position(
                    rideId = rideId,
                    t = clock,
                    clock = clock,
                    lat = 7,
                    lon = 8,
                    acc = 3,
                    speed = 0,
                    battery = 50,
                    flags = 0,
                ),
            )
            help.tick()
            assertEquals(7, sent.single().getJSONObject("now").getInt("lat"))
        }

    @Test
    fun aCallingOffIsToldAtOnceAndSettledWhenTheSiteSaysSo() =
        runBlocking {
            val id = press()
            reply = site()
            help.tick()
            calls.callOff(id)
            reply = site(calledOff = true)
            assertNull(help.tick())
            assertTrue(sent.last().getJSONObject("help").getBoolean("called_off"))
        }

    @Test
    fun theWorkSendsNothingWithinAMinuteOfTheServicesTry() =
        runBlocking {
            val id = press()
            help.tick()
            elapsed += 30_000
            assertEquals(HelpCalls.MINUTE_MS, help.byWork(id, null))
            assertEquals(1, sent.size)
            elapsed += 31_000
            reply = site()
            assertEquals(HelpSender.FIVE_MINUTES_MS, help.byWork(id, null))
            assertEquals(2, sent.size)
        }

    @Test
    fun aDayAfterTheEventsEndTheCallStops() =
        runBlocking {
            val end = clock - HelpCalls.DAY_MS - 1
            val rideId = db.rides().insert(ride(state = RideState.ENDED, endsAt = end))
            calls.press(db.rides().get(rideId)!!, end - 1, elapsed, null)
            assertNull(help.tick())
            assertTrue(sent.isEmpty())
        }

    @Test
    fun aCallOnAnEventOfDaysGoesOnThoughTheSiteSaidNothingSinceTheStart() =
        runBlocking {
            val days = ride(state = RideState.RECORDING, endsAt = clock + HelpCalls.DAY_MS)
            val rideId = db.rides().insert(days)
            calls.press(db.rides().get(rideId)!!, clock - HelpCalls.DAY_MS - 1, elapsed, null)
            help.tick()
            assertEquals(1, sent.size)
        }

    @Test
    fun aCallGoesOnOnceTheRideIsEndedOnAnEventPutOffUnknownToThePhone() =
        runBlocking {
            val rideId = db.rides().insert(ride(state = RideState.ENDED, endsAt = clock - HelpCalls.DAY_MS - 1))
            calls.press(db.rides().get(rideId)!!, clock, elapsed, null)
            help.tick()
            assertEquals(1, sent.size)
        }

    @Test
    fun aCallOfARideWhoseEndIsUnknownStopsADayAfterItsPress() =
        runBlocking {
            val rideId = db.rides().insert(ride(state = RideState.RECORDING))
            calls.press(db.rides().get(rideId)!!, clock - HelpCalls.DAY_MS - 1, elapsed, null)
            assertNull(help.tick())
            assertTrue(sent.isEmpty())
        }

    @Test
    fun aRideThatRecordsAfterTheEndThePhoneKnewSendsItsCall() =
        runBlocking {
            // put off, and Start pressed on the new day before the site could say the new end
            val late = ride(state = RideState.RECORDING, endsAt = clock - HelpCalls.DAY_MS - 1).copy(agreed = true)
            val rideId = db.rides().insert(late)
            val ride = HelpCalls.keyRide(db.rides().all(), "2026-12-20", clock)!!
            assertEquals(rideId, ride.id)
            calls.press(ride, clock, elapsed, null)
            help.tick()
            assertEquals(1, sent.size)
        }

    @Test
    fun aCallMoreThanADayAfterTheLastEventsEndHasNoKeyAndTheScreenSaysSo() {
        val end = clock - HelpCalls.DAY_MS
        val over = ride(state = RideState.ENDED, endsAt = end - 1).copy(id = 1, agreed = true)
        assertNull(HelpCalls.keyRide(listOf(over), "2026-12-20", clock))
        assertEquals(1L, HelpCalls.keyRide(listOf(over.copy(endsAt = end)), "2026-12-20", clock)?.id)
    }

    @Test
    fun aCallGoesWithTheRideRecordingElseTodaysElseTheNewestGoodKeyTheRiderAgreedFor() {
        val old = ride(entryId = 1).copy(id = 1, firstDay = "2026-11-01", agreed = true)
        val today = ride(entryId = 2).copy(id = 2, firstDay = "2026-12-20", endsAt = clock + 1, agreed = true)
        val recording =
            ride(
                entryId = 3,
                state = RideState.RECORDING,
            ).copy(id = 3, firstDay = "2026-10-01", agreed = true)
        val gone = ride(entryId = 4).copy(id = 4, blocked = Blocked.KEY_GONE, agreed = true)
        val unagreed = ride(entryId = 5, state = RideState.RECORDING).copy(id = 5)
        assertEquals(3L, HelpCalls.keyRide(listOf(old, today, recording, gone, unagreed), "2026-12-20", clock)?.id)
        assertEquals(2L, HelpCalls.keyRide(listOf(old, today, gone), "2026-12-20", clock)?.id)
        assertEquals(1L, HelpCalls.keyRide(listOf(old, gone), "2026-12-20", clock)?.id)
        assertNull(HelpCalls.keyRide(listOf(gone, unagreed), "2026-12-20", clock))
    }

    @Test
    fun aCallKeptInRoomBeforeTheStorageFilledIsOneCallAndKeepsItsPace() =
        runBlocking {
            val id = press()
            full = SQLiteFullException("database or disk is full") // the storage filled after the press
            reply = site()
            help.tick() // the try's moment and the site's answer go to memory now
            assertEquals(1, calls.open().size)
            assertEquals(
                id,
                calls
                    .open()
                    .single()
                    .first.id,
            )
            assertTrue(
                calls
                    .open()
                    .single()
                    .first.received,
            )
            help.tick()
            help.tick()
            assertEquals(1, sent.size) // received: the next in five minutes, not at every pass
        }

    /** SQLite undoes the whole exchange itself then, and Room says only that it cannot (review). */
    @Test
    fun aCallTheSiteHasIsReceivedThoughTheStorageTakesNothingElseOfItsAnswer() =
        runBlocking {
            val id = press()
            val rideId = calls.get(id)!!.rideId
            db.pieces().insert(Piece(rideId = rideId, seq = 1, firstPositionId = 1, lastPositionId = 2, body = "{}"))
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER full BEFORE UPDATE ON pieces BEGIN SELECT RAISE(ROLLBACK, 'disk is full'); END",
            )
            reply = site(held = "[[1, 1]]")
            help.tick()
            assertTrue(calls.get(id)!!.received)
        }

    @Test
    fun aCallingOffMadeWhileAnotherCallIsInFlightGoesWithItsOwnRequest() =
        runBlocking {
            val rideId = db.rides().insert(ride(state = RideState.RECORDING))
            val ride = db.rides().get(rideId)!!
            val later = calls.press(ride, clock, elapsed, null).first.id
            val first = calls.press(ride, clock + 1, elapsed, null).first.id // newer: sent first
            reply = site()
            val calledOff =
                HelpSender(
                    db,
                    calls,
                    Exchanges(db, Cutter(db) { "a1b2c3d4e5f6" }),
                    TrackerClient("https://x") { "en" },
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
                            // The rider calls the other off while this one's request is on its way.
                            if (body.getJSONObject("help").getString("id") ==
                                first
                            ) {
                                runBlocking { calls.callOff(later) }
                            }
                            return reply
                        }
                    },
                )
            calledOff.tick()
            val second = sent.single { it.getJSONObject("help").getString("id") == later }
            assertTrue(second.getJSONObject("help").getBoolean("called_off"))
            assertTrue(calls.get(later)!!.calledOff)
        }

    @Test
    fun theScreenSeesACallKeptInMemory() =
        runBlocking {
            full = SQLiteException("cannot rollback - no transaction is active") // what a transaction leaves of it
            val id = press()
            assertEquals(listOf(id), calls.observe().first().map { it.id })
        }

    @Test
    fun aTryBeforeThePhonesRestartCountsAsNone() =
        runBlocking {
            val id = press()
            help.tick()
            calls.update(id) { it.copy(lastTryAt = elapsed + 10 * 60 * HelpCalls.MINUTE_MS) } // the old boot's clock
            help.tick()
            assertEquals(2, sent.size) // due at once, not in ten hours
        }

    @Test
    fun afterThePhonesRestartEveryFixIsNewerThanThePress() =
        runBlocking {
            val rideId = db.rides().insert(ride(state = RideState.RECORDING).copy(agreed = true))
            calls.press(db.rides().get(rideId)!!, clock, pressed = elapsed + 5 * 60 * HelpCalls.MINUTE_MS, place = null)
            assertTrue(calls.wantsFix())
            assertTrue(calls.fix(fix(elapsed))) // the new boot's fix: fresh, sent at once
            assertFalse(calls.wantsFix())
        }

    @Test
    fun afterThePhonesRestartAPlaceOverAMinuteOlderThanThePressWaitsForANewFix() =
        runBlocking {
            val rideId = db.rides().insert(ride(state = RideState.RECORDING).copy(agreed = true))
            val pressed = elapsed + 5 * 60 * HelpCalls.MINUTE_MS // by the old boot's elapsed realtime
            val fiveMinutes = 5 * HelpCalls.MINUTE_MS
            val old = Place(t = clock - fiveMinutes, lat = 1, lon = 2, elapsed = pressed - fiveMinutes)
            calls.press(db.rides().get(rideId)!!, clock, pressed, old)
            assertTrue(calls.wantsFix()) // five minutes older than the press by its own time: the satellites stay on
            assertTrue(calls.fix(fix(elapsed))) // the new boot's first fix: fresh, sent at once
            assertFalse(calls.wantsFix())
        }

    @Test
    fun aNewBootUpLongerThanTheOldOneWasAtThePressStillJudgesByTheFixesOwnTime() =
        runBlocking {
            boot = 1
            press()
            boot = 2
            elapsed += 50 * HelpCalls.MINUTE_MS // the new boot up an hour, the old one ten minutes at the press
            val early = fix(HelpCalls.MINUTE_MS).copy(time = clock + 30 * HelpCalls.MINUTE_MS) // after the press
            assertTrue(calls.fix(early))
            assertFalse(calls.wantsFix()) // the satellites let go
        }

    @Test
    fun aTryBeforeARestartCountsAsNoneThoughTheNewBootIsUpLonger() =
        runBlocking {
            boot = 1
            press()
            help.tick()
            boot = 2
            elapsed += 30_000 // the new boot up longer than the old one was at the try
            help.tick()
            assertEquals(2, sent.size) // at once, not a minute after the old boot's try
        }

    @Test
    fun aRestartIsSeenByEitherSignTheBootsOrElapsedRealtimeBehind() {
        assertTrue(HelpCalls.restarted(then = 1, now = 2, elapsedThen = 1_000, elapsedNow = 9_000))
        // A ROM keeping no count, or the press reading it before the boot raised it: elapsed realtime behind.
        assertTrue(HelpCalls.restarted(then = 1, now = 1, elapsedThen = 9_000, elapsedNow = 1_000))
        assertFalse(HelpCalls.restarted(then = 1, now = 1, elapsedThen = 1_000, elapsedNow = 9_000))
    }

    @Test
    fun aCallRateLimitedOrRefusedKeepsItsMinuteAndHoldsNoPiece() =
        runBlocking {
            press()
            reply = Reply(429, "")
            assertEquals(elapsed + HelpCalls.MINUTE_MS, help.tick()) // never the track's growing pause
            elapsed += HelpCalls.MINUTE_MS
            reply = Reply(400, "{}")
            help.tick()
            assertNull(
                db
                    .rides()
                    .all()
                    .single()
                    .blocked,
            ) // a call's own 400 holds no piece
        }
}
