#!/bin/bash
# The everyday check. Unit tests first, then only the phone tests you need. It prints a few lines, and the rest is in scripts/out/check.log.
#   scripts/check.sh                   compiles, and runs the unit tests of the packages changed since main
#   scripts/check.sh fast              plain host tests without Robolectric or stress cases
#   scripts/check.sh host              every host test including Room and Robolectric
#   scripts/check.sh notes text        the unit tests of these packages
#   scripts/check.sh smoke             five journeys on a fresh local emulator
#   scripts/check.sh phone             changed packages, then up to 6 phone test classes that use the changed code
#   scripts/check.sh phone NAME...     the same, then these phone test classes. A package such as data means all its classes
#   scripts/check.sh all               every unit test, the code rules and Android Lint. scripts/ready.sh runs this before a merge
# It takes its own turns. The full phone tests, the pictures and the long checks belong to scripts/ready.sh.
{ # Bash reads up to the last bracket before it starts, so this file may change while it runs.
cd "$(git rev-parse --show-toplevel)" || exit 2
P=dev.readonmob.reader; java=dev/readonmob/reader; phone_tests=android/app/src/androidTest/java/$java; mkdir -p scripts/out

if [[ $1 == --gradle ]]; then # Inside a build turn: the Gradle tasks
    shift; cd android && ./gradlew.bat "$@" -q > ../scripts/out/check.log 2>&1; bad=$?
    [[ $bad == 0 ]] && exit 0
    grep -E "^e: |What went wrong|: Error: " ../scripts/out/check.log | cut -c1-240 | head -12
    grep -B1 -h "<failure" app/build/test-results/testDebugUnitTest/*.xml 2>/dev/null | grep -oE 'testcase name="[^"]*"|failure message="[^"]{0,160}' | head -12
    exit $bad
fi
if [[ $1 == smoke ]]; then
    [[ $# == 1 ]] || { echo "usage: scripts/check.sh smoke"; exit 2; }
    python -B scripts/checks/test_reader_smoke.py || exit 1
    scripts/build.sh journeys smoke || exit 1
    exec scripts/turn.sh emulator bash scripts/check.sh --smoke
fi
if [[ $1 == --smoke ]]; then
    [[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]] || { echo "Smoke tests require the local emulator."; exit 2; }
    note="$P.notes.NoteWithMarkTest#aNoteOnChosenWordsBringsItsMarkAndASecondNoteLeavesThatLinkAlone"
    backup="$P.backup.LocalBackupManagerTest#exportsAndRestoresTwiceIdempotentlyWithEpubsAndDeduplicatedCredit"
    for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
        adb -s "$ANDROID_SERIAL" shell settings put global "$scale" 0 || exit 1
    done
    adb -s "$ANDROID_SERIAL" logcat -c || exit 1
    bash scripts/check.sh --phone "$note,$backup" smoke
    status=$?
    python -B -W error scripts/checks/reader_smoke.py --check-errors || exit 1
    (( status == 0 )) || exit "$status"
    [[ $(grep -cx 'INSTRUMENTATION_STATUS_CODE: 0' scripts/out/smoke-phone.log) == 2 ]] || {
        echo "Both note and backup tests must pass without skips."; exit 1;
    }
    echo "Passed note with highlight and double restore."
    exec python -B -W error scripts/checks/reader_smoke.py
fi
if [[ $1 == --phone ]]; then # Inside a phone turn: CLASS,CLASS
    [[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]] || { echo "Phone tests require an emulator."; exit 2; }
    export MSYS_NO_PATHCONV=1; name=${3:-check}; log=scripts/out/$name-phone.log
    if [[ $name == smoke ]]; then
        P+=.smoke
        name=journeys
    fi
    for kind in app test; do adb -s "$ANDROID_SERIAL" install -r --no-incremental "scripts/out/apks/$name-$kind.apk" 2>&1 | grep -q Success || { echo "$name-$kind.apk was not installed."; exit 1; }; done
    timeout 1500 adb -s "$ANDROID_SERIAL" shell "am instrument -w -r -e class $2 $P.test/androidx.test.runner.AndroidJUnitRunner" < /dev/null 2>&1 | tr -d '\r' > "$log"
    grep -E '^OK \([1-9]' "$log" && exit 0
    grep -E '^Tests run:|^OK \(0' "$log" || echo "The phone tests did not finish."
    grep -E '^[0-9]+\) |AssertionError|shortMsg' "$log" | cut -c1-240 | head -12
    exit 1
fi

gradle() { # LABEL TASK...
    local s=$SECONDS label=$1; shift
    scripts/turn.sh build bash scripts/check.sh --gradle "$@" || { echo "FAILED  $label. See scripts/out/check.log"; exit 1; }
    echo "passed  $label, $((SECONDS - s)) s"
}
build=
if [[ $1 == --selected ]]; then
    build=$2; shift 2
    # Include package tests as well as tests elsewhere that refer to the changed code.
    selected=("$@")
    set -- phone
else
    python -B scripts/checks/format_sources.py || exit 1
    python -B scripts/checks/links.py || exit 1
fi
if [[ $1 == fast && $# == 1 ]]; then
    base=$(git merge-base main HEAD) || exit 1
    changed=$(git diff --no-renames --name-only "$base" && git ls-files --others --exclude-standard) || exit 1
    if [[ $changed ]] && ! grep -qvE '\.md$' <<< "$changed" && ! grep -q '^android/app/src/main/assets/' <<< "$changed"; then
        echo "Documents only. Formatting and local links passed."
        exit 0
    fi
fi
if [[ $1 == fast || $1 == host ]]; then
    [[ $# == 1 ]] || { echo "usage: scripts/check.sh fast|host"; exit 2; }
    options=()
    [[ $1 == fast ]] && options+=(-PfastHost=true)
    gradle "$1 tests" :app:testDebugUnitTest "${options[@]}"
    exit
fi
compile=(:app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest)
[[ $1 == all ]] && { gradle "every unit test, code rules and Lint" "${compile[@]}" :app:lintDebug; exit; }

phone=; [[ $1 == phone ]] && { phone=1; shift; }
files=$( { git diff --no-renames --name-only "$(git merge-base main HEAD)"; git ls-files --others --exclude-standard; } | grep '^android/' | sort -u)

classes=()
if [[ $phone && $# -gt 0 ]]; then
    for name in "$@"; do
        if [[ $name == [a-z]* && -d $phone_tests/$name ]]; then found=$(grep -rl "@Test" "$phone_tests/$name"); else found=$(find "$phone_tests" -name "${name##*.}.kt"); fi
        [[ $found ]] || { echo "No phone test is called $name."; exit 2; }
        classes+=($found)
    done
elif [[ $phone ]]; then
    # Changed phone tests come first. Then the tests that name most of what the changed app files declare.
    words=$(for file in $(grep "^android/app/src/main/java/.*\.kt$" <<< "$files"); do
        [[ -f $file ]] && { basename "$file" .kt; sed -nE 's/^(internal |data |sealed |enum |value |abstract |open )*(class|object|interface|fun) (<[^>]*> )?([A-Za-z0-9<>?]+\.)?([A-Za-z0-9]{6,}).*/\5/p' "$file"; }; done | sort -u)
    mapfile -t classes < <({ for file in $(grep "^$phone_tests/" <<< "$files"); do [[ -f $file ]] && grep -q "@Test" "$file" && echo "9999 $file"; done
        [[ $words ]] && grep -rowFf <(echo "$words") --include=*.kt "$phone_tests" | sort -u | cut -d: -f1 | uniq -c; } |
        sort -k1,1nr -k2 | awk '!seen[$2]++ && $2 !~ /PicturesTest/ { print $2 }' | xargs -r grep -l "@Test") # Picture tests only run inside ready.sh.
    if [[ $build ]]; then
        for package in "${selected[@]}"; do
            [[ -d $phone_tests/$package ]] || continue
            mapfile -t -O "${#classes[@]}" classes < <(grep -rl --include='*.kt' '@Test' "$phone_tests/$package" | grep -v PicturesTest)
        done
    fi
    [[ ! $build ]] && (( ${#classes[@]} > 6 )) && { echo "Left for the merge check: $((${#classes[@]} - 6)) more phone test classes that use the changed code."; classes=("${classes[@]:0:6}"); }
fi

if [[ ! $build ]]; then
    all=
    if [[ ! $phone && $# -gt 0 ]]; then
        packages=("$@"); for p in "$@"; do [[ -d android/app/src/test/java/$java/$p ]] || { echo "No package with unit tests is called $p."; exit 2; }; done
    else
        mapfile -t packages < <({ echo "$files"; [[ $files ]] || printf '%s\n' "${classes[@]}"; } | sed -nE "s|^android/app/src/[A-Za-z]+/java/$java/([a-z]+)/.*|\1|p" | sort -u)
        # A shared file, a resource or a build file can change any screen.
        [[ $files ]] && grep -qvE "^android/app/src/[A-Za-z]+/java/$java/[a-z]+/" <<< "$files" && all=1
        [[ $files || ${#classes[@]} -gt 0 ]] || { echo "Nothing under android/ has changed since main."; exit 0; }
    fi
    tests=(); [[ $all ]] || { for p in "${packages[@]}"; do tests+=(--tests "$P.$p.*"); done; tests+=(--tests "*ArchitectureGuardrailsJvmTest"); }
    gradle "unit tests: ${all:+all, because a shared file changed}$([[ $all ]] || echo "${packages[*]}")" "${compile[@]}" "${tests[@]}"
fi
[[ $phone ]] || exit 0
(( ${#classes[@]} )) || { echo "No phone test names the changed code directly. If the change needs one, name it: scripts/check.sh phone NAME"; exit 0; }
names=$(printf '%s\n' "${classes[@]}" | sort -u | sed -E 's|.*/java/||; s|\.kt$||; s|/|.|g' | paste -sd,)
echo "On a phone: $(sed "s/$P\.//g; s/,/, /g" <<< "$names")"
[[ $build ]] || scripts/build.sh check > scripts/out/check-build.log 2>&1 || { tail -8 scripts/out/check-build.log; exit 1; }
turn=cloud; [[ -f $(git rev-parse --git-common-dir)/readonmob-cloud-off ]] && turn=test
s=$SECONDS; scripts/turn.sh $turn bash scripts/check.sh --phone "$names" "${build:-check}" > scripts/out/check-turn.log 2>&1; bad=$?
grep -vE "^Waiting|^The last turn" scripts/out/check-turn.log | tail -14
[[ $bad == 0 ]] && echo "passed  phone tests, $((SECONDS - s)) s with the start of the phone" || echo "FAILED  phone tests. See scripts/out/${build:-check}-phone.log"
exit $bad
}
