// The window on the stream, and the codec headers more than one container holds.
#include "media.h"

#include <algorithm>
#include <cctype>

namespace trmedia {

// ---- Input

void Input::append(const uint8_t *data, size_t size) {
    // Move what is left to the front before growing, not on every drop.
    if (head_ > 0 && (head_ == buffer_.size() || head_ >= (1u << 20) || head_ > buffer_.size() / 2)) {
        buffer_.erase(buffer_.begin(), buffer_.begin() + static_cast<std::ptrdiff_t>(head_));
        head_ = 0;
    }
    buffer_.insert(buffer_.end(), data, data + size);
}

void Input::restart(int64_t pos) {
    buffer_.clear();
    head_ = 0;
    start_ = pos;
    ended_ = false;
}

void Input::drop(int64_t pos) {
    if (pos <= start_) return;
    const int64_t to = std::min(pos, end());
    head_ += static_cast<size_t>(to - start_);
    start_ = to;
}

const uint8_t *Input::need(int64_t pos, size_t size) {
    const int64_t last = pos + static_cast<int64_t>(size);
    if (pos >= start_ && last <= end()) return buffer_.data() + head_ + (pos - start_);
    if (length >= 0 && last > length) throw EndOfData{};
    if (ended_ && last > end() && pos >= start_) throw EndOfData{};
    throw NeedData{pos, static_cast<int64_t>(size)};
}

bool Input::exists(int64_t pos, size_t size) {
    try {
        need(pos, size);
        return true;
    } catch (const EndOfData &) {
        return false;
    }
}

size_t Input::peek(int64_t pos, size_t least, const uint8_t **data) {
    if (pos >= start_ && pos + static_cast<int64_t>(least) <= end()) {
        *data = buffer_.data() + head_ + (pos - start_);
        return static_cast<size_t>(end() - pos);
    }
    if (pos >= start_ && ended_) {
        *data = pos < end() ? buffer_.data() + head_ + (pos - start_) : nullptr;
        return pos < end() ? static_cast<size_t>(end() - pos) : 0;
    }
    if (length >= 0) {
        if (pos >= length) { *data = nullptr; return 0; }
        const auto left = static_cast<size_t>(std::min<int64_t>(static_cast<int64_t>(least), length - pos));
        if (pos >= start_ && pos + static_cast<int64_t>(left) <= end()) {
            *data = buffer_.data() + head_ + (pos - start_);
            return static_cast<size_t>(end() - pos);
        }
        throw NeedData{pos, static_cast<int64_t>(left)};
    }
    throw NeedData{pos, static_cast<int64_t>(least)};
}

// ---- codec headers

std::vector<uint8_t> vorbisConfig(const std::vector<std::vector<uint8_t>> &headers) {
    std::vector<uint8_t> out;
    for (const auto &h : headers) {
        const auto n = static_cast<uint32_t>(h.size());
        for (int s = 24; s >= 0; s -= 8) out.push_back(static_cast<uint8_t>(n >> s));
        out.insert(out.end(), h.begin(), h.end());
    }
    return out;
}

std::vector<std::vector<uint8_t>> vorbisHeaders(const std::vector<uint8_t> &config) {
    std::vector<std::vector<uint8_t>> out;
    size_t at = 0;
    while (at + 4 <= config.size()) {
        const size_t n = be32(config.data() + at);
        at += 4;
        if (n > config.size() - at) break;
        out.emplace_back(config.begin() + static_cast<std::ptrdiff_t>(at), config.begin() + static_cast<std::ptrdiff_t>(at + n));
        at += n;
    }
    return out;
}

void readVorbisComment(const uint8_t *p, size_t size, Tags &tags) {
    if (size < 8) return;
    size_t at = 4 + static_cast<size_t>(le32(p));
    if (at + 4 > size) return;
    const uint32_t count = le32(p + at);
    at += 4;
    for (uint32_t i = 0; i < count && at + 4 <= size; i++) {
        const size_t n = le32(p + at);
        at += 4;
        if (n > size - at) return;
        const std::string entry(reinterpret_cast<const char *>(p + at), n);
        at += n;
        const size_t eq = entry.find('=');
        if (eq == std::string::npos) continue;
        std::string key = entry.substr(0, eq);
        for (char &c : key) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        const std::string value = entry.substr(eq + 1);
        if (key == "title" && tags.title.empty()) tags.title = value;
        else if (key == "artist" && tags.artist.empty()) tags.artist = value;
        else if ((key == "organization" || key == "station") && tags.station.empty()) tags.station = value;
    }
}

static const int kAacRates[16] = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050,
                                  16000, 12000, 11025, 8000, 7350, 0, 0, 0};

bool readAudioSpecificConfig(const std::vector<uint8_t> &config, Track &track) {
    if (config.size() < 2) return false;
    Bits b(config.data(), config.size());
    auto objectType = [&b] {
        uint32_t t = b.get(5);
        return t == 31 ? 32 + b.get(6) : t;
    };
    auto sampleRate = [&b] {
        const uint32_t i = b.get(4);
        return i == 15 ? static_cast<int>(b.get(24)) : kAacRates[i];
    };
    uint32_t type = objectType();
    int rate = sampleRate();
    uint32_t channelConfig = b.get(4);
    uint32_t shown = type;
    if (type == 5 || type == 29) {
        // HE-AAC said outright: the rate that follows is what is heard.
        rate = sampleRate();
        type = objectType();
        if (type == 22) channelConfig = b.get(4);
    }
    if (rate <= 0 || b.over()) return false;
    static const int channels[16] = {0, 1, 2, 3, 4, 5, 6, 8, 0, 0, 0, 7, 8, 24, 8, 0};
    track.codec = Codec::Aac;
    track.rate = rate;
    if (channels[channelConfig] > 0) track.channels = channels[channelConfig];
    if (track.channels <= 0) track.channels = 2;
    if (shown == 29) track.channels = 2;  // Parametric stereo: one channel stored, two heard.
    track.config = config;
    track.frameSamples = shown == 5 || shown == 29 ? 2048 : shown == 23 || shown == 39 ? 512 : 1024;
    track.codecs = "mp4a.40." + std::to_string(shown);
    return true;
}

bool readStreamInfo(const uint8_t *p, size_t size, Track &track) {
    if (size < 34) return false;
    const uint32_t blockMin = be16(p), blockMax = be16(p + 2);
    const uint32_t packed = be32(p + 10);
    const int rate = static_cast<int>(packed >> 12);
    if (rate <= 0) return false;
    track.codec = Codec::Flac;
    track.rate = rate;
    track.channels = static_cast<int>((packed >> 9) & 7) + 1;
    track.bits = static_cast<int>((packed >> 4) & 31) + 1;
    track.timescale = rate;
    const int64_t total = (static_cast<int64_t>(packed & 15) << 32) | be32(p + 14);
    track.total = total > 0 ? total : -1;
    track.totalIsExact = false;
    track.frameSamples = blockMin == blockMax ? static_cast<int>(blockMin) : 0;
    track.config.assign(p, p + 34);
    track.codecs = "flac";
    return true;
}

bool readAlacConfig(const uint8_t *p, size_t size, Track &track) {
    // Bare, or behind 'frma' and 'alac' atoms, or behind a version and flags.
    while (size >= 12 && (is4(p + 4, "frma") || is4(p + 4, "alac"))) {
        const size_t skip = 12;
        p += skip;
        size -= skip;
    }
    if (size >= 28 && be32(p) == 0) { p += 4; size -= 4; }
    if (size < 24) return false;
    const int bits = p[5], channels = p[9], rate = static_cast<int>(be32(p + 20));
    if (rate <= 0 || channels <= 0 || channels > 8 || bits < 16 || bits > 32) return false;
    track.codec = Codec::Alac;
    track.bits = bits;
    track.channels = channels;
    track.rate = rate;
    track.frameSamples = static_cast<int>(be32(p));
    track.config.assign(p, p + 24);
    track.codecs = "alac";
    return true;
}

bool readOpusHead(const uint8_t *p, size_t size, Track &track, int &preSkip) {
    if (size < 19 || std::memcmp(p, "OpusHead", 8) != 0) return false;
    track.codec = Codec::Opus;
    track.channels = p[9];
    preSkip = static_cast<int>(le16(p + 10));
    track.rate = 48000;
    track.config.assign(p, p + size);
    track.codecs = "opus";
    return track.channels > 0;
}

int opusSamples(const uint8_t *p, size_t size) {
    if (size < 1) return 0;
    const int config = p[0] >> 3;
    int frame;
    if (config < 12) {
        static const int silk[4] = {480, 960, 1920, 2880};
        frame = silk[config & 3];
    } else if (config < 16) {
        frame = (config & 1) ? 960 : 480;
    } else {
        static const int celt[4] = {120, 240, 480, 960};
        frame = celt[config & 3];
    }
    int count;
    switch (p[0] & 3) {
        case 0: count = 1; break;
        case 1: case 2: count = 2; break;
        default: count = size >= 2 ? p[1] & 63 : 0;
    }
    const int samples = frame * count;
    return samples <= 5760 ? samples : 0;
}

int prerollSamples(Codec codec) {
    switch (codec) {
        case Codec::Mp3: return 1152 * 9;    // the bit reservoir reaches back 511 bytes
        case Codec::Aac: return 2048 * 2;    // the overlap, and SBR's filters
        case Codec::Opus: return 3840;       // RFC 7845 asks for 80 ms
        case Codec::Vorbis: return 8192;
        case Codec::Ac3: case Codec::Eac3: return 1536 * 2;
        default: return 0;
    }
}

std::vector<int> vorbisOrder(int channels) {
    // Where each of Android's channels is in Vorbis's and Opus's order.
    switch (channels) {
        case 3: return {0, 2, 1};
        case 5: return {0, 2, 1, 3, 4};
        case 6: return {0, 2, 1, 5, 3, 4};
        case 7: return {0, 2, 1, 6, 5, 3, 4};
        case 8: return {0, 2, 1, 7, 5, 6, 3, 4};
        default: return {};
    }
}

}  // namespace trmedia
