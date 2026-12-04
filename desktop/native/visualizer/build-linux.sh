#!/bin/bash
# Builds MilkDrop's library for Linux, for this repository's tests: projectM
# on OpenGL ES 3 through EGL, drawn by Mesa's software renderer.
#
#   desktop/native/visualizer/build-linux.sh            # into desktop/build/native-visualizer/out
#
# Needs cmake, a C++ compiler, a JDK, the EGL and OpenGL ES headers
# (apt-get install libegl-dev libgles-dev) and the projectM submodule
# (git submodule update --init --recursive --depth 1). Gradle runs it before
# the desktop tests where all of that is there, and the tests that need the
# library say they were skipped where it is not.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../../.." && pwd)"
build="${1:-$root/desktop/build/native-visualizer}"
java_home="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
cmake -S "$here" -B "$build/cmake" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DJAVA_HOME="$java_home" -DTRYPTIFY_OUT="$build/out" >"$build.configure.log" 2>&1 \
    || { tail -30 "$build.configure.log"; exit 1; }
cmake --build "$build/cmake" --target tryptify_visualizer
ls -la "$build/out"
