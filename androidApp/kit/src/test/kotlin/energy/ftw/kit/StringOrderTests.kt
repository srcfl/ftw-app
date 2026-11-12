package energy.ftw.kit

import energy.ftw.kit.format.Flow
import energy.ftw.kit.state.ControlCheck
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.InControl
import energy.ftw.kit.state.ModeHome
import energy.ftw.kit.state.SourcesModel
import energy.ftw.shared.SourceState
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Source
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * New on Android: names sort as Swift's `<` sorts them, by Unicode scalar
 * after canonical composition, wherever the iPhone sorts names:
 * InControl's quiet devices (NowModels.swift 451), a node's devices
 * (SourcesModel.swift 110), the dashboard's drivers (Flow.swift 106) and
 * ControlCheck's key (ControlCheck.swift 60). The expected orders are
 * what Swift gives on this Mac.
 */
class StringOrderTests {
    /** U+FF5E, the fullwidth tilde: one UTF-16 unit. */
    private val tilde = "～"

    /** U+1F600: two UTF-16 units, the first of them below U+FF5E. */
    private val face = "😀"

    private fun drivers(vararg names: String) =
        checkNotNull(parseJson("""{"drivers":{${names.joinToString(",") { """"$it":{"status":"ok","pv_w":-100}""" }}}}""".encodeToByteArray()))

    @Test
    fun aScalarAboveFFFFSortsAfterOneBelowIt() {
        assertEquals(listOf("a", "b", "z", tilde, face), listOf("b", "a", face, tilde, "z").sortedWith(swiftOrder))
        assertEquals(0, swiftOrder.compare("é", "é"))
        assertTrue(swiftOrder.compare("éa", "éz") < 0)
        assertTrue(swiftOrder.compare("ab", "abc") < 0)
        assertTrue(swiftOrder.compare("abc", "ab") > 0)
    }

    @Test
    fun inControlNamesTheFirstQuietDeviceInSwiftsOrder() {
        val quiet = mapOf(
            "a" to Source("meter", face, 0.0, 10_000.0, SourceState.DOWN),
            "b" to Source("inverter", tilde, 0.0, 10_000.0, SourceState.DOWN),
        )
        val answer = InControl.answer(streaming = true, lastKnownMs = null, dispatchBlockedBy = emptyList(), sources = quiet)
        assertEquals(tilde, answer.detail)
    }

    @Test
    fun aNodesDevicesAndTheDashboardsDriversGoInSwiftsOrder() {
        val status = drivers(face, tilde)
        assertEquals(listOf(tilde, face), SourcesModel.devices(status)[EnergyNode.SOLAR]?.map { it.name })
        assertEquals(listOf("pv-$tilde", "pv-$face"), Flow.readings(status).nodes.filter { it.role == Flow.Role.PV }.map { it.id })
    }

    @Test
    fun controlChecksKeyListsQuietSourcesInSwiftsOrder() = runTest {
        val home = ModeHome(this)
        home.sources = mapOf("p1meter" to "live", face to "down", tilde to "down")
        home.stream()
        val check = ControlCheck(home.site, backgroundScope)
        assertTrue("$tilde,$face" in check.key, check.key)
    }
}
