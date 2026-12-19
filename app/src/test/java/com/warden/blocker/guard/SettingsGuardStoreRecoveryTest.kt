package com.warden.blocker.guard

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import java.io.File
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Lock mode state across a process restart and damaged or interrupted saves, on a real
 * DataStore file. Each [process] is a new DataStore on the same file, like a new app process.
 */
class SettingsGuardStoreRecoveryTest {

    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_000_000_000L
    private val file by lazy { File(tmp.root, "warden_settings_guard.preferences_pb") }

    /** Runs [block] with a store on [file], then shuts that "process" down completely. */
    private fun <T> process(block: suspend (SettingsGuardStore) -> T): T = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        // Okio storage: its atomic replace also works on a Windows host (java.io.File.renameTo
        // does not overwrite there); same proto format and corruption handling as on the phone.
        val ds = DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer, producePath = { file.toOkioPath() }),
            corruptionHandler = guardCorruptionHandler(),
            scope = scope,
        )
        try { block(SettingsGuardStore(ds)) } finally { scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin() }
    }

    private fun lockedWithPendingExit(exitAt: Long) = process {
        it.setEnabled(true)
        it.setLockMode(true)
        it.setLockExitReadyAt(exitAt)
    }

    @Test fun nothingStored_isWarnOnly() {
        assertEquals(GuardLockState.OFF, process { it.lockState.first() })
    }

    @Test fun lockAndPendingExitSurviveARestart() {
        lockedWithPendingExit(now + 3_600_000L)
        val s = process { it.lockState.first() }
        assertEquals(GuardLockState(guardOn = true, lockOn = true, exitReadyAt = now + 3_600_000L), s)
        assertTrue(GuardLock.shouldClose(s.guardOn, s.lockOn, s.exitReadyAt, now, keyguardLocked = false))
    }

    @Test fun exitDueDuringRestart_endsLockOnFirstLook_andStaysEnded() {
        lockedWithPendingExit(now - 1)
        val first = process { store ->
            val s = store.lockState.first()
            // Read in one snapshot: a due way out is never paired with a stale "no request".
            assertFalse(GuardLock.shouldClose(s.guardOn, s.lockOn, s.exitReadyAt, now, keyguardLocked = false))
            assertTrue(store.applyLockExitIfDue(now))
            store.lockState.first()
        }
        assertEquals(GuardLockState(guardOn = true, lockOn = false, exitReadyAt = 0L), first)
        assertEquals(first, process { it.lockState.first() })
    }

    @Test fun exitNotYetDue_isKeptAcrossRestart() {
        lockedWithPendingExit(now + 1)
        assertFalse(process { it.applyLockExitIfDue(now) })
        assertEquals(now + 1, process { it.lockState.first().exitReadyAt })
    }

    @Test fun guardOff_clearsLockForTheNextProcess() {
        lockedWithPendingExit(now + 1)
        process { it.setEnabled(false) }
        process { it.setEnabled(true) }
        assertEquals(GuardLockState(guardOn = true, lockOn = false, exitReadyAt = 0L), process { it.lockState.first() })
    }

    @Test fun lockOnAgain_dropsAStaleExitRequest() {
        lockedWithPendingExit(now + 1)
        process { it.setLockMode(false) }
        process { it.setLockMode(true) }
        assertEquals(0L, process { it.lockState.first().exitReadyAt })
    }

    @Test fun garbageFile_startsOverWarnOnly_andCanBeWrittenAgain() {
        lockedWithPendingExit(now + 1)
        file.writeBytes(ByteArray(64) { 0xFF.toByte() })
        assertEquals(GuardLockState.OFF, process { it.lockState.first() })
        process { it.setEnabled(true) }
        assertTrue(process { it.lockState.first().guardOn })
    }

    @Test fun truncatedFile_neverEndsInALock() {
        lockedWithPendingExit(now + 1)
        val full = file.readBytes()
        for (cut in 1 until full.size) {
            file.writeBytes(full.copyOf(cut))
            val s = process { it.lockState.first() }
            // Either the file still parses to a consistent prefix or it starts over; never a crash,
            // and a lock with a damaged way out ends no later than 24 h.
            if (s.lockOn && s.exitReadyAt > 0L) {
                assertTrue(GuardLock.normalizedExitReadyAt(s.exitReadyAt, now) <= now + GuardLock.MAX_EXIT_WAIT_MS)
            }
        }
    }

    @Test fun leftoverTempFileFromAnInterruptedSave_keepsTheLastCompleteState() {
        lockedWithPendingExit(now + 1)
        // DataStore writes "<name>.tmp" and renames it; a crash before the rename leaves this behind.
        File(file.path + ".tmp").writeBytes(ByteArray(10) { 0x7F })
        assertEquals(GuardLockState(guardOn = true, lockOn = true, exitReadyAt = now + 1), process { it.lockState.first() })
        process { it.setLockExitReadyAt(now + 2) }
        assertEquals(now + 2, process { it.lockState.first().exitReadyAt })
    }

    @Test fun emptyFile_isWarnOnly() {
        lockedWithPendingExit(now + 1)
        file.writeBytes(ByteArray(0))
        assertEquals(GuardLockState.OFF, process { it.lockState.first() })
    }
}
