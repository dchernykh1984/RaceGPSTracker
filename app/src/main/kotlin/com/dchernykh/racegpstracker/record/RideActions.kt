package com.dchernykh.racegpstracker.record

import android.content.Context
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.send.SendAfterRide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Start and End beyond the ride's row (R2-R4): the service, the works, the site's word of what it holds. */
object RideActions {
    /** Start, or Start again: the service records, the works stand by, the site says what it holds of this source. */
    suspend fun start(
        context: Context,
        rideId: Long,
    ) {
        val app = TrackerApp.of(context)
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
    }
}
