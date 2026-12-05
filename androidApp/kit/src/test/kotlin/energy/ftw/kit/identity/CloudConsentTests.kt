package energy.ftw.kit.identity

import energy.ftw.kit.state.CloudSite
import energy.ftw.kit.store.MemoryDefaults
import energy.ftw.kit.task
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.string
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The twin of CloudConsentTests.swift. */
class CloudConsentTests {
    private fun defaults() = MemoryDefaults()

    private fun TestScope.home(
        role: String = Contract.ROLE_OWNER,
        caps: List<String> = listOf(Contract.CAP_CLOUD_LINK, Contract.CAP_API_PASSTHROUGH),
        cloud: Boolean = false,
    ): CloudSite {
        val w = CloudSite(this)
        w.open()
        w.site.connect(w.boxSession)
        w.boxSession.api = { method, path, _ ->
            when (method to path) {
                "GET" to "/api/cloud/stats-policy" -> 200 to CURRENT_POLICY
                "POST" to "/api/cloud/grant" -> 200 to GRANTED
                "DELETE" to "/api/cloud" -> 200 to """{"state":"revoking","link":"ending"}"""
                "GET" to "/api/cloud" -> 200 to """{"state":"off","purgedAtMs":1791821000000}"""
                else -> 404 to """{"code":"E_NOT_FOUND"}"""
            }
        }
        w.boxSession.open(w.scheduler.nowMs)
        w.boxSession.helloOk(uptimeMs = w.uptime, cloud = if (cloud) w.identity else null, role = role, caps = caps)
        w.run(20.0)
        return w
    }

    /** Swift's `await`: the call runs beside the site's clock until it lands. */
    private fun <T> TestScope.done(w: CloudSite, block: suspend () -> T): T {
        val t = task(block)
        w.run(50.0)
        return t.value
    }

    @Test
    fun oldAnswersAndCheckboxesDoNotAcceptTheNewCloudTerms() = runTest {
        val d = defaults()
        d.set(CloudConsent.Keys.ANSWERED, "ftw-cloud-2026-10")
        d.set("FTWCloudStats", "true")
        val c = CloudConsent(d)
        val w = home()
        assertFalse(c.answered)
        assertTrue(c.shouldAsk(w.site))
        c.shouldAsk(w.site)
        assertTrue(w.boxSession.calls.isEmpty())
    }

    @Test
    fun acceptingCloudUsesOneBundledGrantAndNoSeparateStatisticsRequest() = runTest {
        val w = home()
        val d = defaults()
        val c = CloudConsent(d)
        assertTrue(done(w) { c.accept(w.site) })
        assertTrue(c.answered && c.box?.stats == true && c.box?.termsAccepted == true)
        val posts = w.boxSession.calls.filter { it.method == "POST" }
        assertEquals(listOf("/api/cloud/grant"), posts.map { it.path })
        val body = assertNotNull(parseJson(posts[0].body.encodeToByteArray()))
        assertEquals(CloudConsent.POLICY, body["policy"]?.string)
        assertEquals(Contract.CLOUD_SCOPES, body["scopes"]?.array?.mapNotNull { it.string })
        assertEquals(CloudConsent.POLICY, d.string(CloudConsent.Keys.asked(w.site.siteId!!)))
        assertFalse(c.statisticsReady) // approval gate off; only the choice is saved
    }

    @Test
    fun aLegacyCloudHomeMustAcceptEvenWhenItWasAlreadyOn() = runTest {
        val w = home(cloud = true)
        val d = defaults()
        d.set(CloudConsent.Keys.asked(w.site.siteId!!), "true")
        val c = CloudConsent(d)
        assertTrue(done(w) { c.accept(w.site) })
        assertTrue(w.boxSession.calls.any { it.path == "/api/cloud/grant" })
    }

    /**
     * A box on other terms gets no grant under ours, and the person is
     * still let in (Fredrik, 23 Nov 2026: the app never holds them shut).
     */
    @Test
    fun aBoxOnOtherTermsGetsNoGrantButThePersonIsLetIn() = runTest {
        for (p in listOf(
            """{"policy":"ftw-project-stats-2026-10-v1","available":true}""",
            """{"policy":"future-policy","cloud_policy":"future","cloud_includes_statistics":true}""",
        )) {
            val w = home()
            w.boxSession.api = { _, _, _ -> 200 to p }
            val d = defaults()
            val c = CloudConsent(d)
            assertTrue(done(w) { c.accept(w.site) })
            assertTrue(c.answered && !c.shouldAsk(w.site))
            assertTrue(w.boxSession.calls.all { it.method == "GET" })
            assertEquals(CloudConsent.POLICY, d.string(CloudConsent.Keys.grant(w.site.siteId!!)), "owed until the box can take it")
        }
    }

    @Test
    fun aFailedGrantIsGivenWhenTheBoxCanTakeIt() = runTest {
        val w = home()
        w.boxSession.api = { _, path, _ -> if (path == "/api/cloud/stats-policy") 200 to CURRENT_POLICY else 503 to """{"code":"E_UNAVAILABLE"}""" }
        val d = defaults()
        val c = CloudConsent(d)
        assertTrue(done(w) { c.accept(w.site) })
        assertTrue(c.answered && !c.shouldAsk(w.site))
        assertEquals(CloudConsent.POLICY, d.string(CloudConsent.Keys.grant(w.site.siteId!!)))
        w.boxSession.api = { method, path, _ ->
            when (method to path) {
                "GET" to "/api/cloud/stats-policy" -> 200 to CURRENT_POLICY
                "POST" to "/api/cloud/grant" -> 200 to GRANTED
                else -> 200 to """{"state":"off"}"""
            }
        }
        done(w) { c.finishPendingAcceptance(w.site) }
        assertEquals(true, c.box?.termsAccepted)
        assertNull(d.string(CloudConsent.Keys.grant(w.site.siteId!!)))
        done(w) { c.finishPendingAcceptance(w.site) }
        assertEquals(2, w.boxSession.calls.count { it.method == "POST" }, "one failed, one given, none after")
    }

    @Test
    fun anAcceptedHomeIsNotGrantedAgainOnEveryFrame() = runTest {
        val w = home()
        val c = CloudConsent(defaults())
        done(w) { c.accept(w.site) }
        c.shouldAsk(w.site)
        assertEquals(1, w.boxSession.calls.count { it.method == "POST" })
    }

    @Test
    fun turningCloudOffDoesNotTurnItBackOnAtRestart() = runTest {
        val d = defaults()
        val w = home()
        val c = CloudConsent(d)
        done(w) { c.accept(w.site) }
        assertTrue(done(w) { c.turnOff(w.site) })
        assertEquals("/api/cloud", w.boxSession.calls.last().path)
        val later = home()
        CloudConsent(d).shouldAsk(later.site)
        assertTrue(later.boxSession.calls.isEmpty())
    }

    /**
     * Not in Swift, whose `Task` no screen can cancel: the screen that
     * asked goes while the box answers, and the phone still pauses FTW
     * Cloud once the box has turned it off.
     */
    @Test
    fun turningCloudOffPausesThePhoneWhenTheScreenGoes() = runTest {
        val w = home()
        val c = CloudConsent(defaults())
        var paused = false
        w.boxSession.holding = true
        val asked = task { c.turnOff(w.site) { paused = true } }
        w.run(20.0)
        assertFalse(asked.isDone)
        // The screen goes: its scope cancels the call it made.
        asked.cancel()
        w.boxSession.release()
        w.run(50.0)
        assertTrue(paused)
        assertEquals("/api/cloud", w.boxSession.calls.last().path)
    }

    @Test
    fun acceptingAnotherHomeDoesNotSilentlyEnableThisOne() = runTest {
        val d = defaults()
        d.set(CloudConsent.Keys.ANSWERED, CloudConsent.POLICY)
        d.set(CloudConsent.Keys.asked("another-home"), CloudConsent.POLICY)
        val w = home()
        val c = CloudConsent(d)
        assertTrue(c.shouldAsk(w.site))
        assertTrue(w.boxSession.calls.isEmpty())
    }

    @Test
    fun aViewerCannotGrantTheHomeScope() = runTest {
        val w = home(role = Contract.ROLE_VIEWER)
        val c = CloudConsent(defaults())
        assertTrue(done(w) { c.accept(w.site) })
        assertTrue(c.answered)
        assertTrue(w.boxSession.calls.isEmpty())
    }

    @Test
    fun anOldBoxGetsItsGrantAfterAnUpdate() = runTest {
        val w = home(caps = listOf(Contract.CAP_API_PASSTHROUGH))
        val d = defaults()
        val c = CloudConsent(d)
        assertTrue(done(w) { c.accept(w.site) })
        assertTrue(c.answered && w.boxSession.calls.isEmpty())
        assertEquals(CloudConsent.POLICY, d.string(CloudConsent.Keys.grant(w.site.siteId!!)))
    }

    /**
     * Pairing accepts the terms (Fredrik, 23 Nov 2026): no consent sheet
     * after it, even for a screen made before it, and the box gets its
     * grant once.
     */
    @Test
    fun pairingAcceptsTheTerms() = runTest {
        val w = home()
        val d = defaults()
        val c = CloudConsent(d)
        assertTrue(c.shouldAsk(w.site))
        CloudConsent.acceptByPairing(w.site.siteId!!, d)
        assertFalse(c.shouldAsk(w.site))
        done(w) { c.finishPendingAcceptance(w.site) }
        done(w) { c.finishPendingAcceptance(w.site) }
        assertEquals(listOf("/api/cloud/grant"), w.boxSession.calls.filter { it.method == "POST" }.map { it.path })
        val viewer = home(role = Contract.ROLE_VIEWER)
        CloudConsent.acceptByPairing(viewer.site.siteId!!, d)
        done(viewer) { c.finishPendingAcceptance(viewer.site) }
        assertTrue(viewer.boxSession.calls.isEmpty(), "a viewer grants nothing")
        assertNull(d.string(CloudConsent.Keys.grant(viewer.site.siteId!!)))
    }

    /**
     * Accepted once, at pairing (Fredrik, 28 Nov 2026): the gate a later
     * launch makes asks nothing, and only terms newer than the ones
     * accepted bring the consent screen back.
     */
    @Test
    fun afterPairingOnlyNewTermsAskAgain() = runTest {
        val w = home()
        val d = defaults()
        CloudConsent.acceptByPairing(w.site.siteId!!, d)
        assertFalse(CloudConsent(d).shouldAsk(w.site))
        d.set(CloudConsent.Keys.ANSWERED, "ftw-cloud-2026-10-v2")
        d.set(CloudConsent.Keys.asked(w.site.siteId!!), "ftw-cloud-2026-10-v2")
        assertTrue(CloudConsent(d).shouldAsk(w.site))
    }

    /**
     * Statistics are part of the terms, with no choice of their own and no
     * local sharing without Cloud (Fredrik, 28 Nov 2026).
     */
    @Test
    fun theTermsSayStatisticsComeWithThem() {
        assertTrue("FTW Cloud terms include project statistics" in CloudConsent.INCLUDED)
        assertFalse("Local users" in CloudConsent.INCLUDED)
        assertEquals(false, CloudWords.sv[CloudConsent.INCLUDED]?.contains("Lokala"))
        assertNull(CloudWords.sv["Contribute to statistics"])
    }

    @Test
    fun oldStatisticsStateIsNeverShownAsTheNewScope() {
        val old = CloudConsent.BoxState(assertNotNull(parseJson("""{"state":"on","purposes":["serve","stats"]}""".encodeToByteArray())))
        assertTrue(!old.stats && !old.termsAccepted)
    }

    @Test
    fun theNewTermsCanBeReviewedAgain() {
        val d = defaults()
        d.set(CloudConsent.Keys.ANSWERED, CloudConsent.POLICY)
        val c = CloudConsent(d)
        assertTrue(c.answered)
        c.review()
        assertFalse(c.answered)
    }

    @Test
    fun readingTermsCreatesNoReconnectIntentAndNoGrant() = runTest {
        val w = home()
        val c = CloudConsent(defaults())
        c.review()
        done(w) { c.finishPendingAcceptance(w.site) }
        assertTrue(w.boxSession.calls.isEmpty())
    }

    @Test
    fun onlyExplicitPerHomeReconnectAcceptanceCanFinishAGrant() = runTest {
        val w = home()
        val c = CloudConsent(defaults())
        c.prepareReconnect("another-home")
        done(w) { c.finishPendingAcceptance(w.site) }
        assertTrue(w.boxSession.calls.isEmpty())
        c.prepareReconnect(w.site.siteId!!)
        assertTrue(w.boxSession.calls.isEmpty())
        done(w) { c.finishPendingAcceptance(w.site) }
        done(w) { c.finishPendingAcceptance(w.site) }
        assertEquals(1, w.boxSession.calls.count { it.method == "POST" })
        assertTrue(c.answered)
    }

    @Test
    fun decliningAgainCancelsThePendingReconnectGrant() = runTest {
        val w = home()
        val c = CloudConsent(defaults())
        c.prepareReconnect(w.site.siteId!!)
        c.cancelReconnect(w.site.siteId!!)
        done(w) { c.finishPendingAcceptance(w.site) }
        assertTrue(w.boxSession.calls.isEmpty())
    }

    /** An owner who accepted on the box's own page is not asked again. */
    @Test
    fun anOwnerWhoAcceptedOnTheBoxIsNotAskedAgain() = runTest {
        val w = home()
        w.boxSession.api = { method, path, _ ->
            when (method to path) {
                "GET" to "/api/cloud" -> 200 to GRANTED
                "GET" to "/api/cloud/stats-policy" -> 200 to CURRENT_POLICY
                else -> 404 to """{"code":"E_NOT_FOUND"}"""
            }
        }
        val d = defaults()
        val c = CloudConsent(d)
        assertTrue(c.shouldAsk(w.site))
        assertTrue(done(w) { c.adoptBoxAcceptance(w.site) })
        assertTrue(c.answered && !c.shouldAsk(w.site))
        assertTrue(w.boxSession.calls.all { it.method == "GET" }, "taking the box's answer never grants")
    }

    @Test
    fun aBoxThatIsOffOrOnOlderTermsIsNotTakenAsAnAnswer() = runTest {
        val old = """{"state":"on","cloudPolicy":"ftw-cloud-2026-10","cloudTermsAccepted":true,"connected":true}"""
        val off = """{"state":"off","cloudPolicy":"ftw-cloud-2026-10-v3","cloudTermsAccepted":true}"""
        for (box in listOf(old, off)) {
            val w = home()
            w.boxSession.api = { _, path, _ -> if (path == "/api/cloud") 200 to box else 200 to CURRENT_POLICY }
            val c = CloudConsent(defaults())
            assertFalse(done(w) { c.adoptBoxAcceptance(w.site) })
            assertFalse(c.answered)
        }
    }

    @Test
    fun theWordsAreInBothLanguages() {
        for (key in listOf(
            CloudConsent.INCLUDED, CloudConsent.STATISTICS_DETAILS, CloudConsent.STATISTICS_PRIVACY, CloudConsent.STATISTICS_WAITING,
            CloudConsent.PAIRING_NOTE, "Accept Cloud terms", "Use the box locally", "Review Cloud terms",
        )) {
            assertNotNull(CloudWords.sv[key], "Missing translation: $key")
        }
    }

    /**
     * Not in Swift: every sentence the FTW Cloud screens hand to
     * `CloudWords` has Swedish, read from the sources as the other word
     * tables are.
     */
    @Test
    fun everyCloudSentenceHasSwedish() {
        val files = RepoFiles.list("androidApp/app/src/main/kotlin/energy/ftw/app/cloud") +
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/identity/CloudGrant.kt"
        val pattern = Regex("""CloudWords\.(?:text|format)\(\s*"((?:[^"\\]|\\.)*)"""")
        var seen = 0
        for (file in files) {
            for (match in pattern.findAll(RepoFiles.read(file))) {
                seen += 1
                assertNotNull(CloudWords.sv[match.groupValues[1].replace("\\\"", "\"")], "no Swedish for \"${match.groupValues[1]}\" in $file")
            }
        }
        assertTrue(seen > 15, "$seen sentences")
        assertNotEquals(0, CloudWords.sv.size)
    }

    private companion object {
        const val CURRENT_POLICY =
            """{"policy":"ftw-project-stats-2026-10-v3","cloud_policy":"ftw-cloud-2026-10-v3","cloud_includes_statistics":true,"available":false}"""
        const val GRANTED =
            """{"state":"on","policy":"ftw-cloud-2026-10-v3","cloudPolicy":"ftw-cloud-2026-10-v3","cloudTermsAccepted":true,"statisticsPolicy":"ftw-project-stats-2026-10-v3","statisticsActive":true,"connected":true}"""
    }
}
