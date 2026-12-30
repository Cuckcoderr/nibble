# Live Emulator UI Evaluator: installs app, launches MainActivity, captures Accessibility Trees + PNG Screenshots
# across tabs, and verifies ZERO crashes/errors in logcat.
param(
    [int]$Port = 5556,
    [string]$AvdName = "Medium_Phone",
    [switch]$BootEmulator,
    [switch]$SkipBuild,
    [switch]$LibraryPilot,
    [string]$OutputDir = ""
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$avdFile = Join-Path (git -C $repoRoot rev-parse --path-format=absolute --git-common-dir) "readonmob-avd-home"
$avdHome = if ($env:ANDROID_AVD_HOME) { $env:ANDROID_AVD_HOME } elseif (Test-Path $avdFile) { (Get-Content $avdFile -Raw).Trim() } else { Join-Path $env:USERPROFILE ".android\avd" }
$logDir = Join-Path $repoRoot "scripts\out"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$androidDir = Join-Path $repoRoot "android"
$apkPath = Join-Path $androidDir "app\build\outputs\apk\debug\app-debug.apk"
$serial = "emulator-$Port"
if (-not $OutputDir) {
    $OutputDir = Join-Path $repoRoot "scripts\out\ui-audit"
}
New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null

$emu = $null
$ErrorActionPreference = "Continue"
& adb start-server 2>$null | Out-Null
$ErrorActionPreference = "Stop"

try {
    if ($BootEmulator) {
        $ErrorActionPreference = "Continue"
        $existingEmu = @(& adb devices | Select-String -Pattern "^emulator-\d+\s+device" | ForEach-Object { ($_ -split "\s+")[0] })
        $ErrorActionPreference = "Stop"
        if ($existingEmu -contains $serial) {
            # Keep the requested port.
            Write-Host "Reusing running Android Studio emulator $serial..."
        } else {
            $emulatorExe = Join-Path $env:ANDROID_HOME "emulator\emulator.exe"
            $env:ANDROID_AVD_HOME = $avdHome
            $emu = Start-Process -WindowStyle Hidden -FilePath $emulatorExe `
                -ArgumentList @("-avd", $AvdName, "-port", "$Port", "-no-window", "-no-snapshot", "-no-audio", "-no-boot-anim", "-memory", "2048") `
                -PassThru -RedirectStandardOutput (Join-Path $logDir "inspect-$Port-out.log") -RedirectStandardError (Join-Path $logDir "inspect-$Port-err.log")
            $deadline = (Get-Date).AddMinutes(3)
            $booted = $false
            while ((Get-Date) -lt $deadline) {
                $prevPref = $ErrorActionPreference
                $ErrorActionPreference = "Continue"
                $boot = (& adb -s $serial shell getprop sys.boot_completed 2>$null)
                $ErrorActionPreference = $prevPref
                if ($boot -and ($boot -join "").Trim() -eq "1") { $booted = $true; break }
                Start-Sleep -Seconds 2
            }
            if (-not $booted) { throw "Emulator $serial failed to finish booting within 3 minutes." }
            $ErrorActionPreference = "Continue"
            & adb -s $serial shell input keyevent 82 2>$null | Out-Null
            $ErrorActionPreference = "Stop"
            Start-Sleep -Seconds 1
        }
    }

    if (-not $SkipBuild) {
        Push-Location $androidDir
        try {
            $ErrorActionPreference = "Continue"
            $tasks = @(":app:assembleDebug")
            if ($LibraryPilot) { $tasks += ":app:assembleDebugAndroidTest" }
            & .\gradlew.bat @tasks
            $buildExit = $LASTEXITCODE
            $ErrorActionPreference = "Stop"
            if ($buildExit -ne 0) { throw "assembleDebug failed" }
        } finally {
            Pop-Location
        }
    }

    Write-Host "Installing debug APK on $serial..."
    $ErrorActionPreference = "Continue"
    & adb -s $serial install -r $apkPath
    $installExit = $LASTEXITCODE
    $ErrorActionPreference = "Stop"
    if ($installExit -ne 0) { throw "adb install failed on $serial" }

    $ErrorActionPreference = "Continue"
    & adb -s $serial logcat -c 2>$null
    if ($LASTEXITCODE -ne 0) { throw "Could not reset the audit log" }
    & adb -s $serial shell am force-stop dev.readonmob.reader 2>$null
    & adb -s $serial shell am start -W -n dev.readonmob.reader/.MainActivity
    $ErrorActionPreference = "Stop"
    if ($LASTEXITCODE -ne 0) { throw "Launch failed" }
    $review = Join-Path $PSScriptRoot "design_review.py"
    & python -B $review tabs $OutputDir --serial $serial
    if ($LASTEXITCODE -ne 0) { throw "Incomplete tab evidence" }
    # Check logcat for uncaught crashes or app-level errors.
    $ErrorActionPreference = "Continue"
    $errors = & adb -s $serial logcat -d -s AndroidRuntime:E ReadOnMob:E
    if ($LASTEXITCODE -ne 0) { throw "Could not read the audit log" }
    $ErrorActionPreference = "Stop"
    $fatalLines = $errors | Where-Object { $_ -match "FATAL EXCEPTION|AndroidRuntime|E ReadOnMob" }
    $logFile = Join-Path $OutputDir "logcat-errors.txt"
    Set-Content -Path $logFile -Value ($errors -join "`n") -Encoding UTF8

    if ($fatalLines) {
        Write-Error "Runtime errors detected in logcat:`n$($fatalLines -join "`n")"
        exit 1
    }
    Write-Host "UI audit passed with 0 runtime/ReadOnMob logcat errors. Artifacts in $OutputDir"
    if ($LibraryPilot) {
        $run = Join-Path $OutputDir ("library-" + (Get-Date -Format "yyyyMMdd-HHmmss"))
        Write-Host "Library pilot in $run"
        & python -B $review library $run --serial $serial
        if ($LASTEXITCODE -ne 0) { throw "Library pilot failed" }
    }
    exit 0
} finally {
    if ($emu) {
        $ErrorActionPreference = "Continue"
        & adb -s $serial emu kill 2>$null | Out-Null
        if (-not $emu.HasExited) {
            Stop-Process -Id $emu.Id -Force -ErrorAction SilentlyContinue
        }
    }
}
