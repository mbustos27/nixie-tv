# SPDX-FileCopyrightText: 2026 Nixie contributors
# SPDX-License-Identifier: GPL-3.0-or-later
<#
.SYNOPSIS
  Times the same screens of a dev or staging build on a real box: gfxinfo per screen, before and after a change.

.DESCRIPTION
  TV 1.4 (speed). Installs -Apk over the dev build's id (io.github.mbustos27.nixie.tv.debug: build staging with
  -Pnixie.stagingAsDebug=true), starts it, and for each scene resets `dumpsys gfxinfo`, presses the remote's keys
  (`input keyevent`) and reads gfxinfo back: frames, the 50/90/99th percentiles, the GPU's, slow UI thread and slow
  draw commands, and the frames over 33, 50 and 200 ms from gfxinfo's histogram. A build with the stall log
  (TV 1.4) also leaves its "Frames on ..." lines in logcat; they are copied too. Writes <Out>\<Label>.txt.
  Before the scenes it compiles the build from its baseline profile, as the box's background dexopt compiles the
  release; -NoCompile measures it on the JIT only, as adb installs it.

  The build must be signed in already, on a local test server only (the TV repo's fake Silo through
  `adb reverse`, or the QA Silo); sign in once by hand. `install -r` keeps the sign-in between builds.

  It drives the box's screen: run it only when the owner has said the TV is free (-OwnerSaidOk). It never touches
  the release app (io.github.mbustos27.nixie.tv), never presses Home, and changes no setting.

.EXAMPLE
  .\tools\speed\Measure-BoxSpeed.ps1 -Apk base.apk -Label 1.3.0 -OwnerSaidOk
  .\tools\speed\Measure-BoxSpeed.ps1 -Apk app\build\outputs\apk\nixie\staging\app-nixie-staging.apk -Label tv14 -OwnerSaidOk
#>
param(
    [Parameter(Mandatory)] [string] $Apk,
    [Parameter(Mandatory)] [string] $Label,
    [string] $Serial = '10.0.0.19:43767',
    [string] $Package = 'io.github.mbustos27.nixie.tv.debug',
    [int] $Port = 8396,
    [string] $Out = (Join-Path $env:TEMP 'nixie-speed'),
    # Home's top bar to the first library kind (Movies): from the first row, Up to the bar's Home, then right twice.
    [string] $LibraryKeys = 'DPAD_UP DPAD_UP DPAD_RIGHT DPAD_RIGHT DPAD_CENTER',
    [int] $GapMs = 450,
    # TV 1.4 (grid): measure the build as adb installed it (the JIT only), as the first runs of 12-12 did.
    [switch] $NoCompile,
    [switch] $OwnerSaidOk
)
$ErrorActionPreference = 'Stop'
if (-not $OwnerSaidOk) { throw 'This drives the TV''s screen. Run it only when the owner has said the TV is free (-OwnerSaidOk).' }
if ($Package -eq 'io.github.mbustos27.nixie.tv') { throw 'Never the release app: give a dev or staging build''s id.' }
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
function Adb { & $adb -s $Serial @args }
New-Item -ItemType Directory -Force $Out | Out-Null
$report = Join-Path $Out "$Label.txt"

Adb install -r $Apk | Out-Null
if ($LASTEXITCODE -ne 0) { throw "install failed: $Apk" }
Adb reverse "tcp:$Port" "tcp:$Port" | Out-Null
# TV 1.4 (grid): a build adb installs runs on the JIT only (dexopt "verify"), while the owner's release runs compiled
# from its profile (bg-dexopt's "speed-profile"). One start lets the profile installer write the build's baseline
# profile, then the build is compiled from it, so a run measures what the box runs day to day.
if (-not $NoCompile) {
    Adb shell am start -W -n "$Package/io.github.glacier_jellyfin.androidtv.MainActivity" | Out-Null
    Start-Sleep -Seconds 14
    Adb shell am force-stop $Package | Out-Null
    Adb shell cmd package compile -m speed-profile -f $Package | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "compiling $Package failed" }
}
# The box's clock at the start, so only this run's log lines are read (the box's log is never cleared).
$since = (Adb shell "date '+%m-%d %H:%M:%S.000'").Trim()

function Keys([string] $keys, [int] $times = 1) {
    for ($i = 0; $i -lt $times; $i++) {
        foreach ($k in ($keys -split '\s+' | Where-Object { $_ })) {
            Adb shell input keyevent $k | Out-Null
            Start-Sleep -Milliseconds $GapMs
        }
    }
}

function Stats([string] $scene) {
    $text = (Adb shell dumpsys gfxinfo $Package) -join "`n"
    $num = { param($re) if ($text -match $re) { $Matches[1] } else { '?' } }
    $over = @{ 33 = 0; 50 = 0; 200 = 0 }
    if ($text -match '(?m)^HISTOGRAM: (.+)$') {
        foreach ($b in ($Matches[1] -split ' ')) {
            if ($b -match '^(\d+)ms=(\d+)$') {
                $ms = [int]$Matches[1]; $n = [int]$Matches[2]
                foreach ($t in @(33, 50, 200)) { if ($ms -gt $t) { $over[$t] += $n } }
            }
        }
    }
    '{0,-14} frames {1,5}  p50 {2,4}  p90 {3,4}  p99 {4,5}  gpu p50 {5,3} p90 {6,3}  >33 {7,4}  >50 {8,4}  >200 {9,3}  slowUI {10,4}  slowDraw {11,4}' -f `
        $scene, (& $num 'Total frames rendered: (\d+)'), (& $num '(?m)^50th percentile: (\d+)ms'),
        (& $num '(?m)^90th percentile: (\d+)ms'), (& $num '(?m)^99th percentile: (\d+)ms'),
        (& $num '50th gpu percentile: (\d+)ms'), (& $num '90th gpu percentile: (\d+)ms'),
        $over[33], $over[50], $over[200], (& $num 'Number Slow UI thread: (\d+)'),
        (& $num 'Number Slow issue draw commands: (\d+)')
}

function Scene([string] $name, [scriptblock] $drive) {
    Adb shell dumpsys gfxinfo $Package reset | Out-Null
    & $drive
    Start-Sleep -Seconds 1
    Stats $name
}

# Each scene but the next one on the same page starts from a fresh start on Home (the dev build only is stopped).
function Fresh {
    Adb shell am force-stop $Package | Out-Null
    Adb shell am start -W -n "$Package/io.github.glacier_jellyfin.androidtv.MainActivity" | Out-Null
    Start-Sleep -Seconds 10
}

$lines = @("$Label  $(Get-Date -Format 'yyyy-MM-dd h:mm tt')  $Apk")
# Home left alone: what the screen costs while nobody presses a key (the backdrop's slow zoom).
Fresh
$lines += Scene 'home-idle' { Start-Sleep -Seconds 15 }
# Home's rows: down through them and across one, and back.
$lines += Scene 'home-rows' { Keys 'DPAD_DOWN' 2; Keys 'DPAD_RIGHT' 8; Keys 'DPAD_LEFT' 8; Keys 'DPAD_UP' 2 }
# A library grid: the first library kind from the top bar, down a few rows and across.
Fresh
$lines += Scene 'library-grid' { Keys $LibraryKeys; Start-Sleep -Seconds 4; Keys 'DPAD_DOWN' 8; Keys 'DPAD_RIGHT' 4; Keys 'DPAD_DOWN' 8 }
# An item page: OK on the focused title in the grid, ten seconds on it, down its sections and up.
$lines += Scene 'item-page' { Keys 'DPAD_CENTER'; Start-Sleep -Seconds 10; Keys 'DPAD_DOWN' 4; Keys 'DPAD_UP' 4 }
# Search: the remote's search key, a few letters, down into the results.
Fresh
$lines += Scene 'search' { Keys 'SEARCH'; Start-Sleep -Seconds 2; Adb shell input text 'the' | Out-Null; Start-Sleep -Seconds 3; Keys 'DPAD_DOWN' 3; Keys 'DPAD_RIGHT' 4 }

$frames = (Adb logcat -d -T $since -s 'Frames:I' 'Pictures:I') | Where-Object { $_ -match 'Frames on|Slow frame|Picture memory' }
$lines += ''; $lines += 'Stall log (TV 1.4 builds):'; $lines += $frames
$lines | Set-Content -Encoding utf8 $report
$lines | Select-Object -First 7
"Report: $report"
"Cleanup when done: adb -s $Serial uninstall $Package; adb -s $Serial reverse --remove-all"
