# Tryptify — notes for agents

Project notes live here and under `docs/`. `CLAUDE.md` imports this file and
adds the owner's standing rules (branch, secrets, how to report back).

## Read before changing the UI

[`docs/ui-invariants.md`](docs/ui-invariants.md) is the accepted look, and
every rule in it is a bug already found and fixed. Before changing anything
drawn on screen (Trypt Mania and the Discord presence artwork included), read
the sections for what you are touching: `grep -n '^###'` lists them. Don't load
the whole file (about 75,000 tokens). Tests such as `LightSchemesTest` and
`GlobeLandClipTest` hold some of these rules: if one fails, fix the code, never
the threshold.

To see whether a look changed since the baseline build (1.9.4), diff against
it. Cloud clones are shallow, so fetch it first:

```
git fetch --depth 1 origin 281c07a2318607851bb00744301551d9d5ef1faa
git diff 281c07a2 -- app/src/main/java/tf/monochrome/android/ui
```

## Notes by area

Read the file for the area before working on it; none of them load with this
one. [`docs/agent-playbook.md`](docs/agent-playbook.md) also has a section, with
invariants and the tests that hold them, for each of: Glass Surfaces, Music
Links, Realtime Audio, Playback Routing, Radio Ranking, Cloud Sync, Trypt
Mania, and Engineering Gates (dependencies, keep rules, known defects). This
file wins where the two differ. A pointer elsewhere to "AGENTS.md" and one of
these section names now means the file next to it.

| Read before working on | File | Sections in it |
|---|---|---|
| any C++ under `app/src/main/cpp`, or its tests | [`native-code.md`](docs/agents/native-code.md) | the native host tests and `-ffast-math` (from "Build and test") |
| a fresh cloud container, "SDK location not found", signing | [`cloud-setup.md`](docs/agents/cloud-setup.md) | Fresh cloud container setup |
| a release build, the APK's size, the built-in servers, sending the APK | [`release.md`](docs/agents/release.md) | What makes the APK its size; Trypt Mania's built-in servers are build secrets; Baseline profile; Version names; Sending files to the owner |
| the library, the scanner, tags, or a song or album id sent to a catalogue | [`library-and-catalogues.md`](docs/agents/library-and-catalogues.md) | The library reads its own folders and tags; A song's number does not say whose it is; A service the app no longer has |
| the player, Media3, the USB DAC, the cover's scratch | [`playback.md`](docs/agents/playback.md) | The player feeds the sound every 10 ms; The USB DAC is never taken from under Android's audio; Scratching the 3D spectrogram |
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

A cloud session starts with no Android SDK: set it up from
[`docs/agents/cloud-setup.md`](docs/agents/cloud-setup.md) first. Anything that
assembles an APK also needs the submodules, **recursively** (projectM has one
of its own):

```
git submodule update --init --recursive --depth 1
```

Never put visualizer presets under `src/main/assets/`: they are packed from
`app/src/main/projectm-assets/presets`
([`projectm-and-shaders.md`](docs/agents/projectm-and-shaders.md)).

Native code has host test suites of its own
([`native-code.md`](docs/agents/native-code.md)). Nothing runs any test
automatically: the one CI workflow only builds and signs a release.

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

The owner had it taken out. Don't add it back, or any other call to a model
from the app, without being asked. Two leftovers are on purpose:
`PreferencesManager.forgetAssistantKey` clears the key older builds stored, and
`LogRedactor` hides `sk-ant-…` keys. Lyrics by AI is separate and stays: it
runs on the phone and sends nothing.

## Commits

Author as `tryptz` <216453278+tryptz@users.noreply.github.com> (GitHub's private address, never the
owner's real email). No co-author trailers and no tool attribution in commit
messages, PR bodies, or code comments.
