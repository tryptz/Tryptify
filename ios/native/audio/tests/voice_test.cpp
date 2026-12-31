// Holds the output's ring, resampler and mixing to numbers, and shakes the
// threads. Built and run by tests/run.py.
#include <cmath>
#include <cstdio>
#include <thread>

#include "../voice.h"

using namespace trout;

static int failures = 0;
static void check(const char *what, bool ok, double value = 0) {
    std::printf("%s %s %g\n", ok ? "ok   " : "FAIL ", what, value);
    if (!ok) failures++;
}

struct Out {
    std::vector<std::vector<float>> planes;
    std::vector<float *> at;
    explicit Out(int channels, int frames) : planes(static_cast<size_t>(channels), std::vector<float>(static_cast<size_t>(frames))) {}
    void render(Mixer &m, int from, int frames, int64_t ns) {
        at.clear();
        for (auto &p : planes) at.push_back(p.data() + from);
        m.render(at.data(), static_cast<int>(planes.size()), frames, ns);
    }
};

static double tone(int from, int to, double hz) {
    const int n = to;  // a second of output
    Voice v(from, 1, static_cast<size_t>(from) * 2);
    std::vector<float> in(static_cast<size_t>(from) * 2);
    for (size_t i = 0; i < in.size(); i++) in[i] = static_cast<float>(0.5 * std::sin(2 * M_PI * hz * static_cast<double>(i) / from));
    v.write(in.data(), in.size(), true);
    Mixer m;
    m.add(&v);
    v.setOutput(to, 1);
    v.play();
    Out out(1, n);
    for (int at = 0; at < n; at += 480) out.render(m, at, std::min(480, n - at), 1);
    // Against the tone itself, past the fade in.
    double error = 0, power = 0;
    for (int i = n / 10; i < n; i++) {
        const double want = 0.5 * std::sin(2 * M_PI * hz * i / to);
        const double e = static_cast<double>(out.planes[0][static_cast<size_t>(i)]) - want;
        error += e * e;
        power += want * want;
    }
    m.remove(&v);
    return 10 * std::log10(power / (error + 1e-30));
}

int main() {
    {   // As it is, when the rates are the same.
        Voice v(48000, 2, 48000);
        std::vector<int16_t> in(96000);
        for (size_t i = 0; i < in.size(); i++) in[i] = static_cast<int16_t>((i * 7919) % 65536 - 32768);
        check("takes what fits", v.write(in.data(), 48000, false) == 48000 && v.write(in.data(), 1, false) == 0);
        Mixer m;
        m.add(&v);
        v.setOutput(48000, 2);
        Out out(2, 48000);
        out.render(m, 0, 480, 1);
        check("silent until played", out.planes[0][100] == 0 && v.pending() == 48000);
        v.play();
        for (int at = 0; at < 48000; at += 777) out.render(m, at, std::min(777, 48000 - at), 1000000000);
        bool same = true;
        for (size_t i = 300; i < 48000; i++) same = same && out.planes[0][i] == static_cast<float>(in[i * 2]) / 32768.f && out.planes[1][i] == static_cast<float>(in[i * 2 + 1]) / 32768.f;
        check("every bit comes through", same);
        check("played", v.played(int64_t(9) * 1000000000) == 48000, static_cast<double>(v.played(int64_t(9) * 1000000000)));
        out.render(m, 0, 480, 1);
        check("an underrun is counted once", v.underruns() == 1);
        out.render(m, 0, 480, 1);
        out.render(m, 0, 480, 1);
        check("and then silence", v.underruns() == 1 && out.planes[0][0] == 0 && v.silent());
        v.flush();
        check("flush", v.played(0) == 0 && v.pending() == 0);
        v.write(in.data(), 1000, false);
        v.drain();
        for (int i = 0; i < 5; i++) out.render(m, 0, 480, 1);
        check("a drained end is no underrun", v.underruns() == 1);
        m.remove(&v);
    }
    {   // Between two callbacks the count goes on by the clock.
        Voice v(48000, 1, 4800);
        std::vector<float> in(4800, 0.1f);
        v.write(in.data(), in.size(), true);
        Mixer m;
        m.add(&v);
        v.setOutput(48000, 1);
        v.play();
        Out out(1, 960);
        out.render(m, 0, 960, 1000000000);
        check("reckoned", v.played(1010000000) == 480 && v.played(2000000000) == 960, static_cast<double>(v.played(1010000000)));
        v.pause();
        out.render(m, 0, 960, 1020000000);
        check("pause keeps the rest", v.pending() > 3500 && v.silent(), static_cast<double>(v.pending()));
        const int64_t left = v.pending();
        out.render(m, 0, 960, 1040000000);
        check("and stays where it is", v.pending() == left);
        m.remove(&v);
    }
    const struct { int from, to; double hz, least; } tones[] = {
        {44100, 48000, 1000, 110}, {44100, 48000, 15000, 105}, {44100, 48000, 19000, 80}, {48000, 44100, 1000, 110}, {48000, 44100, 17000, 80},
        {96000, 48000, 1000, 110}, {96000, 48000, 19000, 80}, {192000, 48000, 10000, 100}, {192000, 44100, 10000, 100}, {44100, 192000, 15000, 100},
        {49391, 48000, 5000, 95}, {22050, 48000, 5000, 100}, {8000, 48000, 1000, 100}, {384000, 44100, 1000, 100},
    };
    for (const auto &t : tones) {
        const double db = tone(t.from, t.to, t.hz);
        char what[80];
        std::snprintf(what, sizeof what, "%d to %d, %g Hz, dB over the error", t.from, t.to, t.hz);
        check(what, db > t.least, db);
    }
    {   // What the slower rate cannot hold must go, not fold back.
        Voice v(96000, 1, 96000);
        std::vector<float> in(96000);
        for (size_t i = 0; i < in.size(); i++) in[i] = static_cast<float>(std::sin(2 * M_PI * 30000.0 * static_cast<double>(i) / 96000));
        v.write(in.data(), in.size(), true);
        Mixer m;
        m.add(&v);
        v.setOutput(48000, 1);
        v.play();
        Out out(1, 40000);
        for (int at = 0; at < 40000; at += 500) out.render(m, at, 500, 1);
        double peak = 0;
        for (size_t i = 2000; i < 38000; i++) peak = std::max(peak, std::abs(static_cast<double>(out.planes[0][i])));
        check("30 kHz is gone at 48 kHz", peak < 1e-4, peak);
        m.remove(&v);
    }
    {   // Every width onto every output: nothing lost on the way that should be heard, nothing out of bounds.
        bool heard = true;
        for (int in = 1; in <= 24; in++) for (int outs : {1, 2, 6, 8}) for (int c = 0; c < in; c++) {
            Voice v(48000, in, 4800);
            std::vector<float> x(static_cast<size_t>(in) * 2400, 0.f);
            for (size_t i = 0; i < 2400; i++) x[i * static_cast<size_t>(in) + static_cast<size_t>(c)] = 0.5f;
            v.write(x.data(), 2400, true);
            Mixer m;
            m.add(&v);
            v.setOutput(48000, outs);
            v.play();
            Out out(outs, 2400);
            out.render(m, 0, 2400, 1);
            float sum = 0;
            for (auto &p : out.planes) sum += std::abs(p[2000]);
            const bool lfe = c == 3 && in >= 6 && outs <= 2;  // left out on purpose
            if ((sum > 0.05f) == lfe) { heard = false; std::printf("  %d in, %d out, channel %d: %g\n", in, outs, c, static_cast<double>(sum)); }
            m.remove(&v);
        }
        check("each channel is heard", heard);
    }
    {   // A writer, a hand on every control, and the audio thread, all at once.
        Mixer m;
        std::atomic<bool> stop{false};
        std::atomic<int64_t> frames{0};
        std::thread audio([&] {
            Out out(2, 512);
            for (int64_t ns = 1; !stop; ns += 10000000) {
                out.render(m, 0, 512, ns);
                for (const auto &p : out.planes) for (const float s : p) if (std::abs(s) > 40.f) { check("no wild samples", false, static_cast<double>(s)); return; }
                frames += 512;
            }
        });
        for (int round = 0; round < 300; round++) {
            Voice v(round % 2 ? 44100 : 48000, 2, 4096);
            v.setOutput(48000, 2);
            m.add(&v);
            std::atomic<bool> done{false};
            std::thread hand([&] {
                while (!done) { v.pause(); v.setVolume(0.3f); v.setOutput(44100, 2); (void) v.played(5); v.play(); v.setVolume(1.f); v.setOutput(48000, 2); }
            });
            std::vector<float> x(2048, 0.5f);
            for (int i = 0; i < 200; i++) { v.write(x.data(), 1024, true); if (i % 50 == 49) v.flush(); }
            done = true;
            hand.join();
            m.remove(&v);
        }
        stop = true;
        audio.join();
        check("threads", true, static_cast<double>(frames));
    }
    return failures ? 1 : 0;
}
