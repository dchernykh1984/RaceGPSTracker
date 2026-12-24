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
import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.TrackerApp
import com.dchernykh.racegpstracker.data.Rides
import com.dchernykh.racegpstracker.send.SendAlarm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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
    private var waker: Job? = null
    private var alarmAt = 0L

    /** The starts of this service, counted on the main thread. */
    private var starts = 0

    /** The newest start heard: the service stops for it alone, never for one still on its way. */
    private var heard = 0

    /** Started where it may have the satellites: from the screen, a call, or a restart on Android 7-10 (R2). */
    private var mayListen = false
    private var fullAt = 0L

    /** What the service's own notice says now, on the main thread: shown again only when a pass changes it. */
    private var said = 0

    private val wake by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tracker:send")
            .apply { setReferenceCounted(false) } // each pass refreshes or lets it go
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
        val app = TrackerApp.of(this)
        lifecycleScope.launch { record(app) }
        lifecycleScope.launch(Dispatchers.IO) { send(app) }
        unwatch =
            app.networks.watch {
                app.help.linkBack()
                app.sender.linkBack()
                ticks.trySend(Unit)
            }
    }

    /**
     * The fixes one after another, each in Room before the next (FR-004), each the open calls' newer
     * place (R7); the pace looked at each.
     */
    private suspend fun record(app: TrackerApp) {
        for (fix in fixes) {
            for (ride in if (storageFull) emptyList() else app.db.rides().recording()) {
                when (app.recorder.take(ride.id, fix)) {
                    Taken.StorageFull -> {
                        // The recording stops with its notice; the service goes on for the calls (R2, R7).
                        storageFull = true
                        fullAt = SystemClock.elapsedRealtime()
                        Notices.post(this, R.string.storage_full)
                    }
                    is Taken.Ended -> app.sender.now()
                    else -> Unit
                }
            }
            app.calls.fix(fix)
            ticks.trySend(Unit)
        }
    }

    /**
     * The senders' loop, apart from the recording (FR-007): the track's and the calls'. Not
     * recording, a wake lock holds through a burst, and until the site says `received` of a call
     * (R7); the satellites are let go once no ride records and every call has a fresh place; the
     * service ends when nothing is left.
     */
    private suspend fun send(app: TrackerApp) {
        for (tick in ticks) {
            val begun = withContext(Dispatchers.Main) { starts }
            val (recording, listens, fed) = satellites(app, begun)
            if (!fed) wake.acquire(if (app.calls.unreceived()) CALL_HOLD_MS else BURST_MS)
            val next =
                Passes.senders(
                    calls = { app.help.tick() },
                    track = {
                        // The event's end by the clock set right at every pass: a listener may hear no fix
                        // for long -- indoors after the finish, the location off --, a fix alone never ends it (R2).
                        Rides.endPast(app.db, app.settings.now()).forEach { app.files.end(it) }
                        app.sender.tick()
                    },
                    now = SystemClock::elapsedRealtime,
                ) { Log.w(TAG, "a pass of a sender failed", it) }
            val calling = app.calls.unreceived()
            // The notice says what the service does now, posted again only when that changed.
            val title = passTitle(calling, recording, listens, fed)
            // On the main thread, as a start's own title: what was said last is what the notice shows.
            withContext(Dispatchers.Main) {
                if (title != said) {
                    said = title
                    Notices.show(this@RecordingService, title)
                }
            }
            val then = Passes.then(next, SystemClock.elapsedRealtime(), fed, recording, listens)
            if (then != Passes.Then.AtOnce && !calling && wake.isHeld) wake.release()
            follow(then, calling, begun)
        }
    }

    /** What a pass works with: a ride recording, the satellites wanted, the fixes coming. */
    private data class Pass(
        val recording: Boolean,
        val listens: Boolean,
        val fed: Boolean,
    )

    /**
     * The satellites as the pass finds them: a full storage tried again -- the alarm brings the passes, and no
     * fix comes once nothing listens (R2) --; let go when no ride records and every call has a fresh place,
     * unless a Start came while this pass read Room; taken up again where this service's start lets it.
     */
    private suspend fun satellites(
        app: TrackerApp,
        begun: Int,
    ): Pass {
        if (storageFull && Passes.tryRoomAgain(fullAt, SystemClock.elapsedRealtime(), filesDir.usableSpace)) {
            storageFull = false
            Notices.clear(this, R.string.storage_full)
            app.recorder.breakNext() // the positions missed make a break
        }
        val recording =
            !storageFull &&
                app.db
                    .rides()
                    .recording()
                    .isNotEmpty()
        val listens = recording || app.calls.wantsFix()
        if (!listens) withContext(Dispatchers.Main) { if (starts == begun) stopListening() }
        val fed =
            withContext(Dispatchers.Main) {
                if (listens && listening == null && mayListen) listen()
                listening != null
            }
        return Pass(recording, listens, fed)
    }

    /**
     * After a pass: the service ends, the next pass at once, or by an alarm allowed while idle -- set
     * again only when it moves, and while a call's lock holds by a delay too --, or by the fixes.
     */
    private suspend fun follow(
        then: Passes.Then,
        awake: Boolean,
        begun: Int,
    ) {
        when (then) {
            // On the main thread, where the starts are heard: one heard since this pass began -- its last request
            // can be long on a poor link -- has a pass of its own coming.
            Passes.Then.Stop ->
                withContext(Dispatchers.Main) {
                    if (starts == begun) {
                        ServiceCompat.stopForeground(this@RecordingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        // Start pressed at this very moment keeps the service: stopped before that start showed its
                        // notice, Android would end the whole app.
                        stopSelfResult(heard)
                    }
                }
            Passes.Then.AtOnce -> ticks.trySend(Unit)
            is Passes.Then.Alarm -> {
                if (then.at != alarmAt) SendAlarm.at(this, then.at)
                alarmAt = then.at
                waker?.cancel()
                if (awake) {
                    waker =
                        lifecycleScope.launch {
                            delay(then.at - SystemClock.elapsedRealtime())
                            ticks.trySend(Unit)
                        }
                }
            }
            Passes.Then.Fixes -> Unit
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        super.onStartCommand(intent, flags, startId)
        starts++
        heard = startId
        val fromScreen = intent?.action == ACTION_RECORD
        val forHelp = intent?.action == ACTION_HELP
        if (listening != null && !fromScreen && !forHelp) {
            // A start not the screen's while the satellites are had -- the phone's start delivered after the
            // rider opened the app --: the service goes on as it is, its location type kept (R2).
            TrackerApp.of(this).sender.now()
            ticks.trySend(Unit)
            return START_STICKY
        }
        val permitted = locationPermitted(this)
        val records = records(permitted, fromScreen || forHelp)
        if (!foreground(records, title(forHelp, records))) return START_NOT_STICKY
        said = title(forHelp, records)
        mayListen = records
        TrackerApp.of(this).sender.now()
        ticks.trySend(Unit)
        if (records) {
            if (fromScreen) {
                storageFull = false // Start again: the storage may have room now
                TrackerApp.of(this).recorder.breakNext() // after a break
            }
            listen()
        } else if (!forHelp) {
            stopListening()
            val text = if (permitted) R.string.recording_stopped else R.string.permission_gone
            CoroutineScope(Dispatchers.IO).launch { Notices.stopped(this@RecordingService, text) }
        }
        return START_STICKY
    }

    /**
     * In the foreground with the location type when it records, else as special use; false when
     * refused. The refusal's class exists from Android 12 only: a catch clause naming it would not
     * load on the older phones this app runs on, so it is told by its type inside.
     */
    @Suppress("InstanceOfCheckForException")
    private fun foreground(
        records: Boolean,
        title: Int,
    ): Boolean {
        val type =
            when {
                records -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                else -> 0
            }
        return try {
            ServiceCompat.startForeground(this, Notices.RECORDING_ID, Notices.ongoing(this, title), type)
            true
        } catch (refused: IllegalStateException) {
            // Android 12 and later refuse a start from the background: the notice says to tap.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                refused is ForegroundServiceStartNotAllowedException
            ) {
                val context = applicationContext
                CoroutineScope(Dispatchers.IO).launch { Notices.stopped(context, R.string.recording_stopped) }
                stopSelfResult(heard) // the screen's start on its way keeps the service, as in [follow]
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
        listens = true
        // Recording again: what said it stopped is true no more.
        Notices.clear(this, R.string.recording_stopped)
        Notices.clear(this, R.string.permission_gone)
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) Notices.post(this, R.string.location_off)
    }

    /** True when it was listening. */
    private fun stopListening(): Boolean {
        val listener = listening ?: return false
        (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(listener)
        listening = null
        listens = false
        return true
    }

    override fun onDestroy() {
        stopListening()
        unwatch()
        fixes.close()
        ticks.close()
        running = false
        instance = null
        // The service gone, its full storage goes with it: the screen's restart and a new start try again.
        storageFull = false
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
            Notices.clear(this@RecordingService, R.string.location_off)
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
        const val ACTION_HELP = "com.dchernykh.racegpstracker.HELP"
        const val CALL_HOLD_MS = 10 * 60_000L
        private const val TAG = "RecordingService"
        const val FIX_EVERY_MS = 1000L

        const val BURST_MS = 3 * 60_000L

        /** Running in this process: the watchdog's word that the service is gone. */
        @Volatile
        var running = false
            private set

        /** Listening for fixes: the screen records again a ride Room says records when no service does (R2). */
        @Volatile
        var listens = false
            private set

        /**
         * The storage was full: the rides' recording stopped until Start again, the calls going on;
         * the screen says so.
         */
        @Volatile
        var storageFull = false
            @VisibleForTesting internal set

        @Volatile
        private var instance: RecordingService? = null

        /**
         * The alarm's wake: the running service's loop looks at its pace. The CPU is held from here
         * -- the alarm's broadcast holds it only while it runs --, and the pass lets it go.
         */
        fun tick() {
            val service = instance ?: return
            service.wake.acquire(BURST_MS)
            service.ticks.trySend(Unit)
        }

        /**
         * Whether a start records (R2): by the location's permission, and a start of the screen's or a call's;
         * a sticky restart or the phone's start only on Android 7-10, where such a service gets positions.
         */
        fun records(
            permitted: Boolean,
            screens: Boolean,
            sdk: Int = Build.VERSION.SDK_INT,
        ): Boolean = permitted && (screens || sdk <= Build.VERSION_CODES.Q)

        /**
         * What the notice says after a pass (R7): a call the site has not yet received -- or one whose
         * fresh place alone is listened for -- before the ride, then the ride, then what waits to be sent.
         * The ride and the place only while the satellites are had ([fed]): a ride Room says records that
         * no listener records -- restarted on Android 11 and later, the permission gone -- is not recording.
         */
        fun passTitle(
            calling: Boolean,
            recording: Boolean,
            listens: Boolean,
            fed: Boolean,
        ): Int = title(calling || (listens && fed && !recording), recording && fed)

        /** What the service's own notice says it does. */
        fun title(
            forHelp: Boolean,
            records: Boolean,
        ): Int =
            when {
                forHelp -> R.string.help_title
                records -> R.string.recording_title
                else -> R.string.sending_title
            }

        /** From the screen: records, with the location type (R2). */
        fun record(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java).setAction(ACTION_RECORD),
            )
        }

        /**
         * A call pressed, the app on screen (R7): the service for the call -- listening for a fresh
         * place where the location may be had, else as special use -- or the running one woken.
         */
        fun help(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java).setAction(ACTION_HELP),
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
