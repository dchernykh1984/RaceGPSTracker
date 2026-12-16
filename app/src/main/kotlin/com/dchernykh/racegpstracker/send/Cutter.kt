package com.dchernykh.racegpstracker.send

import androidx.room.withTransaction
import com.dchernykh.racegpstracker.data.Piece
import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.TrackerDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * The one cutter (R3): a piece is cut when it is first sent, in one Room transaction with the
 * ride's next number, behind a mutex the service's loop and the works share, so no number is skipped
 * or given twice. Its body is built once and stored: a piece sent again is the same content.
 */
class Cutter(
    private val db: TrackerDatabase,
    private val source: () -> String,
) {
    private val lock = Mutex()

    /**
     * The next piece of [rideId], cut from its oldest uncut positions: at least a minute's while the
     * ride records, whatever is left once it ended; up to 600 on a good link, 60 on any other.
     * Null when nothing is to cut, or the site has not given its numbers yet (R3).
     */
    suspend fun cut(
        rideId: Long,
        good: Boolean,
    ): Piece? =
        lock.withLock {
            db.withTransaction {
                val ride = db.rides().get(rideId) ?: return@withTransaction null
                if (ride.firstSeq == null) return@withTransaction null // the site's numbers first
                val ended = ride.state == RideState.ENDED
                val waiting = db.positions().uncut(rideId)
                if (waiting == 0 || (!ended && waiting < MINUTE)) {
                    if (ended && waiting == 0 && ride.finishedPieces == null) {
                        db.rides().update(ride.copy(finishedPieces = ride.nextSeq - 1))
                    }
                    return@withTransaction null
                }
                val positions = db.positions().oldestUncut(rideId, if (good) MOST else MINUTE)
                val seq = ride.nextSeq
                val piece =
                    Piece(
                        rideId = rideId,
                        seq = seq,
                        firstPositionId = positions.first().id,
                        lastPositionId = positions.last().id,
                        body = body(seq, source(), positions).toString(),
                    )
                db.pieces().insert(piece)
                db.positions().markCut(rideId, seq, piece.firstPositionId, piece.lastPositionId)
                val last = ended && db.positions().uncut(rideId) == 0
                db.rides().update(ride.copy(nextSeq = seq + 1, finishedPieces = if (last) seq else ride.finishedPieces))
                piece
            }
        }

    /** End with nothing to cut: the last number said at once, once the site gave its numbers (R3). */
    suspend fun settle(rideId: Long) {
        cut(rideId, good = false)
    }

    companion object {
        const val MINUTE = 60
        const val MOST = 600

        /** The contract's piece: columns, each value after the first its difference from the one before. */
        fun body(
            seq: Int,
            source: String,
            positions: List<Position>,
        ): JSONObject =
            JSONObject()
                .put("seq", seq)
                .put("source", source)
                .put("count", positions.size)
                .put("t", column(positions) { it.t })
                .put("clock", column(positions) { it.clock })
                .put("lat", column(positions) { it.lat.toLong() })
                .put("lon", column(positions) { it.lon.toLong() })
                .put("acc", column(positions) { it.acc.toLong() })
                .put("speed", column(positions) { it.speed.toLong() })
                .put("battery", column(positions) { it.battery.toLong() })
                .put("flags", column(positions) { it.flags.toLong() }) // summed as every column (the site)

        private fun column(
            positions: List<Position>,
            value: (Position) -> Long,
        ): JSONArray {
            val out = JSONArray()
            var before = 0L
            positions.forEachIndexed { index, position ->
                val current = value(position)
                out.put(if (index == 0) current else current - before)
                before = current
            }
            return out
        }
    }
}
