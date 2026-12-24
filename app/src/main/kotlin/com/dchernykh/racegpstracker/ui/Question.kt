package com.dchernykh.racegpstracker.ui

import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** A question before what a touch by chance must not do: [yes] does it, whatever else closes it does not. */
@Composable
internal fun Question(
    title: String,
    @StringRes yes: Int,
    @StringRes no: Int,
    text: String? = null,
    close: () -> Unit,
    sure: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = text?.let { { Text(it) } },
        confirmButton = {
            TextButton(onClick = {
                close()
                sure()
            }) { Text(stringResource(yes)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(no)) } },
    )
}
