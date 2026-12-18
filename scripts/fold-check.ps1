<#
.SYNOPSIS
    Two-minute real-phone check for Warden+ (issues #9 and #10). Reads only - changes nothing (opens the guarded pages, presses Back/Home; -Install updates Warden+ in place).

.DESCRIPTION
    Plug the phone in (USB debugging on, "Allow" tapped), then run in the project folder:
        powershell -ExecutionPolicy Bypass -File scripts\fold-check.ps1
    It prints what it can read over ADB and writes fold-check-<date>.txt next to it.
    The few things only a human can see are asked as y/n questions at the end.
    Paste the file into issue #10 (and the "Device owner" part into #9).
#>
param([string]$Serial, [string]$AdbPath, [switch]$NoQuestions, [string]$Install)

$ErrorActionPreference = 'Continue'
$pkg = 'com.warden.blocker'
$adb = if ($AdbPath) { $AdbPath } elseif (Get-Command adb -ErrorAction SilentlyContinue) { (Get-Command adb).Source } else {
    @("$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe", 'C:\platform-tools\adb.exe', "$env:USERPROFILE\Downloads\platform-tools\adb.exe") |
        Where-Object { Test-Path $_ } | Select-Object -First 1
}
if (-not $adb) { Write-Host 'adb not found: https://developer.android.com/tools/releases/platform-tools (unzip to C:\platform-tools)' -ForegroundColor Red; exit 1 }
$sel = @(); if ($Serial) { $sel = @('-s', $Serial) }
function Sh([string]$cmd) { (& $adb @sel shell $cmd 2>&1 | ForEach-Object { "$_" }) -join "`n" }

$out = New-Object System.Collections.Generic.List[string]
function Line([string]$name, [bool]$ok, [string]$detail) {
    $mark = if ($ok) { 'OK  ' } else { 'FIX ' }
    $text = "[$mark] $name - $detail"
    Write-Host $text -ForegroundColor $(if ($ok) { 'Green' } else { 'Yellow' })
    $out.Add($text)
}

$state = (& $adb @sel get-state 2>&1) -join ''
if ($state -ne 'device') { Write-Host "Phone not ready ($state): plug in, unlock, tap 'Allow USB debugging'." -ForegroundColor Red; exit 1 }

if ($Install) {
    # Update in place (-r keeps all data); a different signature fails here - never uninstall.
    $r = (& $adb @sel install -r $Install 2>&1) -join ' '
    Write-Host "Install $([IO.Path]::GetFileName($Install)): $r" -ForegroundColor $(if ($r -match 'Success') { 'Green' } else { 'Red' })
}
$model = (Sh 'getprop ro.product.model').Trim(); $sdk = (Sh 'getprop ro.build.version.sdk').Trim(); $ui = (Sh 'getprop ro.build.version.oneui').Trim()
$out.Add("Phone: $model, API $sdk, One UI $ui, $(Get-Date -Format 'yyyy-MM-dd HH:mm')")
Write-Host $out[0] -ForegroundColor Cyan

$dump = Sh "dumpsys package $pkg"
$ver = [regex]::Match($dump, 'versionName=(\S+)').Groups[1].Value
Line 'Warden+ installed' ([bool]$ver) $(if ($ver) { "version $ver" } else { 'not installed' })

$a11y = Sh 'settings get secure enabled_accessibility_services'
Line 'App blocking (accessibility)' ($a11y -match $pkg) $(if ($a11y -match $pkg) { 'on' } else { 'off - turn on in Warden+ setup' })

$vpn = Sh 'dumpsys connectivity'
$vpnOn = $vpn -match "VPN[^\n]*$pkg|$pkg[^\n]*VPN" -or (Sh 'ip addr show tun0') -notmatch 'does not exist'
Line 'Website filter (VPN) running' $vpnOn $(if ($vpnOn) { 'tun0 up' } else { 'not running - turn blocking on' })
$always = (Sh 'settings get secure always_on_vpn_app').Trim()
Line 'Always-on VPN' ($always -eq $pkg) "always_on_vpn_app=$always"

$idle = Sh 'dumpsys deviceidle whitelist'
Line 'Battery: not optimized' ($idle -match $pkg) $(if ($idle -match $pkg) { 'whitelisted' } else { 'Settings > Apps > Warden+ > Battery > Unrestricted' })
$sleep = Sh 'dumpsys sdhms'
if ($sleep -match 'never.?sleep|NeverSleep') { Line 'Samsung "Never sleeping apps"' ($sleep -match $pkg) 'read from sdhms' }

$admin = Sh 'dumpsys device_policy'
# An active admin is listed as "com.warden.blocker/.system.WardenDeviceAdminReceiver"; the bare
# package name also shows up in unrelated lists (e.g. apps subject to suspension).
$adminOn = $admin -match [regex]::Escape("$pkg/")
Line 'Uninstall protection (device admin)' $adminOn $(if ($adminOn) { 'active' } else { 'off' })
$pdns = (Sh 'settings get global private_dns_mode').Trim()
Line 'Private DNS does not bypass the filter' ($pdns -ne 'hostname') "private_dns_mode=$pdns"
$night = Sh 'cmd uimode night'
$out.Add("Dark mode: $($night.Trim())")

# --- #9: what stands between this phone and device-owner mode (read only) ---
$out.Add('')
$out.Add('Device owner (#9) - precheck, nothing is set:')
$owner = [regex]::Match($admin, 'Device Owner:[\s\S]*?(?:package|admin)=\s*(?:ComponentInfo\{)?([A-Za-z0-9_.]+)').Groups[1].Value
Line 'Device owner' ($owner -eq $pkg) $(if ($owner) { "set to $owner" } else { 'not set' })
$accounts = [regex]::Matches((Sh 'dumpsys account'), 'Account \{name=[^,]+, type=([^}]+)\}') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique
Line 'Accounts that must be removed first' ($accounts.Count -eq 0) $(if ($accounts) { $accounts -join ', ' } else { 'none' })
$users = [regex]::Matches((Sh 'pm list users'), 'UserInfo\{(\d+):([^:]+):') | ForEach-Object { "$($_.Groups[1].Value) $($_.Groups[2].Value)" }
Line 'Extra users / Secure Folder / Dual Messenger' (@($users).Count -le 1) ($users -join '; ')
$blocker = (Sh 'settings get secure auto_blocker_enabled').Trim()
if ($blocker -and $blocker -ne 'null') { Line 'Samsung Auto Blocker off (needed for setup)' ($blocker -eq '0') "auto_blocker_enabled=$blocker" }

# --- Settings guard on this phone's own pages (One UI, its language) ---
# Opens each page the guard watches, reads its texts (uiautomator) and checks them against the
# detector's phrases. If the page is gone again after a few seconds, Lock mode closed it.
# Read only: nothing is tapped except Back/Home.
$out.Add('')
$out.Add('Settings guard pages (Lock mode, One UI wording):')
function Top { $t = Sh 'dumpsys activity activities'; [regex]::Match($t, 'topResumedActivity=ActivityRecord\{\S+ \S+ ([^ }]+)').Groups[1].Value }
function Texts {
    Sh 'uiautomator dump /sdcard/wd-guard.xml' | Out-Null
    $x = Sh 'cat /sdcard/wd-guard.xml'
    Sh 'rm /sdcard/wd-guard.xml' | Out-Null
    $v = [regex]::Matches($x, '(?:text|content-desc|resource-id)="([^"]+)"') | ForEach-Object { [System.Net.WebUtility]::HtmlDecode($_.Groups[1].Value).ToLowerInvariant() }
    @($v)
}
function Has($texts, [string[]]$phrases) { foreach ($p in $phrases) { if ($texts | Where-Object { $_.Contains($p) }) { return $p } }; return $null }
$P = @{
    self    = @('warden+', $pkg)
    appInfo = @('force stop', 'beenden erzwingen', 'stopp erzwingen', 'stoppen erzwingen', 'erzwungener stopp', 'zwangsweise beenden',
                'clear storage', 'clear data', 'speicher löschen', 'daten löschen', 'uninstall', 'deinstallier')
    a11y    = @('use warden+ app blocker', 'warden+ app blocker verwenden', 'warden+ app blocker nutzen', 'warden+ app blocker-verknüpfung',
                'verknüpfung für warden+ app blocker', 'kurzbefehl für warden+ app blocker', 'warden+ uses accessibility', 'warden+ verwendet')
    vpn     = @('add vpn', 'vpn hinzufügen', 'vpn-profil hinzufügen', 'always-on vpn', 'durchgehend aktives vpn', 'immer aktives vpn',
                'immer aktiviertes vpn', 'dauerhaft aktives vpn', 'verbindungen ohne vpn blockieren')
    sleep   = @('sleeping apps', 'deep sleeping', 'schlafende apps', 'tief schlafend', 'in den standby versetzen', 'apps im standby', 'standby-apps')
    active  = @('active apps', 'aktive apps', 'fgs_manager')
}
$locked = (Sh 'dumpsys window') -match 'mDreamingLockscreen=true|isKeyguardShowing=true|mShowingLockscreen=true'
if ($locked) {
    Sh 'input keyevent KEYCODE_WAKEUP' | Out-Null
    if (-not $NoQuestions) { Read-Host 'Unlock the phone (the guard never closes anything on the lock screen), then Enter' | Out-Null }
}
$pages = @(
    @{ n = 'App info Warden+';        cmd = "am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$pkg"; need = @('self', 'appInfo') },
    @{ n = 'Accessibility: Warden+';  cmd = "am start -a android.settings.ACCESSIBILITY_DETAILS_SETTINGS --es android.intent.extra.COMPONENT_NAME $pkg/$pkg.accessibility.AppBlockAccessibilityService"; need = @('a11y') },
    @{ n = 'VPN settings';            cmd = 'am start -a android.settings.VPN_SETTINGS'; need = @('vpn') },
    @{ n = 'Uninstall dialog';        cmd = "am start -a android.intent.action.DELETE -d package:$pkg"; need = @('self', 'appInfo') },
    @{ n = 'Device care: battery';    cmd = 'am start -a com.samsung.android.sm.ACTION_BATTERY'; need = @('sleep'); info = $true },
    @{ n = 'Wi-Fi (must stay open)';  cmd = 'am start -a android.settings.WIFI_SETTINGS'; need = @(); open = $true }
)
foreach ($pg in $pages) {
    Sh 'input keyevent KEYCODE_HOME' | Out-Null; Start-Sleep -Milliseconds 800
    $r = Sh $pg.cmd
    if ($r -match 'Error|not found|No Activity') { $out.Add("[SKIP] $($pg.n) - cannot open: $(($r -split "`n")[-1])"); Write-Host "[SKIP] $($pg.n)" -ForegroundColor DarkGray; continue }
    Start-Sleep -Milliseconds 900
    $first = Top; $t = Texts
    $hits = foreach ($k in $pg.need) { $h = Has $t $P[$k]; if ($h) { "$k='$h'" } else { "$k=MISSING" } }
    $seen = -not ($hits -match 'MISSING')
    Start-Sleep -Seconds 4
    $after = Top
    $closed = $first -and ($after -ne $first)
    if ($pg.open) {
        Line $pg.n (-not $closed) $(if ($closed) { "closed although it must stay open ($first)" } else { "stays open ($first)" })
    } elseif ($pg.info -and -not $seen) {
        $out.Add("[INFO] $($pg.n) - page $first, Warden+ not listed there now ($($hits -join ', ')); check by hand below")
        Write-Host "[INFO] $($pg.n)" -ForegroundColor DarkGray
    } else {
        Line "$($pg.n): recognised" $seen "$first; $($hits -join ', ')"
        $out.Add("       $($pg.n): $(if ($closed) { 'closed by Warden+ (Lock mode on)' } else { 'still open after 5 s (Lock mode off = warn only)' })")
    }
    if (-not $seen -and -not $pg.open) { $out.Add("       texts: $((@($t) | Where-Object { $_ -notmatch '^(com\.|android:)' } | Select-Object -First 25) -join ' | ')") }
}
# Active apps panel: open the quick settings and look for the entry (the dialog itself needs a tap).
Sh 'cmd statusbar expand-settings' | Out-Null; Start-Sleep -Milliseconds 1200
$qs = Texts; $h = Has $qs $P.active
Line 'Quick settings show "Active apps"' ([bool]$h) $(if ($h) { "found '$h'" } else { 'not found (no foreground app running, or other wording)' })
Sh 'cmd statusbar collapse' | Out-Null
Sh 'input keyevent KEYCODE_HOME' | Out-Null

# --- the parts only a person can see (#10) ---
$out.Add('')
$out.Add('Looked at by hand (#10):')
$questions = @(
    'Home screen: tap the Samsung/Google search bar widget - no block screen? (y/n)',
    'Cover screen: Warden+ Home, Blocklist and the block screen readable, nothing cut off? (y/n)',
    'Open a blocked app, then fold/unfold - the block screen stays? (y/n)',
    'Open a blocked app as pop-up (Recents > icon > Pop-up view) - covered? (y/n)',
    'A blocked website on mobile data does not load, other sites load fast? (y/n)',
    'Notification shade > Active apps > Stop on Warden+ - Warden+ warns / comes back? (y/n, skip with Enter)',
    'Lock mode on: Settings > Apps > Warden+ in split screen / pop-up view - closed too? (y/n, skip with Enter)',
    'Lock mode on: Device care > Battery > Background limits > Sleeping apps, add Warden+ - closed? (y/n, skip with Enter)',
    'Lock mode on: an emergency call (dialer, 112 typed, not called) still opens? (y/n, skip with Enter)'
)
foreach ($q in $questions) {
    $a = if ($NoQuestions) { '' } else { Read-Host $q }
    $out.Add("[$(if ($a -match '^[yj]') { 'OK  ' } elseif ($a) { 'FIX ' } else { 'SKIP' })] $q $a")
}

$file = Join-Path (Get-Location) ("fold-check-{0}.txt" -f (Get-Date -Format 'yyyy-MM-dd-HHmm'))
$out | Set-Content -Encoding utf8 $file
Write-Host "`nSaved: $file  - paste it into issue #10 (https://github.com/desquerteur/warden-plus/issues/10)." -ForegroundColor Cyan

