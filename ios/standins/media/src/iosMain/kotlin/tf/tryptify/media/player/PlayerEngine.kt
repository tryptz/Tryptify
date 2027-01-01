package tf.tryptify.media.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.StreamTitle
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.Log
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import java.nio.ByteBuffer
import java.nio.ByteOrder
import platform.Foundation.dateWithTimeIntervalSinceNow
import tf.tryptify.media.PcmFormat
import tf.tryptify.media.PcmSource
import kotlin.math.max

/** A song on its way to the playback thread. */
internal class QueuedSource(val entry: PlaylistEntry, val source: MediaSource)

/**
 * The playback thread's half of the player: Media3's ExoPlayerImplInternal for
 * one kind of track. It keeps a chain of songs, the first heard, the next ones
 * loading; reads the sound of one after another into the app's sink; and moves
 * the position by the sink's clock.
 *
 * Time is counted three ways. A song's own time starts at 0. The player's
 * running time goes on from song to song, so the sink never sees it jump back:
 * a song's offset turns one into the other. The sink's clock says which moment
 * of the running time is being heard.
 */
internal class PlayerEngine(
    private val sink: AudioSink,
    private val loadControl: LoadControl,
    name: String,
    private val listener: Listener,
) {
    /** All of it is called on the playback thread. */
    interface Listener {
        fun onUpdate(update: InfoUpdate)
        fun onAudioEnabled()
        fun onDecoder(name: String, tookMs: Long)
        fun onInputFormat(format: Format)
        fun onPositionAdvancing(playoutStartMs: Long)
        fun onUnderrun(bufferSize: Int, bufferSizeMs: Long, sinceFeedMs: Long)
        fun onSinkError(e: Exception)
        fun onDecoderReleased(name: String)
        fun onAudioDisabled()
    }

    private val thread = PlaybackThread(name, ::tick)
    private val allocator = DefaultAllocator(loadControl.targetBufferBytes, loadControl.maxBufferUs)

    private var info = PlaybackInfo.EMPTY
    private var sentInfo = info
    private var acks = 0
    private var discontinuity = NONE

    private val sources = HashMap<Any, MediaSource>()
    private var repeatMode = Player.REPEAT_MODE_OFF
    private var shuffle = false
    private var pauseAtEnd = false
    private var sequence = 0L

    // The chain: playing is heard, reading gives its sound to the sink, and is
    // the same or a later one.
    private var playing: PlayPeriod? = null
    private var reading: PlayPeriod? = null

    /** The track may be turned off (the app does it for a moment to build its chain anew). */
    private var audioWanted = true
    private var audioEnabled = false
    private var decoderName: String? = null
    private var sinkFormat: PcmFormat? = null
    private var buffer: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private var bufferPending = false
    private var bufferTimeUs = 0L
    private var frameSize = 1

    /** The sink was told that nothing follows. */
    private var outputEnded = false
    private var runningUs = FIRST_OFFSET_US
    private var mayJump = false
    private var started = false
    private var rebuffering = false
    private var parameters = PlaybackParameters.DEFAULT

    // The clock while there is no sound to go by.
    private var freeSinceMs = 0L
    private var released = false

    // Holding the app awake while a sound that is to play is on its way (Parts.keepAwake).
    private var wasToPlay = false
    private var stateSeen = Player.STATE_IDLE
    private var awakeAskedMs = 0L

    init {
        sink.setListener(SinkListener())
        thread.start()
    }

    // --- Asked by the application's thread

    fun prepare() = ask { doPrepare() }
    fun setSources(list: List<QueuedSource>, timeline: PlaylistTimeline, index: Int, positionUs: Long, state: Int) =
        ask { doSetSources(list, timeline, index, positionUs, state) }

    /** [list] is what is new in [timeline]. */
    fun setPlaylist(list: List<QueuedSource>, timeline: PlaylistTimeline, uid: Any?, positionUs: Long, state: Int) =
        ask { doSetPlaylist(list, timeline, uid, positionUs, state) }

    fun seekTo(uid: Any?, positionUs: Long) = ask { doSeek(uid, positionUs) }
    fun setPlayWhenReady(play: Boolean, reason: Int, suppression: Int) = ask { doSetPlayWhenReady(play, reason, suppression) }
    fun setParameters(wanted: PlaybackParameters) = ask { doSetParameters(wanted) }
    fun stop() = ask { stopWith(null, true) }

    fun setRepeat(mode: Int, shuffled: Boolean) = tell {
        repeatMode = mode
        shuffle = shuffled
        reconcile()
    }

    fun setPauseAtEnd(pause: Boolean) = tell { pauseAtEnd = pause }
    fun setVolume(volume: Float) = tell { sink.setVolume(volume) }
    fun setSkipSilence(skip: Boolean) = tell { sink.setSkipSilenceEnabled(skip) }
    fun setAudioWanted(wanted: Boolean) = tell { doSetAudioWanted(wanted) }

    /** iOS took the output away (its media server restarted): start again from where it was. */
    fun rebuildOutput() = tell {
        disableAudio(true)
        playing?.let { jumpTo(it, info.positionUs) }
    }

    /** Returns once the sink and every processor in it have been let go, or after [timeoutMs]. */
    fun release(timeoutMs: Long): Boolean {
        val done = platform.Foundation.NSCondition()
        var finished = false
        val taken = thread.post {
            runCatching { doRelease() }.onFailure { Log.e(TAG, "release failed", it) }
            done.lock()
            finished = true
            done.broadcast()
            done.unlock()
        }
        thread.quit()
        if (!taken || thread.isCurrent()) return true
        val until = platform.Foundation.NSDate.dateWithTimeIntervalSinceNow(timeoutMs / 1000.0)
        done.lock()
        while (!finished) if (!done.waitUntilDate(until)) break
        val ok = finished
        done.unlock()
        return ok
    }

    private fun ask(work: () -> Unit) = tell {
        acks++
        work()
    }

    private fun tell(work: () -> Unit) {
        thread.post {
            if (released) return@post
            guarded(work)
            send()
        }
    }

    private inline fun guarded(work: () -> Unit) {
        try {
            work()
        } catch (e: Throwable) {
            Log.e(TAG, "Playback error", e)
            runCatching { stopWith(PlaybackErrors.of(e, reading?.takeIf { it.hasOpened }?.streamFormat, reading?.id), false) }
                .onFailure { Log.e(TAG, "stopping after it failed too", it) }
        }
    }

    private fun send() {
        keepAwake()
        if (info === sentInfo && acks == 0 && discontinuity == NONE) return
        listener.onUpdate(InfoUpdate(info, acks, discontinuity))
        sentInfo = info
        acks = 0
        discontinuity = NONE
    }

    /**
     * In the background iOS stops the app when its output stops. While this
     * waits for the network, or has ended or failed and the application is
     * finding the next song, the output runs on in silence.
     */
    private fun keepAwake() {
        val toPlay = info.shouldPlay
        val state = info.playbackState
        val before = stateSeen
        stateSeen = state
        if (!toPlay) {
            if (wasToPlay) Parts.keepAwake(0)
        } else if (state == Player.STATE_BUFFERING) {
            val now = SystemClock.elapsedRealtime()
            if (before != state || !wasToPlay || now - awakeAskedMs >= AWAKE_AGAIN_MS) {
                awakeAskedMs = now
                Parts.keepAwake(AWAKE_MS)
            }
        } else if (before != state && (state == Player.STATE_ENDED || state == Player.STATE_IDLE && info.error != null)) {
            Parts.keepAwake(AWAKE_MS)
        }
        wasToPlay = toPlay
    }

    // --- The requests

    private fun doPrepare() {
        if (info.playbackState != Player.STATE_IDLE) return
        info = info.copy(
            playbackState = if (info.timeline.isEmpty()) Player.STATE_ENDED else Player.STATE_BUFFERING,
            error = null,
        )
    }

    private fun doSetSources(list: List<QueuedSource>, timeline: PlaylistTimeline, index: Int, positionUs: Long, state: Int) {
        sources.clear()
        list.forEach { sources[it.entry.uid] = it.source }
        // As for a seek to another song: the new one starts when it has buffered, not with its first sound.
        stopSink()
        rebuffering = false
        dropChain()
        disableAudio(false)
        val uid = timeline.entries.getOrNull(index)?.uid
        info = info.copy(timeline = timeline, playbackState = stateAsked(state)).at(uid, ++sequence, if (uid == null) 0 else positionUs)
    }

    private fun doSetPlaylist(list: List<QueuedSource>, timeline: PlaylistTimeline, uid: Any?, positionUs: Long, state: Int) {
        list.forEach { sources[it.entry.uid] = it.source }
        val left = timeline.entries.mapTo(HashSet()) { it.uid }
        sources.keys.retainAll(left)
        // What has been learnt of the songs since the application last heard stays.
        val known = info.timeline.entries.associateBy { it.uid }
        val merged = PlaylistTimeline(
            timeline.entries.map { e ->
                val k = known[e.uid]
                if (k == null || k.isPlaceholder) e else k.copy(item = e.item)
            },
            timeline.order,
        )
        info = info.copy(timeline = merged)
        if (info.uid != null && info.uid in left) {
            reconcile()
            return
        }
        // The song that was playing is gone.
        val hadSound = playing != null
        stopSink()
        rebuffering = false
        dropChain()
        if (hadSound) disableAudio(false)
        info = info.copy(playbackState = stateAsked(state)).at(uid, ++sequence, if (uid == null) 0 else positionUs)
    }

    /** The application's word for the state, unless playback has stopped meanwhile. */
    private fun stateAsked(state: Int): Int = if (info.playbackState == Player.STATE_IDLE) Player.STATE_IDLE else state

    private fun doSeek(uid: Any?, positionUs: Long) {
        if (uid == null || info.timeline.indexOf(uid) < 0) {
            info = info.copy(positionUs = positionUs, bufferedUs = positionUs, jumpedToUs = positionUs)
            return
        }
        val target = if (positionUs == C.TIME_UNSET) 0 else positionUs
        val now = playing
        val state = info.playbackState
        if (now != null && now.uid === uid) {
            // The same millisecond of the song already playing: nothing to do.
            if (state != Player.STATE_ENDED && now.state == PlayPeriod.State.READY &&
                Util.usToMs(target) == Util.usToMs(info.positionUs)
            ) {
                return
            }
            if (state != Player.STATE_IDLE) info = info.copy(playbackState = Player.STATE_BUFFERING)
            jumpTo(now, target)
            return
        }
        if (state != Player.STATE_IDLE) info = info.copy(playbackState = Player.STATE_BUFFERING)
        stopSink()
        disableAudio(false)
        // A song already loading behind this one keeps what it has.
        var ahead = now?.next
        while (ahead != null && ahead.uid !== uid) ahead = ahead.next
        if (now != null && ahead != null && ahead.state != PlayPeriod.State.FAILED) {
            var p: PlayPeriod = now
            while (p !== ahead) {
                val following = p.next!!
                p.release()
                p = following
            }
            playing = ahead
            reading = ahead
            info = info.at(uid, ahead.sequence, target)
            jumpTo(ahead, target)
            learnTracks(ahead)
        } else {
            dropChain()
            info = info.at(uid, ++sequence, target)
        }
    }

    /** Puts [period] at the head of everything and starts it from [positionUs]. */
    private fun jumpTo(period: PlayPeriod, positionUs: Long) {
        stopSink()
        clearSink()
        playing = period
        reading = period
        period.seek(positionUs)
        period.offsetUs = FIRST_OFFSET_US
        if (audioEnabled) sink.setOutputStreamOffsetUs(period.offsetUs)
        resetRunning(positionUs)
        info = info.copy(positionUs = positionUs, jumpedToUs = positionUs)
        reconcile()
    }

    private fun clearSink() {
        if (audioEnabled) sink.flush()
        bufferPending = false
        outputEnded = false
        rebuffering = false
    }

    private fun resetRunning(positionUs: Long) {
        runningUs = positionUs + (playing?.offsetUs ?: FIRST_OFFSET_US)
        mayJump = true
        freeSinceMs = SystemClock.elapsedRealtime()
    }

    private fun doSetPlayWhenReady(play: Boolean, reason: Int, suppression: Int) {
        info = info.copy(playWhenReady = play, playWhenReadyReason = reason, suppression = suppression)
        rebuffering = false
        if (!info.shouldPlay) {
            stopSink()
            updatePosition()
        } else if (info.playbackState == Player.STATE_READY) {
            startSink()
        }
    }

    private fun doSetParameters(wanted: PlaybackParameters) {
        updatePosition()
        parameters = wanted
        if (audioEnabled) sink.setPlaybackParameters(wanted)
        info = info.copy(parameters = if (audioEnabled) sink.getPlaybackParameters() else wanted)
    }

    private fun doSetAudioWanted(wanted: Boolean) {
        if (wanted == audioWanted) return
        updatePosition()
        audioWanted = wanted
        if (!wanted) {
            disableAudio(true)
            freeSinceMs = SystemClock.elapsedRealtime()
        } else {
            playing?.let {
                if (info.playbackState == Player.STATE_READY) info = info.copy(playbackState = Player.STATE_BUFFERING)
                val at = info.positionUs
                jumpTo(it, at)
            }
        }
    }

    private fun stopWith(error: ExoPlaybackException?, byRequest: Boolean) {
        stopSink()
        dropChain()
        disableAudio(true)
        info = info.copy(
            playbackState = Player.STATE_IDLE,
            isLoading = false,
            bufferedUs = info.positionUs,
            totalBufferedUs = 0,
            error = error ?: if (byRequest) info.error else null,
        )
    }

    private fun doRelease() {
        released = true
        stopSink()
        dropChain()
        disableAudio(true)
        sink.release()
    }

    // --- The chain of songs

    private fun dropChain() {
        var p = playing
        while (p != null) {
            p.release()
            p = p.next
        }
        playing = null
        reading = null
        bufferPending = false
        outputEnded = false
    }

    private fun nextUid(uid: Any): Any? {
        val at = info.timeline.indexOf(uid)
        if (at < 0) return null
        val next = info.timeline.getNextWindowIndex(at, repeatMode, shuffle)
        return if (next == C.INDEX_UNSET) null else info.timeline.entries[next].uid
    }

    private fun load(uid: Any, sequence: Long, startUs: Long): PlayPeriod {
        val entry = info.timeline.entries[info.timeline.indexOf(uid)]
        val period = PlayPeriod(
            uid, sequence, sources.getValue(uid), entry.item.clippingConfiguration, startUs, allocator,
            post = { work -> tell(work) },
            onReady = ::arrived,
            onFailed = { Log.w(TAG, "song not opened: ${it.error}") },
            onTags = ::heardTags,
        )
        period.open()
        return period
    }

    /** After the playlist, the repeat or the order changed: what is loading must still be what comes next. */
    private fun reconcile() {
        var p = playing ?: return
        while (true) {
            val following = p.next ?: break
            if (following.state != PlayPeriod.State.FAILED && nextUid(p.uid) === following.uid) {
                p = following
                continue
            }
            var dropped: PlayPeriod? = following
            var lostReading = false
            while (dropped != null) {
                if (dropped === reading) lostReading = true
                dropped.release()
                dropped = dropped.next
            }
            p.next = null
            if (lostReading) {
                // Sound of a song that no longer follows is already on its way
                // out: take it back and play on from here.
                reading = playing
                jumpTo(playing!!, info.positionUs)
                if (info.playbackState == Player.STATE_READY) info = info.copy(playbackState = Player.STATE_BUFFERING)
            }
            break
        }
        if (outputEnded && nextUid(playing!!.uid) != null) outputEnded = false
    }

    private fun arrived(period: PlayPeriod) {
        learn(period)
        if (period === playing) learnTracks(period)
    }

    /** What the song says of itself, now that it is open, goes into the playlist. */
    private fun learn(period: PlayPeriod) {
        val at = info.timeline.indexOf(period.uid)
        if (at < 0 || !period.hasOpened) return
        val entry = info.timeline.entries[at]
        val format = period.format
        val duration = period.durationUs
        if (!entry.isPlaceholder && entry.durationUs == duration && entry.isSeekable == format.isSeekable && entry.isLive == format.isLive) return
        info = info.copy(
            timeline = info.timeline.replaced(
                at,
                entry.copy(durationUs = duration, isSeekable = format.isSeekable, isLive = format.isLive, isPlaceholder = false),
            ),
        )
    }

    private fun learnTracks(period: PlayPeriod) {
        if (!period.hasOpened) return
        val group = Tracks.Group(TrackGroup("1", period.streamFormat), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(audioWanted))
        info = info.copy(tracks = Tracks(listOf(group)))
    }

    private fun heardTags(period: PlayPeriod, title: String?, artist: String?, station: String?) {
        if (period !== playing) return
        info = info.copy(streamMetadata = listOf(Metadata(StreamTitle(title, artist, station))))
    }

    /** Opens the song to play, and the one after it once this one has loaded. */
    private fun loadWhatIsNeeded() {
        val now = playing
        if (now == null) {
            val uid = info.uid ?: return
            if (info.timeline.indexOf(uid) < 0) return
            val period = load(uid, info.sequence, info.positionUs)
            period.offsetUs = FIRST_OFFSET_US
            playing = period
            reading = period
            resetRunning(info.positionUs)
            return
        }
        var last: PlayPeriod = now
        var ahead = 0
        while (true) {
            last = last.next ?: break
            ahead++
        }
        if (ahead >= MAX_AHEAD || last.state != PlayPeriod.State.READY || last.format.isLive && !last.readEnded) return
        val nearEnd = last === now && last.durationUs != C.TIME_UNSET && last.durationUs - info.positionUs < NEAR_END_US
        if (!last.fullyBuffered && !nearEnd) return
        val uid = nextUid(last.uid) ?: return
        last.next = load(uid, ++sequence, 0)
    }

    // --- The loop

    private fun tick(): Long {
        if (released) return PlaybackThread.NEVER
        guarded { work() }
        send()
        return when (info.playbackState) {
            Player.STATE_IDLE, Player.STATE_ENDED -> PlaybackThread.NEVER
            Player.STATE_READY -> if (info.shouldPlay) ACTIVE_MS else PAUSED_MS
            else -> ACTIVE_MS
        }
    }

    private fun work() {
        if (info.playbackState == Player.STATE_IDLE || info.playbackState == Player.STATE_ENDED) return
        loadWhatIsNeeded()
        val first = playing ?: return
        if (first.state == PlayPeriod.State.FAILED) throw first.error ?: IllegalStateException("song not opened")
        if (first.hasOpened) learn(first)

        updatePosition()
        moveToHeardSong()
        if (audioWanted) feed()
        updateBuffered()
        updateState()
    }

    private fun updatePosition() {
        val now = playing ?: return
        if (audioEnabled) {
            val at = sink.getCurrentPositionUs(outputEnded && sink.isEnded())
            if (at != AudioSink.CURRENT_POSITION_NOT_SET) {
                runningUs = if (mayJump) at else max(runningUs, at)
                mayJump = false
            }
            val actual = sink.getPlaybackParameters()
            if (actual != info.parameters) info = info.copy(parameters = actual)
        } else if (!audioWanted) {
            val ms = SystemClock.elapsedRealtime()
            if (started) runningUs += ((ms - freeSinceMs) * 1000 * parameters.speed.toDouble()).toLong()
            freeSinceMs = ms
        }
        info.positionUs = runningUs - now.offsetUs
    }

    /** The next song's first sound is out: it is the one playing now. */
    private fun moveToHeardSong() {
        while (true) {
            val now = playing!!
            val next = now.next ?: return
            if (reading === now || runningUs < next.startUs + next.offsetUs) return
            moveTo(now, next)
            if (pauseAtEnd) {
                info = info.copy(playWhenReady = false, playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)
                stopSink()
            }
        }
    }

    private fun moveTo(now: PlayPeriod, next: PlayPeriod) {
        playing = next
        if (reading === now) reading = next
        now.release()
        info = info.at(next.uid, next.sequence, next.startUs)
        info.positionUs = max(next.startUs, runningUs - next.offsetUs)
        discontinuity = Player.DISCONTINUITY_REASON_AUTO_TRANSITION
        learnTracks(next)
        // The jump is told by itself: what follows in this round may change the state.
        send()
    }

    /** Reads sound into the sink until it is full or there is none. */
    private fun feed() {
        var rounds = 0
        while (rounds++ < MAX_ROUNDS) {
            if (bufferPending) {
                if (!sink.handleBuffer(buffer, bufferTimeUs, 1)) return
                bufferPending = false
            }
            val song = reading ?: return
            if (song.readEnded) {
                val next = song.next
                if (next == null) {
                    // Another song may follow that is not being loaded yet; only a real end is told.
                    if (nextUid(song.uid) == null) endOutput()
                    return
                }
                when (next.state) {
                    PlayPeriod.State.READY -> {
                        next.offsetUs = song.readUs + song.offsetUs - next.startUs
                        reading = next
                        sink.handleDiscontinuity()
                        sink.setOutputStreamOffsetUs(next.offsetUs)
                        // The same sound goes on into the sink as it is; otherwise it is configured below.
                        if (sinkFormat?.let { sameSound(it, next.format) } == true) announce(next)
                        continue
                    }
                    PlayPeriod.State.FAILED -> {
                        // This one plays out first; then the next one's failure is told, as its own.
                        endOutput()
                        if (sink.isEnded()) {
                            next.offsetUs = song.readUs + song.offsetUs - next.startUs
                            moveTo(song, next)
                            throw next.error ?: IllegalStateException("song not opened")
                        }
                        return
                    }
                    else -> return
                }
            }
            if (song.state != PlayPeriod.State.READY) return
            val format = song.format
            val inUse = sinkFormat
            if (!audioEnabled || inUse == null || !sameSound(inUse, format)) configureSink(song, format)

            buffer.clear()
            val at = song.readUs
            val frames = song.read(buffer, frameSize)
            if (frames == 0) return
            if (frames > 0) {
                buffer.flip()
                bufferTimeUs = at + song.offsetUs
                bufferPending = true
            }
        }
    }

    private fun endOutput() {
        if (audioEnabled) sink.playToEndOfStream()
        outputEnded = true
    }

    private fun sameSound(a: PcmFormat, b: PcmFormat): Boolean =
        a.sampleRate == b.sampleRate && a.channelCount == b.channelCount && a.encoding == b.encoding

    private fun configureSink(song: PlayPeriod, format: PcmFormat) {
        if (!audioEnabled) {
            audioEnabled = true
            listener.onAudioEnabled()
            sink.setPlaybackParameters(parameters)
            sink.setOutputStreamOffsetUs(song.offsetUs)
        }
        announce(song)
        sink.configure(
            AudioSink.AudioSinkConfig.Builder(
                Format.Builder()
                    .setSampleMimeType(MimeTypes.AUDIO_RAW)
                    .setPcmEncoding(format.encoding)
                    .setSampleRate(format.sampleRate)
                    .setChannelCount(format.channelCount)
                    .build(),
            ).build(),
        )
        sinkFormat = format
        frameSize = Util.getPcmFrameSize(format.encoding, format.channelCount)
        // Small steps: every tap in the chain sees one at a time (docs/agents/playback.md).
        val bytes = (format.sampleRate * STEP_MS / 1000).coerceIn(256, 4096) * frameSize
        if (buffer.capacity() != bytes) buffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        if (started) sink.play()
    }

    /** Says what is being decoded, and by what. */
    private fun announce(song: PlayPeriod) {
        val name = song.format.decoderName
        if (decoderName != name) {
            decoderName?.let(listener::onDecoderReleased)
            decoderName = name
            listener.onDecoder(name, song.openedInMs)
        }
        listener.onInputFormat(song.streamFormat)
    }

    private fun disableAudio(reset: Boolean) {
        bufferPending = false
        outputEnded = false
        sinkFormat = null
        if (audioEnabled) {
            audioEnabled = false
            sink.flush()
            decoderName?.let(listener::onDecoderReleased)
            decoderName = null
            listener.onAudioDisabled()
        }
        if (reset) sink.reset()
    }

    private fun updateBuffered() {
        val now = playing ?: return
        var last: PlayPeriod = now
        while (last.next != null && last.next!!.hasOpened) last = last.next!!
        info.bufferedUs = max(info.positionUs, now.bufferedUs)
        var total = now.bufferedUs - info.positionUs
        var p = now.next
        while (p != null && p.hasOpened) {
            total += p.bufferedUs - p.startUs
            p = p.next
        }
        info.totalBufferedUs = max(0, total)
        val loading = !last.fullyBuffered && (!last.hasOpened || last.bufferedUs - max(info.positionUs, last.startUs) < loadControl.maxBufferUs)
        if (loading != info.isLoading) info = info.copy(isLoading = loading)
    }

    private fun updateState() {
        val now = playing ?: return
        val ended = if (audioWanted) {
            outputEnded && now.next == null && now.readEnded && (!audioEnabled || sink.isEnded())
        } else {
            now.durationUs != C.TIME_UNSET && info.positionUs >= now.durationUs && nextUid(now.uid) == null
        }
        if (ended) {
            stopSink()
            // The last sound and the length the file gives seldom agree to the millisecond.
            val length = now.durationUs
            if (length != C.TIME_UNSET && length - info.positionUs in 0..END_SLACK_US) info.positionUs = length
            info = info.copy(playbackState = Player.STATE_ENDED, isLoading = false)
            return
        }
        val ready = if (audioWanted) audioEnabled && sink.hasPendingData() else now.state == PlayPeriod.State.READY
        if (info.playbackState == Player.STATE_BUFFERING) {
            val enough = now.fullyBuffered || outputEnded || !audioWanted ||
                loadControl.shouldStartPlayback(info.totalBufferedUs, info.parameters.speed, rebuffering)
            if (ready && enough) {
                info = info.copy(playbackState = Player.STATE_READY)
                rebuffering = false
                if (info.shouldPlay) startSink()
            }
        } else if (info.playbackState == Player.STATE_READY && !ready) {
            rebuffering = info.shouldPlay
            info = info.copy(playbackState = Player.STATE_BUFFERING)
            stopSink()
        }
    }

    private fun startSink() {
        if (started) return
        started = true
        freeSinceMs = SystemClock.elapsedRealtime()
        if (audioEnabled) sink.play()
    }

    private fun stopSink() {
        if (!started) return
        started = false
        if (audioEnabled) sink.pause()
    }

    private inner class SinkListener : AudioSink.Listener {
        override fun onPositionDiscontinuity() {
            mayJump = true
        }

        override fun onPositionAdvancing(playoutStartSystemTimeMs: Long) = listener.onPositionAdvancing(playoutStartSystemTimeMs)
        override fun onUnderrun(bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) =
            listener.onUnderrun(bufferSize, bufferSizeMs, elapsedSinceLastFeedMs)

        override fun onAudioSinkError(audioSinkError: Exception) = listener.onSinkError(audioSinkError)
    }

    private companion object {
        const val TAG = "ExoPlayerImplInternal"
        const val NONE = -1

        /** Far from 0, so that no song's time can be mistaken for running time or fall below it. */
        const val FIRST_OFFSET_US = 1_000_000_000_000L
        const val ACTIVE_MS = 10L
        const val PAUSED_MS = 1000L
        const val STEP_MS = 20
        const val MAX_ROUNDS = 200
        const val MAX_AHEAD = 2
        const val NEAR_END_US = 10_000_000L
        const val END_SLACK_US = 1_000_000L
        const val AWAKE_MS = 30_000
        const val AWAKE_AGAIN_MS = 10_000L
    }
}
