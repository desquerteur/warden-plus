package com.warden.blocker.accessibility

import com.warden.blocker.accessibility.WindowControls.Box
import com.warden.blocker.accessibility.WindowShield.AppWindow
import com.warden.blocker.accessibility.WindowShield.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #3, third report (0.4.3, Galaxy Z Fold 4): a blocked app moved into a free pop-up window
 * floats above the full-screen block screen and above Home. The old ladder (window button, Back,
 * Home, block screen) ran out and gave up, and the pop-up stayed usable. Now the shield never
 * gives up: as long as the blocked app's pop-up / split window is on screen, its bounds are
 * [WindowShield.cover]ed by Warden+'s accessibility overlay, which lies above every app window.
 */
class WindowShieldCoverTest {

    private val launcher = "com.sec.android.app.launcher"
    private val clock = "com.sec.android.app.clockpackage"
    private val chrome = "com.android.chrome"
    private val warden = "com.warden.blocker"
    private val critical = { p: String -> p == launcher || p == warden || p == "com.android.systemui" }

    private val popupBox = Box(200, 300, 1000, 1300)
    private val movedBox = Box(700, 900, 1500, 1900)
    private val halfBox = Box(906, 0, 1812, 2176)

    private fun full(pkg: String, active: Boolean = false) =
        AppWindow(pkg, active, coversScreen = true, area = 1f, bounds = Box(0, 0, 1812, 2176))
    private fun popup(pkg: String, active: Boolean = false, box: Box = popupBox) =
        AppWindow(pkg, active, coversScreen = false, area = 0.3f, bounds = box)
    private fun half(pkg: String, active: Boolean = false) =
        AppWindow(pkg, active, coversScreen = false, area = 0.5f, bounds = halfBox)

    private fun WindowShield.at(now: Long, vararg windows: AppWindow) = assess(windows.toList(), warden, critical, now)

    private fun shield() = WindowShield(coverRecheckMs = 5_000)

    @Test fun popUpOverTheBlockScreenIsCoveredAndNeverGivenUp() {
        val shield = shield()
        shield.shield(clock, 1_000)
        // The block screen full screen, the blocked Clock as a pop-up on top of it, in use.
        val screen = arrayOf(full(warden), popup(clock, active = true))
        assertEquals(Step.Later(6_000), shield.at(1_000, *screen))
        assertEquals(listOf(popupBox), shield.cover)
        // Minutes later it is still covered: no ladder that runs out.
        for (t in 6_000L..300_000L step 5_000L) {
            shield.at(t, *screen)
            shield.shield(clock, t) // the service's re-check found it still blocked
            assertEquals(listOf(popupBox), shield.cover)
        }
    }

    @Test fun coverIsReCheckedNowAndThenSoAGrantOrSwitchingOffLetsItGo() {
        val shield = shield()
        shield.shield(clock, 1_000)
        val screen = arrayOf(full(launcher, active = true), popup(clock))
        assertEquals(Step.Later(6_000), shield.at(2_000, *screen))
        assertEquals(Step.CheckSide(clock), shield.at(6_000, *screen))
        // Asked; until the answer comes, not again.
        assertEquals(Step.Later(11_000), shield.at(6_500, *screen))
        // Blocking switched off / "Continue for 5 min": the answer is Allow.
        shield.allowed(clock, 7_000)
        assertNull(shield.shielded)
        assertEquals(emptyList<Box>(), shield.cover)
        shield.at(7_500, *screen)
        assertEquals(emptyList<Box>(), shield.cover)
    }

    @Test fun coverFollowsAMovedOrResizedPopUp() {
        val shield = shield()
        shield.shield(clock, 1_000)
        shield.at(1_000, full(launcher, active = true), popup(clock))
        assertEquals(listOf(popupBox), shield.cover)
        // Dragged and resized: the cover goes with it, at once.
        assertEquals(listOf(movedBox), shield.coverNow(listOf(full(launcher, active = true), popup(clock, box = movedBox)), critical))
        assertEquals(listOf(movedBox), shield.cover)
    }

    @Test fun minimisedPopUpDropsTheCoverAndRestoringBringsItBack() {
        val shield = shield()
        shield.shield(clock, 1_000)
        shield.at(1_000, full(launcher, active = true), popup(clock))
        // Minimised: on Samsung only a small bubble is left (below the toast / menu size).
        val bubble = AppWindow(clock, active = false, coversScreen = false, area = 0.01f, bounds = Box(1700, 500, 1800, 600))
        shield.at(2_000, full(launcher, active = true), bubble)
        assertEquals(emptyList<Box>(), shield.cover)
        assertEquals(clock, shield.shielded)
        // Restored and moved somewhere else: covered again straight away, without waiting to settle.
        assertEquals(listOf(movedBox), shield.coverNow(listOf(full(launcher, active = true), popup(clock, active = true, box = movedBox)), critical))
    }

    @Test fun splitHalfIsCoveredAndTheOtherHalfStaysUsable() {
        val shield = shield()
        shield.shield(clock, 1_000)
        shield.at(1_000, half(chrome, active = true), half(clock))
        assertEquals(listOf(halfBox), shield.cover)
    }

    @Test fun everyWindowOfTheBlockedAppIsCovered() {
        val shield = shield()
        shield.shield(clock, 1_000)
        shield.at(1_000, full(launcher, active = true), popup(clock), popup(clock, box = movedBox))
        assertEquals(listOf(popupBox, movedBox), shield.cover)
    }

    @Test fun maximizedPopUpGoesBackToTheBlockScreen() {
        val shield = shield()
        shield.shield(clock, 1_000)
        shield.at(1_000, full(warden), popup(clock, active = true))
        // Clock made full screen on top: the block screen comes back, the cover isn't needed.
        assertEquals(Step.ShowBlockScreen(clock), shield.at(2_000, full(clock, active = true)))
        assertEquals(emptyList<Box>(), shield.cover)
    }

    @Test fun closedPopUpEndsTheCover() {
        val shield = shield()
        shield.shield(clock, 1_000)
        shield.at(1_000, full(warden), popup(clock, active = true))
        assertEquals(Step.None, shield.at(1_700, full(warden, active = true)))
        assertEquals(emptyList<Box>(), shield.cover)
        assertEquals(clock, shield.shielded)
    }

    @Test fun homeScreenAndWardenAreNeverCovered() {
        val shield = shield()
        shield.shield(launcher, 1_000)
        assertEquals(Step.None, shield.at(1_000, full(chrome, active = true), popup(launcher)))
        assertNull(shield.shielded)
        assertEquals(emptyList<Box>(), shield.cover)
        // Warden+'s own pop-up (the block screen pushed aside) is not a blocked app.
        shield.at(2_000, full(launcher, active = true), popup(warden))
        assertEquals(emptyList<Box>(), shield.cover)
        assertEquals(emptyList<Box>(), shield.coverNow(listOf(popup(warden)), critical))
    }

    @Test fun pictureInPictureIsLeftAlone() {
        val shield = shield()
        shield.shield(clock, 1_000)
        val pip = AppWindow(clock, active = false, coversScreen = false, area = 0.1f, pip = true, bounds = popupBox)
        assertEquals(Step.None, shield.at(1_000, full(warden, active = true), pip))
        assertEquals(emptyList<Box>(), shield.cover)
    }

    @Test fun windowWithoutKnownBoundsIsCoveredAsTheWholeScreen() {
        val shield = shield()
        shield.shield(clock, 1_000)
        shield.at(1_000, full(launcher, active = true), AppWindow(clock, active = false, coversScreen = false, area = 0.3f))
        assertEquals(listOf(WindowShield.WHOLE_SCREEN), shield.cover)
    }

    @Test fun unfocusedPopUpOfAnAppNotYetShieldedIsCheckedThenCovered() {
        val shield = WindowShield(sideSettleMs = 0)
        assertEquals(Step.CheckSide(clock), shield.at(1_000, full(launcher, active = true), popup(clock)))
        shield.shield(clock, 1_000) // found blocked: covered from now on
        shield.at(1_100, full(launcher, active = true), popup(clock))
        assertTrue(shield.cover.isNotEmpty())
    }
}
