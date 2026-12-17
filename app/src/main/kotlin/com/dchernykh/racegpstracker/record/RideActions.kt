package com.dchernykh.racegpstracker.record

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import android.os.SystemClock
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.HelpCall
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.send.HelpCalls
import com.dchernykh.racegpstracker.send.HelpWork
import com.dchernykh.racegpstracker.send.OutsideDays
import com.dchernykh.racegpstracker.send.Place
import com.dchernykh.racegpstracker.send.SendAfterRide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Start and End beyond the ride's row (R2-R4): the service, the works, the site's word of what it holds. */
object RideActions {
    /** Start, or Start again: the service records, the works stand by, the site says what it holds of this source. */
    suspend fun start(
        context: Context,
        rideId: Long,
    ) {
        val app = TrackerApp.of(context)
        if (app.db
                .rides()
                .get(rideId)
                ?.agreed != true
        ) {
            return // nothing without the rider's word (FR-002)
        }
        val ride = Rides.start(app.db, rideId, app.settings.now()) ?: return
        RecordingService.record(context)
        Watchdog.keep(context)
        SendAfterRide.enqueue(context)
        // Without a link the first exchange's answer tells the same (R4).
        withContext(Dispatchers.IO) {
            app.exchanges.state(ride.id, app.client.state(ride.key), app.settings.now())
        }
        app.sender.now()
        RecordingService.tick()
    }

    /**
     * A call pressed (R7): in Room at once -- else in memory, the storage full, the second value
     * false --, its work enqueued, the service started for it. Null when no key carries it: the
     * screen says the call reaches no one and names the emergency number.
     */
    suspend fun help(context: Context): Pair<HelpCall, Boolean>? {
        val app = TrackerApp.of(context)
        val now = app.settings.now()
        val ride = HelpCalls.keyRide(app.db.rides().all(), day(now), now) ?: return null
        val pressed = app.calls.press(ride, now, SystemClock.elapsedRealtime(), place(context, app))
        if (pressed.second) HelpWork.enqueue(context, pressed.first.id)
        RecordingService.help(context)
        RecordingService.tick()
        return pressed
    }

    /** The rider's calling off, told at once. */
    suspend fun callOff(
        context: Context,
        id: String,
    ) {
        TrackerApp.of(context).calls.callOff(id)
        HelpWork.enqueue(context, id)
        RecordingService.help(context)
        RecordingService.tick()
    }

    /** The best place the phone has at the press: the newest position in Room or the last fix Android knows. */
    @SuppressLint("MissingPermission") // checked by locationPermitted, which lint does not follow
    private suspend fun place(
        context: Context,
        app: TrackerApp,
    ): Place? {
        val room =
            app.db
                .positions()
                .newestOfAll()
                ?.let { Place(it.t, it.lat, it.lon, elapsed = null) }
        val known =
            if (RecordingService.locationPermitted(context)) {
                (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager)
                    .getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?.let { location -> HelpCalls.place(Positions.fix(location)) }
            } else {
                null
            }
        return listOfNotNull(room, known).maxByOrNull { it.t }
    }

    private fun day(now: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))

    /** End: the file's line closed, what is left cut and its last number told at once (R3). */
    suspend fun end(
        context: Context,
        rideId: Long,
    ) {
        val app = TrackerApp.of(context)
        val ride = Rides.end(app.db, rideId, app.settings.now()) ?: return
        app.files.end(ride)
        app.sender.now()
        RecordingService.tick()
        SendAfterRide.enqueue(context)
        OutsideDays.keep(context)
    }
}
