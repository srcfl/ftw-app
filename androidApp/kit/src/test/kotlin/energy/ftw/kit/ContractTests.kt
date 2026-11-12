package energy.ftw.kit

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The stand-in field ids are the registry's frozen fields, so none is
 * hand-written past protocol/registry.yaml. The wire port's own contract
 * test replaces this one with the stand-in.
 */
class ContractTests {
    @Test
    fun theFieldIdsAreTheRegistrys() {
        val root = assertNotNull(System.getProperty("ftw.repoRoot"), "Gradle passes ftw.repoRoot")
        val lines = File(root, "protocol/registry.yaml").readLines()
        val start = lines.indexOfFirst { it.startsWith("frozen_fields:") }
        val frozen = lines.drop(start + 1).takeWhile { it.isBlank() || it.startsWith(" ") }
            .mapNotNull { Regex("""^\s+(\d+): \{ name: (\w+)""").find(it) }
            .associate { it.groupValues[2] to it.groupValues[1].toInt() }
        assertEquals(frozen["mode"], Contract.FID.MODE)
        assertEquals(frozen["grid_w"], Contract.FID.GRID_W)
        assertEquals(frozen["pv_w"], Contract.FID.PV_W)
        assertEquals(frozen["battery_w"], Contract.FID.BATTERY_W)
        assertEquals(frozen["battery_soc"], Contract.FID.BATTERY_SOC)
        assertEquals(frozen["load_w"], Contract.FID.LOAD_W)
        assertEquals(frozen["ev_w"], Contract.FID.EV_W)
    }
}
