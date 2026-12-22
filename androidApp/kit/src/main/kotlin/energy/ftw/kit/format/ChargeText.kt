package energy.ftw.kit.format

import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// What Charge now takes before it starts: its speed and how long
// (`loadpoint.hold` with `power_w` and `hold_s`) and the home battery's
// help (`loadpoint.boost`), in one sheet. They were two controls, and the
// battery's alone started nothing (xorath, 14 Dec 2026). With them the
// car's "Only spare solar" (`car.goal.set` with `surplus_only`, or
// `loadpoint.surplus_only.set` on a box without cars). Each is a command,
// followed as the bar's are.

/** What Start in the Charge now sheet asks for. */
public data class ChargeOrder(
    val amps: Int,
    /** For how long, in seconds; null runs until the owner stops it. */
    val durationS: Int? = null,
    /** What the home battery keeps while it helps; null: it does not help. */
    val reservePct: Int? = null,
)

public object ChargeText {
    // Speed

    /**
     * "10 A · 6,9 kW": a speed for Charge now, never above the ceiling the
     * box declared.
     */
    public fun speed(lp: Loadpoint, amps: Int): String = "$amps A · ${AppWords.power(EVText.watts(lp, amps))}"

    // For how long

    internal val times: List<Int> = listOf(1_800, 3_600, 7_200, 14_400)

    /**
     * The times this box takes for Charge now, in seconds; none from a box
     * that does not say how long it takes.
     */
    public fun times(lp: Loadpoint): List<Int> {
        val most = lp.manualMaxHoldS ?: return emptyList()
        return times.filter { it <= most }
    }

    /** "30 min", "1 h", "2 h", "4 h". */
    public fun duration(s: Int): String = if (s < 3_600) "${s / 60} min" else "${s / 3_600} h"

    /**
     * What is left of a running Charge now's time, in seconds, for a
     * command that keeps it. Null when it runs without one.
     */
    public fun leftS(lp: Loadpoint, nowMs: Double): Int? {
        val ends = lp.manual?.expiresAtMs
        if (!EVText.isHolding(lp) || ends == null) return null
        return min(lp.manualMaxHoldS ?: BOOST_MOST_S, max(1, ((ends - nowMs) / 1000).roundToInt()))
    }

    /**
     * How long Charge now runs, for its row: "1 h" before it starts,
     * "Until 17:05" while it runs.
     */
    public fun time(lp: Loadpoint, chosen: Int?, zone: ZoneId): String {
        val ends = lp.manual?.expiresAtMs
        return when {
            EVText.isHolding(lp) -> if (ends != null) ChargeWords.format("Until %@", AppWords.clock(ends, zone)) else ChargeWords.text("Until I stop it")
            chosen != null -> duration(chosen)
            else -> ChargeWords.text("Until I stop it")
        }
    }

    /**
     * What Start does, before it is pressed: when the plan takes over, and
     * the battery's own limit when Charge now has none.
     */
    public fun startNote(order: ChargeOrder, nowMs: Double, zone: ZoneId): String {
        if (order.durationS != null) return ChargeWords.format("Back to the plan at %@.", AppWords.clock(nowMs + order.durationS * 1000.0, zone))
        val until = ChargeWords.text("Runs until you go back to the plan or unplug.")
        if (order.reservePct == null) return until
        return until + " " + ChargeWords.format("The home battery helps for %@ at the most.", duration(BOOST_MOST_S))
    }

    /**
     * What ends by itself, for the page: when the plan takes over, and
     * until when the home battery helps. Null when nothing does.
     */
    public fun endsNote(lp: Loadpoint, zone: ZoneId): String? {
        val ends = if (EVText.isHolding(lp)) lp.manual?.expiresAtMs else null
        val help = if (lp.boostActive) lp.boostExpiresAtMs else null
        val out = mutableListOf<String>()
        if (ends != null) out += ChargeWords.format("Back to the plan at %@.", AppWords.clock(ends, zone))
        if (help != null) {
            // Started together they end within seconds of each other.
            val together = ends != null && abs(ends - help) < 60_000
            out += if (together) ChargeWords.text("The home battery helps until then.") else ChargeWords.format("The home battery helps until %@.", AppWords.clock(help, zone))
        }
        return if (out.isEmpty()) null else out.joinToString(" ")
    }

    /**
     * What to say of a Charge now that runs: why the car draws nothing,
     * else how it ends.
     */
    public fun runningNote(lp: Loadpoint, zone: ZoneId): String {
        if (EVText.tapSends(EVText.HoldChoice.CHARGE_NOW, lp)) return EVText.manualStatus(lp)
        return endsNote(lp, zone) ?: ChargeWords.text("Runs until you go back to the plan or unplug.")
    }

    // The home battery

    /**
     * The longest Core lets the battery help, and how long it helps a
     * Charge now without a time.
     */
    public const val BOOST_MOST_S: Int = 14_400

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

    /** The line under the battery's switch, and whether it rests. Swift's `(text:, blocks:)`. */
    public data class Hint(val text: String, val blocks: Boolean)

    /**
     * Under the battery's switch: why it rests, else why the battery
     * stopped last time, unless the owner or the time ended it.
     */
    public fun batteryHint(lp: Loadpoint, surplusOnly: Boolean): Hint? {
        if (lp.boostActive) return null
        if (surplusOnly) return Hint(ChargeWords.text("Turn off Only spare solar to use the home battery."), true)
        val reason = lp.boostStopReason
        if (reason == null || reason in listOf("cancelled", "expired", "vehicle_unplugged")) return null
        return stopped(reason)?.let { Hint(ChargeWords.format("Last time it stopped because %@.", it), false) }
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

        // Charge now: speed and time
        "Charging speed" to "Laddfart",
        "For how long" to "Hur länge",
        "Until I stop it" to "Tills jag stoppar",
        "Until %@" to "Till %@",
        "Start" to "Starta",
        "Start again" to "Starta igen",
        "Back to the plan at %@." to "Tillbaka till planen kl. %@.",

        // The home battery
        "Use the home battery" to "Använd husets batteri",
        "Keep at least" to "Spara minst",
        "Keeps at least" to "Sparar minst",
        "The home battery helps for %@ at the most." to "Husets batteri hjälper till i högst %@.",
        "The home battery helps until %@." to "Husets batteri hjälper till fram till kl. %@.",
        "The home battery helps until then." to "Husets batteri hjälper till fram till dess.",
        "Turn off Only spare solar to use the home battery." to "Stäng av Bara solöverskott för att använda husets batteri.",
        "Last time it stopped because %@." to "Förra gången stoppade det eftersom %@.",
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
