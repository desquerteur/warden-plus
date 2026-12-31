package com.warden.blocker.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warden.blocker.ui.wizard.WizardStore
import com.warden.blocker.data.ListBackup
import com.warden.blocker.data.ListTransfer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ListTransferCard(vm: WardenViewModel, restoring: Boolean = false) {
    val context = LocalContext.current
    val transfer = remember(context) { ListTransfer(context) }
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<ListBackup?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun runAction(error: String, action: suspend () -> String) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                message = action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = error
            } finally {
                busy = false
            }
        }
    }

    val export = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) runAction("Could not verify the export. Keep the original data.") {
            withContext(Dispatchers.IO) {
                val backup = transfer.snapshot()
                val bytes = backup.encode()
                checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                val saved = checkNotNull(resolver.openInputStream(uri)).use { ListBackup.decode(it) }
                check(bytes.contentEquals(saved.encode()))
                "Verified ${saved.items.size} entries and ${saved.schedules.size} schedules."
            }
        }
    }
    val import = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runAction("Cannot read this Warden+ backup. No changes made.") {
            preview = withContext(Dispatchers.IO) {
                checkNotNull(resolver.openInputStream(uri)).use { ListBackup.decode(it) }
            }
            ""
        }
    }

    val available by remember(context) { WizardStore(context).canRestore }.collectAsStateWithLifecycle(false)
    if (restoring && !available && !busy && message.isEmpty()) return
    SectionCard("Blocklist backup") {
        if (!restoring) {
            SupportingText("Saves manual entries, schedules, list timing, related domains, DNS-over-HTTPS and notification settings. The JSON file is not encrypted. Keep it private.")
            OutlinedButton(enabled = !busy, onClick = { export.launch("warden-list.json") }) { Text("Export backup") }
        } else if (available) {
            SupportingText("Restore manual entries, schedules and blocking preferences before setup. Other lists, permissions, PIN and protection settings are not included.")
            OutlinedButton(enabled = !busy, onClick = { import.launch(arrayOf("application/json")) }) { Text("Import backup") }
        }
        if (busy) SupportingText("Working…")
        if (message.isNotEmpty()) SupportingText(message)
    }

    preview?.let { backup ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("Restore this backup?") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item {
                        Text("${backup.items.size} entries, ${backup.schedules.size} schedules. " +
                            "Always block this list: ${if (backup.fixed) "on" else "off"}. " +
                            "Always-blocked entries may take effect immediately. The main switch stays off.")
                    }
                    items(backup.items) { SupportingText(it.value + if (!it.enabled) " · disabled" else if (it.alwaysBlocked || backup.fixed) " · always" else "") }
                    items(backup.schedules) { SupportingText(it.name) }
                }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    preview = null
                    runAction("Restore failed. Stay on this screen and retry with the same file. Critical apps cannot be imported.") {
                        withContext(Dispatchers.IO + NonCancellable) {
                            transfer.restore(backup)
                            vm.onListRestored()
                        }
                        "Restored. Check your rules, then grant permissions in Setup wizard."
                    }
                }) { Text("Restore") }
            },
        )
    }
}
