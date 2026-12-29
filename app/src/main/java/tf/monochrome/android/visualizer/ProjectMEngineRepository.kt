package tf.monochrome.android.visualizer

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.domain.model.VisualizerEnginePhase
import tf.monochrome.android.domain.model.VisualizerEngineStatus
import tf.monochrome.android.domain.model.VisualizerPreset

@Singleton
class ProjectMEngineRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: PreferencesManager,
    val audioBus: ProjectMAudioBus,
    private val assetInstaller: ProjectMAssetInstaller,
    private val presetCatalog: ProjectMPresetCatalog,
    private val outputSync: tf.monochrome.android.audio.sync.OutputSyncRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val engineLock = Any()
    private val nativeBridge = ProjectMNativeBridge()

    // Start in FALLBACK even when the native library is loaded: presets are
    // installed lazily on first visualizer use, and reporting READY before
    // they exist would let a GL surface attach and block its render thread
    // on the install.
    private val _engineStatus = MutableStateFlow(
        VisualizerEngineStatus(
            phase = VisualizerEnginePhase.FALLBACK,
            nativeLibraryLoaded = ProjectMNativeBridge.isLibraryLoaded,
            message = if (ProjectMNativeBridge.isLibraryLoaded) {
                "projectM idle. Presets load when the visualizer opens."
            } else {
                "Native projectM bridge unavailable. Using fallback visualizer."
            }
        )
    )
    val engineStatus: StateFlow<VisualizerEngineStatus> = _engineStatus.asStateFlow()

    private val _presets = MutableStateFlow<List<VisualizerPreset>>(emptyList())
    val presets: StateFlow<List<VisualizerPreset>> = _presets.asStateFlow()

    private val _currentPreset = MutableStateFlow<VisualizerPreset?>(null)

    /**
     * The preset to open the next surface on instead of the preferred one: the
     * one showing when the screen turned off under the visualizer, which
     * comes back as it was. Under [engineLock].
     */
    private var resumePresetId: String? = null
    val currentPreset: StateFlow<VisualizerPreset?> = _currentPreset.asStateFlow()

    /**
     * Where Previous goes.
     *
     * Recorded from the main thread ([selectPreset]) and from the GL thread
     * (the Next branch of [applyPendingGlWorkLocked], which holds engineLock).
     * [PresetHistory] takes its own lock rather than borrowing engineLock —
     * the deadlock note on [requestPresetOnGlThread] is reason enough not to
     * hold that one any wider than it already is.
     */
    private val presetHistory = PresetHistory()

    private val _canGoToPreviousPreset = MutableStateFlow(false)
    /** Whether [previousPreset] has anywhere to go — drives the button's enabled state. */
    val canGoToPreviousPreset: StateFlow<Boolean> = _canGoToPreviousPreset.asStateFlow()

    private val _rotationMode = MutableStateFlow(PresetRotationMode.Default)
    val rotationMode: StateFlow<PresetRotationMode> = _rotationMode.asStateFlow()

    /**
     * The mode to return to when rotation is switched back on from the player's
     * chip, which is a two-state control over a three-state setting. Without it
     * a listener who chose "each track" in Settings would silently land on the
     * timer the first time they used the chip.
     */
    private var lastRotatingMode: PresetRotationMode = PresetRotationMode.Default

    private val _engineEnabled = MutableStateFlow(true)
    val engineEnabled: StateFlow<Boolean> = _engineEnabled.asStateFlow()

    private val _favoritePresetIds = MutableStateFlow<Set<String>>(emptySet())
    val favoritePresetIds: StateFlow<Set<String>> = _favoritePresetIds.asStateFlow()

    /**
     * Presets that are never loaded, by id: the ones the host scan found
     * crashing projectM ([KnownCrashPresets]) and any this device has crashed
     * on. The browser shows them flagged; the playlist does not contain them.
     */
    private val _flaggedPresetIds = MutableStateFlow<Set<String>>(emptySet())
    val flaggedPresetIds: StateFlow<Set<String>> = _flaggedPresetIds.asStateFlow()

    private val _deviceFlaggedCount = MutableStateFlow(0)
    /** How many presets this device has flagged itself, for Settings' reset row. */
    val deviceFlaggedCount: StateFlow<Int> = _deviceFlaggedCount.asStateFlow()

    /** This device's own crash flags, as preset-relative paths. Guarded by engineLock. */
    private var deviceCrashedPresets: Set<String> = emptySet()

    private val crashGuard = PresetCrashGuard(context, File(context.filesDir, "projectm/active-preset"))

    private val _resolution = MutableStateFlow(VISUALIZER_RESOLUTION_NATIVE)
    /**
     * The Resolution setting in percent, for the views: they size their surface by it
     * ([visualizerRenderSize]), and projectM draws at the size of the surface.
     */
    val resolution: StateFlow<Int> = _resolution.asStateFlow()

    private val _drawnSize = MutableStateFlow<VisualizerRenderSize?>(null)
    /** The size projectM is drawing at now, for the reading beside the FPS, or null with no engine up. */
    val drawnSize: StateFlow<VisualizerRenderSize?> = _drawnSize.asStateFlow()

    private val _currentFps = MutableStateFlow(0)
    val currentFps: StateFlow<Int> = _currentFps.asStateFlow()

    private var installedAssets: InstalledProjectMAssets? = null
    // Built on installation. Resolving every catalog path as a File on each
    // shuffle used to allocate thousands of objects under the render lock.
    private var presetsByPath: Map<String, VisualizerPreset> = emptyMap()
    @Volatile private var presetsById: Map<String, VisualizerPreset> = emptyMap()
    private var meshX: Int = 32
    private var meshY: Int = 24
    private var squareCanvas: Boolean = true
    @Volatile var vsyncEnabled: Boolean = true
        private set
    /** Whether the ambient overlay waits for its last frame to be seen ([UnseenFrames]). */
    @Volatile var skipUnseenFrames: Boolean = true
        private set
    private var preferredPresetId: String? = null

    /**
     * The preset showing was picked from the favourites, so what follows it
     * comes from them too, until one is picked from anywhere else.
     */
    @Volatile private var fromFavorites = false
    private var beatSensitivity: Int = 50
    private var brightness: Int = 80
    private var rotationSeconds: Int = 20
    @Volatile private var requestedPause = false
    private var playbackPaused: Boolean = false

    /**
     * Set when a new surface attaches: its first frame is drawn even while
     * paused. A paused engine freezes on its last frame, but a new surface
     * has none, so freezing there left it showing nothing, the cover alone.
     */
    private var firstFrameOnSurface: Boolean = false

    // The views with a GL surface attached, by identity. Only the most recent
    // onSurfaceAttached call owns the native bridge. A set rather than a
    // count: a view whose EGL context was lost attaches again without having
    // detached, and a count drifted up there and never came back to zero, so
    // the audio feed and the engine's GPU memory outlived every visualizer.
    // Guarded by engineLock.
    private val attachedSurfaces: MutableSet<Any> =
        java.util.Collections.newSetFromMap(java.util.IdentityHashMap())
    private var nativeInitialized: Boolean = false

    // Work that has to happen with the GL context current, asked for from a
    // thread that does not have one. Switching a preset compiles its shaders,
    // and resizing the mesh reallocates against the context; called straight
    // from the settings observers on the main thread they do nothing at all,
    // which is why choosing a preset used to take effect only after the
    // visualizer was closed and reopened and the engine rebuilt on the render
    // thread. Both are drained at the top of renderFrame instead.
    //
    // Guarded by engineLock, which renderFrame already holds, so draining costs
    // one field read per frame.
    private var pendingPreset: PendingPresetRequest? = null
    private var pendingQuality: Boolean = false

    // The setting was turned off while an engine was live. Freeing it from the
    // settings observer, which has no GL context current, made projectM's
    // glDelete calls no-ops: its render targets, textures and shaders stayed
    // in the preserved EGL context, again on every toggle. So the release
    // waits here for the render thread, like the preset and quality above.
    // Guarded by engineLock.
    private var pendingRelease: Boolean = false

    // Set by the GLSurfaceView so a change made while paused still gets a frame
    // to appear on: the view drops to RENDERMODE_WHEN_DIRTY when playback
    // stops, and without a nudge the queued preset would sit until something
    // else asked to draw.
    //
    // Keyed by owner rather than a bare lambda: the ambient overlay's TextureView
    // and the hero's GLSurfaceView are never alive at the same time, but their
    // teardowns are not atomic — the overlay's render thread can outlive its
    // view by up to the 2s join timeout, and a bare set/clear let whichever
    // teardown ran last clobber the other view's freshly registered trigger
    // (or leave a dead lambda behind that a preset change would poke). With
    // owners, a clear from a view that no longer owns the slot is a no-op.
    private val triggerLock = Any()
    private var requestRenderOwner: Any? = null
    @Volatile private var requestRender: (() -> Unit)? = null

    // Accessed under engineLock. Waiting happens outside the lock on each GL thread.
    private val timing = VisualizerTiming()

    /** Due audio straight on to projectM, one frame at a time as before; made once. */
    private val pcmSink = ProjectMAudioBus.FrameSink { samples, count, channels, rate, _ ->
        nativeBridge.pushPcm(samples, count, channels, rate)
    }

    // Preset installation/loading runs on its own minimum-priority thread so a
    // first-run extraction of the bundled preset archive can never starve the
    // shared IO dispatcher (Room, DataStore, Coil, session restore).
    private val installDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "projectm-install").apply { priority = Thread.MIN_PRIORITY }
    }.asCoroutineDispatcher()
    private val prepareRequested = AtomicBoolean(false)

    init {
        observePreferences()
    }

    /**
     * Kick off asset installation + engine preparation in the background if it
     * hasn't happened yet. Called from the visualizer UI entry points; cheap and
     * idempotent, so callers can invoke it unconditionally. Nothing runs at app
     * startup — first launch stays free of the ~130 MB preset install.
     */
    fun requestPrepare() {
        if (installedAssets != null) return
        if (!prepareRequested.compareAndSet(false, true)) return
        scope.launch(installDispatcher) {
            try {
                prepareEngine()
            } finally {
                // Allow a retry from the UI if the install failed (ERROR phase).
                prepareRequested.set(false)
            }
        }
    }

    private fun observePreferences() {
        scope.launch {
            preferences.visualizerEngineEnabled.collectLatest { enabled ->
                _engineEnabled.value = enabled
                synchronized(engineLock) { syncAudioSubscriptionLocked() }
                // Invoked outside the lock, as requestPresetOnGlThread explains.
                val trigger = synchronized(engineLock) {
                    // Back on before the render thread got to it: the engine
                    // is still whole, so keep it.
                    pendingRelease = !enabled && nativeInitialized
                    if (pendingRelease) requestRender else null
                }
                trigger?.invoke()
                synchronized(engineLock) {
                    if (!enabled) {
                        updateStatus(
                            phase = VisualizerEnginePhase.FALLBACK,
                            message = "projectM disabled in settings. Showing fallback visualizer."
                        )
                    } else if (ProjectMNativeBridge.isLibraryLoaded) {
                        updateStatus(
                            phase = if (nativeInitialized) VisualizerEnginePhase.READY else _engineStatus.value.phase,
                            message = "projectM enabled and ready."
                        )
                    }
                }
            }
        }
        // Seeded from storage, not from the last time the setting happened to
        // pass through this process. Off is a mode the chip can write, and once
        // it has, nothing rotating arrives here again -- so a field that only
        // learns from the collector below is back at its default on the next
        // launch, and the chip then restores the wrong thing.
        scope.launch {
            preferences.visualizerPresetRotationLast.collectLatest { remembered ->
                lastRotatingMode = remembered
            }
        }
        scope.launch {
            preferences.visualizerPresetRotationMode.collectLatest { mode ->
                _rotationMode.value = mode
                if (mode.isRotating) lastRotatingMode = mode
                synchronized(engineLock) {
                    if (nativeInitialized) applyRotationLocked()
                }
            }
        }
        scope.launch {
            preferences.visualizerPresetId.collectLatest { presetId ->
                preferredPresetId = presetId
                val selected = presetId?.let { presetsById[it] }
                    ?.takeUnless { it.id in _flaggedPresetIds.value }
                if (selected != null) {
                    _currentPreset.value = selected
                    requestPresetOnGlThread(PendingPresetRequest.Select(selected))
                }
            }
        }
        scope.launch {
            preferences.visualizerResolution.collectLatest { percent ->
                _resolution.value = percent
            }
        }
        scope.launch {
            preferences.visualizerMeshX.collectLatest { x ->
                meshX = x
                requestQualityOnGlThread()
            }
        }
        scope.launch {
            preferences.visualizerMeshY.collectLatest { y ->
                meshY = y
                requestQualityOnGlThread()
            }
        }
        scope.launch {
            preferences.visualizerSquareCanvas.collectLatest { square ->
                squareCanvas = square
                requestQualityOnGlThread()
            }
        }
        scope.launch {
            // Straight to the bus rather than through the engine: the delay is a
            // property of the audio reaching the visualizer, and it applies just
            // as much before the native engine exists as after. It is the
            // output's own (Settings › Audio › Bluetooth sync), as the lyrics'.
            outputSync.delayMs.collectLatest { ms ->
                audioBus.setDelayMs(ms)
            }
        }
        scope.launch {
            preferences.visualizerSkipUnseen.collectLatest { skip -> skipUnseenFrames = skip }
        }
        scope.launch {
            preferences.visualizerVsyncEnabled.collectLatest { enabled ->
                vsyncEnabled = enabled
            }
        }
        scope.launch {
            preferences.visualizerSensitivity.collectLatest { value ->
                beatSensitivity = value
                synchronized(engineLock) {
                    if (nativeInitialized) nativeBridge.setBeatSensitivity(value)
                }
            }
        }
        scope.launch {
            preferences.visualizerBrightness.collectLatest { value ->
                brightness = value
                synchronized(engineLock) {
                    if (nativeInitialized) nativeBridge.setBrightness(value)
                }
            }
        }
        scope.launch {
            preferences.visualizerRotationSeconds.collectLatest { seconds ->
                rotationSeconds = seconds
                synchronized(engineLock) {
                    if (nativeInitialized) applyRotationLocked()
                }
            }
        }
        scope.launch {
            preferences.visualizerFavoritePresets.collectLatest { ids ->
                _favoritePresetIds.value = ids
                applyScope()
            }
        }
        scope.launch {
            preferences.visualizerFromFavorites.collectLatest { favorites ->
                fromFavorites = favorites
                applyScope()
            }
        }
    }

    fun prepareEngine() {
        synchronized(engineLock) {
            if (!_engineEnabled.value || !ProjectMNativeBridge.isLibraryLoaded) return
            ensureAssetsLocked()
        }
    }

    /** Whether this holds the audio bus: see [syncAudioSubscriptionLocked]. */
    private var heldAudioSubscription = false

    /**
     * Holds the audio bus exactly while something can show what it carries:
     * the engine on in settings **and** a visualizer surface attached. The
     * audio render thread skips its per-frame PCM→float conversion whenever
     * nobody holds it.
     *
     * It used to be held for as long as the engine was on, so with no
     * visualizer anywhere on screen — another page, the app in the background,
     * the phone locked — every audio buffer was still converted for nobody.
     * Only the bookkeeping moved: the realtime callback is the same.
     */
    private fun syncAudioSubscriptionLocked() {
        val want = _engineEnabled.value && attachedSurfaces.isNotEmpty()
        if (want && !heldAudioSubscription) {
            audioBus.acquire()
            heldAudioSubscription = true
        } else if (!want && heldAudioSubscription) {
            audioBus.release()
            heldAudioSubscription = false
        }
    }

    /**
     * Called from the GL thread when a new surface is ready, by [owner], the
     * view it belongs to. Releases any existing native instance first (since
     * it's tied to the previous EGL context), then re-initializes on the
     * current GL thread. A second call from the same owner without a detach
     * between (its context was lost and made again) re-initializes the same
     * way and still counts as one surface.
     */
    fun onSurfaceAttached(owner: Any, width: Int, height: Int) {
        synchronized(engineLock) {
            attachedSurfaces.add(owner)
            syncAudioSubscriptionLocked()

            if (!_engineEnabled.value || !ProjectMNativeBridge.isLibraryLoaded) {
                updateStatus(
                    phase = VisualizerEnginePhase.FALLBACK,
                    message = "Fallback visualizer active."
                )
                return
            }

            ensureAssetsLocked()
            val assets = installedAssets ?: return

            // Always release + re-create when a new GL surface attaches.
            // The old EGL context is gone; the native handle is invalid.
            releaseNativeLocked()

            val excluded = flaggedRelativePathsLocked().map { File(assets.presetDir, it).absolutePath }
            val initialized = nativeBridge.initialize(
                assets.rootDir.absolutePath, width, height, meshX, meshY,
                excludedPresets = excluded,
                crashSentinel = crashGuard.sentinel,
            )
            if (!initialized) {
                updateStatus(
                    phase = VisualizerEnginePhase.ERROR,
                    message = "projectM failed to initialize. Showing fallback visualizer."
                )
                return
            }

            nativeInitialized = true
            _drawnSize.value = VisualizerRenderSize(width, height)
            // A new native instance starts playing; it is told what the
            // engine already knows, and draws its first frame regardless.
            playbackPaused = requestedPause
            nativeBridge.setPaused(playbackPaused)
            firstFrameOnSurface = true
            resetTimingLocked()
            nativeBridge.configureQuality(meshX, meshY, squareCanvas)
            nativeBridge.setPresetShuffleEnabled(_rotationMode.value.isRotating)
            nativeBridge.setBeatSensitivity(beatSensitivity)
            nativeBridge.setBrightness(brightness)
            applyRotationLocked()
            applyScopeLocked()
            applyPreferredPresetLocked()
            updateStatus(
                phase = VisualizerEnginePhase.READY,
                message = "projectM surface ready."
            )
        }
    }

    /**
     * Lets a view ask for a frame. Keyed by [owner] so teardowns racing each
     * other cannot clobber the other view's trigger — see the field block
     * above for the failure this removes.
     */
    fun setRenderTrigger(owner: Any, trigger: () -> Unit) {
        synchronized(triggerLock) {
            requestRenderOwner = owner
            requestRender = trigger
        }
    }

    /**
     * Clears the trigger only when [owner] is the one that set it. A view
     * clearing someone else's registration is a no-op.
     */
    fun clearRenderTrigger(owner: Any) {
        synchronized(triggerLock) {
            if (requestRenderOwner === owner) {
                requestRenderOwner = null
                requestRender = null
            }
        }
    }

    fun onSurfaceResized(width: Int, height: Int) {
        synchronized(engineLock) {
            if (nativeInitialized) {
                nativeBridge.resize(width, height)
                _drawnSize.value = VisualizerRenderSize(width, height)
                firstFrameOnSurface = true
            }
        }
    }

    /**
     * Called from the GL thread, with the context still current, when
     * [owner]'s surface is about to be destroyed: the view going away, or the
     * screen turning off under it. The last one out releases the engine, so
     * its GPU memory and the audio feed stop with the picture. With
     * [resumeWhereLeft] (the screen off, the view still there) the next
     * surface opens on the preset showing now.
     */
    fun onSurfaceDetached(owner: Any, resumeWhereLeft: Boolean = false) {
        synchronized(engineLock) {
            if (!attachedSurfaces.remove(owner)) return
            syncAudioSubscriptionLocked()
            if (attachedSurfaces.isEmpty()) {
                resumePresetId = if (resumeWhereLeft) _currentPreset.value?.id else null
                releaseNativeLocked()
                updateStatus(
                    phase = if (ProjectMNativeBridge.isLibraryLoaded && _engineEnabled.value) {
                        VisualizerEnginePhase.READY
                    } else {
                        VisualizerEnginePhase.FALLBACK
                    },
                    message = if (_engineEnabled.value) {
                        "projectM ready for the next visualizer session."
                    } else {
                        "Fallback visualizer active."
                    }
                )
            }
        }
    }

    /**
     * The overlay can reuse a captured frame. GLSurfaceView must fill every
     * buffer it swaps, including explicit redraws in WHEN_DIRTY mode.
     * [target] is the framebuffer to draw into, 0 for the surface.
     */
    fun renderFrame(frameTimeNanos: Long, requireFreshFrame: Boolean = false, target: Int = 0): Boolean {
        synchronized(engineLock) {
            if (pendingRelease) {
                releaseNativeLocked()
                return false
            }
            if (!_engineEnabled.value || !nativeInitialized) return false
            val paused = requestedPause
            if (paused != playbackPaused) {
                playbackPaused = paused
                resetTimingLocked()
                nativeBridge.setPaused(paused)
            }
            val changed = applyPendingGlWorkLocked()
            val redraw = firstFrameOnSurface || changed || requireFreshFrame
            if (playbackPaused && !redraw) return false
            if (!playbackPaused) audioBus.drainDue(pcmSink)
            val drew = nativeBridge.renderFrame(frameTimeNanos, drawWhilePaused = playbackPaused && redraw, target = target)
            if (!drew) return false

            firstFrameOnSurface = false
            if (_engineStatus.value.phase != VisualizerEnginePhase.ACTIVE) {
                updateStatus(
                    phase = VisualizerEnginePhase.ACTIVE,
                    message = "projectM rendering bundled presets."
                )
            }
            if (!playbackPaused) {
                val measured = timing.drawn(frameTimeNanos)
                if (measured > 0) {
                    _currentFps.value = measured
                    nativeBridge.reportMeasuredFps(measured)
                }
            }
            return true
        }
    }

    private fun resetTimingLocked() {
        timing.reset()
        _currentFps.value = 0
    }

    // View updates run on main, sometimes while the GL thread is compiling
    // the initial preset. Let that thread apply the latest playback state.
    fun setPlaybackPaused(paused: Boolean) {
        requestedPause = paused
    }

    /**
     * Advance to the next preset in the playlist.
     *
     * Queued rather than run here for the same reason selectPreset is: this is
     * called from the overlay's Next button and from the player listener when a
     * track changes with per-track rotation on, both on the main thread, and
     * loading a preset needs the GL context.
     *
     * Dropped outright when there is no engine, which is the difference between
     * this and [selectPreset]. The player listener calls this on every track
     * change whether or not a surface exists, and a request queued against a
     * dead engine is not waiting for one -- it is waiting to happen at the
     * worst possible moment. Without this guard: close the visualizer, skip a
     * track, reopen it, and `applyPreferredPresetLocked` restores the stored
     * preset only for the first frame to drain a stale Next and advance
     * straight off it. A Select survives being queued because it names what to
     * show; a Next only says "not this one", and by the time an engine exists,
     * "this one" is something else.
     */
    fun nextPreset(randomOnce: Boolean = false) {
        requestPresetOnGlThread(PendingPresetRequest.Next(randomOnce))
    }

    /** [fromFavorites] when it was tapped in the browser's favourites list. */
    fun selectPreset(preset: VisualizerPreset, fromFavorites: Boolean) {
        if (preset.id in _flaggedPresetIds.value) return
        this.fromFavorites = fromFavorites
        scope.launch { preferences.setVisualizerFromFavorites(fromFavorites) }
        applyScope()
        applyPreset(preset, recordHistory = true)
    }

    /**
     * Forgets the presets this device flagged itself. The shipped list stays.
     * The playlist is built when the engine starts, so they come back into
     * rotation the next time the visualizer opens.
     */
    fun clearDeviceCrashFlags() {
        synchronized(engineLock) {
            deviceCrashedPresets = emptySet()
            refreshFlagsLocked()
        }
        scope.launch { preferences.clearVisualizerCrashedPresets() }
    }

    /**
     * Step back to the preset before this one.
     *
     * Pops [presetHistory] rather than walking [presets] backwards, so it
     * returns you to what you were actually watching even with shuffle on.
     * A no-op with nothing to go back to — [canGoToPreviousPreset] says so, so
     * the button can be disabled rather than silently doing nothing.
     *
     * Among the favourites it is the one before in their list instead, as Next
     * is the one after.
     */
    fun previousPreset() {
        if (scopedPresets().isNotEmpty()) {
            requestPresetOnGlThread(PendingPresetRequest.PreviousFavorite)
            return
        }
        val target = presetHistory.back()
        refreshCanGoBack()
        if (target == null) return
        // recordHistory = false: walking back must not push the preset we are
        // leaving, or Previous would bounce between two presets forever.
        applyPreset(target, recordHistory = false)
    }

    private fun applyPreset(preset: VisualizerPreset, recordHistory: Boolean) {
        if (recordHistory) rememberOutgoingPreset(_currentPreset.value, preset)
        preferredPresetId = preset.id
        _currentPreset.value = preset
        scope.launch {
            preferences.setVisualizerPresetId(preset.id)
        }
        requestPresetOnGlThread(PendingPresetRequest.Select(preset))
    }

    /** The favourites as the browser lists them, while the listener is among them; else empty. */
    private fun scopedPresets(): List<VisualizerPreset> {
        if (!fromFavorites) return emptyList()
        val favorites = _favoritePresetIds.value
        val flagged = _flaggedPresetIds.value
        return _presets.value.filter { it.id in favorites && it.id !in flagged }
    }

    private fun applyScope() {
        synchronized(engineLock) { applyScopeLocked() }
        refreshCanGoBack()
    }

    private fun applyScopeLocked() {
        if (nativeInitialized) nativeBridge.setScope(scopedPresets().map(::resolveAbsolutePresetPath))
    }

    private fun refreshCanGoBack() {
        _canGoToPreviousPreset.value = presetHistory.canGoBack() || scopedPresets().isNotEmpty()
    }

    private fun rememberOutgoingPreset(outgoing: VisualizerPreset?, incoming: VisualizerPreset?) {
        presetHistory.record(outgoing, incoming)
        refreshCanGoBack()
    }

    /**
     * The player's own on/off for rotation, from the chip over the visualizer.
     *
     * Two states over a three-state setting, so turning it back on restores
     * whichever rotating mode was last chosen rather than assuming the timer.
     */
    fun setRotationEnabled(enabled: Boolean) {
        val mode = PresetRotationMode.toggled(enabled, lastRotatingMode)
        scope.launch { preferences.setVisualizerPresetRotationMode(mode) }
    }

    fun toggleFavoritePreset(presetId: String) {
        scope.launch {
            preferences.toggleVisualizerFavoritePreset(presetId)
        }
    }

    fun touch(x: Float, y: Float, pressure: Int, touchType: Int) {
        synchronized(engineLock) {
            if (nativeInitialized) nativeBridge.touch(x, y, pressure, touchType)
        }
    }

    fun touchDrag(x: Float, y: Float, pressure: Int) {
        synchronized(engineLock) {
            if (nativeInitialized) nativeBridge.touchDrag(x, y, pressure)
        }
    }

    fun touchDestroy(x: Float, y: Float) {
        synchronized(engineLock) {
            if (nativeInitialized) nativeBridge.touchDestroy(x, y)
        }
    }

    fun touchDestroyAll() {
        synchronized(engineLock) {
            if (nativeInitialized) nativeBridge.touchDestroyAll()
        }
    }

    fun reportAudioTapFailure(message: String) {
        updateStatus(
            phase = VisualizerEnginePhase.FALLBACK,
            message = message
        )
    }

    // ─── Private helpers ────────────────────────────────────────────────

    private fun releaseNativeLocked() {
        if (nativeInitialized) {
            nativeBridge.release()
            resetTimingLocked()
            nativeInitialized = false
            _drawnSize.value = null
        }
        // Queued against an engine that no longer exists. The preset is not
        // lost: preferredPresetId still holds it, and applyPreferredPresetLocked
        // re-applies it when the next surface attaches.
        pendingPreset = null
        pendingQuality = false
        pendingRelease = false
    }

    private fun ensureAssetsLocked() {
        if (installedAssets != null) return
        updateStatus(
            phase = VisualizerEnginePhase.INSTALLING,
            message = "Installing bundled projectM presets."
        )
        runCatching {
            val assets = assetInstaller.ensureInstalled()
            val presets = presetCatalog.load(assets.catalogFile)
            presetsByPath = presets.associateBy { it.filePath }
            presetsById = presets.associateBy { it.id }
            installedAssets = assets
            _presets.value = presets
            loadCrashFlagsLocked(assets)
            val flagged = _flaggedPresetIds.value
            _currentPreset.value = preferredPresetId?.let { id ->
                presetsById[id]
            }?.takeUnless { it.id in flagged } ?: presets.firstOrNull { it.id !in flagged }
            refreshCanGoBack()
            Log.d(TAG, "Loaded ${presets.size} presets from catalog")
            updateStatus(
                phase = VisualizerEnginePhase.READY,
                message = "Bundled projectM presets ready.",
                assetRoot = assets.rootDir.absolutePath,
                assetVersion = assets.version
            )
        }.onFailure { error ->
            Log.e(TAG, "Failed to install projectM assets", error)
            updateStatus(
                phase = VisualizerEnginePhase.ERROR,
                message = "projectM assets failed to install: ${error.message ?: "unknown error"}"
            )
        }
    }

    /**
     * A preset change waiting for the render thread.
     *
     * One field rather than a flag per kind, so the newest request wins instead
     * of a queued Next and a queued Select both landing on the same frame in
     * whatever order the drain happens to check them.
     */
    private sealed interface PendingPresetRequest {
        /** A preset chosen by name, from the browser or a restored preference. */
        data class Select(val preset: VisualizerPreset) : PendingPresetRequest

        /** An explicit shuffle overrides the playlist order for this move only. */
        data class Next(val randomOnce: Boolean) : PendingPresetRequest

        /** Back one in the favourites' own order. */
        data object PreviousFavorite : PendingPresetRequest
    }

    /**
     * Runs the work that was waiting for a GL context. Returns whether anything
     * was applied, so the caller knows this frame has something new to show.
     */
    private fun applyPendingGlWorkLocked(): Boolean {
        var applied = false
        pendingPreset?.let { request ->
            pendingPreset = null
            applied = when (request) {
                // A false here means the path is not in the playlist -- a preset
                // gone since it was chosen. Left alone deliberately: the caller
                // has already shown it as selected, and the alternative,
                // advancing the playlist, would answer a failed request by
                // displaying some third preset nobody asked for.
                is PendingPresetRequest.Select ->
                    nativeBridge.setPreset(resolveAbsolutePresetPath(request.preset))

                // Next only knows which preset it landed on after it has moved,
                // so unlike Select the exposed state and the stored preference
                // are settled here rather than by the caller.
                is PendingPresetRequest.Next -> {
                    val started = System.nanoTime()
                    val path = nativeBridge.nextPreset(request.randomOnce)
                    Log.d(TAG, "advance: randomOnce=${request.randomOnce}, loaded=${path != null}, " +
                        "switchMs=${(System.nanoTime() - started) / 1_000_000}")
                    if (path != null) {
                        // Captured before the move, so Previous undoes a Next.
                        val outgoing = _currentPreset.value
                        updateCurrentPresetFromPathLocked(path)
                        rememberOutgoingPreset(outgoing, _currentPreset.value)
                        val id = _currentPreset.value?.id
                        scope.launch { preferences.setVisualizerPresetId(id) }
                    }
                    path != null
                }

                // Not recorded: walking back is not a step to go back from.
                PendingPresetRequest.PreviousFavorite -> {
                    val path = nativeBridge.previousInScope()
                    if (path != null) {
                        updateCurrentPresetFromPathLocked(path)
                        val id = _currentPreset.value?.id
                        scope.launch { preferences.setVisualizerPresetId(id) }
                    }
                    path != null
                }
            }
        }
        if (pendingQuality) {
            pendingQuality = false
            nativeBridge.configureQuality(meshX, meshY, squareCanvas)
            applied = true
        }
        return applied
    }

    /**
     * Hands [preset] to the render thread and asks for a frame to show it on.
     *
     * The trigger is captured under the lock but invoked outside it on purpose.
     * GLSurfaceView.requestRender takes its own monitor, and the render thread
     * takes engineLock while holding that one -- calling in while holding
     * engineLock is the other half of a deadlock.
     */
    private fun requestPresetOnGlThread(request: PendingPresetRequest) {
        val trigger = synchronized(engineLock) {
            if (request !is PendingPresetRequest.Select && !nativeInitialized) return
            pendingPreset = request
            if (nativeInitialized) requestRender else null
        }
        trigger?.invoke()
    }

    private fun requestQualityOnGlThread() {
        val trigger = synchronized(engineLock) {
            pendingQuality = true
            if (nativeInitialized) requestRender else null
        }
        trigger?.invoke()
    }

    /**
     * Once per process, before the first engine: judges the sentinel the last
     * process may have left, and reads this device's flags.
     *
     * Read blocking, unlike every other preference here, because the playlist
     * is built from them the moment a surface attaches. A collector would race
     * that, and losing the race means loading the very preset that crashed.
     * This runs on the install thread or the GL thread, never the main one.
     */
    private fun loadCrashFlagsLocked(assets: InstalledProjectMAssets) {
        val stored = runBlocking { preferences.visualizerCrashedPresets.first() }
        val crashed = crashGuard.takeCrashedPreset()?.let { absolute ->
            File(absolute).relativeToOrNull(assets.presetDir)?.invariantSeparatorsPath
        }
        deviceCrashedPresets = if (crashed != null) stored + crashed else stored
        if (crashed != null && crashed !in stored) {
            scope.launch { preferences.addVisualizerCrashedPreset(crashed) }
        }
        refreshFlagsLocked()
    }

    private fun flaggedRelativePathsLocked(): Set<String> = KnownCrashPresets.paths + deviceCrashedPresets

    private fun refreshFlagsLocked() {
        val flagged = flaggedRelativePathsLocked()
        _flaggedPresetIds.value = _presets.value
            .filter { it.filePath.removePrefix(PRESET_DIR_PREFIX) in flagged }
            .mapTo(HashSet()) { it.id }
        _deviceFlaggedCount.value = deviceCrashedPresets.size
        if (_currentPreset.value?.id in _flaggedPresetIds.value) {
            _currentPreset.value = null
        }
    }

    private fun applyPreferredPresetLocked() {
        val presets = _presets.value
        if (presets.isEmpty()) return
        val flagged = _flaggedPresetIds.value
        val resume = resumePresetId
        resumePresetId = null
        val selected = (resume ?: preferredPresetId)?.let { id ->
            presetsById[id]
        }?.takeUnless { it.id in flagged } ?: presets.firstOrNull { it.id !in flagged } ?: return
        if (nativeBridge.setPreset(resolveAbsolutePresetPath(selected))) {
            _currentPreset.value = selected
        } else {
            val currentPath = nativeBridge.nextPreset()
            updateCurrentPresetFromPathLocked(currentPath)
        }
    }

    private fun applyRotationLocked() {
        val mode = _rotationMode.value
        val seconds = rotationSeconds.coerceIn(5, 120)
        // Random order whenever anything is choosing for you. Walking ten
        // thousand presets in turn is not an order anybody wanted.
        nativeBridge.setPresetShuffleEnabled(mode.isRotating)
        nativeBridge.configurePresetDuration(seconds)
        // Last, and after the duration: setting a duration is what the timer
        // being on looks like, so the lock has to be re-asserted behind it.
        nativeBridge.setPresetRotationEnabled(mode == PresetRotationMode.Timer)
    }

    private fun updateCurrentPresetFromPathLocked(path: String?) {
        val root = installedAssets?.rootDir ?: return
        val relativePath = path?.removePrefix(root.absolutePath + File.separator) ?: return
        _currentPreset.value = presetsByPath[relativePath]
    }

    private fun resolveAbsolutePresetPath(preset: VisualizerPreset): String {
        val assets = installedAssets ?: assetInstaller.ensureInstalled().also { installedAssets = it }
        return File(assets.rootDir, preset.filePath).absolutePath
    }

    private fun updateStatus(
        phase: VisualizerEnginePhase,
        message: String,
        assetRoot: String? = _engineStatus.value.assetRoot,
        assetVersion: String = _engineStatus.value.assetVersion
    ) {
        _engineStatus.value = VisualizerEngineStatus(
            phase = phase,
            nativeLibraryLoaded = ProjectMNativeBridge.isLibraryLoaded,
            assetVersion = assetVersion,
            message = message,
            assetRoot = assetRoot
        )
    }

    companion object {
        private const val TAG = "ProjectMEngineRepository"
        /** Catalog file paths start here; [KnownCrashPresets] is relative to it. */
        private const val PRESET_DIR_PREFIX = "presets/"
    }
}
