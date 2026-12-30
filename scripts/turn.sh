#!/bin/bash
# Lets several worktrees share this PC. One build can run beside two test runs or beside one emulator run. A speed run has
# the PC to itself, because a build beside it would change the numbers. Everything else waits for its turn. Memory is
# short, so a second job starts only while enough memory is free. The job that has waited longest goes first.
#   scripts/turn.sh test bash my-tests.sh
#   scripts/turn.sh build bash my-gradle-command.sh
#   scripts/turn.sh emulator bash my-tests-or-pictures.sh
#   scripts/turn.sh speed bash my-speed-run.sh
# An emulator or speed turn starts Medium_Phone from its saved state and throws away every change at the end. So each turn
# begins with the same Books build and 200 invented books, and no branch meets another branch's database.
# A test turn starts Small_Test instead, a plain Android 16 phone without the app, books, status bar or Play Store. Two can
# run at once, on two ports. So a test script reads ANDROID_SERIAL and never names a port. Pictures, speed and the full
# suite before a merge stay on Medium_Phone.
# A cloud turn is a test turn on a GitHub codespace, so it needs nothing from this PC and never waits for it. Two run at once
# on each codespace named in .git/readonmob-codespaces. The free hours are few, so the last turn stops the codespace. A cloud
# turn uses Small_Test, and a cloud-big turn uses a new Medium_Phone without the app and the books. A cloud-speed turn has
# a codespace to itself, because a second phone there would change the numbers.
{ # Bash reads up to the last bracket before it starts, so this file may change while a turn waits.
export MSYS_NO_PATHCONV=1
kind=$1; shift
[[ $kind =~ ^(build|test|cloud|cloud-big|cloud-speed|emulator|speed|phone)$ && $# -gt 0 ]] || { echo "usage: turn.sh build|test|cloud|cloud-big|cloud-speed|emulator|speed|phone command..."; exit 2; }
locks=$(cd "$(git rev-parse --git-common-dir)" && pwd)
# The owner can switch the cloud phones off. Only the owner's word removes this file.
[[ $kind == cloud* && -f $locks/readonmob-cloud-off ]] && { echo "The owner switched the cloud phones off: $(cat "$locks/readonmob-cloud-off")"; exit 2; }
build=$locks/readonmob-turn; phone=$locks/readonmob-emulator; boot=$locks/readonmob-boot
slots=("$locks/readonmob-port-5556" "$locks/readonmob-port-5558"); avd=Medium_Phone
export ANDROID_SERIAL=emulator-5556
if [[ $kind == test || $kind == cloud* ]]; then
    for word in "$@"; do
        [[ -f $word ]] && grep -q "emulator-555[0-9]" "$word" && { echo "$word names a port. Use \$ANDROID_SERIAL."; exit 2; }
    done
fi
held=(); started=; command="$*"; ticket=$(date +%s%N)-$$

release() { # Ends a turn that $2 owns. A lock holds two small files, and nothing else is ever deleted.
    [[ $(cat "$1/pid" 2>/dev/null) == "$2" ]] || return 1
    rm -f "$1/what" "$1/pid"
    rmdir "$1"
}
clean() { # Ends a turn whose owner is gone. Fails if the lock has a living owner.
    local lock=$1 holder
    holder=$(cat "$lock/pid" 2>/dev/null)
    [[ -n $holder ]] && ! kill -0 "$holder" 2>/dev/null || return 1
    # One waiter at a time cleans up, and release looks at the owner again. So nobody can end another waiter's new turn.
    if mkdir "$lock.cleaning" 2>/dev/null; then
        if [[ $(cat "$lock/pid" 2>/dev/null) == "$holder" ]]; then
            echo "The last turn was cut off. Cleaning up after it."
            [[ $lock == *-port-* ]] && adb -s "emulator-${lock##*-}" emu kill >/dev/null 2>&1
            release "$lock" "$holder"
        fi
        rmdir "$lock.cleaning"
    fi
}
# Each lock has a line, a folder with one empty file for each waiting job. The name starts with the time.
join() { mkdir -p "$1.line"; : > "$1.line/$ticket"; }
leave() { rm -f "$1.line/$ticket"; }
first() { # True if no living job has waited longer. Forgets jobs that are gone.
    local waiting
    for waiting in "$1.line"/*; do
        [[ ${waiting##*/} == "$ticket" ]] && return 0
        kill -0 "${waiting##*-}" 2>/dev/null && return 1
        rm -f "$waiting"
    done
}
own() { held+=("$1"); echo $$ > "$1/pid"; echo "$kind, $PWD: $command" > "$1/what"; }
take() { # Waits for one lock. Every turn takes its locks in the same order, so two turns never wait for each other.
    local lock=$1 said=
    join "$lock"
    until first "$lock" && mkdir "$lock" 2>/dev/null; do
        clean "$lock" && { sleep 1; continue; }
        [[ $said ]] || { echo "Waiting for: $(cat "$lock/what" 2>/dev/null)"; said=1; }
        sleep 3
    done
    own "$lock"; leave "$lock"
}
take_port() { # Waits for either port in the same line as Medium_Phone, which needs both ports.
    local lock said=
    join "$phone"
    while true; do
        for lock in "${slots[@]}"; do
            # While one small emulator starts, a second test may join it past older jobs. They have to wait for the first anyway.
            [[ ! -d $phone ]] && { first "$phone" || [[ -d $boot ]]; } || break
            mkdir "$lock" 2>/dev/null || { clean "$lock"; continue; }
            own "$lock"
            [[ -d $phone ]] || { export ANDROID_SERIAL=emulator-${lock##*-}; leave "$phone"; return; }
            release "$lock" $$; held=()
        done
        [[ -d $phone ]] && clean "$phone" && continue
        [[ $said ]] || { echo "Waiting for: $(cat "$phone/what" "${slots[@]/%//what}" 2>/dev/null)"; said=1; }
        sleep 3
    done
}
cloud=$locks/readonmob-cloud; space=; tunnel=
on() { gh codespace ssh -c "$space" -- "$@" < /dev/null; }
cloud_idle() { # True if no living turn uses codespace $1 and none waits.
    local lock
    for lock in "$cloud-$1"-*/ "$cloud.line"/*; do
        [[ -d $lock ]] && kill -0 "$(cat "$lock/pid" 2>/dev/null)" 2>/dev/null && return 1
        [[ -f $lock ]] && kill -0 "${lock##*-}" 2>/dev/null && return 1
    done
    return 0
}
start_cloud() { # PHONE. Waits for a phone on any codespace, wakes the codespace and starts the phone there.
    local lock said= names port number state
    mapfile -t names < <(tr -d '\r' < "$locks/readonmob-codespaces" 2>/dev/null | grep .)
    [[ ${#names[@]} -gt 0 ]] || { echo "No codespace is set up. Name one in $locks/readonmob-codespaces."; exit 1; }
    join "$cloud"
    while [[ ! $space ]]; do
        for port in 5554 5556; do for number in "${!names[@]}"; do
            [[ ! $space ]] && first "$cloud" || continue
            lock=$cloud-${names[number]}-$port
            mkdir "$lock" 2>/dev/null || { clean "$lock"; continue; }
            own "$lock"; space=${names[number]}; export ANDROID_SERIAL=emulator-$port
            [[ $kind == cloud-speed ]] || leave "$cloud"
        done; done
        [[ $space ]] && break
        [[ $said ]] || { echo "Waiting for a cloud phone."; said=1; }
        sleep 3
    done
    port=${ANDROID_SERIAL#*-}
    if [[ $kind == cloud-speed ]]; then # Also takes the other phone. It stays first in the line meanwhile, so nobody comes between.
        lock=$cloud-$space-$((port == 5554 ? 5556 : 5554))
        until mkdir "$lock" 2>/dev/null; do clean "$lock" || sleep 3; done
        own "$lock"; leave "$cloud"
    fi
    take "$cloud-boot-$space" # Two phones that start in the same second crash.
    for _ in $(seq 100); do
        state=$(gh api "user/codespaces/$space" --jq .state)
        [[ $state == Available ]] && break
        [[ $state == Shutdown ]] && gh api -X POST "user/codespaces/$space/start" > /dev/null
        sleep 4
    done
    [[ $state == Available ]] || { echo "The codespace did not start. Its state is $state."; exit 1; }
    on "cd /workspaces/readonmob && bash .devcontainer/phone.sh stop $port; bash .devcontainer/phone.sh start $port $1" || { echo "The cloud phone did not start."; exit 1; }
    # Every adb command of this turn goes to the adb server in the codespace. The line each minute keeps the codespace awake,
    # for 90 minutes at most. After that, or after a crash here, GitHub stops it by itself.
    # A large app fills the line, and an answer can then take minutes. So the connection gives up after ten minutes and not after 90 s.
    tunnel_port=$((RANDOM % 20000 + 20000))
    gh codespace ssh -c "$space" -- -o ServerAliveInterval=30 -o ServerAliveCountMax=20 -o ExitOnForwardFailure=yes -L "$tunnel_port:127.0.0.1:5037" \
        'for _ in $(seq 90); do sleep 60; uptime; done' > /dev/null 2>&1 < /dev/null & tunnel=$!
    export ADB_SERVER_SOCKET=tcp:127.0.0.1:$tunnel_port
    for _ in $(seq 30); do (exec 3<>"/dev/tcp/127.0.0.1/$tunnel_port") 2>/dev/null && break; sleep 1; done
    adb shell true || { echo "The cloud phone cannot be reached."; exit 1; }
    release "$cloud-boot-$space" $$
}
stop_cloud() {
    on "cd /workspaces/readonmob && bash .devcontainer/phone.sh stop ${ANDROID_SERIAL#*-}" > /dev/null 2>&1
    [[ $tunnel ]] && kill "$tunnel" 2>/dev/null
}
rest_cloud() { # Stops the codespace two minutes after the last turn, unless a new one has come.
    export -f cloud_idle; export cloud space
    nohup bash -c 'sleep 120; cloud_idle "$space" && gh codespace stop -c "$space"' > /dev/null 2>&1 < /dev/null &
}
free() { awk -v need="$1" '/^MemFree/ { exit !($2 / 1024 >= need) }' /proc/meminfo; }
wait_for_memory() { # Beside another job only. An emulator needs about 3.5 GB. A build mostly uses tools that are already loaded.
    local said=
    if [[ $kind == test ]]; then
        # A small emulator takes up to 3.3 GB while it starts and about 1.5 GB later.
        while { grep -qs "^build," "$build/what" || adb devices | grep -q "^emulator-"; } && ! free 2800; do
            [[ $said ]] || { echo "Waiting for memory beside another turn."; said=1; }
            sleep 3
        done
    elif [[ $kind == emulator ]]; then
        while grep -qs "^build," "$build/what" && ! free 3500; do
            [[ $said ]] || { echo "Waiting for memory beside: $(cat "$build/what" 2>/dev/null)"; said=1; }
            sleep 3
        done
    elif [[ $kind == build ]]; then
        # Check local memory pressure without starting ADB or connecting to a device for a host build.
        while ! free 1500 && tasklist.exe /FO CSV /NH | grep -qi '^"qemu-system-'; do
            [[ $said ]] || { echo "Waiting for memory beside: $(cat "$phone/what" 2>/dev/null)"; said=1; }
            sleep 3
        done
    fi
}
finish() {
    local lock
    [[ $started ]] && { adb emu kill >/dev/null 2>&1; wait; }
    [[ $space ]] && stop_cloud
    leave "$phone"; leave "$build"; leave "$cloud"
    for lock in "${held[@]}"; do release "$lock" $$; done
    [[ $space ]] && rest_cloud
}
trap finish EXIT; trap 'exit 130' INT TERM

case $kind in
    build) take "$build" ;;
    phone) # The owner's phone, on USB. phone.py then only works with the separate apps "Nibble Test A" and "B".
        [[ $OWNER_SAID_YES == 1 ]] || { echo "Ask the owner first. After a yes for this task, put OWNER_SAID_YES=1 before the command."; exit 2; }
        take "$locks/readonmob-owner-phone"
        mapfile -t names < <(adb devices | tr -d '\r' | awk '$2 == "device" && $1 !~ /^emulator-/ { print $1 }')
        [[ ${#names[@]} == 1 ]] || { echo "Expected one phone on USB and found ${#names[@]}. It must be unlocked, with USB debugging allowed."; exit 1; }
        export ANDROID_SERIAL=${names[0]}; "$@"; exit ;;
    cloud) start_cloud Small_Test; "$@"; exit ;;
    cloud-big) start_cloud Medium_Phone; "$@"; exit ;;
    cloud-speed) start_cloud Small_Test; "$@"; exit ;;
    test) avd=Small_Test; take_port; take "$boot" ;; # One small emulator starts at a time, because the start needs the most memory.
    # A speed run takes the emulator first, so builds go on while it waits.
    *) take "$phone"; for lock in "${slots[@]}"; do take "$lock"; done; [[ $kind == emulator ]] || take "$build" ;;
esac
wait_for_memory

if [[ $kind != build ]]; then
    # The last turn's emulator can take some seconds to shut down.
    [[ $kind == test ]] && mine="^$ANDROID_SERIAL" || mine="^emulator-"
    for _ in $(seq 30); do adb devices | grep -q "$mine" || break; sleep 1; done
    adb devices | grep -q "$mine" && { echo "An emulator that this script did not start is running. Stop it first."; exit 1; }
    # A PC that keeps its emulators in another folder names it in .git/readonmob-avd-home.
    [[ ! $ANDROID_AVD_HOME && -s $locks/readonmob-avd-home ]] && export ANDROID_AVD_HOME=$(tr -d '\r\n' < "$locks/readonmob-avd-home")
    mkdir -p scripts/out
    started=1
    "$(cygpath -u "$ANDROID_HOME")/emulator/emulator.exe" -avd $avd -port "${ANDROID_SERIAL#*-}" -read-only -no-window -no-snapshot \
        -no-audio -no-boot-anim -memory 2048 > scripts/out/turn-emulator.log 2>&1 &
    for _ in $(seq 90); do [[ $(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]] && break; sleep 2; done
    [[ $(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]] || { echo "The emulator did not start. See scripts/out/turn-emulator.log."; exit 1; }
    sleep 12
    adb shell "svc wifi disable; svc data disable; input keyevent 82"
    [[ $kind == test ]] && release "$boot" $$
fi
"$@"
exit
}
