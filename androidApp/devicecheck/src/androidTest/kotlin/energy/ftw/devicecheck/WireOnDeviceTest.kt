package energy.ftw.devicecheck

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import energy.ftw.wire.checks.CborChecks
import energy.ftw.wire.checks.InteropVectors
import energy.ftw.wire.checks.KnownAnswers
import energy.ftw.wire.checks.NoiseChecks
import org.junit.Test
import org.junit.runner.RunWith

/**
 * :wire's checks on a device, where Conscrypt, not the JDK, does X25519,
 * ChaCha20-Poly1305, AES-GCM, SHA-256 and HMAC, and Android's UTF-8 decoder reads
 * CBOR text. The checks are the JVM tests' own, from :wire's test fixtures.
 */
@RunWith(AndroidJUnit4::class)
class WireOnDeviceTest {
    @Test
    fun sha256Fips180() = KnownAnswers.sha256Fips180()

    @Test
    fun x25519Rfc7748() = KnownAnswers.x25519Rfc7748()

    @Test
    fun x25519RefusesLowOrderPoints() = KnownAnswers.x25519RefusesLowOrderPoints()

    @Test
    fun chaCha20Poly1305Rfc8439() = KnownAnswers.chaCha20Poly1305Rfc8439()

    @Test
    fun hkdfRfc5869() = KnownAnswers.hkdfRfc5869()

    @Test
    fun aes256GcmSpec() = KnownAnswers.aes256GcmSpec()

    @Test
    fun cacophonyHandshakeAndTransport() = NoiseChecks.cacophonyHandshakeAndTransport()

    /** The vector file is a test asset read in place from appleApp/, never a copy. */
    @Test
    fun sharedInteropVectors() {
        val text = InstrumentationRegistry.getInstrumentation().context.assets
            .open(InteropVectors.FILE)
            .use { it.readBytes().decodeToString() }
        NoiseChecks.sharedInteropVectors(InteropVectors.parse(text))
    }

    @Test
    fun textIsStrictUtf8() = CborChecks.textIsStrictUtf8()
}
