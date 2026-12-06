import FTWKit
import SwiftUI

/// The car's level in tenths in its corner of Now, the 10-cell meter (the
/// battery's charge and the grid's share of the fuse draw with it too, in
/// their own colours)
/// (HannesB's design, Fredrik 5 Dec 2026). The level is a fact, not a live
/// reading: its cells take the car's colour without glow while the car's
/// node is live, and ink when FTW assumes the level or the node is not
/// live.
///
/// The meters move as HannesB's code moves them (`mt-in`, `mt-back`,
/// `mt-tip` in `nu.dc.html`, 2.4 s round). While a meter fills (the car
/// or the battery charging), the cell after the lit ones grows in from its
/// left edge, brightening, and fades out as it fills. While it empties
/// (the battery giving, the grid taking what the home sells), the last
/// lit cell turns orange and blinks, and a light of the same orange runs
/// back over it and the two before it, 0.12 s apart. Otherwise the meter
/// holds still. Under Reduce Motion it holds still, the cell that fills
/// next at half; in Low Power Mode it runs at 20 frames a second; it runs
/// only while on screen in an active app.
struct CarMeter: View {
    /// The car's level in percent; nil when no one knows it.
    let pct: Double?
    /// FTW assumes the level rather than reading it.
    var assumed = false
    /// The car's node is live.
    let live: Bool
    /// +1 while the meter fills live, -1 while it empties live, else 0.
    var flow: Int = 0
    /// Of its size, where the corner's label shrinks.
    var scale: CGFloat = 1
    /// The cells' colour while live: the car's, or another node's meter's.
    var tint: Color = Theme.car
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var scheme
    @State private var onScreen = false

    static let width: CGFloat = 78
    static let height: CGFloat = 8
    /// One sweep of the light.
    static let period: Double = 2.4

    var body: some View {
        let running = flow != 0 && onScreen && scenePhase == .active && !reduceMotion
        TimelineView(.animation(minimumInterval: PowerState.shared.lowPower ? 1.0 / 20 : nil, paused: !running)) { tick in
            Canvas(rendersAsynchronously: false) { g, size in
                draw(&g, size: size, time: running ? tick.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: Self.period) : nil)
            }
        }
        .frame(width: Self.width * scale, height: Self.height * scale)
        .onAppear { onScreen = true }
        .onDisappear { onScreen = false }
        .accessibilityHidden(true)
    }

    /// A keyframed value: `stops` are (time as a share of the period, value).
    static func keyed(_ stops: [(Double, Double)], at u: Double) -> Double {
        guard let first = stops.first, u > first.0 else { return stops.first?.1 ?? 0 }
        for (a, b) in zip(stops, stops.dropFirst()) where u <= b.0 {
            let k = (u - a.0) / max(1e-9, b.0 - a.0)
            return a.1 + (b.1 - a.1) * k
        }
        return stops.last?.1 ?? 0
    }

    private func draw(_ g: inout GraphicsContext, size: CGSize, time: Double?) {
        let gap: CGFloat = 2
        let w = (size.width - 9 * gap) / 10
        let x = pct.map { min(max($0, 0), 100) / 10 } ?? 0
        let color: Color = live && !assumed && pct != nil ? tint : Theme.ink3
        func cell(_ i: Int) -> CGRect { CGRect(x: CGFloat(i) * (w + gap), y: 0, width: w, height: size.height) }
        func fillOf(_ i: Int) -> Double { min(1, max(0, x - Double(i))) }
        let next = Int((x - 1e-9).rounded(.up))
        let last = max(0, next - 1)
        let period = Self.period

        for i in 0..<10 {
            let box = cell(i)
            let r = Path(roundedRect: box, cornerRadius: 2)
            g.fill(r, with: .color(Theme.ink.opacity(0.12)))
            var clip = g
            clip.clip(to: r)
            let f = fillOf(i)
            // The cell that fills next: it grows in from its left edge.
            if flow > 0, pct != nil, i == next, x < 10 {
                let u = time.map { $0 / period } ?? 0.7
                let scale = time == nil ? 0.5 : Self.keyed([(0, 0), (0.7, 1), (1, 1)], at: u)
                let opacity = time == nil ? 1 : Self.keyed([(0, 0.6), (0.7, 1), (1, 0)], at: u)
                clip.fill(Path(CGRect(x: box.minX, y: 0, width: box.width * scale, height: size.height)), with: .color(color.opacity(opacity)))
                continue
            }
            guard f > 0 else { continue }
            // The last lit cell of a meter that empties: orange, blinking.
            let tip = flow < 0 && pct != nil && i == last
            var cellColor = tip ? Theme.warn : color
            if tip, let time {
                cellColor = cellColor.opacity(Self.keyed([(0, 1), (0.2, 1), (0.24, 0), (0.34, 0), (0.44, 1), (1, 1)], at: time / period))
            }
            clip.fill(Path(CGRect(x: box.minX, y: 0, width: box.width * f, height: size.height)), with: .color(cellColor))
            // The orange light running back over the last three lit cells.
            if flow < 0, pct != nil, i >= last - 2, i <= last, let time {
                let delay = Double(last - i) * 0.12
                let u = ((time - delay).truncatingRemainder(dividingBy: period) + period).truncatingRemainder(dividingBy: period) / period
                let a = Self.keyed([(0, 0), (0.04, 0.95), (0.12, 0), (1, 0)], at: u)
                clip.fill(Path(CGRect(x: box.minX, y: 0, width: box.width * f, height: size.height)), with: .color(Theme.warn.opacity(a)))
            }
        }
    }
}
