#!/usr/bin/env bash
# Compiles one module of the iPhone build for the device and prints its errors.
#
#   ios/port/check.sh java-base            a stand-in module
#   ios/port/check.sh app ui/player        the app, errors under ui/player only
#   ios/port/check.sh app --summary        the app, errors counted by folder
#   ios/port/check.sh java-base-tests      the module's own tests (src/iosTest)
#   ios/port/check.sh app-tests ui/player  the app's, and the phone's tests (port_tests.py)
#   ios/port/check.sh standins-tests       the tests of every stand-in module
#
# One compile at a time on a machine (the compiler takes most of its memory).
# Callers who ask for the same module while one is running share the next run:
# whoever gets the lock first compiles, and the rest read that log if their
# request is older than the run.
set -uo pipefail
cd "$(dirname "$0")/../.."
module="$1"; filter="${2:-}"
state="ios/build/check"; mkdir -p "$state"
log="$state/$module.log"; started="$state/$module.started"
case "$module" in
  standins-tests) tasks=(); for m in java-base java-io resources dagger android-core android-graphics media; do tasks+=(":$m:compileTestKotlinIosArm64"); done ;;
  app-tests) tasks=(:app:compileTestKotlinIosArm64 -Ptryptify.phoneTests=true) ;;
  *-tests) tasks=(":${module%-tests}:compileTestKotlinIosArm64") ;;
  *) tasks=(":$module:compileKotlinIosArm64") ;;
esac
asked=$(date +%s%N)
exec 9>"$state/lock"
flock 9
if [ ! -f "$started" ] || [ "$(cat "$started")" -lt "$asked" ]; then
  date +%s%N > "$started"
  ./gradlew -p ios "${tasks[@]}" --console=plain --continue > "$log" 2>&1
  echo "exit $?" >> "$log"
fi
snapshot=$(mktemp); cp "$log" "$snapshot"
flock -u 9
errors() { grep -E '^e: ' "$snapshot" | sed -E 's#^e: (file://)?##; s#/home/[^ ]*/ios/app/build/ported(Tests)?/tf/monochrome/android/##; s#/home/[^ ]*/ios/#ios/#'; }
total=$(errors | wc -l)
if [ "$filter" = "--summary" ]; then
  errors | sed -E 's#:[0-9]+:.*##' | awk -F/ '{print (NF>2 ? $1"/"$2 : $1)}' | sort | uniq -c | sort -rn
elif [ -n "$filter" ]; then
  errors | grep -F "$filter" | head -"${LIMIT:-120}"
  echo "($(errors | grep -cF "$filter") of $total errors are under $filter)"
else
  errors | head -"${LIMIT:-120}"
fi
tail -1 "$snapshot"; echo "$total errors"
[ "$total" = 0 ] && ! grep -q '^exit 0' "$snapshot" && grep -vE '^$|^> Task' "$snapshot" | cut -c1-300 | tail -40
rm -f "$snapshot"
# Word from the engineer who puts the layers together, while several work at once.
cat "$state/notices/all.txt" "$state/notices/$module.txt" 2>/dev/null
exit 0
