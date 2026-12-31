package com.warden.blocker.block

import com.warden.blocker.data.AccessGrant
import com.warden.blocker.data.BlockDao
import com.warden.blocker.data.BlockRepository
import com.warden.blocker.data.BlockType
import com.warden.blocker.data.BlockedItem
import com.warden.blocker.data.InterceptMode
import com.warden.blocker.data.Schedule
import com.warden.blocker.hosts.AnyMatcher
import com.warden.blocker.hosts.DomainMatcher
import com.warden.blocker.allow.AllowOnlyDomainMatcher
import com.warden.blocker.ui.alwaysBlockedSummary
import com.warden.blocker.ui.itemSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Only when switched on" vs "Always blocked" per entry. */
class AlwaysBlockTest {

    private val now = 1_700_000_000_000L
    private val hour = 3_600_000L

    private fun site(value: String = "x.com", always: Boolean = true, enabled: Boolean = true, from: Long? = null, until: Long? = null) =
        BlockedItem(
            id = value.hashCode().toLong(), type = BlockType.WEBSITE, value = value, label = value, enabled = enabled,
            activeFrom = from, activeUntil = until, alwaysBlocked = always,
        )

    private fun app(pkg: String, always: Boolean, mode: InterceptMode = InterceptMode.BLOCK, enabled: Boolean = true) =
        BlockedItem(
            id = pkg.hashCode().toLong(), type = BlockType.APP, value = pkg, label = pkg, enabled = enabled,
            interceptMode = mode, alwaysBlocked = always,
        )

    // --- The rule itself ---

    @Test fun newAndOldEntriesFollowTheSwitch() {
        val item = BlockedItem(type = BlockType.APP, value = "a", label = "A")
        assertFalse(item.alwaysBlocked)
        assertTrue(AlwaysBlock.blocksNow(item, active = true, now))
        assertFalse(AlwaysBlock.blocksNow(item, active = false, now))
    }

    @Test fun alwaysIgnoresTheSwitchButNotTheEntrysOwnLimits() {
        assertTrue(AlwaysBlock.blocksNow(site(), active = false, now))
        assertTrue(AlwaysBlock.blocksNow(site(), active = true, now))
        assertFalse(AlwaysBlock.blocksNow(site(enabled = false), active = false, now))
        assertFalse(AlwaysBlock.blocksNow(site(until = now), active = false, now))
        assertFalse(AlwaysBlock.blocksNow(site(from = now + hour), active = false, now))
        assertTrue(AlwaysBlock.blocksNow(site(from = now - hour, until = now + hour), active = false, now))
    }

    @Test fun onlyAlwaysBlockedWebsitesKeepTheFilterRunning() {
        assertTrue(AlwaysBlock.needsFilter(listOf(site()), now))
        assertTrue("starts later: the running filter's clock enforces it", AlwaysBlock.needsFilter(listOf(site(from = now + hour)), now))
        assertFalse(AlwaysBlock.needsFilter(emptyList(), now))
        assertFalse(AlwaysBlock.needsFilter(listOf(site(always = false), site(enabled = false), site(until = now)), now))
        assertFalse("apps are blocked by accessibility", AlwaysBlock.needsFilter(listOf(app("a", always = true)), now))
        assertTrue(BlockStateClock.filterShouldRun(masterEnabled = false, focusEndsAt = 0L, nowMillis = now, alwaysSites = true))
        assertFalse(BlockStateClock.filterShouldRun(masterEnabled = false, focusEndsAt = 0L, nowMillis = now, alwaysSites = false))
    }

    // --- Apps: AccessController over a fake database ---

    private fun decide(
        active: Boolean, pkg: String, vararg items: BlockedItem,
        gate: suspend (String, BlockedItem?) -> AccessDecision? = { _, _ -> null },
    ): AccessDecision = runBlocking {
        AccessController(BlockRepository(FakeDao(items.toList())), { active }, { 0L }, gate).decideForPackage(pkg)
    }

    @Test fun withTheSwitchOffOnlyAlwaysBlockedAppsAreStopped() {
        val always = app("always", always = true)
        val normal = app("normal", always = false)
        assertEquals(AccessDecision.HardBlock(always), decide(active = false, "always", always, normal))
        assertEquals(AccessDecision.Allow, decide(active = false, "normal", always, normal))
        assertEquals(AccessDecision.Allow, decide(active = false, "other", always, normal))
        assertEquals(AccessDecision.HardBlock(always), decide(active = true, "always", always, normal))
        assertEquals(AccessDecision.HardBlock(normal), decide(active = true, "normal", always, normal))
    }

    @Test fun anAlwaysBlockedPauseAppKeepsItsPause() {
        val item = app("a", always = true, mode = InterceptMode.PAUSE)
        assertEquals(AccessDecision.Pause(item), decide(active = false, "a", item))
    }

    @Test fun aSwitchedOffEntryIsAllowedEvenIfAlways() {
        assertEquals(AccessDecision.Allow, decide(active = false, "a", app("a", always = true, enabled = false)))
    }

    @Test fun allowOnlyAndCategoriesStillOnlyApplyWhileBlocking() {
        val wall = AccessDecision.HardBlock(app("stand-in", always = false))
        assertEquals(AccessDecision.Allow, decide(active = false, "other", gate = { _, _ -> wall }))
        assertEquals(wall, decide(active = true, "other", gate = { _, _ -> wall }))
    }

    @Test fun fixingAndUnfixingNeverRewritesIndividualModes() = runBlocking {
        val fixed = MutableStateFlow(false)
        val hard = app("hard", false)
        val pause = app("pause", false, InterceptMode.PAUSE).copy(dailyLimitMinutes = 10)
        val permanent = app("permanent", true)
        val rows = mutableListOf(hard, permanent, app("disabled", false, enabled = false))
        val repo = BlockRepository(FakeDao(rows), fixed)
        var used = 0L
        val access = AccessController(repo, { false }, { used })
        assertEquals(AccessDecision.Allow, access.decideForPackage("hard"))
        fixed.value = true
        rows.add(pause)
        assertEquals(AccessDecision.HardBlock(hard), access.decideForPackage("hard"))
        assertEquals(AccessDecision.Allow, access.decideForPackage("disabled"))
        assertEquals(AccessDecision.Allow, access.decideForPackage("other"))
        assertEquals(AccessDecision.Pause(pause), access.decideForPackage("pause"))
        used = 10L
        assertEquals(AccessDecision.LimitReached(pause, LimitReason.TIME), access.decideForPackage("pause"))
        fixed.value = false
        assertEquals(AccessDecision.Allow, access.decideForPackage("hard"))
        assertEquals(AccessDecision.Allow, access.decideForPackage("pause"))
        assertEquals(AccessDecision.HardBlock(permanent), access.decideForPackage("permanent"))
    }

    @Test fun consentForANewSiteDoesNotDependOnAnotherAlwaysBlockedSite() = runBlocking {
        val a = site("a.com")
        val b = site("b.com", always = false)
        val fixed = MutableStateFlow(false)
        val repo = BlockRepository(FakeDao(listOf(a, b)), fixed)
        assertTrue(repo.needsFilterConsentFor(a, now))
        assertFalse(repo.needsFilterConsentFor(b, now))
        fixed.value = true
        assertTrue(repo.needsFilterConsentFor(null, now))
        assertTrue(repo.needsFilterConsentFor(b, now))
        assertFalse(repo.needsFilterConsentFor(b.copy(enabled = false), now))
    }

    @Test fun fixedListKeepsTheFilterReadyButRespectsWebsiteWindows() = runBlocking {
        val fixed = MutableStateFlow(true)
        val timed = site("later.com", always = false, from = now + 1, until = now + hour)
        val repo = BlockRepository(FakeDao(listOf(timed, site(enabled = false))), fixed)
        assertTrue(repo.alwaysSitesNeedFilter(now))
        assertTrue(repo.enabledDomains(now, active = false).isEmpty())
        assertEquals(listOf("later.com"), repo.enabledDomains(now + 1, active = false))
        assertEquals(listOf(timed.id), repo.timedItemsInEffect(now + 1, active = false))
        assertFalse(repo.alwaysSitesNeedFilter(now + hour))
        assertTrue(repo.timedItemsInEffect(now + hour, active = false).isEmpty())
        fixed.value = false
        assertFalse(repo.alwaysSitesNeedFilter(now))
        assertTrue(repo.enabledDomains(now + 1, active = false).isEmpty())
        assertEquals(listOf("later.com"), repo.enabledDomains(now + 1, active = true))
    }

    @Test fun turningOffTheFixedListSurvivesTheProtectionQueue() {
        val change = ProtectedChange.SettingOff(ProtectedChange.Setting.FIXED_BLOCKLIST)
        assertEquals(Loosening.SETTING_OFF, change.kind)
        assertEquals(change, ProtectedChange.fromJson(JSONObject(change.toJson().toString())))
        assertEquals("Website · hard block · always", itemSummary(site(always = false), fixed = true))
    }

    // --- Websites ---

    @Test fun withTheSwitchOffOnlyAlwaysBlockedDomainsCount() = runBlocking {
        val repo = BlockRepository(FakeDao(listOf(site("always.com"), site("normal.com", always = false), site("over.com", until = now - 1))))
        assertEquals(listOf("always.com"), repo.enabledDomains(now, active = false))
        assertEquals(listOf("always.com", "normal.com"), repo.enabledDomains(now, active = true))
        assertTrue(repo.alwaysSitesNeedFilter(now))
    }

    @Test fun theListIsRebuiltWhenAnAlwaysBlockedSpanEnds() = runBlocking {
        val timed = site("a.com", until = now + hour)
        val repo = BlockRepository(FakeDao(listOf(timed, site("b.com", always = false, until = now + hour))))
        assertEquals(listOf(timed.id), repo.timedItemsInEffect(now, active = false))
        assertEquals(emptyList<Long>(), repo.timedItemsInEffect(now + hour, active = false))
        assertEquals(2, repo.timedItemsInEffect(now).size)
    }

    @Test fun alwaysBlockedWinsOverTheWebsiteAllowList() {
        val matcher = AnyMatcher(AllowOnlyDomainMatcher(listOf("wikipedia.org", "x.com")), DomainMatcher(listOf("x.com")))
        assertFalse(matcher.isEmpty)
        assertFalse(matcher.isBlocked("en.wikipedia.org"))
        assertTrue(matcher.isBlocked("m.x.com"))
        assertTrue(matcher.isBlocked("example.com"))
    }

    // --- Block protection ---

    @Test fun goingBackToOnlyWhenSwitchedOnIsALoosening() {
        val always = app("a", always = true)
        assertTrue(BlockProtection.itemEditLoosens(always, always.copy(alwaysBlocked = false)))
        assertTrue(
            "even when the entry gets stricter otherwise",
            BlockProtection.itemEditLoosens(always.copy(interceptMode = InterceptMode.PAUSE), always.copy(alwaysBlocked = false)),
        )
        assertFalse(BlockProtection.itemEditLoosens(always.copy(alwaysBlocked = false), always))
        assertFalse(BlockProtection.itemEditLoosens(always, always))
    }

    @Test fun theChoiceSurvivesTheDelayQueue() {
        for (always in listOf(true, false)) {
            val change = ProtectedChange.UpdateItem(site(always = always), disables = false)
            assertEquals(change, ProtectedChange.fromJson(change.toJson()))
        }
        // Queued by a version before 0.5.0: no such field yet.
        val old = JSONObject(ProtectedChange.UpdateItem(site(always = false), disables = false).toJson().toString())
        old.getJSONObject("item").remove("always")
        assertFalse((ProtectedChange.fromJson(old) as ProtectedChange.UpdateItem).item.alwaysBlocked)
    }

    // --- What the user reads ---

    @Test fun labels() {
        assertEquals("Still blocked: 1 entry set to “Always blocked”", alwaysBlockedSummary(1))
        assertEquals("Still blocked: 3 entries set to “Always blocked”", alwaysBlockedSummary(3))
        assertEquals("Website · hard block · always", itemSummary(site()))
        assertEquals("Website · hard block", itemSummary(site(always = false)))
        assertEquals("App · pause 15s · always", itemSummary(app("a", always = true, mode = InterceptMode.PAUSE)))
    }

    private class FakeDao(private val rows: List<BlockedItem>) : BlockDao {
        override suspend fun isEmptyForRestore() = rows.isEmpty()
        override fun observeItems(): Flow<List<BlockedItem>> = flowOf(rows)
        override suspend fun enabledItemsOfType(type: BlockType) = rows.filter { it.type == type && it.enabled }
        override suspend fun enabledTimedItems() = rows.filter { it.enabled && (it.activeFrom != null || it.activeUntil != null) }
        override suspend fun itemByValue(type: BlockType, value: String) = rows.find { it.type == type && it.value == value }
        override suspend fun itemById(id: Long) = rows.find { it.id == id }
        override suspend fun upsertItem(item: BlockedItem) = error("read only")
        override suspend fun updateItem(item: BlockedItem) = error("read only")
        override suspend fun deleteItem(item: BlockedItem) = error("read only")
        override fun observeSchedules(): Flow<List<Schedule>> = flowOf(emptyList())
        override suspend fun enabledSchedules(): List<Schedule> = emptyList()
        override suspend fun upsertSchedule(schedule: Schedule) = error("read only")
        override suspend fun deleteSchedule(schedule: Schedule) = error("read only")
        override suspend fun insertGrant(grant: AccessGrant) = error("read only")
        override suspend fun activeGrant(itemId: Long, now: Long): AccessGrant? = null
        override suspend fun grantCountSince(itemId: Long, sinceMillis: Long) = 0
        override suspend fun lastGrantAt(itemId: Long): Long? = null
        override suspend fun pruneGrantsBefore(beforeMillis: Long) = Unit
    }
}
