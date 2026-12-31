package com.warden.blocker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warden.blocker.data.BlockType
import com.warden.blocker.usage.AppsHelper
import com.warden.blocker.usage.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Apps are saved as soon as they're tapped, so [onBack] (arrow, "Done" or system back) loses nothing. */
@Composable
fun AppPickerScreen(vm: WardenViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val fixed by vm.fixedBlocklist.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    val blockedPackages = items.filter { it.type == BlockType.APP }.map { it.value }.toSet()
    var query by remember { mutableStateOf("") }
    var always by rememberSaveable { mutableStateOf(false) }

    val apps by produceState<List<InstalledApp>?>(initialValue = null) {
        value = withContext(Dispatchers.Default) { AppsHelper.launchableApps(context) }
    }

    Column(Modifier.fillMaxSize()) {
        SubScreenTopBar("Add apps", onBack = onBack, showDone = true)
        val gutter = pageGutter()
        Column(Modifier.fillMaxSize().padding(start = gutter, end = gutter, bottom = gutter)) {
            IntroText("Tap an app to block it. New apps start in mindful-pause mode — tune it in Blocklist.")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                label = { Text("Search apps") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            // Counts for the apps tapped from now on; each one can be changed later in Blocklist.
            if (fixed) SupportingText("New apps follow the always-on blocklist.")
            else WhenBlockedChoice(always, BlockType.APP, { always = it })
            Spacer(Modifier.height(12.dp))

            val list = apps
            if (list == null) {
                Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                }
            } else {
                val filtered = list.filter { it.label.contains(query, ignoreCase = true) }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(filtered, key = { it.packageName }) { app ->
                        val added = app.packageName in blockedPackages
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = !added) { vm.addApp(app.packageName, app.label, always && !fixed) }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIcon(app.packageName, modifier = Modifier.size(40.dp).padding(end = 12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.label, style = MaterialTheme.typography.bodyLarge)
                                SupportingText(app.packageName, maxLines = 1)
                            }
                            if (added) {
                                // Drawn when tapped; already blocked apps just show it.
                                val addedOnEnter = remember { added }
                                AnimatedCheck(true, Modifier.semantics { contentDescription = "Added" }, animateIn = !addedOnEnter)
                            }
                        }
                    }
                }
            }
        }
    }
}
