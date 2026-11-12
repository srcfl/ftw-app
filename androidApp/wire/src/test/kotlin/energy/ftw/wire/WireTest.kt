package energy.ftw.wire

import kotlin.test.Test
import kotlin.test.assertEquals

class WireTest {
    @Test
    fun namesItsTwinOnIphoneAndReadsShared() {
        assertEquals("FTWWire", Wire.TWIN)
        assertEquals(listOf("shared"), Wire.reads)
    }
}
