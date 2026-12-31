# UI invariants — do not revert

Guidance for anyone (human or agent) changing this codebase's interface. None of
this is style preference: every rule is a bug that was found the hard way,
usually from a screenshot, and reverting one brings the bug back.

The build these describe is commit `281c07a2` (1.9.4: Trypt Mania, music links,
the CRT effect, Material 3 lists and the typography table), so the accepted state
can be diffed against rather than argued about:

```
git diff 281c07a2 -- app/src/main/java/tf/monochrome/android/ui
```

Until 1.9.4 the reference was `5ec5b072` ("Match the search bars to the mini
player, and undo the player haze"); everything accepted since is written into the
sections below.

These describe the current, accepted look. If a change makes one of them false,
the change is wrong even if it compiles and the tests pass.

### Glass

The app has one glass material, built in three layers that must all be present
for it to read as glass:

1. **Haze** — a real gaussian blur of the backdrop. This is what you see
   *through* the pane. Only meaningful with a haze source that the pane is a
   *sibling* of, never a descendant: a haze effect cannot sample a layer it is
   drawn inside, and doing so paints the source's flat base colour instead of a
   blur. That is the "solid slab" failure.
2. **Frost** — the tint over the blur, `playerFrostTint`: black at 0.32 over a
   dark ground, white at 0.26 over a light one, times the glass's Backdrop tint
   (`hazeTint`, 0 on the Float preset). Every haze pane frosts through it
   (`Modifier.glassFrost`), so `GlassPanel`, the mini player and the player's
   sheets are the same material; they are usually on screen together. The
   light side was 0.45, nearly twice the dark one, and buried the blur under
   most of a solid colour: milky slabs on a light theme.
3. **The shader slab** — a rounded rect drawn at **full tint opacity**, relit by
   the AGSL `playerGlass` modifier.

Where the live lens runs (below), it takes the place of the first two layers:
it draws the real backdrop, blurred and bent, with no frost veil.

**The slab must be solid.** The shader builds its bevel and rim from the alpha
heightfield of what is drawn beneath it. A near-transparent fill leaves it
almost nothing to bevel and produces a soft smudge with a blown-out highlight
and no edge — which is what made search bars look nothing like the mini player.
The reason it was ever faint: on a device where the shader silently no-ops
(glass off, low-performance override, below API 33, or a driver that will not
compile it), a solid fill is left on screen as an opaque rounded rectangle. Ask
`rememberLiquidGlassAvailable()` rather than hedging with a low alpha. A pane
asks it of its own glass, `rememberLiquidGlassAvailable(glass)`: the plain call
reads `LocalPlayerGlass`, the screen's, which is another material or, where no
screen provides one, the default, so a pane with its glass on could be told the
shader would not run and draw its slab faint (`GlassMaterial`, `GlassInkScope`,
`glassPunches`).

**A rounded-rect slab passes its corner as `lensCorner`.** And the slab itself is drawn rounded at that corner, never a square `drawRect`: the player's audio sheet drew one, the shader lit its square edges, the sheet's clip cut the corners off, and its rim stopped short of every corner (`GlassSlabCornerTest` reads every `.playerGlass(` for both). The alpha
heightfield alone gives a solid fill a bevel 2–4px wide: the fill steps from 0
to 1 across one anti-aliased pixel, so everything inside it is flat and
`refract()` bends nothing. The pane then reads as a tinted sheet with a
garbled hairline, not as glass. With `lensCorner` set, the shader lays a
rounded (circular) edge across a band as wide as the corner (capped at 24dp, scaled by
`roundness`), and measures the bend in pixels against that band rather than as
a fraction of the pane, so the backdrop bends hardest at the rim and not at all
in the middle. The mini player, `GlassPanel` (so every search bar), the tab
bar, the action dock and the play disc all pass it. Leave it unspecified for
anything that is not one rounded rect filling the layer — glyphs, icons, the
spectrum — or the rim lands where the edge is not. With it unspecified, the
output is bit-identical to the alpha-only glass. The profile is circular, not a squircle: a squircle is flat for most of its
width, only its outermost pixels bent, and on device the refraction read as too
weak.

**The app has two looks: liquid glass and Material 3. There is no third.**
Glass is the shader (`GlassPanel`, `GlassMaterial`, `playerGlass`, the live
lens and `glassFrost`). Everything else stands on `Modifier.materialSurface`,
a flat fill in the caller's shape between `surfaceContainerLow` and
`surfaceContainerHighest` by the caller's `tintAlpha` (a quieter pane a tone
lower); `GlassPanel` without its shader is its own `surfaceContainerHigh`.

There used to be a third, the old frosted pane (`liquidGlass` in
`ui/components`: a black tint, a gradient rim, a refraction sheen, Haze blur
under chrome). Rows never run the shader, so every list row, card and tile
wore it whenever liquid glass was on, and so did the chips, the tab bar and
the mini player on any phone that could not run the shader. It read as neither
look and cost a clip, a border and two fills per row on every scroll. Do not
bring it back, and do not add a rim or a sheen to `materialSurface`: a list is
Material 3 in both looks.

**Never nothing.** The old modifier returned nothing at all on LOW-tier
phones, and with "Remove liquid glass" on it once did too: the nav bar, the
mini player and every pane went see-through and the page read straight
through them (seen on device). `materialSurface` always draws.

**White ink over artwork stands on `overArtScrim`, a black scrim, not on
`materialSurface`.** The player hero's badges and buttons and the
visualizer's: a container fill is light on a light theme, under white text.

**The mini player, the tab bar, a plain `GlassPanel` and the full player's disc and dock bend the live screen**
(`LiveGlassLens.kt`, behind `LIVE_LENS_GLASS`, on since 1.9.3). **The mini player and the tab bar are one
material and must match exactly:** same lens, same blur share
(`LIVE_LENS_CHROME_BLUR_SHARE`, now the same share as every other pane's, kept
as its own name so the two bars always pass one value), same frost, and the
same tint — the nav host takes the tab bar's tint *outside* `DynamicColorScope`
and hands it to the mini player
(`glassTintColor`), because inside it `primary` is the album's colour and the
bar came out a different hue from the tab bar under it. Their haze pane is replaced by a
Haze effect of the app's own (`LiveLensEffect`, a custom effect on Haze 2's
`hazeEffect(factory, …)`) that draws Haze's capture of the sources behind them,
positioned for the pane by Haze (`drawInput`), blurs it (a
fifth of `hazeBlurDp`, 6.3dp on Float) and bends it with the same lens rim,
with no frost veil at all (clear glass: a veil read as a dull frosted pane on
device), and blurs exactly as much as "Backdrop blur" asks: 0 is crisp, unblurred
refraction. (A 6dp floor was tried and removed on device.) The blur runs
first and the lens bends its result, and the blur covers a margin of the page
around the pane (twice the radius plus 2px): the effect asks Haze for a layer
that much larger (`calculateLayerBounds`), and the pane's clip trims it back. Blurring only the pane's own rectangle clamps at its
edges and smears the edge row into the rim, which is the band that refracts.
The lens layer is opaque: it lays the page colour (`ground`, the frost's ground
in the haze pane it replaces) down before the capture. Haze's capture has no app
background, so without it the blurred text was see-through and the sharp text
under the bar read straight through it. The mini player gets that colour from
outside its album scope (`glassGround`), like its tint. Glass frosts as well as bends: at 2-3dp page
text read straight through and fought the labels on top; at 10dp nothing was
left for the rim to bend. Earlier, an 8dp blur together with full frost and the
slab's own 20% veil on top flattened the bend into a dark
smear. For the same reason the slab over a live lens is told so
(`playerGlass(liveUnder = true)`): it drops its stand-in refraction and draws its
body as plain tint at half the body opacity, leaving the rim, reflection and
glint to carry the glass. With `liveUnder` false the slab is bit-identical.

**A pane of text over a page is frosted, not a live lens.** The live lens is
for chrome: bars and buttons with a few marks on them, where bending the page
is the point. A pane that is rows of text of its own, opened over a page that
is rows of text too, takes `GlassPanel(frosted = true)`, the audio-tools
sheet's recipe (`glassFrost`: the whole of "Backdrop blur" and its tint, then
the slab at its full body with its stand-in refraction). These do:

- `GlassOverlayLayer`, so every `GlassOverlay`: the song menu, New playlist
  and the other dialogs drawn in the overlay slot;
- the player's Audio pipeline, Speed and Devices sheets (`AudioPipelinePanel`,
  `SpeedPanel`, `ConnectPanel`), which open beside the audio-tools sheet over
  the same player;
- Trypt Mania's song card, as before.

As plain `GlassPanel`s they got a fifth of the blur, clear glass and the slab
at half its body: the list's rows read through the song menu's own rows, and
the song's title, the transport and the dock through the pipeline's (seen on
device, next to the audio-tools sheet, which frosts). The visualizer's preset
sheet stays a live lens on purpose: the visualizer moves under it, and frost
re-blurs at the full radius on every frame. Away from the player the pane has
no album art behind it and takes none, so it is the page blurred to soft
colour under the theme's tint, not the player's colours. `FrostedPaneTest`
reads each call.

**A frosted pane's glass holds still** (`playerGlass(moves = false)`: every
`GlassPanel(frosted = true)`, so the song menu and every overlay dialog, the
audio pipeline, speed and devices sheets, and the audio tools sheet). Its
slab does not follow the surface motion clock, so it is drawn once and kept
rather than re-run over the whole pane on every frame. With the motion on,
the three-dot menu and the audio tools sheet held the app at 100 to 120 fps
on a 165 Hz phone with the visualizer off (the owner, 2026-11-18, after the
blur below was already cut). The rim and the press dome still answer. Do not
give a frosted pane its motion back.

The pane alone was not enough: with it still and the backdrop blur at zero,
the menu still held the app at 118 to 143 fps. A menu's rows and a sheet's
tiles are glass of their own, a dozen more panes rebuilt on every frame. So
everything inside a frosted pane holds still with it (`LocalGlassHoldsStill`,
provided by `GlassPanel(frosted = true)` and by the audio tools sheet's
content).

**Keep the player live beneath panels.** Audio tools, Speed and the song
menu must leave MilkDrop, lyrics, progress and moving player glass running.
Never replace the player or its background with a screenshot. Panel frost
samples the live background and, without ambient MilkDrop, the hero. Keep the
transport and other controls outside that source so their shaders run only
for the visible player. During overlapping panels use one glass sampling
ring until the last pane closes. Count the always-mounted audio tools sheet
only while its scrim is visible. The panel decoration stays off the shared
motion clock so live player ticks do not invalidate every menu tile.

**A frosted pane blurs its backdrop small** (`frostInputScale`, applied by
`GlassFrostEffect`, the app's own Haze effect that `glassFrost` draws with on
Android 12 and later). Haze blurs what is behind a pane again
whenever that moves, and behind the player's sheets it always moves. At full
size the audio tools sheet and the song menu each halved the frame rate on a
165 Hz phone (the owner, 2026-11-18): the whole pane through a 40 dp blur on
every frame. The backdrop is made small first and blurred there, a quarter
each way at the default blur; a blur of 10 dp or less, which does show
detail, stays at full size. Do not set the scale back to none, and do not
give a frosted pane a blur of its own outside `glassFrost`. Haze 2's own
blur cannot do this (its smallest input is half each way,
`HazePerformanceMode.Performance`, four times the pixels): do not swap
`GlassFrostEffect` for `hazeBlur` to save code. `FrostInputScaleTest` holds
the scale. Nobody has measured the gain on a phone yet: for that, Settings ›
System › Performance has "Small frost backdrop" (`FrostBackdrop`, on by
default), whose off draws every frost with Haze 2's own blur at its default
sampling, to compare with the FPS counter on; the frame log says which is
on. It is a comparison, not a look: never default it off.

**The mini player and the tab bar cast their shadow from outside their clip.**
Both clip to their rounded shape, so a shadow drawn inside is cut away. Each
wraps its clipped bar in an unclipped box that draws `GlassBarShadow` first,
and only when the bar has an opaque backdrop pane (live lens or haze), which
covers the footprint so only the spill reads; without a pane the shadow would
show through the bar as a dark slab. The stacked mini player's
`AnimatedVisibility` expands and shrinks with `clip = false` for the same reason.
Both rows fade through `chromeFade` with layer outsets for the maximum blur
and drop. A built-in fade clips its alpha buffer to the row even when layout
clipping is off. Check midway through opening and closing on a light page,
where that crop shows up as a grey rectangle around each row.

**A lens rim is lit through a flattened normal** (`NL`, 10% of the rim's slope)
while it bends through the full one. Lit at full slope, the glint and the key
light peak where the rim tilts ~15° toward them — several dp inside the edge —
so a second bright edge sat inside the bevel's
crisp outer line and the pane read as two layers, worse at some light angles.
Do not light with `N` on a lens pane. These
surfaces start from the `Float` preset (`PlayerGlassSettings.INITIAL`), as does
every glass setting; `DEFAULT` keeps the classic values because presets inherit
omitted fields from it. On the full player the disc and dock get it through
`PlayerGlassHaze(lensCorner = …)` over the player background's haze source, and
their slabs ask `rememberPlayerLiveLens()` for `liveUnder`, so the pane and the
slab always agree on whether the real backdrop is underneath. This is possible only because the lens rim is computed from the
corner: the slab shader spends its single RenderEffect input on the alpha
heightfield, while this layer spends its input on the backdrop. The slab still
draws on top for the tint, the rim light and the control holes. Same sibling
rule as haze: drawing a source's layer from inside that source recurses. The two
surfaces are one material, so they move together; turning the flag off restores
the haze pane on both, exactly.

**A punched glass slab has its backdrop pane under it, clipped to its own
shape** (the transport disc, the action dock, the mini player). Those are drawn
solid and made see-through by the shader's body opacity, and what shows through
the body and the punched holes is whatever is composited underneath. Each lays
its pane first: the live lens where it runs, else a haze frost of a source it
is a sibling of (`PlayerGlassHaze` over the player background, which carries
the artwork and the reactive glow; `MiniBarBackdrop` on the bar), clipped to
the slab and drawn after the slab's drop shadow, so the holes open onto
blurred light rather than the raw background and the shadow reads round the
edges but not through the glass casting it. This rule used to say the
opposite: the first pane put under the dock and the disc gave the body
opacity an opaque backdrop to be see-through against, and they came out as
flat light slabs (taken out in `5ec5b072`). It came back clipped and after the
shadow (`c607bc59`), and the live lens lays no frost veil at all. What must
not go under them is an opaque pane that is not the backdrop: a haze of a
source the slab sits inside paints that source's flat base colour. Haze also
belongs under a sheet that slides *over* a page, like the audio-tools sheet.

**A dialog is opaque.** A dialog has no haze to blur what is behind it
(below), so any alpha on its container shows the page through its text. The
mixer's Add Plugin list was `surfaceContainerLow` at card alpha, and the FX
chain's preset chips, MIX and Add Effect read through the plugin names. Its
container is `surfaceContainerHigh`, the Material 3 dialog colour, at full
alpha.

**A pane that needs haze cannot live in a dialog, popup or `ModalBottomSheet.`**
Those are separate windows. The backdrop was captured into a layer belonging to
the window behind them, and a haze effect cannot sample a layer from another
window — handing the state across is the same "solid slab" failure as sampling
your own layer, and there is no setting that fixes it. The pane has to be
rendered in the window whose background it is meant to blur, as a sibling of that
window's haze source: `MainPlayerScreen`'s `overlay` slot exists for exactly
this, and the speed panel goes through it. The cost is owning the scrim, the
slide and Back by hand, and that is the cheaper half of the trade.

**The song menu is a `GlassOverlay`, not a `ModalBottomSheet`.** `TrackContextMenu`
(a row's ⋮ from every list; a long-press where a row has no preview) draws in the nav host's overlay slot
at `Alignment.BottomCenter`, where the sheet was, so it blurs the list it was opened
from. Its Track info turns the same pane into the song's tags and Back returns to
the actions; Edit info, for a song with a file, turns it into fields for its
tags the same way (`TrackEditPane`, `imePadding` so the fields stay above the
keyboard), and closes the menu once saved. Put back in a `ModalBottomSheet` it is a solid slab, for the reason
above; outside the nav host it falls back to a plain dialog, never to nothing.

**The player's ⋮ is the song menu too.** `PlayerTopBar`'s ⋮ opens
`TrackContextMenu` for the playing song (`MainPlayerRoute`), the same pane with
the same actions a row's ⋮ has, so a song is liked, queued, sent to Trypt
Mania and looked up (Track info) the same way wherever it is met. It was a
Material `DropdownMenu` of its own: a flat grey slab over the player's glass,
with half the actions. What is the player's rather than the song's goes in
the menu's `extraActions`, under a divider at the end, as `SongMenuItem`
rows: Shuffle and Repeat (tinted while on), Add to library for a song opened
from another app, Edit lyrics, Player Visuals Studio, Settings. Download
carries the player's wording for how the download stands (`downloadLabel`),
and is left out for a file on the phone, as in every list. There is no
Select: the player has no list to select in.

**An overlay pane animates in its own layer, and a bottom one clears the bar.**
`GlassOverlayLayer` fades the scrim and slides the pane up, and plays both
backwards on the way out: it holds the withdrawn pane until it has left, and a
leaving pane takes no presses (a second tap on a menu item would run it twice).
Its transitions start hidden (`MutableTransitionState(false)`); given
`visible = true` on its first composition `AnimatedVisibility` would just appear,
and the first menu after launch would pop in. A pane at `Alignment.BottomCenter`
sits `bottomClearance` (the nav host's `chromeHeightNow`) above the bottom edge,
on top of the tab bar rather than over its buttons. In the song menu, Track info,
Edit info and the actions turn as pages (`AnimatedContent`, the pane's height following),
not a cut.

With low-performance mode these panes keep their fallback: "Disable
animations" (`reduceMotion()`) makes the overlay, the page turn, Track info's
growth and the DAC pop-up come and go at once, and stops the player title's
back-and-forth loop (a tap jumps it to its end and back instead). With no
shader and no blur a pane is plain surface colour, and a pane floating over a
page of text — the overlay, the DAC pop-up — passes
`fallbackMinAlpha = FLOATING_FALLBACK_MIN_ALPHA` so the rows behind do not read
through its own; other panels keep the see-through 0.55 floor.

**A `GlassPanel` inside a scrolling list passes `blockTouchesBelow = false`.**
Its backstop consumes every touch its content does not handle, drags included.
Over a map that is the point — a tap on the pane must not select the nearest
genre underneath — but in a list it means a swipe that starts on the pane never
scrolls the page. The font browser's panes and Discover's cards pass `false`;
the genre map and the globe keep the default.

**The real backdrop is sampled, not reconstructed — when there is one.** The
`playerGlass` shader carries a `uArt` sampler holding the current cover
(`GlassBackdropArt.kt`), so a pane refracts the artwork actually behind it
rather than the procedural field `backdropField` reconstructs. Three rules keep
it safe:

- `uArt` is **always bound**, including on every path that does not use it. SkSL
  requires a child shader to have an input; an unbound one fails the draw rather
  than sampling blank.
- `uArtMix = 0` must stay **bit-identical** to the reconstruction-only output.
  That is what let the sampler ship without re-tuning a single preset, and it is
  what every device with no decoded cover falls back to.
- Whoever provides the art decides whether there is any: `rememberBackdropArt`
  returns null when it should not be used and a null art binds `uArtMix = 0`.
  In the player that means **only while the blurred album background is
  drawn**, because that is the only time the artwork is really behind the
  glass; without it the backdrop is the flat wash, which the shader
  reconstructs exactly. The background is no longer a setting
  (`playerBlurredBackground` reads true, see "Settings has one home per
  setting"), so in the player the art is always used. The gate is still in
  `MainPlayerRoute` (`rememberBackdropArt(…, blurredBackground)`); a player
  background without the artwork has to switch it off again.

The **mini player is the exception, and deliberately so.** Away from the player
the artwork is not behind the bar — the app's own content is — so its glass uses
`BackdropArtFit.PANE`: the cover is fitted to the bar rather than positioned
behind it, and its colours sweep along the length of it. Two reasons it cannot
use the honest mapping. A 64dp bar is about a twelfth of a phone, so the slice
of a 64px thumbnail behind it is roughly five pixels and refraction moves it by
a fraction of one — the effect would be invisible. And there is nothing honest
to map: PANE is a material property of the bar, not a window onto something, so
it is not gated on the player's blurred background either. Its scrim is flat
(zero height in `uArtScreen`) and read off the bar's own position on screen,
because the gradient it stands in for is not really there.

The **Glass spectrum on the hero art is the other exception**. It lies on the
cover itself, so the cover is behind it whatever the player's background is,
and the hero hands it the art unconditionally while that style is on. The
mapping is still honest: the cover box records itself with `backdropFrame`, and
`playerGlass(artFrame = …)` resolves the pane against that box through
`anchorInFrame` rather than against the window, so the band lenses the bottom of
the cover it actually covers. `GlassSpectrumTest` holds the arithmetic.

Its body is drawn solid like every other slab, but **with an inner alpha ramp**:
nested `DST_OUT` strokes clipped to the body take the rim down to about two
thirds while the core stays opaque. The shader reads normals off the alpha
gradient a few pixels either side of each point, which is a hairline on a body
the width of the cover. Do not replace the ramp with a blur of the edge: the
output alpha is capped by the input alpha, so a soft edge comes out as a smudge,
and do not drop it — without it the body reads as a flat pane.

The backdrop art (`uArt`) is a bitmap and not a live layer capture because it
cannot be one: `RenderEffect.createRuntimeShaderEffect` binds exactly one
input, this shader spends it on `content` (the alpha heightfield every bevel
normal comes from), and no public API turns a `GraphicsLayer` into an
`android.graphics.Shader` for the second. The thumbnail is 64px on purpose — it
stands in for a 64dp blur, and lensing a sharp cover would refract detail that
is nowhere on the screen.

The **waterfall is one mesh, drawn with `drawVertices`**, not a `drawLines`
and a `drawPath` per line. A stroke wider than a hairline with round caps is
something the renderer cannot batch: `drawLines` strokes every segment as a
path of its own, about six thousand a frame across 49 lines, and Ridgeline's
ground added 49 concave anti-aliased fills on paths that change every frame.
That halved the player's frame rate. `WaterfallMesh` builds every line as a
ribbon with a one-pixel transparent fringe (its anti-aliasing) and the ground
as a strip under it, in back-to-front order, in one or two draws.
Ridgeline's ground under the front line goes on to the bottom of the box (`ridgeGroundBase`): the front baseline sits at 98.5% of the height so its stroke is not cut, and a ground stopping there left a strip of the cover under the dark face. `WaterfallMeshTest` holds the geometry. Below Android 10, where a mesh is not
hardware-drawn, each line is one stroked path, never `drawLines`.

**The cover's third view, the 3D spectrogram, is a mesh lit by a shader**
(`Spectrogram3DScene`, `Spectrogram3DGpu`, `Spectrogram3DOverlay`): the music
as a sheet of water, time sideways (the newest at the right edge, scrolling
left) and pitch into the distance (bass at the front), after the reference
the owner sent (2026-11-26): a glossy floor in the album's colour, notes
standing up as pale swells with their loudest tops in its second colour. The
cover lists its views by name in one row, always in the same order and
place, each one that is on lit: Off, Spectrum, Wave, 3D
(`CoverViewPicker`, `CoverVisual.offered`). Spectrum and Wave are the
cover's own view, one at a time; a tap on the lit one turns it off. 3D is a
switch of its own, behind the player, alone or beside either ("3d and
spectrum or wave can be on at the same time or each single", the owner,
2026-12-10; `spectrogram_3d_on`, `PlayerViewModel.spectrogram3dOn`). Off
turns them all off, and is lit while none is on. Spectrum, Wave and 3D are
announced as switches; Off is a button, selected while it is lit (as a
switch it read "Off, on" with nothing showing, and could not be switched).
Every tap writes the value it means, never a toggle of what is on screen,
and Off always sends both, lit or not: a 3D switch saved on by another
device is cleared from a phone whose row does not offer 3D. Never make 3D
one of the cover's views again, taking Spectrum's place: that was the row
until that day. It leaves out a view that cannot show: Wave Candy without
its settings, the 3D view below Android 10 (not offered there at all, and
Settings says so). **With Settings › Show Spectrum Analyzer off no view can
show, and the row is dimmed and takes no tap** (`coverViewsEnabled`): it
used to take them, save 3D on with nothing lit (and no way to turn it off
again from the row), flip the cover's own view blind, and show whatever
that left the day the analyzer was turned on again. The 3D switch counts
as on only with the analyzer on and on a phone that draws it
(`spectrogramSwitchOn`). Under
that row is the shown view's own setting, by its value: the spectrum's
"Speed: Normal", Wave Candy's "Stereo" or "Mono"; the 3D view's speed is
set in Settings only. The Visualizer button keeps the bottom-right corner,
by name, and stands above the ambient preset row while that row is there.
Never go back to icons that change with the view, or a button that walks
the views and shows the next one's icon: the buttons changed and moved
under the finger at every tap ("way too confusing, they need labels and to
all stay and not shuffle", the owner, 2026-12-09). The controls stay 2.5 s
after the last tap, long enough to read. The view picked is
saved (`cover_visual`, `PlayerViewModel.coverVisual`, read eagerly so the
cover never shows the first view and then jumps): held only in the player's
composable, it was back on the first one every time the player or the app
was left ("the waveform resets to the 1st one instead of remembering which
one I exit with", the owner). A tap shows at once and is held only until
the saved value has caught up (`PickedSetting`, for the view and for the 3D
switch): held for good, it hid every value saved afterwards from elsewhere
(settings synced from another device) until the app was started again.

**A 3D view saved by a build before 3D's own switch becomes that switch
on, with the cover's own view off, wherever it is found**
(`PreferencesManager.splitCoverViews`), so the player looks as it did: at
every start, and in every settings snapshot from the cloud as it is applied
(`applySyncedSettings`; the pull then pushes what it was turned into, or
the next pull would bring the old value back and turn it again). It is
asked of the saved value (`cover_visual` = `SPECTROGRAM_3D`, which no build
since writes), never of a "has run" mark, and the switch is written only
when a 3D view is really turned into it. The first version ran once and
marked that by writing the switch itself, `false` included, in a synced
key: the second device of an account to be updated pushed its `false` over
the account's `true`, and a 3D view that came in by sync afterwards (from a
device still on the older build, or to a fresh install adopting the
account) stayed the cover's spectrum. A 3D view that was not showing turns
nothing on. Below Android 10 nothing is written at all: the cover reads the
old value as the spectrum, as the older build fell back to there, and the
account keeps its 3D view for the devices that can show it. A device still
on the older build loses its cover's view when an updated one pushes (both
builds share the two old keys); that is accepted. `CoverViewsConversionTest`
holds all of it in a real preferences file.

It was reworked three times on the owner's word, the same day: "looks bad
compared to the video" (a few thousand lit mesh points), "needs to look like
water and have faster response", then "it should cast light and shadow, the
subsurface scattering is still poor, it needs to look like a proper Blender
render". What it rests on now, each found by drawing the real scene and
shader with Skia beside the reference's frames:

- **Its own feed, never the display's spectrum.** `SpectrumAnalyzerTap`
  reads each of its spectra through `SpectrogramBands`: per log band the
  strongest FFT bin, dBFS with the pink tilt, and no more. `spectrumBins` is
  re-centred on its midband every frame, so a quiet moment was raised to a
  loud one's level and the landscape was bumps everywhere, silence included.
- **A spectrum for every hop of sound, played back at the sound's pace**
  (`SpectrogramFeed`, `SpectrogramPlayhead`, `LocalSpectrogramFeed`). One
  spectrum a frame was all there was at first. At Speed 0.5 s with Attack
  and Release at 0 (the owner's settings, 2026-11-26) each frame's spectrum
  was a slab a frame wide, joined to the next by a ramp, and a held voice was
  a staircase of them: "it's still mega blocky". Now, while a 3D view is on
  screen (`acquire`), the analyzer's loop turns every frame and makes a
  spectrum for every hop that arrived, oldest first, each stamped with the
  sample its window ends at; the display's own analysis keeps its interval,
  and runs only while somebody reads it. The player holds two stakes in the
  analyzer, each its own: `acquire` for the cover's Spectrum or Wave, and
  `acquireSpectrogram` for the 3D view, which wants its own spectra and no
  display spectrum. With 3D alone on the player the display's analysis (its
  8192-sample FFT, the tilt, the smoothing, a new array) ran on every pass
  for nobody. Never pair one's acquire with the other's release
  (`SpectrumStakeTest`).
  The playhead moves on by each frame's time, a little behind the newest
  (`LATENCY_S`, two passes: the spectra come in batches, and at the newest
  it would stand still between them and jump), hands the scene each spectrum
  it passed with the time since the one before, and spends what is left of
  the frame moving toward the next. So the scene's time is the sound's, and
  `advance` runs several times a frame: keep it cheap (the blur's weights
  are worked out when the blur changes, not for every row).
- **The FFT is the listener's** (FFT size, Overlap, in its settings; applied
  by `PlayerViewModel` as `spectrogramFft` and `spectrogramOverlap`). Sizes
  256 to 16384 samples at 44.1 and 48 kHz (256 and 512 at the owner's
  asking: 6 and 12 ms, the bass one slope, every hit a sharp wall), twice and four times that at the
  higher rates so a size is as long in time (`spectrogramFftSize`), 4096 as
  shipped: short answers at once with fat notes, long is fine in pitch and
  answers as late as it is long, and no Attack setting undoes a long window.
  The ring holds twice the longest. A pass makes about 24,000 samples of FFT
  whatever the size (`spectraPerPass`); past that the hop is stretched.
- **Level against the loudest band, over a narrow range.** A reference
  follows the loudest band (up within frames, down 2 dB a second, never for
  a rest's silence), the floor is Range under it (`rangeDb`, 23 dB as
  shipped, 12 to 60) and a full peak `HEADROOM_DB` (2.5) under it. Measured on dense music through the short
  FFT, half of all bands lie about 24 dB under the loudest and a tenth
  within 9: with 46 dB of range nearly everything stood near the top and the
  picture was white.
- **Pitch spread by `rowHz`**, even in ln(1 + f/600) (about the mel scale):
  near even in Hz in the bass and middle, so a note's harmonics are evenly
  spaced bars, and by the octave above. By the octave alone they crowd into
  thin lines. 30 Hz to 5 kHz as shipped: above that it is hi-hats, thin
  streaks across the bars. Some of the feed's tilt is taken back
  (`TILT_BACK_DB_PER_OCTAVE`), so the far rows lie lower than the near ones,
  as the sound does.
- **The front edge slopes down to the floor, never a wall** (`APRON`,
  `apronRows`; 2026-12-03). The front 7% of the depth is an apron before the
  lowest pitch: it reads the lowest pitch and lies lower the nearer the edge,
  in a smoothstep from that row's height to the floor at the edge. Before it,
  loud bass stood the first row up and the front wall ran from there to the
  picture's bottom, a slab across the cover (the owner: "never cut as a
  wall", "fading smoothly back to 0dB floor"). It is in the heights
  themselves (`sample`), so the textures, the mesh and the plain drawing all
  have it; the pitches are spread over the rest of the depth as before.
- **Attack and Release are the listener's** (`attackMs`, `releaseMs`,
  `follow`): 0 is at once, a frame. As shipped a sound is up in 12 ms and
  stands 160 ms, so a run of short notes on a pitch is still one bar with a
  pinch between them. Speed goes down to a tenth of a second across (half a
  second until 2026-11-28, when the owner asked for a tenth); then many
  columns are pushed in one frame, a sixth of the screen at 60 frames a
  second, each a step between the last frame's heights and this one's, or
  the fast setting would draw stairs. The Speed slider's track is even by
  the ratio (`speedPosition`, `speedAt`), and the preview's drag moves along
  that track: by the second, everything under half a second was the track's
  first fiftieth, which no thumb can set. Under a second it reads in
  hundredths. At that speed the FFT is what limits the detail: 4096 samples
  are 85 ms, most of the screen, so it wants a short one. A little of
  what the pitch blur removes is put back (`DETAIL`), and what lies under
  the floor still stirs it (`RIPPLE`).
- **Low relief** (`HEIGHT_SCALE`): the reference is embossed, not a mountain
  range; tall walls showed the colour bands as hard stripes. That is the
  look as shipped (Peak height 100%); the slider goes to 500% (`MAX_PEAK`,
  200% until 2026-12-05: "make the height able to go 500%", the owner), and
  peaks that tall are cut at the view's top edge (`clipToBounds`), never
  drawn over the player.
- **Colours: the album's, or a palette by loudness** (`colors`,
  `SpectrogramColors`; "add color option just like wavecandy from FL
  studio", the owner, 2026-12-05). Album is the look as shipped and the
  default, drawn by exactly the code it always was. Heat (Wave Candy's own:
  black, indigo, purple, red, orange, yellow, white), Fire, Ice, Neon,
  Rainbow, Mono and Custom (2 to 5 colours of the listener's,
  `customColors`) colour the water's body through the gradient from the
  troughs to the loudest tops (height over `RAMP_TOP`), in place of the
  album's ramp; the floor and the light through the ridges take the
  gradient's own colours a third of the way up and near its loud end, so
  no album colour is left in the picture. The shader takes the palette as
  nine plain colour uniforms (`uRamp0` to `uRamp8`, `uRampOn`), walked by a
  chain of `mix` steps: no array read at a place worked out at run time,
  which some phones' compilers refuse. The per-point drawing (Low quality,
  before Android 13) reads the same nine colours (`SpectrogramPalette.
  rampAt`, into an array of its own, since it runs for every point). **The
  nine are the palette as it is drawn, and Settings shows those nine**
  (`SpectrogramColors.drawn`, worked out once a preset; `drawnColors` for
  the swatches and the Custom bar): only a gradient of 2, 3, 5 or 9 colours
  falls on the nine places, and the presets have 6, 7 and 8, Custom up to 4,
  so a colour named in the list comes out mixed with its neighbours (a third
  of it theirs for Heat's seven). A swatch through the named colours showed
  colours the water never takes. **The palette is kept from frame to frame**
  (`SpectrogramPaletteCache`, by the two album colours, the palette's key
  and the Custom list itself) and the shader is told its colours when the
  palette changes, not every frame: made in the draw block it was about
  forty small arrays a frame with a palette picked. The
  palette is stored by key, not as an enum: a key this build does not know
  (a newer build's, a theme's) is the album's, where an unknown enum would
  have thrown the whole saved look away. `SpectrogramColorsTest` holds it,
  and `tools/spectrogram_3d/check.py` draws a Heat frame.
- **One `drawVertices` call, back to front**, the strip nearest the back
  first, then the front wall down to the box's bottom. The mesh is
  coarser than the history (a mesh column stands for two history columns
  and rides the same ones until it leaves at the left, so nothing swims).
- **The grid is sized for a phone 1440 px wide** (`FRONT_COLUMNS`,
  `MESH_ROWS`): at Medium, as shipped, 384 history columns across the front
  (under 4 px each) by 161 rows, about 30,000 mesh points; 57,000 at Ultra.
  The first sizes were a third of these, and the first build with the shader
  on a phone drew blocks ("it's way too low resolution", "it looks nothing
  like the demo", the owner): the demo had been drawn at High on a picture
  1080 px wide. Draw a check at the phone's width and the default quality,
  at 1:1. `drawVertices` reads its indices as unsigned 16-bit numbers, so
  65,535 points is the limit, and a Kotlin `Short` above 32,767 is negative.
- **The water runs off the bottom of the picture.** The ground's front edge
  lies a little under the box's bottom (`FRONT_EDGE`), and what shows under a
  raised front row is the water's cut face, its body going deep, never a
  black wall: a dark strip under the water read as a gap ("I need the floor
  to run to the bottom", the owner).
- **The angle moves the camera** (`Camera.of`, `groundShare`): the ground
  starts at the box's bottom and takes a third of its height at 5 degrees and
  nearly all of it at 60. It was once fitted to the same share at every
  angle, which left the slider nothing to show but the peaks' height ("the
  angle doesn't change the viewing angle", the owner). The field is always
  as wide as the box, front to back.
- **Bend curves it round in the floor's own plane, like half a record**
  (`bendDeg`, `Spectrogram3DScene.Fan`, `uFan` in the shader; 2026-12-02).
  The owner asked for "a rotation angle ... like an arc", then "more like half
  a vinyl", "not down up rotation but front and back", and chose the label at
  the front from drawings: so not a drum over which the sheet humps (built
  first and taken out), and not the label at the back. Each row of the
  straight sheet is a groove round a label in front of the field, the front
  row the innermost; the angle spans the whole field, so at 180 its two ends
  lie on one line at the front, the newest sound at the right end, and it
  never curls toward the camera. It is scaled into the field's depth, and at
  the half record into the front edge's width too, eased in by the angle's
  square so a small bend is the sheet bent and not shrunk. 0 is the straight
  sheet exactly: no culling, the same mesh, the front wall to the box's
  bottom. Bent, a triangle that faces away is left out (the rows' painter's
  order is not by depth round the fan), the inner edge's cut face is
  `FAN_WALL_DEPTH` deep and not a curtain over the label, haze follows the
  bent depth, and the motion blur (a blur along x) fades out as the bend
  grows. `tools/spectrogram_3d/check.py` draws it at 90 and 180.
- **A hand on it is a hand on the record** (on the cover only: `scratchRecord`,
  `ScratchHandle`, `audio/scratch/`; the owner chose "drag scratches"). A tap
  still reaches the cover's buttons and a pull up or down the player's; held
  still for 160 ms, or moved sideways past the touch slop, the song stops
  where it is heard and the sound follows the finger, the landscape's
  seconds across its width (Speed), so the surface under the finger stays
  under it. Every move is consumed then, which is what turns the hero's
  swipe-to-skip off over the landscape and nowhere else. While held the
  landscape slides with the sound as heard (`scrubColumns`), and nothing new
  comes in; let go, the song is sought to where the record was left and the
  newest stretch of the landscape (what it showed ahead of the ear, and
  what the song will now play again) is dropped (`rewind`), so it carries on
  without a jump. Not in the Settings preview, not behind the player.
- **Lit per pixel from Android 13** (`SPECTROGRAM_3D_SHADER`, the paint's
  shader, the mesh's texture coordinates each pixel's place in the
  history). Light is added up in linear values and brought back through a
  film curve, so a bright place rolls off to white instead of clipping. The
  water's body runs from the album's colour, deep in the troughs, to pale on
  the swells and its second colour on the loudest tops (`SpectrogramPalette`
  keeps both saturated and gives a grey second colour a hue of its own).
  Over that:
  - **Ripples**: two layers of smooth noise that ride the history's columns
    and drift across each other with the playing time, each fading where its
    cells would be finer than a pixel. Their lattice repeats at the columns'
    period (`RIPPLE_PERIOD_COLUMNS`) and the drift is wrapped, so neither
    wrap shows. Where both layers cross their middle is the net of caustics.
    Regular sine waves, tried first, read as corrugated plastic.
  - **A low sun behind the field and to its left** (`SUN`): the peaks throw
    their shadows forward, and the light comes through them toward the
    camera. One walk toward the light over the heights
    (`shadowSteps`, 8 to 16 by quality, reading only the high byte) finds
    both the shadow, softer the farther off what casts it, and how much
    water the light crosses on its way.
  - **Subsurface scattering from that thickness**, not from the slope: the
    dark side of a ridge glows in the second colour where little water lies
    between it and the light, brightest at the crest and dark at the foot,
    and a thin ridge's shadow is tinted, not black. A glow by slope alone lit
    every dark face alike and read as paint ("the subsurface scattering is
    still poor"). It must never be added on water the light already reaches:
    that turned the whole floor the mix of both colours.
  - A mirrored sky by Fresnel, its bright horizon only at glancing ridges
    (flat water mirrors the dark overhead, or the floor goes milky), the
    light's glint, shade in the hollows near and wide, and the far rows out
    of focus and hazed.
  The slope is measured over the texels a pixel covers there, from the
  camera, so the far rows do not shimmer. The history reaches it as **two
  8-bit alpha textures**, the high and low byte of a 16-bit height: alpha is
  untouched by colour management, and the decode is linear, so the GPU's
  filtering interpolates heights exactly (one 8-bit texture terraced the
  gloss). Two pairs, used turn about, so the render thread never reads the
  pair being written. The shader is the overlay's own, never shared: it is a
  paint's shader.
- **Under the lyrics, the words being sung are a lamp** (`SpectrogramLamp`,
  `LyricLetterCapture.aim`, Light from the lyrics). It stands behind the
  field (`LAMP_Y`, `LAMP_Z`) where the sung word is across the picture; the
  key light turns toward it, so the shadows swing away from each word, and
  the water mirrors it as a bar the ripples draw out. Three things it must
  keep, or it stops working "like the demo" (the owner's words for it):
  - **Its own feed, the sung word, whatever the god rays do.** The player
    sets `wantsLamp` while the 3D view is under the lyrics, and the lyric
    view then follows the word (`trackWord`) and hands over `lampInRoot` and
    `lampLevel`: on with each word and off when it is over (`LAMP_FADE_MS`),
    by `LyricSung` with words. Fed from the god rays' light alone, it stood
    still at the middle and never went out with the rays off, and followed
    the line where the rays followed the line.
  - **It is light before it is a colour** (half way to white in the shader):
    a teal word over teal water lit nothing one could see.
  - **A fixed height, not the word's on screen**: mirrored exactly, a word
    high over the band would land below its bottom edge.
  The legacy player has no lyric light to read, and the cover's own view has
  none either: there the sun alone lights it.
- **Under the lyrics it runs to the phone's edges**
  (`Modifier.bleedToScreenEdges`, on the band): expanded lyrics keep a
  margin for the words and stop above the navigation bar, which left the
  water short on three sides ("fill the phone edges", the owner). The band
  is measured larger by the gap and set back, its parent untouched; sideways
  always, down only while the lyrics are expanded. Only a margin is crossed
  (`EdgeBleed.MAX_MARGIN_DP`): a wider gap is the controls standing beside
  it in the side-by-side layout.
- **Motion blur is a blur along x, as long as the surface moves while the
  picture is exposed** (`motionBlur`, `motionBlurSigmaPx`, a `BlurEffect` on
  the view's own layer; "add motion blur to the waveform", the owner). The
  picture scrolls sideways and nowhere else. Full is a twenty-fourth of a
  second of exposure, half as shipped (a film camera's), so at the shipped
  speed it only softens and at the fastest it streaks. One blur for the
  layer, at the middle rows' speed: the front moves more across the screen
  than the back, and it is a little short there and a little long behind.
  None while paused (nothing moves), and none before Android 12, where a
  layer has no effects. It is the last thing done to the picture, so the
  glints and the lyric lamp's mirror streak with the rest.
- **Always behind the player** (`spectrogramBehindPlayer` in
  `MainPlayerRoute`): first a switch ("make it the option to have it play in
  the background like when in focused lyrics", the owner), off as shipped;
  since 2026-12-09 always ("make the 3d spectrum always behind player"), and
  the switch is gone from Settings. The saved `background` field is no
  longer read; looks and themes still carry it. The legacy layout too ("no
  old layout, it just uses the new behavior"): it draws the same
  `spectrogramUnderlay` over its background and under its UI. One
  view, in the layer under the player's UI (`fxUnderlay`), along the bottom
  of the screen from edge to edge (`SPECTROGRAM_BACKGROUND_SHARE`), under the
  title, the controls and the lyrics, in the cover's view and both lyric
  views alike. The cover never draws a second one
  (`spectrogramInBackground`), nor does the band under the lyrics: never
  two. Since 2026-12-10 it is its own switch in the cover's row, not one of
  the cover's views: Spectrum or Wave, on the cover and in the band under
  the lyrics, play beside it, and picking one never takes it away. The lyrics light it as they light the band, but only while
  lyrics are up (the lyric view's light is not kept current after it
  leaves). The glass over it frosts and bends a picture that is new every
  frame: what that costs a phone is not measured. **Not under the
  full-screen visualizer**, which lies over the whole player: there the view
  is not composed, its spectra are not made, its links rest and its stake
  in the analyzer is let go (`spectrogramBehindPlayer(on,
  fullScreenVisualizer)`). It used to be made, fed and drawn there every
  frame (the mesh, two texture uploads, the shader over two fifths of the
  screen) with none of it to be seen. The switch stays on, so the row's 3D
  is lit again back on the cover. `Spectrogram3DSceneTest` holds the gating
  (the analyzer off, a phone that cannot draw it, the full-screen
  visualizer).
- **Below Android 13, or at Low quality, each mesh point is lit instead**
  (`Lighting`, the body's colours with a key light, gloss and glow, and no
  shadows, ripples, mirrored sky or lyric lamp): the way out if a phone's GPU
  draws the shader wrong.
- **Time by the clock, never by frames.** Columns are pushed every
  `secondsAcross / columns` seconds of playing time and the newest glides in
  by its `phase`, on the app's frame clock: it draws at whatever Settings ›
  System › Performance › Frame rate limit allows and scrolls at the same
  speed at every rate. A long gap is not caught up on. Paused, it stands
  still and asks for no frames. The floor is there from the start: a
  cleared history is flat, not missing.
- **Settings › 3D spectrogram**, after the waterfall, with a preview that can
  be switched off and is steered like the waterfall's (one finger: up and
  down the camera, left and right the speed; pinch: peak height). Speed,
  FFT size, overlap, range, attack, release, camera angle, peak height, gloss, subsurface glow, water
  ripples, shadows, light from the lyrics, smoothness, depth haze, the pitch
  range and quality. All of it travels in a theme's visualizer part except
  quality and the preview switch, the listener's own (`withPersonalFrom`).
  **Visualizer under the lyrics is shown here too**, the same value as the
  Lyrics tab's switch and written through the Studio's own view model (the
  one that holds the lyric settings in memory; a second writer would be
  overwritten), and Settings search finds it: at the foot of the Lyrics
  tab's first section alone, the owner looked for it and reported "that
  option isn't anywhere". The preview starts the landscape afresh when it
  changes between the demo signal and the live sound, which are levels
  apart. **"Live" is looked for on a timer of its own** (`newest`, in the
  preview's `produceState`): it used to be noticed only when the picture
  asked for a spectrum, and live sound is drawn from the feed, which never
  asks, so the preview went to the demo after a second and a half, started
  afresh, saw live sound, and started afresh again, round and round ("the
  preview keeps starting again", the owner). **The preview is in the
  player's colours**: the accent for the water and, for the tops, what the
  player uses (the playing album's dominant colour where the player takes
  its colours from the album, else the accent; worked out in the Studio and
  handed down as `spectrogramGlow`). It used the theme's third colour, and
  its tops were pink over a cover whose own were teal. **Under Quality a line says which way this phone draws it**
  (`SpectrogramRenderer`: the shader, or the simple version because Quality
  is Low, Android is under 13, or the phone refused the shader), in the
  error colour when it is the simple one, and the log says it once (tag
  `Spectrogram3D`, with the grid, the point count and a refusal's text):
  the two look nothing alike and nothing else told them apart. Reset to
  default puts the look back as shipped and keeps Quality and the preview
  switch.
- **A saved look says which renderer it is for** (`look`, `LOOK`, always
  written), and one from before it is read as the look as shipped with the
  listener's quality and preview switch (`fromSaved`, in the preferences'
  flow). The owner's phone had kept the first renderer's sliders
  (Smoothness 99%, Gloss 9%, the whole pitch range, read from their synced
  settings on 2026-11-26): they had hidden that renderer's blocks, and under
  this one they flattened the water and put its light out, which is what
  "it looks nothing like the demo" was. Raise `LOOK` when a renderer changes
  what the sliders mean; a theme's look is kept as it is.

`Spectrogram3DSceneTest` and `SpectrogramBandsTest` hold the numbers;
`tools/spectrogram_3d/check.py` compiles the shader with Skia (what Android
runs AGSL through) and draws a frame with it: run it after changing the
shader, since a phone that refuses a shader falls back and says nothing.
**It has run on a phone since 2026-11-27** (the owner's OnePlus, Android 17,
Skia on Vulkan: "drawn by SHADER at quality 4: history 1008x225, 53705
points" in its log, and the water in its screenshots). **That phone refused
the shader in every build until then, and drew the simple version**: "value is out of range for type 'half': 65535",
for `(uHi.eval(p).a * 65280.0 + uLo.eval(p).a * 255.0) / 65535.0`. A child's
sample is a `half`, a literal beside it is typed as one, and a half cannot
hold 65535. The desktop Skia the check compiles with let it pass. Four
complaints ("looks bad", "way too low resolution", "nothing like the demo",
"mega blocky") were that fallback, each answered with a guess at something
else, until the live log carried the line `Spectrogram3D` writes. So: a
sample goes into a `float` before anything is done with it, no literal is
larger than a half holds (the check tool and `Spectrogram3DSceneTest` refuse
both), and when a picture on a phone is unlike the one drawn here, read the
line under Quality or the log before anything else. `drawVertices` with a
`RuntimeShader` and texture coordinates is drawn here by Skia's CPU
rasterizer, the phone's by its GPU, and what the shadow walk costs a phone's
GPU is not measured. `FrameStallLog` counts it (`Effect.SPECTROGRAM`); a
slow phone has Quality, which shortens the walk, and Low, which leaves the
shader out.

Search bars and other app chrome take **the mini player's** settings
(`LocalMiniPlayerGlass`), not the player's. The player route overrides
`LocalPlayerGlass` with its own material for the transport, which is right there
and wrong everywhere else. `GlassPanel` publishes whatever settings it was handed
as `LocalPlayerGlass` for its own shader, so its `glass` parameter is the whole
material — frost and shader both.

**The Studio previews each material on the tab that owns it.** The Player tab
shows the transport straight over the swatch, with no pane behind it — that is
how the real screen is built, and a `GlassPanel` there would be drawing the *UI
panels* blob, which those sliders do not control. The pane belongs to the UI
panels tab, alongside the mini player bar, because that tab is what tunes it.

**The Studio's Visualizer tab is a menu, and each visualizer has a page**
(`VisualizerPages.kt`; the owner, 2026-12-03: "each visualizer in visualizer
menu to have their own page with the preview always on top of the screen like
the player editor"). The menu is a row for each of Spectrum waterfall, Wave
Candy, 3D spectrogram and MilkDrop, then what they share: Visualizer under
the lyrics and the spectrum analyzer's switches. A page is its name with a
back arrow (the system's back returns to the menu too), its preview pinned
under them outside the scroll, as the Player tab's is, and its settings
scrolling below. The preview and the sliders share one draft
(`draftState`): a drag on either moves the other and saves on release, as
it did when the preview sat in the section. Which page is open is kept
above the tab, so a trip to another tab comes back to it. MilkDrop has no
preview (its engine draws in one place at a time, and a second surface can
crash in native code; the owner chose none): a line says so, and the
background visualizer's controls are the first of its settings. One
preview a page, so the Studio gives no `PreviewArbiter`.

**The UI panels preview is a small screen built the way the real one is**
(`UiPanelsPreview`): a page of drawn covers and song rows as the haze source,
and as its siblings the real `GlassSearchBar` on top and the mini player
stacked over the tab pill and Search button below, with the nav host's tint
and ground handed to the mini player. **Every one of them is given the
preview's haze state.** A mini player without it draws neither its live lens
nor its shadow, and the preview shows a flat pill that is not what ships,
which is what it did until this was fixed. The backdrop must have detail:
over a smooth gradient, blur, refraction and dispersion move nothing visible.

**Under the CRT effect over the whole app, the glass holds still.**
`rememberFrameSeconds` runs no frame clock while `LocalAppTvShader` is on, as
it runs none under "Disable animations": the app is one layer through two
full-screen shader passes, and every frame of glass motion re-ran both over
every pixel, so the library screen alone ran the phone hot (seen on device).
The tube and the mask hide a breath of glass anyway. Turning the CRT off
brings the motion back.

**The lyrics' letter wave keeps moving under it.** `rememberLetterWaveSeconds`
stops for "Disable animations" only. It once stopped for the CRT too, as the
glass does, and the sung line's letters froze mid-wave with their speed, linked
or not, doing nothing (seen on device). The wave is the one sung line, while
the lyrics show, never a screen the listener idles on; the god rays already
redraw that screen every frame.

**Each glass shader is compiled once for the whole process, and every effect
made from it sets every uniform first.** The glass, the live lens, the god
rays, the curvature, FXAA and the dither are each one `RuntimeShader` in a
top-level `by lazy`, shared by every pane, lens and lyric layer; there used to
be one per call site, and a page of chips parsed the 470-line glass source ten
to twenty times on the main thread. It is safe only because an effect copies
the uniforms and bound children as it is made. So an effect is made only
through the one function that sets every declared uniform on every path and
binds `uArt` (`liquidGlassEffect`, `liveLensEffect`, `setGodRayUniforms`): a
fresh shader starts at zero, a shared one holds the last pane's values. Never
use one as a Paint or brush shader, which the render thread reads later; set
uniforms on the main thread only; and the probes check the Android version
before reading the shader. `SharedShaderUniformsTest` holds it.

**The blurred background's cover is decoded small, and only under a blur.**
`BlurredCoverLayer` asks Coil for `blurredCoverDecodePx`: at least four
decoded pixels under one sigma of its blur, never under 256 px (256 on a phone
at 40 and 64dp), and only on Android 12 and up, where `Modifier.blur` runs;
below that the cover is drawn sharp at full size. Decoded at screen size it was
6 to 39 MB a song, under a blur that hides anything finer than about 100 px.
The size follows the blur, so never pin a number. `BlurredCoverDecodeTest`
holds it.

**A pane reads where it sits only when it has art to place.** `playerGlass`
and the lyric glass read `anchor.rect` only while `backdrop.art` is set;
without art the uniforms take no anchor and are the same as before. Read
always, every art-less pane re-ran its layer on each frame of a scroll.

**The player route never reads the colour fade.** It is held as State and read
by the screen call, the hero slot, `PlayerGlassColors` and the system bars
(through `derivedStateOf`, so the icons flip on the same frame), each in its
own scope; the god rays' light reads its accent in the draw phase. Read in the
route, every frame of the fade (up to 8 s) recomposed the whole player.

### Lyrics: where lines start, and soft focus

Two choices in the Studio's Typography section, both off as shipped. They are
part of the look, so a theme sets them (the "Soft Focus" preset is made of
them: plain bold type from the left, the rest out of focus) and another theme
takes them back:

- **Line start** (`LyricsFxSettings.lineAlign`): Middle, or From the left.
  From the left, every row of every line starts at the edge
  (`lyricLineAlignment`), and a line grows about that edge as it is sung
  (`lyricLineOrigin`): about its middle it stepped sideways each time. The
  right edge in a right-to-left language. The Studio's sample follows it.
- **Soft focus** (`softFocus`, 0 to 1): the lines away from the sung one go
  out of focus and dim, a step more for each line of distance to four
  (`LyricSoftFocus`, held by `LyricSoftFocusTest`), on the same clock as the
  line's own grow, so a line sharpens as its turn comes. The blur is set in
  the line's layer block, never in composition (a line is not recomposed for
  it), and the layer is not clipped, so it spreads past the line's box. Off,
  no line has a blur or an animation for it at all. It is seen in the player,
  not in the Studio's sample, which is one line. Android 12 and later.

**Through the intro the first line waits at the sung line's place.** Before
the first line's turn there is no sung line (the index is -1), and the lyric
view used to leave the list where it lay: the first line sat on the
half-viewport top padding, in the middle of the screen, every line the same
0.6 white with none in focus, and the list moved up only when the singing
started (the owner's report, 2026-11-26). Now the view centres on
`lyricFocusLine` (the sung line, or the first through the intro) at
`ACTIVE_LINE_ANCHOR`, so the first line is where every sung line is and its
turn re-centres the same line, a snap of nothing; a seek back into the intro
glides back to it. That line is "ready" (`isReady`): white at
`READY_LINE_ALPHA`, Medium weight, the inactive scale, so it is clear but not
yet bold, coloured or grown, and the lines below are dim as they are mid-song.
Soft focus counts from it too (`LyricSoftFocus.steps` with no sung line:
the first line is in focus, the rest a step further each). The light stays
out through the intro whatever is set (below). The lyrics sheet starts its
list at the top and has no such padding, so it is unchanged.

**The edge margin moves the text, never the box the letters are drawn in.**
The lyric text starts `lyricSideInset` in from each side of the lyric surface
(Edge margin plus a fixed 14 dp), and that inset is the lyric list's
**content padding**: the list itself, and every layer on it (the glass, FXAA,
the copy for the rays, the curve, the motion blur), is the surface's full
width, which in the player is the screen's. It was a `padding` around the
list, outside the glass, so the glass layer ended exactly where the text did,
and a layer cannot draw past its own bounds: a letter the beat, the 3D wave or
the curve carried past the text's edge, and the glass bevel of any first
letter, was cut off there in a straight line. Lines that start from the left
showed it on every line, since their first letter sits on that edge (seen on
device, 2026-11-19). Never put a horizontal padding, a clip or a narrower box
between the surface and those layers; to move the text, change the content
padding. A line is still fitted to the width between the insets less the
beat's headroom (`lyricFitWidth`), so no line changed size. The unsynced view
and the Studio's sample line are built the same way: the sample's glass, copy
and curve are the whole preview, with the inset as a padding inside them (its
layers used to hug the text block, and it sat on the preview's very edge when
lines start from the left). `LyricSungTest` holds the inset and the fit.

### Lyrics: letter glass and god rays

**Every slider on the Studio's Lyrics tab has a reset.** `FxSlider` takes a
`defaultValue` (from `LyricsFxSettings.DEFAULT`); away from it a reset icon
sits after the value and puts it back, then calls `onChangeFinished` like a
lifted finger. The sides' curvature resets to "unset" (`curvatureSideDeg =
-1`, following the bow) through `onReset`, not to a number. A new lyrics
slider passes its default too.

**The lyric glass reads the same optics as the player's, and its defaults are
the old pins.** `liquidGlassModifier` used to set roundness, depth, motion,
reflection, gloss, tilt, light angle, Fresnel and frost by hand; they are
`LyricsFxSettings.glass*` now, mapped exactly as `playerGlassModifier` maps the
glass fields, and each default reproduces the pinned uniform
(`the letter glass defaults are the uniforms the lyric shader used to pin`).
Moving a default restyles every listener's lyrics. Still letters
(`glassSurfaceMotion` 0) run no frame clock and tilt-blind ones
(`glassTiltReactivity` 0) hold no gravity sensor, as on the player glass. The
letters get no lens rim, haze or drop shadow: those belong to panes.

**The tilt moves only when the glass can show it.** The gravity sensor reads
50 times a second; `GravityTiltSource` smooths it and publishes a new tilt
only once it has moved by `TILT_STEP` (about a third of a degree). Publishing
every reading redrew every tilted surface, the god rays' march and the glass
included, 50 times a second with the phone lying still, and the phone ran hot
(seen on device). For the same reason the rays' light (`LyricRayLight`) is
handed remembered `band` and `lettersBox` lambdas: a new lambda each
recomposition was a new light, a new backdrop and new render effects, hundreds
a second in the Studio. The lyric font is read once for the app
(`LyricFontCache`), not once per line as each scrolls in.

**The shadow and the god rays live on the background, under the glass UI — in
both modes.** They are drawn by `LyricBackdropFx` in the player's `fxUnderlay`:
full screen, after the album background, inside the haze sources, before the
hero and the chrome. Drawn inside the lyric surface, a shaft stopped dead at its
bottom edge, just above the song title, and the title, the progress tube, the
disc and the dock had none of the light under them (seen on device, in "Under"
and then again in "On top", which was left behind in the surface). A render
effect reads only its own layer, so the lyric view records its letters into a
`GraphicsLayer` (`captureLetters`, innermost, before the glass, so the glass
shader does not run twice; only the tube's curvature, `lyricCurvature`, sits
inside it, so the copy is bent with the letters and the shadow and the shafts
follow the bent lines; it is a CRT tube's bow, `crtSource`, never a
fish-eye: the middle keeps its size and lines bow outward toward rounded
corners, the top and bottom (`curvatureDeg`) and the sides
(`curvatureSideDeg`, unset on a curve saved with one angle, which keeps its
shape) bowed apart, as the CRT effect's two curves; set to the sung line or word, its tube covers that box alone, read in
the draw phase and flat outside it. Over the sung letters it bends fully, and
through the room around them (the headroom reaching into the lines above and
below, and the words beside a word) the bend eases off to none at the tube's
edge (`localTubeSource`). Cut off there instead, it tore and doubled the
neighbouring lines' letters along a seam. The bend is taken in the tube's
width both ways (`uAspect`): in the box's own proportions a short, wide line
was bent as a whole screen is, and its letters leaned like italics at its ends) and the backdrop draws that copy as its input and
hands back only the shadow and the shafts (`uRaysOnly`); the real letters draw
over them. Where a pixel's march misses the sung line it hands back nothing,
never the copy: returning the copy there drew plain letters under the glass
ones on every line the march missed. It fades the copy's top and bottom as
`lyricsEdgeFade` fades the real ones, and fades as a whole with
`lyricsProgress`. The legacy player has no `fxUnderlay` and is given no
backdrop, so its lyric view draws both itself. The Studio's preview is built
the same way as the player, down to the `lyricsEdgeFade` box around the
playing song's lyrics.

**A `GraphicsLayer` recorded in a draw modifier gets a plain `Density`.**
`LyricBackdropFx` records its copy with `layer.record(Density(density,
fontScale), layoutDirection, size) { … }`, never the node's `record { … }`
shorthand. Inside the shorthand's block the node's draw scope is its own
density (Compose 1.10's `LayoutNodeDrawScope.record` hands itself to the layer
as the density and then reads it back), so the first `dp.toPx()` there
recursed until the stack overflowed: the app crashed the moment the lyrics
opened (seen on device, a `StackOverflowError` in `getDensity`). Work out
every length before recording either way. `record { drawContent() }` is safe:
`drawContent()` draws the children in their own scopes.

**The shafts are drawn at half size and scaled up** (`SHAFTS_SCALE`, in
`LyricBackdropFx`). They are soft by their making, an average along each
pixel's way to the light, and at full size over the whole screen they were
what took the lyric view from 119 frames a second to 62 to 72 on a 165 Hz
phone. Every px length in the shader is scaled with the layer
(`setGodRayUniforms`'s `px`): a uniform added in px takes it too. **The shadow
has a layer of its own, at full size**, drawn first: it is the letters' own
shape a few px away, and in the shafts' layer it held them to full size. The
light on the letters (`ON_LETTERS`) is never drawn small: that is their edge.

**"On top" is the backdrop's shafts plus the letters' own light, added to
their own pixels.** A layer under the letters cannot add light over them, so
`lyricRaysOnLetters` does that part alone (`uOnLetters`): a render effect on
the real letters' layer, outside the glass, that adds the light falling on
each letter to it, capped where the old composite capped it, at what the
letter covers. Over the shafts that is the old in-surface composite, to float
precision under white light (checked by running the shader through Skia:
1.2e-7); under a coloured backlight a see-through letter can come out a few
percent dimmer, because its colour cannot pass its own coverage. Two ways of
doing it are wrong, and both were tried. Measuring the cap on the backdrop's
copy: the copy is drawn before the glass at full strength, so there was never
any room and the sung line stood grey under its own light (seen in that
render). Adding the light as a separate layer: the layer brings alpha of its
own, which in the edge fade's offscreen buffer hides that much of the shafts
behind every soft letter. The effect leaves the letters' alpha alone, so the
edge fade takes them like any letters.

**The light is one light, in root px, sized by the window.** `LyricRayLight`
works it out once, in root px, and every layer that draws it — the backdrop,
the light on the letters, the glass, the shadow — only moves it into its own
pixels (`frameFor`). Every distance in it (how far the light stands off the
line, the reach cap, the tilt and the sway, the backlight disc) is a share of
the window's short side, and it centres on the lyric surface's box, not on the
layer drawing it. It was worked out as shares of the rays layer's long side,
which is the preview's width in the Studio and the screen's height in the
player, so the same settings put the light more than twice as far from the
sung line in the player and the preview showed a different picture (seen on
device). `GodRayGeometryTest` pins it.

**The Studio previews the playing song with the song's beat.** Its lyrics pulse
from the player's own analyzer, still when the song is paused. The synthetic
kick under them pushed every shaft brighter and longer twice a second, so a
paused song's preview showed shafts its player did not. The sample row, with no
song behind it, keeps the kick: it is the only way to see the beat settings.

**The cover in the player does not move with the music.** Wave Candy's kick
swells its own lines and nothing else; the cover used to punch in on every
kick (with a strength slider), and a cover bouncing to the bass was taken out.
`WaveCandySettings` no longer has `kickZoom`; an older saved blob that has it
still reads, since the settings JSON ignores unknown keys.

**The player's title runs to the heart's right edge.** The title has a line
of its own, the whole width (`PlayerTrackInfo`); the artist and the source
tag share the line under it with the heart. The heart's button is moved out
by its own inset (48 dp round a 24 dp heart), so the heart itself ends where
the title does, and up by half the button less half the artist's line, so it
sits on the artist's line without making that line taller. In one row with
the heart, the title stopped a button and a gap short of it and cut off long
titles early.

**God rays drawn in the lyric surface (no backdrop) wrap the lyric list at its
full width and outside the glass.**
`lyricGodRays` is a RenderEffect, and a layer cannot draw past its own bounds,
so a rays layer narrower than the surface cuts every shaft off in a hard
vertical line (it did, 14dp from the edge, while the list had a side inset
around it). Outside the glass, so the shafts are gathered from the
finished glass letters. The effect is rebuilt in the layer block every draw,
like the glass: a RuntimeShader effect takes its uniforms when it is created.

**Only what is being sung shines, and it is dimmed on itself.** The band is
the active line from `layoutInfo` (`item.offset - viewportStartOffset`, read in
the draw phase so the shafts follow the scroll glide) or, with "Follow the sung
word", the word the karaoke line reports. Letting every visible line emit made
the screen a wash; with no guard at all the sung line was buried under its own
light (the first prototype, at 90° elevation). The guard takes 65% of the light
off *under the sung letters, in their shape* (their coverage, `src.a * lit`),
never across the band: dimmed across the whole band, the shafts showed on device
a darker rectangle wherever the sung line was. The band's sides
are `GodRayGeometry.UNBOUNDED`, not infinity: an infinity reaching
`smoothstep` comes back NaN. The one exception is "All lyrics shine", which is
the Shadertoy's whole image as the light and asks for exactly that trade.

**The light is on only while something is sung, and it fades.** `LyricSung`
says what is sung at a moment of the song: nothing before the first line;
following the word, a word from its start to its end and nothing between
words or after a line's last word; following the line, a word-timed line from
its first word to the end of its last. A line with no word timings has no end
of its own and is sung until the next line; an empty one (a break, drawn ♪) is
not sung. The lyric view turns that into a level, 0 to 1
(`rememberLyricLightLevel`), which the one light multiplies its exposure by,
so the shafts, the light on the letters and what the glass catches go out and
come up together; "All lyrics shine" follows the line's level too. Before
this, the light rested on the last sung word through every gap, and before
the first line there was no band at all, which the shader reads as "everything
shines": the whole page streamed light through a song's intro (seen on
device, 2026-11-19). In Letters mode a missing band is now no light. While it
is out the backdrop draws no shafts and the light on the letters is not run;
the lyric view's own rays (no backdrop) still run at exposure 0, because that
shader also lays the letters over their shadow.

**Light transition** (`godRayFadeMs`, 0 to 1000 ms, 250 as shipped) is the
time of that fade, and of the light's move from one sung word or line to the
next (`LyricBandGlide`): the band handed to the light is on its way from
where it was last drawn to where it belongs, edge by edge. A fade turned
round midway takes only the time for the way left, so a short gap between two
words is a dip. A light that was out comes up on the new word; it does not
sweep in from the one it went out on. The move is first seen in the draw
phase (`LyricBandGlide.rect`), not in the coroutine that runs it: started
from the coroutine alone, the new word was lit for a frame before the glide
began. 0 switches and jumps, as it did, and so does its switch turned off
(`godRayFade`, on as shipped; the player and the Studio's sample both read
`godRayFadeTimeMs`, never `godRayFadeMs` itself, so off is off in both). The
slider is shown only while the switch is on and keeps its time while it is
off. The switch and the slider are the first things in the Studio's God rays
section, right under its own switch, with "When a word ends" after them (the
owner asked for the transition at the top, 2026-11-26). Not linked to the music: it is an
animation's length. The one-line sample (a store picture, the lyrics editor
without timings) is always being sung, so its light is never out, and its
word hops glide. The Studio and a theme's page sing the made-up lyrics
instead (`PreviewLyrics`, below), whose comma breaths show the fade and Keep
shining as the player shows them. `LyricSungTest` holds the rule and the
glide's arithmetic; the fade and the glide themselves were not seen on a
phone when they were written.

**When a word ends** (`godRayHold`, Fade out as shipped) is the one way the
light may rest. Fade out is the rule above. Keep shining (`LyricSung.at`
with `hold`): following the word, a word keeps the light until the next word
of its line starts, and the line's last word still goes out at its end;
following the line (and with "All lyrics shine"), a line keeps it until the
next line's turn, and that line is lit from its turn when the one before was
a sung line, so the light is carried over instead of dipping before the new
line's first word. A ♪ break hands nothing on, the song's last line goes out
at its own end, and nothing is lit before the first line: holding is never
the old resting on the last word through every gap and the intro. Part of
the look, so a theme applied over it sets it back to Fade out. It, the
transition's switch and its time are never personal fields
(`withPersonalFrom`): a saved preset, a share code and a Theme Store pack,
published and installed, carry all three, and a test walks each of those
paths (`LyricSungTest`, "the light's three settings travel with the look").

**The Letters march is the Shadertoy, tap for tap.** "Crepuscular light"
(ls2Xzd) starts from a centre tap, `texture(tc) * 0.4`, and steps *before* it
samples, so its taps sit 1..N steps toward the light. Both are kept: without
the centre tap the port was 5% off the original, and with it, at the 50-sample
quality, 0.1% (correlation 0.99998, checked against the GLSL run verbatim).
`GodRayGeometryTest` pins the weights, so a change to the gain, the tap or the
decay conversion that drifts from the original fails there. The jitter is the
one deliberate difference: interleaved gradient noise instead of its sine hash,
for the same banding fix with less visible grain.

**Backlight decays from the light, Letters from the pixel.** The article's
decay weights samples by their distance from the pixel. In Backlight the light
is always at the far end of the march, so that weighting all but erased it;
there the march is averaged plainly and the decay is counted out from the light.
Letters keeps the article's weighting. Both normalise by the sample count, so
the quality setting changes grain, not length or brightness (`GodRayGeometryTest`).

**The lyrics' shadow is on the background, never on the letters.** Nothing
dark may be drawn inside the lyric glass layer: the glass bevels and relights
everything in it, so an extruded backing glyph and a contact `Shadow` there came
out as solid blocks with dark slabs stuck to every letter (seen on device). The
shadow is `lyricShadow`, its own layer outside the glass and the side inset — a
blurred, offset, darkened silhouette of the finished letters laid under them,
falling away from the light — and inside the rays, whose shader weighs every
sample by `lit` so the shadow neither shines nor blocks the light, and composites
it under the shafts.

**The glass letters catch the rays' light from one shared light.**
`LyricRayLight` computes the light once, from the rays layer's own box, and
both layers read it in their draw phase; the glass moves it into its own pixels
through the two layers' root positions (`frameFor`). Computing it twice, once
per layer, is how a glint ends up somewhere the shafts are not. The `uRay*`
term in `LIQUID_GLASS_SRC` is gated on `uRayAmount`, and every pane — the
transport, the mini player, every panel — sets it to 0 (`setNoRayLight`), which
leaves their pixels bit-identical: added exactly 0. The term only ever adds
light. It used to dim the bevels turned away from the light and darken backlit
letters into silhouettes, and on device that read as shadows on the letters.

The rays are off by default, and the 17 presets ahead of `Sunburst` set no
glass optic and no ray field, so nobody's lyrics change on upgrade. The
low-performance glass switch drops the rays with the glass.

**The lyrics view's empty state is text, and nothing else.** Under "No lyrics
available" nothing is offered: the server timing that used to stand there
(a Whisper on the chart server, removed 2026-10-29 with the Parser's lyrics)
is gone, and nothing here is a pane, a chip or a card. Word-timed lyrics
still come from the editor, and the rows a server timed before still read
(`TimedLyricsStore`), kept for good and read before any race.

**The lyrics editor is built as the Player Visuals Studio is.** `StudioPreview`
(the real renderer, condensed, with the listener's own Lyrics FX) pinned up
top, the transport and the one big "Stamp now" button under it, the lines as
plain rows (the selected one tinted with the accent at a seventh, never a
pane), and every setting below in `StudioSection`s with `FxToggle` and
`FxNudge`. It reaches the song through the shared `PlayerViewModel`, passed in
from the nav host as the other tool screens get it, so a stamp is the song's
own position and a tapped line seeks. A stamp asks the player for that
position at the tap (`ownPositionNowMs`), never the transport's clock, which
is read only every quarter second while the song plays: a word stamped from
it landed up to 250 ms late. In word mode the speeds words are stamped at
(1×, 0.75×, 0.5×, 0.25×, numbers as the phone writes them) sit beside the
mode chips, and in Timing with a line saying what they do; the slower speed
keeps the pitch and holds only while the page is on screen in word mode, by
`SpeedOverride`'s editor layer under a listening party's. The listener's
own speed setting is never touched. Saving goes through
`TimedLyricsStore.publish`: a `cached_lyrics` row in the shape a server once
wrote, the player's lyrics replaced at once, and the download's `.lrc`
rewritten with word times. The row list pads its bottom by
`LocalBottomChromeInset`, like the Studio. Its chip and button rows (the
modes and steps, the selected line's words, the actions under each section)
wrap in a `FlowRow`, never scroll sideways: a scrolling row hid the last
chips (the 500 ms step, a line's first words, the server's button) past the
edge, with nothing to say they were there.

**Lyrics by AI is a section of the editor's page, not a dialog.**
(`LyricsAiSection`, 2026-12-03.) A `StudioSection` after Text: two lines
saying what it does and that the song stays on the phone, the models as
plain rows (the picked one tinted with the accent at a seventh, as the
selected line is, never a pane; Download or Delete at the row's end, the
download's progress under its name), the song's language as
`GlassChoiceChip`s in a `FlowRow`, then "Write with AI" (the primary
`GlyphButton`) over "Sync with AI", one under the other: side by side,
"Mit KI synchronisieren" and "Synchroniser avec l'IA" do not fit half a
phone. Sync is off while no line has text, and both are off without a
model, with a line saying so. What it is doing is pinned under the chips
up top (`AiStatus`), not in the section: the list may be anywhere when it
finishes. It is a progress bar with Cancel and a line saying it carries
on off the page while it works (the song's title before the stage when the
job is for another song than the page's), then what came of it for eight
seconds (in the error colour when nothing or too little was heard). A dialog was the recorder's way; here a
dialog's chips would be stock `FilterChip`s or pills frosting another
window, and every other setting of the editor is on the page.

**Only the sung karaoke line reads the play head.** An inactive line takes 0,
since its colours never use the position; given it, every visible line
recomposed at every word start and end.

**A paused Wave Candy redraws only when its picture changes.** It still asks
the native scope every frame, because the scope's clock re-places the window
after half a second without a render, and a full stop would jump on resume.

**The glide's motion blur is one layer on the plain letters, and only while
they move.** Studio › 3D letter wave › Motion blur, off by default and a
personal setting (a theme neither sets nor shares it). `lyricMotionBlur` is
the innermost modifier on the lyric list, so the copy, the glass, the shadow
and the rays all take the smeared letters as they are, and it is one layer for
the whole list: a layer per line cut each line's blur off flat at its own box.
The blur is along y only, its sigma from the native tracker (`cpp/motion`) fed
how far the lines travelled. A blur of 0 sets no effect at all, so a resting
list is never taken offscreen, and frames run only while the list scrolls and
until the blur has faded. It exposes for a 1/30 s frame at every refresh rate:
the glide is slow, and exposed per frame its smear was under a pixel at
120 Hz. Android 12 and later; off with the app's animations off.

### Music links

A setting that "moves with the music" never moves its saved value. The visual
links publish this frame's values in `VisualLinkLive`, and the renderers fold
them in **inside their draw and layer blocks** (`live.lyrics(baseFx)`), the way
the bass pulse is read. Read in composition, every lyric layer would recompose
sixty times a second. Composition may read `linkedKeys` alone, which changes
only when the links do — to keep a clock running for a linked ray setting.

**The 3D spectrogram's links** ("add music link to the 3d spectrogram", the
owner, 2026-12-09) are nine of its sliders on the Visualizer tab's 3D page,
keyed `visualizer.spectrogram…` (`VisualLinkTargets.SPECTROGRAM_PREFIX`):
Peak height, Angle, Bend, Gloss, Subsurface, Ripples, Shadows, Light from
the lyrics and Haze, what its draw block reads each frame
(`live.spectrogram(settings)` in `Spectrogram3DOverlay`). Left out, each for
the target rules' reasons: Speed (a rate that pushes the history's columns),
the FFT, Overlap, Range, Attack, Release, Smoothness and the pitch span
(each shapes the history as it is made), Quality (stepped), Motion blur (a
blur effect made again for every value; its layer reads the saved Bend too,
for the same reason) and the colours (a choice). So while a link moves Bend
there is no motion blur at all (`SPECTROGRAM_BEND` in the layer's
`linkedKeys`): by the saved bend, a sheet linked up to the half record kept
the straight sheet's whole sideways blur. And a link on Light from the
lyrics keeps the lyric lamp fed from a slider at zero (`lampWanted` in
`MainPlayerRoute`, `SPECTROGRAM_LYRIC_LIGHT`), as a linked glow brightness
keeps the cover's glow staked: asked of the saved value alone, the lyric
view never followed the word and the link lit nothing. They share the tab's
`visualizer.` prefix with the ambient MilkDrop's two, so each side's fold
skips the other's keys (`isSpectrogramKey`), and the player's driver runs
them while the 3D view is drawn behind the player (its switch on, and not
under the full-screen visualizer), and the ambient's only while it plays.
The page's sliders carry the
note and the hold only under the Studio's link host; in Settings outside the
Studio they are plain.

**A link hears its own band, measured, never the display's spectrum.** The
visual links read `SpectrumAnalyzerTap.linkPower`, a plain power spectrum of
their own (`LinkBandAnalysis`: a 2048-sample window, 43 ms at 48 kHz, taken
whenever new sound arrives, at most every 5 ms, while a link listens:
`acquireLinks`), and each sums only its band's bins into the band's RMS in
dBFS, as the mixer's knob links measure theirs. Once no sound has come for
150 ms it publishes silence and sleeps until the audio thread's next buffer
wakes it (`SoundArrival`), rather than looking every 5 ms: paused with the
lyrics open, that was 200 wake-ups a second for nothing. `spectrumBins` is
for the eye: tilted pink, re-centred each frame on the 200 Hz–2 kHz average
(a kick link fell when the vocals rose), blurred across neighbouring bins,
smoothed over a fifth of a second and taken over an 8K or 16K window; a link
read off it lagged, softened and moved with sound outside its band.

**The lyrics' beat engine listens as the links do.** `rememberBassPulse`
reads the energy of 40–110 Hz from the links' own analysis (`linkPower`,
`LinkBandAnalysis.bandDb`), never the display spectrum, and finds the kick with
the links' own detector (`BandRange`); the Studio's attack, release and bounce
come after it, unchanged. On the display spectrum it moved with the mids,
lagged behind its smoothing, swelled and stuck after every pause, and ran the
display's big FFT for one band.

**A link uses the band's own swing, and silence moves nothing.**
`MusicLinkFollower` (through `BandRange`, which the beat engine shares, and `mod_route.h`, step for step) measures the band
between an adaptive floor and ceiling, its full range being the band's own
swing between `MIN_RANGE_DB` and `RANGE_DB`, so a loud, flat master still moves
the setting the whole way rather than sitting at the top. Below the quiet
limit neither moves: a pause used to drag the floor to −120 dB, and the song
after it read as full for a dozen seconds. After a pause both start again just
under the first sound and settle within `SETTLE_SEC`.

**A rate is a target only when it adds to a phase, never when it multiplies
the clock.** The 3D letter wave runs on a clock of its own,
`rememberLetterWaveSeconds`, which each frame moves on by the frame's length
times the wave speed (linked or not) and wraps at 20π, a whole turn of every
term the letters use. It was the app clock times the speed: the slider then
threw the letters to a new pose at each step instead of speeding them up,
looked dead while dragged, and a link on it would have shaken them every
frame. One clock for the app, so every line rides the same wave; it stops
with "Disable animations", and unlike the glass it runs under the CRT over the
whole app (see the CRT paragraph under glass).

The knobs are the same rule in native code: the engine keeps each linked
knob's own value (`Route::base`) and saves *that*, so a mix saved mid-song
holds what the listener set, not where a kick left it. A knob turned while
linked sets its own value and leaves the sound to the link.

**Settings › Appearance links the CRT effect as the Studio does.** The tab sits
in `StudioMusicLinkScope`, which hands it the Studio's own link host, sheet,
editor and undo on `LyricsFxStudioViewModel`, so a link made there is the
Studio's and the Music links page's, never a second copy. The curve and tilt
link in both places (taps follow them; see the CRT paragraph below); the zoom
stays unlinked.

**The Music links page keeps presets of its links.** A presets card under
the master switch: a `GlassChoiceChip` per saved set (tapped, it replaces
every visual link on the page in one write, `MusicLinksRepository.replaceAll`,
with an editor left open closed first and an Undo bar for the set it
replaced), and three equal glass pills, Save, Import and Export. A preset is
the page's visual links with each one's pause, never the mixer's knob
links, which name a mix's own effect slots and travel with mixer presets.
The set in use is marked by its links, in any order (`MusicLinkPresets.
matches`), and only it can be deleted. Saved sets live in one file on the
phone (`MusicLinkPresetStore`, like the CRT presets), and do not sync; a
file is `tryptify-music-links` version 1, cleaned by `VisualLinkCodec.
sanitize` on the way in, so a newer one opens as far as this build
understands it and one left with no links is refused rather than clearing
the page (`MusicLinkPresetsTest`). The name prompt is an opaque dialog (see
Glass). Every pill label on this page is one line that shrinks before it is
cut and is cut with an ellipsis (`PillLabel`); a plain `maxLines = 1`
wrapped "Resume the link" after "the" and showed only that line.

The link sheet and the editor are in-window glass, siblings of their screen's
haze source, never a dialog or a `ModalBottomSheet` (see Glass). The live
reach and position on a slider or knob are drawn in the draw phase from
`MusicLinkHost.liveValue`; they redraw the control and recompose nothing.

The editor takes nearly the whole window: from under the status bar to just
over the system bar, with `HideAppChrome` putting the tab bar and the mini
player away while it is open. Fitted under a preview and over the bar, it had
room for its title and its first row, and every choice was a scroll away. The
meter in its band picture is what shows the link moving.

Appearance's cover glow links in the same scope: its radius and brightness
(`IntSettingSlider` with a `linkKey`). The cover
glow is drawn in cover-art view, so the player runs its two links there
(`VisualLinkTargets.COVER_KEYS`) while the rest of `lyrics.` wait for the
lyrics. Colour transition is not linked: it is an animation's length, read in
composition.

Every Studio tab links, not only Lyrics. A key's prefix is the part of the app
that draws it (`LinkArea`): `lyrics.`, `player.` (the play disc, chevrons and
dock), `panels.` (the mini player, tab bar and every pane), `tv.` (the CRT
effect) and `visualizer.` (the ambient visualizer). Three drivers run them,
each where its renderer lives:

- The app's own, in `MainActivity`: `panels.` and `tv.`, which are on every
  screen. It reads `MusicLinksRepository.previewVisualLinks`, so the link open
  in an editor runs there too and the CRT moves while it is shaped.
- The player's, in `MainPlayerRoute`: `player.`, `lyrics.` while the lyrics
  show, `visualizer.` while the ambient visualizer is the background. Its
  `parent` is the app's driver, so `LocalVisualLinks` there has both.
- The Studio's, over the whole screen: every saved link plus the draft, for
  its previews.

Which glass a renderer is drawing is `LocalGlassArea` (PLAYER inside the player
route and the Player tab's preview, PANELS everywhere else). Glass reads its
live values in its layer and draw blocks from `rememberLinkedGlass(base)`
(`.value`), never from `links.glass(base, area)` itself: that call reads the
links' values, which are new on every frame while anything is linked, a lyric
setting included, so every pane's block ran on every frame, rebuilt its effect
and had the GPU draw it again for glass that had not moved (the player at 64
frames a second, 30 to 40 slab effects rebuilt in each; the live log,
2026-11-14). The state it returns changes only when the glass does, and its
equality policy is what makes that true (`LinkedGlassTest`). The haze frost goes through `Modifier.glassFrost`, whose effect reads the
linked glass while it draws (`GlassFrostStyle.glass` is the state, and below
Android 12 Haze's `HazeBlurStyle` block reads it). Never build the frost's
blur or tint from the glass settings in composition: the blur would ignore
its link.

The CRT effect draws `appLive.tv(tuning)`, and touches are bent through that
same live shape, so the curve and tilt can be linked. **A gesture keeps the
tube it started on** (`gestureTube` in `MainActivity.dispatchTouchEvent`), from
the first finger down to the last up. Bent through each frame's shape, a finger
held still would drift with the beat and a tap could become a scroll; held, a
tap lands where it was seen. The lyrics' own curve still steps aside by the
tube as set (`LocalAppTube` is `appTvNow`), so a linked curve does not switch
it on and off with every beat. The ambient visualizer's
render thread is handed its live opacity and black point (`updateLive`), NaN
meaning "as saved", since it is a GL thread that cannot read Compose state.

What a link may not move, and why, is the list in `VisualLinkTarget`'s doc.
`VisualLinkTargetsTest` holds every target to a ♪ in the Studio's source and
every ♪ to a target, and checks each one moves its own setting and no other.

### Titles over descriptions

**A title is SemiBold and its description Regular, two weights apart.** The
theme's titles (`titleLarge`, `titleMedium`, `titleSmall`) and row title
(`bodyLarge`) are SemiBold; descriptions (`bodyMedium`, `bodySmall`) are
Regular. At one weight a Settings row's name and the line under it read as
one, told apart only by size and colour; Medium over Light was tried and read
too thin. `titleLarge`, `titleMedium` and the row title are a size under where
the app had them (17, 15, 15 sp against 18, 16, 16) and keep the line heights
they had, so no row changes height. All of it lives in one table,
`TypeDefaults` (`domain/model/TypographySettings.kt`), which `buildTypography`
reads.

**A title over a description takes its style's weight; it does not force
one.** The titles that used to force Bold or Black (the link editor, the
Theme Store, sheets, headers) now inherit their style, so the typography table
reaches them. Text that is not a title keeps its own weight: numbers and
readouts (Stats, the EQ's values), labels and buttons, Car Mode, Trypt Mania.
Plain text drawn in `bodyLarge` (the lyrics' plain view, the search field,
"no lyrics") pins Regular, since that style is the row title.

**The typography table** (Settings › Fonts, under the fonts): Material's
fifteen styles, each with its own font, weight (Thin to Black), size, letter
spacing and letter width, stored as `TypographySettings` and applied in
`buildTypography` over `TypeDefaults`. A style left alone follows the main
font, the defaults and the page's Width; the text-size setting scales the
table's sizes too; a bigger size takes a taller line in proportion. Every
font loads at all nine weights (`loadAppFontFamily`), so a variable font draws
each one.

**Width is drawn by the font where it can, squeezed where it cannot.** The
page's Width (70% condensed to 130% wide, in steps of 5) and a style's own
width go through `loadWidthFont`: a font with a `wdth` axis (Bricolage,
IBM Plex Sans, Instrument Sans, any import whose every cut has one) is
declared at that width, and whatever its axis cannot reach, and every font
without one, is a `TextGeometricTransform` squeeze. Touches and layout follow
the squeezed text, since Compose measures it as drawn.

**The Fonts page is condensed** (the owner picked it from four mockups): the
font being tried is one row with its Use button; the text panel holds the
size steps as one segmented line and the Width slider; the fonts in a grid
(below), a hold on an imported one deletes it; and the table edits
every style in its own row, a weight menu and size and width steppers, with
the font and letter spacing in a menu on the style's name. No row opens: a
change is made where it shows.

**The fonts are a grid in two sections, not a flow of chips** (the owner,
2026-12-04, from a screenshot: "chaotic"). Built in first (Inter, the
default, then the rest A to Z), then Your fonts (imports and Google Fonts
downloads, A to Z, with the hold-to-delete hint), then Import and Google
Fonts side by side. Two equal columns; every tile one height (44 dp) and every
name one size at one weight, in its own letters, cut with an ellipsis; the
check for the font in use is in the theme's font. As chips each sized by its
own face, a wide one (AKIRA Expanded) took a whole line, a small one (Game
Over) shrank to a sliver, and the rows zig-zagged. A copy of a built-in font
among Your fonts stays listed (the owner's choice); Google Fonts treats a
family that ships with the app as already in the library
(`builtInKeyFor`) and only previews it, so it adds no more copies.

**The Fonts page reads its fonts off the main thread, once.** Each chip is
drawn in its own font at the one weight it shows (`loadSampleFontFamily`), the
preview in the whole family, all read on the IO dispatcher and preloaded
there; until then the chip is in the theme's font. What it reads is kept while
the page is open, so a chip scrolled away and back is not read again, and an
imported font's family comes from its files as read once each
(`FontFamilies.cutOf`, by path, size and date). Each chip used to read its file
in the frame that drew it, and an imported one every file in the library to
find its family: with a long list of fonts the app froze.

**The lyrics' font picker draws each font in itself, by the same rule**
(Visual Studio › Lyrics › Font, `FontPicker` in `LyricsFxStudioScreen`;
"every font displaying with their respective font", the owner,
2026-12-09). Each family's name in the open list, and the chosen one's in
the line that opens it, is in that family's upright cut nearest Regular,
read on the IO dispatcher and preloaded there (`rememberFamilySample`),
only while the list is open, and kept while the page is. The cut comes from
the family the list already holds, never `loadSampleFontFamily`, which
would read the whole folder again to find it. Every row is one height (44
dp), so the list does not move as fonts arrive.

**Google Fonts is a browser like the headphone list** (`GoogleFontsScreen`,
from "+ Google Fonts" beside "+ Import"). It is laid out as
`HeadphoneSelectScreen` is and opened the same way (a full-screen dialog): a
header with the count, Refresh and Close; the category chips
(`GlassChoiceChip`, All first); a permanent `SearchOverlay` whose height goes
to the list as content padding, with the headphone list's forgiving search
(`HeadphoneSearch`); the families A to Z under sticky letters, with the A–Z
sidebar. Keep it matching that screen rather than the Fonts page's chips:
two thousand families as chips is the frozen page above again. The list comes
from google-webfonts-helper (`GoogleFontsCatalog`), saved for a week and
shown offline from the saved copy, as the headphone list falls back to its
saved one. A tap downloads the family whole, every weight and slope, asked for
with every character set it has (asked for Latin alone, the file is cut down
to Latin), from fonts.gstatic.com only, and hands the files to
`FontLibrary.import`, so every check an import gets still runs. **The
browser stays open after a pick** (the owner's call, 2026-12-04): the row
turns "In library" and more can be picked; the last one picked waits in the
page's preview row, with its Use button, when the browser closes. Getting a
font never changes the app's font. A family already in the library is only
previewed: it is known by the family its files name (`importedFamily`), not
only the name it is listed under, which carries the style for a family whose
one cut is not Regular ("Buda Light" for Buda), so such a row never turned
"In library".

**Each row is drawn in its own font, from a preview of its name alone.**
Google's stylesheet service (`fonts.googleapis.com/css2?family=…&text=…`)
cuts the family down to the letters of its name: about 6 KB of TrueType from
fonts.gstatic.com, where the whole family is hundreds of KB. A row asks for
its own when it is on screen (`rememberGooglePreview`), off the main thread
and preloaded there like the page's chips, at most six at once
(`GoogleFontsRepository.PREVIEW_LANES`); a row scrolled away cancels its
fetch. Previews are kept in `cacheDir/google_fonts/previews` (all of them
would be about 12 MB); the browser keeps the 200 most lately shown read
(`recentPreviews`), not every row scrolled past. A preview Google refuses for
good (`GoogleFontsCatalog.isLastingRefusal`), or whose file Android cannot
draw, is not asked for again until Refresh or a restart. One that only could
not be reached (no network, a timeout, a busy server) is asked for again the
next time its row is shown: marked like the others, a browser opened offline
stayed in the theme's font after the network came back. The name sits in a
box of fixed height, so a row keeps its
place when its font arrives, and is drawn at Regular, the one weight a
preview has. Until then, and for a family with no preview, the row is in the
theme's font. `GoogleFontsCatalogTest` holds the parsing, the preview URL and
the host rule.

### Text on glass

**Text on glass follows the glass, not the theme** (`GlassInkScope`). Every pane
of the shared material (`GlassPanel`, `PressableGlass` and so `GlassPill`) and
the mini player and tab bar work out how the glass looks as one colour — the
frost over what is behind it (`LocalGlassGround`, the page unless a screen says
otherwise; the galaxy says deep space), and the slab's tint over that — and give
their content light ink on dark glass and dark ink on light, with the accent
and the quieter text moved only as far as they must to read (4.5:1, as a chip's
small label is written in the accent). The theme's own ink is the wrong
answer on dark glass in a light theme, and the other way round. Nested glass
tints its slab with the parent's original accent (`LocalGlassAccent`), not the
readable one, so a chip on a sheet stays the sheet's material. `GlassInkTest`
sweeps grounds, tints and opacities and asserts AA for the text everywhere.

**The player says what its glass stands over** (`LocalGlassGround` provides
`playerGlassGround`). The player paints its own dark background in every theme,
so its panes — the Speed panel, the audio tools, the preset browser — work their
ink out against that, never the theme's page. Against a light theme's page they
decided they were light glass and drew dark text on dark red. `PlayerGlassGroundTest`
sweeps covers from white to black. And a switch on glass takes its "off" colours
from the ink too (`glassSwitchColors`): Material's own come from the theme's
surface, which the ink does not move, and were a white pill on dark glass.

**Every scheme is made readable where it is made** (`withReadableText`, in
`TextContrast.kt`). The light and custom schemes always had a contrast floor;
the fifteen dark ones were written by hand without one, and measured
(2026-12-24) red error text was under 4.5:1 on every one's sheets, tertiary text
down to 2.2:1, and Midnight's, Cyberpunk's and Dracula's accents failed as
labels. Now each text colour is 4.5:1 on the page, cards, sheets and menus and
each accent 3:1 on the strongest containers. A colour that already reads is not
touched. `TextContrastTest` checks every theme and sweeps custom ones.

**Quieter text is `quiet(alpha)`, never `copy(alpha = …)`.** A fade picked on
one theme disappears into the cards of the next. `Color.quiet` fades as far as
was asked for or as far as still reads on the theme, or on the pane it is in
(`LocalTextGround`). White text on the player fades to 0.66 at the least: the
wash behind it can be a mid grey. Disabled controls and watermarks are the
exceptions, and icons and dividers are not text.

**The cover's accent is made readable too** (`DynamicColorScope(ground = …)`).
Say what the subtree is drawn over when that is not the theme's page: the
player is black in every theme, and a navy cover's accent was a label nobody
could read. The glass keeps the cover's own colour (`LocalGlassAccent`).

**A selected chip's rim is `matchParentSize`, never `fillMaxSize`.** Filling made
a selected chip as wide as the room offered: invisible in a scrolling row, but in
a plain `Row` or a `FlowRow` it swallowed the line and squeezed its label to a
letter a line.

### Home-screen widget

**Flat glass, no gradients** (`widget/NowPlayingWidget.kt`). One see-through
pane that the wallpaper shows through, the way ColorOS draws its own glass,
with a 1dp edge. On it: the sharp cover, the text, the previous/next glyphs, a
play disc and a progress line on a faint track. A version with the cover
blurred and frosted behind everything, a top sheen and gradient discs was tried
on a ColorOS 17 phone and rejected as ugly: do not bring back the blurred
cover, a sheen or any gradient.

**The look is the listener's**, under Settings › Appearance › Home screen
widget (`WidgetSettingsScreen`, the owner asked for it): glass Light, Dark or
Album colour (the cover's *average* colour, flat), opacity 0–85% (default
Light at 18%), the edge, the cover, the progress line, a Solid or Glass play
disc, and the text: Auto, White or Dark. The average is taken over a 16×16
copy of the whole cover (`averageColor`); a filtered scale straight to 1×1
read only the pixels at its middle, and a white subject on a red cover made
white glass. Kept in its own DataStore (`WidgetStyleStore`, `widget_style`),
not synced: it is about this phone's home screen. Every option stays one
flat colour at an opacity.

**The text colour follows the glass over the wallpaper** (`resolveWidgetLook`,
Text: Auto). The pane is judged over the wallpaper's main colour, which Android
gives any app without a permission (`wallpaperGround`, `getWallpaperColors`;
`GROUND`, a dim colour, only when it cannot say), and past luminance 0.2,
where white and near-black read equally, the ink turns dark, and the solid disc
with it. It used to be judged over the fixed dim colour, and on the owner's
light wallpaper the widget drew faint white text on light glass (seen on
device). Text: White and Dark override it, for a wallpaper whose main colour is
not what sits behind the widget. `WidgetStyleTest` sweeps every glass, cover,
opacity and a range of wallpapers for 4:1. The widget and the Settings preview
both draw from `resolveWidgetLook`, and the preview stands on the wallpaper's
colours and shows the song the widget is showing (`NowPlayingSnapshotStore`),
so it cannot drift from the widget. Settings reads those colours off the main
thread (a binder call) and shows nothing until it has them, as with the saved
style, so the stand-in colours never flash.

**A widget's tint drops its alpha. Translucency is a background colour.**
Glance's `ColorFilter.tint` becomes `ImageView.setColorFilter`, which is
SRC_ATOP: it keeps the drawable's own alpha and only mixes the colour in. The
first version drew the pane as a white shape tinted "dark at 22%", and it came
out solid light grey with no wallpaper through it; the glass play disc came out
solid white with its white glyph lost in it (seen on device). So the pane and
the clear play disc are `background(ColorProvider(...))` with a corner clip
(round from Android 12, square below), the solid disc is a tinted shape
(`widget_glass_disc`, opaque, round everywhere), and the edge keeps its 0.35
alpha in the drawable (`widget_glass_edge`) and takes only its colour from the
tint. Never tint anything with a translucent colour. The style is collected in
the widget's composition, not read once, so a change in Settings redraws a
widget whose session is still open.

**Three picker entries, one widget.** `NowPlayingSmallWidgetReceiver` (2x2),
`NowPlayingWidgetReceiver` (5x2: the full width of ColorOS's five-column
grid, the owner's ask; the original class name, so widgets already placed
stay) and `NowPlayingLargeWidgetReceiver` (4x4) all host `NowPlayingWidget`,
each with its own `now_playing_widget_*_info` and picker preview
(`layout/widget_glass_preview*`, the default look). Every entry resizes;
the widget is laid out at its **exact** size (`SizeMode.Exact`), and
`pickLayout` (`WidgetSizing.kt`) picks what fits: 2x1 compact, 4x1 bar, 2x2
square, 4x2 and wider medium, 4x4 large, with the cover grown into the room
there is (`mediumCover`, `barCover`, `largeCover`). Never go back to fixed
`SizeMode.Responsive` buckets: the medium bucket asked for 140dp, ColorOS
reports a 5x2 a little shorter, and the launcher fell back to the bar, a thin
row with a tiny cover in a tall empty pane (seen on device). `WidgetSizingTest`
holds the ColorOS sizes and checks the medium layout fits wherever it is
picked.

**The corner is the launcher's** (`widget_glass_radius`, the system's
`system_app_widget_background_radius` from Android 12) and the root carries
`appWidgetBackground`, so on ColorOS, One UI and Pixel it rounds like the
widgets beside it.

**Speed & pitch** is a separate 4×3 launcher entry. Both columns control
the same playback speed. Use the player's PitchRatio.step and nearestSemitone
for semitone speed, even before BPM detection. At 160 BPM, +1 gives 169.5 BPM.
Pitch correction determines whether the key follows the tempo. Leave the
independent transposition effect alone, including on reset. A known source
tempo gives whole-BPM steps. While it is unknown, show the multiplier and
adjust it by 0.01. The detector and actual playback rate come from the
running service. A redraw never connects a controller. Preserve the glass,
wallpaper contrast and edge rules above. Load album colour outside the
command lock. The last widget removal releases both observers and artwork.

### Search bars

Every search bar in the app is `SearchOverlay` + `GlassSearchBar`. There is one
behaviour and it is not negotiable:

- The bar **floats over** the content. It is never a row in the screen's Column.
  Laid out inline it pushes everything down and the list then clips at its own
  new top edge, so rows vanish at a hard line an inch short of the glass.
- Opening it **hides nothing**. The bar's measured height is handed to the
  content, which passes it to the scrolling container as **`contentPadding`** —
  not padding on the container, and not a Spacer. Content padding starts the rows
  below the glass while leaving them free to travel up behind it, which is the
  whole point: nothing covered at rest, rows sliding under the glass as soon as
  you scroll.
- The height is measured **on the bar itself**, not the `AnimatedVisibility`
  around it — that animates the container's height, so measuring there reports a
  value climbing from zero and the inset chases it.
- Fixed chrome the bar must never cover: Settings' tab rail sits *above* the bar
  (it says which of eleven tabs you are on, and searching is exactly when you are
  about to be moved between them). Discover's genre rail lives on the page, not
  inside the bar's pane — a pane four rows deep covers the feed it filters.
  Discover's bar is the field alone, one row like every other: its "Browse the
  map" line made it twice their height, so the map and "no match" live in the
  genre row under it.
- In Discover's Ask and Explore fields, accent only whole genre names and
  aliases within the typed query. Preserve spelling, selection, IME composition
  and cursor offsets. Other glass fields keep their usual text styling.
- Library › Local and My server are pages of their own under the Library chips,
  and they had the inset as `padding(top = …)` on their Column, so the bar sat
  in a strip and the list clipped under it (seen on device, side by side with
  the Search tab). Now, as on the Search tab, the open bar takes the header
  row's place (its own button closes it) and the list under it gets the inset
  as content padding: Local lists every song until something is typed, My
  server keeps the section that was open. `SongList`, `AlbumGrid` and
  `ArtistList` take a `topInset` for this. Local's selection bar is fixed
  chrome inside the overlay, so while it shows it is moved below the glass and
  the list takes no inset.
- The Search tab's history (an empty query) takes the inset as content
  padding too (`SearchHistoryContent(topInset)`); it was padded, and clipped
  under the bar. The debug log's filter and the HRTF database's filter were
  inline text fields above their lists; both are permanent `SearchOverlay`s
  now, with the log's level chips and the database's status line in
  `barContent`.
- Settings' form runs full height under the bar, with the inset going to each
  tab's own `LazyColumn` via `LocalSettingsSearchInset`. Pushing the form down
  instead leaves an empty strip behind the glass, and glass with nothing behind
  it paints its own base colour: the rectangle.

### Press feedback

Clickable glass swells under the finger — the shader's dome, following the press
position, not a flat scale. `GlassPress` / `Modifier.glassSqueeze` /
`PressableGlass` carry it. The dome's radius is a fraction of the pane's longest
side for a pane that *is* a button; the shader's own default (a sixth of the
width) is for picking one icon out of a row, like the transport and dock.

List rows keep the quieter scale squeeze; a full dome on a wide text row reads
heavy.

**Every button in the player's sheet is `PressableGlass`**: the four status
cards and the Visualizer and Waveform buttons under them, one material and one
corner. Those two stayed on the old frosted tint after the cards moved,
and read as dark outlined tiles beside real glass. Their "on" is the accent
and a ring, not a stronger tint: glass has none to switch to.

**The sheet's switch rows end with ReplayGain.** Under the buttons sit
Compressor, Inflator and Crossfeed, each a `ToggleRow` whose long-press opens
its page, and ReplayGain last: on is the smart mode, as Settings › Audio's
own switch sets it, and its long-press opens that tab
(`SETTINGS_TAB_AUDIO`, derived from the tab list, never a number), where
its other modes and the target are. The same setting as Trypt Mania's Audio
tab and Settings › Audio: one value, three places to flip it.

**A press's swell is animated into `GlassPress.amount` by the animation
itself** (`animate { press.amount = value }`). It must never be copied across
in a `SideEffect`. The copy only runs on recomposition, and an animation read
only inside the `SideEffect` never causes one. The swell then freezes wherever
it was when the finger lifted, and every pill stays half pressed.

**A dome is released by its own spring, wherever two presses share a slab.**
The mini player's slab has one dome for three presses: the two controls
(`bulgeAmt`) and the bar (`barPress`). Which of them the slab shows is asked
of the amounts, not of the finger (`controlLive`): a control's dome stays the
slab's until its spring has brought it back to rest. Asked of `anyPressed`
alone, the slab switched to the bar's amount, 0, the moment the finger
lifted, and the dome vanished in one frame while the Studio's preview dock
eased out beside it (the owner's recording, 2026-11-17). Never pick a
press's value by whether it is held.

**Every glass button and pill is the panel recipe, never a faint slab.**
`PressableGlass`, `GlassPill` and `GlassChoiceChip` draw through
`GlassMaterial`, the same layers `GlassPanel` uses: the live lens or the
haze frost, then a **solid** slab with `lensCorner` (`Dp.Infinity` for a pill or
a disc). `PressableGlass` used to draw its slab at a tenth of the tint, so every
button and pill in the app looked like the low-performance fallback even where
the shader runs. Their material is the Studio's UI panels settings
(`LocalMiniPlayerGlass`), the universal glass. Only the player's own controls
pass `LocalPlayerGlass`, like the status grid. There are no stock Material
`FilterChip`s or `AssistChip`s left; a row of choices is `GlassChoiceChip`.

**A pill frosts `LocalGlassBackdrop`, which a page provides only for a source
its pills are siblings of.** Discover provides its page backdrop. With none,
the pill is the shader glass without a frost under it. That is still glass,
not a broken blur.

**A screen borrows the mini player through a stable handle**
(`TakeOverMiniPlayer`, `MiniPlayerSlot`). The nav host reads only
`slot.handle`; the bar reads `handle.takeover`. The screen hands over a new
takeover on every composition. If the nav host read it, the nav host would
recompose, recompose the screen, and be handed a new one forever. Swipe to
discover uses it: while the deck is up, the bar shows ✕, undo and ♥ punched
into its glass instead of the track, at the same height, and a swipe along the
bar skips or keeps.

**Settings has one home per setting.** The font size (the five steps and
Use system font size) is on the Fonts page, in the text panel beside Width; Appearance keeps only the Font Library row that leads
there. There is no Now Playing group: the view mode is what a tap on the
player's artwork changes, the player's tint is Appearance › Dynamic Colors,
and the blurred album background is always on. The two removed switches
read as on whatever was stored, so nobody is left with one off and no way
back. A copy of a setting in a second place is not a convenience; it is two
switches that can disagree.

**The music folders are one list shown in two places, never two lists.**
Settings › Library › Music folders (the owner asked for it there, with +)
and Library › Local's Folders both read and write the user's folder roots
(`PreferencesManager.userFolderRoots`), add through
`ScanCoordinator.addFolderAndScan` and remove through `excludeFolder` behind
the same `ExcludeFolderDialog`, so a folder added or removed in one is gone
from or there in the other at once. A second store of folders for Settings
would be exactly the two switches above. An empty list scans the whole
phone, and the row says so.

**StepMania packs join the library through that same list, and are each one
song.** Music folders › Add StepMania packs adds the folders Trypt Mania's
linked packs are read from (`GlyphPackLibrary.linkedFolders`) to the user's
folder roots, never a list of its own, and adds none to a whole-phone library,
which holds them already. The scanner shows a linked pack song with its chart's
title and artist over the file's tags (StepMania music is often an untagged
OGG), the pack as its album, its album artist the pack's one artist or "Various
Artists" so a pack is one album, and the song's picture
(`GlyphPackLibrary.libraryTags`, `MediaScanner.withPackTags`); a row read before
its pack was linked is read again for it (`needsPackRetag`). In Trypt Mania a
library song whose file is a pack song's music is dropped for the pack's
(`GlyphSongRepository.songs`), so it is listed once, with its chart, and never
counted in "Chart every song without one", which would send a hand-made chart's
song to the paid chart server. "Play in Trypt Mania" finds it by the file
(`findRequested` reads a linked song's document as its path). Trypt Mania's own
pack folder (`<chosen folder>/Tryptify`) is left out of every scan without
touching the user's exclusions: each chart made in the app is written there
with a copy of its music, and the copy was its song a second time. Copied (ZIP)
packs live in the app's own storage and are not in the library.

**New playlist's File tab imports two formats, CSV and M3U**
(`CreatePlaylistDialog`, `IMPORT_FORMATS`; the other chips still say they are
not supported). They are different imports behind one button:

- **A CSV is matched against the streaming catalogues**, as before.
- **An M3U (`.m3u`, `.m3u8`) is matched against the music on the device**
  (issue #155, `M3uPlaylistImporter`): it lists files, so each song is looked
  up in the local library by its path, then by the end of its path, then by
  its `#EXTINF` artist and title (`M3uLocalMatcher`). Songs that are not on
  the device are left out and counted in the toast; a stream's address is
  never matched. Where two files fit equally the song is left out, not
  guessed.
- **Its picker offers every file** (`*/*`). An `.m3u` has no one type across
  file managers, and a filter greys the playlist out on some of them.
- **Changing the format forgets the picked file**, so a CSV is never read as
  an M3U. An M3U needs no name typed: blank takes the file's `#PLAYLIST`
  name, else the file's own.
- Strict album matching and the Spotify / YouTube Music chips
  are about catalogue matching and do nothing for an M3U.

`M3uTest` and `M3uLocalMatcherTest` hold the reading and the matching.

**A playlist exports as an M3U from its ⋮ menu** (`PlaylistScreen`,
`M3uPlaylistExporter`; the listener's own playlists).

- **Which songs are files is worked out before the picker opens.** A file the
  picker has made cannot be un-made reliably, so a playlist none of whose
  songs is a file says so and never shows a picker.
- **A song is listed when another app can open its file**: the file the app
  would play it from (`LocalTrackLocator`, as every play asks), in shared
  storage (`isSharedFile`). A streamed song has no file; a download in the
  app's own storage (`Android/data`) or behind a `content://` address is one
  no other app can read. Those are left out, and the toast gives the count
  ("12/15 tracks") and says what was left out.
- **The file is `.m3u`, created as `audio/x-mpegurl`**, written as UTF-8
  without a byte-order mark. With another extension the system's picker adds
  `.m3u` after it; with a mark some players read it as part of the first
  line.
- **Its icon is the mixer's export mark**, not Download, which on this screen
  means fetching the songs.

`M3uTest` holds what is written (and that it reads back the same), and
`M3uPlaylistExporterTest` which paths are listed and how the file is named.

**Playlist Import in Settings is the link import.** No account needed: the
link is looked up as it is pasted (`rememberSpotifyLinkPreview`,
`LinkPreviewCard`, the same pieces as Library › Playlists › New playlist),
and Import Playlist reads the public playlist (its first 100 songs). There is
no Spotify account any more, and nothing here waits for one: the sign-in, the
browse of your own playlists and Liked Songs went with it.

**An imported font is a family, not a file.** Fonts arrive as a file per
weight; the library groups the files that name the same family
(`FontFamilies`: the typographic family, else the legacy one without its
weight word) into one entry, "Imported · 3 styles", and deleting it deletes
them all. A chosen font is stored as one file's path, and loading it brings
the rest of its family, each file at its own weight and slope
(`loadAppFontFamily`, and the lyrics' font through `loadImportedFontFamily`),
so a SemiBold title draws the SemiBold file. A family of one file is declared at
every weight over that file, as before. `FontFamiliesTest` runs it on the
app's own Inter, which is five files.

### Pages and the tab bar

**The app has ONE pager over one flat list of pages** — Home, Discover, World
radio and the Library sections — held in `APP_PAGES` (`ui/navigation/AppPages.kt`)
and ordered by the `page_order` preference, plus Search, which is always there.
There used to be two nested pagers, an outer Home/Discover/Library and an inner
one over the Library's sections. Do not reintroduce a second pager, and do not
pin any page to an index: `local` was pinned to page 0 for a long time, which is
why moving it in Settings did nothing.

**The nav bar and the Library switcher both drive that one pager.** (Users see
it called the nav bar; the code and this file still say tab bar.) The bar is
Home · two chosen pages · Library in a glass pill, with Search as a round button
beside it (`GlassTabBar`, `AppTabs.kt`). Library is one tab over every Library
section; the chip row at the top of the Library page (`LibrarySectionSwitcher`)
moves the same pager to a section, and is not a pager of its own. A tab tapped
from a pushed screen pops back to `home` first, because the pager is only drawn
while the NavHost is there.

**The bar is the mini player's material, built the mini player's way.** It is a
sibling of the haze source, never inside it; its slab is drawn solid and its
glyphs are punched out of it, as the player's action dock does; and it asks
`rememberLiquidGlassAvailable()` before drawing that slab, because a solid
slab without the shader is an opaque block with holes in it. Its titles are plain text, not punched: the
glyphs are chunky because the bevel needs about 3dp of stroke to read as an
edge, and an 11sp title's strokes are thinner than the bevel.

**Without liquid glass, the bar is Material 3's.** Whenever the panels' glass
cannot run — "Remove liquid glass", the UI panels tab's glass switched off,
or a phone before Android 13 — `flatChrome` is
`!rememberLiquidGlassAvailable(miniPlayerGlass)` and the app shows
`FlatTabChrome`: a `NavigationBar` across the bottom with every tab in it,
Search included, and the mini player docked flat above it. It stands on the system bar's inset
itself, so `chromeHeight` has its own value for it (`FLAT_NAV_BAR_HEIGHT`),
and it does not fold. The floating pill without its glass was a shape with
nothing under it.

**Scrolling down folds the mini player into the bar; scrolling up unfolds it.**
It is driven by nested scroll at the nav host, so every list drives it without
knowing. Lists pad by the bar's *expanded* height even while it is folded — a
padding that followed the fold would jolt the list mid-scroll.

**The two middle buttons are the listener's choice**, from `NAV_BAR_CHOICES`:
Discover, World radio and the Library sections, Discover and World radio by
default (`nav_bar_slots`, synced). Read them through `sanitizeNavBarSlots`,
never raw: it guarantees two different pages the bar can hold, whatever came
from storage or sync. A pinned Library section lights its own button, not
Library's, and Library skips it, so two buttons never open the same page. A
hidden page loses its button but keeps its slot.

**"Hide mini player when the nav bar shows" makes the two take turns.** The open bar
is the tabs alone, with no mini player stacked over them. The folded bar is
unchanged: the current tab's bubble, the mini player, then Search. Both states
are one row, so the expanded height lists pad by drops the mini player's row.
The open bar then has no way to the player except scrolling, which a short page
cannot do. So a tap on the tab you are already on (otherwise a no-op) folds
the bar. Do not make that tap switch or reload the page instead, and do not
start pages folded: tab switching would become two taps.

**At a listening party the chrome grows a way back to it.** While a party
is on (`PartyController.active`), a round button with the party's glyph
(`AppTab.PARTY`, a one-tab `GlassTabBar`: Search's glass exactly) stands
over Search, the same 64 dp, and the stacked mini player gives up that
width for it, so the two share its row. Folded, it sits between the mini
player and Search; taking turns, it joins the open bar's row before Search.
On the flat chrome it is a tonal icon button beside the flat mini player.
Its tap opens the party screen, where its glyph is lit; it is never a page
of the pager. When the party is over or left, the chrome is as it was.
Never a second mini player, and never a button drawn in another glass.

**The bar is on every screen but four**: the player, the mixer, Oxford and car
mode, whose own controls run to the bottom edge (`chromeHiddenRoutes`). The
download pill follows the same list. A screen that needs the window for only
part of its life asks for it with `HideAppChrome` instead of joining the list:
either galaxy in full screen, the music link editor while it is open, and
Trypt Mania only while a chart is being played, practised or edited in the map
editor. Its song list, panels and results are menus and keep the
bar like any other pushed screen; putting the whole route on the list hid the
tab bar and the mini player from the menus too. While a screen holds
`HideAppChrome` the nav host runs it full-bleed, so it pads the system bar
itself; stopped above the bar, the black playfield had a strip of theme
background under it, white on a light theme.

**Trypt Mania never has the mini player**, on its menus, song list and results
alike (`miniPlayerHiddenRoutes`, checked by route in the nav host, as well as
`HideMiniPlayer` in GlyphRoute): it keeps the tab bar only. The route is known
before the screen composes, so the bar cannot show there for a frame or after
a run, whatever order the screens' effects run in.

**Bottom padding comes from `LocalBottomChromeInset`, never a number.** It is
measured from where the reading screen ends: pager pages and full-bleed routes
run under the system bar, so theirs includes it; pushed screens stop above it,
so theirs does not. Use `bottomChromePadding` for a list's last row. A screen
that pads the navigation bar itself as well must consume those insets first, as
the genre map's panel does, or the bar is counted twice. The old flat 80dp fell
short of the system bar plus the mini player on every page that runs under both.

**Every page's top bar is a way into Settings**, Search's included. The tab bar
keeps Home reachable from anywhere, which is what makes this hold even with
pages hidden — but a page without the button is still a page whose own chrome
cannot reach Settings.

**Home is never hidden, and the Library keeps at least one section.** Settings
disables those eyes, the view model refuses the write, and `visiblePages()`
restores them regardless — the third layer is not redundant: a hidden set can
arrive from another device's settings sync without either of the first two ever
running on this one. Hiding Discover or Radio removes its tab, nothing more.

**The back swipe fades a page, as Back does; it never shrinks it.** The
nav host sets `predictivePopEnterTransition` and `predictivePopExitTransition`
to the same fades as `popEnter` and `popExit`. Navigation 2.10 gave the swipe
transitions of its own, and their default exit scales the page to 70 %: the
page (Settings, the player, any pushed screen) shrank over an empty background,
since the pager is drawn only once the swipe lands on a tab, and the shrunk
page then faded over Home (seen on device, 2026-12-08). Leave both set
whenever the nav host's transitions change.

**A slider calls its latest callbacks, and a page's draft is a value.** Every
slider is `ui/components`' `Slider` (or `ValueSlider`), never Material's
directly (`SlidersUseLatestCallbacksTest`): Material 3 1.5 keeps the
callbacks a slider was first composed with for a tap on its track. And a
settings page that holds a draft between drag and save writes and reads it
through lambda values (`val drag: (S) -> Unit = { … }`), never local `fun`s:
a callback is reused across compositions while what it captures looks the
same, and a local function's captures (a draft remembered on the stored
settings, new after each save) are not counted. With either, moving one
slider saved the others back to where the page opened, and the 3D
spectrogram started over (seen on device, 2026-12-08;
`Spectrogram3DSlidersTest`).

**The bottom bar's fold is two fades in turn, never a crossfade.** The row
going fades out in the first two fifths of the fold, then the row coming
fades in (`TabChrome`'s `AnimatedContent`). Crossfaded, the full-width bar's
slab and its glass shadow sat at half opacity behind the folded pill and the
mini player for a quarter of a second: a grey slab across the bottom of the
screen with every scroll (seen on device).

### Discover mixes

For you starts with up to four recently played tracks from local history,
a request field and a compact playable mix. Expand the mix for its queue,
modes and individual controls. Keep mood, sort, deck, galaxy, radio and
history in Explore. Keep Settings reachable and preview warnings visible.

Ask and Explore use the same genre suggestions. A genre opens an inline
results page with a single floating glass search bar. Keep the For you feed
and its scroll position for Back. Show only the selected genre on this page.
Search TIDAL, Qobuz and Deezer concurrently without a provider switch. Show
each batch as it arrives, keep the first playable copy of a recording, and
append later matches without moving existing rows.

Playing a row uses its current list. Queue appends the completed list once.
A genre's songs come from its own artists at once (`genre_artists.json`, about
a dozen for each, one from each of its decades in turn, made in
the website's `tools/genre_artists` and shared with it; another page of them
leads each day, `ownArtistsOn`), and what ListenBrainz and MusicBrainz add comes
after. Artists are chosen by their music and nothing else: nobody is left out for
what they did, said or believe, or for their name. **Never make a genre wait for a public service, or depend on one.**
Last.fm's charts and artist tags were taken out on 2026-12-28 (the owner's
decision): it answers those calls with "Pro Required" (error 33) on a free key.
Its sign-in and scrobble calls still take one. Only scrobbling talks to Last.fm, with the listener's own key; don't put the charts back.
A genre's artists once came from MusicBrainz alone, which
allows a request a second: six shelves asked it for eighteen at once, it
refused, and the genre was empty. An artist chosen for a genre counts whatever
label a shop files them under (`GenreEvidence.chose`). An artist nothing was
found for is asked again after a minute, not after a restart.
`GenreOwnArtistsTest` holds it.

**A genre can be played from certain years: two pills, "From 1972", "To
1997"** (`EraPills`), on the genre's page and behind one button in the map's
dock: any two years from 1920 to now, on every genre. A tap on either opens one
slider for both ends with a step of a year at each side of it, for the end that
was tapped (a year is under 3 dp on the slider). The years are kept at every
step, so Play right after one plays them, and the music is looked up once they
have stood still for a moment (`ERA_SETTLE_MS`), by the page that shows it: the
map never re-runs a search left open on Discover. An end that was moved is lit,
the dock's button is lit, and the map's title says the years, so a narrowed genre
never looks like an empty one. When nothing is from those years, the page, the
map's Play and its Tracks all say that, never that the connection is at fault.
Only where the pills are do the years apply: Discover's own cards have none, and
play all of a genre. The years stay from genre to genre while the app
is open and are not stored. Unmoved, the pills show what the genre has records
from (`recordedYears`, never before 1920: Baroque has recordings, not records of
1650). A song is of its release year; a remaster is of its artist's decade,
also when it was remastered in the years asked for
(`GenreEra.has`, `genre_artist_decades.json`). An artist's hits are rarely from
the years asked for, so their records of those years are opened too
(`GenreCatalogue.fromYears`), two an artist at most, or three when the service
dates none of them: each is a request to the listener's server. What was found
when the time is up is played (`gatherInTime`). `GenreEraTest` holds it.

Save is a separate library write. Back keeps the response available. Editing
or clearing the field cancels the previous request. Never fill a sparse genre shelf with
tracks from a neighbouring genre. Never claim measured BPM from a genre range.

Fresh finds excludes saved songs and plays in the local profile. On repeat
requires a saved song or a play. A short list stays short. Hiding a song
applies the deck's 30-day skip to mixes and new decks and offers Undo.
It leaves library favorites and the current playback queue untouched.

### List rows

**The selection bar has "Select all"** (`TrackSelectionBar(onSelectAll)`),
over the list the screen holds whole, the same list its actions read: a
playlist, an album, an artist, Favorites, Downloads, a folder, search
results, a Discover shelf, a genre chart, the local detail pages
(`UnifiedTrackSelectionBar` uses its `order`). It hides once everything is
selected, and on a paged list (Local's Songs), which has no "all" on hand.

**A Downloads row's cover is something the image can open** (`downloadCover`,
`mergeDownloads`). A download's record keeps the cover its catalogue song
carried, and TIDAL's is a cover id, not an address. `DownloadsScreen` handed
it to `CoverImage` as it was, so every TIDAL download showed the music note
(a phone's report of 2026-11-19). The row takes the cover the local library
read from the same file when there is one (a picture on the phone: it needs
no network, and downloads are for when there is none), else the record's
cover made into its address with `buildCoverUrl`. Anything that shows a
`DownloadedTrackEntity.albumCover` straight from the database asks
`buildCoverUrl` first. `DownloadsListOrderTest` holds it.

**Every list row is Material 3, in both looks.** Song rows (`TrackItem`, the
library's `SongRow`, search results), the Library's category tiles, folders,
album and artist cards stand on `materialSurface`, never glass: a list is the
heaviest thing to scroll, and the shader is for chrome. See Glass.

**Every list row is one shared height**, `MonoDimens.listRowHeight`, applied with
`Modifier.height(...)` in place of vertical padding. Songs, artists, genres,
folders, `TrackItem`, search results, the folder browser and the genre detail
list all take it, so a scroll reads as an even column.

Rows used to size themselves to their content, and library content is not
uniform. Three things moved the height: a subtitle whose artist and album did not
both fit wrapped to a second line; a linkable artist carried `linkHitBoxV`'s
inset where a plain "Unknown Artist" did not; and a row whose text was shorter
than its artwork was sized by the artwork instead. Neighbouring rows differed by
up to a whole line.

The height is **derived from the typography, not a dp constant**. The app ships
its own text-size setting (0.85x..1.5x) and rebuilds the type scale from it, and
that multiplies with the system font scale. 64dp is correct at 1.0x and clips the
subtitle above it. `ListRowHeightTest` walks both scales and checks every row
shape against the budget; if you raise a line height in `Type.kt` or add a taller
row, that test is where it surfaces.

**A song's cover is its own, its album's in its own folder, or none.**
Albums are grouped by tags across every folder, so the scanner gives a
coverless song the cover of another song of its album only from the same
folder, and never inside a catch-all album ("Various Artists", "Unknown
Album", "Singles"; `AlbumArtShare`). Before, a coverless song tagged
"Various Artists" took the first cover of any unrelated file with that tag
anywhere: a random picture. A song with no rightful cover shows the note.

**"Find album art" asks, and takes only the same song.** In a song's ⋮
menu for a file on the phone, and on the selection bar of a folder (Select
from a song's menu, then tap to add songs). `AlbumArtFinder` searches the
catalogues this phone has, TIDAL, then Qobuz, then Deezer (one not set up
is passed over); `ArtMatch` takes a result only with the same title
and the same artist within 5 s, or, for an artist tag that names nobody,
within 3 s, and none is better than a guess. The cover goes in the app's
artwork store (`ArtworkStore.putFound`), never into the music file, and the
scanner reads it back after the file's own picture and before any sidecar,
so it lasts through rescans. A song with its own embedded picture is left
alone.

**The subtitle is capped at one line** in both `ClickableArtists` and
`TrackArtistAlbumLine` — the outer `FlowRow` too, not just the inner one. The
album segment is appended outside `ClickableArtists`, so capping only the inner
row still let "artist • album" wrap. With a fixed row height a second line is
clipped rather than shown, so the cap is what keeps the text intact.

**Holding a song row plays it for 25 s, and lifting the finger stops it.**
`SongPreview` (one app-wide player, separate from the main one) plays from the
song's remembered drop, else a third in, and the row fills left to right behind
its text, from the accent through amber to red as the time runs out
(`Modifier.songPreviewHold`, `previewFillColour`). Rows take it through
`LocalSongPreview`, given at the nav host the way `LocalPlayInTryptMania` is, so
no screen wires it by hand.

**A held song streams lossy.** `SongPreview` asks the resolver for
`AudioQuality.HIGH` (AAC 320 on TIDAL, MP3 320 on Qobuz and Deezer): a
25 s preview of a song that may never be played should start in a moment
and cost little, not fetch a Hi-Res FLAC that the Qobuz cache fills from
the front. A song already in the Qobuz or Deezer cache whole, at any
quality, plays from disk instead; a file on the phone needs no stream at
all. The listener's quality setting is untouched for real plays.

- **The lift is watched, never consumed.** The watcher reads every event at
  `PointerEventPass.Initial` and leaves it for the row's tap and the list's
  scroll. Consuming the up would leave the row pressed and a scroll that started
  on a row dead. A held row that scrolls out of the list ends its preview, as
  no lift will ever reach it.
- **The main player is paused by audio focus, not by a call.** The preview asks
  for `AUDIOFOCUS_GAIN_TRANSIENT`; Media3 pauses the main player for it and
  resumes it when the preview gives the focus back. With "Play alongside other
  apps" the main player ignores focus and keeps playing under the preview.
- **The start is a `setMediaItem` position, not a clip.** A source that cannot
  seek (a fragmented MP4 over HTTP) plays from the top with a clip, and the
  front-filling Qobuz and Deezer caches start at 0:00 on purpose
  (`SongPreview.startMs`).
- **Hold no longer starts multi-select.** "Select" is in the ⋮ song menu of
  every list that has a selection. Left out on purpose: the queue (hold there
  drags), Trypt Mania's wheel (it previews by itself) and Discover's cards.

**Swiping the player's cover shows the song it goes to.** The next song's
cover rides in from the right and the previous one's from the left, a
cover's width and a 24dp gap from the playing one (`NeighbourGap`; edge to
edge the two read as one picture cut in two) (`SwipeNeighbours`, `NeighbourCover`, in
`MainPlayerRoute`'s hero slot), brighter the further the finger has come
and invisible at rest (in landscape they would sit beside the art). They
are the queue's neighbours as a skip would move: wrapped under Repeat All,
this song again under Repeat One, none at an end without repeat (then the
swipe goes on as it always did, with nothing shown). The pair is held from
the start of a swipe until its cover lands, since the skip moves the queue.
Past the threshold the cover that came in slides into place and is held
over the hero (`landing`) while the player changes song and the hero's own
cover dissolves to it, then fades off: the old cover never flashes back. A
swipe to the right goes to the song before (`skipToPreviousTrack`), as its
cover showed, never to this song's start as the Previous button does after
three seconds. `SwipeNeighboursTest` holds the neighbours.

**A playlist is put in a new order in a mode of its own, by a handle**
(issue #155). Reorder is in the ⋮ menu of the listener's own playlists
(`PlaylistScreen`, off for a playlist of one song and for a catalogue's).
While it is on the screen is the songs and nothing else: the header, the sort
bar, search and the ⋮ menu are gone, the top bar's one action is Done, and
Back leaves the mode before it leaves the screen.

- **The row is `TrackItem` with `dragHandle`, and is only a handle.** A hold
  on a song row is the preview and a tap plays it, so neither can also mean
  "move": with `dragHandle` given the row has no tap, no hold, no ⋮ and no
  artist or album link, and the drag is on the handle's 48dp target alone. It
  is the same Material row at the same `MonoDimens.listRowHeight`.
- **The order shown is the playlist's own, whole.** Entering the mode clears
  the search and sets the sort back to the playlist's order: a row's place in
  a filtered or sorted list is not its place in the playlist, and a drop there
  would write the wrong order.
- **Every drop is saved at once** (`PlaylistViewModel.reorderTracks`), so Done
  has nothing to save and leaving mid-way loses nothing. The list under the
  finger is a copy (`arranged`); a song added or removed elsewhere during a
  drag appears when the finger lifts.
- **The drag is the mixer FX chain's** (`FxChainDragState`): rows keyed by a
  Long (the track id, which a listener's own playlist holds once), moved
  within the copy during the gesture and committed once at its end, with the
  list scrolling when the row nears an edge.

Positions are written 0, 1, 2… by `PlaylistDao.reorderTracks`
(`PlaylistOrder`), and a new song goes after the last position, not at the
row count, which a removal had left pointing at a row that was already there.
Each moved row is queued for the cloud. Another device that already has the
playlist keeps its own order, by the pull's rule (rows already on a device are
never overwritten); a device that gets the playlist fresh gets the new order.
`PlaylistReorderTest` holds the arithmetic and the database.

**Every song list has multi-select.** Begun from "Select" in a song's ⋮ menu;
then a tap picks or unpicks a row and the bar acts on all of them. The lists
over `UnifiedTrack` (the Local page's Songs and search, My server's songs,
search and albums, and the local album, artist and genre/year pages) share
`UnifiedTrackSelection` and `UnifiedTrackSelectionBar`, which keep the picked
songs themselves: the Local page's Songs is paged, and a picked row that
scrolls away is dropped from the page. A selection belongs to its list:
changing category, section or search, or leaving an album, ends it. In
selection mode a row shows its tick, hides ⋮ and its queue button, and its
artist and album links pick the row instead of opening the page. Search
results from the phone or the listener's server have a ⋮ too (the local
menu), so a selection can start there. Two lists start it differently: a
genre chart's row has no preview and no menu, so holding it picks it, and the
picked rows are found in the catalogue when the bar acts; an artist's
unreleased cards have no menu, so they join a selection begun from a top
song. Left out: the queue (its own selection), Trypt Mania's wheel, the
listening party's lists (Up next, and the add-song picker), the galaxy's
moons and the genre map's chart panel.

**Upload to Tryptify Cloud is on the selection bar** wherever the picked
songs include files on the phone (the Local lists, the local album, artist
and genre pages, folders, and search hits from the phone), and only those
files go up. A batch says it was queued once, then once when it is done
("Uploaded 12 songs"); a song that fails is told at once. There is no upload
to a listener's own music server: the Subsonic API has none.

`SongPreviewTest` holds the start point, the fade and the fill's colours.

### The next list

**"Continue into the next list" (Settings › Audio › Playback, on by
default) plays the list beside the one that ended, on the screen it was
opened from.** An album opened from an artist's page goes on to the next
album there (albums, then EPs and singles, as the page reads), one from the
Library's liked albums, a search or a Discover shelf to the next one in that
row; a playlist to the next in the Library's (or the music server's) list; a
phone folder to the next folder with songs in the whole tree, top to bottom,
each folder before its subfolders, as the folder browser shows them. After
the last list comes radio from its last song. Previous on the first song
goes to the last song of the list before. Repeat All loops the list playing
and Repeat One the song, as before; under shuffle the next list is shuffled
too. No label in the player says any of this.

- **Every screen that opens a list records its row as it opens it**
  (`ListTrail.opened`), and every screen that plays one says which list it is
  (the `from` of `PlayerViewModel.playTrack`, `playAll`, `playUnifiedTrack`
  and the rest). A new screen of albums or playlists that skips the first
  plays each list alone, straight into radio at its end; one that skips the
  second does not carry on at all.
- **The trail holds ids, never songs**, and only the last few rows, each to
  100 lists either side (`ListContext.MAX_EITHER_SIDE`). A list's songs are
  loaded when playback reaches it (`ListTrackLoader`, at most 1,000). A
  folder's neighbour is looked for, never the whole tree (`FolderWalk`).
- **Finished lists stay in the queue.** The queue sheet scrolls back
  through every list played, and the player's "3 / 12" counts from the first
  song of the first list. An earlier build dropped a list once the next one
  played: the queue sheet lost its history and the count restarted at every
  list. The queue grows only by what has played, plus the one list added
  ahead, as it does under song radio. **It stops at 2,000 songs behind**
  (`QueueManager.MAX_BEHIND`): past that, adding to the queue drops the
  oldest, whole lists where it knows where they start, down to about 1,500,
  and the count starts from there. Hours of radio or list after list
  otherwise grew it, and everything it holds, for as long as the app ran.
- **A list that will not load is not the end.** Offline or with a server
  down, the lists are kept, and the last song's end, or Next, looks again
  (waiting at most 15 seconds, one wait at a time); a list that fails three
  times running is passed over (`ListSearch.MAX_TRIES`). Only a list that
  really is empty, or the end of the row, starts radio. An earlier build took
  any failed load for "no next list", forgot the row and started radio. A
  saved queue cut short at its end plays the rest of its last list first
  (`ListContext.tailCut`), instead of jumping to the list after it.
- **Shuffle leaves the lists already played behind.** Turned on mid-way
  through a run of lists, it shuffles the list playing and those after it;
  the finished lists stay where they are, so they are not played again.
  Turned off, the play head stays on the same copy of the song.
- **No queue ends in silence** (the owner, 2026-12-23: "make it so it never
  stop playing music ever"). A queue with no lists (a song from Search, a
  Discover row, Liked Songs) goes on with song radio as its last song starts,
  under the same setting. A song tapped in Search plays with songs like it
  behind it, not the rest of the results (`PlayerViewModel.playFromSearch`).
  Radio that finds nothing new looks around other songs of the queue, then
  repeats songs from well back (not the last 50, or the last half of a
  shorter queue), then plays songs on the phone
  (`RadioFallback`). What may still end: a listening party's song, a live
  station, a file opened from another app, and Repeat's own rules
  (`ListContinuation.mayFollow`). After Reset queue nothing is lined up until
  the song ends. All of it only adds to the queue, never touching the player,
  so the exclusive USB DAC sees one song after another as in any queue.
- **The Library's playlists have a sort, and it is saved**
  (`PlaylistSort`, the sort button at the end of the New playlist row): last
  edited first, as they always were, by name, or by date created. Last
  edited moves a playlist to the top every time a song is added to it, so a
  listener who walks playlists in order picks name or date created.

`ListContextTest` holds the rows, the folder walk, the saved queue and the
queue's appending, prepending and dropping.

### My server (Subsonic)

**My server is one Library page, with its own small stack inside it.** Index
(Albums · Artists · Songs) → artist → album, and Back pops that stack before it leaves
the page (`SubsonicLibraryTab`'s `BackHandler`, like Local's categories). It
pushes no nav routes: a server's ids are strings, and the catalogue album and
artist screens take Longs, so a pushed route would open the wrong page or none.
For the same reason a server song's "Go to album/artist" is hidden
(`CatalogNav`, `SourceType.SUBSONIC` beside `LIVE_RADIO`), and Search shows its
songs only, never its albums or artists.

**Songs and the search ask the server, they never filter on the phone.**
Songs is search3 with an empty query, a page of 500 at a time, fetched only
once the chip is opened; the list ends on an empty page (videos are dropped
from each page, so a short page is not the end) or one that adds nothing new
(a server that ignores `songOffset`). The search is the page's own
`SearchOverlay`, like Local's: songs only, asked again once typing pauses,
and Back closes it before it leaves the page. The three chips scroll sideways
and the buttons stay pinned right, because three chips and four buttons are
wider than a phone. A tap in a long list queues that song and the next 999,
not the whole server: the player maps every row of a queue on the tap.

**It is built from the Local page's lists**: `AlbumGrid`, `ArtistList`,
`SongList`. Material rows at `listRowHeight`, never glass, so the two pages read
as one library. `ArtistList` leaves out a song count of 0, since a server's
artist list counts albums only.

**Without a server it is a "set up" page, not an empty list**: one message and
a button to Settings › Connections. While the saved server is still being read
it draws nothing, so a connected listener never sees "not connected" flash.

**Artwork is `subsonic-cover://<id>`, never the getCoverArt URL.** That URL
carries the sign-in (in password mode, the password), and artwork leaves the
app: the media session, the widget's snapshot, Discord, party guests, the
synced history. `SubsonicCoverMapper` makes the URL inside this app's Coil, and
`StreamResolver` hands the notification the picture's bytes. A "simpler" fix
that puts the real URL in `artworkUri` is the bug this rule exists for.

**The setup guide stays folded** under the section, so Connections stays short
once a server is connected.

### Tryptify Cloud

**It starts folded under its title.** "Tryptify Cloud", with a ▾ beside it,
is the only line until it is tapped; the intro, the plans or the storage, and
the uploads open under it, and stay open while the screen lives. The plan
cards made Connections long for everyone who came for something else. Folded,
it does not ask the server for the account; opening it, and coming back from
the payment page with it open, does.

**It is described as storage, never as hosting a server**: "your personal
Subsonic-API music storage, made for fast streaming". It sits right under the
music server section in Settings › Connections, because it plays through that
same Subsonic client.

**The cloud is played as the Subsonic server, not as a second library page.**
"Play it in Library › My server" asks the cloud for a device password and saves
the cloud the way a typed-in server is saved, so My server, Search and the
cover rule above apply unchanged. The app holds one Subsonic server, so this
replaces a connected Navidrome; the button says so, naming that server, rather
than doing it quietly.

**Prices, storage and terms come from the server's `/plans`**, never from the
app. The money rules live in `tryptify-servers/cloud/src/rules.ts`, and a price typed
into the app would drift from what the checkout charges. Sizes are decimal
gigabytes on both sides (`Formatter.formatShortFileSize`, `GB = 1e9`).
A plan of whole terabytes is shown in TB (`cloud_plan_storage_tb`, 1 TB =
1,000 GB), never as "10000 GB".

**The way to pay comes from `/plans` too.** Its `providers` list (PayPal,
Creem) puts the server's default first, and the app picks that one until the
listener taps another in the "Pay with" row of `GlassChoiceChip`s, shown only
when there is more than one. A plan the chosen provider has no product for
keeps its card, with its buttons off and `cloud_not_with_provider` under the
price, so switching providers never makes the cards jump or vanish. A server
with no list gets no row and no `provider` in the checkout: it picks itself.

**The trial offer says "up to" its size** (`cloud_trial_offer`, `/plans`
`trial.storageGb`, 20 GB): every monthly plan has the trial, but a plan
smaller than that gives its own size instead (Mini's 10 GB, `trialStorageGb`
per plan), so the line must not promise 20 GB on every card.

**Upload is a song-menu item for files on the phone only** (`LocalUploadToCloud`,
offered when the menu knows a `filePath`, like Find album art). Uploads run one
at a time in one WorkManager chain with one notification. A song that cannot be
sent still ends its worker successfully, reporting through `CloudUploads.last`,
because a failed worker would fail every song queued behind it.

**The account is re-read on resume.** Payment opens in the browser, and the
plan should be there when the listener comes back, with no reload button.

### Tryptify Stream

**"Get Stream" sits in Home's top bar, left of Settings** (`GetProButton`, the
owner's placement, 2026-12-09): a text button in the accent colour, not an
icon, so it reads as an offer. Once Tryptify Stream is had it says "Stream" and still
opens the page (`Screen.HifiPro`, `HifiProScreen`), where the listener sees
until when and can cancel. It is never a second Settings button.

**It is not a Cloud plan and never shares Cloud's cards.** Tryptify Stream is the
owner's TrypT HiFi API for $3.99 a month or a promo code, sold by the same
Cloud server (`cloud/src/hifi.ts`) but with its own page. Cloud's 1 TB plan is
called "pro" on the server and "Pro" in the app, one reason this was renamed:
it was HiFi Pro until 2026-12-11 (the owner's choice). The code still says
`HifiPro` and `hifi` (`Screen.HifiPro`, `/v1/hifi`, `hp2` passes, Cloud's
`hifi_accounts`, the `hifi_pro_state` key). Only the name people see
changed: never rename those, or a saved state, a pass or a subscription
stops matching.

**Price and ways to pay come from `/v1/hifi`**, as Cloud's come from `/plans`:
the price is the server's, and the "Pay with" row of `GlassChoiceChip`s shows
only when it lists more than one provider, the default picked.

**A test build says it is a test.** With `hifiPro.url` in `local.properties`
(`BuildConfig.HIFI_PRO_TEST`) the page opens with `hifi_pro_test_note`: that
build talks to the sandbox Worker, and no one should think they paid.

**Signed out, the page asks for a sign-in and offers nothing to buy.** A
purchase belongs to an account; a button that pays with nobody signed in would
take money the server cannot credit.

**TrypT HiFi appears under Connections by itself, and goes by itself.**
`HifiProAccess` adds the server with a pass as its access key (never synced,
like a server's password) and renews the pass an hour before it ends. When
Tryptify Stream has been over for a day, or the listener signs out, it takes out only
the entry it added; a TrypT HiFi the listener has with a password of their
own is left alone. The rules are `HifiProRules` and `HifiProEntry`, each held
by `HifiProRulesTest`, and each a fault of the first build:

- **Whose an entry is, is read off the saved key, never off the list.** The
  list is synced between a listener's devices; the pass and the marker
  (`hifi_pro_server`) are not. A second phone, or a reinstall, finds the server
  already listed, and a rule of "listed, so the listener's own" left it with
  no pass for good. Only a saved key that is not an `hp2.` pass makes it theirs.
- **A session not yet known is not a sign-out.** The profile is empty at every
  launch until the saved session is read, and stays empty with no network and
  an old token. Taken for a sign-out, each launch took the server out, asked
  it again what it serves and put it back last in the list. Only Supabase
  saying "not signed in", or a sign-out in the app, ends access.
- **The first "Tryptify Stream is over" keeps the entry**, for a day, and Cloud is
  asked again every quarter of an hour: a renewal's payment arrives after the
  period it renews has ended.
- **A server that says nothing of what it serves is not listed**, and is asked
  again at the next look. The page says "in Connections" only once it is.
- **The marker is written before the pass**, so a sign-out between the two
  still finds what to take out.
- **A refused pass is renewed there and then**, once for all the requests
  refused together (the client's authenticator in `NetworkModule`), and when
  the app comes to the front with a renewal due. The message for a refusal
  that stays is `hifi_pro_err_refused`, never "type the server's password".

**A paid-up date that has passed is a renewal, never an end.** For a day past
it Cloud still answers `active` while the renewal's payment arrives, with
`until` the date already gone. `active` alone says whether Tryptify Stream is on, and
the page then says `hifi_pro_active_renewing`, never "on until" a day that has
been (`activeLine`, held by `HifiProTest`).

What Cloud last said is kept on the phone (`hifi_pro_state`, device-local, not
synced), so Home says "Stream" at launch before Cloud answers, and a pass with
more than an hour left is not asked for again.

**The status is re-read on resume**, as Cloud's account is: payment happens in
the browser. After a checkout was opened it is re-read every few seconds for
about a minute, with Subscribe waiting and `hifi_pro_waiting_payment` shown:
the provider tells Cloud a little after the buyer is back, and a second tap
would open a second checkout. With no answer at all (no network, or a Cloud
without Tryptify Stream deployed) the page shows the error and Retry, never a spinner
that never ends.

### YouTube and SoundCloud

**Two more source chips at the end of Search's row, drawn like the rest**
(`SearchSourceFilter.YOUTUBE`, `SOUNDCLOUD`): a `GlassChoiceChip` with the
brand's mark, and its colour as the accent when chosen. Their pills
(`SourceType.YOUTUBE`, `SOUNDCLOUD`) are the brands' own vector marks
(`logo_youtube`, `logo_soundcloud`) in the brands' colours, untinted, like
Qobuz's and Deezer's. Both chips are always in the row, signed in or not, as
My server is with no server. The pill's label on a light theme is darker
than the brand (`#B00000`, `#9C3300`), as Qobuz's is. Measure it where it
sits: on the pill's own 14% tint of its colour, over the darkest light
surface (Warm paper's `#F0EAE0`), not on white. There these read 4.75:1 and
4.9:1, AA for an 11sp label; the brands' own colours read about 2.5:1, and
the shade before these (`#CC0000`, `#B83D00`), checked only against white,
3.8:1. The marks keep the true colours.

**Off is quiet.** YouTube is searched from the phone itself
(NewPipeExtractor) and takes no sign-in, so signed out its songs appear like
any other source's. SoundCloud comes through the built-in trypt-hifi-scxyt
server, which takes the Tryptify sign-in; signed out, nothing is asked of it.
A source that gives nothing because it is off or turned away (`blocked`:
SoundCloud refusing the server, or YouTube's bot check refusing the phone's
network) shows only one line of plain text under the chips while its chip is
chosen (`SearchViewModel.sourceNote`: "Sign in on the Account page to search
SoundCloud.", which only SoundCloud's chip can say; "YouTube isn't available
right now. Try again later."). Never a toast, an error row or the "couldn't
reach search" state, and the other sources' results stand. A toast on every
search while a service refuses is what this prevents. While the note shows,
"No results found" does not: nothing was searched, and the note says why. The
note is a polite live region, so TalkBack reads it when it appears.

**They never hold the others up.** The catalogues, the library and My server
are shown the moment they answer; YouTube and SoundCloud are asked beside them
and merged in as each answers, each still within its 7 s (`SearchRound`).
Their songs are ranked into the first page as if they had come with it, so a
catalogue's copy of a song stays above theirs, and pages loaded on scroll
meanwhile stay below. While one is out over results already up, the paging
spinner sits under them (`isSearchingMore`); with nothing up yet, the
full-page one stays. "No results found" and "couldn't reach search" wait for
both: either may still find something. A newer query drops the older one's
late answers. Only a chip that can list their songs asks for them
(`SearchViewModel.lateSourcesFor`): All and Local (a downloaded song is
local) ask both, each one's own chip asks it alone, and searching under
TIDAL, Qobuz, Deezer, Collection or My server sends them nothing; choosing All,
Local or their chip afterwards asks them then. Awaited with the rest, every
search waited for YouTube's, up to 7 s, and sent YouTube every query
whichever chip was chosen.

**Signing in names the place.** Every line that asks for a sign-in for
SoundCloud says "Sign in on the Account page", as Tryptify Cloud's does: a bare
"Sign in to search SoundCloud" reads as a SoundCloud account, which the app
has nowhere to enter. The onboarding's Account step and the Account page's
sign-in card list SoundCloud among what signing in turns on.

**Songs only, with no album or artist links.** A song names a channel, not a
catalogue artist, and its ids are strings: "Go to album/artist" is hidden
(`CatalogNav`), as for My server.

**A song that cannot be fetched says why, once.** It is skipped like any
song that fails, with a toast in words for its error (`ScxytMessages`);
`blocked` names the service and what it refuses: the phone's network for
YouTube ("YouTube is blocking this network right now. Try again later, or
switch between Wi-Fi and mobile data."), Tryptify's server for SoundCloud
("SoundCloud is blocking Tryptify's server right now. Try again later.").
Never "the server" alone: the listener has never heard of it. No connection
has its own line ("Couldn't reach YouTube. Check your connection and try
again."). A queue failing for one reason says it once, not once a song
(`PlayerViewModel.tellResolveFailure`).

**The play button's spinner shows while the song asked for is made ready.**
A YouTube song is fetched whole and a SoundCloud one prepared by the server
before the player gets anything, which takes seconds, longer on mobile data,
and the player's own buffering state has nothing to say meanwhile: the tap
looked dead and got tapped again. So `PlayerViewModel.isBuffering` is the
player buffering *or* `PreparingPlay.waiting`, the same ring either way, for
a tap in the app and for the service's own advance (a track end, a blend, a
notification skip) alike. Never for a song made ready ahead of its turn: the
next song warming while this one plays shows nothing. Every play takes a turn
(`PreparingPlay.begin`), and only the newest one's ending clears it, so a
slow fetch that ends after a newer tap neither clears that tap's spinner nor
leaves one stuck, and it does not play over the newer song or skip it by
failing. A plain boolean set and cleared by each play gets exactly that
wrong. A turn ends when its play's job completes (`invokeOnCompletion`, not a
`finally`), so a play whose scope was cancelled before it started does not
leave the spinner on either. `PreparingPlayTest` holds it.

**Download is in the ⋮ menu**, which registers the song first
(`PlayerViewModel.downloadUnified`) so the download is fetched by the song's
own id rather than its hashed one: a YouTube song's is a copy of the file the
phone fetched to play, a SoundCloud one's comes from the server. Share file
shares only a song's download; with none, it says to download the song first
or use Share link. The cover is the service's own https picture,
with no sign-in in it.

**Share link is in the ⋮ menu and the player's menu**, as a link to the song
alone (`ShareLinks.songLink`). The local song menu (`UnifiedTrackContextMenuHost`)
offers it for these songs only: a file or a server song has no catalog, and a
catalog song there would be shared by its legacy track, whose album id is a
hash no catalog loads. Signed in, the share waits for the Discord preview
before the share sheet opens, so its toast says what it is waiting for
("Making the Discord preview for …"), not a bare "Preparing".

### Themes

Light variants are **generated**, never hand-written, and every foreground is
floored for WCAG AA against the surface it actually sits on. Custom colours
(accent + background, overriding the preset) use the same machinery in both
directions, choosing the ink direction **per surface** — a mid-tone ground can
carry neither pure black nor pure white everywhere, and their crossover is at
~4.58, so a single global direction cannot clear 4.5. The chosen background is
used verbatim; legibility is bought by moving foregrounds.

`LightSchemesTest` and `CustomSchemeTest` assert this. They are the guarantee,
not a formality — do not loosen a threshold to make one pass.

The album may repaint the menus only when the listener asks it to ("Dynamic
Colors › Tint the menus too"), and even then the ground moves **a quarter of the
way** toward the cover, never all of it. `customScheme` will build a light scheme
from a bright sleeve and a dark one from the next track, so a raw album ground
strobes the whole app between light and dark from song to song — the same class
of bug as the globe inverting. A quarter keeps the hue plainly visible and lets
the theme go on deciding polarity. The accent takes no such wash; an accent is
meant to be loud, and the contrast floors catch it wherever it lands.
`AlbumTintTest` sweeps the app's real grounds against a spread of covers and
asserts neither direction ever flips. Do not raise `ALBUM_GROUND_MIX` to make a
tint stronger.

Trypt Mania is the one exception, and on request: its accent follows the song
picked on its wheel (`AlbumTintScope`, see "### Trypt Mania"), the accent
only, by the same safe path. It does not add a second palette: while the mode
is open the app's one palette is built from the picked song
(`DynamicColorSource`).

The tint goes through `customScheme` rather than swapping slots the way
`DynamicColorScope` does. Slot-swapping works on the player, whose foregrounds
are hardcoded white, and falls apart across the menus, where the album accent
lands on surfaces the base theme derived from a different colour entirely.

### The visualizer under the lyrics

**Lyrics FX › Visualizer under the lyrics** (`visualizerUnderLyrics`, off as
shipped, part of the look): with a visualizer on the cover, the Lyrics view
keeps it along the bottom of the lyric area while the art goes, and the
lyrics are drawn over it (`LyricsVisualizerBand`, composed before
`LyricsHeroBox` in the hero slot, faded in with it). It is the cover's own
choice of view, which is why `CoverVisual` is held by the player route and
handed down to the cover: kept inside the cover, it was gone with the cover
in the Lyrics view (and reset to Spectrum after every trip there and back).
Each view takes the share of the height it takes on the cover (Wave Candy a
quarter, Spectrum 35%, the 3D spectrogram 40%), at the bottom. Off, or with
the cover's spectrum switched off, the Lyrics view is as it was.

### Previews sing made-up lyrics

**The Studio's preview and a theme's Lyrics face run the player's own lyric
view on made-up lyrics** (`StudioPreview` with `generated`,
`PreviewLyrics`): four lines of the app's own words and the sample's "Feel
the beat tonight", in the app's language, timed word by word (each word
longer the more letters it has, a breath of `PAUSE_MS` after a comma, a gap
between lines, an intro before the first) on a looping clock that moves as
the player's poll does (`LyricClock.nextPollDelayMs`). So the intro with the
first line waiting, the word highlight, the rays following the word, their
fade and hold, soft focus and the line glide are seen as they are in the
player, not as a single line hopping on the kick. A playing song's synced
lyrics still come first in the Studio. A store picture keeps the one-line
sample (`picture = true` never generates): pictures already in the store
were taken with it, and a card is too small to read lines. The Lyrics face on
a theme's page is 300 dp tall, so the lines coming show under the sung one;
the Studio's stays 190 dp. Chinese and Japanese lines are split into words
at spaces, as the renderer adds a space between words anyway.
`PreviewLyricsTest` holds the timing.

### Theme Store lists

**Five lists as one row of `GlassChoiceChip`s: Popular, New, Liked, Mine,
Saved** (`StoreSort`, in that order), the row scrolling sideways because
five do not fit a phone's width in most languages. Liked and Saved are the account's own (the server's `sort=liked` and
`sort=saved`, newest first, unlisted packs kept since the listener had them
open). Saved is a bookmark: the outline/filled bookmark `GlassPill` beside
the like on a theme's page, counted nowhere, never shown to anyone else.
The sorts the server answers are in the contract
(`server-contract/theme-store.json`, `sorts`), and `ThemeStoreWireTest`
fails when a chip asks for a list the server does not answer.

### Theme Store pictures

**A store picture is drawn by the real renderers, never mocked up.**
`PackSnapshotFace` stacks the lyrics (`StudioPreview`), the player's transport
and dock (`PlayerChromePreview`) and the mini player and tab bar
(`UiPanelsPreview`) at a fixed 270 by 584 dp, under the pack's colours, font
and glass, with sample songs and sample lyrics only. Their `picture = true`
drops every label, hint and the panels' search bar: a picture that says
"PREVIEW · reactivity 40%" is a screenshot of the Studio, not a theme.

**It is recorded, not copied off the screen.** `SnapshotHost` draws the face
first in the screen's root, under the page's opaque backdrop, into a
`GraphicsLayer`, and reads it back with `toImageBitmap()`, which the GPU draws
on Android 9 and up, blur and glass shaders included. A PixelCopy of the
visible preview would catch the mini player, a sheet or the scroll position,
and the publish page is a lazy list whose preview is gone by the time Share is
reached. The host draws nothing between pictures.

**A picture never blocks a share.** The pack goes up first and its picture
after; a picture that fails leaves a shared pack whose card shows its colours
(`PackSwatch`). The author's own pack page offers "Take a new picture", and a
pack of theirs with none gets one the first time they open it.

**The store is two tiles to a row, each one `PressableGlass`** with the picture
inset at the top and the name, author, likes and downloads on the glass under
it. The picture is what a theme is chosen by, so it gets the room; part icons
stay on the pack's page.

**A card shows the top of the picture, the lyrics and the player, cut off
above the panels band** (`SNAPSHOT_CARD_ASPECT`, cropped from the top). The
whole 270 by 584 picture made two cards fill a screen, and the panels band's
coloured backdrop, drawn so its glass has something to bend, read as clutter
at card size. The pack's own page shows the picture whole. The list refreshes quietly on coming back to it
(`refreshQuietly`), so a download or a like counts on the card at once.

### The globe

Land rings are clipped to the visible hemisphere by cutting each ring into its
genuinely-visible runs and rejoining them along the rim, walking **against** the
ring's winding. The old shortcut — pushing every far-side vertex radially onto
the rim in ring order — drags a rim trace most of the way round the disc for a
ring with a large hidden portion, and an extra loop around the disc is an extra
crossing for every point inside it, so an even-odd fill inverts: sea filled,
continents punched out. It looked like the theme flickering. `GlobeLandClipTest`
sweeps 840 cameras and includes a test that reverses the arc direction and
asserts the sea floods, so the fix cannot be undone by a sign.

**The globe is turned, not re-projected.** Every point of the asset is placed
on the sphere once (`GlobeLandClip.spherePoints`). Each frame turns it with one
`Turn` (four trig calls). The dots, labels, outlines and land clipper all read
that one turn, so they agree on where the horizon is. `project()` is the same
arithmetic for one point. `GlobeTurnTest` holds both, and `GlobeLandClipTest`
still checks the fill through `clipRing`, which runs the same clipper.
Re-projected, every drag frame was about 95,000 trig calls and 0.7 MB of
garbage.

**The globe is 3D, and glass** (the owner chose it from five, 2026-12-31).
`GlassGlobe` draws real meshes (`GlobeMesh`: the land cut into triangles, its
sides as walls) with OpenGL ES 3: a glass ball that bends and blurs the far side
of the world, and the land as frosted slabs on it. What holds it together:

- **It reaches the page as a picture, never as a GL view.** The GPU draws into
  an `ImageReader`, and each buffer is wrapped as a hardware bitmap the Canvas
  draws. A GLSurfaceView or TextureView is outside what haze can frost, and the
  search bar and the city card over it would turn into flat slabs.
- **Names and the ping are placed by the picture's own camera** (`GlassFrame.
  scene`), not the newest one, or they swim over the land while it turns. Taps
  use the newest. All of them, and the shaders, use the one projection
  (`GlobeLandClip`), a little further out (`glassTop`).
- **A picture is matched to its size and camera by its timestamp**
  (`PictureNotes`), never by order. While it moves a slow phone draws fewer
  pixels and stretches them; a note one picture out of step showed the globe
  small in the corner for a frame, a jerk at the start of every drag.
- **It draws only when something changes.** A still globe costs nothing, so
  nothing in it may move by itself or with the music.
- **The slab is as deep on screen at every zoom**, so at 48× the land does not
  stand off its own cities.
- The flat globe above is still there for Android 9 and older, for low
  performance mode, and for a phone whose GPU refuses (log tag `GalaxyFx`).

`GlobeMeshTest` weighs the triangles against the rings they came from.
`tools/globe_shader/check.js` compiles the shaders and draws the real mesh.

**The world's lossless and hard dance stations are on the globe, in its
cities.** They were two lists behind two buttons under the caption; the owner
wanted the stations and not the buttons (2026-12-31), so there are none. As the
globe opens both are fetched, and each station goes to the city it is filed at
or names, else to its country's busiest (`StationPlaces`). A city's card shows
them among its own, most votes first, each stream once.

- **One only known by its country never claims the city**: its row and the
  player show the country (`StationsState.Ready.countryOnly`).
- **Nothing moves under a finger**: if they arrive after the card is up, they
  go at the end of the list.
- **Lossless is only what streams FLAC.** `RadioStation.isLossless` decides, not
  the directory's codec or bitrate alone: it files FLAC, Vorbis and Opus all as
  "OGG", its bitrates for FLAC run from 128 to 6144, and "FLAC Radio AAC+" is
  AAC. A lossless row says "FLAC" with no bitrate (`LosslessStationsTest`).
- **Hard dance needs the name, or a third of the tags.** On one tag alone the
  list filled with chart stations carrying fifty. "Hardcore" beside punk, metal
  or rap is not hard dance (`RadioStation.isHardDance`, `HardDanceTest`).
  radio-browser and laut.fm list many of the same streams under different
  addresses, so they are merged by stream, not by id.

### The flat genre map

**The genre map opens flat; the galaxy is one tap away** ("3D" / "2D", always
the second action in the title bar, so it is where it was pressed; the choice is
kept, `genre_map_3d`). It is the website's 2D map (`js/wp-genre-map.js`), from
the same baked positions, on the galaxy's own stage (`GalaxyStage(flatMap = …)`):
the title bar, search, dock, full screen and Back are one copy for both.

**One step at a time, and only that step's names.** The whole ring names its
twelve families and a tap means a family; a family names its biggest genres,
about ten on a phone (`FlatLabels.limit`), and a tap means a genre; a genre
names the ones it is tied to. Back goes up one step. Two thousand dots at 2 dp can be
neither read nor hit, which is why the whole ring does not offer them. Nothing
is at the bottom until a genre is open, and the dock has four pills, not the
galaxy's five: there are no planets here. Do not add a control to the first
step. `FlatMapTest` holds all twelve names on a 320 dp phone at 1.3x text.

**More genres make a finer map, never a wider one, and no family moves.**
`tools/build_genre_graph.py` bakes every map into the same frame (`FRAME`) with
the families in the same order round the ring (`RING`): people know where rock
is. When it went from 771 genres to 1,934 the affinity walk would have dealt
them all out anew. Ties to a genre that more than fifty come from are not drawn
for all at once (`MAX_SPOKES`, here and in `js/wp-genre-map.js`): inside Global
they were a white web. The widest family names find their places first, or
"Ambient & Experimental" has none on a 320 dp phone.

**A genre's songs are its top songs, or Discover: two pills over the list**
(`MapSongs`, `MapSongsPills`), on both maps. The list, Play, Radio's opening, a
long press and the galaxy's planets all follow the pill that is lit, so what
plays is always what the list says. Top songs is what the map opens on every
time; the choice is kept from genre to genre while the app is open, not stored.
Top songs (`GalaxyCatalog.top`) are the best known songs of the genre's own
artists, four of each at most, by how popular they are on Deezer and TIDAL
together (`rankTogether`): Qobuz has no such number. Both are asked by the
artist's number (`genre_artist_ids.json`), never by a search. **Never make this
a TIDAL search**: those are rationed by the day for everyone on a server
(`SearchGate`). Without a TIDAL server, or when it says nothing, Deezer decides
alone. A genre with fewer than ten songs that way, or no answer at all, is
filled up from its own artists on the listener's catalogue (`filledWith`): about
a quarter of the genres are that small, and none may come up empty because
Deezer is down. Christmas songs are left out (`ofChristmas`), except in the genres that
are such songs: in December they were the whole top of Motown. Discover is a random hundred of the songs people tagged with the genre on
ListenBrainz, new each day: nobody should be told those are its top songs. Under
picked years there is one list, the songs of those years, and no pills.
`TopSongsTest` and `MapSongsPillsTest` hold it.

**One scale for both axes** (`FlatView.scale`), sized for the map with no panel
open. A panel moves the map up and never resizes it.

**It is in the app's colours** (`FlatColors`): the theme's page and the accent,
the playing cover's while Dynamic Colours is on (`AlbumTintScope`), light in a
light theme. Each family's hue turns at most ten degrees toward the accent, so
twelve families stay twelve. The galaxy stays deep space in every theme.

**It draws no frames at rest.** No clock runs, no scene is built and no chart is
fetched for planets while the flat map is up.

### The genre galaxy

**Drawn on Compose canvases, never OpenGL.** The map's panels are glass, and a
haze pane can only frost what is drawn in the window's own layers. A
`GLSurfaceView` or `SurfaceView` is not, so glass over one paints as a flat
slab. `GalaxyCamera` projects every point on the CPU, and `GenreGalaxyView`
draws in batches: one `drawPoints` per family and depth band, one `drawLines`
per family, and a sprite per star. Moving it to GL for speed breaks every panel
on the screen.

**Every size is in dp.** Star sprites, dust, strokes, tap reach and label gaps
are all multiplied by the density. The 2D map sized them in raw pixels, which is
why it came out a third of the size on a phone.

**The view's middle is the middle of what the panels leave visible**, not the
screen's. The top reserve is the measured title plus caption; the bottom is the
measured panel or HUD plus `LocalBottomChromeInset`, eased so the star slides
rather than jumps. Labels are never drawn inside either strip. A name under
glass is two pieces of text on top of each other.

**The genre panel is capped at a strip of map below the title**
(`MIN_MAP_STRIP`), and its sections' heights are measured between the title and
`LocalBottomChromeInset`, not across the whole screen. Its top row is outside
the scrolling part. Uncapped, the open Top 100 pushed the panel under the status
bar, and its close button opened the notification shade instead.

**Gesture handlers read the reserves through `rememberUpdatedState`.** Pointer
handlers outlive the composition that made them. Captured, a tap is hit-tested
against the view as it was before the panel opened, and lands on nothing.

**The sky is deep space in every theme, and the status bar icons are light
while the map is up.** This is deliberate, not a missed theme token. The map is
a window onto space, and the title, caption and labels use `GALAXY_INK` for that
reason.

**The travel blur is Android's own `BlurEffect`, only while gliding.** A
hand-rolled directional blur looked striped. A warp-speed effect was asked for
and then removed. Low-performance mode drops the blur, the god rays, the sky
shader, the twinkle and the turn, and uses less dust.

**The galaxy turns in the camera, not in the points.** `CameraFrame` sees the
scene from `yaw - spin`, so nothing has to move thousands of points per frame,
and the target, which is in the galaxy's own coordinates, follows a star with
no extra work. The sky uses the unturned basis (`s*`, and `SpaceSky`), so the
far stars hold still. Do not apply the spin to the sky. Do not apply it to the
target either, or a followed star slides off the centre. The turn is toward
smaller angles, so the arms trail. `GalaxyMathTest` pins all three.

**The galaxy's gas is AGSL on the canvas, never projectM on a GL surface.**
It follows MilkDrop's model: bass, mid and treble each read against the song's
own running average (`AudioBands`, 1 = usual), with `_att` smoothing. Only the
lift above 1 moves anything. It is drawn at a third of the resolution through
an offscreen layer scaled back up (`SMOKE_SCALE`). Putting it on a GL surface
to reuse the visualizer would make every glass pill over the map a flat slab.
The frame loop tracks the spectrum subscription. Turning smoke or music
reactivity on in the look sheet starts reading the current analyser immediately.

**The black hole is drawn in halves.** The far half of the disk, then the
shadow, the lensed arc and the photon ring, then the near half. The split
runs along the disk's long axis on screen. Seen face-on there is nothing to
split, and the disk is drawn whole. Genres stay outside `DISK_OUTER` in both
layouts (`GalaxyMathTest`).

**The galaxy's look is the listener's wish, not an override.**
`GalaxyVisualSettings` defaults to the galaxy as it shipped. Every effect it
turns on is still ANDed with low-performance mode and reduced motion. Its
sheet takes the dock's place and the camera's bottom reserve. Sliders update
the map at once; the save waits for the hand to stop (`GALAXY_VISUALS_SAVE_MS`).

**A selected genre is a dock of pills, not a panel.** Up to three related
genres, by name, and four glyph pills (Play, Radio, Top 100, and its system —
three planets — which does what a long press on the star does), popping in.
The glyphs are cut out of the slab (`GlassPill`'s `punch`, the tab bar's
recipe: an offscreen slab, the glyph erased with anti-aliased `DstOut` at whole
pixels), never drawn on it, and only where `glassPunches()` says the shader
runs; a selected one is lit over its hole. The
Top 100 and the history are one compact sheet above them, one at a time.
There is no close button: a tap on empty space or Back deselects.

**The deep sky is one AGSL pass on Android 13 and up** (`SpaceShader.kt`), the
demo's far stars done procedurally. Each star stays inside the middle half of
its cube-face cell, which is what lets a pixel test one cell per layer. Let a
star or its halo reach a cell edge and it is cut in half. Below 13, or in
low-performance mode, the sky is the flat colour with drawn points.

**The galaxy is one offscreen layer while glass reads it** (`CompositingStrategy.Offscreen`
on its Box, `glassOver`). Every pane of glass over the map frosts it, and without
the layer each one made the render thread replay the whole galaxy: frames of 0.7
to 0.9 s. Keep it. Only in full screen with nothing open, once the chrome has
faded (`GLASS_FADE_MILLIS`), does it draw straight to the screen: nobody reads
the layer then, and the sky under it is opaque with everything over it adding,
so the pixels are the same.

**The deep sky has a layer of its own and watches only the camera's turn.**
`skyFrameFor` builds its view from yaw, pitch and the viewport, and its clock is
`skyTime`, the twinkle stepped at `SKY_TWINKLE_HZ`. That is why HWUI can lay
last frame's sky down instead of running the sky shader over every pixel again.
Read `time()`, `spin()`, the camera's target or its distance in that canvas and
it is redrawn every frame again, with nothing on screen to show for it. The gas
has its own clock too (`smokeTime`: every frame while the map is steered or the
music moves it, `SMOKE_IDLE_HZ` at rest), and reads the turn without watching it.

**A god-ray pixel takes only the samples within its light's `reach`.**
`LightSpot.reach` is what the shader's window is cut to, and the pass is skipped
when no pixel can come that close (`GalaxyLight.reachesView`). It covers the
glow, the shade's reach (`SHADE_REACH` glow radii: past it, under half a step of
8-bit alpha at the strongest shade) and everything drawn *in colour* in the pass —
the star's white-hot middle (`starEmitterPx`), the black hole's disk
(`holeLightExtent`, bounded by the disk's corners from any camera). Anything new
drawn in colour in a light pass has to be inside `reach`, or its light is cut
off where the window starts; black things may go anywhere. `GalaxyGpuPassesTest`
replays the shader with and without the window at the strongest settings and
holds the difference under half a colour step.

**The other stars' rays are one pass for all of them** (`GalaxyStarRays`, up to
`StarLights.MAX`). Every star's glow is drawn into one half-resolution light
pass and each pixel marches toward each light, from that light's first counted
sample (the same window as above) and breaking at the last. A pass per star
would be a full-screen layer per star; keep it one. The star with its own pass
(the one you are at) is left out of it, its planets stay in its own pass, and
only dust and bulge grains near a star in depth as well as on screen stand in
these glows. `pickStarLights` fades each star over the gap to the next in line;
a hard top-N cut would pop. Bloom (`GalaxyArt.bloom`) is the light passes'
glow, so it scales the light the rays carry, and ray length is the march's
falloff (`GalaxyLight.decayFor`), neither the reach: the window stays exact.

**Planet and moon size lives in the system, not the drawing**
(`PlanetSystem.withBodySize`, applied once in `GenreMapScreen`). Scaled there,
the moons' orbits widen with their planets, and the taps, names, shadows and the
zoom's near limit all read the same radius. Scaling only the drawn disc would
leave moons inside a big planet and the camera able to fly into it.

**The map's panels sit on the bar as it stands now** (`LocalBottomChromeNow`),
following its fold. `LocalBottomChromeInset` is the open bar's height on
purpose, for lists, and on a panel it left a tab bar of dead space under it
whenever the bar was folded.

**The smoke tests for the disc before its noise.** The density is at most the
disc's falloff times the amount, so the early return is the same cut the end of
the shader makes; keep it before the three fbm calls.

**At rest the map moves on every other vsync of a fast display** (`GalaxyPacer`):
60 frames a second on a 120 Hz screen, every vsync again the moment a finger is
down, and never paced at 90 Hz or less. Any touch on the screen counts (the root
`pointerInput`, in the Initial pass). An animation on the map that is not touch-
driven belongs in the clock's `animating` check, or it runs at half rate at rest.

**Lighter glass is the listener's switch, off by default** (`lightGlass`). On, the
map's panes and the bars over it run the live lens at half resolution
(`LocalLensDivisor`, the chrome through `AppChromeLens`), only where the blur is
wide enough (`REDUCED_LENS_MIN_BLUR_PX`); the clip, the slab and its rim stay at
full resolution. The shrink before the blur is not exact, which is why it is a
switch and not the default.

**Rendering quality is one setting for the whole app, and High is the app as
it was** (`RenderQuality`, Settings › System › Performance, per device, not
synced and not in a theme). A shader costs the pixels it covers times the work
on each, and on the owner's phone the glass covered 7 to 10 megapixels a frame
on the player, three to four screens, at 9 ms of GPU against a 6 ms frame
(log of 2026-11-18). Balanced and Fast move those two factors and nothing
else:

- the live lens under a pane runs at a half or a third of its size, a quarter
  or a ninth of its pixels (`lensDivisor`, the larger of it and a screen's own
  `LocalLensDivisor`), and only as small as its blur hides
  (`lensDivisorFor`: the blur stays six of the small layer's px or more, so a
  third needs an 18 px blur and a narrower one falls back to half, then
  whole);
- the god rays' shafts are drawn at 0.4 or a third of the screen, not half
  (`shaftsScale`; `SHAFTS_SCALE` is High's), with their samples capped
  (`maxRayQuality`, through `LyricRayLight.maxQuality`);
- a slab pixel reads the picture at most 9 or 5 times, not 13
  (`maxGlassRings`, at the two places `liquidGlassEffect` is called);
- at Fast the gradients' dither pass does not run.

Every cap is applied where the value is drawn, never to the saved setting:
the Studio's sliders show what the listener chose, and High runs exactly
that. **The slab is never drawn smaller.** Its layer holds the pane's rim
and, on the player, its icons, and `LIQUID_GLASS_SRC` measures its bevel,
ripples and cells in px: at half size the rim and the icons go soft, which is
a third look. A frosted pane's backdrop is already blurred at a sixteenth of
its pixels (`frostInputScale`) and is left alone. A new shader layer that
could be drawn small takes its size from `RenderQuality`, not a constant of
its own. `RenderQualityTest` holds the levels; none of it had been seen on a
phone when it was written, so the two lower levels' look is the owner's to
judge.

**Each map frame is reported in the debug log** (`GalaxyFrameStats`, tag
`GalaxyFx`): fps, frame, main thread, render thread and GPU times, late frames,
and how often each pass ran. Judge GPU work by those lines, before and after.

**No `PathEffect` on the map.** HWUI rasterises a dashed path on the CPU and
uploads it every frame. Dashes are plain segments from `Dasher`, laid on screen
only, the pattern carried across corners. The light passes run at half
resolution (`LIGHT_SCALE`, through `reducedLayer`, whose render effect works in
the layer's own pixels), and the links' dust is as dense as each link is long on
screen. None of it changes what is on screen; `GalaxyFastPathsTest` holds the
stand-ins (`fastSin`, `Dasher`) to the originals.

**Planets are fetched only after the camera stays on a genre** (`mapSystem`
waits 0.7 s), and without the MusicBrainz cross-check. Flying past a genre on
the way somewhere else must not cost a chart request.

**The god rays are an occlusion light pass, not the lyric engine** (`GalaxyLight`).
Each light — the core, or the star whose planets are up, one taking over from
the other as you arrive — draws its own layer: the light and its glow in colour,
and what stands in it — planets, moons, and the dust and bulge grains for the
fine rays — over it in black. Never the stars or the nebulae: a star in front of
another threw a broad black beam across the map. The march averages that, so every planet throws a shadow shaft
straight away from its star. The hole's shadow is *cleared*, not blacked out, or
it casts a dark ring over its own disk. Do not add stripes or a starburst to fake
rays: they come only from what is in the light's way.

**A pinch zooms harder than the fingers move, and starts on the spread**
(`GalaxyCamera.pinch`, `PINCH_GAIN`). Planets are a few hundredths of their
star, and at one to one reaching one took pinch after pinch. The gesture
starts when the fingers spread or close past the touch slop, not only when
their middle moves: counted on the middle alone, a clean pinch did nothing.
And a gesture that is mostly a pinch, while the camera follows a star or a
planet, zooms without panning: a pan lets go of what is followed, so the planet
you pinched toward orbited away. Arriving at a planet frames its third moon,
not its last, so the world is big in the view; arriving at a star frames its
planets, not the library's belt beyond them.

**Every star is lit, always**, at full size and brightness; there is no "still
dark" look for genres not listened to. **The star you are at is a sun** — the
selected one, else the followed one, else the one whose system the camera sits
in (`litStar`) — with its disc and its light as soon as you are near, not only
once its planets have come.

**The links' stardust moves through space, not round its link.** Comets run at
`FLOW_UNITS_S` scene units a second and the dust drifts at `FLOW_DRIFT_UNITS_S`:
timed per link, a comet crossed a long link in seconds and raced across the
screen close in.

**A star system is at real scale, more or less.** The star's radius is the
genre's size (`GalaxyScene.starRadius`, from its prominence), and everything is
laid out from it: a planet is 4–12 % of its star across, sized by its artist's
catalogue (how many records they made, log scale, `PlanetSystem.catalogShare`:
known at once for the top songs, from MusicBrainz a moment later in Discover);
its orbit is how high the artist's songs stand in the list, the highest
nearest; moons are a fraction of their planet. The star is drawn as a
sun disc at its true size once it has one (`drawSun`). Planets are specks from
the system's own distance, and the camera's `MIN_DISTANCE` is small so you can
fly to one; `nearLimit` keeps a pinch outside whatever it follows. Do not put
the old 5 dp floor back on planets: it made them bigger than their star.

**Moon orbits are laid out for the biggest planet the star could have**, and
planet sizes ease in (`SystemArt.ease`). A catalogue count arrives seconds after
the system; it must grow the planet, never move its moons or its orbit.
`PlanetSystemTest` pins both, and that neighbouring planets' moons never cross.

**Full screen hides everything but the map.** Turning the phone sideways enters
it and turning it back leaves it; the bar's button enters it upright and Back
leaves. The map asks for `SCREEN_ORIENTATION_SENSOR` while it is up and restores
the app's own rule on the way out. The nav host's chrome steps aside through
`HideAppChrome`, the system bars through `SystemBarsHidden`. A long press on a
star plays it and opens its system as a list (`GalaxySystemSheet`); that sheet
is the only thing shown in full screen.

**Nothing on the map runs while nobody can see it.** The clock loop stops when
the screen is not started (the app in the background, the phone off, another
screen in front), which stops every shader with it, and the spectrum tap is
released. Work on its own thread or timer elsewhere — the ambient projectM
render thread, the FFT taps, the loudness meter, the tilt sensor, projectM's
audio feed — is held with `LifecycleStartEffect` or `rememberOnScreen()`, never
a bare `DisposableEffect`, which holds it in the background too.

### The library galaxy

The music on the device as a sky: artists as stars, albums as planets, tracks
as moons. How it is built, and why, is `docs/local-galaxy-architecture.md`.
Everything under "The genre galaxy" above holds for it too.

**The two galaxies are one stage** (`GalaxyStage`). The camera, the clock, the
glides, full screen, the glass and the look sheet are the stage's; each map
brings only its stars (`StarField`), its system and its panels through slots.
Do not fork the stage for one map: a fix to one is a fix to both, and the rules
above were each paid for once.

**The camera follows a star by id.** A library scan may reorder or remove
artists mid-flight. Cancel glides that refer to the old scene and look up the
followed id in the new one before reading a position. If the star is gone,
release its planet and zoom limit and return to the overview.

**The genre galaxy draws from its stream in the order it always has**
(`GenreStarField`). Its stars and the scene's dust share one seeded `Random`.
Move a `gauss()` call, or draw a new number before the layout, and every dust
grain and nebula moves, which looks like nothing until you compare. The split
of `GalaxyScene` was proven against a fingerprint of every number in the scene.

**Every library star is placed from its own key, never from a shared stream**
(`LibraryStarField`). A library grows; the genre dataset does not. Seeded down
the list, one new artist reshuffled the whole sky after every scan.
`LibraryStarFieldTest` adds artists and checks no other star moved. (The dust
is dealt out again on a change: it is decoration, not a place.)

**An artist whose genre is not recognised is in the halo, not guessed at.**
`GenreGraph.resolve` returns null rather than guessing, and the galaxy keeps
that honesty: such a star floats above or below the disc, and the caption says why.

**Orbits are release order; plays are glow.** The debut orbits nearest. A play
never moves a planet: it brightens its atmosphere (`Planet.glow`). A system that
rearranged itself as you listened could not be learned. `LocalSystemsTest` pins
both.

**A library planet is its album's sound; a chart planet is untouched by it.**
Its size is the album's running time (full at 80 minutes), its colour its key
round the Camelot wheel, deeper for minor and paler for major, its haze how loud
it was mastered, its cover's turn one per 32 beats of its tempo, and its night
side as deep as the dynamic range the master kept. Every one has a default that
is the old look exactly (tone 0, haze 0, no spin, shade 1), which is all a chart
planet ever has: `PlanetSystemTest` pins chart planets at every size and
`PlanetLookTest` pins each default to the old numbers. An album missing a value
keeps the old look for that one thing; nothing is guessed. Only the cover turns:
the light and shadow masks stay turned toward the star, or the planet's lit side
would spin with it. All of it is drawn with what each body was already drawn
with, and the atmosphere colours are made once a system (`SystemArt.atmosphere`),
not per planet per frame.

A library moon is its track the same way: it goes round once every 16 beats of
the track's tempo (outer slots slower, as before), and its glow is the track's
key. Without a tempo it keeps its slot's pace, without a key its star's light,
which is all a chart moon has; `PlanetSystemTest` pins chart moons too.

**Nothing in the library is unreachable on the map.** Albums past the eighth are
the belt and tracks past an album's sixth are its ring, and both are listed in
full in the system's sheet. Drawn as grains, never dropped.

**A library system keeps its planets' moons wholly apart** (`SystemLimits.apartMoons`),
and its reach includes the belt (`PlanetSystem.reachFor`), so the camera frames
all of it before it arrives. The genre map's spacing is unchanged.

**Past 800 stars, the rest are points until you come near**
(`GalaxyScene.STAR_SPRITE_BUDGET`, `drawStars`), the genre map's lesser known
genres too. Past it, each extra star's sprite fades
in over its point as it grows on screen. Do not make it a hard cut: a hard top-N
pops as the camera moves.

**Nothing on it comes off the network.** `LocalGalaxyRepository` reads the
library and the play history only, so the map works in airplane mode. A lookup
added for a nicer planet breaks that.

**The data layer returns records, not stars.** The repository hands back
`LibraryArtist`/`LibraryAlbum` (domain); the ViewModel lays them out. The
`data` package imports nothing from `ui`.

**Switching maps swaps the map, and keeps the view** (the title bar's "Your
library galaxy" on the genre map, "Genre galaxy" on the library map;
`switchSafe`, `GalaxyHandoff`). Both maps are laid out in one frame, so the camera and the
layout are handed over and the other map opens on the same part of the sky.
The map being left comes off the back stack; otherwise switching back and forth
stacked maps up behind Back. The handoff is taken once, and a map opened any
other way frames the whole galaxy.

**The library map is full bleed**, like the genre map (`fullBleedRoute`). Its
panels clear the bars themselves.

**Both galaxies' controls are pills, not a panel** (`GalaxyControls.kt`, shared,
so the two maps cannot drift apart). With nothing selected, the bottom is two
glass pills, Galaxy and Timeline, the one showing lit; Surprise is in the title
bar. A panel there covered a third of the sky to hold two choices. What it also
said moved into the caption: on the genre map, how many genres are explored and,
once any are kept, what the dashed ring means.

**Both galaxies search with the app's search bar, under the title**
(`GalaxySearchBar`, in `GalaxyStage`'s `underTitle`): `GlassSearchBar` over the
map, frosting it, with the matching stars as a row of pills inside the same
pane, the globe's arrangement, so the sky stays in view. Genres match on their
other names too ("dnb"). It lives in the measured top chrome, so its height is
in the camera's top reserve and no star's name is drawn under it. Back closes
it first.

**It opens from a tile under Folders** in the local Library tab
(`LibraryIndexList`'s `onGalaxy`), drawn like the categories but not one of
them: the categories open in place, this opens a screen.

### Precision AutoEQ filter colours

**A filter's dot on the graph is its chip's colour.** Precision AutoEQ
(`EqualizerScreen`) passes `bandDotColor = { studioFilterColor(it.id) }` to
`FrequencyResponseGraph`, the same colour as the dot on its filter chip and in
the inspector, so dot 4 and chip 4 read as one thing. The graph's own
fallback (green boosts, red cuts, grey flat) stays for the screens with no
chips: Parametric EQ, car mode, the import sheet. Dropping the parameter makes
the dots disagree with the chips under them.

### AutoEQ presets and the headphone picker

**Loading a preset puts its own headphone in the picker.** A saved AutoEQ
preset keeps the headphone and the measured curves its bands were fitted from
(`EqPreset.headphone`, a `PresetHeadphone`), and loading it shows them: the
picker's name, each ear's label and sample stepper, the curve on the graph.
Before, a preset brought only its bands and the picker kept the last pick, so
the Nothing Ear preset showed "Focal Bathys" and the Bathys' curve under its
bands. `PresetHeadphones.restore` is the rule, for `EqViewModel.loadPreset`
and for the per-device switch (`PreferencesManager.applyEqPreset`), which runs
with the screen closed. The right ear follows the bands' rule: a stereo preset
brings its own, a mono one fills both ears only while 2-channel mode is on.

**A preset saved before headphones were kept clears the picker** and the
curve rather than leave another headphone's there; saving it again keeps the
headphone from then on. `PresetHeadphonesTest` holds both.

**A curve from a file is named as one.** Importing a measurement file into
the left (or only) ear clears the picked headphone, and the mono picker reads
"Imported file", as the 2-channel pickers already did. Picking a right-ear
measurement never renames the left picker.

**The headphone list's offline button** (`HeadphoneSelectScreen`, left of
Refresh) opens an opaque `AlertDialog`: what the download costs before it
starts (from the list's counts, `HeadphoneMeasurementDownloader.estimate`),
its progress while it runs (it carries on with the dialog closed, and the
button turns into a progress ring), and after, what is saved, with Update and
Delete. The button is a pin once anything is saved.

**The headphone search forgives how a model is typed** (`HeadphoneSearch`,
`HeadphoneSearchTest`). Spaces and punctuation do not count ("hd600" finds
"HD 600", "wh1000xm4" finds "WH-1000XM4"); each word is found on its own, in
any order, in the name or the source ("sennheiser 600", "hd600 oratory").
Only when nothing matches that way, a word of four letters or more may have a
slip (one, two from seven letters), against the start of a name's word. Words
with digits are never guessed: "hd 660" must not bring up the HD 600. A plain
`name.contains(query)` came back as the "improvement" of none of this, and
missed every one of those.

### Stats charts

**Bars are glass, and the glass is flat colour.** `glassBar` in `StatsVisuals.kt`
draws each bar as layers that are each one colour: a translucent tint of the
theme's primary (0.38, or 0.82 when selected), a white rim, a bright inner top
edge, and a highlight streak on bars at least 16dp wide. No gradients, anywhere
on the stats pages: the owner asked for the theme or dynamic colour and nothing
else. A gradient fill looks like an easy upgrade, and it is the thing that was
asked to go.

Bars are drawn on the canvas, not as a `GlassPanel` each. The clock grid is 168
cells, and a shader pane per cell spends the frame on squares a few dp wide. The
cards around the charts are real `GlassPanel`s over the page's own haze source,
the same pattern as Discover.

When `disableLiquidGlass` is on, the bars drop to plain solid tint (0.6, or 1
when selected), the same switch that flattens the rest of the glass. A chart
that keeps its rims with glass off is out of step with every pane next to it.

**A skipped song is not a play, and time listened is time heard.** A play counts
once half the song or four minutes of it was heard, as on Last.fm, and adds
what was heard, not the song's length. Plays used to be written when a song
started, so skipping through a queue added four minutes a tap. Read stats from
the `counted_plays` view (`listenedSeconds`), never from `play_events`, which
still holds the old skips. Recently Played shows a song from its start.

Stats and Achievements are **two pages under one glass pill**, not two tabs of
a Material `TabRow`; the pill is a pair of `GlassChoiceChip`s, as on the chart
page's view and compare switches.

**An achievement completed shows once, as a glass pill from the top**
(`AchievementUnlockedPill`): its icon in a gold ring, "Achievement unlocked",
its name and View, which opens Stats on Achievements. Chrome, so the mini
player's material and a sibling of the app's haze source, as the DAC popup is.
`AchievementWatcher` is the only place an achievement is stamped, the Stats
screen reading its states, so none is stamped without its pill; the first check
after the pill arrived stamps what was already done quietly. Gold is for the
ring and the icon only: as text it does not read on light glass.

**Trypt Mania has a card of its own on the Stats page** (`TryptManiaCard`),
after Quality, and also under "no plays" when the range is empty: it counts
all time, from the saved runs (`TryptManiaStats`, read once by
`AchievementWatcher`), not the range. Whole songs only, and runs compare by
grade or percent, never score: score grows with the combo, so an older run's
score reads as worse play.

**Night is one window, 9 pm to 5 am** (`NIGHT_START_HOUR`, `NIGHT_END_HOUR`):
the Night owl listening type, the night share, the clock chart's Night row
and, for its after-midnight part, the Night Owl achievement. A stat with its
own hours says a different thing under the same word.

**A song opened from another app ("Open with") plays at once and is offered,
not added** (`OpenedFilePill`): a glass pill from the top, the same chrome as
the achievement pill, with "Opened from another app", the title and Add to
library; a file that could not be opened says why on the same pill. The song
plays from a copy in the cache and stays out of the library until Add (on the
pill, or in Now Playing's ⋮ menu while it plays) copies it to Music/Tryptify.
A file that is already a library song plays as that song, with no pill.
Never route an unknown VIEW link to the sign-in callback: `MainActivity` hands
content and file links to `OpenedAudioRepository`, and only
`tf.monotrypt.android` links to Supabase.

### Trypt Mania

**The playfield is the mode's own; the menus are the app's.** `GlyphTheme`'s
near-black palette and the monospaced `GlyphTypography` belong to the lanes,
the HUD over them, the beat and lane colours and the judgement accents, and to
readouts that change while they are read. The music wheel, the selection,
generation and pause panels, Training Ground's controls and the results follow
the theme: a top bar with Back and `SearchAction`, `SearchOverlay`, wheel items
of `materialSurface` at `MonoDimens.listRowHeight`, `GlassPanel`s, and buttons and
chips from `GlassPill` and `GlassChoiceChip`. Text on a pane takes the glass's
ink from `MaterialTheme`, never `GlyphTheme.Paper`: a fixed dark menu was the
only dark screen in a light theme, and fixed white text on the app's glass is
the wrong ink wherever the glass is light. An accent written as text on the
page goes through `menuAccent`, which keeps its hue and moves it until it reads.

**While the mode is open, the app's colours are the picked song's.** The
wheel picks a song the player is not playing (previews play through the
game's own player), and when the mode followed the picked song while the rest
followed the playing track, two covers coloured one screen: the tab bar and,
with "Tint the menus too", the ground from one, the accent from the other.
There is one palette: `GlyphRoute` makes the selected song's cover
(`gameplayCoverUri`) the app's colour source (`OverrideDynamicColorSource`,
read in `MainActivity` through `DynamicColorSource`) for as long as the mode
is open, and the playing track takes over again when it closes. The mode's
screens take that palette's accent through `AlbumTintScope` (`tintedByAlbum`,
never a slot swap, so the menus keep their contrast floors; the ground is the
theme's, or the menus tint's when that is on). The fade is the listener's
blend capped at `GLYPH_COLOR_BLEND_MAX_MS` (0.5 s): songs are skipped through
on the wheel, and at longer blends a colour was still arriving two picks
later. The gameplay background's cover dissolves at the same capped speed
(`glyphBlendMillis`). The playfield's own palette is untouched.

**The home panels' haze source is the page in every state**, the loading and
empty messages included, not the list alone. While the list was the source,
the generation panel over a library still loading had nothing drawn to frost
and came out a solid slab. The selection pills sit on `LocalBottomChromeNow`
and add no navigation-bar inset: the nav host already stops a pushed screen
above the system bar, and counting it again floated them a bar's height above
the tab bar.

**The songs are on StepMania's music wheel, in folders, not in a list.**
`GlyphMusicWheel` over `GlyphWheel`: the folders are what the sort makes them
(Pack, the default, is a folder per imported pack and one for the library), one
folder is open at a time with its songs after it, and the wheel wraps once it is
longer than it is tall. A lone folder is open already, and a search is one open
folder of its results, so neither costs a tap to get past a heading. The flat
list it replaced was the navigation complaint: hundreds of pack songs in one
column, with nothing to jump between.

* The centred song's folder is open, always: that is where the song is. The
  open folder is derived from the centred song, not only stored. Stored alone,
  a song that changed folder — a chart made under the Mapped sort, a search
  closed, a pack import landing beside a lone library — was left behind a
  closed folder, with its panel and preview gone.
* The centred song is chosen after the wheel rests on it for
  `SAMPLE_MUSIC_DELAY_MS` (150 ms; StepMania's `SampleMusicDelay` is 250, which
  with a half-second fade read as a preview slow to start), not as it passes; a
  folder stops the preview on the same delay, and resting again on the chosen
  song starts its preview again. The delayed choice is cancelled when the
  screen or the app is left: run out behind the app, it started a looping
  preview there.
* The preview loops on through Trypt Mania's menus: the main menu, the
  options, the leaderboard, Settings, Packs, Generate charts, and queueing a
  chart. It stops only for a run or the map editor (which play the song
  themselves), previews switched off, the main player taking the DAC back,
  and leaving the mode: the route's `ON_PAUSE` (`onBackground`), which is also
  what leaving Trypt Mania for any other screen of the app sends. Each menu
  used to stop it on the way in, so the music cut out between screens.
* A preview fades in over 120 ms, and the player is built when the song list
  opens, not on the first song. A song's first preview waits 700 ms for its
  drop (`DropFinder` reads the whole song's loudness), then starts a third of
  the way in; the drop found after is the next visit's start.
* The picture behind the wheel follows the preview (`GlyphSongBackdrop`, fed
  `GlyphUiState.backdrop`): the song's chart background (`#BACKGROUND`), else
  its artwork, else nothing: a song with no picture leaves the page plain, with
  no scrim. (An orange and purple ranking grid stood in for one, and was not
  liked.) A pack song's artwork is its own picture, else the cover inside its
  music, taken out once and kept (`GlyphPackLibrary`, `SongArt`): a chart made
  in the app names no picture, so a song charted here came back from the
  player's own pack with none. The own pack now writes the cover beside each
  chart as its jacket and names it (`#JACKET`). It comes up as the preview
  starts, over `GlyphPreviewPlayer.FADE_IN_MILLIS`, and goes as a preview
  stops, over `STOP_FADE_MILLIS`; a folder that stops the music takes it too.
  With previews off it follows the choice instead. It waits for its decode
  before fading up, so a slow picture never pops in after its fade.
* The picture is inside the panels' haze source, under the wheel, with a scrim
  of the page's own colour over it so the rows read in any theme. The grid is
  still: anything moving under the frosted glass makes it re-blur every frame.
* The centre is reported by the item, not by its place: a new list with a
  different song at the same place is a new centre. Reported by place, the
  panel kept offering Play for the song that used to be there.
* A tap on the centre item opens it: a folder opens or closes, the chosen song
  goes to its options. A tap on a song away from the centre chooses it now.
* The selection panel is the centred song's and shows only once that song is
  the chosen one. A panel left up while the wheel turned past offered Play for a
  song no longer in the middle; a panel fading out takes no presses for the same
  reason.
* The wheel runs under the search bar and the panel's glass, and its centre
  moves to the middle of what they leave. The panel's room is kept while a song
  is chosen, whatever is centred: sized to the centred item, the wheel rose and
  fell by half a panel at every folder heading.
* It turns through `Modifier.scrollable`, like a list: presses wait while a
  drag may be starting (no flash on every drag), and the tab bar folds as it
  turns. A raw drag detector did neither, which left the mini player unreachable
  with "Hide mini player when the nav bar shows" on. Items press with
  `bounceClick`, never a ripple.
* Up and Down turn it; Left and Right are left to focus, so a D-pad can reach
  the panel and the top bar. The items are not keyboard stops: the wheel is.
* The items move in `graphicsLayer` from one float position, and the glass's
  insets are read there too; a frame of a turn recomposes nothing.
* It swishes as the player turns it (`GlyphWheelSound`, Settings › More ›
  Wheel sound), never when it is set to a new place by a sort, a search or a
  folder. The swish and the metronome are `USAGE_GAME`, on the media volume:
  as sonification they went with the system stream, which a phone on silent
  mutes, and the wheel was silent for anyone with their ringer off.
* The selection is free pills of glass over the wheel, with no pane around
  them: the difficulties on a line of their own, Train and Play under them.
  The card says the song's name, tempo, notes, best grade and why a song has
  no chart; a panel that said them again took a third of the screen, a pane
  around the pills read as a slab, and one row squeezed the difficulties until
  one was cut in half. The pills frost the wheel's haze source, their sibling.
* Trypt Mania keeps the tab bar and hides the mini player (`HideMiniPlayer`)
  for the whole route; the bottom insets follow, so the wheel and the pills
  take its place.

**Charting by the minute is a menu pill and one screen.** "Generate charts"
sits under Multiplayer on the start menu as a `MenuPill` like the others (a
glass pill with a line under its name), never a button of its own style, and
opens `GlyphChartingScreen` (`GlyphScreen.CHARTING`): a pushed menu like
Packs, with a top bar and Back, the theme's page and ink, `GlyphPanel`s. Its
meter reads like a plan's usage bar: minutes left over minutes bought on one
line, one 8 dp track under them (`surfaceVariant`) with the share used filled
in the accent, and the share and about how many songs are left under that.
The fill turns `error` only when the minutes are gone; a second colour for
"running low" made the bar look broken at every pack's end. With nothing
bought the track is empty and the line says the first song is free. The packs
are rows picked like radio buttons (`selectable`, a 2 dp accent border on the
one picked), and one filled Buy button names the picked pack and its price in
dollars, which is what Creem charges wherever the listener is. The account
comes from `ChartingAccountStore`, Tryptify Cloud's answer
(`GET /v1/charting/account`), read when the screen opens and whenever it
comes back in front (`LifecycleResumeEffect`): a checkout opens in the
browser, and the minutes are there when the listener returns. A song's line
in the history is a button (`HistoryRow`, an arrow at its end, the press in
the row's own rounded shape): it opens the song list on that song, picked
as a tap on the wheel picks it, out of any search (`OpenChartedSong`). The
history knows a song only by the title it was charted under, so the
library's song of that title is taken, a charted one first; one no longer on
the phone leaves the screen as it is with a notice. A pack bought is no song
and takes no tap, with the arrow's room kept so the minutes line up. Signed out,
the screen says so with Sign in, as Multiplayer does, and the free-song panel
is gone; a pack with no product yet answers Buy with a notice panel, never a
dead button. The song list needs nothing new: while the listener has minutes
or their free song, Tryptify's server is first in both Fast and Slow
(`RemoteStemAnalysis.plan`), reached through Cloud and never by an address
of its own, and the batch confirmation reads "Separating on Tryptify's
server" for it. While the chart line runs, the screen shows it above the
stats as "Charting now": the batch's count and one meter, then each song in
flight with its stage verbatim from the service, the waiting ones dimmed
(eight at most, then "and N more"), and Cancel all; the same line the song
list's generation panel shows, read from the same `ChartQueueState`, never a
second count.

**The exclusive USB DAC has a Quick Settings tile** (issue #157,
`DacQuickTileService`). In exclusive mode the app holds the DAC through every
pause, so no other app can play on it. The tile is the Settings › Audio switch
from the notification shade: tapped while on, it pauses the music and then
turns the switch off, which closes the driver and releases the DAC; tapped
while off, it turns the switch on and the DAC is claimed again, with the
music left paused.

- **The pause comes first, by a quarter of a second**
  (`UsbExclusiveController.releaseForOtherApps`). A player still running when
  its DAC closes carries on through Android's own output, which with USB audio
  routing off is the phone's speaker. With no DAC held nothing is paused:
  music on Bluetooth is left alone.
- **The tile and the switch are one setting**, so they always agree. The tile
  shows on or off, and under its name the DAC held, "No DAC connected" or
  "Released" (`TileLook`, `DacQuickTileTest`).
- **Settings › Audio has a row for it** under the switch. From Android 13 a
  tap asks the system to add the tile; before that the system has no such
  request, so the row is not a button and says where the tile is.

**System-wide AutoEQ is one curve an ear, kept alive, and never the only
correction that is not there.** `SystemAudioEqController` hands Android
what `SystemEqCurve.plan` works out, and three things in it were bugs once:

- The right ear has its own curve in 2-channel mode with a right-ear
  correction saved, as in the app's own player. Both channels of the effect
  were given the left's.
- `SystemEqService` stands in the foreground while the switch is on. The
  effect is the process's; without the service it stopped when Android took
  the process, the notification still saying it was on. Android refuses a
  foreground service started from the background: that is not an error (the
  effect plays on as before), and the start is asked again when the app is
  opened. Never start it at boot, or anywhere the listener did not turn the
  switch on.
- With system-wide on, the app's own equalizer stands down, except while
  the exclusive USB DAC stream is up (`SystemEqCurve.coversOwnPlayback`):
  that stream goes round Android's mixer and had no correction at all. A new
  output that bypasses Android's mixer asks the same question.

The limiter is in only while the curve rises above full scale; with the
automatic preamp it never is, and with nothing to play the effect is off
altogether (bit-perfect), a band switched on at 0 dB included.
`SystemEqCurveTest` holds all of it. None of it has been heard on a phone.

**The Shizuku mode is the standard effect's stand-in, never its
replacement.** Under System-wide AutoEQ, "Exact parametric EQ (Shizuku)"
plays other apps through the real correction (`audio/eq/shizuku/`). Its
rules:

- **The standard effect stands down only for `ShizukuPeqState.ACTIVE`.**
  Shizuku missing, stopped, not allowed, an old Android, a service that
  would not start: each is a line under the switch, and the standard
  system-wide effect goes on playing. The option is never the reason other
  apps go uncorrected, and never a reason they are corrected twice.
- **Shizuku stopping is not the service failing.** It is started over
  wireless debugging, and on some phones leaving that Wi-Fi stops it, the
  service with it. The standard effect takes over at once, and the mode
  comes back by itself when Shizuku runs again: `failed` is cleared when
  Shizuku's binder dies or returns. It was kept once, when the service's
  disconnect was heard before Shizuku's death, and the row then read "would
  not start" with Shizuku running again.
- **The equalizer runs in a helper that is no part of Shizuku, where one
  can be had** (`SystemPeqDaemon`, the owner's ask of 2026-11-24: "it needs
  to work offline too"). The service starts it (`launchDetached`:
  `app_process` on the app's APK, in a session of its own) and the app
  talks to it over a loopback socket, behind a token (`SystemPeqWire`). While
  it answers, the mode is on whatever has become of Shizuku. Its rules:
  - **Never two engines.** A service that began playing while the helper
    was coming up gives the audio back before the helper starts; two
    policies would take each other's output.
  - **It leaves by itself**: told to, or 30 s after the app's connection
    closed with none since. The switch turned off looks for one by its token
    and tells it to go, a helper from before the app was restarted included.
  - **Nothing is done for a caller who has not said the token**: any app
    can open a loopback port. What goes into the command that starts it is
    held to an APK's path and 32 hex digits (`SystemPeqWireTest`).
  - Lost or refused twice, it is not asked for again until a setting
    changes or the screen is opened: the service plays, as before.
  Whether a phone that stops Shizuku lets the helper live is the phone's to
  say. Not yet tried.
- **A policy is never left registered with nothing reading it**: that is
  silence in every other app. Every way out of `SystemPeqUserService`, an
  error hours in included, ends in `releaseLocked`; the app's death ends it
  through its token.
- The app's own playback is left out of what is taken, and its own
  equalizer plays (`coversOwnPlayback`): exact, at the song's rate and depth.
- Nothing of Shizuku is touched while the option is off: no listener, no
  question whether it is installed.
- The service runs in Shizuku's process. It may use only what loads there:
  no Hilt, no `Context` of the app's, nothing that needs an `Application`.
  `SystemPeqDsp` is pure Kotlin for that reason.
- Its Android calls are hidden ones, by reflection. A new one goes inside
  the same `try` that releases everything, and its numbers are written with
  where they come from. On the owner's OnePlus (Android 17) the service
  started and the row read "On" (2026-11-24); what it sounds like, and any
  other phone, has not been reported.
- **The rows' order under System-wide AutoEQ: the Shizuku switch, its
  status line, then the Quick Settings tile row.** The tile is a shortcut
  to the switch above, not a part of how the correction is made; between
  the system-wide switch and the Shizuku one it read as belonging to
  neither.
- **The first time the switch is turned on, the setup steps come first**
  (`ShizukuStepsDialog`, the owner's ask of 2026-11-24). Everything in the
  option's way is outside the app, and a switch that moves and then says
  "Shizuku is not installed" explains nothing. So that tap opens an opaque
  dialog with the steps (install, start over wireless debugging, allow
  Tryptify, the OnePlus and OPPO switch) and what to expect (started again
  after each restart; the standard EQ meanwhile), and its button is what
  turns the option on. Its rules:
  - Cancelled, the switch stays off and the steps come again next time;
    read to the end, never again by themselves (`shizuku_peq_steps_seen`,
    kept on this phone, not synced). Turning the option off is never held
    up (`ShizukuSetupTest`).
  - The status line opens them again, with Close alone, in every state but
    "not allowed", where its tap still asks Shizuku.
  - Its one button besides opens the Shizuku app, or its releases page
    where it is not installed. Nothing is installed or started by the app.
  - What it says of OnePlus and OPPO is other users' reports, worded as
    "may": the switch's name there has changed once already.

**System-wide AutoEQ has a Quick Settings tile too**
(`SystemEqQuickTileService`), for the switch under AutoEQ. System-wide is a
part of the equalizer, so the tile follows the switch's rule: on only while
the equalizer and system-wide are both on; turned on it turns the equalizer
on as well, and turned off it leaves the equalizer correcting the app's own
music. Under its name it shows the headphones the correction is for, or "No
headphone correction set" when the curve is flat (the effect then stays
detached and nothing changes). Its row in Settings › Equalizer sits under the
System-wide switch, shown with it (`SystemEqTileLook`,
`SystemEqQuickTileTest`).

**Trypt Mania plays through the exclusive USB DAC, and the DAC has one
stream.** Its transport and its preview stay plain ExoPlayers, kept out of
the shared player on purpose, but each gets a `LibusbAudioSink` of its own
(`UsbGameAudio`), so with a DAC claimed a run's song and a preview come out
of the DAC at the DAC level, and the volume keys move that level as for the
main player. The driver carries a single stream, so who plays is a lease
(`StreamLease`, `LibusbUacDriver.streamHolder`): the last player to start
the stream holds it, the other one's writes, parks and flushes do nothing,
and it takes the stream back on its own next play. Starting a run or a
preview pauses the main player (`PlaybackService` watches the holder) and
nothing resumes it; play from the notification under a run pauses the run
and stops the preview (`GlyphViewModel.watchDacStream`). The game lets go
by parking the stream, never stopping it: releasing the USB interface hands
the DAC to Android's kernel driver and the main player's next start fails.
A taken-over or fresh stream fades in from silence over about half a second,
as any stream on this path does; the timing is untouched, since the position
the game's clock reads is the sink's played frames. The metronome and the
wheel's swish are raw AudioTracks and stay on Android's output. Each game
player also runs the app's DSP engine, a `DspChain` copy of its own (the
mixer, the Oxford Inflator, Compressor and Crossfeed, ReplayGain, AutoEQ and
the Parametric EQ; never the taps, which show the main player's song), on
the DAC and on Android's output alike, and it follows the app's settings
live: `PlaybackService` publishes a `DspSeed` to `UsbGameAudio` whenever a
setting lands on its singletons. The seed (the engine's whole state, read
back and parsed again) is read only while a game player is alive, or once
when the next one starts (`LazySeed`), so a knob turned with the game
closed costs the main thread nothing. The main player's stages are never shared
with the game: they hold one stream's state. A game song has no gain tags,
so ReplayGain on measures it as it plays, as for an untagged song. The
engine's own latency (the Inflator's band split is a few milliseconds)
is what the Sync tab's offset absorbs, as for any output.

**Trypt Mania's Audio tab switches the app's own audio settings.** Settings
› Audio in the game has three `GlyphSwitchRow`s, AutoEQ, Oxford Inflator and
ReplayGain, and a line saying the main player follows them too: they are
the app's settings (`eq_enabled` with the system-wide correction cleared,
`InflatorEffect.effectIn`, `replaygain_mode` SMART or OFF), not a second
set for the game, since one engine plays both. Switching the Inflator on
also switches the DSP engine on (`dsp_enabled`), without which the Oxford
stages are bypassed and the switch would do nothing audible. The tab's rows
are string resources in all eight languages; the tab labels stay the
screen's hard-coded English like the four before it. Only while
the game's sound is on Android's output instead (no DAC, or one that
refused its format, when the sink passes through to Android as before) does
`GlyphViewModel` tell `BypassVolumeController` (`androidStreamAudible`),
so `steersOutput` is false, the keys fall through to `STREAM_MUSIC`, the
media session reports a local device again, and the DAC's glass pop-up
stays away. Before 2026-10-29 the mode always played on the phone beside a
claimed DAC, and before that fix the keys stepped the DAC level, which
nothing audible followed, and the game's volume could not be changed at all.

**The card over the wheel reads the chart; it never grades it.**
`GlyphSongInfoCard`: DDR's Groove Radar, the BPM meter, the meter in stars and a
density graph, from `GlyphChartStats`. The radar is StepMania's own
`CalculateRadarValues` over the song's length — rolls are not freeze, every
off-grid row is chaos, voltage is a rolling eight beats — and `GlyphWheelTest`
holds each axis to hand-worked charts. Divided by the wrong constants, Freeze and
Chaos read four times high and filled their axes on almost every chart. The
difficulty number is the chart's own meter; nothing predicts one, and as text it
goes through `menuAccent`. Every value moves to the next as the wheel turns or the
difficulty changes, and snaps under reduced motion. The beat light follows the
playing preview's beat and is still when nothing plays. The tempo shown is the
song's `#DISPLAYBPM` when it has one (`???` for `*`), as the list and the BPM
sort use: the timing's range showed a gimmick's one beat at 1500 as the song's
tempo. Play keeps the real timing.

The card is a `GlassPanel` floating over the top of the wheel, with the chart
progress and any error under it in one stack below the search bar: the wheel
runs the full height, its rows travel up beneath the card and read through its
glass, and its centre is the middle of what the stack leaves. Laid above the
wheel as a plain card it had nothing behind it to be glass over. Opening the
search puts the bar at the top and slides the stack below it; the wheel is
never padded, only inset, so nothing clips at a line. The card is frosted as
the player's sheet is (`GlassPanel(frosted = true)`: the whole of "Backdrop
blur" and its tint, not the live lens's fifth and clear glass), so the rows and
the song's picture under it are soft colour rather than text bent at its rim.
The radar is drawn in a well sunk into the card (`glassWell`: darker than the
glass, its far wall's shadow inside its top, its near lip lit), as one with
it; it used to sit on a second slab of glass over the card, a pane on a pane.
Its five axis names are set in the card's own label voice (the theme's
`labelSmall` face, small and spaced as small capitals, in `onSurfaceVariant`),
never a bare `TextStyle`, which fell back to the system's sans and made them
the one text on the card in another face. Each name sits past its axis's tip
with its near edge at the tip (above STREAM, beside VOLTAGE and CHAOS, below
AIR and FREEZE); where the well is too tight for that, the name is pushed in
over the web on a patch of the well's own floor, so the lines and the shape
run under it, not through its letters. The density graph has a shallower
well of its own. The meter is twelve stars
cut through the card (`StarHoles`, the slab's `punch` with `punchThrough`):
the cut goes through the frost as well as the slab, so an unlit star is a real
hole with the page behind it sharp, the shader bevelling its edge. A lit star
is light coming up through its hole, white at its heart and blooming onto the
glass round it, and they light one after another as the meter changes. The
holes are placed from the star row's position on the card, read when the slab
draws; where the shader cannot run (`glassPunches` false) the stars are drawn
as holes instead. The card takes the height the screen can spare:
whole when it is 720 dp or taller, without the radar and graph from 600 dp, and
gone below that (a phone on its side), where the wheel and the panel's Play
need the room. Whole at any height, it pushed Play off a landscape screen.

**The results lead with a ring, then DDR's evaluation, then timing.**
`GlyphEvaluationPanel`: the run's judgements as one ring, each arc its share
of the steps, around a glass disc with the grade and percent; then the
judgement lines, sliding in and counting one after another. A tap while they
count shows them all; after, a tap on a judgement lights its arc and puts its
count in the middle. The timing card draws a normal curve from the run's mean
and spread — two numbers, so it says it is a curve of them, not of the hits —
and offers a correction only from the recent runs' agreed lateness
(`ApplyRecentTiming`), never from one run. Every count keeps its spoken
"Label: value", and everything lands at once under reduced motion. The page paints
the theme's ground under itself, as the start menu does: it fades in over the
play, the cover and its glow, and none of that may show between its cards.

**The play is over the player's background, and only the play.**
`GlyphPlayerBackground`, under the playfield inside the TV shader (and the fail
shake): the player's own layers from the player's own composables, in its
order: the album-coloured wash (`dynamicPlayerBackground`), the cover blurred
and darkened (`PlayerBlurredArtBackground`) and the glow (`DynamicAlbumGlow`).
One look in two places, never a copy that drifts. The picture is the song's
album art, as the player shows it, and the chart's own background only for a
song with no art (`gameplayCoverUri`). Its colours follow the player's rule, the
Dynamic Colors switch and the player's own together, read from the player's
preferences (`GlyphViewModel.backdropLook`), never a second switch in the game;
with either off they are the theme accent. Under the legacy player the cover is
left out, as that player leaves it out: a full-screen blur under a playfield
that redraws every frame is the cost low-end phones are spared. It holds still:
the arrows are what moves. The ambient visualizer is not drawn here even when
it is the player's background: its engine runs one view at a time (see "The
visualizer has two compositions"), and the game's music plays through its own
transport, which feeds it nothing. The arcade pad, speakers and lights that
stood here before (`GlyphDanceStage`) were removed on request.

**The lanes have no grounds.** The playfield draws its notes, its receptors and
the receptor line over whatever is behind it, and no lane of its own: the
grounds it shaded on every other lane cut the background behind into strips. The
game, Training Ground and the previews alike; the map editor's grid keeps its
own, being a grid to place notes on.

**A held hold is cut at the receptor, with its head on it.** Both engines pin a
held body's top to the receptor for the whole hold, pressed early or late
(`fillVisible`; `GlyphEngineWindowTest` and the native test hold the same
case). The pin used to apply only before the head's moment, so after it the
body slid on past the receptor. The playfield draws a hit hold's head at the
body's top, on the receptor while held and carried on with the body once let
go; hidden, the body's raw end showed under the receptor. The body's short last
tile is its art cut to fit, never the whole tile squeezed into the gap.

**The run moves at its edges: in, on each step, and out on a fail.** While
READY shows, the HUD drops in from the top, the field rises into place and the
life bar fills to its start (`INTRO_IN_MILLIS`); a restart, with no READY,
starts in place. The percent rolls to each new value; its spoken label is the
real one. The combo pops on each step it gains and harder at every fiftieth,
and a broken combo falls away in red instead of blinking out. The judgement
word itself stays still: it is read at a glance. When the life bar empties the
whole game picture shakes, hardest first (`SHAKE_MILLIS`); on Immediate the
music stops, the field sinks under a red veil, FAILED lands on it (held still,
outside the shake, so it can be read) and the results follow
(`FAIL_HOLD_MILLIS`). Pause does nothing then: Resume would only restart the
music under FAILED. Nor do the lanes: a step under FAILED was still judged at
the stopped music, and the results count the engine's judgements. Imm. Continue shakes and plays on. Leaving or restarting
cancels the hold. Reduced motion keeps all of it still: the intro, roll, pop,
fall and shake are skipped, and FAILED shows at once.

**A run ends when its song does, through stripes.** After the last note the
song plays on to its end (`playOut`); from a second after the last note a tap
skips the rest. Then black stripes sweep in from alternate sides, each a
little after the one above, over a fade to black, while the music fades
with them (`GLYPH_END_WIPE_MILLIS`), and the results cut in from black.
Every stripe is shut when the wipe ends (`GlyphEndStripesTest`): one still
open would show the field under the results' first frame. A fail on Immediate leaves through the
same stripes after its hold. A room's run does not wait for the song's tail,
since the room is waiting on every phone, and an editor test play goes
straight back to the editor. Pause does nothing during the wipe. Reduced
motion is the fade alone.

**Motion blur trails a note, it never blurs one.** Graphics › Motion blur,
off by default, from Off to Cinematic. A note's face is where the player reads
its timing, so the sharp note is drawn as always and a few faded copies of its
own art lie behind it, under every sharp note in a pass of their own (drawn
with each note, one note's smear lay over the next one's face). The native
tracker (`cpp/motion`) measures the field's scroll, and the plan holds three
things a slider move must not undo: every level starts the trail equally
opaque, so a level changes grain and reach, not weight; the trail is capped at
a share of the note's size, so a fast scroll makes a streak, not a second note;
and a frame's copies are budgeted across the notes on screen, so a dense chart
gets coarser trails, never a slower frame. A seek, a restart or a pause is a
jump, not a speed. No trail on a held head (it is still), under reduced motion,
or while the song is paused.

**The TV shader is over the game, never over a menu.** `glyphTvShader`, off by
default, goes on the gameplay picture (the playfield, the judgements and the
HUD), Training Ground's playfield, the options' preview and the Graphics tab's
preview of the demo chart, and nowhere else. The pause menu is drawn over it,
outside it, in the app's own glass. Android 13 and later; off where the app
turns its blur off (a low-end phone, or liquid glass removed), since it is a
full-screen pass every frame, and the setting says so; a shader the driver will
not compile leaves the screen plain.

**Except when the player asks for it everywhere.** Settings › Appearance ›
CRT effect, the tab's last setting and off by default, draws the whole app
through one of the same looks (`Modifier.tvShader` on the activity's root
surface, the CRT unless another look is picked), with the same limits, and
says when this phone cannot run it. Pop-ups that open their own window (a
dropdown, a system dialog) are outside it. Under it the game's own
(`glyphTvShader`, `LocalAppTvShader`) is left off: two would draw every
scanline twice. Under Look it has every one of the game's sliders, its own
copy (`appTvTuning`, one line in the settings store, synced), and the app is
their preview: a drag moves the whole app live (`AppTvLive`, read in the
root layer's draw) and the store is written once, on release.

**The CRT look reads each TV pixel once.** Its glow and its sharp spread share
one read of each line's pixels (`glowLine`), and the sideways weights are
worked out once a pixel, not once a read: thirty-one reads with the glow on,
eleven without. The original's arithmetic read the middle lines twice, forty-two
reads a pixel over the whole screen every frame, and the phone dropped frames
over the app and the playfield alike. The picture is the same to within one
step in 255; a "simpler" `tri` plus `bloom` brings the dropped frames back.

**Chromatic shift and the two curves are the tube's glass, over any look.** A
second pass chained after the pattern (`TUBE_SHADER`), so the scanlines and the
mask bow with the picture, as on a tube; it runs only while one is above 0, and
all start at 0. Each curve is an angle, 0 to 40°: "Curve, top & bottom" bows
those edges and "Curve, sides" the left and right, each `1/cos θ − 1` of the CRT
shader's warp (about 16° and 14° are its classic 1/24 and 1/32), so a flat-sided
or a round tube can be had. The middle keeps its size, the edges bow outward,
the corners go dark. A line saved with the one Curvature slider of before is
read as the two angles that draw the same tube. Chromatic shift reads red and
blue up to 3 dp either side of green.

**Zoom is the tube's picture-size knob, scaled after the bow** (`zoom`, 60% to
120%, 100% by default; `uZoom` in `TUBE_SHADER`, `zoomScale` in
`tubeSource`). The glass keeps its curve and the picture inside it grows or
shrinks: under 100% the whole bowed edge shows inside the screen with the frame
round it, over 100% the picture fills the corners a curve leaves dark. It is
not Bezel, which shrinks the picture before the bow, as if the tube stood
further off. At 100% the shader's sum is unchanged, and a line saved before
Zoom reads as 100%, never 0; the built-in looks leave it at 100%, so picking
one never resizes the picture. Zoom-in stops at 120%, enough to fill a
classic curve's corners: past that the app's own edges, its tab bar first,
leave the screen. Off 100% it counts as reshaping, so taps follow it, and like
the curves and tilts it cannot be linked to the music.

**CRT presets are one panel, in every place the CRT is set.**
`CrtPresetsPanel` sits in Settings › Appearance › CRT effect, the Lyrics FX
tab and Trypt Mania's Graphics, all reading one store (`CrtPresetStore`), so
a look saved in one is offered in the others. The built-ins come first:
Default, then Arcade, Trinitron, Living room and VHS; then the user's own. A chip is
picked only when the look on screen is exactly it; a picked one of the
user's can be deleted. Picking one sets the look and every slider together,
and turns the effect on. Save names the look on screen; Export writes it to
a `.crt.json` file (type `tryptify-crt-preset`, the sliders in
`GlyphTvTuning.encode`'s line); Import keeps the file's look with the
user's and applies it, every slider held to its range. The built-ins' line
counts follow the screen's height, since a TV pixel is a whole number of
the phone's own.

**The CRT effect has a default look of its own** (`CrtPresets.DEFAULT`,
the owner's tuning: the CRT look at a third of its strength, a full mask,
bowed glass with round corners, a thin frame, a little glare). Until a
slider is moved the app-wide effect is that look, and its Reset and every
per-slider reset go back to it. The effect itself stays off until switched
on. Trypt Mania's game TV keeps the shader's own numbers as its defaults;
the Default chip is there too.

**Every CRT slider has its own reset** (`SliderReset`): beside its label
or reading, always there so the row never jumps, dimmed and inert while
the slider is already at its default. It puts back that slider alone; the
look's Reset button still puts back all of them.

**The CRT effect draws over the whole app or the lyrics only** (Settings ›
Appearance › CRT effect › Draw over, `app_tv_target`, the app by default). Over
the lyrics it is handed down as `LocalLyricsTv` and put on the synced and the
unsynced lyric surfaces (`lyricsTv`), with the same look and sliders; a bowed
tube's corners are clear there rather than black, and taps are not bent.

**The lyrics are bent once.** While the CRT effect draws over the whole app
with a curve (`LocalAppTube`, `appTubeCurved`), the lyrics' own curve is left
flat in the player and in the Studio's preview: the tube already bows them with
every other screen, and both was a bowl inside a bowl. The angles are kept, and
Lyrics FX says why they do nothing under them. The modifier stays in place at
0° (see below), so nothing is inserted into the letters' copy when the CRT's
curve comes and goes.

**The Lyrics FX Studio's Lyrics tab ends with the CRT effect's controls**
(`CrtEffectSetting`, `CrtEffectControls.kt`): the same switch, look, Draw over,
sliders, Old TV look and Reset as Settings › Appearance, over the same three
preferences (`CrtEffectPrefs`, which both view models implement), so either
place sets the one effect.

**Nothing appears or disappears inside the letters' copy while the lyrics are
up.** `captureLetters` records the lyric surface into a layer that both the
glass layer outward of it and the backdrop draw. When the curvature slider left
0, the curve's graphicsLayer was inserted right inside the copy, and Compose
handed it the glass layer (which already held the copy) without re-recording
it: the copy and that layer each drew the other, and the render thread walked
the loop until its stack ran out (four native crashes, nothing in the trace
but `prepareTreeImpl`). So `lyricCurvature`'s layer is always there on Android
13+ (flat, it sets no effect), and `captureLetters` ends with a pass-through
layout node (`CopyBoundary`), so any layer toggled further in gets a fresh
one. The Studio notes its tab and, while it is up, the preview's settings in
the crash breadcrumbs.

**A glass lens never reads a source it sits inside.** `liveGlassLens` draws
every Haze source's recorded content into its backdrop; a pane inside one of
those sources (the Stats screens put their panels inside the page they frost)
would record itself into itself, and the render thread walked that loop until
its stack ran out: a native crash with nothing in the trace but
`prepareTreeImpl`, seen on device. Under Haze 2 the lens takes its sources
from `HazeInput.Sources` with the default `HazeSourceSelection.Behind`, which
leaves out every source the pane sits inside. Never give a lens
`HazeSourceSelection.All`: Haze 2 throws when a selected source is the one
drawing. A native crash's report names the screen and the
CRT setting the app was on (`CrashBreadcrumbs`): a render-thread tombstone
names neither.

**The tube can be seen from an angle, in a frame: an old TV filmed from beside
it.** Tilt, sideways and Tilt, up & down (±30°) turn the picture and look at it
from 3.5 half-sides away, so the nearer side stands taller; the turned picture
is fitted and centred on the screen (`GlyphTvTuning.tubeView`), and Bezel draws
it smaller inside a dark grey-green frame (clear over the lyrics). Rounded
corners, Vignette and Glass glare (a sheen and a streak on the frame) finish
it. All start at 0, so a flat, square, unframed picture is unchanged, and taps
under the app-wide effect go through the same view (`tubeSource`, which the
tube shader's sum mirrors). Old TV look sets CRT-Royale and these, after the
TRYPT CORE videos (`GlyphTvTuning.oldTv`).

**CRT-Royale is its passes folded into one** (`ROYALE_SHADER`, its own program,
from crt-royale, GPL-2.0-or-later). The beams are its sampled generalized
Gaussians, three lines a pixel, widening and flattening as they brighten; the
mask is drawn (aperture grille, slot mask, its default, or shadow mask) instead
of read from its textures, and amplified by its mean so the light is kept; its
"fake bloom" lets bright parts glow through the mask; halation and diffusion are
a 13-tap blur; its border darkens the rim. Every slider's default is the
original's value (`GlyphTvTuningTest`). Along a line it reads the phone's own
pixels, not TV pixels: a CRT's line has none, and the app's letters stay sharp.
Its lines start at the original's 480 down the screen, its triads at 2.5 dp.
Its arithmetic was checked against a numpy copy on a player screenshot, and each
program is compiled as GLSL before a build; neither replaces seeing it on a
phone. It is the one look named after its shader: it is known by that name and
was asked for by it. Under the app-wide effect a bowed picture would put every
button somewhere other than where it shows, so `MainActivity.dispatchTouchEvent`
sends each touch (and its history) through the same warp
(`GlyphTvTuning.tubeSource`, `bentThroughTube`): a tap lands on what is seen
under the finger.

* Every pattern is counted in TV pixels of a whole number of phone pixels
  (`GlyphTvTuning.pixelSize`), never a fraction. The old line grid was 640 x 480
  stretched over the window, 5.775 rows a line on a 2772-row screen: lines of
  five and six rows, beating over nine lines as moiré. A grid on whole pixels
  repeats every line, and a smaller layer draws the same pixel as the game.
* The CRT starts at the phone's own pixels, and its Pixel size slider lowers
  the density from there. At one and two pixels its scanlines have no gap to
  draw, and the slider's note says they show from three. The masks start at a
  monitor's pixel (1.6 dp), where a one-pixel line is still visible; Wave at
  the original's 480 lines, rounded to whole rows. Each look keeps its own size.
* A TV pixel the layer's edge cuts is read inside the layer, never as black:
  the screen has no dark rim, whatever the size.
* The sliders are the shader's own constants, not effects laid over it.
  Strength mixes the plain picture back in; Brightness gives back what the
  pattern takes. Scanlines, Mask, Glow and Sharpness are the CRT's ScanBrightness,
  mask levels, BloomAmount and FilterCRTAmount, and their defaults are the
  original's values exactly (`GlyphTvTuningTest`).
* The settings name each look by what it does, never by where its arithmetic
  came from, CRT-Royale apart (below).

**The mode opens on its menu.** `GlyphScreen.MENU`: Play and the map editor
both lead to the song list, Settings to its own page, and Back from the song
list returns to the menu rather than leaving the mode. The leaderboard returns
to whichever of the two opened it.

**The menu's three small pills put the icon over the name, and the name
shrinks before it is cut.** Map editor, Packs and Settings share one row, a
third of the width each. Laid out as icon-then-name with `maxLines = 1`, a
wide font (or Width over 100%) wrapped "Map editor" to "Map" and clipped
"Settings" to "Setting", with nothing to say text was missing. The name sits
under its icon with `TextAutoSize` down to 9 sp and an ellipsis as the last
resort; Play and Multiplayer keep the side-by-side layout, since they have
the width.

**Player options, Settings, the leaderboard and the results are menus, so they
are the app's.** StepMania's options and scoring, never StepMania's page: a top
bar with Back, the theme's page and ink, and Start on `LocalBottomChromeNow`.
The first options screen was a fixed dark StepMania page with white text and
underlined choices; in a light theme it was the one dark screen, and its Start
button sat under the mini player and the tab bar where nothing could press it.
StepMania's own art — the grade, the judgement and FULL COMBO sprites — is fine
on a card; its colours as text go through `menuAccent`. Its typefaces belong to
the playfield (the HUD, the judgement and the combo), not the menus.

**A judgement lands, then holds and fades.** `GlyphJudgementFx` draws the
word up to 84 dp tall and 86% of the field's width, so a theme's sprite is
read at a glance, small pixel art enlarged square-edged (`FilterQuality.None`
under 64 px). Each judgement lands larger than it rests and springs back
(1.45× for a Marvelous, 1.3× a Perfect or Great, 1.12× the rest); a miss
sinks and tips away instead. All of it is read in the layer, so the
animation redraws and never recomposes; with reduced motion it is still,
StepMania's sleep then fade. An imported theme's judgement cells are trimmed
to their letters, at import and as they load, since a cell is often mostly
empty and the word came out a third of its size.

**A choice of a few is `GlyphSegmented`, and the chosen one is filled.** A
`materialSurface` pill track with a solid thumb in `onSurface` and the chosen label
knocked out in `surface`; the options' and Settings' tabs are the same control.
Start (`GlyphButton(filled = true)`) and the one action of a panel that must
read as the action are filled the same way, and switches pass `onSurface` as
their accent. Never a selection told apart by an accent-coloured label: where a
theme's accent is grey, the chosen chip's label was the dimmest thing in the row
and every selection, Start included, read as disabled.

**Imported StepMania styles are baked into the game's own layouts, and change only the playfield.**
Trypt Mania › Themes (`GlyphThemesScreen`, a menu built like Packs: top bar,
`GlyphPanel`s, `GlyphButton`s) imports a ZIP, `.smzip`, 7z or RAR
(`StyleArchive`, the song packs' rules: nothing outside the folder, each
kind of file bounded; RAR through libarchive's BSD readers, `RarNative`,
never unRAR's code, whose licence a GPL app cannot ship) and finds its
noteskins, themes and announcers by StepMania's own file names
(`StepManiaStyleScan`), never running its Lua. At import, never while
playing, `StepManiaStyleBaker` turns them into what the game already draws:
a noteskin into the retro skin's layout (a PNG per lane and part and a
`GlyphSkinManifest`, the Down arrow turned per lane, a quantized sheet a row
per division, hold bodies and caps flipped, parts a variant lacks taken from
the skin its metrics.ini falls back on, `NoteSkinResolver`; a part
StepMania draws as a 3D model, like Opal's tap note, is the model drawn face
on with its textures, `ModelSnapshot`, never the texture sheet wrapped round
it, which is pieces, not a note), listed beside
the app's skins in every noteskin picker (`GlyphSkin.all()`; the options'
three-way `GlyphSegmented` turns into the pause panel's `GlyphChipRow` only
once there are more); a theme into the names `GlyphStepArt` loads (its
judgement sheet, its combo digits and label, its font, a gameplay
background, a hit and a miss sound), each standing in for the app's by name
so whatever a theme lacks stays the app's; an announcer into a folder of
clips per moment a run has (`AnnouncerEvent`). Tryptify's own theme and no
announcer are the defaults, so nothing changes until one is picked. A
theme never reaches the menus: its font is the playfield's (the combo, the
HUD), its background is behind the field only, dimmed, and the game's
screens stay the app's. Theme and announcer sounds are game sounds
(`GlyphStyleSounds`, `USAGE_GAME`) on Android's output, not through an
exclusive USB DAC. Every baked folder keeps a `LICENSE.txt` naming its
source: the art is its authors'.

**A theme brings what it ships, and the Themes screen shows the arrows.** A
theme's own `NoteSkins`, `Announcers` and `Characters` folders import as
noteskins, announcers and characters (`StepManiaStyleScan`), and the theme's
`style.json` keeps their ids (`StyleInfo.bundle`): picking the theme puts its
first noteskin, its announcer and its dancer to use with it, each changeable
after, and its row says what it comes with. Themes › Sizes scales the
judgement, the combo (about their middles, on their layers, so nothing
reflows) and the dancer (from its feet) between half and twice their size
(`GlyphStyleSizes`). The Noteskins panel lists the app's skins beside the
imported ones, each over a strip of its four arrows (`NoteSkinPreview`, the
PNGs the field draws; none for the vector Classic).

**The StepMania Archive is browsed in the app, a tab per section.** Themes'
Browse button opens josevarela.net's archive (`StepManiaArchiveBrowser`, a
full-screen dialog like Packs' StepMania Online one, no JavaScript, only the
archive's pages) with a `GlyphChipRow` of its Themes, NoteSkins, Announcers
and Characters; a ZIP, `.smzip`, 7z or RAR link tapped is downloaded (https
only, a few redirects, `GlyphStyleLibrary.importUrl`) and imported in the
background. The site's own phone stylesheet hides the third column of
its download tables, which on NoteSkins is the name, leaving a column of "?"
authors; the browser fetches `theme.css` itself and adds one rule showing it
again on those five-column tables only (no JavaScript is turned on for it).
The tab chips follow the page, wherever the site's own links went.

**A character dances off the field's frame.** An imported StepMania character
(MilkShape's text model, read by `Milkshape`, posed by `CharacterPose`: rigid
skinning, a dance's keys on the rest pose by bone name) is drawn by
`GlyphCharacterRenderer` on a background thread, 30 times a second, into a
240×320 picture of its own (three, taken in turn); the playfield draws only
that picture, behind the field and over the background, so a character
never costs the field's frame. Characters carry no moves of their own: each
points at the archive's shared DDR PC moves ("Animation + Helper Bones") by
file name. Importing a character fetches them when the phone has none, and
the Characters panel offers them with a button otherwise. They are a
megabyte or two of text each, so `StyleArchive` takes `.bones.txt` up to
8 MB (at 1 MB, four of the seventeen dances were dropped), and the renderer
reads only the few moves it is about to dance.

**The dancer dances on the beat, as DDR's do.** `DancerChoreography` locks
every move to the song's beat, which the screen reads from the field's clock
(`GlyphTiming.secondsToBeat`) once a frame. The DDR PC moves are cut in
measures of 61 frames, so a beat is 15.25 frames, a step lands on the beat,
and every move lasts whole measures: frame = beats into the move × 15.25.
StepMania instead only speeds its dancers up or down with the tempo (0.75× at
60 BPM to 1.5× at 300), and that drifts off the music. The dancer warms up
until the measure of the chart's first note, then dances. Each move plays
through, and the next, picked at random, starts on the following measure,
blended in over half a beat. Once the run fails it rests, and a pause holds
it. The camera works like StepMania's DancingCharacters: every two measures
it cuts, two times in six to a sweep (from ±45°, round by up to 60° more),
otherwise to a still angle (0 or ±35°), and it spins at 40°/s through a stop.
Characters face MilkShape's −Z, so they are turned round to face the player.

**The options' preview is the game's playfield, not a picture of one.**
`GlyphPreviewField` draws a real engine played by `GlyphAutoplay` with the
player's modifiers, following the song preview's own clock when it plays, and
`GlyphPlayfield(preview = true)`: a preview never releases the game's rasters
(it can share the screen with the game for a cross-fade), draws nothing rather
than a fallback square for art that is not warm, and closes its engine on
dispose. The menu's backdrop is the same field on `GlyphDemoChart`, whose loop
is seamless, faded out before the buttons. It scrolls at the game's scale (`GlyphPlayfield(gameScale = true)`): the
distance a note travels in a run on this screen, shrunk like its notes, so a
C600 note crosses the preview as fast and as far apart as in the run and the
field is a cut of the real one. Fitted to its own 220 dp, the speed picked
was divided by how much shorter the preview is than the screen, and C600
crawled like a C150.

**Keyboards play through `glyphKeyboard`.** The play and training screens hold
focus themselves so a hardware keyboard needs nothing to tab to; a key is
judged at its event's own time, its repeats are ignored, Escape pauses, and
Back is never bindable. In the map editor the arrows only move the playhead,
even where they play the lanes in a run. The editor is a work surface: like
the playfield it runs without the tab bar and the mini player.

**Held sideways, the lanes are a centred column.** Portrait gives the four
lanes the whole width. Landscape gave them the whole width too, and each arrow
grew to half the screen's height and ran over the HUD. In landscape the lanes
take `landscapeFieldWidth` of the width (40% by default, 25% to 100% in
Settings › Graphics), centred, on whole-pixel lanes (`GlyphFieldBounds`), and
the receptors sit 64 dp from the bottom instead of 96. Gameplay and Training
Ground both lay out through `glyphFieldColumn`. The touch zones follow the
drawn lanes (`glyphLaneSpans`), and the screen either side belongs to the
outer lanes, so a thumb at the edge still presses Left or Right; the hitbox
setting makes gutters between lanes, never at the screen's edge. Scroll speed
already measures the field's height, so a note's time on screen does not
change with the width. Previews keep their own layout.

**Auto play is said, and never kept.** Player options › Judge › Auto play
lets `GlyphAutoplay`, the previews' own hands, play the run: touches are
ignored, the HUD carries an AUTO tag beside the scroll mode, and the results
say the run is not saved, because nothing is (no score, history, ghost or
leaderboard). It is off in a multiplayer room, where it would post a perfect
score to everyone, and it is never saved between sessions, so it cannot stay
on unnoticed. When the engine is set up again (a run's start, a training loop
armed) auto play joins it where it is (`GlyphAutoplay.syncTo`), never resets
it, which would widen a loop's window to the whole song.

**Your pack and imported packs never share a folder.** Packs › Your pack
refuses a folder an imported pack is linked from, and linking refuses Your
pack's folder, each with a toast and the Packs message; a setup from before
says so in `error` in the Your pack card (`GlyphPacksUi.folderShared`) until
the folder is changed. Shared, "Stop saving" gave back the folder's grant
and the imported packs lost their music and pictures; `OwnPackStore.forget`
also keeps reading a folder a pack still uses.

**Racing your best is the room's board, with two cards.** Player options ›
Judge › Race your best (on by default, kept between sessions) puts the
multiplayer board (`RoomLeaderboard`) on a solo run: you, and this chart's
best full run of the difficulty as it stood at this point of the song. That
run's ghost is replayed through the same `GlyphScore` a run is scored by
(`GlyphGhostRace`), so the two count alike, and it ends on the score its
results showed. Only a scored run of the whole song races: never in a room,
Training Ground, auto play or an editor test. The store keeps the ghost of
each difficulty's best as well as the latest (`withOneGhost`).

**Tap to sync is heard, never seen.** The pad in Settings › Sync does not
flash, pulse or count with the click track: a player who follows a flash
measures the screen, and the offset it sets is for the sound. The track plays
through the game's own transport and each tap goes through `touchNanos` and
`positionAt`, as a lane press does, so the reading is exactly what a run would
judge — never a separate timer. At 140 BPM a beat (428 ms) is shorter than
Bluetooth's lateness can be, so a tap is never matched to its nearest click.
Every tap counts from the first, and the beat's phase is read from all of
them together; the first tap only says which click they answer (a reaction to
the first click, up to 450 ms after it, or a tap in time on a later one), and
the reading leaves it out (`GlyphTapSync`), up to 500 ms. Anchoring everything
on the first tap is what this prevents: a first tap is a reaction, and one a
normal 260 ms late threw the second tap away, so the count stood still for the
first few taps, and could read a whole click off. "Could be one click off" is
said only when the taps fit two clicks.

**The offset is the output's, and the whole app's.** Trypt Mania's audio
offset is the Bluetooth sync of the output playing now (`OutputSync`, kept per
device by `OutputId`, a device's own before its slot's, on this phone only).
The Sync tab says which device it saves for; Settings › Audio › Bluetooth sync
shows the same value with a 5 ms nudge and Measure, which opens this tab and
leaves the mode when it closes. The lyrics (`LyricClock`), every visual link
driver and the visualizer's bus wait the same amount (`LocalOutputSyncMs`,
`OutputSyncRepository.delayMs`): one number per device, never three that
drift apart. The old lyrics and visualizer sliders are a line pointing here.
Both nudges, the Sync tab's `GlyphStepper` and the Bluetooth sync row's,
keep stepping while held (`Modifier.holdToRepeat`: after 400 ms, faster as
the hold goes on, cancelled by sliding away), since an offset of a few
hundred milliseconds at 5 ms a tap was thirty-odd taps. A short press is
still one tap with its own feedback, and a hold that stepped does not add
the click under it on release.

**Charting is a line, and a batch is asked before it starts.** Generate puts
the song in `ChartQueue` and never cancels the one being charted; while a song
is in the line its button says Queued or Charting… and cannot be pressed
twice. A folder heading centred on the wheel shows one pill, "Chart N songs",
in the selection's place, and the ⋮ menu has "Chart every song without one".
Both open `GlyphBatchDialog` first: how much music, and each mode's time and
cost, Fast (GPU) and Slow (CPU), from what the servers have shown
(`ChartPace`) — asking a sleeping GPU would wake it and bill its idle minutes.
The wheel keeps the pill's room while any folder has a song to chart, not only
while a heading is centred, so it does not rise and fall as it turns. The
generation panel counts a batch ("3 of 12 charted") with the song in flight
under it, and its button cancels all.

**Every song menu offers Play in Trypt Mania.** `TrackContextMenu`, wherever
it is opened, has the item with Trypt Mania's mark: the noteskin's own arrow,
hollow, turned to point up and right (`TryptManiaArrow`), one colour so it
takes the menu's tint. The action comes from the app's root
(`LocalPlayInTryptMania`) and is read where the menu is asked for, not inside
the overlay, whose host may sit outside what the root provides. Trypt Mania
takes the request when it is up, finds the song by its file, its download or
its name, centres and chooses it, and makes its chart when it has none; a song
not on the phone, or not an MP3 or FLAC in the library, says so.

**Back in a run pauses it; Back from the pause leaves.** The pause panel is
where "Quit to songs" is, so Back walks the same two steps. Quitting on the
first Back threw a run away to a stray edge swipe. On the home screen Back
closes the search, then an open folder, before it leaves the mode.

**Multiplayer is a room, and the room is where a song is picked and where
it ends.** `GlyphMultiplayerScreen` is built as the Packs page: a top bar
with Back, glass panels down a scrolling column, the tab bar kept. Before a
room it is the open rooms, a code to join by and a room to make; in one it
is the code (large, monospaced: it is read out and typed), the chart the
host picked, every player with whether they have the song and are ready,
Ready, the host's Start, Leave, and a line of chat.

* Players are accounts. Signed out, the page is one panel saying so with
  Sign in, which goes to the app's account page (`onSignIn` from the nav
  host); there is no guest play, and the name other players see is the
  account's. The server checks the token; a refused hello is shown once
  and not retried.
* The host picks from the song list in `GlyphSongListMode.ROOM`: the same
  wheel, titled for the room, with the difficulty chips and one pill, Pick
  for the room; no Train, no mods. The chart's text travels with the pick,
  so every phone plays the host's notes and needs only the song: the same
  chart by hash, else a song of that title and artist (or title) within two
  seconds of its length. Each phone tells the room, and the lobby shows who
  has it; Ready is enabled only with the song. Back from that list returns
  to the room, not the menu.
* A song can be passed round the room (`RoomSongShare`), on a rooms server
  that can: its welcome hands the phone a key, and without one nothing of
  this shows. While someone is without the song the host has Share the song
  with the room, which uploads its file as it is (`RoomClient.shareSong`);
  a file bigger than the server takes (its info's `maxSongBytes`, 99 MB)
  goes up as an Opus copy at 320 kbps (`ShareSize`, `ShareShrinker`, the
  owner's rule), its making shown as Making the song smaller to share with
  its own percentage before the upload's; with no Opus encoder (before
  Android 10), or a copy still too big, the file goes up as it is and the
  server's refusal shows, as before. Once it is up, a player without it has Get the song with its size, which
  fetches it (`fetchSong`) into the cache, plays from that file and readies
  them in one tap (`haveAndReady`, in that order on the socket, since the
  server refuses a ready without the song). Until the host shares, they are
  told to ask. Progress shows as a bar with its percentage, a failure as the
  server's own reason. A fetched song is the room's, not the library's: it
  is kept only while the room is on its chart and cleared on leaving, and
  its runs, like any of a chart this phone does not have, never count
  against local scores. Nothing of it while a song plays.
* The server names the moment; READY, GO! counts down to it, however long
  that is. A room's song waits for nobody: the pause panel opens over the
  running song, for Quit (to the room, as it says), and offers no Restart.
  An empty bar is a fail in the ranking, never a stop.
* A room's run has a live board down the left, as osu! has it
  (`RoomLeaderboard`, `roomBoardRows`): a card per player with place, name,
  score and combo, best first, a failed run under every live one, a tie kept
  in the room's order so cards do not swap back and forth. This phone's card
  is lit and outlined; past the cards shown (five upright, where the lanes
  take the whole width, eight in landscape) it is pinned last with its real
  place. Centred on the left edge, where arrows are in flight, never at the
  receptors. When a place changes the cards slide to their new order and the
  one that climbed glows green with a rising mark; the slide and the glow
  are a layer's translation and a drawn fill, so the board recomposes only
  as scores arrive (four times a second), each score rolling up in its own
  scope. Reduced motion: the cards jump, nothing glows or rolls.
* The results page of a room's run has the room's panel (the ranking once
  everyone has finished, the scores as they stand until then) and one way
  on, Back to room. A run of a chart this phone does not have is sent to
  the room and not saved against the local scores.
* Back in a room leaves it; Back from the rooms screen closes the socket,
  and with it any room this phone was in, as the server forgets a dropped
  phone's seat. **A listening party is the exception** (below): its socket is
  its own (`PartyClient`, never `RoomClient`), Back from the party screen
  leaves the party on, and only Leave the party ends it.

**The notes move by the same distance every frame.** Three things keep it so,
and each one alone brings back a field that moves in bursts:
* *The clock never steps.* `GlyphClock.syncSmooth` follows the player's
  readings by running up to a tenth faster or slower. It used to ignore a
  difference until it passed 12 ms and then take it at once, a jump of a frame
  or two, forward or back; on readings as uneven as a sleeping player's that
  was about once a second. Only a tenth of a second or more (a seek, a stall)
  snaps. Told to play, or after a seek, it stands still until the sound is
  heard to move (`startWithSound`), where it ran ahead and was pulled back.
* *A frame is drawn at its own time.* `GlyphPlayfield` asks `positionProvider`
  where the song is at the frame's timestamp, never "now": now is whenever the
  drawing got its turn, milliseconds earlier or later each frame.
* *The game's players never sleep* (`experimentalSetDynamicSchedulingEnabled(false)`,
  see `docs/agents/playback.md`).
`GlyphClockTest` holds them. Between notes a run's state is published only when
something on the HUD changed, or a fifth of a second of progress: each publish
recomposes the HUD in the middle of the field's frames.

**A paused run's field stops drawing once it is still.**
`GlyphPlayfield(running = …)`: paused, its frame clock runs until the last
flash and combo burst have faded in real time, and starts again on Resume. A
room's run passes true under its pause panel; previews always run. The life
bar throbs and shimmers only in danger or full; the song card's beat light runs
only while a preview plays. Before, a paused game redrew every frame, the CRT
pass included, over a picture nobody could see. The dancer holds whenever
the run is paused, a room's pause panel included, as it always has: paused,
`GlyphDancer` reads no beat each frame and `GlyphCharacterRenderer` sleeps
on the paused state until Resume, and a new picture only redraws its
canvas, never recomposes it.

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
  timeline (a Slider with the elapsed and total time, moving in step, a drag
  seeks that device), its Previous, Play/Pause and Next, and Play here, and
  under them that device's volume (below); then the devices, this phone
  first, each a list row (`MonoDimens.listRowHeight`) with "Play here" or
  "Play there" when the music can move to it.
* **The volume slider is the other device's, and is there only when that
  device says its volume** (`ConnectNow.volume`, 0 to 1) and is online. An
  app before 1.9.60, a browser before the same change, and a phone whose
  volume is fixed say none: no slider, never a dead one. Every step of a
  drag is sent (`ConnectController.remoteVolume` keeps to ten a second, the
  room's limit, and always sends the last), so the volume moves with the
  finger; let go, the thumb stays for a moment and then shows that device's
  own word, because a phone's volume has steps. **The phone's volume keys
  stay the phone's own** (the owner's choice): they never steer another
  device. What this phone says and sets as its own volume is `DeviceVolume`:
  the exclusive USB DAC's level while the DAC carries the song (Android's
  volume steers nothing heard then), else Android's media volume; another
  device's command sets it with no system panel popping up.
* Its text and icons are the glass's ink (Text on glass): the playing device
  is said in words ("Playing"), never by an accent colour.
* **The player follows another device, as Spotify's does: the full player
  and the mini player alike, by one rule.** While this phone plays nothing
  (or is paused) and another of the listener's devices plays, the player is
  that song's: its cover, title, lyrics (in step, word by word), like,
  timeline and length, and Play/Pause, the skips, the cover's swipe and the
  scrubber steer that device. It keeps following when that device is paused,
  and lets go when this phone plays or that device goes; a device found
  paused is not followed. The rule is `ConnectProtocol.follows`, kept by
  `ConnectController.followed`; `PlayerViewModel.followed` is the one switch
  both players read, and while it is set `currentTrack`, `isPlaying`,
  `positionMs` and `durationMs` are that device's (playing itself reads
  `queueManager.currentTrack`, never these). Until 1.9.60 only the mini
  player followed, by a rule of its own, and the full player kept showing
  the phone's own paused song with the Connect panel opened over it
  (reported with a screenshot: paused at 0:03 behind a panel at 1:57).
  - The position is worked out, nothing is sent to keep it moving: from that
    device's last word and the server's clock, as often as the phone's own
    is read, and only while a screen is up.
  - In the full player the place in the queue ("3 / 12") reads "Playing on
    …": that song is not in this phone's queue. No neighbour covers ride in
    on a swipe, for the same reason; the swipe still skips there. The mini
    player says it on its artist line, "Artist · Playing on …"
    (`shownPlayingOn`).
  - A tap on a song of the phone's own shows that song at once
    (`showOwnWhileStarting`), not the other device's until the audio starts.
  - A seek is shown where it was let go until that device answers, three
    seconds at most.
  - A file that lives on that device (`src` "local") is shown and steered,
    and found lyrics by its name; it cannot be liked from here (a toast
    says to like it there), since its number on this phone is made up.
  - Never open the Connect panel by itself over the player again: the
    player is that song's player now.
  - **Screens that work on the phone's own audio never follow.** The lyrics
    editor times the phone's own song (`LyricsEditorViewModel.track` is
    `queueManager.currentTrack`) against the phone's own player, and the
    Discover deck seeks its own preview: both read
    `PlayerViewModel.ownCurrentTrack`, `ownIsPlaying`, `ownPositionMs` and
    `ownDurationMs` and call `togglePlayPauseHere` and `seekHere`. Handed the
    followed song's position they would stamp lines of one song with the
    clock of another, and their seeks would move the other device. Edit
    lyrics is left out of the player's ⋮ while a song is followed, for the
    same reason. A new screen that stamps, records or seeks by the player's
    position asks which of the two it means.
  - A paused phone never says its state while another device plays
    (`ConnectController.send`): the room refuses it, and noting it here
    would make the phone forget what it follows.
* What it says once ("Now playing on …", "Playing here, from …", "… started
  playing, so this phone paused") is a toast, and only while the app is on
  screen.

### Listening party

**A listening party is the song first** (direction A, the owner's pick from
the demos; `docs/plans/listening-parties.md`). `PartyScreen` is a pushed
screen, reached from the Account page's "Listening party" row (its mark is
`ListeningPartyIcon`, two listeners and a note) and kept with the tab bar
and the mini player like any pushed screen. At a party it is, top to
bottom: a top bar with Back, the party's name, "Hosted by … · code …" and
Invite; the listeners' avatars, "N listening · N on the web" and the dot
that says how this phone is doing (In sync, Catching up, Paused by the host,
…); the cover large, the title, the artist and who added it, the progress
(a Slider for the host, who seeks for everyone; a bar for the rest); the
host's Play/Pause for everyone and Skip, everyone else's Vote skip with the
count; Up next with who added each song and Shared, Uploading N% or (this
phone's own, too big to go up as it is) Making it smaller N%, and
Add song; the switches for this phone (Share songs, and which goings-on are
notified); Leave the party, and for the host End the party for everyone.
The chat is a panel of the page right under Up next: every line, newest at
the bottom, and the field to say something.

* Colours, type and glass are the listener's own. The demos' purple and
  their Orbitron were placeholders; the website (demo D, served by the rooms
  server) keeps its own look, and the app's screen never copies it.
* The chat is part of the page, a Material 3 panel under Up next like the
  other panels (the owner's call, replacing a glass sheet floating at the
  bottom, which covered Up next and the switches). Never a sheet over the
  page, glass or `ModalBottomSheet`. A long chat scrolls inside its panel
  (at most 280 dp tall), held at the newest line. The pills on the page
  frost the page's ground, a source of their own, never the page they are on.
* Up next's rows are list rows: Material 3, `MonoDimens.listRowHeight`. The
  Add song page is `SearchOverlay` + `GlassSearchBar` over its results, as
  every search bar is: songs on this phone first, then the catalogue.
* Back from the party screen leaves the party playing, in the background
  too; the notification and the lock screen are the player's own, because
  the party plays through it (`PartyController`, a MediaController and
  QueueManager). The host's pause from the notification pauses the party;
  anyone else's pauses only their phone, and the screen offers Back to the
  party. A song played from elsewhere in the app leaves the party playing
  without this phone, said the same way.
* "Add to party" is in every song menu while a party is on, given at the
  root (`LocalAddToParty`) as "Play in Trypt Mania" is, and absent otherwise.
* The host's options live where the people are: a tap on the listeners
  opens Who's listening, and there the host taps someone else's name for
  Make host and Take out of the party, in place under the name. A website
  guest gets no Make host (a guest has no controls, and the server refuses
  it). End the party for everyone is asked twice, in place: the first tap
  only opens a panel saying what it does, with End it and Cancel. Neither is
  a dialog (a dialog is another window and opaque; see Glass), and ending a
  party is never one tap.
* An invite link (`https://tryptify.com/party/<code>`, a translated page's
  `/de/party/<code>`, or an older app's link on the rooms server) opens the
  party screen, which joins the code at once when this phone is at no party.
  At another party it asks first, in place at the top of the room ("You're
  invited to party …", Join and Not now), never a dialog and never by
  leaving on its own. Signed out, the code waits in the Join field. Only the
  code is taken from a link, and an `/api/party/…` address is never one.
* A shared link from TrypT-hifi's share button
  (`https://tryptify.com/listen/<source>/album/<album>[/track/<track>]`, on
  tryptify.com or www.tryptify.com only) plays at once, with no screen of its
  own and no question, from whichever service this phone has
  (SharedLinkResolver): the album from the catalog named in the link (an id
  is never tried in another catalog, ids overlap); else the same recording on
  Qobuz by the link's ISRC; else the song, or album, by title, artist and
  length on TIDAL, Qobuz and Deezer, matched as a listening
  party matches a song. The song plays as tapping it on that album's page
  does, so playback carries on through the album; an album link starts at its
  first song. Song radio stops first, as for an opened file. Once only:
  rotated or reopened from Recents, it does not play again. When no service
  here has it, a toast says so and names the catalog it came from; nothing
  else changes.
* Share link makes the same link here: in a song's menu (beside Share file,
  wherever Share file is), in the player's menu (beside Send file) and as a
  button in an album page's row (beside Download). It names the song's own
  catalog and album there, and is signed by a TrypT-hifi this phone has added
  (the one serving that catalog first) when one answers, so its page shows
  the cover and Discord plays a preview; else it is made here, unsigned, and
  still plays. It goes out through Android's share sheet as text. A local
  file, a music server's song, a collection or a radio station has no catalog
  to link to: a toast says so and points to Share file.
* The host's speed is the party's, and at a party it is always vinyl style:
  the pitch rides the speed, whatever the keep-pitch switch says (the
  owner's call: "like vinyl"). The host changes it with the app's own speed
  control, and every phone and the website play at it. No setting is
  written: `SpeedOverride` stands in for the speed and the switch on every
  phone at a party, the host's too, and they are back the moment the party
  is over. Off 1×, the progress row says the speed between the times
  ("1.25× · vinyl").
* Many songs go in at once, while a party is on: the party's glyph in every
  multi-select bar, and Add all to party in a playlist's and an album's
  action row (`LocalPartyAdder`, null without a party, like
  `LocalAddToParty`). They join the queue in the order given
  (`PartyController.addAll`), one after another, never racing each other.
* Anyone at the party with the app shares their own songs that are files on
  their phone (Share songs, on by default): one upload at a time, in queue
  order, tried three times. A file bigger than the server takes, or than
  what is left of the party's room, goes up as an Opus copy at 320 kbps,
  made once before the tries and deleted after; where none can be made, or
  it is still too big, it goes up as it is and the server refuses it (not
  shared), as before. A song that came from search says which
  catalogue song it is (`PartyMatch.catalogId(source)`) and carries its
  cover, so other phones and the website find that very recording. Away
  longer than the seat is kept, a phone joins its party again by its code;
  it never lands at another party.
* While a party is on, the phone stays at it in the background, playing or
  not: `PartyService` is a foreground service with its own quiet ongoing
  notification ("Listening party connection" channel), started when the
  party begins and stopped when it ends. Only the listener's own press is the
  party's pause; the player stopping for a call, headphones or the app being
  closed never pauses the party.
* Website guests can add songs from the catalogue (the rooms server's
  `TRYPT_HIFI_URL`); a song a guest added says so like any other, with
  "added by" the guest's name.
* The server's own chat lines (joined, left, added, skipped, now the host) arrive as kinds
  and names and are said in the listener's language; only what people type
  is shown as typed.

### Spotify library

Settings › Connections groups Spotify setup, read-only sign-in, sync and file
import together. File import is also available from the playlist creation
dialog. Preview the selected ZIP, CSV or JSON before storing anything. An
identical export is a no-op. Disconnect keeps the library. Removing synced
data is a separate confirmation. Greyed tracks have no confirmed match.

What the sync brought in is at the end of Home (`SpotifyLibrarySection`), as
shelves of covers, each under its name and how many it holds. **Everything on
it opens.** Until 2026-12-29 it was bare lines of text, with no picture, that
did nothing when tapped ("wtf is this", the owner). A playlist opens the one
the sync filled here, and is greyed when there is none (Spotify gave only its
name, or the listener deleted ours). An artist opens by name. An album and a
song are looked for by title and artist when tapped, with a wheel on the cover
meanwhile, because Spotify's ids mean nothing to a catalogue: the same strict
match as the sync's, and a line saying so when nothing is clearly the same,
never a guess.

### Discord presence

Presence uses the Social SDK and the signed-in Discord app on this phone.
Settings › Connections › Discord is available in builds with the private
Android AAR. Show the presence switch, public Application ID and animated
badge. The ID starts with Tryptify's built-in value. Clearing an override
restores that value. Never request a user token or a channel for uploads.
A change to these settings refreshes the current song and play position
immediately. If the window opens after playback starts, retry the card then.

The activity is named "Tryptify" in the bridge (`SetName`): the SDK fills the
name from "the current game", a phone has none, and the first card on a phone
read "Listening to Game" (2026-12-09). The SDK says it overwrites the name;
whether naming it holds on a phone is to be seen. Discord does not show a
card's buttons to the person whose card it is (reported by many presence
tools, not confirmed here): check the button from another account.

The card's one button is "Play on Tryptify", to the song's tryptify.com/listen
link (`ShareLinks.linkFor`, the link a share sends, made with no network call
on every song): it opens the song in the app where it is installed (the link
is a verified App Link) and on the website otherwise. A song with no link (a
file of the listener's own, a music server's song, radio) has "Get Tryptify"
to tryptify.com instead. Discord refuses a button address over 512 characters
and the whole presence with it, so a longer link loses its query, which only
carries the title and artist (`DiscordSocial.buttonUrlOf`).

There the SDK takes pictures as plain https addresses: the cover and the badge
go as they are (`DiscordSocial.activityFor`, `DiscordSocialTest`). A song whose
cover is only on the phone (a file of the listener's own, a music server's
song, one with no cover) gets the same song's cover from online, looked up as
"Find album art" looks one up and held to the same match
(`AlbumArtFinder.publicCoverUrl`, `ArtMatch`): TIDAL, then Qobuz, then Deezer,
the same title and artist within 5 s of the length. No sure match, no cover:
never a guess. It is neither downloaded nor kept, and the file is not touched;
each song is looked up once a session, and a card waits at most 5 s for it
(`PublicCovers`, `PublicCoversTest`). The phone's own picture is never
uploaded. The SDK accepts a public URL. Connection errors appear below
the switches.

### Frame rate limit and FPS counter

**The limit is a slower frame clock, and the listener's own refresh-rate
vote.** Settings ›
System › Performance › Frame rate limit (Max, 30, 45, 60, 90, 120; per device,
not synced) puts the activity's whole composition on `CappedFrameClock`, the
display's clock with `FramePacer` keeping only the frames due: every
recomposition, animation and `withFrameNanos` loop, Trypt Mania's playfield
included, moves on at most that many frames a second, and with nothing changed
nothing is redrawn. The clock alone was not enough on an LTPO phone (seen on
device): the system and Compose's own votes held the panel at 120 Hz and the
window drew on every refresh, 120 fps at "30". So a limit below Max also sets
the window's `preferredRefreshRate` to the slowest of the display's rates at the
current resolution that holds it (`FrameRateLimit.applyTo`, `refreshRateFor`):
the rate alone, never a mode id or a resolution. At Max the window holds no
refresh-rate or resolution vote, as before (MainActivity says why). A due
frame runs inside the display's own frame callback, so what it changes is drawn
on that frame. Each kept frame books the next one interval on, so a limit the
panel does not divide (90 on 120 Hz) averages out to it, and a stall starts
afresh rather than catching up. Touch input still arrives every vsync.

**Every redraw is held to the limit at the root, whoever asks for it.** The
clock and the refresh-rate vote were still not enough on device: things that
ask for a frame outside the clock (a value read while drawing and written from
an audio tap or the player, a TextureView's new frame, a library's own layer)
kept the window drawing on every refresh. The activity's root view is a
`FrameLimitedLayout`: a child's request to be drawn again reaches the window
through it, and one that comes before the next frame the limit allows
(`FramePacer`, the clock's own pacing) is held and passed on in that frame's
animation pass, so it is drawn there with everything asked for meanwhile. At
Max it passes everything at once, and so it does while the ambient visualizer
draws ("The visualizer draws at the screen's rate"). A plain FrameLayout there brings the
120 fps at "30" back.

**Nothing that keeps time counts frames.** Every animation measures the time
between its frames, so a slower clock moves things further a frame at the same
speed. The kick pulse was the one that counted frames, its decay and cooldown
tuned per 60 fps frame; it now raises each rate to the frames of 60 fps a frame
stood for (`KickPulse`). Trypt Mania's judgement never follows the frame clock:
the audio clock, the 8 ms tick and the touch timestamps place every note, so a
limit costs the playfield frames of animation and never a judgement.

**The FPS counter counts what reached the screen.** `FpsCounter` counts the
window's frame metrics each second, in brackets the frames the app's clock
moved its animations on (`FrameRateLimit.composedFrames`), beside the display's
refresh rate and the limit: a window drawing more than the bracket is drawing
for something outside the clock. An app at rest reads near 0 (its own update is one frame a second). It
is drawn over the CRT's layer, not in it, and takes no touches. The
visualizer's surface is not the window's and keeps its own counter (Settings ›
Visualizer › Show FPS).

### Send logs

**Send logs is the last row of Settings › System, and the row sends nothing.**
It is the one row on that page that takes anything off the phone, so it sits
under everything else in Diagnostics (`SendLogsRow`). Tapping it opens an
opaque `AlertDialog` (a dialog is opaque; see Glass) that says what is sent
(`settings_send_logs_warning`: the log, the account, the phone, the versions,
how the app last closed, what is taken out, what may still be in it, how long
it is kept and who reads it) over an optional note. Only its Send button
sends. Do not send from the row, do not add a "don't ask again", and do not
shorten the warning to fit: it scrolls.

Signed out, the row says so in a toast and opens nothing. While a log is being
sent the row's second line says so and the row takes no tap; each outcome is a
toast, said once, and the note is kept until a send succeeds, so one that
failed is not written twice.

### First-run setup

Setup (`ui/onboarding/OnboardingScreen.kt`) keeps the app's own look, the
first setup's evolved: progress dots, the step sliding in, a heading and a
line under it, the rows as `materialSurface` tiles like every list row, and
one pill button pinned at the bottom with Back under it. A redesign as a
player screen (a cover per step, a glass sheet, a step tab bar) was built
and the owner turned it down as too far from Tryptify's design: do not bring
it back. There is no welcome screen: it opens on Permissions, and the copy
is plain and formal (the owner asked for both).

- **Every step is optional.** Folders no longer blocks Continue: with no
  folder the first scan covers the whole device, which the Folders hint and
  the Ready summary both say. "Skip setup" still finishes at once, and
  `completeOnboarding` still runs `ScanWorker.enqueue` either way.
- **Sources save nothing by themselves.** Switching on Music server,
  Tryptify Cloud or TrypT HiFi sends the listener to Settings › Connections
  when setup ends (`landingRoute`, by `settingsTabIndex("Connections")`,
  never a literal index), where each one is set up. Nothing on lands on the
  library.
- **Notifications are asked here** (Android 13+), so MainActivity's prompt
  after setup finds them granted and stays quiet. A permission denied for
  good turns its button into "Settings", which opens the app's page.
- The step does not slide under "Disable animations".
- The old Downloads and Audio output steps are gone; both live in Settings.

### About: the support section

`SupportSection` in `ui/settings/SettingsScreen.kt`: Ko-fi and Patreon side
by side, outlined and equal (neither is recommended), and nothing else.
A **Join the Discord** button sat under them from 2026-11-13 and was taken
out on 2026-12-02, before it shipped (the owner: "Remove discord button from
about"), with its invite, string and logo. Do not put a Discord link back on
this page without being asked.

### The mixer's Binaural Room is the renderer's room

The FX chain's **Binaural Room** (`SnapinType.BINAURAL_ROOM`, in Space) is
not a second room. `snapins/binaural_room.h` runs the spatial renderer's own
`VirtualRoom`, laid out with the same 28 speakers, and plays a stereo pair
from two of them: at 30 degrees, at 48 kHz, its output is the renderer's for
a stereo bed sample for sample (`binaural_room_test`). Change the room and
both change; never copy its filters, its reflections or its speaker table
into the mixer.

- **Knobs.** Room and Binaural are the room's own two settings
  (`set_params`); Angle is where the pair stands, shared between two of the
  ear-level ring's speakers at equal power (`pairOnRing`), so a turn moves
  the sound and builds no filter; Output is a gain after it. The room takes
  3 dB off (`kTrim`) and Output is 0 dB as shipped: the same level as the
  renderer.
- **Its picture is `AtmosRoom3d`**, the room this section's rules describe,
  drawn by `BinauralRoomVisual` in place of a graph: the built-in room's
  shape, the renderer's layout (`AtmosNative.nativeRoomLayout`), and lit
  speakers that are the ones the pair stands at
  (`BinauralRoomNative.ring`, asked of the effect's own code, with
  `FxVisualMath.roomPair` mirroring its sharing, both held to the same
  numbers). The room drawn is the room heard here too: bypassed, nothing
  plays in it. It has no handles (`FxHandlesTest` says why); a drag turns it.
- **The rate.** The room is 48 kHz. It runs at the stream's rate from 38.4 to
  50 kHz with the ear filters squeezed to suit (`EarTune::size`), at a half
  or a quarter of it above that, and where neither lands in that band (8 kHz,
  384 kHz) the effect passes the signal through untouched.
- **Its delay is counted.** It answers 7 samples late at 44.1 and 48 kHz and
  up to 327 at 176.4 kHz (`ownLatency`, added to `SnapinProcessor::latency`),
  so the engine holds the dry signal and the other buses back by it, and
  bypassed it is the song that much later and nothing else.
- **On the master of a wide stream it is one room, not one a channel pair.**
  A stream wider than stereo runs as lanes, a channel group each, and every
  lane has its own copy of the master's chain (`MultiLaneEngine`). So this
  effect there was seven rooms for a 9.1.6 upmix, every pair stood at the
  front at 30 degrees, the centre and the LFE through dry, and the fold added
  them: the same ear filters and reflections seven times over, which the
  owner heard as "phasey" (2026-11-20). Now the front lane's room is handed
  every other lane's master signal (`setBed`, `RoomBedChannel`) and plays
  each from its own speaker, as the renderer plays a bed
  (`BinauralRoomProcessor::roleSpeakers`: the rears at 135, the wides at 60,
  the sides at 90, a 5.1 bed's surrounds at 110, the tops on the upper ring,
  the centre and the LFE at theirs). Angle still places the front pair. The
  other lanes' rooms play nothing, so what leaves the mixer is the binaural
  pair on the front two channels and silence on the rest.
  - Which speaker a channel is comes from Kotlin (`ChannelLayout.roles`,
    numbers shared with `RoomRole`). A count with no layout (9, 11, 13 to 15)
    names none and keeps a room a lane, as before.
  - **The fold after the mixer must only add that pair up.**
    `DownmixProcessor.mixerRenderedRoom` (`MixBusProcessor.roomTookBed`)
    turns the spatial map and the crossfeed off for those blocks: either
    would filter a finished binaural pair for the ears again. A new stage
    after the mixer that places or widens channels asks the same.
  - It is one room in the block a control change is fanning out in, too
    (`MultiLaneEngine::stepLanes`, unlinked): a room a lane for one block on
    every turn of a knob would click.
  - It never oversamples (`SnapinProcessor::oversamples`): the bed arrives
    at the stream's rate, and 2x of a linear effect that picks its own rate
    inside bought nothing.
  - The picture lights the whole bed's speakers there
    (`LocalRoomBedChannels`, `BinauralRoomNative.roleSpeakers`), all at the
    master's level: there is one reading at that slot, not one a channel.
  - With "One bus" routing it is the same room: the lanes still exist.
  `binaural_room_test` holds where each channel stands, the room against the
  renderer's sample for sample, every rate, the silent lanes, the mix knob,
  bypass and the block with a change in flight.
- **My room: a size and a damping** (the owner asked, 2026-11-21). The knob
  My room (a switch, off as shipped) plays a box of the Width, Depth and
  Height set, with walls that take up the Damping set, in place of the
  built-in room: the renderer page's My room, by the same code
  (`box_room.h`, the room's own convolver), with its limits and its room to
  start from (`CustomRoom`). Room is then that room's level.
  - **A room is never worked out where a knob is set.** `setParameter` runs
    under the engine's lock with the music waiting, and a large bare room
    takes about a second on a phone. One thread for every instance
    (`binaural_room_detail::Builder`) works it out and hands it over; until
    then the room before is heard. It follows only the latest setting, keeps
    the last three rooms (a wide stream's lanes all ask for the same one),
    and an effect deleted or re-prepared meanwhile is let go of
    (`Target::install`). Never call `set_room_response` or `box_response`
    from `setParameter`, `prepare` or `process`.
  - The response is 48 kHz and the convolver plays it a sample a sample at
    the room's rate, so it is resampled to last as long at 44.1 kHz.
  - The picture is that room: its shape (`RoomShape.of`) and its decay
    (`FxVisualMath.roomDecaySeconds`, Eyring as `box_decay_seconds`). It has
    no rounded corners and no saved rooms here; six of the ten presets
    (Control Room, Living Room, Cinema, Club, Concert Hall, Deep Stage) are
    rooms.
  - Width, Depth, Height and Damping can be linked to the music like any
    knob; a link moves the room about once a second at best, which is the
    builder's pace, not a fault.
- **What it does not have yet:** the listener's own HRTF and a measured
  room. Both reach the renderer as a prepared table, and the mixer has no
  way to be handed one.

None of it had been heard on a phone when it was written.

### The Crossfeed page: Off, Crossfeed or Room

The Crossfeed page (Crossfeed held in the player's Audio tools, or found by
Settings search) is one choice of three, `Off`, `Crossfeed` and `Room` (the owner's ask of
2026-11-25: "the crossfeed toggle to now be a crossfeed/room toggle", one
three-way choice rather than a switch and a choice).

- **Room is the mixer's Binaural Room, not a copy of it.** The page's room is
  `dsp/headphone_room.h`: a `BinauralRoomProcessor` of its own, run where
  crossfeed runs (`CrossfeedEffect.processArrays`, after the mixer and on a
  surround song's fold), with the effect's nine settings in its units and
  limits. The mixer keeps its effect; the two never share settings.
- **Never both.** Crossfeed's gain is 0 while Room plays and its delay line
  starts empty when it comes back; the room starts from silence each time it
  is chosen again. A song the Atmos renderer plays binaurally gets neither,
  as crossfeed never did (`DownmixProcessor`).
- **The player's quick toggle turns on the mode last chosen.** `enabled`
  is Off; `mode` is kept while it is off.
- **Its HRTF is its own**, inside the Room: Built-in (the KU100) or any
  `.sofa` in `files/hrtf`, the same files the Atmos page keeps. Picking one
  here never changes the Atmos page's, and the database opened from here
  (`Screen.RoomHrtfDatabase`) gives what it downloads to the Room only. A
  file is read off every audio thread (`CrossfeedKeeper`, `AtmosSofaStore`);
  one that is not a set leaves the built-in playing and the page says so.
- **The LFE is linear phase and complementary.** Bass below the crossover
  (40 to 200 Hz) is a symmetric FIR low-pass of the song, and the room gets
  the song delayed to match less that bass, so the two add back to the song
  whatever the crossover (`headphone_room_test`, to 6e-8). The bass is one
  channel to both ears at its own level, delayed by the room's latency. It
  adds about 21 ms at every rate; say so where it is switched on.
- **2D or 3D, for both modes**, kept with the rest (`view3d`). 3D is
  `AtmosRoom3d`, as the mixer's room card: the pair lit at the angle
  (`FxVisualMath.roomPair` on `BinauralRoomNative.ring`), the LFE's speaker
  lit while the LFE is on, My room at its size. The page has no meter, so a
  playing speaker is drawn at one level. Crossfeed's 3D is the pair at half
  its total angle in the built-in room's space with no room in it; its 2D is
  the old top-down stage. The fixed networks (BS2B, Chu Moy, Jan Meier) have
  no angle and no picture.
- **Kept on the phone** (`crossfeed_json`, not synced: the HRTF is a file
  here). Until 1.9.60 crossfeed was off again at every start of the app.
- **Its presets are the mixer effect's ten**, read from the same list
  (`FxPresets`, see "The Binaural Room's ten presets" below), so the two
  cannot drift. Here a preset sets the room's nine settings and leaves the
  LFE and the HRTF, which are the page's own (`RoomSettings.withRoom`,
  `CrossfeedRoomTest`). The chips wrap; the one that matches the room is lit.

### The Binaural Room's ten presets

Every other effect has five presets; the Binaural Room has ten (the owner's
ask of 2026-11-25: "10 presets from genuine configs and space enhancer, on
every binaural room in the app"), on its card in the mixer and on the
Crossfeed page's Room. Six real set-ups come first, then four that enlarge
the space, past the divider (`mastering` is that split here).

- **They were set by measuring the effect, and a test holds them.**
  `binaural_room_presets_test` plays each one through the effect
  (`binaural_room_presets.csv`, which `FxPresetsTest` holds to the Kotlin
  list). Change a preset and that table must be written again and the host
  tests run; do not tune one by ear alone.
- **Every pair stands on one of the room's speakers**: 15, 30, 60 or 90
  degrees. An angle between two is shared by an equal-power pan and the two
  add up at the ear: 22 degrees measured 2.8 LU louder than 30, with its
  own colour. The knob still goes anywhere; a preset does not.
- **They are level with each other**, within 0.35 LU of Studio Monitors on
  a song (EBU R128), so stepping through them compares rooms and not
  volume. The old Wide Stage was +1.5 dB and measured 2 LU louder than the
  rest, which reads as "better". **None raises the level**: the room has no
  limiter and its output already peaks above its input (about 2 dB on an
  unclipped full-scale signal, more on a hard-limited master).
- **A real room's Damping is set for what the effect plays**, T30 of the
  room's own response, not for the formula the picture uses
  (`roomDecaySeconds`, Eyring), which the image-source room outlasts by
  about a fifth: Control Room 0.25 s (EBU Tech 3276: 0.2 to 0.4 s), Living
  Room 0.45 s (typical, no standard), Cinema 0.45 s at 930 m³ (the Dolby
  and THX guideline), Club 0.64 s at 1440 m³ (rock and pop halls, 0.6 to
  1.2 s from 1000 m³), Concert Hall 2.0 s (Beranek, a full hall).
- **No named venue.** The rule for the renderer's room presets holds here:
  a real room's name needs numbers at least as good as Stereo Montréal's.
- The names are in strings.tsv (`room_preset_*`, `FxPreset.nameRes`): the
  Crossfeed page is translated, unlike the mixer's other preset names.

### The spatial renderer's room map

Settings › Audio › Atmos Renderer Configuration (`ui/settings/AtmosRendererScreen.kt`).

- **An Atmos stream is never called "6 ch".** Its decoder puts out the 5.1
  core alone, and "Live: 5.1 · 6 ch" read as "this is only 5.1" (the owner's
  report). While objects render, the line is `atmos_live_objects` (the
  object count on the core's layout) and the map draws every object as a
  dot at its room position (x across, y front to back), a height object in
  the tertiary tint and larger the higher it is, as bright as it is loud.
  The LFE has no dot. The speakers under them still show the decoded core.
- The same holds in the Audio pipeline sheet: Channels reads
  "6 (5.1 core) + 16 Atmos objects", and the Atmos row says objects only
  when `AtmosNative.nativeLastObjectCount` is above zero. The native
  pipeline answers 1 for its bed fallback too, and that alone used to be
  shown as "Objects rendered".
- **Binaural render reads on while it is automatic.** A profile nobody has
  set (`hrtfAuto`) is on with headphones and off on a speaker; the switch
  shows on with `atmos_binaural_auto` under it, and its settings (Room, the
  HRTF presets) are shown. The first tap of the switch ends the automatic
  setting (`setSpatial` clears `hrtfAuto`). Do not show it off with
  headphones in: it is rendering.
- There is one headphone render, the 15.1.12 room, and no switch for it:
  Room at 0% is the dry one.
- **No objects on the map is explained.** A multichannel stream with none
  rendering reads `atmos_live_not_rendering` (the Atmos stage is out of the
  chain: Binaural render is off for this output) or `atmos_live_no_objects`
  (it is in, and the stream carries none), never the bare "5.1 · 6 ch" line,
  which the owner took, rightly, for the app playing Atmos as 5.1.
- The pipeline sheet's Channels row splits the objects: "(9 parked as the
  bed, 6 moving, LFE)". A music stream sends its bed as objects that stay at
  speaker positions; counted as parked until one is seen to move.
- **Objects are on the map whether or not they are rendered.** With Binaural
  render off the Atmos stage watches the stream (`AtmosAudioProcessor.watch`,
  `nativeTrackObjects`) and the dots are still there, half bright (no audio,
  no level), under `atmos_live_watched`. Every object is drawn, a silent one
  dim: do not hide objects under a level again, the parked ones are the bed
  and where it stands is what the owner asked to see.
- The object meter runs only while the page is started
  (`acquireObjectMeter` beside the channel detector's `acquire`).
- **On headphones the map is the 15.1.12 room, in three dimensions**
  (`AtmosRoom3d`, `ui/settings/AtmosRoom3d.kt`). A flat map of the decoded
  5.1 core under the objects read as "only the core is playing" (the owner's
  report, with a picture of Dolby's renderer beside it). The room is the one
  the binaural render plays in: its 28 speakers where they stand
  (`AtmosNative.nativeRoomLayout`, never a second table in Kotlin), ear level
  in the accent, heights in the tertiary tint, each a ring that fills and
  glows as it is driven (`AtmosAudioProcessor.speakers`,
  `nativeRoomMeter`: the peak of that speaker's own feed while the room
  renders). The objects float at their x, y and height, numbered, with a
  line down to the floor. With the render off the speakers show where the
  watched objects would go (a value under zero, drawn part lit by
  `atmosSpeakerGlow`), and for a stream with no objects its own channels on
  the speakers a bed plays from (`roomLevelsFromChannels`). Do not go back
  to drawing the core's six speakers there.
- A sideways drag turns the room; up and down still scrolls the page
  (`detectHorizontalDragGestures`, not a free drag). It never turns by
  itself, so it needs no reduce-motion case.
- The LFE has no place in a mix: its speaker is drawn on the floor under the
  screen, and an LFE object gets no dot.
- **The built-in HRTF is the Neumann KU100 of SADIE II** (the owner asked
  for "the best of the best default", 2026-11-18, and chose it over the TH
  Köln KU100 and a newer KEMAR; `render/hrir_table.h`,
  `render/tools/bake_hrir.py`, `render/NOTICE.md`). Never bake a set with a
  threshold on its onset again: this one's filters ring before their peak,
  and that put the two ears 14 samples apart for a sound dead ahead. The
  bake keeps each magnitude as a minimum-phase filter, the time between the
  ears from their correlation, and makes the head the same on both sides
  (as measured it is 1.1 dB to the right dead ahead, and a leaning centre is
  what a listener hears first). When the table's grid changes,
  `AtmosSofaStore.FORMAT` and `SofaSet::kVersion` go up with it, or every
  set a listener has loaded is refused from the cache. The page says which
  set is built in (`atmos_using_the_built_in_set_pick_a_sofa`).
- **The Atmos render has no limiter** (the owner's decision, 2026-11-18;
  `render/virtual_room.h`). The headphone room's output is the mix 3 dB
  down (`kTrim`) and nothing holds its peaks: a mix too hot for that goes
  over full scale. Holding it is the listener's choice of tool, ReplayGain,
  the limiter in the audio tools or one in the mixer, and a second limiter
  ahead of those was one they could not switch off. Do not put one back.
  `virtual_room_test` holds that a loud render is the quiet one made louder,
  sample for sample. The stage's delay is 7 samples now, not 39.
- **The Atmos page is five headed sections, in this order** (the owner
  asked for it "more organized"; offered folding sections too, and chose
  headings with everything in view, as the rest of Settings is): Channel
  Map (the room, Show sound in the room), Spatial Render (the one switch),
  Room (Room amount, Rooms, Size and shape with its presets, the room
  database), Panning (Trapezoid panning and its three sliders), HRTF (the
  set in use, SOFA presets, the HRTF database, Load .sofa file, the ear
  tuner), Test Track, then Reset to defaults. Room and HRTF show only while
  the binaural render is on; Panning always, since the envelope is for any
  output. Everything from Room amount to the envelope used to sit under
  "Spatial Render" with no heading between, a room's size next to an HRTF
  file's name. A new setting goes under the heading it belongs to, not at
  the end. The slider is "Room amount" (it was "Room", which is now the
  heading over it).
- **The Atmos page has a "?"** in its top bar (`AtmosHelpSheet`; the owner
  asked for one "just like the Inflator", easy to read and learn from). It
  is the same bottom sheet of short headed sections as the Inflator's and
  AutoEQ's, ten of them in the page's own order, ending with what to do
  about loudness and a five-step way to start. A section names each
  control exactly as the page labels it in that language: change a label
  and its section together. A new part of the page gets a section. Keep
  them short and in plain words; this is for someone learning, not a
  reference.
- **The Atmos page holds only what is the renderer's own.** The owner took
  three sections off it: Downmix (its switch was a second copy of the one on
  Settings › Audio, a page back), Sources (TIDAL Dolby Atmos, also on
  Settings › Audio) and Speakers ("Render Atmos to speakers", which the
  owner cannot test and so does not want offered). Reset to defaults there
  leaves the two that moved as they are (`reset`). Do not put a setting
  there that another page already has. Downmix preamp and LFE low-pass,
  which were only there, sit under the downmix switch on Settings › Audio
  (`MultichannelDownmixToggle`). The speaker render's code stays, with no
  switch: `PreferencesManager.rendererProfile` reads `speakerRender` as off
  whatever was saved, so no phone is left on a render nothing can turn off.
- **My room's own presets** (`SavedRoomPresets`, `SavedRooms`,
  `RendererProfile.savedRooms`; the owner asked for a preset saver with
  import and export). Under the built-in Presets row: Saved rooms, a row of
  chips as that one is (plain `FilterChip`s, each with a cross that deletes
  it, never a glass pane), shown only when there is one, and under it Save
  preset, Import and Export. A chip only fills the values, as a built-in
  preset does. Saving under a name that is there replaces it. Export writes
  the room as it is now set, one room to a file (`.room.json`, marked
  `tryptifyRoom`); Import takes any file type, since file managers disagree
  on what a `.json` is, refuses what is not a room file with a toast, and
  saves and chooses what is. Reset to defaults keeps the saved rooms. Its
  strings are the lyric and CRT presets' own, so the three say the same.
- **Ceiling width and Ceiling depth are Trapezoid panning's alone.** My
  room had a pair of its own with the same names (its walls' lean), a few
  rows above the trapezoid's on the same page, and a leaning room of the
  listener's kept its own walls in the drawing whatever the trapezoid said
  (the owner: they "should only be on trapezoid"). My room's walls stand
  upright now (`CustomRoom.clamped`); one saved with a lean is read upright,
  and the Hall and Chapel presets are boxes. Do not give My room a lean
  again.
- **The room drawn is the room heard** (`RoomShape`, `domain/model/AtmosRoom.kt`).
  The built-in room is a trapezoid: its walls stand upright to ear height
  and lean in from there to the layout's top ring of speakers, a quarter in
  at the ceiling, because no sound comes from wider up there. With Trapezoid
  panning on, every room's walls lean as the envelope says
  (`RoomShape.within`, drawn through `RoomShape.ring` at each of
  `wallHeights()`, in steps when the walls curve): the room drawn is the
  space objects may use. A measured room whose file gives its size (a shoebox) and
  the listener's own room are drawn at their real proportions, with a line a
  metre on the floor and their measurements written along the near edges; a
  measured room with no size keeps the built-in shape and says so under the
  Room controls (`atmos_room_unsized`), never an invented size. In a
  measured room the head is where the room's listener sat; in the listener's
  own room it is in the middle, where the objects are panned around, never at
  the off-centre spot `box_room.h` works the reflections out from (drawn
  there it read as sitting to one side of the mix). The loudspeakers it was measured
  with are small diamonds, and the layout's 28 speakers stand on its walls
  (`RoomShape.place`: a point beyond a leaning wall or a rounded corner is
  brought in to it).
- **The panning envelope lights up while its settings move** (`uEnvelope`
  in the shader, `AtmosRoom3d`'s `envelope`, raised by the page's
  `envelopeMoved`). Trapezoid panning's switch and its three sliders are a
  long way down the page, where the room is the small picture in the
  corner, and a wall leaning a little more was not seen to answer them (the
  owner asked for feedback in the room). While one moves, the walls from
  where they lean, the line they lean from and the ceiling's edge are lit in
  the primary; 0.7 s after the last move it fades over 0.6 s (at once with
  reduced motion). It is lit only by the hand on those settings, never by
  the music or at opening the page, and never in a room that is a
  trapezoid itself, whose walls the envelope does not move. While it
  fades the room is drawn at the display's rate, for that 0.6 s only. The canvas drawing
  lights the same lines. `ROOM_ENVELOPE=1` shows it in the shader check.
- **Reflections are geometry, not decoration.** From the three loudest
  speakers a ray runs to the listener, and each first reflection is drawn by
  way of the spot where the mirror image says it turns
  (`RoomShape.firstReflections`, held to that by `AtmosRoomTest`). Their
  brightness is the speaker's level times the Room amount, so Room at 0%
  shows the direct rays alone (the canvas draws the turns as lines and
  spots, the GPU as grain at the spots). What the room holds is the loudest
  speaker's level, falling away over the room's own decay time
  (`Afterglow`): a long room is seen to hold its sound, as grain through
  it. Do not animate anything there that the audio is not doing.
- **The room is drawn by the GPU** (`RoomShader`, `ui/settings/AtmosRoomShader.kt`):
  one AGSL pass in which every pixel is a ray from a camera that orbits the
  room (`RoomCamera`). The owner called the canvas drawing ugly, with a
  powerful GPU in hand. The ray goes through the room: the sound is grain
  in the air (below); where the ray leaves is the wall that is seen (edges
  and the metre grid), and the wall it entered by is drawn faintly, so the
  room is looked into. Speakers, objects, the measurement's loudspeakers
  and the rays are lights; the listener is a head. Those marks are a size
  on the page, not in the room (`uUnit`, `RoomGrain.markScale`): at their
  true size in a 23 m hall the speakers were dots and the head a pixel
  (seen on device). The room is one distance function there (`room` in
  the shader, the same geometry as `RoomShape`): rounded corners and leaning,
  curved walls are that function, not special cases. Everything is laid as
  tinted cover in the theme's primary, tertiary and onSurface (`under`), so
  it holds on a light theme. The labels (objects' numbers, measurements) are
  drawn over it by the same camera. Below Android 13, or when a driver
  refuses the shader (logged as `AtmosRoom`), `AtmosRoomCanvas` draws the
  same room with lines and points: keep the two saying the same thing.
- **Check the shader before shipping a change to it**:
  `python3 tools/room_shader/check.py` compiles `ROOM_SRC` with Skia's own
  runtime-effect compiler and draws a frame with `RoomCamera`'s maths. A
  shader Android refuses falls back to the canvas without a word on the
  page. AGSL takes no `while`, no array index but a loop's, and `pow` of a
  negative base is undefined on a phone's GPU: square by multiplying. Every
  `exp` there goes through `fade`, which never asks for less than e to the
  minus 30: Skia's CPU renderer's quick `exp` gave rubbish for a light far
  from the ray, and drew a speaker's fill over the listener's head.
- **The room's outline is soft over a pixel, never stepped** (`cover` in
  the shader). The walls are looked for at 36 even steps, and a ray that
  clips a leaning wall's corner between two steps used to count as missing
  the room: the outline came out in stairs, a step of the march to each
  (the owner: "jagged render"). The ray's nearest approach to the room is
  now found between the steps, and how nearly it is inside, in pixels, is
  how much of the pixel the room's surfaces take; the box the walls are
  looked for in is a little bigger than the room, so a ray just outside is
  asked too. The head's edge is soft the same way. A speck is a soft dot a
  pixel or two across, not a hard disc under a pixel, which came out as
  square pixels switching on and off.
- **The sound is grain, and nothing else is** (the shader's `sound` and its
  cells; on the canvas `CanvasGrain`; the measures in `RoomGrain`). The owner
  asked for grain particles in place of the glowing wave bands, then for
  them finer and averaged a lot. The room's air is a grid of cells with one
  speck in each, at a place and with a rank that are the cell's own; a
  speck shows when there is more sound where it is than its rank. Sound is:
  round each speaker, falling away, further the harder it is driven; with
  some Room, round the spots where the three loudest speakers' sound turns
  on a surface towards the listener (`RoomShape.firstReflections`); and the
  same everywhere for what the room still holds (the Room amount times
  `Afterglow`), which thins out over the room's decay. The specks stand in
  the room and turn with it: do not make them a screen-space dither, which
  swims when the room is turned. What drives them is each speaker's level
  averaged over about a second (`SlowLevels`, quicker up than down), not the
  meter's reading, and a speck fades in over a tenth of the way: the grain
  swells and thins, it does not flicker. No halo round a speaker, no light
  on the walls, no wash: a speaker's ring fills as it plays, and its sound
  is the grain. The objects gather grain too (`uObjGrain`, `RoomGrain.OBJECT`),
  since they are where the mix puts its sounds; with the sound not shown
  they gather none.
- **The room is a lit, glossy thing, not lines alone** (the owner: "make
  that room more interesting"). The walls are shaded by which way they
  face a light from above, ahead and to the left, and lighter towards
  their top; the floor is lit round the listener and darker where it
  meets the walls. The grid is a faint line every metre, stronger near the
  listener, and a firmer one every five in a room over 8 m: a hall's floor
  was a dense mesh. The floor mirrors what plays above it, the lit
  speakers and the objects, blurred with their height (`mirrored`,
  `RoomGrain.MIRROR`): a reflection of what is lit, not light of its own,
  so a silent room's floor shows nothing. It costs about a seventh more a
  frame than without, measured as above. The cells follow the room's size (`RoomGrain.ACROSS` of
  them over its longest way; 52, down from 64, which cost a fifth more to walk), so a booth and a hall get the same picture.
  Nothing moves them but the levels, and the room is drawn as each reading
  of the levels comes. **The room's own clock never runs beside the object
  meter.** The clock (`rememberGrainClock`, thirty times a second) is for
  levels that come ten times a second, the channel detector's, for a stream
  with no objects (`slowLevels`); the object meter reads thirty times a
  second itself. The clock used to run beside it too: the two fell between
  each other and the whole shader ran up to sixty times a second with the
  sound shown, thirty without (the owner: the frame rate "divided in half"
  with Show sound in the room on). With reduced motion the clock is off.
- **The room's shader is kept cheap, and these are what keep it so.** A
  pixel whose ray misses the room's box returns at once. In a room no wall
  of which bends outwards (`uConvex`, wall curve 1 or more) the walls are
  found by narrowing in on the ray's nearest approach, with no march; the
  36 steps are only for a wall that bends out. A speaker or object far
  from the ray is passed over before any `exp`. The grain's cells are
  walked only when there is sound to show (`RoomScene.sounds`). Before the
  walk a ray asks once for the most sound any speck on it could have
  (`most`: each source of `sound` at the ray's nearest approach); a speck
  whose rank is over that is passed over before it is placed, and a ray
  through a quiet part of the room walks nothing. The rank test draws the
  same picture to the pixel (compared over three rooms and many scenes);
  passing over a quiet ray loses only the last trace of what the room
  holds, a 255th in a few pixels. A third to a half of the specks are
  placed and of the sound worked out. `most` and `sound` share their
  measures (`speakerReach` and the rest): change them there. Straight
  walls take no `pow`. The page keeps where the speakers stand and where
  their sound turns for as long as the room is the same one (`RoomPlaces`),
  and makes the room's `RoomShape` when the room changes, not at each
  reading of the meter. Measured with Skia's CPU renderer on the check
  frame, a frame took 38% less than before these; nobody has measured it
  on a phone.
- **The room is a picture of its own, and a small one while the sound is
  shown** (`picture` in `AtmosRoomGpu`, `ROOM_SOUND_SCALE` 0.5). The shader
  draws into an offscreen layer that the page lays down, so it runs when the
  room has something new and any other frame of the app only puts the
  picture back. With the sound shown the layer is half the room's size each
  way and scaled up: a quarter of the pixels walking the grain. At full
  size a frame of it held up every frame of the app (the owner: the sound
  in the room "shouldn't make the entire app sluggish"; 52 frames a second
  on a 165 Hz screen). The specks and lines are a little softer; the
  numbers and measurements are drawn over it at full size. Do not draw the
  shader straight onto the page again, and do not raise the scale without
  a phone's frame times to show it is free. Nobody has measured this on a
  phone yet either.
- **Show sound in the room** (`RendererProfile.roomSound`, the switch under
  the room) turns the drawing of the sound off: no grain, no rays, no
  turning spots, and the clock that draws the room between the channel
  detector's readings stops. The speakers still light as they play and the objects
  stay where the mix puts them: the room is still the channel map. It is
  the page's alone and changes nothing that is heard.
- **Scrolled past, the room stays as a small picture in the page's top
  right corner** (`RoomThumbnail`, `ROOM_THUMBNAIL_WIDTH` 156 dp, the size
  of a video playing on over another app; the owner asked for it, to watch
  the room while setting what is further down the page. For a day it was
  0.82 of the page's width and centred, at the owner's asking, and then the
  owner asked for it small and in the corner again, and lighter). **The
  sound is not drawn in it**, whatever "Show sound in the room" says: no
  grain and no rays, so no pixel walks the room for grain.
  Its speakers still light and its objects still move. It comes when none of the room
  is on screen and goes when any of it is, and a tap scrolls back up to
  the room. Only one of the two is ever drawn: the room's place in the
  page is kept empty while the picture shows, or the shader would run
  twice. Both are turned the same way (one `yaw`). The picture is
  `compact`: no object numbers, no measurements, and a drag does not turn
  it. It is a picture on plain surface colour with an outline, not a
  `GlassPanel`: a frosted pane behind a drawing of a room would be one more
  see-through thing over it. It covers a corner of the rows under it;
  scrolling moves them out from under it.
- **The room database lists only rooms** (`SofaHrtfApi.ROOM_FOLDERS`,
  `isRoom`; the owner: "only use room that make sense in the datasets"). A
  room is a real room heard by a head, a dummy head's or a person's two
  ears. Every file of the twelve folders once listed was opened and
  measured on 2026-11-18: 47 of 4,983 are that, the rest microphone arrays
  or echo-free HRIR sets, and the reader took an array's two outermost
  microphones for ears. Listed now: oldenburg (the office, not the
  anechoic set) and thk's `BRIR_` files, 25 rooms. sbsbrir and tuburo hold
  22 more of 950 MB to 3.1 GB each, left out until the reader can take one
  measurement of a file without loading all of it. A folder is added by
  measuring its files, never by its name. `RoomFilesTest` holds the rule.
- **A room downloads to a file too** (`RoomDatabaseViewModel.take`,
  `read_room_sofa_file`). It came through memory, under a 48 MB limit that
  was the HRTF sets' before they went to files, and the room database
  refused a 139 MB room with "pick a smaller HRTF set" (the owner's
  screenshot, 2026-11-18). The SOFA goes to the cache with the same
  progress line, is read where it is on disk, and is deleted: only the
  room made of it is kept. Nothing downloads a .sofa through memory any
  more; do not bring that back.
- **An HRTF set downloads to a file and says how far it is** (the HRTF
  database, `HrtfDatabaseViewModel.take`, `SofaHrtfApi.downloadTo`): the
  status line counts megabytes while a large one comes in, and the set is in
  use only when the whole file is there. Never fetch one through memory or
  put the 48 MB cap back on it: the sets over it are the finely measured
  ones, and those are the ones worth having. The room database still reads
  through memory, with its cap. A set that is being read for the first time
  (seconds, for one measured every degree) shows as selected, then loaded;
  the render keeps the head it had until then.
- **The ear tuner** (`AtmosEarTuner.kt`, under SOFA presets while the
  binaural render is on or automatic) is one folding section, closed until
  opened, saying "On" or "As the head" beside its title. Its design is the
  owner's pick of four prototypes on 2026-11-14 ("A"), so keep its parts:
  - **One card holds the graph and the pad**, the graph on top. The graph is
    never a drawing of the settings: it is the filter that plays, asked of
    the renderer (`AtmosAudioProcessor.earCurve`, `nativeEarCurve`) for the
    layout's top front left speaker at the left ear, the head's own curve
    dashed and quiet, the tuned one solid in the primary colour with a fade
    under it, both against the head's level under 2.5 kHz. A pill with the
    band's pitch marks where the height band is. `ear_tune_test` holds the
    curve to what is heard. **The graph's scale is the curves' own**
    (`earGraphRange`): on a fixed scale a head already 10 dB up at the band
    left no room, a boost of 12 was drawn as nothing while a cut showed, and
    the owner read it as "the ear tuner doesn't boost". Never clamp a curve
    at the top of the graph.
  - **The pad is a square** (`EarPadMap`, held by `EarTunerTest`): the dot is
    ear size across (the head's own in the middle, smaller ears to the
    left) and the height band's level up and down (more height up); the ring
    round the dot is the band's width, set by the white handle on the ring's
    diagonal, pulled along that diagonal alone. The handle's diagonal points
    into the pad (it changes side past six tenths of the way across or
    down), so it is never off the edge and out of reach. A ring in the
    middle marks the head as it is, with a line from it to the dot.
  - **The pad takes every move of a finger on it** (`change.consume()`), so
    the page under it does not scroll while it is dragged.
  - **Up and down on the pad is heard in everything**: the band goes one
    way on the speakers above and the other way, at half strength, on those
    at ear level (`EarTune::height_share`). On the speakers above alone it
    was heard only where a mix has something overhead, and the owner took
    the control for broken. Never narrow it to the height speakers again.
  - **It says when it is not heard.** The tuner acts on what plays through
    the virtual room; a stereo song does not. While the room's meter has
    nothing (`heard` false) a line in the tertiary colour says so
    (`atmos_ear_not_heard`). Without it the pad and the graph move over a
    stereo song and nothing changes, and the control reads as broken.
  - **It is heard while it is dragged**: `AtmosRendererViewModel.tuneEar`
    hands each move to the renderer at once, ahead of the profile's save,
    which waits for the hand to rest. Never route it through the save alone.
  - The three values under the card are read-only, and the one being moved
    is underlined. The band's pitch is the slider below, evenly by pitch.
    Reset is the head as it is.
- **Trapezoid panning** is a switch with its summary and, when on, three
  sliders: Ceiling width, Ceiling depth, Wall curve. It is off unless the
  listener turns it on: on, objects no longer play exactly where the mix
  puts them, and the reference checks against Dolby's own render are made
  with it off.
- **The Room controls** (`AtmosRoomSection`) sit under the Room amount:
  Built-in room, each measured room that was added (with a delete), and My
  room. **The lists fold** (`FoldingList`): Rooms, and SOFA presets under
  it, are each one row that names what is chosen, closed to begin with,
  because every room or ear set that is added made the page longer (the
  owner, with five rooms added: "make these collapsible"). My room's Size
  and shape folds too and starts open, since choosing My room is asking to
  set it. Browse room database stays outside the fold. My room has its
  presets (`RoomPreset`: typical sizes for kinds of room, named for the
  kind; the one named for a real venue, Stereo Montréal, is an estimate
  the owner asked for, from the building's footprint and photographs, and
  its comment says so: add no other named room without numbers at least
  that good), its Width, Depth, Height and Damping, its shape
  (Roundness, Ceiling width, Ceiling depth) and the room's lowest modes
  (c / 2L, `atmos_room_modes`). A preset only fills those values: every one
  stays the listener's to change, and a changed room is no preset's (its
  chip is no longer selected). The room is drawn as it is described, leaning
  from its floor; its sound is the box's of the same volume
  (`CustomRoom.equivalentBox`), and its size line gives the size as set. The line under them is the room in use, with
  its measured decay; while it is being worked out it reads
  `atmos_room_working`. The room database is the HRTF browser over the
  collection's room folders (`SofaBrowser`, `SofaHrtfApi.ROOM_FOLDERS`); a
  file that holds no room says `room_unusable` and changes nothing.

## The visualizer has two compositions, and only one at a time

The hero visualizer (`ProjectMRendererView`, a `GLSurfaceView`) **replaces** the
artwork. The ambient overlay (`ProjectMOverlayView`, a `TextureView`) **is** the
player's background, with the artwork composited into it. They are two framings
of the same engine and they must never be on screen together:
`ProjectMEngineRepository` refcounts attached surfaces and only the *first* owns
the native bridge, whose GL objects belong to that one context. A second view
would render from objects it does not have. `MainPlayerRoute` keeps them apart
with ambient winning: while the ambient visualizer is on, the view mode is moved
off VISUALIZER to the cover. It used to be the other way round, the overlay
standing down whenever the view mode was VISUALIZER, and switching ambient on
then seemed to do nothing, because the hero kept the engine.

The overlay is a `TextureView` for a reason that cannot be worked around: a
`SurfaceView` is composited by SurfaceFlinger either *behind* the window
(hole-punched, so opaque Compose content above hides it) or, with
`setZOrderOnTop`, *in front of the whole window* including the player's
controls. There is no "in the middle of the stack" for a SurfaceView. The same
fact is why the `graphicsLayer { alpha }` around the hero renderer does nothing:
view alpha never reaches a SurfaceView's buffer.

**projectM draws into the framebuffer it is given.** Upstream 4.1 always
finishes on the surface, so the overlay used to blit the picture out before
drawing over it. The patched `ProjectM.cpp` finishes in the framebuffer bound
when it is called, which the bridge binds (`RenderFrame`'s `target`): the
composite's own texture for the overlay, 0 for the hero. Nothing is read back
to the CPU, and preset feedback lives in projectM's own FBOs either way.

**Work nobody sees is left out, and the picture is the same to the pixel**
(2026-12-29). The final composite is drawn only in the columns on screen, the
flip that starts a frame is skipped when it repeats the last one's, and the
motion map is written only for presets that can use it
(`projectm_patches/MilkdropPreset.cpp`). A change like these is proved with
`tools/preset_crash_scan/same.cpp`, built from the patches before and after:
every hash must agree.

**The blend happens in the fragment shader, not between views.** HWUI composites
a TextureView with plain source-over and `glBlendFunc` only reaches inside our
own surface, so a Screen blend against the artwork is only possible if the
shader has the artwork. It does: the overlay draws the blurred cover and the
scrim itself and outputs opaque pixels, which is why it replaces
`PlayerBlurredArtBackground` rather than layering over it. Two backdrops would
be the artwork darkened twice.

**Only a native draw counts as a fresh frame.** The bridge returns the result
through JNI. A new or resized surface and a changed preset or mesh can ask for
one draw while paused, leaving the audio feed paused. The hero also needs a
fresh buffer for every requested draw because GLSurfaceView swaps after each
callback. The overlay can reuse its last capture, even when the artwork arrives
after the first draw. Its gradient follows the album UV from top to bottom,
matching the glass and the cover behind the player.

**A new view tells the engine its playback, and a new surface draws once.**
The engine outlives every view. Leaving the player told it "paused" through the
ambient view that went; the next view started out "playing" and, seeing nothing
change, never said otherwise, so the visualizer stayed frozen on coming back to
the player (seen on device). `ProjectMOverlayView.updatePlayback` always sends
its first answer (`playbackSent`). A re-initialised native instance is told the
engine's paused state, and its first frame is drawn even while paused
(`firstFrameOnSurface`): a new surface has no last frame to freeze on.

**The visualizer draws at the screen's rate: no limit under it, no frames over
it.** Settings › System › Performance › Frame rate limit does not cover it.
While a visualizer view draws it says so (`FrameRateLimit.visualizerDraws`,
from `requestVisualizerRefresh`), and until it stops the window drops its
refresh-rate vote and, for the ambient overlay, whose frames come through the
window, `FrameLimitedLayout` lets redraws through. Freeing the GL thread alone
did nothing at a limit of 60: the overlay drew 298 frames a second and 54
reached the screen (seen on device, 2026-12-23). The app's own animations keep
to the limit.

With vsync on, EGL's swap interval holds the hero's GL thread. It does not hold
the overlay's: a TextureView's surface drops what it has no room for, and with
vsync on a phone drew 319 frames a second for 60 shown (2026-12-29). So the
overlay is always paced, and the hero with vsync off: `VisualizerPacer` waits, outside the
engine lock, so no more are drawn than the display refreshes. `VisualizerTiming`
only measures, on a monotonic clock, and starts a new sample after a pause,
stall or surface change. While paused the worker still services explicit
redraws. The overlay gives up its frame rate hint when paused or detached.
Compare `swaps` and `textureUpdates` in the five-second ProjectMOverlay log
samples when investigating uneven pacing, with the `ProjectMBridge` "preset:"
line before them for the preset that was on.
**Do not make the overlay wait for its last frame to be seen.** Tried for a day
(60932e4, 2026-12-29): holding the next frame until `onSurfaceTextureUpdated`,
50 ms at most, cut the frames drawn but the owner called it worse, and the log
had the longest gap up from about 53 to 80 ms and a few fewer frames shown. A
frame drawn ahead is what fills a late one.
During cover decoding a black texel keeps opacity and blending active, so the
first frames use the same shader as the rest.

**Resolution is a multiple of the phone's own, 1× as shipped, and it is the
surface's size.** projectM has no texture size to set: every texture a preset
draws into is made at the window size it is told. The old Texture Size setting
(256 to 4096) was saved and read by nothing, so no value of it ever changed the
picture (the owner, 2026-12-29). `visualizerRenderSize` multiplies the view's
pixels by the setting and the hero gives its buffers that size, stretched back over the view by the
system, with `SurfaceHolder.setFixedSize`, set again whenever the view changes
size (a fixed size does not follow it into full screen). **The overlay's buffers
stay the view's size**: only projectM and the texture it draws into take the
setting, and the composite stretches that over the buffer, whose size it asks
EGL for. The overlay used to shrink its buffers too, against the size
TextureView gives them, and at 0.75× on the owner's phone the picture filled
only the bottom left three quarters of the screen (2026-12-31).
Nothing over 1.5×, and no side over 4096, for the canvas below. The overlay draws two frames at a new size, since a driver may
already hold a buffer of the old one. The old key's pixels are not read.
Every choice says its pixels as it fills the window ("0.5× · 720 × 1560"), and
Show FPS on the visualizer says what is on screen now (`drawnSize`), which is
smaller on the cover.

**An upright view is drawn on a square canvas and shows its middle.** Presets
are made for screens wider than they are tall. Drawn straight into a phone held
upright, a circle came out 97 pixels by 211: a preset's shader rarely asks for
the aspect, and projectM's own shapes are squeezed too (a TODO in its
`CustomShape.cpp` says so). `ProjectMBridge::Resize` gives projectM a window as
wide as the view is tall, where nothing is stretched, and `RenderFrame` sets a
viewport that starts left of the surface, so the sides are clipped with no
copy. Two patches carry it (`projectm_patches/`): the finished picture goes to
the viewport the caller set, and a transition reads its place from its quad
instead of `gl_FragCoord`, or the picture jumps sideways while presets blend.
`tools/preset_crash_scan/upright.cpp` draws a circle and measures it. It is
over twice the pixels of the view. A view at least as wide as tall is unchanged.
**Shape** on MilkDrop's page chooses (the owner, 2026-12-29): Square, as
shipped, or Rectangle, the whole picture in the view's own shape with its
stretch, for half the work. It travels with the mesh (`configureQuality`), so
a paused picture is drawn again in the new shape.

**A preset picked from the favourites keeps you among them** (the owner,
2026-12-29). Next and Previous step through the favourites in the order the
browser lists them, round at the ends; the shuffle button, the timer and "each
track" stay inside them too. Picking from anywhere else, a search included,
goes back to the whole library, where Previous retraces what was watched. It
is remembered across launches (`visualizer_from_favorites`). The list lives in
the bridge (`preset_scope.h`), since projectM's timer picks there; its test is
`tools/preset_crash_scan/scope_test.cpp`.

**The preset browser's rows are the sheet's glass, shaded** (`PresetSurface`):
black at 0.4 under light ink, joined into rounded groups, with an icon for each
category. They were slabs of the theme's container colour, purple on a red
player ("the list need to feel and look better", the owner, 2026-12-29). Only
the preset showing is filled, in the accent. A list of presets opens at the one
showing, and going back up returns to where that level was left (`places`).

**MilkDrop hears the whole song** (`music_feed.h`; the owner, 2026-12-29:
"make the music reaction more accurate"). A FLAC arrives some 90 ms at a time
and projectM keeps the newest 13 ms it is given, so it missed two kicks in three,
and all of them at 96 kHz; its "bass" was the left channel up to 3.7 kHz, and
the level control turned each hit down as it came. Now the pieces are let out
at the speed they play, at 44 to 48 kHz whatever the song is, bass, mid and
treble come from filters over every sample of both sides, and the level follows
seconds of the song, never a hit. Sensitivity on MilkDrop's page is how far the
three swing: projectM's own number for it is read by nothing. Hold it with
`music_feed_test` (built by `tools/preset_crash_scan`).

**Alpha is inferred from the rendered image, never from the preset.** Presets
assume an opaque, usually black framebuffer and many depend on feedback; making
the target transparent breaks trails, warps and glow. `ambientAlpha` derives the
alpha from the pixels afterwards, which is what makes this work across a whole
`.milk` collection unmodified. Its Kotlin twin in `AmbientVisualizer.kt` is
tested; the GLSL is not runnable in this build, so the two must be changed
together.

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
