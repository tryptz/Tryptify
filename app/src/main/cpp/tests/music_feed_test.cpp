// Whether MilkDrop's bass, mid and treble follow the song: made-up songs whose
// beat is known, handed over in a decoder's pieces, through MusicFeed and then
// projectM's own analysis (built from its sources), at a screen's rate.
//
// Built with -DBEFORE and projectM's own PCM.cpp it runs the bridge as it was
// until 2026-12-29 instead, to see it fail.
#include "PCM.hpp"
#include "music_feed.h"

#include <cstdio>
#include <functional>
#include <string>

extern "C" void projectm_set_band_levels(float bass, float mid, float treble);
#ifdef BEFORE
extern "C" void projectm_set_band_levels(float, float, float) {}
#endif

struct Song {
    int rate = 44100, channels = 2, piece = 4096;
    double seconds = 14;
    std::function<void(double t, float* frame)> play;
};
struct Seen { double t; float bass, mid, treble, waveform; };

/** What a preset reads, frame by frame at [fps]. */
static std::vector<Seen> watch(const Song& song, double fps, int sensitivity = 50) {
    libprojectM::Audio::PCM pcm;
    MusicFeed feed;
    feed.SetSensitivity(sensitivity);
    std::vector<float> held;
    float smoothed = 0.0f;
    std::vector<Seen> seen;
    std::vector<float> piece(song.piece * song.channels);
    long next = 0;
    for (long f = 0; f < static_cast<long>(song.seconds * fps); ++f) {
        const double now = f / fps;
        // A piece is handed on when the one before has been played.
        while (next * static_cast<double>(song.piece) / song.rate <= now) {
            for (int i = 0; i < song.piece; ++i)
                song.play((next * static_cast<double>(song.piece) + i) / song.rate, &piece[i * song.channels]);
            ++next;
#ifdef BEFORE
            const size_t most = song.rate * song.channels / 10;
            held.insert(held.end(), piece.begin(), piece.end());
            if (held.size() > most) held.erase(held.begin(), held.end() - static_cast<long>(most));
#else
            feed.Push(piece.data(), piece.size(), song.channels, song.rate);
#endif
        }
#ifdef BEFORE
        if (!held.empty()) {
            float sum = 0; for (float s : held) sum += s * s;
            const float rms = std::sqrt(sum / held.size());
            smoothed = rms > smoothed ? smoothed * 0.7f + rms * 0.3f : smoothed * 0.97f + rms * 0.03f;
            const float gain = smoothed > 0.001f ? std::min(std::max(0.18f / smoothed, 0.5f), 6.0f) : 1.0f;
            for (float& s : held) s = std::tanh(s * gain);
            const unsigned frames = held.size() / song.channels, keep = std::min(frames, 576u);
            pcm.Add(held.data() + (frames - keep) * 2, 2, keep);
            held.clear();
        }
#else
        size_t frames = 0;
        const float* out = feed.Advance(1.0 / fps, frames);
        const size_t keep = std::min<size_t>(frames, 576);
        if (keep > 0) pcm.Add(out + (frames - keep) * 2, 2, keep);
        const auto levels = feed.Levels();
        projectm_set_band_levels(levels.bass, levels.mid, levels.treble);
#endif
        pcm.UpdateFrameAudioData(1.0 / fps, static_cast<uint32_t>(f));
        const auto a = pcm.GetFrameAudioData();
        float peak = 0; for (float w : a.waveformLeft) peak = std::max(peak, std::fabs(w));
        seen.push_back({now, a.bass, a.mid, a.treb, peak});
    }
    return seen;
}

static const double kBeat = 60.0 / 128.0;
static double kick(double t) { const double p = std::fmod(t, kBeat); return 0.6 * std::exp(-p * 16) * std::sin(2 * M_PI * 55 * p); }
static double hat(double t) {
    const double p = std::fmod(t + kBeat / 2, kBeat);
    static unsigned seed = 1; seed = seed * 1664525u + 1013904223u;
    return 0.25 * std::exp(-p * 40) * ((seed >> 9) / 4194304.0 - 1.0);
}
static double voice(double t) { return 0.12 * (std::sin(2 * M_PI * 440 * t) + std::sin(2 * M_PI * 1320 * t)) * (0.6 + 0.4 * std::sin(2 * M_PI * 0.7 * t)); }

struct Beats { int hit = 0, of = 0; double late = 0, jitter = 0, height = 0; };
/** Kicks after the first six seconds that lift [level] to 1.3 (MilkDrop's own "loud") with a dip before, and when. */
static Beats beats(const std::vector<Seen>& seen, float Seen::*level, double offset = 0) {
    Beats b; std::vector<double> at;
    for (double k = std::ceil(6 / kBeat) * kBeat + offset; k < 13; k += kBeat) {
        ++b.of;
        float before = 99, top = 0; double when = 0;
        for (const auto& s : seen) {
            if (s.t > k - 0.1 && s.t < k + 0.03) before = std::min(before, s.*level);
            if (s.t >= k && s.t < k + 0.2 && s.*level > top) { top = s.*level; when = s.t - k; }
        }
        if (top > 1.3f && top > before * 1.5f) { ++b.hit; at.push_back(when); b.height += top; }
    }
    for (double w : at) b.late += w / at.size();
    for (double w : at) b.jitter = std::max(b.jitter, std::fabs(w - b.late));
    if (b.hit) b.height /= b.hit;
    return b;
}

static int failed = 0;
static void check(bool ok, const std::string& what) { if (!ok) ++failed; printf("%s  %s\n", ok ? "ok   " : "WRONG", what.c_str()); }
static std::string said(const Beats& b) {
    char s[160]; snprintf(s, sizeof s, "%d of %d, at %.1f, %.0f ms on and within %.0f ms", b.hit, b.of, b.height, b.late * 1000, b.jitter * 1000); return s;
}

int main() {
    Song song;
    song.play = [](double t, float* f) { f[0] = f[1] = static_cast<float>(kick(t) + hat(t) + voice(t)); };
    struct { const char* name; int rate, piece; } kinds[] = {
        {"FLAC 44.1", 44100, 4096}, {"AAC 44.1", 44100, 1024}, {"FLAC 96", 96000, 4096}, {"FLAC 192", 192000, 4096}};
    for (const auto& k : kinds) for (double fps : {60.0, 165.0}) {
        song.rate = k.rate; song.piece = k.piece;
        const auto b = beats(watch(song, fps), &Seen::bass);
        check(b.hit == b.of && b.jitter < 0.03 && b.height < 4, std::string("every kick, ") + k.name + " on " + std::to_string((int) fps) + " Hz: " + said(b));
    }
    song.rate = 44100; song.piece = 4096;
    const auto hats = beats(watch(song, 120), &Seen::treble, kBeat / 2);
    check(hats.hit == hats.of, "every hat in the treble: " + said(hats));

    Song sung; sung.play = [](double t, float* f) { f[0] = f[1] = static_cast<float>(0.05 * std::sin(2 * M_PI * 60 * t) + (std::fmod(t, 0.5) < 0.1 ? 0.5 : 0.02) * std::sin(2 * M_PI * 1000 * t)); };
    float most = 0, least = 99;
    for (const auto& s : watch(sung, 120)) if (s.t > 6) { most = std::max(most, s.bass); least = std::min(least, s.bass); }
    char range[80]; snprintf(range, sizeof range, "%.2f to %.2f", least, most);
    check(most < 1.25f && least > 0.8f, std::string("a voice does not move the bass: ") + range);

    Song right = song; right.play = [](double t, float* f) { f[0] = static_cast<float>(voice(t)); f[1] = static_cast<float>(voice(t) + kick(t)); };
    const auto r = beats(watch(right, 120), &Seen::bass);
    check(r.hit == r.of, "a kick on the right side only: " + said(r));

    Song wide = song; wide.channels = 6; wide.play = [](double t, float* f) { for (int c = 0; c < 6; ++c) f[c] = 0; f[0] = f[1] = static_cast<float>(voice(t)); f[3] = static_cast<float>(kick(t)); };
    const auto w = beats(watch(wide, 120), &Seen::bass);
    check(w.hit == w.of, "5.1 with the kick in the LFE: " + said(w));

    const auto wave = [&](double level) { Song s = song; s.play = [level](double t, float* f) { f[0] = f[1] = static_cast<float>(level * (kick(t) + voice(t))); }; float p = 0; for (const auto& x : watch(s, 120)) if (x.t > 6) p = std::max(p, x.waveform); return p; };
    const float quiet = wave(0.1), loud = wave(1.0);
    check(quiet > loud * 0.6f && quiet < loud * 1.4f, "a quiet song draws as tall a waveform: " + std::to_string((int) quiet) + " against " + std::to_string((int) loud));

    const auto low = beats(watch(song, 120, 0), &Seen::bass), high = beats(watch(song, 120, 100), &Seen::bass);
    check(low.height < 1.7 && high.height > low.height * 1.5, "Sensitivity does something: 0% " + said(low) + "; 100% " + said(high));

    Song silent = song; silent.play = [](double t, float* f) { f[0] = f[1] = t < 5 ? static_cast<float>(kick(t)) : 0.0f; };
    bool sane = true; for (const auto& s : watch(silent, 120)) sane &= s.bass >= 0 && s.bass < 50;
    check(sane, "silence is quiet, not a fault");

#ifndef BEFORE
    MusicFeed feed; std::vector<float> burst(44100, 0.1f); size_t n = 0, behind = 0;
    feed.Push(burst.data(), burst.size(), 2, 44100);
    while (feed.Advance(1 / 120.0, n), n > 0 && behind < 1000) ++behind;
    check(behind <= 31, "half a second at once is not half a second behind: " + std::to_string(behind) + " frames");
    float bad[4] = {__builtin_nanf(""), __builtin_inff(), 0.1f, 0.1f}; feed.Push(bad, 4, 2, 44100); feed.Advance(0.01, n);
    check(dspIsFinite(feed.Levels().bass), "a sample that is no number is dropped");
#endif
    return failed ? 1 : 0;
}
