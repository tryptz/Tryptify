#include "frames.h"

namespace trmedia {

bool readMpegHeader(const uint8_t *p, size_t size, FrameHeader &out) {
    if (size < 4 || p[0] != 0xFF || (p[1] & 0xE0) != 0xE0) return false;
    const int version = (p[1] >> 3) & 3;  // 0: 2.5, 2: 2, 3: 1
    const int layerBits = (p[1] >> 1) & 3;
    const int bitrateIndex = p[2] >> 4, rateIndex = (p[2] >> 2) & 3, padding = (p[2] >> 1) & 1;
    if (version == 1 || layerBits == 0 || bitrateIndex == 0 || bitrateIndex == 15 || rateIndex == 3) return false;
    if ((p[3] & 3) == 2) return false;  // a reserved emphasis
    static const int rates[3] = {44100, 48000, 32000};
    static const int bitrates[5][15] = {
        {0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448},  // 1, layer 1
        {0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384},     // 1, layer 2
        {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320},      // 1, layer 3
        {0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256},     // 2, layer 1
        {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160},          // 2, layers 2 and 3
    };
    const int layer = 4 - layerBits;
    const bool mpeg1 = version == 3;
    int rate = rates[rateIndex];
    if (version == 2) rate /= 2;
    else if (version == 0) rate /= 4;
    const int row = mpeg1 ? layer - 1 : layer == 1 ? 3 : 4;
    const int bitrate = bitrates[row][bitrateIndex] * 1000;
    out = FrameHeader();
    out.codec = Codec::Mp3;
    out.layer = layer;
    out.mpeg1 = mpeg1;
    out.rate = rate;
    out.bitrate = bitrate;
    out.channels = (p[3] >> 6) == 3 ? 1 : 2;
    if (layer == 1) {
        out.samples = 384;
        out.size = (12 * bitrate / rate + padding) * 4;
    } else {
        out.samples = layer == 3 && !mpeg1 ? 576 : 1152;
        out.size = out.samples / 8 * bitrate / rate + padding;
    }
    out.headerSize = 4;
    return out.size > 4;
}

bool readAdtsHeader(const uint8_t *p, size_t size, FrameHeader &out) {
    if (size < 7 || p[0] != 0xFF || (p[1] & 0xF6) != 0xF0) return false;
    static const int rates[13] = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350};
    const int rateIndex = (p[2] >> 2) & 15;
    if (rateIndex >= 13) return false;
    out = FrameHeader();
    out.codec = Codec::Aac;
    out.headerSize = (p[1] & 1) ? 7 : 9;
    out.aacProfile = static_cast<uint8_t>((p[2] >> 6) + 1);
    out.aacRateIndex = static_cast<uint8_t>(rateIndex);
    out.aacChannelConfig = static_cast<uint8_t>(((p[2] & 1) << 2) | (p[3] >> 6));
    out.size = ((p[3] & 3) << 11) | (p[4] << 3) | (p[5] >> 5);
    out.samples = 1024 * ((p[6] & 3) + 1);
    out.rate = rates[rateIndex];
    static const int channels[8] = {2, 1, 2, 3, 4, 5, 6, 8};
    out.channels = channels[out.aacChannelConfig];
    out.bitrate = static_cast<int>(static_cast<int64_t>(out.size) * 8 * out.rate / out.samples);
    return out.size > out.headerSize;
}

static const int kAc3Rates[3] = {48000, 44100, 32000};
static const int kAc3Channels[8] = {2, 1, 2, 3, 3, 4, 4, 5};

/** Whether the E-AC-3 frame says it carries Atmos objects: one byte of extra data, of type A (ETSI TS 103 420). */
static bool eac3HasObjects(const uint8_t *p, size_t size) {
    Bits b(p, size);
    b.skip(16);
    const uint32_t type = b.get(2);
    b.skip(3 + 11);
    const uint32_t fscod = b.get(2);
    uint32_t blocks = 3;
    if (fscod == 3) b.skip(2); else blocks = b.get(2);
    const uint32_t acmod = b.get(3);
    const uint32_t lfe = b.one();
    b.skip(5 + 5);
    if (b.one()) b.skip(8);
    if (acmod == 0) { b.skip(5); if (b.one()) b.skip(8); }
    if (type == 1 && b.one()) b.skip(16);
    if (b.one()) {  // mixing metadata
        if (acmod > 2) b.skip(2);
        if ((acmod & 1) && acmod > 2) b.skip(6);
        if (acmod & 4) b.skip(6);
        if (lfe && b.one()) b.skip(5);
        if (type == 0) {
            if (b.one()) b.skip(6);
            if (acmod == 0 && b.one()) b.skip(6);
            if (b.one()) b.skip(6);
            const uint32_t mixdef = b.get(2);
            if (mixdef == 1) b.skip(5);
            else if (mixdef == 2) b.skip(12);
            else if (mixdef == 3) { const uint32_t n = b.get(5); b.skip(8 * (n + 2) - 5); }
            if (acmod < 2) {
                if (b.one()) b.skip(14);
                if (acmod == 0 && b.one()) b.skip(14);
            }
            if (b.one()) {
                static const int blockCount[4] = {1, 2, 3, 6};
                if (blocks == 0) b.skip(5);
                else for (int i = 0; i < blockCount[blocks]; i++) if (b.one()) b.skip(5);
            }
        }
    }
    if (b.one()) {  // informational metadata
        b.skip(5);
        if (acmod == 2) b.skip(4);
        if (acmod >= 6) b.skip(2);
        if (b.one()) b.skip(8);
        if (acmod == 0 && b.one()) b.skip(8);
        if (fscod < 3) b.skip(1);
    }
    if (type == 0 && blocks != 3) b.skip(1);
    if (type == 2 && (blocks == 3 || b.one())) b.skip(6);
    if (!b.one()) return false;
    const uint32_t length = b.get(6);
    const bool typeA = b.get(8) == 1;
    return length == 1 && typeA && !b.over();
}

bool readAc3Header(const uint8_t *p, size_t size, FrameHeader &out) {
    if (size < 8 || p[0] != 0x0B || p[1] != 0x77) return false;
    const int bsid = p[5] >> 3;
    out = FrameHeader();
    if (bsid <= 10) {
        static const int bitrates[19] = {32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 448, 512, 576, 640};
        const int fscod = p[4] >> 6, code = p[4] & 63;
        if (fscod == 3 || code >= 38) return false;
        const int kbps = bitrates[code >> 1];
        out.codec = Codec::Ac3;
        out.rate = kAc3Rates[fscod] >> (bsid > 8 ? bsid - 8 : 0);
        out.bitrate = kbps * 1000 >> (bsid > 8 ? bsid - 8 : 0);
        out.samples = 1536;
        if (fscod == 0) out.size = kbps * 4;
        else if (fscod == 2) out.size = kbps * 6;
        else out.size = 2 * (320 * kbps / 147 + (code & 1));
        Bits b(p + 6, 2);
        const uint32_t acmod = b.get(3);
        if ((acmod & 1) && acmod != 1) b.skip(2);
        if (acmod & 4) b.skip(2);
        if (acmod == 2) b.skip(2);
        out.channels = kAc3Channels[acmod] + static_cast<int>(b.one());
        return true;
    }
    if (bsid > 16) return false;
    const int type = p[2] >> 6, substream = (p[2] >> 3) & 7;
    if (type == 3) return false;
    out.codec = Codec::Eac3;
    out.size = 2 * ((((p[2] & 7) << 8) | p[3]) + 1);
    const int fscod = p[4] >> 6;
    static const int blockCount[4] = {1, 2, 3, 6};
    if (fscod == 3) {
        const int fscod2 = (p[4] >> 4) & 3;
        if (fscod2 == 3) return false;
        out.rate = kAc3Rates[fscod2] / 2;
        out.samples = 1536;
    } else {
        out.rate = kAc3Rates[fscod];
        out.samples = 256 * blockCount[(p[4] >> 4) & 3];
    }
    out.channels = kAc3Channels[(p[4] >> 1) & 7] + (p[4] & 1);
    out.dependent = type == 1 || substream != 0;
    out.joc = eac3HasObjects(p, size);
    out.bitrate = static_cast<int>(static_cast<int64_t>(out.size) * 8 * out.rate / out.samples);
    return out.size > 8;
}

bool readFrameHeader(Codec codec, const uint8_t *p, size_t size, FrameHeader &out) {
    switch (codec) {
        case Codec::Mp3: return readMpegHeader(p, size, out);
        case Codec::Aac: return readAdtsHeader(p, size, out);
        case Codec::Ac3: case Codec::Eac3: return readAc3Header(p, size, out);
        default: return false;
    }
}

size_t frameHeaderSize(Codec codec) {
    return codec == Codec::Mp3 ? kMpegHeader : codec == Codec::Aac ? kAdtsHeader : kAc3Header;
}

bool sameStream(const FrameHeader &a, const FrameHeader &b) {
    return a.codec == b.codec && a.rate == b.rate && a.layer == b.layer && a.mpeg1 == b.mpeg1 &&
           a.aacProfile == b.aacProfile && a.aacChannelConfig == b.aacChannelConfig;
}

void trackFromHeader(const FrameHeader &h, Track &track) {
    track.codec = h.codec;
    track.rate = h.rate;
    track.channels = h.channels;
    track.bitrate = h.bitrate;
    track.frameSamples = h.samples;
    track.timescale = h.rate;
    track.joc = h.joc;
    if (h.codec == Codec::Aac) {
        track.config = {static_cast<uint8_t>((h.aacProfile << 3) | (h.aacRateIndex >> 1)),
                        static_cast<uint8_t>(((h.aacRateIndex & 1) << 7) | (h.aacChannelConfig << 3))};
        track.codecs = "mp4a.40." + std::to_string(h.aacProfile);
        track.frameSamples = 1024;
    } else if (h.codec == Codec::Mp3) {
        track.codecs = "mp4a.6B";
    } else {
        track.codecs = h.codec == Codec::Ac3 ? "ac-3" : "ec-3";
    }
}

}  // namespace trmedia
