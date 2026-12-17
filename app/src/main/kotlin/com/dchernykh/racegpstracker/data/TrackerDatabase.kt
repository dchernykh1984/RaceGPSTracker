package com.dchernykh.racegpstracker.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The rides, their positions, pieces and calls (data-model.md). A rollback journal with
 * `synchronous=FULL`, so a committed position survives a power cut (R2): without WAL Android gives
 * the database one connection, the one that writes, so the PRAGMA run as it opens is that
 * connection's own.
 */
@Database(
    entities = [Ride::class, Position::class, Piece::class, HelpCall::class, SignIn::class],
    version = 1,
    exportSchema = true,
)
abstract class TrackerDatabase : RoomDatabase() {
    abstract fun rides(): RideDao

    abstract fun positions(): PositionDao

    abstract fun pieces(): PieceDao

    abstract fun help(): HelpDao

    abstract fun signIn(): SignInDao

    companion object {
        const val NAME = "tracker.db"

        fun open(
            context: Context,
            name: String? = NAME,
        ): TrackerDatabase {
            val builder =
                if (name == null) {
                    Room.inMemoryDatabaseBuilder(context, TrackerDatabase::class.java)
                } else {
                    Room.databaseBuilder(context, TrackerDatabase::class.java, name)
                }
            return builder
                .setJournalMode(JournalMode.TRUNCATE)
                .addCallback(Durable)
                .build()
        }
    }

    /**
     * Every committed position on the storage before the next: the open connection's own PRAGMAs.
     * Room's TRUNCATE only keeps WAL off -- the rollback journal is the platform's, PERSIST on
     * Android 7 --, so the journal's mode is set here too, as R2 asks.
     */
    private object Durable : Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            // A cursor runs its statement only when stepped: closed unread, a PRAGMA is never run.
            db.query("PRAGMA journal_mode = TRUNCATE").use { it.moveToFirst() }
            db.query("PRAGMA synchronous = FULL").use { it.moveToFirst() }
        }
    }
}
