#!/usr/bin/env bash
# The phone's C++ against this folder's jni.h, on Linux: compiles every
# library that needs no iPhone, then calls some of it the way Kotlin does.
#
#   ios/native/tests/run.sh                clang, as an iPhone build
#   ios/native/tests/run.sh --sanitize     g++, its address sanitizer watching
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
if [ "${1:-}" = "--sanitize" ]; then
    build="$here/../build/native-host-asan"
    set -- -DCMAKE_C_COMPILER=gcc -DCMAKE_CXX_COMPILER=g++ -DTRYPTIFY_WHISPER=OFF \
        -DCMAKE_C_FLAGS=-fsanitize=address -DCMAKE_CXX_FLAGS=-fsanitize=address
else
    build="$here/../build/native-host"
    set -- -DCMAKE_C_COMPILER=clang -DCMAKE_CXX_COMPILER=clang++
fi
mkdir -p "$build"
cmake -S "$here" -B "$build" -G Ninja -DCMAKE_BUILD_TYPE=Release "$@" > "$build/configure.log" 2>&1 \
    || { tail -30 "$build/configure.log"; exit 1; }
cmake --build "$build"
# The sanitized build leaves whisper.cpp out: it takes minutes, and is upstream's to watch.
python3 "$here/generate_jni.py" list | if [[ "$build" == *asan ]]; then grep -v WhisperNative; else cat; fi > "$build/functions.txt"
"$build/jni_test" "$build/functions.txt"
