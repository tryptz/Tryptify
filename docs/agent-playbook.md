# Tryptify Agent Playbook

Project facts per area: where the truth lives, what must hold, and which tests
hold it. Read the section for what you are touching. The code wins over this
file, and so does `AGENTS.md`.

## Playbook: Glass Surfaces

Player glass, theme presets, haze, tint, mini-player visuals, progress indicators. The `player-visuals-themes` skill (`.claude/skills/`) is the detailed reference for authoring Lyrics FX and Player Glass themes.

- `PlayerGlassSettings.clamped()` is the contract for every range. The UI's controls match it; don't copy ranges from documentation, the skill's included.
- There are two stored copies: the Studio's Player tab (`player_glass_json`: the play disc, chevrons and dock) and its UI panels tab (`mini_player_glass_json`: the mini player, tab bar and every panel and pill). Both offer the same `PRESETS`; `LocalGlassArea` says which one a renderer is drawing. Check both.
- A new or renamed field goes through the default, the saved JSON, the clamp, the presets, the editor and preview, and the renderer together. If a music link may move it, `VisualLinkTargets` too (see Music Links).
- *Material* fields are set by a theme; *personal* fields are carried across unchanged (`withPersonalFrom`, `matchesPreset`). A preset that overwrites a personal field is a bug even when its values are in range.
- `popAmount` was removed. Don't bring it back.
- Tests: `LyricsFxSettingsTest`, `PlayerGlassSettingsTest`, and the skill's `scripts/validate_theme_ranges.py` (see Known Review Targets).

## Playbook: Music Links

Use for anything that makes a setting move with the music: a visual link (a Studio slider's ♪, the Music links page, a theme pack's links) or a mixer knob's link.

### Source of truth

- `domain/model/VisualLinkTargets.kt`: every visual setting a link may move, its key (`lyrics.`, `player.`, `panels.`, `tv.`, `visualizer.`, by `LinkArea`), its range, and what has to be on for it to show. Its `VisualLinkTarget` doc lists what may not be linked, and why.
- `domain/model/MusicLink.kt`: `LinkShape`, `VisualLink`, `MusicLinkFollower` (how a band of the music becomes a value) and `VisualLinkCodec` (the saved form); `LinkFormula.kt` for a custom formula.
- `audio/eq/LinkBandAnalysis.kt` and `SpectrumAnalyzerTap.linkPower`: the links' own spectrum, each link summing only its band's bins (dBFS). Never point a link at `spectrumBins`, the display's re-centred, smoothed spectrum. `LinkBandAnalysisTest` holds it.
- `data/repository/MusicLinksRepository.kt`: every edit goes through it under one lock, so the Studio, the Music links page and a theme import cannot race; it also holds the master pause and the link an open editor is running.
- `ui/settings/StudioMusicLinks.kt`: the Studio's editing (`VisualLinkEditing`), overlay and undo. `ui/musiclinks/` is the page and the editor; `ui/player/VisualLinks.kt` publishes the live values the renderers read.
- Mixer knobs: `audio/dsp/model/KnobLink.kt`, `ui/mixer/KnobLinks.kt`, and natively `dsp/mod_route.h`.
- The rules: `docs/ui-invariants.md` "### Music links".

### Invariants

- A link never moves the saved value. Renderers fold the live values in inside their draw and layer blocks; composition may read only `linkedKeys`. Read in composition, a linked lyric layer recomposes every frame.
- A target's `min` and `max` are its field's own `clamped()` bounds. The one exception is `lyrics.curvatureSideDeg`, which starts at 0, because a link sets the sides' own angle, never "the same as the top and bottom".
- What is read in composition, multiplied by time, gating a clock or a sensor, stepped quality, and projectM's own settings are not targets. Do not add one to make a request work; say why it cannot move.
- The CRT's curve and tilt are targets, because taps are bent through the shape the tube is drawn with: `MainActivity.dispatchTouchEvent` takes it at the first finger down and holds it to the last finger up, so a tap lands where it was seen and a held finger does not drift with the beat.
- The cover glow's two (`lyrics.artGlowRadiusDp`, `lyrics.artGlowBrightness`) are drawn in cover-art view, so the player runs them there (`VisualLinkTargets.COVER_KEYS`), not only while the lyrics show. Their sliders are in Settings › Appearance, inside `StudioMusicLinkScope`.
- Every target has a Studio slider that names it (`linkKey = "…"`, or `glassKey(linkArea, "…")` on the glass tabs), and every name has a target.
- A linked knob keeps and saves its own value (`Route::base`), and the native follower gives the same numbers as the Kotlin one.
- Links sync with the settings (`VISUAL_LINKS_JSON` and `MUSIC_LINKS_PAUSED` are in `SETTINGS_SYNC_KEYS`) and travel in theme packs (`ThemePack.links`, cleaned by `VisualLinkCodec.sanitize`). A file from a newer version still opens; a target this build does not know is dropped.

### Workflow

1. For a new target: the field must be read in a draw or layer block. Add it to `VisualLinkTargets` with its clamp bounds and its `Need`, and give its slider the key.
2. Check the drivers that run links: the app's (`MainActivity`: `panels.` and `tv.`), the player's (`MainPlayerRoute`: `player.`, `lyrics.`, `visualizer.`), and the Studio's preview (which `StudioMusicLinkScope` also runs over Settings › Appearance).
3. Walk the edges: the master pause, a link paused on its own, an editor closed without saving, a theme pack applied and undone.
4. Presets of the page's visual links (`MusicLinkPresets`, `MusicLinkPresetStore`): loading one is `MusicLinksRepository.replaceAll` with Undo; knob links stay with mixer presets. `MusicLinkPresetsTest` holds the file and the list.

### Completion gates

- `VisualLinkTargetsTest` (every target reads and writes its own setting, moves nothing else, stays in range, has its slider) and `MusicLinkFollowerTest` pass; for knobs, `run_host_tests.sh` runs `mod_route_test` against the same numbers.
- A linked setting moves on screen with no recomposition per frame.

## Playbook: Realtime Audio

Use for DSP, Atmos/spatial processing, equalization, loudness, normalization, native code, JNI, buffers, resampling, or audio callback changes.

### Non-negotiable invariants

- No allocation, blocking I/O, locks with unbounded wait, logging storms, or exception construction in realtime audio callbacks.
- Buffer sizes, channel counts, sample rates, frame counts, ownership, and lifetimes must be explicit at Kotlin/native boundaries.
- Parameter updates crossing threads must be atomic, lock-free, or safely handed off outside the realtime callback.
- Bypass and fallback paths must remain audible and safe when a feature is unavailable.
- DSP changes must not silently alter gain, clipping behavior, latency, or channel layout.
- The DSP library builds with `-ffast-math -fno-exceptions`. Under the first, `std::isfinite` may compile to `true`, and on the phone's clang 21 so may a plain bit test: test finiteness with `dspIsFinite`/`dspAllFinite` (`dsp/util/finite.h`), which read the bits behind an asm barrier the compiler cannot see through. `finite_guard_test` checks them with the NDK under qemu; `engine_stress_test` on the host cannot catch this fold. Under the second, a throw is an abort: parse with `strtof`, never `stof`.
- An oversampled effect delays its output by `latency()` samples. The engine aligns the dry blend and the other buses to it; anything new that mixes an oversampled path with an unoversampled one must do the same, or it comb-filters.

### Completion gates

- `dsp/tests/run_host_tests.sh` passes, including `engine_stress_test` under ASan/UBSan (with `-ffast-math`, as on the phone) and its chaos run under TSan. A new effect gets swept automatically once `snapin_ranges.csv` (`app/src/test/resources/`) carries its parameters.
- For Atmos changes, the `atmos/tests` CTest project passes (commands in `docs/agents/native-code.md`).
- A new native test is registered with its suite's script or CMake project, or it never runs.
- Bypass output is checked, and any latency or gain change is reported.

## Playbook: Playback Routing

Player services, MediaSession/Media3, notification actions, queues, deep links, OAuth callbacks, Cast, Android Auto, exported components. Read `docs/agents/playback.md` too.

- There is one owner of the queue and playback state. The UI, notification, headset, Auto, Cast and restored sessions send commands to it; none is a player of its own. (Trypt Mania's players are the exception, see below.)
- Moving between local and remote keeps the item, the position and the play state, and so does the service being recreated or the process dying.
- Exported components and deep links refuse malformed or unauthorized input.
- When upgrading Media3, read the migration notes of every version crossed and move the extensions with it.
- Check on a device what the JVM tests cannot: notification controls, Auto, Cast, process recreation.

## Playbook: Radio Ranking

Use for radio, discovery, recommendations, candidate generation, scoring, diversity, deduplication, history, or queue seeding.

### Invariants

- Candidates, features, scoring and selection stay separate stages. Scoring is pure, and the same inputs and seed give the same result.
- Missing metadata never gives a NaN or infinite score, and no unbounded signal dominates: normalize before combining.
- Deduplication, diversity, repetition penalties and the fallback for too few candidates each have a test.
- A weight change comes with before and after results on fixed fixtures: sparse and large libraries, missing metadata, repeated artists, exhausted candidates.
- Diagnostics carry no user data and don't flood the log.

### Discovery: what a row is allowed to claim

Discovery rows carry a stated reason, and the reason is a claim about evidence. "Ranked by plays" means a chart; "its most-played artists" means the artist tier; "by way of X" means the row was borrowed from a neighbouring genre; "matched by name" is reserved for the one curated seed that names no genre at all. A row that silently falls back to a catalogue search for a genre's *name* is the bug this contract exists to prevent — a name search ranks records that *say* the genre above records that *are* it, which is exactly the query machine-generated filler is written to win. If a source cannot fill a row, the honest outcomes are to borrow and say so, or to come up short; never to substitute a weaker source under a stronger row's reason line.

Budgets are part of that contract. A per-shelf timeout only means something if the work it bounds is actually gated, so shared network permits, request coalescing and cache lifetimes belong in the ranking review, not just in the performance one: a shelf that misses its budget does not degrade gracefully, it falls through.

## Playbook: Cloud Sync

Use for anything that writes a favourite, playlist, playlist entry, EQ or mixer preset, or a synced setting, and for anything in `data/sync/`. The device (Room + DataStore) and Supabase each hold a full copy, and a pull runs by itself on every launch, so a write that reaches only one side is undone by the other on the next launch — local deletes resurrected by the pull, or cloud settings wiped by a push.

### Non-negotiable invariants

- **Every library edit is queued, not fired.** Write Room first, then `SupabaseSyncRepository.queueChange(kind, key, op)`. It holds the edit in `SyncOutbox` until Supabase accepts it. A bare `syncScope.launch { push… }` loses the edit whenever the network does, and a lost delete comes back on the next pull.
- **The pull never re-inserts a pending delete.** `pullLibrary` flushes the outbox first and skips any key still in `SyncOutbox.pendingDeletes`. A new synced table needs both.
- **Set membership is insert-if-not-exists; documents are newest-edit-wins.** Favourites and playlists never overwrite local rows on pull; presets compare device clocks via `cloudCopyIsNewer`. Don't swap one policy for the other.
- **A settings push never removes a cloud key and never blind-writes.** `pushSettings` reads the cloud row, sends only keys edited since the last agreed snapshot (`SettingsSyncCodec.changedSince`), merges them in (`merge`), and writes nothing if the cloud can't be read or parsed.
- **Nothing is pushed until a settings pull has reached the cloud** (`SettingsSyncCoordinator`). A pull that fails retries with backoff; it doesn't fall through to the watcher.
- **Edits are scoped to the account that made them.** Nothing is recorded while signed out, and a flush stops if the account changes under it.
- **No request goes out under the anon key.** `SupabaseAuthManager` sets `enableLifecycleCallbacks = false`, so the session stays signed in while the app works in the background, and `requireValidSession = true`, so a call with no session throws on the device. Turn either back on and background writes go out as anon: inserts fail with 401, and updates and deletes match no rows yet report success, which settles outbox deletes that never happened.
- **Plays upload idempotently.** A play whose push failed keeps a null `cloudRowId`, and `uploadUnsyncedPlayEvents` sends it on the next launch or Sync now. Each batch matches its plays to rows the cloud already holds (`matchPlays`, by track and millisecond) before inserting, and skips plays from the last ten minutes, which their own push may still be sending. Don't upload `play_events` any other way, or a lost reply becomes a duplicate play.
- **A synced setting is a choice, not state.** Anything the app rewrites by itself as it runs (the preset on screen, a position, a counter) stays off `SETTINGS_SYNC_KEYS`: every change to a synced key is a read and a write of the settings row.
- **A saved song says which service its id is from.** `favorite_tracks.source` and `playlist_tracks.source` (`TrackSource`: tidal, qobuz, deezer, subsonic, local, and a retired service's) are filled by `LibraryRepository.sourceOf` and taught back to `QobuzIdRegistry` on read (`rememberSource`). Qobuz, Deezer and TIDAL ids are plain numbers in overlapping ranges, and the registry is per device, so without it a fresh install or the website plays every one as TIDAL's. Rows from before it have none; the website (tryptz/tryptify.com) then reads the service from the cover's host (`wp-sources.js` `serviceOf`).
- **Deezer's quality codes are the server's, not Qobuz's.** `/api/deezer/download` takes `5`/`6`/`7`/`27`, which on a TrypT HiFi server since 2026-10-30 mean MP3 128, CD FLAC, and Deezer's hi-res FLAC (`FLAC_24`, 24-bit at the master's rate, up to 192 kHz) for both 7 and 27. No id means MP3 320, so it is asked for by name (`quality=MP3_320`, which TrypT HiFi accepts from its branch `ccr-7a39e3fa-k79y2n` on); an older server refuses the name and `DeezerQuality.ladder` falls to MP3 128. Hi-Res asks for `27` on every track, because the catalogue never marks hi-res (`hires: false`) and the server falls back to CD FLAC by itself. Settings mirrors Deezer's own picker: Hi-Res FLAC (HiFi), MP3 320 (High Quality), MP3 128 (Standard) (`ServiceQuality`). `DeezerQualityTest` and `ServiceQualityTest` hold it.
- **Push helpers report, they don't pretend.** They return `false` when Supabase refused; `pushAll` counts refusals so the Sync button never reports a backup that isn't there.

### Workflow

1. List every local write the change adds or touches, and for each: which `SyncKind` it is, what its cross-device key is, and what the pull does with the cloud copy of that row.
2. Queue the write after the Room write. For a new table: a `SyncKind` (ordered before anything RLS makes depend on it), a `send` branch, pending-delete filtering in `pullLibrary`, and a `pushAll` section.
3. Check the Supabase side read-only first: unique keys, `ON DELETE CASCADE`, and RLS policies decide whether a delete or upsert can succeed at all.
4. Walk the offline cases: edit offline then launch online; edit on two devices; delete on one device while the other is offline; sign out and in as a different account.

### Completion gates

- An edit made offline reaches the cloud on the next flush, and a delete made offline is not resurrected by any pull.
- A push can't remove or overwrite a cloud value this device didn't change.
- The pure rules have JVM tests (`SyncOutboxTest`, `SettingsSyncCodecTest`, `PresetSyncMappingTest`).

Known limitation: a delete made on one device reaches another only if that device hasn't pushed the row since. The manual Sync (`pushAll`) re-uploads every local row, so it can re-create a row deleted elsewhere. Fixing that needs a server-side tombstone (a `deleted_at` column), which is a schema change.

## Playbook: Trypt Mania

Use for the rhythm game: its screens (`ui/glyph/`); its engine, charts, packs, timing and multiplayer (`glyph/`); chart generation (`audio/stepmania/`); its native engine (`cpp/glyph/`); its servers; and the CRT effect, which began as its TV shader and now also draws over the app or the lyrics.

### Source of truth

- The look: `docs/ui-invariants.md` "### Trypt Mania". The playfield is the mode's own (`GlyphTheme`); the menus follow the app's theme, glass and components. Read it before any screen change.
- The rules of play exist twice: `cpp/glyph/glyph_engine.cpp` (its own `.so`, loaded the first time the mode opens, built without `-ffast-math` because it compares against window edges exactly and keeps NaN as "no offset") and its Kotlin twin, `glyph/engine/GlyphKotlinEngine.kt`, which the JVM tests drive and which plays if the native library cannot load. Every comparison and float operation runs in the same order in both.
- Charts and packs: `glyph/chart/` (SSC parsing and writing, timing) and `glyph/pack/` (StepMania packs). Generated charts: `audio/stepmania/`, below.
- The sound: `GlyphAudioTransport` (the run's song and clock) and `GlyphPreviewPlayer` are ExoPlayers of their own, never the shared player; their audio sink is `UsbGameAudio`'s `LibusbAudioSink`, so a claimed USB DAC plays them. The DAC's one stream is leased (`StreamLease`): the last player to start it holds it, the other waits for its own next play and never stops the stream. Each game player runs its own `DspChain` copy (never the main player's singleton stages), kept in step with the app's settings by the `DspSeed` PlaybackService publishes; the game's Settings › Audio switches the app's own AutoEQ, Inflator and ReplayGain. See "Trypt Mania plays through the exclusive USB DAC" and "Trypt Mania's Audio tab" in the invariants before touching any of it.
- Imported StepMania noteskins, themes and announcers (`glyph/style/`): baked at import into the game's own layouts (`StepManiaStyleBaker`), found by file name and never run (`StepManiaStyleScan`, `NoteSkinResolver`, `ThemeResolver`), kept by `GlyphStyleLibrary` under `files/glyph/styles`. `StepManiaStyleScanTest` holds the names real downloads use. See "Imported StepMania styles" in the invariants. Characters (`Milkshape`, `CharacterPose`, `GlyphCharacterRenderer`) are posed and drawn off the field's frame; `CharacterTest` holds the reading and the posing. What they dance and when is `DancerChoreography`, beat-locked at DDR PC's 15.25 frames a beat; `DancerChoreographyTest` holds it. Don't go back to StepMania's tempo-scaled playback: it drifts off the music. The archive is browsed by `StepManiaArchiveBrowser`. A RAR is read natively by libarchive's own BSD readers (`cpp/archive/`, vendored at `third_party/libarchive`, never unRAR or junrar, whose licence a GPL app cannot ship), file by file, with `StyleArchive` still deciding what is kept; its host test is `archive/tests`. A noteskin part StepMania draws as a 3D model is baked as the model drawn (`ModelSnapshot`), not its texture sheet; `NoteSkinModelTest` holds it.
- The CRT effect: `GlyphTvShader` and `GlyphTvTuning` (`glyph/engine/GlyphPlayerOptions.kt`), drawn by `ui/glyph/GlyphTvShader.kt`. Its presets (`glyph/engine/CrtPreset.kt`, `ui/settings/crt/`) serve the app-wide effect, the Lyrics FX tab and Trypt Mania's Graphics alike.
- Multiplayer: `glyph/multiplayer/` (`RoomClient`, `RoomProtocol`), against a server that serves `ApiService.MULTIPLAYER`. The server is `tryptify-servers/rooms` (Cloudflare; ported from `tryptz/tryptify-party`'s Rust, whose `src/protocol.rs` is still the wire format it keeps), and a field added on one side is added on the other. A song the host shares goes over HTTP beside the socket (`/api/multiplayer/song`, with the phone's `X-Room-Key`), never through it.
- The StepMania noteskin and theme art are generated by scripts (see `docs/agents/trypt-mania-art.md`); never hand-edit the PNGs.
- The built-in chart and rooms server addresses are build secrets (`docs/agents/release.md`). Never print or commit them, in code, tests or docs.

### Workflow

1. Read the "Trypt Mania" invariants and the code that draws the screen you are changing.
2. A change to the rules of play changes the C++ and the Kotlin together, in the same order of operations, and runs both test sets. Change one and a run is judged differently on and off the phone.
3. A change to the CRT effect is checked in all three places it draws: over the whole app, over the lyrics only, and over the playfield. While it reshapes the whole app (a curve, a tilt, a frame or a zoom), taps are mapped through the tube (`tubeSource`), and while it curves the app the lyrics' own curve is set aside.
4. New user-facing text goes in all eight languages; `trypt_mania` stays untranslated. No look is named after where its shader came from, except CRT-Royale.

### Completion gates

- The mode's JVM tests pass: everything under the `glyph` packages (the `Glyph*Test`s, `StepManiaPackTest`, `StepManiaScoringTest`, `RoomProtocolTest`, `CrtPresetTest`, `GlyphTvTuningTest`) and `audio/stepmania` (`ChartQueueTest`, `ChartPaceTest`, `EnvelopeParityTest`, `RemoteStemAnalysisTest`, `StepManiaMapGeneratorTest`, …): `./gradlew :app:testDebugUnitTest --tests '*.glyph.*' --tests '*.audio.stepmania.*'` (35 classes at 1.9.4).
- The native engine test passes: `glyph/tests` under CTest (commands in `docs/agents/native-code.md`).
- A screen change is checked against its invariants on a device, in a light and a dark theme.

### Charting is on servers, never the phone

Charts are separated by [TryptMania Parser](https://github.com/tryptz/TryptMania-Parser) servers. A server under Settings › Connections is detected as `ApiService.STEMS` (its `/api/stems/info` answers `{success: true}`), and the probe records what it separates on, `cuda` or `cpu` (`ApiServer.stemDevice`); a server added before that learns it from its first song (`RemoteStemAnalysis.learnDevice`). Trypt Mania's **Fast** mode tries the GPU servers, then any that has not said, then the CPU ones; **Slow** goes to CPU servers only, since an unknown server may be a GPU and Slow must not bill one (`RemoteStemAnalysis.planFor`). The song file goes up; the drums' and each layer's envelope come back (`RemoteStemAnalysis.parse`), not stems. No server, or none that manages the song, and the chart fails with that said: there is no separator on the phone.

The phone does read the song itself for one thing: its whole-song tempo (`audio/tempo/SongTempo`, the main player's `TempoEstimator` over every second of the file, no separation), passed to `StemRhythmAnalyzer` as `octaveHint`. The drums' envelope hears hats as sharply as kicks and cannot tell half from double time; the hint picks the level, the drums still place the beat. The analyzer reads the envelope at its real rate (`TransientEnvelopeBuilder.hopsPerSecond`), which is 100 only when the sample rate divides by it.

The phone's separators were removed: ONNX Runtime with Qualcomm's QNN (the NPU and GPU backends, over 150 MB of native libraries), the model import and download code, and the built-in DSP separator. The server now runs those models. Do not bring a runtime back for a fallback; the fallback is the CPU server. `MonochromeApp` deletes the old model files (`stem-models`, `stem_npu_cache`) on start.

Charting is a line, `ChartQueue`, kept on disk and drained by one `StepManiaGenerationWorker`, with as many songs in flight as the server says it separates at once plus one uploading ahead, at most 43 (`StepManiaGenerationWorker.lanes`, held by `ChartPaceTest`). Generate joins the line; a folder heading's pill and "Chart every song without one" put many in at once, after `GlyphBatchDialog` shows each mode's time and cost (`ChartPace`, learned from the servers' own timings and `pricePerHour`/`idleSeconds`, never by waking one to ask). A song's failure is counted and the batch goes on. `ChartQueueTest` holds the rule that a song added as the worker stops still gets a worker.

The server's envelopes are a port of `TransientEnvelopeBuilder`, held to it by `stemsapi/envelope_parity.json`, which both repositories test against (`EnvelopeParityTest` here): change the builder and the server's port with it, regenerate the fixture there, and copy it here. `STEMS` is not a catalog, and neither is `MULTIPLAYER` (the rooms server): every `when` over `ApiService` gives them no search and no quality, and a `STEMS` pill says GPU or CPU.

Lyrics are no longer timed on a server (removed 2026-10-29, with the Parser's Whisper): word-timed lyrics come from the editor, and `TimedLyricsStore` keeps them, and the rows a server timed before, for good.

## Engineering Gates

- **Toolchain:** AGP, Gradle, Kotlin, KSP and Hilt move together, checked with a clean build. `android.builtInKotlin=false` and `android.newDsl=false` in `gradle.properties` are deliberate: resolve what they work around, don't just delete them.
- **Keep rules:** narrow one only with evidence from a release build, then exercise startup, playback, sign-in and deep links, Cast, Auto and saved data. A bare clone cannot show this: anything that assembles an APK needs the submodules.
- **Performance:** measure before optimizing, and record the scenario, device and build type.

## Known Review Targets

Defects and gaps that were there before your change, checked at 1.9.62 on 2026-12-24. Re-check one before acting on it, and give each its own change.

- **The theme validator fails.** `validate_theme_ranges.py` reports three problems: `lineAlign` and `softFocus` of `LyricsFxSettings` are missing from the skill's table, and `lineAlign` has no clamp bound and is not personal. It reads only 17 Player Glass presets: a preset that is a reference (Float, Clear) is covered by the unit tests alone.
- **No device tests.** There is no `androidTest` source set. `:baselineprofile` drives the app but asserts nothing.
- **CI runs no tests**, JVM or native, and builds without Trypt Mania's servers (`docs/agents/release.md`).
- **No baseline profile is committed** (`docs/agents/release.md`, Baseline profile).
- **Keep rules are package-wide.** `app/proguard-rules.pro` keeps all of `io.ktor` and `androidx.media3`. Its `io.appwrite` rule matches nothing: there is no such dependency.
- **Ten components are exported** in `AndroidManifest.xml`, and there is no record of their caller assumptions being reviewed.
- **Comments name the Studio's old places** ("Player Glass" tab, Settings › Interface), in `PlayerGlassSettings`, `LyricsFxSettings` and several UI files. The tabs are Player and UI panels.

**The "missing" ORDER BY indexes are measured and not worth adding.** Six list
queries plan as `SCAN … USE TEMP B-TREE FOR ORDER BY` — `favorite_tracks`,
`favorite_albums`, `favorite_artists` (`data/db/entity/Entities.kt`, no
`indices` at all), `user_playlists`, `downloaded_tracks` and `collections`.
The plan looks alarming and the fix does not pay. Measured against the real
schema (taken from the generated `MusicDatabase_Impl`) on SQLite 3.45: at 5,000
favourites an index on `addedAt` takes the query from 9.14 ms to 8.47 ms, and on
the 200–800 row tables it changes nothing. At 50,000 rows it is *slower* —
125.4 ms scanning, 143.9 ms through the index — because `SELECT *` via an index
scan does indirect row lookups where a table scan is sequential. Six indexes
plus a Room migration would buy under a millisecond, cost a write on every like,
download and playlist edit, and lose time on a large library. Do not add them
without a measurement that contradicts this one.

The same probe found where the time actually goes: `getAllTracks`
(`LocalMediaDao`) returns the whole library on every
emission and costs ~118 ms at 20,000 tracks *already using its index*, and
`searchTracks` is ~63 ms per search, a leading-`%` LIKE no index can
serve (it now matches `genre` too, so it is if anything slower). Neither is an
indexing problem; both are "return fewer rows" problems. Paging 3 has since
come in for the library's song list (`LocalMediaDao.pagedBy…`, through
`LocalMediaRepository.pagedTracks`), but `getAllTracks` is still there, and
its remaining caller takes the whole list: Trypt Mania's song list
(`glyph/data/GlyphSongRepository.kt`, through
`LocalMediaRepository.getAllTracks`). The search is not paged.
