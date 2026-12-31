#!/usr/bin/env bash
# On a build machine with several Xcodes: 27.2, or else the newest whose
# simulator is installed. Prints its folder, for DEVELOPER_DIR.
set -euo pipefail
runtimes="$(xcrun simctl list runtimes)"
echo "$runtimes" >&2
best=""
for xcode in $(ls -d /Applications/Xcode*.app | sort -V); do
    developer="$xcode/Contents/Developer"
    version="$(defaults read "$xcode/Contents/Info" CFBundleShortVersionString 2>/dev/null)" || continue
    sdk="$(DEVELOPER_DIR="$developer" xcrun --sdk iphonesimulator --show-sdk-version 2>/dev/null)" || continue
    echo "$xcode: Xcode $version, iOS $sdk" >&2
    grep -q "iOS ${sdk%.*}\." <<<"$runtimes" || continue
    best="$developer"
    [[ "$version" == 27.2* ]] && break
done
[ -n "$best" ] || { echo "no Xcode here has its simulator" >&2; exit 1; }
echo "$best"
