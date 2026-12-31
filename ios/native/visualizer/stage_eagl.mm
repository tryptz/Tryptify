// The stage on iPhone: OpenGL ES 3 through EAGL. OpenGLES.framework has been
// deprecated since iOS 12 and is still there, drawn by Metal underneath.
#define TRYPTIFY_STAGE_ITSELF
#include "stage.h"

#import <OpenGLES/EAGL.h>

#include <cstring>
#include <vector>

#include "stage_gl.h"

struct GlStage {
    EAGLContext* context = nil;
    GLuint framebuffer = 0;
    GLuint colour = 0;
    GLuint depth = 0;
    int width = 0;
    int height = 0;
};

namespace {

thread_local GlStage* current = nullptr;

/** The buffers a stage draws on, for a new size. The stage is left as it was when they cannot be made. */
bool make_buffers(GlStage* stage, int width, int height, std::string& error) {
    GLint largest = 0;
    glGetIntegerv(GL_MAX_RENDERBUFFER_SIZE, &largest);
    if (width > largest || height > largest) {
        error = "the machine's OpenGL draws at most " + std::to_string(largest) + " pixels across";
        return false;
    }
    GLuint framebuffer = 0;
    GLuint buffers[2] = {0, 0};
    glGenFramebuffers(1, &framebuffer);
    glGenRenderbuffers(2, buffers);
    glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
    glBindRenderbuffer(GL_RENDERBUFFER, buffers[0]);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, width, height);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, buffers[0]);
    glBindRenderbuffer(GL_RENDERBUFFER, buffers[1]);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, width, height);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, buffers[1]);
    glBindRenderbuffer(GL_RENDERBUFFER, 0);
    const GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
        error = "no buffer of that size could be made (" + std::to_string(status) + ")";
        glBindFramebuffer(GL_FRAMEBUFFER, stage->framebuffer);
        glDeleteFramebuffers(1, &framebuffer);
        glDeleteRenderbuffers(2, buffers);
        return false;
    }
    glViewport(0, 0, width, height);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
    if (stage->framebuffer) {
        const GLuint old[2] = {stage->colour, stage->depth};
        glDeleteFramebuffers(1, &stage->framebuffer);
        glDeleteRenderbuffers(2, old);
    }
    stage->framebuffer = framebuffer;
    stage->colour = buffers[0];
    stage->depth = buffers[1];
    stage->width = width;
    stage->height = height;
    return true;
}

}  // namespace

extern "C" GLuint tryptify_stage_framebuffer(void) { return current ? current->framebuffer : 0; }

GlStage* gl_stage_open(int width, int height, std::string& error) {
    @autoreleasepool {
        auto* stage = new GlStage();
        stage->context = [[EAGLContext alloc] initWithAPI:kEAGLRenderingAPIOpenGLES3];
        if (!stage->context || !gl_stage_make_current(stage)) {
            error = "no OpenGL ES 3 context could be made";
            delete stage;
            return nullptr;
        }
        if (!make_buffers(stage, width, height, error)) {
            gl_stage_close(stage);
            return nullptr;
        }
        return stage;
    }
}

bool gl_stage_resize(GlStage* stage, int width, int height, std::string& error) {
    if (width == stage->width && height == stage->height) return true;
    return gl_stage_make_current(stage) && make_buffers(stage, width, height, error);
}

bool gl_stage_make_current(GlStage* stage) {
    @autoreleasepool {
        // What the old context still has to do is sent before it is left, as Apple asks.
        if (current && current != stage) glFlush();
        if (![EAGLContext setCurrentContext:stage ? stage->context : nil]) return false;
        current = stage;
        if (stage && stage->framebuffer) glBindFramebuffer(GL_FRAMEBUFFER, stage->framebuffer);
        return true;
    }
}

unsigned gl_stage_framebuffer(const GlStage* stage) { return stage->framebuffer; }

bool gl_stage_read(GlStage* stage, int width, int height, unsigned char* pixels) {
    if (width != stage->width || height != stage->height || !gl_stage_make_current(stage)) return false;
    glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glPixelStorei(GL_PACK_ROW_LENGTH, 0);
    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    // OpenGL's first row is the bottom one, a picture's is the top.
    const size_t row = static_cast<size_t>(width) * 4;
    std::vector<unsigned char> held(row);
    for (int top = 0, bottom = height - 1; top < bottom; ++top, --bottom) {
        unsigned char* a = pixels + top * row;
        unsigned char* b = pixels + bottom * row;
        memcpy(held.data(), a, row);
        memcpy(a, b, row);
        memcpy(b, held.data(), row);
    }
    return true;
}

std::string gl_stage_describe(GlStage* stage) {
    if (!gl_stage_make_current(stage)) return "?";
    const char* renderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    const char* version = reinterpret_cast<const char*>(glGetString(GL_VERSION));
    return std::string(renderer ? renderer : "?") + " | " + (version ? version : "?");
}

void gl_stage_close(GlStage* stage) {
    if (!stage) return;
    if (gl_stage_make_current(stage) && stage->framebuffer) {
        const GLuint buffers[2] = {stage->colour, stage->depth};
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glDeleteFramebuffers(1, &stage->framebuffer);
        glDeleteRenderbuffers(2, buffers);
    }
    gl_stage_make_current(nullptr);
    stage->context = nil;
    delete stage;
}
