#!/usr/bin/env bash
# Runs the tests on a simulated iPhone: those of the stand-ins and the app's
# own, among them the phone's (ios/port/port_tests.py), on a Mac.
#
#   ios/shell/tests.sh [out folder]      (ios/build/tests by default)
#   ONLY="java-io app" ios/shell/tests.sh
#
# Every module is built and run whatever became of the one before. The results
# are in the out folder, a .md, .xml and .log each (ios/port/run_tests.py).
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
out="${1:-$root/ios/build/tests}"; mkdir -p "$out"; out="$(cd "$out" && pwd)"

read -r type runtime < <(xcrun simctl list runtimes -j | python3 -c '
import json, sys
found = [r for r in json.load(sys.stdin)["runtimes"] if r["isAvailable"] and r["platform"] == "iOS"]
newest = max(found, key=lambda r: [int(n) for n in r["version"].split(".")])
phones = [t for t in newest["supportedDeviceTypes"] if t["productFamily"] == "iPhone"]
print(phones[-1]["identifier"], newest["identifier"])')
echo "$type on $runtime"
phone="$(xcrun simctl create "Tryptify tests" "$type" "$runtime")"
started="$(date '+%Y-%m-%d %H:%M:%S')"
collect() {
    set +e
    find ~/Library/Logs/DiagnosticReports -name 'test.kexe*' -newermt "$started" -exec cp {} "$out/" \; 2>/dev/null
    xcrun simctl shutdown "$phone"; xcrun simctl delete "$phone"
}
trap collect EXIT
xcrun simctl boot "$phone"
xcrun simctl bootstatus "$phone" -b > /dev/null

bad=0
for module in ${ONLY:-java-base java-io resources dagger android-core android-graphics media app}; do
    folder="$root/ios/standins/$module"; options=()
    [ "$module" = app ] && { folder="$root/ios/app"; options=(-Ptryptify.phoneTests=true); }
    echo "--- $module"
    if ! "$root/gradlew" -p "$root/ios" --console=plain ${options[@]+"${options[@]}"} ":$module:linkDebugTestIosSimulatorArm64" > "$out/$module-build.log" 2>&1; then
        tail -60 "$out/$module-build.log"
        printf '### %s: did not build\n' "$module" > "$out/$module.md"
        bad=1
        continue
    fi
    python3 "$root/ios/port/run_tests.py" "$folder/build/bin/iosSimulatorArm64/debugTest/test.kexe" "$out" \
        --name "$module" --runner "xcrun simctl spawn $phone" || bad=1
done
exit $bad
