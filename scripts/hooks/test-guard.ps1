# Tests the safety guard with commands it must block and commands it must allow, in both formats.
$guard = Join-Path $PSScriptRoot "pre-tool-guard.ps1"
$cases = @(
    @("deny", "adb uninstall dev.readonmob.reader"), @("deny", "adb -s emulator-5556 shell pm clear dev.readonmob.reader"),
    @("deny", "git push"), @("deny", "git add . && git push origin main"), @("deny", "git -C C:/project push"), @("deny", "git remote add origin https://example.org/x"),
    @("deny", "git push https://github.com/Cuckcoderr/other.git main:refs/heads/main"), @("deny", "git push https://github.com/Cuckcoderr/nibble.git"),
    @("deny", "git push --force https://github.com/Cuckcoderr/nibble.git main:refs/heads/main"), @("deny", "git push https://github.com/Cuckcoderr/nibble.git +main:refs/heads/main"),
    @("deny", "git push https://github.com/Cuckcoderr/nibble.git main:refs/heads/main --force"), @("deny", "git push https://github.com/Cuckcoderr/nibble.git :refs/heads/main"),
    @("deny", "git push --mirror https://github.com/Cuckcoderr/nibble.git"), @("deny", "git push https://github.com/Cuckcoderr/nibble.git main:refs/heads/main; git push origin main"),
    @("allow", "git push https://github.com/Cuckcoderr/nibble.git main:refs/heads/main"), @("allow", "git push https://github.com/Cuckcoderr/nibble.git abc123:refs/heads/security-repairs && git status"),
    @("deny", "git reset --hard HEAD~1"), @("deny", "rm -rf android/app/schemas"), @("deny", "rm -r .git"), @("deny", "rm -rf docs/design/identity/approved"),
    @("deny", "cd android && ./gradlew.bat :app:assembleDebug"), @("deny", "./gradlew connectedAndroidTest"),
    @("deny", "adb shell input tap 5 5"), @("deny", "adb install -r app.apk"), @("deny", "adb -s PHONE123 shell ls"),
    @("deny", "scripts/checks/pictures.sh done"), @("deny", "bash scripts/checks/phone-tests.sh a.apk b.apk"), @("deny", "scripts/turn.sh test python -X utf8 scripts/checks/hunt.py read 1 a.apk"),
    @("allow", "git status"), @("allow", "git commit -m 'Explain why git push is blocked'"), @("allow", "git stash push"), @("allow", "git diff .gitignore"), @("allow", "rm -rf scripts/out/hunt"),
    @("allow", "adb devices"), @("allow", "adb -s emulator-5556 shell ls"), @("allow", 'adb -s $ANDROID_SERIAL install -r app.apk'), @("allow", 'adb -s "$ANDROID_SERIAL" shell ls'),
    @("allow", "scripts/turn.sh build bash my-gradle-command.sh"), @("allow", "scripts/check.sh phone"), @("allow", "scripts/ready.sh done only pictures"), @("allow", "cat scripts/checks/pictures.sh"), @("allow", "git add scripts/checks/hunt.py"), @("allow", "./gradlew.bat --stop"), @("allow", "grep -n adb scripts/turn.sh"), @("allow", "cat .git/config")
)
$bad = 0
foreach ($case in $cases) {
    foreach ($format in "antigravity", "claude") {
        $json = if ($format -eq "claude") { @{ tool_name = "Bash"; tool_input = @{ command = $case[1] } } } else { @{ toolCall = @{ args = @{ CommandLine = $case[1] } } } }
        $answer = ($json | ConvertTo-Json -Compress -Depth 4) | powershell -NoProfile -ExecutionPolicy Bypass -File $guard
        $got = if ($answer -match 'deny') { "deny" } else { "allow" }
        if ($got -ne $case[0]) { $bad++; Write-Host "WRONG ($format): $($case[1]) gave $got and should give $($case[0])" }
    }
}
Write-Host "$($cases.Count) commands in two formats, wrong: $bad"
exit $bad
