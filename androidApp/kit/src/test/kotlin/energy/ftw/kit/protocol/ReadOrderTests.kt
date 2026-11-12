package energy.ftw.kit.protocol

import energy.ftw.kit.carrier.Rig
import energy.ftw.kit.task
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.ApiRequest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * New on Android: the box's one API slot and its order, at the session.
 * On iPhone `LiveAskTests.readsGoInOrder` and `aPersonsRequestGoesFirst`
 * prove the same through the home's models and the demo box; those come
 * with the models.
 */
class ReadOrderTests {
    private fun get(path: String) = ApiRequest(ApiMethod.GET, path)

    /** Reads wanted in the same moment reach the box in order, whatever order they were asked in. */
    @Test
    fun readsGoInOrder() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val later = task { withContext(ReadOrder.LATER) { rig.session.api(get("/api/energy/daily")) } }
        val status = task { withContext(ReadOrder.STATUS) { rig.session.api(get("/api/status")) } }
        val chargers = task { withContext(ReadOrder.LOADPOINTS) { rig.session.api(get("/api/loadpoints")) } }
        rig.run(500.0)
        listOf(later, status, chargers).forEach { assertEquals(200, it.value.status) }
        assertEquals(listOf("GET /api/loadpoints", "GET /api/status", "GET /api/energy/daily"), rig.box.asks)
    }

    /** What a person asks for never waits behind the reads. */
    @Test
    fun aPersonsRequestGoesFirst() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        val read = task { withContext(ReadOrder.LOADPOINTS) { rig.session.api(get("/api/loadpoints")) } }
        val mine = task { rig.session.api(get("/api/status")) }
        rig.run(500.0)
        assertEquals(200, read.value.status)
        assertEquals(200, mine.value.status)
        assertEquals(listOf("GET /api/status", "GET /api/loadpoints"), rig.box.asks)
    }

    /** A read whose caller went away gives the slot to the next. */
    @Test
    fun aCancelledReadFreesTheSlot() = runTest {
        val rig = Rig(this)
        rig.run(200.0)
        rig.box.mute = true
        val first = launch { rig.session.api(get("/api/status")) }
        rig.run(50.0)
        rig.box.mute = false
        first.cancel()
        val next = task { rig.session.api(get("/api/loadpoints")) }
        rig.run(200.0)
        assertEquals(200, next.value.status)
    }
}
