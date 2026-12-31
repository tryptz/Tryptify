// The phone's C++ called the way Kotlin calls it: by name through
// tryptify_jni_find, with TObjects over real arrays. tests/run.sh runs it.
#include <jni.h>

#include <cmath>
#include <cstdio>
#include <fstream>
#include <string>
#include <vector>

extern "C" TCall tryptify_jni_find(const char* symbol);
extern "C" void tryptify_jni_free(TObject* result);

static int failures = 0;
#define CHECK(condition)                                                        \
    do {                                                                        \
        if (!(condition)) {                                                     \
            fprintf(stderr, "FAILED %s:%d: %s\n", __FILE__, __LINE__, #condition); \
            ++failures;                                                         \
        }                                                                       \
    } while (0)

static TValue I(int64_t v) { TValue t; t.i = v; return t; }
static TValue F(float v) { TValue t; t.i = 0; t.f = v; return t; }
static TValue P(void* v) { TValue t; t.p = v; return t; }

static TValue call(const char* name, std::vector<TValue> args) {
    TCall f = tryptify_jni_find(name);
    if (!f) {
        fprintf(stderr, "FAILED: no %s\n", name);
        exit(1);
    }
    TValue r;
    r.i = 0;
    f(args.data(), &r);
    return r;
}

static TObject text(const char* s) { return {TOBJECT_STRING, static_cast<int32_t>(strlen(s)), const_cast<char*>(s)}; }

#define DSP "Java_tf_monochrome_android_audio_dsp_MixBusProcessor_"

static void dsp() {
    const int frames = 512;
    const int64_t engine = call(DSP "nativeCreate", {I(48000), I(frames)}).i;
    CHECK(engine != 0);
    std::vector<float> inL(frames), inR(frames), outL(frames), outR(frames);
    for (int i = 0; i < frames; ++i) inL[i] = inR[i] = 0.25f * std::sin(i * 0.05f);
    TObject a{TOBJECT_FLOATS, frames, inL.data()}, b{TOBJECT_FLOATS, frames, inR.data()};
    TObject c{TOBJECT_FLOATS, frames, outL.data()}, d{TOBJECT_FLOATS, frames, outR.data()};

    // Nothing touched: the output is the input, and the engine says so.
    TValue unchanged = call(DSP "nativeProcess", {I(engine), P(&a), P(&b), P(&c), P(&d), I(frames)});
    CHECK(unchanged.i == 1);
    CHECK(outL == inL && outR == inR);

    // The master bus (4) 6 dB down: once its smoothing settles, half as loud.
    for (int bus = 0; bus < 5; ++bus) call(DSP "nativeSetBusGain", {I(engine), I(bus), F(bus == 4 ? -6.0206f : 0.0f)});
    double in = 0, out = 0;
    for (int block = 0; block < 200; ++block) {
        call(DSP "nativeProcess", {I(engine), P(&a), P(&b), P(&c), P(&d), I(frames)});
    }
    for (int i = 0; i < frames; ++i) in += inL[i] * inL[i], out += outL[i] * outL[i];
    printf("bus gain -6 dB: ratio %.4f\n", std::sqrt(out / in));
    CHECK(std::fabs(std::sqrt(out / in) - 0.5) < 0.01);

    // A string back, and one in.
    TValue json = call(DSP "nativeGetStateJson", {I(engine)});
    auto* state = static_cast<TObject*>(json.p);
    CHECK(state && state->kind == TOBJECT_STRING && state->length > 10);
    CHECK(state && static_cast<char*>(state->data)[state->length] == 0);
    call(DSP "nativeLoadStateJson", {I(engine), P(state)});
    tryptify_jni_free(state);

    // A direct buffer.
    std::vector<float> planar(static_cast<size_t>(frames) * 2, 0.1f);
    TObject buffer{TOBJECT_BUFFER, frames * 8, planar.data()};
    call(DSP "nativeProcessPlanar", {I(engine), P(&buffer), I(2), I(frames), I(frames)});
    CHECK(planar[0] != 0.1f);
    call(DSP "nativeDestroy", {I(engine)});
}

static void archive_and_tags() {
#define RAR "Java_tf_monochrome_android_glyph_style_RarNative_"
    TObject missing = text("/no/such/file.rar");
    const int64_t rar = call(RAR "nativeOpen", {P(&missing)}).i;
    if (rar) {
        auto* error = static_cast<TObject*>(call(RAR "nativeError", {I(rar)}).p);
        printf("rar: %s\n", error ? static_cast<char*>(error->data) : "(null)");
        tryptify_jni_free(error);
        call(RAR "nativeClose", {I(rar)});
    }
    char path[] = "/no/such/song.flac";
    TObject bytes{TOBJECT_BYTES, static_cast<int32_t>(strlen(path)), path};
    CHECK(call("Java_tf_monochrome_android_data_local_tags_NativeTags_nativeRead", {P(&bytes), I(1)}).p == nullptr);
}

static void environment() {
    JNIEnv env;
    jint numbers[4] = {1, 2, 3, 4};
    TObject ints{TOBJECT_INTS, 4, numbers};
    auto array = reinterpret_cast<jintArray>(&ints);
    CHECK(env.GetIntArrayElements(array, nullptr) == numbers);
    jint out[2] = {0, 0};
    env.GetIntArrayRegion(array, 2, 2, out);
    CHECK(out[0] == 3 && out[1] == 4 && !env.ExceptionCheck());
    env.GetIntArrayRegion(array, 3, 2, out);
    CHECK(out[0] == 3 && env.ExceptionCheck());

    // A result outlives its call; an argument given back is a copy.
    TObject* given;
    {
        JNIEnv inner;
        inner.NewStringUTF("left behind");
        given = inner.giveBack(inner.NewStringUTF("kept"));
        inner.NewStringUTF("left behind too");
    }
    CHECK(given && std::string(static_cast<char*>(given->data)) == "kept");
    tryptify_jni_free(given);
    {
        JNIEnv inner;
        given = inner.giveBack(array);
    }
    CHECK(given && given->data != numbers && static_cast<jint*>(given->data)[3] == 4);
    tryptify_jni_free(given);
}

int main(int argc, char** argv) {
    CHECK(tryptify_jni_find("Java_no_such_function") == nullptr);
    CHECK(tryptify_jni_find("") == nullptr);
    // Every function the generator lists can be found.
    std::ifstream list(argc > 1 ? argv[1] : "");
    std::string name;
    int found = 0;
    while (std::getline(list, name)) {
        // Only an iPhone has these.
        if (name.find("Java_tf_tryptify_") == 0 || name.find("ProjectMNativeBridge") != std::string::npos) continue;
        if (tryptify_jni_find(name.c_str())) ++found;
        else { fprintf(stderr, "FAILED: %s is not in the tables\n", name.c_str()); ++failures; }
    }
    CHECK(found > 100);
    environment();
    dsp();
    archive_and_tags();
    printf("%d functions found, %d failures\n", found, failures);
    return failures ? 1 : 0;
}
