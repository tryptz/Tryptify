package com.google.zxing.qrcode

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.Writer
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreImage.CIContext
import platform.CoreImage.CIFilter
import platform.CoreImage.filterWithName
import platform.CoreImage.kCIFormatRGBA8
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.setValue

class QRCodeWriter : Writer {
    fun encode(contents: String, format: BarcodeFormat, width: Int, height: Int): BitMatrix = encode(contents, format, width, height, null)

    override fun encode(contents: String, format: BarcodeFormat, width: Int, height: Int, hints: Map<EncodeHintType, *>?): BitMatrix {
        require(contents.isNotEmpty()) { "Found empty contents" }
        require(width >= 0 && height >= 0) { "Requested dimensions are too small: ${width}x$height" }
        val code = modules(contents, hints?.get(EncodeHintType.ERROR_CORRECTION)?.toString() ?: "L")
        val margin = hints?.get(EncodeHintType.MARGIN)?.toString()?.toInt() ?: 4
        // As ZXing draws it: whole pixels a module, the rest left light around it.
        val side = code.size + 2 * margin
        val outWidth = maxOf(width, side)
        val outHeight = maxOf(height, side)
        val scale = minOf(outWidth / side, outHeight / side)
        val left = (outWidth - code.size * scale) / 2
        val top = (outHeight - code.size * scale) / 2
        val dark = BooleanArray(outWidth * outHeight)
        for (y in 0 until code.size * scale) for (x in 0 until code.size * scale) {
            if (code[y / scale][x / scale]) dark[(top + y) * outWidth + left + x] = true
        }
        return BitMatrix(outWidth, outHeight, dark)
    }

    /** The code a pixel a module, without the light edge Core Image puts around it. */
    private fun modules(contents: String, level: String): Array<BooleanArray> {
        val bytes = contents.encodeToByteArray()
        val message = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.convert()) }
        val filter = CIFilter.filterWithName("CIQRCodeGenerator") ?: throw WriterException("no QR codes on this iOS")
        filter.setValue(message, forKey = "inputMessage")
        filter.setValue(level, forKey = "inputCorrectionLevel")
        val image = filter.outputImage ?: throw WriterException("Data too big")
        val side = image.extent.useContents { size.width.toInt() }
        val pixels = ByteArray(side * side * 4)
        pixels.usePinned {
            CIContext().render(image, toBitmap = it.addressOf(0), rowBytes = (side * 4).convert(), bounds = image.extent, format = kCIFormatRGBA8, colorSpace = null)
        }
        val dark = Array(side) { y -> BooleanArray(side) { x -> (pixels[(y * side + x) * 4].toInt() and 0xFF) < 128 } }
        val edge = dark.indexOfFirst { row -> row.any { it } }
        if (edge < 0) throw WriterException("Core Image drew an empty code")
        val code = Array(side - 2 * edge) { y -> BooleanArray(side - 2 * edge) { x -> dark[y + edge][x + edge] } }
        // The corner with no square in it is the bottom right one, whichever way up the rows came.
        val upright = (code.size - 7 until code.size).all { code[0][it] }
        return if (upright) code else code.reversedArray()
    }
}
