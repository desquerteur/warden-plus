package com.warden.blocker.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.warden.blocker.block.BlockProtection
import com.warden.blocker.block.PendingChange
import com.warden.blocker.block.ProtectedChange
import com.warden.blocker.block.RelatedDomains
import com.warden.blocker.block.ProtectionMode
import com.warden.blocker.block.ProtectionSettings
import com.warden.blocker.data.BlockType
import com.warden.blocker.data.BlockedItem
import com.warden.blocker.data.DomainInput
import com.warden.blocker.data.InterceptMode
import com.warden.blocker.data.Schedule
import com.warden.blocker.feature.FeatureCatalog
import com.warden.blocker.hosts.HostsSource
import com.warden.blocker.security.PinHasher
import com.warden.blocker.security.PinResult
import com.warden.blocker.system.FocusEndWorker
import com.warden.blocker.system.LockInRequest
import com.warden.blocker.time.TrustedClock
import com.warden.blocker.vpn.VpnController
import com.warden.blocker.vpn.WardenVpnService
import com.warden.blocker.wardenContainer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class WardenViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app.wardenContainer
    private val protectionGuard = container.protection

    val items: StateFlow<List<BlockedItem>> =
        container.repository.items.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val schedules: StateFlow<List<Schedule>> =
        container.repository.schedules.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Imported hosts lists, for the count on Home. */
    val hostsLists: StateFlow<List<HostsSource>> = container.hostsLists.sources

    init {
        viewModelScope.launch { container.hostsLists.ensureLoaded() }
        // Catch up on "Delay" changes that fell due while the app was closed.
        viewModelScope.launch { protectionGuard.processDue() }
    }

    val masterEnabled: StateFlow<Boolean> =
        container.settings.masterEnabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val accessibilityUsed: StateFlow<Boolean> =
        container.settings.accessibilityUsed.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val fixedBlocklist: StateFlow<Boolean> =
        container.settings.fixedBlocklist.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setFixedBlocklist(value: Boolean) = viewModelScope.launch {
        if (value) protectionGuard.tighten("The blocklist will stay active even when blocking is off") {
            container.settings.setFixedBlocklist(true)
            askForFilterIfNeeded()
        } else {
            protectionGuard.request(ProtectedChange.SettingOff(ProtectedChange.Setting.FIXED_BLOCKLIST))
        }
    }

    val alwaysOn: StateFlow<Boolean> =
        container.settings.alwaysOn.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setAlwaysOn(value: Boolean) = viewModelScope.launch {
        if (value) protectionGuard.tighten("“Always on” will be switched on") { container.settings.setAlwaysOn(true) }
        else protectionGuard.request(ProtectedChange.SettingOff(ProtectedChange.Setting.ALWAYS_ON))
    }

    val blockDoh: StateFlow<Boolean> =
        container.settings.blockDoh.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setBlockDoh(value: Boolean) = viewModelScope.launch {
        if (value) protectionGuard.tighten("“Block DNS-over-HTTPS” will be switched on") { container.settings.setBlockDoh(true) }
        else protectionGuard.request(ProtectedChange.SettingOff(ProtectedChange.Setting.BLOCK_DOH))
    }

    val blockNotifications: StateFlow<Boolean> =
        container.settings.blockNotifications.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setBlockNotifications(value: Boolean) = viewModelScope.launch {
        if (value) protectionGuard.tighten("“Block notifications” will be switched on") { container.settings.setBlockNotifications(true) }
        else protectionGuard.request(ProtectedChange.SettingOff(ProtectedChange.Setting.BLOCK_NOTIFICATIONS))
    }
    val hasPin: StateFlow<Boolean> =
        container.settings.hasPin.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val currentStreak: StateFlow<Int> =
        container.settings.currentStreak.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val longestStreak: StateFlow<Int> =
        container.settings.longestStreak.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val focusSessionsDone: StateFlow<Int> =
        container.settings.focusSessionsDone.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val enabledFeatureKeys: StateFlow<Set<String>> =
        container.settings.enabledFeatureKeys.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val focusEndsAt: StateFlow<Long> =
        container.settings.focusEndsAt.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val focusStrict: StateFlow<Boolean> =
        container.settings.focusStrict.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // --- Block protection ---
    val protection: StateFlow<ProtectionSettings> =
        container.settings.protection.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ProtectionSettings())
    val pendingChanges: StateFlow<List<PendingChange>> =
        container.settings.pendingChanges.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val protectionOffEvents: StateFlow<List<Long>> =
        container.settings.protectionOffEvents.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** A weakening waiting for the PIN (shown as a PIN dialog by the main screen). */
    val pinRequest: StateFlow<ProtectedChange?> = protectionGuard.pinRequest

    fun confirmPinRequest() = viewModelScope.launch { protectionGuard.confirmPinRequest() }
    fun cancelPinRequest() = protectionGuard.cancelPinRequest()
    fun cancelPending(id: Long) = viewModelScope.launch { protectionGuard.cancelPending(id) }

    /** Something stricter that a running lock makes irreversible (asked by the main screen, #5). */
    val lockInRequest: StateFlow<LockInRequest?> = protectionGuard.lockInRequest

    fun confirmLockIn() = viewModelScope.launch { protectionGuard.confirmLockIn() }
    fun cancelLockIn() = protectionGuard.cancelLockIn()

    /** "15:40" or "Fri 18:00". */
    fun whenText(at: Long): String = protectionGuard.whenText(at)

    /** Tightening applies at once; weakening goes through Block protection itself. */
    fun setProtection(new: ProtectionSettings) = viewModelScope.launch { changeProtection(new) }

    private suspend fun changeProtection(new: ProtectionSettings) {
        val now = TrustedClock.now()
        val capped = new.copy(lockedUntil = new.lockedUntil.coerceAtMost(BlockProtection.maxLockedUntil(now)))
        if (BlockProtection.protectionChangeLoosens(container.settings.protection.first(), capped, now)) {
            protectionGuard.request(ProtectedChange.SetProtection(capped))
        } else if (BlockProtection.effectiveMode(capped, now) == ProtectionMode.LOCKED) {
            container.settings.setProtection(capped) // the Protection page already asked "This can't be undone"
        } else if (BlockProtection.protectionChangeLoosens(capped, container.settings.protection.first(), now)) {
            protectionGuard.tighten("Block protection will be stricter") { container.settings.setProtection(capped) }
        }
    }

    /** Sets a first PIN (only called when there is none), then switches to PIN mode. */
    fun setPinAndProtection(pin: String, new: ProtectionSettings) = viewModelScope.launch {
        val salt = PinHasher.newSalt()
        val hash = PinHasher.hash(pin, salt)
        protectionGuard.tighten("Your PIN will be set and protect your blocks") {
            container.settings.setPin(hash, salt)
            val old = container.settings.protection.first()
            if (!BlockProtection.protectionChangeLoosens(old, new, TrustedClock.now())) container.settings.setProtection(new)
            else protectionGuard.request(ProtectedChange.SetProtection(new))
        }
    }

    /** Begin a focus session that forces blocking on for [minutes]; the activity then starts the filter. */
    fun startFocus(minutes: Int, strict: Boolean) = viewModelScope.launch {
        suspend fun start() {
            container.settings.startFocus(TrustedClock.now() + minutes * 60_000L, strict)
            FocusEndWorker.schedule(getApplication(), minutes * 60_000L)
            _filterConsentNeeded.emit(Unit)
        }
        // A strict session has just been confirmed on its card ("This can't be undone").
        if (strict) start() else protectionGuard.tighten("A focus session of $minutes min will start") { start() }
    }

    private val _enableBlocking = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Switching blocking on was decided: the activity asks for the VPN permission and does it. */
    val enableBlocking: SharedFlow<Unit> = _enableBlocking.asSharedFlow()

    fun turnOnBlocking() = viewModelScope.launch {
        if (container.settings.masterEnabled.first()) _enableBlocking.emit(Unit) // "Try again": nothing gets stricter
        else protectionGuard.tighten("Blocking will be switched on") { _enableBlocking.emit(Unit) }
    }

    /** Ending early is a weakening (a strict session can't be ended at all). */
    fun cancelFocus() = viewModelScope.launch { protectionGuard.request(ProtectedChange.EndFocus) }

    /** Switching blocking off; on goes through the VPN consent in MainActivity. */
    fun turnOffBlocking() = viewModelScope.launch { protectionGuard.request(ProtectedChange.TurnOffBlocking) }

    fun setFeatureEnabled(key: String, enabled: Boolean) = viewModelScope.launch {
        val label = FeatureCatalog.ALL.find { it.key == key }?.label ?: key
        if (enabled) protectionGuard.tighten("$label will be blocked") { container.settings.setFeatureEnabled(key, true) }
        else protectionGuard.request(ProtectedChange.DisableFeedBlock(key, label))
    }

    /** Record a protected day for the focus streak, once per open while blocking is on. */
    fun onAppOpened() = viewModelScope.launch {
        if (container.settings.masterEnabled.first()) container.settings.recordActiveDay()
    }

    private val _justAdded = MutableStateFlow<Long?>(null)

    /** Id of the item the user just added (or typed in again), so Blocklist can scroll to it and
     *  highlight it — the list is sorted by name, so a new entry may land off-screen. */
    val justAdded: StateFlow<Long?> = _justAdded.asStateFlow()

    fun consumeJustAdded(id: Long) { _justAdded.compareAndSet(id, null) }

    private val _filterConsentNeeded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * A focus session started, or an "Always blocked" website was saved without Android's VPN
     * permission: the activity asks for it if needed and starts the filter.
     */
    val filterConsentNeeded: SharedFlow<Unit> = _filterConsentNeeded.asSharedFlow()

    fun onListRestored() = viewModelScope.launch { askForFilterIfNeeded() }

    private suspend fun askForFilterIfNeeded(item: BlockedItem? = null) {
        if (WardenVpnService.running) return
        // Only fixing the list should prompt for other entries whose consent was declined.
        if (!container.repository.needsFilterConsentFor(item)) return
        val app = getApplication<Application>()
        // Another VPN (e.g. Tailscale) runs: taking its place is up to the user, Home offers it.
        if (VpnController.consentIntent(app) != null && !VpnController.otherVpnActive(app)) _filterConsentNeeded.tryEmit(Unit)
    }

    /**
     * Returns false (and adds nothing) when [domain] isn't a usable website name. [always]: "Always
     * blocked"; for a site that is already listed that only ever makes it stricter.
     */
    fun addWebsite(domain: String, always: Boolean = false): Boolean {
        val clean = DomainInput.normalize(domain) ?: return false
        viewModelScope.launch {
            // Typing a site that is already listed points at the existing entry instead of
            // adding a second copy.
            val existing = container.repository.websiteItem(clean)
            val item = existing?.copy(alwaysBlocked = existing.alwaysBlocked || always)
                ?: BlockedItem(
                    type = BlockType.WEBSITE, value = clean, label = clean, createdAt = TrustedClock.now(), alwaysBlocked = always,
                )
            if (item == existing) { _justAdded.value = existing.id; return@launch }
            protectionGuard.tighten("$clean will be " + if (always) "always blocked" else "blocked") {
                if (existing != null) container.repository.updateItem(item)
                _justAdded.value = existing?.id ?: container.repository.addItem(item)
                askForFilterIfNeeded(item)
            }
        }
        return true
    }

    /** New apps default to a mindful PAUSE (ScreenZen-style), not a hard block. */
    fun addApp(packageName: String, label: String, always: Boolean = false) = viewModelScope.launch {
        if (container.repository.findApp(packageName) != null) return@launch
        protectionGuard.tighten("$label will be " + if (always) "always blocked" else "blocked") {
            _justAdded.value = container.repository.addItem(
                BlockedItem(
                    type = BlockType.APP,
                    value = packageName,
                    label = label,
                    createdAt = TrustedClock.now(),
                    interceptMode = InterceptMode.PAUSE,
                    alwaysBlocked = always,
                ),
            )
        }
    }

    /** Website entries whose image / video domains are not blocked ([RelatedDomains]). */
    val relatedOff: StateFlow<Set<String>> =
        container.settings.relatedOff.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    /** Blocking the related domains again is immediate; leaving them out is a loosening. */
    fun setRelatedBlocked(item: BlockedItem, blocked: Boolean) = viewModelScope.launch {
        val domain = RelatedDomains.normalize(item.value)
        if (blocked) protectionGuard.tighten("Pictures and videos of ${item.label} will be blocked") { container.settings.setRelatedOff(domain, false) }
        else protectionGuard.request(ProtectedChange.RelatedOff(domain, item.label))
    }

    fun toggleItem(item: BlockedItem) = saveItem(item.copy(enabled = !item.enabled))

    /** Persist edits from the per-item config editor (and the on/off switch). */
    fun saveItem(item: BlockedItem) = viewModelScope.launch {
        val old = container.repository.item(item.id) ?: return@launch
        if (BlockProtection.itemEditLoosens(old, item)) {
            protectionGuard.request(ProtectedChange.UpdateItem(item, disables = old.enabled && !item.enabled))
        } else {
            suspend fun save() {
                container.repository.updateItem(item)
                if (item.type == BlockType.WEBSITE) askForFilterIfNeeded(item)
            }
            // Stricter = the way back would be a loosening; a new pause text alone is neither.
            if (!BlockProtection.itemEditLoosens(item, old)) save()
            else protectionGuard.tighten(
                "${item.label} will be " + when {
                    !old.enabled -> "blocked"
                    item.alwaysBlocked && !old.alwaysBlocked -> "always blocked"
                    else -> "blocked more strictly"
                },
            ) { save() }
        }
    }

    fun removeItem(item: BlockedItem) = viewModelScope.launch {
        protectionGuard.request(ProtectedChange.RemoveItem(item.id, item.label))
    }

    /** Adds a new schedule or saves an edited (or switched on/off) one. */
    fun addSchedule(schedule: Schedule) = viewModelScope.launch {
        val old = if (schedule.id == 0L) null else schedules.value.find { it.id == schedule.id }
        if (old != null && BlockProtection.scheduleEditLoosens(old, schedule)) {
            protectionGuard.request(ProtectedChange.UpdateSchedule(schedule, disables = old.enabled && !schedule.enabled))
        } else if (old == null || BlockProtection.scheduleEditLoosens(schedule, old)) {
            protectionGuard.tighten("Schedule “${schedule.name}” will " + if (old == null) "be added" else "block more") {
                container.repository.addSchedule(schedule)
            }
        } else {
            container.repository.addSchedule(schedule)
        }
    }

    fun removeSchedule(schedule: Schedule) = viewModelScope.launch {
        protectionGuard.request(ProtectedChange.RemoveSchedule(schedule.id, schedule.name))
    }

    fun setMasterEnabled(enabled: Boolean) = viewModelScope.launch { container.settings.setMasterEnabled(enabled) }

    fun disableUninstallProtection() = viewModelScope.launch {
        protectionGuard.request(ProtectedChange.DisableUninstallProtection)
    }

    // --- PIN ---
    /** A first PIN applies at once; changing an existing one is protected. */
    fun setPin(pin: String) = viewModelScope.launch {
        val salt = PinHasher.newSalt()
        val hash = PinHasher.hash(pin, salt)
        if (container.settings.hasPin.first()) protectionGuard.request(ProtectedChange.ChangePin(hash, salt))
        else protectionGuard.tighten("Your PIN will be set") { container.settings.setPin(hash, salt) }
    }

    /** PIN mode goes with it (see ProtectionGuard.apply). */
    fun clearPin() = viewModelScope.launch { protectionGuard.request(ProtectedChange.RemovePin) }

    /** Verifies [pin], enforcing a compounding lockout after repeated failures. */
    suspend fun verifyPin(pin: String): PinResult {
        val now = TrustedClock.now()
        val lockUntil = container.settings.pinLockUntil()
        if (lockUntil > now) return PinResult.Locked(((lockUntil - now) / 1000).toInt() + 1)

        val (hash, salt) = container.settings.pinCredentials() ?: return PinResult.Wrong
        return if (PinHasher.verify(pin, salt, hash)) {
            container.settings.recordPinSuccess()
            protectionGuard.pinVerified()
            PinResult.Ok
        } else {
            val newLock = container.settings.recordPinFailure()
            if (newLock > now) PinResult.Locked(((newLock - now) / 1000).toInt() + 1) else PinResult.Wrong
        }
    }
}
