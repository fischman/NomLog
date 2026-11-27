package org.fischman.m2fp

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer

/** Finds a product barcode (UPC-A, UPC-E, EAN-13, EAN-8) in greyscale camera frames. */
class BarcodeDecoder {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.UPC_A, BarcodeFormat.UPC_E, BarcodeFormat.EAN_13, BarcodeFormat.EAN_8),
            DecodeHintType.TRY_HARDER to true,
        ))
    }

    /**
     * The barcode in the [width] x [height] image whose rows of 8-bit luminance are in [y], as the number the food
     * database keys on, or null. The bars may run along either axis.
     */
    fun decode(y: ByteArray, width: Int, height: Int): Long? =
        scan(y, width, height) ?: scan(rotate(y, width, height), height, width)

    private fun scan(y: ByteArray, w: Int, h: Int): Long? = try {
        val r = reader.decodeWithState(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(y, w, h, 0, 0, w, h, false))))
        barcodeNumber(r.text, upcE = r.barcodeFormat == BarcodeFormat.UPC_E)
    } catch (e: ReaderException) {
        null
    } finally {
        reader.reset()
    }

    /** The image turned a quarter turn. */
    private fun rotate(y: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        for (row in 0 until h) for (col in 0 until w) out[col * h + (h - 1 - row)] = y[row * w + col]
        return out
    }
}
