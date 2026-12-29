// Whether a circle is round, and in the middle, on an upright screen: draws
// presets that are one circle the way the app does (a square canvas, its
// middle shown through the viewport), and measures what reaches the surface.
// Then again half way through every kind of transition, by luck of the draw.
// Exits 1 if one is out of shape or place.
//
// usage: upright [stretched]     "stretched" draws as the app did before, to see it fail

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>

#include <projectM-4/projectM.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <string>
#include <thread>
#include <vector>

// The circle is a shape, which projectM draws itself, or a preset's shader,
// which is where most presets draw theirs.
static const std::string kHead = "MILKDROP_PRESET_VERSION=201\nPSVERSION=2\nPSVERSION_WARP=2\nPSVERSION_COMP=2\n[preset00]\n"
                                 "fDecay=0\nfVideoEchoAlpha=0\nfWaveAlpha=0\nnWaveMode=6\nwave_r=0\nwave_g=0\nwave_b=0\n"
                                 "ob_size=0\nib_size=0\nzoom=1\nwarp=0\n";
static const std::string kShape = kHead +
        "shapecode_0_enabled=1\nshapecode_0_sides=100\nshapecode_0_x=0.5\nshapecode_0_y=0.5\nshapecode_0_rad=0.3\n"
        "shapecode_0_r=1\nshapecode_0_g=1\nshapecode_0_b=1\nshapecode_0_a=1\n"
        "shapecode_0_r2=1\nshapecode_0_g2=1\nshapecode_0_b2=1\nshapecode_0_a2=1\nshapecode_0_border_a=0\n";
static const std::string kShader = kHead +
        "comp_1=`shader_body\ncomp_2=`{\ncomp_3=`    ret = step(length(uv - 0.5), 0.15);\ncomp_4=`}\n";

static const int W = 324, H = 704;

static bool measure(const char* what, bool shape) {
    std::vector<unsigned char> px(W * H * 4);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
    int x0 = W, x1 = -1, y0 = H, y1 = -1;
    for (int y = 0; y < H; ++y)
        for (int x = 0; x < W; ++x)
            if (px[(y * W + x) * 4 + 1] > 100) {
                x0 = std::min(x0, x); x1 = std::max(x1, x);
                y0 = std::min(y0, y); y1 = std::max(y1, y);
            }
    const int w = x1 - x0 + 1, h = y1 - y0 + 1;
    const double cx = (x0 + x1) / 2.0 - (W - 1) / 2.0, cy = (y0 + y1) / 2.0 - (H - 1) / 2.0;
    const bool ok = w > 20 && h > 20 && std::abs(w - h) <= 3 && (!shape || (std::abs(cx) <= 2 && std::abs(cy) <= 2));
    printf("%-22s %3d x %3d, off the middle by %+.1f %+.1f  %s\n", what, w, h, cx, cy, ok ? "round" : "WRONG");
    return ok;
}

int main(int argc, char** argv) {
    const bool stretched = argc > 1 && strcmp(argv[1], "stretched") == 0;
    auto getPlatformDisplay = (PFNEGLGETPLATFORMDISPLAYEXTPROC) eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDisplay dpy = getPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr);
    if (!eglInitialize(dpy, nullptr, nullptr)) { fprintf(stderr, "eglInitialize failed\n"); return 3; }
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint cfgAttr[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                              EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    EGLConfig cfg;
    EGLint n = 0;
    if (!eglChooseConfig(dpy, cfgAttr, &cfg, 1, &n) || n == 0) { fprintf(stderr, "no config\n"); return 3; }
    const EGLint pbAttr[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE};
    EGLSurface surf = eglCreatePbufferSurface(dpy, cfg, pbAttr);
    const EGLint ctxAttr[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 0, EGL_NONE};
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctxAttr);
    if (ctx == EGL_NO_CONTEXT || !eglMakeCurrent(dpy, surf, surf, ctx)) { fprintf(stderr, "no context\n"); return 3; }

    // As ProjectMBridge::Resize and RenderFrame have it.
    const int canvas = stretched ? W : std::max(W, H);
    projectm_handle pm = projectm_create();
    projectm_set_window_size(pm, canvas, H);
    projectm_set_mesh_size(pm, 32, 24);
    projectm_set_aspect_correction(pm, true);
    projectm_set_preset_locked(pm, true);
    projectm_set_soft_cut_duration(pm, 0.6);
    const auto draw = [&](int frames) {
        for (int i = 0; i < frames; ++i) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glViewport((W - canvas) / 2, 0, canvas, H);
            projectm_opengl_render_frame(pm);
        }
    };

    bool ok = true;
    projectm_load_preset_data(pm, kShader.c_str(), false);
    draw(4);
    ok &= measure("a shader's circle", true);
    projectm_load_preset_data(pm, kShape.c_str(), false);
    draw(4);
    ok &= measure("a shape", true);
    // The same circle on both sides, so it should hold still while they blend.
    // The warps and zooms bend it on purpose, so only its place is looked at.
    int moved = 0;
    for (int i = 0; i < 24; ++i) {
        projectm_load_preset_data(pm, kShape.c_str(), true);
        draw(1);
        std::this_thread::sleep_for(std::chrono::milliseconds(60));
        draw(1);
        std::vector<unsigned char> px(W * H * 4);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
        double sum = 0, sx = 0;
        for (int y = 0; y < H; ++y)
            for (int x = 0; x < W; ++x) { const double v = px[(y * W + x) * 4 + 1]; sum += v; sx += v * x; }
        if (sum <= 0 || std::abs(sx / sum - (W - 1) / 2.0) > W * 0.1) ++moved;
        std::this_thread::sleep_for(std::chrono::milliseconds(600));
        draw(2);
    }
    printf("%d of 24 transitions moved the picture sideways\n", moved);
    ok &= moved == 0;
    projectm_destroy(pm);
    return ok ? 0 : 1;
}
