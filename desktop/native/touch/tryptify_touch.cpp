// Fingers and pens on the Tryptify window, read from Windows.
//
// Compose for Desktop hears a finger only as the mouse Windows makes up for
// it, and a list does not scroll under a mouse drag (docs/windows-port.md,
// "Touch"). This library sits in front of the window's own procedure, takes
// the pointer messages a finger or pen sends, and hands each frame of them
// to the JVM (WinTouchNative.onFrame), which feeds Compose real touch.
//
// Everything else, the mouse included, goes on to AWT untouched, in native
// code: the JVM is entered for touch and pen frames and nothing more.
//
// The rules, each a way touch goes wrong on a PC:
//
// - A contact belongs to one side from landing to lifting: to the JVM
//   ("ours"), to Windows' mouse promotion ("legacy"), or to nobody
//   ("ignored"). Taking only part of a contact's messages is undefined on
//   Windows, and is how a tap ends up clicking twice or not at all.
// - A message of ours returns 0 and never reaches DefWindowProc, so Windows
//   promotes nothing. A promoted mouse message that turns up anyway is
//   dropped.
// - The mouse is held off while a finger is down: its moves would pull the
//   scene's pointers apart. A mouse click ends the touch instead, so a
//   contact Windows never lifts cannot shut the mouse out.
// - A contact the system takes away (WM_POINTERCAPTURECHANGED: an edge
//   swipe, another window) is a cancel, never a lift.
// - Nothing here outlives the window: WM_NCDESTROY puts the window's own
//   procedure back and frees the hook.
//
// Built by desktop/native/CMakeLists.txt, with MSVC on the build machine.
// MinGW builds it too, for a compile check on Linux, without the touch
// keyboard (a WinRT call).

#include <windows.h>

#include <jni.h>

#include <atomic>
#include <cstdio>
#include <cwchar>
#include <mutex>
#include <string>
#include <vector>

#if defined(_MSC_VER)
#include <inputpaneinterop.h>
#include <roapi.h>
#include <windows.ui.viewmanagement.h>
#include <wrl/client.h>
#include <wrl/wrappers/corewrappers.h>
#endif

#ifndef WM_TABLET_QUERYSYSTEMGESTURESTATUS
#define WM_TABLET_QUERYSYSTEMGESTURESTATUS 0x02CC
#endif
#ifndef TABLET_DISABLE_PRESSANDHOLD
#define TABLET_DISABLE_PRESSANDHOLD 0x00000001
#define TABLET_DISABLE_PENTAPFEEDBACK 0x00000008
#define TABLET_DISABLE_PENBARRELFEEDBACK 0x00000010
#define TABLET_DISABLE_FLICKS 0x00010000
#endif

namespace {

// What WinTouchNative.onFrame is told about each contact. Keep in step with
// WinTouchNative.kt.
constexpr int kIntsPerContact = 6;
enum Phase : jint { kDown = 0, kMove = 1, kUp = 2, kCancel = 3, kHover = 4, kHoverExit = 5 };
enum Kind : jint { kFinger = 0, kPen = 1, kEraser = 2 };

constexpr int kMaxContacts = 32;

// Messages Windows makes up from a finger or pen carry this in their extra
// information (Microsoft, "System events and mouse messages").
constexpr ULONG_PTR kPromotedMask = 0xFFFFFF00;
constexpr ULONG_PTR kPromotedSignature = 0xFF515700;

// How long after a contact left to Windows the mouse messages Windows makes
// from it are still let through: the click of a tap arrives after the lift.
constexpr ULONGLONG kLegacyGraceMillis = 1500;

// Control operations, sent to the hooked window so they run on its thread.
enum Control : WPARAM {
    kControlEnable = 1,
    kControlUnhook = 2,
    kControlState = 3,
    kControlKeyboard = 4,
    kControlDeliver = 5,
};

JavaVM* g_vm = nullptr;
jclass g_class = nullptr;
jmethodID g_onFrame = nullptr;
ATOM g_propAtom = 0;
UINT g_controlMessage = 0;
std::atomic<long> g_swallowedMouse{0};

struct Hook {
    HWND hwnd = nullptr;
    WNDPROC original = nullptr;
    jint token = 0;
    bool enabled = false;
    // All below: the window's thread only.
    std::vector<UINT32> ours;     // contacts the JVM is told about
    std::vector<UINT32> pressed;  // those of ours on the screen right now
    std::vector<UINT32> legacy;   // left to Windows until they lift
    std::vector<UINT32> ignored;  // answered by nobody until they lift
    ULONGLONG lastLegacyTick = 0;
};

bool contains(const std::vector<UINT32>& v, UINT32 id) {
    for (UINT32 x : v) {
        if (x == id) return true;
    }
    return false;
}

void erase(std::vector<UINT32>& v, UINT32 id) {
    for (size_t i = 0; i < v.size(); ++i) {
        if (v[i] == id) {
            v.erase(v.begin() + static_cast<std::ptrdiff_t>(i));
            return;
        }
    }
}

void add(std::vector<UINT32>& v, UINT32 id) {
    if (!contains(v, id)) v.push_back(id);
}

Hook* hookOf(HWND hwnd) {
    if (g_propAtom == 0) return nullptr;
    return static_cast<Hook*>(GetPropW(hwnd, MAKEINTATOM(g_propAtom)));
}

// ---------------------------------------------------------------------------
// Where pointer information comes from. Windows, except for the contacts a
// test makes up (WinTouchNative.simulate*), which exist only in this table:
// they let the window procedure be run on a machine where nothing can be
// injected into the system. Never set outside tests.
// ---------------------------------------------------------------------------

// Pointer ids are 16 bits in a message's wParam; the made-up ones sit at the
// top, and are looked at only while a test has put some there.
constexpr UINT32 kFakeIdBase = 0xF000;

struct FakePointer {
    UINT32 id = 0;
    POINTER_INPUT_TYPE type = PT_TOUCH;
    POINTER_TOUCH_INFO touch{};
    POINTER_PEN_INFO pen{};
};
std::mutex g_fakeMutex;
std::vector<FakePointer> g_fakes;
std::atomic<bool> g_fakeActive{false};
std::atomic<LONG_PTR> g_fakeExtraInfo{0};
std::atomic<bool> g_fakeExtraInfoSet{false};

bool isFake(UINT32 id) { return g_fakeActive.load() && id >= kFakeIdBase; }

BOOL pointerType(UINT32 id, POINTER_INPUT_TYPE* type) {
    if (isFake(id)) {
        std::lock_guard<std::mutex> lock(g_fakeMutex);
        for (const FakePointer& f : g_fakes) {
            if (f.id == id) {
                *type = f.type;
                return TRUE;
            }
        }
        return FALSE;
    }
    return GetPointerType(id, type);
}

BOOL frameTouchInfo(UINT32 id, UINT32* count, POINTER_TOUCH_INFO* infos) {
    if (isFake(id)) {
        std::lock_guard<std::mutex> lock(g_fakeMutex);
        UINT32 n = 0;
        for (const FakePointer& f : g_fakes) {
            if (f.type == PT_TOUCH && n < *count) infos[n++] = f.touch;
        }
        *count = n;
        return n > 0;
    }
    return GetPointerFrameTouchInfo(id, count, infos);
}

BOOL touchInfo(UINT32 id, POINTER_TOUCH_INFO* info) {
    if (isFake(id)) {
        std::lock_guard<std::mutex> lock(g_fakeMutex);
        for (const FakePointer& f : g_fakes) {
            if (f.id == id && f.type == PT_TOUCH) {
                *info = f.touch;
                return TRUE;
            }
        }
        return FALSE;
    }
    return GetPointerTouchInfo(id, info);
}

BOOL penInfo(UINT32 id, POINTER_PEN_INFO* info) {
    if (isFake(id)) {
        std::lock_guard<std::mutex> lock(g_fakeMutex);
        for (const FakePointer& f : g_fakes) {
            if (f.id == id && f.type == PT_PEN) {
                *info = f.pen;
                return TRUE;
            }
        }
        return FALSE;
    }
    return GetPointerPenInfo(id, info);
}

void skipFrame(UINT32 id) {
    if (!isFake(id)) SkipPointerFrameMessages(id);
}

ULONG_PTR messageExtraInfo() {
    if (g_fakeExtraInfoSet.load()) return static_cast<ULONG_PTR>(g_fakeExtraInfo.load());
    return static_cast<ULONG_PTR>(GetMessageExtraInfo());
}

// ---------------------------------------------------------------------------
// Into the JVM.
// ---------------------------------------------------------------------------

JNIEnv* currentEnv() {
    if (g_vm == nullptr) return nullptr;
    JNIEnv* env = nullptr;
    const jint got = g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_8);
    if (got == JNI_OK) return env;
    if (got == JNI_EDETACHED) {
        // AWT's own thread is a Java thread; this is for a window of anyone
        // else's. A daemon, so it never holds the JVM open.
        if (g_vm->AttachCurrentThreadAsDaemon(reinterpret_cast<void**>(&env), nullptr) == JNI_OK) return env;
    }
    return nullptr;
}

// A frame of contacts to the JVM. False when it did not take them.
bool deliver(Hook* h, const jint* data, int contacts, DWORD ageMillis) {
    if (contacts <= 0) return true;
    JNIEnv* env = currentEnv();
    if (env == nullptr || g_class == nullptr || g_onFrame == nullptr) return false;
    RECT client{};
    GetClientRect(h->hwnd, &client);
    const jsize length = static_cast<jsize>(contacts * kIntsPerContact);
    jintArray array = env->NewIntArray(length);
    if (array == nullptr) {
        env->ExceptionClear();
        return false;
    }
    env->SetIntArrayRegion(array, 0, length, data);
    const jboolean taken = env->CallStaticBooleanMethod(
        g_class, g_onFrame, h->token, static_cast<jint>(ageMillis),
        static_cast<jint>(client.right - client.left), static_cast<jint>(client.bottom - client.top), array);
    bool ok = taken == JNI_TRUE;
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        ok = false;
    }
    env->DeleteLocalRef(array);
    return ok;
}

DWORD ageOf(DWORD messageTime) {
    if (messageTime == 0) return 0;
    const DWORD age = GetTickCount() - messageTime;  // wraps with the tick count
    return age > 1000 ? 0 : age;
}

void put(jint* data, int index, UINT32 id, POINT client, Phase phase, Kind kind, UINT32 pressure1024) {
    jint* p = data + index * kIntsPerContact;
    p[0] = static_cast<jint>(id);
    p[1] = static_cast<jint>(client.x);
    p[2] = static_cast<jint>(client.y);
    p[3] = phase;
    p[4] = kind;
    p[5] = static_cast<jint>(pressure1024 > 1024 ? 1024 : pressure1024);
}

// One of ours ends without counting as a tap.
void cancelOne(Hook* h, UINT32 id) {
    const bool wasPressed = contains(h->pressed, id);
    erase(h->ours, id);
    erase(h->pressed, id);
    if (!wasPressed) return;
    jint data[kIntsPerContact];
    put(data, 0, id, POINT{0, 0}, kCancel, kFinger, 0);
    deliver(h, data, 1, 0);
}

// Every contact of ours ends as a cancel, and is answered by nobody until
// it lifts: handing a finger that is still down to Windows half-way would
// be taking part of its messages.
void cancelAll(Hook* h) {
    if (h->ours.empty()) return;
    jint data[kMaxContacts * kIntsPerContact];
    int n = 0;
    for (UINT32 id : h->pressed) {
        if (n < kMaxContacts) put(data, n++, id, POINT{0, 0}, kCancel, kFinger, 0);
    }
    for (UINT32 id : h->ours) add(h->ignored, id);
    h->ours.clear();
    h->pressed.clear();
    deliver(h, data, n, 0);
}

bool anyMouseButtonDown() {
    return GetKeyState(VK_LBUTTON) < 0 || GetKeyState(VK_RBUTTON) < 0 || GetKeyState(VK_MBUTTON) < 0;
}

// Whose is this contact? Decided at its first message, kept to its last.
enum class Route { Ours, Legacy, Ignored };

Route routeOf(Hook* h, UINT32 id, bool landing) {
    if (contains(h->ours, id)) return Route::Ours;
    if (contains(h->legacy, id)) return Route::Legacy;
    if (contains(h->ignored, id)) return Route::Ignored;
    // First sight of it.
    if (!h->enabled || !h->legacy.empty() || !landing) {
        // The JVM is not taking touch, a contact is already being promoted
        // by Windows (a frame shared with ours could not be skipped), or it
        // landed before the hook: Windows has it.
        add(h->legacy, id);
        return Route::Legacy;
    }
    if (anyMouseButtonDown() && !isFake(id)) {
        // A finger landing during a mouse drag would take the mouse's
        // release with it.
        add(h->ignored, id);
        return Route::Ignored;
    }
    add(h->ours, id);
    return Route::Ours;
}

bool onTouch(Hook* h, UINT msg, UINT32 id) {
    const Route route = routeOf(h, id, msg == WM_POINTERDOWN);
    if (route == Route::Legacy) {
        h->lastLegacyTick = GetTickCount64();
        if (msg == WM_POINTERUP) erase(h->legacy, id);
        return false;
    }
    if (route == Route::Ignored) {
        if (msg == WM_POINTERUP) erase(h->ignored, id);
        return true;
    }

    POINTER_TOUCH_INFO infos[kMaxContacts];
    UINT32 count = kMaxContacts;
    if (!frameTouchInfo(id, &count, infos) || count == 0) {
        count = 1;
        if (!touchInfo(id, &infos[0])) {
            // Windows no longer knows it: it is gone.
            cancelOne(h, id);
            return true;
        }
    }

    jint data[kMaxContacts * kIntsPerContact];
    int n = 0;
    DWORD age = 0;
    for (UINT32 i = 0; i < count && n < kMaxContacts; ++i) {
        const POINTER_INFO& info = infos[i].pointerInfo;
        const UINT32 pid = info.pointerId;
        if (pid != id) {
            // Another finger in the same frame. Ours unless it is somebody
            // else's already.
            if (contains(h->legacy, pid) || contains(h->ignored, pid)) continue;
            if (!contains(h->ours, pid)) {
                if ((info.pointerFlags & POINTER_FLAG_DOWN) == 0) continue;
                add(h->ours, pid);
            }
        }
        Phase phase;
        if (info.pointerFlags & POINTER_FLAG_CANCELED) {
            phase = kCancel;
        } else if (info.pointerFlags & POINTER_FLAG_UP) {
            phase = kUp;
        } else if (info.pointerFlags & POINTER_FLAG_DOWN) {
            phase = kDown;
        } else if (info.pointerFlags & POINTER_FLAG_INCONTACT) {
            phase = kMove;
        } else {
            continue;  // a finger near the screen: nothing to say
        }
        if (phase == kUp || phase == kCancel) {
            erase(h->ours, pid);
            erase(h->pressed, pid);
        } else {
            add(h->pressed, pid);
        }
        POINT pt = info.ptPixelLocation;
        ScreenToClient(h->hwnd, &pt);
        const UINT32 pressure = (infos[i].touchMask & TOUCH_MASK_PRESSURE) ? infos[i].pressure : 1024;
        put(data, n++, pid, pt, phase, kFinger, pressure);
        if (i == 0) age = ageOf(info.dwTime);
    }
    deliver(h, data, n, age);
    // The frame's other fingers each have a message of their own waiting,
    // saying what this one already said.
    skipFrame(id);
    return true;
}

bool onPen(Hook* h, UINT msg, UINT32 id) {
    // A pen is seen before it touches (it hovers), so its first message is
    // its landing as far as routing goes.
    const bool known = contains(h->ours, id) || contains(h->legacy, id) || contains(h->ignored, id);
    const Route route = routeOf(h, id, !known || msg == WM_POINTERDOWN);
    if (route == Route::Legacy) {
        h->lastLegacyTick = GetTickCount64();
        return false;
    }
    if (route == Route::Ignored) return true;

    POINTER_PEN_INFO pen{};
    if (!penInfo(id, &pen)) {
        cancelOne(h, id);
        return true;
    }
    const POINTER_INFO& info = pen.pointerInfo;
    const Kind kind = (pen.penFlags & (PEN_FLAG_ERASER | PEN_FLAG_INVERTED)) ? kEraser : kPen;
    Phase phase;
    if (info.pointerFlags & POINTER_FLAG_CANCELED) {
        phase = kCancel;
    } else if (info.pointerFlags & POINTER_FLAG_UP) {
        phase = kUp;
    } else if (info.pointerFlags & POINTER_FLAG_DOWN) {
        phase = kDown;
    } else if (info.pointerFlags & POINTER_FLAG_INCONTACT) {
        phase = kMove;
    } else if (info.pointerFlags & POINTER_FLAG_INRANGE) {
        phase = kHover;
    } else {
        phase = kHoverExit;
    }
    if (phase == kDown || phase == kMove) {
        add(h->pressed, id);
    } else {
        erase(h->pressed, id);
    }
    if (phase == kCancel || phase == kHoverExit) erase(h->ours, id);
    POINT pt = info.ptPixelLocation;
    ScreenToClient(h->hwnd, &pt);
    const bool touching = phase == kDown || phase == kMove;
    const UINT32 pressure = (pen.penMask & PEN_MASK_PRESSURE) ? pen.pressure : (touching ? 1024u : 0u);
    jint data[kIntsPerContact];
    put(data, 0, id, pt, phase, kind, pressure);
    deliver(h, data, 1, ageOf(info.dwTime));
    return true;
}

bool onPointer(Hook* h, UINT msg, WPARAM wParam) {
    const UINT32 id = GET_POINTERID_WPARAM(wParam);
    POINTER_INPUT_TYPE type = PT_POINTER;
    if (!pointerType(id, &type)) {
        // Windows cannot say what it is. If it was ours, it is over.
        if (contains(h->ours, id)) {
            cancelOne(h, id);
            return true;
        }
        if (contains(h->ignored, id)) {
            erase(h->ignored, id);
            return true;
        }
        erase(h->legacy, id);
        return false;
    }
    if (type == PT_TOUCH) return onTouch(h, msg, id);
    if (type == PT_PEN) return onPen(h, msg, id);
    return false;  // the mouse and the touchpad are AWT's
}

// The system took the pointer: an edge swipe, another window, a lock screen.
bool onPointerLost(Hook* h, UINT32 id) {
    if (contains(h->ours, id)) {
        cancelOne(h, id);
        return true;
    }
    if (contains(h->ignored, id)) {
        erase(h->ignored, id);
        return true;
    }
    erase(h->legacy, id);
    return false;
}

// A pointer left: a pen out of range, or a contact that is simply gone.
bool onPointerLeave(Hook* h, WPARAM wParam) {
    const UINT32 id = GET_POINTERID_WPARAM(wParam);
    if (contains(h->ours, id)) {
        if (contains(h->pressed, id)) {
            cancelOne(h, id);
        } else {
            // A pen that hovered away.
            erase(h->ours, id);
            jint data[kIntsPerContact];
            put(data, 0, id, POINT{0, 0}, kHoverExit, kPen, 0);
            deliver(h, data, 1, 0);
        }
        return true;
    }
    if (contains(h->ignored, id)) {
        erase(h->ignored, id);
        return true;
    }
    erase(h->legacy, id);
    return false;
}

bool isButtonDown(UINT msg) {
    switch (msg) {
        case WM_LBUTTONDOWN:
        case WM_LBUTTONDBLCLK:
        case WM_RBUTTONDOWN:
        case WM_RBUTTONDBLCLK:
        case WM_MBUTTONDOWN:
        case WM_MBUTTONDBLCLK:
        case WM_XBUTTONDOWN:
        case WM_XBUTTONDBLCLK:
            return true;
        default:
            return false;
    }
}

// True when AWT must not see this mouse message.
bool onMouse(Hook* h, UINT msg) {
    if (msg == WM_MOUSEWHEEL || msg == WM_MOUSEHWHEEL) return false;
    const bool promoted = (messageExtraInfo() & kPromotedMask) == kPromotedSignature;
    if (promoted) {
        // Windows made this up from a finger or a pen. The JVM has had that
        // contact as touch, unless it was one left to Windows.
        if (!h->enabled) return false;
        if (!h->legacy.empty()) return false;
        if (h->lastLegacyTick != 0 && GetTickCount64() - h->lastLegacyTick < kLegacyGraceMillis) return false;
        return true;
    }
    if (h->pressed.empty()) return false;
    if (isButtonDown(msg)) {
        // The listener took the mouse while a finger is down, or Windows
        // never lifted a contact. The touch ends; the click goes through.
        cancelAll(h);
        return false;
    }
    return true;
}

#if defined(_MSC_VER)
// Windows' own touch keyboard, asked for the way Windows documents for a
// desktop window. Whether it comes up is Windows' decision (a hardware
// keyboard, the listener's typing settings): S_FALSE means it declined.
HRESULT touchKeyboard(HWND hwnd, bool show) {
    using Microsoft::WRL::ComPtr;
    using Microsoft::WRL::Wrappers::HStringReference;
    namespace vm = ABI::Windows::UI::ViewManagement;

    ComPtr<IInputPaneInterop> interop;
    HRESULT hr = RoGetActivationFactory(
        HStringReference(RuntimeClass_Windows_UI_ViewManagement_InputPane).Get(), IID_PPV_ARGS(&interop));
    if (FAILED(hr)) return hr;
    ComPtr<vm::IInputPane2> pane;
    hr = interop->GetForWindow(GetAncestor(hwnd, GA_ROOT), IID_PPV_ARGS(&pane));
    if (FAILED(hr)) return hr;
    boolean done = FALSE;
    hr = show ? pane->TryShow(&done) : pane->TryHide(&done);
    if (FAILED(hr)) return hr;
    return done ? S_OK : S_FALSE;
}
#else
HRESULT touchKeyboard(HWND, bool) { return E_NOTIMPL; }
#endif

LRESULT CALLBACK hookProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam);

// Puts the window's own procedure back. False when somebody subclassed the
// window after us: their chain still calls ours, so the hook must stay,
// switched off.
bool unhook(Hook* h) {
    cancelAll(h);
    h->enabled = false;
    const auto current = reinterpret_cast<WNDPROC>(GetWindowLongPtrW(h->hwnd, GWLP_WNDPROC));
    if (current != hookProc) return false;
    SetWindowLongPtrW(h->hwnd, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(h->original));
    RemovePropW(h->hwnd, MAKEINTATOM(g_propAtom));
    delete h;
    return true;
}

// A message for the tests to put through the window's procedure, on the
// window's own thread. Windows refuses a WM_POINTER message sent from
// another thread whose pointer id it does not know (the first run on a
// Windows machine: SendMessageTimeout failed at once for every made-up
// contact, while a mouse message sent the same way went through), so the
// message is carried over inside the control message and called from here.
struct Delivery {
    UINT msg;
    WPARAM wParam;
    LPARAM lParam;
};

LRESULT onControl(Hook* h, WPARAM op, LPARAM arg) {
    switch (op) {
        case kControlDeliver: {
            const auto* d = reinterpret_cast<const Delivery*>(arg);
            if (d == nullptr) return 0;
            // The procedure the window has now: this hook first, then
            // whatever it hands on to, exactly as for a message from Windows.
            const HWND hwnd = h->hwnd;
            const auto current = reinterpret_cast<WNDPROC>(GetWindowLongPtrW(hwnd, GWLP_WNDPROC));
            CallWindowProcW(current, hwnd, d->msg, d->wParam, d->lParam);
            return 1;
        }
        case kControlEnable:
            if (arg == 0 && h->enabled) cancelAll(h);
            h->enabled = arg != 0;
            return 1;
        case kControlUnhook:
            return unhook(h) ? 1 : 2;
        case kControlState:
            return static_cast<LRESULT>(
                (h->pressed.size() & 0xFF) | ((h->ours.size() & 0xFF) << 8) | ((h->legacy.size() & 0xFF) << 16) |
                ((h->ignored.size() & 0xFF) << 24));
        case kControlKeyboard:
            return static_cast<LRESULT>(touchKeyboard(h->hwnd, arg != 0));
        default:
            return 0;
    }
}

LRESULT CALLBACK hookProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    Hook* h = hookOf(hwnd);
    if (h == nullptr) return DefWindowProcW(hwnd, msg, wParam, lParam);
    const WNDPROC original = h->original;

    if (msg == g_controlMessage && g_controlMessage != 0) return onControl(h, wParam, lParam);

    switch (msg) {
        case WM_POINTERDOWN:
        case WM_POINTERUPDATE:
        case WM_POINTERUP:
            if (onPointer(h, msg, wParam)) return 0;
            break;
        case WM_POINTERCAPTURECHANGED:
            if (onPointerLost(h, GET_POINTERID_WPARAM(wParam))) return 0;
            break;
        case WM_POINTERLEAVE:
            if (onPointerLeave(h, wParam)) return 0;
            break;
        case WM_TABLET_QUERYSYSTEMGESTURESTATUS:
            // A held finger is a long press here, not Windows' right click,
            // and a flicked pen is a scroll, not Windows' flick. This also
            // keeps a contact left to Windows usable: held, it is a held
            // mouse button, which Compose takes for a long press.
            return TABLET_DISABLE_PRESSANDHOLD | TABLET_DISABLE_PENTAPFEEDBACK | TABLET_DISABLE_PENBARRELFEEDBACK |
                   TABLET_DISABLE_FLICKS;
        case WM_NCDESTROY: {
            // The window is going. Nothing of ours may outlive it.
            h->ours.clear();
            h->pressed.clear();
            if (reinterpret_cast<WNDPROC>(GetWindowLongPtrW(hwnd, GWLP_WNDPROC)) == hookProc) {
                SetWindowLongPtrW(hwnd, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(original));
            }
            RemovePropW(hwnd, MAKEINTATOM(g_propAtom));
            delete h;
            return CallWindowProcW(original, hwnd, msg, wParam, lParam);
        }
        default:
            if (msg >= WM_MOUSEFIRST && msg <= WM_MOUSELAST && onMouse(h, msg)) {
                g_swallowedMouse.fetch_add(1);
                return 0;
            }
            break;
    }
    return CallWindowProcW(original, hwnd, msg, wParam, lParam);
}

// Runs [op] on the window's own thread and waits for it, but not for ever:
// a window whose thread is stuck must not take the caller with it.
bool control(HWND hwnd, Control op, LPARAM arg, LRESULT* result) {
    if (g_controlMessage == 0 || hookOf(hwnd) == nullptr) return false;
    DWORD_PTR out = 0;
    if (SendMessageTimeoutW(hwnd, g_controlMessage, op, arg, SMTO_ABORTIFHUNG, 2000, &out) == 0) return false;
    if (result != nullptr) *result = static_cast<LRESULT>(out);
    return true;
}

// Puts [msg] through the window's procedure on the window's thread and waits
// for it. False: the window is not hooked, or its thread did not answer.
bool deliver(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (g_controlMessage == 0 || hookOf(hwnd) == nullptr) return false;
    // On the heap, and left there if the window's thread never answers: it
    // may still read it after this call has given up.
    auto* d = new Delivery{msg, wParam, lParam};
    DWORD_PTR out = 0;
    if (SendMessageTimeoutW(hwnd, g_controlMessage, kControlDeliver, reinterpret_cast<LPARAM>(d), SMTO_ABORTIFHUNG,
                            10000, &out) == 0) {
        return false;
    }
    delete d;
    return out == 1;
}

void noPressAndHoldVisuals(HWND hwnd) {
    // The ring Windows draws under a held finger, and the square of its
    // right click: a long press here is the app's own.
    BOOL off = FALSE;
    const FEEDBACK_TYPE kinds[] = {FEEDBACK_TOUCH_PRESSANDHOLD, FEEDBACK_TOUCH_RIGHTTAP, FEEDBACK_PEN_PRESSANDHOLD,
                                   FEEDBACK_PEN_RIGHTTAP};
    for (FEEDBACK_TYPE kind : kinds) SetWindowFeedbackSetting(hwnd, kind, 0, sizeof(off), &off);
}

HWND toHwnd(jlong handle) { return reinterpret_cast<HWND>(static_cast<INT_PTR>(handle)); }

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    return JNI_VERSION_1_8;
}

// Hooks a window. [token] comes back with every frame from it.
JNIEXPORT jboolean JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nInstall(
    JNIEnv* env, jclass clazz, jlong handle, jint token) {
    const HWND hwnd = toHwnd(handle);
    if (!IsWindow(hwnd)) return JNI_FALSE;
    DWORD process = 0;
    GetWindowThreadProcessId(hwnd, &process);
    if (process != GetCurrentProcessId()) return JNI_FALSE;

    if (g_class == nullptr) {
        g_class = static_cast<jclass>(env->NewGlobalRef(clazz));
        g_onFrame = env->GetStaticMethodID(clazz, "onFrame", "(IIII[I)Z");
        if (g_onFrame == nullptr) {
            env->ExceptionClear();
            return JNI_FALSE;
        }
    }
    if (g_propAtom == 0) g_propAtom = GlobalAddAtomW(L"TryptifyTouchHook");
    if (g_controlMessage == 0) g_controlMessage = RegisterWindowMessageW(L"TryptifyTouchControl");
    if (g_propAtom == 0 || g_controlMessage == 0) return JNI_FALSE;

    if (Hook* existing = hookOf(hwnd)) {
        existing->token = token;
        return JNI_TRUE;
    }

    Hook* h = new Hook();
    h->hwnd = hwnd;
    h->token = token;
    h->original = reinterpret_cast<WNDPROC>(GetWindowLongPtrW(hwnd, GWLP_WNDPROC));
    if (h->original == nullptr || !SetPropW(hwnd, MAKEINTATOM(g_propAtom), h)) {
        delete h;
        return JNI_FALSE;
    }
    // The property is there before the procedure is, so the first message
    // through hookProc finds its hook.
    SetLastError(0);
    const LONG_PTR previous = SetWindowLongPtrW(hwnd, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(hookProc));
    if (previous == 0 && GetLastError() != 0) {
        RemovePropW(hwnd, MAKEINTATOM(g_propAtom));
        delete h;
        return JNI_FALSE;
    }
    noPressAndHoldVisuals(hwnd);
    return JNI_TRUE;
}

// Whether the JVM takes touch from this window. Off, Windows' mouse
// promotion is all there is, as if the hook were not there.
JNIEXPORT jboolean JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nSetEnabled(
    JNIEnv*, jclass, jlong handle, jboolean enabled) {
    return control(toHwnd(handle), kControlEnable, enabled ? 1 : 0, nullptr) ? JNI_TRUE : JNI_FALSE;
}

// 1: unhooked. 2: switched off but left in place (the window was subclassed
// again after us). 0: there was no hook, or the window did not answer.
JNIEXPORT jint JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nUninstall(JNIEnv*, jclass, jlong handle) {
    LRESULT result = 0;
    if (!control(toHwnd(handle), kControlUnhook, 0, &result)) return 0;
    return static_cast<jint>(result);
}

// pressed | ours << 8 | legacy << 16 | ignored << 24, or -1 without a hook.
JNIEXPORT jint JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nState(JNIEnv*, jclass, jlong handle) {
    LRESULT result = 0;
    if (!control(toHwnd(handle), kControlState, 0, &result)) return -1;
    return static_cast<jint>(result);
}

// An HRESULT: 0 shown or hidden, 1 Windows declined, negative failed.
JNIEXPORT jint JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nTouchKeyboard(
    JNIEnv*, jclass, jlong handle, jboolean show) {
    LRESULT result = static_cast<LRESULT>(E_FAIL);
    if (!control(toHwnd(handle), kControlKeyboard, show ? 1 : 0, &result)) return static_cast<jint>(E_FAIL);
    return static_cast<jint>(result);
}

JNIEXPORT jint JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nSwallowedMouse(JNIEnv*, jclass) {
    return static_cast<jint>(g_swallowedMouse.load());
}

// What this PC and this window offer, for the log and the self-test.
JNIEXPORT jstring JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nDescribe(JNIEnv* env, jclass, jlong handle) {
    const HWND hwnd = toHwnd(handle);
    const int digitizer = GetSystemMetrics(SM_DIGITIZER);
    const int maxTouches = GetSystemMetrics(SM_MAXIMUMTOUCHES);
    int awareness = -2;
    unsigned dpi = 0;
    if (IsWindow(hwnd)) {
        awareness = static_cast<int>(GetAwarenessFromDpiAwarenessContext(GetWindowDpiAwarenessContext(hwnd)));
        dpi = GetDpiForWindow(hwnd);
    }
    RECT client{};
    if (IsWindow(hwnd)) GetClientRect(hwnd, &client);
    char text[256];
    std::snprintf(
        text, sizeof(text),
        "digitizer=0x%x(%s%s%s%s) maxTouches=%d dpiAwareness=%d dpi=%u client=%ldx%ld hooked=%d", digitizer,
        (digitizer & NID_READY) ? "ready" : "none", (digitizer & NID_MULTI_INPUT) ? ",multi" : "",
        (digitizer & (NID_INTEGRATED_TOUCH | NID_EXTERNAL_TOUCH)) ? ",touch" : "",
        (digitizer & (NID_INTEGRATED_PEN | NID_EXTERNAL_PEN)) ? ",pen" : "", maxTouches, awareness, dpi,
        static_cast<long>(client.right - client.left), static_cast<long>(client.bottom - client.top),
        hookOf(hwnd) != nullptr ? 1 : 0);
    return env->NewStringUTF(text);
}

// ---------------------------------------------------------------------------
// For tests: contacts made up here, put through the window's real
// procedure on its own thread ([deliver]). [data] is id, client x, client y, POINTER_FLAG_* per contact;
// [changed] is which of them the message is about.
// ---------------------------------------------------------------------------

JNIEXPORT jboolean JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nSimulateTouch(
    JNIEnv* env, jclass, jlong handle, jintArray data, jint changed) {
    const HWND hwnd = toHwnd(handle);
    const jsize length = env->GetArrayLength(data);
    const int count = static_cast<int>(length / 4);
    if (count <= 0 || changed < 0 || changed >= count) return JNI_FALSE;
    std::vector<jint> values(static_cast<size_t>(length));
    env->GetIntArrayRegion(data, 0, length, values.data());

    UINT32 changedId = 0;
    UINT32 changedFlags = 0;
    POINT changedScreen{};
    {
        std::lock_guard<std::mutex> lock(g_fakeMutex);
        g_fakes.clear();
        for (int i = 0; i < count; ++i) {
            FakePointer f;
            f.id = kFakeIdBase + static_cast<UINT32>(values[static_cast<size_t>(i) * 4]);
            f.type = PT_TOUCH;
            POINT pt{values[static_cast<size_t>(i) * 4 + 1], values[static_cast<size_t>(i) * 4 + 2]};
            ClientToScreen(hwnd, &pt);
            f.touch.pointerInfo.pointerType = PT_TOUCH;
            f.touch.pointerInfo.pointerId = f.id;
            f.touch.pointerInfo.pointerFlags = static_cast<UINT32>(values[static_cast<size_t>(i) * 4 + 3]);
            f.touch.pointerInfo.ptPixelLocation = pt;
            f.touch.pointerInfo.hwndTarget = hwnd;
            f.touch.pointerInfo.dwTime = GetTickCount();
            if (i == changed) {
                changedId = f.id;
                changedFlags = f.touch.pointerInfo.pointerFlags;
                changedScreen = pt;
            }
            g_fakes.push_back(f);
        }
    }
    g_fakeActive.store(true);
    UINT msg = WM_POINTERUPDATE;
    if (changedFlags & POINTER_FLAG_DOWN) msg = WM_POINTERDOWN;
    if (changedFlags & POINTER_FLAG_UP) msg = WM_POINTERUP;
    return deliver(hwnd, msg, MAKEWPARAM(changedId, changedFlags & 0xFFFF),
                   MAKELPARAM(changedScreen.x, changedScreen.y))
               ? JNI_TRUE
               : JNI_FALSE;
}

// Any message, as it is: WM_POINTERCAPTURECHANGED for a made-up contact,
// say. [fakeId] true adds the made-up contacts' base to the wParam's id.
JNIEXPORT jboolean JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nSimulateMessage(
    JNIEnv*, jclass, jlong handle, jint msg, jint wParamLow, jlong lParam, jboolean fakeId) {
    const UINT32 id = fakeId ? kFakeIdBase + static_cast<UINT32>(wParamLow) : static_cast<UINT32>(wParamLow);
    return deliver(toHwnd(handle), static_cast<UINT>(msg), MAKEWPARAM(id, 0), static_cast<LPARAM>(lParam))
               ? JNI_TRUE
               : JNI_FALSE;
}

// A mouse message at a client position. [promoted] marks it as one Windows
// made up from a finger.
JNIEXPORT jboolean JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nSimulateMouse(
    JNIEnv*, jclass, jlong handle, jint msg, jint buttons, jint x, jint y, jboolean promoted) {
    g_fakeExtraInfo.store(promoted ? static_cast<LONG_PTR>(kPromotedSignature | 0x80) : 0);
    g_fakeExtraInfoSet.store(true);
    const bool sent = deliver(toHwnd(handle), static_cast<UINT>(msg), static_cast<WPARAM>(buttons), MAKELPARAM(x, y));
    g_fakeExtraInfoSet.store(false);
    return sent ? JNI_TRUE : JNI_FALSE;
}

// Forgets the made-up contacts.
JNIEXPORT void JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nSimulateEnd(JNIEnv*, jclass) {
    g_fakeActive.store(false);
    std::lock_guard<std::mutex> lock(g_fakeMutex);
    g_fakes.clear();
}

// ---------------------------------------------------------------------------
// For tests and the self-test: touch injected into Windows itself, which
// then sends it to whatever window is under it, as a screen would. Not
// every machine allows it; the error code says.
// ---------------------------------------------------------------------------

// 0, or GetLastError.
JNIEXPORT jint JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nInjectInit(JNIEnv*, jclass, jint maxContacts) {
    if (InitializeTouchInjection(static_cast<UINT32>(maxContacts), TOUCH_FEEDBACK_NONE)) return 0;
    const DWORD error = GetLastError();
    return static_cast<jint>(error != 0 ? error : 1);
}

// [data] is id, screen x, screen y, POINTER_FLAG_* per contact. 0, or
// GetLastError.
JNIEXPORT jint JNICALL Java_tf_tryptify_desktop_touch_WinTouchNative_nInjectTouch(JNIEnv* env, jclass, jintArray data) {
    const jsize length = env->GetArrayLength(data);
    const int count = static_cast<int>(length / 4);
    if (count <= 0 || count > kMaxContacts) return static_cast<jint>(ERROR_INVALID_PARAMETER);
    std::vector<jint> values(static_cast<size_t>(length));
    env->GetIntArrayRegion(data, 0, length, values.data());
    POINTER_TOUCH_INFO infos[kMaxContacts];
    for (int i = 0; i < count; ++i) {
        POINTER_TOUCH_INFO& t = infos[i];
        t = POINTER_TOUCH_INFO{};
        const LONG x = values[static_cast<size_t>(i) * 4 + 1];
        const LONG y = values[static_cast<size_t>(i) * 4 + 2];
        t.pointerInfo.pointerType = PT_TOUCH;
        t.pointerInfo.pointerId = static_cast<UINT32>(values[static_cast<size_t>(i) * 4]);
        t.pointerInfo.pointerFlags = static_cast<UINT32>(values[static_cast<size_t>(i) * 4 + 3]);
        t.pointerInfo.ptPixelLocation.x = x;
        t.pointerInfo.ptPixelLocation.y = y;
        t.touchFlags = TOUCH_FLAG_NONE;
        t.touchMask = TOUCH_MASK_CONTACTAREA | TOUCH_MASK_ORIENTATION | TOUCH_MASK_PRESSURE;
        t.orientation = 90;
        t.pressure = 512;
        t.rcContact.left = x - 2;
        t.rcContact.right = x + 2;
        t.rcContact.top = y - 2;
        t.rcContact.bottom = y + 2;
    }
    if (InjectTouchInput(static_cast<UINT32>(count), infos)) return 0;
    const DWORD error = GetLastError();
    return static_cast<jint>(error != 0 ? error : 1);
}

}  // extern "C"
