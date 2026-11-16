import FTWKit
import SwiftUI

// The car first, on a box that keeps cars (docs/cars.md in srcfl/ftw): its
// name and level in large type with where the level comes from and how old
// it is, its charge limit, its goal and plan. The charger is one line under
// it, only while the car is on it. A car that is not plugged in still shows,
// with its last level and its age.

/// The car's own words; Swedish beside them in `CarWords`.
func C(_ en: String) -> String { CarWords.text(en) }

/// The car's name over its level in a ring, the goal marked on it, where
/// the level comes from and how old it is, and the limit the car reported.
/// The level is a reading, never live: violet without glow, held still,
/// ink when FTW assumes it. A tap on it opens the goal, where a tester
/// first looked for it. With more than one car the name is a menu of them
/// all, so a car that is away is one tap from its goal (xorath, 14 Nov
/// 2026).
struct CarHero: View {
    let car: Car
    let cars: CarsModel
    let site: SiteModel
    let zone: TimeZone
    var editGoal: (() -> Void)?
    /// Show another car, by its id.
    var pick: ((String) -> Void)?
    @ScaledMetric(relativeTo: .largeTitle) private var ringSize: CGFloat = 196
    @ScaledMetric(relativeTo: .largeTitle) private var figureSize: CGFloat = 52

    var body: some View {
        VStack(spacing: 12) {
            name
            if let editGoal {
                Button(action: editGoal) { hero }
                    .buttonStyle(.plain)
                    .accessibilityHint(C("Change the goal"))
                    .accessibilityIdentifier("car.ring")
            } else {
                hero
            }
        }
        .frame(maxWidth: .infinity)
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
    }

    /// The name, or with more than one car a menu of them all, the one
    /// shown ticked.
    @ViewBuilder private var name: some View {
        let title = Text(car.shownName)
            .font(.title3.weight(.semibold))
            .foregroundStyle(Theme.ink)
            .multilineTextAlignment(.center)
            .lineLimit(2)
        if let pick, cars.cars.count > 1 {
            Menu {
                ForEach(cars.ordered) { other in
                    Button { pick(other.id) } label: {
                        if other.id == car.id {
                            Label(other.shownName, systemImage: "checkmark")
                        } else {
                            Text(other.shownName)
                        }
                    }
                    .accessibilityIdentifier("car.pick.\(other.id)")
                }
            } label: {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    title
                    Image(systemName: "chevron.down")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.ink2)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(car.shownName)
            .accessibilityHint(C("Show another car"))
            .accessibilityIdentifier("car.pick")
        } else {
            title.accessibilityIdentifier("car.name")
        }
    }

    @ViewBuilder private var hero: some View {
        let level = cars.level(car)
        let faint = level?.guessed ?? true
        let goal = car.goal.map { CarsModel.schedule($0, nowMs: site.minuteMs, zone: zone) }
        let goalPct = goal.flatMap(CarText.goalPct)
        // The ring takes at most half the width it has, so a large text
        // size grows the words, not the ring past the screen.
        let ring = min(ringSize, 260)
        VStack(spacing: 12) {
            LevelRing(pct: level?.pct ?? 0, goalPct: goalPct, goalLabel: goalPct.map(AppWords.percent), tint: Theme.car, lit: !faint, glows: false, thickness: max(9, ring * 0.06)) {
                VStack(spacing: 2) {
                    Text(level.map(CarText.percent) ?? "—")
                        .font(Theme.figure(min(figureSize, ring * 0.27)))
                        .tracking(-1)
                        .foregroundStyle(faint ? Theme.ink3 : Theme.ink)
                        .contentTransition(.numericText(value: level?.pct ?? 0))
                        .lineLimit(1)
                        .minimumScaleFactor(0.5)
                        .accessibilityIdentifier("car.level")
                    // The goal's figure stands by its mark on the ring.
                    if goalPct == nil, editGoal != nil {
                        Text(C("Set a goal"))
                            .font(.subheadline)
                            .foregroundStyle(Theme.ink2)
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                    }
                }
                .padding(.horizontal, ring * 0.14)
            }
            .frame(width: ring, height: ring)
            VStack(spacing: 4) {
                Text(level.map { CarText.origin($0, nowMs: site.minuteMs, zone: zone) } ?? C("Level unknown"))
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink2)
                    .contentTransition(.opacity)
                    .accessibilityIdentifier("car.origin")
                if let limit = CarText.limit(car, goalPct: goalPct) {
                    Text(limit)
                        .font(.subheadline)
                        .foregroundStyle(Theme.ink2)
                }
                // The list from the cache or a read that failed says so: the
                // level is the box's last word, dated.
                if let note = cars.staleNote {
                    Text(note)
                        .font(.footnote)
                        .foregroundStyle(Theme.alarm)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }
}

/// The charger the car is on, in one line, and what it does; or that the
/// car is not plugged in.
struct ChargerLine: View {
    let car: Car
    let lp: Loadpoint?
    let model: LoadpointsModel
    let cars: CarsModel
    let site: SiteModel

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let lp {
                // Which charger, only where there is more than one.
                if model.points.count > 1 {
                    Text(CarText.charger(lp))
                        .font(.footnote)
                        .foregroundStyle(Theme.ink2)
                        .accessibilityIdentifier("car.charger")
                }
                StatusLines(lp: lp, model: model, site: site)
                if let r = model.readiness(lp) {
                    Readiness(readiness: r, text: EVText.readiness(r, level: model.level(lp), nowMs: site.minuteMs, zone: model.zone))
                }
                if let c = lp.chargerCar, let note = CarText.identified(c, name: { cars.car($0)?.shownName }) {
                    Text(note)
                        .font(.footnote)
                        .foregroundStyle(Theme.ink2)
                }
                // The tap that named this car, until its receipt fades.
                if let step = cars.choice[lp.id], step.carID == car.id {
                    let said = cars.choiceText(step)
                    CommandReceipt(receipt: cars.choiceReceipt(step), text: said.text, tone: said.tone)
                        .padding(.top, 6)
                        .transition(.opacity)
                }
            } else {
                Text(C("Not plugged in"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(Theme.ink)
                    .accessibilityIdentifier("car.charger")
                // When it will be ready, so a car away from home reads as
                // one FTW will look after, not as a screen with parts gone.
                let goal = car.goal.map { CarsModel.schedule($0, nowMs: site.minuteMs, zone: model.zone) }
                if let next = CarText.unplugged(goal, levelPct: cars.level(car)?.pct, nowMs: site.minuteMs, zone: model.zone) {
                    Text(next)
                        .font(.subheadline)
                        .foregroundStyle(Theme.ink2)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }
}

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

/// Buttons in a row that wraps when they run out of width.
struct FlowRow: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(width: proposal.width ?? .infinity, subviews)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(0, rows.count - 1))
        let width = rows.map(\.width).max() ?? 0
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in arrange(width: bounds.width, subviews) {
            var x = bounds.minX
            for i in row.items {
                let size = subviews[i].sizeThatFits(.unspecified)
                subviews[i].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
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

/// How full the car is, told by tap, as the car's own level
/// (`car.soc.set`). A level the car reported is corrected only on purpose.
struct CarLevelBlock: View {
    let car: Car
    let cars: CarsModel
    let canControl: Bool
    @State private var correcting = false

    var body: some View {
        let level = cars.level(car)
        let fromCar = level?.source == .vehicle && level?.estimate == false
        // The ring already says how full a car is that reports its own
        // level, so its correction is one quiet button, not a question.
        if fromCar, !correcting {
            if canControl {
                Button(L("Correct the level")) {
                    withAnimation(Theme.spring) { correcting = true }
                }
                .buttonStyle(.borderless)
                .font(.footnote)
                .foregroundStyle(Theme.ink2)
            }
        } else {
            VStack(alignment: .leading, spacing: 10) {
                Kicker(L("How full is the car?"))
                if level == nil || level?.source == .assumed {
                    Text(canControl ? L("Nobody has told FTW the car's level yet. Choose it below.") : C("Level unknown"))
                        .font(.subheadline)
                        .foregroundStyle(Theme.ink)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if canControl {
                    LevelChips(current: cars.chosenLevel(car) ?? level?.pct ?? EVText.assumedPct) { pct in
                        Task { await cars.setLevel(car, pct: pct) }
                    }
                }
                if let receipt = cars.receipt(level: car), let outcome = cars.outcome(level: car) {
                    CommandReceipt(receipt: receipt, text: outcome.text, tone: outcome.tone)
                        .transition(.opacity)
                }
            }
            .animation(Theme.spring, value: cars.receipt(level: car))
            .sensoryFeedback(.selection, trigger: cars.chosenLevel(car))
            .sensoryFeedback(trigger: cars.outcome(level: car)?.tone) { _, tone in LevelBlock.feedback(tone) }
        }
    }
}

/// The car's goal, one per car, used wherever it is plugged in; on a
/// charger, whether the plan makes it.
struct CarGoalBlock: View {
    let car: Car
    let lp: Loadpoint?
    let cars: CarsModel
    let model: LoadpointsModel
    let site: SiteModel
    @Binding var editing: Bool

    var body: some View {
        let zone = model.zone
        VStack(alignment: .leading, spacing: 8) {
            Kicker(L("Goal"))
            if let goal = car.goal {
                let s = CarsModel.schedule(goal, nowMs: site.minuteMs, zone: zone)
                // One row: the goal, and a tap to change it. When it is
                // reached, or why not, stands with what the car does now.
                Button { editing = true } label: {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(EVText.goal(s, at: Date(timeIntervalSince1970: site.minuteMs / 1000), zone: zone))
                            .font(.headline)
                            .foregroundStyle(Theme.ink)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier("car.goal")
                        Spacer(minLength: 0)
                        if cars.canControl {
                            Image(systemName: "chevron.right")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(Theme.ink3)
                        }
                    }
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!cars.canControl)
                .accessibilityHint(cars.canControl ? C("Change the goal") : "")
                if cars.fromCache, let at = cars.readAtMs {
                    Hint(AppWords.format("Last known %@.", AppWords.clock(at, zone: zone)), tone: Theme.ink2)
                }
                // The car's own choice, with its goal, wherever it is
                // plugged in. Without a goal FTW charges from spare solar
                // anyway, so the switch stands only beside one.
                if site.canConfigure {
                    SurplusSwitch(on: cars.surplusOnly(car), sending: cars.surplusSending(car), receipt: cars.receipt(surplus: car), outcome: cars.outcome(surplus: car)) { on in
                        Task { await cars.setSurplusOnly(car, on) }
                    }
                    .disabled(!site.heardFromBox)
                }
            } else {
                Text(L("No goal yet. Without one, FTW only charges from spare solar."))
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink)
                    .fixedSize(horizontal: false, vertical: true)
                if cars.canControl {
                    HStack(spacing: 8) {
                        Button {
                            let g = EVText.suggestedGoal
                            Task { await cars.saveGoal(car, socPct: g.socPct, clock: g.clock, recurring: true, days: g.days) }
                        } label: {
                            // Ground on ink, as every ink button: the system's
                            // white vanished on dark mode's light ink.
                            Text(AppWords.format("Use %@", EVText.suggestedGoalText()))
                                .lineLimit(2)
                                .frame(maxWidth: .infinity)
                                .foregroundStyle(Theme.ground)
                        }
                        .buttonStyle(.glassProminent)
                        .tint(Theme.ink)
                        Button(L("Change")) { editing = true }
                            .buttonStyle(.glass)
                    }
                    .controlSize(.large)
                }
            }
            if let save = cars.goalSave[car.id], !editing {
                Hint(LoadpointsModel.goalText(save), tone: { if case .failed = save { return Theme.alarm }; return Theme.ink2 }())
            }
        }
        .sensoryFeedback(trigger: cars.goalSave[car.id]) { _, save in
            switch save {
            case .saved?, .removed?: return .success
            case .failed?: return .error
            default: return nil
            }
        }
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
