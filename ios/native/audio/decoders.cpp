// The decoders that are plain code: samples, MP3 (minimp3) and Vorbis
// (stb_vorbis). They give the same bytes on a phone as in the tests here.
#include <algorithm>
#include <climits>

#include "frames.h"
#include "media.h"

#define MINIMP3_IMPLEMENTATION
#define MINIMP3_FLOAT_OUTPUT
#include "../third_party/minimp3.h"

// Only its declarations: vorbis.c holds the rest.
#define STB_VORBIS_HEADER_ONLY
#include "../third_party/stb_vorbis.c"
#undef STB_VORBIS_HEADER_ONLY

namespace trmedia {

namespace {

// ---- samples

class PcmDecoder final : public Decoder {
public:
    explicit PcmDecoder(const Track &track) : track_(track) {}

    void decode(const Packet &packet, Pcm &out) override {
        const PcmLayout &l = track_.pcm;
        const auto size = static_cast<size_t>(l.bytes);
        const auto channels = static_cast<size_t>(track_.channels);
        const size_t frames = packet.size / (size * channels);
        const size_t n = frames * channels;
        const uint8_t *p = packet.data;
        out.rate = track_.rate;
        out.channels = track_.channels;
        out.isFloat = l.kind == PcmLayout::Float || (l.kind == PcmLayout::Integer && l.bytes > 2);
        if (!out.isFloat) {
            int16_t *to = out.addShort(frames);
            for (size_t i = 0; i < n; i++, p += size) {
                int v;
                if (l.kind == PcmLayout::ALaw) v = aLaw(p[0]);
                else if (l.kind == PcmLayout::MuLaw) v = muLaw(p[0]);
                else if (size == 1) v = (l.isUnsigned ? p[0] - 128 : static_cast<int8_t>(p[0])) * 256;
                else v = static_cast<int16_t>(l.bigEndian ? be16(p) : le16(p));
                to[i] = static_cast<int16_t>(v);
            }
            return;
        }
        float *to = out.addFloat(frames);
        for (size_t i = 0; i < n; i++, p += size) {
            if (l.kind == PcmLayout::Float) {
                if (size == 4) {
                    const uint32_t raw = l.bigEndian ? be32(p) : le32(p);
                    std::memcpy(&to[i], &raw, 4);
                } else {
                    const uint64_t raw = l.bigEndian ? be64(p) : le64(p);
                    double d;
                    std::memcpy(&d, &raw, 8);
                    to[i] = static_cast<float>(d);
                }
            } else {
                const uint32_t raw = size == 3 ? (l.bigEndian ? be24(p) : le24(p)) << 8 : l.bigEndian ? be32(p) : le32(p);
                to[i] = static_cast<float>(static_cast<double>(static_cast<int32_t>(raw)) / 2147483648.0);
            }
        }
    }

    void reset() override {}
    const char *name() const override { return "Tryptify pcm"; }

private:
    static int aLaw(uint8_t v) {
        v ^= 0x55;
        int t = (v & 15) << 4;
        const int segment = (v & 0x70) >> 4;
        t += segment == 0 ? 8 : 0x108;
        if (segment > 1) t <<= segment - 1;
        return (v & 0x80) ? t : -t;
    }
    static int muLaw(uint8_t v) {
        v = static_cast<uint8_t>(~v);
        const int t = (((v & 15) << 3) + 0x84) << ((v & 0x70) >> 4);
        return (v & 0x80) ? 0x84 - t : t - 0x84;
    }
    const Track track_;
};

// ---- MP3

class Mp3Decoder final : public Decoder {
public:
    explicit Mp3Decoder(const Track &track) : track_(track) { reset(); }

    void decode(const Packet &packet, Pcm &out) override {
        FrameHeader h;
        const bool known = readMpegHeader(packet.data, packet.size, h);
        mp3dec_frame_info_t info;
        // minimp3 looks for a second header to be sure of the first; ours is
        // sure already, so the bytes it is given end with the frame.
        const int samples = mp3dec_decode_frame(&decoder_, packet.data, static_cast<int>(std::min<size_t>(packet.size, INT_MAX)), pcm_, &info);
        out.isFloat = true;
        if (samples > 0) {
            out.rate = info.hz;
            out.channels = info.channels;
            const auto n = static_cast<size_t>(samples);
            std::memcpy(out.addFloat(n), pcm_, n * static_cast<size_t>(info.channels) * sizeof(float));
        } else {
            // The bits it needs were in frames not heard (the first after a seek).
            out.rate = known ? h.rate : track_.rate;
            out.channels = known ? h.channels : track_.channels;
            out.addFloat(static_cast<size_t>(known ? h.samples : track_.frameSamples));
        }
    }

    void reset() override { mp3dec_init(&decoder_); }
    const char *name() const override { return "minimp3"; }

private:
    const Track track_;
    mp3dec_t decoder_;
    float pcm_[MINIMP3_MAX_SAMPLES_PER_FRAME];
};

// ---- Vorbis

/**
 * stb_vorbis fed by hand. It wants Ogg pages, and a packet may come from
 * Matroska or from pages cut otherwise, so each is given a page of its own.
 */
class VorbisDecoder final : public Decoder {
public:
    explicit VorbisDecoder(const Track &track) : headers_(vorbisHeaders(track.config)) {
        if (headers_.size() < 3) throw Bad{"Vorbis without its headers"};
        open();
    }

    ~VorbisDecoder() override { if (vorbis_) stb_vorbis_close(vorbis_); }

    void decode(const Packet &packet, Pcm &out) override {
        const stb_vorbis_info info = stb_vorbis_get_info(vorbis_);
        out.isFloat = true;
        out.rate = static_cast<int>(info.sample_rate);
        out.channels = info.channels;
        pages_.clear();
        page(packet.data, packet.size, 0);
        size_t at = 0;
        while (at < pages_.size()) {
            int channels = 0, samples = 0;
            float **planes = nullptr;
            const int used = stb_vorbis_decode_frame_pushdata(vorbis_, pages_.data() + at, static_cast<int>(pages_.size() - at), &channels, &planes, &samples);
            if (used == 0) break;
            at += static_cast<size_t>(used);
            if (samples <= 0) continue;
            float *to = out.addFloat(static_cast<size_t>(samples));
            const std::vector<int> order = vorbisOrder(channels);
            for (int c = 0; c < channels; c++) {
                const float *from = planes[order.empty() ? c : order[static_cast<size_t>(c)]];
                for (int i = 0; i < samples; i++) to[i * channels + c] = from[i];
            }
        }
        if (stb_vorbis_get_error(vorbis_) > 1) {
            // Damaged: silence as long as it was, and on with a decoder that has not seen it.
            if (++errors_ > 200) throw Bad{"broken Vorbis sound"};
            if (packet.duration > 0 && packet.duration <= 8192) out.addFloat(static_cast<size_t>(packet.duration));
            reset();
        }
    }

    void reset() override {
        // A new one: it takes the headers again and no state of the old.
        stb_vorbis_close(vorbis_);
        vorbis_ = nullptr;
        open();
    }

    const char *name() const override { return "stb_vorbis"; }

private:
    void open() {
        pages_.clear();
        sequence_ = 0;
        page(headers_[0].data(), headers_[0].size(), 2);
        page(headers_[1].data(), headers_[1].size(), 0);
        page(headers_[2].data(), headers_[2].size(), 0);
        int used = 0, error = 0;
        vorbis_ = stb_vorbis_open_pushdata(pages_.data(), static_cast<int>(pages_.size()), &used, &error, nullptr);
        if (!vorbis_) throw Bad{"Vorbis that cannot be read (" + std::to_string(error) + ")", error == VORBIS_feature_not_supported};
    }

    /** [size] bytes as one packet, over as many pages as they need. */
    void page(const uint8_t *p, size_t size, uint8_t flags) {
        bool more = true, continued = false;
        while (more) {
            const size_t here = std::min<size_t>(size, 255 * 255);
            const bool ends = size < 255 * 255;
            const size_t start = pages_.size();
            const size_t segments = ends ? here / 255 + 1 : 255;
            pages_.insert(pages_.end(), {'O', 'g', 'g', 'S', 0, static_cast<uint8_t>(flags | (continued ? 1 : 0))});
            pages_.insert(pages_.end(), 8, 0);  // its time: ours are kept elsewhere
            const uint32_t serial = 1, sequence = sequence_++;
            for (int s = 0; s < 32; s += 8) pages_.push_back(static_cast<uint8_t>(serial >> s));
            for (int s = 0; s < 32; s += 8) pages_.push_back(static_cast<uint8_t>(sequence >> s));
            pages_.insert(pages_.end(), 4, 0);
            pages_.push_back(static_cast<uint8_t>(segments));
            for (size_t i = 0; i < segments; i++) pages_.push_back(static_cast<uint8_t>(i + 1 < segments || !ends ? 255 : here % 255));
            pages_.insert(pages_.end(), p, p + here);
            uint32_t crc = 0;
            for (size_t i = start; i < pages_.size(); i++) {
                crc ^= static_cast<uint32_t>(pages_[i]) << 24;
                for (int k = 0; k < 8; k++) crc = (crc & 0x80000000u) ? (crc << 1) ^ 0x04C11DB7u : crc << 1;
            }
            for (size_t i = 0; i < 4; i++) pages_[start + 22 + i] = static_cast<uint8_t>(crc >> (8 * i));
            p += here;
            size -= here;
            flags = 0;
            continued = true;
            more = !ends;
        }
    }

    const std::vector<std::vector<uint8_t>> headers_;
    std::vector<uint8_t> pages_;
    stb_vorbis *vorbis_ = nullptr;
    uint32_t sequence_ = 0;
    int errors_ = 0;
};

}  // namespace

std::unique_ptr<Decoder> makePcmDecoder(const Track &track) { return std::make_unique<PcmDecoder>(track); }
std::unique_ptr<Decoder> makeMp3Decoder(const Track &track) { return std::make_unique<Mp3Decoder>(track); }
std::unique_ptr<Decoder> makeVorbisDecoder(const Track &track) { return std::make_unique<VorbisDecoder>(track); }

std::unique_ptr<Decoder> makeDecoder(const Track &track) {
    std::unique_ptr<Decoder> made;
    switch (track.codec) {
        case Codec::Pcm: return makePcmDecoder(track);
        case Codec::Flac: return makeFlacDecoder(track);
        case Codec::Mp3: return makeMp3Decoder(track);
        case Codec::Vorbis: return makeVorbisDecoder(track);
        default: made = makeAppleDecoder(track);
    }
    if (!made) throw Bad{"no decoder for " + (track.codecs.empty() ? std::string("this sound") : track.codecs), true};
    return made;
}

}  // namespace trmedia
