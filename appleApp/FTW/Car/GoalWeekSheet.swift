import FTWKit
import SwiftUI

/// The car's goals per weekday (HannesB's design, Fredrik, 5 Dec 2026), on
/// a box that keeps them (`car.goals`, srcfl/ftw#2186). Seven days in a
/// row, each with its time and level or "off"; a tap chooses a day, and
/// Weekdays, Weekend and Every day choose a group. The departure and the
/// level set every chosen day at once. Done sends the whole list, one
/// command; nothing is sent while it is open. A goal for the next
/// departure alone, set elsewhere, is kept as it was.
struct GoalWeekSheet: View {
    let cars: CarsModel
    let car: Car
    let zone: TimeZone
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var week: GoalWeek
    private let original: GoalWeek
    @State private var chosen: Set<Int>
    @State private var hour: Int
    @State private var minute: Int
    @State private var pct: Int
    @State private var saving = false

    init(cars: CarsModel, car: Car, zone: TimeZone) {
        self.cars = cars
        self.car = car
        self.zone = zone
        let week = GoalWeek(car: car)
        self.original = week
        _week = State(initialValue: week)
        // The days of the next departure's goal, else the weekdays.
        let nowMs = Date().timeIntervalSince1970 * 1000
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let next = car.goal.map { GoalWeek.nextMs($0, nowMs: nowMs, zone: zone) }
        let weekday = next.map { (cal.component(.weekday, from: Date(timeIntervalSince1970: $0 / 1000)) + 5) % 7 }
        let start = weekday.map { GoalWeek.weekend.contains($0) ? GoalWeek.weekend : GoalWeek.weekdays } ?? GoalWeek.weekdays
        _chosen = State(initialValue: Set(start))
        let day = week.first(start)
        let clock = day?.readyByMin ?? EVText.suggestedGoal.clock
        _hour = State(initialValue: clock / 60)
        _minute = State(initialValue: clock % 60)
        _pct = State(initialValue: day.map { $0.targetPermille / 10 } ?? Int(EVText.suggestedGoal.socPct))
    }

    private var failure: String? {
        if case .failed(let help)? = cars.goalSave[car.id], !saving { return help }
        return nil
    }

    /// The chosen days have a goal: the first one's, as the controls show.
    private var on: Bool { week.first(Array(chosen)) != nil }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    days
                    groups
                    VStack(alignment: .leading, spacing: 10) {
                        Text(GoalWeek.range(Array(chosen)))
                            .font(Theme.mono(.footnote, weight: .semibold))
                            .foregroundStyle(Theme.ink2)
                            .accessibilityIdentifier("goals.range")
                        Toggle(C("Goal on these days"), isOn: Binding(get: { on }, set: { turn($0) }))
                            .tint(Theme.live)
                            .disabled(chosen.isEmpty)
                            .accessibilityIdentifier("goals.on")
                    }
                    departure
                    level
                    if let once = week.once {
                        Text(CarWords.format("Only next time: %@", GoalWeek.line(once)))
                            .font(.footnote)
                            .foregroundStyle(Theme.ink2)
                    }
                    if let failure {
                        Text(failure)
                            .font(.subheadline)
                            .foregroundStyle(Theme.alarm)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(20)
            }
            .background(Theme.ground)
            .accessibilityIdentifier("goals.sheet")
            .navigationTitle(C("Charging goal"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(C("Cancel")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if saving {
                        ProgressView()
                    } else {
                        Button(C("Done")) { save() }
                            .accessibilityIdentifier("goals.done")
                    }
                }
            }
        }
    }

    // MARK: The days

    /// Monday to Sunday, each with its time and level or "off". Four and
    /// three at the largest text sizes.
    private var days: some View {
        let columns = typeSize.isAccessibilitySize ? 4 : 7
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: columns), spacing: 6) {
            ForEach(0..<7, id: \.self) { d in
                let picked = chosen.contains(d)
                Button {
                    if picked { chosen.remove(d) } else { chosen.insert(d) }
                    load()
                } label: {
                    VStack(spacing: 4) {
                        Text(AppWords.text(EVText.dayLabels[d]).uppercased())
                            .font(Theme.mono(.caption2, weight: .semibold))
                            .foregroundStyle(picked ? Theme.ground : Theme.ink2)
                        if let day = week.days[d] {
                            Text(AppWords.clock(minute: day.readyByMin))
                                .font(.footnote.weight(.semibold).monospacedDigit())
                            Text(day.finishAtLimit ? "MAX" : AppWords.percent(Double(day.targetPermille) / 10))
                                .font(.caption2.monospacedDigit())
                        } else {
                            Text(C("off"))
                                .font(.footnote)
                            Text(verbatim: " ").font(.caption2)
                        }
                    }
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                    .foregroundStyle(picked ? Theme.ground : (week.days[d] == nil ? Theme.ink3 : Theme.ink))
                    .frame(maxWidth: .infinity, minHeight: 64)
                    .background(RoundedRectangle(cornerRadius: 10).fill(picked ? Theme.ink : Theme.raised))
                    .overlay(RoundedRectangle(cornerRadius: 10).stroke(Theme.hairline, lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(GoalWeek.weekdayName(d))
                .accessibilityValue(week.days[d].map { GoalWeek.line(Car.Goal(targetPermille: $0.targetPermille, readyByMin: $0.readyByMin, days: 1 << d, finishAtLimit: $0.finishAtLimit)) } ?? C("off"))
                .accessibilityAddTraits(picked ? .isSelected : [])
                .accessibilityIdentifier("goals.day.\(d)")
            }
        }
    }

    private var groups: some View {
        HStack(spacing: 8) {
            group(C("Weekdays"), GoalWeek.weekdays)
            group(C("Weekend"), GoalWeek.weekend)
            group(C("Every day"), GoalWeek.all)
        }
    }

    @ViewBuilder private func group(_ title: String, _ days: [Int]) -> some View {
        let picked = chosen == Set(days)
        let label = Text(title)
            .font(.subheadline.weight(.semibold))
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .frame(maxWidth: .infinity)
        if picked {
            Button { choose(days) } label: { label.foregroundStyle(Theme.ground) }
                .buttonStyle(.glassProminent)
                .tint(Theme.ink)
                .accessibilityAddTraits(.isSelected)
        } else {
            Button { choose(days) } label: { label.foregroundStyle(Theme.ink) }
                .buttonStyle(.glass)
        }
    }

    // MARK: Time and level

    /// The departure on two wheels, the hour and the minute in steps of
    /// five, on the household's clock.
    private var departure: some View {
        VStack(alignment: .leading, spacing: 6) {
            Kicker(C("Departure"))
            HStack(spacing: 0) {
                Picker(C("Hour"), selection: Binding(get: { hour }, set: { hour = $0; apply() })) {
                    ForEach(0..<24, id: \.self) { Text(String(format: "%02d", $0)).tag($0) }
                }
                Text(verbatim: ":").font(Theme.figure(22))
                Picker(C("Minute"), selection: Binding(get: { minute }, set: { minute = $0; apply() })) {
                    ForEach(minutes, id: \.self) { Text(String(format: "%02d", $0)).tag($0) }
                }
            }
            .pickerStyle(.wheel)
            .frame(maxHeight: 150)
            .disabled(chosen.isEmpty)
            .opacity(on ? 1 : 0.4)
        }
    }

    /// Every five minutes, and the goal's own minute if it is between.
    private var minutes: [Int] {
        Array(Set(stride(from: 0, to: 60, by: 5)).union([minute])).sorted()
    }

    private var level: some View {
        VStack(alignment: .leading, spacing: 6) {
            Kicker(C("Charge to"))
            HStack(spacing: 16) {
                Button { setPct(pct - 5) } label: { Image(systemName: "minus").frame(width: 28, height: 28) }
                    .buttonStyle(.glass)
                    .disabled(pct <= 10)
                    .accessibilityLabel(AppWords.format("Set %@", AppWords.percent(Double(max(10, pct - 5)))))
                Text(AppWords.percent(Double(pct)))
                    .font(Theme.figure(34))
                    .foregroundStyle(Theme.ink)
                    .contentTransition(.numericText(value: Double(pct)))
                    .frame(minWidth: 96)
                Button { setPct(pct + 5) } label: { Image(systemName: "plus").frame(width: 28, height: 28) }
                    .buttonStyle(.glass)
                    .disabled(pct >= 100)
                    .accessibilityLabel(AppWords.format("Set %@", AppWords.percent(Double(min(100, pct + 5)))))
            }
            .frame(maxWidth: .infinity)
            .disabled(chosen.isEmpty)
            .opacity(on ? 1 : 0.4)
        }
        .sensoryFeedback(.selection, trigger: pct)
    }

    // MARK: Editing

    private func choose(_ days: [Int]) {
        chosen = Set(days)
        load()
    }

    /// The controls show the first chosen day's goal; a day without one
    /// keeps what they showed.
    private func load() {
        guard let day = week.first(Array(chosen)) else { return }
        hour = day.readyByMin / 60
        minute = day.readyByMin % 60
        pct = day.finishAtLimit ? 100 : day.targetPermille / 10
    }

    /// A change by hand sets every chosen day, and turns their goal on.
    private func apply() {
        withAnimation(Theme.spring) {
            week.set(Array(chosen), readyByMin: hour * 60 + minute, targetPermille: pct * 10)
        }
    }

    private func setPct(_ next: Int) {
        pct = min(100, max(10, next))
        apply()
        for d in chosen { week.days[d]?.finishAtLimit = false }
    }

    private func turn(_ on: Bool) {
        withAnimation(Theme.spring) {
            if on { apply() } else { week.clear(Array(chosen)) }
        }
    }

    private func save() {
        guard week != original else {
            dismiss()
            return
        }
        Task {
            saving = true
            await cars.saveGoals(car, week.goals)
            saving = false
            switch cars.goalSave[car.id] {
            case .saved?, .removed?: dismiss()
            default: break
            }
        }
    }
}
