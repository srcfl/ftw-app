package energy.ftw.kit

import kotlin.test.Test
import kotlin.test.assertEquals

class KitTest {
    @Test
    fun readsTheWireAndShared() {
        assertEquals("FTWKit", Kit.TWIN)
        assertEquals(listOf("wire", "shared"), Kit.reads)
    }
}
