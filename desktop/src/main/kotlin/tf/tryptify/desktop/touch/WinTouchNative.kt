package tf.tryptify.desktop.touch

/**
 * The native half of touch on Windows: `desktop/native/touch/tryptify_touch.cpp`,
 * built as `tryptify_touch.dll`. Nothing here may be called before
 * [NativeLibraries.loadTouch] has said the library is in.
 *
 * The names and signatures below are the library's exports. Renaming one, or
 * moving this object to another package, breaks the link at the first call
 * and not at build time; `WinTouchWindowsTest` is what notices.
 */
internal object WinTouchNative {

    /** Ints per contact in the array [onFrame] is given. */
    const val INTS_PER_CONTACT = 6

    /**
     * Where frames go. Set once by [WinTouch] before any window is hooked.
     * Called on the window's own thread (AWT's toolkit thread), never the
     * event thread: it must not block and must not touch Compose.
     */
    @Volatile
    var sink: ((token: Int, ageMillis: Int, clientW: Int, clientH: Int, contacts: IntArray) -> Boolean)? = null

    /**
     * Called from the window procedure with one frame of contacts: id,
     * client x, client y, phase, kind, pressure (0..1024) for each. False
     * tells the native side nobody took it.
     */
    @JvmStatic
    fun onFrame(token: Int, ageMillis: Int, clientW: Int, clientH: Int, contacts: IntArray): Boolean =
        try {
            sink?.invoke(token, ageMillis, clientW, clientH, contacts) ?: false
        } catch (t: Throwable) {
            // An exception must never travel back into a window procedure.
            System.err.println("WinTouch: frame dropped: $t")
            false
        }

    /** Hooks the window [hwnd] of this process. [token] comes back with its frames. */
    @JvmStatic external fun nInstall(hwnd: Long, token: Int): Boolean

    /** Off, the hook passes everything on and Windows' mouse promotion is all there is. */
    @JvmStatic external fun nSetEnabled(hwnd: Long, enabled: Boolean): Boolean

    /** 1 unhooked, 2 left in place switched off (someone subclassed after us), 0 nothing done. */
    @JvmStatic external fun nUninstall(hwnd: Long): Int

    /** pressed | ours shl 8 | legacy shl 16 | ignored shl 24, or -1 without a hook. */
    @JvmStatic external fun nState(hwnd: Long): Int

    /** An HRESULT: 0 done, 1 Windows declined, negative failed. */
    @JvmStatic external fun nTouchKeyboard(hwnd: Long, show: Boolean): Int

    /** Mouse messages kept from AWT since the library loaded. */
    @JvmStatic external fun nSwallowedMouse(): Int

    /** What this PC and this window offer, one line. */
    @JvmStatic external fun nDescribe(hwnd: Long): String

    // For tests and the self-test: contacts made up in the library and sent
    // through the window's real procedure.

    /** [data]: id, client x, client y, POINTER_FLAG_* per contact. [changed]: whose message it is. */
    @JvmStatic external fun nSimulateTouch(hwnd: Long, data: IntArray, changed: Int): Boolean
    @JvmStatic external fun nSimulateMessage(hwnd: Long, msg: Int, wParamLow: Int, lParam: Long, fakeId: Boolean): Boolean
    @JvmStatic external fun nSimulateMouse(hwnd: Long, msg: Int, buttons: Int, x: Int, y: Int, promoted: Boolean): Boolean
    @JvmStatic external fun nSimulateEnd()

    // Touch injected into Windows itself. 0, or the Windows error code.

    @JvmStatic external fun nInjectInit(maxContacts: Int): Int

    /** [data]: id, screen x, screen y, POINTER_FLAG_* per contact. */
    @JvmStatic external fun nInjectTouch(data: IntArray): Int

    // What tryptify_touch.cpp calls a contact's phase and kind.
    fun phaseOf(code: Int): ContactPhase? = when (code) {
        0 -> ContactPhase.Down
        1 -> ContactPhase.Move
        2 -> ContactPhase.Up
        3 -> ContactPhase.Cancel
        4 -> ContactPhase.Hover
        5 -> ContactPhase.HoverExit
        else -> null
    }

    fun kindOf(code: Int): ContactKind = when (code) {
        1 -> ContactKind.Pen
        2 -> ContactKind.Eraser
        else -> ContactKind.Finger
    }

    /** A frame from the array the library sends. Contacts it cannot read are left out. */
    fun decode(contacts: IntArray, timeMillis: Long): RawFrame {
        val n = contacts.size / INTS_PER_CONTACT
        val out = ArrayList<RawContact>(n)
        for (i in 0 until n) {
            val o = i * INTS_PER_CONTACT
            val phase = phaseOf(contacts[o + 3]) ?: continue
            out += RawContact(
                id = contacts[o],
                x = contacts[o + 1].toFloat(),
                y = contacts[o + 2].toFloat(),
                phase = phase,
                kind = kindOf(contacts[o + 4]),
                pressure = (contacts[o + 5] / 1024f).coerceIn(0f, 1f),
            )
        }
        return RawFrame(timeMillis, out)
    }

    // Windows' own numbers, for the simulated contacts.
    const val POINTER_FLAG_NEW = 0x1
    const val POINTER_FLAG_INRANGE = 0x2
    const val POINTER_FLAG_INCONTACT = 0x4
    const val POINTER_FLAG_PRIMARY = 0x2000
    const val POINTER_FLAG_CANCELED = 0x8000
    const val POINTER_FLAG_DOWN = 0x10000
    const val POINTER_FLAG_UPDATE = 0x20000
    const val POINTER_FLAG_UP = 0x40000
    const val WM_POINTERCAPTURECHANGED = 0x024C
    const val WM_POINTERLEAVE = 0x024A
    const val WM_MOUSEMOVE = 0x0200
    const val WM_LBUTTONDOWN = 0x0201
    const val WM_LBUTTONUP = 0x0202
    const val MK_LBUTTON = 0x0001
}
