package energy.ftw.kit.state

import energy.ftw.demo.SimulatedBox
import energy.ftw.demo.SimulatedUpdate
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.RepoFiles
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.task
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.Words.Language
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Settings › Version: the box's version, and one button that updates a
 * native box (xorath, 16 Nov 2026; Fredrik: "just a button"). The twin of
 * BoxVersionTests.swift.
 */
class BoxVersionTests {
    private fun json(vararg pairs: Pair<String, Any>): JsonElement = JsonObject(
        pairs.associate { (k, v) ->
            k to when (v) {
                is String -> JsonPrimitive(v)
                is Boolean -> JsonPrimitive(v)
                is Number -> JsonPrimitive(v)
                else -> error("no JSON for $v")
            }
        },
    )

    private fun check(vararg pairs: Pair<String, Any>): VersionCheck {
        val base = linkedMapOf<String, Any>(
            "current" to "v0.164.0", "native" to true, "latest" to "v0.165.0", "update_available" to true,
            "install_ready" to true, "full_backup_required" to false,
        )
        for ((k, v) in pairs) base[k] = v
        return VersionCheck(json(*base.toList().toTypedArray()))
    }

    @Test
    fun theOfferFollowsTheBoxsOwnOrder() {
        assertEquals(UpdateOffer.Update("v0.165.0"), UpdateOffer(check()))
        assertEquals(UpdateOffer.Current, UpdateOffer(check("update_available" to false)))
        assertEquals(UpdateOffer.CheckFailed, UpdateOffer(check("update_available" to false, "err" to "github 502")))
        // A failed check blocks the button, as on the box's page.
        assertEquals(UpdateOffer.CheckFailed, UpdateOffer(check("err" to "github 502")))
        assertEquals(UpdateOffer.StoredData("v0.165.0"), UpdateOffer(check("full_backup_required" to true)))
        assertEquals(UpdateOffer.NotReady("v0.165.0"), UpdateOffer(check("install_ready" to false)))
        // Stored data comes before the slots, and both before a retry.
        assertEquals(
            UpdateOffer.StoredData("v0.165.0"),
            UpdateOffer(check("full_backup_required" to true, "install_ready" to false, "last_failed" to "v0.165.0")),
        )
        assertEquals(UpdateOffer.Retry("v0.165.0"), UpdateOffer(check("last_failed" to "v0.165.0")))
        // An older failure does not hold back a newer release.
        assertEquals(UpdateOffer.Update("v0.165.0"), UpdateOffer(check("last_failed" to "v0.164.1")))
        assertEquals("v0.165.0", UpdateOffer(check()).target)
        assertNull(UpdateOffer(check("install_ready" to false)).target)
        assertEquals("v0.165.0", UpdateOffer(check("install_ready" to false)).newer)
    }

    @Test
    fun theStepsLightAsTheBoxReports() {
        val pulling = UpdateStatus(
            json(
                "state" to "pulling", "action" to "update", "step" to 1, "total_steps" to 3,
                "progress_current" to 12_300_000, "progress_total" to 31_400_000, "progress_unit" to "bytes",
            ),
        )
        val steps = BoxVersion.steps(pulling, outcome = null)
        assertEquals(listOf(UpdateStep.Mark.NOW, UpdateStep.Mark.WAITING, UpdateStep.Mark.WAITING), steps.map { it.mark })
        AppWords.withLanguage(Language.EN) {
            assertEquals("12.3 MB of 31.4 MB", BoxVersion.steps(pulling, outcome = null).first().detail)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("12,3 MB av 31,4 MB", BoxVersion.steps(pulling, outcome = null).first().detail)
            assertEquals(listOf("Hämta", "Packa upp och kontrollera", "Starta den nya versionen"), BoxVersion.steps(pulling, outcome = null).map { it.title })
        }
        val restarting = UpdateStatus(json("state" to "restarting", "step" to 3, "total_steps" to 3))
        assertEquals(listOf(UpdateStep.Mark.DONE, UpdateStep.Mark.DONE, UpdateStep.Mark.NOW), BoxVersion.steps(restarting, outcome = null).map { it.mark })
        assertEquals(
            listOf(UpdateStep.Mark.DONE, UpdateStep.Mark.DONE, UpdateStep.Mark.DONE),
            BoxVersion.steps(restarting, BoxVersion.Outcome.Done).map { it.mark },
        )
        assertEquals(
            listOf(UpdateStep.Mark.DONE, UpdateStep.Mark.DONE, UpdateStep.Mark.FAILED),
            BoxVersion.steps(restarting, BoxVersion.Outcome.Failed("x")).map { it.mark },
        )
        // A run that stopped before it began marks the first step.
        assertEquals(
            listOf(UpdateStep.Mark.FAILED, UpdateStep.Mark.WAITING, UpdateStep.Mark.WAITING),
            BoxVersion.steps(null, BoxVersion.Outcome.Failed("x")).map { it.mark },
        )
    }

    @Test
    fun aRunIsToldFromTheOneBefore() {
        val status = UpdateStatus(json("state" to "pulling", "action" to "update", "started_at" to "2026-11-16T10:00:00.5Z"))
        var run = BoxVersion.Run(target = "v0.165.0", from = "v0.164.0", startedAt = "2026-11-16T10:00:00.5Z", sending = false)
        assertTrue(BoxVersion.matches(status, run))
        run = run.copy(startedAt = "2026-11-16T09:00:00Z")
        assertFalse(BoxVersion.matches(status, run))
        // The accepted reply was lost: anything newer than the run before.
        run = run.copy(startedAt = null, prior = "2026-11-16T09:00:00Z")
        assertTrue(BoxVersion.matches(status, run))
        run = run.copy(prior = "2026-11-16T10:00:00.5Z")
        assertFalse(BoxVersion.matches(status, run))
        assertFalse(
            BoxVersion.matches(
                UpdateStatus(json("state" to "restarting", "action" to "rollback", "started_at" to "x")),
                BoxVersion.Run(target = "", from = "", sending = false),
            ),
        )
    }

    @Test
    fun theHeadlineSaysWhereTheRunIs() {
        val run = BoxVersion.Run(
            target = "v0.165.0", from = "v0.164.0", status = UpdateStatus(json("state" to "restarting", "step" to 3)), sending = false,
        )
        AppWords.withLanguage(Language.EN) {
            assertEquals("Your box is restarting. This phone reconnects by itself.", BoxVersion.headline(run, running = "v0.164.0", streaming = false))
            assertEquals("Starting v0.165.0…", BoxVersion.headline(run, running = "v0.164.0", streaming = true))
            val done = run.copy(outcome = BoxVersion.Outcome.Done)
            assertEquals("v0.165.0 runs on your box.", BoxVersion.headline(done, running = "v0.165.0", streaming = true))
            val failed = run.copy(outcome = BoxVersion.Outcome.Failed("New Core did not reach readiness; previous Core is running"))
            assertEquals(
                "v0.165.0 did not start, so your box went back to v0.164.0.",
                BoxVersion.headline(failed, running = "v0.164.0", streaming = true),
            )
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Boxen startar om. Telefonen ansluter igen av sig själv.", BoxVersion.headline(run, running = "v0.164.0", streaming = false))
        }
    }

    /** A version in a sentence breaks nowhere; other words keep theirs. */
    @Test
    fun aVersionKeepsToOneLine() {
        assertEquals("v0.164.0‑beta.1", UpdateWords.whole("v0.164.0-beta.1"))
        assertEquals("0.164.0‑beta.1", UpdateWords.whole("0.164.0-beta.1"))
        assertEquals("Home-made", UpdateWords.whole("Home-made"))
        assertEquals("12.3 MB", UpdateWords.whole("12.3 MB"))
    }

    @Test
    fun releaseNotesJoinWrappedLines() {
        val md = "## Changes in this beta\n\n### Patch Changes\n\n- A battery boost keeps running while the main fuse\n  holds the car back.\n" +
            "- Second item.\n\nA closing paragraph\nover two lines."
        assertEquals(
            listOf(
                ReleaseNotes.Block.Heading("Changes in this beta"), ReleaseNotes.Block.Heading("Patch Changes"),
                ReleaseNotes.Block.Item("A battery boost keeps running while the main fuse holds the car back."), ReleaseNotes.Block.Item("Second item."),
                ReleaseNotes.Block.Paragraph("A closing paragraph over two lines."),
            ),
            ReleaseNotes.blocks(md),
        )
    }

    /**
     * Every sentence handed to `UpdateWords` has Swedish. Read from the
     * sources, so a new one without Swedish fails here.
     */
    @Test
    fun everySentenceHasSwedish() {
        val source = RepoFiles.read("androidApp/kit/src/main/kotlin/energy/ftw/kit/state/BoxVersion.kt") +
            RepoFiles.read("androidApp/app/src/main/kotlin/energy/ftw/app/BoxVersionView.kt")
        val call = Regex("""(?:UpdateWords\.(?:text|format)|\bU)\(\s*"((?:[^"\\]|\\.)*)"""")
        val english = call.findAll(source).map { it.groupValues[1] }.toMutableSet()
        // The steps' titles, named in a list.
        english += listOf("Download", "Unpack and check", "Start the new version")
        assertTrue(english.size > 30, "${english.size} sentences")
        for (en in english.sorted()) {
            if (en.isEmpty()) continue
            assertTrue(UpdateWords.sv[en] != null || AppWords.sv[en] != null, "no Swedish for \"$en\"")
        }
        for ((en, sv) in UpdateWords.sv) {
            assertTrue(sv.isNotEmpty())
            assertEquals(en.split("%@").size, sv.split("%@").size, en)
        }
    }

    /**
     * Not in Swift: every sentence the page hands to `AppWords` has Swedish
     * too. On iPhone "Your box didn't answer. Nothing has changed. Try again
     * when the home is live." has its Swedish in AccessWords alone, so the
     * update page says it in English there.
     */
    @Test
    fun everyAppWordsSentenceHasSwedish() {
        val source = RepoFiles.read("androidApp/kit/src/main/kotlin/energy/ftw/kit/state/BoxVersion.kt")
        for (match in Regex("""AppWords\.text\("((?:[^"\\]|\\.)*)"\)""").findAll(source)) {
            assertNotNull(AppWords.sv[match.groupValues[1]], "no Swedish for \"${match.groupValues[1]}\"")
        }
    }

    // Against the simulated box

    private class Opened(val rig: DemoRig, val home: HomeModels, val box: SimulatedBox)

    private fun TestScope.open(setUp: (SimulatedUpdate) -> Unit = {}): Opened {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        setUp(box.update)
        rig.run(1_500.0)
        return Opened(rig, home, box)
    }

    /** The demo's clock moves only as the rig drives it, so each call runs beside the rig. */
    private fun TestScope.drive(rig: DemoRig, ms: Double = 2_000.0, work: suspend () -> Unit) {
        val t = task(work)
        rig.run(ms)
        t.value
    }

    private fun SimulatedBox.count(request: String): Int = receivedRequests.count { it == request }

    @Test
    fun anOwnerUpdatesTheBoxAndThePhoneFollowsTheRestart() = runTest {
        val (rig, home, box) = open().let { Triple(it.rig, it.home, it.box) }
        val version = home.version
        assertEquals("v0.164.0-beta.1", version.running)
        drive(rig) { version.load() }
        assertEquals(UpdateOffer.Update("v0.165.0-beta.1"), version.offer)
        val native = version.phase as? BoxVersion.Phase.Native ?: fail("not native: ${version.phase}")
        assertTrue("Patch Changes" in native.check.notes)

        val task = task { version.update() }
        rig.run(3_000.0)
        assertEquals(1, box.update.accepted)
        assertEquals("pulling", version.run?.status?.state)
        assertEquals(UpdateStep.Mark.NOW, version.steps.first().mark)
        assertNotNull(version.steps.first().detail)
        assertEquals(box.update.status.startedAt, version.run?.startedAt)

        // Download, check, then the box goes away to restart. The phone
        // says no more than the box said before it went.
        var waited = 0.0
        while (!box.down && waited < 20_000) {
            rig.run(250.0)
            waited += 250
        }
        rig.run(250.0)
        assertTrue(box.down)
        assertTrue(version.waitingForBox)
        assertNull(version.run?.outcome)
        AppWords.withLanguage(Language.EN) {
            val said = if (version.run?.status?.state == "restarting") {
                "Your box is restarting. This phone reconnects by itself."
            } else {
                "Waiting for your box. This phone reconnects by itself."
            }
            assertEquals(said, version.headline)
        }

        // Back on its own, on the new version.
        waited = 0.0
        while (version.run?.outcome == null && waited < 20_000) {
            rig.run(250.0)
            waited += 250
        }
        // And what it offers now.
        rig.run(2_000.0)
        task.value
        assertFalse(box.down)
        assertEquals(SessionPhase.STREAMING, home.site.session.phase)
        assertEquals(BoxVersion.Outcome.Done, version.run?.outcome)
        assertEquals("v0.165.0-beta.1", version.running)
        assertEquals(UpdateOffer.Current, version.offer)
        assertEquals(listOf(UpdateStep.Mark.DONE, UpdateStep.Mark.DONE, UpdateStep.Mark.DONE), version.steps.map { it.mark })
        AppWords.withLanguage(Language.EN) {
            assertEquals("v0.165.0‑beta.1 runs on your box.", version.headline)
        }
        // The box was asked once, and its status no longer read.
        assertEquals(1, box.count("POST /api/version/update"))
        val reads = box.count("GET /api/version/update/status")
        rig.run(10_000.0)
        assertEquals(reads, box.count("GET /api/version/update/status"))
    }

    @Test
    fun aVersionThatFailedIsSentAgainOnlyWhenAsked() = runTest {
        val (rig, home, box) = open { it.failsToStart = true }.let { Triple(it.rig, it.home, it.box) }
        val version = home.version
        drive(rig) { version.load() }
        drive(rig, 16_000.0) { version.update() }
        rig.run(2_000.0)
        assertIs<BoxVersion.Outcome.Failed>(version.run?.outcome, "no failure: ${version.run}")
        assertEquals("v0.164.0-beta.1", version.running)
        assertEquals(UpdateOffer.Retry("v0.165.0-beta.1"), version.offer)
        AppWords.withLanguage(Language.EN) {
            assertEquals("v0.165.0‑beta.1 did not start, so your box went back to v0.164.0‑beta.1.", version.headline)
        }

        // "Try this version again" sends retry, and the box takes it.
        drive(rig, 16_000.0) { version.update() }
        rig.run(2_000.0)
        assertEquals(2, box.update.accepted)
        assertEquals(BoxVersion.Outcome.Done, version.run?.outcome)
        assertEquals("v0.165.0-beta.1", version.running)
    }

    @Test
    fun aRefusalSaysWhyFromTheBoxsOwnState() = runTest {
        val (rig, home, box) = open().let { Triple(it.rig, it.home, it.box) }
        val version = home.version
        drive(rig) { version.load() }
        assertEquals(UpdateOffer.Update("v0.165.0-beta.1"), version.offer)
        // The release turns out to change stored data after the phone read.
        box.update.fullBackupRequired = true
        drive(rig, 3_000.0) { version.update() }
        assertNull(version.run)
        assertEquals(UpdateOffer.StoredData("v0.165.0-beta.1"), version.offer)
        assertNotNull(version.problem)
        assertEquals(0, box.update.accepted)
        // No button, so nothing goes out.
        drive(rig) { version.update() }
        assertEquals(1, box.count("POST /api/version/update"))
    }

    @Test
    fun dockerAndHomeAssistantSayWhoUpdates() = runTest {
        val docker = open { it.install = SimulatedUpdate.Install.DOCKER }
        drive(docker.rig) { docker.home.version.load() }
        assertEquals(BoxVersion.Phase.Hosted(BoxVersion.Host.Other), docker.home.version.phase)
        assertNull(docker.home.version.offer)

        val ha = open { it.install = SimulatedUpdate.Install.HOME_ASSISTANT }
        drive(ha.rig) { ha.home.version.load() }
        assertEquals(BoxVersion.Phase.Hosted(BoxVersion.Host.HomeAssistant("0.164.0-beta.1")), ha.home.version.phase)
        AppWords.withLanguage(Language.SV) {
            assertEquals("Home Assistant installerar FTW:s uppdateringar på den här boxen.", BoxVersion.sentence(BoxVersion.Host.HomeAssistant(null)))
        }
    }

    /**
     * A Core from before srcfl/ftw#2027 asks for the passkey to read the
     * check. Opening Settings never runs the ceremony; a button does.
     */
    @Test
    fun anOlderCoreAsksForProofFirst() = runTest {
        val (rig, home, box) = open { it.checkNeedsStepUp = true }.let { Triple(it.rig, it.home, it.box) }
        var ceremonies = 0
        home.site.stepUp = {
            ceremonies += 1
            StepUpOutcome.DONE
        }
        drive(rig) { home.version.load() }
        assertEquals(BoxVersion.Phase.AskFirst, home.version.phase)
        assertEquals(0, ceremonies)
        // Settings opening again asks nothing more.
        drive(rig) { home.version.load() }
        assertEquals(1, box.count("GET /api/version/check"))

        // Declined: nothing is read, and the page says why.
        home.site.stepUp = {
            ceremonies += 1
            StepUpOutcome.DECLINED
        }
        AppWords.withLanguage(Language.SV) { drive(rig) { home.version.checkWithProof() } }
        assertEquals(BoxVersion.Phase.AskFirst, home.version.phase)
        assertEquals("Det kräver ditt ansikte eller fingeravtryck. Försök igen när du är redo.", home.version.problem)

        home.site.stepUp = {
            ceremonies += 1
            StepUpOutcome.DONE
        }
        drive(rig) { home.version.checkWithProof() }
        assertEquals(2, ceremonies)
        assertNull(home.version.problem)
        assertEquals(UpdateOffer.Update("v0.165.0-beta.1"), home.version.offer)
    }

    /**
     * The wire dropped before the request reached the box. The phone
     * follows the status, finds no run of it once the box answers again,
     * and gives the button back without sending the request again.
     */
    @Test
    fun aRequestTheBoxNeverGotGivesTheButtonBack() = runTest {
        val (rig, home, box) = open().let { Triple(it.rig, it.home, it.box) }
        val version = home.version
        drive(rig) { version.load() }
        box.update.losesNextRequest = true
        drive(rig, 20_000.0) { version.update() }
        rig.run(10_000.0)
        assertEquals(0, box.update.accepted)
        assertEquals(0, box.count("POST /api/version/update"))
        assertNull(version.run)
        assertEquals(UpdateOffer.Update("v0.165.0-beta.1"), version.offer)
        AppWords.withLanguage(Language.EN) {
            assertEquals("Your box did not start the update. Nothing has changed.", version.problem)
        }
        // The status poll stopped with it.
        val reads = box.count("GET /api/version/update/status")
        rig.run(10_000.0)
        assertEquals(reads, box.count("GET /api/version/update/status"))

        // The owner presses again, and this time the box gets it.
        drive(rig, 16_000.0) { version.update() }
        rig.run(2_000.0)
        assertEquals(1, box.update.accepted)
        assertEquals(BoxVersion.Outcome.Done, version.run?.outcome)
    }

    /**
     * On a Core that wants the passkey for the check, the update the box's
     * own page started is found once the check is read, as `load` finds it.
     */
    @Test
    fun theCheckWithProofFindsAnUpdateUnderWay() = runTest {
        val (rig, home, box) = open {
            it.checkNeedsStepUp = true
            it.downloadMs = 6_000.0
        }.let { Triple(it.rig, it.home, it.box) }
        home.site.stepUp = { StepUpOutcome.DONE }
        val version = home.version
        drive(rig) { version.load() }
        assertEquals(BoxVersion.Phase.AskFirst, version.phase)
        // Started on the box's own page.
        box.update.start(null, rig.scheduler) { ms, boot -> box.restartForUpdate(ms, boot) }
        drive(rig) { version.checkWithProof() }
        assertNotNull(version.run, "the page offered the update the box already runs")
        assertEquals(box.update.status.startedAt, version.run?.startedAt)
        var waited = 0.0
        while (version.run?.outcome == null && waited < 30_000) {
            rig.run(250.0)
            waited += 250
        }
        assertEquals(BoxVersion.Outcome.Done, version.run?.outcome)
        assertEquals(1, box.update.accepted)
    }

    /**
     * A 503 other than "self-update disabled" is a native box whose API is
     * starting, not Docker: the button stays, and nothing was sent again.
     */
    @Test
    fun aStartingBoxKeepsItsButton() = runTest {
        val (rig, home, box) = open().let { Triple(it.rig, it.home, it.box) }
        val version = home.version
        drive(rig) { version.load() }
        // The status read before the request, then the request itself.
        box.update.unavailable = 2
        drive(rig, 3_000.0) { version.update() }
        assertEquals(0, box.update.accepted)
        assertNull(version.run)
        assertEquals(UpdateOffer.Update("v0.165.0-beta.1"), version.offer)
        AppWords.withLanguage(Language.EN) {
            assertEquals("Your box is still starting. Nothing has changed. Try again in a moment.", version.problem)
        }
    }

    /**
     * The first read found the box starting. The page reads again by
     * itself instead of saying "Still trying" for ever.
     */
    @Test
    fun aFirstReadThatFindsTheBoxStartingIsTriedAgain() = runTest {
        val (rig, home) = open { it.unavailable = 1 }.let { it.rig to it.home }
        val version = home.version
        drive(rig) { version.load() }
        assertEquals(BoxVersion.Phase.Unknown, version.phase)
        assertNotNull(version.problem)
        rig.run(10_000.0)
        assertEquals(UpdateOffer.Update("v0.165.0-beta.1"), version.offer)
        assertNull(version.problem)
    }

    @Test
    fun aRecentAnswerStands() = runTest {
        val (rig, home, box) = open().let { Triple(it.rig, it.home, it.box) }
        drive(rig) { home.version.load(maxAgeMs = 300_000.0) }
        drive(rig) { home.version.load(maxAgeMs = 300_000.0) }
        assertEquals(1, box.count("GET /api/version/check"))
        drive(rig) { home.version.load() }
        assertEquals(2, box.count("GET /api/version/check"))
    }
}
