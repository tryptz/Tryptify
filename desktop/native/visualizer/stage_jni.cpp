// The stage, for the JVM: tf.tryptify.desktop.visualizer.GlStage.
//
// Everything here is called on one thread, the one that opened the stage:
// an OpenGL context belongs to the thread it is current on, and projectM
// (the phone's JNI, in the same library) draws into whatever is current.

#include <jni.h>

#include <string>

#include "stage.h"

namespace {

GlStage* stage_of(jlong handle) { return reinterpret_cast<GlStage*>(handle); }

// Why the last open or resize on this thread failed. A thread's own: two stages are never opened on one.
thread_local std::string last_error;

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_tf_tryptify_desktop_visualizer_GlStage_nativeOpen(JNIEnv*, jclass, jint width, jint height) {
    last_error.clear();
    if (width <= 0 || height <= 0) {
        last_error = "a stage has a size";
        return 0;
    }
    return reinterpret_cast<jlong>(gl_stage_open(width, height, last_error));
}

JNIEXPORT jstring JNICALL
Java_tf_tryptify_desktop_visualizer_GlStage_nativeLastError(JNIEnv* env, jclass) {
    return env->NewStringUTF(last_error.c_str());
}

JNIEXPORT jboolean JNICALL
Java_tf_tryptify_desktop_visualizer_GlStage_nativeResize(JNIEnv*, jclass, jlong handle, jint width, jint height) {
    last_error.clear();
    GlStage* stage = stage_of(handle);
    if (!stage || width <= 0 || height <= 0) return JNI_FALSE;
    return gl_stage_resize(stage, width, height, last_error) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_tf_tryptify_desktop_visualizer_GlStage_nativeRead(JNIEnv* env, jclass, jlong handle, jobject buffer, jint width, jint height) {
    GlStage* stage = stage_of(handle);
    if (!stage || !buffer || width <= 0 || height <= 0) return JNI_FALSE;
    auto* pixels = static_cast<unsigned char*>(env->GetDirectBufferAddress(buffer));
    const jlong capacity = env->GetDirectBufferCapacity(buffer);
    // Never past the end of what the JVM gave: a size that changed between the two sides is a refusal, not a write.
    if (!pixels || capacity < static_cast<jlong>(width) * height * 4) return JNI_FALSE;
    gl_stage_read(stage, width, height, pixels);
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_tf_tryptify_desktop_visualizer_GlStage_nativeDescribe(JNIEnv* env, jclass, jlong handle) {
    GlStage* stage = stage_of(handle);
    return env->NewStringUTF(stage ? gl_stage_describe(stage).c_str() : "");
}

JNIEXPORT void JNICALL
Java_tf_tryptify_desktop_visualizer_GlStage_nativeClose(JNIEnv*, jclass, jlong handle) {
    gl_stage_close(stage_of(handle));
}

}  // extern "C"
