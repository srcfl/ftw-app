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
    /// The car charging live: while the car charges Hem takes the drawing's
    /// chosen charging variant ("Ljus strömmar in", `nu-laddar1`), so the
    /// car's meter keeps its band of light running over the lit cells and
    /// the filling cell brightening as it arrives, every 1.8 s.
    var sweep = false
    /// Of its size, where the corner's label shrinks.
    var scale: CGFloat = 1
    /// The cells' colour while live: the car's, or another node's meter's.
    var tint: Color = Theme.car
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var scheme
    @State private var onScreen = false
    @State private var resumeCount = 0

    static let width: CGFloat = 78
    static let height: CGFloat = 8
    /// One sweep of the light.
    static let period: Double = 2.4

    var body: some View {
        let running = (flow != 0 || sweep) && onScreen && scenePhase == .active && !reduceMotion
        ZStack {
            TimelineView(.animation(minimumInterval: PowerState.shared.lowPower ? 1.0 / 20 : nil, paused: !running)) { tick in
                Canvas(rendersAsynchronously: true) { g, size in
                    draw(&g, size: size, time: running ? tick.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 7.2) : nil)
                }
            }
            .id(resumeCount)
        }
        .frame(width: Self.width * scale, height: Self.height * scale)
        .onAppear { onScreen = true }
        .onDisappear { onScreen = false }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { resumeCount += 1 }
        }
        .accessibilityHidden(true)
    }

    /// A keyframed value: `stops` are (time as a share of the period, value).
    static func keyed(_ stops: [(Double, Double)], at u: Double) -> Double {
        guard let first = stops.first, u > first.0 else { return stops.first?.1 ?? 0 }
        for (a, b) in zip(stops, stops.dropFirst()) where u <= b.0 {
            let k = (u - a.0) / max(1e-9, b.0 - a.0)
            let s = k * k * (3 - 2 * k)
            return a.1 + (b.1 - a.1) * s
        }
        return stops.last?.1 ?? 0
    }

    /// Where a sweep of the car's light is, 0 to 1, eased in and out.
    static func sweepPhase(_ t: Double) -> Double {
        let x = t.truncatingRemainder(dividingBy: 1.8) / 1.8
        return x < 0.5 ? 4 * x * x * x : 1 - pow(-2 * x + 2, 3) / 2
    }

    /// The car's cells while it charges: lit cells, the one that fills next
    /// brightening as the light reaches it, the light itself inside them.
    private func drawSweep(_ g: inout GraphicsContext, size: CGSize, time: Double?) {
        let phase = time.map { Self.sweepPhase($0) }
        let gap: CGFloat = 2
        let w = (size.width - 9 * gap) / 10
        let lit = pct.map { Int((min(max($0, 0), 100) / 10).rounded()) } ?? 0
        let color: Color = live && !assumed && pct != nil ? tint : Theme.ink3
        func cell(_ i: Int) -> CGRect { CGRect(x: CGFloat(i) * (w + gap), y: 0, width: w, height: size.height) }
        let filling = pct != nil && lit < 10 ? lit : nil
        let reach = pct == nil ? 10 : lit + (filling == nil ? 0 : 1)
        let span = reach > 0 ? cell(reach - 1).maxX : 0
        let center = phase.map { CGFloat(-0.3 + 1.6 * $0) * span }
        let half = max(10, span * 0.22)
        for i in 0..<10 {
            let r = Path(roundedRect: cell(i), cornerRadius: 1.5)
            if i < lit {
                g.fill(r, with: .color(color))
            } else if i == filling {
                let k = center.map { max(0, 1 - abs($0 - cell(i).midX) / max(1, span * 0.5)) } ?? 0.5
                g.fill(r, with: .color(Theme.ink.opacity(0.12)))
                g.fill(r, with: .color(color.opacity(0.3 + 0.7 * k)))
            } else {
                g.fill(r, with: .color(Theme.ink.opacity(0.12)))
            }
        }
        guard let center, span > 0 else { return }
        var cells = Path()
        for i in 0..<reach { cells.addRoundedRect(in: cell(i), cornerSize: CGSize(width: 1.5, height: 1.5)) }
        var light = g
        light.clip(to: cells)
        let wash = scheme == .dark ? Theme.ink : Theme.ground
        light.blendMode = scheme == .dark ? .plusLighter : .normal
        light.fill(Path(CGRect(x: center - half, y: 0, width: 2 * half, height: size.height)),
                   with: .linearGradient(Gradient(colors: [wash.opacity(0), wash.opacity(0.6), wash.opacity(0)]),
                                         startPoint: CGPoint(x: center - half, y: 0), endPoint: CGPoint(x: center + half, y: 0)))
    }

    private func draw(_ g: inout GraphicsContext, size: CGSize, time: Double?) {
        if sweep { return drawSweep(&g, size: size, time: time) }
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
                let u = time.map { $0.truncatingRemainder(dividingBy: period) / period } ?? 0.7
                let scale = time == nil ? 0.5 : Self.keyed([(0, 0), (0.7, 1), (1, 1)], at: u)
                let opacity = time == nil ? 1 : Self.keyed([(0, 0.6), (0.7, 1), (1, 0)], at: u)
                clip.fill(Path(CGRect(x: box.minX, y: 0, width: box.width * scale, height: size.height)), with: .color(color.opacity(opacity)))
                continue
            }
            guard f > 0 else { continue }
            // The last lit cell of a meter that empties: amber, blinking.
            let tip = flow < 0 && pct != nil && i == last
            var cellColor = tip ? Theme.amber : color
            if tip, let time {
                cellColor = cellColor.opacity(Self.keyed([(0, 1), (0.18, 1), (0.34, 0.35), (0.52, 1), (1, 1)], at: time.truncatingRemainder(dividingBy: period) / period))
            }
            clip.fill(Path(CGRect(x: box.minX, y: 0, width: box.width * f, height: size.height)), with: .color(cellColor))
            // The bright light running back over the last three lit cells.
            if flow < 0, pct != nil, i >= last - 2, i <= last, let time {
                let delay = Double(last - i) * 0.16
                let u = ((time - delay).truncatingRemainder(dividingBy: period) + period).truncatingRemainder(dividingBy: period) / period
                let a = Self.keyed([(0, 0), (0.12, 0.75), (0.28, 0), (1, 0)], at: u)
                clip.fill(Path(CGRect(x: box.minX, y: 0, width: box.width * f, height: size.height)), with: .color(Theme.solar.opacity(a)))
            }
        }
    }
}
