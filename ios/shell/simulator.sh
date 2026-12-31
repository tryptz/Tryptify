#!/usr/bin/env bash
# Runs the app of `build-ipa.sh --simulator` on a simulated iPhone and brings
# back what there is to see: pictures, its log, and a crash report if it fell.
# First as a listener starts it, then to try itself (--selftest,
# ios/app: tf.tryptify.selftest), with a picture of every screen it opens. A
# failure is told, and the rest is done all the same.
#
#   ios/shell/simulator.sh [out folder]       (ios/build/simulator by default)
#
# DEVICE is the phone (iPhone 18 Pro). Extra arguments for the app go in
# APP_ARGS, and SHOTS says how many seconds after the first start each picture
# is taken. SELFTEST=no leaves the second part out; SELFTEST_SECONDS is the
# longest all of it may take, and SELFTEST_SILENCE the longest between two lines.
set -euo pipefail
# SILENT_SOUND=1: the app plays into a stand-in that drops the sound (audio_output.mm), for a Mac
# whose sound server does not answer. The self-test hears the same samples either way.
[ -z "${SILENT_SOUND:-}" ] || export SIMCTL_CHILD_TRYPTIFY_SILENT_SOUND=1
root="$(cd "$(dirname "$0")/../.." && pwd)"
app="$root/ios/build/ipa/simulator/Tryptify.app"
out="${1:-$root/ios/build/simulator}"; mkdir -p "$out"; out="$(cd "$out" && pwd)"
id=tf.tryptify.ios
device="${DEVICE:-iPhone 18 Pro}"

type="$(xcrun simctl list devicetypes -j | python3 -c '
import json, sys
types = json.load(sys.stdin)["devicetypes"]
print(next((t["identifier"] for t in types if t["name"] == sys.argv[1]), ""))' "$device")"
runtime="$(xcrun simctl list runtimes -j | python3 -c '
import json, sys
found = [r for r in json.load(sys.stdin)["runtimes"] if r["isAvailable"] and r["platform"] == "iOS"
         and any(t["identifier"] == sys.argv[1] for t in r["supportedDeviceTypes"])]
print(max(found, key=lambda r: [int(n) for n in r["version"].split(".")])["identifier"] if found else "")' "$type")"
[ -n "$type" ] && [ -n "$runtime" ] || { xcrun simctl list devicetypes runtimes; echo "no $device, or no iOS to run on it" >&2; exit 1; }
echo "$device on $runtime"
phone="$(xcrun simctl create "Tryptify test" "$type" "$runtime")"
started="$(date '+%Y-%m-%d %H:%M:%S')"

server=""; bad=0
# Says what failed, and goes on: the script ends as failed.
fell() { bad=$((bad + 1)); echo "simulator.sh: $1" >&2; }
collect() {
    set +e
    [ -n "$server" ] && kill "$server" 2>/dev/null
    xcrun simctl spawn "$phone" log show --start "$started" --style compact --info --debug \
        --predicate 'process == "Tryptify"' > "$out/system.log" 2>&1
    find ~/Library/Logs/DiagnosticReports -name 'Tryptify*' -newermt "$started" -exec cp {} "$out/" \; 2>/dev/null
    data="$(xcrun simctl get_app_container "$phone" $id data 2>/dev/null)"
    # What the app wrote down itself: its folder's shape, and its logs.
    [ -n "$data" ] && (cd "$data" && find . -type f | grep -v '/projectm/' | head -400 > "$out/files.txt"; find . -name '*.log' -size -2000k -exec cp {} "$out/" \;)
    xcrun simctl shutdown "$phone"; xcrun simctl delete "$phone"
}
trap collect EXIT

picture() { xcrun simctl io "$phone" screenshot --type=jpeg "$out/$1.jpg" > /dev/null 2>&1 || true; }
runs() { kill -0 "$pid" 2>/dev/null; }

xcrun simctl boot "$phone"
xcrun simctl bootstatus "$phone" -b > "$out/boot.log" 2>&1
xcrun simctl status_bar "$phone" override --time 9:41 --batteryState charged --batteryLevel 100 || true
xcrun simctl install "$phone" "$app"

# --- As a listener starts it.
first_start() {
    pid="$(xcrun simctl launch --stdout="$out/stdout.log" --stderr="$out/stderr.log" "$phone" $id ${APP_ARGS:-} | awk '{print $2}' || true)"
    [ -n "$pid" ] || { fell "it did not start"; return; }
    echo "started as $pid"
    local before=0 at
    for at in ${SHOTS:-5 15 40}; do
        sleep $((at - before)); before=$at
        picture "at-$(printf %03d "$at")s"
        if ! runs; then
            sleep 10  # the crash report takes a moment to be written
            tail -60 "$out/stderr.log" >&2
            fell "no longer running ${at}s after its first start"
            return
        fi
    done
    echo "still running after ${before}s"
}

# --- Started again on what it kept, and given a link of its own. The last of
# all: iOS may ask whether to open the link, over whatever is on the screen.
link() {
    xcrun simctl terminate "$phone" $id > /dev/null 2>&1 || true
    sleep 1
    pid="$(xcrun simctl launch --stdout="$out/again-stdout.log" --stderr="$out/again-stderr.log" "$phone" $id ${APP_ARGS:-} | awk '{print $2}' || true)"
    [ -n "$pid" ] || { fell "it did not start again"; return; }
    sleep 8
    picture again
    runs || { fell "no longer running after it was started again"; return; }
    xcrun simctl openurl "$phone" "tryptify://hello" || true
    sleep 4
    picture link
    runs || fell "the link brought it down"
}

# --- Trying itself. When it falls it is started again past the check it fell in.
self_test() {
    local log="$1/Documents/selftest.log" shots="$1/Documents/selftest-shots"
    local begun=$SECONDS spoke=$SECONDS lines=0 now line start=0 go_on="" name
    rm -rf "$log" "$shots"; mkdir -p "$shots"
    python3 "$root/ios/shell/selftest/server.py" "$root/ios/shell/selftest/songs" > "$out/server.txt" 2> "$out/server.err" &
    server=$!
    for _ in 1 2 3 4 5 6 7 8 9 10; do [ -s "$out/server.txt" ] && break; sleep 0.5; done
    while [ $((start += 1)) -le 12 ]; do
        xcrun simctl terminate "$phone" $id > /dev/null 2>&1 || true
        sleep 1
        pid="$(xcrun simctl launch --stdout="$out/selftest-$start-stdout.log" --stderr="$out/selftest-$start-stderr.log" \
            "$phone" $id --selftest $go_on --selftest-url="$(head -1 "$out/server.txt")" | awk '{print $2}' || true)"
        [ -n "$pid" ] || { fell "the self-test did not start"; return; }
        go_on=--selftest-go-on; spoke=$SECONDS
        while true; do
            now=0; [ ! -f "$log" ] || now="$(wc -l < "$log")"
            while [ "$lines" -lt "$now" ]; do
                lines=$((lines + 1)); spoke=$SECONDS
                line="$(sed -n "${lines}p" "$log")"
                case "$line" in
                    "run "*) ;;
                    "screen: "*) name="${line#screen: }"; picture "screen-$name"; touch "$shots/$name" ;;
                    "selftest: passed") echo "$line"; return ;;
                    "selftest: failed"*) echo "$line"; fell "$line"; return ;;
                    *) echo "$line" ;;
                esac
            done
            if ! runs; then
                echo "-- it ended here; started again past this check"
                picture "ended-$start"
                break
            fi
            if [ $((SECONDS - spoke)) -gt "${SELFTEST_SILENCE:-260}" ]; then
                echo "-- not a word for $((SECONDS - spoke))s; started again past this check"
                sample "$pid" 2 -file "$out/silent-$start.txt" > /dev/null 2>&1 || true
                picture "silent-$start"
                break
            fi
            [ $((SECONDS - begun)) -le "${SELFTEST_SECONDS:-1600}" ] || { picture out-of-time; fell "the self-test took more than ${SELFTEST_SECONDS:-1600}s"; return; }
            sleep 0.3
        done
    done
    fell "the self-test fell $((start - 1)) times"
}

first_start
# The shell's own test app (--shell-only) has no such songs, and no self-test.
if [ "${SELFTEST:-yes}" = yes ] && [ -d "$app/content/assets/selftest" ]; then
    data="$(xcrun simctl get_app_container "$phone" $id data)"
    self_test "$data"
    cp "$data/Documents/selftest.log" "$out/" 2>/dev/null || true
fi
link
[ $bad = 0 ] || { sleep 10; exit 1; }  # a crash report takes a moment to be written
