package com.dchernykh.racegpstracker.send

import android.database.sqlite.SQLiteException
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.HelpCall
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.storageFull
import com.dchernykh.racegpstracker.record.Fix
import com.dchernykh.racegpstracker.record.Positions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** A place for a call: the fix's own time, where, and when it came by elapsed realtime when known (R7). */
data class Place(
    val t: Long,
    val lat: Int,
    val lon: Int,
    val elapsed: Long?,
)

/**
 * The calls for help as the phone keeps them (R7): in Room at once, or in memory when the storage
 * is full; each newer fix their place; which of them should go at once.
 */
class HelpCalls(
    private val db: TrackerDatabase,
    /** Elapsed realtime and the clock set right, the sender's too. */
    val elapsed: () -> Long,
    val clock: () -> Long,
    /** The phone's boots so far, null where Android does not say them. */
    val boot: () -> Int? = { null },
    /** A call written to Room: the storage full throws, as the phone's own does. */
    private val put: suspend (HelpCall) -> Unit = { db.help().put(it) },
) {
    private val unsaved = MutableStateFlow<Map<String, HelpCall>>(emptyMap())
    private val lock = Mutex()

    /** Calls to send at once: pressed, called off, or their first fresh place come. */
    val soon: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The call pressed, in Room or else in memory (the storage full, the screen says so): false for the latter. */
    suspend fun press(
        ride: Ride,
        t: Long,
        pressed: Long,
        place: Place?,
    ): Pair<HelpCall, Boolean> {
        val call =
            HelpCall(
                id = newId(),
                rideId = ride.id,
                t = t,
                pressedElapsed = pressed,
                pressedBoot = boot(),
                lat = place?.lat,
                lon = place?.lon,
                placeT = place?.t,
                placeElapsed = place?.elapsed,
            )
        soon += call.id
        return call to lock.withLock { save(call) }
    }

    /** The rider's calling off: told at once. */
    suspend fun callOff(id: String) {
        update(id) { it.copy(calledOff = true) } ?: return
        soon += id
    }

    /**
     * One call changed as it is now -- read and written under one lock, so what another changed
     * meanwhile, a calling off above all, is never written over with an older copy.
     */
    suspend fun update(
        id: String,
        change: (HelpCall) -> HelpCall,
    ): HelpCall? =
        lock.withLock {
            val call = get(id) ?: return@withLock null
            change(call).also { save(it) }
        }

    /** The calls for the screen, a call kept in memory too, newest first (FR-015). */
    fun observe(): Flow<List<HelpCall>> =
        db.help().observe().combine(unsaved) { room, memory ->
            (room.associateBy { it.id } + memory).values.sortedByDescending { it.t }
        }

    /**
     * The calls still to send, with the rides whose keys carry them: Room's, each replaced by its
     * newer copy in memory once the storage filled.
     */
    suspend fun open(): List<Pair<HelpCall, Ride>> =
        (db.help().all().associateBy { it.id } + unsaved.value).values.mapNotNull { call ->
            db.rides().get(call.rideId)?.let { ride -> (call to ride).takeUnless { settled(call, ride, clock()) } }
        }

    /**
     * A newer fix becomes each open call's place; true when a call should go at once -- its first
     * place under a minute old at the press, after an older one or none.
     */
    suspend fun fix(fix: Fix): Boolean {
        val place = place(fix)
        var now = false
        for ((open, _) in open()) {
            update(open.id) { call ->
                if ((call.placeT ?: 0) > place.t) return@update call
                val was = fresh(call, call.placeT, call.placeElapsed, elapsed(), boot())
                if (!was && fresh(call, place.t, place.elapsed, elapsed(), boot())) {
                    soon += call.id
                    now = true
                }
                call.copy(lat = place.lat, lon = place.lon, placeT = place.t, placeElapsed = place.elapsed)
            }
        }
        return now
    }

    /** A call waits for a fix under a minute old at its press: the service listens until one comes. */
    suspend fun wantsFix(): Boolean =
        open().any { (call, _) -> !fresh(call, call.placeT, call.placeElapsed, elapsed(), boot()) }

    /** A call the site has not yet said `received` of: the service holds its wake lock meanwhile. */
    suspend fun unreceived(): Boolean =
        open().any { (call, ride) -> !call.received && ride.blocked != Blocked.ENTRY_REJECTED }

    suspend fun get(id: String): HelpCall? = unsaved.value[id] ?: db.help().get(id)

    /**
     * In Room, or in memory when the storage is full; false for the latter (R7). The storage full
     * is the answer itself, not an error to pass on: the call goes from memory all the same.
     */
    @Suppress("SwallowedException")
    private suspend fun save(call: HelpCall): Boolean {
        if (unsaved.value.containsKey(call.id)) {
            unsaved.update { it + (call.id to call) }
            return false
        }
        return try {
            put(call)
            true
        } catch (full: SQLiteException) {
            if (!storageFull(full)) throw full
            unsaved.update { it + (call.id to call) }
            false
        }
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val DAY_MS = 24 * 60 * 60_000L
        private const val MICRO = 1_000_000.0
        private const val NANOS = 1_000_000L
        private const val ID_BYTES = 8

        /** A fix as a call's place: its satellites' time, where, and when it came by elapsed realtime. */
        fun place(fix: Fix) =
            Place(
                Positions.satellitesTime(fix.time),
                (fix.latitude * MICRO).roundToInt(),
                (fix.longitude * MICRO).roundToInt(),
                fix.elapsedNanos / NANOS,
            )

        /**
         * Answered, called off and told, its key gone, or [over]: nothing more to send.
         */
        fun settled(
            call: HelpCall,
            ride: Ride,
            now: Long,
        ): Boolean =
            call.answered ||
                (call.calledOff && call.offReceived) ||
                ride.blocked == Blocked.KEY_GONE ||
                over(call, ride, now)

        /** A day past the event's end or the press, whichever is later: sent and shown no more. */
        fun over(
            call: HelpCall,
            ride: Ride?,
            now: Long,
        ): Boolean = now > maxOf(call.t, ride?.endsAt ?: 0) + DAY_MS

        /**
         * Under a minute old at the press: by elapsed realtime, or -- the phone restarted since, its
         * elapsed realtime begun again -- by the fix's own time against the press's ([restarted]).
         */
        fun fresh(
            call: HelpCall,
            placeT: Long?,
            placeElapsed: Long?,
            elapsedNow: Long,
            bootNow: Int?,
        ): Boolean {
            val restarted = restarted(call.pressedBoot, bootNow, call.pressedElapsed, elapsedNow)
            return if (restarted) {
                placeT != null && placeT >= call.t - MINUTE_MS
            } else {
                placeElapsed != null && placeElapsed >= call.pressedElapsed - MINUTE_MS
            }
        }

        /**
         * The phone restarted since a moment of [then] boots and [elapsedThen]: the boots' count changed,
         * when Android gives it, or elapsed realtime is behind -- either proves it, as a ROM may keep no
         * count and a new boot up longer than the old one was shows no elapsed realtime behind.
         */
        fun restarted(
            then: Int?,
            now: Int?,
            elapsedThen: Long,
            elapsedNow: Long,
        ) = (then != null && now != null && then != now) || elapsedThen > elapsedNow

        /** A call's own id: 16 hex digits, random. */
        fun newId(): String {
            val bytes = ByteArray(ID_BYTES).also { SecureRandom().nextBytes(it) }
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /**
         * Which key a call goes with (R7): the ride recording, else the one whose event is on
         * [today], else the newest whose key is still good -- of the rides the rider agreed to be
         * seen in, as nothing is sent without it (FR-002), and whose event is not over by more than a
         * day: a call with it would be neither sent nor shown ([over]); null when none.
         */
        fun keyRide(
            rides: List<Ride>,
            today: String,
            now: Long,
        ): Ride? {
            val good =
                rides
                    .filter {
                        it.agreed &&
                            it.key.isNotBlank() &&
                            it.blocked != Blocked.KEY_GONE &&
                            now <= (Rides.endOf(it) ?: now) + DAY_MS
                    }.sortedByDescending { it.id }
            return good.firstOrNull { it.state == RideState.RECORDING }
                ?: good.firstOrNull { Rides.onItsDays(it, today, now) }
                ?: good.firstOrNull()
        }
    }
}
