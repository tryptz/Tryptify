package androidx.activity

/** Where the finger is on its way back: [progress] 0 to 1, from the left edge (0) or the right (1). */
class BackEventCompat(val touchX: Float, val touchY: Float, val progress: Float, val swipeEdge: Int) {
    companion object {
        const val EDGE_LEFT = 0
        const val EDGE_RIGHT = 1
        const val EDGE_NONE = 2
    }
}
