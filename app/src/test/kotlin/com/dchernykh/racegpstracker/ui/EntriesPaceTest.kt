package com.dchernykh.racegpstracker.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntriesPaceTest {
    @Test
    fun aReturnToTheScreenAsksOnceAMinuteHasPassedSinceTheLastAsk() {
        assertFalse(EntriesPace.onReturn(Answer.GOT, askedAgoMs = 59_000))
        assertTrue(EntriesPace.onReturn(Answer.GOT, askedAgoMs = 60_000))
        assertTrue(EntriesPace.onReturn(Answer.WAITING, askedAgoMs = 0)) // the first, or after a sign-out
        assertTrue(EntriesPace.onReturn(Answer.NONE, askedAgoMs = 0))
    }

    @Test
    fun theTickAsksOnlyWhileSeenAndNoneOnItsWay() {
        assertTrue(EntriesPace.onTick(Answer.NONE, 0, seen = true, asking = false)) // the site's silence
        assertFalse(EntriesPace.onTick(Answer.NONE, 0, seen = false, asking = false)) // out of sight: no request
        assertFalse(EntriesPace.onTick(Answer.NONE, 0, seen = true, asking = true)) // one on its way already
        assertFalse(EntriesPace.onTick(Answer.GOT, 299_000, seen = true, asking = false))
        assertTrue(EntriesPace.onTick(Answer.GOT, 300_000, seen = true, asking = false)) // an entry come meanwhile
        assertFalse(EntriesPace.onTick(Answer.WAITING, 600_000, seen = true, asking = false))
    }

    @Test
    fun anAskGoesOnlyWhileSeenAndNoneOnItsWayAForcedOnePastTheMinute() {
        assertTrue(EntriesPace.now(seen = true, busy = false, force = true, Answer.GOT, askedAgoMs = 0)) // a tap's
        assertFalse(EntriesPace.now(seen = false, busy = false, force = true, Answer.GOT, askedAgoMs = 0)) // left
        assertFalse(EntriesPace.now(seen = true, busy = true, force = true, Answer.NONE, askedAgoMs = 0)) // queued
        assertFalse(EntriesPace.now(seen = true, busy = false, force = false, Answer.GOT, askedAgoMs = 1_000))
        assertTrue(EntriesPace.now(seen = true, busy = false, force = false, Answer.GOT, askedAgoMs = 60_000))
    }
}
