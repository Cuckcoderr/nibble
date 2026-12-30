#!/bin/bash
# scripts/ready.sh NAME [OLD]          before a merge
# scripts/ready.sh NAME ci             after a merge
# scripts/ready.sh NAME full [OLD]     only when the owner asks. Nothing else starts or requires it
# scripts/ready.sh NAME only PART [MORE...]   repeat one part on a kept build
# scripts/ready.sh --plan < paths.txt  show extra checks without building
# AGAIN=1 ignores remembered passes. Logs are in scripts/out/ready/NAME.
{ # Bash reads up to the last bracket before it starts, so this file may change while it runs.
cd "$(git rev-parse --show-toplevel)" || exit 2
[[ $1 == --plan ]] && exec python -B scripts/checks/ready_plan.py
usage() { sed -n '2,6p' "$0"; exit 2; }
name=$1; old=; only=; mode=merge
case $2 in
    only) only=$3; more=("${@:4}"); [[ $only =~ ^(unit|smoke|phone|selected|pictures|upgrade|hunt|credit|bugs|speed)$ ]] || usage ;;
    ci) mode=ci; (( $# == 2 )) || usage ;;
    full) mode=full; old=$3; (( $# <= 3 )) || usage ;;
    *) old=$2; (( $# <= 2 )) || usage ;;
esac
[[ $name =~ ^[A-Za-z0-9_-][A-Za-z0-9._-]*$ && $name != journeys && $name != smoke && $old =~ ^[A-Za-z0-9._-]*$ ]] || usage
export MSYS_NO_PATHCONV=1; . scripts/checks/cloud.sh
apks=scripts/out/apks; app=$apks/$name-app.apk; out=scripts/out/ready/$name; mkdir -p "$out"; began=$SECONDS

upgrade() {
    local at=scripts/out/upgrade/$name log logs=() last half part bad=0
    mkdir -p "$at"
    python -X utf8 scripts/checks/old_data.py "$at/data" > "$at/data.txt" || { cat "$at/data.txt"; return 1; }
    grep "no invented rows" "$at/data.txt"
    last=$(ls android/app/schemas/dev.readonmob.reader.data.ReaderDatabase | sed 's/.json//' | sort -n | tail -1); half=$((last / 2))
    for part in "versions $(seq -s, 1 $half)" "versions $(seq -s, $((half + 1)) $((last - 1)))" "stops 1,$((last - 1))" "installs 9"; do set -- $part
        log=$at/$1-${2%%,*}.log; logs+=("$log")
        on_cloud "$log" scripts/checks/upgrade.py "$1" "$2" "$at/data" "$app" & done; wait
    for log in "${logs[@]}"; do show_log "$log" "^FAULT|^      |^note|^RESULT" || bad=1; done
    return $bad
}
hunt() { # [SEED] [PART]
    local seed=${1:-$((RANDOM + 1))} want=$2 at=scripts/out/hunt/$name part log logs=() bad=0
    mkdir -p "$at"
    for part in "read $seed" "stops $seed" "random $seed" "walk 0" "walk 1" "walk 2"; do
        [[ -z $want || $part == $want* ]] || continue; set -- $part
        while (( $(jobs -rp | wc -l) >= 4 )); do sleep 2; done
        log=$at/$1-$2.log; logs+=("$log")
        on_cloud "$log" scripts/checks/hunt.py "$1" "$2" "$app" & done; wait
    (( ${#logs[@]} )) || { echo "No part of the hunt is called $want."; return 2; }
    for log in "${logs[@]}"; do show_log "$log" "^FAULT|^NOTE|^      |turns\. |of [0-9]+ stops|touched$|^RESULT" || bad=1; done
    return $bad
}
part() { # PART [MORE...]
    local which=$1; shift
    case $which in
        unit) scripts/check.sh all ;;
        smoke) scripts/check.sh smoke ;;
        bugs) local action=check
            [[ $mode == full ]] && action=after-hunt
            scripts/tools/bug-log.sh "$action" "$name" 24 2 ;;
        selected) scripts/check.sh --selected "$name" "${packages[@]}" ;;
        phone) scripts/checks/phone-tests.sh "$app" "$apks/$name-test.apk" ;;
        pictures) scripts/checks/pictures.sh "$name" ;;
        upgrade) upgrade ;;
        hunt) hunt "$@" ;;
        credit) mkdir -p scripts/out/credit; scripts/turn.sh emulator python -X utf8 scripts/checks/credit.py "$app" "$@" ;;
        speed) scripts/speed.sh "$1" "$name" ;;
    esac
}

if [[ $only ]]; then
    if [[ $only == selected ]]; then
        [[ -f $out/plan ]] || { echo "No saved phone selection for $name."; exit 2; }
        mapfile -t packages < <(sed -n 's/^package-\([^ ]*\) .*/\1/p' "$out/plan")
    fi
    [[ $only == unit || $only == smoke || -f $app ]] || { echo "Missing: $app. Make it with: scripts/build.sh $name"; exit 2; }
    [[ $only != speed || ${more[0]} ]] || { echo "Name the old build: ready.sh $name only speed OLD"; exit 2; }
    part "$only" "${more[@]}" > "$out/$only.log" 2>&1; bad=$?
    tail -20 "$out/$only.log" | cut -c1-240; echo "$([[ $bad == 0 ]] && echo passed || echo FAILED)  $only. See $out/$only.log"
    exit $bad
fi

head=$(git rev-parse HEAD) || exit 1
clean() {
    local changes
    changes=$(git status --porcelain) && [[ -z $changes && $(git rev-parse HEAD) == "$head" ]]
}
clean || { echo "Commit first. During work use scripts/check.sh."; exit 2; }
state=$(git rev-parse --git-common-dir)/reader-checks
mkdir -p "$state/failed" || exit 1
blocked() {
    local file
    for file in "$state"/failed/*; do
        [[ -f $file ]] || continue
        echo "CI failed at ${file##*/}. Pass ci or full on a commit containing it before merging."
        return 0
    done
    return 1
}
[[ $mode == merge ]] && blocked && exit 1
if [[ $mode == ci ]]; then
    trap 'if (( $? != 0 )); then touch "$state/failed/$head"; fi' EXIT
fi
extra=(); packages=(); phone=phone; base=
if [[ $mode == merge ]]; then
    base=$(git merge-base main HEAD) || exit 1
    git diff --no-renames --name-only "$base" HEAD > "$out/files" || exit 1
    if [[ -s $out/files ]] && ! grep -qvE '\.md$' "$out/files" && ! grep -q '^android/app/src/main/assets/' "$out/files"; then
        python -B scripts/checks/format_sources.py && python -B scripts/checks/links.py || exit 1
        echo "Ready to merge: $head. Only documents changed, so only formatting and links were checked."; exit 0
    fi
    python -B scripts/checks/ready_plan.py < "$out/files" > "$out/plan" || exit 1
    phone=selected
    while read -r check reason; do
        echo "$check because of $reason"
        case $check in
            all-phone) phone=phone ;;
            package-*) packages+=("${check#package-}") ;;
            *) extra+=("$check") ;;
        esac
    done < "$out/plan"
    if [[ $phone == selected ]]; then echo "CI will run the remaining phone tests."
    else echo "All phone tests selected. CI will repeat them after the merge."; fi
elif [[ $mode == full ]]; then
    extra=(pictures upgrade hunt credit)
fi
baseline=
if [[ $old ]]; then
    [[ $old != "$name" ]] || { echo "OLD must be a different build."; exit 2; }
    baseline=$(git hash-object "$apks/$old-release.apk") || exit 1
elif [[ $mode != ci ]]; then
    full_arg=; [[ $mode == full ]] && full_arg="full "
    echo "Speed: start, scroll, open a book and turn passages. Run scripts/ready.sh $name ${full_arg}OLD."
fi
# Include tests, scripts, reference pictures, the merge base and the actual comparison APK.
tree=$(git rev-parse HEAD^{tree}) || exit 1
fixtures=$(python -B scripts/checks/ready_inputs.py) || exit 1
key=$(printf '%s\n' "$tree" "$fixtures" "$mode" "$base" "$baseline" "${PICTURES:-0}" | git hash-object --stdin) || exit 1
passed=scripts/out/ready/passed/$key
mkdir -p "$passed" || exit 1
failed=0
check() { # PART [MORE...]. Its mark names the old build too, so another OLD is measured again.
    local s=$SECONDS mark=$passed/$(IFS=-; echo "$*")
    [[ -f $mark && $AGAIN != 1 ]] && { echo "passed  $1 before, $(cat "$mark")"; return 0; }
    rm -f "$mark" || return 1
    if part "$@" > "$out/$1.log" 2>&1 && clean; then
        date '+%d %B %H:%M' > "$mark"; echo "passed  $1, $(((SECONDS - s) / 60)) min"; return 0
    fi
    echo "FAILED  $1. See $out/$1.log"; tail -4 "$out/$1.log" | cut -c1-200; return 1
}
step() { # Runs these parts at the same time and stops if one failed.
    local which jobs=() job
    for which in "$@"; do check $which & jobs+=($!); done
    for job in "${jobs[@]}"; do wait "$job" || failed=1; done
    [[ $failed == 0 ]] || { echo "Not ready, after $(((SECONDS - began) / 60)) min. Repair it with check.sh and \"only\", commit, and start this again."; exit 1; }
}

step unit
scripts/build.sh "$name" ${old:+release} > "$out/build.log" 2>&1 || { echo "FAILED  build"; tail -6 "$out/build.log"; exit 1; }
[[ $mode == ci ]] || step smoke
step "$phone"
step "${extra[@]}"
[[ $mode == full ]] && step bugs
[[ $old ]] && step "speed $old"
clean || { echo "The checkout changed during the checks."; exit 1; }
[[ $(python -B scripts/checks/ready_inputs.py) == "$fixtures" ]] || { echo "Test inputs changed during the checks."; exit 1; }
if [[ $mode == merge ]]; then
    blocked && exit 1
    echo "Ready to merge: $head"
else
    for file in "$state"/failed/*; do
        [[ -f $file ]] && git merge-base --is-ancestor "${file##*/}" "$head" && rm -f "$file"
    done
    # A later full run or CI invocation must actually exercise the app.
    rm -f "$passed"/{unit,smoke,phone,pictures,upgrade,hunt,credit,bugs,speed-*}
    echo "$mode passed at $head"
fi
}
