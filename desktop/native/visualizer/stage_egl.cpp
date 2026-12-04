#include "stage.h"

#include <EGL/egl.h>
#include <EGL/eglext.h>
#ifdef TRYPTIFY_DESKTOP_GL
// Desktop OpenGL 3.3 core through EGL: the Windows build's OpenGL, on Linux.
#define GL_GLEXT_PROTOTYPES
#include <GL/glcorearb.h>
#else
#include <GLES3/gl3.h>
#endif

struct GlStage {
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLConfig config = nullptr;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
};

namespace {

EGLDisplay open_display() {
    // A display with no screen behind it where EGL offers one: a server has no other.
    const char* extensions = eglQueryString(EGL_NO_DISPLAY, EGL_EXTENSIONS);
    if (extensions && std::string(extensions).find("EGL_MESA_platform_surfaceless") != std::string::npos) {
        auto get = reinterpret_cast<PFNEGLGETPLATFORMDISPLAYEXTPROC>(eglGetProcAddress("eglGetPlatformDisplayEXT"));
        if (get) {
            EGLDisplay display = get(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr);
            if (display != EGL_NO_DISPLAY) return display;
        }
    }
    return eglGetDisplay(EGL_DEFAULT_DISPLAY);
}

EGLSurface make_surface(GlStage* stage, int width, int height) {
    const EGLint attributes[] = {EGL_WIDTH, width, EGL_HEIGHT, height, EGL_NONE};
    return eglCreatePbufferSurface(stage->display, stage->config, attributes);
}

}  // namespace

GlStage* gl_stage_open(int width, int height, std::string& error) {
    auto* stage = new GlStage();
    stage->display = open_display();
    if (stage->display == EGL_NO_DISPLAY || !eglInitialize(stage->display, nullptr, nullptr)) {
        error = "EGL has no display here";
        delete stage;
        return nullptr;
    }
#ifdef TRYPTIFY_DESKTOP_GL
    eglBindAPI(EGL_OPENGL_API);
    const EGLint renderable = EGL_OPENGL_BIT;
#else
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint renderable = EGL_OPENGL_ES3_BIT;
#endif
    const EGLint wanted[] = {
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, renderable,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 16, EGL_NONE};
    EGLint found = 0;
    if (!eglChooseConfig(stage->display, wanted, &stage->config, 1, &found) || found == 0) {
        error = "EGL has no OpenGL ES 3 buffer of 8 bits a colour";
        gl_stage_close(stage);
        return nullptr;
    }
    stage->surface = make_surface(stage, width, height);
#ifdef TRYPTIFY_DESKTOP_GL
    const EGLint version[] = {
        EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 3,
        EGL_CONTEXT_OPENGL_PROFILE_MASK, EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT, EGL_NONE};
#else
    const EGLint version[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 0, EGL_NONE};
#endif
    stage->context = eglCreateContext(stage->display, stage->config, EGL_NO_CONTEXT, version);
    if (stage->surface == EGL_NO_SURFACE || stage->context == EGL_NO_CONTEXT ||
        !eglMakeCurrent(stage->display, stage->surface, stage->surface, stage->context)) {
        error = "no OpenGL ES 3 context could be made";
        gl_stage_close(stage);
        return nullptr;
    }
    return stage;
}

bool gl_stage_resize(GlStage* stage, int width, int height, std::string& error) {
    EGLSurface next = make_surface(stage, width, height);
    if (next == EGL_NO_SURFACE || !eglMakeCurrent(stage->display, next, next, stage->context)) {
        if (next != EGL_NO_SURFACE) eglDestroySurface(stage->display, next);
        eglMakeCurrent(stage->display, stage->surface, stage->surface, stage->context);
        error = "no buffer of that size could be made";
        return false;
    }
    eglDestroySurface(stage->display, stage->surface);
    stage->surface = next;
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
    if (stage->display != EGL_NO_DISPLAY) {
        eglMakeCurrent(stage->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (stage->context != EGL_NO_CONTEXT) eglDestroyContext(stage->display, stage->context);
        if (stage->surface != EGL_NO_SURFACE) eglDestroySurface(stage->display, stage->surface);
        // The display is left open: it is the process's, and another stage may be using it.
    }
    delete stage;
}
