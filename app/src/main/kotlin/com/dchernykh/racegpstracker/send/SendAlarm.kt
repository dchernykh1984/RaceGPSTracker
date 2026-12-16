package com.dchernykh.racegpstracker.send

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dchernykh.racegpstracker.record.RecordingService

/**
 * The wait of a service that only sends (R4): an alarm allowed while the phone is idle -- a
 * coroutine's delay stops while it sleeps --, which wakes the running service's loop.
 */
class SendAlarm : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        RecordingService.tick()
    }

    companion object {
        fun at(
            context: Context,
            elapsedMs: Long,
        ) {
            val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val wake =
                PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent(context, SendAlarm::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, elapsedMs, wake)
        }
    }
}
