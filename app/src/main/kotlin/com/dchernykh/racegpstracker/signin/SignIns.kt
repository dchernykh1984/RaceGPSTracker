package com.dchernykh.racegpstracker.signin

import android.net.Uri
import android.util.Base64
import com.dchernykh.racegpstracker.data.Account
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.SignIn
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

    /** The app's own sign-in: signed in to the account, its member named. */
    data class SignedIn(
        val name: String,
    ) : Opened

    /** The entry is on this phone already, its key working: nothing taken. */
    data object Here : Opened

    /** The account's token refused: the app signed out. */
    data object SignedOut : Opened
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
    private val keeper = Keeper(db)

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
            .appendQueryParameter(ACCOUNT, "1")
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
            if (verifier != null) return@withContext signedIn(code, verifier)
            Keeper.taking.withLock {
                // one key at a time: the account may be taking this entry's (review)
                val reply = client.keys(code, settings.installation, null)
                val answer = reply.json()
                when {
                    // an answer off the contract a failed request, as the account's (review)
                    reply.ok && answer != null ->
                        runCatching {
                            val agree = !keeper.agreed(answer)
                            Opened.Ride(keeper.keep(answer), agree)
                        }.getOrDefault(Opened.NoAnswer)
                    reply.status == 0 || reply.status == TOO_MANY || reply.status >= SERVER_ERRORS -> Opened.NoAnswer
                    else -> Opened.Refused
                }
            }
        }
    }

    /** The account's code, its state kept: its token kept, the pair cleared, right or wrong. */
    private suspend fun signedIn(
        code: String,
        verifier: String,
    ): Opened {
        val reply = client.account(code, settings.installation, verifier)
        db.signIn().clear()
        val answer = reply.json()
        val token = answer?.optString("token").orEmpty()
        return when {
            reply.ok && token.isNotEmpty() -> {
                val name = answer?.optString("name").orEmpty()
                settings.account = Account(token, name)
                Opened.SignedIn(name)
            }
            reply.status == 0 || reply.status == TOO_MANY || reply.status >= SERVER_ERRORS -> Opened.NoAnswer
            else -> Opened.Refused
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

    private fun word(bytes: Int): String = Base64.encodeToString(ByteArray(bytes).also(random::nextBytes), URL_SAFE)

    companion object {
        private const val VERIFIER_BYTES = 32 // 43 characters: PKCE's least
        private const val STATE_BYTES = 24 // 32 of A-Z a-z 0-9 _ -: the site takes 16 to 128
        private const val SERVER_ERRORS = 500
        private const val TOO_MANY = 429 // "later", as the contract says (review)

        /** The sign-in's word that the app signs in to the account, not to one entry (an older app sends none). */
        const val ACCOUNT = "account"
        private const val URL_SAFE = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

        /** S256: the verifier's SHA-256, base64url without padding. */
        fun challenge(verifier: String): String =
            Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), URL_SAFE)
    }
}
