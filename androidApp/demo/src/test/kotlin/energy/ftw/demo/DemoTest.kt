package energy.ftw.demo

import kotlin.test.Test
import kotlin.test.assertEquals

class DemoTest {
    @Test
    fun readsTheKit() {
        assertEquals("FTWDemo", Demo.TWIN)
        assertEquals(listOf("kit"), Demo.reads)
    }
}
