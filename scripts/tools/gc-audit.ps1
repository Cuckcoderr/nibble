# Garbage Collection (Entropy) Audit Script — detects file bloat, unused string resources, and deferred debt.
$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$mainJava = Join-Path $repoRoot "android\app\src\main\java"
$stringsFile = Join-Path $repoRoot "android\app\src\main\res\values\strings.xml"

Write-Host "=== 1. Files Over 300 Lines (Decomposition Candidates) ==="
Get-ChildItem -Path $mainJava -Recurse -Filter "*.kt" | ForEach-Object {
    $count = (Get-Content $_.FullName).Count
    if ($count -gt 300) {
        [PSCustomObject]@{ Lines = $count; File = $_.FullName.Replace("$repoRoot\", "") }
    }
} | Sort-Object Lines -Descending | Format-Table -AutoSize

Write-Host "=== 2. Unused String Resources (strings.xml) ==="
$allSources = (Get-ChildItem -Path (Join-Path $repoRoot "android\app\src") -Recurse -Include "*.kt","*.xml" |
    Where-Object { $_.FullName -ne $stringsFile } |
    ForEach-Object { Get-Content $_.FullName -Raw }) -join "`n"
$stringsContent = Get-Content $stringsFile -Raw
$unused = [regex]::Matches($stringsContent, '<string\s+name="([^"]+)"') | ForEach-Object {
    $key = $_.Groups[1].Value
    if ($key -ne "app_name" -and ($allSources -notmatch "R\.string\.$key\b") -and ($allSources -notmatch "@string/$key\b")) {
        $key
    }
}
if ($unused) {
    $unused | ForEach-Object { Write-Host "  Unused: $_" }
} else {
    Write-Host "  None (0 unused string resources)."
}

Write-Host "`n=== 3. Deferred Debt Markers (TODO / FIXME / shortcut:) ==="
$debt = Get-ChildItem -Path $mainJava -Recurse -Filter "*.kt" | Select-String -CaseSensitive -Pattern "\b(TODO|FIXME)\b|(shortcut|ponytail):"
if ($debt) {
    $debt | ForEach-Object { Write-Host "  $($_.Filename):$($_.LineNumber): $($_.Line.Trim())" }
} else {
    Write-Host "  None (0 debt markers)."
}
