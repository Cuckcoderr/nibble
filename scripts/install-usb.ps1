# Safe physical-device upgrade script: builds debug APK and upgrades via adb install -r (never wipes user data).
param(
    [string]$Serial = "",
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$androidDir = Join-Path $repoRoot "android"
$apkPath = Join-Path $androidDir "app\build\outputs\apk\debug\app-debug.apk"

$ErrorActionPreference = "Continue"
if (-not $SkipBuild) {
    Push-Location $androidDir
    try {
        & .\gradlew.bat :app:assembleDebug
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    } finally {
        Pop-Location
    }
}

& adb start-server 2>$null | Out-Null
$ErrorActionPreference = "Stop"
$lines = & adb devices -l | Select-String -Pattern "\s+device\s+"
$physical = @($lines | ForEach-Object { ($_ -split "\s+")[0] } | Where-Object { $_ -and $_ -notlike "emulator-*" })

if (-not $Serial) {
    if (-not $physical) {
        Write-Error "No authorized physical Android USB device found. Unlock phone and approve USB debugging, then retry."
        exit 1
    }
    if ($physical.Count -gt 1) {
        Write-Error "Multiple physical devices connected ($($physical -join ', ')). Pass -Serial <id>."
        exit 1
    }
    $Serial = $physical[0]
}

Write-Host "Upgrading dev.readonmob.reader on $Serial with adb install -r (preserving app data)..."
& adb -s $Serial install -r $apkPath
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$ver = & adb -s $Serial shell dumpsys package dev.readonmob.reader | Select-String -Pattern "versionCode=|versionName="
Write-Host "Installed package info:"
$ver | ForEach-Object { Write-Host "  $_" }
