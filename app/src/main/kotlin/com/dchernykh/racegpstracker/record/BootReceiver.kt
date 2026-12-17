package com.dchernykh.racegpstracker.record

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.send.HelpWork
import com.dchernykh.racegpstracker.send.SendAfterRide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The phone's start and the app's own update (R2): a ride that was recording goes on -- recording on
 * Android 7-10, its notice from 11, a ride whose key is gone ended instead; after an update the pieces
 * a 400 held are tried at once (R4).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action !in ACTIONS) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = TrackerApp.of(context)
                val rides = app.db.rides()
                if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    rides.retryAfterUpdate()
                    SendAfterRide.enqueue(context)
                }
                Rides.endKeyGone(app.db, app.settings.now()).forEach { app.files.end(it) }
                if (rides.recording().isNotEmpty()) RecordingService.resume(context)
                // A call outlives the phone's restart (R7).
                TrackerApp
                    .of(context)
                    .calls
                    .open()
                    .forEach { (call, _) -> HelpWork.enqueue(context, call.id) }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
