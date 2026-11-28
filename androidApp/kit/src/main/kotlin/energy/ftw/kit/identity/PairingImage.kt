package energy.ftw.kit.identity

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.ReaderException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader

/**
 * A pairing link read from a picture or screenshot of the QR. It takes the
 * same path as a camera scan, including on a phone with no second screen.
 *
 * The iPhone reads the picture's bytes with Core Image. A JVM module has no
 * image decoder that Android shares, so `:app` decodes the picture and
 * hands over its pixels, and ZXing finds the codes. It needs neither the
 * camera nor Play services.
 */
public object PairingImage {
    /**
     * The first QR in the picture that [Enrollment] accepts, or null.
     * [argb] holds [width] times [height] pixels, row by row, as Android's
     * `Bitmap.getPixels` gives them.
     */
    public fun link(argb: IntArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || argb.size.toLong() < width.toLong() * height) return null
        val picture = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, argb)))
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        )
        // Every code in the picture first; the one reader alone finds a
        // code the search for many can miss.
        val texts = try {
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
        return texts.firstOrNull { text ->
            try {
                Enrollment.parseScanned(text)
                true
            } catch (_: EnrollmentError) {
                false
            }
        }
    }
}
