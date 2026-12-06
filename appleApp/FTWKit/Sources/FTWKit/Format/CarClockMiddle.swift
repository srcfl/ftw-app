import Foundation

/// What the car clock's middle says over and under its figure, as HannesB
/// drew it (`design/laddning.dc.html`): "20 → 80 %" while a plan works to
/// the goal, and "MAX 42 % 07:00" when the box says it falls short.
public enum CarClockMiddle {
    /// The most the plan reaches and by when, from the box's shortfall;
    /// nil while the plan makes the goal or the box has not said.
    public static func short(_ r: EVText.Readiness?, zone: TimeZone) -> (reachPct: Double, at: String)? {
        guard case .short(let reach, _, let by)? = r else { return nil }
        return (reach, AppWords.clock(by, zone: zone))
    }

    /// Where the plan takes the level by the goal's time: what it reaches
    /// when short, else the level the box expects at the plan's end, at
    /// most the goal, else the goal the box says the plan makes. Nil when
    /// unplugged, paused, without a goal or when nothing says.
    public static func end(plugged: Bool, paused: Bool, goalPct: Double?, short: (reachPct: Double, at: String)?, planEnd: Double?, readiness: EVText.Readiness?) -> Double? {
        guard plugged, !paused, let goalPct else { return nil }
        if let short { return short.reachPct }
        if let planEnd { return min(goalPct, planEnd) }
        switch readiness {
        case .onTrack(let target, _)?: return target
        case .reached?: return goalPct
        default: return nil
        }
    }
}
