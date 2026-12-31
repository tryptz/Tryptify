// jni.h for iPhone: the part of JNI the phone's C++ uses, over Kotlin/Native.
//
// There is no Java here. Kotlin pins its arrays and hands their addresses over
// as TObject (below), a generated trampoline (generate_jni.py) turns the
// arguments into the C++ function's own, and this JNIEnv reads and writes those
// TObjects. So app/src/main/cpp compiles as it is, and an array's elements are
// Kotlin's own memory: nothing is copied and nothing is allocated for an audio
// block. The other half is tf.tryptify.jvm.Jni.
//
// C++ only, and only what the app needs: no classes, methods, fields or
// exceptions to throw. A use of anything else does not compile, which is the
// point: it would have nothing to stand on.
#pragma once

#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

// ── The contract with Kotlin ────────────────────────────────────────────

/** One argument or the result. Boolean to Long are sign-extended in i. */
typedef union TValue {
    int64_t i;
    double d;
    float f;
    void* p;
} TValue;

/** An object: what its data is, how many elements, where they are. */
typedef struct TObject {
    int32_t kind;
    int32_t length;
    void* data;
} TObject;

enum {
    TOBJECT_STRING = 1,  // UTF-8, length in bytes, a NUL after
    TOBJECT_BYTES = 2,
    TOBJECT_SHORTS = 3,
    TOBJECT_INTS = 4,
    TOBJECT_LONGS = 5,
    TOBJECT_FLOATS = 6,
    TOBJECT_DOUBLES = 7,
    TOBJECT_BOOLEANS = 8,
    TOBJECT_BUFFER = 9,   // a direct ByteBuffer: its address and capacity
    TOBJECT_OBJECTS = 10  // data is TObject**
};

typedef void (*TCall)(const TValue* args, TValue* ret);

/** One exported function: its JNI name and its trampoline. */
typedef struct TJniEntry {
    const char* name;
    TCall call;
} TJniEntry;

// ── JNI's own names ─────────────────────────────────────────────────────

typedef uint8_t jboolean;
typedef int8_t jbyte;
typedef uint16_t jchar;
typedef int16_t jshort;
typedef int32_t jint;
typedef int64_t jlong;
typedef float jfloat;
typedef double jdouble;
typedef jint jsize;

class _jobject {};
class _jclass : public _jobject {};
class _jstring : public _jobject {};
class _jarray : public _jobject {};
class _jobjectArray : public _jarray {};
class _jbooleanArray : public _jarray {};
class _jbyteArray : public _jarray {};
class _jshortArray : public _jarray {};
class _jintArray : public _jarray {};
class _jlongArray : public _jarray {};
class _jfloatArray : public _jarray {};
class _jdoubleArray : public _jarray {};
typedef _jobject* jobject;
typedef _jclass* jclass;
typedef _jstring* jstring;
typedef _jarray* jarray;
typedef _jobjectArray* jobjectArray;
typedef _jbooleanArray* jbooleanArray;
typedef _jbyteArray* jbyteArray;
typedef _jshortArray* jshortArray;
typedef _jintArray* jintArray;
typedef _jlongArray* jlongArray;
typedef _jfloatArray* jfloatArray;
typedef _jdoubleArray* jdoubleArray;

#define JNI_FALSE 0
#define JNI_TRUE 1
#define JNI_OK 0
#define JNI_ERR (-1)
#define JNI_COMMIT 1
#define JNI_ABORT 2
#define JNIEXPORT __attribute__((visibility("default")))
#define JNICALL

/**
 * One call's environment, on the trampoline's stack. It owns the objects the
 * call made and did not return, and frees them when the call ends, as a JVM
 * does with local references.
 */
struct _JNIEnv {
    _JNIEnv() = default;
    _JNIEnv(const _JNIEnv&) = delete;
    _JNIEnv& operator=(const _JNIEnv&) = delete;
    ~_JNIEnv() {
        while (locals_) {
            Block* next = locals_->next;
            free(locals_);
            locals_ = next;
        }
    }

    // Arrays.

    jsize GetArrayLength(jarray array) { return array ? of(array)->length : 0; }

#define TRYPTIFY_JNI_ARRAY(Name, type, KIND)                                                       \
    j##type##Array New##Name##Array(jsize length) {                                                \
        return static_cast<j##type##Array>(make(KIND, length, sizeof(j##type)));                   \
    }                                                                                              \
    j##type* Get##Name##ArrayElements(j##type##Array array, jboolean* isCopy) {                    \
        if (isCopy) *isCopy = JNI_FALSE;                                                           \
        return array ? static_cast<j##type*>(of(array)->data) : nullptr;                           \
    }                                                                                              \
    /* The elements are the array's own memory: there is nothing to write back. */                 \
    void Release##Name##ArrayElements(j##type##Array, j##type*, jint) {}                           \
    void Get##Name##ArrayRegion(j##type##Array array, jsize start, jsize count, j##type* out) {    \
        if (inside(array, start, count) && count > 0)                                              \
            memcpy(out, static_cast<j##type*>(of(array)->data) + start, bytes(count, sizeof *out)); \
    }                                                                                              \
    void Set##Name##ArrayRegion(j##type##Array array, jsize start, jsize count, const j##type* in) { \
        if (inside(array, start, count) && count > 0)                                              \
            memcpy(static_cast<j##type*>(of(array)->data) + start, in, bytes(count, sizeof *in));  \
    }

    TRYPTIFY_JNI_ARRAY(Boolean, boolean, TOBJECT_BOOLEANS)
    TRYPTIFY_JNI_ARRAY(Byte, byte, TOBJECT_BYTES)
    TRYPTIFY_JNI_ARRAY(Short, short, TOBJECT_SHORTS)
    TRYPTIFY_JNI_ARRAY(Int, int, TOBJECT_INTS)
    TRYPTIFY_JNI_ARRAY(Long, long, TOBJECT_LONGS)
    TRYPTIFY_JNI_ARRAY(Float, float, TOBJECT_FLOATS)
    TRYPTIFY_JNI_ARRAY(Double, double, TOBJECT_DOUBLES)
#undef TRYPTIFY_JNI_ARRAY

    void* GetPrimitiveArrayCritical(jarray array, jboolean* isCopy) {
        if (isCopy) *isCopy = JNI_FALSE;
        return array ? of(array)->data : nullptr;
    }
    void ReleasePrimitiveArrayCritical(jarray, void*, jint) {}

    jobject GetObjectArrayElement(jobjectArray array, jsize index) {
        if (!inside(array, index, 1)) return nullptr;
        return reinterpret_cast<jobject>(static_cast<TObject**>(of(array)->data)[index]);
    }

    // Strings: UTF-8 both ways. (A JVM's is a modified UTF-8, which differs in
    // characters outside the basic plane; the plain kind is what the C++ wants.)

    const char* GetStringUTFChars(jstring string, jboolean* isCopy) {
        if (isCopy) *isCopy = JNI_FALSE;
        return string ? static_cast<const char*>(of(string)->data) : nullptr;
    }
    void ReleaseStringUTFChars(jstring, const char*) {}
    jsize GetStringUTFLength(jstring string) { return string ? of(string)->length : 0; }
    jstring NewStringUTF(const char* chars) {
        if (!chars) return nullptr;
        const jsize length = static_cast<jsize>(strlen(chars));
        jobject string = make(TOBJECT_STRING, length, 1);
        if (string && length) memcpy(of(string)->data, chars, static_cast<size_t>(length));
        return static_cast<jstring>(string);
    }

    // Direct buffers.

    void* GetDirectBufferAddress(jobject buffer) {
        return buffer && of(buffer)->kind == TOBJECT_BUFFER ? of(buffer)->data : nullptr;
    }
    jlong GetDirectBufferCapacity(jobject buffer) {
        return buffer && of(buffer)->kind == TOBJECT_BUFFER ? of(buffer)->length : -1;
    }

    /** Whether something went wrong in this call: a region outside its array, or no memory. */
    jboolean ExceptionCheck() { return failed_ ? JNI_TRUE : JNI_FALSE; }
    void ExceptionClear() { failed_ = false; }

    /** An argument belongs to Kotlin, and what the call made is freed with it. */
    void DeleteLocalRef(jobject) {}

    /**
     * For the trampoline: a call's result, now the caller's to free with
     * tryptify_jni_free. One of the call's own arguments is copied, for that
     * memory is Kotlin's.
     */
    TObject* giveBack(jobject result) {
        if (!result) return nullptr;
        for (Block** at = &locals_; *at; at = &(*at)->next) {
            Block* block = *at;
            if (&block->object == of(result)) {
                *at = block->next;
                block->next = nullptr;
                return &block->object;
            }
        }
        const TObject* object = of(result);
        size_t size = 1;
        switch (object->kind) {
            case TOBJECT_SHORTS: size = 2; break;
            case TOBJECT_INTS: case TOBJECT_FLOATS: size = 4; break;
            case TOBJECT_LONGS: case TOBJECT_DOUBLES: size = 8; break;
            case TOBJECT_BUFFER: case TOBJECT_OBJECTS: return nullptr;  // no such function in the app
            default: break;
        }
        jobject copy = make(object->kind, object->length, size);
        if (!copy) return nullptr;
        memcpy(of(copy)->data, object->data, bytes(object->length, size));
        return giveBack(copy);
    }

    /** Frees what giveBack gave. */
    static void release(TObject* object) {
        if (object) free(reinterpret_cast<char*>(object) - offsetof(Block, object));
    }

private:
    /** An object and its elements, in one piece of memory. */
    struct Block {
        Block* next;
        void* pad;  // keeps the elements on a 16-byte step
        TObject object;
    };

    static TObject* of(jobject object) { return reinterpret_cast<TObject*>(object); }
    static size_t bytes(jsize count, size_t size) { return static_cast<size_t>(count) * size; }

    /** As a JVM: what is outside the array is not touched, and an exception is pending. */
    bool inside(jarray array, jsize start, jsize count) {
        if (array && start >= 0 && count >= 0 && start <= of(array)->length - count) return true;
        failed_ = true;
        return false;
    }

    /** Zeroed, as a new Java array is, with a NUL's room after the last element. */
    jobject make(int32_t kind, jsize length, size_t size) {
        Block* block = length < 0 ? nullptr : static_cast<Block*>(calloc(1, sizeof(Block) + bytes(length, size) + 1));
        if (!block) {
            failed_ = true;
            return nullptr;
        }
        block->object.kind = kind;
        block->object.length = length;
        block->object.data = block + 1;
        block->next = locals_;
        locals_ = block;
        return reinterpret_cast<jobject>(&block->object);
    }

    Block* locals_ = nullptr;
    bool failed_ = false;
};
typedef _JNIEnv JNIEnv;
