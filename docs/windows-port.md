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
`TypographySettings`, their tests, and the glass (below): the settings
(`PlayerGlassSettings`, `LyricsFxSettings`), the performance switches, the
material (`ui/player/LiquidGlass.kt`, `LiveGlassLens.kt`,
`GlassBackdropArt.kt`, `GlassShadow.kt`, `PlayerDesignTokens.kt`) and what
is built from it (`ui/components/GlassPanel.kt`, `GlassPress.kt`,
`GlassInk.kt`, `MaterialSurface.kt`, `ui/navigation/BottomChrome.kt`,
`GlassTabBar.kt`, `ui/components/MiniPlayer.kt`, `MiniPlayerTakeover.kt`,
`ui/player/MorphingCoverArt.kt`, `ui/theme/Motion.kt`, `Type.kt`), and the cover's 3D spectrogram with its analysis
(`ui/player/Spectrogram3D.kt`, `SpectrogramPlayhead.kt`, `ScratchHandle.kt`,
`audio/eq/SpectrogramMaker.kt`, `SpectrogramFeed.kt`, `SpectrogramBands.kt`,
`audio/scratch/ScratchDeck.kt`, `domain/model/Spectrogram3DSettings.kt`,
`ui/settings/DemoSpectrum.kt`), and the lyric view with its effects
("Lyrics" below): the view (`ui/player/LyricsHero.kt`), its clock, what is
sung and the soft focus (`LyricClock.kt`, `LyricsSung.kt`,
`LyricsSoftFocus.kt`), the effects (`LyricsGodRays.kt`,
`LyricsBackdropFx.kt`, `LyricsCurvature.kt`, `LyricGlass.kt`,
`LyricsShadow.kt`, `LyricsBassFx.kt`, `LyricLamp.kt`), the blurred cover
behind the player (`BlurredCoverLayer.kt`), `OutputSyncDelay.kt`,
`ui/components/OnScreen.kt`, the lyric formats (`data/api/LrcFormat.kt`,
`TtmlLyricsParser.kt`, `LyricsText.kt`, `LyricsMatch.kt`,
`util/RomajiConverter.kt`) and what those lean on: the app's models
(`domain/model/Models.kt`, `PresetHeadphone.kt`),
`data/playlistfix/TrackMatcher.kt` and `data/local/tags/TrackNames.kt`,
`ArtistTitleSplit.kt`, and the beat engine with the music links' own
measuring (`ui/player/LyricsBassPulse.kt`, `audio/eq/LinkBandAnalysis.kt`,
`domain/model/MusicLink.kt`, `LinkFormula.kt`), and MilkDrop's wrapper
and preset pack (`visualizer/ProjectMNativeBridge.kt`,
`ProjectMPresetPack.kt`; "MilkDrop" below).

A file moved out of a folder and back in the same session can be left out
by the incremental compiler with no error: on 2026-12-03 `:app`'s suite
passed without `SpectrogramPlayheadTest` in it, and only the count (one
class short) said so. After such a move run
`./gradlew :app:compileDebugUnitTestKotlin --rerun`, and compare the number
of tests with the last run's.

A file that is half Android is split, the Android half staying in `app/`
under a name of its own (`CoverBitmaps.kt`, `AlbumColorsLoad.kt`,
`LyricsVisualizerBand.kt`, which kept the visualizer band when the lyric
lamp left it for `LyricLamp.kt`). A test in `app/` that reads the sources as text
reads both folders (`SourceRoots`), and so does
`tools/log_reports/app_tags.py`.

Resources are not copied either. `:desktop` reads the phone's own files
where they are: the eight generated `values*/strings.xml` (`StringTable`),
the `ic_glass_*.xml` vector icons (`AppIcons`) and `font/inter_*.ttf`. A new
string for Windows is a row of `app/l10n/strings.tsv` like any other
(`desktop_*`), in all eight languages.

**The window's type is the owner's** (2026-12-04): their phone's main font,
Orbitron, with their Fonts page's table (`FIRST_TYPOGRAPHY` in
`DesktopTheme.kt`), built by the phone's own `buildTypography`
(`ui/theme/Type.kt`, in `shared/` since that day; the phone's Inter is
`InterFont.kt`, per build). The phone fetches Orbitron from its font
library; this window has none yet, so it ships with it: its six weights,
400 to 900, from the Latin subset the owner sent (`resources/desktop/font/`,
with the SIL Open Font License that lets it ship, as `OFL.txt` beside
them). A style asking for Thin or ExtraLight is drawn at 400, the
lightest Orbitron has, as the phone draws it. Letters outside that subset
(Turkish ğ and ş, Japanese, Chinese) come from a system font, as on the
phone. The table's Label Small was not on the owner's screen and keeps the
app's own. `DesktopTypeTest` holds the table to the owner's screen, the
font to the weights it asks for, and the files to the build.

**Settings › Fonts chooses the window's font** (2026-12-04): Orbitron (a
new install's), Inter (the phone's own), or any Google Fonts family,
searched and downloaded on the page; the owner's table is laid over
whichever is chosen (`TryptifyShell` sets the typography; the choice is
`DesktopSettings.font`, `orbitron`, `inter` or `google:<id>`). The page is
the phone's Google Fonts browser (`GoogleFontsBrowser`, `shared/`) with the
window's two fonts at its head. The catalogue and the files come through
google-webfonts-helper (`gwfh.mranftl.com`, `GoogleFonts`): its JSON lists
every family and links each style's TTF on `fonts.gstatic.com`, the only
host a file is taken from. A family is kept in `%APPDATA%\Tryptify\fonts\<id>`,
each upright weight a `<weight>.ttf` and a `font.json`, written whole or
not at all. A family with capitals and no small letters is given its small
letters as its capitals (`CapitalsOnly`, the `cmap` alone rewritten), so a
word is never half in another font. The window opens in a chosen family
from its first frame (`ShellState.startFont`); one that has gone is
Orbitron. `FontsPageTest` runs it against answers of its own
(`FontFixtures`), never the network.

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
- A mouse resting over a control is a pointer hovering there, and the scene
  hands that control a finger's press together with it. A scroll, a pinch
  and a pager start only from an event in which every pointer went down,
  so over a resting mouse a finger scrolls nothing, while a tap on another
  control works. The touch layer tells the scene the mouse has left as the
  first finger arrives (`TouchInjector.mouseLeaves`). Found by the Windows
  run, where the machine's pointer was where a test had left it; it was not
  a fault of the test (`TouchInSceneTest`, the "resting mouse" tests).
- With no GPU, a frame of the glass takes about a tenth of a second.

## Glass

The window is drawn in the phone's own glass, from the phone's own files.
Nothing in `desktop/` draws glass: a pane there is the phone's
`GlassMaterial` (the live lens or the frost, and the slab the shader
bevels), a button its `PressableGlass`, the shadow its `GlassBarShadow`,
and the settings are `PlayerGlassSettings`, stored as the same JSON under
the phone's key names.

**How Android's shader classes compile here.** The glass is written against
`android.graphics.RuntimeShader` and `RenderEffect`. AGSL is Skia's shading
language and those two classes are thin wrappers over Skia, which is what
this build draws with. So `desktop/src/main/kotlin/android/` holds the few
Android classes the glass names, each a few lines over Skia
(`RuntimeShader`, `RenderEffect`, `Shader`, `BitmapShader`, `Bitmap`,
`BlendMode`, `ColorFilter`, `Color`, `Build`, `Log`), and
`androidx/compose/ui/graphics/AndroidRenderEffectOnSkia.kt` gives Compose's
`asComposeRenderEffect()` for them. The phone's files compile unchanged,
and the tests that read them as text (`SharedShaderUniformsTest`,
`GlassSlabCornerTest`) still read the code both builds run. A blur's radius
is turned into Skia's sigma as Android does it (`RenderEffect.sigmaOf`).

Add to those stand-ins only what a shared file needs, and never a class
that would behave differently from Android's in a way the shared code
could see.

**What each build answers for itself**, in a file of the same name in
`app/` and `desktop/`:

| File | The phone | The PC |
|---|---|---|
| `ui/player/LensPlatform.kt` | the view says before each draw; the page's capture repaints itself inside the lens | the page says when it was drawn again (`lensSource`), and a lens draws in the frame after |
| `ui/player/GravityTilt.kt` | the gravity sensor | level |
| `performance/PerformanceLocals.kt` | measured at start | the top tier |
| `ui/player/VisualLinks.kt`, `domain/model/LinkArea.kt` | the music links | nothing is linked yet: the file player does not feed them |
| `debug/FrameStallLog.kt` | counts what the glass drew | counts nothing |
| `ui/player/SpectrogramMesh.kt` | Android's `drawVertices`, arrays with a count | Skia's, arrays of exactly the size, the shader made for the draw |
| `ui/player/CoverPicture.kt` | Coil, by the cover's address; the two lyric notices from `R.string` | the cover in the music file's tags (the "address" is the file's path); the notices from `StringTable` |
| `ui/player/LyricsBassSource.kt` | the bass from the spectrum tap's short-window analysis | the file player, asked each frame (`LyricsBass`, `FilePlayer.bandDb`) |
| `ui/player/LyricsMotionBlur.kt` | `cpp/motion` through JNI | none: a line glides sharp (`lyricMotionBlurSupported()` is false) |
| `ui/glyph/GlyphTvShader.kt` | the CRT over the lyrics when the app's tube is on | never |
| `ui/theme/ImportedFonts.kt` | a lyric font the listener imported | none imported: the theme's |
| `domain/model/VisualLinkTargets.kt` | which settings a music link may move | none: a saved link names nothing this build can move |
| `visualizer/ProjectMLibraries.kt` | projectM's three libraries of the APK | the DLLs beside the program (`NativeLibraries.loadVisualizer`) |
| `ui/components/SearchWords.kt` | the search bar's three spoken labels from `R.string` | the same strings from `StringTable` |
| `ui/components/OverlayPlatform.kt` | Android's Back closes the overlay's pane; its dismiss label from `R.string` | Escape does, through the shell (`OverlayBack`); the label from `StringTable` |

**The lens and a still window.** On the phone the page's capture is a
render node drawn inside the lens's own, so a list scrolling under a pane
repaints the pane by itself. On Skia a layer drawn into another is a
recorded picture: the lens would show the page as it was. The first answer
drew every lens every frame, which never lets the window rest. Now the box
that is the haze source says each time it is drawn again
(`Modifier.lensSource()`), a lens draws in the frame after each such
change, and while the page keeps changing that is every frame, after the
page in the same frame. The source box needs a layer of its own
(`graphicsLayer()` before `hazeSource`), or a pane drawing would draw the
page, which would tell the panes to draw. `GlassIdleTest` holds both: a
still window asks for no frame, and a changed page reaches the glass.

**The frame** (`shell/ShellGlass.kt`, `TryptifyShell.kt`) is the phone's
root arrangement: the page is the haze source and runs the whole window,
and the sidebar, the strip at its head, the player bar, the tabs and the
panel are panes beside it, never inside it, each a gap (`ChromeGap`) clear
of the window's edge. A page scrolls under the panes at its head and foot
and its content stops clear of them (`LocalPageInsets`, as the phone's
`LocalBottomChromeInset`). The frame wears the Studio's "UI panels"
material; the panel that shows what is playing wears "Player", frosted.

One thing is the PC's own: `ShellGround`, two soft pools of the theme's
colours in the page's ground. The phone's page is one flat colour because
there are covers and lists under its glass wherever it is; a wide window
has long stretches of bare page under its sidebar, and glass over a flat
colour has nothing to bend. It goes when the covers and a theme's picture
are here.

**The settings** are Settings › Player Visuals Studio (`pages/VisualsPage.kt`):
the phone's two materials, its themes (`PlayerGlassSettings.PRESETS`) and
its sliders, with the phone's names, ranges and order (`GlassKnobs`), and
"Remove liquid glass". There is no preview: the window round the page is
the glass being changed. Left out because a PC has nothing for them yet:
the tilt, the mini player's progress line and the glass scrubber. Not here
yet: the page's background colour and its picture, and rendering quality.

**A new install's glass is the owner's own two looks** (2026-12-04),
not the phone's first (Float): "w" for the panels, clear and bright with
almost no frost or shadow and no progress line on the mini player, and
"wp" for the player, thin and deep with a full reflection and a soft
shadow (`DesktopSettings.FIRST_PANELS_GLASS`, `FIRST_PLAYER_GLASS`). Both
keep the tint at 0, the theme's accent, so they are cyan on Ocean and grey
on the default Monochrome Dark; the owner kept the theme the listener's
choice. "Reset to defaults" on either tab goes back to that tab's look.
`DesktopSettingsTest` holds each to the code the owner shared from the
phone, field for field, so a look and its code cannot drift apart. A
glass the listener chose is kept as before; only an unset one starts
here.

**Saved themes and their codes** (`pages/ThemeShelf.kt`, one shelf for the
glass and one for the lyrics): the phone's "Save", "Import", and a saved
look's "Share" and "Delete", in the phone's words. They are kept in the
phone's own lists (`player_glass_custom_presets_json`,
`lyrics_fx_custom_presets_json`) and a code is the phone's
(`PlayerGlassPreset.encode`, `LyricsFxPreset.encode` in `shared/`:
`TRYPTGLASS1:` and `TRYPTFX1:`), so a code made on a phone is taken here
and the other way. The names follow the phone's two rules (`ThemeNames`):
saving under a name already there replaces that one, an imported name
already there gets " (2)". What a PC does its own way:

- Where the phone opens a dialog, a card opens in the page under the
  heading. A dialog would be a window of its own over the frame's glass.
- "Share" puts the code on the clipboard and the line under the heading
  says so (`desktop_theme_code_copied`): Windows has no share sheet to
  hand a text to. "Paste from clipboard" reads it back.
- `decode` does not look at a code's mark, so a lyric code read as a
  glass theme would be a theme with nothing set under the preset's name.
  `ShellState.importGlassTheme` and `importLyricsTheme` refuse the other
  kind's mark; the phone has the same gap and is left as it is.

**The glass's own tint** (`TintPicker`, same file) is the phone's "Button
glass tint": "Current" while the glass takes the theme's accent (the value
0), "Custom" for a colour of the listener's, picked with the phone's three
sliders (hue, saturation, brightness), and "Use current album colour",
which goes back to 0. No theme changes it. `ThemeShelfTest` holds all of
this, and the words to the phone's `LyricsFxStudioScreen.kt`.

**The search bar is the phone's** (`GlassSearchBar.kt` and
`SearchOverlay.kt`, in `shared/` since 2026-12-04; `pages/Pages.kt`,
`SearchPage`): a pane of glass pinned under the header, the page running
beneath it with the bar's height as its top inset, never a text field in
the page's column. The overlay owns its backdrop (the page under the bar,
not the app's), so it is glass in a page with something real to bend. Two
things were added for a window, both off unless asked for: `barModifier`
holds the pane to the width of the column it searches, and `fieldModifier`
gives the field a second focus requester (Ctrl+F, Ctrl+K and the slash
send the caret there) and a test's name. The caret does not come with the
page: arriving by the sidebar is not a wish to type, and Space would stop
being play and pause.

Bringing it here found two faults in the bar itself, fixed for both apps
(`docs/ui-invariants.md`, "Search bars"): the field was one line of text
tall and its clear button 32 dp, both too small for a finger, and a bar
that is open when its screen arrives slid the screen's first rows out from
behind it. `ShellTest` holds where the bar sits at the three window sizes,
the sizes of what a finger presses with and without a query, the first
frames, and the keys.

**Menus and dialogs are the phone's overlay** (`GlassOverlay.kt`, in
`shared/` since 2026-12-04). The shell holds its host (`ShellState.overlays`)
and draws `GlassOverlayLayer` last, over the frame as well as the page, with
the page as its backdrop. So a pane shown with `GlassOverlay { }` from
anywhere in the window is the frame's glass, frosted, and never a second
window: a `Dialog` or Material's `DropdownMenu` is a popup of flat colour,
which is what a row's menu was. Three things are a window's:

- `anchor`: the pane opens with its glass's corner at a point of the
  window, held inside the window, and dims nothing. It is a row's menu
  under the pointer (`shell/GlassMenu.kt`, from `ActionSurface`: the right
  button, a finger's hold, the Menu key).
- `maxPaneWidth` (480 dp here): a dialog 94% of a monitor wide is a banner.
- Android's Back is Escape. `OverlayPlatform.kt` is the file each build
  has: the phone's is `BackHandler`, this one's hands the shell what
  closes the pane (`OverlayBack`), and Escape asks it before the panel,
  full screen or anything else of the shell's.

The keyboard goes into a menu and comes back: its first row that can be
chosen takes the focus, the arrows stay inside it, Enter chooses, and the
row it was opened from has the focus again after. A menu's row is 44 dp.
A row drawn outside the shell (a test of the row alone) has no overlay and
falls back to Material's menu. `PlayingFilesTest` holds the menu at the
pointer, inside the window at its edge, the order of Escape, a press
beside it, and the keys; the picture is `1280x720-menu`.

**The tab bar is the phone's** (`GlassTabBar.kt`, in `shared/` since
2026-12-04). A window narrower than 720 dp is laid out as the phone is, and
its tabs are the phone's `TabChrome` open: the pill with Home, Discover,
Radio and Library carved out of its glass, the selected glyph lit in the
accent, and Search the round button beside it, 64 dp each way. The bar was
bound to the phone's `AppTab` (a drawable and a string resource each); now
it is told how to draw a tab and what its name is, and the phone's
`AppTabBar.kt` is the few lines that hand it the phone's resources, so no
screen of the phone changed. This window hands it its sections, their
glyphs the phone's `ic_glass_tab_*` drawables. `slotModifier`, off unless
asked for, gives each slot the keyboard's focus ring and the tests' name.
Where the glass cannot run ("Remove liquid glass", the panels' glass off),
the phone shows Material's flat bar with every tab in it, Search included,
and so does the window. `ShellTest` holds where the pill and Search sit,
which tab is lit, a tap and a click on each, and the flat bar.

**The mini player is the phone's** (`MiniPlayer.kt`, `MiniPlayerTakeover.kt`
and `MorphingCoverArt.kt`, in `shared/` since 2026-12-04). A window
narrower than 720 dp, or a low one, has the phone's bar while a song plays:
the glass slab with play and next punched through it, the cover lensed
along it (`BackdropArtFit.PANE`), the progress line on its top edge when
the glass asks for one, a swipe left for the next song and right for the
last, and a click anywhere else for the song's page. What it needed of
Android is per build, a file of the same name in each: its two words and
two glyphs (`MiniPlayerWords.kt`), one cover of its dissolve
(`MorphingCoverLayer`, in `CoverPicture.kt`) and the cover as the glass's
thumbnail (`rememberBackdropArt`, `CoverBitmaps.kt`: here the file's own
cover, drawn at 128 px a side into the Android `Bitmap` stand-in, filtered
as the phone asks). The phone's bar takes the phone's `Track`, so the
window hands it one (`NowPlaying.asTrack`): the cover's address is the
music file as a `file:` address (`player/coverAddress`), since the shared
`buildCoverUrl` keeps those as they are and would have taken a bare
`C:\...` path for a catalogue's picture. `playModifier` and
`nextModifier`, nothing on the phone, give the two controls the focus
ring and the tests' names. With nothing playing the phone shows no bar;
the window keeps its own, switched off, so the frame does not jump. The
wide window's three-part bar is the PC's own. `ShellTest` holds the bar's
66 dp, where play and next sit, both swipes with the glass and without,
and the cover address of a Windows path.

A pane inside the page has no backdrop (`LocalAppHaze` is null there): it
is inside the haze source, and a lens that bends the page it is part of
holds itself. The settings page's theme chips did, and the test process
died natively when the glass was switched on. They are the slab alone.

The tests that are about where things are and what they do (`ShellTest`,
`VisualsPageTest`) run with "Remove liquid glass" on: with no GPU a frame
of the glass takes a tenth of a second, and `ShellTest` ran ten minutes
with it. The glass has its own: `GlassOnSkiaTest`, `GlassIdleTest`, the
two `ShellTest` arrangements that measure the panes, and the pictures.

`GlassOnSkiaTest` compiles every shader source in `shared/` with this
build's Skia and draws a pane over a page, with every theme; the pictures
are in `desktop/build/shell-pictures/` beside the window's
(`ShellPicturesTest`). Skia on a PC is not Skia on a phone: a shader that
compiles here is not proven on a phone, and the other way round.

## Playing a file

`desktop/.../audio/` is the Windows build's first engine: it plays the
listener's own files, and it is what moves the 3D spectrogram. It is a
plain one, on the JVM, and it is the shape the real one keeps:

| | now | to come |
|---|---|---|
| `AudioSource` (a file, decoded) | WAV in Kotlin, FLAC by jFLAC, MP3 by JLayer (`AudioSources.open`, by what the file holds, not its name) | AAC, ALAC, Ogg, Opus, DSD: natively |
| `AudioOutput` (where it goes) | Windows' shared mixer through Java Sound (`SystemOutput`), 24 bits where the device takes them, else 16 with dither; `SilentOutput` keeps the song's time on a machine with no device | WASAPI exclusive, then ASIO for a USB DAC |
| `FilePlayer` (the `PlayerController`) | one thread: decode, fold to stereo, show the sound to `SpectrogramMaker`, the volume, out | the phone's chain: its DSP, the mixer, gapless |

What it must keep doing, each held by `FilePlayerTest` or `AudioSourcesTest`:

- **A seek lands on the sample.** FLAC: a frame says which sample it starts
  at, so the reader looks where the frame should be, steps back while it
  starts too late, and decodes forward to the place. Each look is a new
  jFLAC decoder over the file from that byte on, with the stream's 42-byte
  description in front: sent back after it had reached the end, jFLAC's own
  decoder looked for a frame for ever (found by the first test run, which
  never ended). MP3: a frame's place is known only by passing the ones
  before it, so the file is walked header by header, and the four frames
  before the one asked for are decoded and thrown away, since a frame leans
  on them.
- **The place shown is what has been heard**, not what has been decoded:
  the output says how many frames have left (`played`), and the place is
  counted from there. While a seek or a new song is asked for and not yet
  done, the audio thread keeps its old place to itself (`moving`): the bar
  jumped back for a moment without that.
- **The spectrogram is fed the sound being heard now**: the ring is written
  as sound is handed to the device and read up to `played`, so no spectrum
  is of sound still waiting in the device. Before the volume, as the
  phone's tap sits before the system's. Only while a picture wants it
  (`SpectrogramFeed.isWanted`).
- **The volume is the square of the slider**, moved to over each block (a
  step in it is a click).
- **More than two channels are folded to two** with weights that add to
  one, so a full-scale file never clips; the bass channel is left out.
- **A file that cannot be played is passed over and named**, until the
  listener picks a song again.

Not measured, and to be listened for on a real PC: how far the picture is
from the sound (Java Sound's own latency is not in `played`), whether a
device refuses a high rate (the player then runs silently and says so), and
the gap between two songs.

**In the window.** Ctrl+O is Windows' file dialog, and files or folders
dropped on the window join the queue (`FileDrop.kt`); files named on the
command line play, which is what "Open with" does. Library lists the queue
(`pages/FilesPage.kt`); the panel beside the page shows the cover and what
comes next. The song in the bar is the way to its own page (Ctrl+P,
`pages/NowPlayingPage.kt`): the phone's "Behind the player" made the page,
since a 16:9 window is that picture's shape. The water runs the width of
the window under the frame's glass, the theme's accent with the cover's
dominant colour in its tops, as `MainPlayerRoute` colours it. The queue and
which song was loaded come back at the next start, loaded and waiting.

The decoders and the tag reader are jars of their own in the packaged app
(`app/`), as their licences ask: jFLAC and JLayer and jaudiotagger are
LGPL, and a listener may put another build of each in their place.

The cover's colours are this build's own count (`player/Cover.kt`,
`CoverColors`): the phone asks Android's Palette, which no desktop has. Same
two ideas (what most of the cover is, and its most vivid colour that is not
that one again), not the same numbers.

**Run the packaged app's self-test here before pushing a change to it or to
the player**, with the display the tests use:

```
xvfb-run -a ./gradlew :desktop:run -Ptryptify.desktopOnly=true --args="--selftest=/tmp/selftest.txt"
```

It is not the packaged app (its Java is whole here), but it is the same
code and the same resources. On 2026-12-03 it would have caught two faults
the Windows run found instead: the sample files the self-test plays were
outside `resources/desktop/`, the only folder of this module's that is
packed (`build.gradle.kts`, `include`), and a check that looked at the
place in the song every 50 ms missed a 1.2 s song altogether, because a
frame of the song's page took half a second to draw. A check of the player
asks how far the song got (`FilePlayer.reachedMillis`, of the file in
`loaded`), never where it happens to be.

The spectrogram's look is set under Settings › Player Visuals Studio › 3D
spectrogram: the phone's sliders on the phone's stored settings
(`pages/SpectrogramSettings.kt`; the rules are in docs/ui-invariants.md).

A page with the spectrogram on it never stops drawing, so a test of it turns
`mainClock.autoAdvance` off and moves the frames itself: left on, the first
`waitForIdle` waited five minutes for a window that was never going to be
idle. With the clock held, `performScrollTo` does not return either: such a
test reaches a control by the keyboard (`requestFocus`, then keys), which
needs no scrolling. And a double click is timed by the pointer's own clock
(`ActionSurface`), not the wall's: a 1920x1080 window drawn without a GPU
took over half a second a frame, and every double click there was two
clicks.

## Lyrics

The song's page shows the song's words in the phone's own lyric view
(`LyricsHeroBox`, shared), with the phone's effects around it, composed as
`MainPlayerRoute` composes them: the cover blurred across the page
(`PlayerBlurredArtBackground`), the letters' copy and the light made from
it (`LyricLetterCapture`, `rememberLyricRayLight`), the god rays and the
shadow under the page (`LyricBackdropFx`), the lyric glass, the curve, and
the line being sung lighting the water (`LyricLetterCapture.aim`). The look
is the phone's `LyricsFxSettings`, kept as the phone's JSON under the
phone's key (`lyrics_fx_json`), and a new install starts with the look a
new install of the phone has, which is not the class's defaults
(`DesktopSettings.FIRST_LYRICS_FX`, as `PreferencesManager.lyricsFx`).

**Where the words come from** (`audio/TrackLyrics.kt`): there is no
catalogue to ask yet, so they are what came with the file. A `.lrc` of the
file's name beside it, then a `.ttml` there, then the lyrics in its tags;
an LRC's text is timed, anything else is plain lines. A file saved as
UTF-8, UTF-16 or Windows' Latin is read as what it is. A song with none
shows no lyric view at all: the song block is large again.

**The place in the song** is asked of the player every frame, to the
millisecond (`FilePlayer.placeNow()`): the bar's own place moves in tenths
of a second, and a word lit by that is lit late. A click on a line seeks
there.

**Two things the lyric view needed that no test had asked for.** Both
would have stopped the real app, and the picture test only showed a page
frozen on its first frame, with no failure:

- `collectAsStateWithLifecycle` needs a `LocalLifecycleOwner`. A window
  has one; a test's bare `ImageComposeScene` does not. The tests that draw
  the shell wrap it in `OnScreen { }` (`shell/OnScreenOwner.kt`), a
  lifecycle that is resumed.
- **kotlinx.coroutines takes this build for Android.** It decides by
  whether `android.os.Build` can be loaded, and this module has one (a
  stand-in for the glass). So it never looks for a desktop main dispatcher
  and asks for a class named
  `kotlinx.coroutines.android.AndroidDispatcherFactory`:
  "Module with the Main dispatcher is missing", with
  `kotlinx-coroutines-swing` on the class path. The module has a class of
  that name which answers with Swing's dispatcher
  (`desktop/src/main/kotlin/kotlinx/coroutines/android/`).
  `DesktopMainDispatcherTest` holds it, and the packaged app's self-test
  asks it on the real window. Never remove either without the other.
- **A test's scene is not on the event thread, and must be kept to the
  thread that draws it.** The app's window is drawn on Swing's event
  thread: `Dispatchers.Main` is that thread, and so is the thread Compose
  announces every change of state on. A test draws its scene on its own
  thread, and a bare `ImageComposeScene` runs its coroutines on whatever
  thread wakes them. So an effect waiting on state (`snapshotFlow`: the god
  rays' light) was woken on the event thread and ran the scene's animation
  from there while the test drew the same scene from here. On 2026-12-04
  that was a deadlock in a picture of the lyrics' settings (the frame
  clock's lock against the scene dispatcher's): the full suite never ended,
  twice, and `jcmd <pid> Thread.print` named both threads. Two things
  hold a test's scene to its thread (`shell/OnScreenOwner.kt`): every bare
  scene is made with `coroutineContext = SceneThread()`, and `OnScreen`
  makes the main dispatcher "the thread that asks" while a scene is up
  (`kotlinx-coroutines-test`). A new window test uses both. A suite that
  goes quiet with the machine idle is a deadlock, not a slow test: dump its
  threads before waiting longer.
- **State written off the window's thread is never announced from there.**
  The player, its tag reader and MilkDrop's engine write Compose state from
  threads of their own. Compose tells the window, on the window's thread, a
  moment later, and that is the only telling there may be:
  `Snapshot.sendApplyNotifications()` called from the writing thread, while
  the window is composing the first thing that ever reads that state, is
  thrown away (the recomposer skips a state no composition has read yet,
  and the composition under way was started before the write, so it reads
  the old value). Nothing tells it again. `FilePlayer` did call it, "so the
  window sees a write at once": the page's "no sound device" line then went
  missing in one full run of the tests in a few, and on a PC the same race
  could have left a bar with no length until the next song. Proven on
  2026-12-04 with a composition held still on purpose while another thread
  wrote: announced from the writer, the old value stayed on screen for
  good; left to Compose, the new one came. `FilePlayerTest` holds that the
  player's threads announce nothing.

**The words kick with the bass**, by the phone's own beat engine
(`BassPulseLoop`, shared): the level of 40 to 110 Hz in the sound being
heard, the music links' kick detector on it, then the look's attack,
release and bounce. Only where the level comes from differs. The phone
reads its spectrum tap; here the lyric scene hands the player over as
`LocalLyricsBass`, and `FilePlayer.bandDb` measures the last 2048 frames
the device has played, before the volume, with the links' own
`LinkBandAnalysis`. Paused, it says silence, so the beat rests.
`player/LyricScene.kt` is what the phone's player makes round its lyric
view, once, for the song's page and the settings' preview: the letters'
copy, the one light, the pulse, the glow behind the sung line, the rays
and the shadow.

**The look is set under Settings › Player Visuals Studio › Lyrics**
(`pages/LyricsSettings.kt`): the phone's themes, sections, sliders,
switches and choices, with the phone's ranges and readings, hidden when
the phone hides them, on the phone's stored settings. The lyric view is
its own preview at the top, on the playing song's words or the phone's
four sample lines. `LyricsSettingsTest` reads the phone's two pages as
text and holds the list to them; what is left out is named in
`LyricsKnobs` (the tilt, which needs a gravity sensor; the motion blur;
the visualizer under the lyrics; the lyric font; the CRT).

Whether the effects draw on this build's Skia is a picture's to say:
`LyricSceneTest` draws the lyric view alone, small, with the Default look
and with a god rays theme, keeps both (`build/shell-pictures/lyric-scene-*`)
and holds that the rays are light the plain look does not have. The
pictures of the whole window are drawn with "Remove liquid glass", which
takes the rays with it: with the glass on, a frame of the settings page
with the lyric preview took over ten seconds here without a GPU.

What the words do not have on Windows yet, each a seam in the table under
"Glass": the motion blur of a gliding line (`cpp/motion` is not built for
Windows), an imported lyric font, the music links. Saved looks and their
`TRYPTFX1:` codes are there ("Saved themes and their codes" under
"Glass"). Not built yet: the dome that aims the god rays' light (its
two sliders are there), lyrics looked up online, and the lyric view's
translation and romaji switches. Not looked at: the frame's ink over the
dark page under a light theme.

A frame of this page takes about three quarters of a second without a GPU
(a 1280x720 window, the god rays, the lyric glass and the water), so its
tests hold the clock and draw few frames.

## MilkDrop

MilkDrop is projectM, as on the phone, and the phone's own code drives it.
`desktop/native/visualizer` builds one library from the phone's bridge and
JNI as they are (`app/src/main/cpp/projectm_bridge.cpp`, `projectm_jni.cpp`,
`audio_ring_buffer.cpp`; nothing of Android in them but two headers, which
`shim/` stands in for), projectM 4.1.6 from the same submodule with the
same fixes (`projectm_patches.cmake`, and its version guard), and a stage.
The Kotlin wrapper is the phone's too: `ProjectMNativeBridge.kt` is shared,
and only where the libraries are found is each build's own
(`ProjectMLibraries.kt`: the APK's three on the phone, DLLs beside the
program here, loaded by `NativeLibraries.loadVisualizer`).

**The stage** (`stage.h`, `GlStage.kt`) is what the phone gets from Android
and Windows does not hand out: an OpenGL context for projectM to draw in.
It has no window. projectM ends every frame on framebuffer 0, with no way
to send it elsewhere in 4.1.6, so the stage is a context whose framebuffer
0 is a buffer of the size asked for (a pbuffer), and the picture is read
back from it (`glReadPixels`) for the window to draw under its glass like
anything else. A child window with OpenGL in it would have been less code
and could never be behind the glass. A stage belongs to the thread that
opened it, and every call that draws is made there.

- **Windows** (`stage_wgl.cpp`): OpenGL 3.3, core profile, which projectM's
  desktop shaders need, through WGL, and GLEW, which projectM calls OpenGL
  through on Windows and never initialises itself: the stage does, after
  the context is current. projectM stays DLLs of its own (LGPL). GLEW
  comes from vcpkg (`vcpkg install glew:x64-windows`; the workflow does it
  on GitHub's machine, which has vcpkg), and the workflow checks the
  submodules out. Without vcpkg or the submodule the Gradle tasks do
  nothing and the app says MilkDrop is not in this build.
- **Linux** (`stage_egl.cpp`, `build-linux.sh`), for the tests alone:
  OpenGL ES 3 through EGL, as the phone has, on Mesa's software renderer.
  Needs `apt-get install libegl-dev libgles-dev` and the submodule; Gradle
  builds it before the desktop tests where both are there. The bridge and
  projectM are the same sources as on Windows; the stage is not, so a pass
  here says the bridge, the presets and the read-back work, and nothing
  about WGL.

`MilkDropRenderTest` draws five of the phone's presets to a made-up kick
drum and keeps the pictures (`build/shell-pictures/milkdrop-*.png`); it
says it was skipped, and why, where the library or an OpenGL is missing.
On 2026-12-04 four of its five drew at once and one ("Op illusions -
curved1") was black for its first second and a half; whether that is the
preset or this renderer is not known. The packaged app's self-test holds
that the library is in the Windows build and says what OpenGL the machine
has. GitHub's Windows machine has no graphics card, so nothing draws
MilkDrop there: in the run for 98c163af the library was built, the
packaged app loaded it (`glew32.dll`, `projectM-4.dll`,
`projectM-4-playlist.dll`, then `tryptify_visualizer.dll`), and the stage
answered "this machine's OpenGL cannot draw off screen (GDI Generic)". So
the WGL stage had been compiled, loaded and asked, and had drawn nowhere.

The workflow gives that machine an OpenGL to draw with: Mesa's software
renderer for Windows (the latest `mesa3d-*-release-msvc.7z` of
pal1000/mesa-dist-win, whichever that is on the day: the step prints its
name; 26.3.1 on 2026-12-04), registered as the machine's OpenGL driver
(`libgallium_wgl.dll` in System32, named under
`OpenGLDrivers\MSOGL` in the registry), so Windows' own `opengl32.dll`
hands over to it as it does to a graphics card's driver. The first try, in
the run for 536fce23, put Mesa's `opengl32.dll` beside `java.exe` and
beside the unpacked program instead, and nothing changed: the stage still
found "GDI Generic". Why is a guess (Java's launchers narrow where DLLs
may be loaded from) and was not looked into. It is on
that machine only: not in the installer, not in the zip, and the app does
not ship it.

**With it MilkDrop draws on Windows** (the run for 3440c12c, 2026-12-04):
the stage opened an OpenGL 4.6 core context ("llvmpipe | 4.6 (Core
Profile) Mesa 26.3.1"), projectM's desktop shaders compiled, and
`MilkDropRenderTest`, `MilkDropEngineTest`, `MilkDropCrashGuardTest` and
the page's test ran there and passed, none skipped. One preset stayed black
there as on Linux ("Op illusions - curved1"), so that one is the preset's
doing and not a renderer's. The
packaged app's self-test drew too ("MilkDrop draws": the engine with the
presets from the program, a picture with light in every pixel). That is
the WGL stage, GLEW, the DLLs and projectM proven on Windows on a software
renderer. It is slow there (the page's test saw ninety pictures of a
1,280 by 720 window take longer than six seconds), which says nothing of a
graphics card. A graphics card's own driver is still untried, and
`Tryptify.exe --selftest=<file>` on the owner's PC is the first real
answer; without the software OpenGL the tests say they were skipped, as
before.

**Mesa 26.3.1 draws one preset wrong; the build machine uses 25.2**
(found 2026-12-04 from the pictures of the run for 727e4b1b, settled by
the run for d60a03dd). With the newest Mesa for Windows, 26.3.1, "EoS -
glowsticks v2 04 music minimal" was its shapes on black: 4,087 to 7,240 of
230,400 pixels lit in the five runs read, against 201,103 on Linux. What was
missing is the picture it builds up from its own earlier frames. A second
("fractical dancer") was the same picture dimmer, about half the pixels.
This was written here as "the same four of five presets lit as on Linux";
it was four by a hair, and nobody had looked at the pictures side by side.

Two things were tried, one at a time:

- Desktop OpenGL against OpenGL ES: the library built for desktop OpenGL
  3.3 core on Linux (`-DTRYPTIFY_DESKTOP_GL=ON`, below) draws that preset
  in full (221,307 pixels) on Mesa 25.2.8. Not that.
- Mesa's version: the same commit's code on the Windows machine with Mesa
  25.2.8 in place of 26.3.1, nothing else changed, draws it in full
  (212,876), and the others as Linux does (156,639, 0, 201,340, 214,319).
  That.

So it is Mesa 26.3.1's software renderer, and not projectM as Visual C++
builds it, the WGL stage or anything of the app's. The workflow asks for
the newest Mesa 25.2 (`MESA_SERIES` in `windows.yml`); emptying it takes
the newest of all again, which is how to see whether a later Mesa has put
it right. What in Mesa 26 does it has not been looked for, and nothing was
reported to Mesa. A listener's PC draws with its graphics card's driver,
not with Mesa: no such driver has drawn MilkDrop yet, and this says
nothing about one either way.

`MilkDropRenderTest` holds four of five presets to a picture with light in
more than a fiftieth of it. On Mesa 26.3.1 that preset sat on the line, and
the test passed every run but one (727e4b1b). On 25.2 it is far
from the line. The test was not changed.

**The Windows OpenGL path, on Linux.** `desktop/native/visualizer` builds
with `-DTRYPTIFY_DESKTOP_GL=ON` for desktop OpenGL 3.3 core through EGL,
which is what projectM is compiled for on Windows, and
`-Ptryptify.testNativeDir=<folder with the .so>` runs the desktop tests
against that build:

```
cmake -S desktop/native/visualizer -B desktop/build/native-visualizer-gl/cmake -G Ninja \
    -DCMAKE_BUILD_TYPE=Release -DJAVA_HOME="$JAVA_HOME" \
    -DTRYPTIFY_OUT="$PWD/desktop/build/native-visualizer-gl/out" -DTRYPTIFY_DESKTOP_GL=ON
cmake --build desktop/build/native-visualizer-gl/cmake --target tryptify_visualizer
xvfb-run -a ./gradlew :desktop:test --tests '*MilkDropRenderTest*' \
    -Ptryptify.testNativeDir=$PWD/desktop/build/native-visualizer-gl/out
```

It is not Windows: the same compiler, Mesa and EGL as the other Linux
build. It says only whether a fault is desktop OpenGL's.

**The engine** (`visualizer/MilkDrop.kt`, `MilkDropEngine`) is the thread
all of that lives on: it opens a stage, starts the bridge, and sixty times
a second hands projectM the sound heard since the last frame, draws, and
reads the picture back for the window. The window never waits for it: it
draws the newest picture (`MilkDropView`), turned the right way up, when
the engine says there is a new one. The picture has the view's shape and
is never larger than 1,280 pixels a side (`pictureSize`): projectM draws
it and the window stretches it, and a picture read back at the size of a
4K window would cost more than the drawing. The engine runs only while its
view is on screen, and gives its OpenGL context back when it leaves.

**The sound** is the player's, as heard: `FilePlayer` is the engine's
`MilkDropSound`, the same mono ring the lyrics' kick reads, by the count
of frames the sound device has played. Paused, nothing is handed over and
the picture goes on by itself, as on the phone.

**The presets** are the phone's pack, the same file: the task that makes
`presets.zip.xz` moved to `buildSrc` (`PackProjectMPresetsTask`), and both
builds run it on `app/src/main/projectm-assets/presets`. The reader is
shared too (`ProjectMPresetPack`, which was the phone's
`ProjectMAssetInstaller`; that is now the few lines that say where the
phone keeps it). On Windows the pack is in the program's resources and is
unpacked once, under `%LOCALAPPDATA%\Tryptify\projectm`
(`MilkDropPresets`): about 9,800 files, a second here and 15 seconds on
GitHub's Windows machine (the packaged app's self-test, the run for
fc8a3941): the first time MilkDrop is picked, the page says it is getting
ready for about that long. Once. `MilkDropEngineTest` holds what is unpacked to the committed presets,
file for file.

**In the window** it is on the song's page: two chips under the song,
"3D spectrogram" and "MilkDrop" (`stage_view` in the settings, the
spectrogram until the listener picks), and beside them "Next preset" while
it draws. Where it cannot draw (no library in the build, no OpenGL 3.3)
the line under the chips says why, in the stage's own words, and the page
stays as it is. The rules are in docs/ui-invariants.md ("MilkDrop on
Windows").

**Its settings** are the phone's (Settings › Player Visuals Studio ›
MilkDrop, `MilkDropTab.kt`; `MilkDropSettings` in the engine): how a preset
changes by itself (off, on a timer with its seconds, each track), the
sensitivity, the brightness, the mesh and the rate, with the phone's lines,
ranges and defaults, each stored under the phone's own name
(`visualizer_preset_rotation_mode` and the rest). `PresetRotationMode` is
shared. The engine takes a change up at its next frame and hands it to
projectM in the phone's order (shuffle, the duration, then the lock, which
setting a duration undoes). Each second it tells projectM the rate it is
really drawn at, as the phone does: presets are written by the frame, and
the ones that keep a speed divide by the rate they are told. "Each track"
is the page telling the engine a new song began (`songChanged`). A new
length for the timer is the next preset's: projectM gives a preset its
time when it begins (found by a test that waited 20 s for a 5 s timer set
while a 20 s preset was up, and sometimes lost).
`MilkDropTabTest` reads the phone's page as text: a line added there fails
the test here until it is on this tab, or named as left out
(`MilkDropKnobs.LEFT_OUT`, with why).

**The preset's name** on the page is read from the bridge's own note of the
preset it loaded last (the crash guard's file, `projectm/active-preset`),
once a second: the bridge tells Kotlin a preset's name only when "Next" is
pressed, and on the timer projectM changes it by itself. So the name is
right on the timer too, without a change to the phone's JNI.

**A preset that crashes this PC is left out from then on**
(`MilkDropCrashGuard`, the phone's `PresetCrashGuard` for a PC). A preset
whose shaders crash a graphics driver ends the whole program; there is
nothing to catch. The bridge names the preset it is about to load in a note
(`projectm/active-preset`) and removes it when it is released cleanly, so a
note found at the next start means the last one ended with that preset on
screen. Android says why a process ended and Windows does not, so what
tells a crash from a PC switched off is how long the preset had been drawn:
the engine notes when one has been on screen three seconds, and only a
preset that never got that far is flagged. That can blame a good preset (the
app ended from Task Manager just as one loaded), so the tab has the phone's
row for it, "Crash-flagged presets", with the count, and a press forgives
them all. The list is kept under the phone's name
(`visualizer_crashed_presets`), by each preset's place in the pack, and
handed to the bridge spelled every way projectM may list a path
(`spellings`): `MilkDropCrashGuardTest` writes the note of a start that died
and holds that the preset never comes up again, on Linux and, with the
software OpenGL, on Windows. No preset has crashed a real driver here; the
phone's list of presets that crash projectM itself (`KnownCrashPresets`) is
empty and is not read on Windows.

**The presets are browsed as on the phone** (`shell/PresetBrowser.kt`, the
phone's `VisualizerPresetSheet.kt`): "Visualizer presets" beside "Next
preset" opens the library in the panel beside the page, where the queue is
otherwise. The same library by the same index (`VisualizerPresetIndex`,
shared now, with its test): categories and their groups, or authors;
favourites; what is on screen at the top, opening its own group; and a
search over every name wherever the browser stands. The catalogue is the
one the unpacking writes (`catalog.json`), read by the engine when it
starts. A pick is drawn at once (`MilkDropEngine.select`); the bridge
knows a preset by projectM's own spelling of its path, so the pick is
offered spelled each way, as the flagged ones are. The preset last chosen,
by a pick or by "Next", is kept under the phone's name
(`visualizer_preset_id`) and is the one MilkDrop opens on; favourites are
kept under `visualizer_favorite_presets`. A preset this PC flagged is
shown as that and cannot be picked. What differs from the phone, on
purpose: beside the page the browser stays open after a pick, since the
preset is drawn right there to judge and the next pick is one click; where
the panel covers the page (a window narrower than 1,324 dp:
`ShellLayout.sidePanelFits`) a pick closes it, as the phone's does. Escape backs out a step at a time: the search,
a group, then the panel. Its gear goes to the MilkDrop tab.
`PresetBrowserTest` drives it over a made-up library and holds its strings
to the phone's sheet.

**"Previous preset"** is the phone's: a stack of what was on screen
(`PresetHistory`, shared now with its test), filled by a pick and by
"Next", never by walking back, so it does not bounce between two. The chip
is on the page only while there is somewhere to go back to.

**"Default Preset"** is on the MilkDrop tab as on the phone: the preset
MilkDrop opens on, named, or "Auto-select bundled preset". Its row opens
the same library in the panel, titled "Default preset", with "Auto-select"
at its top. MilkDrop is not running on the settings page, so the engine
reads the catalogue for it on a thread of its own (`loadCatalog`; the first
time ever, that unpacks the presets, and the panel says it is getting them
ready). As on the phone, a pick, "Next" or "Previous" on the song's page is
kept as that preset too. Its name is kept beside its id
(`visualizer_preset_name`, this build's own) so the tab can name it without
reading nine thousand rows.

Not there yet: the touch waveform (on the phone it is a drawing of its
own over the visualizer, not projectM's), "Show FPS", and the ambient
blend with the cover, which is the phone player's own layering.

## What is proven, and where

| | Linux (this repository's sessions) | Windows (the workflow) |
|---|---|---|
| `:desktop` compiles | yes | yes |
| layout, keyboard, mouse and finger paths | yes, under Xvfb | yes (all of them in the run for 9499d2ff) |
| the DLL builds | cross-compiled with MinGW, exports checked | yes, Visual C++ |
| made-up `WM_POINTER` messages reach Compose as touch: tap, cancel, switched off | cannot run | yes (the run for 89f2239f) |
| touch injected into Windows itself (`InjectTouchInput`) reaches Compose as a finger | cannot run | yes (the run for 89f2239f) |
| a finger drag and a pinch over a resting mouse | yes (`TouchInSceneTest`) | yes (the run for 9499d2ff; it failed in the run for 89f2239f) |
| the touch keyboard appears | cannot run | not tested: needs a tablet |
| installer and portable zip | cannot run | yes (the run for 9499d2ff), with the packaged app's self-test |
| `:app`'s own tests with `shared/` | 3573 pass | not run there |
| the phone's glass shaders compile and a pane draws | yes (`GlassOnSkiaTest`), looked at in pictures | yes (the run for 89f2239f), not looked at |
| a still window stops drawing | yes (`GlassIdleTest`) | yes (the run for 9499d2ff) |
| the 3D spectrogram's shader compiles and a made-up song is drawn as its landscape | yes (`Spectrogram3DOnSkiaTest`), looked at in pictures | yes (the run for 8940401d), not looked at |
| WAV, FLAC and MP3 decode, and a seek lands where it was asked | yes (`AudioSourcesTest`) | yes (the run for f4287c8e) |
| a file plays through the player to the window: the queue, the bar, the song's page with the water | yes, with no sound device (`FilePlayerTest`, `PlayingFilesTest`), looked at in a picture | yes (the run for f4287c8e); the packaged app played one of each kind in its self-test there |
| the song's words: read from beside the file or its tags, drawn by the phone's lyric view over the water, the place to the millisecond | yes (`TrackLyricsTest`, `FilePlayerTest`, `PlayingFilesTest`), looked at in a picture | yes (the run for c384d6e2); the packaged app showed a song with its words in its self-test there |
| the words kick with the bass, and the Lyrics tab sets the phone's look | yes (`BassPulseTest`, `FilePlayerTest`, `LyricsSettingsTest`), the tab looked at in a picture | yes (the run for 98c163af) |
| the god rays and the lyric glass draw | yes (`LyricSceneTest`), looked at in pictures | yes (the run for 98c163af), not looked at |
| `Dispatchers.Main` is the window's thread | yes (`DesktopMainDispatcherTest`) | yes (the run for c384d6e2), and in the packaged app's self-test |
| MilkDrop: projectM with the phone's bridge draws the phone's presets off screen, and the picture is read back | yes, on Mesa (`MilkDropRenderTest`), looked at in pictures | yes, on Mesa for Windows through the WGL stage (the run for 3440c12c): the library built with Visual C++, loaded by the packaged app, the presets drawn as on Linux with Mesa 25.2.8 (the run for d60a03dd); Mesa 26.3.1 drew one without its background ("MilkDrop" above); no graphics card's driver has drawn it |
| MilkDrop's engine draws to the player's sound, resizes, changes preset, stops and starts again; the pack in the program unpacks to the committed presets | yes, on Mesa (`MilkDropEngineTest`) | yes (the run for 3440c12c, on Mesa); the pack unpacks to the committed presets, there and in the packaged app (9,795 files, 10 to 15 s) |
| MilkDrop on the song's page: the chips, the choice kept, the reason where it cannot draw | yes (`PlayingFilesTest`), looked at in a picture | yes (the run for 3440c12c), drawn on Mesa, not looked at |
| MilkDrop's settings: the phone's page line for line, kept under its names, and taken up by a running engine (the rate, each track, the timer, the name of the preset) | yes (`MilkDropTabTest`, `MilkDropEngineTest`) | yes (the run for 3440c12c, the running engine on Mesa) |
| a preset the last start died on is flagged, left out of the playlist, and forgiven from the tab | yes, on Mesa (`MilkDropCrashGuardTest`, `MilkDropTabTest`) | yes (the run for 3440c12c): projectM's spelling of a path on Windows is one of those offered |
| the preset browser: drawers, authors, favourites, search, a pick drawn and kept | yes (`PresetBrowserTest`; the pick itself on Mesa, `MilkDropEngineTest`), looked at in a picture | yes (the run for 5ec98571, the pick on Mesa) |
| "Previous preset", and the preset to open on chosen from the settings ("Default Preset", "Auto-select") | yes (`MilkDropEngineTest` on Mesa, `MilkDropTabTest`) | yes (the run for 4c81a43f, on Mesa) |
| a look saved under a name, shared as the phone's code and taken from one, for the glass and the lyrics; the glass's own tint | yes (`ThemeShelfTest`) | yes (the run for 75508117) |
| the phone's glass search bar on the Search page: where it sits, a finger's sizes, its first frames, Ctrl+F | yes (`ShellTest`), looked at in a picture | yes (the run for 5deb9c32) |
| the phone's glass tab bar in a phone-wide window: the pill and Search, which is lit, a tap, and the flat bar without glass | yes (`ShellTest`), looked at in a picture | see the run for this commit |
| the phone's mini player in a phone-wide window: its height, play and next, both swipes with and without glass, a Windows path as a cover address | yes (`ShellTest`), looked at in a picture | see the run for this commit |
| a row's menu in the phone's glass overlay: at the pointer, inside the window, Escape first, the keys | yes (`PlayingFilesTest`), looked at in a picture | yes (the run for 727e4b1b: its tests passed; the run itself failed on `MilkDropRenderTest`, see "MilkDrop") |
| sound comes out of a PC's speakers | cannot run: no device | not tested: the build machine has none either |

Nothing has run on a real touch screen. The first person with a Windows
tablet should open Settings › Touch and input, read the status line and use
the touch pad there.

## Not there yet

The pages (Home, Discover, Radio) say "Not on Windows yet", and so does
Library under the list of opened files. There is no catalogue, no synced
library and no sign-in; the player plays files from this PC and no more
("Playing a file" above). In order:

1. The rest of the glass: the page's background colour and picture (the
   tab bar and the mini player are the phone's, "Glass" above); the
   phone's typography table on the Fonts page, to change the owner's.
2. Sign-in and the catalogue (the API client, `HiFiApiClient` and the
   repositories behind an interface in `shared/`).
3. Playback beyond files: streams, the rest of the formats, WASAPI itself
   in place of Java Sound, the queue's own page, gapless.
4. The DSP (`cpp/dsp/`, already built and tested on desktops) as a Windows
   DLL, and the equalizer pages.
5. The local library: folders and tags (`cpp/tags/` over TagLib builds on
   Windows).
6. Exclusive output: WASAPI exclusive, then ASIO for a USB DAC.
7. The rest of MilkDrop ("MilkDrop" above: it draws on the song's page to
   the song, with the phone's settings, crash guard and preset browser), asked for by the owner on 2026-12-03 with the 3D
   spectrogram and the lyrics; the rest of the lyrics ("Lyrics" above:
   looked up online); then Trypt Mania, Connect, listening
   parties, Cloud.
8. Media keys and the system's media controls, a tray icon, file
   associations, updates.
