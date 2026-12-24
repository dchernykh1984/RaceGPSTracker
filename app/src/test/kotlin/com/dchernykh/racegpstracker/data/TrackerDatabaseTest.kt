package com.dchernykh.racegpstracker.data

import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackerDatabaseTest {
    private lateinit var db: TrackerDatabase

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("durable.db")
        db = TrackerDatabase.open(context, "durable.db")
    }

    @After
    fun close() = db.close()

    @Test
    fun theWritingConnectionSyncsEveryCommit() =
        runBlocking {
            val synchronous =
                db.withTransaction {
                    db.openHelper.writableDatabase.query("PRAGMA synchronous").use {
                        it.moveToFirst()
                        it.getInt(0)
                    }
                }
            // FULL: a committed position survives a power cut (R2). The journal's mode is a real
            // phone's: Robolectric's SQLite keeps its files in memory (the instrumented test).
            assertEquals(2, synchronous)
        }

    @Test
    fun theFilesAddressAndTheAgreementTouchNothingElseOfTheRide() =
        runBlocking {
            val id = db.rides().insert(ride())
            db.rides().update(db.rides().get(id)!!.copy(firstSeq = 4, lastAnswerAt = 9)) // an exchange's answer
            db.rides().keepFile(id, "/rides/a.track.txt")
            db.rides().agree(id)
            val ride = db.rides().get(id)!!
            assertEquals("/rides/a.track.txt", ride.fileUri)
            assertTrue(ride.agreed)
            assertEquals(4, ride.firstSeq)
            assertEquals(9L, ride.lastAnswerAt)
        }

    @Test
    fun theCountsCarryTheSitesReasonForWhatItKeepsForLaterTheEventsOwnFirst() =
        runBlocking {
            val id = db.rides().insert(ride(entryId = 1))
            val other = db.rides().insert(ride(entryId = 2))
            assertNull(
                db
                    .positions()
                    .observeCounts(id)
                    .first()
                    .later,
            )
            // the lowest piece is the one tried, so its answer is the site's last word: the event, closed when the
            // higher one was tried, is open again; a busy moment ("busy") and a piece's own days come after
            val codes = listOf("busy", PieceCode.OUTSIDE_DAYS, PieceCode.TRACKING_OFF, PieceCode.EVENT_CLOSED)
            for ((seq, code) in codes.withIndex()) {
                db.pieces().insert(Piece(id, seq + 1, 1, 1, "{}", PieceState.LATER, code))
            }
            db.pieces().insert(Piece(id, 5, 1, 1, "{}", PieceState.HELD))
            assertEquals(
                PieceCode.TRACKING_OFF,
                db
                    .positions()
                    .observeCounts(id)
                    .first()
                    .later,
            )
            for (seq in 3..4) db.pieces().mark(id, seq, PieceState.HELD, "")
            assertEquals(
                PieceCode.OUTSIDE_DAYS,
                db
                    .positions()
                    .observeCounts(id)
                    .first()
                    .later,
            )
            assertNull(
                db
                    .positions()
                    .observeCounts(other)
                    .first()
                    .later,
            )
        }

    @Test
    fun anUpdateTriesAtOnceThePiecesA400HeldAndNothingElse() =
        runBlocking {
            val held = db.rides().insert(ride(entryId = 1).copy(blocked = Blocked.UPDATE, blockedSince = 50))
            val rejected =
                db.rides().insert(
                    ride(entryId = 2).copy(blocked = Blocked.ENTRY_REJECTED, blockedSince = 50),
                )
            val free = db.rides().insert(ride(entryId = 3))
            db.rides().retryAfterUpdate()
            assertEquals(0L, db.rides().get(held)!!.blockedSince)
            assertEquals(50L, db.rides().get(rejected)!!.blockedSince)
            assertNull(db.rides().get(free)!!.blockedSince)
        }
}
