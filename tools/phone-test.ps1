# Checks the app on an Android phone connected over USB (USB debugging on), before trying it in the car.
#   .\tools\phone-test.ps1            install, simulate a "cluster" display, drive speeds, save screenshots
#   .\tools\phone-test.ps1 -Cleanup   remove the simulated display and stop the app
# What it changes on the phone: installs app.speedstrip, grants it "draw over other apps",
# and sets the developer option "Simulate secondary displays" (removed again by -Cleanup).
param(
    [switch]$Cleanup,
    [string]$Serial = ''
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$adb = 'D:\Android\Sdk\platform-tools\adb.exe'
$apk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
$out = Join-Path $root 'test-output'
$pkg = 'app.speedstrip'

function Invoke-Adb {
    $a = @()
    if ($Serial) { $a += @('-s', $Serial) }
    $a += $args
    & $adb @a
    if ($LASTEXITCODE -ne 0) { throw "adb $($args -join ' ') failed ($LASTEXITCODE)" }
}

function Set-Speed([int]$kmh) {
    Invoke-Adb shell am broadcast -a "$pkg.SIMULATE" -n "$pkg/.SimulationReceiver" --ei speed $kmh | Out-Null
}

function Save-Screen([string]$name) {
    Invoke-Adb shell screencap -p /sdcard/speedstrip-shot.png
    Invoke-Adb pull /sdcard/speedstrip-shot.png (Join-Path $out "$name.png") | Out-Null
    Invoke-Adb shell rm /sdcard/speedstrip-shot.png
    Write-Host "  saved test-output\$name.png"
}

if ($Cleanup) {
    # Switch the strip off (so it does not autostart on the phone) and undo what the tests changed.
    Invoke-Adb shell am broadcast -a "$pkg.SIMULATE" -n "$pkg/.SimulationReceiver" --ez enabled false --es source AUTO | Out-Null
    Invoke-Adb shell settings delete global overlay_display_devices | Out-Null
    Invoke-Adb shell "cmd deviceidle whitelist -$pkg >/dev/null; pm revoke $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; true"
    Invoke-Adb shell am force-stop $pkg
    Write-Host 'Simulated display removed, strip switched off, app stopped. If you ran "adb tcpip 5555", run "adb usb".'
    exit 0
}

if (-not (Test-Path $apk)) { throw "APK not found: $apk (build it first: .\gradlew.bat assembleDebug)" }
New-Item -ItemType Directory -Force $out | Out-Null

Write-Host '1. Installing the APK'
Invoke-Adb install -r $apk | Out-Null
Invoke-Adb shell appops set $pkg SYSTEM_ALERT_WINDOW allow

Write-Host '2. Simulated "cluster" display 1920x720 (Developer options > Simulate secondary displays)'
Invoke-Adb shell settings put global overlay_display_devices '1920x720/240'
Start-Sleep -Seconds 3
Invoke-Adb shell dumpsys display | Select-String 'mBaseDisplayInfo=' | ForEach-Object { '   ' + $_.Line.Trim().Substring(0, [Math]::Min(120, $_.Line.Trim().Length)) }

Write-Host '3. Starting the app (speed source: simulation)'
Invoke-Adb shell am force-stop $pkg
Invoke-Adb logcat -b crash -c
Invoke-Adb shell am start -n "$pkg/.MainActivity" | Out-Null
Start-Sleep -Seconds 2
# Make sure the strip is on, with automatic output to the simulated display at the default position.
Invoke-Adb shell am broadcast -a "$pkg.SIMULATE" -n "$pkg/.SimulationReceiver" --ez enabled true --es output AUTO --ei display_id -1 --ez calibration false --ei strip_x 0 --ei strip_y 0 --ei strip_width 100 | Out-Null
Start-Sleep -Seconds 3
$crash = Invoke-Adb logcat -d -b crash | Select-String -Pattern "Process: $pkg" -Context 0, 12
if ($crash) {
    Write-Host 'APP CRASHED:' -ForegroundColor Red
    $crash | ForEach-Object { $_.Line; $_.Context.PostContext }
    exit 1
}
$services = Invoke-Adb shell dumpsys activity services $pkg | Select-String 'ServiceRecord'
if (-not $services) { Write-Host 'WARNING: the overlay service is not running' -ForegroundColor Yellow }

Write-Host '4. Driving speeds: 40 (green), 62 (yellow), 70 (red), 0'
foreach ($kmh in 40, 62, 70) {
    Set-Speed $kmh
    Start-Sleep -Seconds 2
    Save-Screen "speed-$kmh"
}
Set-Speed 0

Write-Host '4a. Mini-map: Moscow centre, driving east at 50 km/h (the roads download first: needs internet)'
function Send-Map { Invoke-Adb shell am broadcast -a "$pkg.SIMULATE" -n "$pkg/.SimulationReceiver" @args | Out-Null }
Send-Map --ez minimap true --ei speed 50 --es map_lat 55.7539 --es map_lon 37.6208 --ef map_bearing 90 --ei gear 4
Start-Sleep -Seconds 40
Save-Screen 'map-drive-east'
Send-Map --ef map_bearing 180
Start-Sleep -Seconds 4
Save-Screen 'map-drive-south'
# A made-up Navigator hint: the road ahead is highlighted; the map leaned back, with buildings (they download first).
Send-Map --es navi_distance '300 м' --es navi_street 'улица Ильинка' --es navi_side right --ei map_tilt 50 --ez map_buildings true
Start-Sleep -Seconds 40
Save-Screen 'map-route-tilt'
Send-Map --ei map_tilt 0 --ez map_buildings false
Send-Map --ei gear 1 --ei speed 0
Start-Sleep -Seconds 3
Save-Screen 'map-park'
Send-Map --ez minimap false --ei gear 4

Write-Host '5. Strip windows on the phone:'
$windows = Invoke-Adb shell dumpsys window windows | Select-String 'SpeedStrip|ClusterStripActivity'
if ($windows) { $windows | Select-Object -First 6 | ForEach-Object { '   ' + $_.Line.Trim() } }
else { Write-Host '   none found' -ForegroundColor Yellow }
$crash = Invoke-Adb logcat -d -b crash | Select-String -Pattern "Process: $pkg" -Context 0, 12
if ($crash) {
    Write-Host 'APP CRASHED during the test:' -ForegroundColor Red
    $crash | ForEach-Object { $_.Line; $_.Context.PostContext }
}

Write-Host ''
Write-Host 'Done. Look at test-output\*.png: the simulated display (floating window) must show'
Write-Host 'a green / yellow / red strip at its top; map-drive-*.png must show roads and an arrow on its left'
Write-Host '(turned between east and south) and map-park.png no map.'
Write-Host 'Remove the simulated display: .\tools\phone-test.ps1 -Cleanup'
