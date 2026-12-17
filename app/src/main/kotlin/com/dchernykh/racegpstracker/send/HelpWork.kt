package com.dchernykh.racegpstracker.send

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.record.Notices
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * A call's fallback (R7): enqueued by every press and at the phone's start, so the call outlives a
 * killed process and a refused restart; its first run expedited, each next a plain work with its
 * delay, paced as the call is, never WorkManager's own backoff. It takes no fix: it sends the place
 * kept with the call or the newest position in Room.
 */
class HelpWork(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(ID) ?: return Result.success()
        val network = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) network else null
        val wait =
            runCatching { TrackerApp.of(applicationContext).help.byWork(id, network) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrElse { HelpCalls.MINUTE_MS } // a run that failed: the call's chain goes on
                ?: return Result.success()
        enqueue(applicationContext, id, wait)
        return Result.success()
    }

    /** Android 7-11 run an expedited work as a foreground service: the call's notice. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notice = Notices.ongoing(applicationContext, R.string.help_title)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(Notices.HELP_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            ForegroundInfo(Notices.HELP_ID, notice)
        }
    }

    companion object {
        private const val ID = "id"

        /** From outside the call's chain -- the press, its calling off, the phone's start --: at once, expedited. */
        fun now(
            context: Context,
            id: String,
        ) = enqueue(context, id, 0, ExistingWorkPolicy.REPLACE)

        /** The first run expedited -- a spent quota delays it, never drops it --, a later one plain with its delay. */
        fun enqueue(
            context: Context,
            id: String,
            delayMs: Long = 0,
            policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
        ) {
            val builder =
                OneTimeWorkRequestBuilder<HelpWork>()
                    .setInputData(workDataOf(ID to id))
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkRequest(Networks.request(), NetworkType.CONNECTED)
                            .build(),
                    )
            if (delayMs > 0) {
                builder.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            } else {
                builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork("help-$id", policy, builder.build())
        }
    }
}
