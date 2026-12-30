#!/bin/bash
# Goes through every page, touches every control and times each touch: the first change, when the page stands still, late frames.
#   OWNER_SAID_YES=1 scripts/tools/survey.sh NAME phone [MINUTES]   the owner's phone, only after a yes. Make the app: scripts/build.sh NAME copy
#   scripts/tools/survey.sh NAME [cloud|test] [MINUTES]             a test phone, with scripts/out/apks/NAME-release.apk
# CONTINUE=1 before the command goes on where the last run of NAME stopped.
# CONTINUE=1 AGAIN=1 repeats the slowest touches of the finished tour twice each and adds them to its list.
# TURN=1 also turns a test phone on its side and back on every page. A line TURN names what is gone after it, for a person to judge.
# The touches are in scripts/out/survey/NAME/touches.json, with a picture of every page. It only looks. It fixes and compares nothing.
{ # Bash reads up to the last bracket before it starts, so this file may change while it runs.
cd "$(git rev-parse --show-toplevel)" || exit 2
turn=${2:-cloud}; [[ -z $2 && -f $(git rev-parse --git-common-dir)/readonmob-cloud-off ]] && turn=test; minutes=${3:-45}; [[ $turn == phone ]] && file=$1-a || file=$1
[[ $1 && -f scripts/out/apks/$file-release.apk && $turn =~ ^(phone|cloud|test)$ ]] || { echo "usage: survey.sh NAME [phone|cloud|test] [MINUTES]. It needs scripts/out/apks/$file-release.apk and $file-app.apk"; exit 2; }
export MSYS_NO_PATHCONV=1; mkdir -p scripts/out/survey
scripts/turn.sh "$turn" python -X utf8 scripts/checks/survey.py "$minutes" "scripts/out/apks/$file-release.apk" 2>&1 | tee "scripts/out/survey/$file.log"
exit "${PIPESTATUS[0]}"
}
