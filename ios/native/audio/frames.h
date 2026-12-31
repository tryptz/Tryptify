// The frames of codecs that carry their own headers: MPEG audio, ADTS, AC-3
// and E-AC-3. Used for raw files, radio, and what an MPEG-TS holds.
#pragma once

#include "media.h"

namespace trmedia {

struct FrameHeader {
    Codec codec = Codec::None;
    int size = 0;         // bytes, header and all
    int headerSize = 0;   // ADTS: what comes before the sound itself
    int samples = 0;
    int rate = 0;
    int channels = 0;
    int bitrate = 0;
    int layer = 0;        // MPEG audio
    bool mpeg1 = false;   // MPEG audio
    bool dependent = false;  // E-AC-3: goes with the frame before it
    bool joc = false;     // E-AC-3 with Atmos objects
    uint8_t aacProfile = 0, aacRateIndex = 0, aacChannelConfig = 0;
};

/** Bytes worth having for a header. */
constexpr size_t kMpegHeader = 8, kAdtsHeader = 8, kAc3Header = 64;

bool readMpegHeader(const uint8_t *p, size_t size, FrameHeader &out);
bool readAdtsHeader(const uint8_t *p, size_t size, FrameHeader &out);
bool readAc3Header(const uint8_t *p, size_t size, FrameHeader &out);

/** The header of [codec] (Aac meaning ADTS) at p. */
bool readFrameHeader(Codec codec, const uint8_t *p, size_t size, FrameHeader &out);
size_t frameHeaderSize(Codec codec);

/** Whether two frames can be of one stream. */
bool sameStream(const FrameHeader &a, const FrameHeader &b);

/** Fills a track from a stream's first frame. */
void trackFromHeader(const FrameHeader &h, Track &track);

}  // namespace trmedia
