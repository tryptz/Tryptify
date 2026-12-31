#!/usr/bin/env bash
# Runs the app of `build-ipa.sh --simulator` on a simulated iPhone and brings
# back what there is to see: pictures, its log, and a crash report if it fell.
#
#   ios/shell/simulator.sh [out folder]       (ios/build/simulator by default)
#
# DEVICE is the phone (iPhone 18 Pro). Extra arguments for the app go in
# APP_ARGS, and SHOTS says how many seconds after the start each picture is taken.
set -euo pipefail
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

collect() {
    set +e
    xcrun simctl spawn "$phone" log show --start "$started" --style compact --info --debug \
        --predicate 'process == "Tryptify"' > "$out/system.log" 2>&1
    find ~/Library/Logs/DiagnosticReports -name 'Tryptify*' -newermt "$started" -exec cp {} "$out/" \; 2>/dev/null
    data="$(xcrun simctl get_app_container "$phone" $id data 2>/dev/null)"
    # What the app wrote down itself: its folder's shape, and its logs.
    [ -n "$data" ] && (cd "$data" && find . -type f | head -400 > "$out/files.txt"; find . -name '*.log' -size -2000k -exec cp {} "$out/" \;)
    xcrun simctl shutdown "$phone"; xcrun simctl delete "$phone"
}
trap collect EXIT

xcrun simctl boot "$phone"
xcrun simctl bootstatus "$phone" -b > "$out/boot.log" 2>&1
xcrun simctl status_bar "$phone" override --time 9:41 --batteryState charged --batteryLevel 100 || true
xcrun simctl install "$phone" "$app"
pid="$(xcrun simctl launch --stdout="$out/stdout.log" --stderr="$out/stderr.log" "$phone" $id ${APP_ARGS:-} | awk '{print $2}')"
echo "started as $pid"
before=0
for at in ${SHOTS:-5 15 40}; do
    sleep $((at - before)); before=$at
    xcrun simctl io "$phone" screenshot "$out/at-$(printf %03d "$at")s.png" 2>/dev/null
    if ! kill -0 "$pid" 2>/dev/null; then
        sleep 10  # the crash report takes a moment to be written
        echo "Tryptify is no longer running after ${at}s" >&2
        tail -60 "$out/stderr.log" >&2
        exit 1
    fi
done
# A link of its own, while it runs.
xcrun simctl openurl "$phone" "tryptify://hello" || true
sleep 4
xcrun simctl io "$phone" screenshot "$out/link.png" 2>/dev/null
kill -0 "$pid" 2>/dev/null || { sleep 10; echo "the link brought it down" >&2; exit 1; }
echo "still running after $((before + 4))s"
