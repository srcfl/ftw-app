package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.ModeInfo
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// From FTWKitTests/NodeTests.swift: the tests of the mode, the sources and
// their words that need no demo box. The rest of the file is the nodes',
// history's and the plan's.

/** Several devices behind one node. `theSplitIsReadWhenAViewOpensAndNotOnATimer` and `aViewOpenedBeforeTheStreamReadsOnceItFlows` run the demo box; SourcesSiteTests holds them against a scripted box. */
class SourcesTests {
    @Test
    fun twoInvertersAreTwoDevices() {
        val status = parseJson(
            """
            {"drivers": {
              "sungrow": {"status": "ok", "pv_w": -2400, "bat_w": -900, "bat_soc": 0.62},
              "fronius": {"status": "ok", "pv_w": -1500},
              "old": {"status": "offline", "pv_w": -10},
              "easee": {"status": "ok", "ev_w": 0}
            }}
            """.trimIndent(),
        )
        val devices = SourcesModel.devices(status)
        val solar = assertNotNull(devices[EnergyNode.SOLAR])
        assertEquals(listOf("fronius", "sungrow"), solar.map { it.name })
        assertEquals(listOf(1_500.0, 2_400.0), solar.map { it.watts })
        assertEquals(62.0, devices[EnergyNode.BATTERY]?.first()?.levelPct)
        assertEquals(-900.0, devices[EnergyNode.BATTERY]?.first()?.shownW)
        assertEquals(1, devices[EnergyNode.CAR]?.size)
    }
}

/**
 * Changing the mode. Every test here but the scale's stops runs the demo
 * box (`sentReceivedThenWhatTheBoxDid`, `aRefusalSnapsBack`,
 * `takenButNeverConfirmedIsItsOwnAnswer`,
 * `anAppliedChoiceStandsUntilTheBoxReportsAgain`, `aTapWaitsForTheStream`,
 * `neverReachingTheBoxSaysSo`, `aPlanningStyleIsAPreference`); ModeSiteTests
 * holds their rules against a scripted box until `:demo` brings it.
 */
class ModeTests {
    /**
     * The tail of `aChangeShowsWhatThePlanMoved`: the stops of the style's
     * scale sit at even steps. Its first half, the plan set beside the one
     * before it, needs the plan model (A6) and the demo box.
     */
    @Test
    fun aChangeShowsWhatThePlanMoved() {
        assertTrue(ModeModel.stop(0.0) == 0 && ModeModel.stop(1.0) == 4)
        assertTrue(ModeModel.stop(0.6) == 2 && ModeModel.stop(0.63) == 3)
        assertTrue(ModeModel.stop(-1.0) == 0 && ModeModel.stop(Double.NaN) == 2)
        assertTrue(ModeModel.fraction(2) == 0.5 && ModeModel.fraction(9) == 1.0)
    }
}

/** Words. `timelineNamesTheReturnedHistoryResolution` is history's (A5). */
class NodeWordsTests {
    /**
     * Every sentence the mode and Now hand to `NodeWords` or `AppWords` has
     * a Swedish entry. Read from the source, so a new sentence cannot slip
     * through. The iPhone reads its views and the plan's, history's and
     * pairing's models too; their Kotlin twins join this list when they are
     * ported, and so does `PlanText.reasons` (A6).
     */
    @Test
    fun everySentenceHasSwedish() {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        val files = listOf(
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/EnergyNode.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/NowFlow.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/ModeModel.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/StatusLine.kt",
        )
        val pattern = Regex("""(?:\bL|NodeWords\.(?:text|format)|AppWords\.(?:text|format))\("((?:[^"\\]|\\.)*)"""")
        val english = mutableSetOf<String>()
        for (file in files) {
            for (match in pattern.findAll(File(root, file).readText())) {
                english += match.groupValues[1].replace("\\\"", "\"")
            }
        }
        // The iPhone's thirty files give more than 100; these four give
        // the 59 their Swift twins give.
        assertTrue(english.size > 50, "${english.size} sentences")
        // Words handed over as values rather than written at the call.
        english += ModeWords.names.values
        english += ModeWords.helps.values
        english += ModeModel.styles.flatMap { listOf(it.name, it.help) }
        for (word in english.sorted()) {
            assertTrue(NodeWords.sv[word] != null || AppWords.sv[word] != null, "no Swedish for \"$word\"")
        }
        for ((en, sv) in NodeWords.sv) {
            assertTrue(sv.isNotEmpty())
            assertEquals(en.split("%@").size, sv.split("%@").size, en)
        }
    }

    @Test
    fun aModeTheAppHasNotHeardOfKeepsTheBoxsLabel() {
        val unknown = ModeInfo(key = "planner_future", label = "Future plan", tooltip = "Something new.", tier = "primary")
        AppWords.withLanguage(Language.SV) {
            assertEquals("Future plan", ModeWords.name(unknown))
            assertEquals("Something new.", ModeWords.help(unknown))
            // SimulatedBox.modes, as DEMO_MODES lists them.
            assertEquals("Plan", ModeWords.name(DEMO_MODES[0]))
            assertEquals("Stoppa batterierna", ModeWords.name(DEMO_MODES[2]))
        }
    }
}
