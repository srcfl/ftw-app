import FTWShared
import SwiftUI

/// The one way a view plays a haptic, on iPhone and Apple Watch. A view
/// names what it means (`Haptic`), never a generator or a feedback of its
/// own. SwiftUI's `sensoryFeedback` prepares the engine, follows the
/// system's haptics setting, plays nothing on the first frame, and on the
/// watch plays the wrist's own taps.
///
/// What the system's own controls already play (a `Toggle`, pull to
/// refresh, a `Picker` wheel, the Crown's detents where they are on) is
/// left to them. Android's twin is `Haptics` in `:charts`.
extension Haptic {
    /// The system's feedback for each kind.
    var feedback: SensoryFeedback {
        switch self {
        case .selection: .selection
        case .snap: .impact(weight: .light)
        case .success: .success
        case .warning: .warning
        case .error: .error
        }
    }
}

extension View {
    /// Plays `haptic` each time `trigger` changes.
    func haptic<T: Equatable>(_ haptic: Haptic, trigger: T) -> some View {
        sensoryFeedback(haptic.feedback, trigger: trigger)
    }

    /// Plays what `pick` makes of a change of `trigger`, if anything.
    func haptic<T: Equatable>(trigger: T, _ pick: @escaping (_ old: T, _ new: T) -> Haptic?) -> some View {
        sensoryFeedback(trigger: trigger) { old, new in pick(old, new)?.feedback }
    }

    /// A finger on a chart or a dial: a tick per slot, a snap per landmark,
    /// as `ScrubStep` counts them.
    func scrubHaptics(ticks: Int, bumps: Int) -> some View {
        haptic(.selection, trigger: ticks).haptic(.snap, trigger: bumps)
    }
}
