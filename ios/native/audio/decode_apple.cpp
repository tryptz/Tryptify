// AAC, ALAC, Opus, AC-3 and E-AC-3 through AudioToolbox's AudioConverter, one
// packet at a time. Float out for all but 16-bit ALAC.
#include "media.h"

#if defined(__APPLE__)

#include <AudioToolbox/AudioToolbox.h>

#include <algorithm>

namespace trmedia {

namespace {

/** What the callback answers when it has given its packet and there is no other yet. */
constexpr OSStatus kNoMore = 'nomo';

/** An MPEG-4 ES descriptor round an AudioSpecificConfig: the cookie AudioToolbox takes for AAC. */
std::vector<uint8_t> esDescriptor(const std::vector<uint8_t> &config) {
    std::vector<uint8_t> out;
    const auto open = [&out](uint8_t tag, size_t size) {
        out.push_back(tag);
        for (int shift = 21; shift > 0; shift -= 7) out.push_back(static_cast<uint8_t>(0x80 | ((size >> shift) & 0x7F)));
        out.push_back(static_cast<uint8_t>(size & 0x7F));
    };
    open(0x03, 3 + 5 + 13 + 5 + config.size() + 5 + 1);
    out.insert(out.end(), {0, 0, 0});
    open(0x04, 13 + 5 + config.size());
    out.insert(out.end(), {0x40, 0x15, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});  // AAC, sound, no buffer or bitrate said
    open(0x05, config.size());
    out.insert(out.end(), config.begin(), config.end());
    open(0x06, 1);
    out.push_back(0x02);
    return out;
}

/** The best of the ways [formats] says the same stream can be decoded (HE-AAC before its plain core). */
bool best(const std::vector<AudioFormatListItem> &formats, AudioStreamBasicDescription &out) {
    if (formats.empty()) return false;
    UInt32 index = 0, size = sizeof index;
    if (AudioFormatGetProperty(kAudioFormatProperty_FirstPlayableFormatFromList, static_cast<UInt32>(formats.size() * sizeof(AudioFormatListItem)),
                               formats.data(), &size, &index) != noErr || index >= formats.size()) return false;
    out = formats[index].mASBD;
    return true;
}

/**
 * Old and radio HE-AAC says only what its core is: the rest is found in its
 * packets. Apple's own ADTS parser looks for it, so it is shown the first
 * packet, a few times over.
 */
struct AdtsProbe {
    bool found = false;
    AudioStreamBasicDescription format{};

    static void property(void *self, AudioFileStreamID stream, AudioFileStreamPropertyID id, AudioFileStreamPropertyFlags *) {
        if (id != kAudioFileStreamProperty_FormatList) return;
        auto *probe = static_cast<AdtsProbe *>(self);
        UInt32 size = 0;
        Boolean writable = false;
        if (AudioFileStreamGetPropertyInfo(stream, id, &size, &writable) != noErr) return;
        std::vector<AudioFormatListItem> list(size / sizeof(AudioFormatListItem));
        if (list.empty() || AudioFileStreamGetProperty(stream, id, &size, list.data()) != noErr) return;
        probe->found = best(list, probe->format);
    }
    static void packets(void *, UInt32, UInt32, const void *, AudioStreamPacketDescription *) {}

    bool run(const Track &track, const Packet &packet) {
        const size_t whole = packet.size + 7;
        if (track.config.size() < 2 || whole > 0x1FFF) return false;
        const uint8_t type = track.config[0] >> 3;
        const auto rate = static_cast<uint8_t>(((track.config[0] & 7) << 1) | (track.config[1] >> 7));
        const uint8_t channels = (track.config[1] >> 3) & 15;
        if (type == 0 || type > 4 || rate > 12 || channels > 7) return false;
        std::vector<uint8_t> stream;
        for (int i = 0; i < 8; i++) {
            const uint8_t header[7] = {
                0xFF, 0xF1, static_cast<uint8_t>(((type - 1) << 6) | (rate << 2) | (channels >> 2)),
                static_cast<uint8_t>(((channels & 3) << 6) | (whole >> 11)), static_cast<uint8_t>(whole >> 3),
                static_cast<uint8_t>(((whole & 7) << 5) | 0x1F), 0xFC};
            stream.insert(stream.end(), header, header + 7);
            stream.insert(stream.end(), packet.data, packet.data + packet.size);
        }
        AudioFileStreamID id = nullptr;
        if (AudioFileStreamOpen(this, property, packets, kAudioFileAAC_ADTSType, &id) != noErr) return false;
        AudioFileStreamParseBytes(id, static_cast<UInt32>(stream.size()), stream.data(), 0);
        AudioFileStreamClose(id);
        return found;
    }
};

class AppleDecoder final : public Decoder {
public:
    explicit AppleDecoder(const Track &track) : track_(track) {
        // AAC of a low rate waits for its first packet: see AdtsProbe.
        waits_ = track.codec == Codec::Aac && track.frameSamples == 1024 && track.rate <= 24000 && !track.config.empty() && (track.config[0] >> 3) == 2;
        if (!waits_) open(track.codec == Codec::Opus ? 960 : track.frameSamples, nullptr);
    }

    ~AppleDecoder() override { if (converter_) AudioConverterDispose(converter_); }

    void decode(const Packet &packet, Pcm &out) override {
        if (waits_) {
            AdtsProbe probe;
            const bool found = probe.run(track_, packet);
            open(track_.frameSamples, found ? &probe.format : nullptr);
            waits_ = false;
        }
        // A little of nothing is no packet: AudioToolbox would take it for the end.
        if (packet.size == 0) return;
        int length = framesPerPacket_;
        if (track_.codec == Codec::Opus) {
            length = opusSamples(packet.data, packet.size);
            if (length > 0 && length != framesPerPacket_) open(length, nullptr);
        }
        data_ = packet.data;
        size_ = packet.size;
        given_ = false;
        ending_ = false;
        const size_t before = out.bytes.size();
        if (pull(out)) { errors_ = 0; return; }
        // Damaged: silence of its length, and a decoder that has forgotten it.
        out.bytes.resize(before);
        describe(out);
        out.bytes.resize(before + static_cast<size_t>(std::max(0, length)) * out.frameBytes());
        AudioConverterReset(converter_);
        if (++errors_ > 200) throw Bad{"sound that AudioToolbox cannot decode"};
    }

    void finish(Pcm &out) override {
        if (!converter_) return;
        data_ = nullptr;
        size_ = 0;
        given_ = true;
        ending_ = true;
        const size_t before = out.bytes.size();
        if (!pull(out)) out.bytes.resize(before);
    }

    bool holds() const override { return true; }

    void reset() override {
        if (converter_) AudioConverterReset(converter_);
    }

    const char *name() const override {
        switch (track_.codec) {
            case Codec::Aac: return "AudioToolbox aac";
            case Codec::Alac: return "AudioToolbox alac";
            case Codec::Opus: return "AudioToolbox opus";
            case Codec::Ac3: return "AudioToolbox ac3";
            default: return "AudioToolbox eac3";
        }
    }

private:
    void describe(Pcm &out) const {
        out.rate = static_cast<int>(out_.mSampleRate + 0.5);
        out.channels = static_cast<int>(out_.mChannelsPerFrame);
        out.isFloat = !short_;
    }

    void open(int framesPerPacket, const AudioStreamBasicDescription *said) {
        if (converter_) { AudioConverterDispose(converter_); converter_ = nullptr; }
        framesPerPacket_ = framesPerPacket;
        AudioStreamBasicDescription in{};
        in.mSampleRate = track_.rate;
        in.mChannelsPerFrame = static_cast<UInt32>(track_.channels);
        in.mFramesPerPacket = static_cast<UInt32>(framesPerPacket);
        std::vector<uint8_t> cookie;
        switch (track_.codec) {
            case Codec::Aac: {
                in.mFormatID = kAudioFormatMPEG4AAC;
                cookie = esDescriptor(track_.config);
                if (said) {
                    in = *said;
                    break;
                }
                AudioFormatInfo info{};
                info.mASBD.mFormatID = kAudioFormatMPEG4AAC;
                info.mMagicCookie = cookie.data();
                info.mMagicCookieSize = static_cast<UInt32>(cookie.size());
                UInt32 size = 0;
                if (AudioFormatGetPropertyInfo(kAudioFormatProperty_FormatList, sizeof info, &info, &size) == noErr && size > 0) {
                    std::vector<AudioFormatListItem> list(size / sizeof(AudioFormatListItem));
                    if (AudioFormatGetProperty(kAudioFormatProperty_FormatList, sizeof info, &info, &size, list.data()) == noErr) best(list, in);
                }
                break;
            }
            case Codec::Alac:
                in.mFormatID = kAudioFormatAppleLossless;
                in.mFormatFlags = track_.bits <= 16 ? kAppleLosslessFormatFlag_16BitSourceData : track_.bits <= 20 ? kAppleLosslessFormatFlag_20BitSourceData
                                : track_.bits <= 24 ? kAppleLosslessFormatFlag_24BitSourceData : kAppleLosslessFormatFlag_32BitSourceData;
                cookie = track_.config;
                break;
            case Codec::Opus: in.mFormatID = kAudioFormatOpus; break;
            case Codec::Ac3: in.mFormatID = kAudioFormatAC3; break;
            case Codec::Eac3: in.mFormatID = kAudioFormatEnhancedAC3; break;
            default: throw Bad{"no decoder for " + track_.codecs, true};
        }
        short_ = track_.codec == Codec::Alac && track_.bits <= 16;
        AudioStreamBasicDescription out{};
        out.mSampleRate = in.mSampleRate;
        out.mFormatID = kAudioFormatLinearPCM;
        out.mFormatFlags = short_ ? kAudioFormatFlagIsSignedInteger | kAudioFormatFlagIsPacked : kAudioFormatFlagIsFloat | kAudioFormatFlagIsPacked;
        out.mChannelsPerFrame = in.mChannelsPerFrame;
        out.mBitsPerChannel = short_ ? 16 : 32;
        out.mBytesPerFrame = out.mBitsPerChannel / 8 * out.mChannelsPerFrame;
        out.mFramesPerPacket = 1;
        out.mBytesPerPacket = out.mBytesPerFrame;
        const OSStatus made = AudioConverterNew(&in, &out, &converter_);
        if (made != noErr || !converter_) {
            converter_ = nullptr;
            throw Bad{"AudioToolbox has no decoder for " + track_.codecs + " (" + std::to_string(made) + ")", true};
        }
        if (!cookie.empty()) {
            AudioConverterSetProperty(converter_, kAudioConverterDecompressionMagicCookie, static_cast<UInt32>(cookie.size()), cookie.data());
        }
        in_ = in;
        out_ = out;
        if (in.mFramesPerPacket > 0) framesPerPacket_ = static_cast<int>(in.mFramesPerPacket);
        arrange();
    }

    /** Asks for Android's channel order, and works out what is left to swap. */
    void arrange() {
        order_.clear();
        const UInt32 channels = out_.mChannelsPerFrame;
        if (channels <= 2) return;
        AudioChannelLayoutTag tag = kAudioChannelLayoutTag_Unknown;
        std::vector<int> after;
        switch (channels) {
            case 3: tag = kAudioChannelLayoutTag_MPEG_3_0_A; break;                                        // L R C
            case 4: tag = kAudioChannelLayoutTag_MPEG_4_0_A; break;                                        // L R C Cs
            case 5: tag = kAudioChannelLayoutTag_MPEG_5_0_A; break;                                        // L R C Ls Rs
            case 6: tag = kAudioChannelLayoutTag_MPEG_5_1_A; break;                                        // L R C LFE Ls Rs
            case 7: tag = kAudioChannelLayoutTag_MPEG_6_1_A; after = {0, 1, 2, 3, 6, 4, 5}; break;         // L R C LFE Ls Rs Cs
            case 8: tag = kAudioChannelLayoutTag_MPEG_7_1_C; after = {0, 1, 2, 3, 6, 7, 4, 5}; break;      // L R C LFE Ls Rs Rls Rrs
            default: return;
        }
        AudioChannelLayout layout{};
        layout.mChannelLayoutTag = tag;
        if (AudioConverterSetProperty(converter_, kAudioConverterOutputChannelLayout, sizeof layout, &layout) == noErr) {
            order_ = after;
            return;
        }
        // Refused: it gives the codec's own order.
        if (track_.codec == Codec::Opus) {
            order_ = vorbisOrder(static_cast<int>(channels));
        } else if (track_.codec == Codec::Ac3 || track_.codec == Codec::Eac3) {
            if (channels == 3 || channels == 5) order_ = channels == 3 ? std::vector<int>{0, 2, 1} : std::vector<int>{0, 2, 1, 3, 4};
            else if (channels == 6) order_ = {0, 2, 1, 5, 3, 4};    // L C R Ls Rs LFE
        } else {
            if (channels == 3) order_ = {1, 2, 0};                  // C L R
            else if (channels == 4) order_ = {1, 2, 0, 3};
            else if (channels == 5) order_ = {1, 2, 0, 3, 4};
            else if (channels == 6) order_ = {1, 2, 0, 5, 3, 4};    // C L R Ls Rs LFE
            else if (channels == 8) order_ = {3, 4, 0, 7, 5, 6, 1, 2};  // C Lc Rc L R Ls Rs LFE
        }
    }

    static OSStatus give(AudioConverterRef, UInt32 *packets, AudioBufferList *data, AudioStreamPacketDescription **description, void *context) {
        auto *self = static_cast<AppleDecoder *>(context);
        if (self->given_) {
            *packets = 0;
            data->mBuffers[0].mData = nullptr;
            data->mBuffers[0].mDataByteSize = 0;
            return self->ending_ ? noErr : kNoMore;
        }
        self->given_ = true;
        *packets = 1;
        data->mNumberBuffers = 1;
        data->mBuffers[0].mNumberChannels = self->in_.mChannelsPerFrame;
        data->mBuffers[0].mData = const_cast<uint8_t *>(self->data_);
        data->mBuffers[0].mDataByteSize = static_cast<UInt32>(self->size_);
        if (description) {
            self->description_.mStartOffset = 0;
            self->description_.mVariableFramesInPacket = 0;
            self->description_.mDataByteSize = static_cast<UInt32>(self->size_);
            *description = &self->description_;
        }
        return noErr;
    }

    /** Everything the converter has to say now. False when it could not. */
    bool pull(Pcm &out) {
        describe(out);
        const UInt32 most = static_cast<UInt32>(std::max(8192, framesPerPacket_ * 4));
        while (true) {
            const size_t at = out.bytes.size();
            out.bytes.resize(at + static_cast<size_t>(most) * out_.mBytesPerFrame);
            AudioBufferList list;
            list.mNumberBuffers = 1;
            list.mBuffers[0].mNumberChannels = out_.mChannelsPerFrame;
            list.mBuffers[0].mDataByteSize = most * out_.mBytesPerFrame;
            list.mBuffers[0].mData = out.bytes.data() + at;
            UInt32 frames = most;
            const OSStatus status = AudioConverterFillComplexBuffer(converter_, give, this, &frames, &list, nullptr);
            if (status != noErr && status != kNoMore) { out.bytes.resize(at); return false; }
            out.bytes.resize(at + static_cast<size_t>(frames) * out_.mBytesPerFrame);
            if (!order_.empty()) reorder(reinterpret_cast<float *>(out.bytes.data() + at), frames);
            if (frames < most) return true;
        }
    }

    void reorder(float *p, UInt32 frames) const {
        // Only float has more than two channels here, 16-bit ALAC aside.
        const size_t n = order_.size();
        if (short_) {
            auto *s = reinterpret_cast<int16_t *>(p);
            int16_t t[8];
            for (UInt32 i = 0; i < frames; i++, s += n) {
                for (size_t c = 0; c < n; c++) t[c] = s[order_[c]];
                std::copy(t, t + n, s);
            }
            return;
        }
        float t[8];
        for (UInt32 i = 0; i < frames; i++, p += n) {
            for (size_t c = 0; c < n; c++) t[c] = p[order_[c]];
            std::copy(t, t + n, p);
        }
    }

    const Track track_;
    AudioConverterRef converter_ = nullptr;
    AudioStreamBasicDescription in_{}, out_{};
    AudioStreamPacketDescription description_{};
    std::vector<int> order_;
    int framesPerPacket_ = 0;
    bool waits_ = false, short_ = false, given_ = false, ending_ = false;
    const uint8_t *data_ = nullptr;
    size_t size_ = 0;
    int errors_ = 0;
};

}  // namespace

std::unique_ptr<Decoder> makeAppleDecoder(const Track &track) { return std::make_unique<AppleDecoder>(track); }

}  // namespace trmedia

#endif  // __APPLE__
