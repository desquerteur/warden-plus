package com.warden.blocker.block

import com.warden.blocker.data.BlockRepository
import com.warden.blocker.data.SettingsStore
import com.warden.blocker.hosts.AnyMatcher
import com.warden.blocker.hosts.DomainHashSet
import com.warden.blocker.hosts.DomainMatcher
import com.warden.blocker.time.TrustedClock
import kotlinx.coroutines.flow.first
import java.util.Calendar

/**
 * Answers "is blocking enforced right now?" from the master switch + schedules. The VPN
 * asks it for the [blocklist]; per-app decisions go through [AccessController].
 */
class BlockEngine(
    private val repo: BlockRepository,
    private val settings: SettingsStore,
    /** Domains from enabled imported hosts lists (see HostsListRepository), null if none. */
    private val listDomains: suspend () -> DomainHashSet? = { null },
    /** Website "Allow only" filter while it's in force (see AllowGate), else null. */
    private val allowOnlyWeb: suspend () -> DomainMatcher? = { null },
) {
    /**
     * True when blocking is enforced right now. A focus session forces it on for its
     * duration; otherwise it's the master switch AND (always-on OR an active schedule).
     * Entries set to "Always blocked" block even when this is false ([AlwaysBlock]).
     */
    suspend fun isBlockingActiveNow(now: Calendar = TrustedClock.calendar()): Boolean {
        if (settings.focusEndsAt.first() > now.timeInMillis) return true
        if (!settings.masterEnabled.first()) return false
        if (settings.alwaysOn.first()) return true
        return ScheduleEvaluator.anyActive(repo.enabledSchedules(), now)
    }

    /** See [BlockStateClock.filterShouldRun]. */
    suspend fun filterShouldRun(now: Long = TrustedClock.now()): Boolean =
        BlockStateClock.filterShouldRun(
            settings.masterEnabled.first(), settings.focusEndsAt.first(), now, repo.alwaysSitesNeedFilter(now),
        )

    /** Whether any website is blocked right now: blocking is enforced, or one is "Always blocked". */
    suspend fun blocksWebsitesNow(): Boolean =
        isBlockingActiveNow() || repo.enabledDomains(active = false).isNotEmpty()

    /**
     * Everything the VPN should sinkhole right now: manual domains, DoH hosts and lists.
     * While blocking isn't enforced, only the "Always blocked" websites (and the DoH hosts that
     * would get around them). Pass [active] when the caller has just evaluated
     * [isBlockingActiveNow] itself.
     */
    suspend fun blocklist(active: Boolean? = null): DomainMatcher {
        val now = TrustedClock.now()
        val enforced = active ?: isBlockingActiveNow()
        val allowOnly = if (enforced) allowOnlyWeb() else null
        if (!enforced || allowOnly != null) {
            // "Allow only" ignores the blocklist, except for what is always blocked.
            builtTimed = BuiltTimed(repo.timedItemsInEffect(now, active = false), null, alwaysOnly = true)
            val always = manualAndDohDomains(now, active = false)
            return when {
                always.isEmpty() -> allowOnly ?: DomainMatcher.EMPTY
                allowOnly == null -> DomainMatcher(always)
                else -> AnyMatcher(allowOnly, DomainMatcher(always))
            }
        }
        val lists = listDomains()
        builtTimed = BuiltTimed(repo.timedItemsInEffect(now), lists, alwaysOnly = false)
        return DomainMatcher(manualAndDohDomains(now), lists)
    }

    /** What time-limited content the last [blocklist] contained; [alwaysOnly]: just "Always blocked" entries. */
    private class BuiltTimed(val itemIds: List<Long>, val lists: DomainHashSet?, val alwaysOnly: Boolean)

    @Volatile private var builtTimed: BuiltTimed? = null

    /**
     * True when an entry or hosts list with a "from … / until …" span started or stopped
     * blocking since the last [blocklist] — the VPN's clock then rebuilds, like it does when a
     * schedule starts or ends. A new list set object means the active lists changed.
     */
    suspend fun timedContentChanged(now: Long = TrustedClock.now()): Boolean {
        val built = builtTimed ?: return false
        return built.itemIds != repo.timedItemsInEffect(now, active = !built.alwaysOnly) ||
            (!built.alwaysOnly && built.lists !== listDomains())
    }

    /** [active] false: the "Always blocked" sites only, and nothing at all when there are none. */
    private suspend fun manualAndDohDomains(now: Long, active: Boolean = true): List<String> {
        // Blocked sites bring their image / video domains along (issue #4), unless switched off per entry.
        val domains = RelatedDomains.expand(repo.enabledDomains(now, active), settings.relatedOff.first()).toMutableList()
        if (!active && domains.isEmpty()) return domains
        if (settings.blockDoh.first()) domains += DohHosts.ALL
        return domains
    }
}
