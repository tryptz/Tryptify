// A FLAC decoder (RFC 9639), up to 32 bits and 8 channels. Our own rather than
// AudioToolbox's: it takes a frame from any container, gives every bit, and is
// held to ffmpeg's output by the tests here on any machine.
#include "flac.h"

#include <algorithm>

namespace trmedia {

namespace {

struct Tables {
    uint8_t crc8[256];
    uint16_t crc16[256];
    Tables() {
        for (int i = 0; i < 256; i++) {
            uint32_t a = static_cast<uint32_t>(i), b = static_cast<uint32_t>(i) << 8;
            for (int k = 0; k < 8; k++) {
                a = (a & 0x80) ? (a << 1) ^ 0x07 : a << 1;
                b = (b & 0x8000) ? (b << 1) ^ 0x8005 : b << 1;
            }
            crc8[i] = static_cast<uint8_t>(a);
            crc16[i] = static_cast<uint16_t>(b);
        }
    }
};

const Tables &tables() {
    static const Tables t;
    return t;
}

/** Reads bits from a frame, 64 at a time. */
class Reader {
public:
    Reader(const uint8_t *p, size_t size) : p_(p), end_(p + size) {}

    uint64_t bits(int n) {
        if (n == 0) return 0;
        if (n > 32) {
            const uint64_t high = bits(n - 32);
            return (high << 32) | bits(32);
        }
        if (have_ < n) fill();
        if (have_ < n) { over = true; have_ = 0; cache_ = 0; return 0; }
        const uint64_t v = cache_ >> (64 - n);
        cache_ <<= n;
        have_ -= n;
        return v;
    }

    int64_t number(int n) {
        if (n == 0) return 0;
        const uint64_t v = bits(n);
        return static_cast<int64_t>(v << (64 - n)) >> (64 - n);
    }

    uint32_t zeros() {
        uint32_t n = 0;
        while (true) {
            if (have_ == 0) fill();
            if (have_ == 0) { over = true; return n; }
            if (cache_ == 0) { n += static_cast<uint32_t>(have_); have_ = 0; continue; }
            const int z = __builtin_clzll(cache_);
            if (z >= have_) { n += static_cast<uint32_t>(have_); have_ = 0; cache_ = 0; continue; }
            n += static_cast<uint32_t>(z);
            cache_ = z == 63 ? 0 : cache_ << (z + 1);
            have_ -= z + 1;
            return n;
        }
    }

    bool over = false;

private:
    void fill() {
        while (have_ <= 56 && p_ < end_) {
            cache_ |= static_cast<uint64_t>(*p_++) << (56 - have_);
            have_ += 8;
        }
    }

    const uint8_t *p_, *end_;
    uint64_t cache_ = 0;
    int have_ = 0;
};

bool residual(Reader &r, int order, int blockSize, int64_t *out) {
    const int method = static_cast<int>(r.bits(2));
    if (method > 1) return false;
    const int parameterBits = method == 0 ? 4 : 5;
    const uint32_t escape = method == 0 ? 15 : 31;
    const int partitionOrder = static_cast<int>(r.bits(4));
    const int partitions = 1 << partitionOrder;
    const int each = blockSize >> partitionOrder;
    if ((each << partitionOrder) != blockSize || each < order) return false;
    int at = order;
    for (int part = 0; part < partitions; part++) {
        const uint32_t k = static_cast<uint32_t>(r.bits(parameterBits));
        const int end = (part + 1) * each;
        if (k == escape) {
            const int raw = static_cast<int>(r.bits(5));
            for (; at < end; at++) out[at] = r.number(raw);
        } else {
            for (; at < end; at++) {
                const uint64_t q = r.zeros();
                const uint64_t v = (q << k) | r.bits(static_cast<int>(k));
                out[at] = static_cast<int64_t>(v >> 1) ^ -static_cast<int64_t>(v & 1);
                if (r.over) return false;
            }
        }
        if (r.over) return false;
    }
    return true;
}

bool subframe(Reader &r, int bits, int blockSize, int64_t *out) {
    if (r.bits(1) != 0) return false;
    const int type = static_cast<int>(r.bits(6));
    int wasted = 0;
    if (r.bits(1)) wasted = static_cast<int>(r.zeros()) + 1;
    if (wasted >= bits) return false;
    bits -= wasted;
    if (type == 0) {
        const int64_t v = r.number(bits);
        std::fill(out, out + blockSize, v);
    } else if (type == 1) {
        for (int i = 0; i < blockSize; i++) out[i] = r.number(bits);
    } else if (type >= 8 && type <= 12) {
        const int order = type - 8;
        if (order > blockSize) return false;
        for (int i = 0; i < order; i++) out[i] = r.number(bits);
        if (!residual(r, order, blockSize, out)) return false;
        // Unsigned, so a damaged frame wraps around instead of overflowing.
        auto *u = reinterpret_cast<uint64_t *>(out);
        for (int i = order; i < blockSize; i++) {
            switch (order) {
                case 1: u[i] += u[i - 1]; break;
                case 2: u[i] += 2 * u[i - 1] - u[i - 2]; break;
                case 3: u[i] += 3 * (u[i - 1] - u[i - 2]) + u[i - 3]; break;
                case 4: u[i] += 4 * (u[i - 1] + u[i - 3]) - 6 * u[i - 2] - u[i - 4]; break;
                default: break;
            }
        }
    } else if (type >= 32) {
        const int order = type - 31;
        if (order > blockSize) return false;
        for (int i = 0; i < order; i++) out[i] = r.number(bits);
        const int precision = static_cast<int>(r.bits(4)) + 1;
        if (precision == 16) return false;
        const int shift = static_cast<int>(r.number(5));
        if (shift < 0) return false;
        int64_t c[32];
        for (int i = 0; i < order; i++) c[i] = r.number(precision);
        if (!residual(r, order, blockSize, out)) return false;
        for (int i = order; i < blockSize; i++) {
            uint64_t sum = 0;
            for (int j = 0; j < order; j++) sum += static_cast<uint64_t>(c[j]) * static_cast<uint64_t>(out[i - 1 - j]);
            out[i] = static_cast<int64_t>(static_cast<uint64_t>(out[i]) + static_cast<uint64_t>(static_cast<int64_t>(sum) >> shift));
        }
    } else {
        return false;
    }
    if (wasted) for (int i = 0; i < blockSize; i++) out[i] = static_cast<int64_t>(static_cast<uint64_t>(out[i]) << wasted);
    return !r.over;
}

class FlacDecoder final : public Decoder {
public:
    explicit FlacDecoder(const Track &track) : track_(track) {}

    void decode(const Packet &packet, Pcm &out) override {
        FlacHeader h;
        const bool good = decodeFlacFrame(packet.data, packet.size, track_.bits, h, planes_);
        const int channels = good ? h.channels : track_.channels;
        const int bits = good && h.bits > 0 ? h.bits : track_.bits;
        const int frames = h.blockSize > 0 ? h.blockSize : track_.frameSamples;
        out.rate = good && h.rate > 0 ? h.rate : track_.rate;
        out.channels = channels;
        out.isFloat = bits > 16;
        const auto n = static_cast<size_t>(frames);
        if (out.isFloat) {
            float *to = out.addFloat(n);
            if (!good) return;
            const double unit = 1.0 / static_cast<double>(int64_t(1) << (bits - 1));
            for (int c = 0; c < channels; c++) {
                const int64_t *from = planes_.data() + static_cast<size_t>(c) * n;
                for (size_t i = 0; i < n; i++) to[i * static_cast<size_t>(channels) + static_cast<size_t>(c)] = static_cast<float>(static_cast<double>(from[i]) * unit);
            }
        } else {
            int16_t *to = out.addShort(n);
            if (!good) return;
            for (int c = 0; c < channels; c++) {
                const int64_t *from = planes_.data() + static_cast<size_t>(c) * n;
                for (size_t i = 0; i < n; i++) to[i * static_cast<size_t>(channels) + static_cast<size_t>(c)] = static_cast<int16_t>(static_cast<uint64_t>(from[i]) << (16 - bits));
            }
        }
    }

    void reset() override {}
    const char *name() const override { return "Tryptify flac"; }

private:
    const Track track_;
    std::vector<int64_t> planes_;
};

}  // namespace

uint16_t flacCrc16(uint16_t crc, const uint8_t *p, size_t size) {
    const uint16_t *t = tables().crc16;
    for (size_t i = 0; i < size; i++) crc = static_cast<uint16_t>((crc << 8) ^ t[(crc >> 8) ^ p[i]]);
    return crc;
}

bool readFlacHeader(const uint8_t *p, size_t size, FlacHeader &out) {
    if (size < 6 || p[0] != 0xFF || (p[1] & 0xFE) != 0xF8) return false;
    out = FlacHeader();
    out.variable = p[1] & 1;
    const int blockCode = p[2] >> 4, rateCode = p[2] & 15, channelCode = p[3] >> 4, bitsCode = (p[3] >> 1) & 7;
    if (blockCode == 0 || rateCode == 15 || channelCode > 10 || (p[3] & 1) || bitsCode == 3) return false;
    out.channels = channelCode < 8 ? channelCode + 1 : 2;
    out.assignment = channelCode;
    static const int depths[8] = {0, 8, 12, 0, 16, 20, 24, 32};
    out.bits = depths[bitsCode];
    size_t at = 4;
    // The number, coded as UTF-8 is, up to 36 bits.
    const uint8_t lead = p[at++];
    int more = 0;
    uint64_t number = lead;
    if (lead & 0x80) {
        if (!(lead & 0x40)) return false;
        while (more < 7 && (lead & (0x40 >> more))) more++;
        number = more < 7 ? lead & (0x3Fu >> more) : 0;
        if (more > 6) return false;
    }
    if (at + static_cast<size_t>(more) > size) return false;
    for (int i = 0; i < more; i++) {
        if ((p[at] & 0xC0) != 0x80) return false;
        number = (number << 6) | (p[at++] & 0x3Fu);
    }
    out.number = static_cast<int64_t>(number);
    if (blockCode == 1) out.blockSize = 192;
    else if (blockCode <= 5) out.blockSize = 576 << (blockCode - 2);
    else if (blockCode == 6) { if (at + 1 > size) return false; out.blockSize = p[at] + 1; at += 1; }
    else if (blockCode == 7) { if (at + 2 > size) return false; out.blockSize = static_cast<int>(be16(p + at)) + 1; at += 2; }
    else out.blockSize = 256 << (blockCode - 8);
    static const int rates[12] = {0, 88200, 176400, 192000, 8000, 16000, 22050, 24000, 32000, 44100, 48000, 96000};
    if (rateCode < 12) out.rate = rates[rateCode];
    else if (rateCode == 12) { if (at + 1 > size) return false; out.rate = p[at] * 1000; at += 1; }
    else { if (at + 2 > size) return false; out.rate = static_cast<int>(be16(p + at)) * (rateCode == 14 ? 10 : 1); at += 2; }
    if (at + 1 > size) return false;
    uint8_t crc = 0;
    for (size_t i = 0; i < at; i++) crc = tables().crc8[crc ^ p[i]];
    if (crc != p[at]) return false;
    out.size = static_cast<int>(at + 1);
    return true;
}

bool decodeFlacFrame(const uint8_t *p, size_t size, int streamBits, FlacHeader &h, std::vector<int64_t> &planes) {
    if (!readFlacHeader(p, size, h)) return false;
    const int bits = h.bits > 0 ? h.bits : streamBits;
    if (bits < 4 || bits > 32) return false;
    const auto n = static_cast<size_t>(h.blockSize);
    planes.resize(n * static_cast<size_t>(h.channels));
    Reader r(p + h.size, size - static_cast<size_t>(h.size));
    for (int c = 0; c < h.channels; c++) {
        const bool side = (h.assignment == 8 && c == 1) || (h.assignment == 9 && c == 0) || (h.assignment == 10 && c == 1);
        if (!subframe(r, bits + (side ? 1 : 0), h.blockSize, planes.data() + static_cast<size_t>(c) * n)) return false;
    }
    int64_t *a = planes.data(), *b = h.channels > 1 ? a + n : nullptr;
    if (h.assignment == 8) for (size_t i = 0; i < n; i++) b[i] = static_cast<int64_t>(static_cast<uint64_t>(a[i]) - static_cast<uint64_t>(b[i]));
    else if (h.assignment == 9) for (size_t i = 0; i < n; i++) a[i] = static_cast<int64_t>(static_cast<uint64_t>(a[i]) + static_cast<uint64_t>(b[i]));
    else if (h.assignment == 10) for (size_t i = 0; i < n; i++) {
        const auto side = static_cast<uint64_t>(b[i]), mid = (static_cast<uint64_t>(a[i]) << 1) | (side & 1);
        a[i] = static_cast<int64_t>(mid + side) >> 1;
        b[i] = static_cast<int64_t>(mid - side) >> 1;
    }
    return true;
}

std::unique_ptr<Decoder> makeFlacDecoder(const Track &track) { return std::make_unique<FlacDecoder>(track); }

}  // namespace trmedia
