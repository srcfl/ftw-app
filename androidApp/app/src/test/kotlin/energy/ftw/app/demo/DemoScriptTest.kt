package energy.ftw.app.demo

import energy.ftw.kit.format.Flow
import energy.ftw.kit.state.NowFlow
import energy.ftw.kit.state.StatusLine
import energy.ftw.shared.Words
import java.time.ZoneId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The scripted home covers what Now has to show, adds up as a home does,
 * goes quiet once a loop, and always says it is a demo.
 */
class DemoScriptTest {
    private val readings = (0 until DemoScript.PERIOD).mapNotNull { DemoScript.at(it) }

    @Test
    fun aReadingEachSecondExceptTheSilence() {
        for (s in 0 until DemoScript.PERIOD) {
            assertEquals(s !in DemoScript.SILENCE, DemoScript.at(s) != null, "second $s")
        }
        // Long enough that live ends, and comes back.
        assertTrue(DemoScript.SILENCE.count() > DemoScript.QUIET_AFTER + 2)
        // The loop goes on past its end.
        assertEquals(DemoScript.at(3), DemoScript.at(3 + DemoScript.PERIOD))
    }

    @Test
    fun theLoopCoversEveryStateNowShows() {
        // The sun rises and sets.
        assertTrue(readings.any { -it.pvW > 4_000 })
        assertTrue(readings.any { it.pvW == 0.0 })
        // The battery charges, then discharges.
        assertTrue(readings.any { it.batteryW > 2_000 })
        assertTrue(readings.any { it.batteryW < -500 })
        // The car plugs in, then charges.
        assertTrue(readings.any { !it.plugged })
        assertTrue(readings.any { it.plugged && it.evW == 0.0 })
        assertTrue(readings.any { it.evW > 3_000 })
        // The home buys and sells.
        assertTrue(readings.any { it.gridW > 1_000 })
        assertTrue(readings.any { it.gridW < -300 })
        // A node idles at 42 W or less while another flows.
        assertTrue(readings.any { r -> listOf(r.gridW, r.batteryW).any { it != 0.0 && abs(it) <= Flow.IDLE_W } && -r.pvW > 1_000 })
        assertTrue(readings.any { abs(it.gridW) <= Flow.IDLE_W && it.batteryW < -500 })
    }

    /** What comes in is what goes out, within the 10 W the figures are rounded to. */
    @Test
    fun theHomeAddsUp() {
        for (r in readings) {
            val into = r.gridW - r.pvW
            val out = r.loadW + r.evW + r.batteryW
            assertTrue(abs(into - out) <= 20, "in $into, out $out")
            assertTrue(r.pvW <= 0)
            assertTrue(r.socPermille in 0.0..1_000.0)
        }
    }

    @Test
    fun liveEndsInTheSilenceAndComesBack() {
        val launch = 1_791_799_200_000.0
        val zone = ZoneId.of("Europe/Stockholm")
        fun home(n: Long) = DemoHome.at(n, startSecond = 0, launchMs = launch, zone = zone)
        val first = DemoScript.SILENCE.first.toLong()
        // The first seconds of silence change nothing: the same home.
        assertEquals(home(first - 1), home(first))
        assertTrue(home(first).site.isLive)
        // Then the stream counts as quiet, once, and stays so.
        val quiet = home(first - 1 + DemoScript.QUIET_AFTER)
        assertFalse(quiet.site.isLive)
        assertEquals(quiet, home(DemoScript.SILENCE.last.toLong()))
        assertFalse(NowFlow.readings(quiet.site, quiet.loadpoints).any { it.freshness.live })
        // The next reading is live again.
        val back = home(DemoScript.SILENCE.last + 1L)
        assertTrue(back.site.isLive)
        assertNotEquals(quiet, back)
    }

    /** Honest: the line says DEMO, lit while it runs and hollow with the time once quiet, never a real home. */
    @Test
    fun theStatusLineSaysDemo() = Words.withLanguage(Words.Language.EN) {
        val launch = 1_791_799_200_000.0
        val zone = ZoneId.of("UTC")
        fun line(n: Long): StatusLine {
            val h = DemoHome.at(n, startSecond = 0, launchMs = launch, zone = zone)
            return StatusLine.make(StatusLine.facts(h.site, h.mode, null, demo = true, online = true, noCarrier = false, receipt = null))
        }
        val running = line(10)
        assertEquals(StatusLine.Dot.LIT, running.dot)
        assertEquals("DEMO · SIMULATED HOME", running.text)
        val quiet = line(DemoScript.SILENCE.last.toLong())
        assertEquals(StatusLine.Dot.HOLLOW, quiet.dot)
        // 10:00:51 UTC, the last reading before the silence.
        assertEquals("DEMO · NOT LIVE · AS OF 10:00", quiet.text)
        for (n in 0L until DemoScript.PERIOD) assertTrue(line(n).text.startsWith("DEMO"))
        assertNull(running.shorter)
    }

    @Test
    fun theHomeIsCalledADemo() {
        assertEquals("Demo home", Words.withLanguage(Words.Language.EN) { DemoHome.name })
        assertEquals("Demohem", Words.withLanguage(Words.Language.SV) { DemoHome.name })
    }
}
