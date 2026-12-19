package com.warden.blocker.guard

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.warden.blocker.R
import com.warden.blocker.accessibility.A11yNode
import com.warden.blocker.time.TrustedClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * "Settings guard" inside the accessibility service — the service only calls [start],
 * [onEvent] and [stop]. Mode "Warn only": when a page that could switch Warden+ off is opened
 * ([SettingsPageDetector]), the user gets a short hint and it is counted. The page itself is
 * left alone. With the opt-in "Lock mode" ([GuardLock]) the page is closed instead (Back, then
 * Home if it is still there). Only this running service closes pages: when Warden+ is stopped or
 * crashes, nothing is closed. Changes of the clock are watched by [com.warden.blocker.time.TrustedClock].
 *
 * Cheap for everything else: events from packages that aren't watched return at once.
 */
class SettingsGuardHook(private val service: AccessibilityService) {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val handler = Handler(Looper.getMainLooper())
    private val store = SettingsGuardStore.get(service)
    private val detector = SettingsPageDetector(selfIdentity(service))
    private val throttle = GuardThrottle()

    @Volatile private var enabled = false
    @Volatile private var watchDateTime = false
    // One snapshot of guard, Lock mode and way out (see [GuardLockState]); OFF until the first read.
    @Volatile private var lock = GuardLockState.OFF

    // Main thread only: the activity / dialog class of the last window change, per package.
    private var stateClass: String? = null
    private var stateClassPkg: String? = null
    private var pendingPkg: String? = null
    private val scan = Runnable { pendingPkg?.let { pkg -> pendingPkg = null; launchScan(pkg, classFor(pkg)) } }

    fun start() {
        scope.launch {
            store.enabled.distinctUntilChanged().collect { on ->
                enabled = on
                if (on) GuardAlerts.showStatus(service) else GuardAlerts.hideStatus(service)
            }
        }
        scope.launch { store.watchDateTime.collect { watchDateTime = it } }
        scope.launch { store.lockState.collect { lock = it } }
    }

    fun onEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (!SettingsPageDetector.isWatchedPackage(pkg)) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            stateClassPkg = pkg
            stateClass = event.className?.toString()
        }
        if (!enabled) return
        // Pages fill in over a few events; look once they've settled a little.
        pendingPkg = pkg
        handler.removeCallbacks(scan)
        handler.postDelayed(scan, SCAN_DELAY_MS)
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        GuardAlerts.hideStatus(service) // only shown while the guard is really working
        scope.cancel()
    }

    private fun classFor(pkg: String): String? = if (stateClassPkg == pkg) stateClass else null

    private fun launchScan(pkg: String, className: String?, attempt: Int = 0, settleRetries: Int = SETTLE_RETRIES) {
        scope.launch {
            val screen = snapshot(pkg, className)
            val target = screen?.let { detector.detect(it, watchDateTime) }
            if (target == null) {
                // A page that is still loading (cold start of Settings) can go quiet before its
                // text is there: in Lock mode look again for a few seconds.
                if (lock.lockOn && attempt == 0 && settleRetries > 0) {
                    handler.postDelayed({ launchScan(pkg, classFor(pkg) ?: className, 0, settleRetries - 1) }, SETTLE_MS)
                }
                return@launch
            }
            var s = lock
            if (s.lockOn && GuardLock.exitDue(s.exitReadyAt, TrustedClock.now())) {
                if (runCatching { store.applyLockExitIfDue(TrustedClock.now()) }.getOrDefault(false)) {
                    s = s.copy(lockOn = false, exitReadyAt = 0L)
                    lock = s
                    handler.post { toast("Settings guard: Lock mode has ended – warn only again.") }
                }
            }
            if (GuardLock.shouldClose(enabled && s.guardOn, s.lockOn, s.exitReadyAt, TrustedClock.now(), keyguardLocked())) {
                close(pkg, className, target, attempt)
                return@launch
            }
            if (attempt > 0) return@launch // a re-check after closing found nothing to close any more
            val now = SystemClock.elapsedRealtime()
            if (!throttle.shouldWarn(target, now)) return@launch
            runCatching { store.recordWarned(target, System.currentTimeMillis()) }
            handler.post { toast("Settings guard: ${target.label} can switch Warden+ off.") }
        }
    }

    /**
     * Lock mode: leave the page with Back; if it is still there a moment later (split screen, a
     * page that ignores Back), go Home. Then look again, so a page that comes straight back
     * (recent apps, a search in Settings) is closed again.
     */
    private suspend fun close(pkg: String, className: String?, target: GuardTarget, attempt: Int) {
        val action = if (attempt == 0) AccessibilityService.GLOBAL_ACTION_BACK else AccessibilityService.GLOBAL_ACTION_HOME
        handler.post { runCatching { service.performGlobalAction(action) } }
        if (attempt == 0) {
            runCatching { store.recordClosed() }
            if (throttle.shouldWarn(target, SystemClock.elapsedRealtime())) {
                handler.post { toast("Settings guard (Lock mode) closed: ${target.label}.") }
            }
        }
        if (attempt < MAX_CLOSE_ATTEMPTS) {
            handler.postDelayed({ launchScan(pkg, classFor(pkg) ?: className, attempt + 1) }, RECHECK_MS)
        }
    }

    private fun keyguardLocked(): Boolean = runCatching {
        service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    }.getOrDefault(false)

    private fun toast(text: String) {
        runCatching { Toast.makeText(service, text, Toast.LENGTH_LONG).show() }
    }

    /** The window [pkg] shows in right now (app window or dialog), or null. */
    private fun snapshot(pkg: String, className: String?): ScreenSnapshot? = runCatching {
        val window = service.windows.firstOrNull { w ->
            w.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && w.root?.packageName?.toString() == pkg
        }
        val root = window?.root ?: service.rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg }
            ?: return@runCatching null
        ScreenSnapshot.fromTree(pkg, className, window?.title?.toString(), A11yNode(root))
    }.getOrNull()

    private companion object {
        const val SCAN_DELAY_MS = 250L
        const val RECHECK_MS = 600L
        const val MAX_CLOSE_ATTEMPTS = 3
        const val SETTLE_MS = 800L
        const val SETTLE_RETRIES = 5

        fun selfIdentity(context: Context) = SelfIdentity(
            packageName = context.packageName,
            appLabel = context.getString(R.string.app_name),
            serviceLabel = context.getString(R.string.accessibility_label),
            serviceDescription = context.getString(R.string.accessibility_description),
            adminDescription = context.getString(R.string.device_admin_description),
        )
    }
}
