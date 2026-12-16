package com.dchernykh.racegpstracker.record

import android.Manifest
import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.send.Networks
import com.dchernykh.racegpstracker.send.SendAlarm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The foreground service that records (R2): a fix a second from the GNSS provider, each in Room
 * before the next, while a ride records. Whether a start may record is decided by how it began and
 * the Android version, never by waiting for fixes: from the screen it records; a sticky restart or
 * the phone's start records on Android 7-10 and only posts its notice from 11, where such a service
 * gets no positions and says nothing.
 */
class RecordingService : LifecycleService() {
    private val fixes = Channel<Fix>(Channel.UNLIMITED)
    private val ticks = Channel<Unit>(Channel.CONFLATED)
    private var listening: LocationListener? = null
    private var unwatch: () -> Unit = {}
    private val wake by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tracker:send")
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
        val app = TrackerApp.of(this)
        lifecycleScope.launch { record(app) }
        lifecycleScope.launch(Dispatchers.IO) { send(app) }
        unwatch =
            Networks(this).watch {
                app.sender.linkBack()
                ticks.trySend(Unit)
            }
    }

    /** The fixes one after another, each in Room before the next (FR-004); the pace looked at each. */
    private suspend fun record(app: TrackerApp) {
        for (fix in fixes) {
            for (ride in app.db.rides().recording()) {
                when (app.recorder.take(ride.id, fix)) {
                    Taken.StorageFull -> stopRecording(R.string.storage_full)
                    is Taken.Ended -> app.sender.now()
                    else -> Unit
                }
            }
            ticks.trySend(Unit)
        }
    }

    /** The sender's loop, apart from the recording (FR-007): ends with the service when nothing is left. */
    private suspend fun send(app: TrackerApp) {
        for (tick in ticks) {
            val recording =
                app.db
                    .rides()
                    .recording()
                    .isNotEmpty()
            if (!recording) withContext(Dispatchers.Main) { if (listening != null) onlySending() }
            val awake = !recording && !wake.isHeld
            if (awake) wake.acquire(BURST_MS) // a slow request never sleeps mid-way
            val next =
                try {
                    app.sender.tick()
                } finally {
                    if (awake && wake.isHeld) wake.release()
                }
            when {
                next == null && !recording -> {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                next != null && !recording -> SendAlarm.at(this, next)
            }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        super.onStartCommand(intent, flags, startId)
        val fromScreen = intent?.action == ACTION_RECORD
        val permitted = locationPermitted(this)
        val records = permitted && (fromScreen || Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q)
        if (!foreground(records)) return START_NOT_STICKY
        TrackerApp.of(this).sender.now()
        ticks.trySend(Unit)
        if (records) {
            if (fromScreen) TrackerApp.of(this).recorder.breakNext() // Start again: after a break
            listen()
        } else {
            stopListening()
            Notices.post(this, if (permitted) R.string.recording_stopped else R.string.permission_gone)
        }
        return START_STICKY
    }

    /**
     * In the foreground with the location type when it records, else as special use; false when
     * refused. The refusal's class exists from Android 12 only: a catch clause naming it would not
     * load on the older phones this app runs on, so it is told by its type inside.
     */
    @Suppress("InstanceOfCheckForException")
    private fun foreground(records: Boolean): Boolean {
        val type =
            when {
                records -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                else -> 0
            }
        val title = if (records) R.string.recording_title else R.string.sending_title
        return try {
            ServiceCompat.startForeground(this, Notices.RECORDING_ID, Notices.ongoing(this, title), type)
            true
        } catch (refused: IllegalStateException) {
            // Android 12 and later refuse a start from the background: the notice says to tap.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                refused is ForegroundServiceStartNotAllowedException
            ) {
                Notices.post(this, R.string.recording_stopped)
                stopSelf()
                false
            } else {
                throw refused
            }
        }
    }

    @SuppressLint("MissingPermission") // checked by locationPermitted before every start
    private fun listen() {
        if (listening != null) return
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        val listener = Listener()
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, FIX_EVERY_MS, 0f, listener, Looper.getMainLooper())
        listening = listener
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) Notices.post(this, R.string.location_off)
    }

    private fun stopListening() {
        val listener = listening ?: return
        (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(listener)
        listening = null
    }

    /** No ride records any more: the satellites let go, the notice says it only sends. */
    private fun onlySending() {
        stopListening()
        Notices.show(this, R.string.sending_title)
    }

    private fun stopRecording(text: Int) {
        stopListening()
        Notices.post(this, text)
        stopSelf()
    }

    override fun onDestroy() {
        stopListening()
        unwatch()
        fixes.close()
        ticks.close()
        running = false
        instance = null
        super.onDestroy()
    }

    /** Fixes into the queue the recorder takes one after another; the provider's going and coming. */
    private inner class Listener : LocationListener {
        override fun onLocationChanged(location: Location) {
            fixes.trySend(Positions.fix(location))
        }

        override fun onProviderDisabled(provider: String) {
            Notices.post(this@RecordingService, R.string.location_off)
        }

        override fun onProviderEnabled(provider: String) {
            TrackerApp.of(this@RecordingService).recorder.breakNext()
        }

        // Called by Android 7-9, where the interface has no default for it.
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(
            provider: String?,
            status: Int,
            extras: Bundle?,
        ) = Unit
    }

    companion object {
        const val ACTION_RECORD = "com.dchernykh.racegpstracker.RECORD"
        const val FIX_EVERY_MS = 1000L

        const val BURST_MS = 3 * 60_000L

        /** Running in this process: the watchdog's word that the service is gone. */
        @Volatile
        var running = false
            private set

        @Volatile
        private var instance: RecordingService? = null

        /** The alarm's wake: the running service's loop looks at its pace. */
        fun tick() {
            instance?.ticks?.trySend(Unit)
        }

        /** From the screen: records, with the location type (R2). */
        fun record(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java).setAction(ACTION_RECORD),
            )
        }

        /** From the phone's start or the app's update: records on Android 7-10, else posts its notice. */
        fun resume(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RecordingService::class.java))
        }

        fun locationPermitted(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }
}
