import FTWKit
import SwiftUI

/// The car's level in tenths in its corner of Now, the 10-cell meter
/// (HannesB's design, Fredrik 5 Dec 2026). The level is a fact, not a live
/// reading: its cells take the car's colour without glow while the car's
/// node is live, and ink when FTW assumes the level or the node is not
/// live.
///
/// While the box confirms the car charging live, light streams in ("Ljus
/// strömmar in", chosen by Fredrik on 5 Dec 2026): every 1.8 s a band of
/// light runs over the lit cells to the cell that fills next, and that cell
/// brightens as the light reaches it, so the cell never pulses on its own.
/// With no level known the light runs over the empty cells and claims no
/// level. Otherwise the meter holds still. Under Reduce Motion it holds
/// still, the filling cell at half strength; in Low Power Mode it runs at
/// 20 frames a second; it runs only while on screen in an active app.
struct CarMeter: View {
    /// The car's level in percent; nil when no one knows it.
    let pct: Double?
    /// FTW assumes the level rather than reading it.
    var assumed = false
    /// The car's node is live.
    let live: Bool
    /// The box confirms the car charging live: the light runs.
    let charging: Bool
    /// Of its size, where the corner's label shrinks.
    var scale: CGFloat = 1
    /// The colour of the lit cells while the node is live: the car's, or
    /// another node's where it keeps a level too (the battery's, in
    /// HannesB's design of 5 Dec 2026).
    var tint: Color = Theme.car
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var scheme
    @State private var onScreen = false

    static let width: CGFloat = 78
    static let height: CGFloat = 8
    /// One sweep of the light.
    static let period: Double = 1.8

    var body: some View {
        let running = charging && onScreen && scenePhase == .active && !reduceMotion
        TimelineView(.animation(minimumInterval: PowerState.shared.lowPower ? 1.0 / 20 : nil, paused: !running)) { tick in
            Canvas(rendersAsynchronously: false) { g, size in
                draw(&g, size: size, phase: running ? Self.phase(tick.date.timeIntervalSinceReferenceDate) : nil)
            }
        }
        .frame(width: Self.width * scale, height: Self.height * scale)
        .onAppear { onScreen = true }
        .onDisappear { onScreen = false }
        .accessibilityHidden(true)
    }

    /// Where a sweep is, 0 to 1, eased in and out.
    static func phase(_ t: Double) -> Double {
        let x = t.truncatingRemainder(dividingBy: period) / period
        return x < 0.5 ? 4 * x * x * x : 1 - pow(-2 * x + 2, 3) / 2
    }

    private func draw(_ g: inout GraphicsContext, size: CGSize, phase: Double?) {
        let gap: CGFloat = 2
        let w = (size.width - 9 * gap) / 10
        let lit = pct.map { Int((min(max($0, 0), 100) / 10).rounded()) } ?? 0
        let color: Color = live && !assumed && pct != nil ? tint : Theme.ink3
        func cell(_ i: Int) -> CGRect { CGRect(x: CGFloat(i) * (w + gap), y: 0, width: w, height: size.height) }
        // The cell that fills next, while the car charges.
        let filling = charging && pct != nil && lit < 10 ? lit : nil
        // How far the light reaches: the lit cells and the one filling, or
        // the whole meter when no level is known.
        let reach = pct == nil ? 10 : lit + (filling == nil ? 0 : 1)
        let span = reach > 0 ? cell(reach - 1).maxX : 0
        let center = phase.map { CGFloat(-0.3 + 1.6 * $0) * span }
        let half = max(10, span * 0.22)

        for i in 0..<10 {
            let r = Path(roundedRect: cell(i), cornerRadius: 1.5)
            if i < lit {
                g.fill(r, with: .color(color))
            } else if i == filling {
                // Half strength at rest; with the light, it brightens as
                // the light arrives.
                let k = center.map { max(0, 1 - abs($0 - cell(i).midX) / max(1, span * 0.5)) } ?? 0.5
                g.fill(r, with: .color(Theme.ink.opacity(0.12)))
                g.fill(r, with: .color(color.opacity(0.3 + 0.7 * k)))
            } else {
                g.fill(r, with: .color(Theme.ink.opacity(0.12)))
            }
        }

        // The light itself, inside the cells it runs over.
        guard let center, span > 0 else { return }
        var cells = Path()
        for i in 0..<reach { cells.addRoundedRect(in: cell(i), cornerSize: CGSize(width: 1.5, height: 1.5)) }
        var light = g
        light.clip(to: cells)
        let tint = scheme == .dark ? Theme.ink : Theme.ground
        light.blendMode = scheme == .dark ? .plusLighter : .normal
        light.fill(Path(CGRect(x: center - half, y: 0, width: 2 * half, height: size.height)),
                   with: .linearGradient(Gradient(colors: [tint.opacity(0), tint.opacity(0.6), tint.opacity(0)]),
                                         startPoint: CGPoint(x: center - half, y: 0), endPoint: CGPoint(x: center + half, y: 0)))
    }
}
