package com.warden.blocker.ui.times

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.warden.blocker.block.ProtectedChange
import com.warden.blocker.block.TimeWindows
import com.warden.blocker.hosts.HostsSource
import com.warden.blocker.system.FocusEndWorker
import com.warden.blocker.time.TrustedClock
import com.warden.blocker.wardenContainer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Custom times: "Block until …" and hosts-list spans. Shortening goes through Block protection
 * (PIN, a wait or a lock) like every other weakening; extending applies at once. Entries and
 * schedules are saved by the main view model, whose Block protection rules include their
 * time fields ([com.warden.blocker.block.BlockProtection.itemEditLoosens] / `scheduleEditLoosens`).
 */
class TimesViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app.wardenContainer

    /**
     * Force blocking on until [endsAt] (like a focus session with a fixed end). Moving a running
     * block's end later always works; moving it earlier is a loosening. A strict block stays
     * strict when extended. [started] fires once it is saved. While a lock runs it asks first;
     * [confirmed]: the card has just asked that itself (a strict block).
     */
    fun blockUntil(endsAt: Long, strict: Boolean, confirmed: Boolean = false) = viewModelScope.launch {
        val now = TrustedClock.now()
        if (endsAt <= now) return@launch
        val settings = container.settings
        val currentEnd = settings.focusEndsAt.first()
        val running = currentEnd > now
        if (running && endsAt < currentEnd) {
            container.protection.request(ProtectedChange.ShortenBlockUntil(endsAt))
            return@launch
        }
        if (running && endsAt == currentEnd) return@launch
        suspend fun start() {
            settings.startFocus(endsAt, strict || (running && settings.focusStrict.first()))
            FocusEndWorker.schedule(getApplication(), endsAt - TrustedClock.now())
            _started.emit(Unit)
        }
        if (confirmed) start()
        else container.protection.tighten("Blocking will stay on until ${container.protection.whenText(endsAt)}") { start() }
    }

    private val _started = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A block was started or extended: Home makes sure the VPN runs. */
    val started: SharedFlow<Unit> = _started.asSharedFlow()

    fun setListSpan(source: HostsSource, from: Long?, until: Long?) = viewModelScope.launch {
        if (TimeWindows.spanLoosens(source.activeFrom, source.activeUntil, from, until)) {
            container.protection.request(ProtectedChange.SetListSpan(source.id, source.name, from, until))
        } else if (TimeWindows.spanLoosens(from, until, source.activeFrom, source.activeUntil)) {
            container.protection.tighten("List “${source.name}” will be blocked for longer") {
                container.hostsLists.setActiveSpan(source.id, from, until)
            }
        }
    }
}
