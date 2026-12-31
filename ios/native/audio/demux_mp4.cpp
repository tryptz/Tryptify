// MP4, M4A and QuickTime: whole files by their sample tables, and fragmented
// ones (DASH and HLS segments, some ALAC and FLAC files) by their moofs.
#include <algorithm>
#include <cstdlib>

#include "demuxers.h"
#include "frames.h"

namespace trmedia {

namespace {

constexpr uint32_t fourcc(const char (&s)[5]) {
    return (uint32_t(uint8_t(s[0])) << 24) | (uint32_t(uint8_t(s[1])) << 16) | (uint32_t(uint8_t(s[2])) << 8) | uint8_t(s[3]);
}

/** One box in memory. */
struct Box {
    uint32_t type;
    const uint8_t *p;  // what is in it
    size_t size;
};

/** The boxes in a stretch of memory, one after another. */
class Boxes {
public:
    Boxes(const uint8_t *p, size_t size) : p_(p), left_(size) {}
    bool next(Box &out) {
        if (left_ < 8) return false;
        uint64_t size = be32(p_);
        size_t header = 8;
        if (size == 1) {
            if (left_ < 16) return false;
            size = be64(p_ + 8);
            header = 16;
        } else if (size == 0) {
            size = left_;
        }
        if (size < header || size > left_) return false;
        out = {be32(p_ + 4), p_ + header, static_cast<size_t>(size) - header};
        p_ += size;
        left_ -= static_cast<size_t>(size);
        return true;
    }
    static bool find(const uint8_t *p, size_t size, uint32_t type, Box &out) {
        Boxes b(p, size);
        while (b.next(out)) if (out.type == type) return true;
        return false;
    }

private:
    const uint8_t *p_;
    size_t left_;
};

struct Sample {
    int64_t offset;
    uint32_t size;
    int64_t time;      // before the edit list
    uint32_t duration;
};

struct Mp4Track {
    Track track;
    uint32_t id = 0;
    bool encrypted = false;
    bool supported = false;
    /** The edit list's start and length; length -1 when it says none. */
    int64_t editStart = 0, editLength = -1;
    std::vector<Sample> samples;
    uint32_t defaultDuration = 0, defaultSize = 0;  // trex
    int64_t tableDuration = 0;                      // the sum of stts
};

struct FragmentPoint { int64_t offset, time; };

class Mp4Demuxer final : public Demuxer {
public:
    Mp4Demuxer(Input &in, const DemuxOptions &options) : options_(options) { in_ = &in; }

    void open() override {
        while (!opened_) {
            if (!topBox(true)) throw Bad{haveMoov_ ? "an MP4 file with no sound in it" : "an MP4 file with no index"};
        }
    }

    bool next(Packet &out) override {
        if (!fragmented_) {
            if (sample_ >= current_.samples.size()) return false;
            const Sample &s = current_.samples[sample_];
            if (!in_->exists(s.offset, s.size)) return false;
            give(s, out);
            sample_++;
            return true;
        }
        while (sample_ >= fragment_.size()) {
            if (!topBox(false)) return false;
        }
        const Sample s = fragment_[sample_];
        if (!in_->exists(s.offset, s.size)) return false;
        give(s, out);
        sample_++;
        nextTime_ = s.time + s.duration;
        return true;
    }

    void seek(int64_t time) override {
        const int64_t from = time + current_.editStart - scale(prerollSamples(current_.track.codec), current_.track.timescale, std::max(1, current_.track.rate));
        anchor_ = true;
        if (!fragmented_) {
            const auto &s = current_.samples;
            auto it = std::upper_bound(s.begin(), s.end(), from, [](int64_t t, const Sample &a) { return t < a.time; });
            sample_ = it == s.begin() ? 0 : static_cast<size_t>(it - s.begin()) - 1;
            return;
        }
        FragmentPoint best{firstMoof_, 0};
        for (const auto &f : index_) {
            if (f.time > from) break;
            best = f;
        }
        fragment_.clear();
        sample_ = 0;
        at_ = best.offset;
        nextTime_ = best.time;
    }

    void segment(int64_t pos) override {
        fragment_.clear();
        sample_ = 0;
        at_ = pos;
        anchor_ = true;
    }

    int64_t keepFrom() const override {
        if (!opened_) return at_;
        if (!fragmented_) return sample_ < current_.samples.size() ? current_.samples[sample_].offset : in_->end();
        return sample_ < fragment_.size() ? fragment_[sample_].offset : at_;
    }

    int64_t timeAt(int64_t pos) const override {
        const auto &list = fragmented_ ? fragment_ : current_.samples;
        if (!list.empty() && (!fragmented_ || pos < list.back().offset + list.back().size)) {
            // Files keep their sound in order.
            auto it = std::upper_bound(list.begin(), list.end(), pos, [](int64_t p, const Sample &a) { return p < a.offset + a.size; });
            if (it == list.end()) return list.back().time + list.back().duration - current_.editStart;
            return it->time - current_.editStart;
        }
        for (size_t i = index_.size(); i-- > 0;) {
            if (index_[i].offset > pos) continue;
            if (i + 1 < index_.size()) {
                return index_[i].time + scale(pos - index_[i].offset, index_[i + 1].time - index_[i].time, index_[i + 1].offset - index_[i].offset) - current_.editStart;
            }
            break;
        }
        if (fragmentBytes_ > 0) return nextTime_ - current_.editStart + scale(pos - at_, fragmentTime_, fragmentBytes_);
        return -1;
    }

    bool canSeek() const override {
        return in_->seekable && !options_.segmented && (!fragmented_ || index_.size() > 1);
    }

    std::vector<Track> tracks() const override {
        std::vector<Track> out;
        for (const auto &t : all_) out.push_back(t.track);
        return out;
    }

private:
    void give(const Sample &s, Packet &out) {
        out.data = in_->need(s.offset, s.size);
        out.size = s.size;
        out.time = s.time - current_.editStart;
        out.duration = s.duration;
        out.trimEnd = 0;
        out.anchor = anchor_;
        anchor_ = false;
    }

    /** Reads or hops over the top-level box at at_. False at the end of the file. */
    bool topBox(bool opening) {
        const uint8_t *p = nullptr;
        size_t n = in_->peek(at_, 16, &p);
        if (n < 8) {
            if (scanning_) return finishScan();
            return false;
        }
        int64_t size = be32(p);
        const uint32_t type = be32(p + 4);
        int64_t header = 8;
        if (size == 1 && n >= 16) { size = static_cast<int64_t>(be64(p + 8)); header = 16; }
        else if (size == 0) size = in_->length > 0 ? in_->length - at_ : INT64_MAX / 4;
        if (size < header) {
            if (scanning_) return finishScan();
            throw Bad{"a broken MP4 file"};
        }
        const int64_t body = at_ + header;
        const int64_t bodySize = size - header;
        switch (type) {
            case fourcc("moov"): {
                if (bodySize > (64 << 20)) throw Bad{"an MP4 file with an index too large to be music"};
                const uint8_t *m = in_->need(body, static_cast<size_t>(bodySize));
                readMoov(m, static_cast<size_t>(bodySize));
                haveMoov_ = true;
                at_ = body + bodySize;
                if (!fragmented_) opened_ = true;
                else if (options_.segmented) { opened_ = true; firstMoof_ = at_; }
                break;
            }
            case fourcc("sidx"): {
                if (options_.segmented || !index_.empty()) { at_ = body + bodySize; break; }
                readSidx(in_->need(body, static_cast<size_t>(bodySize)), static_cast<size_t>(bodySize), body + bodySize);
                at_ = body + bodySize;
                break;
            }
            case fourcc("moof"): {
                if (!haveMoov_) throw Bad{"an MP4 stream that does not start at its beginning"};
                const uint8_t *m = in_->need(body, static_cast<size_t>(bodySize));
                std::vector<Sample> samples;
                readMoof(m, static_cast<size_t>(bodySize), at_, samples);
                if (firstMoof_ < 0) firstMoof_ = at_;
                if (opening && !scanning_) {
                    // No index of its own. On the phone a walk over the fragments is a moment's work.
                    if (index_.empty() && options_.local && in_->length > 0) {
                        scanning_ = true;
                        scanTime_ = samples.empty() ? 0 : samples.front().time;
                    } else {
                        settle();
                        opened_ = true;
                        break;  // the moof is read again by next()
                    }
                }
                if (scanning_) {
                    if (!samples.empty()) {
                        index_.push_back({at_, samples.front().time});
                        scanTime_ = samples.back().time + samples.back().duration;
                        nextTime_ = scanTime_;
                    }
                    at_ = body + bodySize;
                    break;
                }
                if (!samples.empty()) {
                    fragmentTime_ = samples.back().time + samples.back().duration - samples.front().time;
                    fragmentBytes_ = samples.back().offset + samples.back().size - at_;
                }
                // The sound's own box follows: past it now, for its header is behind once the sound is read.
                int64_t after = body + bodySize;
                const uint8_t *d = nullptr;
                if (in_->peek(after, 16, &d) >= 8 && be32(d + 4) == fourcc("mdat")) {
                    const int64_t s = be32(d);
                    after = s == 0 ? INT64_MAX / 4 : after + (s == 1 ? static_cast<int64_t>(be64(d + 8)) : s);
                }
                fragment_ = std::move(samples);
                sample_ = 0;
                at_ = after;
                break;
            }
            default:
                at_ = body + bodySize;
        }
        return true;
    }

    bool finishScan() {
        scanning_ = false;
        settle();
        const int64_t length = scanTime_ - current_.editStart;
        if (current_.track.total < 0 || !index_.empty()) current_.track.total = length;
        track_ = current_.track;
        at_ = firstMoof_;
        nextTime_ = index_.empty() ? 0 : index_.front().time;
        opened_ = true;
        return true;
    }

    /** What is known of the length once the first fragment has been seen. */
    void settle() {
        nextTime_ = 0;
        track_ = current_.track;
        if (in_->length > 0 && track_.total > 0) {
            track_.bitrate = static_cast<int>(std::min<int64_t>(INT32_MAX, scale(in_->length * 8, track_.timescale, track_.total)));
        }
    }

    void readMoov(const uint8_t *p, size_t size) {
        int64_t movieScale = 1000, movieDuration = 0, fragmentsDuration = 0;
        bool fragmented = false;
        std::vector<Mp4Track> found;
        std::string smpb;
        Boxes boxes(p, size);
        Box b;
        while (boxes.next(b)) {
            if (b.type == fourcc("mvhd") && b.size >= 20) {
                if (b.p[0] == 1 && b.size >= 32) { movieScale = be32(b.p + 20); movieDuration = static_cast<int64_t>(be64(b.p + 24)); }
                else { movieScale = be32(b.p + 12); movieDuration = be32(b.p + 16); }
                if (movieScale <= 0) movieScale = 1000;
            }
        }
        boxes = Boxes(p, size);
        while (boxes.next(b)) {
            if (b.type == fourcc("trak")) {
                Mp4Track t;
                if (readTrak(b.p, b.size, movieScale, t)) found.push_back(std::move(t));
            } else if (b.type == fourcc("udta")) {
                smpb = gaplessNote(b.p, b.size);
            }
        }
        boxes = Boxes(p, size);
        while (boxes.next(b)) {
            if (b.type != fourcc("mvex")) continue;
            fragmented = true;
            Boxes inside(b.p, b.size);
            Box x;
            while (inside.next(x)) {
                if (x.type == fourcc("trex") && x.size >= 24) {
                    for (auto &t : found) if (t.id == be32(x.p + 4)) { t.defaultDuration = be32(x.p + 12); t.defaultSize = be32(x.p + 16); }
                } else if (x.type == fourcc("mehd") && x.size >= 8) {
                    fragmentsDuration = x.p[0] == 1 && x.size >= 12 ? static_cast<int64_t>(be64(x.p + 4)) : be32(x.p + 4);
                }
            }
        }
        const Mp4Track *chosen = nullptr;
        for (const auto &t : found) if (!chosen && t.supported && !t.encrypted) chosen = &t;
        if (!chosen) {
            for (const auto &t : found) if (t.encrypted) throw Bad{"a protected file", true};
            for (const auto &t : found) throw Bad{"no decoder for " + t.track.codecs, true};
            throw Bad{"an MP4 file with no sound in it"};
        }
        Mp4Track t = *chosen;
        // Fragments follow even where the first samples are in the moov.
        fragmented_ = fragmented && t.samples.empty();
        Track &k = t.track;
        if (!smpb.empty() && t.editStart == 0) applyGaplessNote(smpb, t);
        if (!fragmented_) {
            const int64_t whole = t.tableDuration - t.editStart;
            k.total = whole;
            k.totalIsExact = true;
            // The edit list is written in the movie's coarse units, so where it says the
            // same as the table to within one of those, the table is the finer one.
            const int64_t unit = std::max<int64_t>(2, 2 * k.timescale / movieScale);
            if (t.editLength > 0 && t.editLength < whole - unit) k.total = t.editLength;
            int64_t bytes = 0;
            for (const auto &s : t.samples) bytes += s.size;
            if (k.bitrate <= 0 && t.tableDuration > 0) k.bitrate = static_cast<int>(std::min<int64_t>(INT32_MAX, scale(bytes * 8, k.timescale, t.tableDuration)));
        } else {
            const int64_t length = fragmentsDuration > 0 ? fragmentsDuration : movieDuration;
            if (length > 0) k.total = scale(length, k.timescale, movieScale);
            else if (t.editLength > 0) k.total = t.editLength;
            k.totalIsExact = false;
        }
        const bool again = haveMoov_;
        const bool same = again && k.sameDecoder(current_.track);
        const int64_t total = current_.track.total;
        all_ = std::move(found);
        current_ = std::move(t);
        if (again && options_.segmented) current_.track.total = total;
        track_ = current_.track;
        if (again && !same) trackVersion++;
        if (!again) { sample_ = 0; anchor_ = true; }
    }

    bool readTrak(const uint8_t *p, size_t size, int64_t movieScale, Mp4Track &t) {
        Box tkhd, mdia, mdhd, hdlr, minf, stbl, stsd, edts, elst;
        if (!Boxes::find(p, size, fourcc("mdia"), mdia) || !Boxes::find(mdia.p, mdia.size, fourcc("hdlr"), hdlr) ||
            hdlr.size < 12 || be32(hdlr.p + 8) != fourcc("soun")) return false;
        if (!Boxes::find(mdia.p, mdia.size, fourcc("mdhd"), mdhd) || mdhd.size < 20 ||
            !Boxes::find(mdia.p, mdia.size, fourcc("minf"), minf) || !Boxes::find(minf.p, minf.size, fourcc("stbl"), stbl) ||
            !Boxes::find(stbl.p, stbl.size, fourcc("stsd"), stsd)) return false;
        if (Boxes::find(p, size, fourcc("tkhd"), tkhd) && tkhd.size >= 24) t.id = tkhd.p[0] == 1 ? be32(tkhd.p + 20) : be32(tkhd.p + 12);
        t.track.timescale = mdhd.p[0] == 1 && mdhd.size >= 24 ? be32(mdhd.p + 20) : be32(mdhd.p + 12);
        if (t.track.timescale <= 0) return false;
        readEntry(stsd.p, stsd.size, t);
        if (Boxes::find(p, size, fourcc("edts"), edts) && Boxes::find(edts.p, edts.size, fourcc("elst"), elst) && elst.size >= 8) {
            const bool wide = elst.p[0] == 1;
            const size_t each = wide ? 20 : 12;
            const uint32_t count = be32(elst.p + 4);
            for (uint32_t i = 0; i < count && 8 + (i + 1) * each <= elst.size; i++) {
                const uint8_t *e = elst.p + 8 + i * each;
                const int64_t length = wide ? static_cast<int64_t>(be64(e)) : be32(e);
                const int64_t start = wide ? static_cast<int64_t>(be64(e + 8)) : static_cast<int32_t>(be32(e + 4));
                if (start < 0) continue;  // an empty edit: silence before, which nothing here waits for
                t.editStart = start;
                t.editLength = length > 0 ? scaleRound(length, t.track.timescale, movieScale) : -1;
                break;
            }
        }
        return readTables(stbl, t);
    }

    bool readTables(const Box &stbl, Mp4Track &t) {
        Box stts, stsc, stsz, stco;
        bool wide = false, compact = false;
        if (!Boxes::find(stbl.p, stbl.size, fourcc("stts"), stts) || !Boxes::find(stbl.p, stbl.size, fourcc("stsc"), stsc)) return true;
        if (!Boxes::find(stbl.p, stbl.size, fourcc("stsz"), stsz)) {
            if (!Boxes::find(stbl.p, stbl.size, fourcc("stz2"), stsz)) return true;
            compact = true;
        }
        if (!Boxes::find(stbl.p, stbl.size, fourcc("stco"), stco)) {
            if (!Boxes::find(stbl.p, stbl.size, fourcc("co64"), stco)) return true;
            wide = true;
        }
        if (stts.size < 8 || stsc.size < 8 || stsz.size < 12 || stco.size < 8) return true;
        const uint32_t fixed = compact ? 0 : be32(stsz.p + 4);
        const int field = compact ? stsz.p[7] : 32;
        const uint32_t count = be32(stsz.p + 8);
        const uint32_t chunks = static_cast<uint32_t>(std::min<size_t>(be32(stco.p + 4), (stco.size - 8) / (wide ? 8 : 4)));
        const uint32_t runs = static_cast<uint32_t>(std::min<size_t>(be32(stsc.p + 4), (stsc.size - 8) / 12));
        const uint32_t times = static_cast<uint32_t>(std::min<size_t>(be32(stts.p + 4), (stts.size - 8) / 8));
        if (fixed == 0 && (stsz.size - 12) * 8 / static_cast<size_t>(std::max(1, field)) < count) return true;
        const bool raw = t.track.codec == Codec::Pcm;
        const uint32_t frameBytes = raw ? static_cast<uint32_t>(t.track.pcm.bytes * t.track.channels) : 0;
        uint32_t sample = 0, timeRun = 0, timeLeft = times > 0 ? be32(stts.p + 8) : 0;
        int64_t time = 0;
        t.samples.reserve(raw ? chunks : count);
        for (uint32_t c = 0, run = 0; c < chunks && sample < count; c++) {
            while (run + 1 < runs && be32(stsc.p + 8 + (run + 1) * 12) <= c + 1) run++;
            const uint32_t perChunk = run < runs ? be32(stsc.p + 8 + run * 12 + 4) : 0;
            int64_t offset = wide ? static_cast<int64_t>(be64(stco.p + 8 + c * 8)) : be32(stco.p + 8 + c * 4);
            if (raw && frameBytes > 0) {
                // Raw sound has a sample a frame: taken some thousand at a time instead.
                uint32_t left = std::min(perChunk, count - sample);
                sample += left;
                while (left > 0) {
                    const uint32_t n = std::min<uint32_t>(left, 4096);
                    t.samples.push_back({offset, n * frameBytes, time, n});
                    offset += static_cast<int64_t>(n) * frameBytes;
                    time += n;
                    left -= n;
                }
                continue;
            }
            for (uint32_t i = 0; i < perChunk && sample < count; i++, sample++) {
                uint32_t size = fixed;
                if (size == 0) {
                    const uint8_t *e = stsz.p + 12;
                    if (field == 32) size = be32(e + sample * 4);
                    else if (field == 16) size = be16(e + sample * 2);
                    else if (field == 8) size = e[sample];
                    else size = (sample & 1) ? e[sample / 2] & 15 : e[sample / 2] >> 4;
                }
                while (timeLeft == 0 && timeRun + 1 < times) timeLeft = be32(stts.p + 8 + ++timeRun * 8);
                const uint32_t duration = times > 0 ? be32(stts.p + 8 + timeRun * 8 + 4) : 0;
                if (timeLeft > 0) timeLeft--;
                if (size > 0) t.samples.push_back({offset, size, time, duration});
                offset += size;
                time += duration;
            }
        }
        t.tableDuration = time;
        return true;
    }

    void readEntry(const uint8_t *p, size_t size, Mp4Track &t) {
        Boxes entries(p + 8, size >= 8 ? size - 8 : 0);
        Box e;
        while (entries.next(e)) {
            if (e.size < 28) continue;
            Track &k = t.track;
            uint32_t type = e.type;
            const int version = static_cast<int>(be16(e.p + 8));
            k.channels = static_cast<int>(be16(e.p + 16));
            k.bits = static_cast<int>(be16(e.p + 18));
            k.rate = static_cast<int>(be32(e.p + 24) >> 16);
            size_t inside = 28;
            uint32_t lpcmFlags = 0;
            if (version == 1) {
                inside = 44;
            } else if (version == 2 && e.size >= 64) {
                uint64_t raw = be64(e.p + 32);
                double rate;
                std::memcpy(&rate, &raw, 8);
                k.rate = static_cast<int>(rate + 0.5);
                k.channels = static_cast<int>(be32(e.p + 40));
                k.bits = static_cast<int>(be32(e.p + 48));
                lpcmFlags = be32(e.p + 52);
                inside = 64;
            }
            if (inside > e.size) continue;
            const uint8_t *more = e.p + inside;
            size_t moreSize = e.size - inside;
            Box x;
            if (Boxes::find(more, moreSize, fourcc("wave"), x)) { more = x.p; moreSize = x.size; }
            if (type == fourcc("enca")) {
                t.encrypted = true;
                if (Boxes::find(more, moreSize, fourcc("sinf"), x)) {
                    Box f;
                    if (Boxes::find(x.p, x.size, fourcc("frma"), f) && f.size >= 4) type = be32(f.p);
                }
            }
            const int bits = k.bits;
            k.bits = 0;
            char name[5] = {static_cast<char>(type >> 24), static_cast<char>(type >> 16), static_cast<char>(type >> 8), static_cast<char>(type), 0};
            k.codecs = name;
            if (type == fourcc("mp4a")) {
                if (Boxes::find(more, moreSize, fourcc("esds"), x)) t.supported = readEsds(x.p, x.size, k);
            } else if (type == fourcc("alac")) {
                if (Boxes::find(more, moreSize, fourcc("alac"), x)) t.supported = readAlacConfig(x.p, x.size, k);
            } else if (type == fourcc("fLaC")) {
                if (Boxes::find(more, moreSize, fourcc("dfLa"), x) && x.size >= 8 + 34) {
                    const int64_t timescale = k.timescale;
                    t.supported = readStreamInfo(x.p + 8, x.size - 8, k);
                    k.timescale = timescale;
                    k.total = -1;
                }
            } else if (type == fourcc("Opus")) {
                if (Boxes::find(more, moreSize, fourcc("dOps"), x) && x.size >= 11) {
                    // The same fields as OpusHead, but high byte first.
                    std::vector<uint8_t> head = {'O', 'p', 'u', 's', 'H', 'e', 'a', 'd', 1, x.p[1], x.p[3], x.p[2],
                                                 x.p[7], x.p[6], x.p[5], x.p[4], x.p[9], x.p[8], x.p[10]};
                    head.insert(head.end(), x.p + 11, x.p + x.size);
                    int skip = 0;
                    t.supported = readOpusHead(head.data(), head.size(), k, skip);
                }
            } else if (type == fourcc("ac-3") || type == fourcc("ec-3")) {
                k.codec = type == fourcc("ac-3") ? Codec::Ac3 : Codec::Eac3;
                k.frameSamples = 1536;
                static const int channels[8] = {2, 1, 2, 3, 3, 4, 4, 5};
                if (k.codec == Codec::Ac3 && Boxes::find(more, moreSize, fourcc("dac3"), x) && x.size >= 3) {
                    Bits b(x.p, x.size);
                    b.skip(2 + 5 + 3);
                    const uint32_t mode = b.get(3);
                    k.channels = channels[mode] + static_cast<int>(b.one());
                } else if (k.codec == Codec::Eac3 && Boxes::find(more, moreSize, fourcc("dec3"), x) && x.size >= 5) {
                    Bits b(x.p, x.size);
                    k.bitrate = static_cast<int>(b.get(13)) * 1000;
                    const uint32_t others = b.get(3);
                    b.skip(2 + 5 + 1 + 1 + 3);
                    const uint32_t mode = b.get(3);
                    k.channels = channels[mode] + static_cast<int>(b.one());
                    b.skip(3);
                    const uint32_t dependents = b.get(4);
                    if (dependents > 0) {
                        const uint32_t places = b.get(9);
                        for (int i = 0; i < 9; i++) if (places & (1u << i)) k.channels += i <= 1 || (i >= 4 && i <= 6) ? 2 : 1;
                    } else {
                        b.skip(1);
                    }
                    if (others == 0 && b.left() >= 16) {
                        b.skip(7);
                        k.joc = b.one() == 1;
                    }
                }
                t.supported = k.rate > 0;
            } else if (type == fourcc(".mp3") || type == 0x6D730055) {
                k.codec = Codec::Mp3;
                k.frameSamples = 1152;
                k.codecs = "mp4a.6B";
                t.supported = k.rate > 0;
            } else {
                t.supported = readRaw(type, bits, lpcmFlags, more, moreSize, k);
            }
            return;
        }
    }

    bool readRaw(uint32_t type, int bits, uint32_t flags, const uint8_t *more, size_t moreSize, Track &k) {
        PcmLayout l;
        l.bigEndian = true;
        l.bytes = (bits + 7) / 8;
        Box x;
        const bool littleNote = Boxes::find(more, moreSize, fourcc("enda"), x) && x.size >= 2 && x.p[1] == 1;
        switch (type) {
            case fourcc("sowt"): l.bigEndian = false; break;
            case fourcc("twos"): break;
            case fourcc("raw "): l.bytes = 1; l.isUnsigned = true; bits = 8; break;
            case fourcc("in24"): l.bytes = 3; bits = 24; l.bigEndian = !littleNote; break;
            case fourcc("in32"): l.bytes = 4; bits = 32; l.bigEndian = !littleNote; break;
            case fourcc("fl32"): l.kind = PcmLayout::Float; l.bytes = 4; bits = 32; l.bigEndian = !littleNote; break;
            case fourcc("fl64"): l.kind = PcmLayout::Float; l.bytes = 8; bits = 64; l.bigEndian = !littleNote; break;
            case fourcc("alaw"): l.kind = PcmLayout::ALaw; l.bytes = 1; bits = 16; break;
            case fourcc("ulaw"): l.kind = PcmLayout::MuLaw; l.bytes = 1; bits = 16; break;
            case fourcc("lpcm"):
                l.kind = (flags & 1) ? PcmLayout::Float : PcmLayout::Integer;
                l.bigEndian = (flags & 2) != 0;
                l.isUnsigned = !(flags & 1) && !(flags & 4);
                break;
            case fourcc("ipcm"): case fourcc("fpcm"): {
                l.kind = type == fourcc("fpcm") ? PcmLayout::Float : PcmLayout::Integer;
                if (!Boxes::find(more, moreSize, fourcc("pcmC"), x) || x.size < 6) return false;
                l.bigEndian = !(x.p[4] & 1);
                bits = x.p[5];
                l.bytes = (bits + 7) / 8;
                break;
            }
            default: return false;
        }
        if (l.bytes < 1 || l.bytes > (l.kind == PcmLayout::Float ? 8 : 4) || k.channels <= 0 || k.rate <= 0) return false;
        k.codec = Codec::Pcm;
        k.pcm = l;
        k.bits = bits;
        return true;
    }

    /** The descriptors of an esds: what kind of stream, and its AudioSpecificConfig. */
    static bool readEsds(const uint8_t *p, size_t size, Track &k) {
        size_t at = 4;
        uint8_t object = 0;
        while (at + 2 <= size) {
            const uint8_t tag = p[at++];
            size_t length = 0;
            for (int i = 0; i < 4 && at < size; i++) {
                const uint8_t b = p[at++];
                length = (length << 7) | (b & 127);
                if (!(b & 128)) break;
            }
            if (tag == 3) {
                if (at + 3 > size) return false;
                const uint8_t flags = p[at + 2];
                at += 3;
                if (flags & 0x80) at += 2;
                if ((flags & 0x40) && at < size) at += 1 + p[at];
                if (flags & 0x20) at += 2;
            } else if (tag == 4) {
                if (at + 13 > size) return false;
                object = p[at];
                k.bitrate = static_cast<int>(std::min<uint32_t>(be32(p + at + 9), INT32_MAX));
                at += 13;
                if (object == 0x69 || object == 0x6B) {
                    k.codec = Codec::Mp3;
                    k.frameSamples = object == 0x6B ? 1152 : 576;
                    k.codecs = "mp4a.6B";
                    return k.rate > 0;
                }
            } else if (tag == 5) {
                if (length == 0 || length > size - at) return false;
                if (object != 0x40 && object != 0x66 && object != 0x67 && object != 0x68) {
                    char name[16];
                    std::snprintf(name, sizeof name, "mp4a.%02X", object);
                    k.codecs = name;
                    return false;
                }
                return readAudioSpecificConfig(std::vector<uint8_t>(p + at, p + at + length), k);
            } else {
                at += length;
            }
        }
        return false;
    }

    /** iTunes's note of what its encoder added: " 00000000 00000840 000001CA 00000000003F31F6 ...". */
    static std::string gaplessNote(const uint8_t *p, size_t size) {
        Box meta, ilst, x;
        if (!Boxes::find(p, size, fourcc("meta"), meta) || meta.size < 4) return "";
        if (!Boxes::find(meta.p + 4, meta.size - 4, fourcc("ilst"), ilst) && !Boxes::find(meta.p, meta.size, fourcc("ilst"), ilst)) return "";
        Boxes items(ilst.p, ilst.size);
        while (items.next(x)) {
            if (x.type != fourcc("----")) continue;
            Box name, data;
            if (!Boxes::find(x.p, x.size, fourcc("name"), name) || !Boxes::find(x.p, x.size, fourcc("data"), data)) continue;
            if (name.size < 12 || data.size < 8) continue;
            if (std::string(reinterpret_cast<const char *>(name.p + 4), name.size - 4) != "iTunSMPB") continue;
            return std::string(reinterpret_cast<const char *>(data.p + 8), data.size - 8);
        }
        return "";
    }

    static void applyGaplessNote(const std::string &note, Mp4Track &t) {
        unsigned delay = 0, padding = 0;
        unsigned long long samples = 0;
        if (std::sscanf(note.c_str(), " %*x %x %x %llx", &delay, &padding, &samples) != 3) return;
        if (delay == 0 && padding == 0) return;
        const Track &k = t.track;
        const int64_t start = scaleRound(delay, k.timescale, std::max(1, k.rate));
        const int64_t length = samples > 0 ? scaleRound(static_cast<int64_t>(samples), k.timescale, std::max(1, k.rate)) : 0;
        if (start >= t.tableDuration || start + length > t.tableDuration + k.timescale / 10) return;
        t.editStart = start;
        if (length > 0) t.tableDuration = std::min(t.tableDuration, start + length);
    }

    void readSidx(const uint8_t *p, size_t size, int64_t after) {
        if (size < 24) return;
        const bool wide = p[0] == 1;
        const int64_t scaleOf = be32(p + 8);
        size_t at = 12;
        int64_t time, offset;
        if (wide) { time = static_cast<int64_t>(be64(p + at)); offset = static_cast<int64_t>(be64(p + at + 8)); at += 16; }
        else { time = be32(p + at); offset = be32(p + at + 4); at += 8; }
        if (scaleOf <= 0 || at + 4 > size) return;
        const uint32_t count = be16(p + at + 2);
        at += 4;
        offset += after;
        const int64_t mine = current_.track.timescale > 0 ? current_.track.timescale : scaleOf;
        for (uint32_t i = 0; i < count && at + 12 <= size; i++, at += 12) {
            if (be32(p + at) & 0x80000000u) { index_.clear(); return; }  // an index of indexes
            index_.push_back({offset, scaleRound(time, mine, scaleOf)});
            offset += be32(p + at) & 0x7FFFFFFF;
            time += be32(p + at + 4);
        }
        if (!index_.empty()) current_.track.total = scaleRound(time, mine, scaleOf) - current_.editStart;
    }

    void readMoof(const uint8_t *p, size_t size, int64_t moofAt, std::vector<Sample> &out) {
        Boxes boxes(p, size);
        Box traf;
        while (boxes.next(traf)) {
            if (traf.type != fourcc("traf")) continue;
            Box tfhd, tfdt;
            if (!Boxes::find(traf.p, traf.size, fourcc("tfhd"), tfhd) || tfhd.size < 8) continue;
            if (current_.id != 0 && be32(tfhd.p + 4) != current_.id && all_.size() > 0 && !options_.segmented) continue;
            const uint32_t flags = be24(tfhd.p + 1);
            size_t at = 8;
            int64_t base = moofAt;
            uint32_t duration = current_.defaultDuration, sampleSize = current_.defaultSize;
            auto field = [&](size_t n) { const uint8_t *f = at + n <= tfhd.size ? tfhd.p + at : nullptr; at += n; return f; };
            if (flags & 0x01) if (auto f = field(8)) base = static_cast<int64_t>(be64(f));
            if (flags & 0x02) field(4);
            if (flags & 0x08) if (auto f = field(4)) duration = be32(f);
            if (flags & 0x10) if (auto f = field(4)) sampleSize = be32(f);
            int64_t time = nextTime_;
            if (Boxes::find(traf.p, traf.size, fourcc("tfdt"), tfdt) && tfdt.size >= 8) {
                time = tfdt.p[0] == 1 && tfdt.size >= 12 ? static_cast<int64_t>(be64(tfdt.p + 4)) : be32(tfdt.p + 4);
            }
            int64_t data = base;
            Boxes runs(traf.p, traf.size);
            Box trun;
            while (runs.next(trun)) {
                if (trun.type != fourcc("trun") || trun.size < 8) continue;
                const uint32_t f = be24(trun.p + 1);
                const uint32_t count = be32(trun.p + 4);
                size_t i = 8;
                if (f & 0x001) { if (i + 4 > trun.size) break; data = base + static_cast<int32_t>(be32(trun.p + i)); i += 4; }
                if (f & 0x004) i += 4;
                const size_t each = 4 * static_cast<size_t>(!!(f & 0x100) + !!(f & 0x200) + !!(f & 0x400) + !!(f & 0x800));
                if (each > 0 && (i > trun.size || (trun.size - i) / each < count)) break;
                if (each == 0 && count > 1000000) break;
                for (uint32_t s = 0; s < count; s++) {
                    uint32_t d = duration, n = sampleSize;
                    if (f & 0x100) { d = be32(trun.p + i); i += 4; }
                    if (f & 0x200) { n = be32(trun.p + i); i += 4; }
                    if (f & 0x400) i += 4;
                    if (f & 0x800) i += 4;
                    if (n > 0) out.push_back({data, n, time, d});
                    data += n;
                    time += d;
                }
            }
            return;
        }
    }

    const DemuxOptions options_;
    int64_t at_ = 0;
    bool haveMoov_ = false, opened_ = false, fragmented_ = false, scanning_ = false, anchor_ = true;
    std::vector<Mp4Track> all_;
    Mp4Track current_;
    size_t sample_ = 0;
    std::vector<Sample> fragment_;
    std::vector<FragmentPoint> index_;
    int64_t firstMoof_ = -1, scanTime_ = 0, nextTime_ = 0;
    int64_t fragmentTime_ = 0, fragmentBytes_ = 0;
};

}  // namespace

std::unique_ptr<Demuxer> makeMp4Demuxer(Input &in, const DemuxOptions &options) {
    return std::make_unique<Mp4Demuxer>(in, options);
}

}  // namespace trmedia
