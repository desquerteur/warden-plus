package com.warden.blocker.ui.guard

import android.text.format.DateFormat
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import com.warden.blocker.ui.CardPadding
import com.warden.blocker.ui.Motion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import com.warden.blocker.block.Loosening
import com.warden.blocker.block.ProtectedChange
import com.warden.blocker.guard.GuardLock
import com.warden.blocker.guard.SettingsGuardStore
import com.warden.blocker.time.TrustedClock
import kotlinx.coroutines.delay
import com.warden.blocker.guard.describeClockChange
import com.warden.blocker.util.PermissionsHelper
import com.warden.blocker.wardenContainer
import android.widget.Toast
import com.warden.blocker.guard.GuardLockState
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.Date

/**
 * Runs a save; if it can't be written, nothing changed on disk, so the screen (which only shows
 * what is stored) stays as it is and only says so.
 */
private suspend fun saveOrSay(context: android.content.Context, block: suspend () -> Unit) {
    try {
        block()
    } catch (e: IOException) {
        Toast.makeText(context, "Couldn't save the Settings guard – nothing was changed.", Toast.LENGTH_LONG).show()
    }
}

/**
 * Settings card for "Settings guard" (mode: warn only). Off by default; switching it on needs
 * a confirmation that says exactly what it does. Switching it off goes through Block protection.
 */
@Composable
fun SettingsGuardSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { SettingsGuardStore.get(context) }
    val scope = rememberCoroutineScope()
    val enabled by store.enabled.collectAsState(initial = false)
    val watchDateTime by store.watchDateTime.collectAsState(initial = false)
    val warned by store.warnedCount.collectAsState(initial = 0)
    val clockChanges by store.clockChanges.collectAsState(initial = 0)
    val lastClock by store.lastClockChange.collectAsState(initial = null)
    var showConfirm by remember { mutableStateOf(false) }
    var showLockConfirm by remember { mutableStateOf(false) }
    val lockMode by store.lockMode.collectAsState(initial = false)
    val accessibilityOn = remember(enabled) { PermissionsHelper.isAccessibilityEnabled(context) }

    // Switching off goes through Block protection (PIN, a wait or a lock) like every other weakening.
    fun loosen(setting: ProtectedChange.Setting) {
        scope.launch { saveOrSay(context) { context.wardenContainer.protection.request(ProtectedChange.SettingOff(setting)) } }
    }

    fun tighten(what: String, apply: suspend () -> Unit) {
        scope.launch { context.wardenContainer.protection.tighten(what) { saveOrSay(context, apply) } }
    }

    Card(modifier.fillMaxWidth()) {
        // Grows and shrinks smoothly when parts appear (switched on, update found, …).
        Column(Modifier.fillMaxWidth().animateContentSize(tween(Motion.MEDIUM)).padding(CardPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Settings guard", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (enabled && lockMode) {
                            "On (Lock mode) — a page that could switch Warden+ off is closed when it opens."
                        } else if (enabled) {
                            "On (warn only) — you get a hint when a page that could switch Warden+ off is opened."
                        } else {
                            "Off — get a hint when a system page that could switch Warden+ off is opened."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = enabled, onCheckedChange = { on ->
                    if (on) showConfirm = true else loosen(ProtectedChange.Setting.SETTINGS_GUARD)
                })
            }
            if (enabled) {
                if (!accessibilityOn) {
                    Text(
                        "Needs Warden+'s accessibility access, which is off right now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = watchDateTime, onCheckedChange = { on ->
                        if (on) tighten("“Settings guard: Also Date & time” will be switched on") { store.setWatchDateTime(true) } else loosen(ProtectedChange.Setting.GUARD_DATE_TIME)
                    })
                    Text("Also Date & time", style = MaterialTheme.typography.bodyMedium)
                }
                Text("Hints shown: $warned", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LockModeBlock(store, onTurnOn = { showLockConfirm = true }, onTurnOff = { loosen(ProtectedChange.Setting.GUARD_LOCK) })
            }
            Text(
                "Clock changed by hand: $clockChanges" + (lastClock?.let { c ->
                    " (last: ${describeClockChange(c.kind, c.deltaMs).lowercase()}, " +
                        "${DateFormat.getDateFormat(context).format(Date(c.at))})"
                } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("Turn on Settings guard?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Warden+ will show a short hint whenever one of these is opened:")
                    Text(
                        "• Warden+'s App info (Force stop, Clear storage, Uninstall, Battery)\n" +
                            "• Uninstalling Warden+\n" +
                            "• Warden+'s Accessibility page\n" +
                            "• Deactivating Warden+ as device admin\n" +
                            "• VPN settings, or another app taking over the VPN\n" +
                            "• Samsung Device care / Active apps for Warden+\n" +
                            "• Date & time — only if you tick it",
                    )
                    Text(
                        "Warn only: the page stays open and works as usual. Nothing else in Settings " +
                            "is affected — calls, Wi-Fi, Bluetooth, display and sound are never touched.",
                    )
                    Text(
                        "While it is on, a notification says so. Turn it off here at any time " +
                            "(Block protection rules apply, once set up).",
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showConfirm = false; tighten("“Settings guard” will be switched on") { store.setEnabled(true) } }) { Text("Turn on") }
            },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } },
        )
    }

    if (showLockConfirm) {
        AlertDialog(
            onDismissRequest = { showLockConfirm = false },
            title = { Text("Turn on Lock mode?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "For people who want a stronger lock: the pages listed above are closed as soon as " +
                            "they open (Back, then Home), instead of only showing a hint.",
                    )
                    Text(
                        "Always open:\n" +
                            "• Emergency calls — the phone app and the lock screen are never touched, and nothing " +
                            "is closed while the phone is locked.\n" +
                            "• The way out — here in Warden+ you can always request to end Lock mode. It follows " +
                            "your Block protection but never takes longer than 24 hours.\n" +
                            "• Only the running Warden+ closes pages. If Warden+ is stopped or crashes, nothing " +
                            "stays blocked.",
                    )
                    Text("Switching it off with the switch follows your Block protection (PIN, wait or lock).")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showLockConfirm = false
                    tighten("“Settings guard: Lock mode” will be switched on") { store.setLockMode(true) }
                }) { Text("Turn on Lock mode") }
            },
            dismissButton = { TextButton(onClick = { showLockConfirm = false }) { Text("Cancel") } },
        )
    }
}

/** Lock mode switch, its counter and the 24-hour way out (always available, see [GuardLock]). */
@Composable
private fun LockModeBlock(store: SettingsGuardStore, onTurnOn: () -> Unit, onTurnOff: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // One stored snapshot, so the switch and the way out never come from different writes.
    val lock by store.lockState.collectAsState(initial = GuardLockState.OFF)
    val lockMode = lock.lockOn
    val exitAt = lock.exitReadyAt
    val closed by store.closedCount.collectAsState(initial = 0)
    var now by remember { mutableStateOf(TrustedClock.now()) }

    // Keeps the countdown fresh and ends Lock mode when its way out is due, also without the guard.
    LaunchedEffect(lockMode, exitAt) {
        while (true) {
            now = TrustedClock.now()
            if (lockMode && exitAt > 0L) {
                val normalized = GuardLock.normalizedExitReadyAt(exitAt, now)
                val ended = try {
                    if (normalized != exitAt) store.setLockExitReadyAt(normalized)
                    store.applyLockExitIfDue(now)
                } catch (e: IOException) { false } // nothing written; the next round tries again
                if (ended) break
            }
            delay(30_000L)
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Lock mode", style = MaterialTheme.typography.bodyMedium)
            Text(
                if (lockMode) "Closes these pages. Pages closed: $closed" else "Off — warn only. Close the pages instead of warning.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = lockMode, onCheckedChange = { on -> if (on) onTurnOn() else onTurnOff() })
    }
    if (!lockMode) return
    if (exitAt > 0L && GuardLock.normalizedExitReadyAt(exitAt, now) > now) {
        val at = GuardLock.normalizedExitReadyAt(exitAt, now)
        Text(
            "Ending Lock mode requested: it switches off on " +
                "${DateFormat.getDateFormat(context).format(Date(at))} ${DateFormat.getTimeFormat(context).format(Date(at))}.",
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { scope.launch { saveOrSay(context) { store.setLockExitReadyAt(0L) } } }) { Text("Cancel the request") }
    } else {
        TextButton(onClick = {
            scope.launch {
                saveOrSay(context) {
                    val t = TrustedClock.now()
                    val verdict = context.wardenContainer.protection.verdict(Loosening.SETTING_OFF)
                    val wait = GuardLock.exitWaitMillis(verdict, t)
                    if (wait == 0L) store.setLockMode(false) else store.setLockExitReadyAt(GuardLock.exitReadyAt(t, wait))
                }
            }
        }) { Text("End Lock mode (24 hours at most)") }
    }
}
