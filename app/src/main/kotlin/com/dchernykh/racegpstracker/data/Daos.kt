package com.dchernykh.racegpstracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RideDao {
    @Insert
    suspend fun insert(ride: Ride): Long

    @Update
    suspend fun update(ride: Ride)

    @Query("SELECT * FROM rides WHERE id = :id")
    suspend fun get(id: Long): Ride?

    @Query("SELECT * FROM rides WHERE event_id = :eventId AND entry_id = :entryId")
    suspend fun byEntry(
        eventId: Long,
        entryId: Long,
    ): Ride?

    @Query("SELECT * FROM rides WHERE state = 'recording'")
    suspend fun recording(): List<Ride>

    @Query("SELECT * FROM rides ORDER BY id DESC")
    suspend fun all(): List<Ride>

    /** The ride's file kept, the row else untouched: an exchange's answer saved meanwhile stays. */
    @Query("UPDATE rides SET file_uri = :uri WHERE id = :id")
    suspend fun keepFile(
        id: Long,
        uri: String,
    )

    /** The rider's agreement to be seen (FR-002), the row else untouched. */
    @Query("UPDATE rides SET agreed = 1 WHERE id = :id")
    suspend fun agree(id: Long)

    /** The app updated: pieces a 400 held are tried at once (R4). */
    @Query("UPDATE rides SET blocked_since = 0 WHERE blocked = '${Blocked.UPDATE}'")
    suspend fun retryAfterUpdate()

    @Query("SELECT * FROM rides ORDER BY id DESC")
    fun observe(): Flow<List<Ride>>
}

/** What the screen shows of a ride's positions (FR-013). */
data class Counts(
    val recorded: Int,
    val sent: Int,
    val newest: Long?,
    /** The site's code for what it keeps for later, the whole event's before a piece's own; null when none waits. */
    val later: String? = null,
)

@Dao
interface PositionDao {
    @Insert
    suspend fun insertRow(position: Position): Long

    @Query("SELECT state FROM rides WHERE id = :rideId")
    suspend fun rideState(rideId: Long): String?

    /**
     * A position saved only while its ride records, checked in the insert's own transaction, so a
     * fix delivered after End never makes a piece after the last (R3). The id, or null.
     */
    @Transaction
    suspend fun saveWhileRecording(position: Position): Long? =
        if (rideState(position.rideId) == RideState.RECORDING) insertRow(position) else null

    @Query("SELECT * FROM positions WHERE ride_id = :rideId ORDER BY id DESC LIMIT 1")
    suspend fun newest(rideId: Long): Position?

    @Query("SELECT * FROM positions ORDER BY id DESC LIMIT 1")
    suspend fun newestOfAll(): Position?

    @Query(
        """SELECT COUNT(*) AS recorded,
           (SELECT COUNT(*) FROM positions p JOIN pieces s ON s.ride_id = p.ride_id AND s.seq = p.piece_seq
            WHERE p.ride_id = :rideId AND s.state IN ('held', 'refused')) AS sent,
           MAX(t) AS newest,
           (SELECT code FROM pieces WHERE ride_id = :rideId AND state = '${PieceState.LATER}'
            ORDER BY code NOT IN ('${PieceCode.TRACKING_OFF}', '${PieceCode.EVENT_CLOSED}', '${PieceCode.DISK_FULL}'),
            code != '${PieceCode.OUTSIDE_DAYS}', seq LIMIT 1) AS later
           FROM positions WHERE ride_id = :rideId""",
    )
    fun observeCounts(rideId: Long): Flow<Counts>

    @Query("SELECT COUNT(*) FROM positions WHERE ride_id = :rideId AND piece_seq IS NULL")
    suspend fun uncut(rideId: Long): Int

    @Query(
        "SELECT * FROM positions WHERE ride_id = :rideId AND piece_seq IS NULL ORDER BY id LIMIT :limit",
    )
    suspend fun oldestUncut(
        rideId: Long,
        limit: Int,
    ): List<Position>

    @Query("UPDATE positions SET piece_seq = :seq WHERE ride_id = :rideId AND id BETWEEN :first AND :last")
    suspend fun markCut(
        rideId: Long,
        seq: Int,
        first: Long,
        last: Long,
    )
}

/** A piece's number and state as the site last named them. */
data class Mark(
    val seq: Int,
    val state: String,
)

@Dao
interface PieceDao {
    @Insert
    suspend fun insert(piece: Piece)

    @Update
    suspend fun update(piece: Piece)

    @Query("SELECT * FROM pieces WHERE ride_id = :rideId ORDER BY seq")
    suspend fun all(rideId: Long): List<Piece>

    /** The lowest piece to send: waiting, or later and its pause over -- one body read, not every one. */
    @Query(
        """SELECT * FROM pieces WHERE ride_id = :rideId AND (state = '${PieceState.WAITING}'
           OR (state = '${PieceState.LATER}' AND IFNULL(next_try, 0) <= :now)) ORDER BY seq LIMIT 1""",
    )
    suspend fun next(
        rideId: Long,
        now: Long,
    ): Piece?

    /** What a ride the site calls whole keeps for later: positions outside the event's days, nothing else (R4). */
    @Query("SELECT COUNT(*) FROM pieces WHERE ride_id = :rideId AND state = '${PieceState.LATER}'")
    suspend fun outsideDays(rideId: Long): Int

    /** Its code said so, whatever an answer before the lost one gave. */
    @Query(
        "UPDATE pieces SET code = '${PieceCode.OUTSIDE_DAYS}' " +
            "WHERE ride_id = :rideId AND state = '${PieceState.LATER}'",
    )
    suspend fun keptForItsDays(rideId: Long)

    /** Each piece's number and state, without its body. */
    @Query("SELECT seq, state FROM pieces WHERE ride_id = :rideId")
    suspend fun marks(rideId: Long): List<Mark>

    @Query("UPDATE pieces SET state = :state, code = :code WHERE ride_id = :rideId AND seq = :seq")
    suspend fun mark(
        rideId: Long,
        seq: Int,
        state: String,
        code: String,
    )

    @Query("SELECT * FROM pieces WHERE ride_id = :rideId AND seq = :seq")
    suspend fun get(
        rideId: Long,
        seq: Int,
    ): Piece?
}

@Dao
interface HelpDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(call: HelpCall)

    @Query("SELECT * FROM help_calls WHERE id = :id")
    suspend fun get(id: String): HelpCall?

    @Query("SELECT * FROM help_calls ORDER BY t DESC")
    suspend fun all(): List<HelpCall>

    @Query("SELECT * FROM help_calls ORDER BY t DESC")
    fun observe(): Flow<List<HelpCall>>
}

@Dao
interface SignInDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(signIn: SignIn)

    @Query("SELECT * FROM sign_in WHERE id = 1")
    suspend fun get(): SignIn?

    @Query("DELETE FROM sign_in")
    suspend fun clear()
}
