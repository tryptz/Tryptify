// Raw MP3 (and layers 1 and 2), ADTS AAC, AC-3 and E-AC-3: files, and radio.
#include <algorithm>

#include "demuxers.h"
#include "frames.h"

namespace trmedia {

namespace {

/** Bytes looked through for the next frame before giving up on the stream. */
constexpr int64_t kLostAfter = 1 << 20;

class FramesDemuxer final : public Demuxer {
public:
    FramesDemuxer(Input &in, Codec codec, int64_t start, const DemuxOptions &options)
        : codec_(codec), options_(options) {
        in_ = &in;
        pos_ = start;
    }

    void open() override {
        FrameHeader h;
        const int64_t at = sync(pos_, h, true);
        Track track;
        trackFromHeader(h, track);
        int64_t first = at;
        if (codec_ == Codec::Mp3 && h.layer == 3) readInfoFrame(at, h, track, first);
        first_ = first;
        pos_ = first;
        reference_ = h;
        // How long, and how a place is found: from the info frame, else as if every frame were alike.
        if (frames_ < 0) {
            bytesPerFrame_ = averageFrame(first, h);
            track.bitrate = static_cast<int>(bytesPerFrame_ * 8 * h.rate / h.samples);
            if (in_->length > first && !options_.segmented) {
                track.total = static_cast<int64_t>(static_cast<double>(in_->length - first) / bytesPerFrame_ * h.samples);
            }
        } else {
            if (audioBytes_ <= 0 && in_->length > first) audioBytes_ = in_->length - first;
            if (audioBytes_ > 0 && frames_ > 0) {
                bytesPerFrame_ = static_cast<double>(audioBytes_) / static_cast<double>(frames_);
                track.bitrate = static_cast<int>(bytesPerFrame_ * 8 * h.rate / h.samples);
            } else {
                bytesPerFrame_ = h.size;
            }
            track.total = frames_ * h.samples - delay_ - padding_;
            track.totalIsExact = exact_;
        }
        track_ = track;
        frameIndex_ = 0;
        anchor_ = true;
    }

    bool next(Packet &out) override {
        if (walkTo_ >= 0) walk();
        FrameHeader h;
        int64_t at;
        try {
            at = sync(pos_, h, false);
        } catch (const EndOfData &) {
            return false;
        }
        size_t size = static_cast<size_t>(h.size);
        if (codec_ == Codec::Eac3 || codec_ == Codec::Ac3) {
            // One access unit is a frame and those that depend on it.
            while (true) {
                const uint8_t *p = nullptr;
                const size_t n = in_->peek(at + static_cast<int64_t>(size), kAc3Header, &p);
                FrameHeader more;
                if (n < 8 || !readAc3Header(p, n, more) || !more.dependent) break;
                if (!in_->exists(at + static_cast<int64_t>(size), static_cast<size_t>(more.size))) break;
                size += static_cast<size_t>(more.size);
            }
        }
        if (!in_->exists(at, size)) return false;
        const uint8_t *data = in_->need(at, size);
        if (!sameStream(h, reference_)) {
            Track changed = track_;
            trackFromHeader(h, changed);
            changed.total = track_.total;
            if (!changed.sameDecoder(track_)) {
                track_ = changed;
                trackVersion++;
            }
            reference_ = h;
        }
        if (codec_ == Codec::Aac) {
            out.data = data + h.headerSize;
            out.size = size - static_cast<size_t>(h.headerSize);
        } else {
            out.data = data;
            out.size = size;
        }
        note(at);
        out.time = frameIndex_ * h.samples - delay_;
        out.duration = h.samples;
        out.trimEnd = 0;
        out.anchor = anchor_;
        anchor_ = false;
        frameIndex_++;
        pos_ = at + static_cast<int64_t>(size);
        return true;
    }

    void seek(int64_t time) override {
        const int samples = reference_.samples > 0 ? reference_.samples : 1152;
        const int64_t from = std::max<int64_t>(0, time + delay_ - prerollSamples(codec_));
        int64_t frame = from / samples;
        int64_t at;
        walkTo_ = -1;
        if (options_.local && !constant_) {
            // On the phone the exact place costs little: the frames are counted, from
            // the nearest one already known.
            size_t i = points_.size();
            while (i > 0 && points_[i - 1].frame > frame) i--;
            pos_ = i > 0 ? points_[i - 1].pos : first_;
            frameIndex_ = i > 0 ? points_[i - 1].frame : 0;
            walkTo_ = frame;
            anchor_ = true;
            resync_ = false;
            return;
        }
        if (haveToc_ && !constant_) {
            // The table has a place for every hundredth of the song.
            const double percent = std::min(99.999, 100.0 * static_cast<double>(frame) / static_cast<double>(frames_));
            const int i = static_cast<int>(percent);
            const double a = toc_[i], b = i + 1 < 100 ? toc_[i + 1] : 256.0;
            const double part = a + (b - a) * (percent - i);
            at = tocStart_ + static_cast<int64_t>(part / 256.0 * static_cast<double>(audioBytes_));
            at = std::max(at, first_);
        } else {
            at = first_ + static_cast<int64_t>(static_cast<double>(frame) * bytesPerFrame_);
            if (constant_ || bytesPerFrame_ > 0) {
                // Which frame that is, to the nearest: the padding of frames moves them by a byte.
                frame = static_cast<int64_t>(static_cast<double>(at - first_) / bytesPerFrame_ + 0.5);
            }
        }
        if (frame == 0) at = first_;
        pos_ = at;
        frameIndex_ = frame;
        anchor_ = true;
        resync_ = at != first_;
    }

    void segment(int64_t pos) override {
        pos_ = first_ = pos;
        frameIndex_ = 0;
        anchor_ = true;
        resync_ = false;
        skipId3_ = true;
    }

    int64_t keepFrom() const override { return pos_; }

    int64_t timeAt(int64_t pos) const override {
        if (bytesPerFrame_ <= 0) return -1;
        // From where the reading is, so a wrong average does not add up.
        return frameIndex_ * reference_.samples - delay_ +
               static_cast<int64_t>(static_cast<double>(pos - pos_) / bytesPerFrame_ * reference_.samples);
    }

    bool canSeek() const override { return in_->seekable && in_->length > 0 && !options_.segmented; }

private:
    /**
     * The next frame at or after [from]. A header is only four bytes in MP3 and
     * turns up in other data, so unless it starts where the last frame ended,
     * the one after it must agree.
     */
    int64_t sync(int64_t from, FrameHeader &h, bool first) {
        const size_t want = frameHeaderSize(codec_);
        int64_t at = from;
        if (skipId3_) at = afterId3(at);
        const int64_t limit = at + kLostAfter;
        bool contiguous = !first && !resync_;
        while (at < limit) {
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(at, want, &p);
            if (n < 7) throw EndOfData{};
            if (readFrameHeader(codec_, p, n, h) && !h.dependent) {
                if (contiguous && sameStream(h, reference_)) return found(at);
                if (confirmed(at, h, first)) return found(at);
            }
            contiguous = false;
            // On through what is here, without asking for more a byte at a time.
            size_t i = 1;
            const uint8_t mark = codec_ == Codec::Mp3 || codec_ == Codec::Aac ? 0xFF : 0x0B;
            while (i < n && p[i] != mark) i++;
            at += static_cast<int64_t>(i);
            // What is only noise need not stay in the window.
            if (!first) { pos_ = std::max(pos_, at); resync_ = true; }
        }
        throw Bad{"no sound found in the stream"};
    }

    struct Point { int64_t frame, pos; };

    void note(int64_t at) {
        if (options_.local && !constant_ && frameIndex_ % 128 == 0 && (points_.empty() || points_.back().frame < frameIndex_)) {
            points_.push_back({frameIndex_, at});
        }
    }

    void walk() {
        while (frameIndex_ < walkTo_) {
            FrameHeader h;
            int64_t at;
            try {
                at = sync(pos_, h, false);
            } catch (const EndOfData &) {
                break;
            }
            note(at);
            pos_ = at + h.size;
            frameIndex_++;
        }
        walkTo_ = -1;
    }

    int64_t found(int64_t at) {
        resync_ = false;
        skipId3_ = false;
        return at;
    }

    bool confirmed(int64_t at, const FrameHeader &h, bool first) {
        int64_t next = at + h.size;
        FrameHeader last = h;
        for (int i = 0; i < (first ? 3 : 1); i++) {
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(next, frameHeaderSize(codec_), &p);
            if (n < 7) return true;  // the stream ends here: nothing says no
            FrameHeader following;
            if (!readFrameHeader(codec_, p, n, following)) {
                return i > 0 && (std::memcmp(p, "TAG", 3) == 0 || std::memcmp(p, "APETAGE", 7) == 0);
            }
            if (following.codec != last.codec || following.rate != last.rate || following.layer != last.layer) return false;
            next += following.size;
            last = following;
        }
        return true;
    }

    int64_t afterId3(int64_t at) {
        while (true) {
            const uint8_t *p = nullptr;
            const size_t n = in_->peek(at, 10, &p);
            if (n < 10 || std::memcmp(p, "ID3", 3) != 0) return at;
            at += 10 + ((p[6] & 127) << 21 | (p[7] & 127) << 14 | (p[8] & 127) << 7 | (p[9] & 127)) + ((p[5] & 16) ? 10 : 0);
        }
    }

    double averageFrame(int64_t at, const FrameHeader &h) {
        // MP3 without an info frame is of one bitrate; ADTS never is.
        int64_t bytes = 0;
        int frames = 0, exactSame = 0;
        int64_t pos = at;
        const int most = options_.local ? 2000 : 32;
        while (frames < most) {
            const uint8_t *p = nullptr;
            size_t n;
            try {
                n = in_->peek(pos, frameHeaderSize(codec_), &p);
            } catch (const NeedData &) {
                // A local file is worth reading on for; a stream starts with what it has.
                if (frames < 8 || options_.local) throw;
                break;
            }
            FrameHeader f;
            if (n < 7 || !readFrameHeader(codec_, p, n, f)) break;
            bytes += f.size;
            if (f.bitrate == h.bitrate) exactSame++;
            frames++;
            pos += f.size;
        }
        if (frames == 0) return h.size;
        if (codec_ == Codec::Mp3 && exactSame == frames) {
            constant_ = true;
            const double perSlot = h.layer == 1 ? 12.0 * 4 : h.samples / 8.0;
            return perSlot * h.bitrate / h.rate;
        }
        if (codec_ == Codec::Ac3) constant_ = true;
        return static_cast<double>(bytes) / frames;
    }

    /** The Xing, Info or VBRI frame some encoders put first: it is silence, and holds the length. */
    void readInfoFrame(int64_t at, const FrameHeader &h, Track &track, int64_t &first) {
        if (!in_->exists(at, static_cast<size_t>(h.size))) return;
        const uint8_t *p = in_->need(at, static_cast<size_t>(h.size));
        const size_t size = static_cast<size_t>(h.size);
        const size_t side = h.mpeg1 ? (h.channels == 1 ? 17 : 32) : (h.channels == 1 ? 9 : 17);
        size_t i = 4 + side;
        if (i + 8 <= size && (is4(p + i, "Xing") || is4(p + i, "Info"))) {
            const bool info = is4(p + i, "Info");
            const uint32_t flags = be32(p + i + 4);
            i += 8;
            if ((flags & 1) && i + 4 <= size) { frames_ = be32(p + i); i += 4; }
            audioBytes_ = -1;
            if ((flags & 2) && i + 4 <= size) { audioBytes_ = be32(p + i); i += 4; }
            // A file joined onto another still has the first one's count: then the count cuts nothing off.
            const bool whole = audioBytes_ <= 0 || in_->length < 0 || in_->length - at < audioBytes_ + audioBytes_ / 100 + 200000;
            if ((flags & 4) && i + 100 <= size) {
                for (int t = 0; t < 100; t++) toc_[t] = p[i + static_cast<size_t>(t)];
                haveToc_ = true;
                i += 100;
            }
            if (flags & 8) i += 4;
            if (frames_ <= 0) { frames_ = -1; haveToc_ = false; }
            // LAME's own part (Lavc and others write it too): 9 bytes of name, then
            // at 21 the samples it put in front and behind.
            if (i + 24 <= size && p[i] != 0) {
                const uint32_t gap = be24(p + i + 21);
                const int64_t before = gap >> 12, after = gap & 0xFFF;
                if (before > 0 || after > 0) {
                    // 529 more come from any decoder's own filters.
                    delay_ = before + 529;
                    padding_ = std::max<int64_t>(0, after - 529);
                    if (frames_ > 0) {
                        exact_ = whole;
                        // What is heard is what went in, whatever the split.
                        padding_ = before + after - delay_;
                    }
                }
            }
            tocStart_ = at;
            constant_ = info;
            first = at + h.size;
            if (audioBytes_ > h.size) audioBytes_ -= haveToc_ ? 0 : h.size;
            if (constant_ && frames_ > 0) {
                const double perFrame = h.samples / 8.0 * h.bitrate / h.rate;
                audioBytes_ = static_cast<int64_t>(perFrame * static_cast<double>(frames_));
            }
        } else if (36 + 26 <= size && is4(p + 36, "VBRI")) {
            audioBytes_ = be32(p + 36 + 10);
            frames_ = be32(p + 36 + 14);
            if (frames_ <= 0) frames_ = -1;
            first = at + h.size;
        }
        if (frames_ > 0 && in_->length > first && audioBytes_ > in_->length - at) {
            audioBytes_ = in_->length - at;  // cut short
        }
        (void) track;
    }

    const Codec codec_;
    const DemuxOptions options_;
    int64_t pos_ = 0;
    int64_t first_ = 0;
    int64_t frameIndex_ = 0;
    bool anchor_ = true;
    bool resync_ = false;
    bool skipId3_ = true;
    FrameHeader reference_;
    int64_t frames_ = -1, audioBytes_ = -1, delay_ = 0, padding_ = 0, tocStart_ = 0;
    bool haveToc_ = false, constant_ = false, exact_ = false;
    double bytesPerFrame_ = 0;
    int64_t walkTo_ = -1;
    std::vector<Point> points_;
    uint8_t toc_[100] = {};
};

}  // namespace

std::unique_ptr<Demuxer> makeFramesDemuxer(Input &in, Codec codec, int64_t start, const DemuxOptions &options) {
    return std::make_unique<FramesDemuxer>(in, codec, start, options);
}

}  // namespace trmedia
