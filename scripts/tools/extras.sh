#!/bin/bash
# extras.sh NAME [TESTS]: saves the plain parts of Settings, Notes and Search that no approved picture shows as
# scripts/out/all51/extras/<name>.png, and joins them into extras-settings.jpg, extras-notes.jpg and extras-search.jpg there.
# It installs apks/NAME-app.apk and apks/TESTS-test.apk. TESTS is NAME when left out.
#   PC:    scripts/turn.sh emulator bash scripts/tools/extras.sh NAME [TESTS]
#   cloud: scripts/turn.sh cloud-big bash scripts/tools/with-books.sh bash scripts/tools/extras.sh NAME [TESTS]
export MSYS_NO_PATHCONV=1
[[ $1 && $ANDROID_SERIAL ]] || { echo "usage, inside a turn: extras.sh NAME [TESTS]"; exit 2; }
H=$(cygpath -m "$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")"); K=$H/scripts/out/identity-build/apks; O=$H/scripts/out/all51/extras; P=dev.readonmob.reader; A="adb -s $ANDROID_SERIAL"
phone=/sdcard/Android/data/$P/files/extras; covers=/data/local/tmp/all51-covers; s=$SECONDS
for f in "$K/$1-app.apk" "$K/${2:-$1}-test.apk"; do [[ -f $f ]] || { echo "missing: $f"; exit 2; }; done
$A install -r --no-incremental "$K/$1-app.apk" | tail -1; $A install -r --no-incremental "$K/${2:-$1}-test.apk" | tail -1
$A shell "mkdir -p $covers"; $A push "$H/scripts/out/identity/round-2/covers/." $covers | tail -1; $A shell "chmod 755 $covers; chmod 644 $covers/*; rm -rf $phone"
mkdir -p "$O"; rm -f "$O"/{settings,notes,search}-*.png "$O"/extras-{settings,notes,search}.jpg # only pictures of an earlier run of this script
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
fail=0
for class in backup.SettingsExtraPicturesTest notes.NotesExtraPicturesTest; do
    quiet; echo "$class:"
    out=$($A shell am instrument -w -e extras true -e class "$P.$class#savePictures" $P.test/androidx.test.runner.AndroidJUnitRunner)
    grep -E "^OK|Exception|Error|Tests run|\.kt:" <<< "$out" | head -8; grep -q "^OK" <<< "$out" || fail=1
done
trouble
$A pull "$phone/." "$O" | tail -1; $A shell "rm -rf $phone $covers"
python - "$O" <<'PY'
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
out = Path(sys.argv[1]); font = ImageFont.truetype('C:/Windows/Fonts/segoeui.ttf', 17)
W, H, GAP, TOP, COLUMNS = 390, 844, 24, 34, 5
for part in ('settings', 'notes', 'search'):
    files = sorted(out.glob(part+'-*.png'))
    if not files: print('no pictures for', part); continue
    rows = -(-len(files)//COLUMNS); cols = min(COLUMNS, len(files))
    sheet = Image.new('RGB', (GAP+cols*(W+GAP), GAP+rows*(TOP+H+GAP)), (205, 205, 205)); d = ImageDraw.Draw(sheet)
    for i, f in enumerate(files):
        x, y = GAP+i%COLUMNS*(W+GAP), GAP+i//COLUMNS*(TOP+H+GAP)
        d.text((x, y+4), f.stem, (20, 20, 20), font); sheet.paste(Image.open(f).convert('RGB').resize((W, H), Image.LANCZOS), (x, y+TOP))
    sheet.save(out/f'extras-{part}.jpg', quality=92); print(f'extras-{part}.jpg', len(files), 'pictures')
PY
echo "done after $((SECONDS-s)) s"; [[ $covered ]] && fail=1; exit $fail
