// One song being read: bytes in, sound out, and what is wanted next.
//
// Two threads use it, under one lock: the loader, which asks plan() what to do
// and feeds, and the player's, which reads. Neither is the audio thread.
#pragma once

#include <mutex>

#include "media.h"

namespace trmedia {

class Session {
public:
    enum Result { Starved = 0, End = -1, FormatChanged = -2, NewTags = -3, Encoded = -4, Failed = -5 };
    enum Plan : int64_t { Wait = -1, Read = -2 };
    /** bufferedUs(): all of it (Long.MIN_VALUE, Media3's C.TIME_END_OF_SOURCE), or not known. */
    static constexpr int64_t kWhole = INT64_MIN, kUnknown = INT64_MIN + 1;

    explicit Session(const DemuxOptions &options) : options_(options) {}

    // ---- the loader's side
    void source(int64_t length, bool seekable);
    void feed(const uint8_t *data, size_t size);
    void endOfInput();
    /** Read on, Wait, or a position (0 or more) to open the source at again. */
    int64_t plan(int64_t targetBytes, int64_t maxUs);
    /** Every [interval] bytes of sound the stream holds a note of its own (icy-metaint). */
    void icy(int interval) { std::lock_guard<std::mutex> l(lock_); icyInterval_ = icyLeft_ = interval; }
    /**
     * Segments (DASH, HLS): the bytes that come next start one. Its first sound
     * is at [baseUs], or, [absolute], where its own times plus [baseUs] say.
     * What is heard starts at [targetUs].
     */
    void segments(int64_t targetUs, int64_t baseUs, bool absolute);
    /** The stream broke and begins again from the server's now: radio after a dropped line. */
    void rejoin();
    /** Undecoded bytes held. */
    int64_t held();

    // ---- the player's side
    /** Until the format is known: End when it is, Starved, or Failed. */
    int prepare();
    /** Whole frames into [out], or a Result. */
    int read(uint8_t *out, size_t size);
    /** The place asked for, moved to a frame; the next read() starts there. */
    int64_t seek(int64_t us);
    /** Whether the place now wanted is one the source must be opened again for. */
    bool jumps();
    void wantEncoded(bool on) { std::lock_guard<std::mutex> l(lock_); tap_ = on; }

    // ---- told, after a Result or once prepared
    struct Format {
        Track track;
        int rate = 0, channels = 0;
        bool isFloat = false, seekable = false;
        int64_t durationUs = -1;
        std::string decoder;
    };
    Format format() { std::lock_guard<std::mutex> l(lock_); return format_; }
    std::string error() { std::lock_guard<std::mutex> l(lock_); return error_; }
    bool unsupported() { std::lock_guard<std::mutex> l(lock_); return unsupported_; }
    Tags takeTags() { std::lock_guard<std::mutex> l(lock_); Tags t = tags_; tags_ = Tags(); return t; }
    /** The oldest undecoded unit not told yet (after Encoded). */
    std::vector<uint8_t> takeEncoded(int64_t &timeUs) {
        std::lock_guard<std::mutex> l(lock_);
        if (encoded_.empty()) return {};
        Unit unit = std::move(encoded_.front());
        encoded_.erase(encoded_.begin());
        timeUs = unit.timeUs;
        return std::move(unit.bytes);
    }
    int64_t bufferedUs();

    // ---- for MediaExtractor: the tracks and the packets as they are
    /** 1 once tracks() can say, whether or not anything here decodes them; else a Result. */
    int probe();
    std::vector<Track> tracks();
    /** 1 with a packet in [out], or Starved, End, Failed. */
    int nextPacket(std::vector<uint8_t> &out, int64_t &timeUs);

private:
    struct Note { int64_t at; std::string text; };
    struct Unit { int64_t timeUs; std::vector<uint8_t> bytes; };

    int open();
    int fill();
    void decoded();
    void setFormat();
    void fail(const Bad &bad) { error_ = bad.message; unsupported_ = bad.unsupported; failed_ = true; }
    void strip(const uint8_t *data, size_t size);
    void readNote(const std::string &note);
    int64_t outTotal() const;
    bool elsewhere() const;

    std::mutex lock_;
    const DemuxOptions options_;
    Input in_;
    std::unique_ptr<Demuxer> demuxer_;
    std::unique_ptr<Decoder> decoder_;
    int version_ = 0;
    bool opened_ = false, failed_ = false, ended_ = false, unsupported_ = false;
    std::string error_;

    bool wanting_ = false;
    NeedData want_{0, 0};

    // The next frame decoded is number position_ of what is heard, once anchored_.
    int64_t position_ = 0, target_ = 0;
    int64_t targetUs_ = -1;  // asked before the rate was known
    bool anchored_ = false, haveFirst_ = false;
    int64_t firstTime_ = 0;  // of the packet the next sound is the start of
    Pcm pcm_;
    size_t taken_ = 0;
    int pendingTrim_ = 0;
    bool formatPending_ = false, formatKnown_ = false;
    Format format_;

    bool segmented_ = false, segmentAbsolute_ = false;
    int64_t segmentBaseUs_ = 0;

    bool tap_ = false;
    std::vector<Unit> encoded_;
    Packet packet_;

    Tags tags_;
    bool tagsPending_ = false;
    int icyInterval_ = 0, icyLeft_ = 0, icyNoteLeft_ = 0;
    std::string icyNote_;
    std::vector<Note> notes_;
};

}  // namespace trmedia
