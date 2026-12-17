package com.warden.blocker.ui.times

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.warden.blocker.ui.IrreversibleConfirmDialog
import com.warden.blocker.time.TrustedClock
import com.warden.blocker.ui.CardPadding
import com.warden.blocker.ui.CheckboxRow
import com.warden.blocker.ui.Motion
import com.warden.blocker.ui.SupportingText
import kotlinx.coroutines.delay
import java.time.ZoneId

/**
 * Home card "Block until …": blocking stays on until a chosen time today or any date and time
 * (a focus session with a fixed end). Shortcuts for tonight, tomorrow morning and Sunday.
 * [onStarted] runs after it is saved, so Home can start the VPN (asking for consent if needed).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlockUntilCard(
    focusEndsAt: Long,
    focusStrict: Boolean,
    onStarted: () -> Unit,
    vm: TimesViewModel = viewModel(),
) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val zone = ZoneId.systemDefault()
    var now by remember { mutableLongStateOf(TrustedClock.now()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = TrustedClock.now() } }
    val running = focusEndsAt > now
    var strict by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var confirmStrictAt by remember { mutableStateOf<Long?>(null) }
    val currentOnStarted by rememberUpdatedState(onStarted)
    LaunchedEffect(vm) { vm.started.collect { currentOnStarted() } }

    Card(Modifier.fillMaxWidth()) {
        AnimatedContent(
            running,
            transitionSpec = { fadeIn(tween(Motion.MEDIUM)) togetherWith fadeOut(tween(Motion.SHORT)) },
            label = "blockUntil",
        ) { isRunning ->
            Column(Modifier.fillMaxWidth().padding(CardPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.EventBusy, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (isRunning) "Blocked until ${dateTimeLabel(focusEndsAt, now, zone, is24Hour)}" else "Block until …",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (isRunning) {
                    SupportingText(if (focusStrict) "Strict — the end can be moved later, not sooner." else "You can move the end later at any time.")
                    OutlinedButton(onClick = { picking = true }) { Text("Change end…") }
                } else {
                    SupportingText("Keep blocking on until a time today or any date you pick.")
                    CheckboxRow("Strict (no early end)", strict) { strict = it }
                    // Wraps on narrow screens (320dp fold cover display) instead of cutting buttons off.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        quickUntilChoices(now, zone, is24Hour).forEach { q ->
                            OutlinedButton(onClick = { if (strict) confirmStrictAt = q.at else vm.blockUntil(q.at, false) }) { Text(q.label) }
                        }
                        OutlinedButton(onClick = { picking = true }) { Text("Pick date & time…") }
                    }
                }
            }
        }
    }


    confirmStrictAt?.let { at ->
        IrreversibleConfirmDialog(
            what = "A strict block until ${dateTimeLabel(at, now, zone, is24Hour)} can't be ended early; the end can only be moved later.",
            confirmLabel = "Start strict",
            onConfirm = { vm.blockUntil(at, true, confirmed = true) },
            onDismiss = { confirmStrictAt = null },
        )
    }
    if (picking) {
        BlockUntilDialog(
            initial = if (running) focusEndsAt else defaultUntil(now),
            onConfirm = { at -> if (strict && !running) confirmStrictAt = at else vm.blockUntil(at, strict) },
            onDismiss = { picking = false },
        )
    }
}

/** Two hours from now, on the next full hour. */
private fun defaultUntil(now: Long): Long = ((now + 2 * 3_600_000L) / 3_600_000L + 1) * 3_600_000L

@Composable
private fun BlockUntilDialog(initial: Long, onConfirm: (Long) -> Unit, onDismiss: () -> Unit) {
    var at by remember { mutableLongStateOf(initial) }
    val now = TrustedClock.now()
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        confirmButton = {
            TextButton(enabled = at > now, onClick = { onConfirm(at); onDismiss() }) { Text("Block") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Block until") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DateTimeRow("Blocking ends", at, { at = it }, minDate = TrustedClock.today())
                Text(
                    if (at > now) "Blocked until ${dateTimeLabel(at, now, ZoneId.systemDefault(), is24Hour)}"
                    else "Pick a time in the future",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (at > now) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        },
    )
}
