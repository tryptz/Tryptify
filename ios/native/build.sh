#!/usr/bin/env bash
# The phone's C++ for iPhone, on a Mac: ios/build/native/<platform>/out/libtryptify_native.a
#
#   ios/native/build.sh device         iphoneos, arm64
#   ios/native/build.sh simulator      iphonesimulator, arm64
#   ... --without-visualizer           without MilkDrop, should projectM not build
#
# A library that fails fails the build. The tables of what was built are
# in the archive, so a function of a library left out is simply not found.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
platform="${1:-device}"; shift || true
min=18.0
case "$platform" in
    device) sdk=iphoneos; min_flag="-miphoneos-version-min=$min" ;;
    simulator) sdk=iphonesimulator; min_flag="-mios-simulator-version-min=$min" ;;
    *) echo "build.sh: device or simulator, not $platform" >&2; exit 2 ;;
esac
options=()
for option in "$@"; do
    case "$option" in
        --without-visualizer) options+=(-DTRYPTIFY_VISUALIZER=OFF) ;;
        *) echo "build.sh: $option?" >&2; exit 2 ;;
    esac
done
build="$here/../build/native/$platform"
mkdir -p "$build"
cmake -S "$here" -B "$build" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$(xcrun --sdk $sdk --show-sdk-path)" \
    -DCMAKE_OSX_ARCHITECTURES=arm64 -DCMAKE_OSX_DEPLOYMENT_TARGET=$min \
    -DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY \
    -DTRYPTIFY_MIN_FLAG="$min_flag" ${options[@]+"${options[@]}"}
# Every failure at once, not only the first: a run on a build machine is long.
cmake --build "$build" -- -k 0
out="$build/out"
# What the archive shows to the app's linker: the tables and the two functions, and nothing twice.
shown="$(xcrun nm -gjU "$out/libtryptify_native.a" 2>/dev/null | grep -E '^_' | sort)"
twice="$(uniq -d <<<"$shown")"
[ -z "$twice" ] || { echo "build.sh: defined twice: $twice" >&2; exit 1; }
other="$(grep -vE '^_tryptify_jni_(table_[a-z]+|find|free)$' <<<"$shown" || true)"
[ -z "$other" ] || { echo "build.sh: these should not be seen outside their library: $other" >&2; exit 1; }
ls -l "$out"
