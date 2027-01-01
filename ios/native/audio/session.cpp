#include "session.h"

#include <algorithm>

namespace trmedia {

namespace {
/** Reading on through this much costs less than opening the source again. */
constexpr int64_t kNearLocal = 256 << 10, kNearRemote = 512 << 10;
/** fill(): there is no more sound. */
constexpr int kDone = 2;
}  // namespace

// ---- the loader's side

void Session::source(int64_t length, bool seekable) {
    std::lock_guard<std::mutex> l(lock_);
    in_.length = length;
    in_.seekable = seekable;
}

void Session::feed(const uint8_t *data, size_t size) {
    std::lock_guard<std::mutex> l(lock_);
    if (icyInterval_ > 0) strip(data, size);
    else in_.append(data, size);
    if (demuxer_) in_.drop(demuxer_->keepFrom());
}

void Session::strip(const uint8_t *data, size_t size) {
    size_t at = 0;
    while (at < size) {
        if (icyNoteLeft_ > 0) {
            const size_t n = std::min<size_t>(static_cast<size_t>(icyNoteLeft_), size - at);
            icyNote_.append(reinterpret_cast<const char *>(data + at), n);
            at += n;
            icyNoteLeft_ -= static_cast<int>(n);
            if (icyNoteLeft_ == 0) { notes_.push_back({in_.end(), std::move(icyNote_)}); icyNote_.clear(); icyLeft_ = icyInterval_; }
        } else if (icyLeft_ == 0) {
            icyNoteLeft_ = data[at++] * 16;
            if (icyNoteLeft_ == 0) icyLeft_ = icyInterval_;
        } else {
            const size_t n = std::min<size_t>(static_cast<size_t>(icyLeft_), size - at);
            in_.append(data + at, n);
            at += n;
            icyLeft_ -= static_cast<int>(n);
        }
    }
}

void Session::readNote(const std::string &note) {
    // StreamTitle='Artist - Title';StreamUrl='...'; with quotes inside left as they are.
    const size_t key = note.find("StreamTitle='");
    if (key == std::string::npos) return;
    const size_t from = key + 13;
    size_t to = note.find("';", from);
    if (to == std::string::npos) to = note.find('\0', from);
    if (to == std::string::npos) to = note.size();
    tags_ = Tags();
    tags_.title = note.substr(from, to - from);
    tagsPending_ = true;
}

void Session::endOfInput() {
    std::lock_guard<std::mutex> l(lock_);
    in_.setEnded();
}

/** The bytes wanted are behind, or too far ahead to read on to. */
bool Session::elsewhere() const {
    return wanting_ && in_.seekable && (want_.pos < in_.begin() || want_.pos > in_.end() + (options_.local ? kNearLocal : kNearRemote));
}

bool Session::jumps() {
    std::lock_guard<std::mutex> l(lock_);
    return elsewhere();
}

int64_t Session::plan(int64_t targetBytes, int64_t maxUs) {
    std::lock_guard<std::mutex> l(lock_);
    if (failed_) return Wait;
    if (wanting_) {
        if (want_.pos >= in_.begin() && want_.pos + want_.size <= in_.end()) {
            wanting_ = false;
        } else {
            if (want_.pos < in_.begin() && !in_.seekable) { fail(Bad{"the stream cannot be gone back in"}); return Wait; }
            if (elsewhere()) {
                in_.restart(want_.pos);
                return want_.pos;
            }
            if (in_.ended() || in_.endsAt(in_.end())) return Wait;
            return Read;
        }
    }
    if (in_.ended() || in_.endsAt(in_.end())) return Wait;
    const int64_t from = demuxer_ ? std::max(demuxer_->keepFrom(), in_.begin()) : in_.begin();
    if (in_.end() - from >= targetBytes) return Wait;
    if (opened_ && maxUs > 0 && formatKnown_) {
        const int64_t scaleOf = std::max<int64_t>(1, demuxer_->track().timescale);
        const int64_t end = demuxer_->timeAt(in_.end()), now = demuxer_->timeAt(from);
        if (end >= 0 && now >= 0 && scale(end - now, 1000000, scaleOf) >= maxUs) return Wait;
    }
    return Read;
}

void Session::segments(int64_t targetUs, int64_t baseUs, bool absolute) {
    std::lock_guard<std::mutex> l(lock_);
    segmented_ = true;
    segmentBaseUs_ = baseUs;
    segmentAbsolute_ = absolute;
    in_.restart(0);
    in_.length = -1;
    in_.seekable = false;
    wanting_ = false;
    if (opened_) demuxer_->segment(0);
    else demuxer_.reset();
    if (decoder_) decoder_->reset();
    pcm_.clear();
    taken_ = 0;
    anchored_ = haveFirst_ = false;
    ended_ = false;
    encoded_.clear();
    pendingTrim_ = 0;
    if (format_.rate > 0) target_ = scaleRound(std::max<int64_t>(0, targetUs), format_.rate, 1000000);
    else targetUs_ = targetUs;
}

void Session::rejoin() {
    std::lock_guard<std::mutex> l(lock_);
    // The clock runs on; everything else is new.
    in_.restart(0);
    in_.length = -1;
    wanting_ = false;
    demuxer_.reset();
    decoder_.reset();
    opened_ = false;
    encoded_.clear();
    icyNoteLeft_ = 0;
    icyNote_.clear();
    icyLeft_ = icyInterval_;
    notes_.clear();
}

int64_t Session::held() {
    std::lock_guard<std::mutex> l(lock_);
    return in_.end() - in_.begin();
}

// ---- the player's side

int Session::open() {
    if (opened_) return End;
    if (failed_) return Failed;
    wanting_ = false;
    try {
        if (!demuxer_) demuxer_ = sniff(in_, options_);
        demuxer_->open();
        decoder_ = makeDecoder(demuxer_->track());
        version_ = demuxer_->trackVersion;
        opened_ = true;
        if (demuxer_->tags.any()) { tags_ = demuxer_->tags; demuxer_->tags = Tags(); tagsPending_ = true; }
        return End;
    } catch (const NeedData &n) {
        want_ = n;
        wanting_ = true;
        return Starved;
    } catch (const EndOfData &) {
        fail(Bad{"the file ends before its sound"});
    } catch (const Bad &b) {
        fail(b);
    } catch (const std::exception &e) {
        fail(Bad{std::string("the file could not be read: ") + e.what()});
    }
    return Failed;
}

int64_t Session::outTotal() const {
    const Track &t = demuxer_->track();
    if (segmented_ || t.total < 0 || !t.totalIsExact || t.timescale <= 0) return INT64_MAX;
    return scaleRound(t.total, format_.rate, t.timescale);
}

void Session::setFormat() {
    format_.track = demuxer_->track();
    format_.rate = pcm_.rate;
    format_.channels = pcm_.channels;
    format_.isFloat = pcm_.isFloat;
    format_.seekable = demuxer_->canSeek();
    const Track &t = format_.track;
    format_.durationUs = t.total >= 0 && t.timescale > 0 ? scaleRound(t.total, 1000000, t.timescale) : -1;
    format_.decoder = decoder_->name();
}

/** Places what the decoder just gave in time, and takes off what is not to be heard. */
void Session::decoded() {
    const auto frames = static_cast<int64_t>(pcm_.frames());
    if (frames == 0) return;
    const bool changed = !formatKnown_ || pcm_.rate != format_.rate || pcm_.channels != format_.channels || pcm_.isFloat != format_.isFloat;
    if (changed) {
        const int before = format_.rate;
        setFormat();
        if (before > 0 && before != pcm_.rate) {
            position_ = scaleRound(position_, pcm_.rate, before);
            target_ = scaleRound(target_, pcm_.rate, before);
        }
        if (targetUs_ >= 0) { target_ = scaleRound(targetUs_, pcm_.rate, 1000000); targetUs_ = -1; }
        if (formatKnown_) formatPending_ = true;
        formatKnown_ = true;
    }
    const int64_t scaleOf = std::max<int64_t>(1, demuxer_->track().timescale);
    if (!anchored_) {
        int64_t at = scaleRound(firstTime_, format_.rate, scaleOf);
        if (segmented_) {
            const int64_t base = scaleRound(segmentBaseUs_, format_.rate, 1000000);
            at = segmentAbsolute_ ? at + base : base;
        }
        position_ = at;
        anchored_ = true;
    }
    const int64_t start = position_;
    position_ += frames;
    const int64_t first = std::max<int64_t>(target_, 0), last = outTotal();
    int64_t skip = std::min(std::max<int64_t>(0, first - start), frames);
    int64_t keep = frames - pendingTrim_;
    pendingTrim_ = 0;
    if (last != INT64_MAX) keep = std::min(keep, last - start);
    keep = std::max(keep, skip);
    taken_ = static_cast<size_t>(skip) * pcm_.frameBytes();
    pcm_.bytes.resize(static_cast<size_t>(keep) * pcm_.frameBytes());
    if (last != INT64_MAX && position_ >= last) ended_ = true;
    if (keep > skip) target_ = 0;
}

/** Decodes until there is sound. End means there is some. */
int Session::fill() {
    if (taken_ < pcm_.bytes.size()) return End;
    if (failed_) return Failed;
    if (ended_) return kDone;
    // Silence and what a seek skips are gone through in one go, but not a whole song.
    for (int turn = 0; turn < 100000; turn++) {
        pcm_.clear();
        taken_ = 0;
        try {
            wanting_ = false;  // what was wanted before has come, or is asked for again
            if (!demuxer_->next(packet_)) {
                ended_ = true;
                if (anchored_ && decoder_->holds()) {
                    packet_.anchor = false;
                    pendingTrim_ = 0;
                    decoder_->finish(pcm_);
                    decoded();
                    if (taken_ < pcm_.bytes.size()) return End;
                }
                return kDone;
            }
            if (demuxer_->tags.any()) { tags_ = demuxer_->tags; demuxer_->tags = Tags(); tagsPending_ = true; }
            while (!notes_.empty() && notes_.front().at <= demuxer_->keepFrom()) {
                readNote(notes_.front().text);
                notes_.erase(notes_.begin());
            }
            if (demuxer_->trackVersion != version_) {
                decoder_ = makeDecoder(demuxer_->track());
                version_ = demuxer_->trackVersion;
            } else if (packet_.anchor && anchored_ && !segmented_) {
                decoder_->reset();
            }
            if (tap_ && demuxer_->track().codec == Codec::Eac3) {
                int64_t us = scaleRound(packet_.time, 1000000, std::max<int64_t>(1, demuxer_->track().timescale));
                if (segmented_) {
                    // Seen before it is decoded: where the count stands is where it will be.
                    if (segmentAbsolute_) us += segmentBaseUs_;
                    else us = anchored_ ? scaleRound(position_, 1000000, format_.rate) : segmentBaseUs_;
                }
                encoded_.push_back({us, std::vector<uint8_t>(packet_.data, packet_.data + packet_.size)});
            }
            pendingTrim_ = packet_.trimEnd;
            // Radio has no places in time: its clock starts once and runs. So do segments', from the first.
            const bool live = in_.length < 0 && !in_.seekable;
            if (packet_.anchor && !segmented_ && !live) anchored_ = haveFirst_ = false;
            if (!anchored_ && !(haveFirst_ && decoder_->holds())) {
                firstTime_ = packet_.time;
                haveFirst_ = true;
            }
            decoder_->decode(packet_, pcm_);
            decoded();
        } catch (const NeedData &n) {
            want_ = n;
            wanting_ = true;
            return Starved;
        } catch (const EndOfData &) {
            ended_ = true;
            return kDone;
        } catch (const Bad &b) {
            fail(b);
            return Failed;
        } catch (const std::exception &e) {
            fail(Bad{std::string("the file could not be decoded: ") + e.what()});
            return Failed;
        }
        in_.drop(demuxer_->keepFrom());
        if (taken_ < pcm_.bytes.size()) return End;
        if (ended_) return kDone;
    }
    return Starved;
}

int Session::prepare() {
    std::lock_guard<std::mutex> l(lock_);
    const int opening = open();
    if (opening != End) return opening;
    if (formatKnown_) return End;
    const int r = fill();
    if (r != kDone || formatKnown_) return r == kDone ? End : r;
    fail(Bad{"a file with no sound in it"});
    return Failed;
}

int Session::read(uint8_t *out, size_t size) {
    std::lock_guard<std::mutex> l(lock_);
    const int opening = open();
    if (opening != End) return opening;
    size_t written = 0;
    while (true) {
        const int r = fill();
        // The player is told of a change, or a name, between two blocks, never inside one.
        if (tagsPending_ && written == 0) { tagsPending_ = false; return NewTags; }
        if (!encoded_.empty()) {
            if (written > 0) break;
            return Encoded;
        }
        if (r == Failed) { if (written > 0) break; return Failed; }
        if (r == Starved) break;
        if (r == kDone) { if (written > 0) break; return End; }
        if (formatPending_) {
            if (written > 0) break;
            formatPending_ = false;
            return FormatChanged;
        }
        const size_t frame = pcm_.frameBytes();
        size_t n = std::min(size - written, pcm_.bytes.size() - taken_);
        n -= n % frame;
        if (n == 0) break;
        std::memcpy(out + written, pcm_.bytes.data() + taken_, n);
        taken_ += n;
        written += n;
    }
    return static_cast<int>(written / std::max<size_t>(1, format_.isFloat ? 4 * static_cast<size_t>(format_.channels) : 2 * static_cast<size_t>(format_.channels)));
}

int64_t Session::seek(int64_t us) {
    std::lock_guard<std::mutex> l(lock_);
    if (!opened_ || format_.rate <= 0) { targetUs_ = us; return us; }
    int64_t frame = scaleRound(std::max<int64_t>(0, us), format_.rate, 1000000);
    const int64_t last = outTotal();
    if (last != INT64_MAX) frame = std::min(frame, last);
    demuxer_->seek(scale(frame, std::max<int64_t>(1, demuxer_->track().timescale), format_.rate));
    decoder_->reset();
    pcm_.clear();
    taken_ = 0;
    anchored_ = haveFirst_ = false;
    ended_ = last != INT64_MAX && frame >= last;
    encoded_.clear();
    wanting_ = false;
    target_ = frame;
    // Tried at once, so the loader knows without waiting for the player where to go.
    if (!ended_) fill();
    return scaleRound(frame, 1000000, format_.rate);
}

/**
 * The most a second of it can take, for a stream that does not say what it
 * takes. What is held is then at least so long: told of nothing but what was
 * decoded, the player never had enough to start on.
 */
static int64_t mostBitrate(const Track &t) {
    switch (t.codec) {
        case Codec::Flac:
        case Codec::Alac:
        case Codec::Pcm: return static_cast<int64_t>(t.rate) * t.channels * (t.bits > 0 ? t.bits : 24);
        case Codec::Opus: return 510000;
        case Codec::Vorbis: return 500000;
        case Codec::Mp3:
        case Codec::Aac: return 576000;
        default: return 0;
    }
}

int64_t Session::bufferedUs() {
    std::lock_guard<std::mutex> l(lock_);
    if (!opened_ || !formatKnown_) return kUnknown;
    const bool whole = in_.endsAt(in_.end());
    // Of segments too: they end only when the last one is in (segments() begins anew). Told less,
    // a song that ran dry near its end waited for more sound than there was left of it.
    if (whole) return kWhole;
    const int64_t scaleOf = std::max<int64_t>(1, demuxer_->track().timescale);
    const int64_t end = demuxer_->timeAt(in_.end());
    const int64_t now = scaleRound(std::max(position_, target_), 1000000, format_.rate);
    const auto ahead = [&](int64_t bitrate) {
        return bitrate > 0 ? now + std::max<int64_t>(0, scale((in_.end() - demuxer_->keepFrom()) * 8, 1000000, bitrate)) : now;
    };
    if (in_.length < 0 && !segmented_) {
        const int bitrate = demuxer_->track().bitrate;
        return ahead(bitrate > 0 ? bitrate : mostBitrate(demuxer_->track()));
    }
    if (end < 0) return segmented_ ? now : ahead(mostBitrate(demuxer_->track()));
    if (segmented_) {
        const int64_t from = demuxer_->timeAt(demuxer_->keepFrom());
        return from < 0 ? now : now + std::max<int64_t>(0, scale(end - from, 1000000, scaleOf));
    }
    return std::max(now, scale(end, 1000000, scaleOf));
}

// ---- for MediaExtractor

int Session::probe() {
    std::lock_guard<std::mutex> l(lock_);
    if (opened_) return 1;
    const int r = open();
    // A file whose sound nothing here decodes still has tracks to tell of.
    return r == End || (r == Failed && demuxer_ && demuxer_->track().codec != Codec::None) ? 1 : r;
}

std::vector<Track> Session::tracks() {
    std::lock_guard<std::mutex> l(lock_);
    return demuxer_ ? demuxer_->tracks() : std::vector<Track>();
}

int Session::nextPacket(std::vector<uint8_t> &out, int64_t &timeUs) {
    std::lock_guard<std::mutex> l(lock_);
    const int opening = open();
    if (opening != End) return opening;
    wanting_ = false;
    try {
        Packet p;
        if (!demuxer_->next(p)) return End;
        out.assign(p.data, p.data + p.size);
        timeUs = scaleRound(p.time, 1000000, std::max<int64_t>(1, demuxer_->track().timescale));
        in_.drop(demuxer_->keepFrom());
        return 1;
    } catch (const NeedData &n) {
        want_ = n;
        wanting_ = true;
        return Starved;
    } catch (const EndOfData &) {
        return End;
    } catch (const Bad &b) {
        fail(b);
        return Failed;
    }
}

}  // namespace trmedia
