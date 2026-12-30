#!/bin/bash
# Part of scripts/ready.sh. Proves that the look has not changed. It takes the 51 approved screens from a build and compares each one, point by point,
# with the pictures of the approved build.
#   scripts/checks/pictures.sh NAME     uses scripts/out/apks/NAME-app.apk and NAME-test.apk
# It ends with 0 only if all 51 are the same below the clock. For each other screen it saves the approved app picture, the new
# one and their difference side by side in scripts/out/pictures/NAME/changed. It takes its own turn on Medium_Phone.
# After a change of looks that the owner approved, copy the new picture over the one in scripts/out/golden51 in the main folder.
cd "$(git rev-parse --show-toplevel)" || exit 2
if [[ $1 != --inside ]]; then
    [[ $1 && -f scripts/out/apks/$1-app.apk && -f scripts/out/apks/$1-test.apk ]] || { echo "usage: pictures.sh NAME. Build it first: scripts/build.sh ${1:-NAME}"; exit 2; }
    mkdir -p "scripts/out/pictures/$1"
    scripts/turn.sh emulator bash scripts/checks/pictures.sh --inside "$1" > "scripts/out/pictures/$1/run.log" 2>&1 || { grep -E "MISSING|MESSAGE|Error|did not" "scripts/out/pictures/$1/run.log"; echo "Not every picture was taken. See scripts/out/pictures/$1/run.log"; exit 1; }
    main=$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")
    exec python -X utf8 scripts/checks/pictures.py "$main/scripts/out/golden51" "scripts/out/pictures/$1"
fi
shift
export MSYS_NO_PATHCONV=1
H=$(cygpath -m "$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")"); K=scripts/out/apks; O=scripts/out/pictures/$1; P=dev.readonmob.reader; A="adb -s $ANDROID_SERIAL"
approved=$H/docs/design/identity/approved; phone=/sdcard/Android/data/$P/files; covers=/data/local/tmp/all51-covers; s=$SECONDS
folders="books-pictures sharing-pictures journal-pictures dressing all51"
for f in "$K/$1-app.apk" "$K/${2:-$1}-test.apk"; do [[ -f $f ]] || { echo "missing: $f"; exit 2; }; done
$A install -r --no-incremental "$K/$1-app.apk" | tail -1; $A install -r --no-incremental "$K/${2:-$1}-test.apk" | tail -1
$A shell "mkdir -p $covers"; $A push "$H/scripts/out/identity/round-2/covers/." $covers | tail -1; $A shell "chmod 755 $covers; chmod 644 $covers/*"
mkdir -p "$O/app" "$O/raw"; rm -f "$O"/app/*.png "$O"/raw/*.png
for d in $folders; do $A shell "rm -rf $phone/$d"; done
# A busy phone may lay "Pixel Launcher isn't responding" over every picture. Such messages are closed and kept away here,
# and trouble says at the end if this app itself crashed or hung.
dialog() { $A shell dumpsys window windows | tr -d '\r' | grep -oE "(Application Not Responding|Application Error): [A-Za-z0-9_.]+" | sort -u; }
quiet() { # Android's own system process cannot be stopped, so its message gets a tap on Wait.
    local pkg at; $A shell "settings put global hide_error_dialogs 1"
    for pkg in $(dialog | sed 's/.*: //' | grep -v '^system$'); do echo "closing the message about $pkg"; $A shell am force-stop "$pkg"; done; sleep 1
    for _ in 1 2 3 4 5; do
        [[ $(dialog) ]] || return; echo "pressing Wait on: $(dialog)"
        at=$($A exec-out "uiautomator dump /dev/tty" | grep -oE 'text="Wait"[^>]*bounds="[^"]+"' | grep -oE '[0-9]+' | tail -4 | awk '{n[NR]=$1} END {if (NR==4) print int((n[1]+n[3])/2), int((n[2]+n[4])/2)}')
        [[ $at ]] && $A shell input tap $at; sleep 3
    done
}
trouble() {
    local left; left=$(dialog); [[ $left ]] && { echo "MESSAGE OVER THE PICTURES: $left"; covered=1; }
    $A shell "logcat -d" | grep -E "ANR in $P|FATAL EXCEPTION" -A2 | head -8
}
trap '$A shell "wm size reset; wm density reset; settings delete global hide_error_dialogs"' EXIT
$A shell "wm density 443; wm size 1080x2337; settings put system font_scale 1.0; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard"; sleep 3; $A shell logcat -c
quiet
# The pictures write "29 Dec". The app follows the phone, and an American phone writes "Dec 29", so the app gets British English here.
$A shell cmd locale set-app-locales $P --locales en-GB
run() { # CLASS and the arguments that switch it on
    local class=$1; shift; quiet; echo "$class:"
    $A shell am instrument -w "$@" -e class "$P.$class#savePictures" $P.test/androidx.test.runner.AndroidJUnitRunner | grep -E "^OK|Exception|Error|Tests run|Assum|at dev\.readonmob\.reader\." | head -10
}
run library.BooksPicturesTest -e booksPictures true
run backup.SharingSettingsPicturesTest -e sharingPictures true
run notes.JournalPicturesTest -e journalPictures true
run notes.JournalDressingPicturesTest -e dressingPictures color
run text.ReaderApprovedPicturesTest -e all51 true
run notes.NotesApprovedPicturesTest -e all51 true
run profile.ProfileApprovedPicturesTest -e all51 true
trouble
for d in $folders; do $A pull "$phone/$d/." "$O/raw" | tail -1; $A shell "rm -rf $phone/$d"; done
$A shell "rm -rf $covers"
while read -r from to; do [[ -f $O/raw/$from.png ]] && cp "$O/raw/$from.png" "$O/app/$to.png"; done <<'NAMES'
reading 01-reading-light
reading-dark 01-reading-dark
reading-cream 01-reading-cream
library 02-library-light
library-dark 02-library-dark
library-cream 02-library-cream
choose-place-light 17-finish-choose-place
landed-light 17-finish-landed
book-page-light 18-book-page
first-time-light 22-first-time
add-book-light 23-add-book
add-book-failed-light 23-add-book-failed
arrange-light 24-arrange-shelves
quote-cloth 27-quote-cloth
quote-book 27-quote-book
quote-marked 27-quote-marked
settings 28-settings
backup 29-backup
restore 29-restore
NAMES
missing=0
gone=" 10-journal-wheel-cloth 10-journal-wheel-stamp 11-journal-stickers 26-badges 26-sticker-packs " # The app no longer has these screens.
for f in "$approved"/*.jpg; do
    n=$(basename "$f" .jpg); [[ $gone == *" $n "* ]] && continue; [[ -f $O/app/$n.png ]] || { [[ -f $O/raw/$n.png ]] && cp "$O/raw/$n.png" "$O/app/$n.png"; } || { echo "MISSING $n"; missing=$((missing+1)); }
done
echo "$(ls "$O/app" | grep -c png) of $(ls "$approved" | grep -c jpg) pictures in $O/app, $missing missing, after $((SECONDS-s)) s"
[[ $missing == 0 && ! $covered ]]
