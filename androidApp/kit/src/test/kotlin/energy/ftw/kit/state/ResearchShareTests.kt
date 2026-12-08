package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.Origin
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
 * Sharing with FTW research (Fredrik, 1 Dec 2026): off until the owner says
 * yes, asked once, and the box keeps the answer. The twin of
 * ResearchShareTests.swift.
 */
class ResearchShareTests {
    private val asking = """{"sharing":false,"allowed":true,"asked":false,"endpoint":"https://research.ftw.energy/v1/episodes","sent_episodes":0,"backfill_done":false,"deletes_pending":0}"""
    private val sharing = """{"sharing":true,"allowed":true,"asked":true,"research_id":"r-7f3a","endpoint":"https://research.ftw.energy/v1/episodes","sent_episodes":12,"backfill_done":true,"deletes_pending":0,"last_upload_ms":1796000000000}"""
    private val declined = """{"sharing":false,"allowed":true,"asked":true,"sent_episodes":0,"backfill_done":false,"deletes_pending":3,"last_error":"upload: 503"}"""

    private fun status(json: String): ResearchShare.Status = assertNotNull(ResearchShare.Status.from(parseJson(json)))

    @Test
    fun theBoxsAnswerDecodes() {
        val s = status(sharing)
        assertTrue(s.sharing && s.allowed)
        assertEquals(true, s.asked)
        assertEquals("r-7f3a", s.researchId)
        assertEquals("https://research.ftw.energy/v1/episodes", s.endpoint)
        assertEquals(12, s.sentEpisodes)
        assertTrue(s.backfillDone)
        assertEquals(0, s.deletesPending)
        assertNull(s.lastError)
        assertEquals(1_796_000_000_000.0, s.lastUploadMs)

        val d = status(declined)
        assertEquals(3, d.deletesPending)
        assertEquals("upload: 503", d.lastError)
        assertNull(d.researchId)
        assertNull(d.endpoint)

        // A box that does not keep the answer sends no `asked`.
        assertNull(status("""{"sharing":false,"allowed":true}""").asked)
        // Counts never go below zero.
        assertEquals(0, status("""{"sharing":true,"allowed":true,"sent_episodes":-4}""").sentEpisodes)
        // Not an answer: no sharing, no allowed, or not an object.
        assertNull(ResearchShare.Status.from(parseJson("""{"allowed":true}""")))
        assertNull(ResearchShare.Status.from(parseJson("""{"sharing":true}""")))
        assertNull(ResearchShare.Status.from(parseJson("""[1,2]""")))
        assertNull(ResearchShare.Status.from(null))
    }

    /** Off deletes what was sent only where the box says so; a box too old to say keeps the old promise. */
    @Test
    fun stopDeletesDecodesAndAnOlderBoxDeletes() {
        assertTrue(status("""{"sharing":true,"allowed":true,"stop_deletes":true}""").stopDeletes)
        val keeps = status("""{"sharing":true,"allowed":true,"stop_deletes":false,"research_id":"0123456789abcdef0123456789abcdef"}""")
        assertFalse(keeps.stopDeletes)
        assertEquals("0123456789abcdef0123456789abcdef", keeps.researchId)
        assertTrue(status("""{"sharing":true,"allowed":true}""").stopDeletes)
        // An empty id is no id.
        assertNull(status("""{"sharing":true,"allowed":true,"research_id":""}""").researchId)
    }

    @Test
    fun thePhonesCopyReadsBackAsTheBoxSaidIt() {
        for (json in listOf(asking, sharing, declined)) {
            val s = status(json)
            val file = ResearchShare.File(s, absent = false)
            val back = assertNotNull(ResearchShare.File.decode(assertNotNull(parseJson(file.json.toString()))))
            assertEquals(s, back.status)
            assertFalse(back.absent)
            assertEquals(ResearchShare.File.VERSION, back.version)
        }
        val absent = assertNotNull(ResearchShare.File.decode(ResearchShare.File(null, absent = true).json))
        assertNull(absent.status)
        assertTrue(absent.absent)
        val keeps = status(sharing).copy(stopDeletes = false)
        assertEquals(keeps, ResearchShare.File.decode(ResearchShare.File(keeps, absent = false).json)?.status)

        // A copy from before `stopDeletes` still reads, as from an older box.
        val old = """{"version":1,"absent":false,"status":{"sharing":true,"allowed":true,"asked":true,"sentEpisodes":3,"backfillDone":false,"deletesPending":0,"researchID":"ab12"}}"""
        val kept = assertNotNull(ResearchShare.File.decode(assertNotNull(parseJson(old))))
        assertEquals(ResearchShare.File.VERSION, kept.version)
        val was = assertNotNull(kept.status)
        assertTrue(was.stopDeletes)
        assertEquals(3, was.sentEpisodes)
        assertEquals("ab12", was.researchId)
    }

    @Test
    fun theIdLineShowsWhileSharing() {
        val on = status(sharing).copy(researchId = "0123456789abcdef0123456789abcdef")
        AppWords.withLanguage(Language.EN) {
            assertEquals("Research id 0123456789abcdef0123456789abcdef", ResearchShare.idLine(on))
            assertNull(ResearchShare.idLine(on.copy(researchId = null)))
            assertNull(ResearchShare.idLine(on.copy(sharing = false)))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Forsknings-id 0123456789abcdef0123456789abcdef", ResearchShare.idLine(on))
        }
    }

    /** The stop says what happens to the days sent: deleted where the box keeps its old promise, or kept, with the id to email. */
    @Test
    fun theStopSaysWhetherTheDaysGo() {
        val id = "0123456789abcdef0123456789abcdef"
        val keeps = status(sharing).copy(stopDeletes = false, researchId = id)
        val deletes = keeps.copy(stopDeletes = true)
        val noId = keeps.copy(researchId = null)
        AppWords.withLanguage(Language.EN) {
            val old = ResearchShare.Stop("Stop sharing and delete everything this box has sent?", null, "Stop and delete")
            assertEquals(old, ResearchShare.stop(deletes))
            // Nothing known: the old promise.
            assertEquals(old, ResearchShare.stop(null))
            assertEquals(
                ResearchShare.Stop(
                    "Stop sharing?",
                    "Days already sent stay with research. To have them deleted, email this id to support@sourceful.energy: $id. Note it first, because the box forgets it when you stop.",
                    "Stop sharing",
                ),
                ResearchShare.stop(keeps),
            )
            assertEquals("Days already sent stay with research.", ResearchShare.stop(noId).message)
            assertEquals("Stop sharing?", ResearchShare.stop(noId).title)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Sluta dela och radera allt som boxen har skickat?", ResearchShare.stop(deletes).title)
            assertEquals("Sluta och radera", ResearchShare.stop(deletes).button)
            assertEquals(
                ResearchShare.Stop(
                    "Sluta dela?",
                    "Dygn som redan skickats ligger kvar hos forskningen. Vill du få dem raderade, mejla detta id till support@sourceful.energy: $id. Spara det först, för boxen glömmer det när du slutar.",
                    "Sluta dela",
                ),
                ResearchShare.stop(keeps),
            )
            assertEquals("Dygn som redan skickats ligger kvar hos forskningen.", ResearchShare.stop(noId).message)
        }
    }

    @Test
    fun theCardAsksAnOwnerOnceAndOnlyWhenTheBoxLetsThemChoose() {
        val ask = status(asking)
        assertTrue(ResearchShare.asks(ask, owner = true))
        // A viewer is never asked; neither is a box that has not answered.
        assertFalse(ResearchShare.asks(ask, owner = false))
        assertFalse(ResearchShare.asks(null, owner = true))
        // Answered either way, sharing already, or a partner's site.
        assertFalse(ResearchShare.asks(ask.copy(asked = true), owner = true))
        assertFalse(ResearchShare.asks(ask.copy(sharing = true), owner = true))
        assertFalse(ResearchShare.asks(ask.copy(allowed = false), owner = true))
        assertFalse(ResearchShare.asks(status(sharing), owner = true))
        assertFalse(ResearchShare.asks(status(declined), owner = true))
        // A box that does not keep the answer would ask on every look: never.
        assertFalse(ResearchShare.asks(ask.copy(asked = null), owner = true))
    }

    @Test
    fun thePostSaysYesOrNoAndNothingElse() {
        assertEquals("""{"sharing":true}""", ResearchShare.body(true).toString())
        assertEquals("""{"sharing":false}""", ResearchShare.body(false).toString())
    }

    @Test
    fun theFactAndTheLinkSpeakTheAppsLanguage() {
        AppWords.withLanguage(Language.EN) {
            assertEquals("On. 12 days sent.", ResearchShare.fact(status(sharing)))
            assertEquals("On. 1 day sent.", ResearchShare.fact(status(sharing).copy(sentEpisodes = 1)))
            assertEquals("On. 0 days sent.", ResearchShare.fact(status(sharing).copy(sentEpisodes = 0)))
            assertEquals("Off.", ResearchShare.fact(status(asking)))
            assertEquals("Off. Deleting what was sent…", ResearchShare.fact(status(declined)))
            assertEquals("Off. A partner controls this home.", ResearchShare.fact(status(asking).copy(allowed = false)))
            assertEquals("Paused. A partner controls this home.", ResearchShare.fact(status(sharing).copy(allowed = false)))
            assertEquals("https://ftw.energy/privacy#research", Origin.researchURL())
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("På. 12 dygn skickade.", ResearchShare.fact(status(sharing)))
            assertEquals("På. 1 dygn skickat.", ResearchShare.fact(status(sharing).copy(sentEpisodes = 1)))
            assertEquals("Av.", ResearchShare.fact(status(asking)))
            assertEquals("https://ftw.energy/sv/privacy#research", Origin.researchURL())
            assertEquals("Hjälp FTW planera bättre", ResearchWords.text("Help FTW plan better"))
            assertEquals("Dela", ResearchWords.text("Share"))
            assertEquals("Inte nu", ResearchWords.text("Not now"))
            assertEquals("Vad som skickas", ResearchWords.text("What goes"))
        }
    }

    /** Every sentence the card, the row and the model hand to [ResearchWords] has Swedish. */
    @Test
    fun everySentenceHasSwedish() {
        val sources = listOf(
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/ResearchShare.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/ResearchViews.kt",
        ).joinToString("\n") { RepoFiles.read(it) }
        val said = Regex("""(?:\bRW|ResearchWords\.text|ResearchWords\.format)\(\s*"((?:[^"\\]|\\.)*)"""").findAll(sources).map { it.groupValues[1] }.toSet()
        assertTrue(said.size >= 14, "found only $said")
        for (en in said) assertNotNull(ResearchWords.sv[en], "no Swedish for \"$en\"")
    }

    // Against a box over the session

    private fun TestScope.home(role: String = Contract.ROLE_OWNER, answer: (String, String, String) -> Pair<Int, String>): CloudSite {
        val w = CloudSite(this)
        w.open()
        w.site.connect(w.relay)
        w.relay.api = answer
        w.relay.open(w.scheduler.nowMs)
        w.relay.helloOk(uptimeMs = w.uptime, cloud = null, role = role, caps = listOf(Contract.CAP_API_PASSTHROUGH))
        w.relay.snap(uptimeMs = w.uptime, gridW = 100)
        w.run(20.0)
        return w
    }

    private fun <T> TestScope.done(w: CloudSite, block: suspend () -> T): T {
        val t = task(block)
        w.run(50.0)
        return t.value
    }

    private fun CloudSite.research(): List<String> = relay.calls.filter { it.path == ResearchShare.PATH }.map { "${it.method} ${it.body}".trim() }

    @Test
    fun anOwnerIsAskedOnceAndEachAnswerIsOnePost() = runTest {
        var state = asking
        val w = home { method, path, body ->
            when (method to path) {
                "GET" to ResearchShare.PATH -> 200 to state
                "POST" to ResearchShare.PATH -> {
                    state = if (body.contains("true")) sharing else declined
                    200 to state
                }
                else -> 404 to "{}"
            }
        }
        val research = ResearchShare(w.site, backgroundScope)
        assertFalse(research.asks)
        assertFalse(research.rowShown)
        done(w) { research.load(maxAgeMs = 300_000.0) }
        assertTrue(research.asks)
        assertTrue(research.rowShown)
        assertFalse(research.on)
        assertTrue(research.canToggle)
        // A second look within five minutes asks nothing.
        done(w) { research.load(maxAgeMs = 300_000.0) }
        assertEquals(listOf("GET"), w.research())

        // "Not now" asks the box first, then says no; the card goes for good.
        done(w) { research.answer(false) }
        assertEquals(listOf("GET", "GET", """POST {"sharing":false}"""), w.research())
        assertTrue(research.answered)
        assertFalse(research.asks)
        assertTrue(research.rowShown)
        assertEquals(false, research.status?.sharing)

        // The switch, later: the box hears yes.
        assertTrue(done(w) { research.set(true) })
        assertEquals("""POST {"sharing":true}""", w.research().last())
        assertTrue(research.on)
        assertFalse(research.asks)
        assertNull(research.problem)
    }

    @Test
    fun notNowNeverTurnsOffWhatWasChosenElsewhere() = runTest {
        var state = asking
        val w = home { method, path, _ -> if (method == "GET" && path == ResearchShare.PATH) 200 to state else 404 to "{}" }
        val research = ResearchShare(w.site, backgroundScope)
        done(w) { research.load() }
        assertTrue(research.asks)
        // Another phone, or the box's own page, said yes meanwhile.
        state = sharing
        done(w) { research.answer(false) }
        assertTrue(w.research().none { it.startsWith("POST") })
        assertTrue(research.on)
        assertFalse(research.asks)
    }

    @Test
    fun aRefusalShowsTheBoxsWordsAndChangesNothing() = runTest {
        val w = home { method, path, _ ->
            when (method to path) {
                "GET" to ResearchShare.PATH -> 200 to asking
                "POST" to ResearchShare.PATH -> 500 to """{"error":"research: upload queue is full"}"""
                else -> 404 to "{}"
            }
        }
        val research = ResearchShare(w.site, backgroundScope)
        done(w) { research.load() }
        assertFalse(done(w) { research.set(true) })
        assertEquals("research: upload queue is full", research.problem)
        assertEquals(status(asking), research.status)
        assertFalse(research.on)
        // The card stays, with its reason.
        done(w) { research.answer(true) }
        assertTrue(research.asks)
        assertFalse(research.answered)
        assertFalse(research.saving)

        // A refusal with no words of the box's own says what happens now.
        w.relay.api = { method, _, _ -> if (method == "GET") 200 to asking else 409 to "{}" }
        assertFalse(done(w) { research.set(true) })
        AppWords.withLanguage(Language.EN) {
            assertEquals(SiteModel.statusHelp(409, null), research.problem)
        }
        assertEquals(status(asking), research.status)
    }

    @Test
    fun aBoxWithoutTheRouteShowsNothing() = runTest {
        val w = home { _, _, _ -> 404 to """{"error":"not found"}""" }
        val research = ResearchShare(w.site, backgroundScope)
        done(w) { research.load() }
        assertEquals(ResearchShare.Phase.ABSENT, research.phase)
        assertNull(research.status)
        assertFalse(research.asks)
        assertFalse(research.rowShown)
    }

    @Test
    fun aViewerIsNeitherAskedNorRead() = runTest {
        val w = home(role = Contract.ROLE_VIEWER) { _, _, _ -> 200 to asking }
        val research = ResearchShare(w.site, backgroundScope)
        done(w) { research.load() }
        assertTrue(w.research().isEmpty())
        assertFalse(research.asks)
        assertFalse(research.rowShown)
        assertFalse(done(w) { research.set(true) })
        assertTrue(w.research().isEmpty())
    }

    // Against the simulated box

    @Test
    fun theDemoAsksAndRemembersTheAnswer() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        rig.run(1_500.0)
        val read = task { home.research.load() }
        rig.run(1_500.0)
        read.value
        assertTrue(home.research.asks)
        assertEquals(1, box.receivedRequests.count { it == "GET ${ResearchShare.PATH}" })

        val yes = task { home.research.answer(true) }
        rig.run(1_500.0)
        yes.value
        assertTrue(box.researchSharing && box.researchAsked)
        assertFalse(home.research.asks)
        assertTrue(home.research.on)
        // The box sends a day a second: the row says how far it got.
        rig.run(5_000.0)
        val again = task { home.research.load() }
        rig.run(1_500.0)
        again.value
        val now = assertNotNull(home.research.status)
        assertTrue(now.sentEpisodes >= 5)
        // A key made now keeps the days when off; the row names its id.
        assertFalse(now.stopDeletes)
        assertEquals(32, now.researchId?.length)
        assertNotNull(ResearchShare.idLine(now))
        // One from before deletes them.
        box.researchStopDeletes = true
        val older = task { home.research.load() }
        rig.run(1_500.0)
        older.value
        assertTrue(assertNotNull(home.research.status).stopDeletes)
    }

    @Test
    fun aPartnersSiteKeepsTheSwitchStill() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        box.researchAllowed = false
        rig.run(1_500.0)
        val read = task { home.research.load() }
        rig.run(1_500.0)
        read.value
        assertFalse(home.research.asks)
        assertTrue(home.research.rowShown)
        assertFalse(home.research.canToggle)
        AppWords.withLanguage(Language.EN) {
            assertEquals("Off. A partner controls this home.", ResearchShare.fact(assertNotNull(home.research.status)))
        }
    }
}
