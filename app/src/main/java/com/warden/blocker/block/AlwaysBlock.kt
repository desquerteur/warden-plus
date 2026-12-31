package com.warden.blocker.block

import com.warden.blocker.data.BlockType
import com.warden.blocker.data.BlockedItem

/**
 * "Only when switched on" or "Always blocked" ([BlockedItem.alwaysBlocked]) — pure, so it's
 * unit-tested. "Always" leaves out the main switch and the schedules; an entry's own switch and
 * its "from … / until …" span always count.
 */
object AlwaysBlock {

    /** Whether [item] blocks at [now]; [active] is [BlockEngine.isBlockingActiveNow]. */
    fun blocksNow(item: BlockedItem, active: Boolean, now: Long, fixed: Boolean = false): Boolean =
        item.enabled && (active || fixed || item.alwaysBlocked) && TimeWindows.inEffect(item, now)

    /**
     * Whether the website filter must run for [items] even while the main switch is off: an
     * "Always blocked" website that isn't over yet. One that starts later counts too, so the
     * running filter's own clock enforces it on time.
     */
    fun needsFilter(items: List<BlockedItem>, now: Long, fixed: Boolean = false): Boolean = items.any {
        it.type == BlockType.WEBSITE && it.enabled && (fixed || it.alwaysBlocked) && (it.activeUntil == null || now < it.activeUntil)
    }
}
