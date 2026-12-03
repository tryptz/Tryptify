#include "whisper_bridge.h"

#include <algorithm>
#include <cctype>
#include <cstdint>

#include "whisper.h"

namespace lyrics_ai {
namespace {

// whisper.cpp times are in hundredths of a second.
int64_t to_us(int64_t centiseconds) { return centiseconds * 10000; }

// Whether a token holds something sung — a letter, a digit, or any
// character beyond ASCII — rather than only punctuation or space.
bool has_content(const char* text) {
    for (const unsigned char* c = reinterpret_cast<const unsigned char*>(text); *c; ++c) {
        if (*c >= 0x80 || std::isalnum(*c)) return true;
    }
    return false;
}

void append_text(std::string& out, const char* text) {
    for (const char* c = text; *c; ++c) out += (*c == '\t' || *c == '\n' || *c == '\r') ? ' ' : *c;
}

void flush_word(std::string& out, std::string& word, int64_t start_us, int64_t end_us) {
    if (word.find_first_not_of(' ') == std::string::npos) {
        word.clear();
        return;
    }
    out += "W\t" + std::to_string(start_us) + "\t" + std::to_string(std::max(end_us, start_us)) + "\t";
    append_text(out, word.c_str());
    out += '\n';
    word.clear();
}

// AlignmentHeads' codes, spelled out rather than cast, so neither side
// depends on the order of whisper.h's enum.
whisper_alignment_heads_preset alignment_heads(int code) {
    switch (code) {
        case 1: return WHISPER_AHEADS_TINY_EN;
        case 2: return WHISPER_AHEADS_TINY;
        case 3: return WHISPER_AHEADS_BASE_EN;
        case 4: return WHISPER_AHEADS_BASE;
        case 5: return WHISPER_AHEADS_SMALL_EN;
        case 6: return WHISPER_AHEADS_SMALL;
        case 7: return WHISPER_AHEADS_MEDIUM_EN;
        case 8: return WHISPER_AHEADS_MEDIUM;
        case 9: return WHISPER_AHEADS_LARGE_V3;
        case 10: return WHISPER_AHEADS_LARGE_V3_TURBO;
        default: return WHISPER_AHEADS_NONE;
    }
}

}  // namespace

whisper_context* load(const char* path, int heads) {
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    const whisper_alignment_heads_preset preset = alignment_heads(heads);
    if (preset != WHISPER_AHEADS_NONE) {
        // whisper.cpp cannot read the heads' attention through flash
        // attention, and would quietly time words the rough way instead.
        params.flash_attn = false;
        params.dtw_token_timestamps = true;
        params.dtw_aheads_preset = preset;
    }
    return whisper_init_from_file_with_params(path, params);
}

std::string transcribe(whisper_context* ctx, const float* samples, int count,
                       const char* language, int threads, WhisperJob& job) {
    job.progress.store(0);
    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads > 0 ? threads : 1;
    p.language = language;
    p.detect_language = false;
    p.translate = false;
    // Each stretch heard on its own (OpenAI's condition_on_previous_text off).
    // A song repeats itself; fed the lines before as a prompt, a model loops
    // on them through a part it cannot hear. `no_context` alone only keeps out
    // an earlier run's text: within a run, n_max_text_ctx 0 is what stops it.
    p.no_context = true;
    p.n_max_text_ctx = 0;
    p.single_segment = false;
    p.print_special = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_timestamps = false;
    // A time for every token: karaoke words. Its guesses are the fallback
    // where a model has no alignment heads (token_start).
    p.token_timestamps = true;
    p.split_on_word = true;
    p.max_len = 0;
    p.suppress_blank = true;
    p.suppress_nst = true;
    p.progress_callback = [](whisper_context*, whisper_state*, int progress, void* user) {
        static_cast<WhisperJob*>(user)->progress.store(progress);
    };
    p.progress_callback_user_data = &job;
    p.abort_callback = [](void* user) { return static_cast<WhisperJob*>(user)->cancel.load(); };
    p.abort_callback_user_data = &job;

    std::string out;
    if (job.cancel.load()) {
        job.status.store(1);
        return out;
    }
    if (whisper_full(ctx, p, samples, count) != 0) {
        job.status.store(job.cancel.load() ? 1 : -1);
        return out;
    }
    if (job.cancel.load()) {
        job.status.store(1);
        return out;
    }

    // Word times. With alignment heads (DTW), whisper.cpp gives each token
    // the moment the heads moved on from it to the next: where it ends. A
    // token therefore starts where the one before it ended, across segments
    // (the first, where the song does). That is how OpenAI's Whisper reads
    // the same alignment; a pause before a word falls into that word's time,
    // which WordTiming on the app's side trims. Without heads, the model's
    // own guesses (t0, t1) are used.
    const whisper_token eot = whisper_token_eot(ctx);
    const int segments = whisper_full_n_segments(ctx);
    int64_t previous_end = 0;
    for (int i = 0; i < segments; ++i) {
        out += "S\t" + std::to_string(to_us(whisper_full_get_segment_t0(ctx, i))) + "\t" +
               std::to_string(to_us(whisper_full_get_segment_t1(ctx, i))) + "\t";
        append_text(out, whisper_full_get_segment_text(ctx, i));
        out += '\n';

        std::string word;
        int64_t word_start = 0;
        int64_t word_end = 0;
        const int tokens = whisper_full_n_tokens(ctx, i);
        for (int j = 0; j < tokens; ++j) {
            // Above end-of-text are the special and timestamp tokens: not words.
            if (whisper_full_get_token_id(ctx, i, j) >= eot) continue;
            const char* text = whisper_full_get_token_text(ctx, i, j);
            if (!text || !*text) continue;
            const whisper_token_data data = whisper_full_get_token_data(ctx, i, j);
            const bool aligned = data.t_dtw >= 0;
            const int64_t start = aligned ? previous_end : data.t0;
            const int64_t end = aligned ? data.t_dtw : data.t1;
            if (text[0] == ' ' && !word.empty()) flush_word(out, word, to_us(word_start), to_us(word_end));
            if (word.empty()) {
                word_start = start;
                word_end = end;
            }
            // Punctuation after a word is part of it, but not of its time: a
            // comma before a pause would otherwise stretch the word over it.
            if (has_content(text)) word_end = end;
            word += text;
            previous_end = std::max(previous_end, end);
        }
        flush_word(out, word, to_us(word_start), to_us(word_end));
    }
    job.progress.store(100);
    job.status.store(0);
    return out;
}

}  // namespace lyrics_ai
