// JNI for tf.monochrome.android.audio.transcribe.WhisperNative. Every handle is a
// pointer the Kotlin side owns and frees; a zero handle is ignored, so a
// mistake there does nothing rather than crash.
#include <jni.h>

#include <memory>
#include <string>

#include "whisper.h"
#include "whisper_bridge.h"

namespace {

whisper_context* context(jlong handle) { return reinterpret_cast<whisper_context*>(handle); }
lyrics_ai::WhisperJob* job(jlong handle) { return reinterpret_cast<lyrics_ai::WhisperJob*>(handle); }

std::string utf(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_systemInfo(JNIEnv* env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}

// The model file at `path`, on the CPU, with the alignment heads `heads`
// names (see lyrics_ai::load); 0 if it cannot be read as a model.
JNIEXPORT jlong JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_load(JNIEnv* env, jobject, jstring path, jint heads) {
    return reinterpret_cast<jlong>(lyrics_ai::load(utf(env, path).c_str(), heads));
}

JNIEXPORT void JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_free(JNIEnv*, jobject, jlong ctx) {
    if (ctx) whisper_free(context(ctx));
}

JNIEXPORT jlong JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_newJob(JNIEnv*, jobject) {
    return reinterpret_cast<jlong>(new lyrics_ai::WhisperJob());
}

JNIEXPORT void JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_freeJob(JNIEnv*, jobject, jlong handle) {
    delete job(handle);
}

JNIEXPORT void JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_cancel(JNIEnv*, jobject, jlong handle) {
    if (handle) job(handle)->cancel.store(true);
}

JNIEXPORT jint JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_progress(JNIEnv*, jobject, jlong handle) {
    return handle ? job(handle)->progress.load() : 0;
}

JNIEXPORT jint JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_status(JNIEnv*, jobject, jlong handle) {
    return handle ? job(handle)->status.load() : -1;
}

// Blocks until done or cancelled: call it off the main thread. `pcm` is a
// direct FloatBuffer of 16 kHz mono samples, `count` of them: native memory,
// so a long song is not held on the Java heap. Returns the transcript's bytes
// (see whisper_bridge.h), empty when cancelled or failed.
JNIEXPORT jbyteArray JNICALL
Java_tf_monochrome_android_audio_transcribe_WhisperNative_transcribe(
    JNIEnv* env, jobject, jlong ctx, jlong handle, jobject pcm, jint count, jstring language, jint threads) {
    std::string out;
    if (ctx && handle && pcm && count > 0) {
        const auto* samples = static_cast<const float*>(env->GetDirectBufferAddress(pcm));
        // Capacity in elements for a FloatBuffer; -1 when it is not direct.
        const jlong capacity = env->GetDirectBufferCapacity(pcm);
        if (samples && capacity >= count) {
            const std::string lang = utf(env, language);
            out = lyrics_ai::transcribe(context(ctx), samples, count, lang.empty() ? "auto" : lang.c_str(), threads, *job(handle));
        } else {
            job(handle)->status.store(-1);
        }
    } else if (handle) {
        job(handle)->status.store(-1);
    }
    jbyteArray result = env->NewByteArray(static_cast<jsize>(out.size()));
    if (result && !out.empty()) {
        env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte*>(out.data()));
    }
    return result;
}

}  // extern "C"
