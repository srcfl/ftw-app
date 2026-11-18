package energy.ftw.demo

import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.support.Scheduler
import kotlin.test.Test
import kotlin.test.assertEquals

// The demo's part of CarTests.swift. The rest of that file drives the car
// view's models (`AppModel`, `LoadpointsModel`), in `:kit`'s CarTests.kt.

/**
 * Timers that fire in the reverse of the order they were set, as the live
 * scheduler's sleeping tasks may.
 */
class ReversingScheduler : Scheduler {
    override var nowMs: Double = 0.0
    private var due = mutableListOf<() -> Unit>()

    override fun after(ms: Double, action: () -> Unit): Cancellable {
        due += action
        return Cancellable()
    }

    override fun random(): Double = 0.5

    fun fireAll() {
        val now = due
        due = mutableListOf()
        for (action in now.reversed()) action()
    }
}

class LoopbackTests {
    /**
     * The demo's answers arrive in the order the box sent them, whatever
     * order the timers fire in. Out of order, a chunk before its head read
     * as "your box didn't answer".
     */
    @Test
    fun framesArriveInTheOrderTheyWereSent() {
        val scheduler = ReversingScheduler()
        val box = SimulatedBox(ManualScheduler())
        val carrier = LoopbackCarrier(box, scheduler)
        val got = mutableListOf<List<Byte>>()
        carrier.setHandlers(onFrame = { got += it.toList() }, onStatus = {})
        scheduler.fireAll()
        val sent = listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3))
        for (f in sent) box.send?.invoke(f)
        scheduler.fireAll()
        assertEquals(sent.map { it.toList() }, got)
    }
}
