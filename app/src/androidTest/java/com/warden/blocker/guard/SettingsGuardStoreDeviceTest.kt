package com.warden.blocker.guard

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Lock mode recovery cases of SettingsGuardStoreRecoveryTest, on the device's own
 * DataStore storage: PreferenceDataStoreFactory with produceFile, the same java.io FileStorage
 * and temp-file rename the app's preferencesDataStore delegate uses. The JVM tests can't cover
 * that rename on a Windows host.
 */
@RunWith(AndroidJUnit4::class)
class SettingsGuardStoreDeviceTest {

    private val now = 1_000_000_000L
    private lateinit var dir: File
    private val file get() = File(dir, "warden_settings_guard.preferences_pb")

    @Before fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        dir = File(ctx.cacheDir, "guard-store-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    /** One "process": a new store on the same file, shut down completely afterwards. */
    private fun <T> process(block: suspend (SettingsGuardStore) -> T): T = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val ds = PreferenceDataStoreFactory.create(
            corruptionHandler = guardCorruptionHandler(),
            scope = scope,
            produceFile = { file },
        )
        try { block(SettingsGuardStore(ds)) } finally { scope.coroutineContext[Job]!!.cancelAndJoin() }
    }

    private fun lockedWithPendingExit(exitAt: Long) = process {
        it.setEnabled(true)
        it.setLockMode(true)
        it.setLockExitReadyAt(exitAt)
    }

    @Test fun repeatedSavesReplaceTheFile_andSurviveARestart() {
        lockedWithPendingExit(now + 1)
        // Several saves in a row: each one renames its temp file over an existing file.
        for (i in 2..5) process { it.setLockExitReadyAt(now + i) }
        assertEquals(GuardLockState(guardOn = true, lockOn = true, exitReadyAt = now + 5), process { it.lockState.first() })
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test fun dueExitEndsLock_andStaysEndedAfterRestart() {
        lockedWithPendingExit(now - 1)
        assertTrue(process { it.applyLockExitIfDue(now) })
        assertEquals(GuardLockState(guardOn = true, lockOn = false, exitReadyAt = 0L), process { it.lockState.first() })
    }

    @Test fun garbageFile_startsOverWarnOnly_andCanBeWrittenAgain() {
        lockedWithPendingExit(now + 1)
        file.writeBytes(ByteArray(64) { 0xFF.toByte() })
        assertEquals(GuardLockState.OFF, process { it.lockState.first() })
        process { it.setEnabled(true) }
        assertTrue(process { it.lockState.first().guardOn })
    }

    @Test fun emptyFile_isWarnOnly() {
        lockedWithPendingExit(now + 1)
        file.writeBytes(ByteArray(0))
        assertEquals(GuardLockState.OFF, process { it.lockState.first() })
    }

    @Test fun leftoverTempFile_keepsTheLastCompleteState_andIsReplacedByTheNextSave() {
        lockedWithPendingExit(now + 1)
        File(file.path + ".tmp").writeBytes(ByteArray(10) { 0x7F })
        assertEquals(GuardLockState(guardOn = true, lockOn = true, exitReadyAt = now + 1), process { it.lockState.first() })
        process { it.setLockExitReadyAt(now + 2) }
        assertEquals(now + 2, process { it.lockState.first().exitReadyAt })
    }
}
