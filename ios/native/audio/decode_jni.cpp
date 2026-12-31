// Kotlin's way to a Session (session.h): tf.tryptify.media.decode.NativeSession.
#include <jni.h>

#include <algorithm>

#include "session.h"

namespace {

using trmedia::Codec;
using trmedia::Session;
using trmedia::Tags;
using trmedia::Track;

Session *at(jlong handle) { return reinterpret_cast<Session *>(static_cast<intptr_t>(handle)); }

jbyteArray bytes(JNIEnv *env, const uint8_t *data, size_t size) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(size));
    if (out && size > 0) env->SetByteArrayRegion(out, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte *>(data));
    return out;
}

/** Text goes as bytes: a station's name may be in no encoding at all, which is Kotlin's to sort out. */
jbyteArray bytes(JNIEnv *env, const std::string &s) { return bytes(env, reinterpret_cast<const uint8_t *>(s.data()), s.size()); }

/** A track as numbers, in the order NativeSession.kt reads them. */
void describe(const Track &t, jlong *out) {
    const int64_t scale = std::max<int64_t>(1, t.timescale);
    out[0] = static_cast<jlong>(t.codec);
    out[1] = t.rate;
    out[2] = t.channels;
    out[3] = t.bits;
    out[4] = t.pcm.kind == trmedia::PcmLayout::Float;
    out[5] = t.bitrate;
    out[6] = t.joc;
    out[7] = t.total >= 0 ? trmedia::scaleRound(t.total, 1000000, scale) : -1;
    out[8] = t.channelMask;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeCreate(JNIEnv *, jobject, jboolean local, jboolean segmented) {
    trmedia::DemuxOptions options;
    options.local = local == JNI_TRUE;
    options.segmented = segmented == JNI_TRUE;
    return static_cast<jlong>(reinterpret_cast<intptr_t>(new Session(options)));
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeDestroy(JNIEnv *, jobject, jlong handle) { delete at(handle); }

JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeSource(JNIEnv *, jobject, jlong handle, jlong length, jboolean seekable, jint icyInterval) {
    at(handle)->source(length, seekable == JNI_TRUE);
    at(handle)->icy(icyInterval);
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeFeed(JNIEnv *env, jobject, jlong handle, jbyteArray data, jint size) {
    jbyte *p = env->GetByteArrayElements(data, nullptr);
    at(handle)->feed(reinterpret_cast<const uint8_t *>(p), static_cast<size_t>(size));
    env->ReleaseByteArrayElements(data, p, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeEndOfInput(JNIEnv *, jobject, jlong handle) { at(handle)->endOfInput(); }

JNIEXPORT jlong JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativePlan(JNIEnv *, jobject, jlong handle, jlong targetBytes, jlong maxUs) {
    return at(handle)->plan(targetBytes, maxUs);
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeSegments(JNIEnv *, jobject, jlong handle, jlong targetUs, jlong baseUs, jboolean absolute) {
    at(handle)->segments(targetUs, baseUs, absolute == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeRejoin(JNIEnv *, jobject, jlong handle) { at(handle)->rejoin(); }

JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeWantEncoded(JNIEnv *, jobject, jlong handle, jboolean on) {
    at(handle)->wantEncoded(on == JNI_TRUE);
}

JNIEXPORT jint JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativePrepare(JNIEnv *, jobject, jlong handle) { return at(handle)->prepare(); }

// Whole frames into the direct buffer from offset on, at most size bytes, or a Session::Result.
JNIEXPORT jint JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeRead(JNIEnv *env, jobject, jlong handle, jobject buffer, jint offset, jint size) {
    auto *p = static_cast<uint8_t *>(env->GetDirectBufferAddress(buffer));
    if (!p) return Session::Starved;
    return at(handle)->read(p + offset, static_cast<size_t>(size));
}

JNIEXPORT jlong JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeSeek(JNIEnv *, jobject, jlong handle, jlong us) { return at(handle)->seek(us); }

JNIEXPORT jboolean JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeJumps(JNIEnv *, jobject, jlong handle) { return at(handle)->jumps() ? JNI_TRUE : JNI_FALSE; }

JNIEXPORT jlong JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeBufferedUs(JNIEnv *, jobject, jlong handle) { return at(handle)->bufferedUs(); }

// Into numbers: describe()'s nine, then what comes out: rate, channels, whether float, whether seekable, the length in us.
JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeFormat(JNIEnv *env, jobject, jlong handle, jlongArray numbers) {
    const Session::Format f = at(handle)->format();
    jlong out[14];
    describe(f.track, out);
    out[9] = f.rate;
    out[10] = f.channels;
    out[11] = f.isFloat;
    out[12] = f.seekable;
    out[13] = f.durationUs;
    env->SetLongArrayRegion(numbers, 0, std::min<jsize>(14, env->GetArrayLength(numbers)), out);
}

JNIEXPORT jbyteArray JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeCodecs(JNIEnv *env, jobject, jlong handle) { return bytes(env, at(handle)->format().track.codecs); }

JNIEXPORT jbyteArray JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeDecoder(JNIEnv *env, jobject, jlong handle) { return bytes(env, at(handle)->format().decoder); }

JNIEXPORT jbyteArray JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeError(JNIEnv *env, jobject, jlong handle) { return bytes(env, at(handle)->error()); }

JNIEXPORT jboolean JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeUnsupported(JNIEnv *, jobject, jlong handle) { return at(handle)->unsupported() ? JNI_TRUE : JNI_FALSE; }

// Title, artist and station, each ending in a 0.
JNIEXPORT jbyteArray JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeTags(JNIEnv *env, jobject, jlong handle) {
    const Tags t = at(handle)->takeTags();
    std::string all = t.title.substr(0, t.title.find('\0'));
    all += '\0';
    all += t.artist.substr(0, t.artist.find('\0'));
    all += '\0';
    all += t.station.substr(0, t.station.find('\0'));
    all += '\0';
    return bytes(env, all);
}

// The oldest undecoded unit; its time goes into time[0].
JNIEXPORT jbyteArray JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeEncoded(JNIEnv *env, jobject, jlong handle, jlongArray time) {
    int64_t us = 0;
    const std::vector<uint8_t> unit = at(handle)->takeEncoded(us);
    const jlong t = us;
    env->SetLongArrayRegion(time, 0, 1, &t);
    return bytes(env, unit.data(), unit.size());
}

// ---- for android.media.MediaExtractor

// 1 once the tracks are known, or a Session::Result.
JNIEXPORT jint JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeProbe(JNIEnv *, jobject, jlong handle) { return at(handle)->probe(); }

// The next packet as it is in the file, its time in time[0]; null when there is none now, time[0] then a Session::Result.
JNIEXPORT jbyteArray JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativePacket(JNIEnv *env, jobject, jlong handle, jlongArray time) {
    std::vector<uint8_t> packet;
    int64_t us = 0;
    const int result = at(handle)->nextPacket(packet, us);
    const jlong said = result == 1 ? us : result;
    env->SetLongArrayRegion(time, 0, 1, &said);
    return result == 1 ? bytes(env, packet.data(), packet.size()) : nullptr;
}

JNIEXPORT jint JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeTrackCount(JNIEnv *, jobject, jlong handle) { return static_cast<jint>(at(handle)->tracks().size()); }

JNIEXPORT void JNICALL
Java_tf_tryptify_media_decode_NativeSession_nativeTrack(JNIEnv *env, jobject, jlong handle, jint index, jlongArray numbers) {
    const auto tracks = at(handle)->tracks();
    if (index < 0 || static_cast<size_t>(index) >= tracks.size()) return;
    jlong out[9];
    describe(tracks[static_cast<size_t>(index)], out);
    env->SetLongArrayRegion(numbers, 0, std::min<jsize>(9, env->GetArrayLength(numbers)), out);
}

}  // extern "C"
