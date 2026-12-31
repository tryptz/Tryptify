// MPEG transport streams, for HLS and .ts/.m2ts files: the first sound in
// them, as the frames of its own codec.
#include <algorithm>

#include "demuxers.h"
#include "frames.h"

namespace trmedia {

namespace {

class TsDemuxer final : public Demuxer {
public:
    TsDemuxer(Input &in, const DemuxOptions &options) : options_(options) { in_ = &in; }

    void open() override {
        const uint8_t *p = in_->need(0, 192 + 5);
        if (!stride_) { stride_ = p[0] == 0x47 ? 188 : 192; lead_ = stride_ - 188; }
        while (frames_.empty()) {
            if (!packet()) {
                if (pid_ < 0) throw Bad{"an MPEG stream with no sound that is read here", true};
                flushFrames(true);
                if (frames_.empty()) throw Bad{"an MPEG stream with no sound"};
            }
            if (at_ > (4 << 20) && pid_ < 0) throw Bad{"an MPEG stream with no sound that is read here", true};
        }
        Track track;
        trackFromHeader(frames_.front().header, track);
        track.timescale = 90000;
        if (in_->length > 0 && !options_.segmented && track.bitrate > 0 && !video_) {
            track.total = scale(in_->length * 8, track.timescale, track.bitrate);
        }
        reference_ = frames_.front().header;
        track_ = track;
        if (base_ == kNoTime) base_ = frames_.front().time;
        anchor_ = true;
    }

    bool next(Packet &out) override {
        while (frame_ >= frames_.size()) {
            frames_.clear();
            frame_ = 0;
            if (!packet()) {
                flushFrames(true);
                if (frames_.empty()) return false;
            }
        }
        const Frame &f = frames_[frame_++];
        if (!sameStream(f.header, reference_)) {
            Track changed = track_;
            trackFromHeader(f.header, changed);
            changed.timescale = 90000;
            changed.total = track_.total;
            if (!changed.sameDecoder(track_)) { track_ = changed; trackVersion++; }
            reference_ = f.header;
        }
        out.data = ready_.data() + f.at;
        out.size = f.size;
        out.time = f.time - base_;
        out.duration = scale(f.header.samples, 90000, f.header.rate);
        out.trimEnd = 0;
        out.anchor = anchor_ || f.jump;
        anchor_ = false;
        return true;
    }

    void seek(int64_t) override {}
    int64_t keepFrom() const override { return at_; }
    int64_t timeAt(int64_t pos) const override {
        if (track_.bitrate <= 0) return -1;
        return lastTime_ - base_ + scale((pos - at_) * 8, 90000, track_.bitrate);
    }
    bool canSeek() const override { return false; }

    void segment(int64_t pos) override {
        at_ = pos;
        frames_.clear();
        frame_ = 0;
        pes_.clear();
        rest_.clear();
        time_ = kNoTime;
        anchor_ = true;
    }

private:
    static constexpr int64_t kNoTime = INT64_MIN;
    struct Frame { size_t at, size; int64_t time; FrameHeader header; bool jump; };

    /** One 188-byte packet. False at the end. */
    bool packet() {
        if (!in_->exists(at_, static_cast<size_t>(stride_))) return false;
        const uint8_t *p = in_->need(at_, static_cast<size_t>(stride_)) + lead_;
        if (p[0] != 0x47) {
            // Lost: the next place where two packets begin a stride apart.
            const uint8_t *q = nullptr;
            const size_t n = in_->peek(at_, 188 * 8, &q);
            for (size_t i = 1; i + static_cast<size_t>(stride_ + lead_) < n; i++) {
                if (q[i + static_cast<size_t>(lead_)] == 0x47 && q[i + static_cast<size_t>(lead_ + stride_)] == 0x47) { at_ += static_cast<int64_t>(i); return true; }
            }
            if (n < 188 * 8) return false;
            at_ += static_cast<int64_t>(n) - stride_;
            return true;
        }
        at_ += stride_;
        const bool start = p[1] & 0x40;
        const int pid = ((p[1] & 0x1F) << 8) | p[2];
        if (!(p[3] & 0x10) || (p[1] & 0x80)) return true;
        size_t from = 4;
        if (p[3] & 0x20) from += 1 + static_cast<size_t>(p[4]);
        if (from >= 188) return true;
        const uint8_t *body = p + from;
        const size_t size = 188 - from;
        if (pid == 0) {
            if (start) readPat(body, size);
        } else if (pid == pmt_ && pid_ < 0) {
            readPmt(body, size, start);
        } else if (pid == pid_) {
            if ((p[3] & 0xC0) != 0) return true;  // scrambled
            if (start) flushPes();
            if (start || !pes_.empty()) pes_.insert(pes_.end(), body, body + size);
            // Without waiting for the next one to begin, when it says how long it is.
            if (pes_.size() >= 6) {
                const size_t length = be16(pes_.data() + 4);
                if (length > 0 && pes_.size() >= 6 + length) { pes_.resize(6 + length); flushPes(); }
            }
        }
        return true;
    }

    void readPat(const uint8_t *p, size_t size) {
        const size_t skip = 1 + static_cast<size_t>(p[0]);
        if (skip + 12 > size) return;
        p += skip;
        size -= skip;
        const size_t length = be16(p + 1) & 0xFFF;
        for (size_t i = 8; i + 4 <= std::min(size, 3 + length - 4); i += 4) {
            if (be16(p + i) == 0) continue;  // the network's own table
            const int pid = static_cast<int>(be16(p + i + 2) & 0x1FFF);
            if (pid != pmt_) { pmt_ = pid; table_.clear(); if (options_.segmented) pid_ = -1; }
            return;
        }
    }

    void readPmt(const uint8_t *p, size_t size, bool start) {
        if (start) {
            const size_t skip = 1 + static_cast<size_t>(p[0]);
            if (skip >= size) return;
            table_.assign(p + skip, p + size);
        } else if (!table_.empty()) {
            table_.insert(table_.end(), p, p + size);
        }
        if (table_.size() < 12) return;
        const size_t length = 3 + (be16(table_.data() + 1) & 0xFFF);
        if (table_.size() < length) return;
        const uint8_t *t = table_.data();
        size_t at = 12 + (be16(t + 10) & 0xFFF);
        int best = -1, rank = 0;
        Codec codec = Codec::None;
        while (at + 5 <= length - 4) {
            const uint8_t type = t[at];
            const int pid = static_cast<int>(be16(t + at + 1) & 0x1FFF);
            const size_t info = be16(t + at + 3) & 0xFFF;
            Codec c = Codec::None;
            if (type == 0x0F) c = Codec::Aac;
            else if (type == 0x03 || type == 0x04) c = Codec::Mp3;
            else if (type == 0x81) c = Codec::Ac3;
            else if (type == 0x87 || type == 0x84) c = Codec::Eac3;
            else if (type == 0x06) {
                for (size_t d = at + 5; d + 2 <= at + 5 + info && d + 2 <= length; d += 2 + static_cast<size_t>(t[d + 1])) {
                    if (t[d] == 0x6A) c = Codec::Ac3;
                    else if (t[d] == 0x7A) c = Codec::Eac3;
                    else if (t[d] == 0x05 && d + 6 <= length && is4(t + d + 2, "EAC3")) c = Codec::Eac3;
                    else if (t[d] == 0x05 && d + 6 <= length && is4(t + d + 2, "AC-3")) c = Codec::Ac3;
                }
            } else if (type == 0x01 || type == 0x02 || type == 0x1B || type == 0x24) video_ = true;
            const int r = c == Codec::Eac3 ? 2 : c != Codec::None ? 1 : 0;
            if (r > rank) { rank = r; best = pid; codec = c; }
            at += 5 + info;
        }
        table_.clear();
        if (best >= 0) { pid_ = best; codec_ = codec; }
    }

    void flushPes() {
        if (pes_.size() >= 9 && pes_[0] == 0 && pes_[1] == 0 && pes_[2] == 1) {
            const uint8_t flags = pes_[7];
            const size_t header = 9 + static_cast<size_t>(pes_[8]);
            if (header <= pes_.size()) {
                if ((flags & 0x80) && pes_.size() >= 14) {
                    const uint8_t *q = pes_.data() + 9;
                    int64_t t = (int64_t(q[0] & 14) << 29) | (int64_t(q[1]) << 22) | (int64_t(q[2] & 254) << 14) | (int64_t(q[3]) << 7) | (q[4] >> 1);
                    // The clock is of 33 bits: it starts over every 26 hours.
                    if (lastTime_ != kNoTime) {
                        const int64_t turn = int64_t(1) << 33;
                        while (t < lastTime_ - turn / 2) t += turn;
                        while (t > lastTime_ + turn / 2) t -= turn;
                    }
                    pesTime_ = t;
                    pesTimeAt_ = rest_.size();
                }
                rest_.insert(rest_.end(), pes_.begin() + static_cast<std::ptrdiff_t>(header), pes_.end());
            }
        }
        pes_.clear();
        flushFrames(false);
    }

    /** Cuts what has come into frames. A PES's time is that of the first frame that begins in it. */
    void flushFrames(bool ending) {
        if (ending && !pes_.empty()) { flushPes(); }
        size_t at = 0;
        if (frame_ >= frames_.size()) { frames_.clear(); frame_ = 0; ready_.clear(); }
        const size_t want = frameHeaderSize(codec_);
        while (at < rest_.size()) {
            const size_t left = rest_.size() - at;
            if (left < 8 || (left < want && !ending)) break;
            FrameHeader h;
            if (!readFrameHeader(codec_, rest_.data() + at, left, h) || h.dependent) { at++; continue; }
            size_t size = static_cast<size_t>(h.size);
            if (size > left) break;
            if (codec_ == Codec::Eac3) {
                bool wait = false;
                while (true) {
                    FrameHeader more;
                    if (left < size + 8 || (left < size + want && !ending)) { wait = !ending; break; }
                    if (!readFrameHeader(codec_, rest_.data() + at + size, left - size, more) || !more.dependent) break;
                    if (left < size + static_cast<size_t>(more.size)) { wait = !ending; break; }
                    size += static_cast<size_t>(more.size);
                }
                // What follows may belong to it: known when the next one begins.
                if (wait) break;
            }
            bool jump = false;
            if (pesTime_ != kNoTime && at >= pesTimeAt_) {
                jump = time_ != kNoTime && std::abs(pesTime_ - time_) > 9000;
                if (time_ == kNoTime || jump) time_ = pesTime_;
                pesTime_ = kNoTime;
            }
            if (time_ == kNoTime) time_ = lastTime_ == kNoTime ? 0 : lastTime_;
            const size_t skip = codec_ == Codec::Aac ? static_cast<size_t>(h.headerSize) : 0;
            frames_.push_back({ready_.size(), size - skip, time_, h, jump});
            ready_.insert(ready_.end(), rest_.begin() + static_cast<std::ptrdiff_t>(at + skip), rest_.begin() + static_cast<std::ptrdiff_t>(at + size));
            time_ += scale(h.samples, 90000, h.rate);
            lastTime_ = time_;
            at += size;
        }
        rest_.erase(rest_.begin(), rest_.begin() + static_cast<std::ptrdiff_t>(at));
        pesTimeAt_ = pesTimeAt_ > at ? pesTimeAt_ - at : 0;
    }

    const DemuxOptions options_;
    int stride_ = 0, lead_ = 0;
    int64_t at_ = 0;
    int pmt_ = -1, pid_ = -1;
    Codec codec_ = Codec::None;
    bool video_ = false, anchor_ = true;
    std::vector<uint8_t> table_, pes_, rest_, ready_;
    std::vector<Frame> frames_;
    size_t frame_ = 0;
    int64_t time_ = kNoTime, lastTime_ = kNoTime, base_ = kNoTime, pesTime_ = kNoTime;
    size_t pesTimeAt_ = 0;
    FrameHeader reference_;
};

}  // namespace

std::unique_ptr<Demuxer> makeTsDemuxer(Input &in, const DemuxOptions &options) {
    return std::make_unique<TsDemuxer>(in, options);
}

}  // namespace trmedia
