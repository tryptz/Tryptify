// Windows has no <unistd.h>. The phone's projectM bridge asks it for two
// things, to write and remove the file that names the preset being loaded.
#pragma once

#include <io.h>
#include <process.h>

inline int getpid() { return _getpid(); }
inline int unlink(const char* path) { return _unlink(path); }
