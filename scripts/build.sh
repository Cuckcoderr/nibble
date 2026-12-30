#!/bin/bash
# Builds this checkout and keeps the files, so a later build cannot replace them while a test still runs.
#   scripts/build.sh NAME            the debug app and its tests: scripts/out/apks/NAME-app.apk and NAME-test.apk
#   scripts/build.sh NAME release    also the release app for speed runs: scripts/out/apks/NAME-release.apk
#   scripts/build.sh NAME copy       only the same app as "Nibble Test A" and "B", for the owner's phone: NAME-a-app.apk, NAME-a-release.apk and so on
#   scripts/build.sh NAME smoke      debug app and tests with a separate application ID for the emulator
# It takes its own build turn. Do not put it in one. It builds the checkout it is started in.
self=$(cd "$(dirname "$0")" && pwd)/build.sh
cd "$(git rev-parse --show-toplevel)" || exit 2
if [[ $1 != --inside ]]; then
    [[ $1 =~ ^[A-Za-z0-9._-]+$ ]] || { echo "usage: build.sh NAME [release|copy|smoke]"; exit 2; }
    [[ -z $2 || $2 == release || $2 == copy || $2 == smoke ]] || { echo "Unknown build mode: $2"; exit 2; }
    [[ $2 == copy ]] && { scripts/turn.sh build bash "$self" --inside "$1" copy a && exec scripts/turn.sh build bash "$self" --inside "$1" copy b; exit 1; }
    exec scripts/turn.sh build bash "$self" --inside "$@"
fi
name=$2; keep=$PWD/scripts/out/apks; log=$PWD/scripts/out/build-$name.log; mkdir -p "$keep"; s=$SECONDS
tasks=":app:assembleDebug :app:assembleDebugAndroidTest"; [[ $3 == release ]] && tasks+=" :app:assembleRelease"
[[ $3 == smoke ]] && tasks+=" -PreaderSmoke=true"
if [[ $3 == copy ]]; then
    name+=-$4; export TEST_COPY_SIDE=$4; checks=$(cygpath -m "$(dirname "$self")/checks"); export TEST_COPY_WORDS=$checks/test-copy
    tasks="--init-script $checks/test-copy.gradle :app:assembleDebug :app:assembleRelease"
fi
cd android && ./gradlew.bat $tasks -q > "$log" 2>&1 || { grep -E "^e: |What went wrong" -A4 "$log" | head -30; echo "Not built. See $log"; exit 1; }
out=app/build/outputs/apk
cp $out/debug/app-debug.apk "$keep/$name-app.apk" || exit 1
[[ $3 == copy ]] || cp $out/androidTest/debug/app-debug-androidTest.apk "$keep/$name-test.apk" || exit 1
if [[ $3 == release || $3 == copy ]]; then # Signed with the debug key of this PC, so it can replace the debug app on a test phone.
    tools=$(ls -d "$(cygpath -u "$ANDROID_HOME")"/build-tools/* | tail -1)
    key=$(ls "$(cygpath -u "${ANDROID_USER_HOME:-$USERPROFILE/.android}")/debug.keystore" "$(cygpath -u "$USERPROFILE")/.android/debug.keystore" 2>/dev/null | head -1)
    MSYS_NO_PATHCONV=1 cmd /c "$(cygpath -w "$tools/apksigner.bat") sign --v4-signing-enabled false --ks $(cygpath -w "$key") --ks-pass pass:android --out $(cygpath -w "$keep/$name-release.apk") $(cygpath -w "$PWD/$(ls $out/release/*.apk | head -1)")" < /dev/null || exit 1
fi
if [[ $3 == smoke ]]; then
    echo smoke > "$keep/$name.tree"
elif [[ $3 != copy ]]; then # scripts/ready.sh reads which app code this build holds.
    code=$(git rev-parse HEAD:android); [[ $(git status --porcelain -- .) ]] && code=changed
    echo "$code${3:+ release}" > "$keep/$name.tree"
fi
echo "Built $name from $(git rev-parse --short HEAD)$(git diff --quiet HEAD -- . || echo ' with uncommitted changes') in $((SECONDS - s)) s."
