// FLAC's frames: their headers and checksums, for the reader and the decoder.
#pragma once

#include "media.h"

namespace trmedia {

struct FlacHeader {
    int size = 0;         // the header's own bytes, its CRC-8 included
    int blockSize = 0;
    int rate = 0;         // 0: STREAMINFO's
    int channels = 0;
    int assignment = 0;   // 8 left/side, 9 side/right, 10 mid/side
    int bits = 0;         // 0: STREAMINFO's
    bool variable = false;
    int64_t number = 0;   // the first sample's (variable), or the frame's
};

/** Up to 16 bytes at p. False when it is no frame header (its CRC-8 is checked). */
bool readFlacHeader(const uint8_t *p, size_t size, FlacHeader &out);

/** CRC-16 of FLAC carried on over more bytes; over a whole frame, its own CRC with it, it is 0. */
uint16_t flacCrc16(uint16_t crc, const uint8_t *p, size_t size);

/**
 * The first [size] bytes of a frame at p decoded into planes of [header.blockSize]
 * samples each, [maxChannels] of them at most. False when it is broken.
 */
bool decodeFlacFrame(const uint8_t *p, size_t size, int streamBits, FlacHeader &header, std::vector<int64_t> &planes);

}  // namespace trmedia
