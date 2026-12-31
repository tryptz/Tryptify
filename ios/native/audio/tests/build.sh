#!/usr/bin/env bash
# Builds the readers for this machine: ios/native/audio/tests/build.sh <out dir>
set -euo pipefail
cd "$(dirname "$0")/.."
out="${1:?where to}"; mkdir -p "$out"
flags="-O2 -g -Wall -Wextra ${SANITIZE:+-fsanitize=address,undefined -fno-sanitize-recover=undefined}"
cc=${CC:-clang}; cxx=${CXX:-clang++}
$cc $flags -w -c vorbis.c -o "$out/vorbis.o"
objects="$out/vorbis.o"
for f in common frames sniff session decoders flac demux_frames demux_flac demux_wav demux_mp4 demux_ogg demux_mkv demux_ts tests/apple_stub tests/tool; do
  o="$out/$(basename $f).o"; objects="$objects $o"
  $cxx -std=c++17 $flags -c "$f.cpp" -o "$o" &
done
for job in $(jobs -p); do wait "$job"; done
$cxx $flags $objects -o "$out/tool" -lpthread
