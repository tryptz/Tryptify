// Which reader a stream needs, from its first bytes alone.
#include <algorithm>

#include "demuxers.h"
#include "frames.h"

namespace trmedia {

namespace {

/** Whether [count] frames of [codec] follow each other from p; the end of what is there is no objection. */
bool follows(Codec codec, const uint8_t *p, size_t size, int count) {
    FrameHeader first, h;
    size_t at = 0;
    for (int i = 0; i < count; i++) {
        if (at + 8 > size) return i >= 2;
        if (!readFrameHeader(codec, p + at, size - at, h)) return false;
        if (i == 0) first = h;
        else if (h.rate != first.rate || h.layer != first.layer) return false;
        at += static_cast<size_t>(h.size);
    }
    return true;
}

}  // namespace

std::unique_ptr<Demuxer> sniff(Input &in, const DemuxOptions &options) {
    const uint8_t *p = nullptr;
    size_t n = in.peek(0, 16, &p);
    if (n < 4) throw Bad{"an empty file"};
    int64_t at = 0;
    // MP3, and at times FLAC, ADTS and AIFF, begin with a tag.
    while (n >= 10 && std::memcmp(p, "ID3", 3) == 0) {
        at += 10 + ((p[6] & 127) << 21 | (p[7] & 127) << 14 | (p[8] & 127) << 7 | (p[9] & 127)) + ((p[5] & 16) ? 10 : 0);
        n = in.peek(at, 16, &p);
    }
    if (n >= 4 && is4(p, "fLaC")) return makeFlacDemuxer(in, at, options);
    if (n >= 12) {
        if (((is4(p, "RIFF") || is4(p, "RF64") || is4(p, "BW64")) && is4(p + 8, "WAVE")) ||
            (is4(p, "FORM") && (is4(p + 8, "AIFF") || is4(p + 8, "AIFC")))) return makeWavDemuxer(in, at, options);
    }
    if (at == 0 && n >= 8) {
        if (is4(p, "OggS")) return makeOggDemuxer(in, options);
        if (be32(p) == 0x1A45DFA3) return makeMatroskaDemuxer(in, options);
        for (const char *box : {"ftyp", "styp", "moov", "moof", "sidx", "mdat", "wide", "free", "skip", "pnot", "emsg", "prft"}) {
            if (is4(p + 4, box)) return makeMp4Demuxer(in, options);
        }
        if (is4(p, "MAC ")) throw Bad{"no decoder for Monkey's Audio", true};
        if (is4(p, "wvpk")) throw Bad{"no decoder for WavPack", true};
        if (is4(p, "TTA1") || is4(p, "TTA2")) throw Bad{"no decoder for True Audio", true};
        if (is4(p, "DSD ") || is4(p, "FRM8")) throw Bad{"no decoder for DSD", true};
        if (is4(p, "MPCK") || std::memcmp(p, "MP+", 3) == 0) throw Bad{"no decoder for Musepack", true};
        if (be32(p) == 0x3026B275) throw Bad{"no decoder for Windows Media", true};
        if (be32(p) == 0x7FFE8001) throw Bad{"no decoder for DTS", true};
        if (is4(p, "#EXT") || is4(p, "<?xm") || is4(p, "<MPD")) throw Bad{"a playlist where a song was expected"};
        if (is4(p, "<!DO") || is4(p, "<htm") || is4(p, "<HTM") || is4(p, "{\"er")) throw Bad{"a web page where a song was expected"};
    }
    // The rest have no name of their own, only frames; a radio's first bytes are the middle of one.
    n = in.peek(at, 32768, &p);
    if (n >= 188 * 3 && p[0] == 0x47 && p[188] == 0x47 && p[376] == 0x47) return makeTsDemuxer(in, options);
    if (n >= 192 * 3 && p[4] == 0x47 && p[196] == 0x47 && p[388] == 0x47) return makeTsDemuxer(in, options);
    for (size_t i = 0; i + 8 <= n; i++) {
        if (p[i] == 0xFF) {
            if (follows(Codec::Aac, p + i, n - i, 4)) return makeFramesDemuxer(in, Codec::Aac, at + static_cast<int64_t>(i), options);
            if (follows(Codec::Mp3, p + i, n - i, 4)) return makeFramesDemuxer(in, Codec::Mp3, at + static_cast<int64_t>(i), options);
        } else if (p[i] == 0x0B && p[i + 1] == 0x77 && follows(Codec::Ac3, p + i, n - i, 4)) {
            FrameHeader h;
            readAc3Header(p + i, n - i, h);
            return makeFramesDemuxer(in, h.codec, at + static_cast<int64_t>(i), options);
        }
    }
    // A file of a frame or two: only where it starts.
    if (n >= 8) {
        for (const Codec c : {Codec::Aac, Codec::Mp3, Codec::Ac3}) {
            FrameHeader h;
            if (readFrameHeader(c, p, n, h)) return makeFramesDemuxer(in, h.codec, at, options);
        }
    }
    throw Bad{"a file of a kind that is not known here"};
}

}  // namespace trmedia
