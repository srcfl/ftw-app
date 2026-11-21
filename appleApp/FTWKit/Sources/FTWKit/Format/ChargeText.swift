import Foundation
import FTWShared

// The car view's three charging controls beside its bar, which a tester
// found only on the box's own page (xorath, 14 Nov 2026): the speed Charge
// now runs at (`loadpoint.hold` with `power_w`), the home battery's help
// for a while (`loadpoint.boost`), and the car's "Only spare solar"
// (`car.goal.set` with `surplus_only`, or `loadpoint.surplus_only.set` on a
// box without cars). Each is one command, followed as the bar's are.

public enum ChargeText {
    // MARK: Speed

    /// "10 A · 6,9 kW": a speed for Charge now, never above the ceiling the
    /// box declared.
    public static func speed(_ lp: Loadpoint, amps: Int) -> String {
        "\(amps)\u{00A0}A · \(AppWords.power(EVText.watts(lp, amps: amps)))"
    }

    // MARK: The home battery

    /// What the battery keeps, as the box page offers it: 5 % at the least,
    /// the floor Core takes.
    public static let reserves = Array(stride(from: 5, through: 95, by: 5))
    public static let reserveStart = 30

    /// One step of five up or down from what the battery keeps, within
    /// `reserves`.
    public static func reserve(_ pct: Int, up: Bool) -> Int {
        let lo = reserves.first ?? 5, hi = reserves.last ?? 95
        return min(hi, max(lo, pct + (up ? 5 : -5)))
    }
    /// How long, in seconds: Core takes a minute to four hours.
    public static let durations = [1_800, 3_600, 7_200, 14_400]
    public static let durationStart = 3_600

    /// "30 min", "1 h", "2 h", "4 h".
    public static func duration(_ s: Int) -> String {
        s < 3_600 ? "\(s / 60)\u{00A0}min" : "\(s / 3_600)\u{00A0}h"
    }

    /// What is left of a boost in whole minutes, counted from a clock that
    /// ticks by the minute: "52 min", "1 h 5 min", never less than one.
    public static func left(untilMs: Double, nowMs: Double) -> String {
        let min = max(1, Int(((untilMs - nowMs) / 60_000).rounded(.down)))
        if min < 60 { return "\(min)\u{00A0}min" }
        return min % 60 == 0 ? "\(min / 60)\u{00A0}h" : "\(min / 60)\u{00A0}h \(min % 60)\u{00A0}min"
    }

    /// Why Core ended a boost, from its stop reasons, as the end of "Last
    /// time it stopped because …". Nil for a reason this app does not know.
    public static func stopped(_ reason: String) -> String? {
        let en: String
        switch reason {
        case "cancelled": en = "you stopped it"
        case "expired": en = "its time was up"
        case "vehicle_unplugged": en = "the car was unplugged"
        case "ev_target_reached": en = "the car reached its level"
        case "departure_reached": en = "the car's departure time came"
        case "surplus_only": en = "Only spare solar was on"
        case "site_safety_block": en = "the electricity meter stopped reporting"
        case "loadpoint_driver_unavailable": en = "the charger stopped reporting"
        case "battery_unavailable": en = "the home battery stopped reporting"
        case "battery_reserve_reached": en = "the home battery reached what it keeps"
        case "battery_hold": en = "the battery was held at a fixed power"
        case "core_mode": en = "the home's mode does not allow it"
        case "fuse_safety_block": en = "the main fuse was at its limit"
        case "import_limit_block": en = "the hour's import limit was reached"
        case "restart_lease_invalid": en = "FTW restarted and could not keep it safely"
        default: return nil
        }
        return ChargeWords.text(en)
    }

    /// Why Core will not start a boost now, from the reasons its check
    /// gives (xorath, 21 Nov 2026: the battery was too low, and the app
    /// said only that it could not help). Nil for a reason this app does
    /// not know.
    public static func refused(_ reason: String) -> String? {
        let en: String
        switch reason {
        case "battery_reserve_reached": en = "The home battery is too low: it is at or under what it keeps."
        case "vehicle_unplugged": en = "The car is not plugged in."
        case "surplus_only": en = "Only spare solar is on, so the home battery waits."
        case "core_mode": en = "The home's mode does not let the battery charge the car."
        case "battery_hold": en = "The home battery is held at a fixed power."
        case "site_safety_block": en = "The electricity meter is not reporting."
        case "loadpoint_driver_unavailable": en = "The charger is not reporting."
        case "battery_unavailable": en = "The home battery is not reporting."
        default: return nil
        }
        return ChargeWords.text(en)
    }

    /// The line under the battery's controls while no receipt stands: why
    /// Start rests, else why it stopped last time, else when FTW stops it.
    public static func batteryHint(_ lp: Loadpoint, surplusOnly: Bool) -> (text: String, blocks: Bool) {
        if !lp.boostActive, surplusOnly { return (ChargeWords.text("Turn off Only spare solar to use the home battery."), true) }
        if !lp.boostActive, let reason = lp.boostStopReason {
            if let why = stopped(reason) { return (ChargeWords.format("Last time it stopped because %@.", why), false) }
            return (ChargeWords.text("Last time it stopped."), false)
        }
        return (ChargeWords.text("FTW stops it at what the battery keeps, when the time is up or when the car is unplugged."), false)
    }

    /// A boost's own refusals before the door's: Core refuses a lease it
    /// cannot honour now with `E_UNAVAILABLE` and the op, and since srcfl/ftw
    /// 21 Nov 2026 the reason, in the words of `stopped`; the shape of one
    /// as the argument `lease`.
    public static func boostRefusal(_ r: CmdResult) -> String {
        if r.state != .expired, r.errorCode == "E_UNAVAILABLE", r.errorArgs["op"]?.string == Contract.opLoadpointBoost {
            if let reason = r.errorArgs["reason"]?.string, let why = refused(reason) { return why }
            return ChargeWords.text("The home battery cannot charge the car right now.")
        }
        if r.errorCode == "E_UNKNOWN_OP", r.errorArgs["arg"]?.string == "lease" {
            return ChargeWords.text("FTW refused that time and level. Try others.")
        }
        return EVText.refusal(r)
    }

    /// A solar choice the box could not keep leaves the old one.
    public static func surplusRefusal(_ r: CmdResult) -> String {
        if r.state != .expired, r.errorCode == "E_UNAVAILABLE", r.errorArgs["op"]?.string == Contract.opLoadpointSurplusOnlySet {
            return ChargeWords.text("Not saved. Your earlier choice stands. Try again.")
        }
        return CarText.refusal(r)
    }

    /// The receipt's sentence for the solar switch and the battery.
    static func outcomeText(_ step: EVText.Step, _ lp: Loadpoint?) -> String {
        if case .refused(let why)? = step.result { return why }
        switch step.result {
        case nil: return AppWords.text(step.acked ? "FTW received it." : "Sending to FTW…")
        case .unconfirmed(let note)?: return note ?? AppWords.text("FTW received it but has not confirmed the result yet.")
        case .refused?: return ""
        case .superseded(let seen)?:
            if case .boost(true) = step.ask, seen == 0 {
                if let reason = lp?.boostStopReason, let why = stopped(reason) { return ChargeWords.format("It stopped at once because %@.", why) }
                return ChargeWords.text("It stopped at once. Try again.")
            }
            return AppWords.text("Something else changed it first. Try again.")
        case .applied?:
            switch step.ask {
            case .surplusOnly(true): return ChargeWords.text("Saved. The car charges only from spare solar.")
            case .surplusOnly(false): return ChargeWords.text("Saved. FTW may buy power to reach the goal.")
            case .boost(true): return ChargeWords.text("The home battery may now charge the car.")
            case .boost(false): return ChargeWords.text("Stopped. The home battery keeps its power.")
            default: return ""
            }
        }
    }
}

/// The charging controls' words; Swedish beside them, as AppWords does it.
/// A sentence without a translation falls back to the app's own.
public enum ChargeWords {
    public static func text(_ en: String) -> String {
        AppWords.language == .sv ? (sv[en] ?? NodeWords.text(en)) : en
    }

    /// `%@` in order.
    public static func format(_ en: String, _ args: String...) -> String {
        var out = text(en)
        for a in args {
            guard let r = out.range(of: "%@") else { break }
            out.replaceSubrange(r, with: a)
        }
        return out
    }

    static let sv: [String: String] = [
        // Only spare solar
        "Only spare solar": "Bara solöverskott",
        "The car charges only from solar the home does not use, and may miss its goal.": "Bilen laddar bara med sol som hemmet inte använder och kan missa målet.",
        "Saved. The car charges only from spare solar.": "Sparat. Bilen laddar bara med solöverskott.",
        "Saved. FTW may buy power to reach the goal.": "Sparat. FTW får köpa el för att nå målet.",
        "Not saved. Your earlier choice stands. Try again.": "Inte sparat. Ditt tidigare val gäller. Försök igen.",
        "Sending to FTW…": "Skickar till FTW…",
        "Something else changed it first. Try again.": "Något annat ändrade det först. Försök igen.",

        // Speed
        "Charging speed": "Laddfart",
        "Charge now starts at this speed. While it runs, a new speed goes to FTW when you let go.": "Ladda nu startar i den här farten. Medan den pågår går en ny fart till FTW när du släpper.",

        // The home battery
        "Home battery": "Husets batteri",
        "Let the home battery charge the car for a while.": "Låt husets batteri ladda bilen en stund.",
        "The home battery may charge the car now.": "Husets batteri får ladda bilen nu.",
        "Keep at least": "Spara minst",
        "Keeps at least": "Sparar minst",
        "For how long": "Hur länge",
        "Time left": "Tid kvar",
        "Start for %@": "Starta i %@",
        "Stop": "Stoppa",
        "Turn off Only spare solar to use the home battery.": "Stäng av Bara solöverskott för att använda husets batteri.",
        "Last time it stopped because %@.": "Förra gången stoppade det eftersom %@.",
        "Last time it stopped.": "Förra gången stoppade det.",
        "FTW stops it at what the battery keeps, when the time is up or when the car is unplugged.": "FTW stoppar när batteriet når det som sparas, när tiden är slut eller när bilen kopplas ur.",
        "The home battery may now charge the car.": "Husets batteri får nu ladda bilen.",
        "Stopped. The home battery keeps its power.": "Stoppat. Husets batteri behåller sin energi.",
        "It stopped at once because %@.": "Det stoppade direkt eftersom %@.",
        "It stopped at once. Try again.": "Det stoppade direkt. Försök igen.",
        "The home battery cannot charge the car right now.": "Husets batteri kan inte ladda bilen just nu.",
        "FTW refused that time and level. Try others.": "FTW nekade den tiden och nivån. Prova andra.",
        "The home battery is too low: it is at or under what it keeps.": "Husets batteri är för lågt: det är nere på eller under det som sparas.",
        "The car is not plugged in.": "Bilen är inte inkopplad.",
        "Only spare solar is on, so the home battery waits.": "Bara solöverskott är på, så husets batteri väntar.",
        "The home's mode does not let the battery charge the car.": "Hemmets läge låter inte batteriet ladda bilen.",
        "The home battery is held at a fixed power.": "Husets batteri hålls på en fast effekt.",
        "The electricity meter is not reporting.": "Elmätaren rapporterar inte.",
        "The charger is not reporting.": "Laddaren rapporterar inte.",
        "The home battery is not reporting.": "Husets batteri rapporterar inte.",
        "you stopped it": "du stoppade det",
        "its time was up": "tiden var slut",
        "the car was unplugged": "bilen kopplades ur",
        "the car reached its level": "bilen nådde sin nivå",
        "the car's departure time came": "bilens avresetid kom",
        "Only spare solar was on": "Bara solöverskott var på",
        "the electricity meter stopped reporting": "elmätaren slutade rapportera",
        "the charger stopped reporting": "laddaren slutade rapportera",
        "the home battery stopped reporting": "husets batteri slutade rapportera",
        "the home battery reached what it keeps": "husets batteri nådde det som sparas",
        "the battery was held at a fixed power": "batteriet hölls på en fast effekt",
        "the home's mode does not allow it": "hemmets läge tillåter det inte",
        "the main fuse was at its limit": "huvudsäkringen var vid sin gräns",
        "the hour's import limit was reached": "timmens importtak nåddes",
        "FTW restarted and could not keep it safely": "FTW startade om och kunde inte behålla det säkert",
    ]
}
