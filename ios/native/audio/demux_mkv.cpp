// Matroska and WebM: YouTube's and SoundCloud's Opus, and .mka and .mkv files.
#include <algorithm>

#include "demuxers.h"
#include "frames.h"

namespace trmedia {

namespace {

enum : uint32_t {
    kEbml = 0x1A45DFA3, kSegment = 0x18538067, kSeekHead = 0x114D9B74, kSeek = 0x4DBB, kSeekId = 0x53AB, kSeekPosition = 0x53AC,
    kInfo = 0x1549A966, kTimecodeScale = 0x2AD7B1, kDuration = 0x4489, kTracks = 0x1654AE6B, kTrackEntry = 0xAE, kTrackNumber = 0xD7,
    kTrackType = 0x83, kCodecId = 0x86, kCodecPrivate = 0x63A2, kCodecDelay = 0x56AA, kDefaultDuration = 0x23E383, kAudio = 0xE1,
    kSamplingFrequency = 0xB5, kOutputFrequency = 0x78B5, kChannels = 0x9F, kBitDepth = 0x6264, kEncodings = 0x6D80, kEncoding = 0x6240,
    kCompression = 0x5034, kCompAlgo = 0x4254, kCompSettings = 0x4255, kEncryption = 0x5035, kCues = 0x1C53BB6B, kCuePoint = 0xBB,
    kCueTime = 0xB3, kCuePositions = 0xB7, kCueTrack = 0xF7, kCueCluster = 0xF1, kCluster = 0x1F43B675, kTimecode = 0xE7,
    kSimpleBlock = 0xA3, kBlockGroup = 0xA0, kBlock = 0xA1, kDiscardPadding = 0x75A2,
};

constexpr int64_t kUnknownSize = -1;

struct Element {
    uint32_t id;
    const uint8_t *p;
    size_t size;
};

/** An element's id and size. Its header's length, or 0 when [size] is too little to say. */
size_t readElement(const uint8_t *p, size_t size, uint32_t &id, int64_t &length) {
    if (size < 2 || p[0] == 0) return 0;
    const size_t idSize = static_cast<size_t>(__builtin_clz(static_cast<uint32_t>(p[0]) << 24)) + 1;
    if (idSize > 4 || size < idSize + 1) return 0;
    id = 0;
    for (size_t i = 0; i < idSize; i++) id = (id << 8) | p[i];
    const uint8_t lead = p[idSize];
    if (lead == 0) return 0;
    const size_t lengthSize = static_cast<size_t>(__builtin_clz(static_cast<uint32_t>(lead) << 24)) + 1;
    if (size < idSize + lengthSize) return 0;
    uint64_t v = lead & (0xFFu >> lengthSize);
    bool ones = v == (0xFFu >> lengthSize);
    for (size_t i = 1; i < lengthSize; i++) {
        v = (v << 8) | p[idSize + i];
        ones = ones && p[idSize + i] == 0xFF;
    }
    length = ones ? kUnknownSize : static_cast<int64_t>(v);
    return idSize + lengthSize;
}

class Elements {
public:
    Elements(const uint8_t *p, size_t size) : p_(p), left_(size) {}
    explicit Elements(const Element &e) : Elements(e.p, e.size) {}
    bool next(Element &out) {
        int64_t length;
        const size_t header = readElement(p_, left_, out.id, length);
        if (header == 0) return false;
        size_t size = length == kUnknownSize ? left_ - header : static_cast<size_t>(length);
        if (size > left_ - header) return false;
        out.p = p_ + header;
        out.size = size;
        p_ += header + size;
        left_ -= header + size;
        return true;
    }

private:
    const uint8_t *p_;
    size_t left_;
};

uint64_t number(const Element &e) {
    uint64_t v = 0;
    for (size_t i = 0; i < e.size && i < 8; i++) v = (v << 8) | e.p[i];
    return v;
}

int64_t signedNumber(const Element &e) {
    if (e.size == 0 || e.size > 8) return 0;
    const int shift = static_cast<int>(64 - e.size * 8);
    return static_cast<int64_t>(number(e) << shift) >> shift;
}

double real(const Element &e) {
    if (e.size == 4) { const uint32_t v = be32(e.p); float f; std::memcpy(&f, &v, 4); return f; }
    if (e.size == 8) { const uint64_t v = be64(e.p); double d; std::memcpy(&d, &v, 8); return d; }
    return 0;
}

struct MkvTrack {
    Track track;
    uint64_t number = 0;
    int64_t delayNs = 0;
    std::vector<uint8_t> prefix;  // taken off every packet by "header stripping"
    bool supported = false, encrypted = false;
    int64_t defaultNs = 0;
};

struct Piece { size_t at, size; int64_t time; };
struct Cue { int64_t timeNs, cluster; };

class MatroskaDemuxer final : public Demuxer {
public:
    MatroskaDemuxer(Input &in, const DemuxOptions &options) : options_(options) { in_ = &in; }

    void open() override {
        while (!opened_) {
            if (!element(true)) throw Bad{"a Matroska file with no sound"};
        }
    }

    bool next(Packet &out) override {
        if (seekPending_ && !startSeek()) return false;
        while (packet_ >= pieces_.size()) {
            if (!element(false)) return false;
        }
        const Piece &p = pieces_[packet_];
        out.data = held_.data() + p.at;
        out.size = p.size;
        out.time = p.time;
        out.duration = 0;
        out.trimEnd = packet_ + 1 == pieces_.size() ? discard_ : 0;
        out.anchor = anchor_;
        anchor_ = false;
        packet_++;
        return true;
    }

    void seek(int64_t time) override {
        const int64_t from = time - scale(prerollSamples(track_.codec), track_.timescale, std::max(1, track_.rate));
        targetNs_ = std::max<int64_t>(0, scale(from, 1000000000, track_.timescale) + current_.delayNs);
        seekPending_ = true;
        pieces_.clear();
        packet_ = 0;
        anchor_ = true;
    }

    int64_t keepFrom() const override { return at_; }

    int64_t timeAt(int64_t pos) const override {
        if (track_.total <= 0 || in_->length <= firstCluster_) return -1;
        return toUnits(clusterNs_) + scale(pos - at_, track_.total, in_->length - firstCluster_);
    }

    bool canSeek() const override { return in_->seekable && !options_.segmented && (cuesAt_ >= 0 || !cues_.empty() || options_.local); }

    void segment(int64_t pos) override {
        at_ = pos;
        pieces_.clear();
        packet_ = 0;
        anchor_ = true;
    }

    std::vector<Track> tracks() const override {
        std::vector<Track> out;
        for (const auto &t : all_) out.push_back(t.track);
        return out;
    }

private:
    int64_t toUnits(int64_t ns) const { return scaleRound(ns - current_.delayNs, track_.timescale, 1000000000); }

    /** Reads the element at at_: into it when it holds others, past it otherwise. */
    bool element(bool opening) {
        const uint8_t *p = nullptr;
        const size_t n = in_->peek(at_, 12, &p);
        uint32_t id = 0;
        int64_t size = 0;
        const size_t header = readElement(p, n, id, size);
        if (header == 0) {
            if (n < 12 || !opened_) return false;
            // Damaged: on to the next cluster.
            const size_t more = in_->peek(at_ + 1, 4096, &p);
            size_t i = 0;
            while (i + 4 <= more && be32(p + i) != kCluster) i++;
            if (i + 4 > more && more < 4096) return false;
            at_ += 1 + static_cast<int64_t>(i);
            return true;
        }
        const int64_t body = at_ + static_cast<int64_t>(header);
        auto whole = [&]() -> Element {
            if (size == kUnknownSize || size > (64 << 20)) throw Bad{"a broken Matroska file"};
            return {id, in_->need(body, static_cast<size_t>(size)), static_cast<size_t>(size)};
        };
        switch (id) {
            case kSegment:
                segmentAt_ = body;
                at_ = body;
                return true;
            case kSeekHead: {
                Elements list(whole());
                Element e;
                while (list.next(e)) {
                    if (e.id != kSeek) continue;
                    Elements one(e);
                    Element x;
                    uint32_t what = 0;
                    int64_t where = -1;
                    while (one.next(x)) {
                        if (x.id == kSeekId) what = static_cast<uint32_t>(number(x));
                        else if (x.id == kSeekPosition) where = static_cast<int64_t>(number(x));
                    }
                    if (what == kCues && where >= 0) cuesAt_ = segmentAt_ + where;
                }
                break;
            }
            case kInfo: {
                Elements list(whole());
                Element e;
                double duration = 0;
                while (list.next(e)) {
                    if (e.id == kTimecodeScale) unitNs_ = static_cast<int64_t>(number(e));
                    else if (e.id == kDuration) duration = real(e);
                }
                if (unitNs_ <= 0) unitNs_ = 1000000;
                durationNs_ = static_cast<int64_t>(duration * static_cast<double>(unitNs_));
                break;
            }
            case kTracks: readTracks(whole()); break;
            case kCues: readCues(whole()); break;
            case kCluster:
                if (all_.empty()) throw Bad{"a Matroska file with no tracks"};
                clusterAt_ = at_;
                if (opening) {
                    firstCluster_ = at_;
                    opened_ = true;  // read again by next()
                    settle();
                    return true;
                }
                at_ = body;
                return true;
            case kTimecode:
                clusterNs_ = static_cast<int64_t>(number(whole())) * unitNs_;
                break;
            case kSimpleBlock:
                if (opened_) { const Element e = whole(); block(e.p, e.size, 0); }
                break;
            case kBlockGroup: {
                if (!opened_) break;
                Elements list(whole());
                Element e, found{0, nullptr, 0};
                int64_t padding = 0;
                while (list.next(e)) {
                    if (e.id == kBlock) found = e;
                    else if (e.id == kDiscardPadding) padding = signedNumber(e);
                }
                if (found.p) block(found.p, found.size, padding);
                break;
            }
            default: break;
        }
        if (size == kUnknownSize) { at_ = body; return true; }
        at_ = body + size;
        return true;
    }

    void settle() {
        track_ = current_.track;
        if (durationNs_ > 0) {
            track_.total = scaleRound(durationNs_, track_.timescale, 1000000000);
            track_.totalIsExact = false;
            if (track_.bitrate <= 0 && in_->length > 0) track_.bitrate = static_cast<int>(std::min<int64_t>(INT32_MAX, scale(in_->length * 8, 1000000000, durationNs_)));
        }
    }

    void readTracks(const Element &all) {
        std::vector<MkvTrack> found;
        Elements list(all);
        Element e;
        while (list.next(e)) {
            if (e.id != kTrackEntry) continue;
            MkvTrack t;
            uint64_t type = 0;
            std::string codec;
            std::vector<uint8_t> config;
            double rate = 8000, heardRate = 0;
            int channels = 1, bits = 0;
            Elements entry(e);
            Element x;
            while (entry.next(x)) {
                switch (x.id) {
                    case kTrackNumber: t.number = number(x); break;
                    case kTrackType: type = number(x); break;
                    case kCodecId: codec.assign(reinterpret_cast<const char *>(x.p), x.size); break;
                    case kCodecPrivate: config.assign(x.p, x.p + x.size); break;
                    case kCodecDelay: t.delayNs = static_cast<int64_t>(number(x)); break;
                    case kDefaultDuration: t.defaultNs = static_cast<int64_t>(number(x)); break;
                    case kAudio: {
                        Elements audio(x);
                        Element a;
                        while (audio.next(a)) {
                            if (a.id == kSamplingFrequency) rate = real(a);
                            else if (a.id == kOutputFrequency) heardRate = real(a);
                            else if (a.id == kChannels) channels = static_cast<int>(number(a));
                            else if (a.id == kBitDepth) bits = static_cast<int>(number(a));
                        }
                        break;
                    }
                    case kEncodings: readEncodings(x, t); break;
                    default: break;
                }
            }
            while (!codec.empty() && codec.back() == 0) codec.pop_back();
            if (type != 2) continue;
            describe(codec, config, heardRate > 0 ? heardRate : rate, channels, bits, t);
            found.push_back(std::move(t));
        }
        const MkvTrack *chosen = nullptr;
        for (const auto &t : found) if (!chosen && t.supported && !t.encrypted) chosen = &t;
        if (!chosen) {
            for (const auto &t : found) throw Bad{t.encrypted ? "a protected file" : "no decoder for " + t.track.codecs, true};
            throw Bad{"a Matroska file with no sound in it"};
        }
        current_ = *chosen;
        all_ = std::move(found);
        track_ = current_.track;
    }

    static void readEncodings(const Element &all, MkvTrack &t) {
        Elements list(all);
        Element e;
        while (list.next(e)) {
            if (e.id != kEncoding) continue;
            Elements one(e);
            Element x;
            while (one.next(x)) {
                if (x.id == kEncryption) t.encrypted = true;
                if (x.id != kCompression) continue;
                uint64_t algorithm = 0;
                std::vector<uint8_t> settings;
                Elements c(x);
                Element y;
                while (c.next(y)) {
                    if (y.id == kCompAlgo) algorithm = number(y);
                    else if (y.id == kCompSettings) settings.assign(y.p, y.p + y.size);
                }
                if (algorithm == 3) t.prefix = settings;
                else t.encrypted = true;  // zlib and the like: nobody does this to sound
            }
        }
    }

    static void describe(const std::string &codec, const std::vector<uint8_t> &config, double rate, int channels, int bits, MkvTrack &t) {
        Track &k = t.track;
        k.rate = static_cast<int>(rate + 0.5);
        k.channels = channels;
        k.codecs = codec;
        if (codec == "A_OPUS") {
            int skip = 0;
            t.supported = readOpusHead(config.data(), config.size(), k, skip);
            if (t.delayNs == 0) t.delayNs = scaleRound(skip, 1000000000, 48000);
        } else if (codec == "A_VORBIS") {
            // Two lengths laced as Xiph does, then the three headers.
            if (config.size() > 3 && config[0] == 2) {
                size_t at = 1, sizes[2] = {0, 0};
                for (size_t &s : sizes) {
                    while (at < config.size() && config[at] == 255) { s += 255; at++; }
                    if (at < config.size()) s += config[at++];
                }
                if (at + sizes[0] + sizes[1] < config.size() && sizes[0] >= 30) {
                    const uint8_t *p = config.data() + at;
                    const uint8_t *end = config.data() + config.size();
                    k.config = vorbisConfig({{p, p + sizes[0]}, {p + sizes[0], p + sizes[0] + sizes[1]}, {p + sizes[0] + sizes[1], end}});
                    k.codec = Codec::Vorbis;
                    k.channels = p[11];
                    k.rate = static_cast<int>(le32(p + 12));
                    k.codecs = "vorbis";
                    t.supported = k.rate > 0;
                }
            }
        } else if (codec.rfind("A_AAC", 0) == 0) {
            t.supported = readAudioSpecificConfig(config, k);
        } else if (codec == "A_FLAC") {
            if (config.size() >= 42 && std::memcmp(config.data(), "fLaC", 4) == 0) t.supported = readStreamInfo(config.data() + 8, config.size() - 8, k);
            k.total = -1;
        } else if (codec == "A_ALAC") {
            t.supported = readAlacConfig(config.data(), config.size(), k);
        } else if (codec == "A_MPEG/L3" || codec == "A_MPEG/L2" || codec == "A_MPEG/L1") {
            k.codec = Codec::Mp3;
            k.frameSamples = 1152;
            k.codecs = "mp4a.6B";
            t.supported = k.rate > 0;
        } else if (codec == "A_AC3" || codec == "A_EAC3") {
            k.codec = codec == "A_AC3" ? Codec::Ac3 : Codec::Eac3;
            k.codecs = codec == "A_AC3" ? "ac-3" : "ec-3";
            k.frameSamples = 1536;
            t.supported = k.rate > 0;
        } else if ((codec == "A_PCM/INT/LIT" || codec == "A_PCM/INT/BIG") && bits >= 8 && bits <= 32) {
            k.codec = Codec::Pcm;
            k.bits = bits;
            k.pcm.bytes = (bits + 7) / 8;
            k.pcm.bigEndian = codec == "A_PCM/INT/BIG";
            k.pcm.isUnsigned = k.pcm.bytes == 1;
            t.supported = k.rate > 0;
        } else if (codec == "A_PCM/FLOAT/IEEE" && (bits == 32 || bits == 64)) {
            k.codec = Codec::Pcm;
            k.bits = bits;
            k.pcm.kind = PcmLayout::Float;
            k.pcm.bytes = bits / 8;
            t.supported = k.rate > 0;
        }
        k.timescale = std::max(1, k.rate);
    }

    void readCues(const Element &all) {
        if (!cues_.empty()) return;
        std::vector<Cue> found;
        Elements list(all);
        Element e;
        while (list.next(e)) {
            if (e.id != kCuePoint) continue;
            Elements point(e);
            Element x;
            int64_t time = 0, cluster = -1;
            while (point.next(x)) {
                if (x.id == kCueTime) time = static_cast<int64_t>(number(x)) * unitNs_;
                else if (x.id == kCuePositions) {
                    Elements places(x);
                    Element y;
                    int64_t at = -1;
                    while (places.next(y)) if (y.id == kCueCluster) at = static_cast<int64_t>(number(y));
                    if (at >= 0 && cluster < 0) cluster = segmentAt_ + at;
                }
            }
            if (cluster >= 0 && (found.empty() || found.back().cluster < cluster)) found.push_back({time, cluster});
        }
        cues_ = std::move(found);
    }

    /** To the cluster the place is in, reading the cues first when they are at the file's end. */
    bool startSeek() {
        if (cues_.empty() && cuesAt_ >= 0) {
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(cuesAt_, 12, &p);
            uint32_t id = 0;
            int64_t size = 0;
            const size_t header = readElement(p, n, id, size);
            if (header > 0 && id == kCues && size > 0 && size < (16 << 20) && in_->exists(cuesAt_, header + static_cast<size_t>(size))) {
                readCues({id, in_->need(cuesAt_ + static_cast<int64_t>(header), static_cast<size_t>(size)), static_cast<size_t>(size)});
            }
            cuesAt_ = -1;
        }
        at_ = firstCluster_;
        clusterNs_ = 0;
        for (const Cue &c : cues_) {
            if (c.timeNs > targetNs_) break;
            at_ = c.cluster;
            clusterNs_ = c.timeNs;
        }
        seekPending_ = false;
        return true;
    }

    void block(const uint8_t *p, size_t size, int64_t discardNs) {
        if (size < 4) return;
        // The track's number, a time counted from the cluster's, and flags.
        const size_t n = p[0] ? static_cast<size_t>(__builtin_clz(static_cast<uint32_t>(p[0]) << 24)) + 1 : 9;
        if (n > 8 || size < n + 3) return;
        uint64_t track = p[0] & (0xFFu >> n);
        for (size_t i = 1; i < n; i++) track = (track << 8) | p[i];
        if (track != current_.number) return;
        const int64_t ns = clusterNs_ + static_cast<int16_t>(be16(p + n)) * unitNs_;
        const int lacing = (p[n + 2] >> 1) & 3;
        size_t at = n + 3;
        std::vector<size_t> sizes;
        if (lacing == 0) {
            sizes.push_back(size - at);
        } else {
            if (at >= size) return;
            const size_t count = static_cast<size_t>(p[at++]) + 1;
            size_t total = 0;
            if (lacing == 1) {
                for (size_t i = 0; i + 1 < count; i++) {
                    size_t s = 0;
                    while (at < size && p[at] == 255) { s += 255; at++; }
                    if (at >= size) return;
                    s += p[at++];
                    sizes.push_back(s);
                    total += s;
                }
            } else if (lacing == 3) {
                int64_t last = 0;
                for (size_t i = 0; i + 1 < count; i++) {
                    if (at >= size || p[at] == 0) return;
                    const size_t w = static_cast<size_t>(__builtin_clz(static_cast<uint32_t>(p[at]) << 24)) + 1;
                    if (w > 8 || at + w > size) return;
                    int64_t v = p[at] & (0xFF >> w);
                    for (size_t k = 1; k < w; k++) v = (v << 8) | p[at + k];
                    at += w;
                    last = i == 0 ? v : last + v - ((int64_t(1) << (7 * w - 1)) - 1);
                    if (last < 0) return;
                    sizes.push_back(static_cast<size_t>(last));
                    total += static_cast<size_t>(last);
                }
            } else {
                if (count == 0 || (size - at) % count != 0) return;
                sizes.assign(count - 1, (size - at) / count);
                total = (size - at) / count * (count - 1);
            }
            if (at + total > size) return;
            sizes.push_back(size - at - total);
        }
        held_.clear();
        pieces_.clear();
        packet_ = 0;
        discard_ = discardNs > 0 ? static_cast<int>(scaleRound(discardNs, track_.rate, 1000000000)) : 0;
        int64_t time = scaleRound(ns - current_.delayNs, track_.timescale, 1000000000);
        const int64_t each = current_.defaultNs > 0 ? scaleRound(current_.defaultNs, track_.timescale, 1000000000) : 0;
        for (const size_t s : sizes) {
            const size_t start = held_.size();
            held_.insert(held_.end(), current_.prefix.begin(), current_.prefix.end());
            held_.insert(held_.end(), p + at, p + at + s);
            at += s;
            if (s > 0) pieces_.push_back({start, held_.size() - start, time});
            time += each;
        }
    }

    const DemuxOptions options_;
    int64_t at_ = 0, segmentAt_ = 0, firstCluster_ = 0, clusterAt_ = 0, clusterNs_ = 0;
    int64_t unitNs_ = 1000000, durationNs_ = 0, cuesAt_ = -1;
    bool opened_ = false, anchor_ = true, seekPending_ = false;
    int64_t targetNs_ = 0;
    std::vector<Cue> cues_;
    std::vector<MkvTrack> all_;
    MkvTrack current_;
    std::vector<uint8_t> held_;
    std::vector<Piece> pieces_;
    size_t packet_ = 0;
    int discard_ = 0;
};

}  // namespace

std::unique_ptr<Demuxer> makeMatroskaDemuxer(Input &in, const DemuxOptions &options) {
    return std::make_unique<MatroskaDemuxer>(in, options);
}

}  // namespace trmedia
