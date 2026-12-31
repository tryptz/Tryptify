// The phone's one output: a RemoteIO unit, running while there is something
// to hear, whose callback mixes the voices (voice.h). The unit is given sound
// in the hardware's own rate and channel count, so nothing after it converts
// anything; the voices do that themselves.
//
// Everything here but render() is called from Kotlin's threads or a queue of
// our own, under one lock. The callback never takes it.
#include <jni.h>

#if defined(__APPLE__)

#import <AVFAudio/AVFAudio.h>
#import <AudioToolbox/AudioToolbox.h>
#import <Foundation/Foundation.h>

#include <TargetConditionals.h>
#include <mach/mach_time.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <mutex>
#include <thread>
#include <vector>

#include "voice.h"

/** Tells of the volume, whoever changes it: the keys, Control Centre, a headset. */
@interface TRVolumeWatch : NSObject
@property(nonatomic, assign) void (*told)(float);
@end

@implementation TRVolumeWatch
- (void)observeValueForKeyPath:(NSString *)path ofObject:(id)object change:(NSDictionary *)change context:(void *)context {
    (void) path;
    (void) change;
    (void) context;
    if (self.told) self.told(((AVAudioSession *) object).outputVolume);
}
@end

namespace {

using trout::Mixer;
using trout::Voice;

int64_t nowNs() { return static_cast<int64_t>(clock_gettime_nsec_np(CLOCK_UPTIME_RAW)); }

/** Host time (mach ticks) to nanoseconds: CLOCK_UPTIME_RAW is the same clock. */
int64_t hostNs(uint64_t host) {
    static const mach_timebase_info_data_t base = [] {
        mach_timebase_info_data_t b;
        mach_timebase_info(&b);
        return b;
    }();
    return static_cast<int64_t>(static_cast<__uint128_t>(host) * base.numer / base.denom);
}

/**
 * A simulated iPhone sounds through its Mac, and a Mac in the cloud may have a
 * sound server that never answers; iOS then ends the app that waits for it.
 * With TRYPTIFY_SILENT_SOUND set (ios/shell/simulator.sh) the simulator's app
 * plays into this instead: a thread that takes the sound at its own speed, as
 * the hardware would, and drops it. A real iPhone's app does not have it.
 */
#if TARGET_OS_SIMULATOR
class SilentUnit {
public:
    static bool wanted() {
        static const bool set = getenv("TRYPTIFY_SILENT_SOUND") != nullptr;
        return set;
    }

    static constexpr int kRate = 48000, kChannels = 2;

    void start(AURenderCallbackStruct callback) {
        if (runs_.exchange(true)) return;
        thread_ = std::thread([this, callback] {
            float left[kBlock], right[kBlock];
            AudioBufferList *list = static_cast<AudioBufferList *>(calloc(1, sizeof(AudioBufferList) + sizeof(AudioBuffer)));
            list->mNumberBuffers = kChannels;
            list->mBuffers[0] = AudioBuffer{1, sizeof left, left};
            list->mBuffers[1] = AudioBuffer{1, sizeof right, right};
            int64_t next = nowNs();
            while (runs_) {
                AudioUnitRenderActionFlags flags = 0;
                AudioTimeStamp time{};
                callback.inputProc(callback.inputProcRefCon, &flags, &time, 0, kBlock, list);
                next += static_cast<int64_t>(kBlock) * 1000000000 / kRate;
                const int64_t wait = next - nowNs();
                if (wait > 0) usleep(static_cast<useconds_t>(wait / 1000)); else next = nowNs();
            }
            free(list);
        });
    }

    void stop() {
        if (!runs_.exchange(false)) return;
        thread_.join();
    }

private:
    static constexpr UInt32 kBlock = 480;
    std::atomic<bool> runs_{false};
    std::thread thread_;
};
#endif

/** One AudioOutput or AudioTrack of Kotlin's. */
struct Handle {
    Voice voice;
    /** The song's own output, whose rate the hardware is asked to take; not a game sound. */
    const bool follows;
    const bool quick;
    Handle(int rate, int channels, size_t frames, bool follows, bool quick)
        : voice(rate, channels, frames), follows(follows), quick(quick) {}
};

class Output {
public:
    static Output &shared() {
        static Output *output = new Output();  // for as long as the app lives
        return *output;
    }

    Handle *open(int rate, int channels, size_t frames, bool follows, bool quick) {
        std::lock_guard<std::mutex> l(lock_);
        auto *handle = new Handle(rate, channels, frames, follows, quick);
        handles_.push_back(handle);
        ask();
        if (!mixer_.add(&handle->voice)) {
            handles_.pop_back();
            delete handle;
            return nullptr;
        }
        if (rate_ > 0) handle->voice.setOutput(rate_, channels_);
        return handle;
    }

    bool play(Handle *handle) {
        std::lock_guard<std::mutex> l(lock_);
        ask();
        handle->voice.play();
        interrupted_ = false;
        const bool started = start();
        watch();
        if (!started) tryAgain();
        return started;
    }

    /**
     * Keeps the unit running, silent, for [ms] from now (0: no longer), while
     * a player that is to play waits for its sound: iOS stops an app in the
     * background soon after its output does, and with it the loading.
     */
    void keepAwake(int ms) {
        std::unique_lock<std::mutex> l(lock_);
        if (ms > 0) {
            awakeUntilNs_ = nowNs() + static_cast<int64_t>(ms) * 1000000;
            if (!running_ && !interrupted_ && start()) watch();
        } else if (awakeUntilNs_ != 0) {
            awakeUntilNs_ = 0;
            l.unlock();
            restSoon();
        }
    }

    /** More has come for a voice that had ended while the unit was let rest. */
    void wake() {
        if (running_.load(std::memory_order_relaxed) || resting_.load(std::memory_order_relaxed) == false) return;
        std::lock_guard<std::mutex> l(lock_);
        if (!running_ && resting_ && start()) watch();
    }

    void pause(Handle *handle) {
        handle->voice.pause();
        restSoon();
    }

    void release(Handle *handle) {
        handle->voice.pause();
        {
            // A few ms for the fade, when it is being heard.
            std::unique_lock<std::mutex> l(lock_);
            const bool heard = running_ && !handle->voice.silent();
            l.unlock();
            for (int i = 0; heard && i < 10 && !handle->voice.silent(); i++) usleep(2000);
        }
        mixer_.remove(&handle->voice);
        {
            std::lock_guard<std::mutex> l(lock_);
            handles_.erase(std::remove(handles_.begin(), handles_.end(), handle), handles_.end());
            ask();
        }
        delete handle;
        restSoon();
    }

    /** From a frame leaving its ring to it being heard. */
    int64_t latencyUs() {
        std::lock_guard<std::mutex> l(lock_);
        const int64_t now = nowNs();
        if (now - latencyAskedNs_ > 1000000000) {
            latencyAskedNs_ = now;
            AVAudioSession *session = AVAudioSession.sharedInstance;
            routeNs_ = static_cast<int64_t>(session.outputLatency * 1e9);
            if (leadNs_.load(std::memory_order_relaxed) == 0) routeNs_ += static_cast<int64_t>(session.IOBufferDuration * 1e9);
        }
        return (routeNs_ + leadNs_.load(std::memory_order_relaxed)) / 1000;
    }

    int hardwareRate() {
        const double rate = AVAudioSession.sharedInstance.sampleRate;
        return rate > 0 ? static_cast<int>(rate + 0.5) : 0;
    }

private:
    Output() {
        queue_ = dispatch_queue_create("tf.tryptify.output", dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL, QOS_CLASS_USER_INITIATED, 0));
        NSNotificationCenter *centre = NSNotificationCenter.defaultCenter;
        AVAudioSession *session = AVAudioSession.sharedInstance;
        [centre addObserverForName:AVAudioSessionInterruptionNotification object:session queue:nil usingBlock:^(NSNotification *note) {
            const bool began = [note.userInfo[AVAudioSessionInterruptionTypeKey] unsignedIntegerValue] == AVAudioSessionInterruptionTypeBegan;
            dispatch_async(queue_, ^{ interrupted(began); });
        }];
        [centre addObserverForName:AVAudioSessionRouteChangeNotification object:session queue:nil usingBlock:^(NSNotification *note) {
            const NSUInteger why = [note.userInfo[AVAudioSessionRouteChangeReasonKey] unsignedIntegerValue];
            const bool device = why == AVAudioSessionRouteChangeReasonNewDeviceAvailable || why == AVAudioSessionRouteChangeReasonOldDeviceUnavailable;
            dispatch_async(queue_, ^{ routeChanged(device); });
        }];
        [centre addObserverForName:AVAudioSessionMediaServicesWereResetNotification object:session queue:nil usingBlock:^(NSNotification *) {
            dispatch_async(queue_, ^{ servicesReset(); });
        }];
    }

    /** Asks the hardware for the song's rate, width and block size. iOS gives what it has. */
    void ask() {
        AVAudioSession *session = AVAudioSession.sharedInstance;
        const Handle *song = nullptr;
        bool quick = false, heard = false;
        for (const Handle *h : handles_) {
            quick = quick || h->quick;
            if (!h->follows) continue;
            song = h;
            heard = heard || (h->voice.playing() && !h->voice.silent());
        }
        // While a song is heard the hardware stays as it is: a change would be a gap in it.
        if (heard) song = nullptr;
        if (song && song->voice.rate() != askedRate_) {
            askedRate_ = song->voice.rate();
            // iOS's own limit: a rate of a few hundred kilohertz is only asked of a DAC that has it.
            NSError *error = nil;
            if (![session setPreferredSampleRate:askedRate_ error:&error]) NSLog(@"Output: %d Hz refused: %@", askedRate_, error.localizedDescription);
        }
        const double block = quick ? 0.005 : 0.02;
        if (block != askedBlock_) {
            askedBlock_ = block;
            [session setPreferredIOBufferDuration:block error:nil];
        }
        if (song) {
            const NSInteger most = std::min<NSInteger>(session.maximumOutputNumberOfChannels, trout::kMaxOutputs);
            const NSInteger want = std::max<NSInteger>(2, std::min<NSInteger>(song->voice.channels(), most));
            // Refused before the session is active: asked again then.
            if (want != askedChannels_ && most > 0 && [session setPreferredOutputNumberOfChannels:std::min(want, most) error:nil]) askedChannels_ = want;
        }
        if (unit_ && changed()) rebuild();
    }

    bool changed() {
#if TARGET_OS_SIMULATOR
        if (SilentUnit::wanted()) return false;
#endif
        AVAudioSession *session = AVAudioSession.sharedInstance;
        const int rate = hardwareRate();  // 0 while iOS has none to tell
        return (rate > 0 && rate != rate_) || channelsNow(session) != channels_;
    }

    static int channelsNow(AVAudioSession *session) {
        return static_cast<int>(std::min<NSInteger>(std::max<NSInteger>(1, session.outputNumberOfChannels), trout::kMaxOutputs));
    }

    /** Makes the unit for the hardware as it is. */
    bool build() {
#if TARGET_OS_SIMULATOR
        if (SilentUnit::wanted()) {
            NSLog(@"Output: into silence, as TRYPTIFY_SILENT_SOUND asks");
            unit_ = reinterpret_cast<AudioUnit>(&silent_);
            rate_ = SilentUnit::kRate;
            channels_ = SilentUnit::kChannels;
            mixer_.setOutput(rate_, channels_);
            return true;
        }
#endif
        AudioComponentDescription wanted{};
        wanted.componentType = kAudioUnitType_Output;
        wanted.componentSubType = kAudioUnitSubType_RemoteIO;
        wanted.componentManufacturer = kAudioUnitManufacturer_Apple;
        AudioComponent component = AudioComponentFindNext(nullptr, &wanted);
        if (!component || AudioComponentInstanceNew(component, &unit_) != noErr) { unit_ = nullptr; return false; }
        AVAudioSession *session = AVAudioSession.sharedInstance;
        const int rate = hardwareRate() > 0 ? hardwareRate() : 48000, channels = channelsNow(session);
        AudioStreamBasicDescription format{};
        format.mSampleRate = rate;
        format.mFormatID = kAudioFormatLinearPCM;
        format.mFormatFlags = kAudioFormatFlagsNativeFloatPacked | kAudioFormatFlagIsNonInterleaved;
        format.mChannelsPerFrame = static_cast<UInt32>(channels);
        format.mBitsPerChannel = 32;
        format.mBytesPerFrame = format.mBytesPerPacket = 4;
        format.mFramesPerPacket = 1;
        // A block is as long in time at any rate.
        UInt32 most = kMostFrames * static_cast<UInt32>(std::max(1, (rate + 47999) / 48000));
        AURenderCallbackStruct callback{render, this};
        AudioUnitSetProperty(unit_, kAudioUnitProperty_MaximumFramesPerSlice, kAudioUnitScope_Global, 0, &most, sizeof most);
        OSStatus status = AudioUnitSetProperty(unit_, kAudioUnitProperty_StreamFormat, kAudioUnitScope_Input, 0, &format, sizeof format);
        if (status == noErr) status = AudioUnitSetProperty(unit_, kAudioUnitProperty_SetRenderCallback, kAudioUnitScope_Input, 0, &callback, sizeof callback);
        if (status == noErr && channels > 2) {
            AudioChannelLayout layout{};
            layout.mChannelLayoutTag = channels == 6 ? kAudioChannelLayoutTag_MPEG_5_1_A : channels == 8 ? kAudioChannelLayoutTag_MPEG_7_1_C : 0;
            // Refused by a route without places of its own (a USB interface): channel for channel then.
            if (layout.mChannelLayoutTag) AudioUnitSetProperty(unit_, kAudioUnitProperty_AudioChannelLayout, kAudioUnitScope_Input, 0, &layout, sizeof layout);
        }
        if (status == noErr) status = AudioUnitInitialize(unit_);
        if (status != noErr) {
            NSLog(@"Output: no unit at %d Hz, %d channels: %d", rate, channels, static_cast<int>(status));
            AudioComponentInstanceDispose(unit_);
            unit_ = nullptr;
            return false;
        }
        rate_ = rate;
        channels_ = channels;
        latencyAskedNs_ = 0;
        mixer_.setOutput(rate, channels);
        return true;
    }

    OSStatus startUnit() {
#if TARGET_OS_SIMULATOR
        if (SilentUnit::wanted()) { silent_.start(AURenderCallbackStruct{render, this}); return noErr; }
#endif
        return AudioOutputUnitStart(unit_);
    }

    void stopUnit() {
#if TARGET_OS_SIMULATOR
        if (SilentUnit::wanted()) { silent_.stop(); return; }
#endif
        AudioOutputUnitStop(unit_);
    }

    /** Gives a stopped unit back to iOS. One of a sound server that has [died] is only dropped. */
    void letGo(bool died = false) {
#if TARGET_OS_SIMULATOR
        if (SilentUnit::wanted()) { silent_.stop(); unit_ = nullptr; return; }
#endif
        if (!died) AudioUnitUninitialize(unit_);
        AudioComponentInstanceDispose(unit_);
        unit_ = nullptr;
    }

    void dispose() {
        if (!unit_) return;
        stopUnit();
        letGo();
        running_ = false;
    }

    void rebuild() {
        const bool was = running_;
        dispose();
        const bool made = build();
        if (was && !(made && start())) tryAgain();
    }

    /** iOS refused an output that is wanted (a route just changing, say): asked again for some seconds. */
    void tryAgain() {
        if (trying_) return;
        trying_ = true;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 500 * NSEC_PER_MSEC), queue_, ^{
            std::lock_guard<std::mutex> l(lock_);
            trying_ = false;
            if (running_ || interrupted_ || !due()) { tries_ = 0; return; }
            if (start()) { tries_ = 0; watch(); }
            else if (++tries_ < 20) tryAgain();
            else tries_ = 0;
        });
    }

    /** Whether a voice is playing, or would be if the unit ran. */
    bool due() const {
        for (const Handle *h : handles_) if (h->voice.playing() && h->voice.wanted()) return true;
        return false;
    }

    bool start() {
        if (unit_ && changed()) dispose();
        if (!unit_ && !build()) return false;
        if (running_) return true;
        OSStatus status = startUnit();
        if (status != noErr) {
            // The session was another's a moment ago.
            [AVAudioSession.sharedInstance setActive:YES error:nil];
            status = startUnit();
        }
        if (status != noErr) NSLog(@"Output: not started: %d", static_cast<int>(status));
        running_ = status == noErr;
        resting_ = false;
        return running_;
    }

    void restSoon() {
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 400 * NSEC_PER_MSEC), queue_, ^{ rest(); });
    }

    /** Stops the unit when nothing is to be heard, so a silent app costs no power. */
    void rest() {
        std::lock_guard<std::mutex> l(lock_);
        if (!running_ || mixer_.wanted() || nowNs() < awakeUntilNs_) return;
        stopUnit();
        running_ = false;
        resting_ = true;
    }

    /** A sound that ends by itself (a click, the last song) tells nobody: looked at now and then. */
    void watch() {
        if (watching_) return;
        watching_ = true;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 5 * NSEC_PER_SEC), queue_, ^{
            rest();
            std::lock_guard<std::mutex> l(lock_);
            watching_ = false;
            if (running_) watch();
        });
    }

    void interrupted(bool began) {
        std::lock_guard<std::mutex> l(lock_);
        interrupted_ = began;
        if (began) {
            // iOS has stopped the unit itself.
            if (unit_) stopUnit();
            running_ = false;
        } else if (due()) {
            // Not for a voice that was paused meanwhile: the session may be another app's now.
            [AVAudioSession.sharedInstance setActive:YES error:nil];
            if (start()) watch(); else tryAgain();
        }
    }

    void routeChanged(bool device) {
        std::lock_guard<std::mutex> l(lock_);
        latencyAskedNs_ = 0;
        // Another device may be wider. Not at every change: our own asking may be told as one.
        if (device) askedChannels_ = 0;
        ask();
    }

    /** iOS's audio server ended and began again: every unit of the old one is dead. */
    void servicesReset() {
        std::lock_guard<std::mutex> l(lock_);
        if (unit_) letGo(true);
        running_ = false;
        askedRate_ = 0;
        askedBlock_ = 0;
        askedChannels_ = 0;
        rate_ = 0;
        ask();
        if (due()) {
            AVAudioSession *session = AVAudioSession.sharedInstance;
            [session setCategory:AVAudioSessionCategoryPlayback error:nil];
            [session setActive:YES error:nil];
            if (start()) watch(); else tryAgain();
        }
    }

    static OSStatus render(void *context, AudioUnitRenderActionFlags *, const AudioTimeStamp *time, UInt32, UInt32 frames, AudioBufferList *data) {
        auto *self = static_cast<Output *>(context);
        const int64_t now = nowNs();
        if (time && (time->mFlags & kAudioTimeStampHostTimeValid)) {
            const int64_t lead = hostNs(time->mHostTime) - now;
            if (lead > 0 && lead < 1000000000) {
                // The callback comes a little early or late; the hardware's clock does not.
                const int64_t old = self->leadNs_.load(std::memory_order_relaxed);
                self->leadNs_.store(old == 0 ? lead : old + (lead - old) / 16, std::memory_order_relaxed);
            }
        }
        float *planes[trout::kMaxOutputs];
        int count = 0;
        for (UInt32 i = 0; i < data->mNumberBuffers && count < trout::kMaxOutputs; i++) planes[count++] = static_cast<float *>(data->mBuffers[i].mData);
        // Eight channels of ours have the pair behind before the pair beside; Apple's 7.1 has them the other way.
        if (count == 8) { std::swap(planes[4], planes[6]); std::swap(planes[5], planes[7]); }
        self->mixer_.render(planes, count, static_cast<int>(frames), now);
        return noErr;
    }

    static constexpr UInt32 kMostFrames = 4096;  // what iOS asks for with the screen off

    std::mutex lock_;
    dispatch_queue_t queue_;
    Mixer mixer_;
    std::vector<Handle *> handles_;
    AudioUnit unit_ = nullptr;
#if TARGET_OS_SIMULATOR
    SilentUnit silent_;
#endif
    std::atomic<bool> running_{false}, resting_{false};
    bool watching_ = false, interrupted_ = false, trying_ = false;
    int tries_ = 0;
    int64_t awakeUntilNs_ = 0;
    int rate_ = 0, channels_ = 0;
    int askedRate_ = 0;
    double askedBlock_ = 0;
    NSInteger askedChannels_ = 0;
    int64_t latencyAskedNs_ = 0, routeNs_ = 0;
    std::atomic<int64_t> leadNs_{0};
};

Handle *at(jlong handle) { return reinterpret_cast<Handle *>(static_cast<intptr_t>(handle)); }

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeOpen(JNIEnv *, jobject, jint rate, jint channels, jint bufferFrames, jboolean follows, jboolean quick) {
    if (rate <= 0 || channels <= 0 || channels > trout::kMaxChannels || bufferFrames <= 0) return 0;
    return static_cast<jlong>(reinterpret_cast<intptr_t>(
        Output::shared().open(rate, channels, static_cast<size_t>(bufferFrames), follows == JNI_TRUE, quick == JNI_TRUE)));
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeRelease(JNIEnv *, jobject, jlong handle) {
    if (handle) Output::shared().release(at(handle));
}

// The frames taken. offset is in bytes.
JNIEXPORT jint JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeWrite(JNIEnv *env, jobject, jlong handle, jobject buffer, jint offset, jint frames, jboolean isFloat) {
    const auto *data = static_cast<const uint8_t *>(env->GetDirectBufferAddress(buffer));
    if (!handle || !data || frames <= 0) return 0;
    const size_t n = at(handle)->voice.write(data + offset, static_cast<size_t>(frames), isFloat == JNI_TRUE);
    if (n > 0 && at(handle)->voice.playing()) Output::shared().wake();
    return static_cast<jint>(n);
}

// offset is in samples.
JNIEXPORT jint JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeWriteFloats(JNIEnv *env, jobject, jlong handle, jfloatArray samples, jint offset, jint frames) {
    if (!handle || !samples || frames <= 0) return 0;
    jfloat *data = env->GetFloatArrayElements(samples, nullptr);
    const size_t n = at(handle)->voice.write(data + offset, static_cast<size_t>(frames), true);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
    return static_cast<jint>(n);
}

JNIEXPORT jint JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeWriteShorts(JNIEnv *env, jobject, jlong handle, jshortArray samples, jint offset, jint frames) {
    if (!handle || !samples || frames <= 0) return 0;
    jshort *data = env->GetShortArrayElements(samples, nullptr);
    const size_t n = at(handle)->voice.write(data + offset, static_cast<size_t>(frames), false);
    env->ReleaseShortArrayElements(samples, data, JNI_ABORT);
    return static_cast<jint>(n);
}

JNIEXPORT jboolean JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativePlay(JNIEnv *, jobject, jlong handle) {
    return handle && Output::shared().play(at(handle)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeKeepAwake(JNIEnv *, jobject, jint ms) { Output::shared().keepAwake(ms); }

JNIEXPORT void JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativePause(JNIEnv *, jobject, jlong handle) {
    if (handle) Output::shared().pause(at(handle));
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeFlush(JNIEnv *, jobject, jlong handle) {
    if (handle) at(handle)->voice.flush();
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeDrain(JNIEnv *, jobject, jlong handle) {
    if (handle) at(handle)->voice.drain();
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeVolume(JNIEnv *, jobject, jlong handle, jfloat volume) {
    if (handle) at(handle)->voice.setVolume(volume);
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeRate(JNIEnv *, jobject, jlong handle, jint rate) {
    if (handle) at(handle)->voice.setRate(rate);
}

JNIEXPORT jlong JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativePlayed(JNIEnv *, jobject, jlong handle) {
    return handle ? static_cast<jlong>(at(handle)->voice.played(nowNs())) : 0;
}

JNIEXPORT jlong JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativePending(JNIEnv *, jobject, jlong handle) {
    return handle ? static_cast<jlong>(at(handle)->voice.pending()) : 0;
}

JNIEXPORT jlong JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeLatencyUs(JNIEnv *, jobject, jlong handle) {
    return handle ? static_cast<jlong>(Output::shared().latencyUs()) : 0;
}

JNIEXPORT jint JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeUnderruns(JNIEnv *, jobject, jlong handle) {
    return handle ? at(handle)->voice.underruns() : 0;
}

JNIEXPORT jint JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeHardwareRate(JNIEnv *, jobject) {
    return Output::shared().hardwareRate();
}

// callback: the address of a void(float), called on any thread for as long as the app lives.
JNIEXPORT void JNICALL
Java_tf_tryptify_media_output_NativeOutput_nativeWatchVolume(JNIEnv *, jobject, jlong callback) {
    static TRVolumeWatch *watch = nil;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        watch = [[TRVolumeWatch alloc] init];
        watch.told = reinterpret_cast<void (*)(float)>(static_cast<intptr_t>(callback));
        [AVAudioSession.sharedInstance addObserver:watch forKeyPath:@"outputVolume" options:NSKeyValueObservingOptionNew context:nullptr];
    });
}

}  // extern "C"

#endif  // __APPLE__
