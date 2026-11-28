package energy.ftw.kit.identity

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader

/**
 * A pairing link read from a picture or screenshot of the QR. It takes the
 * same path as a camera scan, including on a phone with no second screen.
 *
 * The iPhone reads the picture's bytes with Core Image and its camera's
 * frames with AVFoundation. A JVM module has no image decoder that Android
 * shares, so `:app` hands over pixels: a picture's colours, or a camera
 * frame's brightness plane as CameraX gives it. Both go through one reader
 * here, ZXing's, which needs neither Play services nor the network.
 */
public object PairingImage {
    /**
     * The first QR in the picture that [Enrollment] accepts, or null.
     * [argb] holds [width] times [height] pixels, row by row, as Android's
     * `Bitmap.getPixels` gives them.
     */
    public fun link(argb: IntArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || argb.size.toLong() < width.toLong() * height) return null
        val luminance = ByteArray(width * height)
        for (i in luminance.indices) {
            val p = argb[i]
            // ZXing's own weights for a colour pixel (RGBLuminanceSource).
            val r = p shr 16 and 0xff
            val g = p shr 8 and 0xff
            val b = p and 0xff
            luminance[i] = ((r + 2 * g + b) / 4).toByte()
        }
        return codes(luminance, width, height).firstOrNull(::isPairing)
    }

    /**
     * Every QR's text in a brightness plane, one byte a pixel: a camera
     * frame's Y plane, whose rows may be longer than [width] ([rowStride]).
     * Android's own, for the camera, which keeps what looks like an FTW link
     * as the iPhone's scanner does. Empty when the plane holds no code.
     */
    public fun codes(luminance: ByteArray, width: Int, height: Int, rowStride: Int = width): List<String> {
        if (width <= 0 || height <= 0 || rowStride < width || luminance.size.toLong() < rowStride.toLong() * (height - 1) + width) return emptyList()
        val rows = if (luminance.size >= rowStride * height) height else height - 1
        val source: LuminanceSource = try {
            PlanarYUVLuminanceSource(padded(luminance, rowStride, height, rows), rowStride, height, 0, 0, width, height, false)
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }
        val picture = BinaryBitmap(HybridBinarizer(source))
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        )
        // Every code in the picture first; the one reader alone finds a
        // code the search for many can miss.
        return try {
            QRCodeMultiReader().decodeMultiple(picture, hints).map { it.text }
        } catch (_: ReaderException) {
            emptyList()
        }.ifEmpty {
            try {
                listOf(QRCodeReader().decode(picture, hints).text)
            } catch (_: ReaderException) {
                emptyList()
            }
        }
    }

    /**
     * A camera's last row can stop at the picture's width; ZXing wants every
     * row whole, so that one row is padded.
     */
    private fun padded(luminance: ByteArray, rowStride: Int, height: Int, rows: Int): ByteArray =
        if (rows == height) luminance else luminance.copyOf(rowStride * height)

    private fun isPairing(text: String): Boolean = try {
        Enrollment.parseScanned(text)
        true
    } catch (_: EnrollmentError) {
        false
    }
}
