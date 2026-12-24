package com.dchernykh.racegpstracker

import android.app.Application
import android.content.Context
import android.media.MediaScannerConnection
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.file.DownloadsStore
import com.dchernykh.racegpstracker.file.FolderStore
import com.dchernykh.racegpstracker.file.RideFiles
import com.dchernykh.racegpstracker.file.TrackStore
import com.dchernykh.racegpstracker.net.TrackerClient
import com.dchernykh.racegpstracker.record.Notices
import com.dchernykh.racegpstracker.record.Recorder
import com.dchernykh.racegpstracker.record.RecordingService
import com.dchernykh.racegpstracker.send.Cutter
import com.dchernykh.racegpstracker.send.Exchanges
import com.dchernykh.racegpstracker.send.HelpCalls
import com.dchernykh.racegpstracker.send.HelpSender
import com.dchernykh.racegpstracker.send.Networks
import com.dchernykh.racegpstracker.send.PhoneLink
import com.dchernykh.racegpstracker.send.Sender
import com.dchernykh.racegpstracker.signin.Accounts
import com.dchernykh.racegpstracker.signin.SignIns
import java.io.File

/** The app's one database, settings, files and recorder, shared by its screens, service and works. */
class TrackerApp : Application() {
    val db: TrackerDatabase by lazy { TrackerDatabase.open(this) }
    val settings: Settings by lazy { Settings(this) }
    val files: RideFiles by lazy { RideFiles(store(), db) { settings.source } }
    val recorder: Recorder by lazy { Recorder(db, files, settings, battery = ::battery) }
    val client: TrackerClient by lazy { TrackerClient(BuildConfig.SITE_URL, ::language) }
    val cutter: Cutter by lazy { Cutter(db) { settings.source } }
    val exchanges: Exchanges by lazy { Exchanges(db, cutter) }
    val networks: Networks by lazy { Networks(this) }
    val sender: Sender by lazy {
        Sender(db, exchanges, client, PhoneLink(networks), SystemClock::elapsedRealtime) { settings.now() }
            .apply {
                callFailing = { help.failing }
                linkHeard = {
                    help.linkBack()
                    RecordingService.tick() // this pass's calls went before the track: another, no fix may bring one
                }
            }
    }
    val signIns: SignIns by lazy { SignIns(db, settings, client, BuildConfig.SITE_URL) }
    val accounts: Accounts by lazy { Accounts(db, settings, client) }
    val calls: HelpCalls by lazy {
        HelpCalls(db, SystemClock::elapsedRealtime, clock = { settings.now() }, boot = ::boots)
    }

    /** The phone's boots so far, Android 7 and later. */
    private fun boots(): Int? =
        runCatching {
            android.provider.Settings.Global.getInt(
                contentResolver,
                android.provider.Settings.Global.BOOT_COUNT,
            )
        }.getOrNull()

    val help: HelpSender by lazy {
        HelpSender(db, calls, exchanges, client, PhoneLink(networks))
    }

    /** The site's words' language: the one the screen's words took from the phone's list -- ru, kk, else en. */
    fun language(): String = getString(R.string.language)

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
    fun battery(): Int =
        (getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it in 0..100 } ?: -1

    companion object {
        const val FOLDER = "RaceGPSTracker"

        fun of(context: Context): TrackerApp = context.applicationContext as TrackerApp
    }
}
