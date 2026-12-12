import Foundation

/// What a touch or an answer from the box is felt as, named for what it
/// means rather than how the platform plays it. `Haptics` in FTWCharts
/// plays each on iPhone and Apple Watch; Android's `Haptics` in `:charts`
/// plays the same kinds with its own constants.
///
/// - `selection`: a light tick for a step: a slot crossed on a chart, a
///   chip or a period chosen, a dial's step.
/// - `snap`: a firmer, still light tap at a landmark: now, the day's high
///   and low, the car's goal, a zoom that reaches its end.
/// - `success`, `warning`, `error`: the box's answer to a command, once it
///   has given one; never the intent, never a data update.
public enum Haptic: Equatable, Sendable, CaseIterable {
    case selection
    case snap
    case success
    case warning
    case error

    /// A tick for a choice that moved: none on the first value, none when
    /// it is taken away.
    public static func step<T: Equatable>(from old: T?, to new: T?) -> Haptic? {
        guard let new, new != old else { return nil }
        return .selection
    }
}
