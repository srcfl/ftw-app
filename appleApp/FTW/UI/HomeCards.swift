import FTWKit
import SwiftUI

/// "Hemmet i korthet": heat, the car and the night side by side under
/// Now's flow, as HannesB drew them (docs/04-hem.md). Equal widths, a fixed
/// height, a label in mono, a big figure and a line. Heat shows only when
/// the box sends a room; the night shows a dash until Core tells it.
///
/// Where a phone's Now has no room for the pass card, the pass comes first
/// in the row as a card of its own, a door to the plan (Fredrik, 8 Dec
/// 2026: one screen, no scroll). Where it has no room for the price card
/// either, the price and the pass stand in a row of their own over the
/// rest.
struct HomeCards: View {
    let glance: HomeGlance
    /// The pass in brief, and its label's colour; nil where the pass card
    /// stands above.
    var plan: (card: HomeGlance.Card, hue: Color)?
    /// The price in brief; nil where the price card stands above.
    var price: HomeGlance.Card?
    let zoom: Namespace.ID
    /// Opens the car view.
    let openCar: () -> Void
    let openNight: () -> Void
    var openHeat: (() -> Void)?

    var body: some View {
        Group {
            if let price {
                VStack(spacing: 8) {
                    HStack(spacing: 8) {
                        priceCard(price)
                        planCard
                    }
                    HStack(spacing: 8) { rest }
                }
            } else {
                HStack(spacing: 8) {
                    planCard
                    rest
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L("Home in brief"))
    }

    /// The price in brief, a door to the price as the price card is.
    private func priceCard(_ c: HomeGlance.Card) -> some View {
        NavigationLink(value: HomeRoute.price(nil)) {
            face(c, labelColor: Theme.ink2)
        }
        .buttonStyle(.plain)
        .matchedTransitionSource(id: HomeRoute.price(nil), in: zoom)
        .accessibilityElement(children: .ignore)
        .accessibilityAddTraits(.isButton)
        .accessibilityLabel(L("Price now"))
        .accessibilityValue(c.big + ", " + c.line)
        .accessibilityHint(L("Opens the price ahead."))
        .accessibilityIdentifier("now.price")
    }

    @ViewBuilder private var planCard: some View {
        if let plan {
            NavigationLink(value: HomeRoute.plan) {
                face(plan.card, labelColor: plan.hue)
            }
            .buttonStyle(.plain)
            .matchedTransitionSource(id: HomeRoute.plan, in: zoom)
            .accessibilityElement(children: .ignore)
            .accessibilityAddTraits(.isButton)
            .accessibilityLabel(plan.card.label)
            .accessibilityValue(plan.card.big + ", " + plan.card.line)
            .accessibilityHint(L("Opens the plan."))
            .accessibilityIdentifier("now.plan")
        }
    }

    /// Heat, the car and the night.
    @ViewBuilder private var rest: some View {
        if let heat = glance.heat {
            card(heat, labelColor: Theme.solar, action: openHeat ?? {})
        }
        card(glance.car, labelColor: Theme.stores, action: openCar)
        card(glance.night, labelColor: Theme.ink2, action: openNight)
            .accessibilityHint(L("Opens the night, 22 to 07."))
    }

    private func card(_ c: HomeGlance.Card, labelColor: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            face(c, labelColor: labelColor)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(c.label)
        .accessibilityValue(c.big + ", " + c.line)
    }

    /// A little shorter than drawn (12 pt round, a 24 pt figure), so Now
    /// fits the iPhone SE.
    private func face(_ c: HomeGlance.Card, labelColor: Color) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(verbatim: c.label)
                .font(Theme.mono(.caption2, weight: .medium))
                .tracking(1.5)
                .foregroundStyle(labelColor)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(verbatim: c.big)
                .font(Theme.figure(22, weight: .semibold))
                .foregroundStyle(Theme.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            Text(verbatim: c.line)
                .font(.system(size: 13).monospacedDigit())
                .foregroundStyle(c.tone == .warn ? Theme.warn : Theme.ink3)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(Theme.raised, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Theme.hairline, lineWidth: 1))
        .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

/// The night's sheet, "INATT · 22–07": a title, a sentence, a lane per
/// kind of energy over the night's nine hours, three tiles and the events
/// in order, with a white "Klar". With no night from Core it says so.
struct NightSheet: View {
    let night: NightSummary?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            // The handle: 38 × 5, 10 pt from the top.
            Capsule().fill(Theme.ink3.opacity(0.4)).frame(width: 38, height: 5)
                .frame(maxWidth: .infinity)
                .padding(.top, 10)
                .accessibilityHidden(true)
            HStack(alignment: .top, spacing: 12) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(verbatim: L(night?.settled == false ? "NIGHT · 22–NOW" : "NIGHT · 22–07"))
                        .font(.system(size: 11, weight: .medium, design: .monospaced))
                        .tracking(1.5)
                        .foregroundStyle(Theme.ink2)
                    Text(verbatim: night?.title ?? L("Home in brief"))
                        .font(.system(size: 22, weight: .bold))
                        .foregroundStyle(Theme.ink)
                }
                Spacer()
                Button { dismiss() } label: {
                    Text(verbatim: L("Done"))
                        .font(.system(size: 15, weight: .bold))
                        .foregroundStyle(Theme.ground)
                        .padding(.horizontal, 20)
                        .frame(minHeight: 44)
                        .background(Theme.ink, in: Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)
            .padding(.bottom, 4)
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if let night {
                        Text(verbatim: night.lead)
                            .font(.system(size: 15))
                            .lineSpacing(3)
                            .foregroundStyle(Theme.ink2)
                        lanes(night)
                        HStack(spacing: 8) {
                            ForEach(Array(night.tiles.enumerated()), id: \.offset) { _, t in
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(verbatim: t.value)
                                        .font(Theme.figure(22, weight: .semibold))
                                        .tracking(-0.02 * 22)
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.7)
                                        .foregroundStyle(Theme.ink)
                                    Text(verbatim: t.label).font(.system(size: 12)).foregroundStyle(Theme.ink3)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background(Theme.ink.opacity(0.05), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                                .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(Theme.hairline))
                            }
                        }
                        VStack(spacing: 0) {
                            ForEach(Array(night.events.enumerated()), id: \.offset) { _, e in
                                HStack(alignment: .firstTextBaseline, spacing: 14) {
                                    Text(verbatim: e.time)
                                        .font(.system(size: 12, design: .monospaced))
                                        .monospacedDigit()
                                        .foregroundStyle(Theme.ink2)
                                        .frame(width: 42, alignment: .leading)
                                    Text(verbatim: e.text).font(.system(size: 15)).foregroundStyle(Theme.ink)
                                    Spacer(minLength: 0)
                                }
                                .padding(.vertical, 11)
                                .overlay(alignment: .top) { Rectangle().fill(Theme.hairline).frame(height: 1) }
                            }
                        }
                    } else {
                        Text(verbatim: L("The box has not told the night yet."))
                            .font(.system(size: 15))
                            .foregroundStyle(Theme.ink2)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 14)
                .padding(.bottom, 34)
            }
        }
        .background(Theme.raised)
        .presentationDetents([.fraction(0.88)])
        .presentationDragIndicator(.hidden)
        .presentationCornerRadius(28)
        .presentationBackground(Theme.raised)
    }

    /// A lane per kind, its runs placed by minute over 22:00–07:00 (540 min):
    /// a name column of 66 pt in the lane's colour, a bar of 8 pt.
    private func lanes(_ night: NightSummary) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(night.lanes.enumerated()), id: \.offset) { _, lane in
                HStack(spacing: 0) {
                    Text(verbatim: lane.name)
                        .font(.system(size: 10, design: .monospaced))
                        .tracking(1.4)
                        .foregroundStyle(Self.hue(lane.runs.first?.kind ?? .battery))
                        .frame(width: 66, alignment: .leading)
                    Canvas { g, size in
                        g.fill(Path(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: 4), with: .color(Theme.ink.opacity(0.1)))
                        for run in lane.runs {
                            let x0 = size.width * CGFloat(run.from) / 540, x1 = size.width * CGFloat(run.to) / 540
                            g.fill(Path(roundedRect: CGRect(x: x0, y: 0, width: max(0, x1 - x0), height: size.height), cornerRadius: 3),
                                   with: .color(Self.hue(run.kind).opacity(run.strength)))
                        }
                    }
                    .frame(height: 8)
                }
            }
            HStack(spacing: 0) {
                Color.clear.frame(width: 66, height: 1)
                HStack {
                    ForEach(["22", "01", "04", "07"], id: \.self) { h in
                        Text(verbatim: h).font(.system(size: 10, design: .monospaced)).foregroundStyle(Theme.ink3)
                        if h != "07" { Spacer() }
                    }
                }
            }
        }
    }

    private static func hue(_ k: NightSummary.Kind) -> Color {
        switch k {
        case .car: return Theme.nightCar
        case .battery: return Theme.batteryNode
        case .gives: return Theme.gives
        case .heat, .solar: return Theme.solar
        }
    }
}
