// Stands in for Android's <android/log.h> so the phone's projectM bridge
// (app/src/main/cpp/projectm_bridge.cpp) compiles for the desktop as it is.
// A line goes to stderr, where the app's own log picks it up.
#pragma once

#include <cstdarg>
#include <cstdio>

enum {
    ANDROID_LOG_VERBOSE = 2,
    ANDROID_LOG_DEBUG = 3,
    ANDROID_LOG_INFO = 4,
    ANDROID_LOG_WARN = 5,
    ANDROID_LOG_ERROR = 6,
};

inline int __android_log_print(int priority, const char* tag, const char* format, ...) {
    static const char kLevels[] = "??VDIWE";
    const char level = (priority >= ANDROID_LOG_VERBOSE && priority <= ANDROID_LOG_ERROR) ? kLevels[priority] : '?';
    std::fprintf(stderr, "%c/%s: ", level, tag ? tag : "");
    va_list args;
    va_start(args, format);
    const int written = std::vfprintf(stderr, format, args);
    va_end(args);
    std::fputc('\n', stderr);
    return written;
}
