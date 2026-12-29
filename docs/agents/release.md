# Release builds

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on a release build, the APK's size, the built-in servers, version names, sending the APK.

## What makes the APK its size

**What makes the APK its size** (2026-12-02, when it went from 112 MB to
about 60): the preset pack is a zip of stored entries inside one xz stream
(`PackProjectMPresetsTask`), about 3 MB where the same presets deflated one
by one were 29 MB, since they are 117 MB of text that repeat each other; the
phone unpacks it once (`ProjectMAssetInstaller`, `ProjectMAssetInstallerTest`
holds every preset to the committed one). A release carries ARM code only
(`arm64-v8a`, `armeabi-v7a`): the x86 and x86_64 copies were 22 MB, for
emulators and Intel Chromebooks. Debug builds keep x86_64, and
`-Ptryptify.x86_64=true` adds it to a release. What is left is mostly native
code (about 27 MB, stored uncompressed so Android can run it in place), the
dex (10 MB) and the Atmos test clip (`assets/atmos_test.mp4`, 8.6 MB).

## Trypt Mania's built-in servers are build secrets

A release ships with one TryptMania Parser server built in, the rooms server
for multiplayer and listening parties. Its address carries a secret path, so it
comes only from the gitignored `local.properties` or the environment, never
from the repository (`app/build.gradle.kts`):

| `local.properties` key | or environment variable | becomes | what it is |
|---|---|---|---|
| `tryptmania.roomsServer` | `TRYPTMANIA_ROOMS_SERVER` | `BuildConfig.BUILT_IN_ROOMS_SERVER` | the multiplayer rooms server |
| `tryptmania.cpuServer` | `TRYPTMANIA_CPU_SERVER` | `BuildConfig.RETIRED_CPU_HOST_SHA256` (its host's hash only) | the chart server, **never built in** |

**The chart server is never put in the default API list** (the owner's rule).
No build adds it under Settings › Connections, and charting waits until the
listener adds a server there. Builds before 2026-10-23 did add it, so the
build carries only the SHA-256 of its host, and `PreferencesManager.
seedBuiltInServer` takes that entry out once (`retired_cpu_server_removed`);
one the listener adds again stays. The address itself is not in the APK.

The `local.properties` key wins over the variable. A release build for the
owner needs the rooms key. Without it there is no rooms server; with it,
`BuiltInServer` puts it back in that list on every read, and the list shows
only its host.

The rooms server moved to Cloudflare (`rooms/` in the servers repository,
see `servers-and-website.md`) at
`https://rooms.tryptify.com`, which a release build sets as
`tryptmania.roomsServer`. That address has no secret path, since the website's
party page talks to it as well; the old Railway server's address had one, and
it stays a secret like the chart server's. The old entry sat ahead of the new
one in the saved list and would still have been picked, so builds since take
it out once (`BuiltInServer.withoutOldRooms`, `old_rooms_server_removed`),
recognised by the shape older builds gave it: a rooms-only entry under a long
hex path on another host.

Never print, log or commit the values, and never write them into a document, a
test, a commit message or a chat reply. Anyone with the APK can dig them out;
the repository must not hand them out as well. To check without showing a
value:

```
cut -d= -f1 local.properties     # the key names only
f=app/build/generated/source/buildConfig/release/tf/monochrome/android/BuildConfig.java
grep -c 'BUILT_IN_ROOMS_SERVER = ""' $f   # 0: the rooms server is built in; 1: left out
grep -c 'BUILT_IN_CPU_SERVER' $f            # always 0: the chart server is never built in
```

After a release build, the first prints `0` when the rooms server is built in
and `1` when it was left out; the second must print `0`. The cloud setup (root `AGENTS.md`) writes `local.properties` with
`>`, which replaces the file, so add these keys after it, not before. The CI
workflow sets neither variable, so an APK it builds has no built-in servers.

The other settings `local.properties` can override (`themeStore.url`,
`scxyt.url`) are public and have committed defaults.
They are not secrets, but the rule for `local.properties` stays the same: it is
never committed.

## Discord's Social SDK is fetched, never committed

Run `tools/fetch_discord_sdk.sh` before a release build. It copies
`discord_partner_sdk.aar` from the private `tryptz/tryptify-servers` (branch
`tryptz/build-files`) into `app/libs-private/`, which is gitignored, and checks
its SHA-256. In a cloud session attach that repository first (`add_repo`, read
access is enough); don't ask the owner for the file. Without it the build
succeeds with no Discord app presence, so check the APK holds
`libdiscord_partner_sdk.so`. The file is Discord's and this repository is
public: never commit it here.

## Baseline profile

`:app` ships `androidx.profileinstaller`, but the only profiles it has to
install are the ones the AndroidX libraries ship — nothing describes this
app's own startup, nav host or list rows yet. `:baselineprofile` is the module
that records that. The only way to know which code is hot is to run it, so it
needs an emulator or a phone:

```
./gradlew :app:generateBaselineProfile
```

By default it starts two Gradle-managed AOSP emulators of its own (Pixel 6 on
API 34, and Pixel 5 on API 30 for the branches older Android versions take) and
merges what both record. `-Pbaselineprofile.device=connected` uses a plugged-in
phone instead. A release build has no x86_64 code (see "What makes the APK
its size" above): on an x86_64 emulator, add `-Ptryptify.x86_64=true`.

The result lands in `app/src/release/generated/baselineProfiles/` and is meant
to be **committed**: it is an input to the release build, not an artifact, so a
release does not depend on someone having a phone plugged in. At 1.9.4 nothing
has been committed there yet. `.gitignore`'s text-file rule is anchored to the
repository root (`/*.txt`), so that path is not ignored and needs no negation;
an unanchored `*.txt` would make the profile vanish silently while the build
still succeeds.

Needs the submodules, like anything else that assembles an APK.

Two things to know before trusting it. The Baseline Profile Gradle Plugin
prints a warning that it was tested only against AGP 9.0.0-alpha01 while this
project is on 9.0.0 — the warning is left switched on deliberately rather than
silenced, because nobody has verified generation on this combination yet.
And regenerate the profile when startup or the first screens change shape: a
stale profile is not wrong, only progressively less useful.

## Version names

The in-app update check (`AppVersion`, `UpdateChecker`) compares the GitHub
release's tag with the installed version part by part, as numbers. So 1.9.6
is older than 1.9.51 (6 against 51), and a phone on 1.9.51 would never have
been offered it: that release is 1.9.60 for that reason. Every later name
must compare above 1.9.60: 1.9.61 or 1.10.0, never 1.9.7. The tag is the
version name exactly, and `versionCode` still goes up by one.
`AppVersionTest` holds the ordering.

## Commit first, then build

The app's label (`BuildConfig.GIT_COMMIT`, the live log's `build`) is the
commit that was checked out when Gradle started. On 2026-12-29 four APKs were
built before their commit was made, so each carried the one before it, and the
owner was told three times that the build they had installed was not running.
Commit, then start `assembleRelease`, and before sending check that the APK's
own label is the hash in its name:

```
for d in $(unzip -Z1 app-release.apk 'classes*.dex'); do unzip -p app-release.apk $d; done | strings | grep -c "$(git rev-parse --short=8 HEAD)"   # not 0
```

## Sending files to the owner

The file upload limit is 30 MiB per file, so anything over 30 MB (the 1.9.4
release APK is about 94 MB) goes as **zip parts**, never as one file and never
left undelivered:

```
zip -q -9 Tryptify-<version>-release.zip app-release.apk   # -9, never -0: see below
split -b 29M -a 3 --numeric-suffixes=1 Tryptify-<version>-release.zip Tryptify-<version>-release.zip.
```

**Compress it, for fewer parts** (the owner, 2026-12-29). An APK is not already
compressed: its native libraries are stored as they are, so Android can run
them in place. `-9` took a 92 MB one to 54 MB, two parts instead of four. `xz`
reaches 41 MB, which is still two parts, and is harder to open on a phone.

That gives `.zip.001`, `.zip.002`, … each under the limit. Prove the round trip
before sending: `cat` the parts back together and `cmp` the result against the
zip, `unzip -t` it, extract it and `cmp` the file against the original, and for
an APK check the signer again with `apksigner`. Send every part in one go, and
tell the owner to keep them in one folder and open the `.001` (ZArchiver or
MiXplorer on Android, 7-Zip on Windows), or `cat *.zip.0* > joined.zip`.

Do not use Info-ZIP's own split (`zip -s`, giving `.z01`, `.z02`, `.zip`). It
failed that round trip here — the rejoined archive was corrupt and the APK in it
was not the one built — and Android extractors handle it poorly anyway.
