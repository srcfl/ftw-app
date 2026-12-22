import FTWKit
import SwiftUI

// "How full is the car?", for a plugged-in car whose level the box only
// guesses. It took four taps to reach (Heddan, 22 Dec 2026); now Charging
// asks on its page, and a car nothing on the box reads is asked about over
// the home once per plug-in.

/// The question on Charging, over the clock, while nobody has said how full
/// the car is. After an answer it stays for the box's receipt, then goes.
struct LevelAskCard: View {
    let car: Car?
    let lp: Loadpoint?
    let home: HomeModels
    /// Whether it takes all the room it is given, its battery larger.
    let fills: Bool
    @Binding var shown: Bool
    @State private var sent = false

    var body: some View {
        let step = LevelAskBody.receipt(car, lp, home) != nil
        let asks = (needed && canControl) || (sent && step)
        ZStack {
            if asks {
                LevelAskBody(car: car, lp: lp, home: home, fills: fills) { sent = true }
                    // Another car starts from its own guess, never from
                    // where a finger left this one.
                    .id(car?.id ?? lp?.id)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 14)
                    .background(RoundedRectangle(cornerRadius: 22, style: .continuous).fill(Theme.raised))
                    .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(Theme.hairline, lineWidth: 1))
                    .transition(.opacity)
            }
        }
        .onChange(of: asks, initial: true) { shown = asks }
        .onChange(of: step) { _, step in if !step { sent = false } }
        .onChange(of: car?.id) { sent = false }
    }

    private var canControl: Bool { car != nil ? home.cars.canControl : home.site.canConfigure }

    /// A box without cars says of the charger what a car says of itself. A
    /// car the box cannot name gets no level, so none is asked for.
    private var needed: Bool {
        if let car { return home.cars.needsLevel(car) }
        guard let lp, !home.cars.keepsCars else { return false }
        return home.loadpoints.level(lp)?.origin == .assumed
    }
}

/// The question over the home. It closes once the box has the level.
struct LevelAskSheet: View {
    let carID: String
    let home: HomeModels
    let close: () -> Void
    @State private var height: CGFloat = 220

    var body: some View {
        let car = home.cars.car(carID)
        VStack(alignment: .leading, spacing: 16) {
            LevelAskBody(car: car, lp: nil, home: home)
            Button(action: close) {
                Text(L("Not now"))
                    .font(.body.weight(.medium))
                    .foregroundStyle(Theme.ink2)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("car.level.later")
        }
        .padding(.horizontal, 24)
        .padding(.top, 32)
        .fixedSize(horizontal: false, vertical: true)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
        .frame(maxHeight: .infinity, alignment: .top)
        .presentationDetents([.height(height)])
        .presentationDragIndicator(.visible)
        .presentationBackground(Theme.ground)
        // Told here or by the car itself, or the cable is out.
        .task(id: car.map { home.cars.needsLevel($0) } ?? false) {
            guard car.map({ home.cars.needsLevel($0) }) != true else { return }
            try? await Task.sleep(for: .seconds(1.2))
            if !Task.isCancelled { close() }
        }
    }
}

/// The question, the car's battery to drag, and Set. Nothing is sent until
/// Set, so the guess it opens on can be confirmed as it stands.
private struct LevelAskBody: View {
    let car: Car?
    let lp: Loadpoint?
    let home: HomeModels
    var fills = false
    var onSend: () -> Void = {}
    /// Where a finger left the level; nil while it is the box's guess.
    @State private var chosen: Double?
    @Environment(\.dynamicTypeSize) private var typeSize

    static func receipt(_ car: Car?, _ lp: Loadpoint?, _ home: HomeModels) -> ReceiptLog? {
        if let car { return home.cars.receipt(level: car) }
        return lp.flatMap { home.loadpoints.receipt(level: $0) }
    }

    var body: some View {
        let guess = (car.flatMap { home.cars.level($0)?.pct } ?? lp.flatMap { home.loadpoints.level($0)?.pct }) ?? EVText.assumedPct
        let pct = chosen ?? guess
        let outcome = car.flatMap { home.cars.outcome(level: $0) } ?? lp.flatMap { home.loadpoints.outcome(level: $0) }
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(alignment: .center, spacing: 12))
        VStack(alignment: .leading, spacing: 12) {
            layout {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L("How full is the car?"))
                        .font(.headline)
                        .foregroundStyle(Theme.ink)
                    Text(CarWords.format("%@ has not told FTW. Drag to its level.", car?.shownName ?? C("The car")))
                        .font(.footnote)
                        .foregroundStyle(Theme.ink2)
                }
                .fixedSize(horizontal: false, vertical: true)
                if !typeSize.isAccessibilitySize { Spacer(minLength: 0) }
                Button { send(pct) } label: {
                    Text(AppWords.format("Set %@", AppWords.percent(pct)))
                        .font(.system(size: 15, weight: .semibold).monospacedDigit())
                        .foregroundStyle(Theme.ground)
                        .lineLimit(1)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(Capsule().fill(Theme.ink))
                }
                .buttonStyle(.plain)
                .fixedSize()
                .accessibilityIdentifier("car.level.set")
            }
            LevelDrag(pct: pct, guessed: chosen == nil) { chosen = $0 }
                .frame(minHeight: 44, maxHeight: fills ? .infinity : 44)
            if let receipt = Self.receipt(car, lp, home), let outcome {
                CommandReceipt(receipt: receipt, text: outcome.text, tone: outcome.tone)
                    .transition(.opacity)
            }
        }
        .disabled(!home.site.heardFromBox)
        .animation(Theme.spring, value: outcome?.text)
        .haptic(trigger: outcome?.tone) { _, tone in tone?.haptic }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("car.level.ask")
    }

    private func send(_ pct: Double) {
        chosen = pct
        onSend()
        Task {
            if let car { await home.cars.setLevel(car, pct: pct) } else if let lp { await home.loadpoints.setLevel(lp, pct: pct) }
        }
    }
}

/// The car's battery on its side, in the car's colour: a finger anywhere on
/// it sets the level, by fives. Faint while it is the box's guess.
private struct LevelDrag: View {
    let pct: Double
    let guessed: Bool
    let set: (Double) -> Void

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let x = w * min(1, max(0, pct / 100))
            ZStack(alignment: .leading) {
                Rectangle().fill(Theme.control)
                Rectangle().fill(Theme.car.opacity(guessed ? 0.35 : 0.85)).frame(width: x)
                Capsule().fill(Theme.ink)
                    .frame(width: 4, height: 24)
                    .offset(x: min(w - 12, max(8, x - 10)))
            }
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Theme.controlEdge, lineWidth: 1))
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { v in
                        guard w > 0 else { return }
                        let share: Double = min(1, max(0, Double(v.location.x / w)))
                        set((share * 20).rounded() * 5)
                    }
            )
        }
        .haptic(.selection, trigger: pct)
        .accessibilityElement()
        .accessibilityLabel(C("Charge level"))
        .accessibilityValue(AppWords.percent(pct))
        .accessibilityAdjustableAction { set(EVText.stepped(pct, up: $0 == .increment)) }
        .accessibilityIdentifier("car.level.drag")
    }
}
