package com.dchernykh.racegpstracker.data

import android.content.Context
import java.util.UUID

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

    /** The time by the contract's rule for `t`: the phone's clock set right by its last known difference. */
    fun now(clock: Long = System.currentTimeMillis()): Long = clock + (clockOffset ?: 0L)

    companion object {
        const val NAME = "tracker"
        const val SOURCE_DIGITS = 12
        private const val KEY_INSTALLATION = "installation"
        private const val KEY_OFFSET = "clock_offset"
    }
}
