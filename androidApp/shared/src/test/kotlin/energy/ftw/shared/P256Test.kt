package energy.ftw.shared

import energy.ftw.shared.checks.P256Checks
import kotlin.test.Test

/** The P-256 helper against RFC 6979 and the refusals CryptoKit makes; :devicecheck runs the same checks. */
class P256Test {
    @Test
    fun rfc6979() = P256Checks.rfc6979()

    @Test
    fun signThenVerify() = P256Checks.signThenVerify()

    @Test
    fun conversions() = P256Checks.conversions()

    @Test
    fun refusals() = P256Checks.refusals()
}
