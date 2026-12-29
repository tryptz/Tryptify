#include "projectm_bridge.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <unistd.h>

#include <GLES3/gl3.h>
#include <android/log.h>

namespace {
constexpr int kDefaultFps = 60;
/**
 * Frames of PCM projectM holds for analysis (libprojectM/Audio/AudioConstants.hpp,
 * AudioBufferSamples). Everything older than that is overwritten as it arrives.
 */
constexpr unsigned int kProjectMAudioBufferSamples = 576;
/** How many other presets a timed switch or Next tries when one fails to load. */
constexpr int kMaxSwitchRetries = 3;
constexpr const char* kTag = "ProjectMBridge";
}

ProjectMBridge::ProjectMBridge(
        std::string asset_root,
        std::string preset_root,
        std::string texture_root,
        int width,
        int height,
        int mesh_width,
        int mesh_height,
        std::unordered_set<std::string> excluded_presets,
        std::string crash_sentinel_path)
        : asset_root_(std::move(asset_root)),
          preset_root_(std::move(preset_root)),
          texture_root_(std::move(texture_root)),
          excluded_presets_(std::move(excluded_presets)),
          crash_sentinel_path_(std::move(crash_sentinel_path)) {
    projectm_ = projectm_create();
    if (projectm_ == nullptr) {
        return;
    }

    playlist_ = projectm_playlist_create(projectm_);
    if (playlist_ == nullptr) {
        projectm_destroy(projectm_);
        projectm_ = nullptr;
        return;
    }

    Resize(width, height);
    projectm_set_mesh_size(projectm_, mesh_width, mesh_height);
    projectm_set_fps(projectm_, kDefaultFps);
    projectm_set_aspect_correction(projectm_, true);
    projectm_set_beat_sensitivity(projectm_, 1.0f);
    projectm_set_preset_duration(projectm_, 20.0);
    projectm_set_soft_cut_duration(projectm_, 2.0);
    projectm_set_hard_cut_enabled(projectm_, true);
    projectm_set_hard_cut_duration(projectm_, 10.0);

    const char* texture_paths[] = {texture_root_.c_str()};
    projectm_set_texture_search_paths(projectm_, texture_paths, 1);
    // Duplicates allowed, which only skips the check for them: the playlist is
    // new and empty, and one walk of a directory tree that does not follow
    // symlinks (std::filesystem's default) visits each file once, so there
    // are none to find. The check was a linear search of the playlist for
    // every preset added, quadratic over the ten thousand bundled, on the
    // render thread with the engine locked.
    projectm_playlist_add_path(playlist_, preset_root_.c_str(), true, true);
    projectm_playlist_set_shuffle(playlist_, true);
    RemoveExcludedPresets();
    BuildPresetIndex();

    // Taken over from the playlist, which registered its own on creation. Its
    // version picks the next preset and loads it in one step and only says
    // which it was afterwards -- too late to record, because loading is where
    // a preset that kills the GPU driver does it. Choosing here means the
    // sentinel names the preset before it is touched.
    projectm_set_preset_switch_requested_event_callback(projectm_, &OnSwitchRequested, this);
    projectm_set_preset_switch_failed_event_callback(projectm_, &OnSwitchFailed, this);

    if (projectm_playlist_size(playlist_) > 0) {
        PlayIndex(0, true, true);
    }
}

ProjectMBridge::~ProjectMBridge() {
    // A clean release: whatever was on screen did not take the process down.
    if (!crash_sentinel_path_.empty()) {
        unlink(crash_sentinel_path_.c_str());
    }
    if (playlist_ != nullptr) {
        projectm_playlist_destroy(playlist_);
        playlist_ = nullptr;
    }
    if (projectm_ != nullptr) {
        projectm_destroy(projectm_);
        projectm_ = nullptr;
    }
}

bool ProjectMBridge::IsReady() const {
    return projectm_ != nullptr && playlist_ != nullptr;
}

/**
 * Presets are made for screens wider than they are tall. Drawn straight into
 * an upright one they stretch: projectM squeezes a preset's shapes, and a
 * preset's own shader rarely asks for the aspect, so a circle came out a tall
 * oval, 97 pixels by 211 (tools/preset_crash_scan/upright.cpp). So an upright
 * view gets a square canvas as tall as it is, where nothing is stretched, and
 * RenderFrame shows its middle. A view at least as wide as it is tall is drawn
 * as it always was, and so is any with the listener's Shape set to Rectangle,
 * which keeps the whole picture and its stretch.
 */
void ProjectMBridge::Resize(int width, int height) {
    width_ = width;
    height_ = height;
    canvas_width_ = square_canvas_ ? std::max(width, height) : width;
    if (projectm_ != nullptr) {
        projectm_set_window_size(projectm_, canvas_width_, height);
    }
}

bool ProjectMBridge::RenderFrame(int64_t /*frame_time_nanos*/, bool drawWhilePaused) {
    if (!IsReady() || (paused_ && !drawWhilePaused)) {
        return false;
    }
    // A one-shot redraw must not resume the audio feed or change the pause state.
    if (!paused_) {
        PushBufferedAudioToProjectM();
    }
    // projectM puts its picture in the viewport it finds (projectm_patches/).
    // The canvas's sides fall outside the surface, which clips them for free.
    glViewport((width_ - canvas_width_) / 2, 0, canvas_width_, height_);
    projectm_opengl_render_frame(projectm_);
    return true;
}

void ProjectMBridge::PushPcm(const float* data, size_t count, int channel_count, int sample_rate) {
    if (!IsReady() || data == nullptr || count == 0) {
        return;
    }
    audio_buffer_.Push(data, count, channel_count, sample_rate);
}

/**
 * Switch to [preset_path], instantly.
 *
 * Must be called with the GL context current -- switching compiles the
 * preset's shaders, so off the render thread it silently does nothing and
 * leaves whatever was on screen. See ProjectMEngineRepository, which defers
 * every call to here into renderFrame for that reason.
 *
 * The old implementation walked the playlist twice and ended with a call to
 * projectm_load_preset_file that no input could reach: a path outside the
 * playlist returned early, and a path inside it returned from the loop. Both
 * scans are now one hash lookup.
 */
bool ProjectMBridge::SetPreset(const std::string& preset_path) {
    if (!IsReady() || preset_path.empty()) {
        return false;
    }
    // The cache cannot be trusted here: projectM rotates the preset on its own
    // timer whenever it is unlocked, and nothing tells us when it does, so
    // `current_preset_` is only correct until the first rotation. Re-reading it
    // is what keeps the shortcut below honest -- without this, picking a preset,
    // letting the timer move on, and picking that same preset again matched the
    // stale cache and returned success without switching anything, leaving the
    // browser showing a selection the screen did not agree with.
    current_preset_ = ReadCurrentPreset();

    // Already showing it. Both the tap and the preference observer that follows
    // it ask for the same preset, so this is the common case, not an edge one.
    if (preset_path == current_preset_) {
        return true;
    }
    const auto found = preset_index_.find(preset_path);
    if (found == preset_index_.end()) {
        return false;
    }
    // hard_cut = true: the switch lands on this frame rather than being blended
    // in over the soft-cut duration, which is what makes picking a preset feel
    // immediate. The soft cut still applies to the automatic rotation.
    //
    // No retry: a preset chosen by name that fails to load leaves the old one
    // showing, rather than answering the request with some third preset.
    PlayIndex(found->second, true, false);
    current_preset_ = found->first;
    return true;
}

void ProjectMBridge::RemoveExcludedPresets() {
    if (playlist_ == nullptr || excluded_presets_.empty()) {
        return;
    }
    // Backwards, so removing an item never shifts one still to be checked.
    uint32_t removed = 0;
    for (uint32_t index = projectm_playlist_size(playlist_); index-- > 0;) {
        char* item = projectm_playlist_item(playlist_, index);
        if (item == nullptr) {
            continue;
        }
        const bool excluded = excluded_presets_.count(item) != 0;
        projectm_playlist_free_string(item);
        if (excluded && projectm_playlist_remove_preset(playlist_, index)) {
            removed++;
        }
    }
    __android_log_print(ANDROID_LOG_INFO, kTag, "Left %u flagged presets out of the playlist", removed);
}

/**
 * A one-time shuffle uses the same filtered playlist and live position as
 * timed rotation, without changing the order of subsequent Next requests.
 */
uint32_t ProjectMBridge::PickNextIndex(bool random_once) {
    const auto size = static_cast<uint32_t>(preset_paths_.size());
    if (size <= 1) {
        return 0;
    }
    const auto current = projectm_playlist_get_position(playlist_);
    // In order even while something is rotating: a shuffle is for the ten
    // thousand, and this list is the listener's own.
    if (!scope_.Empty()) {
        return random_once ? scope_.Random(current, rng_) : scope_.Next(current);
    }
    if (!shuffle_ && !random_once) {
        return (current + 1) % size;
    }
    std::uniform_int_distribution<uint32_t> pick(0, size - 2);
    const auto index = pick(rng_);
    return index >= current ? index + 1 : index;
}

void ProjectMBridge::PlayIndex(uint32_t index, bool hard_cut, bool retry_on_failure) {
    if (index >= preset_paths_.size()) {
        return;
    }
    retry_on_failure_ = retry_on_failure;
    hard_cut_requested_ = hard_cut;
    MarkLoading(preset_paths_[index]);
    // Every way a preset is chosen comes through here, the timer's too, so a
    // log says which one was on when it was slow. After the root and its slash.
    const std::string& path = preset_paths_[index];
    const bool under_root = path.compare(0, preset_root_.size(), preset_root_) == 0;
    __android_log_print(ANDROID_LOG_INFO, kTag, "preset: %s",
                        path.c_str() + (under_root ? std::min(preset_root_.size() + 1, path.size()) : 0));
    projectm_playlist_set_position(playlist_, index, hard_cut);
}

/**
 * Records [preset_path] as the preset being loaded. A plain write, no fsync:
 * the file only has to outlive the process, not the device, and a crashed
 * process leaves its page cache behind.
 */
void ProjectMBridge::MarkLoading(const std::string& preset_path) const {
    if (crash_sentinel_path_.empty()) {
        return;
    }
    FILE* file = std::fopen(crash_sentinel_path_.c_str(), "w");
    if (file == nullptr) {
        return;
    }
    std::fprintf(file, "%d\n%s\n", static_cast<int>(getpid()), preset_path.c_str());
    std::fclose(file);
}

void ProjectMBridge::OnSwitchRequested(bool is_hard_cut, void* user_data) {
    auto* bridge = static_cast<ProjectMBridge*>(user_data);
    if (bridge == nullptr || bridge->preset_paths_.empty()) {
        return;
    }
    bridge->switch_failures_ = 0;
    bridge->PlayIndex(bridge->PickNextIndex(), is_hard_cut, true);
    bridge->current_preset_ = bridge->ReadCurrentPreset();
}

/**
 * A preset projectM refused -- it threw while loading, which it survives. Runs
 * inside the projectm_load_preset_file that failed, so a retry from here
 * nests; kMaxSwitchRetries is what bounds it.
 */
void ProjectMBridge::OnSwitchFailed(const char* preset_filename, const char* message, void* user_data) {
    auto* bridge = static_cast<ProjectMBridge*>(user_data);
    if (bridge == nullptr) {
        return;
    }
    __android_log_print(ANDROID_LOG_WARN, kTag, "Preset failed to load: %s: %s",
                        preset_filename ? preset_filename : "?", message ? message : "?");
    if (!bridge->retry_on_failure_ || bridge->switch_failures_ >= kMaxSwitchRetries) {
        return;
    }
    bridge->switch_failures_++;
    bridge->PlayIndex(bridge->PickNextIndex(), bridge->hard_cut_requested_, true);
}

void ProjectMBridge::BuildPresetIndex() {
    preset_index_.clear();
    preset_paths_.clear();
    if (playlist_ == nullptr) {
        return;
    }
    const auto playlist_size = projectm_playlist_size(playlist_);
    preset_index_.reserve(playlist_size);
    preset_paths_.resize(playlist_size);
    for (uint32_t index = 0; index < playlist_size; ++index) {
        char* item = projectm_playlist_item(playlist_, index);
        if (item == nullptr) {
            continue;
        }
        preset_index_.emplace(item, index);
        preset_paths_[index] = item;
        projectm_playlist_free_string(item);
    }
}

std::string ProjectMBridge::NextPreset(bool random_once) {
    if (!IsReady() || (random_once && preset_paths_.size() < 2)) {
        return {};
    }
    switch_failures_ = 0;
    PlayIndex(PickNextIndex(random_once), true, true);
    current_preset_ = ReadCurrentPreset();
    return current_preset_;
}

std::string ProjectMBridge::PreviousInScope() {
    if (!IsReady() || scope_.Empty()) {
        return {};
    }
    // No retry: that would go forwards, back to where this started.
    PlayIndex(scope_.Previous(projectm_playlist_get_position(playlist_)), true, false);
    current_preset_ = ReadCurrentPreset();
    return current_preset_;
}

void ProjectMBridge::SetScope(const std::vector<std::string>& preset_paths) {
    if (!IsReady()) {
        return;
    }
    std::vector<uint32_t> list;
    for (const auto& path : preset_paths) {
        const auto found = preset_index_.find(path);
        if (found != preset_index_.end()) {
            list.push_back(found->second);
        }
    }
    scope_.Set(std::move(list), projectm_playlist_get_position(playlist_));
}

void ProjectMBridge::SetShuffle(bool enabled) {
    shuffle_ = enabled;
    if (playlist_ != nullptr) {
        projectm_playlist_set_shuffle(playlist_, enabled);
    }
}

void ProjectMBridge::SetBeatSensitivity(int value) {
    if (projectm_ != nullptr) {
        // Exponential curve: 50 % → 1.0 (default), range 0.2 – 5.0
        // Gives finer control in the mid-range where most users operate
        const float normalized = static_cast<float>(std::clamp(value, 0, 100)) / 100.0f;
        const float scaled = 0.2f * std::pow(25.0f, normalized);
        projectm_set_beat_sensitivity(projectm_, scaled);
    }
}

void ProjectMBridge::SetBrightness(int value) {
    brightness_ = std::clamp(value, 0, 100);
}

void ProjectMBridge::SetPaused(bool paused) {
    paused_ = paused;
}

void ProjectMBridge::SetQuality(int mesh_width, int mesh_height, bool square_canvas) {
    square_canvas_ = square_canvas;
    Resize(width_, height_);
    if (projectm_ != nullptr) {
        projectm_set_mesh_size(projectm_, mesh_width, mesh_height);
    }
}

void ProjectMBridge::SetFps(int fps) {
    if (projectm_ != nullptr) {
        projectm_set_fps(projectm_, fps);
    }
}

/**
 * Turn the timed preset change on or off.
 *
 * projectM's own preset lock, not a very long duration standing in for one: it
 * stops the automatic transitions, hard and soft alike, while leaving a preset
 * chosen by hand -- from the browser, or Next -- working exactly as before.
 * A duration large enough to feel like off is still a timer, and would move the
 * preset eventually on a long listen.
 */
void ProjectMBridge::SetPresetRotationEnabled(bool enabled) {
    preset_rotation_enabled_ = enabled;
    if (projectm_ != nullptr) {
        projectm_set_preset_locked(projectm_, !enabled);
    }
}

void ProjectMBridge::SetPresetDuration(int seconds) {
    if (projectm_ == nullptr) {
        return;
    }
    const auto clamped = std::clamp(seconds, 5, 120);
    projectm_set_preset_duration(projectm_, static_cast<double>(clamped));
    projectm_set_soft_cut_duration(projectm_, std::min(3.0, clamped / 4.0));
    projectm_set_hard_cut_enabled(projectm_, true);
    projectm_set_hard_cut_duration(projectm_, std::max(5.0, clamped * 0.75));
    // Re-asserted because the calls above are what rotation being *on* looks
    // like; without this, moving the duration slider while rotation is off
    // would quietly start it again.
    projectm_set_preset_locked(projectm_, !preset_rotation_enabled_);
}

std::string ProjectMBridge::CurrentPreset() const {
    return current_preset_;
}

std::string ProjectMBridge::ReadCurrentPreset() const {
    if (playlist_ == nullptr) {
        return {};
    }
    const auto index = projectm_playlist_get_position(playlist_);
    char* item = projectm_playlist_item(playlist_, index);
    if (item == nullptr) {
        return {};
    }
    std::string result(item);
    projectm_playlist_free_string(item);
    return result;
}

void ProjectMBridge::Touch(float x, float y, int pressure, int touch_type) {
    if (projectm_ != nullptr) {
        projectm_touch(projectm_, x, y, pressure, static_cast<projectm_touch_type>(touch_type));
    }
}

void ProjectMBridge::TouchDrag(float x, float y, int pressure) {
    if (projectm_ != nullptr) {
        projectm_touch_drag(projectm_, x, y, pressure);
    }
}

void ProjectMBridge::TouchDestroy(float x, float y) {
    if (projectm_ != nullptr) {
        projectm_touch_destroy(projectm_, x, y);
    }
}

void ProjectMBridge::TouchDestroyAll() {
    if (projectm_ != nullptr) {
        projectm_touch_destroy_all(projectm_);
    }
}

void ProjectMBridge::PushBufferedAudioToProjectM() {
    if (projectm_ == nullptr) {
        return;
    }

    std::vector<float>& samples = pcm_scratch_;
    int channel_count = 2;
    int sample_rate = 44100;
    if (!audio_buffer_.Pop(samples, channel_count, sample_rate) || samples.empty()) {
        return;
    }

    // ── RMS-based auto-gain normalization ──────────────────────────
    // Keeps visualizer reaction consistent across quiet and loud tracks.
    float sum_sq = 0.0f;
    for (const auto& s : samples) {
        sum_sq += s * s;
    }
    const float rms = std::sqrt(sum_sq / static_cast<float>(samples.size()));

    // Adaptive envelope: fast attack (~55 ms) to catch transients,
    // slow release (~550 ms) to preserve musical dynamics.
    if (rms > smoothed_rms_) {
        smoothed_rms_ = smoothed_rms_ * 0.7f + rms * 0.3f;
    } else {
        smoothed_rms_ = smoothed_rms_ * 0.97f + rms * 0.03f;
    }

    // Derive gain that brings the smoothed level to a consistent target.
    constexpr float kTargetRms = 0.18f;
    constexpr float kMinGain = 0.5f;
    constexpr float kMaxGain = 6.0f;
    float gain = 1.0f;
    if (smoothed_rms_ > 0.001f) {
        gain = std::clamp(kTargetRms / smoothed_rms_, kMinGain, kMaxGain);
    }

    (void) sample_rate;
    // No channels says nothing projectM could read: it would stride past the end.
    if (channel_count < 1) {
        return;
    }
    const unsigned int per_channel_count = static_cast<unsigned int>(samples.size() / std::max(channel_count, 1));
    const auto pm_channels = channel_count == 1 ? PROJECTM_MONO : PROJECTM_STEREO;
    const size_t stride = channel_count == 1 ? 1 : 2;

    // projectM keeps only the newest kProjectMAudioBufferSamples frames it is
    // given: it writes them round a circular buffer and reads that back from
    // its own start, oldest first (Audio/PCM.cpp). So handing it just those
    // frames leaves it holding exactly what the whole block would have, and
    // the soft clip below runs on a few hundred samples instead of ~100 ms of
    // them. The level above is still measured over all of it, as before.
    const unsigned int keep = std::min(per_channel_count, kProjectMAudioBufferSamples);
    const size_t first = static_cast<size_t>(per_channel_count - keep) * stride;
    const size_t end = std::min(samples.size(), static_cast<size_t>(per_channel_count) * stride);

    // Apply gain with tanh soft-clip so transient peaks drive the
    // visualizer without harsh distortion.
    for (size_t i = first; i < end; ++i) {
        samples[i] = std::tanh(samples[i] * gain);
    }

    projectm_pcm_add_float(projectm_, samples.data() + first, keep, pm_channels);
}
