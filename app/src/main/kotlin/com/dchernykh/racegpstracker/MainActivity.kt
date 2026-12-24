package com.dchernykh.racegpstracker

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.storageFull
import com.dchernykh.racegpstracker.record.RecordingService
import com.dchernykh.racegpstracker.record.RideActions
import com.dchernykh.racegpstracker.signin.Entry
import com.dchernykh.racegpstracker.signin.Listed
import com.dchernykh.racegpstracker.signin.Opened
import com.dchernykh.racegpstracker.ui.Actions
import com.dchernykh.racegpstracker.ui.Answer
import com.dchernykh.racegpstracker.ui.EntriesPace
import com.dchernykh.racegpstracker.ui.Shown
import com.dchernykh.racegpstracker.ui.SystemSettings
import com.dchernykh.racegpstracker.ui.TrackerScreen
import com.dchernykh.racegpstracker.ui.Warning
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * The app's one screen and what it needs of Android: the site's link opened (R6), the permissions at
 * Start, the settings that would stop the app (FR-020), the agreement (FR-002), sharing the file (FR-016).
 */
class MainActivity : ComponentActivity() {
    private val app by lazy { TrackerApp.of(this) }
    private val shown = mutableStateOf(Shown())
    private var starting: Long? = null
    private var entriesAskedAt = 0L
    private var entriesAsking: Job? = null
    private var askAgain = false

    /** A tap that cannot be written is said: the app stopping took a call kept in memory alone with it. */
    private val orFull =
        CoroutineExceptionHandler { _, error ->
            if (!storageFull(error)) throw error
            note(R.string.storage_full_tap)
        }

    /** The agreement asked by Start: the rider's word starts the ride too. */
    private var startAgreed = false
    private val permissions =
        registerForActivityResult(RequestMultiplePermissions()) { result ->
            refresh()
            val id = starting
            starting = null
            val located = RecordingService.locationPermitted(this)
            if (located && id != null) lifecycleScope.launch(orFull) { RideActions.start(this@MainActivity, id) }
            // Denied for good: the system asks no more, its own settings alone give it (R1).
            val settings =
                SystemSettings.refusedForGood(result, located, ::shouldShowRequestPermissionRationale) {
                    app.settings.asked(it)
                }
            app.settings.ask(result.keys)
            settings?.let { SystemSettings.open(this, it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark signs under the status bar: the app's own ground is light by night too, its clock could not be seen.
        // Android 7 draws Back and Home white whatever is asked: a dark veil under them, the library's own colour.
        val light = SystemBarStyle.light(Color.TRANSPARENT, Color.argb(0x80, 0x1b, 0x1b, 0x1b))
        enableEdgeToEdge(statusBarStyle = light, navigationBarStyle = light)
        // A link opens once: not again when the screen turns, the process comes back or Recents opens it.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) open(intent)
        watch()
        // the first frame knows them too
        shown.value = shown.value.copy(account = app.settings.account?.name, phone = app.settings.letters)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TrackerScreen(shown.value, app.language(), BuildConfig.VERSION_NAME, actions)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        refreshEntries(force = false)
        lifecycleScope.launch {
            // A ride Room says records that no service records -- restarted on Android 11 and later, the
            // notice's tap --: recorded again from the screen, where the location may be had, after a break (R2).
            val idle = !RecordingService.listens && !RecordingService.storageFull
            if (idle &&
                RecordingService.locationPermitted(this@MainActivity) &&
                app.db
                    .rides()
                    .recording()
                    .isNotEmpty()
            ) {
                RecordingService.record(this@MainActivity)
            }
        }
    }

    /** The rides, their counts and the calls as Room has them; the clock and the battery each half minute. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun watch() {
        val db = app.db
        lifecycleScope.launch {
            db
                .rides()
                .observe()
                .flatMapLatest { rides ->
                    val counts = rides.map { ride -> db.positions().observeCounts(ride.id) }
                    val all = if (counts.isEmpty()) flowOf(emptyList()) else combine(counts) { it.toList() }
                    all.combine(app.calls.observe()) { list, calls ->
                        Triple(rides, rides.map { it.id }.zip(list).toMap(), calls)
                    }
                }.collect { (rides, counts, calls) ->
                    // written again: the storage is full no more
                    val note = shown.value.note.takeUnless { it == R.string.storage_full_tap }
                    shown.value =
                        shown.value.copy(
                            rides = rides,
                            counts = counts,
                            calls = calls,
                            now = app.settings.now(),
                            note = note,
                        )
                }
        }
        lifecycleScope.launch {
            while (true) {
                delay(REFRESH_MS)
                refresh()
                // asked again by itself while seen: the site's silence on the tick, an answer every five minutes;
                // never out of sight, never two at once (review)
                val seen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                val ago = SystemClock.elapsedRealtime() - entriesAskedAt
                if (EntriesPace.onTick(shown.value.entries, ago, seen, entriesAsking?.isActive == true)) {
                    refreshEntries(force = true)
                }
            }
        }
    }

    private fun refresh() {
        shown.value =
            shown.value.copy(
                warnings = SystemSettings.warnings(this),
                battery = app.battery(),
                now = app.settings.now(),
            )
    }

    /** The site's link: a key for the event's ride, the agreement asked when not given yet (R6, FR-002). */
    private fun open(intent: Intent?) {
        val link = intent?.data ?: return
        lifecycleScope.launch(orFull) {
            when (val opened = app.signIns.open(link)) {
                is Opened.Ride -> rideOpened(opened)
                is Opened.SignedIn -> {
                    note(R.string.signed_in_account)
                    refreshEntries(force = true)
                }
                Opened.Refused -> note(R.string.link_refused)
                Opened.NoAnswer -> note(R.string.link_no_answer)
                Opened.NotOurs, Opened.Here, Opened.SignedOut -> Unit
            }
        }
    }

    /** A ride come to this phone, by a link or the account: the agreement asked when not given yet (FR-002). */
    private suspend fun rideOpened(opened: Opened.Ride) {
        note(R.string.signed_in)
        // an agreement on the screen -- Start's -- is left alone: the ride come by itself asks its own at its Start
        // (review: a pick taken meanwhile swapped the dialog, and agreeing started nothing)
        if (shown.value.agreeing == null) {
            startAgreed = false
            if (opened.agree) shown.value = shown.value.copy(agreeing = app.db.rides().get(opened.rideId))
        }
        // The phone's first key: the setting that would stop the app in the background (R2); later the warning on
        // the screen says it.
        val first =
            app.db
                .rides()
                .all()
                .size == 1
        // the system's battery dialog only while the app is seen: an answer come after the rider left opened it over
        // another app on Android 7-9; out of sight, the warning on the screen says it (review)
        val seen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (first && seen && Warning.BATTERY in SystemSettings.warnings(this@MainActivity)) {
            actions.fix(Warning.BATTERY)
        }
    }

    /**
     * The account's entries, asked each time the app comes to the screen and once signed in (the maintainer,
     * 2026-12-20): the one the site picks taken by itself, the others offered where it picks none.
     */
    private fun refreshEntries(force: Boolean) {
        // never out of sight -- a tap's follow-up or a queued ask after the rider left waits for the next return --;
        // never two at once -- one asked meanwhile is asked when that one has done: an older answer landing last
        // turned "got" back to "no answer" --; a return asks once a minute has passed since the last ask (review)
        val seen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val busy = entriesAsking?.isActive == true
        if (seen && busy) askAgain = askAgain || force
        val now = SystemClock.elapsedRealtime()
        if (!EntriesPace.now(seen, busy, force, shown.value.entries, now - entriesAskedAt)) return
        entriesAskedAt = now
        val account = app.settings.account
        if (account == null) {
            shown.value = shown.value.copy(account = null, choices = emptyList())
            return
        }
        // signed in is said at once, before the site answers: "Sign in" showed till then, and a tap began another
        shown.value = shown.value.copy(account = account.name)
        entriesAsking =
            lifecycleScope
                .launch(orFull) {
                    when (val listed = app.accounts.entries()) {
                        is Listed.Got -> {
                            // signed out meanwhile: a late answer offers nothing under "Sign in" (review)
                            val still = app.settings.account
                            shown.value =
                                if (still == null) {
                                    shown.value.copy(account = null, choices = emptyList())
                                } else {
                                    shown.value.copy(
                                        account = still.name,
                                        choices = listed.choices,
                                        entries = Answer.GOT,
                                    )
                                }
                            listed.picked?.let { rideOpened(it) }
                        }
                        Listed.SignedOut -> signedOut(taken = shown.value.account != null)
                        Listed.NoAnswer ->
                            shown.value =
                                shown.value.copy(account = app.settings.account?.name, entries = Answer.NONE)
                    }
                }.also { asking ->
                    asking.invokeOnCompletion {
                        if (askAgain) {
                            askAgain = false
                            lifecycleScope.launch { refreshEntries(force = true) }
                        }
                    }
                }
    }

    /**
     * Signed out on the screen; [taken] when the site took the sign-in back, which is said -- else the sign-in's own
     * words go with it (review).
     */
    private fun signedOut(taken: Boolean) {
        val said = if (taken) R.string.account_taken_back else null
        shown.value = shown.value.copy(account = null, choices = emptyList(), entries = Answer.WAITING, note = said)
    }

    private fun note(text: Int) {
        shown.value = shown.value.copy(note = text, noted = shown.value.noted + 1)
    }

    /** What the screen asks for: what needs permissions, the database or other apps. */
    private val actions =
        object : Actions {
            override fun signIn() {
                lifecycleScope.launch(orFull) {
                    startActivity(Intent(Intent.ACTION_VIEW, app.signIns.begin(app.language(), app.settings.now())))
                }
            }

            /** Start: the agreement first, then the location (and notifications) asked, then the ride (R2). */
            override fun start(ride: Ride) {
                if (!ride.agreed) {
                    startAgreed = true
                    shown.value = shown.value.copy(agreeing = ride)
                    return
                }
                val context = this@MainActivity
                val missing =
                    SystemSettings.needed().filter {
                        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                    }
                if (missing.isEmpty()) {
                    lifecycleScope.launch(orFull) { RideActions.start(context, ride.id) }
                } else {
                    starting = ride.id
                    permissions.launch(missing.toTypedArray())
                }
            }

            override fun end(ride: Ride) {
                lifecycleScope.launch(orFull) { RideActions.end(this@MainActivity, ride.id) }
            }

            override fun agree(
                ride: Ride,
                yes: Boolean,
            ) {
                shown.value = shown.value.copy(agreeing = null)
                val andStart = startAgreed
                startAgreed = false
                if (!yes) return
                lifecycleScope.launch(orFull) {
                    app.db.rides().agree(ride.id)
                    if (andStart) start(ride.copy(agreed = true))
                }
            }

            override fun help() {
                lifecycleScope.launch {
                    val pressed = RideActions.help(this@MainActivity)
                    when {
                        pressed == null -> note(R.string.help_no_one)
                        !pressed.second -> note(R.string.help_memory)
                    }
                }
            }

            override fun callOff(id: String) {
                lifecycleScope.launch { RideActions.callOff(this@MainActivity, id) }
            }

            override fun share(ride: Ride) = SystemSettings.share(this@MainActivity, ride)

            override fun take(entry: Entry) {
                lifecycleScope.launch(orFull) {
                    when (val opened = app.accounts.take(entry)) {
                        is Opened.Ride -> rideOpened(opened)
                        Opened.Here -> Unit
                        Opened.SignedOut -> signedOut(taken = true)
                        Opened.NoAnswer -> note(R.string.site_no_answer)
                        else -> note(R.string.entry_refused)
                    }
                    refreshEntries(force = true)
                }
            }

            override fun signOut() {
                // the screen at once, the site told when it answers: offline, the choices stayed tappable (review)
                signedOut(taken = false)
                lifecycleScope.launch(orFull) { app.accounts.signOut() }
            }

            override fun fix(warning: Warning) {
                if (warning.action == R.string.allow) {
                    permissions.launch(SystemSettings.needed().toTypedArray())
                } else {
                    SystemSettings.open(this@MainActivity, warning)
                }
            }
        }

    private companion object {
        const val REFRESH_MS = 30_000L
    }
}
