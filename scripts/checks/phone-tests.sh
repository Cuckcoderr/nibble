#!/bin/bash
# Part of scripts/ready.sh. Runs every phone test on small phones, in parts at the same time. It exits with 0 only if every part ran to
# its end and no test failed. The results are in scripts/out/cloud-suite: all.list has one line for each test, with 0 for
# passed, -3 or -4 for skipped, and -1 or -2 for failed.
#   scripts/checks/phone-tests.sh APP.apk TEST.apk
# Build both files in a build turn and give each worktree's own copies, so a later build cannot replace them halfway.
cd "$(git rev-parse --show-toplevel)" || exit 2
out=scripts/out/cloud-suite; parts=4; turn=cloud; limit=1500
# With the cloud phones switched off, two parts run on this PC, one on each emulator.
[[ -f $(git rev-parse --git-common-dir)/readonmob-cloud-off ]] && { turn=test; limit=5400; parts=2; }
if [[ $1 == part ]]; then # Inside a cloud turn: part NUMBER APP TEST
    export MSYS_NO_PATHCONV=1
    [[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]] || exit 2
    for apk in "$3" "$4"; do
        adb -s "$ANDROID_SERIAL" install -r --no-incremental "$apk" | grep -q Success || exit 1
    done
    adb -s "$ANDROID_SERIAL" shell "settings put system accelerometer_rotation 0; settings put system user_rotation 0"; adb -s "$ANDROID_SERIAL" logcat -c
    # A part takes about 6 minutes. The limit ends one whose connection died.
    timeout $limit adb -s "$ANDROID_SERIAL" shell "am instrument -w -r -e numShards $parts -e shardIndex $2 dev.readonmob.reader.test/androidx.test.runner.AndroidJUnitRunner" < /dev/null \
        2>&1 | tr -d '\r' > "$out/part-$2.log"
    adb -s "$ANDROID_SERIAL" logcat -d -s AndroidRuntime:E ReadOnMob:E | tr -d '\r' | grep -v "^-----" > "$out/errors-$2.log"
    exit 0
fi
[[ -f $1 && -f $2 ]] || { echo "usage: phone-tests.sh APP.apk TEST.apk"; exit 2; }
mkdir -p $out; rm -f $out/part-?.log $out/errors-?.log $out/turn-?.log $out/all.list
for ((i = 0; i < parts; i++)); do scripts/turn.sh $turn bash scripts/checks/phone-tests.sh part $i "$1" "$2" > $out/turn-$i.log 2>&1 & done
wait
bad=0
for ((i = 0; i < parts; i++)); do
    grep -qE "^OK \(" "$out/part-$i.log" 2>/dev/null || { echo "Part $i did not finish. Its turn ended with:"; tail -5 $out/turn-$i.log; bad=1; }
    grep -E "shortMsg|^[0-9]+\) " "$out/part-$i.log" 2>/dev/null
    [[ -s $out/errors-$i.log ]] && { echo "Part $i logged errors:"; head -5 "$out/errors-$i.log"; }
done
cat $out/part-?.log | awk '
    /^INSTRUMENTATION_STATUS: class=/ { class = substr($0, 31) }
    /^INSTRUMENTATION_STATUS: test=/ { test = substr($0, 30) }
    /^INSTRUMENTATION_STATUS_CODE: / && $2 != 1 { print class "#" test, $2 }' | sort > $out/all.list
failed=$(grep -cE -- ' -[12]$' $out/all.list)
echo "$(wc -l < $out/all.list) tests: $(grep -c ' 0$' $out/all.list) passed, $(grep -cE -- ' -[34]$' $out/all.list) skipped, $failed failed"
[[ $bad == 0 && $failed == 0 ]] && grep -q " 0$" "$out/all.list"
