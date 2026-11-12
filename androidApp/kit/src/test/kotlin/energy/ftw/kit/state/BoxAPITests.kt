package energy.ftw.kit.state

import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.protocol.BoxRefusal
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.protocol.SessionError
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.Freshness
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.protocol.ApiResponse
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.ErrorMsg
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * New on Android: `LiveAsk` and `callBox` against a site that only
 * answers. On iPhone LiveAskTests (SecondOpenTests.swift) prove the same
 * rules through the home's models and the demo box, and the step-up runs
 * in AppModelTests; those come with the models. These pin the rules the
 * models will lean on.
 */
class BoxAPITests {
    /** The site model as LiveAsk and callBox see it, with a stream that a test turns on and off. */
    private class FakeSite(override val scheduler: ManualScheduler = ManualScheduler()) : SiteModel {
        override var session = SessionState(phase = SessionPhase.STREAMING)
        override val nowMs: Double get() = scheduler.nowMs
        override val isLive: Boolean get() = session.phase == SessionPhase.STREAMING
        override val srcState: SourceState = SourceState.LIVE
        override val ageMs: Double? = null
        override val readingAtMs: Double? = null
        override val cachedAtMs: Double? = null
        override val lastFrameAtMs: Double? = null
        override val householdZone: ZoneId = ZoneId.of("UTC")
        override val keptNodes: List<EnergyNode>? = null

        override fun freshness(noCarrier: Boolean): Freshness.Band = Freshness.Band(Freshness.Tone.LIVE, "", null, null)

        override fun freshness(fid: Int): NodeFreshness = error("not read")

        private val listeners = LinkedHashMap<Int, () -> Unit>()
        private var nextListener = 0

        override fun observe(listener: () -> Unit): Int {
            nextListener += 1
            listeners[nextListener] = listener
            return nextListener
        }

        override fun unobserve(token: Int) {
            listeners.remove(token)
        }

        /** A change the screens see: every listener evaluates. */
        fun change(phase: SessionPhase = session.phase) {
            session = session.copy(phase = phase)
            listeners.values.toList().forEach { it() }
        }

        val requests = mutableListOf<ApiRequest>()
        val answers = ArrayDeque<() -> ApiResponse>()

        override suspend fun api(req: ApiRequest): ApiResponse {
            requests += req
            return answers.removeFirst()()
        }

        val stepUps = mutableListOf<StepUpOutcome>()
        var outcome = StepUpOutcome.DONE
        override val stepUp: (suspend () -> StepUpOutcome)? = {
            stepUps += outcome
            outcome
        }
    }

    private fun json(text: String) = ApiResponse(200, mapOf("content-type" to "application/json"), text.encodeToByteArray())

    // LiveAsk

    /** One ask per name; a new name asks again, and no timer asks by itself. */
    @Test
    fun anAnswerStandsWhileItsNameHolds() = runTest {
        val site = FakeSite()
        var name: String? = "quarter 1"
        var asked = 0
        val ask = LiveAsk(site, this, want = { name }, ask = { asked += 1 })
        ask.evaluate()
        runCurrent()
        site.change()
        site.scheduler.advance(60 * 60_000.0)
        site.change()
        runCurrent()
        assertEquals(1, asked)
        name = "quarter 2"
        site.change()
        runCurrent()
        assertEquals(2, asked)
        assertEquals(0, site.scheduler.pendingCount)
        ask.stop()
    }

    /** A failure is asked again after 30 s, then 60 s, doubling to a quarter of an hour. */
    @Test
    fun aFailureIsAskedAgainAfterAWaitThatDoubles() = runTest {
        val site = FakeSite()
        val at = mutableListOf<Double>()
        val ask = LiveAsk(site, this, want = { "day" }, ask = {
            at += site.scheduler.nowMs
            throw SessionError.TimedOut("prices")
        })
        ask.evaluate()
        runCurrent()
        // A second at a time, so each ask runs when its timer fires.
        repeat(2_000) {
            site.scheduler.advance(1_000.0)
            runCurrent()
        }
        val gaps = at.zipWithNext { a, b -> b - a }
        assertEquals(listOf(30_000.0, 60_000.0, 120_000.0, 240_000.0, 480_000.0, 900_000.0), gaps.take(6))
        ask.stop()
    }

    /** Someone looking again asks only once the answer is older than its time to live. */
    @Test
    fun lookingAgainAsksOnlyOnceTheAnswerIsOld() = runTest {
        val site = FakeSite()
        var looking = true
        var asked = 0
        val ask = LiveAsk(site, this, ttlMs = 60_000.0, want = { if (looking) "prefs" else null }, ask = { asked += 1 })
        ask.evaluate()
        runCurrent()
        assertEquals(1, asked)

        looking = false
        site.change()
        site.scheduler.advance(30_000.0)
        looking = true
        site.change()
        runCurrent()
        assertEquals(1, asked)

        looking = false
        site.change()
        site.scheduler.advance(31_000.0)
        looking = true
        site.change()
        runCurrent()
        assertEquals(2, asked)
        ask.stop()
    }

    /**
     * What was on the wire is settled with the carrier: the next live
     * moment asks again at once, and an answer from the old stream never
     * lands as this one's.
     */
    @Test
    fun aDropAsksAgainAtTheNextLiveMoment() = runTest {
        val site = FakeSite()
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val ask = LiveAsk(site, this, want = { "plan" }, ask = {
            val gate = CompletableDeferred<Unit>()
            gates += gate
            gate.await()
        })
        ask.evaluate()
        runCurrent()
        site.change(SessionPhase.FAILED)
        gates[0].complete(Unit)
        runCurrent()
        site.change(SessionPhase.STREAMING)
        runCurrent()
        assertEquals(2, gates.size)
        gates[1].complete(Unit)
        runCurrent()
        site.change()
        runCurrent()
        assertEquals(2, gates.size)
        ask.stop()
    }

    /** Each ask runs in its order, so the box's one API slot serves it in turn. */
    @Test
    fun anAskRunsInItsOrder() = runTest {
        val site = FakeSite()
        var seen: ReadOrder? = null
        val ask = LiveAsk(site, this, order = ReadOrder.PREFS, want = { "prefs" }, ask = { seen = ReadOrder.current() })
        ask.evaluate()
        runCurrent()
        assertEquals(ReadOrder.PREFS, seen)
        ask.stop()
    }

    // callBox

    /** A write the box prices higher runs the ceremony once and goes again with the flag. */
    @Test
    fun aStepUpRunsOnceAndTheWriteGoesAgain() = runTest {
        val site = FakeSite()
        site.answers += { throw BoxRefusal(ErrorMsg("E_NEEDS_STEP_UP")) }
        site.answers += { json("""{"soc":0.7}""") }
        val call = task { site.callBox(ApiMethod.PUT, "/api/loadpoints/garage/schedule") }
        settle()
        assertEquals(0.7, call.value?.get("soc")?.number)
        assertEquals(listOf(false, true), site.requests.map { it.stepUp })
        assertEquals(listOf(StepUpOutcome.DONE), site.stepUps)
    }

    /** A person who declines the ceremony gets its sentence, and nothing goes again. */
    @Test
    fun aDeclinedStepUpSaysWhy() = runTest {
        val site = FakeSite()
        site.outcome = StepUpOutcome.DECLINED
        site.answers += { throw BoxRefusal(ErrorMsg("E_NEEDS_STEP_UP")) }
        val call = task { site.callBox(ApiMethod.DELETE, "/api/loadpoints/garage/schedule") }
        settle()
        val e = assertFailsWith<BoxApiError> { call.value }
        assertEquals(BoxApiError("E_NEEDS_STEP_UP", StepUpOutcome.DECLINED.help!!, null), e)
        assertEquals(1, site.requests.size)
    }

    /** A handler's status speaks in sentences; the box's own code wins over the status's. */
    @Test
    fun aStatusIsASentence() = runTest {
        val site = FakeSite()
        site.answers += { ApiResponse(404, emptyMap(), ByteArray(0)) }
        site.answers += { ApiResponse(409, emptyMap(), """{"code":"E_LAST_OWNER_PROTECTED"}""".encodeToByteArray()) }
        site.answers += { ApiResponse(204, emptyMap(), ByteArray(0)) }
        val gone = task { site.callBox(ApiMethod.GET, "/api/cars/x") }
        val owner = task { site.callBox(ApiMethod.DELETE, "/api/owners/x") }
        val empty = task { site.callBox(ApiMethod.DELETE, "/api/cars/x") }
        settle()
        assertEquals(BoxApiError("HTTP_404", "That's no longer on your box.", 404), assertFailsWith<BoxApiError> { gone.value })
        assertEquals(
            BoxApiError("E_LAST_OWNER_PROTECTED", "Someone has to own this home, so the last owner cannot be removed.", 409),
            assertFailsWith<BoxApiError> { owner.value },
        )
        assertNull(empty.value)
    }

    /** No answer at all heals on its own, and says so. */
    @Test
    fun noAnswerSaysStillTrying() = runTest {
        val site = FakeSite()
        site.answers += { throw SessionError.TimedOut("api") }
        site.answers += { throw BoxRefusal(ErrorMsg("E_UNAVAILABLE", args = mapOf("reason" to Cbor.Text("busy")))) }
        val lost = task { site.callBox(ApiMethod.GET, "/api/status") }
        val busy = task { site.callBox(ApiMethod.GET, "/api/status") }
        settle()
        assertEquals(BoxApiError("E_NO_ANSWER", "Your box didn't answer. Still trying.", null), assertFailsWith<BoxApiError> { lost.value })
        assertEquals("Your box is busy with something else. This will fill in shortly.", assertFailsWith<BoxApiError> { busy.value }.help)
    }

    private fun TestScope.settle() = runCurrent()
}
