package com.dchernykh.racegpstracker.data

import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackerDatabaseTest {
    private lateinit var db: TrackerDatabase

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("durable.db")
        db = TrackerDatabase.open(context, "durable.db")
    }

    @After
    fun close() = db.close()

    @Test
    fun theWritingConnectionSyncsEveryCommit() =
        runBlocking {
            val synchronous =
                db.withTransaction {
                    db.openHelper.writableDatabase.query("PRAGMA synchronous").use {
                        it.moveToFirst()
                        it.getInt(0)
                    }
                }
            // FULL: a committed position survives a power cut (R2). The journal's mode is a real
            // phone's: Robolectric's SQLite keeps its files in memory (the instrumented test).
            assertEquals(2, synchronous)
        }
}
