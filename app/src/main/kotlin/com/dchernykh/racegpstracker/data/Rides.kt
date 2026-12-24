package com.dchernykh.racegpstracker.data

import androidx.room.withTransaction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The ride's moves the rider makes and the site's end makes (data-model.md, R2, R3). */
object Rides {
    /**
     * Start, or Start again after End: recording, the word of a finish and of a whole track taken
     * back, and an end known only once the site gives it since this Start.
     */
    suspend fun start(
        db: TrackerDatabase,
        rideId: Long,
        now: Long,
    ): Ride? =
        db.withTransaction {
            val ride = db.rides().get(rideId) ?: return@withTransaction null
            val started =
                ride.copy(
                    state = RideState.RECORDING,
                    startedAt = ride.startedAt ?: now,
                    endedAt = null,
                    finishedPieces = null,
                    finishedTold = false,
                    whole = false,
                    endsKnown = false,
                )
            db.rides().update(started)
            started
        }

    /** End: recording stops; the cutter cuts what is left and says the last number (R3). */
    suspend fun end(
        db: TrackerDatabase,
        rideId: Long,
        now: Long,
    ): Ride? =
        db.withTransaction {
            val ride = db.rides().get(rideId) ?: return@withTransaction null
            if (ride.state != RideState.RECORDING) return@withTransaction ride
            val ended = ride.copy(state = RideState.ENDED, endedAt = now)
            db.rides().update(ended)
            ended
        }

    /**
     * The event's end with no fix to look at it on (R2): a service that only sends, and each run of
     * the after-ride work, end each recording ride whose end has passed by the clock set right;
     * the rides ended, for their files.
     */
    suspend fun endPast(
        db: TrackerDatabase,
        now: Long,
    ): List<Ride> =
        db
            .rides()
            .recording()
            .filter { past(it, now) }
            .mapNotNull { end(db, it.id, now) }

    /** At the phone's start a ride whose key is gone is ended rather than started again (R4): the rides ended. */
    suspend fun endKeyGone(
        db: TrackerDatabase,
        now: Long,
    ): List<Ride> =
        db
            .rides()
            .recording()
            .filter { it.blocked == Blocked.KEY_GONE }
            .mapNotNull { end(db, it.id, now) }

    /** The event's end as far as it counts: while the ride records, only one the site gave since its Start (R2). */
    fun endOf(ride: Ride): Long? = ride.endsAt.takeIf { ride.endsKnown || ride.state != RideState.RECORDING }

    /** Whether the event's end has passed at moment [t], by the satellites' time or the clock set right. */
    fun past(
        ride: Ride,
        t: Long,
    ): Boolean = ride.state == RideState.RECORDING && endOf(ride)?.let { t >= it } == true

    /** Whether [today] and [now] fall in the event's days, as far as the phone knows them. */
    fun onItsDays(
        ride: Ride,
        today: String,
        now: Long,
    ): Boolean = ride.firstDay <= today && (ride.endsAt?.let { now <= it } ?: (ride.firstDay == today))

    /** The day of a moment by the phone's calendar, written as the site writes days. */
    fun day(now: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
}
