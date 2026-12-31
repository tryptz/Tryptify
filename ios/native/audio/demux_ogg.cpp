// Ogg: Vorbis, Opus and FLAC, files and radio (one song's stream after
// another's, each with its own headers).
#include <algorithm>

#include "demuxers.h"
#include "flac.h"

namespace trmedia {

namespace {

struct Page {
    uint8_t flags = 0;
    int64_t granule = -1;
    uint32_t serial = 0, sequence = 0;
    int64_t body = 0, end = 0;
    std::vector<uint8_t> lacing;
};

/** How long Vorbis packets are, which only the setup header's last bits say. */
class VorbisLengths {
public:
    bool read(const std::vector<uint8_t> &id, const std::vector<uint8_t> &setup) {
        if (id.size() < 30) return false;
        small_ = 1 << (id[28] & 15);
        large_ = 1 << (id[28] >> 4);
        // From the end, backwards: a framing bit, then each mode's 41 bits, of
        // which 32 are zeros, then how many there are. As ffmpeg finds them.
        std::vector<uint8_t> turned(setup.rbegin(), setup.rend());
        Bits b(turned.data(), turned.size());
        while (b.left() > 97 && !b.one()) {}
        if (b.left() <= 97) return false;
        const size_t modes = b.position();
        int count = 0, found = 0;
        while (b.left() >= 97) {
            if (b.get(8) > 63 || b.get(16) || b.get(16)) break;
            b.skip(1);
            if (++count > 64) break;
            Bits look = b;
            if (static_cast<int>(look.get(6)) + 1 == count) found = count;
        }
        if (found == 0) return false;
        int bits = 0;
        while ((1 << bits) < found) bits++;
        modeBits_ = bits;
        Bits again(turned.data(), turned.size());
        again.skip(modes);
        long_.assign(static_cast<size_t>(found), false);
        for (int i = found - 1; i >= 0; i--) {
            again.skip(40);
            long_[static_cast<size_t>(i)] = again.one();
        }
        return true;
    }

    /** What the packet adds to the sound, after one of [before] samples (0: the first gives none). */
    int block(const uint8_t *p, size_t size) const {
        if (size == 0 || (p[0] & 1)) return 0;
        const size_t mode = (p[0] >> 1) & ((1u << modeBits_) - 1);
        return mode < long_.size() ? (long_[mode] ? large_ : small_) : 0;
    }

private:
    int small_ = 0, large_ = 0, modeBits_ = 0;
    std::vector<bool> long_;
};

class OggDemuxer final : public Demuxer {
public:
    OggDemuxer(Input &in, const DemuxOptions &options) : options_(options) { in_ = &in; }

    void open() override {
        while (!headersDone_) readHeaders();
        // A file's length is on its last page. Only a file's: radio has none.
        if (in_->seekable && in_->length > 0 && !lengthKnown_) {
            const int64_t from = std::max(firstAudio_, in_->length - 65536 - 256);
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(from, static_cast<size_t>(in_->length - from), &p);
            for (size_t i = n >= 27 ? n - 27 + 1 : 0; i-- > 0;) {
                if (!is4(p + i, "OggS")) continue;
                const auto granule = static_cast<int64_t>(le64(p + i + 6));
                if (granule < 0) continue;
                if (le32(p + i + 14) == serial_) last_ = granule;
                break;
            }
            lengthKnown_ = true;
        }
        // Where the sound starts: 0 for a file, anywhere for a recording of a broadcast.
        if (!started_) {
            pos_ = firstAudio_;
            Page page;
            if (!readPage(firstAudio_, page)) { started_ = true; return; }
            started_ = true;
        }
        if (last_ > 0) {
            track_.total = std::max<int64_t>(0, last_ - preSkip_);
            track_.totalIsExact = true;
            if (track_.total > 0) {
                track_.bitrate = static_cast<int>(std::min<int64_t>(INT32_MAX, scale((in_->length - firstAudio_) * 8, track_.rate, track_.total)));
            }
        }
        anchor_ = true;
    }

    bool next(Packet &out) override {
        if (seeking_) narrow();
        while (true) {
            if (packet_ < packets_.size()) {
                const Piece &piece = packets_[packet_++];
                out.data = held_.data() + piece.at;
                out.size = piece.size;
                out.time = piece.time - preSkip_;
                out.duration = piece.samples;
                out.trimEnd = 0;
                out.anchor = anchor_ || piece.anchor;
                anchor_ = false;
                return true;
            }
            if (!headersDone_) { readHeaders(); continue; }
            Page page;
            if (!readPage(pos_, page)) return false;
            if ((page.flags & 2) && (page.serial != serial_ || pageStart_ >= firstAudio_)) {
                // The next song's stream.
                headersDone_ = false;
                headerAt_ = pageStart_;
                headers_.clear();
                chained_ = true;
                continue;
            }
            if (page.serial == serial_) take(page);
            pos_ = page.end;
        }
    }

    void seek(int64_t time) override {
        target_ = std::max<int64_t>(0, time + preSkip_ - prerollSamples(track_.codec));
        lo_ = firstAudio_;
        hi_ = in_->length;
        loTime_ = 0;
        hiTime_ = last_ > 0 ? last_ : -1;
        seeking_ = true;
        clear();
        pos_ = lo_;
    }

    void segment(int64_t pos) override {
        // A segment may begin with the headers again, or go on without them.
        clear();
        pos_ = firstAudio_ = pos;
    }

    int64_t keepFrom() const override { return headersDone_ ? (seeking_ ? lo_ : pos_) : headerAt_; }

    int64_t timeAt(int64_t pos) const override {
        if (last_ <= 0 || in_->length <= firstAudio_) return -1;
        return std::max<int64_t>(0, running_ - preSkip_) + scale(pos - pos_, last_, in_->length - firstAudio_);
    }

    bool canSeek() const override { return in_->seekable && in_->length > 0 && last_ > 0; }

private:
    struct Piece { size_t at, size; int64_t time; int samples; bool anchor; };

    /** The page at [at], or the first after it when that is none. pageStart_ is where it was. */
    bool readPage(int64_t at, Page &page) {
        const int64_t limit = at + (1 << 20);
        while (at < limit) {
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(at, 27, &p);
            if (n < 27) return false;
            if (is4(p, "OggS") && p[4] == 0) {
                const size_t segments = p[26];
                if (!in_->exists(at, 27 + segments)) return false;
                p = in_->need(at, 27 + segments);
                size_t size = 0;
                for (size_t i = 0; i < segments; i++) size += p[27 + i];
                if (!in_->exists(at, 27 + segments + size)) return false;
                p = in_->need(at, 27 + segments + size);
                page.flags = p[5];
                page.granule = static_cast<int64_t>(le64(p + 6));
                page.serial = le32(p + 14);
                page.sequence = le32(p + 18);
                page.lacing.assign(p + 27, p + 27 + segments);
                page.body = at + 27 + static_cast<int64_t>(segments);
                page.end = page.body + static_cast<int64_t>(size);
                pageStart_ = at;
                return true;
            }
            size_t i = 1;
            while (i < n && p[i] != 'O') i++;
            at += static_cast<int64_t>(i);
        }
        throw Bad{"no sound found in the stream"};
    }

    /** One page of headers. Sets track_ once the last has come. */
    void readHeaders() {
        Page page;
        if (!readPage(headerAt_, page)) throw Bad{"an Ogg file with no sound"};
        const uint8_t *p = in_->need(page.body, static_cast<size_t>(page.end - page.body));
        if (page.flags & 2) {
            const auto size = static_cast<size_t>(page.end - page.body);
            const bool ours = (size >= 30 && std::memcmp(p, "\x01vorbis", 7) == 0) || (size >= 19 && std::memcmp(p, "OpusHead", 8) == 0) ||
                              (size >= 51 && std::memcmp(p, "\x7F" "FLAC", 5) == 0);
            if (ours && headers_.empty()) {
                serial_ = page.serial;
                kind_ = p[0] == 1 ? Codec::Vorbis : p[0] == 'O' ? Codec::Opus : Codec::Flac;
                headers_.emplace_back(p, p + size);
                partial_.clear();
            }
            headerAt_ = page.end;
            return;
        }
        if (headers_.empty()) throw Bad{"an Ogg file of a kind that is not read", true};
        if (page.serial != serial_) { headerAt_ = page.end; return; }
        const size_t wanted = kind_ == Codec::Vorbis ? 3 : kind_ == Codec::Opus ? 2 : 1 + std::max<size_t>(1, be16(headers_[0].data() + 7));
        std::vector<std::vector<uint8_t>> headers = headers_;
        std::vector<uint8_t> partial = partial_;
        size_t used = 0;
        for (size_t i = 0; i < page.lacing.size(); i++) {
            const uint8_t n = page.lacing[i];
            partial.insert(partial.end(), p, p + n);
            p += n;
            if (n == 255) continue;
            headers.push_back(std::move(partial));
            partial.clear();
            used = i + 1;
            if (kind_ == Codec::Flac && !headers.back().empty() && (headers.back()[0] & 0x80)) break;
            if (kind_ != Codec::Flac && headers.size() == wanted) break;
        }
        headers_ = std::move(headers);
        partial_ = std::move(partial);
        headerAt_ = page.end;
        const bool done = kind_ == Codec::Flac ? headers_.size() > 1 && !headers_.back().empty() && (headers_.back()[0] & 0x80)
                                               : headers_.size() >= wanted;
        (void) used;
        if (!done) return;
        finishHeaders();
    }

    void finishHeaders() {
        Track track;
        Tags names;
        preSkip_ = 0;
        if (kind_ == Codec::Vorbis) {
            const auto &id = headers_[0];
            track.codec = Codec::Vorbis;
            track.channels = id[11];
            track.rate = static_cast<int>(le32(id.data() + 12));
            const auto nominal = static_cast<int32_t>(le32(id.data() + 20));
            if (nominal > 0) track.bitrate = nominal;
            track.config = vorbisConfig(headers_);
            track.codecs = "vorbis";
            if (headers_[1].size() > 7) readVorbisComment(headers_[1].data() + 7, headers_[1].size() - 7, names);
            if (track.rate <= 0 || track.channels <= 0 || !lengths_.read(headers_[0], headers_[2])) throw Bad{"broken Vorbis headers"};
        } else if (kind_ == Codec::Opus) {
            if (!readOpusHead(headers_[0].data(), headers_[0].size(), track, preSkip_)) throw Bad{"broken Opus headers"};
            if (headers_[1].size() > 8) readVorbisComment(headers_[1].data() + 8, headers_[1].size() - 8, names);
        } else {
            if (!readStreamInfo(headers_[0].data() + 17, headers_[0].size() - 17, track)) throw Bad{"broken FLAC headers"};
            if (last_ < 0 && track.total > 0) last_ = track.total;
            for (const auto &h : headers_) if (h.size() > 4 && (h[0] & 0x7F) == 4) readVorbisComment(h.data() + 4, h.size() - 4, names);
        }
        track.timescale = track.rate;
        track.total = -1;
        if (chained_) {
            // The new song goes on where the last one stopped, on radio's one clock.
            clear();
            anchor_ = false;
            if (!track.sameDecoder(track_) || kind_ == Codec::Vorbis) trackVersion++;
            last_ = -1;
        }
        track_ = track;
        tags = names;
        firstAudio_ = headerAt_;
        pos_ = headerAt_;
        headersDone_ = true;
    }

    void clear() {
        packets_.clear();
        packet_ = 0;
        held_.clear();
        unfinished_.clear();
        running_ = -1;
        previousBlock_ = 0;
        anchor_ = true;
    }

    int samplesOf(const uint8_t *p, size_t size, int64_t &time) {
        time = -1;
        if (kind_ == Codec::Opus) return opusSamples(p, size);
        if (kind_ == Codec::Flac) {
            FlacHeader h;
            if (!readFlacHeader(p, size, h)) return 0;
            time = h.variable ? h.number : h.number * (track_.frameSamples > 0 ? track_.frameSamples : h.blockSize);
            return h.blockSize;
        }
        const int block = lengths_.block(p, size);
        const int samples = previousBlock_ > 0 && block > 0 ? (previousBlock_ + block) / 4 : 0;
        if (block > 0) previousBlock_ = block;
        return samples;
    }

    /** The packets that end on [page]. */
    void take(const Page &page) {
        const uint8_t *p = in_->need(page.body, static_cast<size_t>(page.end - page.body));
        held_.clear();
        packets_.clear();
        packet_ = 0;
        const bool continued = page.flags & 1;
        const bool gap = !unfinished_.empty() && page.sequence != sequence_ + 1;
        if (!continued || gap) unfinished_.clear();
        const bool skipFirst = continued && unfinished_.empty();
        sequence_ = page.sequence;
        held_ = std::move(unfinished_);
        unfinished_.clear();
        size_t start = 0;
        bool first = true;
        int64_t total = 0, exact = -1;
        for (size_t i = 0; i < page.lacing.size(); i++) {
            const uint8_t n = page.lacing[i];
            held_.insert(held_.end(), p, p + n);
            p += n;
            if (n == 255) continue;
            if (!(first && skipFirst) && held_.size() > start) {
                int64_t time = -1;
                const int samples = samplesOf(held_.data() + start, held_.size() - start, time);
                if (exact < 0 && time >= 0) exact = time;
                packets_.push_back({start, held_.size() - start, total, samples, false});
                total += samples;
            }
            first = false;
            start = held_.size();
        }
        if (start < held_.size()) {
            // Its end is on a page to come.
            if (!(first && skipFirst)) unfinished_.assign(held_.begin() + static_cast<std::ptrdiff_t>(start), held_.end());
            held_.resize(start);
        }
        if (packets_.empty()) return;
        // The page says when its last packet ends. The very last page may say less:
        // the end is then cut, and its packets start where the one before stopped.
        int64_t begin = running_;
        bool anchor = false;
        if (exact >= 0) {
            begin = exact;
        } else if (page.granule >= 0 && !(page.flags & 4)) {
            const int64_t said = page.granule - total;
            if (running_ < 0 || std::abs(said - running_) > track_.rate / 20) { begin = said; anchor = running_ >= 0; }
        } else if (running_ < 0) {
            begin = page.granule >= 0 && (page.flags & 4) && pageStart_ == firstAudio_ ? 0 : std::max<int64_t>(0, page.granule - total);
        }
        if (firstPage_ && pageStart_ == firstAudio_) {
            firstPage_ = false;
            // A recording that starts late counts from its own start.
            if (kind_ != Codec::Flac && begin > track_.rate && !in_->seekable) shift_ = begin;
        }
        if (chained_) { begin = running_ < 0 ? 0 : running_; anchor = false; }
        for (auto &k : packets_) k.time += begin - shift_;
        packets_.front().anchor = anchor;
        running_ = begin + total;
    }

    void narrow() {
        const int64_t near = options_.local ? 64 << 10 : 256 << 10;
        while (hi_ - lo_ > near) {
            int64_t mid = lo_ + (hi_ - lo_) / 2;
            if (hiTime_ > loTime_) {
                const int64_t guess = lo_ + scale(hi_ - lo_, target_ - loTime_, hiTime_ - loTime_) - near / 2;
                const int64_t margin = (hi_ - lo_) / 16;
                mid = std::min(std::max(guess, lo_ + margin), hi_ - margin);
            }
            // The first page from there that ends a packet.
            Page page;
            int64_t at = mid;
            bool found = false;
            while (at < hi_ && readPage(at, page)) {
                if (pageStart_ >= hi_) break;
                if (page.serial == serial_ && page.granule >= 0) { found = true; break; }
                at = page.end;
            }
            if (!found || page.granule > target_) {
                hi_ = mid;
                if (found) hiTime_ = page.granule;
            } else {
                // All of this page is before the place.
                lo_ = page.end;
                loTime_ = page.granule;
            }
        }
        seeking_ = false;
        pos_ = lo_;
        // Vorbis's first packet gives no sound, so there the page's own time says where the second starts.
        running_ = lo_ > firstAudio_ && kind_ != Codec::Vorbis ? loTime_ : -1;
        anchor_ = true;
    }

    const DemuxOptions options_;
    Codec kind_ = Codec::None;
    uint32_t serial_ = 0, sequence_ = 0;
    int64_t headerAt_ = 0, firstAudio_ = 0, pos_ = 0, pageStart_ = 0;
    std::vector<std::vector<uint8_t>> headers_;
    std::vector<uint8_t> partial_;
    bool headersDone_ = false, lengthKnown_ = false, started_ = false, chained_ = false, firstPage_ = true, anchor_ = true;
    int preSkip_ = 0;
    int64_t last_ = -1, running_ = -1, shift_ = 0;
    VorbisLengths lengths_;
    int previousBlock_ = 0;
    std::vector<uint8_t> held_, unfinished_;
    std::vector<Piece> packets_;
    size_t packet_ = 0;
    bool seeking_ = false;
    int64_t target_ = 0, lo_ = 0, hi_ = 0, loTime_ = 0, hiTime_ = 0;
};

}  // namespace

std::unique_ptr<Demuxer> makeOggDemuxer(Input &in, const DemuxOptions &options) {
    return std::make_unique<OggDemuxer>(in, options);
}

}  // namespace trmedia
