# Tryptify for Windows

The Android app, brought to 64-bit Windows. It is a port in progress on the
branch `windows`: this file says what is decided, what is built, what is
proven and where, and what comes next. Read it before touching `desktop/` or
`shared/`.

## Decided by the owner

- **A full port of the Android app**, not a companion and not a web view.
  It takes many sessions; each one leaves the branch building and tested.
- **The branch is `windows`**, cut from `issues-155-156-157` (1.9.60).
- **It is tested on GitHub's Windows machine**: `.github/workflows/windows.yml`
  builds, tests and packages on `windows-latest` at every push to the branch.
  Nobody has a Windows PC in the loop, so a thing is "proven on Windows" only
  when that run says so.
- **The look is the phone's own.** The same liquid glass and the same visual
  settings (Player Visuals, themes, typography), from the same code, not a
  desktop imitation of it. A plain Material shell is scaffolding, never the
  goal ("Glass" below).
- **A USB DAC is driven through ASIO.** The phone's libusb driver
  (`cpp/usb/`) is not ported; exclusive output on Windows is an ASIO host.
- **Mouse and keyboard are first-class**, and a 16:9 monitor is the layout
  the window is designed for.

## What it is

`:desktop` is a Kotlin/JVM module on Compose Multiplatform for Desktop
(1.9.3, the version Haze 1.7.1's desktop build is made against; it takes
the project's Kotlin 2.1.0), drawn by Skia. It is packaged with the JDK that builds it (Temurin 21 on the
build machine) by jpackage: an installer (`.msi`, per user, no administrator
prompt) and the same program as a portable zip.

```
desktop/                     the Windows app
  native/touch/              tryptify_touch.dll: fingers and pens (C++, Win32)
  src/main/kotlin/.../touch  the touch layer's Kotlin half
  src/main/kotlin/.../shell  the window: layout, keyboard, mouse, player bar
  src/main/kotlin/.../pages  the pages
shared/src/main/kotlin       the app's own code with nothing of Android in it
shared/src/test/kotlin       its tests
```

```
xvfb-run -a ./gradlew :desktop:test          # Linux: the window tests need a display
./gradlew :desktop:run                       # on a PC
./gradlew :desktop:packageMsi :desktop:packagePortableZip    # on Windows only
```

`-Ptryptify.desktopOnly=true` leaves `:app` and `:baselineprofile` out of
the build (`settings.gradle.kts`), for a machine with no Android SDK. The
version is the Android app's `versionName`, read from `app/build.gradle.kts`
as text. `upgradeUuid` in `desktop/build.gradle.kts` is what tells Windows a
newer installer replaces an older install: never change it.

## Shared code

`shared/src/main/kotlin` is one more source folder of **both** `:app` and
`:desktop`, in the packages the code always had (`tf.monochrome.android.*`).
It is not a library module: the same compiler flags, the same `internal`,
the same tests, run by both builds, and no Android file's imports change
when a file moves there.

A file may move there when it uses only Kotlin, kotlinx and Compose's common
API: no `android.*`, no `R`, no Hilt, no `androidx.*` that has no desktop
artifact. `:desktop` is plain Kotlin/JVM, so there is no `expect`/`actual`.
Where shared code needs something of the platform it asks through an
interface or a `CompositionLocal` the platform provides, or each module
holds a file of the same name.

Moving a file is a rename and nothing else: `git mv`, then
`./gradlew :app:testDebugUnitTest` and `:desktop:test`. So far: the colour
schemes and their rules (`ui/theme/Color.kt`, `ColorBlend.kt`,
`ColorSchemes.kt`, `LightSchemes.kt`, `Dimensions.kt`),
`TypographySettings` and their tests.

Resources are not copied either. `:desktop` reads the phone's own files
where they are: the eight generated `values*/strings.xml` (`StringTable`),
the `ic_glass_*.xml` vector icons (`AppIcons`) and `font/inter_*.ttf`. A new
string for Windows is a row of `app/l10n/strings.tsv` like any other
(`desktop_*`), in all eight languages.

## Touch

Compose for Desktop hears a finger as a mouse: Windows turns the touch into
mouse messages and Compose calls every pointer a mouse, so a list does not
scroll under a finger, there is no pinch, and a long press is a held click.
The app reads touch itself instead.

- `tryptify_touch.dll` subclasses the window Skia draws to and takes
  `WM_POINTER*` (finger, pen, eraser, hover, pressure, up to ten contacts),
  in physical pixels, with the frame's history. It swallows the mouse
  messages Windows makes up after a touch, so a tap is not also a click.
- `TouchFrameTranslator` turns a frame of contacts into the scene's events:
  a cancelled contact (a palm, an edge swipe) is never a tap, ids are never
  reused, a contact first seen already down is pressed where it is.
- `TouchInjector` hands them to the scene as `PointerType.Touch`
  (`ComposeSceneAccess` is the one reflective step, on public members; if a
  later Compose moves it, touch stands down and the build's tests fail).
- `TouchKeyboard` asks Windows for its touch keyboard (`IInputPane2`) when a
  finger taps into a text field, and hides it only if the app showed it.
- It only ever adds. Not Windows, no DLL, a moved scene: `WinTouch.status`
  says why (Settings › Touch and input shows it) and the app runs as Compose
  always has.

Tests: `TouchFrameTranslatorTest`, `TouchInSceneTest` (a real window, any
system), `TouchRulesTest`, and `WinTouchWindowsTest`, which runs only on
Windows: contacts made up inside the DLL are sent as the real messages
through the window's own procedure, on the window's own thread (Windows
refuses a `WM_POINTER` message for a pointer it does not know when it is
sent from another thread: the first run there failed on exactly that), and
one test asks Windows to inject touch for real (it is skipped, saying why,
where Windows refuses). A mouse click cannot be made up from messages, since
Java asks Windows whether the button is really down, so that test moves the
system's own mouse.
`desktop/native/check-mingw.sh` cross-compiles the DLL on Linux to hold its
exports to the Kotlin names; the build that ships is Visual C++'s.

## The window: 16:9, mouse, keyboard

`ShellLayout.forWindow` is the one place a size becomes a layout:

| Width | Layout |
|---|---|
| under 720 dp | the phone's: tabs at the bottom, a mini bar |
| 720 to 1119 | a rail (96 dp) and the full player bar |
| 1120 and up | a sidebar (232 dp), the full bar, and a side panel (360 dp) beside the page when the page keeps 720 |

A window under 520 dp high is `short`: a rail and a mini bar. Text columns
stop at a reading width (720 to 840 dp) instead of running the width of a
monitor. The window opens at 1280×720, remembers where it was, and never
opens off screen or larger than the smallest screen
(`WindowPlacementRules`).

Each way in has its own rule (`ActionSurface`, `ShellInput`, `Shortcuts`):

| | does |
|---|---|
| mouse click | selects (or activates what cannot be selected) |
| double click, Enter | activates |
| right click, the Menu key, Shift+F10 | the menu, on release |
| finger tap | activates |
| finger held, then lifted | the menu; the row is ringed once the hold has taken |
| Tab, arrows | move the focus, and only then is a focus ring drawn |
| Space | play or pause, except in a text field or while the keyboard steers |
| wheel over the volume | volume |
| a mouse's Back and Forward buttons | back and forward |

Sliders are a desktop's (`ShellSlider`): a thin line, a knob on hover, a
32 dp hit height, and a seek that is sent when the hand lets go.

### What Compose for Desktop does, found by test

Each of these cost a failing test; none is in its documentation.

- Outside a Material `Surface`, `LocalContentColor` is black.
- `awaitFirstDown` returns for the primary mouse button only.
- An inner `clickable` consumes the down on the main pass, so an outer
  long-press detector never fires: watch on `PointerEventPass.Initial`.
- A cancelled touch arrives as an event with every pointer up **and already
  consumed**, not as an exception. Check `isConsumed` before acting on a lift.
- `clip(shape)` changes hit testing: a rounded corner is not clickable.
- A `testTag` after `padding` reports the padded inner bounds.
- `hasVisualOverflow` is unreliable for an ellipsised label; use
  `multiParagraph.didExceedMaxLines`.
- A key event is offered to the window and to the root: the same native
  event heard twice is one key press.

## Glass

**Not ported yet, and the next thing.** The window today is drawn with
Material 3 in the phone's colour schemes, which is not the look the owner
asked for.

The phone's glass is `ui/player/LiquidGlass.kt`, `LiveGlassLens.kt`,
`GlassBackdropArt.kt` and `ui/components/Glass*.kt` over Haze 1.7.1, set by
`PlayerGlassSettings` and `LyricsFxSettings`. All of it is Compose plus
AGSL, and AGSL is Skia's shader language: the desktop's Skia compiles the
same source. So the plan is to share the code, not to draw something like
it:

1. Haze for the desktop, and the settings classes into `shared/`.
2. The shader sources into `shared/`, and one seam for making an effect from
   one (Android: `RuntimeShader` and `RenderEffect`; desktop: Skia's
   `RuntimeEffect` and `ImageFilter`). A test compiles every shader with the
   desktop's Skia.
3. `playerGlass`, `glassFrost`, `GlassPanel` / `GlassMaterial`, `GlassPress`,
   `GlassInk`, `materialSurface`.
4. `GlassTabBar`, `MiniPlayer`, the live lens, the search bar and overlays.
5. The window's root as the phone's: one haze source, the chrome and the
   overlays its siblings.
6. The Player Visuals Studio and the Appearance settings, on the same
   stored JSON.

The rules in `docs/ui-invariants.md` are rules of that code and come with
it. What has no desktop counterpart: the gravity tilt (no sensor; tilt is 0
by default anyway) and Material You.

## What is proven, and where

| | Linux (this repository's sessions) | Windows (the workflow) |
|---|---|---|
| `:desktop` compiles | yes | at the first run |
| layout, keyboard, mouse and finger paths | yes, under Xvfb | at the first run |
| the DLL builds | cross-compiled with MinGW, exports checked | Visual C++, at the first run |
| real `WM_POINTER` messages reach Compose as touch | cannot run | `WinTouchWindowsTest`, at the first run |
| the touch keyboard appears | cannot run | not tested: needs a tablet |
| installer and portable zip | cannot run | at the first run, with the packaged app's self-test |
| `:app`'s own tests with `shared/` | 3567 pass | not run there |

Nothing has run on a real touch screen. The first person with a Windows
tablet should open Settings › Touch and input, read the status line and use
the touch pad there.

## Not there yet

The pages (Home, Discover, Radio, Library) say "Not on Windows yet". There
is no audio engine, no library, no sign-in and no playback: the player is
`IdlePlayer`. In order:

1. Glass and the visual settings (above).
2. Sign-in and the catalogue (the API client, `HiFiApiClient` and the
   repositories behind an interface in `shared/`).
3. Playback: decoding and output (WASAPI shared first), the queue, gapless.
4. The DSP (`cpp/dsp/`, already built and tested on desktops) as a Windows
   DLL, and the equalizer pages.
5. The local library: folders and tags (`cpp/tags/` over TagLib builds on
   Windows).
6. Exclusive output: WASAPI exclusive, then ASIO for a USB DAC.
7. Lyrics, the visualizer (projectM has a Windows build), Trypt Mania,
   Connect, listening parties, Cloud.
8. Media keys and the system's media controls, a tray icon, file
   associations, updates.
