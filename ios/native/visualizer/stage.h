// A place for OpenGL to draw with no window: a context, and a framebuffer of a
// size we choose, whose picture is read back. For projectM it is framebuffer 0
// (shim/gl/stage_gl.h).
//
// A stage is current on one thread at a time. Every call here but
// gl_stage_open, and every OpenGL call that draws on it, is made on the thread
// that last made it current.
#pragma once

#include <string>

struct GlStage;

/** Makes the stage and makes it current. Null, with [error] saying why, when there is no such OpenGL. */
GlStage* gl_stage_open(int width, int height, std::string& error);

/** Another size, the same context. False, with [error], when it could not be made: the old one is still there. */
bool gl_stage_resize(GlStage* stage, int width, int height, std::string& error);

/** Makes it current on the calling thread, its framebuffer bound; with null, nothing is. */
bool gl_stage_make_current(GlStage* stage);

/** The framebuffer drawn on. */
unsigned gl_stage_framebuffer(const GlStage* stage);

/** The picture as RGBA bytes into [pixels] (width * height * 4), the top row first. False when the size is not the stage's. */
bool gl_stage_read(GlStage* stage, int width, int height, unsigned char* pixels);

/** "renderer | version", for the log. */
std::string gl_stage_describe(GlStage* stage);

void gl_stage_close(GlStage* stage);
