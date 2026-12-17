<#
.SYNOPSIS
    Two-minute real-phone check for Warden+ (issues #9 and #10). Reads only - changes nothing.

.DESCRIPTION
    Plug the phone in (USB debugging on, "Allow" tapped), then run in the project folder:
        powershell -ExecutionPolicy Bypass -File scripts\fold-check.ps1
    It prints what it can read over ADB and writes fold-check-<date>.txt next to it.
    The few things only a human can see are asked as y/n questions at the end.
    Paste the file into issue #10 (and the "Device owner" part into #9).
#>
param([string]$Serial, [string]$AdbPath, [switch]$NoQuestions)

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

# --- the parts only a person can see (#10) ---
$out.Add('')
$out.Add('Looked at by hand (#10):')
$questions = @(
    'Home screen: tap the Samsung/Google search bar widget - no block screen? (y/n)',
    'Cover screen: Warden+ Home, Blocklist and the block screen readable, nothing cut off? (y/n)',
    'Open a blocked app, then fold/unfold - the block screen stays? (y/n)',
    'Open a blocked app as pop-up (Recents > icon > Pop-up view) - covered? (y/n)',
    'A blocked website on mobile data does not load, other sites load fast? (y/n)',
    'Notification shade > Active apps > Stop on Warden+ - Warden+ warns / comes back? (y/n, skip with Enter)'
)
foreach ($q in $questions) {
    $a = if ($NoQuestions) { '' } else { Read-Host $q }
    $out.Add("[$(if ($a -match '^[yj]') { 'OK  ' } elseif ($a) { 'FIX ' } else { 'SKIP' })] $q $a")
}

$file = Join-Path (Get-Location) ("fold-check-{0}.txt" -f (Get-Date -Format 'yyyy-MM-dd-HHmm'))
$out | Set-Content -Encoding utf8 $file
Write-Host "`nSaved: $file  - paste it into issue #10 (https://github.com/desquerteur/warden-plus/issues/10)." -ForegroundColor Cyan
