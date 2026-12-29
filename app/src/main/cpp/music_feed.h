#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <vector>

#include "dsp/util/finite.h"

/**
 * The song on its way to MilkDrop: what a preset hears, and when.
 *
 * It arrives in whatever pieces the decoder makes, some 90 ms at once for a
 * FLAC, at the song's own rate and width. projectM keeps the newest 576 samples
 * it is given and reads the beat off them, so handed the pieces as they came it
 * heard the last 13 ms of each and nothing of the rest: most kicks were missed,
 * and at 192 kHz its "bass" reached 16 kHz. Here the pieces are
 *
 *  - folded to stereo at 44 to 48 kHz, whatever the song is;
 *  - let out at the speed they are played, a frame's worth a frame ([Advance]);
 *  - split into bass, mid and treble by filters that hear every sample; and
 *  - levelled slowly, so a quiet song and a loud one both move the picture and
 *    the hits inside a song keep their height.
 *
 * One thread, the render thread, under the engine's lock. No Android and no GL:
 * tests/music_feed_test.cpp runs it against projectM's own analysis.
 */
class MusicFeed {
public:
    /** How loud each band is now: positive, on a scale of its own, so only against itself. */
    struct Bands {
        float bass = 0.0f;
        float mid = 0.0f;
        float treble = 0.0f;
    };

    /** [count] interleaved samples of [channels] at [rate]. */
    void Push(const float* data, size_t count, int channels, int rate) {
        if (data == nullptr || channels < 1 || rate < 1 || count < static_cast<size_t>(channels)) {
            return;
        }
        const int step = std::max(1, static_cast<int>(std::lround(rate / 48000.0)));
        if (rate != song_rate_ || channels != channels_) {
            song_rate_ = rate;
            channels_ = channels;
            step_ = step;
            gathered_ = 0;
            SetRate(static_cast<float>(rate) / static_cast<float>(step));
        }
        const size_t frames = count / channels;
        for (size_t i = 0; i < frames; ++i) {
            Gather(data + i * channels);
        }
        // Whatever is held past this is from a burst (a song starting fills the
        // player's whole buffer at once), and the newest of it is what is wanted.
        const size_t most = static_cast<size_t>(rate_ * kMostHeld);
        if (Held() > most) {
            read_ = queue_.size() / 2 - most;
        }
    }

    /**
     * Lets out what was played in the last [seconds] and measures it. Returns
     * the stereo samples let out, for projectM's waveform, levelled; [frames]
     * says how many there are.
     */
    const float* Advance(double seconds, size_t& frames) {
        frames = 0;
        if (rate_ <= 0.0f) {
            return nullptr;
        }
        // Back from a pause or a hitch: that long has not been played to anyone.
        seconds = std::min(std::max(seconds, 0.0), 0.1);
        owed_ += seconds * rate_;
        size_t take = std::min(static_cast<size_t>(owed_), Held());
        // Nothing left to let out is not a debt: the next piece starts the
        // clock again, and so sets how far behind the pieces this runs.
        owed_ = take < static_cast<size_t>(owed_) ? 0.0 : owed_ - static_cast<double>(take);

        out_.resize(take * 2);
        for (size_t i = 0; i < take; ++i) {
            const float left = queue_[(read_ + i) * 2];
            const float right = queue_[(read_ + i) * 2 + 1];
            Measure(left, right);
            const float gain = Level(left, right);
            out_[i * 2] = std::tanh(left * gain);
            out_[i * 2 + 1] = std::tanh(right * gain);
        }
        read_ += take;
        Compact();
        TrimLag(seconds);
        frames = take;
        return out_.data();
    }

    /** 0 to 100 from Settings: how far the bands swing. 50 is as shipped, each 50 doubles or halves it. */
    void SetSensitivity(int percent) {
        swing_ = kSwing * std::pow(2.0f, (static_cast<float>(std::min(std::max(percent, 0), 100)) - 50.0f) / 50.0f);
    }

    Bands Levels() const {
        return {Swung(power_[0]), Swung(power_[1]), Swung(power_[2])};
    }

private:
    /** Seconds held at most. */
    static constexpr float kMostHeld = 0.25f;
    /** The RMS a song is brought to. */
    static constexpr float kTargetRms = 0.18f;
    /**
     * A band's level as projectM sees it is its amplitude to this power. Its
     * presets were made for bands so wide that they hardly moved from their
     * average; a real bass band drops to nothing between kicks.
     */
    static constexpr float kSwing = 0.6f;

    /** A second-order filter, transposed direct form II. */
    struct Biquad {
        double b0 = 0, b1 = 0, b2 = 0, a1 = 0, a2 = 0, z1 = 0, z2 = 0;

        void Set(bool high, double hz, double rate) {
            const double w = 2.0 * 3.14159265358979323846 * std::min(hz, rate * 0.45) / rate;
            const double c = std::cos(w), alpha = std::sin(w) / (2.0 * 0.70710678);
            const double a0 = 1.0 + alpha;
            b1 = (high ? -(1.0 + c) : 1.0 - c) / a0;
            b0 = b2 = std::fabs(b1) / 2.0;
            a1 = -2.0 * c / a0;
            a2 = (1.0 - alpha) / a0;
            z1 = z2 = 0.0;
        }

        double Run(double x) {
            const double y = b0 * x + z1;
            z1 = b1 * x - a1 * y + z2;
            z2 = b2 * x - a2 * y;
            return y;
        }
    };

    size_t Held() const { return queue_.size() / 2 - read_; }

    float Swung(float power) const {
        // x^(p/2) of a power is x^p of its amplitude. The scale only keeps it
        // clear of the smallest average projectM will divide by.
        return 100.0f * std::pow(std::max(power, 0.0f), swing_ * 0.5f);
    }

    void SetRate(float rate) {
        rate_ = rate;
        queue_.clear();
        read_ = 0;
        owed_ = 0.0;
        // Kick and bass line; voices and most instruments; cymbals and air.
        low_[0].Set(true, 30.0, rate);
        low_[1].Set(false, 160.0, rate);
        low_[2].Set(false, 160.0, rate);
        mid_[0].Set(true, 300.0, rate);
        mid_[1].Set(false, 3500.0, rate);
        high_[0].Set(true, 5000.0, rate);
        high_[1].Set(true, 5000.0, rate);
        // Up fast enough to land on the hit, down slowly enough not to follow
        // each wave of a 40 Hz note.
        rise_ = {Slew(0.006f), Slew(0.003f), Slew(0.002f)};
        fall_ = {Slew(0.060f), Slew(0.045f), Slew(0.035f)};
        loud_up_ = Slew(1.5f);
        loud_down_ = Slew(5.0f);
    }

    float Slew(float seconds) const { return 1.0f - std::exp(-1.0f / (seconds * rate_)); }

    /** One frame at the song's rate and width, averaged into one of ours. */
    void Gather(const float* frame) {
        float left = Clean(frame[0]);
        float right = channels_ > 1 ? Clean(frame[1]) : left;
        for (int c = 2; c < channels_; ++c) {
            // Centre and LFE to both sides, the rest in left and right pairs.
            const float x = Clean(frame[c]) * 0.7f;
            if (c < 4 || c % 2 == 0) left += x;
            if (c < 4 || c % 2 == 1) right += x;
        }
        sum_[0] += left;
        sum_[1] += right;
        if (++gathered_ < step_) {
            return;
        }
        queue_.push_back(sum_[0] / static_cast<float>(step_));
        queue_.push_back(sum_[1] / static_cast<float>(step_));
        sum_ = {0.0f, 0.0f};
        gathered_ = 0;
    }

    /** One bad sample would stay in the filters for good. */
    static float Clean(float x) { return dspIsFinite(x) ? std::min(std::max(x, -4.0f), 4.0f) : 0.0f; }

    /** Both sides: a kick panned right is as much a kick. */
    void Measure(float left, float right) {
        const double x = (left + right) * 0.5;
        const double bass = low_[2].Run(low_[1].Run(low_[0].Run(x)));
        const double mid = mid_[1].Run(mid_[0].Run(x));
        const double treble = high_[1].Run(high_[0].Run(x));
        const std::array<double, 3> band{bass, mid, treble};
        for (size_t b = 0; b < band.size(); ++b) {
            const float now = static_cast<float>(band[b] * band[b]);
            power_[b] += (now - power_[b]) * (now > power_[b] ? rise_[b] : fall_[b]);
        }
    }

    /** The gain for this sample, from seconds of the song and never from the hit in it. */
    float Level(float left, float right) {
        const float now = (left * left + right * right) * 0.5f;
        if (now > 1e-7f) {
            // The first second is taken as it comes, so a song does not start faint or shouting.
            ++heard_;
            const float opening = 1.0f / static_cast<float>(heard_);
            const float slow = now > loud_ ? loud_up_ : loud_down_;
            loud_ += (now - loud_) * std::max(static_cast<float>(heard_) < rate_ ? opening : 0.0f, slow);
        }
        const float rms = std::sqrt(loud_);
        return rms > 0.001f ? std::min(std::max(kTargetRms / rms, 0.5f), 6.0f) : 1.0f;
    }

    void Compact() {
        if (read_ < 8192) {
            return;
        }
        queue_.erase(queue_.begin(), queue_.begin() + static_cast<std::ptrdiff_t>(read_ * 2));
        read_ = 0;
    }

    /**
     * What is still held when the next piece arrives is lag and nothing else:
     * left by a burst, or by the player's clock running a little fast. Twice a
     * second all but a sliver of it is skipped.
     */
    void TrimLag(double seconds) {
        least_ = std::min(least_, Held());
        since_trim_ += seconds;
        if (since_trim_ < 0.5) {
            return;
        }
        const auto sliver = static_cast<size_t>(rate_ * 0.005f);
        if (least_ > sliver * 4) {
            read_ += least_ - sliver;
        }
        least_ = SIZE_MAX;
        since_trim_ = 0.0;
    }

    int song_rate_ = 0;
    int channels_ = 0;
    int step_ = 1;
    int gathered_ = 0;
    std::array<float, 2> sum_{};
    float rate_ = 0.0f;

    /** Stereo frames waiting, from [read_] on. */
    std::vector<float> queue_;
    size_t read_ = 0;
    double owed_ = 0.0;
    size_t least_ = SIZE_MAX;
    double since_trim_ = 0.0;
    std::vector<float> out_;

    std::array<Biquad, 3> low_;
    std::array<Biquad, 2> mid_;
    std::array<Biquad, 2> high_;
    std::array<float, 3> rise_{};
    std::array<float, 3> fall_{};
    std::array<float, 3> power_{};
    float swing_ = kSwing;

    float loud_ = 0.0f;
    float loud_up_ = 0.0f;
    float loud_down_ = 0.0f;
    uint64_t heard_ = 0;
};
