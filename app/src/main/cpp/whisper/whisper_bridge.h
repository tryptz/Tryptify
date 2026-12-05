// On-device lyrics transcription: the part of the whisper.cpp glue that does
// not depend on JNI, so the host test runs exactly what the app runs.
#pragma once

#include <atomic>
#include <string>

struct whisper_context;

namespace lyrics_ai {

// One transcription in flight. The app polls `progress` (0..100) and sets
// `cancel`; whisper.cpp's worker threads only read and write these atomics,
// so nothing calls back into the JVM from them.
struct WhisperJob {
    std::atomic<bool> cancel{false};
    std::atomic<int> progress{0};
    // 0 done, 1 cancelled, -1 failed; set when transcribe() returns.
    std::atomic<int> status{0};
};

// The model file at `path`, on the CPU, or null if it cannot be read as one.
//
// `heads` names the model's alignment heads — the attention heads that follow
// the sound as the model writes — by AlignmentHeads' codes (WhisperModels.kt):
//
//   0 none, 1 tiny.en, 2 tiny, 3 base.en, 4 base, 5 small.en, 6 small,
//   7 medium.en, 8 medium, 9 large-v3, 10 large-v3-turbo
//
// With heads, every word's start is where those heads were looking when the
// model wrote it (whisper.cpp's DTW timestamps), in the same pass. With 0,
// it is the timestamp the model guessed for the word, which can be off by a
// word or more.
whisper_context* load(const char* path, int heads);

// Runs whisper on `samples` (16 kHz mono float PCM) and returns what it heard,
// one record per line, fields split by tabs, times in microseconds:
//
//   S <start> <end> <text>   a segment
//   W <start> <end> <text>   a word of the segment above it
//
// Words are tokens grouped at the byte level: a token starting with a space
// starts a word, so a character split across tokens is never split here.
// Punctuation stays with its word, but a word ends where its last letter does.
// Tabs and line breaks inside text become spaces. The result is bytes, not
// checked UTF-8; the app decodes it leniently.
//
// `language` is a code such as "en" or "ja", or "auto".
std::string transcribe(whisper_context* ctx, const float* samples, int count,
                       const char* language, int threads, WhisperJob& job);

}  // namespace lyrics_ai
