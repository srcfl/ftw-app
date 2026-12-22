import FTWKit
import SwiftUI

/// The car's goals per weekday (HannesB's design, Fredrik, 5 Dec 2026), on
/// a box that keeps them (`car.goals`, srcfl/ftw#2186). Seven days in a
/// row, each with its time and level or "off"; a tap chooses a day, and
/// Weekdays, Weekend and Every day choose a group. The departure and the
/// level set every chosen day at once. Done sends the whole list, one
/// command; nothing is sent while it is open.
///
/// "Only next time" (Fredrik, 5 Dec 2026) sets a goal for the next
/// departure alone, a once goal beside the week, which stays. The sheet
/// opens there when the next departure's goal is one, shows it, and its
/// switch removes it.
struct GoalWeekSheet: View {
    enum Mode: Hashable { case week, once }

    let cars: CarsModel
    private let initialCar: Car
    let zone: TimeZone
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var selectedCarID: String
    @State private var week: GoalWeek
    @State private var drafts: [String: GoalWeek]
    private let originals: [String: GoalWeek]
    @State private var chosen: Set<Int>
    @State private var hour: Int
    @State private var minute: Int
    @State private var pct: Int
    @State private var mode: Mode
    @State private var saving = false

    private var car: Car { cars.car(selectedCarID) ?? initialCar }

    init(cars: CarsModel, car: Car, zone: TimeZone, mode: Mode? = nil) {
        self.cars = cars
        self.initialCar = car
        self.zone = zone
        _selectedCarID = State(initialValue: car.id)
        var initialMap: [String: GoalWeek] = [car.id: GoalWeek(car: car)]
        for c in cars.ordered {
            if initialMap[c.id] == nil { initialMap[c.id] = GoalWeek(car: c) }
        }
        self.originals = initialMap
        _drafts = State(initialValue: initialMap)
        let week = initialMap[car.id] ?? GoalWeek(car: car)
        _week = State(initialValue: week)
        // The days of the next departure's goal, else the weekdays.
        let nowMs = Date().timeIntervalSince1970 * 1000
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let next = car.goal.map { GoalWeek.nextMs($0, nowMs: nowMs, zone: zone) }
        let weekday = next.map { (cal.component(.weekday, from: Date(timeIntervalSince1970: $0 / 1000)) + 5) % 7 }
        let start = weekday.map { GoalWeek.weekend.contains($0) ? GoalWeek.weekend : GoalWeek.weekdays } ?? GoalWeek.weekdays
        _chosen = State(initialValue: Set(start))
        let opens = mode ?? (car.goal.map { $0.days & 0x7F == 0 } == true ? .once : .week)
        _mode = State(initialValue: opens)
        // The once goal's time and level in its own mode, else the first
        // chosen day's.
        let shown: (min: Int, permille: Int, limit: Bool)? = opens == .once
            ? week.once.map { ($0.readyByMin, $0.targetPermille, $0.finishAtLimit) }
            : week.first(start).map { ($0.readyByMin, $0.targetPermille, $0.finishAtLimit) }
        let clock = shown?.min ?? EVText.suggestedGoal.clock
        _hour = State(initialValue: clock / 60)
        _minute = State(initialValue: clock % 60)
        _pct = State(initialValue: shown.map { $0.limit ? 100 : $0.permille / 10 } ?? Int(EVText.suggestedGoal.socPct))
    }

    private var failure: String? {
        if case .failed(let help)? = cars.goalSave[car.id], !saving { return help }
        return nil
    }

    /// The controls show a goal: the first chosen day's, or the once goal.
    private var on: Bool {
        mode == .once ? week.once != nil : week.first(Array(chosen)) != nil
    }

    /// Nothing to set: no day chosen in the week.
    private var idle: Bool { mode == .week && chosen.isEmpty }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    if cars.ordered.count > 1 {
                        carPills
                    }
                    Picker(C("Charging goal"), selection: $mode) {
                        Text(C("Every week")).tag(Mode.week)
                        Text(C("Only next time")).tag(Mode.once)
                    }
                    .pickerStyle(.segmented)
                    .haptic(.selection, trigger: mode)
                    .accessibilityIdentifier("goals.mode")
                    if mode == .week {
                        days
                        groups
                    }
                    VStack(alignment: .leading, spacing: 10) {
                        Text(mode == .week ? GoalWeek.range(Array(chosen)) : nextDay)
                            .font(Theme.mono(.footnote, weight: .semibold))
                            .foregroundStyle(Theme.ink2)
                            .accessibilityIdentifier("goals.range")
                        Toggle(mode == .week ? C("Goal on these days") : C("Goal for next time"), isOn: Binding(get: { on }, set: { turn($0) }))
                            .tint(Theme.live)
                            .disabled(idle)
                            .accessibilityIdentifier("goals.on")
                    }
                    departure
                    level
                    if mode == .week, let once = week.once {
                        // The once goal stays beside the week; here it can go.
                        HStack(spacing: 12) {
                            Text(CarWords.format("Only next time: %@", GoalWeek.line(once)))
                                .font(.footnote)
                                .foregroundStyle(Theme.ink2)
                                .fixedSize(horizontal: false, vertical: true)
                            Spacer(minLength: 8)
                            Button(C("Remove")) {
                                withAnimation(Theme.spring) { week.once = nil }
                            }
                            .font(.footnote.weight(.semibold))
                            .buttonStyle(.glass)
                            .accessibilityIdentifier("goals.once.remove")
                        }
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
            .onChange(of: mode) { load() }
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

    // MARK: Car pills

    /// When the box knows more than one car, pills at the top let the user
    /// choose which car they are planning for.
    private var carPills: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(cars.ordered) { item in
                    let selected = item.id == selectedCarID
                    let plugged = cars.charger(of: item)?.pluggedIn == true
                    Button {
                        withAnimation(Theme.spring) { selectCar(item) }
                    } label: {
                        HStack(spacing: 6) {
                            if plugged {
                                Circle()
                                    .fill(Theme.live)
                                    .frame(width: 7, height: 7)
                            }
                            Text(item.shownName)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(selected ? Theme.ground : Theme.ink)
                                .lineLimit(1)
                        }
                        .padding(.horizontal, 14)
                        .frame(minHeight: 36)
                        .background(Capsule().fill(selected ? Theme.ink : Theme.control))
                        .overlay(Capsule().strokeBorder(selected ? Theme.ink : Theme.controlEdge, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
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
        let mins = minutes
        let minIdx = mins.firstIndex(of: minute) ?? 0
        return VStack(alignment: .leading, spacing: 6) {
            Kicker(C("Departure"))
            HStack(spacing: 8) {
                Picker(C("Hour"), selection: Binding(
                    get: { 24 + hour },
                    set: { hour = (($0 % 24) + 24) % 24; apply() }
                )) {
                    ForEach(0..<72, id: \.self) { i in
                        Text(String(format: "%02d", i % 24)).tag(i)
                    }
                }
                .frame(width: 96)
                Text(verbatim: ":").font(Theme.figure(22))
                Picker(C("Minute"), selection: Binding(
                    get: { mins.count + minIdx },
                    set: {
                        let count = max(1, mins.count)
                        minute = mins[(($0 % count) + count) % count]
                        apply()
                    }
                )) {
                    ForEach(0..<(mins.count * 3), id: \.self) { i in
                        Text(String(format: "%02d", mins[i % mins.count])).tag(i)
                    }
                }
                .frame(width: 96)
            }
            .pickerStyle(.wheel)
            .frame(maxWidth: .infinity)
            .frame(height: 132)
            .disabled(idle)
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
            .disabled(idle)
            .opacity(on ? 1 : 0.4)
        }
        .haptic(.selection, trigger: pct)
    }

    /// "TOMORROW TUESDAY 07:00": the departure a once goal at the wheels'
    /// time stands for, the next time the clock shows it.
    private var nextDay: String {
        let at = hour * 60 + minute
        let nowMs = Date().timeIntervalSince1970 * 1000
        let ms = GoalWeek.nextMs(Car.Goal(targetPermille: pct * 10, readyByMin: at, days: 0, finishAtLimit: false), nowMs: nowMs, zone: zone)
        return "\(GoalWeek.day(ms, nowMs: nowMs, zone: zone)) \(AppWords.clock(minute: at))".uppercased(with: GoalWeek.locale)
    }

    // MARK: Editing

    private func choose(_ days: [Int]) {
        chosen = Set(days)
        load()
    }

    /// The controls show the first chosen day's goal, or the once goal; a
    /// day without one keeps what they showed.
    private func load() {
        let shown: (min: Int, permille: Int, limit: Bool)? = mode == .once
            ? week.once.map { ($0.readyByMin, $0.targetPermille, $0.finishAtLimit) }
            : week.first(Array(chosen)).map { ($0.readyByMin, $0.targetPermille, $0.finishAtLimit) }
        guard let shown else { return }
        hour = shown.min / 60
        minute = shown.min % 60
        pct = shown.limit ? 100 : shown.permille / 10
    }

    /// A change by hand sets every chosen day, or the once goal, and turns
    /// it on.
    private func apply() {
        withAnimation(Theme.spring) {
            switch mode {
            case .week: week.set(Array(chosen), readyByMin: hour * 60 + minute, targetPermille: pct * 10)
            case .once: week.setOnce(readyByMin: hour * 60 + minute, targetPermille: pct * 10)
            }
        }
    }

    private func setPct(_ next: Int) {
        pct = min(100, max(10, next))
        apply()
        switch mode {
        case .week: for d in chosen { week.days[d]?.finishAtLimit = false }
        case .once: week.once?.finishAtLimit = false
        }
    }

    private func turn(_ on: Bool) {
        withAnimation(Theme.spring) {
            if on {
                apply()
            } else if mode == .week {
                week.clear(Array(chosen))
            } else {
                week.once = nil
            }
        }
    }

    private func selectCar(_ next: Car) {
        guard next.id != selectedCarID else { return }
        drafts[selectedCarID] = week
        selectedCarID = next.id
        let nextWeek = drafts[next.id] ?? GoalWeek(car: next)
        week = nextWeek
        let nowMs = Date().timeIntervalSince1970 * 1000
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let nextDeadline = next.goal.map { GoalWeek.nextMs($0, nowMs: nowMs, zone: zone) }
        let weekday = nextDeadline.map { (cal.component(.weekday, from: Date(timeIntervalSince1970: $0 / 1000)) + 5) % 7 }
        let start = weekday.map { GoalWeek.weekend.contains($0) ? GoalWeek.weekend : GoalWeek.weekdays } ?? GoalWeek.weekdays
        chosen = Set(start)
        let opens: Mode = next.goal.map { $0.days & 0x7F == 0 } == true ? .once : .week
        mode = opens
        let shown: (min: Int, permille: Int, limit: Bool)? = opens == .once
            ? nextWeek.once.map { ($0.readyByMin, $0.targetPermille, $0.finishAtLimit) }
            : nextWeek.first(start).map { ($0.readyByMin, $0.targetPermille, $0.finishAtLimit) }
        let clock = shown?.min ?? EVText.suggestedGoal.clock
        hour = clock / 60
        minute = clock % 60
        pct = shown.map { $0.limit ? 100 : $0.permille / 10 } ?? Int(EVText.suggestedGoal.socPct)
    }

    private func save() {
        var current = week
        if mode == .week, chosen.isEmpty {
            current.days = Array(repeating: nil, count: 7)
            week = current
        }
        var pending = drafts
        pending[car.id] = current
        let dirty: [(Car, GoalWeek)] = pending.compactMap { id, w in
            guard let target = cars.car(id) ?? (id == initialCar.id ? initialCar : nil),
                  w != (originals[id] ?? GoalWeek(car: target)) else { return nil }
            return (target, w)
        }
        guard !dirty.isEmpty else {
            dismiss()
            return
        }
        Task {
            saving = true
            var allOK = true
            for (target, w) in dirty {
                await cars.saveGoals(target, w.goals)
                switch cars.goalSave[target.id] {
                case .saved?, .removed?: break
                default: allOK = false
                }
            }
            saving = false
            if allOK { dismiss() }
        }
    }
}
