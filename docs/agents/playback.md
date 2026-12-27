# Playback, the USB DAC and scratching

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on the player, its Media3 setup, the USB DAC, or the cover's scratch.

## The player feeds the sound every 10 ms

Media3 1.11 turned on dynamic scheduling by default: the renderer sleeps for
up to half the Android track's buffer (500 ms) and then fills it in one go.
Every tap in the chain (the mixer's meters, the spectrum, the visualizer, the
lyrics' beat engine, the scratch tape) then got a quarter second of sound at
once and nothing in between, and every picture the sound drives moved in
steps. Seen on the owner's phone the day Media3 went from 1.5.1 to 1.11.1
(2026-12-08). So the main player and the crossfade tail players are built with
`experimentalSetDynamicSchedulingEnabled(false)`, the 10 ms loop of every
version before. Trypt Mania's two players (`GlyphAudioTransport`,
`GlyphPreviewPlayer`) were missed then and are too since 2026-12-27: a player
asleep guesses its position from the wall clock and corrects it on waking, and
the notes are drawn from that position. Keep it off on any new player whose
sound feeds a tap or whose position moves a picture, and
check the builder's default after a Media3 upgrade.

## The USB DAC is never taken from under Android's audio

Exclusive mode claims the DAC's interfaces with libusb's auto-detach on
(`libusb_uac_driver.cpp`, `open`). That is not a no-op on Android: the
kernel's `snd-usb-audio` is bound to the DAC whatever Developer options
say ("Disable USB audio routing" only keeps Android's audio from opening
the card), and every claim detaches it, so the sound card disappears from
under Android. On 2026-11-20 the owner's phone (a OnePlus on Android
17, Snapdragon, which usually plays USB audio from its DSP) restarted when the
Quick Settings tile took the DAC back. That tile exists to hand the DAC
to other apps, so USB audio routing is on and Android may be playing to
the card at that moment. No log survived; the claim under a live stream
is the likely cause, not a proven one.

So a stream that is not running yet (the first start after the DAC opens,
or after a stop: `stop` releases the interfaces and libusb binds Android's
driver again) is started only when `LibusbUacDriver.mayTakeFromAndroid`
says so (`DacHandOff`): Android has no USB output (routing off), or no
media has played and no call been up for 4 s, past Android's 3 s standby,
which closes the card. Until then `LibusbAudioSink` holds the song where
it is (`waitingForAndroid`), with its own Android output paused, since
that would keep Android busy. Paused, it waits as long as it takes;
playing, 8 s, then it plays through Android until the next pause.
`DacHandOffTest` holds the timing.

A DAC wider than stereo (a 7.1 interface, an AVR's USB input) plays wide
streams at their width. The driver starts only at a width one of the DAC's
formats carries, and a refused start stops the stream that is running, so
`LibusbAudioSink.engageForChain` never asks for one the DAC lacks: it reads
the widths (`LibusbUacDriver.channelCounts`, from the descriptors at open)
and fits a narrower stream into the first channels of the narrowest format
that holds it (`DacChannelFit`, the chain's last stage, a copy and no more).
Those widths also count as the output's for the speaker layout
(`PlaybackService`, `outputChannelCount`): Android stops listing a DAC the
app drives. No multichannel device has been tried; `uac_driver_test`'s stub
7.1 interface and `DacChannelFitTest` hold it. DSD is decoded to PCM; there
is no DoP and no native DSD.

`DacClaimNote` puts a synced note in `noBackupFilesDir` before each such
claim and removes it 15 s later. A note found at the next start is logged
by `UsbExclusiveCtl`: an error if the phone restarted in between, a
warning if only the app's process ended. So a sent log after a restart
says whether a claim was in flight (`DacClaimNoteTest`). Ask for one
before naming a cause for the next restart.

## The DAC's sink says when it holds a buffer

Media3 starts the audio renderer, and so calls the sink's `play()`, only once
the renderer is ready, and since 1.11 ready is `AudioSink.hasPendingData()` and
nothing else (before, a decoded buffer was enough). `LibusbAudioSink` takes no
audio while paused, while it waits for Android to leave the DAC, or while Trypt
Mania has the stream. So it reports a buffer it refused as pending
(`holdingBuffer`). Without that, from the 1.11 update (2026-12-08) to
2026-12-24, no song started on the exclusive DAC after a song change or a
pause: the sink waited for play and the player for the sink. In a log it reads
"configured: bypass active", no "first write", and "paused 10 s: DAC stream
parked". `LibusbAudioSinkReadyTest` holds it. Read the renderer's `isReady`
again at every Media3 update.

## The DAC is let go only for good, and always after a failed start

Seen on the owner's phone on 2026-12-23. Media3 resets the sink whenever the
next song needs another renderer (FLAC, then an Atmos track decoded by FFmpeg).
`LibusbAudioSink.reset` used to end the stream there: the DAC went back to
Android, the next song waited out `DacHandOff`'s four seconds, and one of the
claims after it found a DAC that no longer answered (`set_interface` -> -99
after 5 s). Now a reset parks the stream (`yieldStream`), and the DAC goes back
to Android when exclusive mode goes off, the DAC is unplugged, the player is
released, or a start fails.

After a failed start it must go back (`LibusbUacDriver.giveBack`): the claims
it had taken stayed, Android had no card for the DAC, and the song handed to
Android's output was heard nowhere until the DAC was unplugged. A DAC that does
not answer at all (`startStalled`, a second or more) is not asked again at
another depth or rate; the native driver resets its port once and tries again,
which is unplugging it from software. That reset is held by `uac_driver_test`
against stubbed libusb; it has not been seen on a real DAC yet. Look for "port
reset" in a log.

## Scratching the 3D spectrogram

A hand on the cover's 3D spectrogram is a hand on a record (2026-12-02, the
owner: "scratch and play with the playhead like a vinyl"). `audio/scratch/`:

- `ScratchTape`, a pass-through beside `SpectrumAnalyzerTap` in all three of
  the player's chains (after the EQ, so it is the sound as heard; before the
  speed stages, so a frame is a frame of the song), keeps the last 8 s as
  stereo, at 48 kHz or an integer fraction of the stream's rate, only while
  the view is on the cover (about 3 MB). `LibusbAudioSink` tells it each
  buffer's time and the time being heard, in its media time, which is how
  it knows which frame is heard now (`heardFrame`). The fallback sink has no
  tape, so there is nothing to scratch there.
- `ScratchVoice` plays it out of its own small `PERFORMANCE_MODE_LOW_LATENCY`
  AudioTrack while the song is paused: the player's own output sits behind
  500 ms of buffer (Media3's default since 1.11, 250 to 750 ms before;
  nothing in the app sets one), too late for a hand. `ScratchFollower` is the record: the place follows
  the finger with a 12 ms lag, the speed is the pitch, backwards too, and a
  held record is silent. `ScratchFollowerTest` and `ScratchTapeTest` hold it.
- `ScratchController` (main thread, `PlaybackService` attaches its player):
  grab pauses the player, release seeks to where the record was left and
  plays if it was playing. A pause and a seek, so the notification, Connect
  and a listening party see both.

Not yet: exclusive USB mode. Nothing but the player reaches the DAC, and the
driver's ring is about 250 ms, so a scratch voice there needs its own path
in the iso pump (`libusb_uac_driver.cpp`, `drainRing`) at the DAC's rate and
width. Until then the record moves silently there and the song still plays
on from where it was left. The owner has run it on a phone (their word,
2026-12-04), with no figures noted: the latencies, the grab's place (within
one buffer, by the code) and how the seek on release sounds are not
measured. For a fault, ask for a log (tag `Scratch` says where it grabbed,
how far ahead the tape ran, and the voice's buffer).
