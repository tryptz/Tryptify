// A .flac file: its header, then frames found by their checksums.
#include <algorithm>

#include "demuxers.h"
#include "flac.h"

namespace trmedia {

namespace {

/** No frame is longer: 65535 samples of 8 channels of 32 bits, unpacked. */
constexpr int64_t kLongestFrame = 3 << 20;

class FlacDemuxer final : public Demuxer {
public:
    FlacDemuxer(Input &in, int64_t start, const DemuxOptions &options) : options_(options) {
        in_ = &in;
        at_ = start + 4;
    }

    void open() override {
        // One metadata block a turn, so a picture of megabytes is hopped over, not held.
        while (!headersDone_) {
            const uint8_t *p = in_->need(at_, 4);
            const bool last = p[0] & 0x80;
            const int type = p[0] & 0x7F;
            const int64_t size = be24(p + 1);
            if (type == 0) {
                Track track;
                if (!readStreamInfo(in_->need(at_ + 4, 34), 34, track)) throw Bad{"a FLAC file with no stream info"};
                track_ = track;
                haveInfo_ = true;
            } else if (type == 3) {
                const auto n = static_cast<size_t>(size / 18);
                const uint8_t *t = in_->need(at_ + 4, n * 18);
                table_.clear();
                for (size_t i = 0; i < n; i++, t += 18) {
                    if (be64(t) == ~uint64_t(0)) continue;
                    table_.push_back({static_cast<int64_t>(be64(t)), static_cast<int64_t>(be64(t + 8))});
                }
            }
            at_ += 4 + size;
            headersDone_ = last;
        }
        if (!haveInfo_) throw Bad{"a FLAC file with no stream info"};
        first_ = pos_ = at_;
        FlacHeader h;
        const int64_t at = find(first_, first_ + (1 << 20), h);
        if (at < 0) throw Bad{"a FLAC file with no sound"};
        pos_ = at;
        fixedBlock_ = h.variable ? 0 : h.blockSize;
        if (track_.frameSamples > 0) fixedBlock_ = track_.frameSamples;
        if (in_->length > first_ && track_.total > 0) {
            track_.bitrate = static_cast<int>(std::min<int64_t>(INT32_MAX, scale((in_->length - first_) * 8, track_.rate, track_.total)));
        }
        anchor_ = true;
    }

    bool next(Packet &out) override {
        if (seeking_) narrow();
        FlacHeader h;
        int64_t at = pos_;
        {
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(at, 16, &p);
            if (n < 6) return false;
            if (!readFlacHeader(p, n, h) || !fits(h)) {
                at = find(at, at + kLongestFrame, h);
                if (at < 0) return false;
                pos_ = at;
                anchor_ = true;
            }
        }
        const int64_t end = frameEnd(at, h);
        if (end <= at) return false;
        out.data = in_->need(at, static_cast<size_t>(end - at));
        out.size = static_cast<size_t>(end - at);
        out.time = timeOf(h);
        out.duration = h.blockSize;
        out.trimEnd = 0;
        out.anchor = anchor_;
        anchor_ = false;
        pos_ = end;
        nextTime_ = out.time + h.blockSize;
        return true;
    }

    void seek(int64_t time) override {
        target_ = std::max<int64_t>(0, time);
        lo_ = first_;
        loTime_ = 0;
        hi_ = in_->length > 0 ? in_->length : -1;
        hiTime_ = track_.total > 0 ? track_.total : -1;
        for (const auto &s : table_) {
            const int64_t at = first_ + s.offset;
            if (hi_ > 0 && at >= hi_) break;
            if (s.sample <= target_) { lo_ = at; loTime_ = s.sample; }
            else { hi_ = at; hiTime_ = s.sample; break; }
        }
        seeking_ = true;
        pos_ = lo_;
        anchor_ = true;
    }

    int64_t keepFrom() const override { return !headersDone_ ? at_ : seeking_ ? lo_ : pos_; }

    int64_t timeAt(int64_t pos) const override {
        if (track_.total <= 0 || in_->length <= first_) return -1;
        return nextTime_ + scale(pos - pos_, track_.total, in_->length - first_);
    }

    bool canSeek() const override { return in_->seekable && in_->length > 0; }

private:
    struct Point { int64_t sample, offset; };

    bool fits(const FlacHeader &h) const {
        return (h.rate == 0 || h.rate == track_.rate) && h.channels == track_.channels && (h.bits == 0 || h.bits == track_.bits);
    }

    int64_t timeOf(const FlacHeader &h) const { return h.variable ? h.number : h.number * fixedBlock_; }

    /** The first frame that starts from [from] on and before [limit]; -1 for none. */
    int64_t find(int64_t from, int64_t limit, FlacHeader &h) {
        int64_t at = from;
        while (at < limit) {
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(at, 64, &p);
            if (n < 6) return -1;
            size_t i = 0;
            for (; i + 1 < n; i++) {
                if (p[i] != 0xFF || (p[i + 1] & 0xFE) != 0xF8) continue;
                if (n - i < 16 && !in_->endsAt(at + static_cast<int64_t>(n))) break;
                if (readFlacHeader(p + i, n - i, h) && fits(h)) return at + static_cast<int64_t>(i);
            }
            if (i == 0) i = 1;
            at += static_cast<int64_t>(i);
        }
        return -1;
    }

    /** Where the frame at [at] ends: where the next one starts, or the file does. */
    int64_t frameEnd(int64_t at, const FlacHeader &h) {
        const int64_t next = h.variable ? h.number + h.blockSize : h.number + 1;
        size_t want = lastFrame_ + 16;
        while (true) {
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(at, want, &p);
            const bool whole = in_->endsAt(at + static_cast<int64_t>(n));
            uint16_t crc = 0;
            size_t summed = 0;
            size_t i = static_cast<size_t>(h.size);
            while (i + 1 < n) {
                const auto *q = static_cast<const uint8_t *>(std::memchr(p + i, 0xFF, n - 1 - i));
                if (!q) break;
                i = static_cast<size_t>(q - p);
                if ((p[i + 1] & 0xFE) != 0xF8) { i++; continue; }
                if (n - i < 16 && !whole) break;
                FlacHeader f;
                if (readFlacHeader(p + i, n - i, f)) {
                    crc = flacCrc16(crc, p + summed, i - summed);
                    summed = i;
                    if (crc == 0 || (fits(f) && f.variable == h.variable && f.number == next)) {
                        lastFrame_ = i;
                        return at + static_cast<int64_t>(i);
                    }
                }
                i++;
            }
            if (whole) return at + static_cast<int64_t>(n);
            if (static_cast<int64_t>(n) > kLongestFrame) return at + static_cast<int64_t>(n);
            want = std::max(want * 2, n + 4096);
        }
    }

    /**
     * Halves the stretch the place lies in, a probe a turn, until reading
     * through what is left costs less than another jump.
     */
    void narrow() {
        const int64_t near = options_.local ? 64 << 10 : 256 << 10;
        while (hi_ > 0 && hi_ - lo_ > near) {
            int64_t mid = lo_ + (hi_ - lo_) / 2;
            if (hiTime_ > loTime_) {
                // Nearer where it should be, if the file were even, but never at an edge.
                const int64_t guess = lo_ + scale(hi_ - lo_, target_ - loTime_, hiTime_ - loTime_) - near / 2;
                const int64_t margin = (hi_ - lo_) / 16;
                mid = std::min(std::max(guess, lo_ + margin), hi_ - margin);
            }
            FlacHeader h;
            const int64_t at = find(mid, hi_, h);
            const int64_t time = at >= 0 ? timeOf(h) : 0;
            if (at < 0 || time > target_ || time < loTime_) {
                hi_ = mid;
                if (at >= 0 && time > target_) hiTime_ = time;
            } else {
                lo_ = at;
                loTime_ = time;
            }
        }
        seeking_ = false;
        pos_ = lo_;
        nextTime_ = loTime_;
    }

    const DemuxOptions options_;
    int64_t at_;
    bool headersDone_ = false, haveInfo_ = false;
    std::vector<Point> table_;
    int64_t first_ = 0, pos_ = 0, nextTime_ = 0;
    int fixedBlock_ = 0;
    bool anchor_ = true;
    size_t lastFrame_ = 8192;
    bool seeking_ = false;
    int64_t target_ = 0, lo_ = 0, hi_ = 0, loTime_ = 0, hiTime_ = 0;
};

}  // namespace

std::unique_ptr<Demuxer> makeFlacDemuxer(Input &in, int64_t start, const DemuxOptions &options) {
    return std::make_unique<FlacDemuxer>(in, start, options);
}

}  // namespace trmedia
