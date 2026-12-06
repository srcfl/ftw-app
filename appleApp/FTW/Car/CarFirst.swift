import FTWKit
import SwiftUI

// The car first, on a box that keeps cars (docs/cars.md in srcfl/ftw): which
// car is on a charger, and a plug-in the box cannot name. The Charging tab
// (`CarView`) draws the rest.

/// The car's own words; Swedish beside them in `CarWords`.
func C(_ en: String) -> String { CarWords.text(en) }

/// "Which car?" with one button per car the box offers, and "None of
/// these". One tap names the plug-in's car; the receipt under it says how
/// far the box has confirmed it.
struct WhichCar: View {
    let lp: Loadpoint
    let cars: CarsModel
    let canChoose: Bool

    var body: some View {
        let choices = cars.choices(lp)
        let step = cars.choice[lp.id]
        VStack(alignment: .leading, spacing: 10) {
            Kicker(C("Which car?"))
            Text(CarWords.format("Which car is on %@?", CarText.chargerName(lp)))
                .font(.headline)
                .foregroundStyle(Theme.ink)
                .fixedSize(horizontal: false, vertical: true)
            if canChoose {
                FlowRow(spacing: 8) {
                    ForEach(choices) { car in
                        chip(car.shownName, chosen: step?.carID == car.id, id: car.id) { await cars.choose(lp, carID: car.id) }
                    }
                    chip(C("None of these"), chosen: step?.carID == "", id: "none") { await cars.choose(lp, carID: nil) }
                }
                .disabled(step.map { !$0.settled } ?? false)
                Text(C("Until you choose, FTW charges it as a visitor's car, from spare solar."))
                    .font(.footnote)
                    .foregroundStyle(Theme.ink2)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                Text(C("Tap the car so FTW plans for its level and goal."))
                    .font(.footnote)
                    .foregroundStyle(Theme.ink2)
            }
            if let step {
                let said = cars.choiceText(step)
                CommandReceipt(receipt: cars.choiceReceipt(step), text: said.text, tone: said.tone)
                    .transition(.opacity)
            }
        }
        .animation(Theme.spring, value: step)
        .sensoryFeedback(trigger: step?.result) { _, result in
            switch result {
            case .applied?: return .success
            case .unconfirmed?: return .warning
            case .refused?: return .error
            case nil: return nil
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("car.which")
    }

    private func chip(_ title: String, chosen: Bool, id: String, action: @escaping @MainActor () async -> Void) -> some View {
        Group {
            if chosen {
                Button { Task { await action() } } label: { label(title).foregroundStyle(Theme.ground) }
                    .buttonStyle(.glassProminent)
                    .tint(Theme.ink)
            } else {
                Button { Task { await action() } } label: { label(title).foregroundStyle(Theme.ink) }
                    .buttonStyle(.glass)
            }
        }
        .accessibilityIdentifier("car.which.\(id)")
    }

    private func label(_ title: String) -> some View {
        Text(title)
            .font(.body.weight(.semibold))
            .lineLimit(1)
            .padding(.vertical, 4)
            .padding(.horizontal, 4)
    }
}

/// Buttons in a row that wraps when they run out of width; `centred`
/// centres each row, as the drawing's legends do.
struct FlowRow: Layout {
    var spacing: CGFloat = 8
    /// Between rows; the spacing when nil.
    var rowSpacing: CGFloat? = nil
    var centred = false

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(width: proposal.width ?? .infinity, subviews)
        let height = rows.map(\.height).reduce(0, +) + (rowSpacing ?? spacing) * CGFloat(max(0, rows.count - 1))
        let width = rows.map(\.width).max() ?? 0
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in arrange(width: bounds.width, subviews) {
            var x = centred ? bounds.minX + max(0, bounds.width - row.width) / 2 : bounds.minX
            for i in row.items {
                let size = subviews[i].sizeThatFits(.unspecified)
                subviews[i].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + (rowSpacing ?? spacing)
        }
    }

    private func arrange(width: CGFloat, _ subviews: Subviews) -> [(items: [Int], width: CGFloat, height: CGFloat)] {
        var rows: [(items: [Int], width: CGFloat, height: CGFloat)] = []
        var current: (items: [Int], width: CGFloat, height: CGFloat) = ([], 0, 0)
        for i in subviews.indices {
            let size = subviews[i].sizeThatFits(.unspecified)
            let next = current.items.isEmpty ? size.width : current.width + spacing + size.width
            if next > width, !current.items.isEmpty {
                rows.append(current)
                current = ([i], size.width, size.height)
            } else {
                current = (current.items + [i], next, max(current.height, size.height))
            }
        }
        if !current.items.isEmpty { rows.append(current) }
        return rows
    }
}

/// A plug-in the box cannot name and no longer asks about: a visitor's.
struct VisitorLine: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(C("A visitor's car"))
                .font(.subheadline.weight(.medium))
                .foregroundStyle(Theme.ink)
            Text(C("FTW does not know this car, so it shows no level."))
                .font(.footnote)
                .foregroundStyle(Theme.ink2)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }
}
