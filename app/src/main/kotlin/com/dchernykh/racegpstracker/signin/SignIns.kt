package com.dchernykh.racegpstracker.signin

import android.net.Uri
import android.util.Base64
import androidx.room.withTransaction
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.SignIn
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/** What came of a link the app opened (R6). */
sealed interface Opened {
    /** A key for the ride; [agree] when the rider has not agreed to be seen yet (FR-002). */
    data class Ride(
        val rideId: Long,
        val agree: Boolean,
    ) : Opened

    /** The code used, too old or refused: back to the page's button or "Sign in". */
    data object Refused : Opened

    /** No answer: the code may still be good; try the link again. */
    data object NoAnswer : Opened

    /** Not the site's link at all. */
    data object NotOurs : Opened
}

/**
 * Signing in (R6): the app's own "Sign in" with PKCE and a random `state` kept in Room, and every
 * link that brings a code -- the event page's button, another phone's address, the sign-in's return.
 * The verifier goes only with a code whose link carries the `state` kept; one exchange clears the
 * pair, right or wrong.
 */
class SignIns(
    private val db: TrackerDatabase,
    private val settings: Settings,
    private val client: TrackerClient,
    private val site: String,
    private val random: SecureRandom = SecureRandom(),
) {
    /** A new pair, kept before the browser opens -- a process killed meanwhile loses neither. */
    suspend fun begin(
        language: String,
        now: Long,
    ): Uri {
        val verifier = word(VERIFIER_BYTES)
        val state = word(STATE_BYTES)
        db.signIn().put(SignIn(verifier = verifier, state = state, madeAt = now))
        return Uri
            .parse("${site.trimEnd('/')}/$language/tracker/sign-in/")
            .buildUpon()
            .appendQueryParameter("challenge", challenge(verifier))
            .appendQueryParameter("installation", settings.installation)
            .appendQueryParameter("state", state)
            .build()
    }

    suspend fun open(link: Uri): Opened {
        val code = link.getQueryParameter("code")
        if (!ours(link) || code.isNullOrEmpty()) return Opened.NotOurs
        // Off the main thread, and to its end once asked: the site spends the code and gives up this phone's
        // older key for the entry with its answer, so a screen turned meanwhile must not lose the new one (R6).
        return withContext(NonCancellable + Dispatchers.IO) {
            val kept = db.signIn().get()
            val state = link.getQueryParameter("state")
            val verifier = kept?.verifier?.takeIf { state != null && state == kept.state }
            val reply = client.keys(code, settings.installation, verifier)
            if (verifier != null) db.signIn().clear()
            val answer = reply.json()
            when {
                reply.ok && answer != null -> Opened.Ride(keep(answer), agree = !agreed(answer))
                reply.status == 0 || reply.status >= SERVER_ERRORS -> Opened.NoAnswer
                else -> Opened.Refused
            }
        }
    }

    /** The site's own return address: its host, its scheme or https (its page's app link), its open path. */
    private fun ours(link: Uri): Boolean {
        val home = Uri.parse(site)
        return link.host == home.host &&
            (link.scheme == home.scheme || link.scheme == "https") &&
            link.path
                .orEmpty()
                .trimEnd('/')
                .endsWith("/tracker/open")
    }

    private suspend fun agreed(answer: JSONObject): Boolean {
        val event = answer.getJSONObject("event").getLong("id")
        val entry = answer.getJSONObject("rider").getLong("entry")
        return db.rides().byEntry(event, entry)?.agreed == true
    }

    /**
     * The key with its ride: a new key for an entry the phone rides for replaces the old (R3); read
     * and written in one transaction, so an exchange's answer saved meanwhile is not undone.
     */
    private suspend fun keep(answer: JSONObject): Long = db.withTransaction { keepRide(answer) }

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

    private fun word(bytes: Int): String = Base64.encodeToString(ByteArray(bytes).also(random::nextBytes), URL_SAFE)

    companion object {
        private const val VERIFIER_BYTES = 32 // 43 characters: PKCE's least
        private const val STATE_BYTES = 24 // 32 of A-Z a-z 0-9 _ -: the site takes 16 to 128
        private const val SERVER_ERRORS = 500
        private const val URL_SAFE = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

        /** S256: the verifier's SHA-256, base64url without padding. */
        fun challenge(verifier: String): String =
            Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), URL_SAFE)
    }
}
