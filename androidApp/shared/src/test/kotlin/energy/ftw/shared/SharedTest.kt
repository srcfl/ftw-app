package energy.ftw.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class SharedTest {
    @Test
    fun readsTheWire() {
        assertEquals("FTWShared", Shared.TWIN)
        assertEquals(listOf("wire"), Shared.reads)
    }
}
