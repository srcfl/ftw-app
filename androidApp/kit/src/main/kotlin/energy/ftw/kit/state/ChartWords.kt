package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.Flow
import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId
import kotlin.math.abs

// ChartWords.swift. Left out until A6 brings `PlanText.reason`: the slot
// ahead in words (`Readouts.ahead`), `ChartReadout`, `ChartSlot` and
// `ChartPrice`, which only it reads; and `Readouts.price`, which only the
// plan's readouts read.

/** Readouts, worded the way the node's view words its figures. */
public object Readouts {
    /** "charging", "discharging", "producing", "using", "buying", "selling". */
    public fun word(node: EnergyNode, w: Double): String {
        if (abs(w) <= Flow.IDLE_W && node != EnergyNode.HOME) return NodeWords.text("resting")
        return when (node) {
            EnergyNode.SOLAR -> NodeWords.text("producing")
            EnergyNode.BATTERY -> if (w > 0) NodeWords.text("charging") else NodeWords.text("discharging")
            EnergyNode.HOME -> NodeWords.text("using")
            EnergyNode.GRID -> if (w > 0) NodeWords.text("buying") else NodeWords.text("selling")
            EnergyNode.CAR -> NodeWords.text("charging")
        }
    }

    /**
     * The colour a signed reading of a node takes: the battery storing or
     * giving, the grid either way, and each other node its own.
     */
    public fun tone(node: EnergyNode, w: Double): Flow.Tone {
        if (abs(w) <= Flow.IDLE_W && node != EnergyNode.HOME) return Flow.Tone.MUTED
        return when (node) {
            EnergyNode.SOLAR -> Flow.Tone.SOLAR
            EnergyNode.BATTERY -> if (w > 0) Flow.Tone.CHARGING else Flow.Tone.DISCHARGING
            EnergyNode.HOME -> Flow.Tone.HOUSE
            EnergyNode.GRID -> if (w > 0) Flow.Tone.IMPORTING else Flow.Tone.EXPORTING
            EnergyNode.CAR -> Flow.Tone.EV
        }
    }

    public fun clock(ms: Double, zone: ZoneId = ZoneId.systemDefault()): String = AppWords.clock(ms, zone)

    public fun span(a: Double, b: Double, zone: ZoneId = ZoneId.systemDefault()): String = "${clock(a, zone)}–${clock(b, zone)}"

    /** "14:35:12", for the live curve's seconds. */
    public fun seconds(ms: Double, zone: ZoneId = ZoneId.systemDefault()): String = ZoneClock.of(zone).seconds(ms)
}
