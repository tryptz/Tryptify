# Lyrics by AI

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on Lyrics by AI or the whisper.cpp bridge.

## Lyrics by AI

The lyrics editor's "Lyrics by AI" section (2026-12-03, imported from
TrypT-Recorder) listens to the song **on the phone** with a Whisper model
through whisper.cpp, and either writes its lyrics with every word timed
("Write with AI") or times the lines already there, word for word as they
are ("Sync with AI"). Either is one undo step. `audio/transcribe/`:

- **The engine.** whisper.cpp v1.9.6 is vendored at `third_party/whisper.cpp`
  (MIT, CPU only, `PROVENANCE.md` says what was kept), built static by
  `cpp/whisper/whisper.cmake` into `libmonochrome_whisper.so` with
  `whisper_bridge.cpp` (one call: samples in, a tab-separated transcript out,
  `whisper_bridge.h`) and `whisper_jni.cpp` (`WhisperNative`). It is `-O2`
  even in a debug build (ggml at `-O0` is many times slower) and never
  `-ffast-math` (ggml masks attention with `-INFINITY`; see `native-code.md`).
  It exports only its nine JNI functions and adds about 1.6 MB (arm64) and
  1.3 MB (armv7) to a release, stripped; the models are not in the APK.
  Words are timed by the model's alignment heads (DTW), told from the model
  file's first 48 bytes (`WhisperRules.alignmentHeads`); `WordTiming` then
  takes off the pause the heads count into a word after a rest.
- **The song.** `SongAudio` finds it as the player would
  (`StreamResolver`, the same choice of source as the next song in the
  queue) at `PREVIEW_QUALITY`, unless the Qobuz or Deezer cache has it whole.
  A file is decoded where it lies. A stream (http, `qobuz://`, `deezer://`)
  is fetched whole to `cacheDir/lyrics-ai/` through `MediaDataSources`, the
  player's own data source stack, so `CleartextPolicy` and a server's
  password apply to it as to playback, then decoded and deleted. A DASH
  manifest, an encrypted stream and a live one (no length) are refused
  (`NOT_READABLE`); the address is never logged. Up to 30 minutes, made 16
  kHz mono by `SpeechResampler` (the player's `SincKernel`, cutoff 7.36
  kHz) into a direct buffer (`PcmBuffer`), so half an hour (115 MB) is not
  on the Java heap.
- **The models** are downloaded once, on asking, from whisper.cpp's own
  Hugging Face repository over HTTPS, checked by size and SHA-256
  (`WhisperModel`), and kept in `noBackupFilesDir/whisper-models`
  (`WhisperModelStore`): Tiny 32 MB, Base 60, Small 190, Large v3 Turbo 574.
  Any whisper.cpp `.bin` on the phone can be picked instead. A model the
  phone may lack the memory for says so (`minRamBytes`), and is still
  allowed.
- **The text.** `TranscriptLyrics` drops what a model writes over music
  that is not lyrics (sound labels, "Thank you for watching", a line looped
  more than four times) and splits lines over 64 characters. `LyricAligner`
  matches the listener's words to the heard ones in order (Needleman-Wunsch
  over loosely compared words; Chinese and Japanese a character at a time)
  and keeps the listener's text exactly. Its words are joined back where the
  lyrics have no space between them: the player and the `.lrc` writer put a
  space between two words, so a character a word would show 「桜 が 咲 く」.
- **In the background** (2026-12-03, the owner's request).
  `LyricsAiWorker` does the job (a download or a song heard) as a
  foreground WorkManager job, as `StepManiaGenerationWorker` makes charts:
  its progress and a Cancel button in a notification, `mediaProcessing`
  on Android 15+ for a song, `dataSync` otherwise. `LyricsAiJobs` holds
  the one job and its progress, so the page shows the same bar when it is
  opened again. A job finishes for its own song, whatever plays next.
  What it hears goes into the page, one undo step, only while the editor
  is on screen showing that song (`LyricsAiJobs.page`, set from the
  screen's `LifecycleStartEffect`); otherwise it is saved for the song as
  Save saves it (the owner's choice), and a notification says so. A sync
  put in the page goes only on lines whose text is still what was heard.
  The job is held in memory: if Android ends the app, it is gone.

`TranscriptTest`, `WordTimingTest`, `LyricAlignerTest`, `WhisperTest`,
`SpeechResamplerTest` and `SongAudioTest` hold the rules on the JVM;
`cpp/whisper/tests` runs the bridge on the desktop with a real model (on
whisper.cpp's JFK sample with Tiny: one segment, 22 words, each word's end
within half a second of its pause). The owner has run it on a phone (their
word, 2026-12-04), with no figures noted: the speed and memory on each
model, how well it hears singing and fetching a stream are not measured.
For a fault, ask for a log (tag `LyricsAi` for a failure's class) and for
which model, song and source were used.
