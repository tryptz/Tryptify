// Host test of the transcription bridge, with a real model and recording:
//
//   WHISPER_TEST_MODEL=ggml-tiny-q5_1.bin WHISPER_TEST_WAV=jfk.wav whisper_bridge_test
//
// Without both it says so and passes, so a build without the model still
// tests everything else. The recording is a 16 kHz mono 16-bit WAV.
// WHISPER_TEST_HEADS is the model's alignment-heads code (whisper_bridge.h):
// 2 (tiny) by default, 4 for base.
#include <algorithm>
#include <cassert>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

#include "whisper.h"
#include "whisper_bridge.h"

namespace {

std::vector<float> read_wav(const char* path) {
    std::ifstream in(path, std::ios::binary);
    std::vector<char> bytes((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
    assert(bytes.size() > 44 && std::memcmp(bytes.data(), "RIFF", 4) == 0);
    // Find the "data" chunk rather than assume a 44-byte header.
    size_t at = 12;
    while (at + 8 <= bytes.size()) {
        uint32_t size;
        std::memcpy(&size, &bytes[at + 4], 4);
        if (std::memcmp(&bytes[at], "data", 4) == 0) {
            std::vector<float> out(size / 2);
            for (size_t i = 0; i < out.size(); ++i) {
                int16_t s;
                std::memcpy(&s, &bytes[at + 8 + 2 * i], 2);
                out[i] = s / 32768.0f;
            }
            return out;
        }
        at += 8 + size;
    }
    assert(false && "no data chunk");
    return {};
}

struct Heard {
    int segments = 0;
    std::vector<long long> starts;  // each word's, in microseconds
    std::vector<long long> ends;
    std::vector<std::string> words;
};

// Reads the bridge's records, checking their shape and that words never go
// back in time.
Heard read(const std::string& out) {
    Heard h;
    std::istringstream lines(out);
    std::string line;
    while (std::getline(lines, line)) {
        if (line.rfind("S\t", 0) == 0) {
            ++h.segments;
        } else if (line.rfind("W\t", 0) == 0) {
            const size_t a = line.find('\t', 2);
            const size_t b = line.find('\t', a + 1);
            const long long start = std::stoll(line.substr(2, a - 2));
            const long long end = std::stoll(line.substr(a + 1, b - a - 1));
            assert(end >= start && "a word ends before it starts");
            assert((h.starts.empty() || start >= h.starts.back()) && "words out of order");
            h.starts.push_back(start);
            h.ends.push_back(end);
            h.words.push_back(line.substr(b + 1));
        } else {
            assert(false && "unknown record");
        }
    }
    return h;
}

// The stretches of the recording quieter than a whisper, at least `min_us`
// long, as [start, end) in microseconds: 20 ms frames whose loudness is under
// a twentieth of the loudest frame's.
std::vector<std::pair<long long, long long>> silences(const std::vector<float>& pcm, long long min_us) {
    const size_t frame = 320;  // 20 ms at 16 kHz
    std::vector<float> rms;
    for (size_t at = 0; at + frame <= pcm.size(); at += frame) {
        double sum = 0;
        for (size_t i = at; i < at + frame; ++i) sum += pcm[i] * pcm[i];
        rms.push_back(static_cast<float>(std::sqrt(sum / frame)));
    }
    const float loudest = *std::max_element(rms.begin(), rms.end());
    std::vector<std::pair<long long, long long>> out;
    size_t run = 0;
    for (size_t i = 0; i <= rms.size(); ++i) {
        if (i < rms.size() && rms[i] < loudest / 20) {
            ++run;
            continue;
        }
        const long long a = static_cast<long long>(i - run) * 20000;
        const long long b = static_cast<long long>(i) * 20000;
        if (run > 0 && b - a >= min_us) out.emplace_back(a, b);
        run = 0;
    }
    return out;
}

std::string lower(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return std::tolower(c); });
    return s;
}

// A word's letters, lowercase: " you," is "you".
std::string letters(const std::string& word) {
    std::string out;
    for (const unsigned char c : word) {
        if (std::isalpha(c)) out += static_cast<char>(std::tolower(c));
    }
    return out;
}

}  // namespace

int main() {
    const char* model = std::getenv("WHISPER_TEST_MODEL");
    const char* wav = std::getenv("WHISPER_TEST_WAV");
    if (!model || !wav) {
        std::printf("whisper_bridge_test: WHISPER_TEST_MODEL and WHISPER_TEST_WAV not set; skipped\n");
        return 0;
    }
    const char* heads_env = std::getenv("WHISPER_TEST_HEADS");
    const int heads = heads_env ? std::atoi(heads_env) : 2;
    const std::vector<float> pcm = read_wav(wav);

    // The model's own guesses (no alignment heads), then the same model timed
    // by its alignment heads: the words and their order are the same.
    Heard rough;
    Heard aligned;
    for (const int h : {0, heads}) {
        whisper_context* ctx = lyrics_ai::load(model, h);
        assert(ctx && "model did not load");
        lyrics_ai::WhisperJob job;
        const std::string out = lyrics_ai::transcribe(ctx, pcm.data(), static_cast<int>(pcm.size()), "en", 4, job);
        assert(job.status.load() == 0);
        assert(job.progress.load() == 100);
        assert(lower(out).find("ask not what your country can do") != std::string::npos);
        (h == 0 ? rough : aligned) = read(out);

        if (h != 0) {
            // Cancelled before it starts: nothing is heard, and it says so.
            lyrics_ai::WhisperJob cancelled;
            cancelled.cancel.store(true);
            const std::string none = lyrics_ai::transcribe(ctx, pcm.data(), static_cast<int>(pcm.size()), "en", 4, cancelled);
            assert(none.empty() && cancelled.status.load() == 1);
        }
        whisper_free(ctx);
    }
    assert(rough.words == aligned.words);
    const Heard& h = aligned;
    assert(h.segments >= 1 && h.words.size() >= 10);
    // The recording is 11 seconds: the last word starts inside it.
    assert(h.starts.back() > 5000000 && h.starts.back() < 11500000);

    // Aligned, a word ends where its sound does: one that ends before a pause
    // ends close to where the pause starts. Its start is the end of the word
    // before, pause and all (the app trims that: WordTiming).
    const auto quiet = silences(pcm, 200000);
    std::printf("%-12s %16s %16s\n", "word", "guessed", "aligned");
    for (size_t i = 0; i < h.words.size(); ++i) {
        std::printf("%-12s %6.2f - %6.2fs %6.2f - %6.2fs\n", h.words[i].c_str(), rough.starts[i] / 1e6,
                    rough.ends[i] / 1e6, h.starts[i] / 1e6, h.ends[i] / 1e6);
    }
    // The recording pauses after "Americans", "ask", "not" and "you,": each
    // of those words ends near where its pause starts.
    std::vector<long long> pause_starts;
    for (const auto& pause : quiet) {
        std::printf("pause %.2fs - %.2fs\n", pause.first / 1e6, pause.second / 1e6);
        if (pause.first > 0) pause_starts.push_back(pause.first);
    }
    assert(pause_starts.size() == 4);
    const char* before_pause[] = {"americans", "ask", "not", "you"};
    size_t next = 0;
    long long total = 0;
    for (int p = 0; p < 4; ++p) {
        while (next < h.words.size() && letters(h.words[next]) != before_pause[p]) ++next;
        assert(next < h.words.size());
        const long long error = std::llabs(h.ends[next] - pause_starts[p]);
        std::printf("%-10s ends %.2fs, its pause starts %.2fs\n", h.words[next].c_str(), h.ends[next] / 1e6, pause_starts[p] / 1e6);
        assert(error <= 500000 && "a word's end is far from where its sound stops");
        total += error;
        ++next;
    }
    assert(total / 4 <= 300000 && "words end far from where their sound stops");

    std::printf("whisper_bridge_test: %d segments, %zu words, ok\n", h.segments, h.words.size());
    return 0;
}
