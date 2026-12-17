# Real-device testing checklist

Most of Warden is verified on an emulator (see commit history), but a few things can only be
confirmed on a physical phone with real apps and a real Quick Settings panel. Work through
these once on your device.

## Setup
1. `./gradlew installDebug` with the phone connected (see [SETUP.md](SETUP.md)).
2. Grant, in-app: **Accessibility** (Settings → Accessibility → Warden), **Usage access**,
   **Notifications**, and turn blocking **On** once (accept the VPN consent dialog).

## Must-verify on hardware

### 1. In-app feed detection (highest priority — signals need tuning)
The `viewId` signals in `FeatureCatalog.kt` are best-effort guesses; real app versions may
differ. For each feed you care about:
- Enable it in **Blocklist → Block in-app feeds**.
- Open the real app and navigate to the feed (e.g. Instagram → Reels).
- ✅ Expect the "off-limits" screen. ❌ If nothing happens, the signal needs updating.

**To capture the real signals** (with the phone connected):
```bash
adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml
# open the feed first, then run the dump; grep the resource-ids:
grep -oE 'resource-id="[^"]*"' ui.xml | sort -u
```
Add the distinctive id fragment (e.g. `clips_viewer`) to that feature's `viewIdContains`.
Do this per app; expect to revisit when apps update.

### 2. Quick Settings tile
- Pull down the shade → edit (pencil) → drag the **Warden** tile into the active set.
- Tap it. ✅ Blocking toggles on/off (tile shows active/inactive).
- With a PIN set, tapping to turn **off** should open the app for the PIN — the tile must not
  bypass strict mode.
  *(Not verifiable on a headless emulator — `cmd statusbar click-tile` doesn't invoke it.)*

### 3. DNS-over-HTTPS reality check
- Block a site (e.g. `example.com`), turn blocking on, open it in **Chrome**.
- ✅ It should fail to load. ⚠️ If Chrome has "Secure DNS" (DoH) on, it may bypass the
  sinkhole — confirm whether your browser does, and note it. Mitigation (blocking known DoH
  endpoints) is on the roadmap.

### 4. Device-admin uninstall protection
- Settings → turn on **Uninstall protection**.
- Try to uninstall Warden from the launcher / system settings.
- ✅ Android should refuse until you turn protection off first.

### 5. Strict mode + PIN
- Set a PIN, enable strict mode, turn blocking on.
- ✅ Turning blocking off (app switch or tile) requires the PIN.

### 6. Reboot persistence
- With blocking on, reboot the phone.
- ✅ The DNS filter should re-arm automatically (BootReceiver).

### 7. Pop-up and split-screen windows (Galaxy Fold, issue #3)
- Block an app (e.g. Clock), then open it as a **pop-up** (Recents → app icon → *Open in pop-up view*).
- ✅ The pop-up shows "<App> is blocked" exactly over its window; the rest of the screen stays usable.
- Move it, resize it, minimise it to the bubble and restore it. ✅ Covered again each time it is visible.
- **Close window** on the cover. ✅ The pop-up closes (or Recents opens to swipe it away).
- Put the blocked app in one half of a **split screen**. ✅ Only that half is covered.
- `adb shell setprop log.tag.WardenWindows DEBUG` + `adb logcat -s WardenWindows` shows what the guard does.

### 8. Always blocked (0.5.0)
Main switch **off** for all of these.
- [ ] An app set to *Always blocked* shows the block / pause screen; an app set to *Only when switched on* opens.
- [ ] A website set to *Always blocked* doesn't load, other sites do; Home says "Still blocked: …".
- [ ] Restart the phone (power menu), don't open Warden+: both are still blocked.
- [ ] With Tailscale on and *Browser mode* on: the website gets the block screen in Samsung Internet / Chrome.

### 9. Two-minute check on the Fold (issues #9, #10)
Phone on USB with USB debugging on, then in the project folder:
`powershell -ExecutionPolicy Bypass -File scripts\fold-check.ps1`
It reads protection state, the device-owner blockers (accounts, extra users, Auto Blocker) and asks
six y/n questions (widget, cover screen, fold/unfold, pop-up, mobile data, Active apps → Stop).
It changes nothing and saves `fold-check-<date>.txt` to paste into #10.

Still open after the script, to be looked at separately:
- [ ] #10: Warden+ still running the next morning (*Never sleeping apps*) - run the script again, accessibility and VPN must still be OK.
- [ ] #10: setup wizard and Usage page on the cover screen.
- [ ] #10: dark mode on both displays (the script only notes whether it is on).
- [ ] #10: a blocked website on Wi-Fi (the script asks about mobile data only).
- [ ] #9: the whole device-owner run with real accounts, what breaks after signing back in, and the exit on the phone. Only when the owner of the phone decides to do it: [docs/DEVICE_OWNER.md](docs/DEVICE_OWNER.md).

### 10. "This can't be undone" while locked (0.5.1, issue #5)
- Protection → Locked until → 1 h → Lock.
- Add a website. ✅ "This can't be undone … locked until …" appears. Cancel adds nothing; Continue adds it.

## Report back
Note which feeds detected correctly (and paste any `resource-id`s that need adding), whether
DoH bypassed the block in your browser, and anything that didn't behave — those become the
next fixes.
