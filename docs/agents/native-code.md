# Native code: host tests and -ffast-math

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on any C++ under `app/src/main/cpp` or its tests.

## Native host tests, and what `-ffast-math` does on the phone

The native DSP has host tests that build with the desktop compiler, no
device or NDK needed — the multichannel mixer, the Oxford stages at Atmos
widths, ReplayGain's stage in front of the mixer, the Oxford effects and every
snapin (`replay_gain_test`), the mixer's exactness (a flat mix and a fader
moved and back come out bit for bit, `engine_exactness_test`), the effects'
delay lines and buffers (`snapin_buffers_test`), a low band's frequency at
every rate (`biquad_low_freq_test`: `util/biquad.h` holds a frequency to 1 Hz
and the Nyquist limit and keeps its coefficients and state in doubles; it
once held it to a thousandth of the rate, which moved every low band up, and
floats cannot hold a 20 Hz filter's poles at 192 kHz), the mixer's Binaural
Room (`binaural_room_test`: `snapins/binaural_room.h` is the spatial
renderer's own `atmos/render/virtual_room.h` with a stereo pair in it, so the
mixer library now compiles headers from `cpp/atmos/` and the rules below for
that code hold there too; on the master of a stream wider than stereo it is
one room with every channel at its own speaker, not a room a channel pair,
which summed to a comb), the Crossfeed page's Room (`headphone_room_test`:
`dsp/headphone_room.h` is that room on its own with a listener's HRTF and an
LFE whose linear-phase split adds back to the song at every crossover), the
Binaural Room's ten presets (`binaural_room_presets_test`, on the table
`FxPresetsTest` holds to Kotlin's list: level with each other on a song, each
real room ringing as long as the room it is named for), the finite guards
(`finite_guard_test`, see below), the WSOLA shifter, the EBU R128 loudness meter (against EBU Tech
3341/3342's reference signals), the dynamic range meter (against signals whose
DR is known by hand), the spectrum waterfall's geometry and the knobs' music
links (`mod_route_test`, held to the same numbers as the Kotlin
`MusicLinkFollowerTest`). The same script runs the USB DAC bypass driver
against stubbed libusb (`usb/tests/`), which needs the `third_party/libusb`
submodule and is skipped without it:

```
app/src/main/cpp/dsp/tests/run_host_tests.sh
```

The phone's compiler is stricter about `-ffast-math` than the desktop's:
clang 21 (NDK r29) takes every float argument as finite and folds a plain bit
test for NaN away, which no host build does, so a guard can pass every host
test and still do nothing on the phone. `dsp/util/finite.h` hides the bits
behind an empty asm; use `dspIsFinite`/`dspAllFinite`/`dspZeroNonFinite` (or
the same barrier) for any finiteness check. `finite_guard_test` is also built
with the NDK and run under qemu for both ARM ABIs when the NDK and
`qemu-user-static` are present (`apt-get install qemu-user-static`);
otherwise that step says it skipped.

**The same flag bit the Atmos renderer, in the other direction: a value, not
a guard.** `monochrome_atmos_jni` is `-O3 -ffast-math`, and every header
under `cpp/atmos/` is compiled into it. An object's OAMD distance used to be
NaN for "none signalled, the object is inside the room" and +infinity for
"at infinity", told apart with `std::isnan` / `std::isinf`. On the phone
those tests were folded away: every object "had a distance", its position was
worked out from the NaN, and every dynamic object's position was NaN. They
all played from one speaker and none ever moved ("the centre sounds left",
"0 moving" in the log), on phones only: no host build had the flag, so all
of `atmos/tests` passed. Found from a phone's log on 2026-11-13, reproduced
by building the same check with `-O3 -ffast-math`.

So, in native code that the phone builds with `-ffast-math`:

- Never use NaN or infinity as a value: no sentinel, no "unlimited", no
  default. Use a plain number outside the real range, or a bool
  (`ObjectInfoBlock::kNoDistance`, `kDistanceAtInfinity`).
- Never test with `isnan` / `isinf` / `isfinite`; `dspIsFinite` and the rest
  of `dsp/util/finite.h` if a test is really needed.
- `atmos/tests` builds every test twice, the second time as `<name>_fastmath`
  with the phone's flags, and `CHECK_NEAR` (`tests/check.h`, which every
  test there includes) refuses a NaN through `dspIsFinite`: a plain
  comparison with NaN is also folded under the flag, and without that a NaN
  passed every `CHECK_NEAR` (the first fast-math run of the old code passed
  41 of 41; with the helper it fails 10). A test that asks whether a value
  is finite uses `dspIsFinite` too, never `std::isfinite`.

Four more native suites are CMake projects of their own, built and run on the
desktop the same way: the Atmos renderer's (`atmos/tests/`, twenty-three tests, each built a second time with the phone's `-ffast-math`; the
script above runs only `channel_placer_test` from it), Trypt Mania's game
engine (`glyph/tests/`, held to the same rules as its Kotlin twin), the
motion blur behind the note trails and the lyric glide (`motion/tests/`) and
the RAR reader for Trypt Mania's StepMania imports, over the vendored
libarchive (`archive/tests/`, on libarchive's own test archives):

```
cmake -S app/src/main/cpp/atmos/tests -B build/atmos-tests
cmake --build build/atmos-tests && ctest --test-dir build/atmos-tests --output-on-failure
cmake -S app/src/main/cpp/glyph/tests -B build/glyph-tests
cmake --build build/glyph-tests && ctest --test-dir build/glyph-tests --output-on-failure
cmake -S app/src/main/cpp/motion/tests -B build/motion-tests
cmake --build build/motion-tests && ctest --test-dir build/motion-tests --output-on-failure
cmake -S app/src/main/cpp/archive/tests -B build/archive-tests
cmake --build build/archive-tests && ctest --test-dir build/archive-tests --output-on-failure
```

The tag reader is a fifth (`tags/tests/`, over the `third_party/taglib`
submodule, on TagLib's own test files, one of every format and the broken
ones):

```
cmake -S app/src/main/cpp/tags/tests -B build/tags-tests
cmake --build build/tags-tests && ctest --test-dir build/tags-tests --output-on-failure
```

The lyrics AI's bridge to whisper.cpp is a sixth (`whisper/tests/`, see
"Lyrics by AI"). It needs a model and a WAV and says it skipped without
them:

```
cmake -S app/src/main/cpp/whisper/tests -B build/whisper-tests
cmake --build build/whisper-tests
WHISPER_TEST_MODEL=$PWD/ggml-tiny-q5_1.bin WHISPER_TEST_WAV=$PWD/jfk.wav \
    ctest --test-dir build/whisper-tests --output-on-failure
```

Nothing runs any of these automatically: the one CI workflow
(`.github/workflows/main.yml`) only builds and signs a release.
