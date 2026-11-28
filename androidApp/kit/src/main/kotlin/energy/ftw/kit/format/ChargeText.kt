package energy.ftw.kit.format

import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// The car view's three charging controls beside its bar, which a tester
// found only on the box's own page (xorath, 14 Nov 2026): the speed Charge
// now runs at (`loadpoint.hold` with `power_w`), the home battery's help
// for a while (`loadpoint.boost`), and the car's "Only spare solar"
// (`car.goal.set` with `surplus_only`, or `loadpoint.surplus_only.set` on a
// box without cars). Each is one command, followed as the bar's are.

public object ChargeText {
    // Speed

    /**
     * "10 A · 6,9 kW": a speed for Charge now, never above the ceiling the
     * box declared.
     */
    public fun speed(lp: Loadpoint, amps: Int): String = "$amps A · ${AppWords.power(EVText.watts(lp, amps))}"

    // The home battery

    /**
     * What the battery keeps, as the box page offers it: 5 % at the least,
     * the floor Core takes.
     */
    public val reserves: List<Int> = (5..95 step 5).toList()
    public const val RESERVE_START: Int = 30

    /**
     * One step of five up or down from what the battery keeps, within
     * [reserves].
     */
    public fun reserve(pct: Int, up: Boolean): Int {
        val lo = reserves.firstOrNull() ?: 5
        val hi = reserves.lastOrNull() ?: 95
        return min(hi, max(lo, pct + if (up) 5 else -5))
    }

    /** How long, in seconds: Core takes a minute to four hours. */
    public val durations: List<Int> = listOf(1_800, 3_600, 7_200, 14_400)
    public const val DURATION_START: Int = 3_600

    /** "30 min", "1 h", "2 h", "4 h". */
    public fun duration(s: Int): String = if (s < 3_600) "${s / 60} min" else "${s / 3_600} h"

    /**
     * What is left of a boost in whole minutes, counted from a clock that
     * ticks by the minute: "52 min", "1 h 5 min", never less than one.
     */
    public fun left(untilMs: Double, nowMs: Double): String {
        val min = max(1, floor((untilMs - nowMs) / 60_000).toInt())
        if (min < 60) return "$min min"
        return if (min % 60 == 0) "${min / 60} h" else "${min / 60} h ${min % 60} min"
    }

    /**
     * Why Core ended a boost, from its stop reasons, as the end of "Last
     * time it stopped because …". Null for a reason this app does not know.
     */
    public fun stopped(reason: String): String? {
        val en = when (reason) {
            "cancelled" -> "you stopped it"
            "expired" -> "its time was up"
            "vehicle_unplugged" -> "the car was unplugged"
            "ev_target_reached" -> "the car reached its level"
            "departure_reached" -> "the car's departure time came"
            "surplus_only" -> "Only spare solar was on"
            "site_safety_block" -> "the electricity meter stopped reporting"
            "loadpoint_driver_unavailable" -> "the charger stopped reporting"
            "battery_unavailable" -> "the home battery stopped reporting"
            "battery_reserve_reached" -> "the home battery reached what it keeps"
            "battery_hold" -> "the battery was held at a fixed power"
            "core_mode" -> "the home's mode does not allow it"
            "fuse_safety_block" -> "the main fuse was at its limit"
            "import_limit_block" -> "the hour's import limit was reached"
            "restart_lease_invalid" -> "FTW restarted and could not keep it safely"
            else -> return null
        }
        return ChargeWords.text(en)
    }

    /**
     * Why Core will not start a boost now, from the reasons its check
     * gives (xorath, 21 Nov 2026: the battery was too low, and the app
     * said only that it could not help). Null for a reason this app does
     * not know.
     */
    public fun refused(reason: String): String? {
        val en = when (reason) {
            "battery_reserve_reached" -> "The home battery is too low: it is at or under what it keeps."
            "vehicle_unplugged" -> "The car is not plugged in."
            "surplus_only" -> "Only spare solar is on, so the home battery waits."
            "core_mode" -> "The home's mode does not let the battery charge the car."
            "battery_hold" -> "The home battery is held at a fixed power."
            "site_safety_block" -> "The electricity meter is not reporting."
            "loadpoint_driver_unavailable" -> "The charger is not reporting."
            "battery_unavailable" -> "The home battery is not reporting."
            else -> return null
        }
        return ChargeWords.text(en)
    }

    /** The line under the battery's controls, and whether Start rests. Swift's `(text:, blocks:)`. */
    public data class Hint(val text: String, val blocks: Boolean)

    /**
     * The line under the battery's controls while no receipt stands: why
     * Start rests, else why it stopped last time, else when FTW stops it.
     */
    public fun batteryHint(lp: Loadpoint, surplusOnly: Boolean): Hint {
        if (!lp.boostActive && surplusOnly) return Hint(ChargeWords.text("Turn off Only spare solar to use the home battery."), true)
        val reason = lp.boostStopReason
        if (!lp.boostActive && reason != null) {
            val why = stopped(reason) ?: return Hint(ChargeWords.text("Last time it stopped."), false)
            return Hint(ChargeWords.format("Last time it stopped because %@.", why), false)
        }
        return Hint(ChargeWords.text("Stops at the reserve, at the end of the time or when unplugged."), false)
    }

    /**
     * A boost's own refusals before the door's: Core refuses a lease it
     * cannot honour now with `E_UNAVAILABLE` and the op, and since srcfl/ftw
     * 21 Nov 2026 the reason, in the words of [stopped]; the shape of one
     * as the argument `lease`.
     */
    public fun boostRefusal(r: CmdResult): String {
        if (r.state != CmdResult.State.EXPIRED && r.errorCode == "E_UNAVAILABLE" && r.errorArgs["op"]?.string == Contract.OP_LOADPOINT_BOOST) {
            val reason = r.errorArgs["reason"]?.string
            val why = reason?.let(::refused)
            if (why != null) return why
            return ChargeWords.text("The home battery cannot charge the car right now.")
        }
        if (r.errorCode == "E_UNKNOWN_OP" && r.errorArgs["arg"]?.string == "lease") {
            return ChargeWords.text("FTW refused that time and level. Try others.")
        }
        return EVText.refusal(r)
    }

    /** A solar choice the box could not keep leaves the old one. */
    public fun surplusRefusal(r: CmdResult): String {
        if (r.state != CmdResult.State.EXPIRED && r.errorCode == "E_UNAVAILABLE" && r.errorArgs["op"]?.string == Contract.OP_LOADPOINT_SURPLUS_ONLY_SET) {
            return ChargeWords.text("Not saved. Your earlier choice stands. Try again.")
        }
        return CarText.refusal(r)
    }

    /** The receipt's sentence for the solar switch and the battery. */
    internal fun outcomeText(step: EVText.Step, lp: Loadpoint?): String {
        return when (val result = step.result) {
            is EVText.Step.Result.Refused -> result.reason
            null -> AppWords.text(if (step.acked) "FTW received it." else "Sending to FTW…")
            is EVText.Step.Result.Unconfirmed -> result.note ?: AppWords.text("FTW received it but has not confirmed the result yet.")
            is EVText.Step.Result.Superseded -> {
                if (step.ask == EVText.Step.Ask.Boost(true) && result.observed == 0.0) {
                    val why = lp?.boostStopReason?.let(::stopped)
                    if (why != null) return ChargeWords.format("It stopped at once because %@.", why)
                    return ChargeWords.text("It stopped at once. Try again.")
                }
                AppWords.text("Something else changed it first. Try again.")
            }
            is EVText.Step.Result.Applied -> when (step.ask) {
                EVText.Step.Ask.SurplusOnly(true) -> ChargeWords.text("Saved. The car charges only from spare solar.")
                EVText.Step.Ask.SurplusOnly(false) -> ChargeWords.text("Saved. FTW may buy power to reach the goal.")
                EVText.Step.Ask.Boost(true) -> ChargeWords.text("The home battery may now charge the car.")
                EVText.Step.Ask.Boost(false) -> ChargeWords.text("Stopped. The home battery keeps its power.")
                else -> ""
            }
        }
    }
}

/**
 * The charging controls' words; Swedish beside them, as AppWords does it.
 * A sentence without a translation falls back to the app's own.
 */
public object ChargeWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: NodeWords.text(en) else en

    /** `%@` in order. */
    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, a)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        // Only spare solar
        "Only spare solar" to "Bara solöverskott",
        "It may miss its goal." to "Bilen kan missa målet.",
        "Saved. The car charges only from spare solar." to "Sparat. Bilen laddar bara med solöverskott.",
        "Saved. FTW may buy power to reach the goal." to "Sparat. FTW får köpa el för att nå målet.",
        "Not saved. Your earlier choice stands. Try again." to "Inte sparat. Ditt tidigare val gäller. Försök igen.",
        "Sending to FTW…" to "Skickar till FTW…",
        "Something else changed it first. Try again." to "Något annat ändrade det först. Försök igen.",

        // Speed
        "Charging speed" to "Laddfart",

        // The home battery
        "Home battery" to "Husets batteri",
        "Let the home battery charge the car for a while." to "Låt husets batteri ladda bilen en stund.",
        "The home battery may charge the car now." to "Husets batteri får ladda bilen nu.",
        "Keep at least" to "Spara minst",
        "Keeps at least" to "Sparar minst",
        "For how long" to "Hur länge",
        "Time left" to "Tid kvar",
        "Start for %@" to "Starta i %@",
        "Stop" to "Stoppa",
        "Turn off Only spare solar to use the home battery." to "Stäng av Bara solöverskott för att använda husets batteri.",
        "Last time it stopped because %@." to "Förra gången stoppade det eftersom %@.",
        "Last time it stopped." to "Förra gången stoppade det.",
        "Stops at the reserve, at the end of the time or when unplugged." to "Stoppar vid reserven, när tiden är slut eller när bilen kopplas ur.",
        "The home battery may now charge the car." to "Husets batteri får nu ladda bilen.",
        "Stopped. The home battery keeps its power." to "Stoppat. Husets batteri behåller sin energi.",
        "It stopped at once because %@." to "Det stoppade direkt eftersom %@.",
        "It stopped at once. Try again." to "Det stoppade direkt. Försök igen.",
        "The home battery cannot charge the car right now." to "Husets batteri kan inte ladda bilen just nu.",
        "FTW refused that time and level. Try others." to "FTW nekade den tiden och nivån. Prova andra.",
        "The home battery is too low: it is at or under what it keeps." to "Husets batteri är för lågt: det är nere på eller under det som sparas.",
        "The car is not plugged in." to "Bilen är inte inkopplad.",
        "Only spare solar is on, so the home battery waits." to "Bara solöverskott är på, så husets batteri väntar.",
        "The home's mode does not let the battery charge the car." to "Hemmets läge låter inte batteriet ladda bilen.",
        "The home battery is held at a fixed power." to "Husets batteri hålls på en fast effekt.",
        "The electricity meter is not reporting." to "Elmätaren rapporterar inte.",
        "The charger is not reporting." to "Laddaren rapporterar inte.",
        "The home battery is not reporting." to "Husets batteri rapporterar inte.",
        "you stopped it" to "du stoppade det",
        "its time was up" to "tiden var slut",
        "the car was unplugged" to "bilen kopplades ur",
        "the car reached its level" to "bilen nådde sin nivå",
        "the car's departure time came" to "bilens avresetid kom",
        "Only spare solar was on" to "Bara solöverskott var på",
        "the electricity meter stopped reporting" to "elmätaren slutade rapportera",
        "the charger stopped reporting" to "laddaren slutade rapportera",
        "the home battery stopped reporting" to "husets batteri slutade rapportera",
        "the home battery reached what it keeps" to "husets batteri nådde det som sparas",
        "the battery was held at a fixed power" to "batteriet hölls på en fast effekt",
        "the home's mode does not allow it" to "hemmets läge tillåter det inte",
        "the main fuse was at its limit" to "huvudsäkringen var vid sin gräns",
        "the hour's import limit was reached" to "timmens importtak nåddes",
        "FTW restarted and could not keep it safely" to "FTW startade om och kunde inte behålla det säkert",
    )
}
