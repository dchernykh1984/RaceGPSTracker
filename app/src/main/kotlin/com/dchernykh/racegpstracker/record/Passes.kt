package com.dchernykh.racegpstracker.record

import kotlinx.coroutines.CancellationException

/**
 * What the service's senders' loop does after a pass (R2, R4): fixes pass the loop each second while
 * it listens; without them -- a restart on Android 11 and later records nothing, the permission gone,
 * only sending -- an alarm brings the next pass, and a ride still recording has its end looked at
 * every minute. Kept apart from the service, so its rules are tried without a phone.
 */
object Passes {
    const val MINUTE_MS = 60_000L

    sealed interface Then {
        /** Nothing is left to send and nothing listens: the service ends. */
        data object Stop : Then

        /** The fixes bring the next pass. */
        data object Fixes : Then

        /** Due already -- pieces wait and the site answered --: the next pass at once, the lock held (R4). */
        data object AtOnce : Then

        /** An alarm allowed while idle at this elapsed-realtime moment. */
        data class Alarm(
            val at: Long,
        ) : Then
    }

    /** Free space the recording needs to go on after the storage was full. */
    const val ROOM_BYTES = 10L * 1024 * 1024

    /**
     * The recording stopped by a full storage is tried again once the phone has room, at most once a
     * minute (R2: the backlog waits for room) -- a full storage stays full no notice more often.
     */
    fun tryRoomAgain(
        fullAt: Long,
        now: Long,
        freeBytes: Long,
    ): Boolean = now - fullAt >= MINUTE_MS && freeBytes >= ROOM_BYTES

    /**
     * One pass of both senders (R7): the calls' first, each apart, so the track's failing -- the storage
     * full throws in its cut or its answer's write -- never holds a call back. A pass that failed never
     * stops the recording (FR-007): that sender goes again in a minute. The earliest next moment, or null
     * when neither has anything left.
     */
    suspend fun senders(
        calls: suspend () -> Long?,
        track: suspend () -> Long?,
        now: () -> Long,
        failed: (Throwable) -> Unit,
    ): Long? = listOfNotNull(apart(calls, now, failed), apart(track, now, failed)).minOrNull()

    private suspend fun apart(
        sender: suspend () -> Long?,
        now: () -> Long,
        failed: (Throwable) -> Unit,
    ): Long? =
        runCatching { sender() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrElse {
                failed(it)
                now() + MINUTE_MS
            }

    fun then(
        next: Long?,
        now: Long,
        fed: Boolean,
        recording: Boolean,
        listens: Boolean,
    ): Then {
        // A ride that records with no fix coming has nothing new to say: a pass each minute looks at its end
        // and sends what waits; a pass due already -- a backlog's burst, a call pressed -- goes at once.
        val idle = recording && !fed
        val due = if (idle && (next == null || next > now)) now + MINUTE_MS else next
        return when {
            due != null && due <= now -> Then.AtOnce
            due != null -> Then.Alarm(due)
            listens -> Then.Fixes
            else -> Then.Stop
        }
    }
}
