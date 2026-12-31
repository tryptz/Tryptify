#!/usr/bin/env bash
# Makes the songs the self-test plays (ios/app: tf.tryptify.selftest), with
# ffmpeg. They are kept in songs/: run this only to change them. Each is a
# sine of its own frequency, which SelfTestSongs.kt knows by the file's name.
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p songs
cover="$(mktemp -d)/cover.jpg"
ffmpeg -v error -y -f lavfi -i "testsrc2=size=96x96:rate=1:duration=1" -frames:v 1 "$cover"
song() { # file, track, frequency, rate, how
    local file="$1" track="$2" frequency="$3" rate="$4"; shift 4
    ffmpeg -v error -y -f lavfi -i "sine=frequency=$frequency:sample_rate=$rate:duration=4" -i "$cover" -map 0:a \
        -af "volume=8dB,aformat=channel_layouts=stereo" \
        -metadata title="Self-test ${file%.*}" -metadata artist=Tryptify -metadata album=Self-test \
        -metadata date=2026 -metadata track="$track" "$@" -fflags +bitexact -flags:a +bitexact "songs/$file"
}
song flac.flac 3 500 44100 -map 1:v -disposition:v attached_pic -c:v copy -c:a flac -compression_level 12 -sample_fmt s16
song mp3.mp3 4 600 44100 -c:a libmp3lame -b:a 48k -id3v2_version 3
song aac.m4a 5 700 44100 -c:a aac -b:a 48k -movflags +faststart
song alac.m4a 6 800 44100 -c:a alac -sample_fmt s16p -movflags +faststart
song vorbis.ogg 7 900 44100 -c:a libvorbis -q:a 0
song opus.opus 8 1000 48000 -c:a libopus -b:a 32k
# TIDAL's best quality comes as FLAC cut into MP4 pieces with a DASH manifest (server.py, DASH).
for number in 5005 5006; do
    to="songs/dash/$number"; rm -rf "$to"; mkdir -p "$to"
    ffmpeg -v error -y -f lavfi -i "sine=frequency=$((300 + 50 * (number % 100))):sample_rate=44100:duration=12" \
        -af "volume=8dB,aformat=channel_layouts=stereo" -c:a flac -compression_level 12 -sample_fmt s16 -strict -2 \
        -f dash -seg_duration 4 -use_timeline 1 -use_template 1 -init_seg_name init.mp4 -media_seg_name 'part-$Number$.mp4' "$to/manifest.mpd"
    sed -i 's#initialization="#&BASE/#; s#media="#&BASE/#' "$to/manifest.mpd"
done
ls -lR songs
