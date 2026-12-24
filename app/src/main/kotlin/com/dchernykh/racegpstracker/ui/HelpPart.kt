package com.dchernykh.racegpstracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import com.dchernykh.racegpstracker.data.HelpCall
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.send.HelpCalls
import kotlinx.coroutines.withTimeoutOrNull

private const val HOLD_MS = 2_000L

/** A large button held two seconds, then confirmed (R7); a screen reader's tap opens the confirmation at once. */
@Composable
internal fun HelpPart(send: () -> Unit) {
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
    Text(stringResource(R.string.help_not_replace, Words.EMERGENCY), modifier = Modifier.padding(vertical = 8.dp))
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.help_confirm)) },
            text = { Text(stringResource(R.string.help_not_replace, Words.EMERGENCY)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    send()
                }) { Text(stringResource(R.string.help_send)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The calls and whether each is delivered, until a day past their event's end. */
@Composable
internal fun Calls(
    shown: Shown,
    actions: Actions,
) {
    shown.calls.forEach { call ->
        val ride = shown.rides.firstOrNull { it.id == call.rideId }
        if (!HelpCalls.over(call, ride, shown.now)) CallRow(call, ride, shown.now, actions)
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
