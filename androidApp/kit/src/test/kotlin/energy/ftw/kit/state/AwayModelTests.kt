package energy.ftw.kit.state

import energy.ftw.demo.SimulatedBox
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarTextTests
import energy.ftw.kit.identity.RepoFiles
import energy.ftw.kit.task
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Contract
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Home and Away: whether the plan expects a lived-in house or an empty
 * one, with a return time (srcfl/ftw-app#374, srcfl/ftw#2552). The box
 * holds the choice; the phone shows what the box said and nothing else.
 * The twin of AwayModelTests.swift, with one test of Android's own: the
 * phone's copy, which Swift's `Codable` writes by itself.
 */
class AwayModelTests {
    private fun status(text: String): AwayModel.Status? = AwayModel.Status.from(parseJson(text))

    @Test
    fun theBoxsAnswerDecodes() {
        val away = assertNotNull(status("""{"enabled":true,"profile":"away","active_profile":"away","away_until_ms":1799420400000,"samples":2016}"""))
        assertTrue(away.away)
        assertEquals(1_799_420_400_000.0, away.untilMs)

        val noEnd = assertNotNull(status("""{"enabled":true,"profile":"away","away_until_ms":0}"""))
        assertTrue(noEnd.away)
        assertNull(noEnd.untilMs)

        val home = assertNotNull(status("""{"enabled":true,"profile":"home","away_until_ms":0}"""))
        assertFalse(home.away)
        assertNull(home.untilMs)

        // The write's answer has the same two fields.
        val wrote = assertNotNull(status("""{"status":"ok","profile":"away","away_until_ms":1799420400000}"""))
        assertEquals(away, wrote)
    }

    /**
     * A box from before the plan followed the choice sends no
     * `away_until_ms`, and one with no forecast says `enabled: false`:
     * neither is an answer to show.
     */
    @Test
    fun aBoxThatDoesNotPlanForAnEmptyHouseOffersNothing() {
        assertNull(status("""{"enabled":true,"profile":"away","active_profile":"away","samples":2016}"""))
        assertNull(status("""{"enabled":false}"""))
        assertNull(status("""{"enabled":false,"profile":"home","away_until_ms":0}"""))
        assertNull(status("""{"error":"loadmodel disabled"}"""))
    }

    /**
     * The box is home again by itself at the return time, with no timer: a
     * time that has passed is home here too.
     */
    @Test
    fun aReturnTimeThatHasPassedIsHome() {
        val s = AwayModel.Status(away = true, untilMs = 10_000.0)
        assertTrue(s.isAway(atMs = 9_999.0))
        assertFalse(s.isAway(atMs = 10_000.0))
        assertTrue(AwayModel.Status(away = true).isAway(atMs = 1e15))
        assertFalse(AwayModel.Status(away = false).isAway(atMs = 0.0))
        // Home carries no return time.
        assertNull(AwayModel.Status(away = false, untilMs = 10_000.0).untilMs)
    }

    /**
     * The return time goes as a whole number: Core reads an int64 and
     * refuses a float.
     */
    @Test
    fun theBodyIsTheChoiceAndAWholeNumber() {
        fun text(ask: AwayModel.Ask): String = AwayModel.body(ask).toString()
        assertEquals("""{"profile":"home"}""", text(AwayModel.Ask.Home))
        assertEquals("""{"profile":"away"}""", text(AwayModel.Ask.Away(untilMs = null)))
        assertEquals("""{"profile":"away","until_ms":1799420400000}""", text(AwayModel.Ask.Away(untilMs = 1_799_420_400_000.0)))
        assertEquals("""{"profile":"away","until_ms":1799420400000}""", text(AwayModel.Ask.Away(untilMs = 1_799_420_400_000.4)))
    }

    /** "Away until Fri 16:00", in the household's zone and language. */
    @Test
    fun theLineNamesTheReturn() {
        val zone = CarTextTests.stockholm
        // Noon on Monday 12 October 2026 in Stockholm.
        val now = CarTextTests.t
        val hour = 3_600_000.0
        AppWords.withLanguage(Language.EN) {
            assertEquals("Away", AwayModel.line(untilMs = null, nowMs = now, zone = zone))
            assertEquals("Away until today 16:00", AwayModel.line(untilMs = now + 4 * hour, nowMs = now, zone = zone))
            assertEquals("Away until tomorrow 16:00", AwayModel.line(untilMs = now + 28 * hour, nowMs = now, zone = zone))
            assertEquals("Away until Fri 16:00", AwayModel.line(untilMs = now + 100 * hour, nowMs = now, zone = zone))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Borta", AwayModel.line(untilMs = null, nowMs = now, zone = zone))
            assertEquals("Borta till imorgon 16:00", AwayModel.line(untilMs = now + 28 * hour, nowMs = now, zone = zone))
        }
        // In the width of a tile: the clock alone for a return today, the
        // weekday within the week, and the date alone past it.
        AppWords.withLanguage(Language.EN) {
            assertEquals("Away", AwayModel.brief(untilMs = null, nowMs = now, zone = zone))
            assertEquals("Away · 16:00", AwayModel.brief(untilMs = now + 4 * hour, nowMs = now, zone = zone))
            assertEquals("Away · Tue 16:00", AwayModel.brief(untilMs = now + 28 * hour, nowMs = now, zone = zone))
            assertEquals("Away · Fri 16:00", AwayModel.brief(untilMs = now + 100 * hour, nowMs = now, zone = zone))
            assertEquals("Away · 11 Nov", AwayModel.brief(untilMs = now + 30 * 24 * hour, nowMs = now, zone = zone))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Borta · fre 16:00", AwayModel.brief(untilMs = now + 100 * hour, nowMs = now, zone = zone))
        }
    }

    /** A new return time starts from this hour tomorrow, on the hour. */
    @Test
    fun theSuggestedReturnIsThisHourTomorrow() {
        val hour = 3_600_000.0
        val now = CarTextTests.t + 17 * 60_000
        val s = AwayModel.suggestedUntilMs(nowMs = now)
        assertEquals(0.0, s % hour)
        assertTrue(s - now > 24 * hour && s - now <= 25 * hour)
    }

    /**
     * Every sentence handed to [AwayWords] has Swedish. Read from the
     * sources, so a new one without Swedish fails here.
     */
    @Test
    fun everySentenceHasSwedish() {
        val source = listOf(
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/AwayModel.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/ModeSheet.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/PlanView.kt",
        ).joinToString("\n") { RepoFiles.read(it) }
        val english = Regex("""AwayWords\.(?:text|format)\(\s*"((?:[^"\\]|\\.)*)"""").findAll(source).map { it.groupValues[1] }.toSet()
        assertTrue(english.size >= 12, "found only $english")
        for (en in english.sorted()) assertNotNull(AwayWords.sv[en], "no Swedish for \"$en\"")
        for ((en, sv) in AwayWords.sv) {
            assertTrue(sv.isNotEmpty())
            assertEquals(en.split("%@").size, sv.split("%@").size, en)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Hemma", AwayWords.text("Home"))
            assertEquals("Borta", AwayWords.text("Away"))
        }
    }

    /** The phone's copy reads back as the box said it, and the next launch opens on it. */
    @Test
    fun thePhonesCopyReadsBackAsTheBoxSaidIt() = runTest {
        val until = AwayModel.Status(away = true, untilMs = 1_799_420_400_000.0)
        for (s in listOf(until, AwayModel.Status(away = true), AwayModel.Status(away = false))) {
            val back = assertNotNull(AwayModel.File.decode(assertNotNull(parseJson(AwayModel.File(s, absent = false).json.toString()))))
            assertEquals(s, back.status)
            assertFalse(back.absent)
            assertEquals(AwayModel.File.VERSION, back.version)
        }
        val absent = assertNotNull(AwayModel.File.decode(AwayModel.File(null, absent = true).json))
        assertNull(absent.status)
        assertTrue(absent.absent)

        val w = CloudSite(this)
        w.files.writeJson("away-s1", AwayModel.File(until, absent = false).json)
        w.open()
        val away = AwayModel(w.site, backgroundScope)
        assertEquals(until, away.status)
        assertEquals(AwayModel.Phase.READY, away.phase)
    }

    // Against the simulated box

    private class Opened(val rig: DemoRig, val home: HomeModels, val box: SimulatedBox) {
        val away: AwayModel get() = home.away
    }

    private fun TestScope.open(setUp: (SimulatedBox) -> Unit = {}): Opened {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        setUp(box)
        rig.run(1_500.0)
        home.away.activate()
        rig.run(1_000.0)
        return Opened(rig, home, box)
    }

    /**
     * The demo's clock moves only as the rig drives it, so each call runs
     * beside the rig.
     */
    private fun <T> TestScope.drive(rig: DemoRig, ms: Double = 2_000.0, work: suspend () -> T): T {
        val t = task(work)
        rig.run(ms)
        return t.value
    }

    private fun writes(box: SimulatedBox): Int = box.receivedRequests.count { it == "POST ${AwayModel.WRITE_PATH}" }

    private fun reads(box: SimulatedBox): Int = box.receivedRequests.count { it == "GET ${AwayModel.READ_PATH}" }

    @Test
    fun homeAwayAndHomeAgain() = runTest {
        AppWords.withLanguage(Language.EN) {
            val o = open()
            val away = o.away
            assertTrue(away.offered)
            assertTrue(away.canChange)
            assertFalse(away.isAway)
            assertNull(away.line)

            drive(o.rig) { away.set(AwayModel.Ask.Away(untilMs = null)) }
            assertTrue(o.box.awayProfile)
            assertEquals(0.0, o.box.awayUntilMs)
            assertTrue(away.isAway)
            assertNull(away.untilMs)
            assertEquals("Away", away.line)
            assertNull(away.problem)

            drive(o.rig) { away.set(AwayModel.Ask.Home) }
            assertFalse(o.box.awayProfile)
            assertFalse(away.isAway)
            assertNull(away.line)
            assertEquals(2, writes(o.box))
        }
    }

    /**
     * Away until a time: the box holds it, the line names it, and when the
     * time comes the house is home again with nothing sent, and the box is
     * asked what it holds.
     */
    @Test
    fun awayUntilATimeEndsByItself() = runTest {
        val o = open()
        val away = o.away
        val until = o.rig.scheduler.nowMs + 4 * 3_600_000
        drive(o.rig) { away.set(AwayModel.Ask.Away(until)) }
        assertTrue(o.box.awayProfile)
        assertEquals(until, o.box.awayUntilMs)
        assertTrue(away.isAway)
        assertEquals(until, away.untilMs)
        assertEquals(AwayModel.line(untilMs = until, nowMs = o.rig.scheduler.nowMs, zone = CarTextTests.stockholm), away.line)

        // No end again, and a time again: both are the box's to hold.
        drive(o.rig) { away.set(AwayModel.Ask.Away(untilMs = null)) }
        assertTrue(away.isAway && away.untilMs == null)
        val soon = o.rig.scheduler.nowMs + 60_000
        drive(o.rig) { away.set(AwayModel.Ask.Away(soon)) }
        assertEquals(soon, away.untilMs)

        val readsBefore = reads(o.box)
        val writesBefore = writes(o.box)
        o.rig.run(65_000.0, step = 500.0)
        assertFalse(away.isAway, "the return time has passed")
        assertNull(away.line)
        assertTrue(reads(o.box) > readsBefore, "the box is asked again at the return")
        assertEquals(writesBefore, writes(o.box), "nothing is sent for the return")
        assertEquals(false, away.status?.away)
    }

    /**
     * While a choice is on its way the box's state keeps its place: the
     * screen never shows Away before the box has said so.
     */
    @Test
    fun aChoiceOnItsWayShowsTheBoxsState() = runTest {
        val o = open { it.answerDelayMs = 3_000.0 }
        val away = o.away
        o.rig.run(4_000.0)
        assertTrue(away.offered)
        val set = task { away.set(AwayModel.Ask.Away(untilMs = null)) }
        o.rig.run(1_000.0)
        assertEquals(AwayModel.Ask.Away(untilMs = null), away.pending)
        assertFalse(away.isAway, "the box has not answered")
        assertNull(away.line)
        assertFalse(away.canChange, "one change at a time")
        o.rig.run(4_000.0)
        assertTrue(set.value)
        assertNull(away.pending)
        assertTrue(away.isAway)
        assertTrue(o.box.awayProfile)
    }

    /** A failed write says the box's own words and changes nothing. */
    @Test
    fun aFailedWriteSaysWhyAndKeepsTheBoxsState() = runTest {
        val o = open { it.awayFails = "disk full" }
        val away = o.away
        drive(o.rig) { away.set(AwayModel.Ask.Away(untilMs = null)) }
        assertEquals("persist failed: disk full", away.problem)
        assertEquals("persist failed: disk full", away.foot)
        assertFalse(away.isAway)
        assertFalse(o.box.awayProfile)

        o.box.awayFails = null
        drive(o.rig) { away.set(AwayModel.Ask.Away(untilMs = null)) }
        assertNull(away.problem)
        assertTrue(away.isAway)
    }

    /**
     * A time that has passed is never sent; one the box refuses is said in
     * the box's words, and the state stays.
     */
    @Test
    fun aTimeThatHasPassedIsNotSent() = runTest {
        AppWords.withLanguage(Language.EN) {
            val o = open()
            val away = o.away
            drive(o.rig) { away.set(AwayModel.Ask.Away(o.rig.scheduler.nowMs - 1_000)) }
            assertEquals(0, writes(o.box))
            assertEquals("That time has passed. Choose a later one.", away.problem)
            assertFalse(away.isAway)

            // More than a year ahead: the box refuses it.
            drive(o.rig) { away.set(AwayModel.Ask.Away(o.rig.scheduler.nowMs + 400 * 86_400_000.0)) }
            assertEquals(1, writes(o.box))
            assertEquals("until_ms must be within a year", away.problem)
            assertFalse(away.isAway)
            assertFalse(o.box.awayProfile)
        }
    }

    /**
     * A box from before the plan followed the choice: nothing is drawn and
     * nothing can be sent.
     */
    @Test
    fun anOlderBoxIsOfferedNoChoice() = runTest {
        val o = open { it.plansAway = false }
        val away = o.away
        assertEquals(AwayModel.Phase.ABSENT, away.phase)
        assertFalse(away.offered)
        assertFalse(away.canChange)
        assertNull(away.line)
        drive(o.rig) { away.set(AwayModel.Ask.Away(untilMs = null)) }
        assertEquals(0, writes(o.box))
        assertFalse(o.box.awayProfile)
    }

    @Test
    fun aBoxWithNoForecastIsOfferedNoChoice() = runTest {
        val o = open { it.forecastsLoad = false }
        assertEquals(AwayModel.Phase.ABSENT, o.away.phase)
        assertFalse(o.away.offered)
    }

    // A viewer, and a connection that goes

    /** A paired phone on a scripted box, as an owner or a viewer. */
    private fun TestScope.site(role: String, api: (String, String, String) -> Pair<Int, String>): CloudSite {
        val w = CloudSite(this)
        w.open()
        w.site.connect(w.relay)
        w.relay.api = api
        w.relay.open(w.scheduler.nowMs)
        w.relay.helloOk(uptimeMs = w.uptime, cloud = null, role = role, caps = listOf(Contract.CAP_API_PASSTHROUGH))
        // A first reading: the session streams, so a change could go.
        w.relay.snap(uptimeMs = w.uptime, gridW = 100)
        w.run(20.0)
        return w
    }

    private val awayNow = """{"enabled":true,"profile":"away","away_until_ms":0}"""

    /**
     * A viewer sees that the house stands empty and cannot change it:
     * nothing is sent.
     */
    @Test
    fun aViewerSeesItAndCannotChangeIt() = runTest {
        AppWords.withLanguage(Language.EN) {
            val w = site(Contract.ROLE_VIEWER) { method, path, _ ->
                if (method == "GET" && path == AwayModel.READ_PATH) 200 to awayNow else 403 to """{"error":"owner only"}"""
            }
            val away = AwayModel(w.site, backgroundScope)
            away.activate()
            w.run(200.0)
            assertTrue(away.offered)
            assertTrue(away.isAway)
            assertEquals("Away", away.line)
            assertFalse(away.mayChange)
            assertFalse(away.canChange)
            assertEquals("Only the owner of this home can change that.", away.foot)
            val set = task { away.set(AwayModel.Ask.Home) }
            w.run(50.0)
            assertFalse(set.value)
            assertTrue(w.relay.calls.none { it.method == "POST" })
            assertTrue(away.isAway)
        }
    }

    /** A box that refuses, whatever it says: its state stays on screen. */
    @Test
    fun aRefusalLeavesTheBoxsState() = runTest {
        AppWords.withLanguage(Language.EN) {
            val w = site(Contract.ROLE_OWNER) { method, path, _ ->
                if (method == "GET" && path == AwayModel.READ_PATH) 200 to awayNow else 403 to "{}"
            }
            val away = AwayModel(w.site, backgroundScope)
            away.activate()
            w.run(200.0)
            assertTrue(away.canChange)
            val set = task { away.set(AwayModel.Ask.Home) }
            w.run(500.0)
            assertFalse(set.value)
            assertTrue(away.isAway, "the box still says Away")
            assertEquals(SiteModel.statusHelp(403, null), away.problem)
            assertNull(away.pending)
        }
    }
}
