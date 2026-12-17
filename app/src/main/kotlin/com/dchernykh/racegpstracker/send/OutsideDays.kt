package com.dchernykh.racegpstracker.send

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dchernykh.racegpstracker.TrackerApp
import java.util.concurrent.TimeUnit

/**
 * Once a day after a ride is whole (R4): pieces the site holds waiting outside the event's days are
 * looked at again, so a change of the dates that takes one in brings it to the site.
 */
class OutsideDays(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (TrackerApp.of(applicationContext).sender.outsideDays()) SendAfterRide.now(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "outside-days"

        /** Kept from each End: one work for every ride, a run at once and then one a day. */
        fun keep(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<OutsideDays>(1, TimeUnit.DAYS)
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkRequest(Networks.request(), NetworkType.CONNECTED)
                            .build(),
                    ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
