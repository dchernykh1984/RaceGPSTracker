package com.dchernykh.racegpstracker.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.record.Notices
import com.dchernykh.racegpstracker.record.RecordingService
import java.io.File

/** What the system's settings would stop and the way to each (FR-020, R2); the ride's file to another app (FR-016). */
object SystemSettings {
    /**
     * Asked at Start (R1): the location; the notifications from Android 13; the storage up to Android
     * 9, where the ride's file is a plain file in the public Downloads (R5).
     */
    fun needed(sdk: Int = Build.VERSION.SDK_INT): List<String> =
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (sdk >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            if (sdk <= Build.VERSION_CODES.P) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

    /**
     * The settings a permission's answer leaves the rider to (R1): one refused for good -- asked for
     * before, and the system marks no rationale -- opens them, the location's first, else the storage's on
     * Android 7-9; a first request the rider dismissed,
     * which Android 11 and later answer with no rationale too, does not. Null when nothing is.
     */
    fun refusedForGood(
        result: Map<String, Boolean>,
        located: Boolean,
        rationale: (String) -> Boolean,
        asked: (String) -> Boolean,
    ): Warning? {
        fun forGood(permission: String) = result[permission] == false && !rationale(permission) && asked(permission)
        return when {
            !located && forGood(Manifest.permission.ACCESS_FINE_LOCATION) -> Warning.LOCATION
            forGood(Manifest.permission.WRITE_EXTERNAL_STORAGE) -> Warning.STORAGE
            else -> null
        }
    }

    fun warnings(context: Context): List<Warning> =
        buildList {
            // Approximate alone is not enough: the track needs the satellites' own position (R1).
            when {
                RecordingService.locationPermitted(context) -> Unit
                granted(context, Manifest.permission.ACCESS_COARSE_LOCATION) -> add(Warning.PRECISE)
                else -> add(Warning.LOCATION)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                !granted(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            ) {
                add(Warning.STORAGE)
            }
            val location = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (RecordingService.locationPermitted(context) &&
                !location.isProviderEnabled(LocationManager.GPS_PROVIDER)
            ) {
                add(Warning.LOCATION_OFF)
            }
            if (RecordingService.storageFull) add(Warning.STORAGE_FULL)
            if (!notificationsOn(context)) add(Warning.NOTIFICATIONS)
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!power.isIgnoringBatteryOptimizations(context.packageName)) add(Warning.BATTERY)
            val activities = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activities.isBackgroundRestricted) {
                add(Warning.RESTRICTED)
            }
        }

    /** The setting of a warning; the location's is the permission itself, asked by the screen. */
    @SuppressLint("BatteryLife") // the plan's choice (R2): a ride of hours must not be stopped in the background
    fun open(
        activity: Activity,
        warning: Warning,
    ) {
        val own = Uri.fromParts("package", activity.packageName, null)
        val intent =
            when (warning) {
                Warning.BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, own)
                Warning.LOCATION_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                Warning.STORAGE_FULL -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                Warning.NOTIFICATIONS ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
                    } else {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
                    }
                else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
            }
        runCatching { activity.startActivity(intent) }
            .onFailure { activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)) }
    }

    /** The ride's file to another app: MediaStore's own address from Android 10, the provider's before (R5). */
    fun share(
        activity: Activity,
        ride: Ride,
    ) {
        val handle = ride.fileUri ?: return
        val uri =
            if (handle.startsWith("content:")) {
                Uri.parse(handle)
            } else {
                FileProvider.getUriForFile(activity, "${activity.packageName}.files", File(handle))
            }
        val send =
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share)))
    }

    private fun granted(
        context: Context,
        permission: String,
    ) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** The app's notifications on, and neither of its channels turned off (R2). */
    private fun notificationsOn(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager = context.getSystemService(NotificationManager::class.java)
        return listOf(Notices.RECORDING_CHANNEL, Notices.NOTICE_CHANNEL).none {
            manager.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE
        }
    }
}
