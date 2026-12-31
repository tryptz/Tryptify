package com.google.zxing.common

/** Rows of dark and light. */
class BitMatrix internal constructor(val width: Int, val height: Int, private val dark: BooleanArray) {
    fun get(x: Int, y: Int): Boolean = dark[y * width + x]
}
