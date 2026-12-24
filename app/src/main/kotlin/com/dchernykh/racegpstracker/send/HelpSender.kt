package com.dchernykh.racegpstracker.send

import android.net.Network
import androidx.annotation.VisibleForTesting
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.HelpCall
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.storageFull
import com.dchernykh.racegpstracker.net.Reply
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A call's own sender (R7): a request of its own with the newest place, beside a piece in flight;
 * every minute until the site says `received` -- and after a calling off until it says so --, every
 * five minutes after it and while the site answers 403, until `answered` or the calling off
 * received, at most a day after the later of its press and the event's end. A call's requests never
 * wait out a failure's pause, nor their minute once a link is back: in a gorge it may be there for seconds.
 */
class HelpSender(
    private val db: TrackerDatabase,
    private val calls: HelpCalls,
    private val exchanges: Exchanges,
    private val client: TrackerClient,
    private val link: LinkSource,
) {
    private val lock = Mutex()
    private val elapsed = calls.elapsed
    private val clock = calls.clock
    private val boot = calls.boot

    @VisibleForTesting
    internal val back = AtomicBoolean()

    /** The calls whose last request got no answer: the newest place it carried is not told. */
    private val untold = mutableSetOf<String>()

    /** A call's request found no link since the last word of one: the track's next answer is that word. */
    @Volatile
    var failing = false
        @VisibleForTesting internal set

    /** A link is back: the next pass sends what the site has not heard yet at once. */
    fun linkBack() {
        failing = false
        back.set(true)
    }

    /** Each call that is due sent once; the moment the earliest next one is, or null when none is left. */
    suspend fun tick(network: Network? = null): Long? =
        lock.withLock {
            val linkBack = back.getAndSet(false)
            var earliest: Long? = null
            for ((call, ride) in calls.open()) {
                val now = due(call, ride) <= elapsed() || (linkBack && (unheard(call) || call.id in untold))
                val next = if (now) send(call, ride, network) else call
                val after = db.rides().get(ride.id) ?: continue
                if (!HelpCalls.settled(next, after, clock())) {
                    earliest =
                        minOf(earliest ?: Long.MAX_VALUE, due(next, after))
                }
            }
            earliest
        }

    /**
     * The work's run (R7): nothing sent when the service tried the call within the last minute; the
     * wait until its next run, or null when the call is settled.
     */
    suspend fun byWork(
        id: String,
        network: Network?,
    ): Long? =
        lock.withLock {
            val call = calls.get(id) ?: return@withLock null
            val ride = db.rides().get(call.rideId) ?: return@withLock null
            val tried = lastTry(call)
            val sent =
                when {
                    HelpCalls.settled(call, ride, clock()) -> return@withLock null
                    tried != null && elapsed() - tried < HelpCalls.MINUTE_MS -> call
                    else -> send(call, ride, network)
                }
            val after = db.rides().get(ride.id)
            if (after == null || HelpCalls.settled(sent, after, clock())) null else pause(sent, after)
        }

    private suspend fun send(
        before: HelpCall,
        ride: Ride,
        network: Network?,
    ): HelpCall {
        calls.soon -= before.id
        untold += before.id
        // The call as it is now: a calling off made since the pass began goes with this request.
        val call = calls.update(before.id) { it.copy(lastTryAt = elapsed(), lastTryBoot = boot()) } ?: return before
        val body =
            JSONObject()
                .put("v", 1)
                .put("help", JSONObject().put("id", call.id).put("t", call.t).put("called_off", call.calledOff))
        place(call)?.let { body.put("now", it) }
        val reply = link.send(client, ride.key, body, link.constrained(network), network)
        if (reply.status == Reply.NONE.status) failing = true
        // The ride's side as any exchange's: the site's ranges and end, a 401 or a 403 kept with it -- the
        // call's own answer counts even when the storage, full, takes none of that.
        runCatching { exchanges.apply(ride.id, Request(ride.key, body), reply, clock()) }
            .onFailure { if (!storageFull(it)) throw it }
        val help = reply.json()?.optJSONObject("help")?.takeIf { reply.ok } ?: return call
        untold -= call.id
        return calls.update(call.id) {
            it.copy(
                received = help.optBoolean("received"),
                offReceived = it.calledOff && help.optBoolean("called_off"),
                answered = help.optBoolean("answered"),
            )
        } ?: call
    }

    /** The newest place the phone has: the call's kept one, or the newest position in Room, whichever is newer. */
    private suspend fun place(call: HelpCall): JSONObject? {
        val newest = db.positions().newestOfAll()
        val kept = call.placeT
        if (newest != null && (kept == null || newest.t >= kept)) return Exchanges.now(newest)
        if (kept == null || call.lat == null || call.lon == null) return null
        return JSONObject().put("t", kept).put("lat", call.lat).put("lon", call.lon)
    }

    private fun due(
        call: HelpCall,
        ride: Ride,
    ): Long = if (call.id in calls.soon) elapsed() else lastTry(call)?.let { it + pause(call, ride) } ?: elapsed()

    /** A try before the phone's restart counts as none: elapsed realtime starts again from zero. */
    private fun lastTry(call: HelpCall): Long? =
        call.lastTryAt?.takeUnless { HelpCalls.restarted(call.lastTryBoot, boot(), it, elapsed()) }

    companion object {
        const val FIVE_MINUTES_MS = 5 * 60_000L

        /** Every minute until received, and a calling off until told; else, and under a 403, every five. */
        fun pause(
            call: HelpCall,
            ride: Ride,
        ): Long = if (unheard(call) && ride.blocked != Blocked.ENTRY_REJECTED) HelpCalls.MINUTE_MS else FIVE_MINUTES_MS

        /** The site has not yet the call, or its calling off. */
        private fun unheard(call: HelpCall) = !call.received || (call.calledOff && !call.offReceived)
    }
}
