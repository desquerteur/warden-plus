package com.warden.blocker.guard

import com.warden.blocker.block.Verdict
import com.warden.blocker.owner.EmergencyExit

/**
 * "Lock mode" of the Settings guard (opt-in): a watched page is closed instead of only warned
 * about. Pure rules, unit-tested without Android.
 *
 * Ways out that always stay open:
 * - Emergency calls: the dialer and the lock screen are never watched; nothing is closed while
 *   the device is locked ([shouldClose] with keyguardLocked).
 * - The 24-hour way out: requesting it is always possible inside Warden+ (which the guard never
 *   closes). It follows Block protection but never waits longer than 24 h ([exitWaitMillis]),
 *   then Lock mode switches itself off and the guard is back to warn only.
 * - No lockout on a crash: only the running accessibility service closes pages. When Warden+ is
 *   stopped or crashes, nothing is closed.
 */
object GuardLock {

    const val MAX_EXIT_WAIT_MS = EmergencyExit.MAX_WAIT_MS

    /** Whether a detected page is closed right now. */
    fun shouldClose(guardOn: Boolean, lockOn: Boolean, exitReadyAt: Long, now: Long, keyguardLocked: Boolean): Boolean =
        guardOn && lockOn && !keyguardLocked && !exitDue(exitReadyAt, now)

    /** A requested way out whose wait is over: Lock mode is switched off. */
    fun exitDue(exitReadyAt: Long, now: Long): Boolean =
        exitReadyAt > 0L && EmergencyExit.normalizedReadyAt(exitReadyAt, now) <= now

    /**
     * Wait for the way out, from Block protection's [verdict] on switching Lock mode off: "Delay"
     * waits its time, "Locked until" until it ends, "PIN" the full 24 h (the PIN switches it off
     * at once through the normal switch instead) — never longer than [MAX_EXIT_WAIT_MS].
     */
    fun exitWaitMillis(verdict: Verdict, now: Long): Long =
        EmergencyExit.waitMillis(verdict, now, pinBypassed = false) ?: MAX_EXIT_WAIT_MS

    fun exitReadyAt(requestedAt: Long, waitMillis: Long): Long = EmergencyExit.readyAt(requestedAt, waitMillis)

    /** A stored ready time is never more than 24 h away (the clock set back doesn't stretch it). */
    fun normalizedExitReadyAt(exitReadyAt: Long, now: Long): Long = EmergencyExit.normalizedReadyAt(exitReadyAt, now)
}
