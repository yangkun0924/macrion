/* Copyright (C) 2026 Macrion contributors. Licensed under the GNU GPL v3 or later. */
package io.github.vibhor1102.macrion.feature.externallaunch.autorun

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource

import io.github.vibhor1102.macrion.feature.externallaunch.R

import kotlinx.coroutines.delay

/**
 * Shown when the app is opened and a scenario is set to run when it opens: counts down, then [onRun].
 * Cancel keeps the app open on the list.
 */
@Composable
fun AutoRunCountdownDialog(
    entry: AutoRunOnOpen.Entry,
    onRun: () -> Unit,
    onCancel: () -> Unit,
    onTurnOff: () -> Unit,
) {
    var secondsLeft by remember(entry) { mutableIntStateOf(AutoRunOnOpen.COUNTDOWN_SECONDS) }
    LaunchedEffect(entry) {
        while (secondsLeft > 0) {
            delay(1_000)
            secondsLeft--
        }
        onRun()
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.dialog_title_auto_run_countdown, entry.name)) },
        text = { Text(stringResource(R.string.message_auto_run_countdown, secondsLeft.coerceAtLeast(1))) },
        confirmButton = { TextButton(onClick = onRun) { Text(stringResource(R.string.button_auto_run_now)) } },
        dismissButton = {
            Row {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.button_auto_run_cancel)) }
                TextButton(onClick = onTurnOff) { Text(stringResource(R.string.button_auto_run_turn_off)) }
            }
        },
    )
}
