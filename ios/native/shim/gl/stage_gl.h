// OpenGL ES 3 for projectM on iPhone. Every GL header projectM and SOIL2 ask
// for ends here (GLES3/gl3.h, OpenGL/gl3.h).
//
// An iPhone's OpenGL has no framebuffer 0: there is no window behind a
// context. projectM ends each frame on framebuffer 0, and unbinds to it, so
// for projectM 0 means the stage's own framebuffer (visualizer/stage.h). That
// is all that changes here; projectM's sources stay as they are.
#pragma once

#include <OpenGLES/ES3/gl.h>
#include <OpenGLES/ES3/glext.h>

#ifdef __cplusplus
extern "C" {
#endif

/** The framebuffer of the stage that is current on this thread, or 0. */
GLuint tryptify_stage_framebuffer(void);

static inline void tryptify_glBindFramebuffer(GLenum target, GLuint framebuffer) {
    glBindFramebuffer(target, framebuffer ? framebuffer : tryptify_stage_framebuffer());
}

/** GL_BACK is framebuffer 0's: the stage's picture is its colour attachment. */
static inline void tryptify_glDrawBuffers(GLsizei count, const GLenum* buffers) {
    if (count == 1 && buffers[0] == GL_BACK) {
        const GLenum colour = GL_COLOR_ATTACHMENT0;
        glDrawBuffers(1, &colour);
    } else {
        glDrawBuffers(count, buffers);
    }
}

#ifdef __cplusplus
}
#endif

#ifndef TRYPTIFY_STAGE_ITSELF
#define glBindFramebuffer tryptify_glBindFramebuffer
#define glDrawBuffers tryptify_glDrawBuffers
#endif
