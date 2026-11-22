package energy.ftw.app.now

import energy.ftw.app.LaunchOptions
import energy.ftw.charts.Palette
import energy.ftw.demo.DemoOptions
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Flow
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.NodeFreshness
import energy.ftw.kit.state.NodeReading
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words
import kotlin.test.Test
import kotlin.test.assertEquals

/** Now's rules that sit outside the composables: names, words, colours and the launch's extras. */
class NowLookTest {
    private val live = NodeFreshness(CarrierKind.RELAY, SourceState.LIVE, 0.0, null)

    private fun reading(node: EnergyNode, word: String, tone: Flow.Tone, level: Double? = null, assumed: Boolean = false) =
        NodeReading(node, 1_200.0, word, tone, towardHome = true, levelPct = level, levelAssumed = assumed, freshness = live)

    @Test
    fun aNodeSaysWhatItDoesWithItsLevel() {
        assertEquals("Charging · ${AppWords.percent(68.0)}", NodeLook.doing(reading(EnergyNode.BATTERY, "charging", Flow.Tone.CHARGING, 68.0)))
        assertEquals("Resting · ≈\u00A0${AppWords.percent(20.0)}", NodeLook.doing(reading(EnergyNode.CAR, "resting", Flow.Tone.EV, 20.0, assumed = true)))
        assertEquals("Producing", NodeLook.doing(reading(EnergyNode.SOLAR, "producing", Flow.Tone.SOLAR)))
        // Nothing yet keeps the row's height.
        assertEquals(" ", NodeLook.doing(reading(EnergyNode.GRID, "", Flow.Tone.MUTED)))
        assertEquals(
            "1.2 kW, charging, ${AppWords.percent(68.0)}, live",
            Words.withLanguage(Words.Language.EN) { NodeLook.spoken(reading(EnergyNode.BATTERY, "charging", Flow.Tone.CHARGING, 68.0)) },
        )
    }

    @Test
    fun eachKindHasOneHueAndTheBatteryTwo() {
        val p = Palette.Dark
        assertEquals(p.solar, NodeLook.hue(reading(EnergyNode.SOLAR, "", Flow.Tone.SOLAR), p))
        assertEquals(p.stores, NodeLook.hue(reading(EnergyNode.BATTERY, "", Flow.Tone.CHARGING), p))
        assertEquals(p.gives, NodeLook.hue(reading(EnergyNode.BATTERY, "", Flow.Tone.DISCHARGING), p))
        assertEquals(p.grid, NodeLook.hue(reading(EnergyNode.GRID, "", Flow.Tone.EXPORTING), p))
        assertEquals(p.car, NodeLook.hue(reading(EnergyNode.CAR, "", Flow.Tone.EV), p))
        assertEquals(p.ink, NodeLook.hue(reading(EnergyNode.HOME, "", Flow.Tone.HOUSE), p))
    }

    @Test
    fun theBatteryShowsItsLevelByQuarters() {
        val s = NodeLook.Symbol.entries
        assertEquals(
            listOf(s[1], s[1], s[2], s[3], s[4], s[5]),
            listOf(0.0, 12.0, 13.0, 50.0, 70.0, 95.0).map { NodeLook.symbol(EnergyNode.BATTERY, it) },
        )
        assertEquals(NodeLook.Symbol.CAR_CHARGING, NodeLook.symbol(EnergyNode.CAR, flowing = true))
        assertEquals(NodeLook.Symbol.CAR, NodeLook.symbol(EnergyNode.CAR))
    }

    /** The arc's colour crosses from ink to its own as the phosphor ignites. */
    @Test
    fun theColourCrossesOverChannelByChannel() {
        val ink = 0xFF9AA5B8.toInt()
        val solar = 0xFFFFE14D.toInt()
        assertEquals(ink, RingPainter.mix(ink, solar, 0.0))
        assertEquals(solar, RingPainter.mix(ink, solar, 1.0))
        assertEquals(solar, RingPainter.mix(ink, solar, 3.0))
        assertEquals(0xFFCDC383.toInt(), RingPainter.mix(ink, solar, 0.5))
        assertEquals(0x80FFE14D.toInt(), RingPainter.withAlpha(solar, 0.5))
        assertEquals(0x00FFE14D, RingPainter.withAlpha(solar, -1.0))
    }

    private fun options(vararg pairs: Pair<String, Any>): LaunchOptions {
        val m = mapOf(*pairs)
        return LaunchOptions.of { m[it] }
    }

    @Test
    fun theLaunchExtrasAreTheIPhonesArguments() {
        assertEquals(LaunchOptions(), options())
        assertEquals(true, options().dark(systemDark = false))
        assertEquals(false, options(LaunchOptions.APPEARANCE to "light").dark(systemDark = true))
        assertEquals(true, options(LaunchOptions.APPEARANCE to "system").dark(systemDark = true))
        assertEquals(false, options(LaunchOptions.APPEARANCE to "System").dark(systemDark = false))
        assertEquals(true, options(LaunchOptions.APPEARANCE to 1).dark(systemDark = false))
        assertEquals(Words.Language.SV, options(LaunchOptions.LANGUAGE to "sv").language)
        assertEquals(Words.Language.EN, options(LaunchOptions.LANGUAGE to "en").language)
        assertEquals(null, options(LaunchOptions.LANGUAGE to "de").language)
    }

    /** `-FTWDemoCache YES` and `-FTWDemoQuiet 8`, whichever type `am start` gave them. */
    @Test
    fun theDemoExtrasMapIntoTheDemo() {
        assertEquals(false, options().demoCache)
        assertEquals(DemoOptions(), options().demo)
        assertEquals(true, options(LaunchOptions.DEMO_CACHE to true).demoCache)
        assertEquals(true, options(LaunchOptions.DEMO_CACHE to "YES").demoCache)
        assertEquals(true, options(LaunchOptions.DEMO_CACHE to "true").demoCache)
        assertEquals(true, options(LaunchOptions.DEMO_CACHE to 1).demoCache)
        assertEquals(false, options(LaunchOptions.DEMO_CACHE to false).demoCache)
        assertEquals(false, options(LaunchOptions.DEMO_CACHE to "no").demoCache)
        assertEquals(8.0, options(LaunchOptions.DEMO_QUIET to 8).demoQuiet)
        assertEquals(2.5, options(LaunchOptions.DEMO_QUIET to 2.5f).demoQuiet)
        assertEquals(8.0, options(LaunchOptions.DEMO_QUIET to " 8 ").demoQuiet)
        assertEquals(DemoOptions(quiet = 8.0), options(LaunchOptions.DEMO_QUIET to 8).demo)
        // Nothing quiet: none, zero, below zero or not a number.
        assertEquals(null, options(LaunchOptions.DEMO_QUIET to 0).demoQuiet)
        assertEquals(null, options(LaunchOptions.DEMO_QUIET to -3).demoQuiet)
        assertEquals(null, options(LaunchOptions.DEMO_QUIET to "soon").demoQuiet)
        assertEquals(null, options(LaunchOptions.DEMO_QUIET to Double.NaN).demoQuiet)
        // The cache is the app model's, not the box's.
        assertEquals(DemoOptions(), options(LaunchOptions.DEMO_CACHE to true).demo)
    }

    /** `-FTWDemoBatteryLimit learned`, `reported` or `standby`; anything else is off. */
    @Test
    fun theBatteryLimitExtraMapsIntoTheDemo() {
        assertEquals(null, options().demoBatteryLimit)
        assertEquals(DemoOptions(batteryLimit = "standby"), options(LaunchOptions.DEMO_BATTERY_LIMIT to "standby").demo)
        assertEquals("learned", options(LaunchOptions.DEMO_BATTERY_LIMIT to " Learned ").demoBatteryLimit)
        assertEquals("reported", options(LaunchOptions.DEMO_BATTERY_LIMIT to "reported").demoBatteryLimit)
        assertEquals(null, options(LaunchOptions.DEMO_BATTERY_LIMIT to "flat").demoBatteryLimit)
        assertEquals(DemoOptions(), options(LaunchOptions.DEMO_BATTERY_LIMIT to 3).demo)
    }
}
