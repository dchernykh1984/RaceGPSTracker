package com.dchernykh.racegpstracker.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceTest {
    private val answered = Outcome.Answered(more = false, eventLater = false)
    private val more = Outcome.Answered(more = true, eventLater = false)
    private val eventLater = Outcome.Answered(more = false, eventLater = true)

    @Test
    fun recordingGoesEveryFifteenSecondsAndAtOnceWhilePiecesWait() {
        val pace = Pace()
        pace.after(answered, now = 1_000, tookMs = 100, recording = true, constrained = false)
        assertEquals(16_000, pace.nextAt)
        pace.after(more, now = 2_000, tookMs = 100, recording = true, constrained = false)
        assertEquals(2_000, pace.nextAt)
        pace.after(answered, now = 3_000, tookMs = 100, recording = false, constrained = false)
        assertEquals(63_000, pace.nextAt) // a ride ended: a minute
    }

    @Test
    fun aFailureWaitsFiveSecondsDoublingToFiveMinutesAndALinkBackCutsIt() {
        val pace = Pace()
        val waits =
            (1..9).map {
                pace.after(Outcome.Failed, now = 0, tookMs = 0, recording = true, constrained = false)
                pace.nextAt
            }
        assertEquals(listOf(5_000L, 10_000, 20_000, 40_000, 80_000, 160_000, 300_000, 300_000, 300_000), waits)
        pace.linkBack(now = 7)
        assertEquals(7, pace.nextAt)
        pace.after(answered, now = 10, tookMs = 0, recording = true, constrained = false)
        pace.linkBack(now = 11) // no failure to cut
        assertEquals(15_010, pace.nextAt)
    }

    @Test
    fun theEventsLaterPausesThePiecesAMinuteDoublingToHalfAnHour() {
        val pace = Pace()
        pace.after(eventLater, now = 0, tookMs = 0, recording = true, constrained = false)
        assertTrue(pace.piecesPaused(59_999))
        assertFalse(pace.piecesPaused(60_000))
        assertEquals(15_000, pace.nextAt) // the newest position goes on
        pace.after(eventLater, now = 60_000, tookMs = 0, recording = true, constrained = false)
        assertTrue(pace.piecesPaused(60_000 + 119_999))
        repeat(10) { pace.after(eventLater, now = 0, tookMs = 0, recording = true, constrained = false) }
        assertTrue(pace.piecesPaused(Pace.LATER_MOST_MS - 1))
        assertFalse(pace.piecesPaused(Pace.LATER_MOST_MS))
    }

    @Test
    fun aConstrainedLinksBurstIsThePositionAloneAndFivePiecesThenAMinute() {
        val pace = Pace()
        assertTrue(pace.opensBurst(constrained = true))
        assertFalse(pace.opensBurst(constrained = false))
        val waits =
            (1..7).map {
                pace.after(more, now = 0, tookMs = 0, recording = true, constrained = true)
                pace.nextAt to pace.opensBurst(constrained = true)
            }
        val inBurst = 0L to false
        assertEquals(listOf(inBurst, inBurst, inBurst, inBurst, inBurst, 60_000L to true, inBurst), waits)
    }

    @Test
    fun aGoodLinkIsThreeQuickAnswersOnAnOrdinaryOne() {
        val pace = Pace()
        repeat(2) { pace.after(answered, now = 0, tookMs = 2_000, recording = true, constrained = false) }
        assertFalse(pace.good(constrained = false))
        pace.after(answered, now = 0, tookMs = 500, recording = true, constrained = false)
        assertTrue(pace.good(constrained = false))
        assertFalse(pace.good(constrained = true))
        pace.after(answered, now = 0, tookMs = 2_001, recording = true, constrained = false)
        assertFalse(pace.good(constrained = false))
    }

    @Test
    fun aRefusalKeepsTheUsualPaceTheRequestItselfHeldToTheHour() {
        val pace = Pace()
        pace.after(Outcome.Failed, now = 0, tookMs = 0, recording = true, constrained = false)
        pace.after(Outcome.Held("update"), now = 100, tookMs = 0, recording = true, constrained = false)
        assertEquals(15_100, pace.nextAt)
        pace.linkBack(now = 200) // the failures were reset by the site's answer
        assertEquals(15_100, pace.nextAt)
        pace.skip(now = 300, recording = false)
        assertEquals(60_300, pace.nextAt)
    }

    @Test
    fun aBurstCutShortByAFailureOrAnOrdinaryLinkOpensTheNextWithThePositionAlone() {
        val pace = Pace()
        pace.after(more, now = 0, tookMs = 0, recording = true, constrained = true)
        pace.after(Outcome.Failed, now = 0, tookMs = 0, recording = true, constrained = true)
        assertTrue(pace.opensBurst(constrained = true))
        pace.after(more, now = 0, tookMs = 0, recording = true, constrained = true)
        pace.after(more, now = 0, tookMs = 0, recording = true, constrained = false) // the link ordinary a while
        assertTrue(pace.opensBurst(constrained = true))
    }
}
