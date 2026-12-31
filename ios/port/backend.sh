#!/usr/bin/env bash
# Runs the back half of the Kotlin/Native compiler for iPhone on Linux: the
# klibs put together, the lowerings, the bitcode. It stops where clang and the
# linker would begin, so it needs no Mac and nothing of Apple's. What crashes
# the compiler, or does not link, shows here in minutes and all at once,
# instead of one at a time on a Mac after twenty.
#
#   ios/port/backend.sh            as ios/app/build.gradle.kts has the .ipa's link
#   ios/port/backend.sh --debug    without the optimizer
#   ios/port/backend.sh --whole    also the phases that build switches off, which look
#                                  at the whole program at once: 16 GB for it alone
#   ios/port/backend.sh --as-is    the klibs that are there, no Gradle first
#   ios/port/backend.sh --traces   with the compiler's stack trace of each fault
#
# Prints each fault with its file, line and declaration, and what one klib asks
# of another that is not there (it links, and throws when it is reached), then
# the count. It exits with 0 when there is none, 1 when there are some, and 2
# when the compiler did not get to the end. The whole log is ios/build/backend/run.log.
#
# How: the compiler is started with a small Java agent (ios/port/backend/)
# that lets it build for iPhone here, writes a fault down and goes on with the
# next declaration. The iPhone runtime's bitcode is taken from the Mac's
# compiler on Maven, the rest from the one Gradle put in ~/.konan. Everything
# made here is in ios/build/backend; ~/.konan is only read.
set -uo pipefail
cd "$(dirname "$0")/../.."
root=$PWD; here="$root/ios/port/backend"; work="$root/ios/build/backend"
mkdir -p "$work" ios/build/check

mode=(-opt); build=yes; traces=false; whole=false
for arg in "$@"; do
  case "$arg" in
    --debug) mode=() ;;
    --whole) whole=true ;;
    --as-is) build=no ;;
    --traces) traces=true ;;
    *) echo "backend: $arg?"; sed -n '8,14s/^# \{0,1\}//p' "$0"; exit 2 ;;
  esac
done
stop() { echo "backend: $*"; exit 2; }

# One compile at a time on a machine, as ios/port/check.sh has it.
exec 9>ios/build/check/lock
flock -n 9 || { echo "backend: waiting for another compile"; flock 9; }

if [ $build = yes ]; then
  echo "backend: the app's klibs"
  ./gradlew -p ios -I "$here/libraries.init.gradle.kts" :app:backendLibraries --console=plain > "$work/gradle.log" 2>&1 9>&- \
    || { grep -E '^e: |^\* What went wrong' -A2 "$work/gradle.log" | cut -c1-300 | head -40; stop "the app does not compile ($work/gradle.log)"; }
fi
[ -s "$work/libraries.txt" ] || stop "no list of klibs yet: run it once without --as-is"

# The compiler: Gradle's own, with the iPhone runtime beside it.
version=$(sed -nE 's/.*kotlin\("multiplatform"\) version "([^"]+)".*/\1/p' ios/build.gradle.kts)
linux="${KONAN_DATA_DIR:-$HOME/.konan}/kotlin-native-prebuilt-linux-x86_64-$version"
[ -d "$linux/konan/lib" ] || stop "no Kotlin/Native $version in $linux"
dist="$work/dist-$version"
if [ ! -f "$dist/ready" ]; then
  mac="kotlin-native-prebuilt-$version-macos-aarch64.tar.gz"
  echo "backend: downloading the iPhone runtime ($mac, about 280 MB, once)"
  rm -rf "$dist" "$work/mac"; mkdir -p "$dist/konan/targets" "$work/mac"
  curl -fsSL --retry 3 -o "$work/mac/$mac" "${MAVEN:-https://maven-central.storage-download.googleapis.com/maven2}/org/jetbrains/kotlin/kotlin-native-prebuilt/$version/$mac" \
    || stop "the download failed"
  tar xzf "$work/mac/$mac" -C "$work/mac" --wildcards '*/konan/targets/ios_arm64' || stop "no iPhone runtime in $mac"
  for it in "$linux"/* "$linux"/konan/* "$linux"/konan/targets/*; do
    case "${it#"$linux"/}" in konan|konan/targets|konan/konan.properties) ;; *) ln -s "$it" "$dist/${it#"$linux"/}" ;; esac
  done
  mv "$work"/mac/*/konan/targets/ios_arm64 "$dist/konan/targets/" || exit 2
  rm -rf "$work/mac"
  # A name for the tools of a Mac: they are looked up, never used.
  { cat "$linux/konan/konan.properties"; printf '\ntargetToolchain.linux_x64-ios_arm64 = none\nadditionalToolsDir.linux_x64 = none\nairplaneMode = true\n'; } \
    > "$dist/konan/konan.properties"
  touch "$dist/ready"
fi
jar="$dist/konan/lib/kotlin-native-compiler-embeddable.jar"

rm -rf "$work/classes" "$work/out" "$work/run.log"; mkdir -p "$work/classes" "$work/sdk" "$work/data"
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
javac -nowarn -d "$work/classes" -cp "$jar" "$here/Agent.java" "$here/Blame.java" || stop "the agent does not compile"
echo 'Premain-Class: Agent' > "$work/manifest"
jar cfm "$work/agent.jar" "$work/manifest" -C "$work/classes" . || exit 2

# What the Mac's link is given: the app's klib as if it were sources, and what
# it stands on. The compiler finds the standard library and Apple's by itself.
# "Transparent stepping" is for Apple's debugger; its code refuses to run on Linux.
{
  printf '%s\n' konanc -target ios_arm64 -produce framework -Xstatic-framework -module-name TryptifyKit \
    -o "$work/out/TryptifyKit" -Xpartial-linkage-loglevel=WARNING -Xbinary=bundleId=tf.tryptify.kit \
    -Xbinary=enableDebugTransparentStepping=false "${mode[@]}"
  [ ${#mode[@]} = 0 ] || { if $whole; then grep -v '^-Xdisable-phases=' "$work/options.txt"; else cat "$work/options.txt"; fi; }
  head -1 "$work/libraries.txt" | sed 's/^/-Xinclude=/'
  tail -n +2 "$work/libraries.txt" | grep -vF "$linux/" | grep -v '\.jar$' | sed 's/^/-l\n/'
} > "$work/arguments"
mapfile -t arguments < "$work/arguments"

# Memory. The Gradle daemons keep gigabytes they no longer use: a collection
# hands them back. This process is the first to go if the machine runs out,
# not somebody's daemon.
for daemon in $(pgrep -f 'org.gradle.launcher.daemon.bootstrap.GradleDaemon'); do jcmd "$daemon" GC.run > /dev/null 2>&1; done
free_mb() {
  local machine group=/sys/fs/cgroup/memory$(sed -n 's/^[0-9]*:memory://p' /proc/self/cgroup)
  machine=$(awk '/MemAvailable/ {print int($2 / 1024)}' /proc/meminfo)
  # A container may have less than its machine shows.
  [ -r "$group/memory.stat" ] && awk -v limit="$(cat "$group/memory.limit_in_bytes")" -v machine="$machine" '
    /^total_rss / {used = $2} END {mb = (limit - used) / 1048576; printf "%d\n", (mb < machine ? mb : machine)}' "$group/memory.stat" && return
  echo "$machine"
}

# compiler <where the heap is>: in memory, or in a file the system can write out
# to the disk, which takes a third of the memory and three times as long.
compiler() {
  local place=(); [ "$1" = disk ] && { mkdir -p "$work/heap"; place=(-XX:AllocateHeapAt="$work/heap"); }
  local heap=5g; $whole && heap=16g
  echo "backend: the compiler ($(free_mb) MB free, its heap in $1)"
  (
    echo 800 > /proc/self/oom_score_adj
    export KONAN_DATA_DIR="$work/data" LIBCLANG_DISABLE_CRASH_RECOVERY=1
    exec java -Xmx"${BACKEND_HEAP:-$heap}" -XX:+UseParallelGC "${place[@]}" -XX:+UnlockDiagnosticVMOptions -XX:-BytecodeVerificationRemote \
      -ea -Dfile.encoding=UTF-8 -XX:ErrorFile="$work/crash.log" -Dkonan.home="$dist" -Dbackend.sdk="$work/sdk" -Dbackend.traces=$traces \
      -javaagent:"$work/agent.jar" -cp "$jar" org.jetbrains.kotlin.cli.utilities.MainKt "${arguments[@]}" 9>&- > "$work/run.log" 2>&1
  ) 2> /dev/null
}
enough=8200; $whole && enough=20000
if [ "$(free_mb)" -ge $enough ]; then compiler memory; code=$?; else code=137; fi
# 137 is the system's end for want of memory, but also what the compiler says
# when its heap is full: the disk is no help then.
[ $code = 137 ] && ! grep -q 'Java heap space' "$work/run.log" 2> /dev/null && { compiler disk; code=$?; }
rm -rf "$work/out"
flock -u 9

here_path() { sed -E "s#$root/ios/app/build/ported/#app/src/main/java/#g; s#$root/##g"; }
sed -nE 's/^(warning|error): //p' "$work/run.log" | here_path | cut -c1-600 | sort -u > "$work/messages.txt"
[ -s "$work/messages.txt" ] && { echo; cat "$work/messages.txt"; }
if ! grep -q '^END' "$work/run.log"; then
  echo; grep -E '^backend: (fault|out of memory)' "$work/run.log" | here_path
  grep -E '^exception: |^Caused by: |Assertion|^\s+at org.jetbrains' "$work/run.log" | head -12 | cut -c1-400
  grep -E '^backend: +[0-9]' "$work/run.log" | tail -1
  stop "the compiler stopped before the end (exit $code; 137 is out of memory). $work/run.log"
fi
echo
grep '^FAULT' "$work/run.log" | here_path | while IFS=$'\t' read -r _ file line declaration phase message where note; do
  echo "$file:$line: $declaration"
  echo "    $message"
  echo "    in $phase, $where${note:+ ($note)}"
done
grep -E '^backend: (done|LLVM)' "$work/run.log"
messages=$(wc -l < "$work/messages.txt")
count=$(sed -nE 's/^END\t([0-9]+).*/\1/p' "$work/run.log")
echo "$count faults, $messages messages"
[ "$((count + messages))" = 0 ]
