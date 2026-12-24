package com.dchernykh.racegpstracker.ui

import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Counts
import com.dchernykh.racegpstracker.data.HelpCall
import com.dchernykh.racegpstracker.data.PieceCode
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.ride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WordsTest {
    private val call = HelpCall(id = "c", rideId = 1, t = 1)

    @Test
    fun theEventsNameIsInTheAppsLanguageElseAnyTheSiteGave() {
        val ride = ride().copy(titles = """{"ru": "", "en": "Gorge race", "kk": "Shatqal"}""")
        assertEquals("Shatqal", Words.title(ride, "kk"))
        assertEquals("Gorge race", Words.title(ride, "ru"))
        assertEquals("", Words.title(ride().copy(titles = "not json"), "en"))
    }

    @Test
    fun theSiteLastAnsweredInWholeMinutes() {
        assertNull(Words.minutesAgo(ride(), now = 1_000))
        assertEquals(2, Words.minutesAgo(ride().copy(lastAnswerAt = 0), now = 179_999))
        assertEquals(0, Words.minutesAgo(ride().copy(lastAnswerAt = 5_000), now = 1_000)) // a clock set back
    }

    @Test
    fun aRideSaysItsStateAndWhatHoldsIt() {
        val recording = ride(state = RideState.RECORDING)
        val today = 1_797_379_200_000
        assertEquals(R.string.state_searching, Words.state(recording, Counts(0, 0, null), today))
        assertEquals(R.string.state_recording, Words.state(recording, Counts(1, 0, today - 1_000), today))
        // a try at home the day before, no satellites yet at the start
        assertEquals(R.string.state_searching, Words.state(recording, Counts(93, 0, today - 86_400_000), today))
        assertEquals(R.string.state_ended, Words.state(ride(state = RideState.ENDED), null, today))
        assertEquals(R.string.state_waiting, Words.state(ride(), null, today))
        assertEquals(R.string.blocked_rejected, Words.blocked(ride().copy(blocked = Blocked.ENTRY_REJECTED), 5))
        assertNull(Words.blocked(ride(), 5))
        val gone = ride(state = RideState.ENDED).copy(blocked = Blocked.KEY_GONE, whole = true, endsAt = 1_000)
        // its key a week past the event, over by itself: nothing left to send, nothing for the rider to do
        assertNull(Words.blocked(gone, 1_001))
        // taken back before the race, a try at home whole on the site: no Start button, and the card says why
        assertEquals(R.string.blocked_key_gone, Words.blocked(gone, 1_000))
        assertEquals(R.string.blocked_key_gone, Words.blocked(gone.copy(whole = false), 1_001))
    }

    @Test
    fun anEventOverWithNothingMoreToSendIsPast() {
        val whole = ride(state = RideState.ENDED).copy(whole = true, endsAt = 1_000)
        val sent = Counts(recorded = 9, sent = 9, newest = 5)
        assertTrue(past(whole, sent, 1_001))
        assertFalse(past(whole, sent, 1_000)) // its last day still
        val sending = whole.copy(whole = false)
        assertFalse(past(sending, sent.copy(sent = 3), 1_001)) // the app must stay until the site has the track
        assertTrue(past(sending.copy(blocked = Blocked.KEY_GONE), sent.copy(sent = 3), 1_001)) // it never will
        assertTrue(past(ride().copy(endsAt = 1_000), Counts(0, 0, null), 1_001)) // never started
        assertFalse(past(whole.copy(state = RideState.RECORDING), sent, 1_001))
        assertFalse(past(whole.copy(endsAt = null), sent, 1_001))
    }

    @Test
    fun aDayIsSaidInTheAppsWords() {
        assertEquals("January 23", dayInWords("2027-01-23", "en"))
        assertEquals("23 \u044f\u043d\u0432\u0430\u0440\u044f", dayInWords("2027-01-23", "ru"))
        assertEquals("", dayInWords("", "en"))
    }

    @Test
    fun theSitesReasonToKeepAPieceForLaterIsSaidAMomentsIsNot() {
        assertEquals(R.string.later_outside_days, Words.later("outside_days"))
        assertEquals(R.string.later_tracking_off, Words.later("tracking_off"))
        assertEquals(R.string.later_event_closed, Words.later("event_closed"))
        assertEquals(R.string.later_disk_full, Words.later("disk_full"))
        for (code in listOf("busy", "", null)) assertNull(Words.later(code))
    }

    @Test
    fun aKeyTakenBackDoesNotHideWhyAWholeTracksPartIsKeptForLater() {
        val counts = Counts(recorded = 9, sent = 6, newest = null, later = PieceCode.OUTSIDE_DAYS)
        val whole = ride(state = RideState.ENDED).copy(blocked = Blocked.KEY_GONE, whole = true, endsAt = 1_000)
        assertEquals(listOf(R.string.blocked_key_gone, R.string.later_outside_days), reasons(whole, counts, 5))
        assertEquals(listOf(R.string.later_outside_days), reasons(whole, counts, 1_001)) // over by itself
        // not whole: the key alone holds it, whatever the site said before
        assertEquals(listOf(R.string.blocked_key_gone), reasons(whole.copy(whole = false), counts, 5))
        assertEquals(emptyList<Int>(), reasons(ride(), null, 5))
    }

    @Test
    fun aTrackIsCalledWholeOnlyWhenNothingWaitsElseItsRestWhereThereIsAny() {
        assertEquals(R.string.whole, wholeWords(null))
        assertEquals(R.string.whole, wholeWords(Counts(93, 93, null)))
        assertEquals(R.string.whole_rest, wholeWords(Counts(647, 615, null, PieceCode.OUTSIDE_DAYS)))
        for (code in listOf(PieceCode.OUTSIDE_DAYS, "")) assertNull(wholeWords(Counts(93, 0, null, code)))
    }

    @Test
    fun aCallSaysWhetherItWasDeliveredAnsweredOrCalledOff() {
        assertEquals(R.string.help_waiting, Words.call(call))
        assertEquals(R.string.help_delivered, Words.call(call.copy(received = true)))
        assertEquals(R.string.help_answered, Words.call(call.copy(received = true, answered = true)))
        assertEquals(R.string.off_waiting, Words.call(call.copy(calledOff = true)))
        assertEquals(R.string.off_delivered, Words.call(call.copy(calledOff = true, offReceived = true)))
    }

    @Test
    fun onlyACallStillSentCanBeCalledOff() {
        val ride = ride().copy(endsAt = 1_000)
        assertTrue(Words.canCallOff(call, ride, now = 1_000))
        assertFalse(Words.canCallOff(call.copy(calledOff = true), ride, now = 1_000))
        assertFalse(Words.canCallOff(call.copy(answered = true), ride, now = 1_000))
        assertFalse(Words.canCallOff(call, ride, now = 1_001 + 24 * 60 * 60_000L)) // a day past the end
        assertFalse(Words.canCallOff(call, ride.copy(blocked = Blocked.KEY_GONE), now = 1_000))
        assertFalse(Words.canCallOff(call, null, now = 1_000))
    }
}
