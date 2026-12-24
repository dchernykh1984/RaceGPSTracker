package com.dchernykh.racegpstracker.send

/**
 * When the next exchange goes (R4), counted by elapsed realtime: every 15 s while recording, at
 * once while pieces wait and the site answered, a growing pause after a failure (5 s doubling to 5
 * minutes) or after the site's `later` for the whole event (a minute doubling to 30, pieces alone);
 * after a 400 or 403 the usual pace, the request itself held to the hourly try ([Exchanges.next]);
 * on a constrained link a burst -- the newest position alone, then five pieces --, then a minute.
 */
class Pace {
    /** The elapsed-realtime moment the next exchange is due. */
    var nextAt = 0L
        private set

    private var failures = 0

    /** The last exchange failed: no link, or a site that did not answer. */
    val failing get() = failures > 0
    private var laterStep = 0L
    private var laterUntil = 0L
    private var burst = 0
    private val answeredIn = ArrayDeque<Long>()

    /** Whether pieces wait out the site's `later` for the whole event; the newest position goes on. */
    fun piecesPaused(now: Long) = now < laterUntil

    /** On a constrained link a burst begins with a request of the newest position alone (R4). */
    fun opensBurst(constrained: Boolean) = constrained && burst == 0

    /** Not constrained, and its last three exchanges each answered within two seconds (R3). */
    fun good(constrained: Boolean) = !constrained && answeredIn.size == GOOD_ANSWERS && answeredIn.all { it <= GOOD_MS }

    fun due(now: Long) = now >= nextAt

    fun after(
        outcome: Outcome,
        now: Long,
        tookMs: Long,
        recording: Boolean,
        constrained: Boolean,
    ) {
        // A burst ends with any answer but one that has more to send on a constrained link: the next opens anew.
        if (outcome !is Outcome.Answered || !constrained) burst = 0
        nextAt =
            when (outcome) {
                is Outcome.Answered -> now + answered(outcome, tookMs, recording, constrained, now)
                Outcome.Failed -> now + failed()
                is Outcome.Held -> {
                    failures = 0
                    now + if (recording) EVERY_MS else AFTER_MS
                }
            }
    }

    /** Nothing to send this time (a 403 before its hourly try): looked at again at the usual pace. */
    fun skip(
        now: Long,
        recording: Boolean,
    ) {
        nextAt = now + if (recording) EVERY_MS else AFTER_MS
    }

    private fun answered(
        outcome: Outcome.Answered,
        tookMs: Long,
        recording: Boolean,
        constrained: Boolean,
        now: Long,
    ): Long {
        failures = 0
        answeredIn.addLast(tookMs)
        if (answeredIn.size > GOOD_ANSWERS) answeredIn.removeFirst()
        if (outcome.eventLater) {
            laterStep = (laterStep * 2).coerceIn(MINUTE_MS, LATER_MOST_MS)
            laterUntil = now + laterStep
        } else if (!piecesPaused(now)) {
            laterStep = 0
        }
        val more = outcome.more && !piecesPaused(now)
        return when {
            // The opening request and five pieces.
            more && constrained && ++burst > BURST -> {
                burst = 0
                MINUTE_MS
            }
            more -> 0
            else -> {
                burst = 0
                if (recording) EVERY_MS else AFTER_MS
            }
        }
    }

    private fun failed(): Long {
        val pause = (FIRST_FAILURE_MS shl failures.coerceAtMost(MAX_SHIFT)).coerceAtMost(FAILED_MOST_MS)
        failures++
        return pause
    }

    /** The system's word that a link is back cuts a failure's wait (FR-010). */
    fun linkBack(now: Long) {
        if (failing) nextAt = now
    }

    /** Something new to say at once: Start, a call pressed, the rider's End. */
    fun now(now: Long) {
        nextAt = now
    }

    companion object {
        const val EVERY_MS = 15_000L
        const val AFTER_MS = 60_000L
        const val MINUTE_MS = 60_000L
        const val LATER_MOST_MS = 30 * 60_000L
        const val FIRST_FAILURE_MS = 5_000L
        const val FAILED_MOST_MS = 5 * 60_000L
        const val BURST = 5
        const val GOOD_ANSWERS = 3
        const val GOOD_MS = 2_000L
        private const val MAX_SHIFT = 10
    }
}
