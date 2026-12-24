package com.dchernykh.racegpstracker.ui

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Counts
import com.dchernykh.racegpstracker.data.HelpCall
import com.dchernykh.racegpstracker.data.PieceCode
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.send.HelpCalls
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/** Of a ride the site calls whole: the whole track is there, or the rest of one with a part waiting (US2). */
@StringRes
fun wholeWords(counts: Counts?): Int? =
    when {
        counts?.later == null -> R.string.whole
        counts.sent > 0 -> R.string.whole_rest
        else -> null
    }

/** Why sending waits, a line each: the refusal of the key or the entry, and what the site keeps for later and why --
 *  beside a refusal only of a whole track, whose other pieces are there: its "rest" says so (US2). */
fun reasons(
    ride: Ride,
    counts: Counts?,
    now: Long,
): List<Int> {
    val refusal = Words.blocked(ride, now)
    return listOfNotNull(refusal, Words.later(counts?.later).takeIf { refusal == null || ride.whole })
}

/**
 * A ride of an event that is over, with nothing more to send -- its track whole, none of it recorded, or its key gone
 * --: folded with the others into one line. One that still sends stays in sight, as the app must stay till then (US2).
 */
fun past(
    ride: Ride,
    counts: Counts?,
    now: Long,
): Boolean =
    ride.state != RideState.RECORDING &&
        ride.endsAt != null &&
        now > ride.endsAt &&
        (ride.whole || (counts?.recorded ?: 0) == 0 || ride.blocked == Blocked.KEY_GONE)

/** A day as the site writes it, "2027-01-23", in the app's words: "January 23"; as it came when it is no day. */
fun dayInWords(
    day: String,
    language: String,
): String {
    val locale = Locale.forLanguageTag(language)
    val date = runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day) }.getOrNull() ?: return day
    return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale).format(date)
}

/** What the screen says of a ride and a call (FR-013, FR-014, FR-015), apart from drawing it. */
object Words {
    /** The emergency number the screen names: Android gives the phone's own list only with another permission. */
    const val EMERGENCY = "112"
    private const val MINUTE_MS = 60_000L

    /** The event's name in the app's language, else any the site gave. */
    fun title(
        ride: Ride,
        language: String,
    ): String = title(ride.titles, language)

    /** The event's name in the app's language from its titles as the site gave them, else any of them. */
    fun title(
        given: String,
        language: String,
    ): String {
        val titles = runCatching { JSONObject(given) }.getOrNull() ?: return ""
        return titles.optString(language).ifBlank {
            titles
                .keys()
                .asSequence()
                .map { titles.optString(it) }
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
        }
    }

    /** The entry's rider, and the bib when the site gave one. */
    @Composable
    fun rider(ride: Ride): String = rider(ride.riderName, ride.bib)

    @Composable
    fun rider(
        name: String,
        bib: String,
    ): String = if (bib.isBlank()) name else stringResource(R.string.rider_bib, name, bib)

    /** The ride's state; recording with no position for a minute, none yet or lost, it looks for the satellites. */
    @StringRes
    fun state(
        ride: Ride,
        counts: Counts?,
        now: Long,
    ): Int =
        when (ride.state) {
            RideState.RECORDING ->
                if (now - (counts?.newest ?: 0) > MINUTE_MS) R.string.state_searching else R.string.state_recording
            RideState.ENDED -> R.string.state_ended
            else -> R.string.state_waiting
        }

    @StringRes
    fun blocked(
        ride: Ride,
        now: Long,
    ): Int? =
        when (ride.blocked.takeUnless { ride.whole && ride.endsAt != null && now > ride.endsAt }) {
            Blocked.UPDATE -> R.string.blocked_update
            Blocked.KEY_GONE -> R.string.blocked_key_gone
            Blocked.ENTRY_REJECTED -> R.string.blocked_rejected
            else -> null
        }

    /** Why the site keeps a piece for later, by its code (US2); a busy site, a moment's, is not told. */
    @StringRes
    fun later(code: String?): Int? =
        when (code) {
            PieceCode.OUTSIDE_DAYS -> R.string.later_outside_days
            PieceCode.TRACKING_OFF -> R.string.later_tracking_off
            PieceCode.EVENT_CLOSED -> R.string.later_event_closed
            PieceCode.DISK_FULL -> R.string.later_disk_full
            else -> null
        }

    /** Whole minutes since the site last answered, by the clock the answer was kept by; null before any. */
    fun minutesAgo(
        ride: Ride,
        now: Long,
    ): Int? = ride.lastAnswerAt?.let { ((now - it).coerceAtLeast(0) / MINUTE_MS).toInt() }

    /** A call still sent, not yet called off: settled ones -- answered, a day past the end, the key gone -- are not. */
    fun canCallOff(
        call: HelpCall,
        ride: Ride?,
        now: Long,
    ): Boolean = ride != null && !call.calledOff && !HelpCalls.settled(call, ride, now)

    /** Where a call is: its calling off, else answered, delivered or not yet. */
    @StringRes
    fun call(call: HelpCall): Int =
        when {
            call.calledOff -> if (call.offReceived) R.string.off_delivered else R.string.off_waiting
            call.answered -> R.string.help_answered
            call.received -> R.string.help_delivered
            else -> R.string.help_waiting
        }
}
