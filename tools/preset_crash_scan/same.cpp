// Prints a hash of what reaches the screen for every preset of a list, with the
// clock and every source of chance held still, and how long the drawing took.
// Built from two versions of the patches, the hashes must agree: that is how a
// change meant to save work is shown to change nothing else.
//
// usage: same <list> <frames> <soft cuts 0|1>

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>

#include <projectM-4/projectM.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <ctime>
#include <fstream>
#include <random>
#include <string>
#include <sys/syscall.h>
#include <unistd.h>
#include <vector>

// ── The world held still: these stand in front of the C and C++ libraries' ──
static long g_millis = 1000000;
extern "C" int clock_gettime(clockid_t, struct timespec* t) { t->tv_sec = g_millis / 1000; t->tv_nsec = g_millis % 1000 * 1000000; return 0; }
extern "C" time_t time(time_t* t) { if (t) *t = g_millis / 1000; return g_millis / 1000; }
unsigned int std::random_device::_M_getval() { static unsigned n = 1; return n = n * 1664525u + 1013904223u; }
static double wall() { struct timespec t; syscall(SYS_clock_gettime, CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }

int main(int argc, char** argv) {
    if (argc < 4) return 2;
    const int W = 162, H = 352, C = 352, frames = atoi(argv[2]);
    const bool soft = atoi(argv[3]) != 0;
    auto getPlatformDisplay = (PFNEGLGETPLATFORMDISPLAYEXTPROC) eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDisplay dpy = getPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr);
    if (!eglInitialize(dpy, nullptr, nullptr)) return 3;
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint cfgAttr[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                              EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    EGLConfig cfg; EGLint n = 0;
    if (!eglChooseConfig(dpy, cfgAttr, &cfg, 1, &n) || n == 0) return 3;
    const EGLint pbAttr[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE};
    EGLSurface surf = eglCreatePbufferSurface(dpy, cfg, pbAttr);
    const EGLint ctxAttr[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 0, EGL_NONE};
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctxAttr);
    if (ctx == EGL_NO_CONTEXT || !eglMakeCurrent(dpy, surf, surf, ctx)) return 3;

    std::ifstream in(argv[1]);
    std::string line;
    std::vector<unsigned char> px(W * H * 4);
    std::vector<float> pcm(1470);
    while (std::getline(in, line)) {
        g_millis = 1000000;
        srand(1);
        projectm_handle pm = projectm_create();
        projectm_set_window_size(pm, C, H);
        projectm_set_mesh_size(pm, 32, 24);
        projectm_set_aspect_correction(pm, true);
        projectm_set_preset_locked(pm, true);
        projectm_set_soft_cut_duration(pm, 0.2);
        const char* none[] = {"/nonexistent"};
        projectm_set_texture_search_paths(pm, none, 1);
        srand(1);
        projectm_load_preset_file(pm, line.c_str(), soft);
        uint64_t hash = 1469598103934665603ull;
        double spent = 0;
        for (int f = 0; f < frames; ++f) {
            for (int i = 0; i < 735; ++i) {
                const double t = f / 60.0 + i / 44100.0;
                pcm[2 * i] = (float) (0.5 * std::exp(-std::fmod(t, 0.3) * 12) * std::sin(377 * t) + 0.2 * std::sin(2764 * t));
                pcm[2 * i + 1] = pcm[2 * i] * 0.8f;
            }
            projectm_pcm_add_float(pm, pcm.data(), 735, PROJECTM_STEREO);
            g_millis += 16;
            const double from = wall();
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glViewport((W - C) / 2, 0, C, H);
            projectm_opengl_render_frame(pm);
            glFinish();
            spent += wall() - from;
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
            for (unsigned char c : px) hash = (hash ^ c) * 1099511628211ull;
        }
        printf("%016llx %8.2f %s\n", (unsigned long long) hash, spent * 1000 / frames, line.c_str());
        fflush(stdout);
        projectm_destroy(pm);
    }
}
