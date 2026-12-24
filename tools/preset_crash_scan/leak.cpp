// Whether projectM's memory builds up over preset changes: counts every GL
// object alive (by standing in front of the driver's glGen*/glDelete*) and the
// heap. Exits 1 on growth.
//
// usage: leak <list> <changes> <frames> <restart every, 0 never> <soft cuts 0|1>

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>

#include <projectM-4/projectM.h>

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <dlfcn.h>
#include <fstream>
#include <malloc.h>
#include <set>
#include <string>
#include <vector>

static std::set<GLuint> g_textures, g_buffers, g_framebuffers, g_arrays, g_samplers, g_shaders, g_programs;

template<class F>
static F driver(const char* name) { return reinterpret_cast<F>(dlsym(RTLD_NEXT, name)); }

#define COUNTED(GEN, DEL, LIVE)                                             \
    extern "C" void GEN(GLsizei n, GLuint* ids) {                           \
        static auto real = driver<void (*)(GLsizei, GLuint*)>(#GEN);        \
        real(n, ids);                                                       \
        LIVE.insert(ids, ids + n);                                          \
    }                                                                       \
    extern "C" void DEL(GLsizei n, const GLuint* ids) {                     \
        static auto real = driver<void (*)(GLsizei, const GLuint*)>(#DEL);  \
        real(n, ids);                                                       \
        for (GLsizei i = 0; i < n; ++i) LIVE.erase(ids[i]);                 \
    }
COUNTED(glGenTextures, glDeleteTextures, g_textures)
COUNTED(glGenBuffers, glDeleteBuffers, g_buffers)
COUNTED(glGenFramebuffers, glDeleteFramebuffers, g_framebuffers)
COUNTED(glGenVertexArrays, glDeleteVertexArrays, g_arrays)
COUNTED(glGenSamplers, glDeleteSamplers, g_samplers)

extern "C" GLuint glCreateShader(GLenum type) {
    static auto real = driver<GLuint (*)(GLenum)>("glCreateShader");
    return *g_shaders.insert(real(type)).first;
}
extern "C" void glDeleteShader(GLuint id) {
    static auto real = driver<void (*)(GLuint)>("glDeleteShader");
    real(id);
    g_shaders.erase(id);
}
extern "C" GLuint glCreateProgram() {
    static auto real = driver<GLuint (*)()>("glCreateProgram");
    return *g_programs.insert(real()).first;
}
extern "C" void glDeleteProgram(GLuint id) {
    static auto real = driver<void (*)(GLuint)>("glDeleteProgram");
    real(id);
    g_programs.erase(id);
}

static size_t report(const char* when, int change) {
    glFinish();
    malloc_trim(0);
    const size_t alive = g_textures.size() + g_buffers.size() + g_framebuffers.size() + g_arrays.size() +
                         g_samplers.size() + g_shaders.size() + g_programs.size();
    printf("%-10s %5d  heap %7.2f MB  textures %zu buffers %zu framebuffers %zu arrays %zu samplers %zu shaders %zu programs %zu\n",
           when, change, mallinfo2().uordblks / 1048576.0, g_textures.size(), g_buffers.size(), g_framebuffers.size(),
           g_arrays.size(), g_samplers.size(), g_shaders.size(), g_programs.size());
    fflush(stdout);
    return alive;
}

int main(int argc, char** argv) {
    if (argc < 6) return 2;
    std::vector<std::string> list;
    {
        std::ifstream in(argv[1]);
        std::string line;
        while (std::getline(in, line)) list.push_back(line);
    }
    const int changes = std::max(8, atoi(argv[2])), frames = atoi(argv[3]), restart = atoi(argv[4]);
    const bool soft = atoi(argv[5]) != 0;
    if (list.empty()) return 2;

    auto getPlatformDisplay = (PFNEGLGETPLATFORMDISPLAYEXTPROC) eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDisplay dpy = getPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr);
    if (!eglInitialize(dpy, nullptr, nullptr)) { fprintf(stderr, "eglInitialize failed\n"); return 3; }
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint cfgAttr[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                              EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    EGLConfig cfg;
    EGLint n = 0;
    if (!eglChooseConfig(dpy, cfgAttr, &cfg, 1, &n) || n == 0) { fprintf(stderr, "no config\n"); return 3; }
    const int W = 192, H = 192;
    const EGLint pbAttr[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE};
    EGLSurface surf = eglCreatePbufferSurface(dpy, cfg, pbAttr);
    const EGLint ctxAttr[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 0, EGL_NONE};
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctxAttr);
    if (ctx == EGL_NO_CONTEXT || !eglMakeCurrent(dpy, surf, surf, ctx)) { fprintf(stderr, "no context\n"); return 3; }

    auto create = [&] {
        projectm_handle pm = projectm_create();
        projectm_set_window_size(pm, W, H);
        projectm_set_mesh_size(pm, 32, 24);
        projectm_set_fps(pm, 60);
        projectm_set_preset_locked(pm, true);
        // Short, so a soft cut is over within the frames drawn.
        projectm_set_soft_cut_duration(pm, 0.05);
        const char* none[] = {"/nonexistent"};
        projectm_set_texture_search_paths(pm, none, 1);
        return pm;
    };

    projectm_handle pm = create();
    std::vector<float> pcm(1470);
    unsigned seed = 1;
    size_t first = 0;
    bool grew = false;
    for (int i = 0; i <= changes; ++i) {
        // The same preset at every count, so the counts can be compared.
        const bool count = i % (changes / 8) == 0;
        projectm_load_preset_file(pm, list[count ? 0 : i % list.size()].c_str(), soft && !count);
        for (int f = 0; f < (count ? 6 : frames); ++f) {
            for (auto& sample : pcm) {
                seed = seed * 1664525u + 1013904223u;
                sample = (float) (seed >> 9) / 8388608.0f - 0.5f;
            }
            projectm_pcm_add_float(pm, pcm.data(), 735, PROJECTM_STEREO);
            projectm_opengl_render_frame(pm);
        }
        if (count) {
            const size_t alive = report("showing", i);
            if (first == 0) first = alive;
            grew |= alive > first;
        }
        if (restart > 0 && i % restart == restart - 1) {
            projectm_destroy(pm);
            pm = create();
        }
    }
    projectm_destroy(pm);
    grew |= report("released", changes) != 0;
    printf(grew ? "GREW\n" : "steady\n");
    return grew ? 1 : 0;
}
