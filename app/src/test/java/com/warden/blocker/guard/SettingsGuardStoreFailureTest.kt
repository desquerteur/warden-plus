package com.warden.blocker.guard

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Temporary read and write errors of the Settings guard store: a read error never overwrites
 * what is stored, and a failed write leaves both the file and what readers (the screen, the
 * guard) see unchanged.
 */
class SettingsGuardStoreFailureTest {

    /** A DataStore whose next reads or writes fail, like a busy or briefly unreadable file. */
    private class FlakyStore : DataStore<Preferences> {
        val persisted = MutableStateFlow(emptyPreferences())
        var failReads = 0
        var failWrites = 0
        override val data: Flow<Preferences> = flow {
            if (failReads > 0) { failReads--; throw IOException("read failed") }
            emitAll(persisted)
        }
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            if (failWrites > 0) { failWrites--; throw IOException("write failed") }
            return transform(persisted.value).also { persisted.value = it }
        }
    }

    private val locked = GuardLockState(guardOn = true, lockOn = true, exitReadyAt = 5_000L)

    private fun lockedStore(): Pair<FlakyStore, SettingsGuardStore> {
        val ds = FlakyStore()
        val store = SettingsGuardStore(ds)
        runBlocking {
            store.setEnabled(true)
            store.setLockMode(true)
            store.setLockExitReadyAt(5_000L)
        }
        return ds to store
    }

    @Test fun readError_readersSeeWarnOnly_thenTheStoredStateAgain() = runBlocking {
        val (ds, store) = lockedStore()
        val before = ds.persisted.value
        ds.failReads = 1
        // The flow doesn't end on the error: it reads again and comes back with what is stored.
        assertEquals(listOf(GuardLockState.OFF, locked), store.lockState.take(2).toList())
        assertEquals(before, ds.persisted.value)
    }

    @Test fun writeDuringAReadError_startsFromTheStoredSettings_notFromEmpty() = runBlocking {
        val (ds, store) = lockedStore()
        ds.failReads = 1_000
        store.setLockExitReadyAt(7_000L)
        ds.failReads = 0
        assertEquals(locked.copy(exitReadyAt = 7_000L), store.lockState.first())
    }

    @Test fun failedWrite_leavesFileAndReadersUnchanged() {
        val (ds, store) = lockedStore()
        val before = ds.persisted.value
        ds.failWrites = 1
        assertThrows(IOException::class.java) { runBlocking { store.setLockMode(false) } }
        assertEquals(before, ds.persisted.value)
        assertEquals(locked, runBlocking { store.lockState.first() })
    }

    @Test fun failedExitApply_keepsLockAndRequest_andWorksOnTheNextTry() {
        val (ds, store) = lockedStore()
        ds.failWrites = 1
        assertThrows(IOException::class.java) { runBlocking { store.applyLockExitIfDue(now = 6_000L) } }
        assertEquals(locked, runBlocking { store.lockState.first() })
        assertEquals(true, runBlocking { store.applyLockExitIfDue(now = 6_000L) })
        assertEquals(locked.copy(lockOn = false, exitReadyAt = 0L), runBlocking { store.lockState.first() })
    }

    @Test fun anchorReadError_throws_insteadOfLookingLikeNoAnchor() {
        val (ds, store) = lockedStore()
        ds.failReads = 1
        assertThrows(IOException::class.java) { runBlocking { store.anchor() } }
    }

    @Test fun readRetryBacksOffAndIsCapped() {
        assertEquals(500L, readRetryDelayMs(0))
        assertEquals(1_000L, readRetryDelayMs(1))
        assertEquals(30_000L, readRetryDelayMs(6))
        assertEquals(30_000L, readRetryDelayMs(1_000))
    }
}
