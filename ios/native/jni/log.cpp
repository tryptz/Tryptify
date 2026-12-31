#include <android/log.h>

#include <stdio.h>

#ifdef __APPLE__
#include <os/log.h>
#endif

int __android_log_write(int priority, const char* tag, const char* text) {
#ifdef __APPLE__
    static os_log_t log = os_log_create("tf.tryptify", "native");
    // Debug and info lines are not kept by the system unless asked for; default ones are.
    const os_log_type_t type = priority >= ANDROID_LOG_FATAL ? OS_LOG_TYPE_FAULT
        : priority >= ANDROID_LOG_ERROR ? OS_LOG_TYPE_ERROR
        : priority >= ANDROID_LOG_INFO ? OS_LOG_TYPE_DEFAULT
        : OS_LOG_TYPE_DEBUG;
    os_log_with_type(log, type, "%{public}s: %{public}s", tag ? tag : "", text ? text : "");
#else
    fprintf(stderr, "%d %s: %s\n", priority, tag ? tag : "", text ? text : "");
#endif
    return 1;
}

int __android_log_vprint(int priority, const char* tag, const char* format, va_list args) {
    char line[1024];
    vsnprintf(line, sizeof line, format, args);
    return __android_log_write(priority, tag, line);
}

int __android_log_print(int priority, const char* tag, const char* format, ...) {
    va_list args;
    va_start(args, format);
    const int written = __android_log_vprint(priority, tag, format, args);
    va_end(args);
    return written;
}
