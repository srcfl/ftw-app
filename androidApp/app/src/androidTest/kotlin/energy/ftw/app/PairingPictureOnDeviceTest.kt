package energy.ftw.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import energy.ftw.kit.identity.Enrollment
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A picture of the pairing QR, read on a device as the photo picker hands
 * it over (`readPicture`): the twin of Swift's `PairingImageTests`, whose
 * pictures Android decodes with the platform's own decoder.
 *
 *   ./gradlew :app:connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=energy.ftw.app.PairingPictureOnDeviceTest
 */
@RunWith(AndroidJUnit4::class)
class PairingPictureOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun picture(name: String, bytes: ByteArray): Uri = Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(bytes) })

    /**
     * A QR 5,130 pixels a side, larger than any phone's screenshot: it is
     * read at a size that fits, and gives the link.
     */
    @Test
    fun aHugePictureOfTheQRGivesTheLink() {
        val bytes = instrumentation.context.assets.open("pairing-qr-huge.png").use { it.readBytes() }
        val expected = Enrollment(ByteArray(32) { 7 }, ByteArray(16) { 1 }, "", ByteArray(32) { 9 }, home = "abcdefghijklmnopqrstuvwx23").url()
        assertEquals(expected, readPicture(context, picture("huge.png", bytes)))
    }

    /** Bytes that are no picture give nothing, as Swift's `anyOtherPictureGivesNothing` has it. */
    @Test
    fun bytesThatAreNoPictureGiveNothing() {
        assertNull(readPicture(context, picture("not-a-picture.png", "not a picture".encodeToByteArray())))
    }
}
