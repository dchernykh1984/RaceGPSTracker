package com.dchernykh.racegpstracker.record

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.Blocked
import java.util.concurrent.TimeUnit

/**
 * A maker's battery killer (R2): every 15 minutes, a ride recording with no position for two
 * minutes and no service running gets the notice to tap and go on.
 */
class Watchdog(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = TrackerApp.of(applicationContext)
        if (stalled(app, System.currentTimeMillis(), RecordingService.running)) {
            Notices.post(applicationContext, R.string.recording_stopped)
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "watchdog"
        const val STALL_MS = 2 * 60 * 1000L

        fun keep(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<Watchdog>(15, TimeUnit.MINUTES).build(),
            )
        }

        /**
         * A ride records, none of its positions is newer than two minutes, and no service runs; a
         * ride whose key is gone is passed by (R4).
         */
        suspend fun stalled(
            app: TrackerApp,
            now: Long,
            serviceRunning: Boolean,
        ): Boolean {
            if (serviceRunning) return false
            val recording =
                app.db
                    .rides()
                    .recording()
                    .filter { it.blocked != Blocked.KEY_GONE }
            if (recording.isEmpty()) return false
            val newest =
                recording
                    .mapNotNull {
                        app.db
                            .positions()
                            .newest(it.id)
                            ?.clock
                    }.maxOrNull()
            return newest == null || now - newest > STALL_MS
        }
    }
}
