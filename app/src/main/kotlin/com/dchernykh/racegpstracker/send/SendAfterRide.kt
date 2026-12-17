package com.dchernykh.racegpstracker.send

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.record.RecordingService
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * The fallback when the service does not run (R4): one pass of the sender on the work's own
 * network, then the next run in at most five minutes -- chained after the run in progress, never
 * WorkManager's own backoff -- while anything is unsent, in an hour while a 400 or a 403 holds what
 * is left; nothing while the service runs in the foreground.
 */
class SendAfterRide(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = TrackerApp.of(applicationContext)
        if (RecordingService.running) {
            enqueue(applicationContext, MOST_MS)
            return Result.success()
        }
        // No service, no fix: the event's end looked at here (R2).
        Rides.endPast(app.db, app.settings.now()).forEach { app.files.end(it) }
        // The work's own network, which may be a constrained one, from Android 9 (R4).
        val next =
            runCatching { app.sender.tick(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) network else null) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrElse { SystemClock.elapsedRealtime() + MOST_MS } // a run that failed: the chain goes on
        val wait =
            when {
                next != null -> (next - SystemClock.elapsedRealtime()).coerceIn(0, MOST_MS)
                app.sender.held() -> Exchanges.RETRY_MS // a 400 or a 403: the hourly try
                else -> return Result.success() // whole: the chain stops
            }
        enqueue(applicationContext, wait)
        return Result.success()
    }

    companion object {
        const val NAME = "send-after-ride"
        const val MOST_MS = 5 * 60_000L

        /** From outside the chain -- Start, End, an update, the daily look --: at once, in place of a link waiting. */
        fun now(context: Context) = enqueue(context, 0, ExistingWorkPolicy.REPLACE)

        /** The chain's own next link, after the run in progress. */
        fun enqueue(
            context: Context,
            delayMs: Long = 0,
            policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
        ) {
            val request =
                OneTimeWorkRequestBuilder<SendAfterRide>()
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkRequest(Networks.request(), NetworkType.CONNECTED)
                            .build(),
                    ).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request)
        }
    }
}
