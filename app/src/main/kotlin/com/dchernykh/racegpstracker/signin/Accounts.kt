package com.dchernykh.racegpstracker.signin

import android.database.sqlite.SQLiteFullException
import com.dchernykh.racegpstracker.data.Account
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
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
    val endsAt: Long? = null,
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
                !reply.ok || answer == null -> Listed.NoAnswer // a 429 too: later
                // an answer off the contract is a request that failed, not the app's end (review)
                else -> runCatching { entriesOf(answer) }.getOrNull()?.let { listed(it, answer) } ?: Listed.NoAnswer
            }
        }

    private fun entriesOf(answer: JSONObject): List<Entry> {
        val all = answer.optJSONArray("entries") ?: JSONArray()
        return (0 until all.length()).map { entryOf(all.getJSONObject(it)) }
    }

    private suspend fun listed(
        entries: List<Entry>,
        answer: JSONObject,
    ): Listed {
        entries.forEach { entry ->
            // the storage full, the card stays as it was: the rider has the screen, and a call kept in memory (R7)
            runCatching { keeper.told(entry) }.onFailure { if (it !is SQLiteFullException) throw it }
        }
        val here = entries.filter { onThisPhone(it) }.map { it.entryId }.toSet()
        val offered = entries.filter { it.entryId !in here }
        val pick = if (answer.isNull("pick")) null else entries.firstOrNull { it.entryId == answer.optLong("pick") }
        if (pick == null) return Listed.Got(offered, null)
        // a pick whose key did not come is not "no entries": no answer is said as such, a 401 signs out, and an
        // entry refused leaves the rest to choose (review)
        return when (val taken = if (pick.entryId in here) Opened.Here else take(pick)) {
            is Opened.Ride -> Listed.Got(emptyList(), taken)
            Opened.Here -> Listed.Got(emptyList(), null)
            Opened.NoAnswer -> Listed.NoAnswer
            Opened.SignedOut -> Listed.SignedOut
            else -> Listed.Got(offered.filter { it.entryId != pick.entryId }, null)
        }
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
            endsAt = event.optLong("ends_at").takeIf { it > 0 },
        )
    }

    /**
     * The phone's key for one of the member's entries, kept as a ride as a code's is: one key taken at a time, a link's
     * too, and an entry already on the phone not taken again -- two keys asked at once, the site gave the second and
     * dropped the first, and the ride could keep the dead one (review).
     */
    suspend fun take(entry: Entry): Opened =
        withContext(NonCancellable + Dispatchers.IO) {
            Keeper.taking.withLock {
                val account = settings.account ?: return@withLock Opened.Refused
                if (onThisPhone(entry)) return@withLock Opened.Here
                val reply = client.entryKey(account.token, entry.entryId)
                val answer = reply.json()
                when {
                    reply.ok && answer != null -> kept(answer)
                    reply.status == HttpURLConnection.HTTP_UNAUTHORIZED ->
                        if (forget(account)) Opened.SignedOut else Opened.NoAnswer
                    later(reply.status) -> Opened.NoAnswer
                    else -> Opened.Refused
                }
            }
        }

    /** The key's answer kept as a ride; one off the contract a request that failed (review). */
    private suspend fun kept(answer: JSONObject): Opened =
        runCatching {
            val agree = !keeper.agreed(answer)
            Opened.Ride(keeper.keep(answer), agree)
        }.getOrDefault(Opened.NoAnswer)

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
        const val TOO_MANY = 429

        /** "Later", as the contract says: no answer, a fault, or too many asks (429) -- never a refusal (review). */
        fun later(status: Int): Boolean = status == 0 || status == TOO_MANY || status >= SERVER_ERRORS
    }
}
