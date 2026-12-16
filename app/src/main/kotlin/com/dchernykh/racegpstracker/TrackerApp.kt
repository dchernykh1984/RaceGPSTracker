package com.dchernykh.racegpstracker

import android.app.Application
import android.content.Context
import android.media.MediaScannerConnection
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.file.DownloadsStore
import com.dchernykh.racegpstracker.file.FolderStore
import com.dchernykh.racegpstracker.file.RideFiles
import com.dchernykh.racegpstracker.file.TrackStore
import com.dchernykh.racegpstracker.record.Notices
import com.dchernykh.racegpstracker.record.Recorder
import java.io.File

/** The app's one database, settings, files and recorder, shared by its screens, service and works. */
class TrackerApp : Application() {
    val db: TrackerDatabase by lazy { TrackerDatabase.open(this) }
    val settings: Settings by lazy { Settings(this) }
    val files: RideFiles by lazy { RideFiles(store(), db) { settings.source } }
    val recorder: Recorder by lazy { Recorder(db, files, settings, battery = ::battery) }

    override fun onCreate() {
        super.onCreate()
        Notices.channels(this)
    }

    /** Downloads through MediaStore from Android 10, the public folder before it (R5). */
    private fun store(): TrackStore =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            DownloadsStore(this)
        } else {
            @Suppress("DEPRECATION")
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            FolderStore(File(downloads, FOLDER)) { path ->
                MediaScannerConnection.scanFile(this, arrayOf(path), arrayOf("text/plain"), null)
            }
        }

    /** The battery in per cent, -1 when the phone does not say (the contract's rule). */
    private fun battery(): Int =
        (getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it in 0..100 } ?: -1

    companion object {
        const val FOLDER = "RaceGPSTracker"

        fun of(context: Context): TrackerApp = context.applicationContext as TrackerApp
    }
}
