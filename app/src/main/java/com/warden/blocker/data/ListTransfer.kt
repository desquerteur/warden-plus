package com.warden.blocker.data

import android.content.Context
import androidx.room.withTransaction
import com.warden.blocker.time.TrustedClock
import com.warden.blocker.util.CriticalApps
import com.warden.blocker.wardenContainer
import kotlinx.coroutines.flow.first

class ListTransfer(context: Context) {
    private val app = context.applicationContext
    private val settings = app.wardenContainer.settings
    private val repository = app.wardenContainer.repository

    suspend fun snapshot(): ListBackup {
        val items = repository.items.first()
        val sites = items.filter { it.type == BlockType.WEBSITE }.mapTo(mutableSetOf()) { it.value }
        return ListBackup(
            items, repository.schedules.first(), settings.fixedBlocklist.first(), settings.alwaysOn.first(),
            settings.blockDoh.first(), settings.blockNotifications.first(), settings.relatedOff.first().intersect(sites),
        )
    }

    /** Only for a new installation. Never merge by row ID or replace existing rules. */
    internal suspend fun restore(backup: ListBackup) {
        require(backup.items.none { it.type == BlockType.APP && CriticalApps.isCritical(app, it.value) })
        com.warden.blocker.ui.wizard.WizardStore(app).restoreAtWelcome { writeRows(backup) }
    }

    private suspend fun writeRows(backup: ListBackup) {
        val db = WardenDatabase.get(app)
        db.withTransaction {
            val dao = db.blockDao()
            check(dao.isEmptyForRestore())
            val now = TrustedClock.now()
            backup.items.forEach { dao.upsertItem(it.copy(id = 0, createdAt = now)) }
            backup.schedules.forEach { dao.upsertSchedule(it.copy(id = 0)) }
            // Last: if preferences are already configured or cannot be saved, roll back all rows.
            settings.restoreDefaultsFrom(backup)
        }
    }
}
