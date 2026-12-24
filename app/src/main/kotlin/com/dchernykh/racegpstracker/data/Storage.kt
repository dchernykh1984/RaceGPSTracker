package com.dchernykh.racegpstracker.data

import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException

/**
 * A write refused because the storage is full. In a transaction SQLite may undo it all itself; Android's own
 * ROLLBACK then finds none, and Room passes that error on in place of the first (review).
 */
fun storageFull(error: Throwable): Boolean =
    error is SQLiteFullException || error is SQLiteException && "cannot rollback" in error.message.orEmpty()
