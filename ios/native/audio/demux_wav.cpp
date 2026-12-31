// WAV (RIFF, RF64, BW64) and AIFF/AIFF-C: samples as they are.
#include <algorithm>

#include "demuxers.h"

namespace trmedia {

namespace {

constexpr int kFramesPerPacket = 4096;

class WavDemuxer final : public Demuxer {
public:
    WavDemuxer(Input &in, int64_t start) : start_(start), at_(start + 12) { in_ = &in; }

    void open() override {
        const uint8_t *p = in_->need(start_, 12);
        aiff_ = is4(p, "FORM");
        const bool compressed = aiff_ && p[11] == 'C';
        while (data_ < 0) {
            const uint8_t *c;
            try {
                c = in_->need(at_, 8);
            } catch (const EndOfData &) {
                throw Bad{"a WAV file with no sound"};
            }
            const uint32_t size32 = aiff_ ? be32(c + 4) : le32(c + 4);
            int64_t size = size32;
            const int64_t body = at_ + 8;
            if (aiff_) {
                if (is4(c, "COMM")) comm(in_->need(body, static_cast<size_t>(std::min<int64_t>(size, 64))), size, compressed);
                else if (is4(c, "SSND")) { data_ = body + 8 + be32(in_->need(body, 8)); dataSize_ = size - (data_ - body); }
            } else {
                if (is4(c, "ds64") && size >= 16) longSize_ = static_cast<int64_t>(le64(in_->need(body, 16) + 8));
                else if (is4(c, "fmt ")) format(in_->need(body, static_cast<size_t>(std::min<int64_t>(size, 64))), size);
                else if (is4(c, "data")) {
                    data_ = body;
                    dataSize_ = size32 == 0xFFFFFFFFu ? (longSize_ > 0 ? longSize_ : -1) : size;
                    if (dataSize_ == 0) dataSize_ = -1;  // written while still recording
                }
            }
            if (data_ < 0) at_ = body + size + (size & 1);
        }
        if (track_.codec == Codec::None) {
            if (!aiff_) throw Bad{"a WAV file that does not say what is in it"};
            throw Bad{"an AIFF file that does not say what is in it"};
        }
        frameBytes_ = static_cast<int64_t>(track_.pcm.bytes) * track_.channels;
        if (in_->length > 0 && (dataSize_ < 0 || data_ + dataSize_ > in_->length)) dataSize_ = in_->length - data_;
        track_.timescale = track_.rate;
        track_.total = dataSize_ >= 0 ? dataSize_ / frameBytes_ : -1;
        track_.totalIsExact = dataSize_ >= 0;
        track_.bitrate = static_cast<int>(std::min<int64_t>(INT32_MAX, frameBytes_ * 8 * track_.rate));
        pos_ = data_;
        anchor_ = true;
    }

    bool next(Packet &out) override {
        int64_t want = kFramesPerPacket * frameBytes_;
        if (dataSize_ >= 0) want = std::min(want, data_ + dataSize_ - pos_);
        want -= want % frameBytes_;
        if (want <= 0) return false;
        const uint8_t *p = nullptr;
        size_t n = std::min(in_->peek(pos_, static_cast<size_t>(want), &p), static_cast<size_t>(want));
        n -= n % static_cast<size_t>(frameBytes_);
        if (n == 0) return false;
        out.data = p;
        out.size = n;
        out.time = (pos_ - data_) / frameBytes_;
        out.duration = static_cast<int64_t>(n) / frameBytes_;
        out.trimEnd = 0;
        out.anchor = anchor_;
        anchor_ = false;
        pos_ += static_cast<int64_t>(n);
        return true;
    }

    void seek(int64_t time) override {
        if (track_.total >= 0) time = std::min(time, track_.total);
        pos_ = data_ + std::max<int64_t>(0, time) * frameBytes_;
        anchor_ = true;
    }

    int64_t keepFrom() const override { return data_ < 0 ? at_ : pos_; }
    int64_t timeAt(int64_t pos) const override { return (pos - data_) / frameBytes_; }
    bool canSeek() const override { return in_->seekable; }

private:
    void format(const uint8_t *p, int64_t size) {
        if (size < 16) return;
        uint32_t tag = le16(p);
        Track t;
        t.channels = static_cast<int>(le16(p + 2));
        t.rate = static_cast<int>(le32(p + 4));
        const int block = static_cast<int>(le16(p + 12));
        int bits = static_cast<int>(le16(p + 14));
        if (t.channels <= 0 || t.channels > 32 || t.rate <= 0) throw Bad{"a WAV file with a broken header"};
        const int bytes = block / t.channels;
        if (tag == 0xFFFE && size >= 40) {
            if (le16(p + 18) > 0) bits = static_cast<int>(le16(p + 18));
            t.channelMask = le32(p + 20);
            tag = le16(p + 24);
        }
        t.codec = Codec::Pcm;
        t.bits = bits;
        t.pcm.bytes = bytes;
        t.codecs = "";
        if (tag == 1) {
            t.pcm.kind = PcmLayout::Integer;
            t.pcm.isUnsigned = bytes == 1;
            if (bytes < 1 || bytes > 4) throw Bad{"a WAV file of " + std::to_string(bits) + "-bit samples", true};
        } else if (tag == 3 && (bytes == 4 || bytes == 8)) {
            t.pcm.kind = PcmLayout::Float;
        } else if ((tag == 6 || tag == 7) && bytes == 1) {
            t.pcm.kind = tag == 6 ? PcmLayout::ALaw : PcmLayout::MuLaw;
            t.bits = 16;
        } else {
            throw Bad{"a WAV file of a kind that is not read (format " + std::to_string(tag) + ")", true};
        }
        track_ = t;
    }

    void comm(const uint8_t *p, int64_t size, bool compressed) {
        if (size < 18) return;
        Track t;
        t.codec = Codec::Pcm;
        t.channels = static_cast<int>(be16(p));
        t.bits = static_cast<int>(be16(p + 6));
        // An 80-bit float: exponent, then a 64-bit mantissa with its leading one.
        const int exponent = static_cast<int>(be16(p + 8) & 0x7FFF) - 16383;
        const uint64_t mantissa = be64(p + 10);
        t.rate = exponent >= 0 && exponent < 32 ? static_cast<int>(mantissa >> (63 - exponent)) : 0;
        if (t.channels <= 0 || t.channels > 32 || t.rate <= 0 || t.bits <= 0) throw Bad{"an AIFF file with a broken header"};
        t.pcm.bytes = (t.bits + 7) / 8;
        t.pcm.bigEndian = true;
        if (compressed && size >= 22) {
            const uint8_t *c = p + 18;
            if (is4(c, "sowt")) t.pcm.bigEndian = false;
            else if (is4(c, "fl32") || is4(c, "FL32")) { t.pcm.kind = PcmLayout::Float; t.pcm.bytes = 4; t.bits = 32; }
            else if (is4(c, "fl64") || is4(c, "FL64")) { t.pcm.kind = PcmLayout::Float; t.pcm.bytes = 8; t.bits = 64; }
            else if (is4(c, "alaw") || is4(c, "ALAW")) { t.pcm.kind = PcmLayout::ALaw; t.pcm.bytes = 1; t.bits = 16; }
            else if (is4(c, "ulaw") || is4(c, "ULAW")) { t.pcm.kind = PcmLayout::MuLaw; t.pcm.bytes = 1; t.bits = 16; }
            else if (!(is4(c, "NONE") || is4(c, "twos") || is4(c, "in24") || is4(c, "in32"))) {
                throw Bad{"an AIFF file of a kind that is not read (" + std::string(reinterpret_cast<const char *>(c), 4) + ")", true};
            }
        }
        if (t.pcm.bytes > 4 && t.pcm.kind == PcmLayout::Integer) throw Bad{"an AIFF file of too many bits", true};
        track_ = t;
    }

    const int64_t start_;
    int64_t at_;
    bool aiff_ = false;
    int64_t data_ = -1, dataSize_ = -1, longSize_ = -1, frameBytes_ = 1, pos_ = 0;
    bool anchor_ = true;
};

}  // namespace

std::unique_ptr<Demuxer> makeWavDemuxer(Input &in, int64_t start, const DemuxOptions &) {
    return std::make_unique<WavDemuxer>(in, start);
}

}  // namespace trmedia
