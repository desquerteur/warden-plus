package com.warden.blocker.guard

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

// A file of its own, so this feature doesn't touch the main settings or the database.
// A damaged file starts over empty: guard off, warn only – it fails open, never into a lock.
private val Context.guardDataStore by preferencesDataStore(
    name = "warden_settings_guard",
    corruptionHandler = guardCorruptionHandler(),
)

/** 0.5 s, 1 s, 2 s … up to 30 s between reads after a read error. */
internal fun readRetryDelayMs(attempt: Long): Long = (500L shl attempt.coerceAtMost(6).toInt()).coerceAtMost(30_000L)

internal fun guardCorruptionHandler() = ReplaceFileCorruptionHandler<Preferences> { emptyPreferences() }

/**
 * Guard switch, Lock mode and its way out, read from one stored snapshot, so a reader never
 * sees Lock mode from one write and the way out from another.
 */
data class GuardLockState(val guardOn: Boolean, val lockOn: Boolean, val exitReadyAt: Long) {
    companion object {
        /** Before anything is read (a new process): warn only. */
        val OFF = GuardLockState(guardOn = false, lockOn = false, exitReadyAt = 0L)
    }
}

/** Last clock change Warden+ noticed, for the Settings card. */
data class ClockChangeRecord(val at: Long, val kind: ClockChangeKind, val deltaMs: Long)

/** "Settings guard": the switch (off by default), what it warned about, and the clock watch. */
class SettingsGuardStore internal constructor(private val store: DataStore<Preferences>) {

    private object Keys {
        val ENABLED = booleanPreferencesKey("guard_enabled")
        val WARNED_COUNT = intPreferencesKey("guard_warned_count")
        val LAST_WARNED_AT = longPreferencesKey("guard_last_warned_at")
        val LAST_WARNED_TARGET = stringPreferencesKey("guard_last_warned_target")
        val WATCH_DATE_TIME = booleanPreferencesKey("guard_watch_date_time")
        val LOCK_MODE = booleanPreferencesKey("guard_lock_mode")
        val LOCK_EXIT_AT = longPreferencesKey("guard_lock_exit_at")
        val CLOSED_COUNT = intPreferencesKey("guard_closed_count")
        val CLOCK_CHANGES = intPreferencesKey("clock_changes")
        val LAST_CLOCK_AT = longPreferencesKey("clock_last_at")
        val LAST_CLOCK_KIND = stringPreferencesKey("clock_last_kind")
        val LAST_CLOCK_DELTA = longPreferencesKey("clock_last_delta")
        val ANCHOR_WALL = longPreferencesKey("clock_anchor_wall")
        val ANCHOR_ELAPSED = longPreferencesKey("clock_anchor_elapsed")
        val ANCHOR_BOOT = intPreferencesKey("clock_anchor_boot")
        val ANCHOR_ZONE = stringPreferencesKey("clock_anchor_zone")
        val ANCHOR_OFFSET = intPreferencesKey("clock_anchor_offset")
        val ANCHOR_LAST_SEEN = longPreferencesKey("clock_anchor_last_seen")
    }

    // A read error counts as "nothing stored" (warn only) instead of crashing the service, and the
    // file is read again a moment later. Only readers see that: a write always starts from what
    // is really stored (DataStore re-reads it), and corruption handling only runs on a file that
    // was read but can't be parsed – a read error never replaces valid settings.
    private val data: Flow<Preferences> = store.data.retryWhen { e, attempt ->
        if (e !is IOException) return@retryWhen false
        emit(emptyPreferences())
        delay(readRetryDelayMs(attempt))
        true
    }

    val lockState: Flow<GuardLockState> = data.map { p ->
        GuardLockState(
            guardOn = p[Keys.ENABLED] ?: false,
            lockOn = p[Keys.LOCK_MODE] ?: false,
            exitReadyAt = p[Keys.LOCK_EXIT_AT] ?: 0L,
        )
    }

    val enabled: Flow<Boolean> = data.map { it[Keys.ENABLED] ?: false }

    /** Switching on is always allowed; switching off goes through Block protection first (ProtectedChange.SettingOff). */
    suspend fun setEnabled(value: Boolean) = store.edit {
        it[Keys.ENABLED] = value
        if (!value) { it[Keys.LOCK_MODE] = false; it[Keys.LOCK_EXIT_AT] = 0L } // switched on again = warn only
    }.let { }

    /** "Lock mode" (opt-in): close a watched page instead of only warning. See [GuardLock]. */
    val lockMode: Flow<Boolean> = data.map { it[Keys.LOCK_MODE] ?: false }

    /** Switching on is always allowed; off goes through Block protection, or the 24-hour way out. */
    suspend fun setLockMode(value: Boolean) = store.edit {
        it[Keys.LOCK_MODE] = value
        it[Keys.LOCK_EXIT_AT] = 0L // a new state starts without a pending way out
    }.let { }

    /** When the requested 24-hour way out switches Lock mode off (0 = not requested). */
    val lockExitReadyAt: Flow<Long> = data.map { it[Keys.LOCK_EXIT_AT] ?: 0L }

    suspend fun setLockExitReadyAt(value: Long) = store.edit { it[Keys.LOCK_EXIT_AT] = value }.let { }

    /** Switches Lock mode off when its way out is due. True if it did. */
    suspend fun applyLockExitIfDue(now: Long): Boolean {
        var applied = false
        store.edit {
            if (GuardLock.exitDue(it[Keys.LOCK_EXIT_AT] ?: 0L, now)) {
                it[Keys.LOCK_MODE] = false
                it[Keys.LOCK_EXIT_AT] = 0L
                applied = true
            }
        }
        return applied
    }

    val closedCount: Flow<Int> = data.map { it[Keys.CLOSED_COUNT] ?: 0 }

    suspend fun recordClosed() = store.edit {
        it[Keys.CLOSED_COUNT] = (it[Keys.CLOSED_COUNT] ?: 0) + 1
    }.let { }

    /** Also warn on Date & time — only if the user ticks it. */
    val watchDateTime: Flow<Boolean> = data.map { it[Keys.WATCH_DATE_TIME] ?: false }

    suspend fun setWatchDateTime(value: Boolean) = store.edit { it[Keys.WATCH_DATE_TIME] = value }.let { }

    val warnedCount: Flow<Int> = data.map { it[Keys.WARNED_COUNT] ?: 0 }

    val lastWarned: Flow<Pair<GuardTarget, Long>?> = data.map { p ->
        val at = p[Keys.LAST_WARNED_AT] ?: return@map null
        val target = p[Keys.LAST_WARNED_TARGET]?.let { n -> GuardTarget.entries.firstOrNull { it.name == n } }
            ?: return@map null
        target to at
    }

    suspend fun recordWarned(target: GuardTarget, at: Long) = store.edit {
        it[Keys.WARNED_COUNT] = (it[Keys.WARNED_COUNT] ?: 0) + 1
        it[Keys.LAST_WARNED_AT] = at
        it[Keys.LAST_WARNED_TARGET] = target.name
    }.let { }

    /** Clock or time zone changed by hand (not by network time). */
    val clockChanges: Flow<Int> = data.map { it[Keys.CLOCK_CHANGES] ?: 0 }

    val lastClockChange: Flow<ClockChangeRecord?> = data.map { p ->
        val at = p[Keys.LAST_CLOCK_AT] ?: return@map null
        val kind = p[Keys.LAST_CLOCK_KIND]?.let { n -> ClockChangeKind.entries.firstOrNull { it.name == n } }
            ?: return@map null
        ClockChangeRecord(at, kind, p[Keys.LAST_CLOCK_DELTA] ?: 0L)
    }

    suspend fun recordClockChange(change: ClockChange, at: Long) = store.edit {
        it[Keys.CLOCK_CHANGES] = (it[Keys.CLOCK_CHANGES] ?: 0) + 1
        it[Keys.LAST_CLOCK_AT] = at
        it[Keys.LAST_CLOCK_KIND] = change.kind.name
        it[Keys.LAST_CLOCK_DELTA] = change.deltaMs
    }.let { }

    // Reads the file itself: a read error throws instead of looking like "no anchor yet", which a
    // caller could answer by overwriting the stored anchor.
    suspend fun anchor(): ClockAnchor? = anchorOf(store.data.first())

    suspend fun saveAnchor(a: ClockAnchor) = store.edit {
        it[Keys.ANCHOR_WALL] = a.wallMs
        it[Keys.ANCHOR_ELAPSED] = a.elapsedMs
        it[Keys.ANCHOR_BOOT] = a.bootCount
        it[Keys.ANCHOR_ZONE] = a.zoneId
        it[Keys.ANCHOR_OFFSET] = a.zoneOffsetMs
        it[Keys.ANCHOR_LAST_SEEN] = a.lastSeenWallMs
    }.let { }

    private fun anchorOf(p: Preferences): ClockAnchor? {
        val wall = p[Keys.ANCHOR_WALL] ?: return null
        return ClockAnchor(
            wallMs = wall,
            elapsedMs = p[Keys.ANCHOR_ELAPSED] ?: return null,
            bootCount = p[Keys.ANCHOR_BOOT] ?: return null,
            zoneId = p[Keys.ANCHOR_ZONE] ?: return null,
            zoneOffsetMs = p[Keys.ANCHOR_OFFSET] ?: return null,
            lastSeenWallMs = p[Keys.ANCHOR_LAST_SEEN] ?: wall,
        )
    }

    companion object {
        @Volatile private var instance: SettingsGuardStore? = null

        fun get(context: Context): SettingsGuardStore =
            instance ?: synchronized(this) {
                instance ?: SettingsGuardStore(context.applicationContext.guardDataStore).also { instance = it }
            }
    }
}
