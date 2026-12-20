package com.dchernykh.racegpstracker.signin

import com.dchernykh.racegpstracker.data.Account
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection

/** An entry the account may send for, as the site lists it. */
data class Entry(
    val entryId: Long,
    val eventId: Long,
    val titles: String,
    val firstDay: String,
    val rider: String,
    val bib: String,
)

/** What the site said of the account's entries. */
sealed interface Listed {
    /** The entries to choose from, where the site picked none; the ride of the one it picked, taken by itself. */
    data class Got(
        val choices: List<Entry>,
        val picked: Opened.Ride?,
    ) : Listed

    /** No account, or one taken back on the site: the app signs in again. */
    data object SignedOut : Listed

    /** No answer: what is shown stays till the next. */
    data object NoAnswer : Listed
}

/**
 * The account the app signed in to (the maintainer, 2026-12-20): its member's entries listed by the site, the nearest
 * taken by itself, the others chosen on the screen, each kept as a ride with its own key; signing out.
 */
class Accounts(
    private val db: TrackerDatabase,
    private val settings: Settings,
    private val client: TrackerClient,
) {
    private val keeper = Keeper(db)

    /**
     * The member's entries as the site lists them (the maintainer, 2026-12-20): the one it picks taken by itself --
     * its key got and kept as a ride --, all offered where it picks none; a token taken back signs the app out.
     */
    suspend fun entries(): Listed =
        withContext(NonCancellable + Dispatchers.IO) {
            val account = settings.account ?: return@withContext Listed.SignedOut
            val reply = client.entries(account.token)
            val answer = reply.json()
            when {
                reply.status == HttpURLConnection.HTTP_UNAUTHORIZED ->
                    if (forget(account)) Listed.SignedOut else Listed.NoAnswer
                !reply.ok || answer == null -> Listed.NoAnswer
                else -> listed(answer)
            }
        }

    private suspend fun listed(answer: JSONObject): Listed {
        val all = answer.optJSONArray("entries") ?: JSONArray()
        val entries = (0 until all.length()).map { entryOf(all.getJSONObject(it)) }
        val here = entries.filter { onThisPhone(it) }.map { it.entryId }.toSet()
        val pick = if (answer.isNull("pick")) null else answer.optLong("pick")
        if (pick == null) return Listed.Got(entries.filter { it.entryId !in here }, null)
        val picked = if (pick in here) null else take(pick) as? Opened.Ride
        return Listed.Got(emptyList(), picked)
    }

    /** A ride of the entry with a key that still works: taken already. */
    private suspend fun onThisPhone(entry: Entry): Boolean =
        db.rides().byEntry(entry.eventId, entry.entryId)?.let { it.blocked != Blocked.KEY_GONE } == true

    private fun entryOf(item: JSONObject): Entry {
        val event = item.getJSONObject("event")
        val rider = item.getJSONObject("rider")
        return Entry(
            entryId = rider.getLong("entry"),
            eventId = event.getLong("id"),
            titles = event.optJSONObject("title")?.toString() ?: "{}",
            firstDay = event.optString("first_day"),
            rider = rider.optString("name"),
            bib = rider.optString("bib"),
        )
    }

    /** The phone's key for one of the member's entries, kept as a ride as a code's is. */
    suspend fun take(entry: Long): Opened =
        withContext(NonCancellable + Dispatchers.IO) {
            val account = settings.account ?: return@withContext Opened.Refused
            val reply = client.entryKey(account.token, entry)
            val answer = reply.json()
            when {
                reply.ok && answer != null -> Opened.Ride(keeper.keep(answer), agree = !keeper.agreed(answer))
                reply.status == HttpURLConnection.HTTP_UNAUTHORIZED -> {
                    forget(account)
                    Opened.Refused
                }
                reply.status == 0 || reply.status >= SERVER_ERRORS -> Opened.NoAnswer
                else -> Opened.Refused
            }
        }

    /** The app signs out of the account, telling the site when it answers; the rides and their keys stay. */
    suspend fun signOut() {
        withContext(NonCancellable + Dispatchers.IO) {
            val account = settings.account ?: return@withContext
            settings.account = null
            client.signOut(account.token)
        }
    }

    /**
     * Signed out for a token the site no longer knows -- unless a new sign-in replaced it while the request was on
     * its way: that one's token is not this one, and stays (review). True when it signed out.
     */
    private fun forget(account: Account): Boolean =
        synchronized(settings) {
            val same = settings.account?.token == account.token
            if (same) settings.account = null
            same
        }

    private companion object {
        const val SERVER_ERRORS = 500
    }
}
