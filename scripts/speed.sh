#!/bin/bash
# Compares the speed of two release builds, action by action, or shows why one action is slow.
#   scripts/speed.sh OLD NEW [WHERE] [ROUNDS] ["GROUP GROUP"]
#     GROUP is start, lists, book, hold, quote, panels, tabs, journal, settings, moves, library or cover. Left out: all. Name only what your change can touch.
#   scripts/speed.sh NAME why "ACTION ACTION" [WHERE]   names the slowest work in open, turn, hold, quote, chapters, notes, lookup, journal, write, profile, settings or aa
#   scripts/speed.sh NAME profile              records which code a reader needs, in android/app/src/main/baseline-prof.txt. On this PC only
#   It uses scripts/out/apks/NAME-release.apk of both, and OLD-app.apk or NEW-app.apk
#   WHERE is cloud (two cloud phones at once, and the PC stays free), pc (Medium_Phone, alone on the PC) or all. Left out: cloud, or pc while the owner has switched the cloud off.
#   WHERE is phone for the owner's phone, only after a yes for that task: OWNER_SAID_YES=1 scripts/speed.sh OLD NEW phone
#     OLD stands beside NEW as "Nibble Test A" and "B". Make them with scripts/build.sh NAME copy. Each is installed once, because
#     Play Protect may ask the owner about every install. Only the owner answers it. The phone must be unlocked and untouched.
#   scripts/speed.sh NAME "" [WHERE] [ROUNDS] ["GROUP"]   only the numbers of one build, to find out what is slow
#   scripts/speed.sh OLD,OLDER NEW pc         several older builds in the same turns, with one table for each. Not on the owner's phone
# Each phone compares the new build with the old one on itself, in turns. Each phone must pass separately.
# PICTURES=1 before the command measures two invented books, with and without large pictures, in place of the library. Its numbers
#   take the place of the others in scripts/out/speed/OLD-NEW, so keep those first.
# Never compare the milliseconds of two phones. It ends with 0 only if nothing is slower. It takes its own turns.
{ # Bash reads up to the last bracket before it starts, so this file may change while it runs.
cd "$(git rev-parse --show-toplevel)" || exit 2
old=$1; new=$2; where=$3; what=${5:-start lists book hold quote panels tabs journal settings moves library cover}; [[ $new == profile ]] && { what=profile; set -- "$1" "" pc 1; new=; where=pc; }; [[ $new == why ]] && { new=; where=$4; what="why $3"; set -- "$1" "" "$where" 1; }; [[ $where ]] || { where=cloud; [[ -f $(git rev-parse --git-common-dir)/readonmob-cloud-off ]] && where=pc; }; rounds=${4:-2}; places=()
[[ $where == phone ]] && a=-a b=-b || a= b=
[[ $old == *,* && ( $where == phone || ! $new || $PICTURES ) ]] && { echo "Several older builds need a NEW, and run on cloud or pc without PICTURES."; exit 2; }
IFS=, read -ra olds <<< "$old"; apps=("${olds[@]/%/$a}" ${new:+"$new$b"})
for f in "${apps[@]}"; do name=${f%"$a"}; f=scripts/out/apks/$f-release.apk; [[ $name && -f $f ]] || { echo "usage: speed.sh OLD NEW [cloud|pc|all] [ROUNDS]. Missing: $f. Make it with: scripts/build.sh ${name:-NAME} $([[ $a ]] && echo copy || echo release)"; exit 2; }; done
apps=("${apps[@]/#/scripts/out/apks/}"); apps=("${apps[@]/%/-release.apk}")
[[ $where =~ ^(cloud|pc|all|phone)$ && $rounds =~ ^[12]$ ]] || { echo "WHERE is cloud, pc, all or phone, and ROUNDS is 1 or 2."; exit 2; }
[[ $what == why* || $what == profile ]] || for word in $what; do [[ $word =~ ^(start|lists|book|hold|quote|panels|tabs|journal|settings|moves|library|cover)$ ]] || { echo "No group is called $word."; exit 2; }; done
[[ $what != why* || $what =~ ^why(\ (open|turn|hold|quote|chapters|notes|lookup|journal|write|profile|settings|aa))+$ ]] || { sed -n 6p "$0"; exit 2; }
[[ $where =~ ^(cloud|all)$ ]] && places+=(cloud-1 cloud-2); [[ $where =~ ^(pc|all)$ ]] && places+=(pc); [[ $where == phone ]] && places+=(phone)
export MSYS_NO_PATHCONV=1; . scripts/checks/cloud.sh; out=scripts/out/speed/${old//,/-}${new:+-$new}; mkdir -p "$out"
batch() {
    local suffix=$1 what=$2 place turn one code
    local outputs=()
    for place in "${places[@]}"; do
        outputs+=("$place$suffix")
        rm -f "$out/$place$suffix.json" || exit 1
        case $place in pc) turn=speed ;; phone) turn=phone ;; *) turn=cloud-speed ;; esac
        TURN=$turn on_cloud "$out/$place$suffix.log" scripts/checks/speed.py "$place$suffix" "$rounds" "$what" "${apps[@]}" &
    done
    wait
    for place in "${outputs[@]}"; do show_log "$out/$place.log" "^RESULT speed|FATAL" || bad=1; done
    if [[ $what == why* || $what == profile ]]; then
        grep -vE "^RESULT|^Waiting" "$out/${places[0]}.log"
        exit $bad
    fi
    : > "$out/score$suffix.txt"
    for one in "${olds[@]}"; do
        OLD=$one python -X utf8 scripts/checks/score.py "$old" "$new" "${outputs[@]}" >> "$out/score$suffix.txt"
        code=$?
        (( code == 0 || (code == 3 && ! retrying) )) || bad=1
    done
    cat "$out/score$suffix.txt"
}
bad=0; retrying=0
batch "" "$what"
retry=$(awk '/^RETRY / {print $2}' "$out/score.txt" | sort -u | paste -sd' ')
if [[ $retry ]]; then
    echo "Repeating unclear groups once: $retry"
    retrying=1
    batch -retry "$retry"
fi
exit $bad
}
