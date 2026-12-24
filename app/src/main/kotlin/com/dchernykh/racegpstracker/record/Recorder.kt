package com.dchernykh.racegpstracker.record

import android.database.sqlite.SQLiteException
import android.os.SystemClock
import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.storageFull
import com.dchernykh.racegpstracker.file.RideFiles
import java.util.concurrent.ConcurrentHashMap

/** What became of a fix (R2). */
sealed interface Taken {
    /** In Room, then in the ride's file. */
    data class Saved(
        val position: Position,
        val fileWritten: Boolean,
    ) : Taken

    /** The ride does not record: the fix came after End. */
    data object NotRecording : Taken

    /** The storage is full: the recording stops with its notice, never a crash (R2). */
    data object StorageFull : Taken

    /** Saved, and the event's end, as the site gave it since this Start, is past: the ride ended. */
    data class Ended(
        val position: Position,
    ) : Taken
}

/**
 * A ride's recording, a fix at a time (R2): each position in Room in its own transaction before the
 * next is asked for -- the caller takes fixes one after another --, then in the ride's file. The
 * first position after a start of the service, after Start again, after the location came back on,
 * or after more than a minute without a fix carries the break flag (R2).
 */
class Recorder(
    private val db: TrackerDatabase,
    private val files: RideFiles,
    private val settings: Settings,
    private val battery: () -> Int,
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) {
    /**
     * Each ride's last fix in this process: none -- the service's start, a break asked -- is a break. Taken
     * on the main thread, cleared from the senders' loop too: a map for both.
     */
    private val lastFixMs = ConcurrentHashMap<Long, Long>()

    /** Every ride's next position comes after a break: Start again, the location turned back on. */
    fun breakNext() {
        lastFixMs.clear()
    }

    suspend fun take(
        rideId: Long,
        fix: Fix,
    ): Taken {
        val fixMs = fix.elapsedNanos / NANOS_IN_MS
        // The phone's clock when the fix came, not when it is taken: one may wait behind a slow write.
        val now = clock() - (elapsed() - fixMs).coerceAtLeast(0)
        val gap = lastFixMs[rideId].let { it == null || fixMs - it > Positions.BREAK_AFTER_MS }
        val position = Positions.of(rideId, fix, now, battery(), gap)
        settings.clockOffset = position.t - now
        val stored = store(position)
        if (stored !is Taken.Saved) return stored
        lastFixMs[rideId] = fixMs
        val ride = db.rides().get(rideId) ?: return Taken.NotRecording
        val written = files.append(ride, stored.position, fixMs)
        return if (Rides.past(ride, stored.position.t)) {
            Rides.end(db, rideId, now)?.let { files.end(it) }
            Taken.Ended(stored.position)
        } else {
            stored.copy(fileWritten = written)
        }
    }

    /** In Room, in its own transaction, while the ride records. */
    @Suppress("SwallowedException") // the storage full is the answer: recording stops with its notice
    private suspend fun store(position: Position): Taken =
        try {
            db
                .positions()
                .saveWhileRecording(position)
                ?.let { Taken.Saved(position.copy(id = it), fileWritten = false) }
                ?: Taken.NotRecording
        } catch (full: SQLiteException) {
            if (storageFull(full)) Taken.StorageFull else throw full
        }

    private companion object {
        const val NANOS_IN_MS = 1_000_000L
    }
}
