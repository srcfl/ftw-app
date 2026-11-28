package energy.ftw.kit.state

import energy.ftw.demo.LoopbackCarrier
import energy.ftw.demo.SimulatedBox
import energy.ftw.demo.SimulatedHouse
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarTextTests
import energy.ftw.kit.protocol.Session
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SealedFiles
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.shared.Words.Language
import energy.ftw.shared.charts.ZoneClock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The days behind today: their own window, their own read. The box is the
 * record: a day it has nothing for stays a hole. The twin of
 * PriceHistoryTests.swift.
 *
 * Two tests leave out lines, each marked where it stood: the widgets'
 * record (`CacheReader`, A9).
 */
class PriceHistoryTests {
    private val scheduler = ManualScheduler(nowMs = CarTextTests.t)
    private val store = MemoryStore()
    private val zone = CarTextTests.stockholm

    private fun TestScope.run(ms: Double, step: Double = 20.0) {
        var left = ms
        while (left > 0) {
            runCurrent()
            scheduler.advance(min(step, left))
            left -= step
        }
        runCurrent()
    }

    private fun TestScope.site(files: SealedFiles? = null): SiteModel {
        val site = SiteModel("home", "test", "test", scheduler, backgroundScope, files)
        site.start()
        return site
    }

    private val midnight: Double
        get() = Instant.ofEpochMilli(scheduler.nowMs.toLong()).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli().toDouble()

    private fun box(): SimulatedBox = SimulatedBox(scheduler, SimulatedHouse(timeZone = zone))

    /**
     * The screen ahead asks for nothing behind: the window still starts at
     * today's midnight, and a day behind reads as a hole.
     */
    @Test
    fun withoutTheSecondReadThereIsNoPastAndNothingPretendsOtherwise() = runTest {
        val site = site()
        val prices = PriceModel(site, backgroundScope, zone)
        site.connect(LoopbackCarrier(box(), scheduler))
        prices.activate()
        run(2_000.0)

        val window = assertNotNull(prices.window)
        assertEquals(midnight, window.value.fromMs)
        assertNull(prices.past)
        assertTrue(prices.slots(fromMs = midnight - 86_400_000, toMs = midnight).isEmpty())
        val clock = ZoneClock.of(zone)
        assertFalse(prices.day(fromMs = midnight - 86_400_000, toMs = midnight, clock = clock).known)
        assertTrue(prices.day(fromMs = midnight, toMs = midnight + 86_400_000, clock = clock).known)
        // Left out (A9): the widgets' record starts at today's midnight.
    }

    /**
     * The second read lands the two days behind, on their own window, and
     * the two series read as one with no seam at midnight.
     */
    @Test
    fun theDaysBehindComeInTheirOwnReadAndJoinTheDaysAhead() = runTest {
        val site = site()
        val prices = PriceModel(site, backgroundScope, zone)
        site.connect(LoopbackCarrier(box(), scheduler))
        prices.activate()
        prices.activatePast()
        run(3_000.0)

        val past = assertNotNull(prices.past)
        assertEquals(midnight - PriceModel.PAST_MS, past.value.fromMs)
        assertEquals(StampOrigin.RELAY, past.origin)
        assertTrue(past.value.prices.slots.all { it.startMs < midnight })

        // Two days behind, today and tomorrow, as one series with no hole.
        val from = midnight - PriceModel.PAST_MS
        val slots = prices.slots(fromMs = from, toMs = midnight + 86_400_000)
        assertEquals(3 * 96, slots.size)
        assertEquals(from, slots.first().startMs)
        assertEquals(slots.size, slots.map { it.startMs }.toSet().size)
        for (i in 1 until slots.size) {
            assertEquals(slots[i].startMs, slots[i - 1].startMs + slots[i - 1].durationMs)
        }

        // The row reads each day behind on its own.
        for (back in 1..2) {
            val day = prices.day(fromMs = midnight - back * 86_400_000.0, toMs = midnight - (back - 1) * 86_400_000.0, clock = ZoneClock.of(zone))
            assertTrue(day.known, "day $back back")
            assertEquals(1.0, day.covered)
            assertEquals(96, day.bars.size)
            assertNull(day.note)
        }
    }

    /**
     * One read a day. The days behind do not change when tomorrow's rates
     * publish, so nothing asks again until the day turns.
     */
    @Test
    fun thePastIsAskedOnceADay() = runTest {
        val site = site()
        val prices = PriceModel(site, backgroundScope, zone)
        val box = box()
        site.connect(LoopbackCarrier(box, scheduler))
        // The day the test starts on: every window that begins before it
        // is a window behind, whatever the clock has moved on to.
        val today = midnight
        fun asked(): Int = box.priceWindows.count { it.start < today }
        prices.activate()
        prices.activatePast()
        run(3_000.0)
        assertEquals(1, asked())

        // The hour tomorrow's rates publish moves the window ahead, never
        // the one behind.
        run(4 * 3_600_000.0, step = 60_000.0)
        assertEquals(1, asked())
        assertNotNull(prices.past)

        // A screen that leaves and comes back asks nothing new.
        prices.deactivatePast()
        prices.activatePast()
        run(2_000.0)
        assertEquals(1, asked())

        // The day turning does: the window behind is a new one.
        run(12 * 3_600_000.0, step = 60_000.0)
        assertEquals(2, asked())
    }

    /**
     * A price window crosses the session, not the API, so its failures are
     * the session's. With no window behind, the screen says what happens
     * now rather than reading as a market that said nothing.
     */
    @Test
    fun aFailedReadSaysSoRatherThanReadingAsNoPrices() = runTest {
        AppWords.withLanguage(Language.EN) {
            val site = site()
            val prices = PriceModel(site, backgroundScope, zone)
            val box = box()
            site.connect(LoopbackCarrier(box, scheduler))
            prices.activate()
            run(2_000.0)
            assertNull(prices.pastProblem)

            // The box hears the window and never answers it.
            box.answersPrices = false
            prices.activatePast()
            run(Session.PRICE_TIMEOUT_MS + 2_000, step = 1_000.0)
            assertNull(prices.past)
            assertEquals("No prices yet. Your box is out of reach.", prices.pastProblem)

            // Once it answers, the sentence goes.
            box.answersPrices = true
            run(60_000.0, step = 1_000.0)
            assertNotNull(prices.past)
            assertNull(prices.pastProblem)
        }
    }

    /**
     * The days behind are kept on this phone, in their own file, so
     * History's price row paints in frame one after a kill.
     */
    @Test
    fun theDaysBehindArePaintedFromThePhoneOnTheNextLaunch() = runTest {
        val directory: File = createTempDirectory("ftw-price-past-").toFile()
        val sealed = SealedFiles(directory, store)
        val first = site(sealed)
        val prices = PriceModel(first, backgroundScope, zone)
        first.connect(LoopbackCarrier(box(), scheduler))
        prices.activate()
        prices.activatePast()
        run(3_000.0)
        assertNotNull(prices.past)
        first.persistNow(wait = true)
        // A file already queued off this thread is skipped by the waited
        // write as unchanged and may not have landed (the fault HANDOVER.md
        // names in `SealedFiles.write`): let it land, as `KeptHome.drain`.
        sealed.writeLater("drain", ByteArray(0))?.get()

        // A second launch, nothing on the wire.
        val next = site(SealedFiles(directory, store))
        val opened = PriceModel(next, backgroundScope, zone)
        val kept = assertNotNull(opened.past)
        assertEquals(StampOrigin.CACHE, kept.origin)
        assertEquals(midnight - PriceModel.PAST_MS, kept.value.fromMs)
        assertTrue(opened.day(fromMs = midnight - 86_400_000, toMs = midnight, clock = ZoneClock.of(zone)).known)
    }
}
