package com.dchernykh.racegpstracker.ui

/**
 * When the account's entries are asked of the site (the maintainer, 2026-12-20; review): each a request beside a
 * ride's sending on a thin link, so none while the app is out of sight, none overlapping, and only as often as the
 * screen needs -- a return to it once a minute has passed since the last ask; on it, an answer asked again every five
 * minutes (an entry registered meanwhile shows up by itself, as the screen says); while the site does not answer, on
 * the screen's half-minute tick.
 */
object EntriesPace {
    const val RETURN_MS = 60_000L
    const val ON_SCREEN_MS = 300_000L

    /** Whether an ask goes now: only while seen, never two at once, a return once a minute has passed (review). */
    fun now(
        seen: Boolean,
        busy: Boolean,
        force: Boolean,
        answer: Answer,
        askedAgoMs: Long,
    ): Boolean = seen && !busy && (force || onReturn(answer, askedAgoMs))

    /** Asked on a return to the screen. */
    fun onReturn(
        answer: Answer,
        askedAgoMs: Long,
    ): Boolean = answer != Answer.GOT || askedAgoMs >= RETURN_MS

    /** Asked on the screen's tick: only while it is seen, and none while one is on its way. */
    fun onTick(
        answer: Answer,
        askedAgoMs: Long,
        seen: Boolean,
        asking: Boolean,
    ): Boolean =
        seen &&
            !asking &&
            when (answer) {
                Answer.NONE -> true
                Answer.GOT -> askedAgoMs >= ON_SCREEN_MS
                Answer.WAITING -> false
            }
}
