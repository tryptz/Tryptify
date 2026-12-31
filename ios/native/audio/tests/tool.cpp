// Reads a file as the phone would: a loader that opens at a place and feeds
// chunks, a player that reads. For tests/run.py.
//   tool <file> [--out pcm] [--seek us]... [--chunk n] [--remote] [--stream] [--packets] [--segments a b c ...]
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iterator>

#include "../session.h"

using namespace trmedia;

static std::vector<uint8_t> load(const char *path) {
    std::ifstream f(path, std::ios::binary);
    if (!f) { std::fprintf(stderr, "no file %s\n", path); std::exit(2); }
    return {std::istreambuf_iterator<char>(f), std::istreambuf_iterator<char>()};
}

int main(int argc, char **argv) {
    std::string out;
    std::vector<int64_t> seeks;
    size_t chunk = 65536;
    bool remote = false, stream = false, packets = false, tap = false;
    int icy = 0;
    std::vector<std::vector<uint8_t>> segments;
    std::vector<uint8_t> data = load(argv[1]);
    for (int i = 2; i < argc; i++) {
        const std::string a = argv[i];
        if (a == "--out") out = argv[++i];
        else if (a == "--seek") seeks.push_back(std::atoll(argv[++i]));
        else if (a == "--chunk") chunk = static_cast<size_t>(std::atoll(argv[++i]));
        else if (a == "--remote") remote = true;
        else if (a == "--stream") stream = true;
        else if (a == "--packets") packets = true;
        else if (a == "--tap") tap = true;
        else if (a == "--icy") icy = std::atoi(argv[++i]);
        else if (a == "--segments") while (++i < argc) segments.push_back(load(argv[i]));
    }
    DemuxOptions options;
    options.local = !remote && !stream;
    options.segmented = !segments.empty();
    if (!segments.empty()) for (const auto &s : segments) data.insert(data.end(), s.begin(), s.end());
    Session s(options);
    s.wantEncoded(tap);
    if (icy) s.icy(icy);
    const bool seekable = !stream && segments.empty();
    s.source(seekable ? static_cast<int64_t>(data.size()) : -1, seekable);
    if (!segments.empty()) s.segments(0, 0, true);
    int64_t at = 0;
    int opens = 1;
    size_t fed = 0;
    // One turn of the loader. False when it has nothing to do.
    auto turn = [&] {
        const int64_t plan = s.plan(1 << 20, 50000000);
        if (plan == Session::Wait) return false;
        if (plan >= 0) { at = plan; opens++; }
        const size_t n = std::min(chunk, data.size() - std::min<size_t>(static_cast<size_t>(at), data.size()));
        if (n == 0) { s.endOfInput(); return true; }
        s.feed(data.data() + at, n);
        at += static_cast<int64_t>(n);
        fed += n;
        return true;
    };
    if (packets) {
        std::vector<uint8_t> p;
        int64_t us = 0;
        while (true) {
            const int r = s.nextPacket(p, us);
            if (r == Session::Starved) { if (!turn()) { std::printf("stuck\n"); return 1; } continue; }
            if (r == Session::End) break;
            if (r == Session::Failed) { std::printf("failed %s\n", s.error().c_str()); return 1; }
            uint32_t h = 2166136261u;
            for (const uint8_t b : p) h = (h ^ b) * 16777619u;
            std::printf("%lld %zu %08x\n", static_cast<long long>(us), p.size(), h);
        }
        return 0;
    }
    int r;
    while ((r = s.prepare()) == Session::Starved) if (!turn() && s.prepare() == Session::Starved) { std::printf("stuck\n"); return 1; }
    if (r == Session::Failed) { std::printf("failed %s%s\n", s.unsupported() ? "unsupported: " : "", s.error().c_str()); return 1; }
    const size_t preparedAfter = fed;
    std::FILE *f = out.empty() ? nullptr : std::fopen(out.c_str(), "wb");
    int64_t frames = 0;
    const auto show = [&] {
        const auto t = s.format();
        std::printf("format codec=%s rate=%d channels=%d float=%d bits=%d durationUs=%lld bitrate=%d seekable=%d joc=%d decoder=%s\n", t.track.codecs.c_str(),
                    t.rate, t.channels, t.isFloat, t.track.bits, static_cast<long long>(t.durationUs), t.track.bitrate, t.seekable, t.track.joc, t.decoder.c_str());
    };
    show();
    std::vector<uint8_t> buffer(37 * 4 * 8 * 100);
    int taps = 0;
    auto play = [&](int64_t limit) {
        int64_t n = 0;
        int idle = 0;
        while (n < limit) {
            const auto fmt = s.format();
            const size_t frame = static_cast<size_t>(fmt.channels) * (fmt.isFloat ? 4 : 2);
            const size_t want = std::min<int64_t>(static_cast<int64_t>(buffer.size() / frame), limit - n) * static_cast<int64_t>(frame);
            r = s.read(buffer.data(), want);
            if (r > 0) { if (f) std::fwrite(buffer.data(), frame, static_cast<size_t>(r), f); n += r; idle = 0; continue; }
            if (r == Session::Starved) { if (!turn() && ++idle > 3) { std::printf("stuck\n"); std::exit(1); } continue; }
            if (r == Session::End) break;
            if (r == Session::FormatChanged) { show(); continue; }
            if (r == Session::NewTags) { const Tags t = s.takeTags(); std::printf("tags title=%s artist=%s station=%s\n", t.title.c_str(), t.artist.c_str(), t.station.c_str()); continue; }
            if (r == Session::Encoded) { int64_t us = 0; const auto e = s.takeEncoded(us); if (taps++ < 2) std::printf("encoded %zu at %lld\n", e.size(), static_cast<long long>(us)); continue; }
            std::printf("failed %s\n", s.error().c_str());
            std::exit(1);
        }
        return n;
    };
    if (seeks.empty()) frames = play(INT64_MAX);
    for (const int64_t us : seeks) {
        const int64_t got = s.seek(us);
        const int64_t n = play(20000);
        std::printf("seek %lld got %lld frames %lld\n", static_cast<long long>(us), static_cast<long long>(got), static_cast<long long>(n));
        frames += n;
    }
    std::printf("frames %lld opens %d fed %zu before %zu buffered %lld taps %d\n", static_cast<long long>(frames), opens, fed, preparedAfter,
                static_cast<long long>(s.bufferedUs()), taps);
    if (f) std::fclose(f);
    return 0;
}
