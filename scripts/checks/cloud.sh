# For ready.sh and speed.sh. Runs one check on a cloud phone and writes its log. TURN names another kind of turn.
# While the owner has switched the cloud phones off, the small phones of this PC do the work, two at a time.
[[ -f $(git rev-parse --git-common-dir)/readonmob-cloud-off ]] && : "${TURN:=test}"
#   on_cloud LOG CHECK.py ARGUMENTS...
# A check ends with a line that starts with RESULT. Without that line it was cut off, often by the network, so a cloud run starts
# again, up to three times. The log of a run that was cut off stays as LOG.cut1 and LOG.cut2, and show_log reads the faults in it too.
on_cloud() {
    local log=$1 n; shift; rm -f "$log" "$log".cut*
    for n in 1 2 3; do
        scripts/turn.sh "${TURN:-cloud}" python -X utf8 "$@" > "$log" 2>&1
        grep -q "^RESULT" "$log" && return
        [[ ${TURN:-cloud} == cloud* ]] || return # Only a cloud phone is lost by the network. Here, a second try would only hide the fault.
        (( n < 3 )) && { mv "$log" "$log.cut$n"; sleep 30; }
    done
}
show_log() { # LOG PATTERN. Fails if the check found a fault or never ended.
    local bad=0
    [[ $(cat "$1".cut* 2>/dev/null | grep -c "^FAULT") == 0 ]] || { bad=1; echo "Before $1 was cut off:"; grep -hE "^FAULT|^      " "$1".cut*; }
    grep -q "^RESULT .* faults: 0$" "$1" || bad=1
    grep -q "^RESULT" "$1" || { echo "$1 did not finish:"; tail -3 "$1"; }
    grep -E "$2" "$1"
    return $bad
}
