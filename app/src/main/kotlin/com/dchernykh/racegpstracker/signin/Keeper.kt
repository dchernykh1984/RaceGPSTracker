package com.dchernykh.racegpstracker.signin

import androidx.room.withTransaction
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.storageFull
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject

/** A key the site gave -- for a link's code or for one of the account's entries -- kept with its ride (R3). */
class Keeper(
    private val db: TrackerDatabase,
) {
    suspend fun agreed(answer: JSONObject): Boolean {
        val event = answer.getJSONObject("event").getLong("id")
        val entry = answer.getJSONObject("rider").getLong("entry")
        return db.rides().byEntry(event, entry)?.agreed == true
    }

    /** The answer kept as a ride; one off the contract a request that failed, a full storage thrown on (review). */
    suspend fun opened(answer: JSONObject): Opened =
        runCatching {
            val agree = !agreed(answer)
            Opened.Ride(keep(answer), agree)
        }.getOrElse { if (storageFull(it)) throw it else Opened.NoAnswer }

    /**
     * The key with its ride: a new key for an entry the phone rides for replaces the old (R3); read
     * and written in one transaction, so an exchange's answer saved meanwhile is not undone.
     */
    suspend fun keep(answer: JSONObject): Long = db.withTransaction { keepRide(answer) }

    private suspend fun keepRide(answer: JSONObject): Long {
        val event = answer.getJSONObject("event")
        val rider = answer.getJSONObject("rider")
        val eventId = event.getLong("id")
        val entry = rider.getLong("entry")
        val ride =
            (db.rides().byEntry(eventId, entry) ?: Ride(eventId = eventId, entryId = entry, key = ""))
                .copy(
                    key = answer.getString("key"),
                    titles = event.optJSONObject("title")?.toString() ?: "{}",
                    firstDay = event.optString("first_day"),
                    whoSees = event.optString("who_sees"),
                    riderName = rider.optString("name"),
                    bib = rider.optString("bib"),
                    endsAt = event.optLong("ends_at").takeIf { it > 0 },
                )
        val unblocked = if (ride.blocked == Blocked.KEY_GONE) ride.copy(blocked = null, blockedSince = null) else ride
        return if (unblocked.id ==
            0L
        ) {
            db.rides().insert(unblocked)
        } else {
            unblocked.id.also { db.rides().update(unblocked) }
        }
    }

    /** The card of an entry on the phone as the site names it now: a day moved, a new name, a bib given out later. */
    suspend fun told(entry: Entry) =
        db.withTransaction {
            val ride = db.rides().byEntry(entry.eventId, entry.entryId) ?: return@withTransaction
            val told =
                ride.copy(
                    titles = entry.titles,
                    firstDay = entry.firstDay,
                    riderName = entry.rider,
                    bib = entry.bib,
                    endsAt = entry.endsAt ?: ride.endsAt,
                )
            if (told != ride) db.rides().update(told)
        }

    companion object {
        /** One key taken at a time, by a link or by the account: the site keeps only the newest for an entry. */
        val taking = Mutex()
    }
}
