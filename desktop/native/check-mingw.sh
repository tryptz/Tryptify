#!/usr/bin/env bash
# Compiles the touch library with a Windows cross-compiler, on Linux: does it
# still compile and export what WinTouchNative.kt declares. Not the build
# that ships (that is Visual C++, on Windows, by Gradle), and without the
# touch keyboard, which needs Windows' own headers.
#
#   apt-get install g++-mingw-w64-x86-64
#   desktop/native/check-mingw.sh
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
cxx="${CXX:-x86_64-w64-mingw32-g++-posix}"
jdk="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
[ -f "$jdk/include/jni.h" ] || { echo "no jni.h under $jdk/include: set JAVA_HOME to a JDK" >&2; exit 1; }
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
# A Linux JDK has no win32/jni_md.h; these few lines are all of it.
mkdir -p "$work/win32"
cat > "$work/win32/jni_md.h" <<'H'
#ifndef _JAVASOFT_JNI_MD_H_
#define _JAVASOFT_JNI_MD_H_
#define JNIEXPORT __declspec(dllexport)
#define JNIIMPORT __declspec(dllimport)
#define JNICALL __stdcall
typedef int jint;
typedef long long jlong;
typedef signed char jbyte;
#endif
H
"$cxx" -std=c++17 -O2 -Wall -Wextra -Werror -shared -static \
    -DUNICODE -D_UNICODE -DWIN32_LEAN_AND_MEAN -DNOMINMAX -D_WIN32_WINNT=0x0A00 -DWINVER=0x0A00 \
    -I"$jdk/include" -I"$work/win32" "$here/touch/tryptify_touch.cpp" \
    -o "$work/tryptify_touch.dll" -luser32 -lole32
# Every native method of WinTouchNative.kt must be an export of the DLL.
kt="$here/../src/main/kotlin/tf/tryptify/desktop/touch/WinTouchNative.kt"
exports="$("${cxx%-g++*}-objdump" -p "$work/tryptify_touch.dll" | grep -o 'Java_tf_tryptify_desktop_touch_WinTouchNative_[A-Za-z]*' | sort -u)"
missing=0
for name in $(grep -o 'external fun n[A-Za-z]*' "$kt" | awk '{print $3}'); do
    if ! grep -qx "Java_tf_tryptify_desktop_touch_WinTouchNative_$name" <<<"$exports"; then
        echo "WinTouchNative.$name has no export in the DLL" >&2
        missing=1
    fi
done
[ "$missing" = 0 ] || exit 1
echo "tryptify_touch: compiles, $(wc -l <<<"$exports") exports match WinTouchNative.kt"
