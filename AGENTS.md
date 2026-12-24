# Tryptify — notes for agents

Project notes live here and under `docs/`. `CLAUDE.md` imports this file and
adds the owner's standing rules (branch, secrets, how to report back).

## Read before changing the UI

**[`docs/ui-invariants.md`](docs/ui-invariants.md)** — the current, accepted look,
written as invariants with the failure each one prevents.

Read it before touching glass, the lyrics' glass and god rays, music links,
titles and text on glass, search bars, press feedback, pages and the tab bar,
list rows, themes and Theme Store pictures, the globe, the galaxies, stats
charts, Trypt Mania (its menus, playfield and the CRT effect), or the Discord
presence artwork. Every rule in it is a bug that was already found and fixed;
none of them are obvious from the code, which is exactly why they kept getting
undone. A slab drawn at a tenth opacity looks like a deliberate choice. A
frosted pane behind a list row looks like an improvement. A search bar laid out
inline looks perfectly ordinary.

Read the sections for what you are touching, not the whole file (about
80,000 tokens): `grep -n '^###' docs/ui-invariants.md` lists them.

The build those rules describe is commit `281c07a2` (1.9.4). If something looks
wrong and you are not sure whether it changed, diff against it:

```
git diff 281c07a2 -- app/src/main/java/tf/monochrome/android/ui
```

## Route the work before starting

**[`docs/agent-playbook.md`](docs/agent-playbook.md)** — per-area playbooks, each
with a workflow and completion gates: Glass Surfaces, Music Links, Realtime
Audio, Playback Routing, Radio Ranking, Cloud Sync, Trypt Mania, and the
engineering gates for build upgrades, shrinking and intent security.

Read the section that matches what you are touching before you touch it. The
playbook also carries a re-verified list of known review targets — places where
a shipped skill, a test target or a keep rule is already known to disagree with
the code — so you can tell a pre-existing defect from one you just introduced.

Conventions in this file override it wherever the two differ.

## Notes by area

Each area of the app has its own notes under `docs/agents/`. They are not
loaded with this file: read the one for the area before working on it. A
pointer elsewhere to "AGENTS.md" and one of these section names now means the
file next to it.

| Read before working on | File | Sections in it |
|---|---|---|
| any C++ under `app/src/main/cpp`, or its tests | [`native-code.md`](docs/agents/native-code.md) | the native host tests and `-ffast-math` (from "Build and test") |
| a release build, the APK's size, the built-in servers, sending the APK | [`release.md`](docs/agents/release.md) | What makes the APK its size; Trypt Mania's built-in servers are build secrets; Baseline profile; Version names; Sending files to the owner |
| the library, the scanner, tags, or a song or album id sent to a catalogue | [`library-and-catalogues.md`](docs/agents/library-and-catalogues.md) | The library reads its own folders and tags; A song's number does not say whose it is; A service the app no longer has |
| the player, Media3, the USB DAC, the cover's scratch | [`playback.md`](docs/agents/playback.md) | The player feeds the sound every 10 ms; The USB DAC is never taken from under Android's audio; The DAC's sink says when it holds a buffer; The DAC is let go only for good, and always after a failed start; Scratching the 3D spectrogram |
| HTTP, sign-ins, stored secrets, Subsonic, a server's password, Tryptify Cloud | [`sign-ins-and-network.md`](docs/agents/sign-ins-and-network.md) | Plain http:// is for servers at home only; Sign-ins on the phone are sealed; A listener's Subsonic server is a device secret; A server's password is a device secret; Tryptify Cloud |
| the debug log, a stutter, a log sent from a phone | [`logs.md`](docs/agents/logs.md) | The live log; Sent logs |
| AutoEQ and its system-wide (Shizuku) mode | [`autoeq.md`](docs/agents/autoeq.md) | System-wide AutoEQ has two ways, and one is Shizuku; AutoEQ: presets keep their headphone, and measurements can be offline |
| YouTube, SoundCloud, share links | [`youtube-and-soundcloud.md`](docs/agents/youtube-and-soundcloud.md) | YouTube and SoundCloud |
| the visualizer, its presets, the room and 3D spectrogram shaders | [`projectm-and-shaders.md`](docs/agents/projectm-and-shaders.md) | projectM is patched, and its presets are scanned |
| Lyrics by AI, whisper.cpp | [`lyrics-ai.md`](docs/agents/lyrics-ai.md) | Lyrics by AI |
| Trypt Mania's noteskins and theme art | [`trypt-mania-art.md`](docs/agents/trypt-mania-art.md) | Trypt Mania's StepMania art |
| anything that crosses the wire, the servers repository, the website | [`servers-and-website.md`](docs/agents/servers-and-website.md) | Servers; Website |

## Build and test

```
./gradlew :app:compileDebugKotlin
./gradlew :app:testDebugUnitTest
```

`assembleDebug` needs the git submodules (`third_party/projectm`, `libusb`)
checked out; without them it fails for reasons unrelated to your change.
Fetch them **recursively** — projectM has its own nested submodule
(`third_party/projectm/vendor/projectm-eval`), and a plain `--init` leaves it
empty, so CMake stops with "`vendor/projectm-eval` does not contain a
CMakeLists.txt file":

```
git submodule update --init --recursive --depth 1
```

The MilkDrop preset pack the visualizer ships is not a submodule. It is
committed at `app/src/main/projectm-assets/presets`, and a build task packs it
into one `assets/projectm/presets.zip.xz`. Never put presets under
`src/main/assets/`. Everything there is copied into the APK as-is, next to the
pack. A submodule there used to do exactly that: about 29 MB of loose `.milk`
files that nothing ever opened.

Native code (C++ under `app/src/main/cpp`) has host test suites of its own,
and rules for what the phone's `-ffast-math` build does to it:
[`docs/agents/native-code.md`](docs/agents/native-code.md). Nothing runs any
test automatically: the one CI workflow (`.github/workflows/main.yml`) only
builds and signs a release.

## Strings

Every user-facing string is a row of `app/l10n/strings.tsv`, one column per
language. The eight `strings.xml` files are generated from it by
`python3 app/l10n/generate_strings.py` and are never edited by hand: the next
run rewrites them from the table, so a string added only to the XML vanishes
and a rewording made only there reverts. `StringResourcesTest` fails when the
XML and the table disagree. Names that are never translated (`app_name`,
`trypt_mania`) are listed in the script's `NON_TRANSLATABLE`. Plurals are rows
whose key ends `#one`, `#other` and so on, and the script refuses a row with
an empty language. What's New is no exception: from 1.9.51 on, every entry
(`ui/settings/WhatsNew.kt`) names its title and body rows (`titleRes`,
`bodyRes`), its section a row of `WhatsNew.sectionRes`, and the English
written in the entry must match the table's (`WhatsNewTest`). Recurring terms (tab names, settings paths) are fixed in
`app/l10n/GLOSSARY.md`; reuse its row, or add one first.

## There is no assistant in the app

An in-app assistant and an "ask for an EQ" sheet on the AutoEQ screen, both
calling a model's API with a key the listener typed in, were built on
2026-11-14 and taken out the next day (the owner's decision). Do not put them
back, or any other call to a model from the app, without being asked. What is
left of them is on purpose:

- `PreferencesManager.forgetAssistantKey`, run at every start: it takes the
  key and the model choice an earlier build stored off the phone. Nothing
  could show or delete them otherwise.
- `LogRedactor` still hides an `sk-ant-…` key in a log line
  (`LogRedactorTest`): a line from one of those builds may carry one.
- `docs/manual.md`, the manual that was written for the assistant. It is a
  document now and is not in the APK.

The live log (`docs/agents/logs.md`) was built in the same days and
stays.

Lyrics by AI (`docs/agents/lyrics-ai.md`) is not one of these: a speech model that runs on the
phone and sends nothing anywhere, imported from TrypT-Recorder at the
owner's request on 2026-12-03.

## Fresh cloud container setup

A cloud session starts with no Android SDK, so even `compileDebugKotlin` fails
with "SDK location not found". This is everything a release APK needs:

```
export ANDROID_HOME=/root/android-sdk
mkdir -p $ANDROID_HOME/cmdline-tools && cd $ANDROID_HOME/cmdline-tools
curl -sSo t.zip https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
unzip -q t.zip && mv cmdline-tools latest && cd -
yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses
$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "platforms;android-37.1" \
    "build-tools;36.0.0" "platform-tools" "ndk;29.0.14206865" "cmake;3.22.1"
echo "sdk.dir=$ANDROID_HOME" > local.properties   # gitignored
git submodule update --init --recursive --depth 1
```

The platform and build tools are enough for compiling and unit tests. The
NDK, CMake and submodules are needed for anything that assembles an APK. Keep
the versions in step with `compileSdk`, `ndkVersion` and the `cmake` block in
`app/build.gradle.kts`.

Release signing needs the keystore, which is never committed. The owner
uploads `tryptify-release.jks` and its password note into the session; copy
the `.jks` outside the repo and write a `keystore.properties` in the repo root
(gitignored) with `storeFile`, `storePassword`, `keyAlias=tryptify` and
`keyPassword`. Without that file `assembleRelease` does not fail: the release
build type is left with no signing config, so it writes an unsigned
`app-release-unsigned.apk` (the build file says the same), which will not
install. Check that the signing certificate's SHA-256 starts `70:96:05:04`
before handing an APK over. For Trypt Mania's servers, see `docs/agents/release.md`.

Discord's SDK: attach `tryptz/tryptify-servers` and run
`tools/fetch_discord_sdk.sh` before a release build. Never ask the owner to
upload it.

## Commits

Author as `tryptz` <216453278+tryptz@users.noreply.github.com> (GitHub's private address, never the
owner's real email). No co-author trailers and no tool attribution in commit
messages, PR bodies, or code comments.
