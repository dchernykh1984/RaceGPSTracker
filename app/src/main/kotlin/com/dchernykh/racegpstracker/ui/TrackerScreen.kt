package com.dchernykh.racegpstracker.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Counts
import com.dchernykh.racegpstracker.data.HelpCall
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.signin.Entry
import kotlinx.coroutines.withTimeoutOrNull

/** What the screen asks the activity for: what needs permissions, the database or other apps. */
interface Actions {
    fun signIn()

    fun start(ride: Ride)

    fun end(ride: Ride)

    fun share(ride: Ride)

    fun agree(
        ride: Ride,
        yes: Boolean,
    )

    fun help()

    fun callOff(id: String)

    fun fix(warning: Warning)

    /** One of the account's entries chosen: its key got, its ride on this phone. */
    fun take(entry: Entry)

    fun signOut()
}

/** What the system's settings would stop, each with its setting (FR-020, R2). */
enum class Warning(
    @StringRes val text: Int,
    @StringRes val action: Int = R.string.open_settings,
) {
    LOCATION(R.string.warn_location, R.string.allow),
    PRECISE(R.string.warn_precise, R.string.allow),
    STORAGE(R.string.warn_storage, R.string.allow),
    LOCATION_OFF(R.string.location_off),
    STORAGE_FULL(R.string.storage_full),
    NOTIFICATIONS(R.string.warn_notifications),
    BATTERY(R.string.warn_battery),
    RESTRICTED(R.string.warn_restricted),
}

/** Everything the screen shows, read by the activity. */
data class Shown(
    val rides: List<Ride> = emptyList(),
    val counts: Map<Long, Counts> = emptyMap(),
    val calls: List<HelpCall> = emptyList(),
    val warnings: List<Warning> = emptyList(),
    @StringRes val note: Int? = null,
    val agreeing: Ride? = null,
    val battery: Int = -1,
    val now: Long = 0,
    /** The account signed in to, by its member's name; null when signed out. */
    val account: String? = null,
    /** The account's entries to choose from, where the site picked none. */
    val choices: List<Entry> = emptyList(),
    /** How the site last answered for the account's entries. */
    val entries: Answer = Answer.WAITING,
)

/** The site's answer for the account's entries: none asked yet or on its way, none came, or one came. */
enum class Answer { WAITING, NONE, GOT }

/** The app's one screen: the rides, what the system would stop, the call for help (FR-013 .. FR-015, FR-020). */
@Composable
fun TrackerScreen(
    shown: Shown,
    language: String,
    version: String,
    actions: Actions,
) {
    Column(
        // Android 15 and later draw the app under the system bars: the screen keeps clear of them.
        modifier =
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        // A note's one placeholder is the emergency number: the call that reaches no one names it.
        shown.note?.let { Text(stringResource(it, Words.EMERGENCY), style = MaterialTheme.typography.bodyLarge) }
        if (shown.rides.isNotEmpty()) {
            shown.warnings.forEach { WarningRow(it, actions) }
            if (shown.battery >= 0) Text(stringResource(R.string.battery, shown.battery))
            Text(stringResource(R.string.power_bank), style = MaterialTheme.typography.bodySmall)
        }
        // the entries to choose above the rides: a season of rides on the phone pushed them below the fold; one on
        // the phone already -- a link's meanwhile, an answer older than a take -- is offered no more (review)
        val onPhone =
            shown.rides
                .filter { it.blocked != Blocked.KEY_GONE }
                .map { it.eventId to it.entryId }
                .toSet()
        Choices(shown.choices.filter { (it.eventId to it.entryId) !in onPhone }, language, actions)
        shown.rides.forEach { RideCard(it, shown.counts[it.id], shown.now, language, actions) }
        if (shown.rides.isEmpty() && shown.choices.isEmpty()) {
            // signed in, "no entries" only once the site said so: offline it is not (review)
            when {
                shown.account == null -> Text(stringResource(R.string.no_rides))
                shown.entries == Answer.GOT -> Text(stringResource(R.string.no_entries))
                shown.entries == Answer.NONE -> Text(stringResource(R.string.site_no_answer))
            }
        }
        AccountPart(shown.account, actions)
        HelpPart(shown.calls, shown.rides, shown.now, actions)
        Text(stringResource(R.string.version, version), style = MaterialTheme.typography.bodySmall)
    }
    shown.agreeing?.let { Agreement(it, language, actions) }
}

/** The account's entries where the site picked none: each a tap that gets its key (the maintainer, 2026-12-20). */
@Composable
private fun Choices(
    choices: List<Entry>,
    language: String,
    actions: Actions,
) {
    if (choices.isEmpty()) return
    Text(stringResource(R.string.choose_event), style = MaterialTheme.typography.titleMedium)
    choices.forEach { entry ->
        OutlinedButton(onClick = { actions.take(entry) }, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(Words.title(entry.titles, language))
                Text(Words.rider(entry.rider, entry.bib), style = MaterialTheme.typography.bodySmall)
                Text(entry.firstDay, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Signed out: "Sign in"; signed in: whose account, and "Sign out". */
@Composable
private fun AccountPart(
    account: String?,
    actions: Actions,
) {
    if (account == null) {
        OutlinedButton(onClick = actions::signIn) { Text(stringResource(R.string.sign_in)) }
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            if (account.isBlank()) {
                stringResource(
                    R.string.signed_in_account,
                )
            } else {
                stringResource(R.string.signed_in_as, account)
            },
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        OutlinedButton(onClick = actions::signOut) { Text(stringResource(R.string.sign_out)) }
    }
}

@Composable
private fun WarningRow(
    warning: Warning,
    actions: Actions,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(warning.text), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { actions.fix(warning) }) { Text(stringResource(warning.action)) }
    }
}

@Composable
private fun RideCard(
    ride: Ride,
    counts: Counts?,
    now: Long,
    language: String,
    actions: Actions,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(Words.title(ride, language), style = MaterialTheme.typography.titleMedium)
            Text(Words.rider(ride))
            Text(ride.firstDay, style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Words.state(ride)))
            counts?.let { Text(stringResource(R.string.counts, it.recorded, it.sent, it.recorded - it.sent)) }
            Text(
                Words.minutesAgo(ride, now)?.let { stringResource(R.string.last_answer, it) }
                    ?: stringResource(R.string.no_answer_yet),
            )
            val later = Words.later(counts?.later)
            (Words.blocked(ride) ?: later)?.let {
                Text(stringResource(it), color = MaterialTheme.colorScheme.error)
            }
            when {
                // the site's word that the track is whole counts what it keeps waiting outside the event's days
                ride.whole -> if (later == null) Text(stringResource(R.string.whole))
                ride.state == RideState.ENDED -> Text(stringResource(R.string.sending_on))
            }
            if ((ride.firstSeq ?: 1) > 1) Text(stringResource(R.string.lost_part))
            RideButtons(ride, actions)
        }
    }
}

/** Start, or End, and the file; End asks first: it comes where Start was, and a second tap ended the ride unseen. */
@Composable
private fun RideButtons(
    ride: Ride,
    actions: Actions,
) {
    var ending by remember(ride.id, ride.state) { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ride.state == RideState.RECORDING) {
            Button(onClick = { ending = true }) { Text(stringResource(R.string.end)) }
        } else if (ride.blocked != Blocked.KEY_GONE) {
            Button(onClick = { actions.start(ride) }) { Text(stringResource(R.string.start)) }
        }
        if (ride.fileUri != null) {
            OutlinedButton(onClick = { actions.share(ride) }) { Text(stringResource(R.string.share)) }
        }
    }
    if (ending) {
        AlertDialog(
            onDismissRequest = { ending = false },
            title = { Text(stringResource(R.string.end_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    ending = false
                    actions.end(ride)
                }) { Text(stringResource(R.string.end)) }
            },
            dismissButton = { TextButton(onClick = { ending = false }) { Text(stringResource(R.string.go_on)) } },
        )
    }
}

/** A large button held two seconds, then confirmed (R7); a screen reader's tap opens the confirmation at once. */
@Composable
private fun HelpPart(
    calls: List<HelpCall>,
    rides: List<Ride>,
    now: Long,
    actions: Actions,
) {
    var confirming by remember { mutableStateOf(false) }
    val label = stringResource(R.string.help)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp)
                .background(MaterialTheme.colorScheme.error, RoundedCornerShape(16.dp))
                // One stop for a screen reader, its words and its action together.
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    onClick(label) {
                        confirming = true
                        true
                    }
                }.pointerInput(Unit) {
                    detectTapGestures(
                        onPress = { if (withTimeoutOrNull(HOLD_MS) { tryAwaitRelease() } == null) confirming = true },
                    )
                },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = MaterialTheme.colorScheme.onError, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.help_hold), color = MaterialTheme.colorScheme.onError)
        }
    }
    Text(stringResource(R.string.help_not_replace, Words.EMERGENCY))
    calls.forEach { call -> CallRow(call, rides.firstOrNull { it.id == call.rideId }, now, actions) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.help_confirm)) },
            text = { Text(stringResource(R.string.help_not_replace, Words.EMERGENCY)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    actions.help()
                }) { Text(stringResource(R.string.help_send)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun CallRow(
    call: HelpCall,
    ride: Ride?,
    now: Long,
    actions: Actions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Words.call(call)), style = MaterialTheme.typography.titleSmall)
        if (ride?.blocked == Blocked.ENTRY_REJECTED || ride?.blocked == Blocked.KEY_GONE) {
            Text(stringResource(R.string.help_rejected, Words.EMERGENCY), color = MaterialTheme.colorScheme.error)
        }
        if (Words.canCallOff(call, ride, now)) {
            OutlinedButton(onClick = { actions.callOff(call.id) }) { Text(stringResource(R.string.call_off)) }
        }
    }
}

/** Before the first ride of an event: who will see where the rider is, and the rider's word (FR-002). */
@Composable
private fun Agreement(
    ride: Ride,
    language: String,
    actions: Actions,
) {
    AlertDialog(
        onDismissRequest = { actions.agree(ride, yes = false) },
        title = { Text(stringResource(R.string.agree_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Which event and whose entry: a link may come from another phone, or another account.
                Text(Words.title(ride, language), style = MaterialTheme.typography.titleSmall)
                Text(Words.rider(ride))
                Text(ride.whoSees)
                Text(stringResource(R.string.agree_needed))
            }
        },
        confirmButton = {
            TextButton(
                onClick = { actions.agree(ride, yes = true) },
            ) { Text(stringResource(R.string.agree)) }
        },
        dismissButton = {
            TextButton(onClick = { actions.agree(ride, yes = false) }) { Text(stringResource(R.string.not_now)) }
        },
    )
}

private const val HOLD_MS = 2_000L
