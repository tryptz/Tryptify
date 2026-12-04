// A place for projectM to draw with no window: an OpenGL context of the
// calling thread's own, whose framebuffer 0 is a buffer of a size we choose.
// projectM always ends a frame on framebuffer 0 (ProjectM.cpp), so that is
// where the picture is, and where it is read from.
//
// stage_egl.cpp: OpenGL ES 3 through EGL (Linux, for the tests).
// stage_wgl.cpp: OpenGL 3.3 core through WGL (Windows).
#pragma once

#include <string>

struct GlStage;

/** Makes the context and makes it current on this thread. Null, with [error] saying why, when the machine has no such OpenGL. */
GlStage* gl_stage_open(int width, int height, std::string& error);

/** A framebuffer of another size, the same context. False, with [error], when it could not be made: the old one is still there. */
bool gl_stage_resize(GlStage* stage, int width, int height, std::string& error);

/** Framebuffer 0 as RGBA bytes into [pixels] (width * height * 4), the bottom row first, as OpenGL has it. */
void gl_stage_read(GlStage* stage, int width, int height, unsigned char* pixels);

/** "renderer | version", for the log. */
std::string gl_stage_describe(GlStage* stage);

void gl_stage_close(GlStage* stage);
