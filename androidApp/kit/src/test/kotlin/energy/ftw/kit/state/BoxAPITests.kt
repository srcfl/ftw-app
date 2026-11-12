package energy.ftw.kit.state

import energy.ftw.kit.carrier.Carrier
import energy.ftw.kit.carrier.CarrierStatus
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.protocol.ReadOrder
import energy.ftw.kit.protocol.Session
import energy.ftw.kit.protocol.SessionError
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.CarrierKind
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Envelope
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * New on Android: `LiveAsk` and `callBox` against the real site model. On
 * iPhone LiveAskTests (SecondOpenTests.swift) prove the same rules through
 * the home's models and the demo box, and the step-up runs in
 * AppModelTests; those come with the models. These pin the rules the
 * models will lean on.
 *
 * `LiveAsk` reads a site that [ScriptedBox] streams to. `callBox` reads one
 * whose box answers each request as the test says ([ApiBox]): the kit's
 * `TestBox` answers fixed JSON and cannot refuse, then answer. Two
 * expectations take the real site's form. The site keeps its own clock
 * timer, so "no timer asks by itself" is now "the ask holds no timer of
 * its own". The box's one API slot serves one call at a time, so the call
 * that waits out the box's silence goes before the one the box turns away,
 * not beside it.
 */
class BoxAPITests {
    /** A home that streams from a scripted box, and a change the screens see on demand. */
    private class Streaming(test: TestScope) {
        val scheduler = ManualScheduler()
        val site = SiteModel("s1", "t", "t", scheduler, test.backgroundScope, files = null)
        val relay = ScriptedBox()
        private var uptime = 60_000L

        init {
            site.start()
            site.connect(relay)
            stream()
        }

        /** Hello and a first snap: the session streams. */
        fun stream() {
            relay.open(scheduler.nowMs)
            relay.helloOk(uptimeMs = uptime, cloud = null)
            relay.snap(uptimeMs = uptime, gridW = 500)
            scheduler.advance(20.0)
        }

        /** The stream drops. */
        fun drop() {
            relay.drop()
            scheduler.advance(20.0)
        }

        /** A beat from the box, drawn: every listener evaluates. */
        fun change() {
            uptime += 1_000
            relay.say("tick", Cbor.map("seq" to Cbor.int(uptime), "uptimeMs" to Cbor.int(uptime)))
            scheduler.advance(20.0)
        }
    }

    /**
     * The box's end as the test scripts it: each API request takes the
     * next answer, a JSON answer with its status, a refusal with the box's
     * code, or silence until the session's own deadline.
     */
    private class ApiBox : Carrier {
        sealed interface Answer {
            data class Json(val status: Int, val body: String) : Answer

            data class Refuse(val code: String, val args: Map<String, Cbor> = emptyMap()) : Answer

            data object Silent : Answer
        }

        class Request(val method: String, val path: String, val stepUp: Boolean)

        override val kind: CarrierKind = CarrierKind.RELAY
        override var status: CarrierStatus = CarrierStatus.Connecting
            private set
        private var onFrame: (ByteArray) -> Unit = {}
        private var onStatus: (CarrierStatus) -> Unit = {}
        val requests = mutableListOf<Request>()
        val answers = ArrayDeque<Answer>()

        override fun send(frame: ByteArray): Boolean {
            if (!status.isOpen) return false
            val f = runCatching { Frame.decode(frame) }.getOrNull() ?: return true
            val id = f.envelope.id
            val b = f.envelope.b
            if (f.envelope.t != "api.req" || id == null || b == null) return true
            requests += Request(b["method"]?.string ?: "", b["path"]?.string ?: "", b["stepUp"]?.bool == true)
            when (val a = answers.removeFirst()) {
                is Answer.Json -> {
                    reply("api.head", id, Cbor.map("status" to Cbor.int(a.status), "headers" to Cbor.map("content-type" to Cbor.Text("application/json"))))
                    reply("api.chunk", id, Cbor.map("seq" to Cbor.int(0), "data" to Cbor.Bytes(a.body.encodeToByteArray())))
                    reply("api.end", id, Cbor.EMPTY_MAP)
                }
                is Answer.Refuse -> reply(
                    "error",
                    id,
                    Cbor.map("code" to Cbor.Text(a.code), "retryable" to Cbor.Bool(Contract.isRetryable(a.code)), "args" to Cbor.map(a.args.toList())),
                )
                Answer.Silent -> Unit
            }
            return true
        }

        private fun reply(t: String, id: UInt, body: Cbor) {
            onFrame(Frame.encodeBulk(Envelope(t, id, body)))
        }

        override fun setHandlers(onFrame: (ByteArray) -> Unit, onStatus: (CarrierStatus) -> Unit) {
            this.onFrame = onFrame
            this.onStatus = onStatus
        }

        override fun wake() {}

        override fun close(reason: String) {
            status = CarrierStatus.Closed(reason, retryable = false)
        }

        fun open(at: Double) {
            status = CarrierStatus.Open(at)
            onStatus(status)
        }
    }

    /** A home whose box answers as [box] is told, and whose passkey ceremony ends in [outcome]. */
    private class Answering(test: TestScope) {
        val scheduler = ManualScheduler()
        val site = SiteModel("s1", "t", "t", scheduler, test.backgroundScope, files = null)
        val box = ApiBox()
        val stepUps = mutableListOf<StepUpOutcome>()
        var outcome = StepUpOutcome.DONE

        init {
            site.stepUp = {
                stepUps += outcome
                outcome
            }
            site.start()
            site.connect(box)
            box.open(scheduler.nowMs)
        }
    }

    // LiveAsk

    /** One ask per name; a new name asks again, and no timer asks by itself. */
    @Test
    fun anAnswerStandsWhileItsNameHolds() = runTest {
        val home = Streaming(this)
        // The site's own timers, counted before the ask exists.
        val pending = home.scheduler.pendingCount
        var name: String? = "quarter 1"
        var asked = 0
        val ask = LiveAsk(home.site, this, want = { name }, ask = { asked += 1 })
        ask.evaluate()
        runCurrent()
        home.change()
        home.scheduler.advance(60 * 60_000.0)
        home.change()
        runCurrent()
        assertEquals(1, asked)
        name = "quarter 2"
        home.change()
        runCurrent()
        assertEquals(2, asked)
        // The ask holds no timer of its own: once stopped, the site's are
        // all that wait, as many as before the ask was made.
        ask.stop()
        assertEquals(pending, home.scheduler.pendingCount)
    }

    /** A failure is asked again after 30 s, then 60 s, doubling to a quarter of an hour. */
    @Test
    fun aFailureIsAskedAgainAfterAWaitThatDoubles() = runTest {
        val home = Streaming(this)
        val at = mutableListOf<Double>()
        val ask = LiveAsk(home.site, this, want = { "day" }, ask = {
            at += home.scheduler.nowMs
            throw SessionError.TimedOut("prices")
        })
        ask.evaluate()
        runCurrent()
        // A second at a time, so each ask runs when its timer fires.
        repeat(2_000) {
            home.scheduler.advance(1_000.0)
            runCurrent()
        }
        val gaps = at.zipWithNext { a, b -> b - a }
        assertEquals(listOf(30_000.0, 60_000.0, 120_000.0, 240_000.0, 480_000.0, 900_000.0), gaps.take(6))
        ask.stop()
    }

    /** Someone looking again asks only once the answer is older than its time to live. */
    @Test
    fun lookingAgainAsksOnlyOnceTheAnswerIsOld() = runTest {
        val home = Streaming(this)
        var looking = true
        var asked = 0
        val ask = LiveAsk(home.site, this, ttlMs = 60_000.0, want = { if (looking) "prefs" else null }, ask = { asked += 1 })
        ask.evaluate()
        runCurrent()
        assertEquals(1, asked)

        looking = false
        home.change()
        home.scheduler.advance(30_000.0)
        looking = true
        home.change()
        runCurrent()
        assertEquals(1, asked)

        looking = false
        home.change()
        home.scheduler.advance(31_000.0)
        looking = true
        home.change()
        runCurrent()
        assertEquals(2, asked)
        ask.stop()
    }

    /**
     * New on Android: an ask that ends in a cancel not its own, such as a
     * shared read whose first reader went away, fails like any other error
     * and is asked again after the wait, as Swift's catch takes them all.
     * Rethrown, it left the name on the wire for good.
     */
    @Test
    fun aCancelledAskIsAskedAgainWhenDue() = runTest {
        val home = Streaming(this)
        val gone = CompletableDeferred<Unit>().apply { cancel() }
        var asked = 0
        val ask = LiveAsk(home.site, this, want = { "day" }, ask = {
            asked += 1
            if (asked == 1) gone.await()
        })
        ask.evaluate()
        runCurrent()
        assertEquals(1, asked)
        home.scheduler.advance(LiveAsk.RETRY_MS - 1_000)
        home.change()
        runCurrent()
        assertEquals(1, asked)
        home.scheduler.advance(1_000.0)
        runCurrent()
        assertEquals(2, asked)
        home.change()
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
        val home = Streaming(this)
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val ask = LiveAsk(home.site, this, want = { "plan" }, ask = {
            val gate = CompletableDeferred<Unit>()
            gates += gate
            gate.await()
        })
        ask.evaluate()
        runCurrent()
        home.drop()
        gates[0].complete(Unit)
        runCurrent()
        home.stream()
        runCurrent()
        assertEquals(2, gates.size)
        gates[1].complete(Unit)
        runCurrent()
        home.change()
        runCurrent()
        assertEquals(2, gates.size)
        ask.stop()
    }

    /** Each ask runs in its order, so the box's one API slot serves it in turn. */
    @Test
    fun anAskRunsInItsOrder() = runTest {
        val home = Streaming(this)
        var seen: ReadOrder? = null
        val ask = LiveAsk(home.site, this, order = ReadOrder.PREFS, want = { "prefs" }, ask = { seen = ReadOrder.current() })
        ask.evaluate()
        runCurrent()
        assertEquals(ReadOrder.PREFS, seen)
        ask.stop()
    }

    // callBox

    /** A write the box prices higher runs the ceremony once and goes again with the flag. */
    @Test
    fun aStepUpRunsOnceAndTheWriteGoesAgain() = runTest {
        val home = Answering(this)
        home.box.answers += ApiBox.Answer.Refuse("E_NEEDS_STEP_UP")
        home.box.answers += ApiBox.Answer.Json(200, """{"soc":0.7}""")
        val call = task { home.site.callBox(ApiMethod.PUT, "/api/loadpoints/garage/schedule") }
        runCurrent()
        assertEquals(0.7, call.value?.get("soc")?.number)
        assertEquals(listOf(false, true), home.box.requests.map { it.stepUp })
        assertEquals(listOf(StepUpOutcome.DONE), home.stepUps)
    }

    /** A person who declines the ceremony gets its sentence, and nothing goes again. */
    @Test
    fun aDeclinedStepUpSaysWhy() = runTest {
        val home = Answering(this)
        home.outcome = StepUpOutcome.DECLINED
        home.box.answers += ApiBox.Answer.Refuse("E_NEEDS_STEP_UP")
        val call = task { home.site.callBox(ApiMethod.DELETE, "/api/loadpoints/garage/schedule") }
        runCurrent()
        val e = assertFailsWith<BoxApiError> { call.value }
        assertEquals(BoxApiError("E_NEEDS_STEP_UP", StepUpOutcome.DECLINED.help!!, null), e)
        assertEquals(1, home.box.requests.size)
    }

    /** A handler's status speaks in sentences; the box's own code wins over the status's. */
    @Test
    fun aStatusIsASentence() = runTest {
        val home = Answering(this)
        home.box.answers += ApiBox.Answer.Json(404, "")
        home.box.answers += ApiBox.Answer.Json(409, """{"code":"E_LAST_OWNER_PROTECTED"}""")
        home.box.answers += ApiBox.Answer.Json(204, "")
        val gone = task { home.site.callBox(ApiMethod.GET, "/api/cars/x") }
        val owner = task { home.site.callBox(ApiMethod.DELETE, "/api/owners/x") }
        val empty = task { home.site.callBox(ApiMethod.DELETE, "/api/cars/x") }
        runCurrent()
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
        val home = Answering(this)
        home.box.answers += ApiBox.Answer.Silent
        val lost = task { home.site.callBox(ApiMethod.GET, "/api/status") }
        runCurrent()
        home.scheduler.advance(Session.API_TIMEOUT_MS)
        runCurrent()
        // The box is busy at every try the session makes.
        repeat(4) { home.box.answers += ApiBox.Answer.Refuse("E_UNAVAILABLE", mapOf("reason" to Cbor.Text("busy"))) }
        val busy = task { home.site.callBox(ApiMethod.GET, "/api/status") }
        repeat(40) {
            runCurrent()
            home.scheduler.advance(100.0)
        }
        runCurrent()
        assertEquals(BoxApiError("E_NO_ANSWER", "Your box didn't answer. Still trying.", null), assertFailsWith<BoxApiError> { lost.value })
        assertEquals("Your box is busy with something else. This will fill in shortly.", assertFailsWith<BoxApiError> { busy.value }.help)
    }
}
