#include "stage.h"

#include <windows.h>

#include <GL/glew.h>
#include <GL/wglew.h>

// OpenGL 3.3, core profile, on a pbuffer: what projectM needs on a desktop
// (its shaders are "#version 330") and a framebuffer 0 that is ours whether
// or not anything is on screen. A hidden window's own buffer is not: Windows
// does not promise the pixels of a window nobody can see.
//
// Getting there takes two steps, as WGL always does: a throwaway context on a
// throwaway window, only to ask the driver for the calls that make the real
// one (wglChoosePixelFormatARB, wglCreatePbufferARB, wglCreateContextAttribsARB).

struct GlStage {
    HWND window = nullptr;
    HDC window_dc = nullptr;
    int format = 0;
    HPBUFFERARB buffer = nullptr;
    HDC buffer_dc = nullptr;
    HGLRC context = nullptr;
};

namespace {

const wchar_t kClassName[] = L"TryptifyVisualizerStage";

bool register_class() {
    static bool done = false;
    if (done) return true;
    WNDCLASSW wc = {};
    wc.style = CS_OWNDC;
    wc.lpfnWndProc = DefWindowProcW;
    wc.hInstance = GetModuleHandleW(nullptr);
    wc.lpszClassName = kClassName;
    done = RegisterClassW(&wc) != 0 || GetLastError() == ERROR_CLASS_ALREADY_EXISTS;
    return done;
}

bool make_buffer(GlStage* stage, int width, int height, HPBUFFERARB& buffer, HDC& dc) {
    const int none[] = {0};
    buffer = wglCreatePbufferARB(stage->window_dc, stage->format, width, height, none);
    if (!buffer) return false;
    dc = wglGetPbufferDCARB(buffer);
    if (!dc) {
        wglDestroyPbufferARB(buffer);
        buffer = nullptr;
        return false;
    }
    return true;
}

void drop_buffer(HPBUFFERARB buffer, HDC dc) {
    if (buffer && dc) wglReleasePbufferDCARB(buffer, dc);
    if (buffer) wglDestroyPbufferARB(buffer);
}

}  // namespace

GlStage* gl_stage_open(int width, int height, std::string& error) {
    if (!register_class()) {
        error = "no window class for the OpenGL context";
        return nullptr;
    }
    auto* stage = new GlStage();
    stage->window = CreateWindowExW(0, kClassName, L"", WS_POPUP, 0, 0, 16, 16, nullptr, nullptr, GetModuleHandleW(nullptr), nullptr);
    stage->window_dc = stage->window ? GetDC(stage->window) : nullptr;
    if (!stage->window_dc) {
        error = "no window for the OpenGL context";
        gl_stage_close(stage);
        return nullptr;
    }

    PIXELFORMATDESCRIPTOR pfd = {};
    pfd.nSize = sizeof(pfd);
    pfd.nVersion = 1;
    pfd.dwFlags = PFD_DRAW_TO_WINDOW | PFD_SUPPORT_OPENGL;
    pfd.iPixelType = PFD_TYPE_RGBA;
    pfd.cColorBits = 32;
    const int basic = ChoosePixelFormat(stage->window_dc, &pfd);
    if (basic == 0 || !SetPixelFormat(stage->window_dc, basic, &pfd)) {
        error = "this display has no OpenGL pixel format";
        gl_stage_close(stage);
        return nullptr;
    }
    HGLRC first = wglCreateContext(stage->window_dc);
    if (!first || !wglMakeCurrent(stage->window_dc, first)) {
        if (first) wglDeleteContext(first);
        error = "this machine has no OpenGL";
        gl_stage_close(stage);
        return nullptr;
    }
    glewExperimental = GL_TRUE;
    const GLenum glew = glewInit();
    const bool can = glew == GLEW_OK && WGLEW_ARB_pixel_format && WGLEW_ARB_pbuffer && WGLEW_ARB_create_context;
    if (can) {
        const int wanted[] = {
            WGL_DRAW_TO_PBUFFER_ARB, GL_TRUE,
            WGL_SUPPORT_OPENGL_ARB, GL_TRUE,
            WGL_PIXEL_TYPE_ARB, WGL_TYPE_RGBA_ARB,
            WGL_COLOR_BITS_ARB, 32,
            WGL_ALPHA_BITS_ARB, 8,
            WGL_DEPTH_BITS_ARB, 16,
            0};
        UINT found = 0;
        if (!wglChoosePixelFormatARB(stage->window_dc, wanted, nullptr, 1, &stage->format, &found) || found == 0) stage->format = 0;
    }
    if (!can || stage->format == 0 || !make_buffer(stage, width, height, stage->buffer, stage->buffer_dc)) {
        const char* renderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
        error = std::string("this machine's OpenGL cannot draw off screen (") + (renderer ? renderer : "unknown") + ")";
        wglMakeCurrent(nullptr, nullptr);
        wglDeleteContext(first);
        gl_stage_close(stage);
        return nullptr;
    }
    const int version[] = {
        WGL_CONTEXT_MAJOR_VERSION_ARB, 3,
        WGL_CONTEXT_MINOR_VERSION_ARB, 3,
        WGL_CONTEXT_PROFILE_MASK_ARB, WGL_CONTEXT_CORE_PROFILE_BIT_ARB,
        0};
    stage->context = wglCreateContextAttribsARB(stage->buffer_dc, nullptr, version);
    const char* first_renderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    const std::string was = first_renderer ? first_renderer : "unknown";
    wglMakeCurrent(nullptr, nullptr);
    wglDeleteContext(first);
    if (!stage->context || !wglMakeCurrent(stage->buffer_dc, stage->context)) {
        error = "this machine's OpenGL is older than 3.3 (" + was + ")";
        gl_stage_close(stage);
        return nullptr;
    }
    // Again, for this context: projectM calls OpenGL through GLEW's pointers and never asks GLEW for them itself.
    glewExperimental = GL_TRUE;
    if (glewInit() != GLEW_OK) {
        error = "OpenGL 3.3 was made and its calls could not be found";
        gl_stage_close(stage);
        return nullptr;
    }
    // A core context starts with an error GLEW's own lookup left behind on some drivers.
    while (glGetError() != GL_NO_ERROR) {}
    return stage;
}

bool gl_stage_resize(GlStage* stage, int width, int height, std::string& error) {
    HPBUFFERARB buffer = nullptr;
    HDC dc = nullptr;
    if (!make_buffer(stage, width, height, buffer, dc) || !wglMakeCurrent(dc, stage->context)) {
        drop_buffer(buffer, dc);
        wglMakeCurrent(stage->buffer_dc, stage->context);
        error = "no buffer of that size could be made";
        return false;
    }
    drop_buffer(stage->buffer, stage->buffer_dc);
    stage->buffer = buffer;
    stage->buffer_dc = dc;
    return true;
}

void gl_stage_read(GlStage*, int width, int height, unsigned char* pixels) {
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
}

std::string gl_stage_describe(GlStage*) {
    const char* renderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    const char* version = reinterpret_cast<const char*>(glGetString(GL_VERSION));
    return std::string(renderer ? renderer : "?") + " | " + (version ? version : "?");
}

void gl_stage_close(GlStage* stage) {
    if (!stage) return;
    wglMakeCurrent(nullptr, nullptr);
    if (stage->context) wglDeleteContext(stage->context);
    drop_buffer(stage->buffer, stage->buffer_dc);
    if (stage->window && stage->window_dc) ReleaseDC(stage->window, stage->window_dc);
    if (stage->window) DestroyWindow(stage->window);
    delete stage;
}
