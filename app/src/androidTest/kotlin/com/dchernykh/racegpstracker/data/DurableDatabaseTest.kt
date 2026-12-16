package com.dchernykh.racegpstracker.data

import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** On a phone's own SQLite: a rollback journal, and every commit synced (R2). */
@RunWith(AndroidJUnit4::class)
class DurableDatabaseTest {
    @Test
    fun aRollbackJournalAndEveryCommitSynced() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            context.deleteDatabase("durable-device.db")
            val db = TrackerDatabase.open(context, "durable-device.db")
            try {
                val (journal, synchronous) =
                    db.withTransaction {
                        val helper = db.openHelper.writableDatabase
                        val mode =
                            helper.query("PRAGMA journal_mode").use {
                                it.moveToFirst()
                                it.getString(0)
                            }
                        val sync =
                            helper.query("PRAGMA synchronous").use {
                                it.moveToFirst()
                                it.getInt(0)
                            }
                        mode to sync
                    }
                assertEquals("truncate", journal.lowercase())
                assertEquals(2, synchronous)
            } finally {
                db.close()
            }
        }
}
