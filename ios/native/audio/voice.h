// One sound on its way out: a ring one thread fills and the audio thread
// empties, with what turns it into what the phone's output takes (rate,
// channels, volume).
//
// The audio thread only ever calls render(). It never waits, allocates or
// frees: where another thread has the voice for a moment (a flush, a new
// output), render() gives silence for that block instead.
#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <vector>

namespace trout {

constexpr int kMaxChannels = 32, kMaxOutputs = 8;

/** A windowed-sinc filter bank for one pair of rates. */
struct Filter {
    int half = 0;        // samples on each side
    int phases = 0;
    bool exact = false;  // every place the output asks for is a phase of its own
    std::vector<float> taps;  // (phases + 1) * 2 * half
    int64_t up = 1, down = 1;  // the output's rate over the input's, in lowest terms
    static std::shared_ptr<const Filter> make(int from, int to);
};

class Voice {
public:
    Voice(int rate, int channels, size_t bufferFrames);

    // ---- one writer's thread
    /** Frames taken, from none to all. [isFloat]: else 16-bit. */
    size_t write(const void *frames, size_t count, bool isFloat);
    void drain() { drained_.store(true, std::memory_order_release); }

    // ---- any thread but the audio's
    void play() { playing_.store(true, std::memory_order_release); }
    /** Fades out over some ms; [silent] says when it is over. */
    void pause() { playing_.store(false, std::memory_order_release); }
    void flush();
    void setVolume(float v) { volume_.store(v, std::memory_order_relaxed); }
    /** Plays at another rate from here on (AudioTrack.setPlaybackRate). */
    void setRate(int rate);
    /** What the output is now. Not while it is running without this voice's lock: it takes it. */
    void setOutput(int rate, int channels);

    bool playing() const { return playing_.load(std::memory_order_acquire); }
    /** Nothing of it is heard: paused and faded out, or run dry. */
    bool silent() const { return silent_.load(std::memory_order_acquire); }
    /** There is, or may yet be, something to hear: not paused, and not played to its end. */
    bool wanted() const { return !silent() || (playing() && !(drained_.load(std::memory_order_acquire) && pending() == 0)); }
    int rate() const { return rate_.load(std::memory_order_relaxed); }
    int channels() const { return channels_; }
    /** Frames gone since the last flush, at [nowNs] (between two callbacks it is reckoned). */
    int64_t played(int64_t nowNs) const;
    int64_t pending() const;
    int underruns() const { return underruns_.load(std::memory_order_relaxed); }

    // ---- the audio thread
    /** Adds [frames] to the planes [out]. [nowNs]: when the callback was called. */
    void render(float *const *out, int outputs, int frames, int64_t nowNs);

private:
    class Hold {
    public:
        explicit Hold(Voice &v);
        ~Hold() { v_.busy_.clear(std::memory_order_release); }
    private:
        Voice &v_;
    };

    int produce(int frames);
    void prepareMix(int outputs);
    void publish(int64_t before, int64_t frames, int64_t nowNs);

    const int channels_;
    std::atomic<int> rate_;
    const size_t capacity_;   // frames in the ring, a power of two
    const size_t limit_;      // frames write() holds before it refuses
    std::vector<float> ring_;
    // Frames written and played since the voice was made; they only grow.
    std::atomic<uint64_t> head_{0}, tail_{0};
    std::atomic<uint64_t> origin_{0};  // tail_ at the last flush

    std::atomic<bool> playing_{false}, drained_{false}, silent_{true};
    std::atomic<float> volume_{1.f};
    std::atomic<int> underruns_{0};
    std::atomic_flag busy_ = ATOMIC_FLAG_INIT;

    // Played, for played(): written by the audio thread alone, read again if it changed meanwhile.
    std::atomic<uint32_t> mark_{0};
    std::atomic<int64_t> markFrom_{0}, markFrames_{0}, markNs_{0};

    // The audio thread's, or whoever holds busy_.
    std::shared_ptr<const Filter> filter_;
    int outRate_ = 0, outputs_ = 0;
    int64_t phase_ = 0;         // of filter_->up, past tail_
    float gate_ = 0.f, gain_ = 1.f;
    bool started_ = false, dry_ = true;
    float last_[kMaxOutputs] = {}, tailGain_ = 0.f;
    float matrix_[kMaxOutputs][kMaxChannels] = {};
    std::vector<float> work_, made_;
};

/** The voices heard together, and the lock-free way in and out of that list. */
class Mixer {
public:
    static constexpr int kSlots = 24;
    bool add(Voice *voice);
    /** Once back, the audio thread no longer knows [voice]. */
    void remove(Voice *voice);
    /** Whether any voice has something to hear, or may yet. */
    bool wanted() const;
    void setOutput(int rate, int channels);
    void render(float *const *out, int outputs, int frames, int64_t nowNs);

private:
    std::atomic<Voice *> slots_[kSlots] = {};
    std::atomic_flag busy_ = ATOMIC_FLAG_INIT;
};

}  // namespace trout
