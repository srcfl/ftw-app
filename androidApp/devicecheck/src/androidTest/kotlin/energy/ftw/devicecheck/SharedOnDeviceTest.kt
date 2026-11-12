package energy.ftw.devicecheck

import androidx.test.ext.junit.runners.AndroidJUnit4
import energy.ftw.shared.checks.P256Checks
import energy.ftw.shared.checks.PushChecks
import energy.ftw.shared.checks.PushVectors
import org.junit.Test
import org.junit.runner.RunWith

/**
 * :shared's checks on a device, where Conscrypt, not the JDK, does P-256
 * and SHA-256, and Android's UTF-8 decoder reads a push's CBOR text. The
 * checks are the JVM tests' own, from :shared's test fixtures.
 */
@RunWith(AndroidJUnit4::class)
class SharedOnDeviceTest {
    @Test
    fun p256Rfc6979() = P256Checks.rfc6979()

    @Test
    fun p256SignThenVerify() = P256Checks.signThenVerify()

    @Test
    fun p256Conversions() = P256Checks.conversions()

    @Test
    fun p256Refusals() = P256Checks.refusals()

    /** push-vectors.json is a test resource read in place from appleApp/, never a copy. */
    @Test
    fun everyPushVector() {
        val text = checkNotNull(javaClass.classLoader?.getResourceAsStream(PushVectors.FILE)) { "no ${PushVectors.FILE} in the test APK" }
            .use { it.readBytes().decodeToString() }
        PushVectors.parse(text).checkAll()
    }

    @Test
    fun pushTextIsStrictUtf8() = PushChecks.textIsStrictUtf8()
}
