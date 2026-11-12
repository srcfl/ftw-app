package energy.ftw.shared

import energy.ftw.shared.checks.PushChecks
import kotlin.test.Test

/** The push checks :devicecheck also runs: every push vector, and strict UTF-8 through the public road. */
class PushChecksTest {
    @Test
    fun everyPushVector() = VectorFiles.push.checkAll()

    @Test
    fun textIsStrictUtf8() = PushChecks.textIsStrictUtf8()
}
