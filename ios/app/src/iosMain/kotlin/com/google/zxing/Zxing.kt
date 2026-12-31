package com.google.zxing

import com.google.zxing.common.BitMatrix

// ZXing, a Java library, for iPhone: the one code the app draws, a QR code,
// made by iOS's own Core Image.

enum class BarcodeFormat { QR_CODE }
enum class EncodeHintType { ERROR_CORRECTION, CHARACTER_SET, MARGIN }

class WriterException(message: String? = null) : Exception(message)

interface Writer {
    fun encode(contents: String, format: BarcodeFormat, width: Int, height: Int, hints: Map<EncodeHintType, *>?): BitMatrix
}
