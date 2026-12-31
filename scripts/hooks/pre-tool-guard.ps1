# Safety guard. A helper's tool runs it before every command. It blocks what the owner's rules in AGENTS.md forbid.
# It understands the format of Antigravity (.agents/hooks.json) and of Claude Code (.claude/settings.json).
# Test it with: powershell -NoProfile -ExecutionPolicy Bypass -File scripts/hooks/test-guard.ps1
$ErrorActionPreference = "Stop"
$claude = $false

function Allow {
    # Claude Code goes on with its own questions when the guard stays silent. An "allow" would skip them.
    if (-not $claude) { Write-Output '{"decision":"allow"}' }
    exit 0
}

function Deny([string]$reason) {
    if ($claude) {
        @{ hookSpecificOutput = @{ hookEventName = "PreToolUse"; permissionDecision = "deny"; permissionDecisionReason = $reason } } | ConvertTo-Json -Compress -Depth 4 | Write-Output
    } else {
        @{ decision = "deny"; reason = $reason } | ConvertTo-Json -Compress | Write-Output
    }
    exit 0
}

try {
    $raw = [Console]::In.ReadToEnd()
    if ([string]::IsNullOrWhiteSpace($raw)) { Allow }
    $payload = $raw | ConvertFrom-Json
    $cmd = ""
    if ($payload.toolCall.args.CommandLine) {
        $cmd = [string]$payload.toolCall.args.CommandLine
    } elseif ($payload.tool_input) {
        $claude = $true
        $cmd = [string]$payload.tool_input.command
    }

    # A rule reads one command at a time, so a harmless part cannot hide a forbidden one. "start" is where a command begins.
    $start = '(?im)(^|[;&|(]|\b(then|do|else)\b)\s*(\w+=\S*\s+)*'
    $rules = @(
        @{ Pattern = '(?i)\badb\b[^;&|]*\b(uninstall|pm\s+clear)\b[^;&|]*dev\.readonmob\.reader'; Reason = 'Blocked: never uninstall or clear the app. It deletes the library, notes and reading history. Use adb install -r.' },
        @{ Pattern = '(?i)\bgit\s+reset\s+--hard\b'; Reason = 'Blocked: git reset --hard throws away work that is not saved. Ask the owner first.' },
        @{ Pattern = $start + 'git\s+(-C\s+\S+\s+)?push\b(?!\s+https://github\.com/Cuckcoderr/nibble\.git(\s+\w[\w./-]*:refs/heads/\w[\w./-]*)+[ \t]*($|[;&|\r\n]))'; Reason = "Blocked: push only to the owner's private repository, with git push https://github.com/Cuckcoderr/nibble.git COMMIT:refs/heads/BRANCH, and never with force. See the owner's standing rules in AGENTS.md." },
        @{ Pattern = $start + 'git\s+(-C\s+\S+\s+)?remote\s+(add|set-url)\b'; Reason = "Blocked: the project has no Git remote on purpose. Push to the full address of the owner's private repository." },
        @{ Pattern = '(?i)(Remove-Item|\bdel\b|\brmdir\b|\brm\s+-\w*r)[^;&|]*(android[\\/]app[\\/]schemas|\.git([\\/\s"'']|$)|docs[\\/]design[\\/]identity[\\/]approved|golden51)'; Reason = 'Blocked: never delete the database history, .git or the approved pictures.' },
        @{ Pattern = $start + '\S*gradlew(\.bat)?\b(?![^;&|]*--(stop|version|status))'; Reason = 'Blocked: Gradle takes turns on this PC. Use scripts/check.sh, scripts/build.sh or scripts/turn.sh build <command>.' },
        @{ Pattern = $start + '(\S*turn\.sh\s+\w[\w-]*\s+)?(bash\s+|python\S*\s+(-\S+\s+(utf8\s+)?)*)?\S*checks[\\/](pictures\.sh|phone-tests\.sh|(upgrade|hunt|credit)\.py)\b'; Reason = 'Blocked: this is a part of the full check, which runs once before a merge. During the work, use scripts/check.sh, or scripts/check.sh phone NAME. To repeat a part that failed before the merge, use scripts/ready.sh NAME only PART.' },
        @{ Pattern = $start + 'adb(\.exe)?\s+(?!(-s\s+["'']?(emulator-|\$\{?ANDROID_SERIAL|\$A\b))|-P\s|devices\b|version\b|start-server\b|--version|help\b)'; Reason = "Blocked: this adb command could reach the owner's phone. Name the test phone: adb -s `$ANDROID_SERIAL ... inside a turn. With the owner's yes for this task, use scripts/install-usb.ps1." }
    )
    foreach ($rule in $rules) {
        if ($cmd -match $rule.Pattern) { Deny $rule.Reason }
    }
    Allow
} catch {
    # A command that cannot be read is allowed, as the Antigravity hook contract asks.
    Allow
}
