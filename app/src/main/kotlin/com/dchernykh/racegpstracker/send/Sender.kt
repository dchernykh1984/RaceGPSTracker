package com.dchernykh.racegpstracker.send

import android.net.Network
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.net.Link
import com.dchernykh.racegpstracker.net.Reply
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** What a ride's link is: constrained or not, and the network to open the request on. */
interface LinkSource {
    fun constrained(network: Network?): Boolean

    fun send(
        client: TrackerClient,
        key: String,
        body: JSONObject,
        constrained: Boolean,
        network: Network?,
    ): Reply
}

/** The phone's own link, as [Networks] says it. */
class PhoneLink(
    private val networks: Networks,
) : LinkSource {
    override fun constrained(network: Network?) = networks.constrained(network ?: networks.active())

    override fun send(
        client: TrackerClient,
        key: String,
        body: JSONObject,
        constrained: Boolean,
        network: Network?,
    ): Reply =
        client.exchange(key, body, if (constrained) Link.CONSTRAINED else Link.ORDINARY, network ?: networks.active())
}

/**
 * The exchange loop (R4): for each ride with something to say, when its pace says so, one
 * exchange with the ride's own key, its answer applied. Sending is apart from recording: a link's
 * absence or errors only wait (FR-007).
 */
class Sender(
    private val db: TrackerDatabase,
    private val exchanges: Exchanges,
    private val client: TrackerClient,
    private val link: LinkSource,
    private val elapsed: () -> Long,
    private val clock: () -> Long,
) {
    private val paces = ConcurrentHashMap<Long, Pace>()
    private val lock = Mutex() // the service's loop and the after-ride work never send at once
    private val linksBack = AtomicInteger() // how many times the system said one is back

    /** Told of an answer after a failure: the link works again, though the system may never have called it gone. */
    var linkHeard: () -> Unit = {}

    /** Whether a call's own request failed last: gone before the track's, it may be the only one that did. */
    var callFailing: () -> Boolean = { false }

    fun pace(rideId: Long): Pace = paces.getOrPut(rideId) { Pace() }

    /** Rides with something to say: recording, or ended and not yet settled, with a key that lives. */
    suspend fun rides(): List<Ride> =
        db.rides().all().filter { ride ->
            ride.key.isNotBlank() &&
                ride.state != RideState.WAITING &&
                ride.blocked != Blocked.KEY_GONE &&
                !settled(ride)
        }

    /**
     * One exchange of each ride that is due, on [network] when a work was given one; the moment the
     * earliest next one is, or null when none is left. A ride a 400 or a 403 holds counts only while it
     * records: the service that only sends ends, and the works' hourly tries are its ([held]).
     */
    suspend fun tick(network: Network? = null): Long? = lock.withLock { pass(network) }

    private suspend fun pass(network: Network?): Long? {
        var earliest: Long? = null
        for (ride in rides()) {
            val pace = pace(ride.id)
            if (pace.due(elapsed())) exchange(ride, pace, network)
            val after = db.rides().get(ride.id) ?: continue
            if (!settled(after) && (after.blocked == null || after.state == RideState.RECORDING)) {
                earliest = minOf(earliest ?: Long.MAX_VALUE, pace.nextAt)
            }
        }
        return earliest
    }

    /**
     * After whole, a ride keeping pieces the site holds waiting outside the event's days asks it,
     * once a day while the key lives, whether a change of the dates took one in (R4): true when one
     * did, and the ride, whole no more, is sent again.
     */
    suspend fun outsideDays(ask: (String) -> Reply = { client.state(it) }): Boolean {
        var again = false
        for (ride in db.rides().all()) {
            if (!settled(ride) || ride.blocked == Blocked.KEY_GONE || db.pieces().outsideDays(ride.id) == 0) continue
            exchanges.state(ride.id, ask(ride.key), clock())
            again = again || db.rides().get(ride.id)?.whole == false
        }
        return again
    }

    /** Rides a 400 or a 403 holds while their key lives: tried every hour (R4). */
    suspend fun held(): Boolean = rides().any { it.blocked != null }

    private suspend fun exchange(
        ride: Ride,
        pace: Pace,
        network: Network?,
    ) {
        val recording = ride.state == RideState.RECORDING
        val constrained = link.constrained(network)
        val request =
            exchanges.next(
                ride,
                pace.good(constrained),
                clock(),
                pace.piecesPaused(elapsed()),
                pace.opensBurst(constrained),
            )
        if (request == null) {
            pace.skip(elapsed(), recording)
            return
        }
        val started = elapsed()
        val before = linksBack.get()
        val reply = link.send(client, ride.key, request.body, constrained, network)
        val outcome = exchanges.apply(ride.id, request, reply, clock())
        if ((pace.failing || callFailing()) && outcome != Outcome.Failed) linkHeard()
        val now = elapsed()
        pace.after(outcome, now, now - started, recording, constrained)
        if (linksBack.get() != before) pace.linkBack(now) // said in the middle of this request: its failure's wait too
    }

    /** Something new at once for every ride: Start, End, a link back. */
    fun now() = paces.values.forEach { it.now(elapsed()) }

    fun linkBack() {
        linksBack.incrementAndGet()
        paces.values.forEach { it.linkBack(elapsed()) }
    }

    companion object {
        /** An ended ride the site holds whole: its sending ends (R4). */
        fun settled(ride: Ride) = ride.state == RideState.ENDED && ride.whole
    }
}
