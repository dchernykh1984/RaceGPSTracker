package com.dchernykh.racegpstracker.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** A ride's state (data-model.md): the key taken, recording, or ended. */
object RideState {
    const val WAITING = "waiting"
    const val RECORDING = "recording"
    const val ENDED = "ended"
}

/** Why a ride's sending is held, kept through a restart for the screen and the hourly tries (R4). */
object Blocked {
    const val UPDATE = "update"
    const val KEY_GONE = "key_gone"
    const val ENTRY_REJECTED = "entry_rejected"
}

/** The site's codes of a piece `later` (R4): the first for its own days, the others the whole event's. */
object PieceCode {
    /** Every position outside the event's days and margin. */
    const val OUTSIDE_DAYS = "outside_days"
    const val TRACKING_OFF = "tracking_off"
    const val EVENT_CLOSED = "event_closed"
    const val DISK_FULL = "disk_full"
}

/** A piece as the site answered it (R4). */
object PieceState {
    const val WAITING = "waiting"
    const val HELD = "held"
    const val REFUSED = "refused"
    const val LATER = "later"
}

/**
 * The phone's track of one entry in one event, as the site's track is (R3): a new key for an entry
 * the phone already rides for joins this ride, the old key replaced.
 */
@Entity(tableName = "rides", indices = [Index(value = ["event_id", "entry_id"], unique = true)])
data class Ride(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "event_id") val eventId: Long,
    @ColumnInfo(name = "entry_id") val entryId: Long,
    val key: String,
    /** The event's name in the three languages, as the key's answer gives them: JSON. */
    val titles: String = "{}",
    /** The event's first day, `YYYY-MM-DD`, for the ride's file name. */
    @ColumnInfo(name = "first_day") val firstDay: String = "",
    /** Who will see where the rider is, the site's words for the agreement. */
    @ColumnInfo(name = "who_sees") val whoSees: String = "",
    /** The entry's rider and bib as the key's answer names them: whose entry the agreement is for. */
    @ColumnInfo(name = "rider_name") val riderName: String = "",
    val bib: String = "",
    @ColumnInfo(name = "ends_at") val endsAt: Long? = null,
    val blocked: String? = null,
    @ColumnInfo(name = "blocked_since") val blockedSince: Long? = null,
    @ColumnInfo(name = "file_uri") val fileUri: String? = null,
    @ColumnInfo(name = "last_answer_at") val lastAnswerAt: Long? = null,
    /** The site gave `ends_at` since this Start: only then does the recording stop by it (R2). */
    @ColumnInfo(name = "ends_known") val endsKnown: Boolean = false,
    val state: String = RideState.WAITING,
    @ColumnInfo(name = "next_seq") val nextSeq: Int = 1,
    @ColumnInfo(name = "first_seq") val firstSeq: Int? = null,
    @ColumnInfo(name = "started_at") val startedAt: Long? = null,
    @ColumnInfo(name = "ended_at") val endedAt: Long? = null,
    @ColumnInfo(name = "finished_pieces") val finishedPieces: Int? = null,
    @ColumnInfo(name = "finished_told") val finishedTold: Boolean = false,
    val whole: Boolean = false,
    /** The rider's agreement to be seen, given before the first ride of the event (FR-002). */
    val agreed: Boolean = false,
)

/** A position, a fix a second (data-model.md): flags bit 0 mocked, bit 1 after a break. */
@Entity(
    tableName = "positions",
    foreignKeys = [
        ForeignKey(
            entity = Ride::class,
            parentColumns = ["id"],
            childColumns = ["ride_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["ride_id", "piece_seq"])],
)
data class Position(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ride_id") val rideId: Long,
    /** The satellites' time, ms since 1970 UTC. */
    val t: Long,
    /** The phone's own clock at that moment. */
    val clock: Long,
    /** Millionths of a degree. */
    val lat: Int,
    val lon: Int,
    /** Metres; tenths of a metre a second; per cent; -1 where the phone has none. */
    val acc: Int,
    val speed: Int,
    val battery: Int,
    val flags: Int,
    @ColumnInfo(name = "piece_seq") val pieceSeq: Int? = null,
)

/** A numbered piece of a ride's track, its body built once at the cut (R3). */
@Entity(
    tableName = "pieces",
    primaryKeys = ["ride_id", "seq"],
    foreignKeys = [
        ForeignKey(
            entity = Ride::class,
            parentColumns = ["id"],
            childColumns = ["ride_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class Piece(
    @ColumnInfo(name = "ride_id") val rideId: Long,
    val seq: Int,
    @ColumnInfo(name = "first_position_id") val firstPositionId: Long,
    @ColumnInfo(name = "last_position_id") val lastPositionId: Long,
    val body: String,
    val state: String = PieceState.WAITING,
    val code: String = "",
    @ColumnInfo(name = "next_try") val nextTry: Long? = null,
)

/** A call for help, its own id, sent ahead of everything until the site answers it (R7). */
@Entity(tableName = "help_calls")
data class HelpCall(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "ride_id") val rideId: Long,
    /** When pressed, by the rule of a position's `t`. */
    val t: Long,
    /** The press's moment by elapsed realtime: an older fix is compared on this clock (R7). */
    @ColumnInfo(name = "pressed_elapsed") val pressedElapsed: Long = 0,
    /** The phone's boots at the press, when Android says them: a restart since tells the two clocks apart (R7). */
    @ColumnInfo(name = "pressed_boot") val pressedBoot: Int? = null,
    /** The kept place's fix moment by elapsed realtime, null for a place from Room (R7). */
    @ColumnInfo(name = "place_elapsed") val placeElapsed: Long? = null,
    val lat: Int? = null,
    val lon: Int? = null,
    @ColumnInfo(name = "place_t") val placeT: Long? = null,
    @ColumnInfo(name = "called_off") val calledOff: Boolean = false,
    val received: Boolean = false,
    @ColumnInfo(name = "off_received") val offReceived: Boolean = false,
    val answered: Boolean = false,
    @ColumnInfo(name = "last_try_at") val lastTryAt: Long? = null,
    /** The phone's boots at the last try, when Android says them: a try before a restart counts as none. */
    @ColumnInfo(name = "last_try_boot") val lastTryBoot: Int? = null,
)

/** The app's own "Sign in" in progress, at most one (R6). */
@Entity(tableName = "sign_in")
data class SignIn(
    @PrimaryKey val id: Int = 1,
    val verifier: String,
    val state: String,
    @ColumnInfo(name = "made_at") val madeAt: Long,
)
