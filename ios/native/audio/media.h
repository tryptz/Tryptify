// What the iPhone's own reader of songs is made of: bytes that arrive in
// pieces (Input), what finds the sound in them (Demuxer) and what decodes it
// (Decoder). Session (session.h) ties the three together.
//
// Nothing here blocks or opens a file. Whoever has the bytes (Kotlin, over a
// DataSource) appends them; a demuxer that lacks some throws NeedData, and the
// step is simply run again once they are there. So a step changes its own
// state only after its last need().
#pragma once

#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

namespace trmedia {

/** Thrown by Input: [size] bytes at [pos] are wanted and not here. */
struct NeedData {
    int64_t pos;
    int64_t size;
};

/** Thrown by Input: the stream ends before what was asked for. */
struct EndOfData {};

/** The file cannot be played. unsupported: it is sound, and nothing here decodes it. */
struct Bad {
    std::string message;
    bool unsupported = false;
};

/** A window on the stream: the bytes from begin() to end(), moving forward. */
class Input {
public:
    /** The stream's length, or -1. */
    int64_t length = -1;
    /** Whether a jump is possible at all. */
    bool seekable = false;

    int64_t begin() const { return start_; }
    int64_t end() const { return start_ + static_cast<int64_t>(buffer_.size() - head_); }
    bool ended() const { return ended_; }

    void append(const uint8_t *data, size_t size);
    /** Nothing comes after end(). */
    void setEnded() { ended_ = true; }
    /** Forgets the window; the next append lands at [pos]. */
    void restart(int64_t pos);
    /** Lets go of what is before [pos]. */
    void drop(int64_t pos);

    /** The [size] bytes at [pos], good until the next append. Throws NeedData or EndOfData. */
    const uint8_t *need(int64_t pos, size_t size);
    /** Whether [size] bytes exist at [pos]: false past the end. Throws NeedData when not known yet. */
    bool exists(int64_t pos, size_t size);
    /** As much as is here from [pos] on; at least [least], or NeedData. Fewer only at the end. */
    size_t peek(int64_t pos, size_t least, const uint8_t **data);
    /** Whether the stream is known to end at or before [pos]. */
    bool endsAt(int64_t pos) const {
        return (length >= 0 && pos >= length) || (ended_ && pos >= end());
    }

private:
    std::vector<uint8_t> buffer_;
    size_t head_ = 0;
    int64_t start_ = 0;
    bool ended_ = false;
};

enum class Codec { None, Pcm, Flac, Mp3, Aac, Alac, Vorbis, Opus, Ac3, Eac3 };

/** Raw samples: how one is laid out. */
struct PcmLayout {
    enum Kind { Integer, Float, ALaw, MuLaw } kind = Integer;
    int bytes = 2;          // a sample's size in the file
    bool bigEndian = false;
    bool isUnsigned = false; // 8-bit WAV
    bool operator==(const PcmLayout &o) const {
        return kind == o.kind && bytes == o.bytes && bigEndian == o.bigEndian && isUnsigned == o.isUnsigned;
    }
};

struct Track {
    Codec codec = Codec::None;
    int rate = 0;
    int channels = 0;
    /** The source's own depth, for lossless and PCM; 0 when it has none. */
    int bits = 0;
    PcmLayout pcm;
    /** AudioSpecificConfig, ALACSpecificConfig, STREAMINFO, OpusHead, or Vorbis's three headers (see vorbisConfig). */
    std::vector<uint8_t> config;
    /** Times of packets are in 1/timescale seconds, 0 being the first sound heard. */
    int64_t timescale = 0;
    /** How much is heard, in timescale units; -1 not known. The rest is the encoder's padding. */
    int64_t total = -1;
    /** Whether [total] cuts the end off, or only says about how long it is. */
    bool totalIsExact = false;
    /** Samples a packet gives when all give the same, else 0. */
    int frameSamples = 0;
    int bitrate = 0;
    /** An Atmos (JOC) E-AC-3 stream. */
    bool joc = false;
    /** RFC 6381. */
    std::string codecs;
    /** WAVEFORMATEXTENSIBLE's speakers, 0 when not said. */
    uint32_t channelMask = 0;

    bool sameDecoder(const Track &o) const {
        return codec == o.codec && rate == o.rate && channels == o.channels && bits == o.bits && pcm == o.pcm &&
               config == o.config;
    }
};

struct Packet {
    const uint8_t *data = nullptr;
    size_t size = 0;
    /** In the track's timescale; negative for what the encoder put in front. */
    int64_t time = 0;
    /** In the track's timescale, 0 when not known. */
    int64_t duration = 0;
    /** Samples to drop off its end (Matroska's DiscardPadding). */
    int trimEnd = 0;
    /** The time is one to believe over the running count (after a seek or a break). */
    bool anchor = false;
};

struct Tags {
    std::string title, artist, station;
    bool any() const { return !title.empty() || !artist.empty() || !station.empty(); }
};

class Demuxer {
public:
    virtual ~Demuxer() = default;
    /** Reads as far as track(). Throws NeedData until it has. */
    virtual void open() = 0;
    /** The next packet; false at the end. A new track() is told by trackChanged(). */
    virtual bool next(Packet &out) = 0;
    /** The next packet is one at or before [time], early enough for the decoder to be right at it. */
    virtual void seek(int64_t time) = 0;
    /** Bytes before this are not needed again without a seek. */
    virtual int64_t keepFrom() const = 0;
    /** About what time the byte at [pos] is played, in the timescale; -1 not known. */
    virtual int64_t timeAt(int64_t pos) const = 0;
    virtual bool canSeek() const = 0;
    /** The stream goes on at [pos] with a new segment of the same kind (DASH, HLS). */
    virtual void segment(int64_t pos) { (void) pos; }

    const Track &track() const { return track_; }
    /** Every audio track in the file, for MediaExtractor. */
    virtual std::vector<Track> tracks() const { return {track_}; }

    int trackVersion = 0;
    /** Names found on the way; whoever reads them clears them. */
    Tags tags;

protected:
    Track track_;
    Input *in_ = nullptr;
};

/** What a demuxer may assume of where its bytes come from. */
struct DemuxOptions {
    /** A file on the phone: hopping about in it is cheap. */
    bool local = false;
    /** Segments of a DASH or HLS stream, one after another: no index, no length. */
    bool segmented = false;
};

/** Looks at the first bytes and picks the reader. Throws NeedData, or Bad when it is no sound known here. */
std::unique_ptr<Demuxer> sniff(Input &in, const DemuxOptions &options);

/** Decoded sound: interleaved, 16-bit or float, in Android's channel order. */
struct Pcm {
    bool isFloat = false;
    int rate = 0;
    int channels = 0;
    std::vector<uint8_t> bytes;
    size_t frameBytes() const { return static_cast<size_t>(channels) * (isFloat ? 4 : 2); }
    size_t frames() const { return channels > 0 ? bytes.size() / frameBytes() : 0; }
    void clear() { bytes.clear(); }
    float *addFloat(size_t frames) {
        const size_t at = bytes.size();
        bytes.resize(at + frames * static_cast<size_t>(channels) * 4);
        return reinterpret_cast<float *>(bytes.data() + at);
    }
    int16_t *addShort(size_t frames) {
        const size_t at = bytes.size();
        bytes.resize(at + frames * static_cast<size_t>(channels) * 2);
        return reinterpret_cast<int16_t *>(bytes.data() + at);
    }
};

class Decoder {
public:
    virtual ~Decoder() = default;
    /**
     * Decodes one packet onto the end of [out], and says there what it is (rate,
     * channels, isFloat). A packet that cannot be made out gives silence of its
     * length, so the clock stays right. Throws Bad when nothing more can come.
     */
    virtual void decode(const Packet &packet, Pcm &out) = 0;
    /** What it still holds, at the end of the song. */
    virtual void finish(Pcm &out) { (void) out; }
    /** Whether a packet's sound may come out with the next one: then the first sound out is the first packet's in. */
    virtual bool holds() const { return false; }
    /** Forgets what came before: the next packet is from elsewhere. */
    virtual void reset() = 0;
    virtual const char *name() const = 0;
};

/** Throws Bad (unsupported) when nothing here decodes [track]. */
std::unique_ptr<Decoder> makeDecoder(const Track &track);

std::unique_ptr<Decoder> makeFlacDecoder(const Track &track);
std::unique_ptr<Decoder> makeMp3Decoder(const Track &track);
std::unique_ptr<Decoder> makeVorbisDecoder(const Track &track);
std::unique_ptr<Decoder> makePcmDecoder(const Track &track);
/** AAC, ALAC, Opus, AC-3 and E-AC-3 through AudioToolbox; null off Apple's systems. */
std::unique_ptr<Decoder> makeAppleDecoder(const Track &track);

/** How much sound before the asked place a decoder must hear first, in samples. */
int prerollSamples(Codec codec);

/** The interleaving that turns a codec's channel order into Android's; empty when they are the same. */
std::vector<int> vorbisOrder(int channels);

// ---- reading numbers

inline uint32_t be16(const uint8_t *p) { return (uint32_t(p[0]) << 8) | p[1]; }
inline uint32_t be24(const uint8_t *p) { return (uint32_t(p[0]) << 16) | (uint32_t(p[1]) << 8) | p[2]; }
inline uint32_t be32(const uint8_t *p) { return (uint32_t(p[0]) << 24) | be24(p + 1); }
inline uint64_t be64(const uint8_t *p) { return (uint64_t(be32(p)) << 32) | be32(p + 4); }
inline uint32_t le16(const uint8_t *p) { return uint32_t(p[0]) | (uint32_t(p[1]) << 8); }
inline uint32_t le24(const uint8_t *p) { return le16(p) | (uint32_t(p[2]) << 16); }
inline uint32_t le32(const uint8_t *p) { return le16(p) | (le16(p + 2) << 16); }
inline uint64_t le64(const uint8_t *p) { return uint64_t(le32(p)) | (uint64_t(le32(p + 4)) << 32); }
inline bool is4(const uint8_t *p, const char *type) { return std::memcmp(p, type, 4) == 0; }

/** a*b/c without overflow for times and byte positions. */
inline int64_t scale(int64_t a, int64_t b, int64_t c) {
    if (c == 0) return 0;
    return static_cast<int64_t>(static_cast<__int128>(a) * b / c);
}
/** The same, to the nearest (halves up); right for negative a too. */
inline int64_t scaleRound(int64_t a, int64_t b, int64_t c) {
    if (c == 0) return 0;
    const __int128 n = static_cast<__int128>(a) * b;
    const __int128 h = c / 2;
    return static_cast<int64_t>(n >= 0 ? (n + h) / c : -((-n + h) / c));
}

/** Bits, first the highest. Past the end it gives zeros and says so. */
class Bits {
public:
    Bits(const uint8_t *data, size_t size) : p_(data), bits_(size * 8) {}
    uint32_t get(int n) {
        uint32_t v = 0;
        for (int i = 0; i < n; i++) v = (v << 1) | one();
        return v;
    }
    uint32_t one() {
        if (at_ >= bits_) { over_ = true; return 0; }
        const uint32_t b = (p_[at_ >> 3] >> (7 - (at_ & 7))) & 1u;
        at_++;
        return b;
    }
    void skip(size_t n) { at_ += n; if (at_ > bits_) { at_ = bits_; over_ = true; } }
    size_t position() const { return at_; }
    size_t left() const { return bits_ - at_; }
    bool over() const { return over_; }

private:
    const uint8_t *p_;
    size_t bits_;
    size_t at_ = 0;
    bool over_ = false;
};

/** Vorbis's identification, comment and setup headers in one block: each a 32-bit length and its bytes. */
std::vector<uint8_t> vorbisConfig(const std::vector<std::vector<uint8_t>> &headers);
std::vector<std::vector<uint8_t>> vorbisHeaders(const std::vector<uint8_t> &config);

/** Title and artist from a Vorbis comment block (without the packet's own header). */
void readVorbisComment(const uint8_t *p, size_t size, Tags &tags);

/** Turns an AudioSpecificConfig into rate, channels and codecs. False when it is not one. */
bool readAudioSpecificConfig(const std::vector<uint8_t> &config, Track &track);

/** STREAMINFO (34 bytes) into rate, channels, bits, total and codecs. */
bool readStreamInfo(const uint8_t *p, size_t size, Track &track);

/** The ALACSpecificConfig (24 bytes) in what a container gave: bare, or behind atom headers. */
bool readAlacConfig(const uint8_t *p, size_t size, Track &track);

/** OpusHead (or dOps, already turned into one). [preSkip] in 48 kHz samples. */
bool readOpusHead(const uint8_t *p, size_t size, Track &track, int &preSkip);

/** An Opus packet's length in 48 kHz samples, 0 when it is none. */
int opusSamples(const uint8_t *p, size_t size);

}  // namespace trmedia
