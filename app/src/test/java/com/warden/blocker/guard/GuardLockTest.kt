package com.warden.blocker.guard

import com.warden.blocker.block.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardLockTest {

    private val now = 1_000_000_000L
    private val day = GuardLock.MAX_EXIT_WAIT_MS

    @Test fun closesOnlyWithGuardAndLockOn() {
        assertTrue(GuardLock.shouldClose(guardOn = true, lockOn = true, exitReadyAt = 0L, now = now, keyguardLocked = false))
        assertFalse(GuardLock.shouldClose(guardOn = true, lockOn = false, exitReadyAt = 0L, now = now, keyguardLocked = false))
        assertFalse(GuardLock.shouldClose(guardOn = false, lockOn = true, exitReadyAt = 0L, now = now, keyguardLocked = false))
    }

    @Test fun neverClosesWhileLocked() {
        assertFalse(GuardLock.shouldClose(true, true, 0L, now, keyguardLocked = true))
    }

    @Test fun pendingExitStillCloses_dueExitDoesNot() {
        assertTrue(GuardLock.shouldClose(true, true, now + 1, now, false))
        assertFalse(GuardLock.shouldClose(true, true, now, now, false))
        assertFalse(GuardLock.shouldClose(true, true, now - 1, now, false))
    }

    @Test fun exitWaitFollowsProtectionButNeverPast24h() {
        assertEquals(0L, GuardLock.exitWaitMillis(Verdict.Allow, now))
        assertEquals(day, GuardLock.exitWaitMillis(Verdict.NeedsPin, now))
        assertEquals(3_600_000L, GuardLock.exitWaitMillis(Verdict.Delayed(now + 3_600_000L), now))
        assertEquals(day, GuardLock.exitWaitMillis(Verdict.Locked(now + 30 * day, byFocus = false), now))
        assertEquals(day, GuardLock.exitWaitMillis(Verdict.Locked(now + 5 * day, byFocus = true), now))
    }

    @Test fun clockSetBackDoesNotStretchTheWait() {
        val requested = GuardLock.exitReadyAt(now, day)
        val setBack = now - 10 * day
        assertEquals(setBack + day, GuardLock.normalizedExitReadyAt(requested, setBack))
        assertFalse(GuardLock.exitDue(requested, setBack))
        assertTrue(GuardLock.exitDue(requested, now + day))
    }

    @Test fun noRequestIsNeverDue() {
        assertFalse(GuardLock.exitDue(0L, now))
    }
}
