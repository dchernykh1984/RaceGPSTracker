package com.dchernykh.racegpstracker.record

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dchernykh.racegpstracker.MainActivity
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.TrackerApp

/** The recording's ongoing notification and the notices that say why it stopped (R2). */
object Notices {
    const val RECORDING_CHANNEL = "recording"
    const val NOTICE_CHANNEL = "notices"
    const val RECORDING_ID = 1
    const val HELP_ID = 3

    fun channels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                RECORDING_CHANNEL,
                context.getString(R.string.channel_recording),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        manager.createNotificationChannel(
            NotificationChannel(
                NOTICE_CHANNEL,
                context.getString(R.string.channel_notices),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
    }

    /** The service's own: what it does now -- recording, or sending only. */
    fun ongoing(
        context: Context,
        @StringRes title: Int,
    ) = NotificationCompat
        .Builder(context, RECORDING_CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(context.getString(title))
        .setOngoing(true)
        .setContentIntent(openApp(context))
        .build()

    /** The service's own notice changed in place: sending only, once no ride records. */
    @SuppressLint("MissingPermission") // checked by allowed(), which lint does not follow
    fun show(
        context: Context,
        @StringRes title: Int,
    ) {
        if (allowed(context)) NotificationManagerCompat.from(context).notify(RECORDING_ID, ongoing(context, title))
    }

    /** A notice the rider acts on: a tap opens the app (R2). */
    @SuppressLint("MissingPermission") // checked by allowed(), which lint does not follow
    fun post(
        context: Context,
        @StringRes text: Int,
    ) {
        val notice =
            NotificationCompat
                .Builder(context, NOTICE_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(text))
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                // Android 7 has no channels: a high priority with a sound pops it up, as the channel does later.
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_SOUND)
                .build()
        // Each kind its own: a full storage and the location off are both said, neither hiding the other.
        if (allowed(context)) NotificationManagerCompat.from(context).notify(text, notice)
    }

    /**
     * That the recording stopped, said only while a ride records: a service that only sends after End --
     * killed, restarted, refused -- has no recording to tell of (R2).
     */
    suspend fun stopped(
        context: Context,
        @StringRes text: Int,
    ) {
        if (TrackerApp
                .of(context)
                .db
                .rides()
                .recording()
                .isNotEmpty()
        ) {
            post(context, text)
        }
    }

    /** A notice no longer true taken away: the location back on, room on the storage again. */
    fun clear(
        context: Context,
        @StringRes text: Int,
    ) = NotificationManagerCompat.from(context).cancel(text)

    /** Android 13 and later ask the rider for notifications; without them the screen says it (R2). */
    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
