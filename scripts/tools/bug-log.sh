#!/bin/bash
# Runs one plan within the time limit and records findings. It never repairs anything. It needs no internet, no AI and no open window.
#   scripts/tools/bug-log.sh start NAME [HOURS] [EMULATORS]    with scripts/out/apks/NAME-app.apk, on 1 or 2 small emulators. 6 hours and 1 when left out
#   OWNER_SAID_YES=1 scripts/tools/bug-log.sh start NAME HOURS EMULATORS phone    also on the owner's phone, only after a yes. It needs NAME-a-release.apk
#   scripts/tools/bug-log.sh start NAME HOURS PHONES cloud [PC]    on up to 4 phones, 2 in each codespace, and on up to 2 emulators of this PC. It must stay on and online
#   scripts/tools/bug-log.sh stop         ends after the running steps
#   scripts/tools/bug-log.sh continue     goes on where it stopped, also after a power cut. "Continue the bug log.cmd" in the folder does the same
#   scripts/tools/bug-log.sh status       one line, and writes findings.md again
# Everything is in scripts/out/bug-log: findings.md is the list, log.txt says what ran, and each round has a folder with its steps and
# pictures. Each step is on the disk before the next one begins, so a crash costs one step. To begin again from nothing, rename the folder.
cd "$(dirname "$0")/../.." || exit 2
home=scripts/out/bug-log; full=$(cygpath -m "$PWD/$home"); do=$1
usage() { sed -n 3,8p "$0"; exit 2; }
begin() { # As a program of its own, so it goes on when the window or the program that started it closes.
    powershell -NoProfile -Command "\$look = New-CimInstance -ClassName Win32_ProcessStartup -ClientOnly -Property @{ ShowWindow = [uint16]0 }; \$made = Invoke-CimMethod Win32_Process Create -Arguments @{ CommandLine = '\"$(cygpath -w "$(command -v bash)")\" \"$full/go.sh\"'; ProcessStartupInformation = \$look }; exit \$made.ReturnValue" || { echo "It did not start."; exit 1; }
    sleep 6; tail -n 4 $home/log.txt
}
case $do in
start|check|after-hunt)
    if [[ $do != start ]]; then home=$(mktemp -d scripts/out/bug-pass-XXXXXX) || exit 1; full=$(cygpath -m "$PWD/$home"); echo "Report: $home/findings.md"; fi
    name=$2; hours=${3:-6}; many=${4:-1}; [[ $5 == phone ]] && phone=true || phone=false; [[ $5 == cloud ]] && cloud=true most=4 || cloud=false most=2; pc=${6:-0}
    [[ ! $5 || $5 == phone || $5 == cloud ]] || usage
    [[ $name && -f scripts/out/apks/$name-app.apk && $hours =~ ^[0-9]+$ && $many =~ ^[0-4]$ && $many -le $most && $pc =~ ^[0-2]$ ]] || usage
    [[ $pc == 0 || $cloud == true ]] || usage
    [[ $phone == false || ( $OWNER_SAID_YES == 1 && -f scripts/out/apks/$name-a-release.apk ) ]] || usage
    [[ -d $home && -f $home/plan.json && $(sed -n 's/.*"app": "\([^"]*\)".*/\1/p' $home/plan.json) != "$name" ]] && { echo "$home holds the log of another build. Rename it first, or use continue."; exit 2; }
    mkdir -p $home
    printf '{"app": "%s", "minutes": %s, "emulators": %s, "pc": %s, "phone": %s, "cloud": %s, "bash": "%s"}\n' "$name" $((hours * 60)) "$many" "$pc" $phone $cloud "$(cygpath -m "$(command -v bash)")" > $home/plan.json
    { # The program starts without the settings of this window, so they are kept here.
        echo "export PATH='$PATH'"; for v in ANDROID_HOME ANDROID_SDK_ROOT ANDROID_AVD_HOME ANDROID_USER_HOME USERPROFILE; do [[ ${!v} ]] && echo "export $v='${!v}'"; done
        echo "export OWNER_SAID_YES=$([[ $phone == true ]] && echo 1) PYTHONUTF8=1 MSYS_NO_PATHCONV=1"
        echo "cd '$PWD' || exit 2"
        echo "python scripts/checks/bug_log.py run $home >> $home/program.txt 2>&1"
    } > $home/go.sh
    printf '@start "" /min "%s" "%s"\r\n' "$(cygpath -w "$(command -v bash)")" "$full/go.sh" > "$home/Continue the bug log.cmd"
    printf '@type nul > "%%~dp0stop"\r\n@echo It stops after the running steps, in about a minute.\r\n@pause\r\n' > "$home/Stop the bug log.cmd"
    if [[ $do != start ]]; then
        python -X utf8 scripts/checks/bug_log.py "$do" "$home"
    else
        begin
    fi ;;
continue) [[ -f $home/go.sh ]] || usage; begin ;;
stop) touch $home/stop; echo "It stops after the running steps." ;;
status) python -X utf8 scripts/checks/bug_log.py status $home; tail -n 6 $home/log.txt ;;
*) usage ;;
esac
