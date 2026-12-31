package com.warden.blocker.system

import android.content.Context
import android.text.format.DateFormat
import android.widget.Toast
import com.warden.blocker.AppContainer
import com.warden.blocker.allow.AllowEdit
import com.warden.blocker.allow.AllowPolicy
import com.warden.blocker.block.BlockProtection
import com.warden.blocker.block.Loosening
import com.warden.blocker.block.PendingChange
import com.warden.blocker.block.ProtectedChange
import com.warden.blocker.block.ProtectionMode
import com.warden.blocker.block.ProtectionSettings
import com.warden.blocker.block.ProtectionState
import com.warden.blocker.block.Verdict
import com.warden.blocker.data.Schedule
import com.warden.blocker.gray.GrayMode
import com.warden.blocker.gray.GrayModePrefs
import com.warden.blocker.guard.SettingsGuardStore
import com.warden.blocker.owner.OwnerPrefs
import com.warden.blocker.owner.OwnerSync
import com.warden.blocker.time.TrustedClock
import com.warden.blocker.ui.whenLabel
import com.warden.blocker.vpn.VpnController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Something stricter that can't be taken back before [lock] ends, waiting for the user's "Continue".
 * [what] is a full sentence without the full stop ("example.com will be blocked").
 */
class LockInRequest(val what: String, val lock: Verdict.Locked, internal val apply: suspend () -> Unit)

/**
 * The one gate every weakening goes through ([request]): it asks [BlockProtection] and then
 * applies the change, asks for the PIN, queues it ("Delay") or refuses it ("Locked"), with a
 * short message saying which. Queued changes are applied by [PendingChangesWorker].
 */
class ProtectionGuard(private val context: Context, private val c: AppContainer) {

    private val _pinRequest = MutableStateFlow<ProtectedChange?>(null)

    /** A change waiting for the PIN; the app's main screen shows the PIN dialog for it. */
    val pinRequest: StateFlow<ProtectedChange?> = _pinRequest.asStateFlow()

    private val _lockInRequest = MutableStateFlow<LockInRequest?>(null)

    /** A tightening a running lock would make irreversible; the main screen asks before it happens (#5). */
    val lockInRequest: StateFlow<LockInRequest?> = _lockInRequest.asStateFlow()

    /** After the PIN was entered, further weakenings pass without asking again for a short while. */
    @Volatile private var pinGraceUntil = 0L
    private val pendingLock = Mutex()

    suspend fun state(): ProtectionState = ProtectionState(
        protection = c.settings.protection.first(),
        hasPin = c.settings.hasPin.first(),
        focusEndsAt = c.settings.focusEndsAt.first(),
        focusStrict = c.settings.focusStrict.first(),
    )

    suspend fun verdict(kind: Loosening): Verdict = BlockProtection.check(kind, state(), TrustedClock.now())

    /**
     * Applies [change] if Block protection allows it now. With [canAskPin] false (the Quick
     * Settings tile) a PIN verdict is only returned, so the caller can open the app instead.
     */
    suspend fun request(change: ProtectedChange, canAskPin: Boolean = true): Verdict {
        val now = TrustedClock.now()
        val verdict = BlockProtection.check(change.kind, state(), now)
        when (verdict) {
            Verdict.Allow -> apply(change)
            Verdict.NeedsPin -> when {
                now < pinGraceUntil -> { apply(change); return Verdict.Allow }
                canAskPin -> _pinRequest.value = change
            }
            is Verdict.Delayed -> {
                val at = enqueue(change, verdict.at)
                // Short: Android cuts toasts off after two lines.
                toast("${change.describe()} at ${whenText(at)} – cancel on Home.")
            }
            is Verdict.Locked -> toast(lockedMessage(verdict))
        }
        return verdict
    }

    /**
     * The gate for everything that makes blocking *stricter*: runs [apply] at once, or — while a lock
     * runs — asks first, because it could not be undone until the lock ends. [apply] may run later,
     * after the screen was recreated, so it must not hold on to an activity.
     */
    suspend fun tighten(what: String, apply: suspend () -> Unit) {
        val lock = BlockProtection.lockNow(state(), TrustedClock.now())
        if (lock == null) apply() else _lockInRequest.value = LockInRequest(what, lock, apply)
    }

    suspend fun confirmLockIn() {
        val request = _lockInRequest.value ?: return
        _lockInRequest.value = null
        request.apply()
    }

    fun cancelLockIn() { _lockInRequest.value = null }

    /** "Allow only" and categories: weaker goes through [request], stricter through [tighten]. */
    suspend fun changeAllow(edit: AllowEdit) {
        val locked = BlockProtection.lockNow(state(), TrustedClock.now()) != null
        var loosens = false
        var tightens = false
        // Decided inside the update, so nothing changed in between can turn a loosening into a "tightening".
        c.allowStore.update { current ->
            val updated = edit.applyTo(current)
            loosens = AllowPolicy.loosenings(current, updated).isNotEmpty()
            tightens = AllowPolicy.loosenings(updated, current).isNotEmpty()
            if (loosens || (tightens && locked)) current else updated
        }
        when {
            loosens -> request(ProtectedChange.LoosenAllow(edit))
            tightens && locked -> tighten(edit.describe()) { c.allowStore.update(edit::applyTo) }
        }
    }

    /** Call after any correct PIN entry (unlocking Settings counts too). */
    fun pinVerified() { pinGraceUntil = TrustedClock.now() + PIN_GRACE_MS }

    /** The PIN dialog for [pinRequest] was answered correctly. */
    suspend fun confirmPinRequest() {
        val change = _pinRequest.value ?: return
        _pinRequest.value = null
        pinVerified()
        apply(change)
    }

    fun cancelPinRequest() { _pinRequest.value = null }

    fun lockedMessage(v: Verdict.Locked): String =
        if (v.byFocus) "Strict focus session – ends at ${whenText(v.until)}"
        else "Block protection: locked until ${whenText(v.until)}"

    /** "15:40" today, otherwise "Fri 18:00" (12/24 h as set on the phone). */
    fun whenText(at: Long): String = whenLabel(
        TrustedClock.calendar().apply { timeInMillis = at }, TrustedClock.calendar(), DateFormat.is24HourFormat(context),
    )

    // --- "Delay" queue ---

    private suspend fun enqueue(change: ProtectedChange, at: Long): Long = pendingLock.withLock {
        // Tapping "remove" twice doesn't queue it twice (nor push its time back).
        var dueAt = at
        val list = c.settings.updatePendingChanges { list ->
            val same = list.find { it.change == change }
            if (same != null) { dueAt = same.dueAt; list } else list + PendingChange(System.nanoTime(), at, change)
        }
        PendingChangesWorker.schedule(context, list.minOf { it.dueAt })
        dueAt
    }

    suspend fun cancelPending(id: Long) = pendingLock.withLock {
        val list = c.settings.updatePendingChanges { list -> list.filterNot { it.id == id } }
        PendingChangesWorker.reschedule(context, list.minOfOrNull { it.dueAt })
    }

    /**
     * Applies every queued change that is due (from the worker, and when the app opens). One
     * that a lock now forbids waits until the lock ends.
     */
    suspend fun processDue() = pendingLock.withLock {
        val now = TrustedClock.now()
        val state = state()
        val ready = mutableListOf<ProtectedChange>()
        val list = c.settings.updatePendingChanges { list ->
            list.mapNotNull { p ->
                if (p.dueAt > now) return@mapNotNull p
                when (val v = BlockProtection.check(p.change.kind, state, now)) {
                    is Verdict.Locked -> p.copy(dueAt = v.until)
                    else -> { ready += p.change; null }
                }
            }
        }
        ready.forEach { runCatching { apply(it) } }
        PendingChangesWorker.reschedule(context, list.minOfOrNull { it.dueAt })
    }

    /** Carries out [change] right away — only after [request] or the queue allowed it. */
    suspend fun apply(change: ProtectedChange) {
        val s = c.settings
        when (change) {
            ProtectedChange.TurnOffBlocking -> {
                s.setMasterEnabled(false)
                stopFilterIfUnneeded()
            }
            ProtectedChange.EndFocus -> {
                s.clearFocus()
                FocusEndWorker.cancel(context)
                stopFilterIfUnneeded()
            }
            is ProtectedChange.RemoveItem -> c.repository.item(change.itemId)?.let { c.repository.removeItem(it) }
            is ProtectedChange.UpdateItem -> if (c.repository.item(change.item.id) != null) c.repository.updateItem(change.item)
            is ProtectedChange.RemoveSchedule ->
                c.repository.removeSchedule(Schedule(id = change.scheduleId, name = "", daysMask = 0, startMinute = 0, endMinute = 0))
            is ProtectedChange.UpdateSchedule -> c.repository.addSchedule(change.schedule)
            is ProtectedChange.DisableHostsList -> c.hostsLists.setEnabled(change.listId, false)
            is ProtectedChange.RemoveHostsList -> c.hostsLists.delete(change.listId)
            is ProtectedChange.DisableFeedBlock -> s.setFeatureEnabled(change.featureKey, false)
            is ProtectedChange.SettingOff -> when (change.setting) {
                ProtectedChange.Setting.FIXED_BLOCKLIST -> s.setFixedBlocklist(false)
                ProtectedChange.Setting.ALWAYS_ON -> s.setAlwaysOn(false)
                ProtectedChange.Setting.BLOCK_DOH -> s.setBlockDoh(false)
                ProtectedChange.Setting.BLOCK_NOTIFICATIONS -> s.setBlockNotifications(false)
                ProtectedChange.Setting.SETTINGS_GUARD -> SettingsGuardStore.get(context).setEnabled(false)
                ProtectedChange.Setting.GUARD_DATE_TIME -> SettingsGuardStore.get(context).setWatchDateTime(false)
                ProtectedChange.Setting.BROWSER_MODE -> s.setBrowserMode(false)
                ProtectedChange.Setting.GUARD_LOCK -> SettingsGuardStore.get(context).setLockMode(false)
            }
            is ProtectedChange.LoosenAllow -> c.allowStore.update(change.edit::applyTo)
            is ProtectedChange.ShortenBlockUntil -> {
                val now = TrustedClock.now()
                // Only while that block still runs; queued in "Delay", it may have ended (or been replaced) by now.
                val endsAt = s.focusEndsAt.first()
                if (endsAt > now && change.endsAt < endsAt) {
                    if (change.endsAt <= now) apply(ProtectedChange.EndFocus)
                    else {
                        s.startFocus(change.endsAt, s.focusStrict.first())
                        FocusEndWorker.schedule(context, change.endsAt - now)
                    }
                }
            }
            is ProtectedChange.SetListSpan -> c.hostsLists.setActiveSpan(change.listId, change.from, change.until)
            is ProtectedChange.OwnerPolicyOff -> {
                val prefs = OwnerPrefs.get(context)
                prefs.setPolicies(prefs.policies.value - change.policy)
                OwnerSync.syncNow(context)
            }
            is ProtectedChange.RelatedOff -> s.setRelatedOff(change.domain, true)
            ProtectedChange.ConfirmOwnerExit -> OwnerPrefs.get(context).setExitReadyAt(TrustedClock.now())
            is ProtectedChange.SetGrayMode -> {
                GrayModePrefs.get(context).setConfig(change.config)
                GrayMode.syncAndPlan(context)
            }
            is ProtectedChange.SetProtection -> s.setProtection(change.settings)
            ProtectedChange.DisableUninstallProtection -> AdminManager.disable(context)
            is ProtectedChange.ChangePin -> s.setPin(change.hash, change.salt)
            ProtectedChange.RemovePin -> {
                s.clearPin()
                // PIN mode means nothing without a PIN.
                val p = s.protection.first()
                if (p.mode == ProtectionMode.PIN) s.setProtection(ProtectionSettings(ProtectionMode.OFF, p.delayMinutes, 0L))
            }
        }
    }

    /** "Always blocked" websites keep the filter running; it lets everything else through by itself. */
    private suspend fun stopFilterIfUnneeded() {
        if (!c.blockEngine.filterShouldRun()) VpnController.stop(context)
    }

    private suspend fun toast(text: String) = withContext(Dispatchers.Main) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val PIN_GRACE_MS = 2 * 60_000L
    }
}
