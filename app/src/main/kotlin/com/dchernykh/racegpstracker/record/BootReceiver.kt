package com.dchernykh.racegpstracker.record

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dchernykh.racegpstracker.TrackerApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The phone's start and the app's own update (R2): a ride that was recording goes on -- recording on
 * Android 7-10, its notice from 11.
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
                if (TrackerApp
                        .of(context)
                        .db
                        .rides()
                        .recording()
                        .isNotEmpty()
                ) {
                    RecordingService.resume(context)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
