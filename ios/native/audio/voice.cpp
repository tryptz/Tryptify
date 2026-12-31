#include "voice.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <mutex>
#include <numeric>
#include <thread>

namespace trout {

namespace {

constexpr int kBlock = 256;         // output frames made at a time
constexpr float kGateSeconds = 0.005f, kGainSeconds = 0.010f;
constexpr int kMostPhases = 1024;
constexpr double kMostRatio = 18;   // input frames per output frame

double bessel(double x) {
    double sum = 1, term = 1;
    for (int k = 1; k < 60; k++) {
        term *= (x / 2 / k) * (x / 2 / k);
        sum += term;
        if (term < sum * 1e-17) break;
    }
    return sum;
}

size_t powerOfTwo(size_t n) {
    size_t p = 1;
    while (p < n) p <<= 1;
    return p;
}

/** Samples a filter reaches to each side at most, so the ring always keeps that much of what was played. */
constexpr size_t kReach = 1024;

}  // namespace

static std::shared_ptr<const Filter> compute(int from, int to);

std::shared_ptr<const Filter> Filter::make(int from, int to) {
    if (from == to || from <= 0 || to <= 0) return nullptr;
    // Making one takes some ms, and a game's clicks ask for the same one several times a second.
    struct Kept { int from, to; std::shared_ptr<const Filter> filter; };
    static std::mutex lock;
    static std::vector<Kept> kept;
    std::lock_guard<std::mutex> l(lock);
    for (size_t i = 0; i < kept.size(); i++) {
        if (kept[i].from != from || kept[i].to != to) continue;
        std::rotate(kept.begin(), kept.begin() + static_cast<std::ptrdiff_t>(i), kept.begin() + static_cast<std::ptrdiff_t>(i) + 1);
        return kept.front().filter;
    }
    kept.insert(kept.begin(), {from, to, compute(from, to)});
    if (kept.size() > 6) kept.pop_back();
    return kept.front().filter;
}

static std::shared_ptr<const Filter> compute(int from, int to) {
    auto f = std::make_shared<Filter>();
    const int64_t g = std::gcd(static_cast<int64_t>(from), static_cast<int64_t>(to));
    f->up = to / g;
    f->down = from / g;
    f->exact = f->up <= kMostPhases;
    f->phases = f->exact ? static_cast<int>(f->up) : kMostPhases;
    // Going down in rate, the filter closes in proportion and grows as long.
    const double ratio = std::max(1.0, static_cast<double>(from) / to);
    f->half = std::min(static_cast<int>(kReach) - 2, static_cast<int>(std::ceil(48 * ratio)));
    const double cutoff = 0.97 / ratio, beta = 11.0, window = bessel(beta);
    const int n = 2 * f->half;
    f->taps.resize(static_cast<size_t>(f->phases + 1) * static_cast<size_t>(n));
    for (int p = 0; p <= f->phases; p++) {
        float *row = f->taps.data() + static_cast<size_t>(p) * static_cast<size_t>(n);
        const double at = static_cast<double>(p) / f->phases;
        double sum = 0;
        std::vector<double> t(static_cast<size_t>(n));
        for (int i = 0; i < n; i++) {
            const double x = i - (f->half - 1) - at;
            const double y = x / f->half;
            const double w = std::abs(y) < 1 ? bessel(beta * std::sqrt(1 - y * y)) / window : 0;
            const double s = std::abs(x) < 1e-12 ? 1 : std::sin(M_PI * cutoff * x) / (M_PI * cutoff * x);
            t[static_cast<size_t>(i)] = s * w;
            sum += t[static_cast<size_t>(i)];
        }
        // Each phase passes a steady level as it is.
        for (int i = 0; i < n; i++) row[i] = static_cast<float>(t[static_cast<size_t>(i)] / sum);
    }
    return f;
}

// ---- Voice

Voice::Hold::Hold(Voice &v) : v_(v) {
    while (v_.busy_.test_and_set(std::memory_order_acquire)) std::this_thread::yield();
}

Voice::Voice(int rate, int channels, size_t bufferFrames)
    : channels_(std::min(std::max(1, channels), kMaxChannels)), rate_(rate),
      capacity_(powerOfTwo(std::max<size_t>(bufferFrames, 64) + 2 * kReach)), limit_(std::max<size_t>(bufferFrames, 64)) {
    ring_.assign(capacity_ * static_cast<size_t>(channels_), 0.f);
    work_.assign(static_cast<size_t>(kBlock * kMostRatio) + 2 * kReach + 8, 0.f);
    made_.assign(static_cast<size_t>(kBlock) * static_cast<size_t>(channels_), 0.f);
}

size_t Voice::write(const void *frames, size_t count, bool isFloat) {
    const uint64_t head = head_.load(std::memory_order_relaxed), tail = tail_.load(std::memory_order_acquire);
    const auto held = static_cast<size_t>(head - tail);
    const size_t n = std::min(count, limit_ > held ? limit_ - held : 0);
    if (n == 0) return 0;
    drained_.store(false, std::memory_order_release);
    const auto ch = static_cast<size_t>(channels_);
    size_t done = 0;
    while (done < n) {
        const size_t at = static_cast<size_t>(head + done) & (capacity_ - 1);
        const size_t part = std::min(n - done, capacity_ - at);
        float *to = ring_.data() + at * ch;
        if (isFloat) {
            std::memcpy(to, static_cast<const float *>(frames) + done * ch, part * ch * sizeof(float));
        } else {
            const auto *from = static_cast<const int16_t *>(frames) + done * ch;
            for (size_t i = 0; i < part * ch; i++) to[i] = static_cast<float>(from[i]) * (1.f / 32768.f);
        }
        done += part;
    }
    head_.store(head + n, std::memory_order_release);
    return n;
}

void Voice::flush() {
    Hold hold(*this);
    const uint64_t head = head_.load(std::memory_order_acquire);
    tail_.store(head, std::memory_order_release);
    origin_.store(head, std::memory_order_release);
    drained_.store(false, std::memory_order_release);
    phase_ = 0;
    gate_ = 0.f;
    tailGain_ = 1.f;  // what was sounding fades, instead of stopping dead
    started_ = false;
    dry_ = true;
    publish(0, 0, 0);
}

void Voice::setRate(int rate) {
    if (rate <= 0) return;
    int out;
    { Hold hold(*this); out = outRate_; }
    auto filter = Filter::make(rate, out);
    Hold hold(*this);
    filter_.swap(filter);  // the old one is freed after the lock is let go
    phase_ = 0;
    rate_.store(rate, std::memory_order_relaxed);
}

void Voice::setOutput(int rate, int channels) {
    auto filter = Filter::make(rate_.load(std::memory_order_relaxed), rate);
    Hold hold(*this);
    if (outRate_ != rate) {
        filter_.swap(filter);
        phase_ = 0;
        outRate_ = rate;
    }
    if (outputs_ != channels) {
        prepareMix(channels);
        std::fill(last_, last_ + kMaxOutputs, 0.f);
    }
}

/** How much of each of ours goes to each of the output's. Ours are in Android's order. */
void Voice::prepareMix(int outputs) {
    outputs_ = outputs;
    const int in = channels_, out = std::min(outputs, kMaxOutputs);
    std::memset(matrix_, 0, sizeof matrix_);
    if (out <= 0) return;
    if (in == 1) {
        matrix_[0][0] = 1;
        if (out > 1) matrix_[1][0] = 1;
        return;
    }
    if (in == 2 && out == 1) {
        matrix_[0][0] = matrix_[0][1] = 0.5f;
        return;
    }
    if (in <= out) {
        for (int c = 0; c < in; c++) matrix_[c][c] = 1;
        return;
    }
    if (in > 6 && out >= 6) {
        // A 5.1 output: what is beside and above goes to the pair behind.
        for (int c = 0; c < 6; c++) matrix_[c][c] = 1;
        if (in == 7) {
            matrix_[4][4] = matrix_[5][4] = 0.70710678f;
            matrix_[5][5] = 0;
            matrix_[4][5] = matrix_[5][6] = 1;
        } else {
            for (int c = 6; c < in; c++) matrix_[(c & 1) ? 5 : 4][c] = 0.70710678f;
        }
        return;
    }
    // Two channels, folded as ITU-R BS.775 does; the LFE is left out.
    float left[kMaxChannels] = {}, right[kMaxChannels] = {};
    const bool centre = in != 4, lfe = in >= 6;
    left[0] = right[1] = 1;
    int c = 2;
    if (centre) { left[c] = right[c] = 0.70710678f; c++; }
    if (lfe) c++;
    if (in == 7) { left[c] = right[c] = 0.5f; c++; }
    for (bool isLeft = true; c < in; c++, isLeft = !isLeft) (isLeft ? left : right)[c] = c < 8 ? 0.70710678f : 0.5f;
    for (int k = 0; k < in; k++) {
        // 3 dB down, so a full mix seldom clips.
        matrix_[0][k] = left[k] * 0.70710678f;
        if (out > 1) matrix_[1][k] = right[k] * 0.70710678f;
    }
    if (out == 1) for (int k = 0; k < in; k++) matrix_[0][k] = (left[k] + right[k]) * 0.5f * 0.70710678f;
}

void Voice::publish(int64_t before, int64_t frames, int64_t nowNs) {
    const uint32_t mark = mark_.load(std::memory_order_relaxed);
    mark_.store(mark + 1, std::memory_order_relaxed);
    std::atomic_thread_fence(std::memory_order_release);
    markFrom_.store(before, std::memory_order_relaxed);
    markFrames_.store(frames, std::memory_order_relaxed);
    markNs_.store(nowNs, std::memory_order_relaxed);
    mark_.store(mark + 2, std::memory_order_release);
}

int64_t Voice::played(int64_t nowNs) const {
    int64_t from, frames, ns;
    while (true) {
        const uint32_t a = mark_.load(std::memory_order_acquire);
        from = markFrom_.load(std::memory_order_relaxed);
        frames = markFrames_.load(std::memory_order_relaxed);
        ns = markNs_.load(std::memory_order_relaxed);
        std::atomic_thread_fence(std::memory_order_acquire);
        if (!(a & 1) && mark_.load(std::memory_order_relaxed) == a) break;
        std::this_thread::yield();
    }
    if (frames <= 0) return from;
    const double since = static_cast<double>(std::max<int64_t>(0, nowNs - ns)) * rate_.load(std::memory_order_relaxed) / 1e9;
    return from + std::min(frames, static_cast<int64_t>(since));
}

int64_t Voice::pending() const {
    const uint64_t tail = tail_.load(std::memory_order_acquire), head = head_.load(std::memory_order_acquire);
    return head > tail ? static_cast<int64_t>(head - tail) : 0;
}

/** Up to [frames] at the output's rate into made_, our channels, side by side. Fewer when the ring runs dry. */
int Voice::produce(int frames) {
    const uint64_t head = head_.load(std::memory_order_acquire);
    uint64_t tail = tail_.load(std::memory_order_relaxed);
    const auto ch = static_cast<size_t>(channels_);
    const size_t mask = capacity_ - 1;
    const Filter *f = filter_.get();
    if (!f) {
        const int n = static_cast<int>(std::min<uint64_t>(static_cast<uint64_t>(frames), head - tail));
        for (int i = 0; i < n; i++) std::memcpy(made_.data() + static_cast<size_t>(i) * ch, ring_.data() + (static_cast<size_t>(tail + static_cast<uint64_t>(i)) & mask) * ch, ch * sizeof(float));
        tail_.store(tail + static_cast<uint64_t>(n), std::memory_order_release);
        return n;
    }
    const bool drained = drained_.load(std::memory_order_acquire);
    const int half = f->half, width = 2 * half;
    // How many can be made: each needs [half] frames ahead of it, or the known end.
    const uint64_t reach = drained ? head : head > static_cast<uint64_t>(half) ? head - static_cast<uint64_t>(half) : 0;
    int n = 0;
    if (reach > tail) {
        // tail + (phase + k * down) / up < reach
        const int64_t room = static_cast<int64_t>(reach - tail) * f->up - phase_;
        if (room > 0) n = static_cast<int>(std::min<int64_t>(frames, (room + f->down - 1) / f->down));
    }
    if (n <= 0) return 0;
    const int64_t span = (phase_ + (n - 1) * f->down) / f->up;
    if (static_cast<size_t>(span + width) > work_.size()) return 0;  // a ratio nobody asks for
    const uint64_t origin = origin_.load(std::memory_order_relaxed);
    const auto first = static_cast<int64_t>(tail) - (half - 1);
    for (size_t c = 0; c < ch; c++) {
        for (int64_t i = 0; i < span + width; i++) {
            const int64_t at = first + i;
            // Before the first sound and after the last there is silence.
            work_[static_cast<size_t>(i)] = at < static_cast<int64_t>(origin) || at >= static_cast<int64_t>(head) ? 0.f : ring_[(static_cast<size_t>(at) & mask) * ch + c];
        }
        int64_t phase = phase_;
        for (int k = 0; k < n; k++, phase += f->down) {
            const float *x = work_.data() + phase / f->up;
            const int64_t part = phase % f->up;
            float sum = 0;
            if (f->exact) {
                const float *t = f->taps.data() + static_cast<size_t>(part) * static_cast<size_t>(width);
                for (int i = 0; i < width; i++) sum += x[i] * t[i];
            } else {
                const double place = static_cast<double>(part) * f->phases / static_cast<double>(f->up);
                const auto row = static_cast<size_t>(place);
                const auto between = static_cast<float>(place - static_cast<double>(row));
                const float *t = f->taps.data() + row * static_cast<size_t>(width), *u = t + width;
                for (int i = 0; i < width; i++) sum += x[i] * (t[i] + (u[i] - t[i]) * between);
            }
            made_[static_cast<size_t>(k) * ch + c] = sum;
        }
    }
    const int64_t after = phase_ + n * f->down;
    phase_ = after % f->up;
    tail += static_cast<uint64_t>(after / f->up);
    if (tail > head) tail = head;
    tail_.store(tail, std::memory_order_release);
    return n;
}

void Voice::render(float *const *out, int outputs, int frames, int64_t nowNs) {
    if (busy_.test_and_set(std::memory_order_acquire)) return;
    const uint64_t origin = origin_.load(std::memory_order_relaxed);
    const uint64_t before = tail_.load(std::memory_order_relaxed);
    if (outRate_ > 0 && outputs > 0) {
        const int outs = std::min(outputs, std::min(outputs_, kMaxOutputs));
        const bool playing = playing_.load(std::memory_order_acquire);
        const float goal = volume_.load(std::memory_order_relaxed);
        const float gateStep = 1.f / (kGateSeconds * static_cast<float>(outRate_));
        const float gainStep = 1.f / (kGainSeconds * static_cast<float>(outRate_));
        const auto ch = static_cast<size_t>(channels_);
        int done = 0;
        while (done < frames) {
            const int want = std::min(kBlock, frames - done);
            int n = 0;
            // Paused, it plays on only until it has faded.
            if (playing || gate_ > 0.f) n = produce(playing ? want : std::min(want, static_cast<int>(gate_ / gateStep) + 1));
            for (int i = 0; i < n; i++) {
                gate_ = playing ? std::min(1.f, gate_ + gateStep) : std::max(0.f, gate_ - gateStep);
                if (gain_ < goal) gain_ = std::min(goal, gain_ + gainStep);
                else if (gain_ > goal) gain_ = std::max(goal, gain_ - gainStep);
                const float g = gate_ * gain_;
                const float *from = made_.data() + static_cast<size_t>(i) * ch;
                for (int o = 0; o < outs; o++) {
                    float v = 0;
                    for (size_t c = 0; c < ch; c++) v += matrix_[o][c] * from[c];
                    v *= g;
                    last_[o] = v;
                    out[o][done + i] += v;
                }
            }
            if (n > 0) {
                started_ = true;
                dry_ = false;
                tailGain_ = 0.f;
            }
            if (n < want) {
                if (playing && started_ && !dry_) {
                    dry_ = true;
                    tailGain_ = 1.f;
                    gate_ = 0.f;
                    if (!drained_.load(std::memory_order_acquire)) underruns_.fetch_add(1, std::memory_order_relaxed);
                }
                // The last level heard goes to nothing over some ms.
                for (int i = n; i < want && tailGain_ > 0.f; i++) {
                    tailGain_ = std::max(0.f, tailGain_ - gateStep);
                    for (int o = 0; o < outs; o++) out[o][done + i] += last_[o] * tailGain_;
                }
                if (tailGain_ <= 0.f) std::fill(last_, last_ + kMaxOutputs, 0.f);
            }
            done += want;
        }
        silent_.store((dry_ || (!playing && gate_ <= 0.f)) && tailGain_ <= 0.f, std::memory_order_release);
    }
    const uint64_t now = tail_.load(std::memory_order_relaxed);
    if (now != before || markFrames_.load(std::memory_order_relaxed) != 0) {
        publish(static_cast<int64_t>(before - origin), static_cast<int64_t>(now - before), nowNs);
    }
    busy_.clear(std::memory_order_release);
}

// ---- Mixer

bool Mixer::add(Voice *voice) {
    for (auto &slot : slots_) {
        Voice *none = nullptr;
        if (slot.compare_exchange_strong(none, voice)) return true;
    }
    return false;
}

void Mixer::remove(Voice *voice) {
    for (auto &slot : slots_) {
        Voice *it = voice;
        slot.compare_exchange_strong(it, nullptr);
    }
    // A callback that had read the slot is over once this is ours.
    while (busy_.test_and_set(std::memory_order_acquire)) std::this_thread::yield();
    busy_.clear(std::memory_order_release);
}

bool Mixer::wanted() const {
    for (const auto &slot : slots_) {
        const Voice *v = slot.load();
        if (v && v->wanted()) return true;
    }
    return false;
}

void Mixer::setOutput(int rate, int channels) {
    for (auto &slot : slots_) if (Voice *v = slot.load()) v->setOutput(rate, channels);
}

void Mixer::render(float *const *out, int outputs, int frames, int64_t nowNs) {
    for (int o = 0; o < outputs; o++) std::memset(out[o], 0, static_cast<size_t>(frames) * sizeof(float));
    if (busy_.test_and_set(std::memory_order_acquire)) return;
    for (auto &slot : slots_) if (Voice *v = slot.load(std::memory_order_acquire)) v->render(out, outputs, frames, nowNs);
    busy_.clear(std::memory_order_release);
}

}  // namespace trout
