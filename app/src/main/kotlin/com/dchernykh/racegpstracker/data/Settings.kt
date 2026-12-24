package com.dchernykh.racegpstracker.data

import android.content.Context
import java.util.UUID

/** The account the app signed in to: its token -- the member's entries and their keys alone -- and its member. */
data class Account(
    val token: String,
    val name: String,
)

/**
 * What the app keeps apart from the rides (data-model.md): the installation id and the last known
 * difference between the satellites' time and the phone's clock. Private preferences, out of every
 * backup and transfer (the manifest's rules), so a new phone is a new source (R3).
 */
class Settings(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** 32 lowercase hex digits: a random UUID without its dashes, made at the first start (R3). */
    @get:Synchronized
    val installation: String
        get() =
            prefs.getString(KEY_INSTALLATION, null) ?: UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .also { prefs.edit().putString(KEY_INSTALLATION, it).commit() }

    /** The phone's name on the site, "phone 64f3" in the cabinet and to the organizer: the same letters here. */
    val letters: String get() = installation.take(LETTERS)

    /** The phone's source in the pieces and the file: the installation id's first 12 digits (R3). */
    val source: String get() = installation.take(SOURCE_DIGITS)

    /** The satellites' time less the phone's clock, as the last fix told it; null before any. */
    @get:Synchronized @set:Synchronized
    var clockOffset: Long?
        get() = if (prefs.contains(KEY_OFFSET)) prefs.getLong(KEY_OFFSET, 0) else null
        set(value) {
            val edit = prefs.edit()
            if (value == null) edit.remove(KEY_OFFSET) else edit.putLong(KEY_OFFSET, value)
            edit.apply()
        }

    /** The account signed in to (the site's sign-in to the account, 2026-12-20); null when signed out. */
    @get:Synchronized @set:Synchronized
    var account: Account?
        get() = prefs.getString(KEY_TOKEN, null)?.let { Account(it, prefs.getString(KEY_NAME, null).orEmpty()) }
        set(value) {
            val edit = prefs.edit()
            if (value == null) {
                edit.remove(KEY_TOKEN).remove(KEY_NAME)
            } else {
                edit.putString(KEY_TOKEN, value.token).putString(KEY_NAME, value.name)
            }
            edit.commit()
        }

    /** Asked for before: a refusal after that, the system marking no rationale, is for good (R1). */
    fun asked(permission: String): Boolean = permission in prefs.getStringSet(KEY_ASKED, emptySet()).orEmpty()

    fun ask(permissions: Collection<String>) {
        val asked = prefs.getStringSet(KEY_ASKED, emptySet()).orEmpty() + permissions
        prefs.edit().putStringSet(KEY_ASKED, asked).apply()
    }

    /** The time by the contract's rule for `t`: the phone's clock set right by its last known difference. */
    fun now(clock: Long = System.currentTimeMillis()): Long = clock + (clockOffset ?: 0L)

    companion object {
        const val NAME = "tracker"
        const val SOURCE_DIGITS = 12
        const val LETTERS = 4
        private const val KEY_INSTALLATION = "installation"
        private const val KEY_OFFSET = "clock_offset"
        private const val KEY_ASKED = "asked"
        private const val KEY_TOKEN = "account_token"
        private const val KEY_NAME = "account_name"
    }
}
