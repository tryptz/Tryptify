# Tryptify for iPhone

The Android app, brought to iPhone from the same code. This file says how it
is put together and the rules that keep it one app. Read it before touching
`ios/`.

## The idea

There is no second copy of the app. `ios/` is a Gradle build of its own
(Kotlin/Native and Compose Multiplatform, Kotlin 2.4.21, Compose 1.13.0) that
compiles **the phone's own files** where they are, in `app/src/main/java`, for
`iosArm64` and `iosSimulatorArm64`. Three things make that possible:

1. **`ios/port/port.py`** reads those files at every build and writes them to
   `ios/app/build/ported` with a few mechanical changes (its header lists
   them). Line numbers stay the phone's, so an error at
   `ported/.../Foo.kt:120` is line 120 of the phone's `Foo.kt`.
2. **The stand-ins**, `ios/standins/`: the Java and Android classes the code
   names, in their own packages (`java.io.File`, `android.net.Uri`,
   `androidx.media3.common.Player`), written over iOS. Only what the app uses.
3. **`ios/native/`**: the phone's C++, unchanged, built for iPhone against a
   stand-in `jni.h`. An `external fun` in Kotlin becomes
   `Jni.callInt("Java_tf_..._nativeX", arrayOf(args))`, which finds the C++
   function in a generated table.

The Android build knows nothing of `ios/`, and `ios/` needs no Android SDK.

```
ios/port/check.sh java-base         compile one module here, on Linux, and list its errors
ios/port/check.sh app ui/player     the app: only the errors under a folder
ios/port/check.sh app --summary     the app: errors counted by folder
ios/port/check.sh app-tests         the tests, the phone's own among them ("Tests", below)
```

Linux type-checks everything (about a minute). Linking, the C++ for iPhone,
the simulator and the `.ipa` need a Mac: `.github/workflows/ios.yml`, on
GitHub's `xcode-27` machine.

## Where things are

| Path | What |
|---|---|
| `ios/port/port.py`, `excluded.txt`, `edits/` | which of the phone's files are taken, and the few text edits |
| `ios/port/port_tests.py`, `excluded-tests.txt`, `test-edits/` | the same for the phone's unit tests |
| `ios/standins/java-base` | `tf.tryptify.jvm.*` (what the JVM gives without an import, and `Jni`), `java.lang`, `java.util` and below, `javax.inject` |
| `ios/standins/java-io` | `java.io`, `java.nio`, `java.net`, `java.util.zip`, `java.security`, `javax.crypto`, `java.text`, `java.time`, `javax.xml` |
| `ios/standins/resources` | `R`, the strings, drawables and fonts from `app/src/main/res`, the assets, `androidx.compose.ui.res` |
| `ios/standins/android-core` | `android.*` but graphics and media, `androidx.core`, `.activity`, `.work`, `.browser`, `.documentfile`, permissions |
| `ios/standins/android-graphics` | `android.graphics` over Skia, the Compose functions that exist on Android only, Palette |
| `ios/standins/media` | `androidx.media3` and `android.media`: the player itself |
| `ios/app/src/iosMain` | iPhone files that take the place of an excluded one, the DI graph, the app's root |
| `ios/native` | the C++ build, `jni.h`, the audio output |
| `ios/shell` | the Objective-C entry point, `Info.plist`, the icon, `build-ipa.sh` |

## Rules

- **Prefer, in this order:** a stand-in that makes the phone's file compile
  unchanged; an edit in `ios/port/edits/<path>.edits`; an exclusion with an
  iPhone file of the same package and names under `ios/app/src/iosMain`.
- **Never change a file under `app/`** for the iPhone's sake.
- **A stand-in behaves as the original does** wherever the app could tell:
  the same exceptions, the same rounding, the same threading. One that cannot
  do its job on an iPhone says so honestly (an empty list, `false`, a clear
  exception the app already handles), never a fake success.
- **Never `TODO()`**, and never a silent stub for something the listener can
  press. If a feature cannot exist on iPhone it is listed below and its way
  in is hidden or says so.
- No `cinterop`, no `.def` files: Kotlin reaches iOS through `platform.*`
  and our own C++ through `Jni`. That is what lets Linux compile it all.
- **A path the app sees is never a real one.** An update moves the app's
  container, so `filesDir`, `cacheDir` and the rest are stable names
  (`/data/user/0/...`, `/storage/...`: `StoragePaths.kt`), safe to store and
  compare. `java.io` turns them into real ones by itself; whatever else is
  given a path (C++, NSURL, okio, Skia) gets `FilePaths.real(path)`, and a
  path C++ hands back goes through `StoragePaths.ownName`.
- Kotlin never runs on the audio thread. The output's callback is C++ and
  reads a ring that a Kotlin thread fills.
- `-ffast-math` rules hold here too (`docs/agents/native-code.md`).
- No secrets in the build: the rules of `CLAUDE.md` hold, and an iPhone build
  without the rooms key has no rooms server.

## What an iPhone cannot do

| On Android | Why not here |
|---|---|
| Exclusive USB DAC output (libusb) | iOS lets no app claim a USB device. A DAC still plays, through iOS |
| System-wide AutoEQ (Shizuku, session effects) | iOS has no such door: the EQ is for Tryptify's own sound |
| Android Auto, Quick Settings tiles, Glance widgets | Android's own |
| YouTube searched on the phone (NewPipe is a Java library) | the server is asked, as for SoundCloud: it needs the Tryptify sign-in, and YouTube may turn the server away |
| The Discord app's presence through its SDK | Android library |
| "System colors", the theme from the wallpaper | iOS has no such palette |
| The frame rate limit, and vsync off for the visualizer | iOS sets the rate Compose draws at |
| Scanning the whole phone's storage | an app sees its own folder and what the listener picks in Files |

## The app's own layer (`ios/app`)

### The graph

Hilt makes Java and rewrites class files, so it does not exist here. The
phone's files keep its annotations; `ios/standins/dagger` declares them, and
`ios/di-processor` (KSP) reads them at the build and writes one class,
`tf.tryptify.di.GeneratedGraph`. It knows `@Inject` constructors and fields,
`@Singleton`, `@Module` objects with `@Provides`, `@Binds`, qualifiers,
`Provider` and `dagger.Lazy`, `@EntryPoint`, `@HiltViewModel`, and
`@HiltWorker` with `@Assisted`. A missing binding, one bound twice or a circle
stops the build and names the constructor that asked ("graph: ..."). So do
multibindings and assisted view models, which the app does not use: teach the
processor before using one. A service needs no line of its own: every
`Service` in the sources is given to `ServiceHost`.

### The database

Room 2.8 on its bundled SQLite, from the phone's entities, DAOs and
`MusicDatabase`. A new install opens at the current version. When the phone's
version goes up, **nothing is done here**: the phone's `MIGRATION_x_y` run on
iPhone too, the same SQL, because `tf.tryptify.db.PhoneMigration` hands them a
`SupportSQLiteDatabase` over Room's connection. Two things to keep:

- A migration may call `execSQL` only. One that reads (`query`) needs that
  function added to `androidx/sqlite/db/SupportSQLiteDatabase.kt`.
- DAO functions are `suspend`, or return `Flow` or `PagingSource`. Room
  refuses a blocking one here, at the build.

### The network

`di/NetworkModule.kt` is written twice: the phone's on OkHttp, the iPhone's on
URLSession through Ktor. **A rule changed in one is changed in the other.**
Both check `CleartextPolicy` and put on a server's password at every hop, and
answer a refused Tryptify Stream pass once. `BuildConfig` is written by
`ios/app/build.gradle.kts` from the same `local.properties` and environment as
the phone's, and lands in `ios/app/build`, never in the repository.

### Tags

Tags are read by the app's own C++ reader. jaudiotagger is a Java library, so
`org.jaudiotagger` here is a small stand-in over that reader; what a download
is given is written by `tf.tryptify.tags.FlacFile` and `Mp4File`.

### Apple's glass, and the bright line

The mini player and the tab bar are iOS's own glass (`UIGlassEffect`, iOS 26
and up) where they float over the app: `tf.tryptify.glass`, `AppleGlass.kt`
and `AppleBars.kt`. The phone's `GlassTabBar` and `MiniPlayer` hand over at the
top of their glass path (`ios/port/edits`).

- **Only those two.** Apple's glass bends what lies behind it in the window, so
  it has to lie over the one view Compose draws the app in, in front of
  everything there. A card or a row in a list cannot be made of it, and neither
  can a pane another pane may cover.
- **What stands on it is a Compose view of its own**, see-through, inside the
  glass, with the app's composition locals handed over. Anything drawn in the
  app's view at that place is behind the glass and bent by it.
- **The app's own menus are drawn in that view too** (`GlassOverlay`), so while
  one is up the bars are the app's glass (`rememberBarsInFront`). Something new
  that the app draws over its bars has to be added there.
- **No layer of Compose's fades it.** `barsFade` tells it of the row's fade.
- The listener's switch for the panels' glass turns it off with the rest. Its
  sliders move the app's glass, which is what the Studio's preview shows.

Every other pane is the app's shader glass, with an even bright line round it
and round every glyph cut out of it (`Outline.kt`). Android has no such line
(the owner's decision, 2027-01-01): it is put into the phone's shader by an
edit. A pane that cuts glyphs out of its slab, or a glyph drawn as glass, has
to ask for `GlassOutline.EDGES`; the default sees only the slab's own corner.

### MilkDrop

projectM draws off screen on a thread of its own, at no more than a million
pixels, and Compose draws the picture (`tf.tryptify.visualizer`). It stops
before the app leaves the screen: iOS ends an app that uses OpenGL behind it.
The ambient blend is in `StageCanvas.kt`, in Skia's shading language, and is
kept in step with `visualizer/AmbientVisualizer.kt` by hand.

## Mac

What needs a Mac runs on GitHub's: `.github/workflows/ios.yml`,
started by hand (Actions, "iPhone build"). It leaves two artifacts:
`tryptify-ipa`, and `simulator` with pictures of the app running, its log and
any crash report. By hand on a Mac with Xcode 27, JDK 21, cmake and ninja:

```
ios/shell/build-ipa.sh                  ios/build/ipa/tryptify.ipa
ios/shell/build-ipa.sh --simulator      ios/build/ipa/simulator/Tryptify.app
ios/shell/simulator.sh                  starts that on an iPhone 18 Pro, with pictures
ios/native/build.sh device              the C++ alone
ios/native/tests/run.sh                 the C++ against our jni.h, on Linux; --sanitize too
```

**The self-test.** `simulator.sh` starts the app a second time with
`--selftest`, and it tries itself (`tf.tryptify.selftest`): the graph, the
stores, the DSP, the tags, a scan, a song of each kind with what reaches the
output listened to, the transport, the EQ, MilkDrop, then every main screen
through the app's own navigation, with a picture of each. One line a check in
`Documents/selftest.log`, the last `selftest: passed` or `selftest: failed n`;
`SelfTest.kt` says what the lines are. If the app falls, it is started again
past the check it fell in. A new screen or format gets a line there. The songs
are in `ios/shell/selftest` and go into the simulator's app only. A Mac with no
sound card needs a virtual one, or no song moves (`ios.yml` puts in BlackHole).

The `.ipa` has no signature of Apple's. AltStore, SideStore or Sideloadly
sign it for whoever installs it. With the secrets `IOS_P12_BASE64`,
`IOS_P12_PASSWORD` and `IOS_PROFILE_BASE64` the build signs it itself.

`-Ptryptify.shellOnly=true` (`--shell-only`) builds `ios/shell/hello` in place
of Tryptify: a page that calls the DSP, whisper.cpp, the RAR reader and
MilkDrop, and shows what they answer. While the file `ios/shell/shell-only`
exists, the workflow builds that one.

### Tests

The phone's own unit tests (`app/src/test/java`) run on the iPhone too,
unchanged: `port_tests.py` writes them to `ios/app/build/portedTests` as
`port.py` does the app, and JUnit is a stand-in over kotlin.test
(`ios/app/src/phoneTest`, with the little else that only they need). What is
left out, and why, is in `ios/port/excluded-tests.txt`; Robolectric and
Compose's test rule are most of it. Only `-Ptryptify.phoneTests=true` compiles
them, so a normal build does not wait for them.

```
ios/port/check.sh app-tests             they compile, on any machine
ios/port/check.sh standins-tests        so do the stand-ins' (src/iosTest)
ios/port/port_tests.py --list           how many are taken
ios/shell/tests.sh                      a Mac: all of them on a simulated iPhone
ONLY="java-io app" ios/shell/tests.sh   some of them
```

On GitHub it is the workflow's third job, for a run with `tests` ticked. The
results are on the run's page and in the artifact `test-reports`. A test that
crashes or hangs is told as such and the rest still run
(`ios/port/run_tests.py`). There is no C++ in a test: `System.loadLibrary`
throws there, as in the phone's own unit tests.

### The C++ (`ios/native`)

- `jni/include/jni.h` is a JNI of our own over Kotlin's pinned arrays.
  `generate_jni.py` reads every `Java_...` definition and writes the calls;
  `generate_jni.py check <folder>` compares them with what Kotlin asks for,
  and `build-ipa.sh` stops when the two differ.
- Each library is linked by itself into one object that shows only its table
  (`CMakeLists.txt` says why), so nothing in one can clash with another, and
  the `-ffast-math` of one never reaches another.
- `audio/` is taken whole: every source outside `audio/tests/`. Folders,
  flags and libraries it needs go in `audio/audio.cmake`, on the target
  `tryptify_audio`; the names of frameworks the app must link in a file
  `${OUT}/link.txt` it writes. Files in `audio/bundle/` go into the app.
- iOS has no framebuffer 0. projectM draws on the stage's own
  (`shim/gl/stage_gl.h`), and Kotlin code that binds 0 on Android binds
  `GlStage.nativeFramebuffer` here.

### What the shell calls in Kotlin

`ios/app/src/iosMain/kotlin/tf/tryptify/ios/Main.kt`, all on the main thread:

| Function | When |
|---|---|
| `installNative(find: COpaquePointer, free: COpaquePointer)` | first of all, before UIKit starts: hand both to `Jni.install` |
| `MainViewController(): UIViewController` | once, when the window is made |
| `openUrl(url: String)` | a `tryptify://`, `tf.monotrypt.android://` or `https://tryptify.com` link, or a `file://` of a song opened from Files. At a cold start it comes right after `MainViewController`, before the first frame, so it has to wait for the app to be ready. The file can be read where it is |
| `didEnterBackground()`, `willEnterForeground()` | the scene's |

When the system finished downloads in a background `URLSession`, the shell
posts the notification `TryptifyBackgroundURLSession`, its object the
session's identifier and `completionHandler` in its `userInfo`, to be called on
the main thread. Nothing has to listen.
