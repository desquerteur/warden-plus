package com.warden.blocker.data

import com.warden.blocker.block.AlwaysBlock
import com.warden.blocker.block.TimeWindows
import com.warden.blocker.time.TrustedClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

/** Single access point for blocklist + schedule + grant persistence. */
class BlockRepository(private val dao: BlockDao, private val fixed: Flow<Boolean> = flowOf(false)) {

    /** Read the list policy at decision time, without changing the saved entry. */
    suspend fun alwaysApplies(item: BlockedItem): Boolean = item.alwaysBlocked || fixed.first()

    val items: Flow<List<BlockedItem>> = dao.observeItems()
    val schedules: Flow<List<Schedule>> = dao.observeSchedules()

    /**
     * Domains to block right now: enabled, and inside their "from … / until …" span if set. With
     * [active] false (main switch off, outside schedules) only the "Always blocked" ones.
     */
    suspend fun enabledDomains(now: Long = TrustedClock.now(), active: Boolean = true): List<String> {
        val listFixed = !active && fixed.first()
        return dao.enabledItemsOfType(BlockType.WEBSITE)
            .filter { AlwaysBlock.blocksNow(it, active, now, listFixed) }
            .map { it.value.lowercase().removePrefix("www.") }
    }

    /** Whether an "Always blocked" website needs the filter running, see [AlwaysBlock.needsFilter]. */
    suspend fun alwaysSitesNeedFilter(now: Long = TrustedClock.now()): Boolean =
        AlwaysBlock.needsFilter(dao.enabledItemsOfType(BlockType.WEBSITE), now, fixed.first())

    /** Saving a site must not repeat a declined VPN prompt for another site. */
    suspend fun needsFilterConsentFor(item: BlockedItem?, now: Long = TrustedClock.now()): Boolean =
        if (item == null) alwaysSitesNeedFilter(now)
        else AlwaysBlock.needsFilter(listOf(item), now, fixed.first())

    suspend fun enabledApps(): List<BlockedItem> = dao.enabledItemsOfType(BlockType.APP)

    /**
     * The blocklist entry for [packageName] if it blocks at [now] — null outside its
     * "from … / until …" span, so blocking decisions let the app through. Use [findApp] to
     * look an entry up regardless of time.
     */
    suspend fun appItem(packageName: String, now: Long = TrustedClock.now()): BlockedItem? =
        dao.itemByValue(BlockType.APP, packageName)?.takeIf { TimeWindows.inEffect(it, now) }

    suspend fun findApp(packageName: String): BlockedItem? = dao.itemByValue(BlockType.APP, packageName)

    /**
     * Ids of the enabled entries with a time limit that block at [now]. Changes exactly when
     * such an entry starts or stops blocking, so the VPN knows to rebuild its list. [active] as
     * in [enabledDomains].
     */
    suspend fun timedItemsInEffect(now: Long, active: Boolean = true): List<Long> {
        val listFixed = !active && fixed.first()
        return dao.enabledTimedItems().filter { AlwaysBlock.blocksNow(it, active, now, listFixed) }.map { it.id }
    }

    suspend fun websiteItem(domain: String): BlockedItem? =
        dao.itemByValue(BlockType.WEBSITE, domain)

    suspend fun item(id: Long): BlockedItem? = dao.itemById(id)

    /** Returns the new row's id. */
    suspend fun addItem(item: BlockedItem): Long = dao.upsertItem(item)
    suspend fun updateItem(item: BlockedItem) = dao.updateItem(item)
    suspend fun removeItem(item: BlockedItem) = dao.deleteItem(item)

    suspend fun enabledSchedules(): List<Schedule> = dao.enabledSchedules()
    suspend fun addSchedule(schedule: Schedule) = dao.upsertSchedule(schedule)
    suspend fun removeSchedule(schedule: Schedule) = dao.deleteSchedule(schedule)

    // --- Grants ---
    suspend fun activeGrant(itemId: Long, now: Long): AccessGrant? = dao.activeGrant(itemId, now)

    suspend fun opensToday(itemId: Long): Int = dao.grantCountSince(itemId, startOfToday())

    suspend fun lastGrantAt(itemId: Long): Long? = dao.lastGrantAt(itemId)

    suspend fun grantAccess(item: BlockedItem, durationMinutes: Int): AccessGrant {
        val now = TrustedClock.now()
        val grant = AccessGrant(
            itemId = item.id,
            packageName = item.value,
            grantedAt = now,
            expiresAt = now + durationMinutes * 60_000L,
        )
        dao.insertGrant(grant)
        dao.pruneGrantsBefore(now - 30L * 24 * 60 * 60 * 1000) // keep ~30 days
        return grant
    }

    private fun startOfToday(): Long = TrustedClock.startOfToday()
}
