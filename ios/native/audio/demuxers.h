// Every reader of a container, for sniff().
#pragma once

#include "media.h"

namespace trmedia {

/** [start] is where the first frame may be (after an ID3 tag). */
std::unique_ptr<Demuxer> makeFramesDemuxer(Input &in, Codec codec, int64_t start, const DemuxOptions &options);
std::unique_ptr<Demuxer> makeFlacDemuxer(Input &in, int64_t start, const DemuxOptions &options);
std::unique_ptr<Demuxer> makeWavDemuxer(Input &in, int64_t start, const DemuxOptions &options);
std::unique_ptr<Demuxer> makeMp4Demuxer(Input &in, const DemuxOptions &options);
std::unique_ptr<Demuxer> makeOggDemuxer(Input &in, const DemuxOptions &options);
std::unique_ptr<Demuxer> makeMatroskaDemuxer(Input &in, const DemuxOptions &options);
std::unique_ptr<Demuxer> makeTsDemuxer(Input &in, const DemuxOptions &options);

}  // namespace trmedia
