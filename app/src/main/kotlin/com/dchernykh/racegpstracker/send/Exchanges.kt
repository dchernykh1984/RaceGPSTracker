package com.dchernykh.racegpstracker.send

import android.util.Log
import androidx.room.withTransaction
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Piece
import com.dchernykh.racegpstracker.data.PieceCode
import com.dchernykh.racegpstracker.data.PieceState
import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.net.Reply
import com.dchernykh.racegpstracker.record.Positions
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One exchange's request and what went in it (R4). */
data class Request(
    val key: String,
    val body: JSONObject,
    val pieceSeq: Int? = null,
    val finished: Int? = null,
    /** A thin link's burst begun with the newest position alone (R4): its answer goes on to what waits. */
    val opens: Boolean = false,
) {
    /** It carries the track -- a piece or the word `finished` --, which a 400 holds until an update (R4). */
    val track get() = pieceSeq != null || finished != null
}

/** What an answer means for the sender's pace (R4). */
sealed interface Outcome {
    /** Answered; [more] when pieces or the word `finished` wait: the next exchange at once. */
    data class Answered(
        val more: Boolean,
        val eventLater: Boolean,
    ) : Outcome

    /** No answer, 429 or 5xx: again after a growing pause. */
    data object Failed : Outcome

    /** 400, 401 or 403 for this ride: [Blocked] kept with it. */
    data class Held(
        val why: String,
    ) : Outcome
}

/**
 * What an exchange carries and what its answer changes (R4): the newest position first, the word
 * `finished` once every position is cut, then the lowest piece the site holds in neither `held` nor
 * `refused`, cut if none waits; the answer applied in Room in one transaction.
 */
class Exchanges(
    private val db: TrackerDatabase,
    private val cutter: Cutter,
) {
    /**
     * The next request, or null while a 403 holds the ride: the key's every request is refused, so
     * nothing goes but the hourly try. A 400 holds the pieces alone: the newest position goes on
     * while the ride records; an ended one has nothing new to say before its hourly try. A burst
     * on a thin link [opens] with the newest position alone (R4).
     */
    suspend fun next(
        ride: Ride,
        good: Boolean,
        now: Long,
        piecesPaused: Boolean,
        opens: Boolean = false,
    ): Request? {
        val retry = ride.blocked != null && now - (ride.blockedSince ?: 0) >= RETRY_MS
        val silent = ride.blocked == Blocked.ENTRY_REJECTED || ride.state == RideState.ENDED
        if (ride.blocked != null && !retry && silent) return null
        val body = JSONObject().put("v", 1)
        db.positions().newest(ride.id)?.let { body.put("now", now(it)) }
        val held = (ride.blocked != null && !retry) || piecesPaused
        return when {
            held -> Request(ride.key, body)
            opens && body.has("now") -> Request(ride.key, body, opens = true)
            else -> after(ride, body, good, now)
        }
    }

    /** After the newest position: the word `finished`, else the lowest piece the site lacks, cut if none waits. */
    private suspend fun after(
        ride: Ride,
        body: JSONObject,
        good: Boolean,
        now: Long,
    ): Request {
        finishedWord(ride, body)?.let { return it }
        val piece =
            waiting(ride.id, now) ?: cutter.cut(ride.id, good)
                // Nothing to cut: the cut itself said an ended ride's last number (R3), the word in this request.
                ?: return db.rides().get(ride.id)?.let { finishedWord(it, body) } ?: Request(ride.key, body)
        body.put("piece", JSONObject(piece.body))
        return Request(ride.key, body, pieceSeq = piece.seq)
    }

    private suspend fun waiting(
        rideId: Long,
        now: Long,
    ): Piece? = db.pieces().next(rideId, now)

    suspend fun apply(
        rideId: Long,
        request: Request,
        reply: Reply,
        now: Long,
    ): Outcome =
        try {
            db.withTransaction {
                val ride = db.rides().get(rideId) ?: return@withTransaction Outcome.Failed
                // A request sent with a key a new one replaced since is sent again with the new (R4).
                if (request.key != ride.key) return@withTransaction Outcome.Answered(more = true, eventLater = false)
                val answer = reply.json()
                when {
                    reply.ok && answer != null -> answered(ride, request, answer, now)
                    reply.status == BAD_REQUEST && request.track -> hold(ride, Blocked.UPDATE, now)
                    reply.status == BAD_REQUEST -> Outcome.Answered(more = false, eventLater = false)
                    reply.status == UNAUTHORIZED -> hold(ride, Blocked.KEY_GONE, now)
                    reply.status == FORBIDDEN -> hold(ride, Blocked.ENTRY_REJECTED, now)
                    else -> Outcome.Failed
                }
            }
        } catch (malformed: JSONException) {
            // An answer the phone cannot read is a failed request: tried again after its pause, nothing kept.
            Log.w(TAG, "the site's answer could not be read", malformed)
            Outcome.Failed
        }

    /** The refusal kept with its moment: the next try an hour after it (R4). */
    private suspend fun hold(
        ride: Ride,
        why: String,
        now: Long,
    ): Outcome {
        db.rides().update(ride.copy(blocked = why, blockedSince = now))
        return Outcome.Held(why)
    }

    /**
     * `/tracker/state` at Start (R4): the event's end as it is now and what the site holds of this
     * source, as an exchange's answer without a piece.
     */
    suspend fun state(
        rideId: Long,
        reply: Reply,
        now: Long,
    ) {
        val answer = reply.json()?.takeIf { reply.ok }
        try {
            db.withTransaction {
                val ride = db.rides().get(rideId) ?: return@withTransaction
                if (answer == null) {
                    // The key gone: asked no more (R4).
                    if (reply.status == UNAUTHORIZED) hold(ride, Blocked.KEY_GONE, now)
                    return@withTransaction
                }
                answer.optJSONObject("event")?.opt("ends_at")?.let { answer.put("ends_at", it) }
                answered(ride, Request(ride.key, JSONObject()), answer, now)
            }
        } catch (malformed: JSONException) {
            Log.w(TAG, "the site's state could not be read", malformed)
        }
    }

    private suspend fun answered(
        before: Ride,
        request: Request,
        answer: JSONObject,
        now: Long,
    ): Outcome {
        val held = numbers(answer.optJSONArray("held"))
        val refused = numbers(answer.optJSONArray("refused"))
        val later = numbers(answer.optJSONArray("waiting"))
        var ride = numbered(refreshed(before, request, answer, now), held + refused + later)
        val eventLater =
            request.pieceSeq?.let { pieceAnswered(ride.id, it, answer.optJSONObject("piece"), now) } ?: false
        settle(ride.id, held, refused, later)
        ride = ride.copy(finishedTold = told(ride, request, answer))
        // Whole: the site's word, and its ranges naming every number from first_seq to the last; a
        // ride cut after its database was lost never hears it, and is settled by the ranges (R4).
        val lost = (ride.firstSeq ?: 1) > 1
        val whole = (answer.optBoolean("whole") || lost) && ride.finishedTold && covers(ride, held + refused + later)
        ride = ride.copy(whole = whole)
        db.rides().update(ride)
        if (whole) db.pieces().keptForItsDays(ride.id)
        return Outcome.Answered(more = more(ride, request, now) && !eventLater, eventLater = eventLater)
    }

    /**
     * The next exchange at once (R4): after a piece; after the word `finished` the site took -- busy,
     * it answers false, and the word waits the usual pace --; after a burst's opening while a piece
     * waits or the word is still to say; and while a minute waits to be cut.
     */
    private suspend fun more(
        ride: Ride,
        request: Request,
        now: Long,
    ): Boolean {
        val unsaid = ride.state == RideState.ENDED && !ride.finishedTold
        return request.pieceSeq != null ||
            (request.finished != null && ride.finishedTold) ||
            (request.opens && (unsaid || waiting(ride.id, now) != null)) ||
            db.positions().uncut(ride.id) >= Cutter.MINUTE
    }

    /** The piece sent: kept, refused for good, or later -- the whole event's, or its own days' (R4). */
    private suspend fun pieceAnswered(
        rideId: Long,
        seq: Int,
        answer: JSONObject?,
        now: Long,
    ): Boolean {
        val piece = db.pieces().get(rideId, seq) ?: return false
        val code = answer?.optString("code").orEmpty()
        when (answer?.optString("result")) {
            "kept" -> db.pieces().update(piece.copy(state = PieceState.HELD, code = ""))
            "refused" -> db.pieces().update(piece.copy(state = PieceState.REFUSED, code = code))
            "later" -> {
                val own = code == PieceCode.OUTSIDE_DAYS
                val next = now + if (own) OUTSIDE_DAYS_MS else 0
                db.pieces().update(piece.copy(state = PieceState.LATER, code = code, nextTry = next))
                return !own
            }
        }
        return false
    }

    /** The ranges every answer carries, a piece sent or not. */
    private suspend fun settle(
        rideId: Long,
        held: Set<Int>,
        refused: Set<Int>,
        later: Set<Int>,
    ) {
        for (piece in db.pieces().marks(rideId)) {
            val state =
                when (piece.seq) {
                    in held -> PieceState.HELD
                    in refused -> PieceState.REFUSED
                    in later -> PieceState.LATER
                    // Held once, named no more -- the site lost it --: sent again, as the contract's rule is (R4).
                    else -> PieceState.WAITING.takeIf { piece.state == PieceState.HELD }
                }
            if (state != null && state != piece.state) {
                // The site names waiting only what is outside the event's days, the answer that said so lost or not.
                val code = if (state == PieceState.LATER) PieceCode.OUTSIDE_DAYS else ""
                db.pieces().mark(rideId, piece.seq, state, code)
            }
        }
    }

    companion object {
        const val BAD_REQUEST = 400
        const val UNAUTHORIZED = 401
        const val FORBIDDEN = 403
        const val OUTSIDE_DAYS_MS = 60 * 60 * 1000L
        const val RETRY_MS = 60 * 60 * 1000L
        private const val TAG = "Exchanges"

        /** The word `finished` with the last piece's number: once every position is cut, until the site has it. */
        private fun finishedWord(
            ride: Ride,
            body: JSONObject,
        ): Request? {
            val finished =
                ride.finishedPieces?.takeIf { ride.state == RideState.ENDED && !ride.finishedTold } ?: return null
            body.put("finished", JSONObject().put("pieces", finished))
            return Request(ride.key, body, finished = finished)
        }

        /** Every number from the ride's `first_seq` to its `finished_pieces` named by the answer (R4). */
        private fun covers(
            ride: Ride,
            named: Set<Int>,
        ): Boolean {
            val first = ride.firstSeq ?: return false
            val last = ride.finishedPieces ?: return false
            return (first..last).all { it in named }
        }

        /** The answer's moment, the refusal it lifts, and the event's end as the site has it now. */
        private fun refreshed(
            before: Ride,
            request: Request,
            answer: JSONObject,
            now: Long,
        ): Ride {
            var ride = before.copy(lastAnswerAt = now)
            val lifted =
                ride.blocked == Blocked.ENTRY_REJECTED ||
                    ride.blocked == Blocked.KEY_GONE ||
                    (ride.blocked == Blocked.UPDATE && request.track)
            if (lifted) ride = ride.copy(blocked = null)
            if (answer.has("ends_at") && !answer.isNull("ends_at")) {
                ride =
                    ride.copy(
                        endsAt = answer.getLong("ends_at"),
                        endsKnown = ride.state == RideState.RECORDING || ride.endsKnown,
                    )
            }
            return ride
        }

        /** The site's numbers first: above its highest, before any cut (R3). */
        private fun numbered(
            ride: Ride,
            named: Set<Int>,
        ): Ride {
            if (ride.firstSeq != null) return ride
            val next = maxOf(ride.nextSeq, named.maxOrNull()?.plus(1) ?: 1)
            return ride.copy(nextSeq = next, firstSeq = next)
        }

        /**
         * The word `finished` told once the site took it; not told while the site has none -- an
         * earlier word answered for it, then a piece above it took it back --, so it is said again
         * with the phone's own last number (R4).
         */
        private fun told(
            ride: Ride,
            request: Request,
            answer: JSONObject,
        ): Boolean {
            val has = answer.optBoolean("finished")
            return when {
                !has -> false
                request.finished != null && ride.state == RideState.ENDED -> true
                else -> ride.finishedTold
            }
        }

        /** The newest position as the exchange's `now` (FR-009). */
        fun now(position: Position): JSONObject =
            JSONObject()
                .put("t", position.t)
                .put("clock", position.clock)
                .put("lat", position.lat)
                .put("lon", position.lon)
                .put("acc", position.acc)
                .put("speed", position.speed)
                .put("battery", position.battery)
                .put("mock", position.flags and Positions.MOCKED != 0)

        /** `[[1, 7], [9, 12]]` as the numbers it names. */
        fun numbers(ranges: JSONArray?): Set<Int> {
            val out = mutableSetOf<Int>()
            for (i in 0 until (ranges?.length() ?: 0)) {
                val range = ranges!!.getJSONArray(i)
                out.addAll(range.getInt(0)..range.getInt(1))
            }
            return out
        }
    }
}
