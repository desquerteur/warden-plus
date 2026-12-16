package com.warden.blocker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.warden.blocker.data.BlockType

/**
 * "Only when switched on" or "Always blocked" for one entry ([com.warden.blocker.block.AlwaysBlock]),
 * with one line saying what that means. Used in the entry's editor and when adding apps and websites.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WhenBlockedChoice(always: Boolean, type: BlockType, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !always, onClick = { onChange(false) }, label = { Text("Only when switched on") })
            FilterChip(selected = always, onClick = { onChange(true) }, label = { Text("Always blocked") })
        }
        SupportingText(whenBlockedHint(always, type))
    }
}

internal fun whenBlockedHint(always: Boolean, type: BlockType): String = when {
    !always -> "Follows the main switch and your schedules."
    type == BlockType.WEBSITE ->
        "Stays blocked when blocking is off and outside schedules. Warden+'s website filter (VPN) keeps running for it."
    else -> "Stays blocked when blocking is off and outside schedules."
}
