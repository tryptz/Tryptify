# UI invariants — do not revert

Rules for anyone (human or agent) changing this codebase's interface. None is
style preference: each is a bug that was found and fixed, and reverting it
brings the bug back. A change that makes one false is wrong even if it compiles
and the tests pass.

They describe the accepted look of commit `281c07a2` (1.9.4), plus everything
accepted since. To diff against it (cloud clones are shallow, so fetch first):

```
git fetch --depth 1 origin 281c07a2318607851bb00744301551d9d5ef1faa
git diff 281c07a2 -- app/src/main/java/tf/monochrome/android/ui
```

### Glass

The app has one glass material, in three layers that must all be present:

1. **Haze** — a real gaussian blur of the backdrop. The pane must be a
   *sibling* of its haze source, never a descendant: a haze effect cannot
   sample a layer it is drawn inside, and paints the source's flat base colour
   instead (the "solid slab" failure).
2. **Frost** — the tint over the blur, `playerFrostTint`: black at 0.32 over a
   dark ground, white at 0.26 over a light one (0.45 buried the blur: milky
   slabs), times the glass's Backdrop tint (`hazeTint`, 0 on the Float
   preset). Every haze pane frosts through it (`Modifier.glassFrost`), so
   `GlassPanel`, the mini player and the player's sheets match on screen.
3. **The shader slab** — a rounded rect drawn at **full tint opacity**, relit by
   the AGSL `playerGlass` modifier.

Where the live lens runs (below), it replaces the first two layers: it draws
the real backdrop, blurred and bent, with no frost veil.

**The slab must be solid.** The shader builds its bevel and rim from the alpha
heightfield beneath it; a near-transparent fill gives a soft smudge with a
blown-out highlight and no edge. Where the shader silently no-ops (glass off,
low-performance override, below API 33, or a driver that will not compile it) a
solid fill stays as an opaque rectangle: ask `rememberLiquidGlassAvailable()`
rather than hedging with a low alpha. A pane asks it of its own glass,
`rememberLiquidGlassAvailable(glass)`: the plain call reads `LocalPlayerGlass`,
the screen's or the default, so a pane with its glass on could draw its slab
faint (`GlassMaterial`, `GlassInkScope`, `glassPunches`).

**A rounded-rect slab passes its corner as `lensCorner`.**

- Draw the slab itself rounded at that corner, never a square `drawRect`: the
  shader lights the square edges, the clip cuts them off, and the rim stops
  short of every corner. `GlassSlabCornerTest` reads every `.playerGlass(` for
  both.
- Alpha alone gives a solid fill a bevel 2–4px wide, so `refract()` bends
  nothing and the pane reads as a tinted sheet. With `lensCorner` the shader
  lays a rounded edge across a band as wide as the corner (capped at 24dp,
  scaled by `roundness`) and measures the bend in pixels against that band, not
  as a fraction of the pane: hardest at the rim, none in the middle.
- The profile is circular, not a squircle, whose refraction read as too weak
  on device.
- The mini player, `GlassPanel` (so every search bar), the tab bar, the action
  dock and the play disc all pass it. Leave it unspecified for anything that is
  not one rounded rect filling the layer (glyphs, icons, the spectrum), or the
  rim lands where the edge is not; the output is then bit-identical to the
  alpha-only glass.

**The app has two looks: liquid glass and Material 3. There is no third.**
Glass is the shader (`GlassPanel`, `GlassMaterial`, `playerGlass`, the live
lens and `glassFrost`). Everything else stands on `Modifier.materialSurface`, a
flat fill in the caller's shape between `surfaceContainerLow` and
`surfaceContainerHighest` by the caller's `tintAlpha` (a quieter pane a tone
lower); `GlassPanel` without its shader is its own `surfaceContainerHigh`.
Rows never run the shader: a list is Material 3 in both looks. Do not add a rim
or a sheen to `materialSurface`, and do not bring back the old frosted pane
(`liquidGlass` in `ui/components`: black tint, gradient rim, refraction sheen,
Haze blur under chrome): it read as neither look and cost a clip, a border and
two fills per row on every scroll.

**Never nothing.** `materialSurface` always draws. The old modifier drew nothing
on LOW-tier phones, and once with "Remove liquid glass" on, and the page read
straight through the nav bar, the mini player and every pane.

**White ink over artwork stands on `overArtScrim`, a black scrim, not on
`materialSurface`.** This covers the player hero's badges and buttons and the
visualizer's: a container fill is light on a light theme, under white text.

**The mini player, the tab bar, a plain `GlassPanel` and the full player's disc and dock bend the live screen**
(`LiveGlassLens.kt`, behind `LIVE_LENS_GLASS`, on; turning it off restores the
haze pane exactly).

- **The mini player and the tab bar are one
  material and must match exactly:** same lens, blur share
  (`LIVE_LENS_CHROME_BLUR_SHARE`, equal to every other pane's but kept as its
  own name so both bars pass one value), frost and tint. The nav host takes the
  tab bar's tint *outside* `DynamicColorScope` and hands it to the mini player
  (`glassTintColor`): inside, `primary` is the album's colour and the hues
  differ.
- `LiveLensEffect`, the app's own effect on Haze 2's `hazeEffect(factory, …)`,
  draws Haze's capture of the sources behind the pane, positioned by Haze
  (`drawInput`), blurs it (a fifth of `hazeBlurDp`, 6.3dp on Float), then bends
  the result with the lens rim.
- No frost veil at all: it read as a dull frosted pane on device. No blur floor
  either (6dp was tried and removed): 0 on "Backdrop blur" is crisp, unblurred
  refraction.
- The blur covers a margin of the page around the pane (twice the radius plus
  2px), through a larger layer (`calculateLayerBounds`) that the pane's clip
  trims. Blurring only the pane's own rectangle smears its edge row into the
  rim, the band that refracts.
- The lens layer is opaque: it lays the page colour (`ground`, the frost's
  ground in the haze pane) before the capture, which has no app background;
  without it the sharp text under the bar reads through. The mini player gets
  that colour from outside its album scope (`glassGround`), like its tint.
- Glass frosts as well as bends. At 2-3dp of blur page text fought the labels
  on top; at 10dp nothing was left for the rim to bend; 8dp with full frost and
  the slab's own 20% veil was a dark smear.
- For the same reason the slab over a live lens is told so
  (`playerGlass(liveUnder = true)`): it drops its stand-in refraction and draws
  its body as plain tint at half the body opacity, leaving the rim, reflection
  and glint to carry the glass. With `liveUnder` false it is bit-identical.

**A pane of text over a page is frosted, not a live lens.** The live lens is
for chrome with a few marks on it. Rows of text opened over a page of rows take
`GlassPanel(frosted = true)`, the audio-tools sheet's recipe (`glassFrost`: the
whole of "Backdrop blur" and its tint, then the slab at its full body with its
stand-in refraction). As plain `GlassPanel`s the page read through their own
text. These do:

- `GlassOverlayLayer`, so every `GlassOverlay`: the song menu, New playlist
  and the other dialogs drawn in the overlay slot;
- the player's Audio pipeline, Speed and Devices sheets (`AudioPipelinePanel`,
  `SpeedPanel`, `ConnectPanel`), which open beside the audio-tools sheet;
- Trypt Mania's song card.

The visualizer's preset sheet stays a live lens on purpose: the visualizer moves
under it, and frost re-blurs at the full radius on every frame. Away from the
player the pane takes no album art: it is the page blurred to soft colour under
the theme's tint. `FrostedPaneTest` reads each call.

**A frosted pane's glass holds still** (`playerGlass(moves = false)`: every
`GlassPanel(frosted = true)`, so the song menu, every overlay dialog, the audio
pipeline, speed and devices sheets, and the audio tools sheet). Its slab does
not follow the surface motion clock, so it is drawn once and kept; the rim and
the press dome still answer. Do not give it its motion back: that held the app
at 100 to 120 fps on a 165 Hz phone with the visualizer off. Everything inside
a frosted pane holds still with it (`LocalGlassHoldsStill`, provided by
`GlassPanel(frosted = true)` and by the audio tools sheet's content): rows and
tiles are glass of their own, and with only the pane still they held it at 118
to 143 fps.

**Keep the player live beneath panels.**

- Audio tools, Speed and the song menu must leave MilkDrop, lyrics, progress
  and moving player glass running. Never replace the player or its background
  with a screenshot.
- Panel frost samples the live background and, without ambient MilkDrop, the
  hero. Keep the transport and other controls outside that source so their
  shaders run only for the visible player.
- During overlapping panels use one glass sampling ring until the last pane
  closes. Count the always-mounted audio tools sheet only while its scrim is
  visible.
- The panel decoration stays off the shared motion clock, so live player ticks
  do not invalidate every menu tile.

**A frosted pane blurs its backdrop small** (`frostInputScale`, applied by
`GlassFrostEffect`, the app's own Haze effect that `glassFrost` draws with on
Android 12 and later). Haze blurs again whenever what is behind moves, and
behind the player's sheets it always does: at full size (a 40 dp blur) the audio
tools sheet and the song menu each halved the frame rate on a 165 Hz phone. The
backdrop is shrunk first, a quarter each way at the default blur; a blur of
10 dp or less, which shows detail, stays at full size.

- Do not set the scale back to none, and do not give a frosted pane a blur of
  its own outside `glassFrost`. `FrostInputScaleTest` holds the scale.
- Do not swap `GlassFrostEffect` for `hazeBlur` to save code: its smallest input
  is half each way (`HazePerformanceMode.Performance`), four times the pixels.
- The gain is not measured on a phone. Settings › System › Performance has
  "Small frost backdrop" (`FrostBackdrop`, on by default) for that: off draws
  every frost with Haze 2's own blur at its default sampling, to compare with
  the FPS counter on; the frame log says which is on. It is a comparison, not a
  look: never default it off.

**The mini player and the tab bar cast their shadow from outside their clip.**
A shadow drawn inside their rounded clip is cut away.

- Each wraps its clipped bar in an unclipped box that draws `GlassBarShadow`
  first, and only when an opaque backdrop pane (live lens or haze) covers the
  footprint; without one the shadow shows through as a dark slab.
- The stacked mini player's `AnimatedVisibility` expands and shrinks with
  `clip = false` for the same reason.
- Both rows fade through `chromeFade` with layer outsets for the maximum blur
  and drop: a built-in fade clips its alpha buffer to the row even with layout
  clipping off. Check midway through opening and closing on a light page, where
  that crop is a grey rectangle around each row.

**A lens rim is lit through a flattened normal** (`NL`, 10% of the rim's slope)
while it bends through the full one. Do not light with `N` on a lens pane: the
light then peaks where the rim tilts ~15° toward it, several dp inside the edge,
and that second bright edge makes the pane read as two layers.

These surfaces, like every glass setting, start from the `Float` preset
(`PlayerGlassSettings.INITIAL`). `DEFAULT` keeps the classic values because
presets inherit omitted fields from it.

On the full player the disc and dock get the lens through
`PlayerGlassHaze(lensCorner = …)` over the player background's haze source, and
their slabs ask `rememberPlayerLiveLens()` for `liveUnder`, so pane and slab
always agree on whether the real backdrop is underneath. The slab's one
RenderEffect input is the alpha heightfield and the lens layer's is the
backdrop, possible only because the lens rim is computed from the corner. The
slab still draws on top for the tint, the rim light and the control holes. The
sibling rule holds here too: drawing a source's layer from inside that source
recurses.

**A punched glass slab has its backdrop pane under it, clipped to its own
shape** (the transport disc, the action dock, the mini player). The slab is
drawn solid and made see-through by the shader's body opacity, so the body and
the punched holes show whatever is composited underneath.

- Each lays its pane first: the live lens where it runs, else a haze frost of a
  source it is a sibling of (`PlayerGlassHaze` over the player background, which
  carries the artwork and the reactive glow; `MiniBarBackdrop` on the bar).
- The pane is clipped to the slab and drawn after the slab's drop shadow, so the
  holes open onto blurred light and the shadow does not read through the glass
  casting it.
- No opaque pane that is not the backdrop goes under them (they came out as flat
  light slabs): a haze of a source the slab sits inside paints that source's
  flat base colour.
- Haze also belongs under a sheet that slides *over* a page, like the
  audio-tools sheet.

**A dialog is opaque.** It has no haze behind it (below), so any alpha on its
container shows the page through its text, as `surfaceContainerLow` at card
alpha did in the mixer's Add Plugin list. Use `surfaceContainerHigh`, the
Material 3 dialog colour, at full alpha.

**A pane that needs haze cannot live in a dialog, popup or `ModalBottomSheet.`**
Those are separate windows, and a haze effect cannot sample a layer from another
window: handing the state across is the same "solid slab" failure, and no
setting fixes it. Render the pane in the window whose background it blurs, as a
sibling of that window's haze source. `MainPlayerScreen`'s `overlay` slot exists
for this, and the speed panel goes through it. The cost is owning the scrim, the
slide and Back by hand.

**The song menu is a `GlassOverlay`, not a `ModalBottomSheet`.** `TrackContextMenu`
(a row's ⋮ from every list; a long-press where a row has no preview) draws in
the nav host's overlay slot at `Alignment.BottomCenter`, blurring the list it was
opened from; in a `ModalBottomSheet` it is a solid slab. Track info turns the
same pane into the song's tags, and Back returns to the actions. Edit info, for
a song with a file, turns it into tag fields the same way (`TrackEditPane`,
`imePadding` so they stay above the keyboard) and closes the menu once saved.
Outside the nav host it falls back to a plain dialog, never to nothing.

**The player's ⋮ is the song menu too.** `PlayerTopBar`'s ⋮ opens
`TrackContextMenu` for the playing song (`MainPlayerRoute`), with the same
actions as a row's ⋮, not a Material `DropdownMenu` (a flat grey slab over the
glass, with half the actions). What is the player's rather than the song's goes
in `extraActions`, under a divider at the end, as `SongMenuItem` rows: Shuffle
and Repeat (tinted while on), Add to library for a song opened from another app,
Edit lyrics, Player Visuals Studio, Settings. Download carries the player's
wording for how the download stands (`downloadLabel`), and is left out for a
file on the phone, as in every list. There is no Select: the player has no list
to select in.

**An overlay pane animates in its own layer, and a bottom one clears the bar.**

- `GlassOverlayLayer` fades the scrim and slides the pane up, and plays both
  backwards on the way out. It holds the withdrawn pane until it has left, and a
  leaving pane takes no presses (a second tap would run a menu item twice).
- Its transitions start hidden (`MutableTransitionState(false)`): with
  `visible = true` on its first composition `AnimatedVisibility` just appears.
- A pane at `Alignment.BottomCenter` sits `bottomClearance` (the nav host's
  `chromeHeightNow`) above the bottom edge, on top of the tab bar rather than
  over its buttons.
- In the song menu, Track info, Edit info and the actions turn as pages
  (`AnimatedContent`, the pane's height following), not a cut.

With low-performance mode these panes keep their fallback. "Disable animations"
(`reduceMotion()`) makes the overlay, the page turn, Track info's growth and the
DAC pop-up come and go at once, and stops the player title's back-and-forth loop
(a tap jumps it to its end and back instead). With no shader and no blur a pane
is plain surface colour, and one floating over a page of text (the overlay, the
DAC pop-up) passes `fallbackMinAlpha = FLOATING_FALLBACK_MIN_ALPHA` so the rows
behind do not read through; other panels keep the see-through 0.55 floor.

**A `GlassPanel` inside a scrolling list passes `blockTouchesBelow = false`.**
Its backstop consumes every touch its content does not handle, so a swipe that
starts on the pane never scrolls the page. The font browser's panes and
Discover's cards pass `false`. The genre map and the globe keep the default: a
tap on the pane must not select the nearest genre underneath.

**The real backdrop is sampled, not reconstructed — when there is one.** The
`playerGlass` shader carries a `uArt` sampler holding the current cover
(`GlassBackdropArt.kt`), so a pane refracts the artwork behind it rather than
the procedural field `backdropField` reconstructs. Three rules keep it safe:

- `uArt` is **always bound**, including on every path that does not use it: SkSL
  fails the draw on an unbound child shader rather than sampling blank.
- `uArtMix = 0` must stay **bit-identical** to the reconstruction-only output:
  the presets are tuned on it, and devices with no decoded cover fall back to it.
- Whoever provides the art decides whether there is any: `rememberBackdropArt`
  returns null when it should not be used, and a null art binds `uArtMix = 0`.
  In the player that means **only while the blurred album background is
  drawn**; without it the backdrop is the flat wash, which the shader
  reconstructs exactly. The background is no longer a setting
  (`playerBlurredBackground` reads true, see "Settings has one home per
  setting"), so there the art is always used. The gate is still in
  `MainPlayerRoute` (`rememberBackdropArt(…, blurredBackground)`): a player
  background without the artwork has to switch it off again.

The **mini player is the exception, and deliberately so.** Away from the player
the app's content is behind the bar, not the artwork, so its glass uses
`BackdropArtFit.PANE`: the cover is fitted to the bar and its colours sweep along
its length. The honest mapping would be invisible (the slice of a 64px thumbnail
behind a 64dp bar is roughly five pixels). PANE is a material property of the
bar, so it is not gated on the player's blurred background. Its scrim is flat
(zero height in `uArtScreen`) and read off the bar's own position on screen.

The **Glass spectrum on the hero art is the other exception**. It lies on the
cover itself, so the hero hands it the art unconditionally while that style is
on. The mapping is still honest: the cover box records itself with
`backdropFrame`, and `playerGlass(artFrame = …)` resolves the pane against that
box through `anchorInFrame` rather than against the window, so the band lenses
the part of the cover it covers. `GlassSpectrumTest` holds the arithmetic.

Its body is drawn solid like every other slab, but **with an inner alpha ramp**:
nested `DST_OUT` strokes clipped to the body take the rim down to about two
thirds while the core stays opaque. Do not drop it: the shader reads normals off
the alpha gradient a few pixels either side of each point, and without the ramp
the body reads as a flat pane. Do not replace it with a blur of the edge: output
alpha is capped by input alpha, so a soft edge comes out as a smudge.

The backdrop art (`uArt`) is a bitmap because it cannot be a live layer capture:
`RenderEffect.createRuntimeShaderEffect` binds exactly one input, spent on
`content` (the alpha heightfield), and no public API turns a `GraphicsLayer`
into an `android.graphics.Shader` for the second. The thumbnail is 64px on
purpose: it stands in for a 64dp blur, and a sharp cover would refract detail
that is nowhere on the screen.

The **waterfall is one mesh, drawn with `drawVertices`**, not a `drawLines`
and a `drawPath` per line: the renderer cannot batch strokes wider than a
hairline with round caps, so that was about six thousand paths a frame across 49
lines, plus Ridgeline's 49 concave fills, and halved the player's frame rate.
`WaterfallMesh` builds every line as a ribbon with a one-pixel transparent fringe
(its anti-aliasing) and the ground as a strip under it, back to front, in one or
two draws. Ridgeline's ground under the front line goes on to the bottom of the
box (`ridgeGroundBase`): the front baseline sits at 98.5% of the height so its
stroke is not cut, and a ground stopping there leaves a strip of the cover
showing. `WaterfallMeshTest` holds the geometry. Below Android 10, where a mesh
is not hardware-drawn, each line is one stroked path, never `drawLines`.

**The cover's third view, the 3D spectrogram, is a mesh lit by a shader**
(`Spectrogram3DScene`, `Spectrogram3DGpu`, `Spectrogram3DOverlay`): the music as
a sheet of water, time sideways (the newest at the right edge, scrolling left)
and pitch into the distance (bass at the front), a glossy floor in the album's
colour with notes as pale swells, their loudest tops in its second colour.

The cover lists its views by name in one row, always in the same order and
place, each one that is on lit: Off, Spectrum, Wave, 3D (`CoverViewPicker`,
`CoverVisual.offered`).

- Spectrum and Wave are the cover's own view, one at a time; a tap on the lit
  one turns it off. 3D is a switch of its own, behind the player, alone or
  beside either (`spectrogram_3d_on`, `PlayerViewModel.spectrogram3dOn`): never
  make it one of the cover's views again, taking Spectrum's place. Off turns
  them all off, and is lit while none is on.
- Spectrum, Wave and 3D are announced as switches; Off is a button, selected
  while lit (as a switch it read "Off, on" and could not be switched).
- Every tap writes the value it means, never a toggle of what is on screen. Off
  always sends both, lit or not, so a 3D switch saved on by another device is
  cleared from a phone whose row does not offer 3D.
- The row leaves out a view that cannot show: Wave Candy without its settings,
  the 3D view below Android 10 (Settings says so).
- **With Settings › Show Spectrum Analyzer off no view can
  show, and the row is dimmed and takes no tap** (`coverViewsEnabled`): taps
  there saved 3D on with nothing lit, and flipped the cover's own view blind.
  The 3D switch counts as on only with the analyzer on and on a phone that draws
  it (`spectrogramSwitchOn`).
- Under the row is the shown view's own setting, by its value: the spectrum's
  "Speed: Normal", Wave Candy's "Stereo" or "Mono". The 3D view's speed is set
  in Settings only.
- The Visualizer button keeps the bottom-right corner, by name, and stands above
  the ambient preset row while that row is there.
- Never go back to icons that change with the view, or a button that walks the
  views and shows the next one's icon: the owner wants labels that stay in
  place, not buttons that move under the finger.
- The controls stay 2.5 s after the last tap, long enough to read.
- The view picked is saved (`cover_visual`, `PlayerViewModel.coverVisual`, read
  eagerly so the cover never shows the first view and then jumps). Held only in
  the player's composable, it reset whenever the player was left.
- A tap shows at once and is held only until the saved value has caught up
  (`PickedSetting`, for the view and for the 3D switch). Held for good, it hid
  values synced from another device until the app was restarted.

**A 3D view saved by a build before 3D's own switch becomes that switch
on, with the cover's own view off, wherever it is found**
(`PreferencesManager.splitCoverViews`), so the player looks as it did.

- It runs at every start, and in every settings snapshot from the cloud as it is
  applied (`applySyncedSettings`); the pull then pushes the result, or the next
  pull would bring the old value back.
- It is asked of the saved value (`cover_visual` = `SPECTROGRAM_3D`, which no
  build since writes), never of a "has run" mark, and the switch is written only
  when a 3D view is really turned into it. Running once and marking that by
  writing the synced switch, `false` included, pushed a `false` over the
  account's `true` and missed 3D views that came in by sync later.
- A 3D view that was not showing turns nothing on.
- Below Android 10 nothing is written: the cover reads the old value as the
  spectrum, and the account keeps its 3D view for devices that can show it.
- A device still on the older build loses its cover's view when an updated one
  pushes (both share the two old keys); that is accepted.
- `CoverViewsConversionTest` holds all of it in a real preferences file.

What the 3D view rests on, each point found by drawing the real scene and shader
with Skia beside the owner's reference (water in a proper Blender render, casting
light and shadow):

- **Its own feed, never the display's spectrum.** `SpectrumAnalyzerTap` reads
  its spectra through `SpectrogramBands`: per log band the strongest FFT bin,
  dBFS with the pink tilt, and no more. `spectrumBins` is re-centred on its
  midband every frame, which lifts a quiet moment to a loud one's level: bumps
  everywhere, silence included.
- **A spectrum for every hop of sound, played back at the sound's pace**
  (`SpectrogramFeed`, `SpectrogramPlayhead`, `LocalSpectrogramFeed`). One a
  frame drew a held voice as a staircase of slabs at fast speeds.
  - While a 3D view is on screen (`acquire`), the analyzer's loop turns every
    frame and makes a spectrum for every hop that arrived, oldest first, stamped
    with the sample its window ends at. The display's own analysis keeps its
    interval, and runs only while somebody reads it.
  - The player holds two stakes in the analyzer: `acquire` for the cover's
    Spectrum or Wave, and `acquireSpectrogram` for the 3D view, which needs no
    display spectrum (an 8192-sample FFT for nobody). Never pair one's acquire
    with the other's release (`SpectrumStakeTest`).
  - The playhead moves by each frame's time, a little behind the newest
    (`LATENCY_S`, two passes: spectra come in batches, and at the newest it
    would stall and jump). It hands the scene each spectrum it passed with the
    time since the one before, then moves toward the next, so the scene's time
    is the sound's.
  - `advance` runs several times a frame: keep it cheap (the blur's weights are
    worked out when the blur changes, not for every row).
- **The FFT is the listener's** (FFT size, Overlap, in its settings; applied by
  `PlayerViewModel` as `spectrogramFft` and `spectrogramOverlap`). Sizes are 256
  to 16384 samples at 44.1 and 48 kHz, 4096 as shipped, and twice and four times
  that at the higher rates so a size is as long in time (`spectrogramFftSize`);
  256 and 512 are 6 and 12 ms. Short answers at once with fat notes; long is
  fine in pitch but late, and no Attack setting undoes a long window. The ring
  holds twice the longest. A pass makes about 24,000 samples of FFT whatever the
  size (`spectraPerPass`); past that the hop is stretched.
- **Level against the loudest band, over a narrow range.** A reference follows
  the loudest band (up within frames, down 2 dB a second, never for a rest's
  silence). The floor is Range under it (`rangeDb`, 23 dB as shipped, 12 to 60)
  and a full peak `HEADROOM_DB` (2.5) under it. In dense music half of all bands
  lie about 24 dB under the loudest and a tenth within 9: at 46 dB of range the
  picture was white.
- **Pitch spread by `rowHz`**, even in ln(1 + f/600) (about the mel scale): near
  even in Hz in the bass and middle, so harmonics are evenly spaced bars, and by
  the octave above (by the octave alone they crowd into thin lines). 30 Hz to
  5 kHz as shipped: above that hi-hats streak across the bars. Some of the
  feed's tilt is taken back (`TILT_BACK_DB_PER_OCTAVE`), so the far rows lie
  lower than the near ones.
- **The front edge slopes down to the floor, never a wall** (`APRON`,
  `apronRows`). The front 7% of the depth reads the lowest pitch and falls in a
  smoothstep from that row's height to the floor at the edge; without it loud
  bass stood a slab across the cover. It is in the heights themselves
  (`sample`), so the textures, the mesh and the plain drawing all have it; the
  pitches are spread over the rest.
- **Attack and Release are the listener's** (`attackMs`, `releaseMs`, `follow`):
  0 is at once, a frame. As shipped a sound is up in 12 ms and stands 160 ms, so
  a run of short notes on a pitch is one bar with a pinch between them.
  - Speed goes down to a tenth of a second across. Then many columns are pushed
    in one frame (a sixth of the screen at 60 frames a second), each a step
    between the last frame's heights and this one's, or it would draw stairs.
  - The Speed slider's track is even by the ratio (`speedPosition`, `speedAt`),
    and the preview's drag moves along it: by the second, everything under half a
    second was the first fiftieth of the track. Under a second it reads in
    hundredths.
  - At the fastest speed the FFT limits the detail: 4096 samples are 85 ms, most
    of the screen, so it wants a short one.
  - A little of what the pitch blur removes is put back (`DETAIL`), and what
    lies under the floor still stirs it (`RIPPLE`).
- **Low relief** (`HEIGHT_SCALE`) is the look as shipped (Peak height 100%): the
  reference is embossed, and tall walls showed the colour bands as hard stripes.
  The slider goes to 500% (`MAX_PEAK`), and peaks that tall are cut at the
  view's top edge (`clipToBounds`), never drawn over the player.
- **Colours: the album's, or a palette by loudness** (`colors`,
  `SpectrogramColors`). Album is the default, drawn by exactly the code it always
  was. Heat (Wave Candy's own: black, indigo, purple, red, orange, yellow,
  white), Fire, Ice, Neon, Rainbow, Mono and Custom (2 to 5 colours of the
  listener's, `customColors`) colour the water's body from the troughs to the
  loudest tops (height over `RAMP_TOP`). The floor and the light through the
  ridges take the gradient's own colours a third of the way up and near its loud
  end, so no album colour is left in the picture.
  - The shader takes the palette as nine plain colour uniforms (`uRamp0` to
    `uRamp8`, `uRampOn`), walked by a chain of `mix` steps: some phones'
    compilers refuse an array read at a run-time index. The per-point drawing
    (Low quality, before Android 13) reads the same nine
    (`SpectrogramPalette.rampAt`, into an array of its own, since it runs for
    every point).
  - **The
    nine are the palette as it is drawn, and Settings shows those nine**
    (`SpectrogramColors.drawn`, worked out once a preset; `drawnColors` for the
    swatches and the Custom bar). Only a gradient of 2, 3, 5 or 9 colours falls
    on the nine places; the presets have 6, 7 and 8, Custom up to 4, so a swatch
    of the named colours shows colours the water never takes.
  - **The palette is kept from frame to frame** (`SpectrogramPaletteCache`, by
    the two album colours, the palette's key and the Custom list itself), and
    the shader is told its colours when it changes, not every frame: made in the
    draw block it was about forty small arrays a frame.
  - It is stored by key, not as an enum: a key this build does not know (a newer
    build's, a theme's) is the album's, where an unknown enum would throw the
    whole saved look away.
  - `SpectrogramColorsTest` holds it, and `tools/spectrogram_3d/check.py` draws a
    Heat frame.
- **One `drawVertices` call, back to front**, the strip nearest the back first,
  then the front wall down to the box's bottom. A mesh column stands for two
  history columns and rides the same ones until it leaves at the left, so
  nothing swims.
- **The grid is sized for a phone 1440 px wide** (`FRONT_COLUMNS`, `MESH_ROWS`):
  at Medium, as shipped, 384 history columns across the front (under 4 px each)
  by 161 rows, about 30,000 mesh points; 57,000 at Ultra. A third of these drew
  blocks on a phone, missed because the demo was drawn at High and 1080 px wide:
  draw a check at the phone's width and the default quality, at 1:1.
  `drawVertices` reads its indices as unsigned 16-bit numbers, so 65,535 points
  is the limit, and a Kotlin `Short` above 32,767 is negative.
- **The water runs off the bottom of the picture.** The ground's front edge lies
  a little under the box's bottom (`FRONT_EDGE`), and what shows under a raised
  front row is the water's cut face, never a black wall, which reads as a gap.
- **The angle moves the camera** (`Camera.of`, `groundShare`): the ground starts
  at the box's bottom and takes a third of its height at 5 degrees and nearly all
  of it at 60. Fitted to the same share at every angle, the slider changed only
  the peaks' height. The field is always as wide as the box, front to back.
- **Bend curves it round in the floor's own plane, like half a record**
  (`bendDeg`, `Spectrogram3DScene.Fan`, `uFan` in the shader). The owner chose
  the label at the front: not a drum over which the sheet humps (built and taken
  out), and not the label at the back.
  - Each row of the straight sheet is a groove round a label in front of the
    field, the front row the innermost. The angle spans the whole field: at 180
    its two ends lie on one line at the front, the newest sound at the right end,
    and it never curls toward the camera.
  - It is scaled into the field's depth, and at the half record into the front
    edge's width too, eased in by the angle's square so a small bend is the sheet
    bent and not shrunk. 0 is the straight sheet exactly: no culling, the same
    mesh, the front wall to the box's bottom.
  - Bent, a triangle that faces away is left out (the rows' painter's order is
    not by depth round the fan), the inner edge's cut face is `FAN_WALL_DEPTH`
    deep and not a curtain over the label, haze follows the bent depth, and the
    motion blur (along x) fades out as the bend grows.
  - `tools/spectrogram_3d/check.py` draws it at 90 and 180.
- **A hand on it is a hand on the record** (on the cover only, not in the
  Settings preview or behind the player: `scratchRecord`, `ScratchHandle`,
  `audio/scratch/`).
  - A tap still reaches the cover's buttons, and a pull up or down the player's.
    Held still for 160 ms, or moved sideways past the touch slop, the song stops
    where it is heard and the sound follows the finger, the landscape's seconds
    across its width (Speed), so the surface stays under the finger. Every move
    is consumed then, which turns the hero's swipe-to-skip off over the landscape
    and nowhere else.
  - While held the landscape slides with the sound as heard (`scrubColumns`) and
    nothing new comes in. Let go, the song is sought to where the record was
    left, and the newest stretch, which the song will now play again, is dropped
    (`rewind`), so it carries on without a jump.
- **Lit per pixel from Android 13** (`SPECTROGRAM_3D_SHADER`, the paint's shader,
  the mesh's texture coordinates each pixel's place in the history). Light is
  added up in linear values and brought back through a film curve, so a bright
  place rolls off to white instead of clipping. The water's body runs from the
  album's colour in the troughs to pale on the swells and its second colour on
  the loudest tops (`SpectrogramPalette` keeps both saturated and gives a grey
  second colour a hue of its own). Over that:
  - **Ripples**: two layers of smooth noise that ride the history's columns and
    drift across each other with the playing time, each fading where its cells
    would be finer than a pixel; where both cross their middle is the net of
    caustics. Their lattice repeats at the columns' period
    (`RIPPLE_PERIOD_COLUMNS`) and the drift is wrapped, so neither wrap shows.
    Regular sine waves read as corrugated plastic.
  - **A low sun behind the field and to its left** (`SUN`): the peaks throw
    their shadows forward, and light comes through them toward the camera. One
    walk toward the light over the heights (`shadowSteps`, 8 to 16 by quality,
    reading only the high byte) finds both the shadow, softer the farther off
    what casts it, and how much water the light crosses.
  - **Subsurface scattering from that thickness**, not from the slope, which lit
    every dark face alike and read as paint: the dark side of a ridge glows in
    the second colour where little water lies between it and the light, brightest
    at the crest and dark at the foot, and a thin ridge's shadow is tinted, not
    black. Never add it on water the light already reaches: that turned the whole
    floor the mix of both colours.
  - A mirrored sky by Fresnel, its bright horizon only at glancing ridges (flat
    water mirrors the dark overhead, or the floor goes milky), the light's glint,
    shade in the hollows near and wide, and the far rows out of focus and hazed.

  The slope is measured over the texels a pixel covers there, from the camera, so
  the far rows do not shimmer. The history reaches it as **two
  8-bit alpha textures**, the high and low byte of a 16-bit height: colour
  management leaves alpha alone, and the decode is linear, so the GPU's filtering
  interpolates heights exactly (one 8-bit texture terraced the gloss). Two pairs
  are used turn about, so the render thread never reads the pair being written.
  The shader is the overlay's own, never shared: it is a paint's shader.
- **Under the lyrics, the words being sung are a lamp** (`SpectrogramLamp`,
  `LyricLetterCapture.aim`, Light from the lyrics). It stands behind the field
  (`LAMP_Y`, `LAMP_Z`) where the sung word is across the picture; the key light
  turns toward it, so the shadows swing away from each word, and the water
  mirrors it as a bar the ripples draw out. Three things it must keep:
  - **Its own feed, the sung word, whatever the god rays do.** The player sets
    `wantsLamp` while the 3D view is under the lyrics, and the lyric view then
    follows the word (`trackWord`) and hands over `lampInRoot` and `lampLevel`:
    on with each word and off when it is over (`LAMP_FADE_MS`), by `LyricSung`
    with words. Fed from the god rays' light, it stood still at the middle and
    never went out with the rays off, and followed the line where the rays did.
  - **It is light before it is a colour** (half way to white in the shader): a
    teal word over teal water lit nothing one could see.
  - **A fixed height, not the word's on screen**: mirrored exactly, a word high
    over the band would land below its bottom edge.

  The legacy player and the cover's own view have no lyric light to read: there
  the sun alone lights it.
- **Under the lyrics it runs to the phone's edges**
  (`Modifier.bleedToScreenEdges`, on the band): expanded lyrics keep a margin for
  the words and stop above the navigation bar, which left the water short on
  three sides. The band is measured larger by the gap and set back, its parent
  untouched; sideways always, down only while the lyrics are expanded. Only a
  margin is crossed (`EdgeBleed.MAX_MARGIN_DP`): a wider gap is the controls
  beside it in the side-by-side layout.
- **Motion blur is a blur along x, as long as the surface moves while the
  picture is exposed** (`motionBlur`, `motionBlurSigmaPx`, a `BlurEffect` on the
  view's own layer); the picture scrolls nowhere else. Full is a twenty-fourth of
  a second of exposure, half as shipped. One blur for the layer, at the middle
  rows' speed: a little short in front and a little long behind. None while
  paused, and none before Android 12, where a layer has no effects. It is done
  last, so the glints and the lyric lamp's mirror streak with the rest.
- **Always behind the player** (`spectrogramBehindPlayer` in `MainPlayerRoute`),
  the owner's choice, with no switch in Settings for being there. The saved
  `background` field is no longer read; looks and themes still carry it.
  - It is one view, in the layer under the player's UI (`fxUnderlay`), along the
    bottom of the screen from edge to edge (`SPECTROGRAM_BACKGROUND_SHARE`),
    under the title, the controls and the lyrics, in the cover's view and both
    lyric views alike. The legacy layout draws the same `spectrogramUnderlay`
    over its background and under its UI.
  - Never two: the cover never draws a second one (`spectrogramInBackground`),
    nor does the band under the lyrics.
  - Spectrum or Wave, on the cover and in the band under the lyrics, play beside
    it, and picking one never takes it away.
  - The lyrics light it as they light the band, but only while lyrics are up (the
    lyric view's light is not kept current after it leaves).
  - What the glass over it, frosting and bending a new picture every frame, costs
    a phone is not measured.
  - **Not under the
    full-screen visualizer**, which hides it: there the view is not composed, its
    spectra are not made, its links rest and its stake in the analyzer is let go
    (`spectrogramBehindPlayer(on, fullScreenVisualizer)`). The switch stays on,
    so the row's 3D is lit again back on the cover.
  - `Spectrogram3DSceneTest` holds the gating (the analyzer off, a phone that
    cannot draw it, the full-screen visualizer).
- **Below Android 13, or at Low quality, each mesh point is lit instead**
  (`Lighting`, the body's colours with a key light, gloss and glow, and no
  shadows, ripples, mirrored sky or lyric lamp): the way out if a phone's GPU
  draws the shader wrong.
- **Time by the clock, never by frames.** Columns are pushed every
  `secondsAcross / columns` seconds of playing time and the newest glides in by
  its `phase`, on the app's frame clock: it draws at whatever Settings › System ›
  Performance › Frame rate limit allows and scrolls at the same speed at every
  rate. A long gap is not caught up on. Paused, it stands still and asks for no
  frames. A cleared history is flat, not missing.
- **Settings › 3D spectrogram**, after the waterfall, with a preview that can be
  switched off and is steered like the waterfall's (one finger: up and down the
  camera, left and right the speed; pinch: peak height).
  - It has speed, FFT size, overlap, range, attack, release, camera angle, peak
    height, gloss, subsurface glow, water ripples, shadows, light from the
    lyrics, smoothness, depth haze, the pitch range and quality. All of it
    travels in a theme's visualizer part except quality and the preview switch,
    the listener's own (`withPersonalFrom`). Reset to default puts the look back
    as shipped and keeps those two.
  - **Visualizer under the lyrics is shown here too**: the owner could not find
    it on the Lyrics tab alone. It is the same value as that tab's switch,
    written through the Studio's own view model (which holds the lyric settings
    in memory; a second writer would be overwritten), and Settings search finds
    it.
  - The preview starts the landscape afresh when it changes between the demo
    signal and the live sound, which are levels apart. **"Live" is looked for on a timer of its own**
    (`newest`, in the preview's `produceState`): looked for only when the picture
    asks for a spectrum, which the live feed never does, the preview kept
    starting again.
  - **The preview is in the
    player's colours**: the accent for the water and, for the tops, what the
    player uses (the playing album's dominant colour where the player takes its
    colours from the album, else the accent; worked out in the Studio and handed
    down as `spectrogramGlow`), not the theme's third colour.
  - **Under Quality a line says which way this phone draws it**
    (`SpectrogramRenderer`: the shader, or the simple version because Quality is
    Low, Android is under 13, or the phone refused the shader), in the error
    colour when it is the simple one, and the log says it once (tag
    `Spectrogram3D`, with the grid, the point count and a refusal's text).
    Nothing else tells the two apart.
- **A saved look says which renderer it is for** (`look`, `LOOK`, always
  written), and one from before it is read as the look as shipped with the
  listener's quality and preview switch (`fromSaved`, in the preferences' flow):
  slider values set for the first renderer flatten the water and put its light
  out under this one. Raise `LOOK` when a renderer changes what the sliders mean;
  a theme's look is kept as it is.

`Spectrogram3DSceneTest` and `SpectrogramBandsTest` hold the numbers.
`tools/spectrogram_3d/check.py` compiles the shader with Skia (what Android runs
AGSL through) and draws a frame: run it after changing the shader, since a phone
that refuses a shader falls back to the simple version.

- **It has run on a phone since 2026-11-27** (the owner's OnePlus, Android 17,
  Skia on Vulkan). **That phone refused
  the shader in every build until then, and drew the simple version**: "value is
  out of range for type 'half': 65535", for
  `(uHi.eval(p).a * 65280.0 + uLo.eval(p).a * 255.0) / 65535.0`. A child's sample
  is a `half`, a literal beside it is typed as one, and a half cannot hold 65535.
  The desktop Skia the check compiles with let it pass.
- So a sample goes into a `float` before anything is done with it, and no literal
  is larger than a half holds (the check tool and `Spectrogram3DSceneTest` refuse
  both).
- When a picture on a phone is unlike the one drawn here, read the line under
  Quality or the log's `Spectrogram3D` line before anything else: four complaints
  about the look were that fallback, each answered with a wrong guess.
- The check draws `drawVertices` with a `RuntimeShader` and texture coordinates
  on Skia's CPU rasterizer, the phone on its GPU, where the shadow walk's cost is
  not measured. `FrameStallLog` counts it (`Effect.SPECTROGRAM`). A slow phone
  has Quality, which shortens the walk, and Low, which leaves the shader out.

Search bars and other app chrome take **the mini player's** settings
(`LocalMiniPlayerGlass`), not the player's: the player route overrides
`LocalPlayerGlass` with its own material for the transport, right there and wrong
everywhere else. `GlassPanel` publishes the settings it was handed as
`LocalPlayerGlass` for its own shader, so its `glass` parameter is the whole
material, frost and shader both.

**The Studio previews each material on the tab that owns it.** The Player tab
shows the transport straight over the swatch, with no pane behind it, as the real
screen is built: a `GlassPanel` there would draw the *UI panels* blob, which
those sliders do not control. The pane belongs to the UI panels tab, alongside
the mini player bar.

**The Studio's Visualizer tab is a menu, and each visualizer has a page**
(`VisualizerPages.kt`; the owner's request).

- The menu is a row for each of Spectrum waterfall, Wave Candy, 3D spectrogram
  and MilkDrop, then what they share: Visualizer under the lyrics and the
  spectrum analyzer's switches.
- A page is its name with a back arrow (the system's back returns to the menu
  too), its preview pinned under them outside the scroll, as the Player tab's is,
  and its settings scrolling below.
- The preview and the sliders share one draft (`draftState`): a drag on either
  moves the other and saves on release.
- Which page is open is kept above the tab, so a trip to another tab comes back
  to it.
- MilkDrop has no preview (its engine draws in one place at a time, and a second
  surface can crash in native code): a line says so, and the background
  visualizer's controls are the first of its settings.
- One preview a page, so the Studio gives no `PreviewArbiter`.

**The UI panels preview is a small screen built the way the real one is**
(`UiPanelsPreview`): a page of drawn covers and song rows as the haze source, and
as its siblings the real `GlassSearchBar` on top and the mini player stacked over
the tab pill and Search button below, with the nav host's tint and ground handed
to the mini player. **Every one of them is given the
preview's haze state.** A mini player without it draws neither its live lens nor
its shadow: a flat pill that is not what ships. The backdrop must have detail:
over a smooth gradient, blur, refraction and dispersion move nothing visible.

**Under the CRT effect over the whole app, the glass holds still.**
`rememberFrameSeconds` runs no frame clock while `LocalAppTvShader` is on, as it
runs none under "Disable animations": the app is one layer through two
full-screen shader passes, and every frame of glass motion re-ran both, so the
library screen alone ran the phone hot. Turning the CRT off brings the motion
back.

**The lyrics' letter wave keeps moving under it.** `rememberLetterWaveSeconds`
stops for "Disable animations" only: stopped for the CRT too, the sung line's
letters froze mid-wave. It is one line, only while the lyrics show, and the god
rays already redraw that screen every frame.

**Each glass shader is compiled once for the whole process, and every effect
made from it sets every uniform first.** The glass, the live lens, the god rays,
the curvature, FXAA and the dither are each one `RuntimeShader` in a top-level
`by lazy`, shared by every pane, lens and lyric layer: one per call site had a
page of chips parse the 470-line glass source ten to twenty times on the main
thread. Sharing is safe only because an effect copies the uniforms and bound
children as it is made, so:

- Make an effect only through the one function that sets every declared uniform
  on every path and binds `uArt` (`liquidGlassEffect`, `liveLensEffect`,
  `setGodRayUniforms`): a fresh shader starts at zero, a shared one holds the
  last pane's values.
- Never use one as a Paint or brush shader, which the render thread reads later.
- Set uniforms on the main thread only.
- The probes check the Android version before reading the shader.

`SharedShaderUniformsTest` holds it.

**The blurred background's cover is decoded small, and only under a blur.**
`BlurredCoverLayer` asks Coil for `blurredCoverDecodePx`: at least four decoded
pixels under one sigma of its blur, never under 256 px (256 on a phone at 40 and
64dp), and only on Android 12 and up, where `Modifier.blur` runs; below that the
cover is drawn sharp at full size. At screen size it was 6 to 39 MB a song, under
a blur that hides anything finer than about 100 px. The size follows the blur, so
never pin a number. `BlurredCoverDecodeTest` holds it.

**A pane reads where it sits only when it has art to place.** `playerGlass` and
the lyric glass read `anchor.rect` only while `backdrop.art` is set; without art
the uniforms take no anchor. Read always, every art-less pane re-ran its layer on
each frame of a scroll.

**The player route never reads the colour fade.** It is held as State and read by
the screen call, the hero slot, `PlayerGlassColors` and the system bars (through
`derivedStateOf`, so the icons flip on the same frame), each in its own scope;
the god rays' light reads its accent in the draw phase. Read in the route, every
frame of the fade (up to 8 s) recomposed the whole player.

### Lyrics: where lines start, and soft focus

Two choices in the Studio's Typography section, both off as shipped. They are
part of the look: one theme sets them (the "Soft Focus" preset uses both) and
another takes them back.

- **Line start** (`LyricsFxSettings.lineAlign`): Middle, or From the left
  (the right edge in a right-to-left language). Every row starts at the edge
  (`lyricLineAlignment`), and a line grows about that edge as it is sung
  (`lyricLineOrigin`): about its middle it stepped sideways. The Studio's
  sample follows it.
- **Soft focus** (`softFocus`, 0 to 1): lines blur and dim a step more for
  each line of distance from the sung one, to four (`LyricSoftFocus`, held by
  `LyricSoftFocusTest`), on the same clock as the line's own grow. The blur is
  set in the line's layer block, never in composition, and the layer is not
  clipped, so it spreads past the line's box. Off, no line has a blur or an
  animation for it. It shows in the player, not in the Studio's one-line
  sample. Android 12 and later.

**Through the intro the first line waits at the sung line's place.** Before
the first line's turn there is no sung line (the index is -1). The view
centres on `lyricFocusLine` (the sung line, or the first through the intro) at
`ACTIVE_LINE_ANCHOR`, so the first line's turn moves nothing and a seek back
glides to it. Otherwise it sat mid-screen with no line in focus.

- That line is "ready" (`isReady`): white at `READY_LINE_ALPHA`, Medium
  weight, the inactive scale; not yet bold, coloured or grown. The lines below
  are dim as mid-song.
- Soft focus counts from it (`LyricSoftFocus.steps` with no sung line).
- The light stays out through the intro whatever is set (below).
- The lyrics sheet starts its list at the top and needs none of this.

**The edge margin moves the text, never the box the letters are drawn in.**
The text starts `lyricSideInset` in from each side (Edge margin plus a fixed
14 dp), as the lyric list's **content padding**. The list and every layer on
it (the glass, FXAA, the copy for the rays, the curve, the motion blur) are the
surface's full width. Never put a horizontal padding, a clip or a narrower box
between the surface and those layers: a layer cannot draw past its bounds, so
letters moved by the beat, the 3D wave or the curve, and the first letter's
bevel, were cut off in a straight line. A line is fitted to the width between
the insets less the beat's headroom (`lyricFitWidth`). The unsynced view and
the Studio's sample line are built the same way. `LyricSungTest` holds the
inset and the fit.

### Lyrics: letter glass and god rays

**Every slider on the Studio's Lyrics tab has a reset.** `FxSlider` takes a
`defaultValue` (from `LyricsFxSettings.DEFAULT`); away from it a reset icon
puts it back, then calls `onChangeFinished`. The sides' curvature resets to
"unset" (`curvatureSideDeg = -1`, following the bow) through `onReset`, not to
a number. A new lyrics slider passes its default too.

**The lyric glass reads the same optics as the player's, and its defaults are
the old pins.** `liquidGlassModifier` takes roundness, depth, motion,
reflection, gloss, tilt, light angle, Fresnel and frost from
`LyricsFxSettings.glass*`, mapped exactly as `playerGlassModifier` maps the
glass fields. Moving a default restyles every listener's lyrics; a test holds
them (`the letter glass defaults are the uniforms the lyric shader used to
pin`). Still letters (`glassSurfaceMotion` 0) run no frame clock and tilt-blind
ones (`glassTiltReactivity` 0) hold no gravity sensor. The letters get no lens
rim, haze or drop shadow: those belong to panes.

**The tilt moves only when the glass can show it.** `GravityTiltSource`
smooths the sensor's 50 readings a second and publishes a new tilt only once
it has moved by `TILT_STEP` (about a third of a degree). Publishing every
reading redrew every tilted surface with the phone lying still, and it ran
hot. For the same reason the rays' light (`LyricRayLight`) is handed remembered
`band` and `lettersBox` lambdas (a new lambda each recomposition rebuilt the
light, the backdrop and its effects), and the lyric font is read once for the
app (`LyricFontCache`), not once per line.

**The shadow and the god rays live on the background, under the glass UI — in
both modes.** `LyricBackdropFx` draws them in the player's `fxUnderlay`: full
screen, after the album background, inside the haze sources, before the hero
and the chrome. Drawn inside the lyric surface, in "Under" or "On top", the
shafts stopped dead at its bottom edge, above the title and the transport.

- A render effect reads only its own layer, so the lyric view records its
  letters into a `GraphicsLayer` (`captureLetters`): innermost, before the
  glass, so the glass shader does not run twice. Only the tube's curvature
  (`lyricCurvature`) is inside it, so the shadow and shafts follow bent lines.
- The backdrop draws that copy as its input and hands back only the shadow and
  the shafts (`uRaysOnly`). Where a pixel's march misses the sung line it hands
  back nothing, never the copy: that drew plain letters under the glass ones.
- It fades the copy's top and bottom as `lyricsEdgeFade` fades the real ones,
  and fades as a whole with `lyricsProgress`.
- The legacy player has no `fxUnderlay` and no backdrop: its lyric view draws
  both itself. The Studio's preview is built as the player is, down to the
  `lyricsEdgeFade` box.

The curvature is a CRT tube's bow (`crtSource`), never a fish-eye: the middle
keeps its size and lines bow outward toward rounded corners.

- Top and bottom (`curvatureDeg`) and sides (`curvatureSideDeg`) bow apart, as
  the CRT effect's two curves. The sides are unset on a curve saved with one
  angle, which keeps its shape.
- Set to the sung line or word, the tube covers that box alone, read in the
  draw phase and flat outside it. It bends fully over the sung letters and
  eases off to none through the room around them (`localTubeSource`): cut off
  there, it tore and doubled the neighbouring lines' letters.
- The bend is taken in the tube's width both ways (`uAspect`): in the box's own
  proportions a short, wide line's end letters leaned like italics.

**A `GraphicsLayer` recorded in a draw modifier gets a plain `Density`.**
`LyricBackdropFx` uses `layer.record(Density(density, fontScale),
layoutDirection, size) { … }`, never the node's `record { … }` shorthand. In
the shorthand's block the draw scope is its own density (Compose 1.10), so the
first `dp.toPx()` recurses until the stack overflows and the app crashes as
the lyrics open. Work out every length before recording either way.
`record { drawContent() }` is safe: the children draw in their own scopes.

**The shafts are drawn at half size and scaled up** (`SHAFTS_SCALE`, in
`LyricBackdropFx`). They are soft anyway, and full size took the lyric view
from 119 frames a second to 62 to 72 on a 165 Hz phone. Every px length in the
shader is scaled with the layer (`setGodRayUniforms`'s `px`): a uniform added
in px takes it too. **The shadow has a layer of its own, at full size**, drawn
first: in the shafts' layer it held them to full size. The light on the letters
(`ON_LETTERS`) is never drawn small: that is their edge.

**"On top" is the backdrop's shafts plus the letters' own light, added to
their own pixels.** A layer under the letters cannot add light over them, so
`lyricRaysOnLetters` (`uOnLetters`), a render effect on the real letters'
layer outside the glass, adds the light falling on each letter, capped at what
the letter covers. It leaves the letters' alpha alone. Under a coloured
backlight a see-through letter can come out a few percent dimmer than in a
composite inside the surface; under white light the two match (1.2e-7 in
Skia). Two ways were tried and are wrong:

- Measuring the cap on the backdrop's copy: drawn before the glass at full
  strength, it left no room, and the sung line stood grey under its own light.
- Adding the light as a separate layer: its own alpha, in the edge fade's
  offscreen buffer, hid the shafts behind every soft letter.

**The light is one light, in root px, sized by the window.** `LyricRayLight`
works it out once, and every layer that draws it (the backdrop, the light on
the letters, the glass, the shadow) only moves it into its own pixels
(`frameFor`). Every distance in it (how far it stands off the line, the reach
cap, the tilt and the sway, the backlight disc) is a share of the window's
short side, centred on the lyric surface's box, not on the layer drawing it.
Sized by the rays layer's long side, the light stood more than twice as far
off in the player as in the Studio's preview. `GodRayGeometryTest` pins it.

**The Studio previews the playing song with the song's beat.** Its lyrics pulse
from the player's own analyzer, still when the song is paused: a synthetic kick
showed shafts the player did not. The sample row, with no song behind it, keeps
the kick: it is the only way to see the beat settings.

**The cover in the player does not move with the music.** Wave Candy's kick
swells its own lines and nothing else; a cover that punched in on every kick
was taken out. An older saved blob with `kickZoom` still reads, since the
settings JSON ignores unknown keys (`WaveCandySettings`).

**The player's title runs to the heart's right edge.** The title has the whole
width of its own line (`PlayerTrackInfo`): sharing a row with the heart cut
long titles early. The artist, the source tag and the heart share the line
under it. The heart's button is moved out by its own inset (48 dp round a
24 dp heart), so the heart ends where the title does, and up by half the button
less half the artist's line, so it does not make that line taller.

**God rays drawn in the lyric surface (no backdrop) wrap the lyric list at its
full width and outside the glass.** `lyricGodRays` is a RenderEffect: narrower
than the surface, its layer cuts every shaft off in a hard vertical line.
Outside the glass, the shafts are gathered from the finished glass letters. The
effect is rebuilt in the layer block every draw, like the glass: a
RuntimeShader effect takes its uniforms when it is created.

**Only what is being sung shines, and it is dimmed on itself.** The band is
the active line from `layoutInfo` (`item.offset - viewportStartOffset`, read in
the draw phase so the shafts follow the scroll glide) or, with "Follow the sung
word", the word the karaoke line reports. Every visible line shining made the
screen a wash.

- The guard takes 65% of the light off *under the sung letters, in their
  shape* (`src.a * lit`), never across the band, which showed as a darker
  rectangle. With no guard the sung line was buried under its own light.
- The band's sides are `GodRayGeometry.UNBOUNDED`, not infinity: an infinity
  reaching `smoothstep` comes back NaN.
- The one exception is "All lyrics shine", the Shadertoy's whole image as the
  light, which asks for exactly that trade.

**The light is on only while something is sung, and it fades.** `LyricSung`
says what is sung at a moment of the song:

- Nothing before the first line.
- Following the word: a word from its start to its end; nothing between words
  or after a line's last word.
- Following the line: a word-timed line from its first word to the end of its
  last. A line with no word timings is sung until the next line; an empty one
  (a break, drawn ♪) is not sung.

The lyric view turns that into a level, 0 to 1 (`rememberLyricLightLevel`),
that multiplies the one light's exposure, so the shafts, the light on the
letters and the glass's glints fade together; "All lyrics shine" follows the
line's level too. In Letters mode a missing band is no light: read as
"everything shines", it lit the whole page through the intro. While the light
is out the backdrop draws no shafts and the light on the letters is not run;
the lyric view's own rays (no backdrop) still run at exposure 0, because that
shader also lays the letters over their shadow.

**Light transition** (`godRayFadeMs`, 0 to 1000 ms, 250 as shipped) is the
time of that fade, and of the light's move from one sung word or line to the
next (`LyricBandGlide`, edge by edge from where the band was last drawn). Not
linked to the music: it is an animation's length.

- A fade turned round midway takes only the time for the way left, so a short
  gap is a dip. A light that was out comes up on the new word; it does not
  sweep in from the old one.
- The move is first seen in the draw phase (`LyricBandGlide.rect`), not in the
  coroutine that runs it, which lit the new word for a frame before the glide.
- 0 switches and jumps, and so does its switch turned off (`godRayFade`, on as
  shipped). The player and the Studio's sample read `godRayFadeTimeMs`, never
  `godRayFadeMs` itself, so off is off in both. The slider shows only while
  the switch is on and keeps its time while it is off.
- The switch and slider come first in the Studio's God rays section, right
  under its own switch, then "When a word ends" (the owner's choice).
- The one-line sample (a store picture, the lyrics editor without timings) is
  always being sung: its light is never out, and its word hops glide. The
  Studio and a theme's page sing `PreviewLyrics` (below), whose comma breaths
  show the fade and Keep shining.
- `LyricSungTest` holds the rule and the glide's arithmetic; the fade and the
  glide themselves were not seen on a phone when written.

**When a word ends** (`godRayHold`, Fade out as shipped) is the one way the
light may rest. Fade out is the rule above. Keep shining is `LyricSung.at`
with `hold`:

- Following the word, a word keeps the light until the next word of its line
  starts; the line's last word still goes out at its end.
- Following the line (and with "All lyrics shine"), a line keeps it until the
  next line's turn, and that line is lit from its turn when the one before was
  a sung line, so the light does not dip before its first word.
- A ♪ break hands nothing on, the song's last line goes out at its own end,
  and nothing is lit before the first line.

It is part of the look, so a theme applied over it sets it back to Fade out.
It, the transition's switch and its time are never personal fields
(`withPersonalFrom`): a saved preset, a share code and a Theme Store pack,
published and installed, carry all three (`LyricSungTest`, "the light's three
settings travel with the look", walks each path).

**The Letters march is the Shadertoy, tap for tap.** "Crepuscular light"
(ls2Xzd) starts from a centre tap, `texture(tc) * 0.4`, and steps *before* it
samples, so its taps sit 1..N steps toward the light. Keep both: without the
centre tap the port was 5% off the GLSL; with it, at 50 samples, 0.1%
(correlation 0.99998). `GodRayGeometryTest` pins the weights against drift in
the gain, the tap or the decay conversion. The jitter is the one deliberate
difference: interleaved gradient noise instead of its sine hash, for less
visible grain.

**Backlight decays from the light, Letters from the pixel.** Letters keeps the
article's weighting by distance from the pixel. In Backlight the light is
always at the far end of the march, so that all but erased it: there the march
is averaged plainly and the decay counts out from the light. Both normalise by
the sample count, so quality changes grain, not length or brightness
(`GodRayGeometryTest`).

**The lyrics' shadow is on the background, never on the letters.** Nothing
dark may be drawn inside the lyric glass layer: the glass bevels and relights
it, and a backing glyph or a contact `Shadow` there became dark slabs stuck to
every letter. The shadow is `lyricShadow`, its own layer outside the glass and
the side inset: a blurred, offset, darkened silhouette of the finished letters,
falling away from the light. It is inside the rays, whose shader weighs every
sample by `lit`, so the shadow neither shines nor blocks the light, and
composites it under the shafts.

**The glass letters catch the rays' light from one shared light.**
`LyricRayLight` computes it once, from the rays layer's own box; both layers
read it in their draw phase, and the glass moves it into its own pixels through
the two layers' root positions (`frameFor`). Computed per layer, a glint ends
up where the shafts are not. The `uRay*` term in `LIQUID_GLASS_SRC` is gated on
`uRayAmount`, which every pane (the transport, the mini player, every panel)
sets to 0 (`setNoRayLight`), leaving its pixels bit-identical. The term only
ever adds light: dimming the bevels turned away read as shadows on the letters.

The rays are off by default, and the 17 presets ahead of `Sunburst` set no
glass optic and no ray field, so nobody's lyrics change on upgrade. The
low-performance glass switch drops the rays with the glass.

**The lyrics view's empty state is text, and nothing else.** Under "No lyrics
available" nothing is offered: no pane, chip or card. Word-timed lyrics come
from the editor; rows a server once timed still read (`TimedLyricsStore`), kept
for good and read before any race.

**The lyrics editor is built as the Player Visuals Studio is.** `StudioPreview`
(the real renderer, condensed, with the listener's own Lyrics FX) is pinned up
top, the transport and the one big "Stamp now" button under it, then the lines
as plain rows (the selected one tinted with the accent at a seventh, never a
pane), then every setting in `StudioSection`s with `FxToggle` and `FxNudge`.

- It uses the shared `PlayerViewModel`, passed in from the nav host, so a stamp
  is the song's own position and a tapped line seeks.
- A stamp asks the player for its position at the tap (`ownPositionNowMs`),
  never the transport's clock, read only every quarter second: words landed up
  to 250 ms late.
- In word mode the stamping speeds (1×, 0.75×, 0.5×, 0.25×, numbers as the
  phone writes them) sit beside the mode chips, and in Timing with a line
  saying what they do. The slower speed keeps the pitch and holds only while
  the page is on screen in word mode, by `SpeedOverride`'s editor layer under a
  listening party's. The listener's own speed setting is never touched.
- Saving goes through `TimedLyricsStore.publish`: a `cached_lyrics` row in the
  shape a server once wrote, the player's lyrics replaced at once, and the
  download's `.lrc` rewritten with word times.
- The row list pads its bottom by `LocalBottomChromeInset`, like the Studio.
- Its chip and button rows (the modes and steps, the selected line's words, the
  actions under each section) wrap in a `FlowRow`, never scroll sideways: that
  hid the last chips with nothing to say they were there.

**Lyrics by AI is a section of the editor's page, not a dialog.** In a dialog
its chips would be stock `FilterChip`s or pills frosting another window.
`LyricsAiSection` is a `StudioSection` after Text, in this order:

- Two lines saying what it does and that the song stays on the phone.
- The models as plain rows (the picked one tinted with the accent at a seventh,
  never a pane; Download or Delete at the row's end, progress under the name).
- The song's language as `GlassChoiceChip`s in a `FlowRow`.
- "Write with AI" (the primary `GlyphButton`) over "Sync with AI", never side
  by side: "Mit KI synchronisieren" and "Synchroniser avec l'IA" do not fit
  half a phone. Sync is off while no line has text, and both are off without a
  model, with a line saying so.

What it is doing is pinned under the chips up top (`AiStatus`), not in the
section, since the list may be anywhere: a progress bar with Cancel and a line
saying it carries on off the page (the song's title before the stage when the
job is for another song), then the outcome for eight seconds (in the error
colour when nothing or too little was heard).

**Only the sung karaoke line reads the play head.** An inactive line takes 0:
given the position, every visible line recomposed at every word start and end.

**A paused Wave Candy redraws only when its picture changes.** It still asks
the native scope every frame, because the scope's clock re-places the window
after half a second without a render, and a full stop would jump on resume.

**The glide's motion blur is one layer on the plain letters, and only while
they move.** Studio › 3D letter wave › Motion blur, off by default and a
personal setting (a theme neither sets nor shares it). `lyricMotionBlur` is the
innermost modifier on the lyric list, so the copy, the glass, the shadow and
the rays all take the smeared letters. It is one layer for the whole list: a
layer per line cut each blur off flat at its own box.

- It blurs along y only, its sigma from the native tracker (`cpp/motion`) fed
  how far the lines travelled.
- A blur of 0 sets no effect, so a resting list is never taken offscreen;
  frames run only while the list scrolls and until the blur has faded.
- It exposes for a 1/30 s frame at every refresh rate: per frame, the slow
  glide's smear was under a pixel at 120 Hz.
- Android 12 and later; off with the app's animations off.

### Music links

A setting that "moves with the music" never moves its saved value. The visual
links publish this frame's values in `VisualLinkLive`, and the renderers fold
them in **inside their draw and layer blocks** (`live.lyrics(baseFx)`), as the
bass pulse is read: in composition, every lyric layer would recompose sixty
times a second. Composition may read `linkedKeys` alone, which changes only
when the links do, to keep a clock running for a linked ray setting.

**The 3D spectrogram's links** are nine sliders on the Visualizer tab's 3D
page, keyed `visualizer.spectrogram…` (`VisualLinkTargets.SPECTROGRAM_PREFIX`):
Peak height, Angle, Bend, Gloss, Subsurface, Ripples, Shadows, Light from the
lyrics and Haze, what its draw block reads each frame
(`live.spectrogram(settings)` in `Spectrogram3DOverlay`). Left out:

- Speed (a rate that pushes the history's columns); the FFT, Overlap, Range,
  Attack, Release, Smoothness and the pitch span (each shapes the history as it
  is made); Quality (stepped); the colours (a choice).
- Motion blur: a blur effect made again for every value. Its layer reads the
  saved Bend too, for the same reason, so while a link moves Bend there is no
  motion blur at all (`SPECTROGRAM_BEND` in the layer's `linkedKeys`): by the
  saved bend, a sheet linked up to the half record kept the straight sheet's
  whole sideways blur.

A link on Light from the lyrics keeps the lyric lamp fed from a slider at zero
(`lampWanted` in `MainPlayerRoute`, `SPECTROGRAM_LYRIC_LIGHT`), as a linked glow
brightness keeps the cover's glow staked: by the saved value alone it lit
nothing. The ambient MilkDrop's two links share the `visualizer.` prefix, so
each side's fold skips the other's keys (`isSpectrogramKey`). The player's
driver runs the spectrogram's while the 3D view is drawn behind the player (its
switch on, and not under the full-screen visualizer), and the ambient's only
while it plays. The sliders carry the note and the hold only under the Studio's
link host; in Settings outside the Studio they are plain.

**A link hears its own band, measured, never the display's spectrum.** The
visual links read `SpectrumAnalyzerTap.linkPower`, a plain power spectrum of
their own (`LinkBandAnalysis`: a 2048-sample window, 43 ms at 48 kHz, taken
whenever new sound arrives, at most every 5 ms, while a link listens:
`acquireLinks`). Each sums only its band's bins into the band's RMS in dBFS, as
the mixer's knob links do. After 150 ms with no sound it publishes silence and
sleeps until the next buffer wakes it (`SoundArrival`): polling while paused
was 200 wake-ups a second. `spectrumBins` is for the eye: tilted pink,
re-centred each frame on the 200 Hz–2 kHz average, blurred across bins,
smoothed over a fifth of a second, over an 8K or 16K window. A link read off it
lagged, softened and moved with sound outside its band (a kick link fell when
the vocals rose).

**The lyrics' beat engine listens as the links do.** `rememberBassPulse` reads
the energy of 40–110 Hz from the links' analysis (`linkPower`,
`LinkBandAnalysis.bandDb`), never the display spectrum, and finds the kick with
the links' detector (`BandRange`); the Studio's attack, release and bounce come
after it. On the display spectrum it moved with the mids, lagged, stuck after
every pause, and ran the display's big FFT for one band.

**A link uses the band's own swing, and silence moves nothing.**
`MusicLinkFollower` (through `BandRange`, which the beat engine shares, and
`mod_route.h`, step for step) measures the band between an adaptive floor and
ceiling. Its full range is the band's own swing, between `MIN_RANGE_DB` and
`RANGE_DB`, so a loud, flat master still moves the setting the whole way. Below
the quiet limit neither moves: a pause that dragged the floor to −120 dB made
the next song read as full for a dozen seconds. After a pause both start again
just under the first sound and settle within `SETTLE_SEC`.

**A rate is a target only when it adds to a phase, never when it multiplies
the clock.** The 3D letter wave has a clock of its own,
`rememberLetterWaveSeconds`, which each frame moves on by the frame's length
times the wave speed (linked or not) and wraps at 20π, a whole turn of every
term the letters use. As the app clock times the speed, every slider step threw
the letters to a new pose. It is one clock for the app, so every line rides the
same wave; it stops with "Disable animations", and unlike the glass it runs
under the CRT over the whole app (see the CRT paragraph under glass).

The knobs are the same rule in native code: the engine keeps each linked
knob's own value (`Route::base`) and saves *that*, so a mix saved mid-song
holds what the listener set. A knob turned while linked sets its own value and
leaves the sound to the link.

**Settings › Appearance links the CRT effect as the Studio does.** The tab sits
in `StudioMusicLinkScope`, which hands it the Studio's own link host, sheet,
editor and undo on `LyricsFxStudioViewModel`, so there is never a second copy
of a link. The curve and tilt link in both places (taps follow them; see the
CRT paragraph below); the zoom stays unlinked.

**The Music links page keeps presets of its links.** A presets card under the
master switch: a `GlassChoiceChip` per saved set, and three equal glass pills,
Save, Import and Export.

- A tapped chip replaces every visual link on the page in one write
  (`MusicLinksRepository.replaceAll`), closing an open editor first, with an
  Undo bar for the set it replaced.
- A preset is the page's visual links with each one's pause, never the mixer's
  knob links, which name a mix's own effect slots and travel with mixer
  presets.
- The set in use is marked by its links, in any order
  (`MusicLinkPresets.matches`), and only it can be deleted.
- Sets live in one file on the phone (`MusicLinkPresetStore`, like the CRT
  presets) and do not sync.
- An exported file is `tryptify-music-links` version 1, cleaned by
  `VisualLinkCodec.sanitize` on the way in: a newer one opens as far as this
  build understands it, and one left with no links is refused rather than
  clearing the page (`MusicLinkPresetsTest`).
- The name prompt is an opaque dialog (see Glass).
- Every pill label on this page is one line that shrinks, then ends in an
  ellipsis (`PillLabel`); a plain `maxLines = 1` showed only the first line of
  "Resume the link".

The link sheet and the editor are in-window glass, siblings of their screen's
haze source, never a dialog or a `ModalBottomSheet` (see Glass). The live reach
and position on a slider or knob are drawn in the draw phase from
`MusicLinkHost.liveValue`; they recompose nothing.

The editor takes nearly the whole window, from under the status bar to just
over the system bar, with `HideAppChrome` putting the tab bar and the mini
player away: any smaller, it had room only for its title and first row. The
meter in its band picture is what shows the link moving.

Appearance's cover glow links in the same scope: its radius and brightness
(`IntSettingSlider` with a `linkKey`). The glow is drawn in cover-art view, so
the player runs its two links there (`VisualLinkTargets.COVER_KEYS`) while the
rest of `lyrics.` wait for the lyrics. Colour transition is not linked: it is
an animation's length, read in composition.

Every Studio tab links, not only Lyrics. A key's prefix is the part of the app
that draws it (`LinkArea`): `lyrics.`, `player.` (the play disc, chevrons and
dock), `panels.` (the mini player, tab bar and every pane), `tv.` (the CRT
effect) and `visualizer.` (the ambient visualizer). Three drivers run them,
each where its renderer lives:

- The app's own, in `MainActivity`: `panels.` and `tv.`, on every screen. It
  reads `MusicLinksRepository.previewVisualLinks`, so the link open in an
  editor runs there too and the CRT moves while it is shaped.
- The player's, in `MainPlayerRoute`: `player.`, `lyrics.` while the lyrics
  show, `visualizer.` while the ambient visualizer is the background. Its
  `parent` is the app's driver, so `LocalVisualLinks` there has both.
- The Studio's, over the whole screen: every saved link plus the draft, for
  its previews.

Which glass a renderer is drawing is `LocalGlassArea` (PLAYER inside the player
route and the Player tab's preview, PANELS everywhere else).

- Glass reads its live values in its layer and draw blocks from
  `rememberLinkedGlass(base)` (`.value`), never from `links.glass(base, area)`
  itself: that is new on every frame while anything is linked, so every pane
  rebuilt its effect for glass that had not moved (30 to 40 a frame, the player
  at 64 frames a second). The remembered state changes only when the glass
  does, by its equality policy (`LinkedGlassTest`).
- The haze frost goes through `Modifier.glassFrost`, whose effect reads the
  linked glass while it draws (`GlassFrostStyle.glass` is the state; below
  Android 12 Haze's `HazeBlurStyle` block reads it). Never build the frost's
  blur or tint from the glass settings in composition: the blur would ignore
  its link.

The CRT effect draws `appLive.tv(tuning)`, and touches are bent through that
same live shape, so the curve and tilt can be linked. **A gesture keeps the
tube it started on** (`gestureTube` in `MainActivity.dispatchTouchEvent`), from
the first finger down to the last up: bent through each frame's shape, a held
finger would drift with the beat and a tap could become a scroll. The lyrics'
own curve steps aside by the tube as set (`LocalAppTube` is `appTvNow`), so a
linked curve does not switch it on and off with every beat. The ambient
visualizer's render thread is handed its live opacity and black point
(`updateLive`), NaN meaning "as saved", since a GL thread cannot read Compose
state.

What a link may not move, and why, is the list in `VisualLinkTarget`'s doc.
`VisualLinkTargetsTest` holds every target to a ♪ in the Studio's source and
every ♪ to a target, and checks each one moves its own setting and no other.

### Titles over descriptions

**A title is SemiBold and its description Regular, two weights apart.** Titles
(`titleLarge`, `titleMedium`, `titleSmall`) and the row title (`bodyLarge`) are
SemiBold; descriptions (`bodyMedium`, `bodySmall`) are Regular. At one weight a
row's name and the line under it read as one; Medium over Light read too thin.
`titleLarge`, `titleMedium` and the row title are 17, 15 and 15 sp but keep the
line heights they had at 18, 16 and 16, so no row changes height. It all lives
in one table, `TypeDefaults` (`domain/model/TypographySettings.kt`), which
`buildTypography` reads.

**A title over a description takes its style's weight; it does not force
one.** So the typography table reaches it (the link editor, the Theme Store,
sheets, headers). Text that is not a title keeps its own weight: numbers and
readouts (Stats, the EQ's values), labels and buttons, Car Mode, Trypt Mania.
Plain text drawn in `bodyLarge` (the lyrics' plain view, the search field, "no
lyrics") pins Regular, since that style is the row title.

**The typography table** (Settings › Fonts, under the fonts): Material's
fifteen styles, each with its own font, weight (Thin to Black), size, letter
spacing and letter width, stored as `TypographySettings` and applied in
`buildTypography` over `TypeDefaults`. A style left alone follows the main
font, the defaults and the page's Width. The text-size setting scales the
table's sizes too, and a bigger size takes a taller line in proportion. Every
font loads at all nine weights (`loadAppFontFamily`), so a variable font draws
each one.

**Width is drawn by the font where it can, squeezed where it cannot.** The
page's Width (70% condensed to 130% wide, in steps of 5) and a style's own
width go through `loadWidthFont`. A font with a `wdth` axis (Bricolage, IBM
Plex Sans, Instrument Sans, any import whose every cut has one) is declared at
that width; what its axis cannot reach, and every font without one, is a
`TextGeometricTransform` squeeze. Compose measures the squeezed text, so
touches and layout follow it.

**The Fonts page is condensed** (the owner's choice). The font being tried is
one row with its Use button; the text panel holds the size steps as one
segmented line and the Width slider; the fonts are a grid (below), where a hold
on an imported one deletes it; the table edits every style in its own row, a
weight menu and size and width steppers, with the font and letter spacing in a
menu on the style's name. No row opens: a change is made where it shows.

**The fonts are a grid in two sections, not a flow of chips.** Chips sized by
their own faces zig-zagged: a wide font took a whole line, a small one shrank
to a sliver.

- Built in first (Inter, the default, then A to Z), then Your fonts (imports
  and Google Fonts downloads, A to Z, with the hold-to-delete hint), then
  Import and Google Fonts side by side.
- Two equal columns; every tile one height (44 dp) and every name one size at
  one weight, in its own letters, cut with an ellipsis. The check for the font
  in use is in the theme's font.
- A copy of a built-in font among Your fonts stays listed (the owner's choice).
  Google Fonts treats a family that ships with the app as already in the
  library (`builtInKeyFor`) and only previews it, so it adds no more copies.

**The Fonts page reads its fonts off the main thread, once.** Each chip is
drawn in its own font at the one weight it shows (`loadSampleFontFamily`), the
preview in the whole family, all read and preloaded on the IO dispatcher; until
then the chip is in the theme's font. What it reads is kept while the page is
open, and an imported font's family comes from its files as read once each
(`FontFamilies.cutOf`, by path, size and date). Reading files in the frame that
drew each chip froze the app with a long list of fonts.

**The lyrics' font picker draws each font in itself, by the same rule**
(Visual Studio › Lyrics › Font, `FontPicker` in `LyricsFxStudioScreen`). Each
name in the open list, and the chosen one's in the line that opens it, is in
that family's upright cut nearest Regular, read and preloaded on the IO
dispatcher (`rememberFamilySample`) only while the list is open, and kept while
the page is. The cut comes from the family the list already holds, never
`loadSampleFontFamily`, which would read the whole folder again. Every row is
one height (44 dp), so the list does not move as fonts arrive.

**Google Fonts is a browser like the headphone list** (`GoogleFontsScreen`,
from "+ Google Fonts" beside "+ Import"). Keep it matching
`HeadphoneSelectScreen`, not the Fonts page's chips: two thousand families as
chips is the frozen page above again. It is a full-screen dialog: a header with
the count, Refresh and Close; the category chips (`GlassChoiceChip`, All
first); a permanent `SearchOverlay` whose height goes to the list as content
padding, with the headphone list's forgiving search (`HeadphoneSearch`); the
families A to Z under sticky letters, with the A–Z sidebar.

- The list comes from google-webfonts-helper (`GoogleFontsCatalog`), saved for
  a week and shown offline from the saved copy.
- A tap downloads the family whole, every weight and slope, with every
  character set it has (asked for Latin alone, the file is cut down to Latin),
  from fonts.gstatic.com only, and hands the files to `FontLibrary.import`, so
  every check an import gets still runs.
- **The browser stays open after a pick** (the owner's call): the row turns "In
  library" and more can be picked; the last one waits in the page's preview
  row, with its Use button, when the browser closes. Getting a font never
  changes the app's font.
- A family already in the library is only previewed. It is known by the family
  its files name (`importedFamily`), not only its listed name, which carries
  the style when its one cut is not Regular ("Buda Light" for Buda): such a row
  never turned "In library".

**Each row is drawn in its own font, from a preview of its name alone.**
Google's stylesheet service (`fonts.googleapis.com/css2?family=…&text=…`) cuts
the family down to the letters of its name: about 6 KB of TrueType from
fonts.gstatic.com, where the whole family is hundreds of KB.

- A row asks for its own when on screen (`rememberGooglePreview`), off the main
  thread and preloaded there, at most six at once
  (`GoogleFontsRepository.PREVIEW_LANES`); scrolled away, it cancels its fetch.
- Previews are kept in `cacheDir/google_fonts/previews` (about 12 MB for all);
  the browser keeps the 200 most lately shown read (`recentPreviews`).
- A preview Google refuses for good (`GoogleFontsCatalog.isLastingRefusal`), or
  whose file Android cannot draw, is not asked for again until Refresh or a
  restart. One that could not be reached (no network, a timeout, a busy server)
  is asked for again the next time its row is shown, or a browser opened
  offline would stay in the theme's font.
- The name sits in a box of fixed height, so a row keeps its place when its
  font arrives, at Regular, the one weight a preview has. Until then, and with
  no preview, the row is in the theme's font.
- `GoogleFontsCatalogTest` holds the parsing, the preview URL and the host
  rule.

### Text on glass

**Text on glass follows the glass, not the theme** (`GlassInkScope`). Every pane
of the shared material (`GlassPanel`, `PressableGlass` and so `GlassPill`) and
the mini player and tab bar work out how the glass looks as one colour: the
frost over what is behind it (`LocalGlassGround`, the page unless a screen says
otherwise; the galaxy says deep space), and the slab's tint over that. Dark
glass gets light ink and light glass dark ink, with the accent moved only as
far as it must to read (3:1). The theme's own ink is wrong on dark glass in a
light theme, and the other way round. Nested glass tints its slab with the
parent's original accent (`LocalGlassAccent`), not the readable one, so a chip
on a sheet stays the sheet's material. `GlassInkTest` sweeps grounds, tints and
opacities and asserts AA for the text everywhere.

**The player says what its glass stands over** (`LocalGlassGround` provides
`playerGlassGround`). The player paints its own dark background in every theme,
so its panes (the Speed panel, the audio tools, the preset browser) work their
ink out against that, never the theme's page: in a light theme that gave dark
text on dark red. `PlayerGlassGroundTest` sweeps covers from white to black. A
switch on glass takes its "off" colours from the ink too (`glassSwitchColors`):
Material's own, from the theme's surface, were a white pill on dark glass.

**A selected chip's rim is `matchParentSize`, never `fillMaxSize`.** Filling
makes the chip as wide as the room offered: invisible in a scrolling row, but
in a plain `Row` or a `FlowRow` it swallowed the line and squeezed its label to
a letter a line.

### Home-screen widget

**Flat glass, no gradients** (`widget/NowPlayingWidget.kt`). One see-through
pane that the wallpaper shows through, as ColorOS draws its own, with a 1dp
edge. On it: the sharp cover, the text, the previous/next glyphs, a play disc
and a progress line on a faint track. Do not bring back the blurred cover, a
sheen or any gradient: tried on a ColorOS 17 phone and rejected as ugly.

**The look is the listener's**, under Settings › Appearance › Home screen
widget (`WidgetSettingsScreen`): glass Light, Dark or Album colour (the cover's
*average* colour, flat), opacity 0–85% (default Light at 18%), the edge, the
cover, the progress line, a Solid or Glass play disc, and the text: Auto, White
or Dark. Every option stays one flat colour at an opacity. The average is taken
over a 16×16 copy of the whole cover (`averageColor`): a filtered scale
straight to 1×1 read only its middle pixels. The style has its own DataStore
(`WidgetStyleStore`, `widget_style`), not synced: it is about this phone's home
screen.

**The text colour follows the glass over the wallpaper** (`resolveWidgetLook`,
Text: Auto). The pane is judged over the wallpaper's main colour, which Android
gives any app without a permission (`wallpaperGround`, `getWallpaperColors`),
and over the fixed dim `GROUND` only when it cannot say: always judged over
that, a light wallpaper got white text on light glass. Past luminance 0.2,
where white and near-black read equally, the ink turns dark, and the solid disc
with it.

- Text: White and Dark override it, for a wallpaper whose main colour is not
  what sits behind the widget.
- `WidgetStyleTest` sweeps every glass, cover, opacity and a range of
  wallpapers for 4:1.
- The widget and the Settings preview both draw from `resolveWidgetLook`, and
  the preview stands on the wallpaper's colours and shows the widget's own song
  (`NowPlayingSnapshotStore`), so it cannot drift.
- Settings reads those colours off the main thread (a binder call) and shows
  nothing until it has them and the saved style, so stand-in colours never
  flash.

**A widget's tint drops its alpha. Translucency is a background colour.**
Glance's `ColorFilter.tint` becomes `ImageView.setColorFilter` (SRC_ATOP),
which keeps the drawable's own alpha and only mixes the colour in. Never tint
anything with a translucent colour: a pane tinted "dark at 22%" came out solid
light grey, and the glass play disc solid white. So:

- The pane and the clear play disc are `background(ColorProvider(...))` with a
  corner clip (round from Android 12, square below).
- The solid disc is a tinted shape (`widget_glass_disc`, opaque, round
  everywhere).
- The edge keeps its 0.35 alpha in the drawable (`widget_glass_edge`) and takes
  only its colour from the tint.

The style is collected in the widget's composition, not read once, so a change
in Settings redraws a widget whose session is still open.

**Three picker entries, one widget.** `NowPlayingSmallWidgetReceiver` (2x2),
`NowPlayingWidgetReceiver` (5x2: the full width of ColorOS's five-column grid;
the original class name, so widgets already placed stay) and
`NowPlayingLargeWidgetReceiver` (4x4) all host `NowPlayingWidget`, each with its
own `now_playing_widget_*_info` and picker preview
(`layout/widget_glass_preview*`, the default look). Every entry resizes. The
widget is laid out at its **exact** size (`SizeMode.Exact`), and `pickLayout`
(`WidgetSizing.kt`) picks what fits: 2x1 compact, 4x1 bar, 2x2 square, 4x2 and
wider medium, 4x4 large, with the cover grown into the room there is
(`mediumCover`, `barCover`, `largeCover`). Never go back to fixed
`SizeMode.Responsive` buckets: the medium one asked for 140dp, ColorOS reports
a 5x2 a little shorter, and it fell back to the bar in a tall empty pane.
`WidgetSizingTest` holds the ColorOS sizes and checks the medium layout fits
wherever it is picked.

**The corner is the launcher's** (`widget_glass_radius`, the system's
`system_app_widget_background_radius` from Android 12) and the root carries
`appWidgetBackground`, so on ColorOS, One UI and Pixel it rounds like the
widgets beside it.

**Speed & pitch** is a separate 4×3 launcher entry. Both columns control
the same playback speed.

- Use the player's PitchRatio.step and nearestSemitone for semitone speed, even
  before BPM detection. At 160 BPM, +1 gives 169.5 BPM.
- Pitch correction determines whether the key follows the tempo. Leave the
  independent transposition effect alone, including on reset.
- A known source tempo gives whole-BPM steps. While it is unknown, show the
  multiplier and adjust it by 0.01.
- The detector and actual playback rate come from the running service. A redraw
  never connects a controller.
- Preserve the glass, wallpaper contrast and edge rules above. Load album
  colour outside the command lock. The last widget removal releases both
  observers and artwork.

### Search bars

Every search bar in the app is `SearchOverlay` + `GlassSearchBar`. There is one
behaviour and it is not negotiable:

- The bar **floats over** the content. It is never a row in the screen's Column:
  inline, it pushes the list down to clip at a hard line short of the glass.
- Opening it **hides nothing**. The bar's measured height is handed to the
  content, which passes it to the scrolling container as **`contentPadding`**,
  not padding on the container, and not a Spacer: nothing is covered at rest,
  and rows slide up behind the glass on scroll.
- The height is measured **on the bar itself**, not the `AnimatedVisibility`
  around it, whose animated height climbs from zero with the inset chasing it.
- Fixed chrome the bar must never cover: Settings' tab rail sits *above* the bar
  (it says which of eleven tabs you are on, and a search may move you between
  them). Discover's genre rail lives on the page, not inside the bar's pane: a
  pane four rows deep covers the feed it filters. Discover's bar is the field
  alone, one row like every other; the map and "no match" live in the genre row
  under it.
- In Discover's Ask and Explore fields, accent only whole genre names and
  aliases within the typed query. Preserve spelling, selection, IME composition
  and cursor offsets. Other glass fields keep their usual text styling.
- Library › Local and My server are pages of their own under the Library chips.
  As on the Search tab, the open bar takes the header row's place (its own
  button closes it) and the list gets the inset as content padding (`topInset`
  on `SongList`, `AlbumGrid` and `ArtistList`), never `padding(top = …)` on the
  Column, which clipped the list under a strip. Local lists every song until
  something is typed; My server keeps the section that was open. Local's
  selection bar is fixed chrome inside the overlay, so while it shows it is
  moved below the glass and the list takes no inset.
- The Search tab's history (an empty query) takes the inset as content padding
  too (`SearchHistoryContent(topInset)`). The debug log's filter and the HRTF
  database's filter are permanent `SearchOverlay`s, not inline fields, with the
  log's level chips and the database's status line in `barContent`.
- Settings' form runs full height under the bar, with the inset going to each
  tab's own `LazyColumn` via `LocalSettingsSearchInset`. Pushing the form down
  leaves an empty strip behind the glass, and glass with nothing behind it
  paints its own base colour: the rectangle.
### Press feedback

Clickable glass swells under the finger: the shader's dome, following the press
position, not a flat scale (`GlassPress` / `Modifier.glassSqueeze` /
`PressableGlass`). For a pane that *is* a button the dome's radius is a fraction
of its longest side; the shader's default (a sixth of the width) is for picking
one icon out of a row, like the transport and dock. List rows keep the quieter
scale squeeze: a full dome on a wide text row reads heavy.

**Every button in the player's sheet is `PressableGlass`**: the four status
cards and the Visualizer and Waveform buttons under them, one material and one
corner (a frosted tint reads as dark tiles beside real glass). Their "on" is the
accent and a ring, not a stronger tint, which glass does not have.

**The sheet's switch rows end with ReplayGain.** Compressor, Inflator and
Crossfeed come first, each a `ToggleRow` whose long-press opens its page.
ReplayGain's on is the smart mode, and its long-press opens Settings › Audio
(`SETTINGS_TAB_AUDIO`, derived from the tab list, never a number) for its other
modes and target. It is one value, shared with Settings › Audio and Trypt
Mania's Audio tab.

**A press's swell is animated into `GlassPress.amount` by the animation
itself** (`animate { press.amount = value }`). Never copy it across in a
`SideEffect`: that runs only on recomposition, which the animation does not
cause, so every pill stays half pressed.

**A dome is released by its own spring, wherever two presses share a slab.**
The mini player's slab has one dome for its two controls (`bulgeAmt`) and the
bar (`barPress`). `controlLive` picks by the amounts: a control keeps the slab
until its spring is at rest. Never pick a press's value by whether it is held
(`anyPressed`): the dome vanishes in one frame as the finger lifts.

**Every glass button and pill is the panel recipe, never a faint slab.**
`PressableGlass`, `GlassPill` and `GlassChoiceChip` draw through
`GlassMaterial`, as `GlassPanel` does: the live lens or the haze frost, then a
**solid** slab with `lensCorner` (`Dp.Infinity` for a pill or a disc). A slab at
a tenth of the tint looks like the low-performance fallback. The material is the
Studio's UI panels settings (`LocalMiniPlayerGlass`); only the player's own
controls, like the status grid, pass `LocalPlayerGlass`. Use no stock Material
`FilterChip` or `AssistChip`: a row of choices is `GlassChoiceChip`.

**A pill frosts `LocalGlassBackdrop`, which a page provides only for a source
its pills are siblings of.** Discover provides its page backdrop. With none, the
pill is shader glass without a frost, which is not a broken blur.

**A screen borrows the mini player through a stable handle**
(`TakeOverMiniPlayer`, `MiniPlayerSlot`). The nav host reads only `slot.handle`;
the bar reads `handle.takeover`. A takeover is new on every composition, so a
nav host that read it would recompose forever. Swipe to discover uses it: while
the deck is up, the bar shows ✕, undo and ♥ punched into its glass, at the same
height, and a swipe along the bar skips or keeps.

**Settings has one home per setting.** A second copy is two switches that can
disagree.

- Font size (the five steps and Use system font size) is on the Fonts page,
  beside Width; Appearance keeps only the Font Library row that leads there.
- There is no Now Playing group: a tap on the player's artwork changes the view
  mode, the player's tint is Appearance › Dynamic Colors, and the blurred album
  background is always on. The two removed switches read as on whatever was
  stored, so nobody is stuck with one off.

**The music folders are one list shown in two places, never two lists.**
Settings › Library › Music folders and Library › Local's Folders both use
`PreferencesManager.userFolderRoots`, add through
`ScanCoordinator.addFolderAndScan` and remove through `excludeFolder` behind
`ExcludeFolderDialog`. An empty list scans the whole phone, and the row says so.

**StepMania packs join the library through that same list, and are each one
song.**

- Music folders › Add StepMania packs adds the linked packs' folders
  (`GlyphPackLibrary.linkedFolders`) to the user's folder roots, never to a list
  of its own, and adds none to a whole-phone library, which holds them already.
- The scanner puts the chart's title, artist and picture over the file's tags
  (often an untagged OGG). The pack is the album, and its one artist or "Various
  Artists" the album artist, so a pack is one album
  (`GlyphPackLibrary.libraryTags`, `MediaScanner.withPackTags`). A row read
  before its pack was linked is read again (`needsPackRetag`).
- Trypt Mania drops a library song whose file is a pack song's music
  (`GlyphSongRepository.songs`), so it is listed once, with its chart, and
  "Chart every song without one" never sends it to the paid chart server. "Play
  in Trypt Mania" finds it by the file (`findRequested` reads a linked song's
  document as its path).
- Trypt Mania's own pack folder (`<chosen folder>/Tryptify`) is left out of
  every scan, without touching the user's exclusions: it holds a copy of each
  charted song's music, which would list the song twice.
- Copied (ZIP) packs live in the app's own storage and are not in the library.

**New playlist's File tab imports two formats, CSV and M3U**
(`CreatePlaylistDialog`, `IMPORT_FORMATS`; the other chips say they are not
supported):

- **A CSV is matched against the streaming catalogues**.
- **An M3U (`.m3u`, `.m3u8`) is matched against the music on the device**
  (`M3uPlaylistImporter`, `M3uLocalMatcher`): by path, then the end of the path,
  then `#EXTINF` artist and title. Songs not on the device are left out and
  counted in the toast; a stream's address is never matched. Where two files fit
  equally the song is left out, not guessed.
- **Its picker offers every file** (`*/*`): an `.m3u` has no one type across
  file managers, and some grey it out under a filter.
- **Changing the format forgets the picked file**, so a CSV is never read as
  an M3U. An M3U needs no name typed: blank takes the file's `#PLAYLIST` name,
  else the file's own.
- Strict album matching and the Spotify / YouTube Music chips do nothing for an
  M3U: they are about catalogue matching.

`M3uTest` and `M3uLocalMatcherTest` hold the reading and the matching.

**A playlist exports as an M3U from its ⋮ menu** (`PlaylistScreen`,
`M3uPlaylistExporter`; the listener's own playlists).

- **Which songs are files is worked out before the picker opens.** A file the
  picker has made cannot be un-made reliably. A playlist with no files
  says so and shows no picker.
- **A song is listed when another app can open its file**: the file the app
  would play (`LocalTrackLocator`), in shared storage (`isSharedFile`). Streamed
  songs, downloads in `Android/data` and `content://` addresses are left out;
  the toast gives the count ("12/15 tracks") and says what was left out.
- **The file is `.m3u`, created as `audio/x-mpegurl`**, in UTF-8 without a
  byte-order mark. With another extension the system's picker adds `.m3u` after
  it; some players read a mark as part of the first line.
- **Its icon is the mixer's export mark**, not Download, which here means
  fetching the songs.

`M3uTest` holds what is written (and that it reads back the same), and
`M3uPlaylistExporterTest` which paths are listed and how the file is named.

**Playlist Import in Settings is the link import.** The link is looked up as it
is pasted (`rememberSpotifyLinkPreview`, `LinkPreviewCard`, as in Library ›
Playlists › New playlist), and Import Playlist reads the public playlist (its
first 100 songs). There is no Spotify account, and nothing here waits for one.

**An imported font is a family, not a file.** Files that name the same family
(`FontFamilies`: the typographic family, else the legacy one without its weight
word) are one entry, "Imported · 3 styles", deleted together. A chosen font is
stored as one file's path, and loading it brings the whole family, each file at
its own weight and slope (`loadAppFontFamily`; the lyrics' font through
`loadImportedFontFamily`). A family of one file is declared at every weight.
`FontFamiliesTest` runs it on the app's own Inter, which is five files.

### Pages and the tab bar

**The app has ONE pager over one flat list of pages** — Home, Discover, World
radio and the Library sections — held in `APP_PAGES` (`ui/navigation/AppPages.kt`)
and ordered by the `page_order` preference, plus Search, which is always there.
Do not reintroduce a second, nested pager, and do not pin any page to an index:
with `local` pinned to page 0, moving it in Settings did nothing.

**The nav bar and the Library switcher both drive that one pager.** (Users see
"nav bar"; the code and this file say tab bar.) The bar is Home · two chosen
pages · Library in a glass pill, with Search as a round button beside it
(`GlassTabBar`, `AppTabs.kt`). Library is one tab over every Library section;
the page's chip row (`LibrarySectionSwitcher`) moves the same pager and is not
one of its own. A tab tapped from a pushed screen pops back to `home` first,
because the pager is only drawn there.

**The bar is the mini player's material, built the mini player's way.** It is a
sibling of the haze source, never inside it. Its slab is solid with the glyphs
punched out, as in the player's action dock, and only drawn when
`rememberLiquidGlassAvailable()` says so: without the shader it is an opaque
block with holes. Its titles are plain text, not punched: the bevel needs about
3dp of stroke (hence the chunky glyphs), and an 11sp title's are thinner.

**Without liquid glass, the bar is Material 3's.** When the panels' glass cannot
run ("Remove liquid glass", the UI panels tab's glass off, or a phone before
Android 13), `flatChrome` is `!rememberLiquidGlassAvailable(miniPlayerGlass)`
and the app shows `FlatTabChrome`: a `NavigationBar` with every tab, Search
included, and the mini player docked flat above it. It stands on the system
bar's inset itself, so `chromeHeight` has its own value for it
(`FLAT_NAV_BAR_HEIGHT`), and it does not fold. Do not show the floating pill
without its glass: it is a shape with nothing under it.

**Scrolling down folds the mini player into the bar; scrolling up unfolds it.**
Nested scroll at the nav host drives it, so every list does without knowing.
Lists pad by the bar's *expanded* height even while it is folded: a padding that
followed the fold would jolt the list mid-scroll.

**The two middle buttons are the listener's choice**, from `NAV_BAR_CHOICES`:
Discover, World radio and the Library sections, the first two by default
(`nav_bar_slots`, synced). Read them through `sanitizeNavBarSlots`, never raw:
it guarantees two different pages the bar can hold, whatever storage or sync
gave. A pinned Library section lights its own button, not Library's, and Library
skips it, so two buttons never open the same page. A hidden page loses its
button but keeps its slot.

**"Hide mini player when the nav bar shows" makes the two take turns.** The open
bar is the tabs alone; the folded bar is unchanged (the current tab's bubble,
the mini player, Search). Both are one row, so the height lists pad by drops the
mini player's row. A short page cannot scroll to reach the player, so a tap on
the tab you are already on folds the bar. Do not make that tap switch or reload
the page instead, and do not start pages folded: tab switching would become two
taps.

**At a listening party the chrome grows a way back to it.** While
`PartyController.active`, a round button with the party's glyph
(`AppTab.PARTY`, a one-tab `GlassTabBar`, 64 dp, Search's glass exactly) stands
over Search, and the stacked mini player gives up that width to share its row.
Folded, it sits between the mini player and Search; taking turns, it joins the
open bar's row before Search; on the flat chrome it is a tonal icon button
beside the flat mini player. Its tap opens the party screen, where its glyph is
lit; it is never a page of the pager. Once the party is over or left, the chrome
is as before. Never a second mini player, and never a button drawn in another
glass.

**The bar is on every screen but four**: the player, the mixer, Oxford and car
mode, whose own controls run to the bottom edge (`chromeHiddenRoutes`; the
download pill follows the same list). A screen that needs the window for part of
its life uses `HideAppChrome` instead of joining the list: either galaxy in full
screen, the music link editor while open, and Trypt Mania only while a chart is
being played, practised or edited in the map editor. Its song list, panels and
results are menus and keep the bar. Under `HideAppChrome` the nav host runs the
screen full-bleed, so it pads the system bar itself; stopped above it, the black
playfield had a strip of theme background under it.

**Trypt Mania never has the mini player**, on its menus, song list and results
alike: it keeps the tab bar only. `miniPlayerHiddenRoutes` is checked by route
in the nav host, as well as `HideMiniPlayer` in GlyphRoute: the route is known
before the screen composes, so the bar cannot show for a frame or after a run.

**Bottom padding comes from `LocalBottomChromeInset`, never a number.** A flat
80dp falls short of the system bar plus the mini player. The inset is measured from
where the reading screen ends: pager pages and full-bleed routes run under the
system bar, so theirs includes it; pushed screens stop above it, so theirs does
not. Use `bottomChromePadding` for a list's last row. A screen that also pads the
navigation bar itself must consume those insets first, as the genre map's panel
does, or the bar is counted twice.

**Every page's top bar is a way into Settings**, Search's included. That the tab
bar always reaches Home does not excuse a page without the button.

**Home is never hidden, and the Library keeps at least one section.** Settings
disables those eyes, the view model refuses the write, and `visiblePages()`
restores them regardless. The third layer is not redundant: a hidden set can
arrive by sync from another device. Hiding Discover or Radio removes its tab,
nothing more.

**The back swipe fades a page, as Back does; it never shrinks it.** The nav host
sets `predictivePopEnterTransition` and `predictivePopExitTransition` to the
fades of `popEnter` and `popExit`. Leave both set whenever its transitions
change: Navigation 2.10's default exit scales the page to 70 % over an empty
background, since the pager is drawn only once the swipe lands.

**A slider calls its latest callbacks, and a page's draft is a value.** Break
either and moving one slider saves the others back to where the page opened
(`Spectrogram3DSlidersTest`).

- Every slider is `ui/components`' `Slider` (or `ValueSlider`), never Material's
  directly (`SlidersUseLatestCallbacksTest`): Material 3 1.5 keeps the first
  composition's callbacks for a tap on the track.
- A settings page that holds a draft between drag and save writes and reads it
  through lambda values (`val drag: (S) -> Unit = { … }`), never local `fun`s:
  a callback is reused while its captures look the same, and a local function's
  captures are not counted.

**The bottom bar's fold is two fades in turn, never a crossfade.** The row going
fades out in the first two fifths of the fold, then the row coming fades in
(`TabChrome`'s `AnimatedContent`). A crossfade leaves the full-width slab and
its shadow at half opacity: a grey slab across the screen with every scroll.

### Discover mixes

For you starts with up to four recently played tracks from local history, a
request field and a compact playable mix, which expands for its queue, modes and
individual controls. Keep mood, sort, deck, galaxy, radio and history in
Explore. Keep Settings reachable and preview warnings visible.

Ask and Explore use the same genre suggestions. A genre opens an inline results
page with a single floating glass search bar, showing only that genre. Keep the
For you feed and its scroll position for Back. Search TIDAL, Qobuz and Deezer
concurrently without a provider switch. Show each batch as it arrives, keep the
first playable copy of a recording, and append later matches without moving
existing rows.

Playing a row uses its current list. Queue appends the completed list once. Save
is a separate library write. Back keeps the response available. Editing or
clearing the field cancels the previous request. Never fill a sparse genre shelf
with tracks from a neighbouring genre. Never claim measured BPM from a genre
range.

Fresh finds excludes saved songs and plays in the local profile. On repeat
requires a saved song or a play. A short list stays short. Hiding a song applies
the deck's 30-day skip to mixes and new decks and offers Undo; it leaves library
favorites and the current playback queue untouched.

### List rows

**The selection bar has "Select all"** (`TrackSelectionBar(onSelectAll)`), over
the whole list its actions read: a playlist, an album, an artist, Favorites,
Downloads, a folder, search results, a Discover shelf, a genre chart, the local
detail pages (`UnifiedTrackSelectionBar` uses its `order`). It hides once
everything is selected, and on a paged list (Local's Songs), which has no "all"
on hand.

**A Downloads row's cover is something the image can open** (`downloadCover`,
`mergeDownloads`). The row takes the cover the local library read from the same
file when there is one (it needs no network), else the record's cover through
`buildCoverUrl`. TIDAL's recorded cover is an id, not an address, so given
straight to `CoverImage` it shows the music note: anything that shows a
`DownloadedTrackEntity.albumCover` asks `buildCoverUrl` first.
`DownloadsListOrderTest` holds it.

**Every list row is Material 3, in both looks.** Song rows (`TrackItem`, the
library's `SongRow`, search results), the Library's category tiles, folders,
album and artist cards stand on `materialSurface`, never glass: a list is the
heaviest thing to scroll, and the shader is for chrome. See Glass.

**Every list row is one shared height**, `MonoDimens.listRowHeight`, applied
with `Modifier.height(...)` in place of vertical padding: songs, artists, genres,
folders, `TrackItem`, search results, the folder browser and the genre detail
list. Sized to their content, neighbours differ by up to a whole line (a wrapped
subtitle, a linkable artist's `linkHitBoxV` inset, artwork taller than the text).

The height is **derived from the typography, not a dp constant**: the app's
text-size setting (0.85x..1.5x) multiplies with the system font scale, and 64dp,
right at 1.0x, clips the subtitle above it. `ListRowHeightTest` checks every row
shape at both scales; a raised line height in `Type.kt` or a taller row surfaces
there.

**A song's cover is its own, its album's in its own folder, or none.** Albums
are grouped by tags across every folder, so a coverless song takes another
song's cover only from the same album and folder, and never inside a catch-all
album ("Various Artists", "Unknown Album", "Singles"; `AlbumArtShare`), or it
gets an unrelated file's picture. With no rightful cover it shows the note.

**"Find album art" asks, and takes only the same song.** It is in a song's ⋮
menu for a file on the phone, and on a folder's selection bar.

- `AlbumArtFinder` searches TIDAL, then Qobuz, then Deezer, passing over one not
  set up. `ArtMatch` takes only the same title and artist within 5 s, or, for an
  artist tag that names nobody, the same title within 3 s; none is better than a
  guess.
- The cover goes in the app's artwork store (`ArtworkStore.putFound`), never
  into the music file. The scanner reads it after the file's own picture and
  before any sidecar, so it lasts through rescans. A song with its own embedded
  picture is left alone.

**The subtitle is capped at one line** in both `ClickableArtists` and
`TrackArtistAlbumLine`, the outer `FlowRow` too: the album segment is appended
outside `ClickableArtists`, so capping only the inner row still lets "artist •
album" wrap, and the fixed row height clips a second line.

**Holding a song row plays it for 25 s, and lifting the finger stops it.**
`SongPreview` (one app-wide player, separate from the main one) starts at the
song's remembered drop, else a third in. The row fills left to right behind its
text, from the accent through amber to red as time runs out
(`Modifier.songPreviewHold`, `previewFillColour`). Rows take it through
`LocalSongPreview`, given at the nav host like `LocalPlayInTryptMania`, so no
screen wires it by hand.

**A held song streams lossy.** `SongPreview` asks for `AudioQuality.HIGH` (AAC
320 on TIDAL, MP3 320 on Qobuz and Deezer), so it starts in a moment instead of
fetching a Hi-Res FLAC. A song whole in the Qobuz or Deezer cache, at any
quality, plays from disk, and a file on the phone needs no stream. The
listener's quality setting is untouched for real plays.

- **The lift is watched, never consumed.** The watcher reads every event at
  `PointerEventPass.Initial`; consuming the up would leave the row pressed and
  kill a scroll that started on it. A held row that scrolls out of the list ends
  its preview, as no lift will reach it.
- **The main player is paused by audio focus, not by a call.** The preview asks
  for `AUDIOFOCUS_GAIN_TRANSIENT`; Media3 pauses the main player and resumes it
  after. With "Play alongside other apps" the main player ignores focus and
  keeps playing under the preview.
- **The start is a `setMediaItem` position, not a clip.** With a clip, a source
  that cannot seek (a fragmented MP4 over HTTP) plays from the top. The
  front-filling Qobuz and Deezer caches start at 0:00 on purpose
  (`SongPreview.startMs`).
- **Hold no longer starts multi-select.** "Select" is in the ⋮ song menu of
  every list that has a selection. Left out on purpose: the queue (hold there
  drags), Trypt Mania's wheel (it previews by itself) and Discover's cards.

**Swiping the player's cover shows the song it goes to.** `SwipeNeighbours`
and `NeighbourCover` draw it, in `MainPlayerRoute`'s hero slot.

- The next cover rides in from the right, the previous from the left, a cover's
  width and a 24dp gap from the playing one (`NeighbourGap`; edge to edge they
  read as one picture cut in two). They brighten as the finger moves and are
  invisible at rest, or in landscape they would sit beside the art.
- They are what a skip would play: wrapped under Repeat All, this song again
  under Repeat One, none at an end without repeat (the swipe still works).
- The pair is held from the start of a swipe until its cover lands, since the
  skip moves the queue. Past the threshold the new cover slides into place and
  is held over the hero (`landing`) until the hero's own dissolves to it, then
  fades off, so the old cover never flashes back.
- A swipe to the right goes to the song before (`skipToPreviousTrack`), never to
  this song's start as the Previous button does after three seconds.

`SwipeNeighboursTest` holds the neighbours.

**A playlist is put in a new order in a mode of its own, by a handle.** Reorder
is in the ⋮ menu of the listener's own playlists (`PlaylistScreen`; off for one
song and for a catalogue's). In it the screen is only the songs: no header, sort
bar, search or ⋮ menu, Done as the one action, and Back leaves the mode before
the screen.

- **The row is `TrackItem` with `dragHandle`, and is only a handle.** Hold means
  preview and tap means play, so here the row has no tap, hold, ⋮ or links, and
  the drag is on the handle's 48dp target alone. It is the same Material row at
  the same `MonoDimens.listRowHeight`.
- **The order shown is the playlist's own, whole.** Entering clears the search
  and sets the sort back to the playlist's order: a drop in a filtered or sorted
  list would write the wrong order.
- **Every drop is saved at once** (`PlaylistViewModel.reorderTracks`), so leaving
  mid-way loses nothing. The list under the finger is a copy (`arranged`); a song
  added or removed elsewhere during a drag appears when the finger lifts.
- **The drag is the mixer FX chain's** (`FxChainDragState`): rows keyed by a Long
  (the track id, which a listener's own playlist holds once), moved within the
  copy and committed once at the end, the list scrolling near an edge.

`PlaylistDao.reorderTracks` writes positions 0, 1, 2… (`PlaylistOrder`). A new
song goes after the last position, not at the row count, which after a removal
points at a row already there. Each moved row is queued for the cloud. A device
that already has the playlist keeps its own order (the pull never overwrites
rows already there); one that gets it fresh gets the new order.
`PlaylistReorderTest` holds the arithmetic and the database.

**Every song list has multi-select.** It begins from "Select" in a song's ⋮
menu; then a tap picks or unpicks a row and the bar acts on all of them.

- The lists over `UnifiedTrack` (Local's Songs and search, My server's songs,
  search and albums, the local album, artist and genre/year pages) share
  `UnifiedTrackSelection` and `UnifiedTrackSelectionBar`, which keep the picked
  songs themselves: in the paged Songs list a picked row that scrolls away is
  dropped from the page.
- A selection belongs to its list: changing category, section or search, or
  leaving an album, ends it.
- While selecting, a row shows its tick, hides ⋮ and its queue button, and its
  artist and album links pick the row.
- Search results from the phone or the listener's server have the local ⋮ menu,
  so a selection can start there.
- Two lists start it differently. A genre chart's row has no preview and no menu,
  so holding it picks it, and the songs are found in the catalogue when the bar
  acts. An artist's unreleased cards have no menu and join a selection begun
  from a top song.
- Left out: the queue (its own selection), Trypt Mania's wheel, the listening
  party's lists (Up next, the add-song picker), the galaxy's moons and the genre
  map's chart panel.

**Upload to Tryptify Cloud is on the selection bar** wherever the picked songs
include files on the phone (the Local lists, the local album, artist and genre
pages, folders, search hits from the phone), and only those files go up. A batch
says once that it was queued and once that it is done ("Uploaded 12 songs"); a
song that fails is told at once. There is no upload to a listener's own music
server: the Subsonic API has none.

`SongPreviewTest` holds the start point, the fade and the fill's colours.

### The next list

**"Continue into the next list" (Settings › Audio › Playback, on by
default) plays the list beside the one that ended, on the screen it was
opened from.**

- An album goes on to the next in the row it was opened from: an artist's page
  (albums, then EPs and singles), the Library's liked albums, a search or a
  Discover shelf. A playlist goes on in the Library's or the music server's
  list. A phone folder goes on to the next folder with songs in the whole tree,
  top to bottom, each folder before its subfolders.
- After the last list comes radio from its last song. Previous on the first song
  goes to the last song of the list before.
- Repeat All loops the list playing and Repeat One the song; under shuffle the
  next list is shuffled too. No label in the player says any of this.
- **Every screen that opens a list records its row as it opens it**
  (`ListTrail.opened`), and every screen that plays one says which list it is
  (the `from` of `PlayerViewModel.playTrack`, `playAll`, `playUnifiedTrack` and
  the rest). A new screen of albums or playlists that skips the first plays each
  list alone, straight into radio; one that skips the second does not carry on
  at all.
- **The trail holds ids, never songs**, and only the last few rows, each to 100
  lists either side (`ListContext.MAX_EITHER_SIDE`). A list's songs load when
  playback reaches it (`ListTrackLoader`, at most 1,000). A folder's neighbour is
  looked for, never the whole tree (`FolderWalk`).
- **Finished lists stay in the queue.** Otherwise the queue sheet loses its
  history and the player's "3 / 12", which counts from the first list's first
  song, restarts at every list. Only one list is added ahead. **It stops at
  2,000 songs behind** (`QueueManager.MAX_BEHIND`), so it cannot grow for as
  long as the app runs: past that, adding drops the oldest, whole lists where it
  knows where they start, down to about 1,500, and the count starts from there.
- **A list that will not load is not the end.** Offline or with a server down,
  the lists are kept, and the last song's end, or Next, looks again (waiting at
  most 15 seconds, one wait at a time); a list that fails three times running is
  passed over (`ListSearch.MAX_TRIES`). Only a list that really is empty, or the
  end of the row, starts radio. A saved queue cut short at its end plays the rest
  of its last list first (`ListContext.tailCut`).
- **Shuffle leaves the lists already played behind.** Turned on mid-way, it
  shuffles only the list playing and those after it, so finished lists are not
  played again. Turned off, the play head stays on the same copy of the song.
- **The Library's playlists have a sort, and it is saved** (`PlaylistSort`, the
  sort button at the end of the New playlist row): last edited first (the
  default), name, or date created. Last edited moves a playlist to the top when a
  song is added to it, so walking playlists in order needs one of the others.

`ListContextTest` holds the rows, the folder walk, the saved queue and the
queue's appending, prepending and dropping.

### My server (Subsonic)

**My server is one Library page, with its own small stack inside it.** Index
(Albums · Artists · Songs) → artist → album; Back pops that stack before it
leaves the page (`SubsonicLibraryTab`'s `BackHandler`). It pushes no nav routes:
a server's ids are strings and the catalogue screens take Longs, so a route would
open the wrong page or none. For the same reason a server song's "Go to
album/artist" is hidden (`CatalogNav`, `SourceType.SUBSONIC` beside
`LIVE_RADIO`), and Search shows its songs only, never its albums or artists.

**Songs and the search ask the server, they never filter on the phone.**

- Songs is search3 with an empty query, a page of 500 at a time, fetched only
  once the chip is opened. It ends on an empty page or one that adds nothing new
  (a server that ignores `songOffset`); a short page is not the end, since videos
  are dropped from each.
- The search is the page's own `SearchOverlay`, like Local's: songs only, asked
  again once typing pauses, and Back closes it first.
- The three chips scroll sideways and the four buttons stay pinned right:
  together they are wider than a phone.
- A tap in a long list queues that song and the next 999, not the whole server:
  the player maps every row of a queue on the tap.

**It is built from the Local page's lists**: `AlbumGrid`, `ArtistList`,
`SongList`, Material rows at `listRowHeight`, never glass, so the two pages read
as one library. `ArtistList` leaves out a song count of 0, since a server's
artist list counts albums only.

**Without a server it is a "set up" page, not an empty list**: one message and a
button to Settings › Connections. While the saved server is still being read it
draws nothing, so "not connected" never flashes.

**Artwork is `subsonic-cover://<id>`, never the getCoverArt URL.** That URL
carries the sign-in (in password mode, the password), and artwork leaves the
app: the media session, the widget's snapshot, Discord, party guests, the synced
history. `SubsonicCoverMapper` makes the URL inside this app's Coil, and
`StreamResolver` hands the notification the picture's bytes. Never "simplify" it
by putting the real URL in `artworkUri`.

**The setup guide stays folded** under the section, so Connections stays short
once a server is connected.

### Tryptify Cloud

**It starts folded under its title.** Only "Tryptify Cloud" with a ▾ shows, so
its plan cards do not make Connections long. The intro, the plans or the
storage, and the uploads open under it and stay open while the screen lives.
Folded, it does not ask the server for the account; opening it, and coming back
from the payment page with it open, does.

**It is described as storage, never as hosting a server**: "your personal
Subsonic-API music storage, made for fast streaming". It sits right under the
music server section in Settings › Connections, as it plays through that same
Subsonic client.

**The cloud is played as the Subsonic server, not as a second library page.**
"Play it in Library › My server" gets a device password and saves the cloud like
a typed-in server, so My server, Search and the cover rule above apply unchanged.
The app holds one Subsonic server, so this replaces a connected Navidrome; the
button says so, naming that server.

**Prices, storage and terms come from the server's `/plans`**, never from the
app: the money rules live in `tryptify-servers/cloud/src/rules.ts`, and a price
in the app would drift from the checkout's. Sizes are decimal gigabytes on both
sides (`Formatter.formatShortFileSize`, `GB = 1e9`). A plan of whole terabytes is
shown in TB (`cloud_plan_storage_tb`, 1 TB = 1,000 GB), never as "10000 GB".

**The way to pay comes from `/plans` too.** Its `providers` list (PayPal, Creem)
has the server's default first, picked until the listener taps another in the
"Pay with" row of `GlassChoiceChip`s, shown only for more than one. A plan the
provider has no product for keeps its card, with its buttons off and
`cloud_not_with_provider` under the price, so cards never jump or vanish. A
server with no list gets no row and no `provider` in the checkout: it picks
itself.

**The trial offer says "up to" its size** (`cloud_trial_offer`, `/plans`
`trial.storageGb`, 20 GB): every monthly plan has the trial, but a smaller plan
gives its own size (Mini's 10 GB, `trialStorageGb` per plan), so the line must
not promise 20 GB on every card.

**Upload is a song-menu item for files on the phone only** (`LocalUploadToCloud`,
offered when the menu knows a `filePath`, like Find album art). Uploads run one
at a time in one WorkManager chain with one notification. A song that cannot be
sent still ends its worker successfully, reporting through `CloudUploads.last`: a
failed worker would fail every song queued behind it.

**The account is re-read on resume.** Payment opens in the browser, and the plan
should be there on return, with no reload button.

### Tryptify Stream

**"Get Stream" sits in Home's top bar, left of Settings** (`GetProButton`, the
owner's placement): a text button in the accent colour, not an icon, so it reads
as an offer. Once it is had, it says "Stream" and still opens the page
(`Screen.HifiPro`, `HifiProScreen`), which shows until when and can cancel. It is
never a second Settings button.

**It is not a Cloud plan and never shares Cloud's cards.** Tryptify Stream is the
owner's TrypT HiFi API for $3.99 a month or a promo code, sold by the same Cloud
server (`cloud/src/hifi.ts`) on its own page. It was called HiFi Pro, which
clashed with Cloud's 1 TB plan ("pro" on the server, "Pro" in the app). Only the
name people see changed; the code still says `HifiPro` and `hifi`
(`Screen.HifiPro`, `/v1/hifi`, `hp2` passes, Cloud's `hifi_accounts`, the
`hifi_pro_state` key). Never rename those, or a saved state, a pass or a
subscription stops matching.

**Price and ways to pay come from `/v1/hifi`**, as Cloud's come from `/plans`:
the "Pay with" row of `GlassChoiceChip`s shows only for more than one provider,
the default picked.

**A test build says it is a test.** With `hifiPro.url` in `local.properties`
(`BuildConfig.HIFI_PRO_TEST`) the page opens with `hifi_pro_test_note`: it talks
to the sandbox Worker, and no one should think they paid.

**Signed out, the page asks for a sign-in and offers nothing to buy.** A purchase
belongs to an account; the server could not credit the money.

**TrypT HiFi appears under Connections by itself, and goes by itself.**
`HifiProAccess` adds the server with a pass as its access key (never synced, like
a server's password) and renews the pass an hour before it ends. When Tryptify
Stream has been over for a day, or the listener signs out, it takes out only the
entry it added, never a TrypT HiFi the listener has with a password of their own.
The rules are `HifiProRules` and `HifiProEntry`, each held by `HifiProRulesTest`:

- **Whose an entry is, is read off the saved key, never off the list.** The list
  is synced between devices; the pass and the marker (`hifi_pro_server`) are not,
  so a second phone or a reinstall finds the server already listed, and "listed,
  so the listener's own" leaves it with no pass for good. Only a saved key that
  is not an `hp2.` pass makes it theirs.
- **A session not yet known is not a sign-out.** The profile is empty at launch
  until the saved session is read, and stays empty with no network and an old
  token. Only Supabase saying "not signed in", or a sign-out in the app, ends
  access; otherwise each launch takes the server out and puts it back last.
- **The first "Tryptify Stream is over" keeps the entry**, for a day, and Cloud
  is asked again every quarter of an hour: a renewal's payment arrives after the
  period it renews has ended.
- **A server that says nothing of what it serves is not listed**, and is asked
  again at the next look. The page says "in Connections" only once it is.
- **The marker is written before the pass**, so a sign-out between the two still
  finds what to take out.
- **A refused pass is renewed there and then**, once for all the requests refused
  together (the client's authenticator in `NetworkModule`), and when the app
  comes to the front with a renewal due. A refusal that stays shows
  `hifi_pro_err_refused`, never "type the server's password".

**A paid-up date that has passed is a renewal, never an end.** For a day past it
Cloud still answers `active`, with `until` already gone, while the payment
arrives. `active` alone says whether Tryptify Stream is on, and the page then
says `hifi_pro_active_renewing`, never "on until" a day that has been
(`activeLine`, held by `HifiProTest`).

What Cloud last said is kept on the phone (`hifi_pro_state`, device-local, not
synced), so Home says "Stream" at launch before Cloud answers, and a pass with
more than an hour left is not asked for again.

**The status is re-read on resume**, as Cloud's account is. After a checkout was
opened it is re-read every few seconds for about a minute, with Subscribe waiting
and `hifi_pro_waiting_payment` shown: the provider tells Cloud a little after the
buyer is back, and a second tap would open a second checkout. With no answer at
all (no network, or a Cloud without Tryptify Stream deployed) the page shows the
error and Retry, never an endless spinner.

### YouTube and SoundCloud

**Two more source chips at the end of Search's row, drawn like the rest**
(`SearchSourceFilter.YOUTUBE`, `SOUNDCLOUD`): a `GlassChoiceChip` with the
brand's mark, its colour the accent when chosen, always in the row, signed in or
not.

- Their pills (`SourceType.YOUTUBE`, `SOUNDCLOUD`) are the brands' vector marks
  (`logo_youtube`, `logo_soundcloud`) in true colours, untinted, like Qobuz's and
  Deezer's.
- The pill's label on a light theme is darker than the brand (`#B00000`,
  `#9C3300`), as Qobuz's is: 4.75:1 and 4.9:1, AA for an 11sp label, where the
  brands' own colours read about 2.5:1. Measure it where it sits, on the pill's
  own 14% tint over the darkest light surface (Warm paper's `#F0EAE0`), not on
  white: `#CC0000` and `#B83D00` passed on white and read 3.8:1.

**Off is quiet.** YouTube is searched from the phone itself (NewPipeExtractor)
and takes no sign-in. SoundCloud comes through the built-in trypt-hifi-scxyt
server, which takes the Tryptify sign-in; signed out, nothing is asked of it.

- A source that is off or turned away (`blocked`: SoundCloud refusing the server,
  or YouTube's bot check refusing the phone's network) shows only one line of
  plain text under the chips while its chip is chosen
  (`SearchViewModel.sourceNote`: "Sign in on the Account page to search
  SoundCloud.", for SoundCloud's chip only; "YouTube isn't available right now.
  Try again later.").
- Never a toast (it would come on every search), an error row or the "couldn't
  reach search" state; the other sources' results stand.
- While the note shows, "No results found" does not: nothing was searched. The
  note is a polite live region, so TalkBack reads it.

**They never hold the others up.** The catalogues, the library and My server show
the moment they answer; YouTube and SoundCloud are asked beside them and merged
in as each answers, each within its 7 s (`SearchRound`).

- Their songs are ranked into the first page as if they had come with it: a
  catalogue's copy stays above theirs, and pages loaded on scroll stay below.
- While one is out over results already up, the paging spinner sits under them
  (`isSearchingMore`); with nothing up yet, the full-page one stays. "No results
  found" and "couldn't reach search" wait for both.
- A newer query drops the older one's late answers.
- Only a chip that can list their songs asks for them
  (`SearchViewModel.lateSourcesFor`): All and Local (a downloaded song is local)
  ask both, each one's own chip asks it alone, and TIDAL, Qobuz, Deezer,
  Collection and My server send them nothing. Choosing All, Local or their chip
  afterwards asks them then.

**Signing in names the place.** Every line that asks for a sign-in for SoundCloud
says "Sign in on the Account page", as Tryptify Cloud's does: "Sign in to search
SoundCloud" reads as a SoundCloud account, which the app has nowhere to enter.
The onboarding's Account step and the Account page's sign-in card list SoundCloud
among what signing in turns on.

**Songs only, with no album or artist links.** A song names a channel, not a
catalogue artist, and its ids are strings: "Go to album/artist" is hidden
(`CatalogNav`), as for My server.

**A song that cannot be fetched says why, once.** It is skipped, with a toast in
words for its error (`ScxytMessages`).

- `blocked` names the service and what it refuses: "YouTube is blocking this
  network right now. Try again later, or switch between Wi-Fi and mobile data."
  or "SoundCloud is blocking Tryptify's server right now. Try again later."
  Never "the server" alone: the listener has never heard of it.
- No connection has its own line ("Couldn't reach YouTube. Check your connection
  and try again.").
- A queue failing for one reason says it once, not once a song
  (`PlayerViewModel.tellResolveFailure`).

**The play button's spinner shows while the song asked for is made ready.** A
YouTube song is fetched whole and a SoundCloud one prepared by the server, which
takes seconds the player's own buffering state does not show, so the tap looks
dead and gets tapped again.

- `PlayerViewModel.isBuffering` is the player buffering *or*
  `PreparingPlay.waiting`, for a tap in the app and the service's own advance (a
  track end, a blend, a notification skip) alike. Never for a song made ready
  ahead of its turn.
- Every play takes a turn (`PreparingPlay.begin`), and only the newest one's
  ending clears it. A slow fetch that ends after a newer tap must not clear that
  tap's spinner, leave one stuck, play over the newer song or skip it by failing;
  a plain boolean gets exactly that wrong.
- A turn ends when its play's job completes (`invokeOnCompletion`, not a
  `finally`), so a play cancelled before it started does not leave the spinner on.

`PreparingPlayTest` holds it.

**Download is in the ⋮ menu**, which registers the song first
(`PlayerViewModel.downloadUnified`) so it is fetched by its own id, not its
hashed one: a YouTube download is a copy of the file the phone fetched to play, a
SoundCloud one comes from the server. Share file shares only a song's download;
with none, it says to download first or use Share link. The cover is the
service's own https picture, with no sign-in in it.

**Share link is in the ⋮ menu and the player's menu**, as a link to the song
alone (`ShareLinks.songLink`). The local song menu (`UnifiedTrackContextMenuHost`)
offers it for these songs only: a file or a server song has no catalog, and a
catalog song there would be shared by its legacy track, whose album id is a hash
no catalog loads. Signed in, the share waits for the Discord preview, so its
toast says so ("Making the Discord preview for …"), not a bare "Preparing".

### Themes

Light variants are **generated**, never hand-written, and every foreground is
floored for WCAG AA against the surface it actually sits on. Custom colours
(accent + background, overriding the preset) use the same machinery in both
directions, choosing the ink direction **per surface**: on a mid-tone ground
black and white cross over at ~4.58, so one global direction cannot clear 4.5
everywhere. The chosen background is used verbatim; legibility is bought by
moving foregrounds. `LightSchemesTest` and `CustomSchemeTest` assert this. Do not
loosen a threshold to make one pass.

The album may repaint the menus only when the listener asks it to ("Dynamic
Colors › Tint the menus too"), and even then the ground moves **a quarter of the
way** toward the cover, never all of it: `customScheme` builds a light scheme
from a bright sleeve and a dark one from the next, so a raw album ground strobes
the app between light and dark. The accent takes no such wash; the contrast
floors catch it wherever it lands. `AlbumTintTest` sweeps the app's real grounds
against a spread of covers and asserts neither direction ever flips. Do not raise
`ALBUM_GROUND_MIX` to make a tint stronger.

Trypt Mania is the one exception, and on request: its accent, and only its
accent, follows the song picked on its wheel (`AlbumTintScope`, see "### Trypt
Mania"), by the same safe path. It adds no second palette: while the mode is open
the app's one palette is built from the picked song (`DynamicColorSource`).

The tint goes through `customScheme` rather than swapping slots as
`DynamicColorScope` does. Slot-swapping works on the player, whose foregrounds
are hardcoded white, but in the menus the album accent lands on surfaces derived
from a different colour.

### The visualizer under the lyrics

**Lyrics FX › Visualizer under the lyrics** (`visualizerUnderLyrics`, off as
shipped, part of the look): with a visualizer on the cover, the Lyrics view keeps
it along the bottom of the lyric area, with the lyrics drawn over it
(`LyricsVisualizerBand`, composed before `LyricsHeroBox` in the hero slot, faded
in with it). It is the cover's own choice of view, so `CoverVisual` is held by
the player route and handed down: kept inside the cover, it is lost in the Lyrics
view and resets to Spectrum. Each view takes its share of the height on the cover
(Wave Candy a quarter, Spectrum 35%, the 3D spectrogram 40%). Off, or with the
cover's spectrum switched off, the Lyrics view shows none.

### Previews sing made-up lyrics

**The Studio's preview and a theme's Lyrics face run the player's own lyric
view on made-up lyrics** (`StudioPreview` with `generated`, `PreviewLyrics`), so
the intro, the word highlight, the rays' following, fade and hold, soft focus and
the line glide look as they do in the player.

- They are four lines of the app's own words and the sample's "Feel the beat
  tonight", in the app's language, timed word by word (longer words longer, a
  breath of `PAUSE_MS` after a comma, a gap between lines, an intro first) on a
  looping clock that moves as the player's poll does
  (`LyricClock.nextPollDelayMs`).
- A playing song's synced lyrics still come first in the Studio.
- A store picture keeps the one-line sample (`picture = true` never generates):
  pictures already in the store have it, and a card is too small to read lines.
- The Lyrics face on a theme's page is 300 dp tall, so the coming lines show
  under the sung one; the Studio's stays 190 dp.
- Chinese and Japanese lines are split into words at spaces, as the renderer adds
  a space between words anyway.

`PreviewLyricsTest` holds the timing.

### Theme Store lists

**Five lists as one row of `GlassChoiceChip`s: Popular, New, Liked, Mine,
Saved** (`StoreSort`, in that order), scrolling sideways because five do not fit
a phone's width in most languages. Liked and Saved are the account's own (the
server's `sort=liked` and `sort=saved`, newest first, keeping unlisted packs the
listener had open). Saved is a bookmark: the outline/filled `GlassPill` beside
the like on a theme's page, counted nowhere, never shown to anyone else. The
sorts the server answers are in the contract (`server-contract/theme-store.json`,
`sorts`), and `ThemeStoreWireTest` fails when a chip asks for one it does not.

### Theme Store pictures

**A store picture is drawn by the real renderers, never mocked up.**
`PackSnapshotFace` stacks the lyrics (`StudioPreview`), the player's transport
and dock (`PlayerChromePreview`) and the mini player and tab bar
(`UiPanelsPreview`) at a fixed 270 by 584 dp, under the pack's colours, font and
glass, with sample songs and lyrics only. Their `picture = true` drops every
label, hint and the panels' search bar: a picture that says "PREVIEW · reactivity
40%" is a screenshot of the Studio, not a theme.

**It is recorded, not copied off the screen.** `SnapshotHost` draws the face
first in the screen's root, under the page's opaque backdrop, into a
`GraphicsLayer`, and reads it back with `toImageBitmap()`, which the GPU draws on
Android 9 and up, blur and glass shaders included. A PixelCopy would catch the
mini player, a sheet or the scroll position, and the publish page is a lazy list
whose preview is gone by the time Share is reached. The host draws nothing
between pictures.

**A picture never blocks a share.** The pack goes up first and its picture after;
if the picture fails, the card shows the pack's colours (`PackSwatch`). The
author's own pack page offers "Take a new picture", and a pack of theirs with
none gets one the first time they open it.

**The store is two tiles to a row, each one `PressableGlass`** with the picture
inset at the top and the name, author, likes and downloads on the glass under it.
A theme is chosen by its picture, so that gets the room; part icons stay on the
pack's page.

**A card shows the top of the picture, the lyrics and the player, cut off
above the panels band** (`SNAPSHOT_CARD_ASPECT`, cropped from the top). With the
whole 270 by 584 picture two cards fill a screen, and the panels band's coloured
backdrop, there so its glass has something to bend, reads as clutter. The pack's
own page shows it whole. The list refreshes quietly on coming back to it
(`refreshQuietly`), so a download or a like counts at once.

### The globe

Land rings are clipped to the visible hemisphere by cutting each ring into its
genuinely-visible runs and rejoining them along the rim, walking **against** the
ring's winding. Do not push far-side vertices radially onto the rim in ring
order: for a ring with a large hidden portion that adds a loop around the disc,
and an even-odd fill inverts (sea filled, continents punched out), which looks
like the theme flickering. `GlobeLandClipTest` sweeps 840 cameras, and one test
reverses the arc direction and asserts the sea floods.

**The globe is turned, not re-projected.** Every point of the asset is placed on
the sphere once (`GlobeLandClip.spherePoints`), and each frame turns it with one
`Turn` (four trig calls); re-projected, a drag frame is about 95,000 trig calls
and 0.7 MB of garbage. The dots, labels, outlines and land clipper all read that
one turn, so they agree on where the horizon is. `project()` is the same
arithmetic for one point. `GlobeTurnTest` holds both, and `GlobeLandClipTest`
still checks the fill through `clipRing`, which runs the same clipper.
### The genre galaxy

**Drawn on Compose canvases, never OpenGL.** The panels are glass, and haze can
only frost what is in the window's own layers: over a `GLSurfaceView` or
`SurfaceView` every panel is a flat slab. `GalaxyCamera` projects points on the
CPU; `GenreGalaxyView` draws in batches: one `drawPoints` per family and depth
band, one `drawLines` per family, a sprite per star.

**Every size is in dp.** Sprites, dust, strokes, tap reach and label gaps are
multiplied by the density. Raw pixels came out a third of the size on a phone.

**The view's middle is the middle of what the panels leave visible**, not the
screen's. The top reserve is the measured title plus caption; the bottom is the
measured panel or HUD plus `LocalBottomChromeInset`, eased so the star slides.
Labels are never drawn inside either strip, where they would be text on text.

**The genre panel is capped at a strip of map below the title**
(`MIN_MAP_STRIP`). Its sections are measured between the title and
`LocalBottomChromeInset`, and its top row is outside the scrolling part.
Uncapped, the open Top 100 pushed the close button under the status bar.

**Gesture handlers read the reserves through `rememberUpdatedState`.** They
outlive the composition that made them; with captured values, a tap is
hit-tested against the view before the panel opened and lands on nothing.

**The sky is deep space in every theme, and the status bar icons are light
while the map is up.** Deliberate, not a missed theme token: title, caption and
labels use `GALAXY_INK` for it.

**The travel blur is Android's own `BlurEffect`, only while gliding.** A
hand-rolled directional blur looked striped; a warp-speed effect was removed.
Low-performance mode drops the blur, god rays, sky shader, twinkle and turn,
and uses less dust.

**The galaxy turns in the camera, not in the points.** `CameraFrame` sees the
scene from `yaw - spin`, so no points move per frame and the target, in the
galaxy's own coordinates, follows a star for free. Do not apply the spin to the
sky, which uses the unturned basis (`s*`, and `SpaceSky`) so far stars hold
still, nor to the target, or a followed star slides off the centre. The turn is
toward smaller angles, so the arms trail. `GalaxyMathTest` pins all three.

**The galaxy's gas is AGSL on the canvas, never projectM on a GL surface.**
A GL surface would make every pill over the map a flat slab. Bass, mid and
treble are each read against the song's own running average (`AudioBands`, 1 =
usual), with `_att` smoothing, as in MilkDrop; only the lift above 1 moves
anything. It is drawn at a third of the resolution in an offscreen layer scaled
back up (`SMOKE_SCALE`). The frame loop tracks the spectrum subscription, so
turning smoke or music reactivity on in the look sheet reads the current
analyser immediately.

**The black hole is drawn in halves.** The far half of the disk, then the
shadow, the lensed arc and the photon ring, then the near half, split along the
disk's long axis on screen. Seen face-on, the disk is drawn whole. Genres stay
outside `DISK_OUTER` in both layouts (`GalaxyMathTest`).

**The galaxy's look is the listener's wish, not an override.**
`GalaxyVisualSettings` defaults to the galaxy as it shipped, and every effect it
turns on is still ANDed with low-performance mode and reduced motion. Its sheet
takes the dock's place and the camera's bottom reserve. Sliders update the map
at once; the save waits for the hand to stop (`GALAXY_VISUALS_SAVE_MS`).

**A selected genre is a dock of pills, not a panel.** Up to three related
genres by name, and four glyph pills popping in: Play, Radio, Top 100, and its
system (three planets), which does what a long press on the star does.

- The glyphs are cut out of the slab, never drawn on it (`GlassPill`'s `punch`:
  an offscreen slab, the glyph erased with anti-aliased `DstOut` at whole
  pixels, as on the tab bar), and only where `glassPunches()` says the shader
  runs. A selected one is lit over its hole.
- The Top 100 and the history are one compact sheet above, one at a time.
- No close button: a tap on empty space or Back deselects.

**The deep sky is one AGSL pass on Android 13 and up** (`SpaceShader.kt`). Each
star and its halo stay inside the middle half of their cube-face cell, so a
pixel tests one cell per layer; reaching a cell edge cuts the star in half.
Below 13, or in low-performance mode, the sky is the flat colour with drawn
points.

**The galaxy is one offscreen layer while glass reads it** (`CompositingStrategy.Offscreen`
on its Box, `glassOver`). Keep it: without it each pane made the render thread
replay the whole galaxy, in frames of 0.7 to 0.9 s. It draws straight to the
screen only in full screen with nothing open, once the chrome has faded
(`GLASS_FADE_MILLIS`): nobody reads the layer then, and the pixels are the same
because the sky under it is opaque and everything over it adds.

**The deep sky has a layer of its own and watches only the camera's turn.**
`skyFrameFor` uses yaw, pitch and the viewport, and its clock is `skyTime`, the
twinkle stepped at `SKY_TWINKLE_HZ`, so HWUI can reuse last frame's sky. Do not
read `time()`, `spin()`, the camera's target or its distance in that canvas, or
the sky shader runs every frame for nothing. The gas has its own clock
(`smokeTime`: every frame while the map is steered or the music moves it,
`SMOKE_IDLE_HZ` at rest), and reads the turn without watching it.

**A god-ray pixel takes only the samples within its light's `reach`.**
`LightSpot.reach` cuts the shader's window, and the pass is skipped when no
pixel can come that close (`GalaxyLight.reachesView`). It covers the glow, the
shade's reach (`SHADE_REACH` glow radii; past it, under half a step of 8-bit
alpha at the strongest shade) and everything drawn *in colour* in the pass: the
star's white-hot middle (`starEmitterPx`) and the black hole's disk
(`holeLightExtent`, bounded by its corners from any camera). Anything new drawn
in colour in a light pass must be inside `reach`, or its light is cut off at the
window; black things may go anywhere. `GalaxyGpuPassesTest` replays the shader
with and without the window at the strongest settings and holds the difference
under half a colour step.

**The other stars' rays are one pass for all of them** (`GalaxyStarRays`, up to
`StarLights.MAX`). Keep it one: a pass per star is a full-screen layer per star.

- Every glow goes into one half-resolution light pass, and each pixel marches
  toward each light only between that light's first and last counted samples
  (the window above).
- The star you are at has its own pass, which keeps its planets, and is left
  out of this one. Only dust and bulge grains near a star in depth as well as
  on screen stand in these glows.
- `pickStarLights` fades each star over the gap to the next in line; a hard
  top-N cut would pop.
- Bloom (`GalaxyArt.bloom`) scales the light the rays carry and ray length is
  the march's falloff (`GalaxyLight.decayFor`). Neither is the reach, so the
  window stays exact.

**Planet and moon size lives in the system, not the drawing**
(`PlanetSystem.withBodySize`, applied once in `GenreMapScreen`), so orbits,
taps, names, shadows and the zoom's near limit read the same radius. Scaling
only the drawn disc leaves moons inside a big planet and lets the camera fly
into it.

**The map's panels sit on the bar as it stands now** (`LocalBottomChromeNow`),
following its fold. `LocalBottomChromeInset` is the open bar's height, for
lists; under a panel it leaves dead space whenever the bar is folded.

**The smoke tests for the disc before its noise.** Keep the early return before
the three fbm calls: the density is at most the disc's falloff times the amount,
so it is the same cut the end of the shader makes.

**At rest the map moves on every other vsync of a fast display** (`GalaxyPacer`):
60 frames a second on a 120 Hz screen, every vsync the moment a finger is down,
and never paced at 90 Hz or less. Any touch on the screen counts (the root
`pointerInput`, in the Initial pass). A map animation not driven by touch
belongs in the clock's `animating` check, or it runs at half rate at rest.

**Lighter glass is the listener's switch, off by default** (`lightGlass`),
because its shrink before the blur is not exact. On, the map's panes and the
bars over it run the live lens at half resolution (`LocalLensDivisor`, the
chrome through `AppChromeLens`), only where the blur is wide enough
(`REDUCED_LENS_MIN_BLUR_PX`); the clip, the slab and its rim stay at full
resolution.

**Rendering quality is one setting for the whole app, and High is the app as
it was** (`RenderQuality`, Settings › System › Performance, per device, not
synced and not in a theme). A shader costs the pixels it covers times the work
on each (glass on the player: 7 to 10 megapixels a frame, 9 ms of GPU against a
6 ms frame). Balanced and Fast lower those two and nothing else:

- the live lens under a pane runs at a half or a third of its size, a quarter
  or a ninth of its pixels (`lensDivisor`, the larger of it and a screen's own
  `LocalLensDivisor`), and only as small as its blur hides (`lensDivisorFor`:
  the blur stays six of the small layer's px or more, so a third needs an 18 px
  blur; a narrower one falls back to half, then whole);
- the god rays' shafts are drawn at 0.4 or a third of the screen, not half
  (`shaftsScale`; `SHAFTS_SCALE` is High's), with their samples capped
  (`maxRayQuality`, through `LyricRayLight.maxQuality`);
- a slab pixel reads the picture at most 9 or 5 times, not 13
  (`maxGlassRings`, at the two places `liquidGlassEffect` is called);
- at Fast the gradients' dither pass does not run.

Every cap is applied where the value is drawn, never to the saved setting: the
Studio's sliders show what the listener chose, and High runs exactly that.
**The slab is never drawn smaller.** Its layer holds the rim and, on the player,
the icons, and `LIQUID_GLASS_SRC` measures its bevel, ripples and cells in px:
at half size they go soft. A frosted pane's backdrop is already blurred at a
sixteenth of its pixels (`frostInputScale`) and is left alone. A new shader
layer that could be drawn small takes its size from `RenderQuality`, not a
constant of its own. `RenderQualityTest` holds the levels; the look of the two
lower ones was not seen on a phone when written and is the owner's to judge.

**Each map frame is reported in the debug log** (`GalaxyFrameStats`, tag
`GalaxyFx`): fps, frame, main thread, render thread and GPU times, late frames,
how often each pass ran. Judge GPU work by those lines, before and after.

**No `PathEffect` on the map.** HWUI rasterises a dashed path on the CPU and
uploads it every frame. Dashes are plain segments from `Dasher`, laid on screen
only, the pattern carried across corners. The light passes run at half
resolution (`LIGHT_SCALE`, through `reducedLayer`, whose render effect works in
the layer's own pixels), and the links' dust is as dense as each link is long on
screen. None of it changes the picture; `GalaxyFastPathsTest` holds the
stand-ins (`fastSin`, `Dasher`) to the originals.

**Planets are fetched only after the camera stays on a genre** (`mapSystem`
waits 0.7 s), and without the MusicBrainz cross-check: flying past a genre must
not cost a chart request.

**The god rays are an occlusion light pass, not the lyric engine** (`GalaxyLight`).
Each light (the core, or the star whose planets are up, one taking over from the
other as you arrive) draws its own layer: the light and its glow in colour, and
over it in black what stands in it, which the march averages into shadow shafts.

- In black: planets, moons, and dust and bulge grains for the fine rays. Never
  the stars or nebulae: a star before another threw a broad black beam.
- The hole's shadow is *cleared*, not blacked out, or it casts a dark ring over
  its own disk.
- Do not add stripes or a starburst to fake rays: they come only from what is
  in the light's way.

**A pinch zooms harder than the fingers move, and starts on the spread**
(`GalaxyCamera.pinch`, `PINCH_GAIN`): planets are a few hundredths of their star,
and at one to one reaching one took pinch after pinch.

- It starts when the fingers spread or close past the touch slop, not only when
  their middle moves, or a clean pinch does nothing.
- Mostly a pinch while the camera follows a star or planet, it zooms without
  panning: a pan lets go, and the planet pinched toward orbits away.
- Arriving at a planet frames its third moon, not its last, so the world is
  big. Arriving at a star frames its planets, not the library's belt beyond.

**Every star is lit, always**, at full size and brightness; there is no "still
dark" look for genres not listened to. **The star you are at is a sun** (the
selected one, else the followed one, else the one whose system the camera sits
in: `litStar`), with its disc and light as soon as you are near, not only once
its planets have come.

**The links' stardust moves through space, not round its link.** Comets run at
`FLOW_UNITS_S` scene units a second and dust drifts at `FLOW_DRIFT_UNITS_S`.
Timed per link, a comet on a long link raced across the screen close in.

**A star system is at real scale, more or less.** All is laid out from the
star's radius, the genre's size (`GalaxyScene.starRadius`, from its prominence):

- a planet is 4–12 % of its star across, by its artist's catalogue (MusicBrainz
  release groups, log scale, `PlanetSystem.catalogShare`);
- its orbit is how hot the artist is this week (the 7-day chart's listens), the
  hottest nearest;
- moons are a fraction of their planet;
- the star is a sun disc at its true size once it has one (`drawSun`).

Planets are specks from the system's own distance, and the camera's
`MIN_DISTANCE` is small so you can fly to one; `nearLimit` keeps a pinch outside
whatever it follows. Do not put a 5 dp floor back on planets: it made them
bigger than their star.

**Moon orbits are laid out for the biggest planet the star could have**, and
planet sizes ease in (`SystemArt.ease`): a catalogue count arrives seconds after
the system and must grow the planet, never move its moons or its orbit.
`PlanetSystemTest` pins both, and that neighbouring planets' moons never cross.

**Full screen hides everything but the map.** Turning the phone sideways enters
it and turning back leaves; the bar's button enters it upright and Back leaves.
The map asks for `SCREEN_ORIENTATION_SENSOR` while up and restores the app's own
rule on the way out. The nav host's chrome steps aside through `HideAppChrome`,
the system bars through `SystemBarsHidden`. A long press on a star plays it and
opens its system as a list (`GalaxySystemSheet`), the only thing shown in full
screen.

**Nothing on the map runs while nobody can see it.** The clock loop, and every
shader with it, stops when the screen is not started (app in the background,
phone off, another screen in front), and the spectrum tap is released. Work on
its own thread or timer elsewhere (the ambient projectM render thread, the FFT
taps, the loudness meter, the tilt sensor, projectM's audio feed) is held with
`LifecycleStartEffect` or `rememberOnScreen()`, never a bare `DisposableEffect`,
which holds it in the background too.

### The library galaxy

The music on the device as a sky: artists as stars, albums as planets, tracks
as moons. How it is built, and why, is `docs/local-galaxy-architecture.md`.
Everything under "The genre galaxy" above holds for it too.

**The two galaxies are one stage** (`GalaxyStage`), which owns the camera, clock,
glides, full screen, glass and look sheet. Each map brings only its stars
(`StarField`), its system and its panels through slots. Do not fork the stage
for one map: a fix to one is a fix to both.

**The camera follows a star by id.** A library scan may reorder or remove
artists mid-flight. Cancel glides that refer to the old scene and look up the
followed id in the new one before reading a position. If the star is gone,
release its planet and zoom limit and return to the overview.

**The genre galaxy draws from its stream in the order it always has**
(`GenreStarField`). Stars and the scene's dust share one seeded `Random`: move a
`gauss()` call, or draw a new number before the layout, and every dust grain and
nebula moves, which goes unnoticed until you compare.

**Every library star is placed from its own key, never from a shared stream**
(`LibraryStarField`): seeded down the list, one new artist reshuffled the whole
sky. `LibraryStarFieldTest` adds artists and checks no other star moved. The
dust may be dealt out again on a change: it is decoration, not a place.

**An artist whose genre is not recognised is in the halo, not guessed at.**
`GenreGraph.resolve` returns null rather than guessing; such a star floats above
or below the disc, and the caption says why.

**Orbits are release order; plays are glow.** The debut orbits nearest. A play
never moves a planet, or the system could not be learned: it brightens its
atmosphere (`Planet.glow`). `LocalSystemsTest` pins both.

**A library planet is its album's sound; a chart planet is untouched by it.**

- Size: the album's running time (full at 80 minutes).
- Colour: its key round the Camelot wheel, deeper for minor, paler for major.
- Haze: how loud it was mastered.
- Cover's turn: one per 32 beats of its tempo.
- Night side: as deep as the dynamic range the master kept.

Each has a default that is the old look exactly (tone 0, haze 0, no spin, shade
1), which is all a chart planet ever has: `PlanetSystemTest` pins chart planets
at every size and `PlanetLookTest` each default. An album missing a value keeps
the default for that one thing; nothing is guessed. Only the cover turns: the
light and shadow masks stay toward the star, or the lit side would spin. No
extra drawing is added per body, and the atmosphere colours are made once a
system (`SystemArt.atmosphere`), not per planet per frame.

A library moon is its track the same way: round once every 16 beats of the
track's tempo (outer slots slower), its glow the track's key. Without a tempo it
keeps its slot's pace, without a key its star's light, which is all a chart moon
has; `PlanetSystemTest` pins chart moons too.

**Nothing in the library is unreachable on the map.** Albums past the eighth are
the belt and tracks past an album's sixth its ring: drawn as grains, never
dropped, and listed in full in the system's sheet.

**A library system keeps its planets' moons wholly apart** (`SystemLimits.apartMoons`),
and its reach includes the belt (`PlanetSystem.reachFor`), so the camera frames
all of it before it arrives. The genre map's spacing is unchanged.

**Past 800 stars, the rest are points until you come near**
(`GalaxyScene.STAR_SPRITE_BUDGET`, `drawStars`). The genre map has 771, so it is
unaffected. Each extra star's sprite fades in over its point as it grows on
screen. Do not make it a hard cut, which pops as the camera moves.

**Nothing on it comes off the network.** `LocalGalaxyRepository` reads only the
library and the play history, so the map works in airplane mode. Do not add a
lookup for a nicer planet.

**The data layer returns records, not stars.** The repository hands back
`LibraryArtist`/`LibraryAlbum` (domain); the ViewModel lays them out. The
`data` package imports nothing from `ui`.

**Switching maps swaps the map, and keeps the view** (the title bar's "Your
library galaxy" on the genre map, "Genre galaxy" on the library map;
`switchSafe`, `GalaxyHandoff`). Both are laid out in one frame, so the camera
and layout are handed over and the other map opens on the same part of the sky.
The map being left comes off the back stack, or maps stack up behind Back. The
handoff is taken once; a map opened any other way frames the whole galaxy.

**The library map is full bleed**, like the genre map (`fullBleedRoute`). Its
panels clear the bars themselves.

**Both galaxies' controls are pills, not a panel** (`GalaxyControls.kt`, shared,
so the maps cannot drift apart). With nothing selected, the bottom is two glass
pills, Galaxy and Timeline, the one showing lit; Surprise is in the title bar. A
panel covered a third of the sky to hold two choices. The genre map's caption
says how many genres are explored and, once any are kept, what the dashed ring
means.

**Both galaxies search with the app's search bar, under the title**
(`GalaxySearchBar`, in `GalaxyStage`'s `underTitle`): `GlassSearchBar` frosting
the map, with the matching stars as a row of pills inside the same pane, as on
the globe, so the sky stays in view. Genres match on their other names too
("dnb"). It is in the measured top chrome, so the camera's top reserve includes
it and no star's name is drawn under it. Back closes it first.

**It opens from a tile under Folders** in the local Library tab
(`LibraryIndexList`'s `onGalaxy`), drawn like the categories but not one of
them: they open in place, this opens a screen.

### Precision AutoEQ filter colours

**A filter's dot on the graph is its chip's colour.** Precision AutoEQ
(`EqualizerScreen`) passes `bandDotColor = { studioFilterColor(it.id) }` to
`FrequencyResponseGraph`, the colour of the dot on its chip and in the
inspector. Do not drop the parameter, or dots and chips disagree. The graph's
own fallback (green boosts, red cuts, grey flat) stays for the screens with no
chips: Parametric EQ, car mode, the import sheet.

### AutoEQ presets and the headphone picker

**Loading a preset puts its own headphone in the picker.** A saved AutoEQ
preset keeps the headphone and the measured curves its bands were fitted from
(`EqPreset.headphone`, a `PresetHeadphone`), and loading it shows them: the
picker's name, each ear's label and sample stepper, the curve on the graph.
Otherwise the last pick's name and curve sit over another headphone's bands.
`PresetHeadphones.restore` is the rule, for `EqViewModel.loadPreset` and for the
per-device switch (`PreferencesManager.applyEqPreset`), which runs with the
screen closed. The right ear follows the bands' rule: a stereo preset brings its
own, a mono one fills both ears only while 2-channel mode is on.

**A preset saved before headphones were kept clears the picker** and the
curve rather than leave another headphone's there; saving it again keeps the
headphone from then on. `PresetHeadphonesTest` holds both.

**A curve from a file is named as one.** Importing a measurement into the left
(or only) ear clears the picked headphone, and the mono picker reads "Imported
file", as the 2-channel pickers do. Picking a right-ear measurement never
renames the left picker.

**The headphone list's offline button** (`HeadphoneSelectScreen`, left of
Refresh) opens an opaque `AlertDialog`: what the download costs before it starts
(from the list's counts, `HeadphoneMeasurementDownloader.estimate`), its
progress (it carries on with the dialog closed, the button turning into a
progress ring), then what is saved, with Update and Delete. The button is a pin
once anything is saved.

**The headphone search forgives how a model is typed** (`HeadphoneSearch`,
`HeadphoneSearchTest`). A plain `name.contains(query)` misses all of these:

- Spaces and punctuation do not count ("hd600" finds "HD 600", "wh1000xm4"
  finds "WH-1000XM4").
- Each word is found on its own, in any order, in the name or the source
  ("sennheiser 600", "hd600 oratory").
- Only when nothing matches that way, a word of four letters or more may have a
  slip (one, two from seven letters), against the start of a name's word.
- Words with digits are never guessed: "hd 660" must not bring up the HD 600.

### System-wide AutoEQ and the Quick Settings tiles

**The exclusive USB DAC has a Quick Settings tile** (`DacQuickTileService`). In
exclusive mode the app holds the DAC through every pause, so no other app can
play on it. The tile is the Settings › Audio switch: tapped while on, it pauses
the music, then turns the switch off, which releases the DAC; tapped while off,
it turns the switch on and claims the DAC again, the music left paused.

- **The pause comes first, by a quarter of a second**
  (`UsbExclusiveController.releaseForOtherApps`): a player still running when
  its DAC closes carries on through Android's own output, which with USB audio
  routing off is the phone's speaker. With no DAC held nothing is paused:
  music on Bluetooth is left alone.
- **The tile and the switch are one setting**, so they always agree. Under its
  name the tile shows the DAC held, "No DAC connected" or "Released"
  (`TileLook`, `DacQuickTileTest`).
- **Settings › Audio has a row for it** under the switch. From Android 13 a
  tap asks the system to add the tile; before that no such request exists, so
  the row is not a button and says where the tile is.

**System-wide AutoEQ is one curve an ear, kept alive, and never the only
correction that is not there.** `SystemAudioEqController` hands Android
what `SystemEqCurve.plan` works out:

- The right ear has its own curve in 2-channel mode with a right-ear correction
  saved, as in the app's own player; never the left's on both channels.
- `SystemEqService` stands in the foreground while the switch is on: without it
  the effect stopped when Android took the process, the notification still
  saying it was on. Android refuses a foreground service started from the
  background: that is not an error (the effect plays on), and the start is asked
  again when the app is opened. Never start it at boot, or anywhere the listener
  did not turn the switch on.
- With system-wide on, the app's own equalizer stands down, except while
  the exclusive USB DAC stream is up (`SystemEqCurve.coversOwnPlayback`):
  that stream goes round Android's mixer and would have no correction at all. A
  new output that bypasses Android's mixer asks the same question.
- The limiter is in only while the curve rises above full scale; with the
  automatic preamp it never is. With nothing to play the effect is off
  altogether (bit-perfect), a band switched on at 0 dB included.

`SystemEqCurveTest` holds all of it. None of it has been heard on a phone.

**The Shizuku mode is the standard effect's stand-in, never its
replacement.** Under System-wide AutoEQ, "Exact parametric EQ (Shizuku)"
plays other apps through the real correction (`audio/eq/shizuku/`):

- **The standard effect stands down only for `ShizukuPeqState.ACTIVE`.**
  Shizuku missing, stopped, not allowed, an old Android, a service that would
  not start: each is a line under the switch, and the standard effect goes on
  playing. The option never leaves other apps uncorrected, or corrected twice.
- **Shizuku stopping is not the service failing.** It is started over wireless
  debugging, and on some phones leaving that Wi-Fi stops it and the service. The
  standard effect takes over at once, and the mode comes back by itself when
  Shizuku runs again: `failed` is cleared when Shizuku's binder dies or returns,
  or the row reads "would not start" with Shizuku running.
- **The equalizer runs in a helper that is no part of Shizuku, where one
  can be had** (`SystemPeqDaemon`), so that it works offline too. The service
  starts it (`launchDetached`: `app_process` on the app's APK, in a session of
  its own) and the app talks to it over a loopback socket, behind a token
  (`SystemPeqWire`). While it answers, the mode is on whatever has become of
  Shizuku.
  - **Never two engines.** A service that began playing while the helper was
    coming up gives the audio back before the helper starts; two policies would
    take each other's output.
  - **It leaves by itself**: told to, or 30 s after the app's connection closed
    with none since. The switch turned off looks for one by its token and tells
    it to go, a helper from before an app restart included.
  - **Nothing is done for a caller who has not said the token**: any app can
    open a loopback port. What goes into the command that starts it is held to
    an APK's path and 32 hex digits (`SystemPeqWireTest`).
  - Lost or refused twice, it is not asked for again until a setting changes or
    the screen is opened: the service plays instead.
  - Whether a phone that stops Shizuku lets the helper live is not yet tried.
- **A policy is never left registered with nothing reading it**: that is
  silence in every other app. Every way out of `SystemPeqUserService`, an
  error hours in included, ends in `releaseLocked`; the app's death ends it
  through its token.
- The app's own playback is left out of what is taken, and its own equalizer
  plays (`coversOwnPlayback`): exact, at the song's rate and depth.
- Nothing of Shizuku is touched while the option is off: no listener, no
  question whether it is installed.
- The service runs in Shizuku's process, so it may use only what loads there:
  no Hilt, no `Context` of the app's, nothing that needs an `Application`.
  `SystemPeqDsp` is pure Kotlin for that reason.
- Its Android calls are hidden ones, by reflection. A new one goes inside the
  same `try` that releases everything, and its numbers are written with where
  they come from. On the owner's OnePlus (Android 17) the service started and
  the row read "On"; its sound, and any other phone, has not been reported.
- **The rows' order under System-wide AutoEQ: the Shizuku switch, its
  status line, then the Quick Settings tile row.** The tile is a shortcut to the
  system-wide switch; between the two switches it read as belonging to neither.
- **The first time the switch is turned on, the setup steps come first**
  (`ShizukuStepsDialog`): everything in the option's way is outside the app, and
  a switch that then says "Shizuku is not installed" explains nothing. The
  opaque dialog gives the steps (install, start over wireless debugging, allow
  Tryptify, the OnePlus and OPPO switch) and what to expect (started again after
  each restart; the standard EQ meanwhile), and its button turns the option on.
  - Cancelled, the switch stays off and the steps come again next time; read to
    the end, never again by themselves (`shizuku_peq_steps_seen`, kept on this
    phone, not synced). Turning the option off is never held up
    (`ShizukuSetupTest`).
  - The status line opens them again, with Close alone, in every state but
    "not allowed", where its tap still asks Shizuku.
  - Its one other button opens the Shizuku app, or its releases page where it is
    not installed. Nothing is installed or started by the app.
  - What it says of OnePlus and OPPO is other users' reports, worded as "may":
    the switch's name there has changed once already.

**System-wide AutoEQ has a Quick Settings tile too**
(`SystemEqQuickTileService`). It is on only while the equalizer and system-wide
are both on; turned on it turns the equalizer on as well, and turned off it
leaves the equalizer correcting the app's own music. Under its name it shows the
headphones the correction is for, or "No headphone correction set" when the
curve is flat (the effect then stays detached). Its row in Settings › Equalizer
sits under the System-wide switch, shown with it (`SystemEqTileLook`,
`SystemEqQuickTileTest`).

### Stats charts

**Bars are glass, and the glass is flat colour.** `glassBar` in `StatsVisuals.kt`
draws each bar as layers of one colour each: a translucent tint of the theme's
primary (0.38, or 0.82 when selected), a white rim, a bright inner top edge, and
a highlight streak on bars at least 16dp wide. No gradients, anywhere on the
stats pages: the owner asked for the theme or dynamic colour and nothing else.

Bars are drawn on the canvas, not as a `GlassPanel` each: the clock grid is 168
cells, and a shader pane per cell spends the frame on tiny squares. The cards
around the charts are real `GlassPanel`s over the page's own haze source, as on
Discover.

When `disableLiquidGlass` is on, the bars drop to plain solid tint (0.6, or 1
when selected), rims included, to match every pane next to them.

Stats and Achievements are **two pages under one glass pill**, not two tabs of
a Material `TabRow`; the pill is a pair of `GlassChoiceChip`s, as on the chart
page's view and compare switches.

**An achievement completed shows once, as a glass pill from the top**
(`AchievementUnlockedPill`): its icon in a gold ring, "Achievement unlocked",
its name and View, which opens Stats on Achievements. It is chrome: the mini
player's material, and a sibling of the app's haze source, as the DAC popup is.
`AchievementWatcher` is the only place an achievement is stamped (the Stats
screen reads its states), so none is stamped without its pill; only its first
check stamps what was already done quietly. Gold is for the ring and the icon
only: as text it does not read on light glass.

**Trypt Mania has a card of its own on the Stats page** (`TryptManiaCard`),
after Quality, and also under "no plays" when the range is empty: it counts all
time, from the saved runs (`TryptManiaStats`, read once by
`AchievementWatcher`), not the range. Whole songs only. Runs compare by grade or
percent, never score, which grows with the combo.

**Night is one window, 9 pm to 5 am** (`NIGHT_START_HOUR`, `NIGHT_END_HOUR`):
the Night owl listening type, the night share, the clock chart's Night row
and, for its after-midnight part, the Night Owl achievement. No stat has night
hours of its own.

**A song opened from another app ("Open with") plays at once and is offered,
not added** (`OpenedFilePill`): a glass pill from the top, the same chrome as
the achievement pill, with "Opened from another app", the title and Add to
library; a file that could not be opened says why on it. The song plays from a
copy in the cache and stays out of the library until Add (on the pill, or in Now
Playing's ⋮ menu while it plays) copies it to Music/Tryptify. A file that is
already a library song plays as that song, with no pill. Never route an unknown
VIEW link to the sign-in callback: `MainActivity` hands content and file links
to `OpenedAudioRepository`, and only `tf.monotrypt.android` links to Supabase.
### Trypt Mania

**The playfield is the mode's own; the menus are the app's.** `GlyphTheme`'s
near-black palette and the monospaced `GlyphTypography` are only for the lanes,
the HUD over them, the beat, lane and judgement colours, and readouts that
change while they are read. The music wheel, the selection, generation and pause
panels, Training Ground's controls and the results follow the theme: a top bar
with Back and `SearchAction`, `SearchOverlay`, wheel items of `materialSurface`
at `MonoDimens.listRowHeight`, `GlassPanel`s, `GlassPill` and `GlassChoiceChip`.
Text on a pane takes the glass's ink from `MaterialTheme`, never
`GlyphTheme.Paper`: white is wrong wherever the glass is light. An accent
written as text on the page goes through `menuAccent`, which keeps its hue and
moves it until it reads.

**While the mode is open, the app's colours are the picked song's.** The wheel
picks a song the player is not playing, so with two sources two covers coloured
one screen. `GlyphRoute` makes the selected song's cover (`gameplayCoverUri`)
the app's one colour source (`OverrideDynamicColorSource`, read in
`MainActivity` through `DynamicColorSource`) until the mode closes.

- The mode's screens take the accent through `AlbumTintScope`
  (`tintedByAlbum`), never a slot swap, so the menus keep their contrast floors.
  The ground is the theme's, or the tint's with "Tint the menus too" on. The
  playfield's own palette is untouched.
- The fade is the listener's blend capped at `GLYPH_COLOR_BLEND_MAX_MS`
  (0.5 s), and the gameplay background's cover dissolves at the same speed
  (`glyphBlendMillis`): at longer blends a colour arrived two picks late.

**The home panels' haze source is the page in every state**, the loading and
empty messages included, not the list alone: over a library still loading the
generation panel had nothing to frost and came out a solid slab. The selection
pills sit on `LocalBottomChromeNow` and add no navigation-bar inset: the nav
host already stops a pushed screen above the system bar, and counting it twice
floated them.

**The songs are on StepMania's music wheel, in folders, not in a list.**
`GlyphMusicWheel` over `GlyphWheel`: the sort makes the folders (Pack, the
default, is one per imported pack and one for the library), one is open at a
time, and the wheel wraps once it is longer than it is tall. A lone folder is
open already, and a search is one open folder of its results. A flat list left
hundreds of songs with nothing to jump between.

* The centred song's folder is always open, derived from that song, not only
  stored: stored alone, a song that changed folder (a chart made under the
  Mapped sort, a search closed, a pack import landing beside a lone library) was
  left behind a closed one, its panel and preview gone.
* The centred song is chosen after the wheel rests on it for
  `SAMPLE_MUSIC_DELAY_MS` (150 ms; StepMania's 250 read as slow), not as it
  passes. A folder stops the preview on the same delay, and resting again on the
  chosen song restarts it. The delayed choice is cancelled when the screen or
  the app is left, or it starts a looping preview behind the app.
* The preview loops on through Trypt Mania's menus: the main menu, the options,
  the leaderboard, Settings, Packs, Generate charts, and queueing a chart. It
  stops only for a run or the map editor (which play the song themselves),
  previews switched off, the main player taking the DAC back, and leaving the
  mode: the route's `ON_PAUSE` (`onBackground`), also sent when leaving for any
  other screen of the app.
* A preview fades in over 120 ms, and the player is built when the song list
  opens, not on the first song. A song's first preview waits 700 ms for its drop
  (`DropFinder` reads the whole song's loudness), then starts a third of the way
  in; the drop found after is the next visit's start.
* The picture behind the wheel (`GlyphSongBackdrop`, fed
  `GlyphUiState.backdrop`) is the song's chart background (`#BACKGROUND`), else
  its artwork, else nothing: a plain page with no scrim and no stand-in (a
  ranking grid was not liked).
  * A pack song's artwork is its own picture, else the cover inside its music,
    taken out once and kept (`GlyphPackLibrary`, `SongArt`). The player's own
    pack writes the cover beside each chart and names it (`#JACKET`), or a song
    charted in the app comes back with no picture.
  * It comes up with the preview, over `GlyphPreviewPlayer.FADE_IN_MILLIS`, and
    goes as it stops, for a folder too, over `STOP_FADE_MILLIS`; with previews
    off it follows the choice. It waits for its decode before fading up, so it
    never pops in.
  * It is inside the panels' haze source, under the wheel, with a scrim of the
    page's own colour so the rows read in any theme. The grid is still: anything
    moving under the frosted glass makes it re-blur every frame.
* The centre is reported by the item, not by its place: by place, a new list
  kept offering Play for the song that used to be there.
* A tap on the centre item opens it: a folder opens or closes, the chosen song
  goes to its options. A tap on a song away from the centre chooses it now.
* The selection panel is the centred song's and shows only once that song is
  the chosen one, and a panel fading out takes no presses: otherwise Play is
  offered for a song no longer in the middle.
* The wheel runs under the search bar and the panel's glass, its centre the
  middle of what they leave. The panel's room is kept while a song is chosen,
  whatever is centred, or the wheel rises and falls at every folder heading.
* It turns through `Modifier.scrollable`, never a raw drag detector: presses
  wait while a drag may be starting, and the tab bar folds as it turns, without
  which the mini player is unreachable with "Hide mini player when the nav bar
  shows" on. Items press with `bounceClick`, never a ripple.
* Up and Down turn it; Left and Right are left to focus, so a D-pad can reach
  the panel and the top bar. The items are not keyboard stops: the wheel is.
* The items move in `graphicsLayer` from one float position, and the glass's
  insets are read there too; a frame of a turn recomposes nothing.
* It swishes as the player turns it (`GlyphWheelSound`, Settings › More ›
  Wheel sound), never when a sort, a search or a folder moves it. The swish and
  the metronome are `USAGE_GAME`, on the media volume: as sonification, silent
  mode muted them.
* The selection is free pills of glass over the wheel, with no pane around them
  (it read as a slab): the difficulties on a line of their own, Train and Play
  under them (in one row a difficulty was cut in half). They do not repeat the
  card's name, tempo, notes, best grade or why a song has no chart: that took a
  third of the screen. They frost the wheel's haze source, their sibling.
* Trypt Mania keeps the tab bar and hides the mini player (`HideMiniPlayer`)
  for the whole route; the bottom insets follow.

**Charting by the minute is a menu pill and one screen.** "Generate charts"
sits under Multiplayer on the start menu as a `MenuPill` like the others, never
a button of its own style. It opens `GlyphChartingScreen`
(`GlyphScreen.CHARTING`), a pushed menu like Packs: a top bar with Back, the
theme's page and ink, `GlyphPanel`s.

- **Meter:** minutes left over minutes bought, an 8 dp track (`surfaceVariant`)
  with the share used in the accent, then the share and about how many songs are
  left. The fill turns `error` only when the minutes are gone: a second colour
  for "running low" made the bar look broken at every pack's end. With nothing
  bought the track is empty and the line says the first song is free.
- **Packs:** rows picked like radio buttons (`selectable`, a 2 dp accent border
  on the picked one), and one filled Buy button naming the pack and its price in
  dollars, which is what Creem charges everywhere. A pack with no product yet
  answers Buy with a notice panel, never a dead button.
- **Account:** `ChartingAccountStore` (Tryptify Cloud's
  `GET /v1/charting/account`), read when the screen opens and whenever it comes
  back in front (`LifecycleResumeEffect`), since a checkout opens in the
  browser. Signed out, the screen says so with Sign in, as Multiplayer does, and
  the free-song panel is gone.
- **History:** a song's line is a button (`HistoryRow`, an arrow at its end, the
  press in the row's own rounded shape) that opens the song list on that song,
  picked as by a tap on the wheel, out of any search (`OpenChartedSong`). The
  history knows only the title charted under, so the library's song of that
  title is taken, a charted one first; one no longer on the phone gives a notice
  and stays put. A pack bought takes no tap, with the arrow's room kept so the
  minutes line up.
- **Song list:** while the listener has minutes or their free song, Tryptify's
  server is first in both Fast and Slow (`RemoteStemAnalysis.plan`), reached
  through Cloud and never by an address of its own; the batch confirmation reads
  "Separating on Tryptify's server".
- **Charting now:** while the chart line runs it shows above the stats: the
  batch's count and one meter, each song in flight with its stage verbatim from
  the service, the waiting ones dimmed (eight at most, then "and N more"), and
  Cancel all. It reads the same `ChartQueueState` as the song list's generation
  panel, never a second count.

**Trypt Mania plays through the exclusive USB DAC, and the DAC has one
stream.** Its transport and its preview stay plain ExoPlayers, kept out of the
shared player on purpose, each with a `LibusbAudioSink` of its own
(`UsbGameAudio`), so with a DAC claimed both come out of it at the DAC level,
which the volume keys move as for the main player.

- **The stream is a lease** (`StreamLease`, `LibusbUacDriver.streamHolder`):
  the last player to start holds it, the other's writes, parks and flushes do
  nothing until its own next play. Starting a run or a preview pauses the main
  player (`PlaybackService` watches the holder) and nothing resumes it; play
  from the notification pauses the run and stops the preview
  (`GlyphViewModel.watchDacStream`).
- The game lets go by parking the stream, never stopping it: releasing the USB
  interface hands the DAC to Android's kernel driver and the main player's next
  start fails.
- A taken-over or fresh stream fades in over about half a second. The timing is
  untouched: the game's clock reads the sink's played frames.
- The metronome and the wheel's swish are raw AudioTracks and stay on Android's
  output.
- Each game player runs a `DspChain` copy of its own (the mixer, the Oxford
  Inflator, Compressor and Crossfeed, ReplayGain, AutoEQ and the Parametric EQ;
  never the taps, which show the main player's song), on either output. The main
  player's stages are never shared with it: they hold one stream's state.
- It follows the app's settings live: `PlaybackService` publishes a `DspSeed` to
  `UsbGameAudio` whenever a setting lands. The seed is read only while a game
  player is alive, or once when the next one starts (`LazySeed`), so a knob
  turned with the game closed costs the main thread nothing.
- A game song has no gain tags, so ReplayGain measures it as it plays. The
  engine's own latency (a few milliseconds for the Inflator's band split) is
  absorbed by the Sync tab's offset.

**Trypt Mania's Audio tab switches the app's own audio settings.** Settings
› Audio in the game has three `GlyphSwitchRow`s, AutoEQ, Oxford Inflator and
ReplayGain, and a line saying the main player follows them too: they are the
app's settings (`eq_enabled` with the system-wide correction cleared,
`InflatorEffect.effectIn`, `replaygain_mode` SMART or OFF), not a second set.
Switching the Inflator on also switches the DSP engine on (`dsp_enabled`),
without which the Oxford stages are bypassed. The tab's rows are string
resources in all eight languages; the tab labels stay hard-coded English.

Only while the game's sound is on Android's output (no DAC, or one that refused
its format) does `GlyphViewModel` tell `BypassVolumeController`
(`androidStreamAudible`), so `steersOutput` is false, the keys fall through to
`STREAM_MUSIC`, the media session reports a local device again, and the DAC's
glass pop-up stays away. Otherwise the keys step a DAC level nothing audible
follows.

**The card over the wheel reads the chart; it never grades it.**
`GlyphSongInfoCard`: DDR's Groove Radar, the BPM meter, the meter in stars and a
density graph, from `GlyphChartStats`.

- The radar is StepMania's own `CalculateRadarValues` over the song's length
  (rolls are not freeze, every off-grid row is chaos, voltage is a rolling eight
  beats); `GlyphWheelTest` holds each axis to hand-worked charts. With the wrong
  constants Freeze and Chaos read four times high.
- The difficulty number is the chart's own meter; nothing predicts one, and as
  text it goes through `menuAccent`.
- Every value moves to the next as the wheel turns or the difficulty changes,
  and snaps under reduced motion. The beat light follows the playing preview's
  beat and is still when nothing plays.
- The tempo shown is the song's `#DISPLAYBPM` when it has one (`???` for `*`),
  as the list and the BPM sort use: the timing's range showed a gimmick's one
  beat at 1500 as the song's tempo. Play keeps the real timing.
- The card is a `GlassPanel` floating over the top of the wheel, in one stack
  below the search bar with the chart progress and any error under it. The wheel
  runs the full height, its rows read through the glass, and its centre is the
  middle of what the stack leaves; laid above the wheel, the card had nothing to
  be glass over. Opening the search slides the stack below the bar. The wheel is
  never padded, only inset, so nothing clips at a line.
- The card is frosted as the player's sheet is (`GlassPanel(frosted = true)`:
  the whole of "Backdrop blur" and its tint, not the live lens's fifth and clear
  glass), so what is under it is soft colour, not text bent at its rim.
- The radar is drawn in a well sunk into the card (`glassWell`: darker than the
  glass, its far wall's shadow inside its top, its near lip lit), never on a
  second slab, a pane on a pane. The density graph has a shallower well.
- The five axis names use the theme's `labelSmall` face, small and spaced as
  small capitals, in `onSurfaceVariant`, never a bare `TextStyle`, which falls
  back to the system's sans. Each sits past its axis's tip with its near edge at
  the tip (above STREAM, beside VOLTAGE and CHAOS, below AIR and FREEZE); where
  the well is too tight it is pushed in over the web on a patch of the well's
  own floor, so the lines run under it, not through its letters.
- The meter is twelve stars cut through the card (`StarHoles`, the slab's
  `punch` with `punchThrough`), through the frost as well as the slab: an unlit
  star is a real hole with the page sharp behind it, its edge bevelled by the
  shader; a lit one is light coming up through it, white at its heart and
  blooming onto the glass. They light one after another as the meter changes.
  The holes are placed from the star row's position on the card, read when the
  slab draws; where the shader cannot run (`glassPunches` false) the stars are
  drawn as holes.
- The card is whole when the screen is 720 dp or taller, without the radar and
  graph from 600 dp, and gone below that (a phone on its side): whole at any
  height, it pushed Play off a landscape screen.

**The results lead with a ring, then DDR's evaluation, then timing.**
`GlyphEvaluationPanel`: the judgements as one ring, each arc its share of the
steps, around a glass disc with the grade and percent; then the judgement lines,
sliding in and counting one after another. A tap while they count shows them
all; after, a tap on a judgement lights its arc and puts its count in the
middle. The timing card draws a normal curve from the run's mean and spread, and
says it is a curve of those two numbers, not of the hits. It offers a correction
only from the recent runs' agreed lateness (`ApplyRecentTiming`), never from one
run. Every count keeps its spoken "Label: value", and everything lands at once
under reduced motion. The page paints the theme's ground under itself: it fades
in over the play, and none of that may show between its cards.

**The play is over the player's background, and only the play.**
`GlyphPlayerBackground`, under the playfield inside the TV shader (and the fail
shake), uses the player's own composables in its order, never a copy that
drifts: the album-coloured wash (`dynamicPlayerBackground`), the cover blurred
and darkened (`PlayerBlurredArtBackground`) and the glow (`DynamicAlbumGlow`).

- The picture is the song's album art, and the chart's own background only for a
  song with no art (`gameplayCoverUri`).
- Its colours follow the Dynamic Colors switch and the player's own together,
  read from the player's preferences (`GlyphViewModel.backdropLook`), never a
  second switch in the game; with either off they are the theme accent.
- Under the legacy player the cover is left out, as that player leaves it out: a
  full-screen blur under a playfield that redraws every frame is a cost low-end
  phones are spared.
- It holds still: the arrows are what moves. The ambient visualizer is not drawn
  here even when it is the player's background: its engine runs one view at a
  time (see "The visualizer has two compositions"), and the game's transport
  feeds it nothing. The arcade pad, speakers and lights once here were removed
  on request.

**The lanes have no grounds.** The playfield draws its notes, its receptors and
the receptor line over whatever is behind it, and no lane of its own: shading
every other lane cut the background into strips. So too in Training Ground and
the previews; the map editor's grid keeps its own, being a grid to place notes
on.

**A held hold is cut at the receptor, with its head on it.** Both engines pin a
held body's top to the receptor for the whole hold, pressed early or late
(`fillVisible`; held by `GlyphEngineWindowTest` and the native test); pinned
only before the head's moment, the body slid on past it. The playfield draws a
hit hold's head at the body's top, on the receptor while held and carried on
with the body once let go: hidden, the body's raw end showed. The body's short
last tile is its art cut to fit, never the whole tile squeezed.

**The run moves at its edges: in, on each step, and out on a fail.**

- **In:** while READY shows, the HUD drops in from the top, the field rises into
  place and the life bar fills to its start (`INTRO_IN_MILLIS`); a restart, with
  no READY, starts in place.
- **On each step:** the percent rolls to each new value; its spoken label is the
  real one. The combo pops on each step, harder at every fiftieth, and a broken
  one falls away in red. The judgement word has
  its own landing (see "A judgement lands, then holds and fades").
- **Out:** when the life bar empties the whole game picture shakes, hardest
  first (`SHAKE_MILLIS`). On Immediate the music stops, the field sinks under a
  red veil, FAILED lands on it (still, outside the shake, so it can be read) and
  the results follow (`FAIL_HOLD_MILLIS`). Pause does nothing then (Resume would
  restart the music under FAILED), nor do the lanes (a step would still be
  judged and counted). Imm. Continue shakes and plays on. Leaving or restarting
  cancels the hold.
- Under reduced motion the intro, roll, pop, fall and shake are skipped, and
  FAILED shows at once.

**A run ends when its song does, through stripes.** After the last note the
song plays on to its end (`playOut`); from a second after that note a tap skips
the rest. Then black stripes sweep in from alternate sides, each a little after
the one above, over a fade to black, while the music fades with them
(`GLYPH_END_WIPE_MILLIS`), and the results cut in from black. Every stripe is
shut when the wipe ends (`GlyphEndStripesTest`), or the field shows under the
results' first frame. A fail on Immediate leaves through the same stripes after
its hold. A room's run does not wait for the song's tail, since the room is
waiting on every phone, and an editor test play goes straight back to the
editor. Pause does nothing during the wipe. Reduced motion is the fade alone.

**Motion blur trails a note, it never blurs one.** Graphics › Motion blur, off
by default, from Off to Cinematic. A note's face is where its timing is read, so
the sharp note is drawn as always and a few faded copies of its art lie behind
it, in a pass of their own under every sharp note (drawn with each note, one's
smear lay over the next one's face). The native tracker (`cpp/motion`) measures
the field's scroll. A slider move must not undo three things:

- every level starts the trail equally opaque: a level changes grain and reach,
  not weight;
- the trail is capped at a share of the note's size, so a fast scroll makes a
  streak, not a second note;
- a frame's copies are budgeted across the notes on screen, so a dense chart
  gets coarser trails, never a slower frame.

A seek, a restart or a pause is a jump, not a speed. No trail on a held head (it
is still), under reduced motion, or while the song is paused.

**The TV shader is over the game, never over a menu.** `glyphTvShader`, off by
default, goes on the gameplay picture (the playfield, the judgements and the
HUD), Training Ground's playfield, the options' preview and the Graphics tab's
demo chart preview, and nowhere else. The pause menu is drawn outside it, in the
app's own glass. Android 13 and later; off where the app turns its blur off (a
low-end phone, or liquid glass removed), since it is a full-screen pass every
frame, and the setting says so. A shader the driver will not compile leaves the
screen plain.

**Except when the player asks for it everywhere.** Settings › Appearance ›
CRT effect, the tab's last setting and off by default, draws the whole app
through one of the same looks (`Modifier.tvShader` on the activity's root
surface, the CRT unless another is picked), with the same limits, and says when
this phone cannot run it. Pop-ups with their own window (a dropdown, a system
dialog) are outside it. Under it the game's own (`glyphTvShader`,
`LocalAppTvShader`) is left off: two would draw every scanline twice. It has
every one of the game's sliders, its own copy (`appTvTuning`, one line in the
settings store, synced). A drag moves the whole app live (`AppTvLive`, read in
the root layer's draw) and the store is written once, on release.

**The CRT look reads each TV pixel once.** Its glow and its sharp spread share
one read of each line's pixels (`glowLine`), and the sideways weights are worked
out once a pixel, not once a read: thirty-one reads with the glow on, eleven
without. A "simpler" `tri` plus `bloom` is forty-two reads and brings dropped
frames back, for a picture the same to within one step in 255.

**Chromatic shift and the two curves are the tube's glass, over any look.** A
second pass chained after the pattern (`TUBE_SHADER`), so the scanlines and the
mask bow with the picture; it runs only while one is above 0, and all start at
0. Each curve is an angle, 0 to 40°: "Curve, top & bottom" bows those edges and
"Curve, sides" the left and right, each `1/cos θ − 1` of the CRT shader's warp
(about 16° and 14° are its classic 1/24 and 1/32). The middle keeps its size,
the edges bow outward, the corners go dark. A line saved with the older single
Curvature slider is read as the two angles that draw the same tube. Chromatic
shift reads red and blue up to 3 dp either side of green.

**Zoom is the tube's picture-size knob, scaled after the bow** (`zoom`, 60% to
120%, 100% by default; `uZoom` in `TUBE_SHADER`, `zoomScale` in `tubeSource`).
The glass keeps its curve: under 100% the whole bowed edge shows with the frame
round it, over 100% the picture fills the corners a curve leaves dark. It is not
Bezel, which shrinks the picture before the bow. At 100% the shader's sum is
unchanged, and a line saved before Zoom reads as 100%, never 0; the built-in
looks leave it at 100%, so picking one never resizes the picture. It stops at
120%: past that the app's own edges, its tab bar first, leave the screen. Off
100% it counts as reshaping, so taps follow it, and like the curves and tilts it
cannot be linked to the music.

**CRT presets are one panel, in every place the CRT is set.** `CrtPresetsPanel`
sits in Settings › Appearance › CRT effect, the Lyrics FX tab and Trypt Mania's
Graphics, all reading one store (`CrtPresetStore`). The built-ins come first
(Default, then Arcade, Trinitron, Living room and VHS), then the user's own. A
chip is picked only when the look on screen is exactly it; a picked one of the
user's can be deleted. Picking one sets the look and every slider together, and
turns the effect on. Save names the look on screen; Export writes a `.crt.json`
file (type `tryptify-crt-preset`, the sliders in `GlyphTvTuning.encode`'s line);
Import keeps the file's look and applies it, every slider held to its range. The
built-ins' line counts follow the screen's height, since a TV pixel is a whole
number of the phone's own.

**The CRT effect has a default look of its own** (`CrtPresets.DEFAULT`, the
owner's tuning: the CRT look at a third of its strength, a full mask, bowed
glass with round corners, a thin frame, a little glare). Until a slider is moved
the app-wide effect is that look, and its Reset and every per-slider reset go
back to it. The effect itself stays off until switched on. Trypt Mania's game TV
keeps the shader's own numbers as its defaults; the Default chip is there too.

**Every CRT slider has its own reset** (`SliderReset`), beside its label or
reading: always there so the row never jumps, dimmed and inert while the slider
is at its default. It puts back that slider alone; the look's Reset button still
puts back all of them.

**The CRT effect draws over the whole app or the lyrics only** (Settings ›
Appearance › CRT effect › Draw over, `app_tv_target`, the app by default). Over
the lyrics it is handed down as `LocalLyricsTv` and put on the synced and the
unsynced lyric surfaces (`lyricsTv`), with the same look and sliders; a bowed
tube's corners are clear there rather than black, and taps are not bent.

**The lyrics are bent once.** While the CRT effect draws over the whole app
with a curve (`LocalAppTube`, `appTubeCurved`), the lyrics' own curve is left
flat in the player and in the Studio's preview: both was a bowl inside a bowl.
The angles are kept, and Lyrics FX says why they do nothing. The modifier stays
in place at 0° (see below), so nothing is inserted into the letters' copy when
the CRT's curve comes and goes.

**The Lyrics FX Studio's Lyrics tab ends with the CRT effect's controls**
(`CrtEffectSetting`, `CrtEffectControls.kt`): the same switch, look, Draw over,
sliders, Old TV look and Reset as Settings › Appearance, over the same three
preferences (`CrtEffectPrefs`, which both view models implement).

**Nothing appears or disappears inside the letters' copy while the lyrics are
up.** `captureLetters` records the lyric surface into a layer that both the
glass layer outward of it and the backdrop draw. A graphicsLayer inserted right
inside the copy (the curvature slider leaving 0 did it) is handed the glass
layer, which already holds the copy, without re-recording: each draws the other
until the render thread's stack runs out, a native crash with nothing in the
trace but `prepareTreeImpl`. So `lyricCurvature`'s layer is always there on
Android 13+ (flat, it sets no effect), and `captureLetters` ends with a
pass-through layout node (`CopyBoundary`), so any layer toggled further in gets
a fresh one. The Studio notes its tab and, while it is up, the preview's
settings in the crash breadcrumbs.

**A glass lens never reads a source it sits inside.** `liveGlassLens` draws
every Haze source's recorded content into its backdrop; a pane inside one of
those sources (the Stats screens' panels are inside the page they frost) would
record itself into itself: the same `prepareTreeImpl` crash, seen on device.
Under Haze 2 the lens takes its sources from `HazeInput.Sources` with the
default `HazeSourceSelection.Behind`, which leaves out every source the pane
sits inside. Never give a lens `HazeSourceSelection.All`: Haze 2 throws when a
selected source is the one drawing. A native crash's report names the screen and
the CRT setting (`CrashBreadcrumbs`), which a render-thread tombstone does not.

**The tube can be seen from an angle, in a frame: an old TV filmed from beside
it.** Tilt, sideways and Tilt, up & down (±30°) turn the picture and look at it
from 3.5 half-sides away, so the nearer side stands taller, fitted and centred
on the screen (`GlyphTvTuning.tubeView`). Bezel draws it smaller inside a dark
grey-green frame (clear over the lyrics); Rounded corners, Vignette and Glass
glare (a sheen and a streak on the frame) finish it. All start at 0, and taps
under the app-wide effect go through the same view (`tubeSource`, which the tube
shader's sum mirrors). Old TV look sets CRT-Royale and these, after the TRYPT
CORE videos (`GlyphTvTuning.oldTv`).

**CRT-Royale is its passes folded into one** (`ROYALE_SHADER`, its own program,
from crt-royale, GPL-2.0-or-later). The beams are its sampled generalized
Gaussians, three lines a pixel, widening and flattening as they brighten; the
mask is drawn (aperture grille, slot mask, its default, or shadow mask) instead
of read from its textures, and amplified by its mean so the light is kept; its
"fake bloom" lets bright parts glow through the mask; halation and diffusion are
a 13-tap blur; its border darkens the rim.

* Every slider's default is the original's value (`GlyphTvTuningTest`). Its
  lines start at the original's 480 down the screen, its triads at 2.5 dp.
* Along a line it reads the phone's own pixels, not TV pixels: a CRT's line has
  none, and the app's letters stay sharp.
* Its arithmetic was checked against a numpy copy on a player screenshot, and
  each program is compiled as GLSL before a build; neither replaces seeing it on
  a phone.
* It is the one look named after its shader, because it was asked for by that
  name.

For every look:

* Under the app-wide effect a bowed picture would put every button somewhere
  other than where it shows, so `MainActivity.dispatchTouchEvent` sends each
  touch (and its history) through the same warp (`GlyphTvTuning.tubeSource`,
  `bentThroughTube`).
* Every pattern is counted in TV pixels of a whole number of phone pixels
  (`GlyphTvTuning.pixelSize`), never a fraction. A 640 x 480 grid stretched over
  the window gave 5.775 rows a line on a 2772-row screen, beating as moiré. On
  whole pixels a smaller layer also draws the same pixel as the game.
* The CRT starts at the phone's own pixels, and its Pixel size slider lowers
  the density from there. At one and two pixels its scanlines have no gap to
  draw, and the slider's note says they show from three. The masks start at a
  monitor's pixel (1.6 dp), where a one-pixel line is still visible; Wave at
  the original's 480 lines, rounded to whole rows. Each look keeps its own size.
* A TV pixel the layer's edge cuts is read inside the layer, never as black: no
  dark rim, whatever the size.
* The sliders are the shader's own constants, not effects laid over it.
  Strength mixes the plain picture back in; Brightness gives back what the
  pattern takes. Scanlines, Mask, Glow and Sharpness are the CRT's
  ScanBrightness, mask levels, BloomAmount and FilterCRTAmount, their defaults
  the original's values exactly (`GlyphTvTuningTest`).
* The settings name each look by what it does, never by where its arithmetic
  came from, CRT-Royale apart (above).

**The mode opens on its menu.** `GlyphScreen.MENU`: Play and the map editor
both lead to the song list, Settings to its own page, and Back from the song
list returns to the menu rather than leaving the mode. The leaderboard returns
to whichever of the two opened it.

**The menu's three small pills put the icon over the name, and the name
shrinks before it is cut.** Map editor, Packs and Settings share one row, a
third of the width each, the name under its icon with `TextAutoSize` down to
9 sp and an ellipsis as the last resort. Side by side with `maxLines = 1`, a
wide font (or Width over 100%) cut "Map editor" to "Map" with nothing to say
text was missing. Play and Multiplayer have the width and stay side by side.

**Player options, Settings, the leaderboard and the results are menus, so they
are the app's.** StepMania's options and scoring, never StepMania's page: a top
bar with Back, the theme's page and ink, and Start on `LocalBottomChromeNow`. A
fixed dark page was the one dark screen in a light theme, its Start button under
the mini player and the tab bar where nothing could press it. StepMania's own
art (the grade, the judgement and FULL COMBO sprites) is fine on a card; its
colours as text go through `menuAccent`. Its typefaces belong to the playfield
(the HUD, the judgement and the combo), not the menus.

**A judgement lands, then holds and fades.** `GlyphJudgementFx` draws the word
up to 84 dp tall and 86% of the field's width, small pixel art enlarged
square-edged (`FilterQuality.None` under 64 px). Each lands larger than it rests
and springs back (1.45× for a Marvelous, 1.3× a Perfect or Great, 1.12× the
rest); a miss sinks and tips away instead. All of it is read in the layer, so it
redraws and never recomposes; with reduced motion it is still, StepMania's sleep
then fade. An imported theme's judgement cells are trimmed to their letters, at
import and as they load: a cell is often mostly empty, and the word came out a
third of its size.

**A choice of a few is `GlyphSegmented`, and the chosen one is filled.** A
`materialSurface` pill track with a solid thumb in `onSurface` and the chosen
label knocked out in `surface`; the options' and Settings' tabs are the same
control. Start (`GlyphButton(filled = true)`) and the one action of a panel that
must read as the action are filled the same way, and switches pass `onSurface`
as their accent. Never a selection told apart by an accent-coloured label: where
a theme's accent is grey, every selection read as disabled.

**Imported StepMania styles are baked into the game's own layouts, and change only the playfield.**
Trypt Mania › Themes (`GlyphThemesScreen`, a menu built like Packs: top bar,
`GlyphPanel`s, `GlyphButton`s) imports a ZIP, `.smzip`, 7z or RAR
(`StyleArchive`, the song packs' rules: nothing outside the folder, each kind of
file bounded; RAR through libarchive's BSD readers, `RarNative`, never unRAR's
code, whose licence a GPL app cannot ship). It finds the styles by StepMania's
own file names (`StepManiaStyleScan`), never running its Lua. At import, never
while playing, `StepManiaStyleBaker` turns them into what the game already
draws:

- **A noteskin** into the retro skin's layout: a PNG per lane and part and a
  `GlyphSkinManifest`, the Down arrow turned per lane, a quantized sheet a row
  per division, hold bodies and caps flipped, parts a variant lacks taken from
  the skin its metrics.ini falls back on (`NoteSkinResolver`). A part StepMania
  draws as a 3D model, like Opal's tap note, is the model drawn face on with its
  textures (`ModelSnapshot`), never the texture sheet wrapped round it, which is
  pieces, not a note. Every noteskin picker lists it beside the app's skins
  (`GlyphSkin.all()`); the options' three-way `GlyphSegmented` turns into the
  pause panel's `GlyphChipRow` only once there are more.
- **A theme** into the names `GlyphStepArt` loads (its judgement sheet, its
  combo digits and label, its font, a gameplay background, a hit and a miss
  sound), each standing in for the app's by name, so whatever it lacks stays the
  app's. It never reaches the menus: its font is the playfield's (the combo, the
  HUD), its background is behind the field only, dimmed.
- **An announcer** into a folder of clips per moment a run has
  (`AnnouncerEvent`).

Tryptify's own theme and no announcer are the defaults. Theme and announcer
sounds are game sounds (`GlyphStyleSounds`, `USAGE_GAME`) on Android's output,
not through an exclusive USB DAC. Every baked folder keeps a `LICENSE.txt`
naming its source: the art is its authors'.

**A theme brings what it ships, and the Themes screen shows the arrows.** A
theme's own `NoteSkins`, `Announcers` and `Characters` folders are imported too
(`StepManiaStyleScan`), and its `style.json` keeps their ids
(`StyleInfo.bundle`): picking the theme puts its first noteskin, its announcer
and its dancer to use, each changeable after, and its row says what it comes
with. Themes › Sizes scales the judgement, the combo (about their middles, on
their layers, so nothing reflows) and the dancer (from its feet) between half
and twice their size (`GlyphStyleSizes`). The Noteskins panel lists the app's
skins beside the imported ones, each over a strip of its four arrows
(`NoteSkinPreview`, the PNGs the field draws; none for the vector Classic).

**The StepMania Archive is browsed in the app, a tab per section.** Themes'
Browse button opens josevarela.net's archive (`StepManiaArchiveBrowser`, a
full-screen dialog like Packs' StepMania Online one, no JavaScript, only the
archive's pages) with a `GlyphChipRow` of its Themes, NoteSkins, Announcers
and Characters. A ZIP, `.smzip`, 7z or RAR link tapped is downloaded (https
only, a few redirects, `GlyphStyleLibrary.importUrl`) and imported in the
background. The site's phone stylesheet hides the third column of its download
tables, which on NoteSkins is the name, so the browser fetches `theme.css`
itself and adds one rule showing it again on those five-column tables only. The
chips follow the page, wherever the site's own links went.

**A character dances off the field's frame.** An imported StepMania character
(MilkShape's text model, read by `Milkshape`, posed by `CharacterPose`: rigid
skinning, a dance's keys on the rest pose by bone name) is drawn by
`GlyphCharacterRenderer` on a background thread, 30 times a second, into a
240×320 picture of its own (three, taken in turn). The playfield draws only that
picture, behind the field and over the background. Characters carry no moves:
each points at the archive's shared DDR PC moves ("Animation + Helper Bones") by
file name. Importing a character fetches them when the phone has none, and the
Characters panel offers them with a button otherwise. `StyleArchive` takes
`.bones.txt` up to 8 MB (at 1 MB, four of the seventeen dances were dropped),
and the renderer reads only the few moves it is about to dance.

**The dancer dances on the beat, as DDR's do.** `DancerChoreography` locks
every move to the song's beat, read from the field's clock
(`GlyphTiming.secondsToBeat`) once a frame. The DDR PC moves are cut in measures
of 61 frames, so a beat is 15.25 frames and every move lasts whole measures:
frame = beats into the move × 15.25. StepMania's way, only speeding its dancers
with the tempo (0.75× at 60 BPM to 1.5× at 300), drifts off the music. The
dancer warms up until the measure of the chart's first note, then dances. Each
move plays through, and the next, picked at random, starts on the following
measure, blended in over half a beat. Once the run fails it rests, and a pause
holds it. The camera works like StepMania's DancingCharacters: every two
measures it cuts, two times in six to a sweep (from ±45°, round by up to 60°
more), otherwise to a still angle (0 or ±35°), and it spins at 40°/s through a
stop. Characters face MilkShape's −Z, so they are turned round to face the
player.

**The options' preview is the game's playfield, not a picture of one.**
`GlyphPreviewField` draws a real engine played by `GlyphAutoplay` with the
player's modifiers, following the song preview's own clock when it plays, and
`GlyphPlayfield(preview = true)`: a preview never releases the game's rasters
(it can share the screen with the game for a cross-fade), draws nothing rather
than a fallback square for art that is not warm, and closes its engine on
dispose. The menu's backdrop is the same field on `GlyphDemoChart`, whose loop
is seamless, faded out before the buttons. It scrolls at the game's scale
(`GlyphPlayfield(gameScale = true)`): the distance a note travels in a run on
this screen, shrunk like its notes, so the field is a cut of the real one.
Fitted to its own 220 dp, C600 crawled like a C150.

**Keyboards play through `glyphKeyboard`.** The play and training screens hold
focus themselves so a hardware keyboard needs nothing to tab to; a key is
judged at its event's own time, its repeats are ignored, Escape pauses, and
Back is never bindable. In the map editor the arrows only move the playhead,
even where they play the lanes in a run. Like the playfield, the editor runs
without the tab bar and the mini player.

**Held sideways, the lanes are a centred column.** Portrait gives the four lanes
the whole width; in landscape that ran each arrow over the HUD. There the lanes
take `landscapeFieldWidth` of the width (40% by default, 25% to 100% in Settings
› Graphics), centred, on whole-pixel lanes (`GlyphFieldBounds`), and the
receptors sit 64 dp from the bottom instead of 96. Gameplay and Training Ground
both lay out through `glyphFieldColumn`. The touch zones follow the drawn lanes
(`glyphLaneSpans`), and the screen either side belongs to the outer lanes, so a
thumb at the edge still presses Left or Right; the hitbox setting makes gutters
between lanes, never at the screen's edge. Scroll speed measures the field's
height, so the width does not change a note's time on screen. Previews keep
their own layout.

**Auto play is said, and never kept.** Player options › Judge › Auto play lets
`GlyphAutoplay`, the previews' own hands, play the run: touches are ignored, the
HUD carries an AUTO tag beside the scroll mode, and the results say the run is
not saved, because nothing is (no score, history, ghost or leaderboard). It is
off in a multiplayer room, where it would post a perfect score to everyone, and
never saved between sessions, so it cannot stay on unnoticed. When the engine is
set up again (a run's start, a training loop armed) it joins where the engine is
(`GlyphAutoplay.syncTo`), never resets it, which would widen a loop's window to
the whole song.

**Your pack and imported packs never share a folder.** Packs › Your pack
refuses a folder an imported pack is linked from, and linking refuses Your
pack's folder, each with a toast and the Packs message. A setup that already
shares one says so in `error` in the Your pack card (`GlyphPacksUi.folderShared`)
until the folder is changed. Shared, "Stop saving" gave back the folder's grant
and the imported packs lost their music and pictures; `OwnPackStore.forget`
also keeps reading a folder a pack still uses.

**Racing your best is the room's board, with two cards.** Player options ›
Judge › Race your best (on by default, kept between sessions) puts the
multiplayer board (`RoomLeaderboard`) on a solo run: you, and this chart's best
full run of the difficulty as it stood at this point of the song. That run's
ghost is replayed through the same `GlyphScore` a run is scored by
(`GlyphGhostRace`), so it ends on the score its results showed. Only a scored
run of the whole song races: never in a room, Training Ground, auto play or an
editor test. The store keeps the ghost of each difficulty's best as well as the
latest (`withOneGhost`).

**Tap to sync is heard, never seen.** The pad in Settings › Sync does not
flash, pulse or count with the click track: a player who follows a flash
measures the screen, and the offset is for the sound.

- The track plays through the game's own transport and each tap goes through
  `touchNanos` and `positionAt`, as a lane press does, so the reading is what a
  run would judge; never a separate timer.
- At 140 BPM a beat (428 ms) is shorter than Bluetooth's lateness can be, so a
  tap is never matched to its nearest click.
- Every tap counts from the first, and the beat's phase is read from all of them
  together. The first tap only says which click they answer (a reaction to the
  first click, up to 450 ms after it, or a tap in time on a later one), and the
  reading leaves it out (`GlyphTapSync`), up to 500 ms. Never anchor everything
  on the first tap: it is a reaction, and one a normal 260 ms late threw the
  second tap away and could read a whole click off.
- "Could be one click off" is said only when the taps fit two clicks.

**The offset is the output's, and the whole app's.** Trypt Mania's audio offset
is the Bluetooth sync of the output playing now (`OutputSync`, kept per device
by `OutputId`, a device's own before its slot's, on this phone only). The Sync
tab says which device it saves for; Settings › Audio › Bluetooth sync shows the
same value with a 5 ms nudge and Measure, which opens this tab and leaves the
mode when it closes. The lyrics (`LyricClock`), every visual link driver and the
visualizer's bus wait the same amount (`LocalOutputSyncMs`,
`OutputSyncRepository.delayMs`): one number per device, never three that drift
apart. The old lyrics and visualizer sliders are a line pointing here. Both
nudges, the Sync tab's `GlyphStepper` and the Bluetooth sync row's, keep
stepping while held (`Modifier.holdToRepeat`: after 400 ms, faster as the hold
goes on, cancelled by sliding away). A short press is still one tap with its own
feedback, and a hold that stepped adds no click on release.

**Charting is a line, and a batch is asked before it starts.** Generate puts
the song in `ChartQueue` and never cancels the one being charted; while a song
is in the line its button says Queued or Charting… and cannot be pressed twice.
A folder heading centred on the wheel shows one pill, "Chart N songs", in the
selection's place, and the ⋮ menu has "Chart every song without one". Both open
`GlyphBatchDialog` first: how much music, and each mode's time and cost, Fast
(GPU) and Slow (CPU), from what the servers have shown (`ChartPace`); asking a
sleeping GPU would wake it and bill its idle minutes. The wheel keeps the pill's
room while any folder has a song to chart, not only while a heading is centred,
so it does not rise and fall. The generation panel counts a batch ("3 of 12
charted") with the song in flight under it, and its button cancels all.

**Every song menu offers Play in Trypt Mania.** `TrackContextMenu`, wherever it
is opened, has the item with the noteskin's own arrow, hollow, turned to point
up and right (`TryptManiaArrow`), one colour so it takes the menu's tint. The
action comes from the app's root (`LocalPlayInTryptMania`) and is read where the
menu is asked for, not inside the overlay, whose host may sit outside what the
root provides. Trypt Mania takes the request when it is up, finds the song by
its file, its download or its name, centres and chooses it, and makes its chart
when it has none; a song not on the phone, or not an MP3 or FLAC in the library,
says so.

**Back in a run pauses it; Back from the pause leaves.** Quitting on the first
Back threw a run away to a stray edge swipe; the pause panel is where "Quit to
songs" is. On the home screen Back closes the search, then an open folder,
before it leaves the mode.

**Multiplayer is a room, and the room is where a song is picked and where
it ends.** `GlyphMultiplayerScreen` is built as the Packs page: a top bar with
Back, glass panels down a scrolling column, the tab bar kept. Before a room: the
open rooms, a code to join by and a room to make. In one: the code (large,
monospaced: it is read out and typed), the chart the host picked, every player
with whether they have the song and are ready, Ready, the host's Start, Leave,
and a line of chat.

* Players are accounts. Signed out, the page is one panel saying so with Sign
  in, which goes to the app's account page (`onSignIn` from the nav host); there
  is no guest play, and other players see the account's name. The server checks
  the token; a refused hello is shown once and not retried.
* The host picks from the song list in `GlyphSongListMode.ROOM`: the same wheel,
  titled for the room, with the difficulty chips and one pill, Pick for the
  room; no Train, no mods. The chart's text travels with the pick, so every
  phone plays the host's notes and needs only the song: the same chart by hash,
  else a song of that title and artist (or title) within two seconds of its
  length. The lobby shows who has it; Ready is enabled only with the song. Back
  from that list returns to the room, not the menu.
* A song can be passed round the room (`RoomSongShare`), on a rooms server that
  can: its welcome hands the phone a key, and without one nothing of this shows.
  Nor does any of it while a song plays.
  * While someone is without the song the host has Share the song with the room,
    which uploads its file as it is (`RoomClient.shareSong`). A file bigger than
    the server takes (its info's `maxSongBytes`, 99 MB) goes up as an Opus copy
    at 320 kbps (`ShareSize`, `ShareShrinker`, the owner's rule), its making
    shown as Making the song smaller to share with its own percentage before the
    upload's. With no Opus encoder (before Android 10), or a copy still too big,
    the file goes up as it is and the server's refusal shows.
  * Once it is up, a player without it has Get the song with its size, which
    fetches it (`fetchSong`) into the cache, plays from that file and readies
    them in one tap (`haveAndReady`, in that order on the socket, since the
    server refuses a ready without the song). Until then they are told to ask.
  * Progress is a bar with its percentage, a failure the server's own reason.
  * A fetched song is the room's, not the library's: kept only while the room is
    on its chart and cleared on leaving. Its runs, like any of a chart this
    phone does not have, never count against local scores.
* The server names the moment; READY, GO! counts down to it, however long that
  is. A room's song waits for nobody: the pause panel opens over the running
  song, for Quit (to the room, as it says), and offers no Restart. An empty bar
  is a fail in the ranking, never a stop.
* A room's run has a live board down the left (`RoomLeaderboard`,
  `roomBoardRows`): a card per player with place, name, score and combo, best
  first, a failed run under every live one, a tie kept in the room's order so
  cards do not swap back and forth. This phone's card is lit and outlined; past
  the cards shown (five upright, where the lanes take the whole width, eight in
  landscape) it is pinned last with its real place. The board is centred on the
  left edge, where arrows are in flight, never at the receptors. When a place
  changes the cards slide to their new order and the one that climbed glows
  green with a rising mark; both are a layer's translation and a drawn fill, so
  the board recomposes only as scores arrive (four times a second), each score
  rolling up in its own scope. Reduced motion: the cards jump, nothing glows or
  rolls.
* The results page of a room's run has the room's panel (the ranking once
  everyone has finished, the scores as they stand until then) and one way on,
  Back to room. A run of a chart this phone does not have is sent to the room
  and not saved against the local scores.
* Back in a room leaves it; Back from the rooms screen closes the socket, and
  with it any room this phone was in. **A listening party is the exception**
  (below): its socket is its own (`PartyClient`, never `RoomClient`), Back from
  the party screen leaves the party on, and only Leave the party ends it.

**A paused run's field stops drawing once it is still.**
`GlyphPlayfield(running = …)`: paused, its frame clock runs until the last flash
and combo burst have faded in real time, and starts again on Resume; otherwise
every frame is redrawn, the CRT pass included, over a picture nobody can see. A
room's run passes true under its pause panel; previews always run. The life bar
throbs and shimmers only in danger or full; the song card's beat light runs only
while a preview plays. The dancer holds whenever the run is paused, a room's
pause panel included: `GlyphDancer` reads no beat each frame and
`GlyphCharacterRenderer` sleeps on the paused state until Resume. A new picture
only redraws its canvas, never recomposes it.

**The field's art is warmed once per size, skin, glass and set of note
divisions, and drawn by place** (`GlyphFieldArt`). The game keeps its own size
(`releaseImagesExcept`) and drops the rest, so a restart draws what it has.
Only drawn art is warmed (`GlyphAssetCatalogTest`), a fallback is one shared
bitmap, and the rasters go when the route leaves composition.

**The CRT programs are compiled once and shared by every layer.** `tvLayer`
sets every uniform of a program before making its effect. A new uniform must
be set there on every pass.

**Out of sight and not in a room, the rooms socket closes, and opens again on
return; in a room it stays open**, since a dropped socket loses the seat.

### Tryptify Connect

**The Devices button sits in the player's top bar, left of the output
(headphones) button**, white like its neighbours; `DevicesOther` while another
of the listener's devices is online, `Devices` otherwise. It opens
`ConnectPanel`, a pane of the player's own glass through `MainPlayerScreen`'s
`overlay` slot, like the Speed panel and the audio tools: never a dialog or a
`ModalBottomSheet` (see Glass), swiped down or Back to close.

* Top to bottom: the grab handle and "Tryptify Connect"; when another device
  plays, "Playing on …" (or "Last played on …" once it is gone), the song, its
  timeline (a Slider with elapsed and total time, moving in step; a drag seeks
  that device), its Previous, Play/Pause and Next, and Play here, then that
  device's volume; then the devices, this phone first, each a list row
  (`MonoDimens.listRowHeight`) with "Play here" or "Play there" when the music
  can move to it.
* **The volume slider is the other device's, and is there only when that
  device says its volume** (`ConnectNow.volume`, 0 to 1) and is online. An app
  before 1.9.60, an equally old browser page and a phone whose volume is fixed
  say none: no slider, never a dead one.
  - Every step of a drag is sent (`ConnectController.remoteVolume` keeps to ten
    a second, the room's limit, and always sends the last). Let go, the thumb
    stays for a moment, then shows that device's own word, because a phone's
    volume has steps.
  - **The phone's volume keys stay the phone's own** (the owner's choice): they
    never steer another device.
  - What this phone says and sets as its own volume is `DeviceVolume`: the
    exclusive USB DAC's level while the DAC carries the song (Android's volume
    steers nothing heard then), else Android's media volume. Another device's
    command sets it with no system panel popping up.
* Its text and icons are the glass's ink (Text on glass): the playing device
  is said in words ("Playing"), never by an accent colour.
* **The player follows another device, as Spotify's does: the full player
  and the mini player alike, by one rule.** While this phone plays nothing (or
  is paused) and another of the listener's devices plays, the player is that
  song's: its cover, title, lyrics (in step, word by word), like, timeline and
  length, and Play/Pause, the skips, the cover's swipe and the scrubber steer
  that device. It keeps following when that device is paused, and lets go when
  this phone plays or that device goes; a device found paused is not followed.
  The rule is `ConnectProtocol.follows`, kept by `ConnectController.followed`;
  `PlayerViewModel.followed` is the one switch both players read, and while it
  is set `currentTrack`, `isPlaying`, `positionMs` and `durationMs` are that
  device's (playing itself reads `queueManager.currentTrack`, never these).
  - The position is worked out from that device's last word and the server's
    clock, as often as the phone's own is read, and only while a screen is up.
    Nothing is sent to keep it moving.
  - In the full player the place in the queue ("3 / 12") reads "Playing on …",
    and no neighbour covers ride in on a swipe: that song is not in this
    phone's queue. The swipe still skips there. The mini player says it on its
    artist line, "Artist · Playing on …" (`shownPlayingOn`).
  - A tap on a song of the phone's own shows that song at once
    (`showOwnWhileStarting`), not the other device's until the audio starts.
  - A seek is shown where it was let go until that device answers, three
    seconds at most.
  - A file that lives on that device (`src` "local") is shown and steered, and
    found lyrics by its name. It cannot be liked from here, since its number on
    this phone is made up; a toast says to like it there.
  - Never open the Connect panel by itself over the player: the player is that
    song's player.
  - **Screens that work on the phone's own audio never follow.** The lyrics
    editor (`LyricsEditorViewModel.track` is `queueManager.currentTrack`) and
    the Discover deck's preview read `PlayerViewModel.ownCurrentTrack`,
    `ownIsPlaying`, `ownPositionMs` and `ownDurationMs` and call
    `togglePlayPauseHere` and `seekHere`. With the followed song's position they
    would stamp one song's lines with another's clock, and their seeks would
    move the other device. For the same reason Edit lyrics is left out of the
    player's ⋮ while a song is followed. A new screen that stamps, records or
    seeks by the player's position must choose which of the two it means.
  - A paused phone never says its state while another device plays
    (`ConnectController.send`): the room refuses it, and noting it here would
    make the phone forget what it follows.
* What it says once ("Now playing on …", "Playing here, from …", "… started
  playing, so this phone paused") is a toast, and only while the app is on
  screen.

### Listening party

**A listening party is the song first** (direction A in
`docs/plans/listening-parties.md`). `PartyScreen` is a pushed screen, reached
from the Account page's "Listening party" row (its mark is `ListeningPartyIcon`,
two listeners and a note), and keeps the tab bar and the mini player like any
pushed screen. At a party it is, top to bottom:

1. a top bar with Back, the party's name, "Hosted by … · code …" and Invite;
2. the listeners' avatars, "N listening · N on the web" and the dot that says
   how this phone is doing (In sync, Catching up, Paused by the host, …);
3. the cover large, the title, the artist and who added it, the progress (a
   Slider for the host, who seeks for everyone; a bar for the rest);
4. the host's Play/Pause for everyone and Skip, everyone else's Vote skip with
   the count;
5. Up next with who added each song and Shared, Uploading N% or (this phone's
   own, too big to go up as it is) Making it smaller N%, and Add song;
6. the chat, a panel right under Up next: every line, newest at the bottom, and
   the field to say something;
7. the switches for this phone (Share songs, and which goings-on are notified);
8. Leave the party, and for the host End the party for everyone.

* Colours, type and glass are the listener's own. The demos' purple and
  Orbitron were placeholders; the website (demo D, served by the rooms server)
  keeps its own look, and the app's screen never copies it.
* The chat is part of the page, a Material 3 panel like the others. Never a
  sheet over the page, glass or `ModalBottomSheet`: a floating glass one covered
  Up next and the switches. A long chat scrolls inside its panel (at most 280 dp
  tall), held at the newest line. The pills on the page frost the page's ground,
  a source of their own, never the page they are on.
* Up next's rows are list rows: Material 3, `MonoDimens.listRowHeight`. The
  Add song page is `SearchOverlay` + `GlassSearchBar` over its results, as
  every search bar is: songs on this phone first, then the catalogue.
* Back from the party screen leaves the party playing, in the background too.
  The notification and the lock screen are the player's own, because the party
  plays through it (`PartyController`, a MediaController and QueueManager). The
  host's pause from the notification pauses the party; anyone else's pauses only
  their phone, and the screen offers Back to the party. A song played from
  elsewhere in the app leaves the party playing without this phone, said the
  same way.
* "Add to party" is in every song menu while a party is on, given at the root
  (`LocalAddToParty`) as "Play in Trypt Mania" is, and absent otherwise.
* The host's options live where the people are: a tap on the listeners opens
  Who's listening, where the host taps someone else's name for Make host and
  Take out of the party, in place under the name. A website guest gets no Make
  host (a guest has no controls, and the server refuses it). End the party for
  everyone is asked twice, in place: the first tap only opens a panel saying
  what it does, with End it and Cancel. Neither is a dialog (another window, and
  opaque; see Glass), and ending a party is never one tap.
* An invite link (`https://tryptify.com/party/<code>`, a translated page's
  `/de/party/<code>`, or an older app's link on the rooms server) opens the
  party screen, which joins the code at once when this phone is at no party. At
  another party it asks first, in place at the top of the room ("You're invited
  to party …", Join and Not now), never a dialog and never by leaving on its
  own. Signed out, the code waits in the Join field. Only the code is taken from
  a link, and an `/api/party/…` address is never one.
* A shared link from TrypT-hifi's share button
  (`https://tryptify.com/listen/<source>/album/<album>[/track/<track>]`, on
  tryptify.com or www.tryptify.com only) plays at once, with no screen and no
  question, from whichever service this phone has (SharedLinkResolver):
  - the album from the catalog named in the link (an id is never tried in
    another catalog, ids overlap); else the same recording on Qobuz by the
    link's ISRC; else the song, or album, by title, artist and length on TIDAL,
    Qobuz and Deezer, matched as a listening party matches a song;
  - the song plays as tapping it on that album's page does, carrying on through
    the album; an album link starts at its first song. Song radio stops first,
    as for an opened file;
  - once only: rotated or reopened from Recents, it does not play again;
  - when no service here has it, a toast says so and names the catalog it came
    from; nothing else changes.
* Share link makes the same link here: in a song's menu (beside Share file,
  wherever Share file is), in the player's menu (beside Send file) and as a
  button in an album page's row (beside Download). It names the song's own
  catalog and album there. A TrypT-hifi this phone has added signs it when one
  answers (the one serving that catalog first), so its page shows the cover and
  Discord plays a preview; else it is made here, unsigned, and still plays. It
  goes out through Android's share sheet as text. A local file, a music server's
  song, a collection or a radio station has no catalog to link to: a toast says
  so and points to Share file.
* The host's speed is the party's, and at a party it is always vinyl style: the
  pitch rides the speed, whatever the keep-pitch switch says (the owner's call).
  The host changes it with the app's own speed control, and every phone and the
  website play at it. No setting is written: `SpeedOverride` stands in for the
  speed and the switch on every phone at a party, the host's too, and they are
  back the moment the party is over. Off 1×, the progress row says the speed
  between the times ("1.25× · vinyl").
* Many songs go in at once, while a party is on: the party's glyph in every
  multi-select bar, and Add all to party in a playlist's and an album's action
  row (`LocalPartyAdder`, null without a party, like `LocalAddToParty`). They
  join the queue in the order given (`PartyController.addAll`), one after
  another, never racing each other.
* Anyone at the party with the app shares their own songs that are files on
  their phone (Share songs, on by default): one upload at a time, in queue
  order, tried three times. A file bigger than the server takes, or than what is
  left of the party's room, goes up as an Opus copy at 320 kbps, made once
  before the tries and deleted after; where none can be made, or it is still too
  big, the file goes up as it is and the server refuses it (not shared). A song
  that came from search says which catalogue song it is
  (`PartyMatch.catalogId(source)`) and carries its cover, so other phones and
  the website find that very recording.
* Away longer than the seat is kept, a phone joins its party again by its code;
  it never lands at another party.
* While a party is on, the phone stays at it in the background, playing or not:
  `PartyService` is a foreground service with its own quiet ongoing notification
  ("Listening party connection" channel), started when the party begins and
  stopped when it ends. Only the listener's own press is the party's pause; the
  player stopping for a call, headphones or the app being closed never pauses
  the party.
* Website guests can add songs from the catalogue (the rooms server's
  `TRYPT_HIFI_URL`), shown like any other with "added by" the guest's name.
* The server's own chat lines (joined, left, added, skipped, now the host)
  arrive as kinds and names and are said in the listener's language; only what
  people type is shown as typed.

### Spotify library

Settings › Connections groups Spotify setup, read-only sign-in, sync and file
import together. File import is also available from the playlist creation
dialog. Preview the selected ZIP, CSV or JSON before storing anything. An
identical export is a no-op. Disconnect keeps the library. Removing synced
data is a separate confirmation. Greyed tracks have no confirmed match.

### Discord presence

Presence uses the Social SDK and the signed-in Discord app on this phone.
Settings › Connections › Discord is available in builds with the private
Android AAR. Show the presence switch, public Application ID and animated
badge. The ID starts with Tryptify's built-in value, and clearing an override
restores it. Never request a user token or a channel for uploads. A change to
these settings refreshes the current song and play position immediately. If the
window opens after playback starts, retry the card then. Connection errors
appear below the switches.

The activity is named "Tryptify" in the bridge (`SetName`): the SDK fills the
name from "the current game", and with none a card read "Listening to Game". The
SDK says it overwrites the name; whether naming it holds on a phone is to be
seen. Discord does not show a card's buttons to the person whose card it is
(reported by many presence tools, not confirmed here): check the button from
another account.

The card's one button is "Play on Tryptify", to the song's tryptify.com/listen
link (`ShareLinks.linkFor`, the link a share sends, made with no network call on
every song): it opens the song in the app where installed (a verified App Link)
and on the website otherwise. A song with no link (a file of the listener's own,
a music server's song, radio) has "Get Tryptify" to tryptify.com instead.
Discord refuses a button address over 512 characters and the whole presence with
it, so a longer link loses its query, which only carries the title and artist
(`DiscordSocial.buttonUrlOf`).

The SDK takes pictures as plain public https addresses: the cover and the badge
go as they are (`DiscordSocial.activityFor`, `DiscordSocialTest`). A song whose
cover is only on the phone (a file of the listener's own, a music server's song,
one with no cover) gets the same song's cover from online, held to the match
"Find album art" uses (`AlbumArtFinder.publicCoverUrl`, `ArtMatch`): TIDAL, then
Qobuz, then Deezer, the same title and artist within 5 s of the length. No sure
match, no cover: never a guess. It is neither downloaded nor kept, and the file
is not touched; each song is looked up once a session, and a card waits at most
5 s for it (`PublicCovers`, `PublicCoversTest`). The phone's own picture is
never uploaded.

### Frame rate limit and FPS counter

**The limit is a slower frame clock, and the listener's own refresh-rate
vote.** Settings › System › Performance › Frame rate limit (Max, 30, 45, 60, 90,
120; per device, not synced).

- It puts the activity's whole composition on `CappedFrameClock`, the display's
  clock with `FramePacer` keeping only the frames due: every recomposition,
  animation and `withFrameNanos` loop, Trypt Mania's playfield included, moves
  on at most that many frames a second, and with nothing changed nothing is
  redrawn.
- A limit below Max also sets the window's `preferredRefreshRate` to the slowest
  of the display's rates at the current resolution that holds it
  (`FrameRateLimit.applyTo`, `refreshRateFor`): the rate alone, never a mode id
  or a resolution. With the clock alone, an LTPO phone's panel stayed at 120 Hz
  and the window drew 120 fps at "30". At Max the window holds no refresh-rate
  or resolution vote (MainActivity says why).
- A due frame runs inside the display's own frame callback, so what it changes
  is drawn on that frame. Each kept frame books the next one interval on, so a
  limit the panel does not divide (90 on 120 Hz) averages out to it, and a stall
  starts afresh rather than catching up. Touch input still arrives every vsync.

**Every redraw is held to the limit at the root, whoever asks for it.** Things
that ask for a frame outside the clock (a value read while drawing and written
from an audio tap or the player, a TextureView's new frame, a library's own
layer) kept the window drawing on every refresh. So the activity's root view is
a `FrameLimitedLayout`: a child's redraw request that comes before the next
frame the limit allows (`FramePacer`, the clock's own pacing) is held and passed
on in that frame's animation pass, with everything asked for meanwhile. At Max
it passes everything at once. A plain FrameLayout there brings the 120 fps at
"30" back.

**Nothing that keeps time counts frames.** Every animation measures the time
between its frames, so a slower clock keeps its speed. The kick pulse, whose
decay and cooldown are tuned per 60 fps frame, raises each rate to the frames of
60 fps a frame stood for (`KickPulse`). Trypt Mania's judgement never follows
the frame clock: the audio clock, the 8 ms tick and the touch timestamps place
every note, so a limit never costs a judgement.

**The FPS counter counts what reached the screen.** `FpsCounter` counts the
window's frame metrics each second, in brackets the frames the app's clock moved
its animations on (`FrameRateLimit.composedFrames`), beside the display's
refresh rate and the limit: a window drawing more than the bracket is drawing
for something outside the clock. An app at rest reads near 0 (its own update is
one frame a second). It is drawn over the CRT's layer, not in it, and takes no
touches. The visualizer's surface is not the window's and keeps its own counter
(Settings › Visualizer › Show FPS).

### Send logs

**Send logs is the last row of Settings › System, and the row sends nothing.**
It is the one row there that takes anything off the phone, so it sits under
everything else in Diagnostics (`SendLogsRow`). Tapping it opens an opaque
`AlertDialog` (a dialog is opaque; see Glass) that says what is sent
(`settings_send_logs_warning`: the log, the account, the phone, the versions,
how the app last closed, what is taken out, what may still be in it, how long it
is kept and who reads it) over an optional note. Only its Send button sends. Do
not send from the row, do not add a "don't ask again", and do not shorten the
warning to fit: it scrolls.

Signed out, the row says so in a toast and opens nothing. While a log is being
sent the row's second line says so and the row takes no tap. Each outcome is a
toast, said once, and the note is kept until a send succeeds.

### First-run setup

Setup (`ui/onboarding/OnboardingScreen.kt`) keeps the app's own look: progress
dots, the step sliding in, a heading and a line under it, the rows as
`materialSurface` tiles like every list row, and one pill button pinned at the
bottom with Back under it. Do not bring back the player-screen redesign (a cover
per step, a glass sheet, a step tab bar): the owner turned it down as too far
from Tryptify's design. There is no welcome screen: it opens on Permissions, and
the copy is plain and formal (the owner asked for both).

- **Every step is optional.** Folders does not block Continue: with no folder
  the first scan covers the whole device, which the Folders hint and the Ready
  summary both say. "Skip setup" finishes at once, and `completeOnboarding` runs
  `ScanWorker.enqueue` either way.
- **Sources save nothing by themselves.** Switching on Music server, Tryptify
  Cloud or TrypT HiFi sends the listener to Settings › Connections when setup
  ends (`landingRoute`, by `settingsTabIndex("Connections")`, never a literal
  index), where each one is set up. Nothing on lands on the library.
- **Notifications are asked here** (Android 13+), so MainActivity's prompt
  after setup stays quiet. A permission denied for good turns its button into
  "Settings", which opens the app's page.
- The step does not slide under "Disable animations".
- There are no Downloads or Audio output steps; both live in Settings.

### About: the support section

`SupportSection` in `ui/settings/SettingsScreen.kt`: Ko-fi and Patreon side by
side, outlined and equal (neither is recommended), and nothing else. The owner
had a **Join the Discord** button taken out, with its invite, string and logo.
Do not put a Discord link back on this page without being asked.

### The mixer's Binaural Room is the renderer's room

The FX chain's **Binaural Room** (`SnapinType.BINAURAL_ROOM`, in Space) is not a
second room. `snapins/binaural_room.h` runs the spatial renderer's own
`VirtualRoom`, laid out with the same 28 speakers, and plays a stereo pair from
two of them: at 30 degrees, at 48 kHz, its output is the renderer's for a stereo
bed sample for sample (`binaural_room_test`). Change the room and both change;
never copy its filters, its reflections or its speaker table into the mixer.

- **Knobs.** Room and Binaural are the room's own two settings (`set_params`).
  Angle is where the pair stands, shared between two of the ear-level ring's
  speakers at equal power (`pairOnRing`), so a turn moves the sound and builds
  no filter. Output is a gain after it. The room takes 3 dB off (`kTrim`) and
  Output is 0 dB as shipped: the same level as the renderer.
- **Its picture is `AtmosRoom3d`**, drawn by `BinauralRoomVisual` in place of a
  graph: the built-in room's shape, the renderer's layout
  (`AtmosNative.nativeRoomLayout`), and lit the speakers the pair stands at
  (`BinauralRoomNative.ring`, asked of the effect's own code, with
  `FxVisualMath.roomPair` mirroring its sharing, both held to the same numbers).
  The room drawn is the room heard: bypassed, nothing plays in it. It has no
  handles (`FxHandlesTest` says why); a drag turns it.
- **The rate.** The room is 48 kHz. It runs at the stream's rate from 38.4 to
  50 kHz with the ear filters squeezed to suit (`EarTune::size`), at a half or a
  quarter of it above that, and where neither lands in that band (8 kHz, 384
  kHz) the effect passes the signal through untouched.
- **Its delay is counted.** It answers 7 samples late at 44.1 and 48 kHz and up
  to 327 at 176.4 kHz (`ownLatency`, added to `SnapinProcessor::latency`), so
  the engine holds the dry signal and the other buses back by it, and bypassed
  it is the song that much later and nothing else.
- **On the master of a wide stream it is one room, not one a channel pair.** A
  stream wider than stereo runs as lanes, a channel group each, and every lane
  has its own copy of the master's chain (`MultiLaneEngine`). A room a lane was
  seven rooms for a 9.1.6 upmix, every pair at the front at 30 degrees, summed
  by the fold, and sounded "phasey". So the front lane's room is handed every
  other lane's master signal (`setBed`, `RoomBedChannel`) and plays each from
  its own speaker, as the renderer plays a bed
  (`BinauralRoomProcessor::roleSpeakers`: the rears at 135, the wides at 60, the
  sides at 90, a 5.1 bed's surrounds at 110, the tops on the upper ring, the
  centre and the LFE at theirs). Angle still places the front pair. The other
  lanes' rooms play nothing, so what leaves the mixer is the binaural pair on
  the front two channels and silence on the rest.
  - Which speaker a channel is comes from Kotlin (`ChannelLayout.roles`, numbers
    shared with `RoomRole`). A count with no layout (9, 11, 13 to 15) names none
    and keeps a room a lane.
  - **The fold after the mixer must only add that pair up.**
    `DownmixProcessor.mixerRenderedRoom` (`MixBusProcessor.roomTookBed`) turns
    the spatial map and the crossfeed off for those blocks: either would filter
    a finished binaural pair for the ears again. A new stage after the mixer
    that places or widens channels must ask the same.
  - It is one room in the block a control change is fanning out in, too
    (`MultiLaneEngine::stepLanes`, unlinked): a room a lane for one block on
    every turn of a knob would click.
  - It never oversamples (`SnapinProcessor::oversamples`): the bed arrives at
    the stream's rate, and 2x of a linear effect that picks its own rate inside
    buys nothing.
  - The picture lights the whole bed's speakers there (`LocalRoomBedChannels`,
    `BinauralRoomNative.roleSpeakers`), all at the master's level: there is one
    reading at that slot, not one a channel.
  - With "One bus" routing it is the same room: the lanes still exist.

  `binaural_room_test` holds where each channel stands, the room against the
  renderer's sample for sample, every rate, the silent lanes, the mix knob,
  bypass and the block with a change in flight.
- **My room: a size and a damping.** The knob My room (a switch, off as shipped)
  plays a box of the Width, Depth and Height set, with walls that take up the
  Damping set, in place of the built-in room: the renderer page's My room, by
  the same code (`box_room.h`, the room's own convolver), with its limits and
  its room to start from (`CustomRoom`). Room is then that room's level.
  - **A room is never worked out where a knob is set.** `setParameter` runs
    under the engine's lock with the music waiting, and a large bare room takes
    about a second on a phone. One thread for every instance
    (`binaural_room_detail::Builder`) works it out and hands it over; until then
    the room before is heard. It follows only the latest setting, keeps the last
    three rooms (a wide stream's lanes all ask for the same one), and lets go of
    an effect deleted or re-prepared meanwhile (`Target::install`). Never call
    `set_room_response` or `box_response` from `setParameter`, `prepare` or
    `process`.
  - The response is 48 kHz and the convolver plays it a sample a sample at the
    room's rate, so it is resampled to last as long at 44.1 kHz.
  - The picture is that room: its shape (`RoomShape.of`) and its decay
    (`FxVisualMath.roomDecaySeconds`, Eyring as `box_decay_seconds`). It has no
    rounded corners and no saved rooms here; six of the ten presets (Control
    Room, Living Room, Cinema, Club, Concert Hall, Deep Stage) are rooms.
  - Width, Depth, Height and Damping can be linked to the music like any knob; a
    link moves the room about once a second at best, which is the builder's
    pace, not a fault.
- **What it does not have yet:** the listener's own HRTF and a measured room.
  Both reach the renderer as a prepared table, and the mixer has no way to be
  handed one.

None of it had been heard on a phone when it was written.

### The Crossfeed page: Off, Crossfeed or Room

The Crossfeed page (Crossfeed held in the player's Audio tools, or found by
Settings search) is one choice of three, `Off`, `Crossfeed` and `Room` (the
owner's ask), not a switch and a choice.

- **Room is the mixer's Binaural Room, not a copy of it.** The page's room is
  `dsp/headphone_room.h`: a `BinauralRoomProcessor` of its own, run where
  crossfeed runs (`CrossfeedEffect.processArrays`, after the mixer and on a
  surround song's fold), with the effect's nine settings in its units and
  limits. The mixer keeps its effect; the two never share settings.
- **Never both.** Crossfeed's gain is 0 while Room plays and its delay line
  starts empty when it comes back; the room starts from silence each time it is
  chosen again. A song the Atmos renderer plays binaurally gets neither
  (`DownmixProcessor`).
- **The player's quick toggle turns on the mode last chosen.** `enabled` is Off;
  `mode` is kept while it is off.
- **Its HRTF is its own**, inside the Room: Built-in (the KU100) or any `.sofa`
  in `files/hrtf`, the same files the Atmos page keeps. Picking one here never
  changes the Atmos page's, and the database opened from here
  (`Screen.RoomHrtfDatabase`) gives what it downloads to the Room only. A file
  is read off every audio thread (`CrossfeedKeeper`, `AtmosSofaStore`); one that
  is not a set leaves the built-in playing and the page says so.
- **The LFE is linear phase and complementary.** Bass below the crossover (40 to
  200 Hz) is a symmetric FIR low-pass of the song, and the room gets the song
  delayed to match less that bass, so the two add back to the song whatever the
  crossover (`headphone_room_test`, to 6e-8). The bass is one channel to both
  ears at its own level, delayed by the room's latency. It adds about 21 ms at
  every rate; say so where it is switched on.
- **2D or 3D, for both modes**, kept with the rest (`view3d`). Room's 3D is
  `AtmosRoom3d`, as the mixer's room card: the pair lit at the angle
  (`FxVisualMath.roomPair` on `BinauralRoomNative.ring`), the LFE's speaker lit
  while the LFE is on, My room at its size. The page has no meter, so a playing
  speaker is drawn at one level. Crossfeed's 3D is the pair at half its total
  angle in the built-in room's space with no room in it; its 2D is the top-down
  stage. The fixed networks (BS2B, Chu Moy, Jan Meier) have no angle and no
  picture.
- **Kept on the phone** (`crossfeed_json`, not synced: the HRTF is a file here),
  so crossfeed survives a restart of the app.
- **Its presets are the mixer effect's ten**, read from the same list
  (`FxPresets`, see "The Binaural Room's ten presets" below), so the two cannot
  drift. Here a preset sets the room's nine settings and leaves the LFE and the
  HRTF, which are the page's own (`RoomSettings.withRoom`, `CrossfeedRoomTest`).
  The chips wrap; the one that matches the room is lit.

### The Binaural Room's ten presets

Every other effect has five presets; the Binaural Room has ten (the owner's
ask), on its card in the mixer and on the Crossfeed page's Room. Six real
set-ups come first, then four that enlarge the space, past the divider
(`mastering` is that split here).

- **They were set by measuring the effect, and a test holds them.**
  `binaural_room_presets_test` plays each one through the effect
  (`binaural_room_presets.csv`, which `FxPresetsTest` holds to the Kotlin list).
  Change a preset and that table must be written again and the host tests run;
  do not tune one by ear alone.
- **Every pair stands on one of the room's speakers**: 15, 30, 60 or 90 degrees.
  An angle between two is shared by an equal-power pan and the two add up at the
  ear: 22 degrees measured 2.8 LU louder than 30, with its own colour. The knob
  still goes anywhere; a preset does not.
- **They are level with each other**, within 0.35 LU of Studio Monitors on a
  song (EBU R128), so stepping through them compares rooms and not volume: a
  louder one reads as "better". **None raises the level**: the room has no
  limiter and its output already peaks above its input (about 2 dB on an
  unclipped full-scale signal, more on a hard-limited master).
- **A real room's Damping is set for what the effect plays**, T30 of the room's
  own response, not for the formula the picture uses (`roomDecaySeconds`,
  Eyring), which the image-source room outlasts by about a fifth: Control Room
  0.25 s (EBU Tech 3276: 0.2 to 0.4 s), Living Room 0.45 s (typical, no
  standard), Cinema 0.45 s at 930 m³ (the Dolby and THX guideline), Club 0.64 s
  at 1440 m³ (rock and pop halls, 0.6 to 1.2 s from 1000 m³), Concert Hall 2.0 s
  (Beranek, a full hall).
- **No named venue.** The rule for the renderer's room presets holds here: a
  real room's name needs numbers at least as good as Stereo Montréal's.
- The names are in strings.tsv (`room_preset_*`, `FxPreset.nameRes`): the
  Crossfeed page is translated, unlike the mixer's other preset names.
### The spatial renderer's room map

Settings › Audio › Atmos Renderer Configuration (`ui/settings/AtmosRendererScreen.kt`).

- **An Atmos stream is never called "6 ch".** The decoder puts out the 5.1
  core alone, and "Live: 5.1 · 6 ch" reads as "this is only 5.1". While
  objects render, the line is `atmos_live_objects` (the object count on the
  core's layout). Each object is a dot at its room position (x across, y front
  to back), as bright as it is loud; a height object is in the tertiary tint,
  larger the higher it is. The LFE has no dot. The speakers under them still
  show the decoded core.
- In the Audio pipeline sheet, Channels reads "6 (5.1 core) + 16 Atmos
  objects". The Atmos row says objects only when
  `AtmosNative.nativeLastObjectCount` is above zero: the native pipeline
  answers 1 for its bed fallback too, so that is not "Objects rendered".
- **Binaural render reads on while it is automatic.** A profile nobody has set
  (`hrtfAuto`) is on with headphones and off on a speaker. The switch shows on
  with `atmos_binaural_auto` under it, and its settings (Room, the HRTF
  presets) are shown. The first tap ends the automatic setting (`setSpatial`
  clears `hrtfAuto`). Do not show it off with headphones in: it is rendering.
- There is one headphone render, the 15.1.12 room, and no switch for it: Room
  at 0% is the dry one.
- **No objects on the map is explained.** A multichannel stream with none
  rendering reads `atmos_live_not_rendering` (Binaural render is off for this
  output, so the Atmos stage is out of the chain) or `atmos_live_no_objects`
  (the stage is in, the stream carries none), never the bare "5.1 · 6 ch".
- The pipeline sheet's Channels row splits the objects: "(9 parked as the
  bed, 6 moving, LFE)". A music stream sends its bed as objects that stay at
  speaker positions; each counts as parked until it is seen to move.
- **Objects are on the map whether or not they are rendered.** With Binaural
  render off the Atmos stage watches the stream (`AtmosAudioProcessor.watch`,
  `nativeTrackObjects`) and the dots show half bright (no audio, no level),
  under `atmos_live_watched`. A silent object is drawn dim: do not hide
  objects under a level again, since the parked ones are the bed.
- The object meter runs only while the page is started (`acquireObjectMeter`
  beside the channel detector's `acquire`).
- **On headphones the map is the 15.1.12 room, in three dimensions**
  (`AtmosRoom3d`, `ui/settings/AtmosRoom3d.kt`). Do not go back to drawing the
  core's six speakers there: it read as "only the core is playing".
  - Its 28 speakers stand where the binaural render has them
    (`AtmosNative.nativeRoomLayout`, never a second table in Kotlin), ear
    level in the accent, heights in the tertiary tint. Each is a ring that
    fills and glows with the peak of its own feed while the room renders
    (`AtmosAudioProcessor.speakers`, `nativeRoomMeter`).
  - The objects float at their x, y and height, numbered, with a line down to
    the floor.
  - With the render off the speakers show where the watched objects would go
    (a value under zero, drawn part lit by `atmosSpeakerGlow`). A stream with
    no objects shows its own channels on the speakers a bed plays from
    (`roomLevelsFromChannels`).
- A sideways drag turns the room; up and down still scrolls the page
  (`detectHorizontalDragGestures`, not a free drag). It never turns by itself,
  so it needs no reduce-motion case.
- The LFE has no place in a mix: its speaker is drawn on the floor under the
  screen, and an LFE object gets no dot.
- **The built-in HRTF is the Neumann KU100 of SADIE II**, the owner's choice
  over the TH Köln KU100 and a newer KEMAR (`render/hrir_table.h`,
  `render/tools/bake_hrir.py`, `render/NOTICE.md`).
  - Never bake a set with a threshold on its onset again: these filters ring
    before their peak, and that put the two ears 14 samples apart for a sound
    dead ahead.
  - The bake keeps each magnitude as a minimum-phase filter, takes the time
    between the ears from their correlation, and makes the head the same on
    both sides (as measured it leans 1.1 dB to the right dead ahead, which is
    what a listener hears first).
  - When the table's grid changes, raise `AtmosSofaStore.FORMAT` and
    `SofaSet::kVersion` with it, or every set a listener has loaded is refused
    from the cache.
  - The page says which set is built in
    (`atmos_using_the_built_in_set_pick_a_sofa`).
- **The Atmos render has no limiter** (the owner's decision;
  `render/virtual_room.h`). The headphone room's output is the mix 3 dB down
  (`kTrim`), and a mix too hot for that goes over full scale. Do not put a
  limiter back: the listener has ReplayGain, the limiter in the audio tools
  and one in the mixer, and could not switch this one off. `virtual_room_test`
  holds that a loud render is the quiet one made louder, sample for sample.
  The stage's delay is 7 samples.
- **The Atmos page is five headed sections, in this order** (headings with
  everything in view, as in the rest of Settings; the owner turned down
  folding sections):
  1. Channel Map: the room, Show sound in the room.
  2. Spatial Render: the one switch.
  3. Room: Room amount, Rooms, Size and shape with its presets, the room
     database.
  4. Panning: Trapezoid panning and its three sliders.
  5. HRTF: the set in use, SOFA presets, the HRTF database, Load .sofa file,
     the ear tuner.

  Then Test Track, then Reset to defaults. Room and HRTF show only while the
  binaural render is on; Panning always, since the envelope is for any output.
  A new setting goes under the heading it belongs to, not at the end. The
  slider is "Room amount", because "Room" is the heading over it.
- **The Atmos page has a "?"** in its top bar (`AtmosHelpSheet`): the same
  bottom sheet of short headed sections as the Inflator's and AutoEQ's, ten of
  them in the page's order, ending with what to do about loudness and a
  five-step way to start. A section names each control exactly as the page
  labels it in that language: change a label and its section together. A new
  part of the page gets a section. Keep them short and in plain words, for
  someone learning.
- **The Atmos page holds only what is the renderer's own.** Do not put a
  setting there that another page already has.
  - Downmix and Sources (TIDAL Dolby Atmos) are on Settings › Audio, and Reset
    to defaults on the Atmos page leaves them as they are (`reset`). Downmix
    preamp and LFE low-pass sit under the downmix switch there
    (`MultichannelDownmixToggle`).
  - "Render Atmos to speakers" is not offered: the owner cannot test it. Its
    code stays, with no switch, and `PreferencesManager.rendererProfile` reads
    `speakerRender` as off whatever was saved, so no phone is left on a render
    nothing can turn off.
- **My room's own presets** (`SavedRoomPresets`, `SavedRooms`,
  `RendererProfile.savedRooms`) sit under the built-in Presets row: Saved
  rooms, shown only when there is one, then Save preset, Import and Export.
  - Saved rooms are plain `FilterChip`s, each with a cross that deletes it,
    never a glass pane. A chip only fills the values, as a built-in one does.
  - Saving under a name that is there replaces it. Reset to defaults keeps the
    saved rooms.
  - Export writes the room as now set, one to a file (`.room.json`, marked
    `tryptifyRoom`). Import takes any file type, since file managers disagree
    on what a `.json` is, refuses what is not a room file with a toast, and
    saves and chooses what is.
  - The strings are the lyric and CRT presets' own, so the three say the same.
- **Ceiling width and Ceiling depth are Trapezoid panning's alone.** Do not
  give My room a lean again: its own pair had the same names on the same page,
  and its drawing ignored the trapezoid. My room's walls stand upright
  (`CustomRoom.clamped`); one saved with a lean is read upright, and the Hall
  and Chapel presets are boxes.
- **The room drawn is the room heard** (`RoomShape`, `domain/model/AtmosRoom.kt`).
  - The built-in room is a trapezoid: its walls stand upright to ear height
    and lean in from there to the layout's top ring of speakers, a quarter in
    at the ceiling, because no sound comes from wider up there.
  - With Trapezoid panning on, every room's walls lean as the envelope says,
    showing the space objects may use (`RoomShape.within`, drawn through
    `RoomShape.ring` at each of `wallHeights()`, in steps when the walls
    curve).
  - A measured room whose file gives its size (a shoebox) and the listener's
    own room are drawn at their real proportions, with a line a metre on the
    floor and their measurements along the near edges. A measured room with no
    size keeps the built-in shape and says so under the Room controls
    (`atmos_room_unsized`), never an invented size.
  - In a measured room the head is where the room's listener sat. In the
    listener's own room it is in the middle, where the objects are panned
    around, never at the off-centre spot `box_room.h` works the reflections
    out from: that read as sitting to one side of the mix.
  - The loudspeakers a room was measured with are small diamonds. The layout's
    28 speakers stand on its walls (`RoomShape.place` brings in a point beyond
    a leaning wall or a rounded corner).
- **The panning envelope lights up while its settings move** (`uEnvelope` in
  the shader, `AtmosRoom3d`'s `envelope`, raised by the page's
  `envelopeMoved`), because by those settings the room is only the small corner
  picture, where a slight lean goes unseen.
  - While Trapezoid panning's switch or one of its three sliders moves, the
    walls from where they lean, the line they lean from and the ceiling's edge
    are lit in the primary. 0.7 s after the last move it fades over 0.6 s (at
    once with reduced motion), and only for that 0.6 s is the room drawn at
    the display's rate.
  - Never light it by the music, at opening the page, or in a room that is a
    trapezoid itself, whose walls the envelope does not move.
  - The canvas lights the same lines. `ROOM_ENVELOPE=1` shows it in the shader
    check.
- **Reflections are geometry, not decoration.** Do not animate anything there
  that the audio is not doing.
  - A ray runs from each of the three loudest speakers to the listener, and
    each first reflection goes by way of the spot where the mirror image says
    it turns (`RoomShape.firstReflections`, held by `AtmosRoomTest`). The
    canvas draws the turns as lines and spots, the GPU as grain at the spots.
  - Their brightness is the speaker's level times the Room amount, so Room at
    0% shows the direct rays alone.
  - What the room holds is the loudest speaker's level, falling away over the
    room's own decay time (`Afterglow`), drawn as grain through it.
- **The room is drawn by the GPU** (`RoomShader`, `ui/settings/AtmosRoomShader.kt`):
  one AGSL pass in which every pixel is a ray from a camera that orbits the
  room (`RoomCamera`).
  - Where the ray leaves is the wall that is seen (edges and the metre grid);
    the wall it entered by is drawn faintly, so the room is looked into.
    Speakers, objects, the measurement's loudspeakers and the rays are lights;
    the listener is a head.
  - Those marks are a size on the page, not in the room (`uUnit`,
    `RoomGrain.markScale`): at true size in a 23 m hall the speakers were dots
    and the head a pixel.
  - The room is one distance function (`room` in the shader, the same geometry
    as `RoomShape`): rounded corners and leaning, curved walls are that
    function, not special cases.
  - Everything is laid as tinted cover in the theme's primary, tertiary and
    onSurface (`under`), so it holds on a light theme. The same camera places
    the labels (objects' numbers, measurements) over it.
  - Below Android 13, or when a driver refuses the shader (logged as
    `AtmosRoom`), `AtmosRoomCanvas` draws the same room with lines and points:
    keep the two saying the same thing.
- **Check the shader before shipping a change to it**:
  `python3 tools/room_shader/check.py` compiles `ROOM_SRC` with Skia's own
  runtime-effect compiler and draws a frame with `RoomCamera`'s maths. A
  shader Android refuses falls back to the canvas without a word on the page.
  - AGSL takes no `while` and no array index but a loop's.
  - `pow` of a negative base is undefined on a phone's GPU: square by
    multiplying.
  - Every `exp` goes through `fade`, which never asks for less than e to the
    minus 30: Skia's CPU renderer's quick `exp` gave rubbish for a light far
    from the ray.
- **The room's outline is soft over a pixel, never stepped** (`cover` in the
  shader). The walls are looked for at 36 even steps, and a ray that clips a
  leaning wall's corner between two steps must not count as a miss: that drew
  the outline in stairs. The ray's nearest approach is found between the
  steps, and how nearly it is inside, in pixels, is how much of the pixel the
  room's surfaces take. The box searched is a little bigger than the room, so
  a ray just outside is asked too. The head's edge is soft the same way. A
  speck is a soft dot a pixel or two across, not a hard disc under a pixel,
  which came out as square pixels switching on and off.
- **The sound is grain, and nothing else is** (the shader's `sound` and its
  cells; on the canvas `CanvasGrain`; the measures in `RoomGrain`). The owner
  asked for fine, heavily averaged grain in place of glowing wave bands.
  - The air is a grid of cells with one speck in each, whose place and rank
    are the cell's own; a speck shows when there is more sound where it is
    than its rank.
  - Sound is round each speaker, reaching further the harder it is driven;
    with some Room, round the spots where the three loudest speakers' sound
    turns towards the listener (`RoomShape.firstReflections`); and the same
    everywhere for what the room still holds (the Room amount times
    `Afterglow`).
  - The specks stand in the room and turn with it: do not make them a
    screen-space dither, which swims when the room is turned.
  - They are driven by each speaker's level averaged over about a second
    (`SlowLevels`, quicker up than down), not the meter's reading, and a speck
    fades in over a tenth of the way: the grain swells and thins, it does not
    flicker.
  - No halo round a speaker, no light on the walls, no wash: a speaker's ring
    fills as it plays, and its sound is the grain.
  - The objects gather grain too (`uObjGrain`, `RoomGrain.OBJECT`), but none
    with the sound not shown.
- **The room is a lit, glossy thing, not lines alone.**
  - The walls are shaded by which way they face a light from above, ahead and
    to the left, and lighter towards their top; the floor is lit round the
    listener and darker where it meets the walls.
  - The grid is a faint line every metre, stronger near the listener, and a
    firmer one every five in a room over 8 m, where a hall's floor was a dense
    mesh.
  - The floor mirrors the lit speakers and the objects, blurred with their
    height (`mirrored`, `RoomGrain.MIRROR`). It is a reflection, not light of
    its own, so a silent room's floor shows nothing. It costs about a seventh
    more a frame (Skia's CPU renderer).
  - The cells follow the room's size (`RoomGrain.ACROSS` of them over its
    longest way; 52, as 64 cost a fifth more to walk), so a booth and a hall
    get the same picture. Nothing moves them but the levels, and the room is
    drawn as each reading of the levels comes.
  - **The room's own clock never runs beside the object meter.** The clock
    (`rememberGrainClock`, thirty times a second) is for a stream with no
    objects (`slowLevels`), whose levels come from the channel detector ten
    times a second. The object meter reads thirty times a second itself; with
    both, the shader ran up to sixty times a second and halved the frame
    rate. With reduced motion the clock is off.
- **The room's shader is kept cheap, and these are what keep it so.** Together
  they took 38% off the check frame in Skia's CPU renderer; nobody has
  measured it on a phone.
  - A pixel whose ray misses the room's box returns at once.
  - With no wall bending outwards (`uConvex`, wall curve 1 or more) the walls
    are found by narrowing in on the ray's nearest approach, with no march;
    the 36 steps are only for a wall that bends out. Straight walls take no
    `pow`.
  - A speaker or object far from the ray is passed over before any `exp`.
  - The grain's cells are walked only when there is sound to show
    (`RoomScene.sounds`).
  - Before the walk a ray asks once for the most sound any speck on it could
    have (`most`: each source of `sound` at the ray's nearest approach). A
    speck ranked over that is passed over before it is placed, which changes
    no pixel; a ray through a quiet part walks nothing, which loses at most a
    255th in a few pixels. `most` and `sound` share their measures
    (`speakerReach` and the rest): change them there.
  - The page keeps where the speakers stand and where their sound turns while
    the room is the same one (`RoomPlaces`), and makes its `RoomShape` when
    the room changes, not at each reading of the meter.
- **The room is a picture of its own, and a small one while the sound is
  shown** (`picture` in `AtmosRoomGpu`, `ROOM_SOUND_SCALE` 0.5). The shader
  draws into an offscreen layer, so it runs only when the room has something
  new; any other frame of the app puts the picture back. With the sound shown
  the layer is half the room's size each way and scaled up: at full size it
  held up every frame of the app (52 frames a second on a 165 Hz screen). The
  specks and lines are a little softer; the numbers and measurements are drawn
  over it at full size. Do not draw the shader straight onto the page again,
  and do not raise the scale without a phone's frame times to show it is free.
  Nobody has measured this on a phone yet either.
- **Show sound in the room** (`RendererProfile.roomSound`, the switch under
  the room) turns the drawing of the sound off: no grain, no rays, no turning
  spots, and the room's clock stops. The speakers still light and the objects
  stay where the mix puts them: the room is still the channel map. It changes
  nothing that is heard.
- **Scrolled past, the room stays as a small picture in the page's top right
  corner** (`RoomThumbnail`, `ROOM_THUMBNAIL_WIDTH` 156 dp), to watch while
  setting what is further down. The owner tried it centred at 0.82 of the
  page's width and went back to this.
  - **The sound is not drawn in it**, whatever "Show sound in the room" says:
    no grain and no rays, so no pixel walks the room for grain. Its speakers
    still light and its objects still move.
  - It comes when none of the room is on screen and goes when any of it is. A
    tap scrolls back up to the room.
  - Only one of the two is ever drawn, or the shader would run twice: the
    room's place in the page is kept empty while the picture shows. Both are
    turned the same way (one `yaw`).
  - It is `compact`: no object numbers, no measurements, and a drag does not
    turn it.
  - It is on plain surface colour with an outline, not a `GlassPanel`, which
    would be one more see-through thing. It covers a corner of the rows under
    it; scrolling moves them out.
- **The room database lists only rooms** (`SofaHrtfApi.ROOM_FOLDERS`,
  `isRoom`): real rooms heard by a dummy head's or a person's two ears. Of
  4,983 files measured in twelve folders only 47 are that; the rest are
  echo-free HRIR sets or microphone arrays, whose two outermost microphones
  the reader took for ears. Listed: oldenburg (the office, not the anechoic
  set) and thk's `BRIR_` files, 25 rooms. sbsbrir and tuburo hold 22 more of
  950 MB to 3.1 GB each, left out until the reader can take one measurement of
  a file without loading all of it. A folder is added by measuring its files,
  never by its name. `RoomFilesTest` holds the rule.
- **A room downloads to a file too** (`RoomDatabaseViewModel.take`,
  `read_room_sofa_file`). Nothing downloads a .sofa through memory any more;
  do not bring that back: its 48 MB limit refused a 139 MB room. The SOFA goes
  to the cache with the same progress line, is read from disk, and is deleted:
  only the room made of it is kept.
- **An HRTF set downloads to a file and says how far it is** (the HRTF
  database, `HrtfDatabaseViewModel.take`, `SofaHrtfApi.downloadTo`): the
  status line counts megabytes while a large one comes in, and the set is in
  use only when the whole file is there. Never fetch one through memory or put
  the 48 MB cap back on it: the sets over it are the finely measured ones. A set being read for
  the first time (seconds, for one measured every degree) shows as selected,
  then loaded; the render keeps the head it had until then.
- **The ear tuner** (`AtmosEarTuner.kt`, under SOFA presets while the binaural
  render is on or automatic) is one folding section, closed until opened,
  saying "On" or "As the head" beside its title. The owner picked its design
  from four prototypes, so keep its parts:
  - **One card holds the graph and the pad**, the graph on top. The graph is
    never a drawing of the settings: it is the filter that plays, asked of the
    renderer (`AtmosAudioProcessor.earCurve`, `nativeEarCurve`) for the
    layout's top front left speaker at the left ear. The head's own curve is
    dashed and quiet, the tuned one solid in the primary colour with a fade
    under it, both against the head's level under 2.5 kHz. A pill with the
    band's pitch marks the height band. `ear_tune_test` holds the curve to
    what is heard. **The graph's scale is the curves' own** (`earGraphRange`):
    on a fixed scale, a head already 10 dB up at the band had a boost of 12
    drawn as nothing. Never clamp a curve at the top of the graph.
  - **The pad is a square** (`EarPadMap`, held by `EarTunerTest`). The dot is
    ear size across (the head's own in the middle, smaller ears to the left)
    and the height band's level up and down (more height up). The ring round
    it is the band's width, set by the white handle, pulled along the ring's
    diagonal alone. That diagonal points into the pad (it changes side past
    six tenths of the way across or down), so the handle is never out of
    reach. A ring in the middle marks the head as it is, with a line from it
    to the dot.
  - **The pad takes every move of a finger on it** (`change.consume()`), so
    the page under it does not scroll while it is dragged.
  - **Up and down on the pad is heard in everything**: the band goes one way
    on the speakers above and the other way, at half strength, on those at ear
    level (`EarTune::height_share`). Never narrow it to the height speakers
    again: heard only where a mix has something overhead, it seemed broken.
  - **It says when it is not heard.** The tuner acts on what plays through the
    virtual room, and a stereo song does not. While the room's meter has
    nothing (`heard` false) a line in the tertiary colour says so
    (`atmos_ear_not_heard`), or the control reads as broken.
  - **It is heard while it is dragged**: `AtmosRendererViewModel.tuneEar`
    hands each move to the renderer at once, ahead of the profile's save,
    which waits for the hand to rest. Never route it through the save alone.
  - The three values under the card are read-only, the one being moved
    underlined. The band's pitch is the slider below, evenly by pitch. Reset
    is the head as it is.
- **Trapezoid panning** is a switch with its summary and, when on, three
  sliders: Ceiling width, Ceiling depth, Wall curve. It is off unless the
  listener turns it on: on, objects no longer play exactly where the mix puts
  them, and the reference checks against Dolby's own render are made with it
  off.
- **The Room controls** (`AtmosRoomSection`) sit under the Room amount:
  Built-in room, each measured room that was added (with a delete), and My
  room.
  - **The lists fold** (`FoldingList`): Rooms, and SOFA presets under it, are
    each one row that names what is chosen, closed to begin with, because each
    room or ear set added makes the page longer. My room's Size and shape
    folds too but starts open, since choosing My room is asking to set it.
    Browse room database stays outside the fold.
  - My room has its presets, Width, Depth, Height and Damping, its shape
    (Roundness) and the room's lowest modes
    (c / 2L, `atmos_room_modes`).
  - The presets (`RoomPreset`) are typical sizes, named for the kind of room.
    The one real venue, Stereo Montréal, is an estimate the owner asked for,
    from the building's footprint and photographs, and its comment says so:
    add no other named room without numbers at least that good. A preset only
    fills the values: every one stays the listener's to change, and a changed
    room's chip is no longer selected.
  - The room is drawn as it is described; its sound is
    the box's of the same volume (`CustomRoom.equivalentBox`), and its size
    line gives the size as set.
  - The line under them is the room in use, with its measured decay; while it
    is being worked out it reads `atmos_room_working`.
  - The room database is the HRTF browser over the collection's room folders
    (`SofaBrowser`, `SofaHrtfApi.ROOM_FOLDERS`); a file that holds no room
    says `room_unusable` and changes nothing.

## The visualizer has two compositions, and only one at a time

The hero visualizer (`ProjectMRendererView`, a `GLSurfaceView`) **replaces** the
artwork. The ambient overlay (`ProjectMOverlayView`, a `TextureView`) **is** the
player's background, with the artwork composited into it. They must never be on
screen together: `ProjectMEngineRepository` refcounts attached surfaces and only
the *first* owns the native bridge, whose GL objects belong to that one context,
so a second view would render from objects it does not have. `MainPlayerRoute`
keeps them apart with ambient winning: while the ambient visualizer is on, the
view mode is moved off VISUALIZER to the cover. The other way round, switching
ambient on seemed to do nothing, because the hero kept the engine.

The overlay has to be a `TextureView`. SurfaceFlinger composites a `SurfaceView`
either *behind* the window (hole-punched, so opaque Compose content above hides
it) or, with `setZOrderOnTop`, *in front of the whole window* including the
player's controls, never in the middle of the stack. For the same reason the
`graphicsLayer { alpha }` around the hero renderer does nothing: view alpha
never reaches a SurfaceView's buffer.

**projectM will not render into your framebuffer.** `ProjectM::RenderFrame` in
4.1.6 and 4.1.8 ends with a hardcoded `glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)`,
and the C API has no FBO-taking variant. So the overlay lets it draw there, then
`glBlitFramebuffer`s the result into a texture before overwriting the surface
with the composite. Nothing is read back to the CPU, and preset feedback is
untouched because that lives in projectM's own internal FBOs.

**The blend happens in the fragment shader, not between views.** HWUI composites
a TextureView with plain source-over and `glBlendFunc` only reaches inside our
own surface, so a Screen blend against the artwork needs the artwork in the
shader. The overlay therefore draws the blurred cover and the scrim itself and
outputs opaque pixels, which is why it replaces `PlayerBlurredArtBackground`
rather than layering over it: two backdrops would darken the artwork twice.

**Only a native draw counts as a fresh frame.** The bridge returns the result
through JNI. A new or resized surface and a changed preset or mesh can ask for
one draw while paused, leaving the audio feed paused. The hero also needs a
fresh buffer for every requested draw because GLSurfaceView swaps after each
callback. The overlay can reuse its last capture, even when the artwork arrives
after the first draw. Its gradient follows the album UV from top to bottom,
matching the glass and the cover behind the player.

**A new view tells the engine its playback, and a new surface draws once.**
The engine outlives every view, so it can still be "paused" from the view that
went; a new view that assumed "playing" and sent no change left the visualizer
frozen. `ProjectMOverlayView.updatePlayback` always sends its first answer
(`playbackSent`). A re-initialised native instance is told the engine's paused
state, and its first frame is drawn even while paused (`firstFrameOnSurface`): a
new surface has no last frame to freeze on.

**The app's frame rate limit caps the visualizer too, vsync on or off.** Not
true of the code at 1.9.62: `c2a0af22` removed the cap (`effectiveFrameCap`) and
Target FPS, and `FrameRateLimit` says MilkDrop runs independently on its GL
thread. Ask the owner before restoring the cap or deleting this rule.

`VisualizerTiming` measures completed intervals on a monotonic clock and starts
a new sample after a pause, stall or surface change. A TextureView can replace
an unconsumed buffer even with swap interval one. While paused the worker still
services explicit redraws. Compare swaps and texture updates in the five-second
ProjectMOverlay log samples when investigating uneven pacing. During cover
decoding a black texel keeps opacity and blending active, so the first frames
use the same shader as the rest.

**Alpha is inferred from the rendered image, never from the preset.** Presets
assume an opaque, usually black framebuffer and many depend on feedback; making
the target transparent breaks trails, warps and glow. `ambientAlpha` derives the
alpha from the pixels afterwards, so a whole `.milk` collection works
unmodified. Its Kotlin twin in `AmbientVisualizer.kt` is tested; the GLSL is not
runnable in this build, so the two must be changed together.

## Build and test

```
./gradlew :app:compileDebugKotlin
./gradlew :app:testDebugUnitTest
```

`assembleDebug` needs git submodules (`third_party/projectm`, `libusb`) checked
out, recursively (projectM has a nested one; see AGENTS.md); without them it
fails for reasons unrelated to any change here.

## Commits

Author as `tryptz`. No co-author trailers, no tool attribution in commit
messages, PR bodies or code comments.
