// The stage, for Kotlin: tf.tryptify.visualizer.GlStage.
//
//   nativeCreate(width: Int, height: Int): Long            0 when there is none: nativeLastError says why
//   nativeLastError(): String
//   nativeResize(handle: Long, width: Int, height: Int): Boolean
//   nativeMakeCurrent(handle: Long): Boolean               0 leaves the thread with no OpenGL
//   nativeFramebuffer(handle: Long): Int                   what to bind where Android binds framebuffer 0
//   nativeReadPixels(handle: Long, into: ByteBuffer or ByteArray, width: Int, height: Int): Boolean
//                                                          RGBA, the top row first
//   nativeDescribe(handle: Long): String
//   nativeDestroy(handle: Long)
//
// A stage belongs to the thread that made it current last, and projectM's
// functions that draw are called there too.

#include <jni.h>

#include <string>

#include "stage.h"

namespace {

GlStage* stage_of(jlong handle) { return reinterpret_cast<GlStage*>(handle); }

// Why the last open or resize on this thread failed.
thread_local std::string last_error;

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_tf_tryptify_visualizer_GlStage_nativeCreate(JNIEnv*, jobject, jint width, jint height) {
    last_error.clear();
    if (width <= 0 || height <= 0) {
        last_error = "a stage has a size";
        return 0;
    }
    return reinterpret_cast<jlong>(gl_stage_open(width, height, last_error));
}

JNIEXPORT jstring JNICALL
Java_tf_tryptify_visualizer_GlStage_nativeLastError(JNIEnv* env, jobject) {
    return env->NewStringUTF(last_error.c_str());
}

JNIEXPORT jboolean JNICALL
Java_tf_tryptify_visualizer_GlStage_nativeResize(JNIEnv*, jobject, jlong handle, jint width, jint height) {
    last_error.clear();
    GlStage* stage = stage_of(handle);
    if (!stage || width <= 0 || height <= 0) return JNI_FALSE;
    return gl_stage_resize(stage, width, height, last_error) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_tf_tryptify_visualizer_GlStage_nativeMakeCurrent(JNIEnv*, jobject, jlong handle) {
    return gl_stage_make_current(stage_of(handle)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_tf_tryptify_visualizer_GlStage_nativeFramebuffer(JNIEnv*, jobject, jlong handle) {
    GlStage* stage = stage_of(handle);
    return stage ? static_cast<jint>(gl_stage_framebuffer(stage)) : 0;
}

JNIEXPORT jboolean JNICALL
Java_tf_tryptify_visualizer_GlStage_nativeReadPixels(JNIEnv* env, jobject, jlong handle, jobject into, jint width, jint height) {
    GlStage* stage = stage_of(handle);
    if (!stage || !into || width <= 0 || height <= 0) return JNI_FALSE;
    auto* pixels = static_cast<unsigned char*>(env->GetDirectBufferAddress(into));
    jlong capacity = env->GetDirectBufferCapacity(into);
    if (!pixels) {
        auto bytes = static_cast<jbyteArray>(into);
        pixels = reinterpret_cast<unsigned char*>(env->GetByteArrayElements(bytes, nullptr));
        capacity = env->GetArrayLength(bytes);
    }
    // Never past the end of what Kotlin gave: a size that changed between the two sides is a refusal, not a write.
    if (!pixels || capacity < static_cast<jlong>(width) * height * 4) return JNI_FALSE;
    return gl_stage_read(stage, width, height, pixels) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_tf_tryptify_visualizer_GlStage_nativeDescribe(JNIEnv* env, jobject, jlong handle) {
    GlStage* stage = stage_of(handle);
    return env->NewStringUTF(stage ? gl_stage_describe(stage).c_str() : "");
}

JNIEXPORT void JNICALL
Java_tf_tryptify_visualizer_GlStage_nativeDestroy(JNIEnv*, jobject, jlong handle) {
    gl_stage_close(stage_of(handle));
}

}  // extern "C"
