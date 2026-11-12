package energy.ftw.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class SharedTest {
    @Test
    fun standsAlone() {
        assertEquals("FTWShared", Shared.TWIN)
        assertEquals(emptyList(), Shared.reads)
    }
}
